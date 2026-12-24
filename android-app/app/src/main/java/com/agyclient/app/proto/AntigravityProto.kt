package com.agyclient.app.proto

import com.agyclient.app.data.AgentPermissionPresetMode
import com.agyclient.app.data.ArtifactItem
import com.agyclient.app.data.CascadeRunStatus
import com.agyclient.app.data.CascadeStepItem
import com.agyclient.app.data.CascadeSummary
import com.agyclient.app.data.DiffLine
import com.agyclient.app.data.DiffLineKind
import com.agyclient.app.data.FilePatchDiff
import com.agyclient.app.data.ModelOption
import com.agyclient.app.data.OrchestratorOptions
import com.agyclient.app.data.PendingInteraction
import com.agyclient.app.data.ProjectItem
import com.agyclient.app.data.ProjectUtils
import com.agyclient.app.data.PromptAttachment
import com.agyclient.app.data.QuestionEntry
import com.agyclient.app.data.QuestionOption
import com.agyclient.app.data.QuotaBucketItem
import com.agyclient.app.data.RemoteFilePayload
import com.agyclient.app.data.SandboxHttpHeader
import com.agyclient.app.data.SandboxPortResponse
import com.agyclient.app.data.SlashCommandItem
import com.agyclient.app.data.StepKind
import com.agyclient.app.data.StepStatus
import com.agyclient.app.data.StreamUsageUpdate
import com.agyclient.app.data.TerminalInfo
import com.agyclient.app.data.TerminalOutputChunk
import com.agyclient.app.data.UsageFormatters
import com.agyclient.app.data.UsageSnapshot
import com.agyclient.app.data.UserMediaAttachment
import com.agyclient.app.data.WorkspaceFileItem
import com.agyclient.app.diag.ArtifactDownloader
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/**
 * Connect-JSON & Binary-Protobuf serializers/deserializers
 * for `exa.language_server_pb.LanguageServerService` and `exa.jetski_cortex_pb`.
 */
object AntigravityProto {

    data class AgentStateStreamEvent(
        val conversationId: String,
        val trajectoryId: String,
        val status: CascadeRunStatus,
        val fullyIdle: Boolean,
        val totalLength: Int,
        val pageStartIndex: Int?,
        val pageEndExclusive: Int?,
        val stepIndices: List<Int>,
        val updatedSteps: List<CascadeStepItem>,
        val usageUpdate: StreamUsageUpdate? = null
    )

    // -------------------------------------------------------------------------
    // Connect-JSON / Binary encoders for LanguageServerService
    // -------------------------------------------------------------------------

    fun encodeStreamAgentStateUpdatesRequestJson(
        conversationId: String,
        subscriberId: String,
        startIndex: Int = -50,
        endIndexExclusive: Int = 0
    ): ByteArray {
        val stepBounds = JSONObject().apply {
            put("startIndex", startIndex)
            if (endIndexExclusive > startIndex && startIndex >= 0) {
                put("endIndexExclusive", endIndexExclusive)
            }
        }
        val emptyBounds = JSONObject().apply {
            put("startIndex", 0)
            put("endIndexExclusive", 0)
        }
        val body = JSONObject().apply {
            put("conversationId", conversationId)
            put("subscriberId", subscriberId)
            put("initialStepsPageBounds", stepBounds)
            put("initialGeneratorMetadatasPageBounds", emptyBounds)
            put("initialExecutorMetadatasPageBounds", emptyBounds)
            put("trajectoryVerbosity", "CLIENT_TRAJECTORY_VERBOSITY_PROD_UI")
        }.toString()
        return WireCodec.encodeConnectEnvelope(body.toByteArray(Charsets.UTF_8))
    }

    fun encodeRequestAgentStatePageUpdateJson(
        conversationId: String,
        subscriberId: String,
        startIndex: Int,
        endIndexExclusive: Int
    ): String {
        val bounds = JSONObject().apply {
            put("startIndex", startIndex)
            put("endIndexExclusive", endIndexExclusive)
        }
        val emptyBounds = JSONObject().apply {
            put("startIndex", 0)
            put("endIndexExclusive", 0)
        }
        return JSONObject().apply {
            put("conversationId", conversationId)
            put("subscriberId", subscriberId)
            put("stepPageBounds", bounds)
            put("generatorMetadatasPageBounds", emptyBounds)
            put("executorMetadatasPageBounds", emptyBounds)
        }.toString()
    }

    fun encodeStreamAgentStateUpdatesRequest(
        conversationId: String,
        subscriberId: String,
        startIndex: Int = -50,
        endIndexExclusive: Int = 0
    ): ByteArray {
        val proto = WireCodec.ProtoWriter().apply {
            writeString(1, conversationId)
            writeString(2, subscriberId)
            writeMessage(3) {
                writeInt32(1, startIndex)
                if (endIndexExclusive > startIndex && startIndex >= 0) {
                    writeInt32(2, endIndexExclusive)
                }
            }
            writeInt32(4, 2) // CLIENT_TRAJECTORY_VERBOSITY_PROD_UI
            writeMessage(5) {} // initial_generator_metadatas_page_bounds = Slice(0, 0)
            writeMessage(6) {} // initial_executor_metadatas_page_bounds = Slice(0, 0)
        }.toByteArray()
        return WireCodec.encodeConnectEnvelope(proto)
    }

    fun encodeGetStepsProtoRequest(cascadeId: String, stepOffset: Int): ByteArray {
        return WireCodec.ProtoWriter().apply {
            writeString(1, cascadeId)
            if (stepOffset > 0) writeUint32(2, stepOffset)
            writeInt32(4, 2) // trajectory_verbosity = CLIENT_TRAJECTORY_VERBOSITY_PROD_UI
        }.toByteArray()
    }

    fun decodeGetStepsProtoResponse(
        payload: ByteArray,
        trajectoryId: String = "",
        startingIndex: Int = 0
    ): List<CascadeStepItem> {
        val fields = WireCodec.ProtoReader(payload).readAll()
        val steps = ArrayList<CascadeStepItem>()
        var idx = startingIndex
        for (f in fields) {
            if (f.fieldNumber == 1 && f.wireType == WireCodec.WIRE_BYTES) {
                steps.add(decodeStepProto(idx++, trajectoryId, f.bytes))
            }
        }
        return steps
    }

    fun decodeStreamAgentStateUpdatesJson(
        jsonStr: String,
        fallbackConversationId: String = "",
        requestedStartIndex: Int? = null
    ): AgentStateStreamEvent? {
        val root = runCatching { JSONObject(jsonStr) }.getOrNull() ?: return null
        val u = root.optJSONObject("update")
            ?: root.optJSONObject("agentStateUpdate")
            ?: root.optJSONObject("agent_state_update")
            ?: root

        val conversationId = u.optString("conversationId", "").ifBlank { fallbackConversationId }
        val trajectoryId = u.optString("trajectoryId", "")
        var status = CascadeRunStatus.fromWire(
            u.optString("status", "").ifBlank { u.optString("executableStatus", "") }
        )
        var fullyIdle = u.optBoolean("fullyIdle", false)

        val mainTraj = u.optJSONObject("mainTrajectoryUpdate")
            ?: u.optJSONObject("main_trajectory_update")
        if (mainTraj != null) {
            val mtStatus = CascadeRunStatus.fromWire(mainTraj.optString("status", ""))
            if (mtStatus != CascadeRunStatus.UNSPECIFIED) status = mtStatus
            if (mainTraj.optBoolean("fullyIdle", false)) fullyIdle = true
        }

        val stepsUpdate = mainTraj?.optJSONObject("stepsUpdate")
            ?: mainTraj?.optJSONObject("steps_update")
            ?: u.optJSONObject("stepsUpdate")
            ?: u.optJSONObject("steps_update")

        val rawSteps = stepsUpdate?.optJSONArray("steps")
            ?: mainTraj?.optJSONObject("trajectory")?.optJSONArray("steps")
            ?: u.optJSONArray("steps")

        val indices = ArrayList<Int>()
        stepsUpdate?.optJSONArray("indices")?.let { idxArr ->
            for (i in 0 until idxArr.length()) {
                val n = idxArr.optInt(i, -1)
                if (n >= 0) indices.add(n)
            }
        }

        val bounds = stepsUpdate?.optJSONObject("pageBounds") ?: stepsUpdate?.optJSONObject("page_bounds")
        val pageStart = if (bounds != null && bounds.has("startIndex")) bounds.optInt("startIndex") else null
        val pageEnd = if (bounds != null && bounds.has("endIndexExclusive")) bounds.optInt("endIndexExclusive") else null
        val totalLength = stepsUpdate?.optInt("totalLength", 0)
            ?.takeIf { it > 0 }
            ?: stepsUpdate?.optInt("total_length", 0)
            ?: 0

        val stepCount = rawSteps?.length() ?: 0
        val useExplicitIndices = indices.size == stepCount && stepCount > 0
        val baseOffset = when {
            useExplicitIndices -> 0
            pageStart != null && pageStart >= 0 -> pageStart
            requestedStartIndex != null && requestedStartIndex < 0 && totalLength > 0 ->
                (totalLength - stepCount).coerceAtLeast(0)
            requestedStartIndex != null && requestedStartIndex >= 0 -> requestedStartIndex
            else -> 0
        }

        val steps = ArrayList<CascadeStepItem>(stepCount)
        if (rawSteps != null) {
            for (i in 0 until stepCount) {
                val obj = rawSteps.optJSONObject(i) ?: continue
                val resolvedIdx = if (useExplicitIndices) indices[i] else (baseOffset + i)
                steps.add(parseStepJson(resolvedIdx, trajectoryId, obj))
            }
        }

        val usageUpdate = parseStreamUsageJson(u)

        return AgentStateStreamEvent(
            conversationId = conversationId,
            trajectoryId = trajectoryId,
            status = status,
            fullyIdle = fullyIdle,
            totalLength = totalLength,
            pageStartIndex = pageStart,
            pageEndExclusive = pageEnd,
            stepIndices = indices,
            updatedSteps = steps,
            usageUpdate = usageUpdate
        )
    }

    fun decodeStreamAgentStateUpdatesResponse(payload: ByteArray): AgentStateStreamEvent? {
        val rootFields = WireCodec.ProtoReader(payload).readAll()
        val updateBytes = rootFields.firstOrNull { it.fieldNumber == 1 }?.bytes ?: return null
        val uFields = WireCodec.ProtoReader(updateBytes).readAll()

        var conversationId = ""
        var trajectoryId = ""
        var status = CascadeRunStatus.UNSPECIFIED
        var fullyIdle = false
        var mainTrajBytes: ByteArray? = null
        var creditUsageBytes: ByteArray? = null
        var costSummaryBytes: ByteArray? = null
        var contextWindowBytes: ByteArray? = null

        for (f in uFields) {
            when (f.fieldNumber) {
                1 -> conversationId = f.asString()
                2 -> trajectoryId = f.asString()
                3 -> status = CascadeRunStatus.fromInt(f.asInt())
                7 -> mainTrajBytes = f.bytes
                15 -> creditUsageBytes = f.bytes
                16 -> costSummaryBytes = f.bytes
                18 -> fullyIdle = f.asBool()
                28 -> contextWindowBytes = f.bytes
            }
        }

        val indices = ArrayList<Int>()
        val steps = ArrayList<CascadeStepItem>()
        var totalLength = 0
        var pageStart: Int? = null
        var pageEnd: Int? = null

        if (mainTrajBytes != null) {
            val mtFields = WireCodec.ProtoReader(mainTrajBytes).readAll()
            var stepsUpdateBytes: ByteArray? = null
            for (f in mtFields) {
                when (f.fieldNumber) {
                    1 -> stepsUpdateBytes = f.bytes
                    6 -> {
                        val s = CascadeRunStatus.fromInt(f.asInt())
                        if (s != CascadeRunStatus.UNSPECIFIED) status = s
                    }
                    10 -> fullyIdle = f.asBool()
                }
            }
            if (stepsUpdateBytes != null) {
                val suFields = WireCodec.ProtoReader(stepsUpdateBytes).readAll()
                val rawSteps = ArrayList<ByteArray>()
                for (f in suFields) {
                    when (f.fieldNumber) {
                        1 -> {
                            if (f.wireType == WireCodec.WIRE_VARINT) {
                                indices.add(f.asInt())
                            } else if (f.wireType == WireCodec.WIRE_BYTES) {
                                var p = 0
                                while (p < f.bytes.size) {
                                    var v = 0
                                    var s = 0
                                    while (p < f.bytes.size) {
                                        val b = f.bytes[p++].toInt() and 0xFF
                                        v = v or ((b and 0x7F) shl s)
                                        if ((b and 0x80) == 0) break
                                        s += 7
                                    }
                                    indices.add(v)
                                }
                            }
                        }
                        2 -> rawSteps.add(f.bytes)
                        3 -> totalLength = f.asInt()
                        4 -> { // Slice page_bounds
                            val pf = WireCodec.ProtoReader(f.bytes).readAll()
                            pf.firstOrNull { it.fieldNumber == 1 }?.let { pageStart = it.asInt() }
                            pf.firstOrNull { it.fieldNumber == 2 }?.let { pageEnd = it.asInt() }
                        }
                    }
                }
                for (i in rawSteps.indices) {
                    val stepIdx = indices.getOrElse(i) { (pageStart ?: 0) + i }
                    steps.add(decodeStepProto(stepIdx, trajectoryId, rawSteps[i]))
                }
            }
        }

        val usageUpdate = decodeStreamUsageProto(creditUsageBytes, costSummaryBytes, contextWindowBytes)

        return AgentStateStreamEvent(
            conversationId = conversationId,
            trajectoryId = trajectoryId,
            status = status,
            fullyIdle = fullyIdle,
            totalLength = totalLength,
            pageStartIndex = pageStart,
            pageEndExclusive = pageEnd,
            stepIndices = indices,
            updatedSteps = steps,
            usageUpdate = usageUpdate
        )
    }

    private fun parseStreamUsageJson(u: JSONObject): StreamUsageUpdate? {
        val cw = u.optJSONObject("contextWindowUsage") ?: u.optJSONObject("context_window_usage")
        val cs = u.optJSONObject("creditUsageSummary") ?: u.optJSONObject("credit_usage_summary")
        val cost = u.optJSONObject("costSummary") ?: u.optJSONObject("cost_summary")
        if (cw == null && cs == null && cost == null) return null

        val estUsed = cw?.let {
            if (it.has("estimatedTokensUsed") || it.has("estimated_tokens_used")) {
                it.optInt("estimatedTokensUsed", it.optInt("estimated_tokens_used", 0))
            } else null
        }
        val maxCtx = cw?.let {
            if (it.has("maxContextTokens") || it.has("max_context_tokens")) {
                it.optInt("maxContextTokens", it.optInt("max_context_tokens", 0))
            } else null
        }
        val afterCompaction = cw?.optBoolean(
            "estimatedAfterCompaction",
            cw.optBoolean("estimated_after_compaction", false)
        ) ?: false

        val groupsSummary = buildString {
            val arr = cw?.optJSONArray("tokenGroups") ?: cw?.optJSONArray("token_groups")
            if (arr != null) {
                val items = ArrayList<Pair<String, Int>>()
                for (i in 0 until arr.length()) {
                    val g = arr.optJSONObject(i) ?: continue
                    val name = g.optString("name", "").trim()
                    val num = g.optInt("numTokens", g.optInt("num_tokens", 0))
                    if (name.isNotBlank() && num > 0) items.add(name to num)
                }
                items.sortedByDescending { it.second }.take(3).forEachIndexed { idx, (name, num) ->
                    if (idx > 0) append(" · ")
                    append(name).append(' ').append(UsageFormatters.formatTokenCount(num.toLong()))
                }
            }
        }

        val consumedCredits = cs?.let {
            val arr = it.optJSONArray("consumedCredits") ?: it.optJSONArray("consumed_credits")
            if (arr == null) 0L else {
                var sum = 0L
                for (i in 0 until arr.length()) {
                    val entry = arr.optJSONObject(i) ?: continue
                    val credits = entry.optJSONArray("credits") ?: continue
                    for (j in 0 until credits.length()) {
                        val c = credits.optJSONObject(j) ?: continue
                        sum += readJsonLong(c, "creditAmount", "credit_amount") ?: 0L
                    }
                }
                sum
            }
        }

        val totalObj = cost?.optJSONObject("total")
        val sec = totalObj?.optJSONObject("cumulativeTotal")
            ?: totalObj?.optJSONObject("cumulative_total")
            ?: totalObj?.optJSONObject("turn")
        val inputTok = sec?.optJSONObject("input")?.let { readJsonLong(it, "tokens") }
        val cacheTok = (sec?.optJSONObject("cacheRead") ?: sec?.optJSONObject("cache_read"))?.let { readJsonLong(it, "tokens") }
        val outputTok = sec?.optJSONObject("output")?.let { readJsonLong(it, "tokens") }
        val thinkTok = sec?.optJSONObject("thinking")?.let { readJsonLong(it, "tokens") }
        val genCount = sec?.let {
            if (it.has("generationCount") || it.has("generation_count")) {
                it.optInt("generationCount", it.optInt("generation_count", 0))
            } else null
        }
        val costUsd = sec?.let {
            when {
                it.has("estimatedCostUsd") -> it.optDouble("estimatedCostUsd")
                it.has("estimated_cost_usd") -> it.optDouble("estimated_cost_usd")
                else -> null
            }
        }?.takeIf { !it.isNaN() }
        val modelName = (sec?.optJSONObject("pricing") ?: cost?.optJSONObject("pricing"))
            ?.optString("modelName", "")
            .orEmpty()

        return StreamUsageUpdate(
            estimatedTokensUsed = estUsed,
            maxContextTokens = maxCtx,
            estimatedAfterCompaction = afterCompaction,
            tokenBreakdownSummary = groupsSummary,
            totalConsumedCredits = consumedCredits,
            generationCount = genCount,
            inputTokens = inputTok,
            cacheReadTokens = cacheTok,
            outputTokens = outputTok,
            thinkingTokens = thinkTok,
            estimatedCostUsd = costUsd,
            activePricingModelName = modelName
        )
    }

    private fun decodeStreamUsageProto(
        creditUsageBytes: ByteArray?,
        costSummaryBytes: ByteArray?,
        contextWindowBytes: ByteArray?
    ): StreamUsageUpdate? {
        if (creditUsageBytes == null && costSummaryBytes == null && contextWindowBytes == null) return null

        var estUsed: Int? = null
        var maxCtx: Int? = null
        var afterCompaction = false
        val tokenGroups = ArrayList<Pair<String, Int>>()
        if (contextWindowBytes != null) {
            for (f in WireCodec.ProtoReader(contextWindowBytes).readAll()) {
                when (f.fieldNumber) {
                    3 -> estUsed = f.asInt()
                    4 -> maxCtx = f.asInt()
                    5 -> if (f.wireType == WireCodec.WIRE_BYTES) {
                        var gName = ""
                        var gNum = 0
                        for (gf in WireCodec.ProtoReader(f.bytes).readAll()) {
                            when (gf.fieldNumber) {
                                1 -> gName = gf.asString()
                                4 -> gNum = gf.asInt()
                            }
                        }
                        if (gName.isNotBlank() && gNum > 0) tokenGroups.add(gName to gNum)
                    }
                    6 -> afterCompaction = f.asBool()
                }
            }
        }
        val groupSummary = tokenGroups.sortedByDescending { it.second }.take(3)
            .joinToString(" · ") { "${it.first} ${UsageFormatters.formatTokenCount(it.second.toLong())}" }

        var totalCredits: Long? = null
        if (creditUsageBytes != null) {
            var sum = 0L
            for (cc in WireCodec.ProtoReader(creditUsageBytes).readAll()) {
                if (cc.fieldNumber == 1 && cc.wireType == WireCodec.WIRE_BYTES) {
                    for (cf in WireCodec.ProtoReader(cc.bytes).readAll()) {
                        if (cf.fieldNumber == 1 && cf.wireType == WireCodec.WIRE_BYTES) {
                            for (cr in WireCodec.ProtoReader(cf.bytes).readAll()) {
                                if (cr.fieldNumber == 2) sum += cr.varint
                            }
                        }
                    }
                }
            }
            totalCredits = sum
        }

        var inputTok: Long? = null
        var cacheTok: Long? = null
        var outputTok: Long? = null
        var thinkTok: Long? = null
        var genCount: Int? = null
        var costUsd: Double? = null
        var pricingModel = ""
        if (costSummaryBytes != null) {
            var totalBytes: ByteArray? = null
            for (f in WireCodec.ProtoReader(costSummaryBytes).readAll()) {
                if (f.fieldNumber == 2 && f.wireType == WireCodec.WIRE_BYTES) {
                    totalBytes = f.bytes
                } else if (f.fieldNumber == 3 && f.wireType == WireCodec.WIRE_BYTES && pricingModel.isBlank()) {
                    pricingModel = WireCodec.ProtoReader(f.bytes).readAll()
                        .firstOrNull { it.fieldNumber == 4 }?.asString().orEmpty()
                }
            }
            if (totalBytes != null) {
                var cumBytes: ByteArray? = null
                var turnBytes: ByteArray? = null
                for (tf in WireCodec.ProtoReader(totalBytes).readAll()) {
                    when (tf.fieldNumber) {
                        1 -> turnBytes = tf.bytes
                        3 -> cumBytes = tf.bytes
                    }
                }
                val secBytes = cumBytes ?: turnBytes
                if (secBytes != null) {
                    for (sf in WireCodec.ProtoReader(secBytes).readAll()) {
                        when (sf.fieldNumber) {
                            1 -> inputTok = readCostCategoryTokensProto(sf.bytes)
                            2 -> cacheTok = readCostCategoryTokensProto(sf.bytes)
                            3 -> outputTok = readCostCategoryTokensProto(sf.bytes)
                            4 -> thinkTok = readCostCategoryTokensProto(sf.bytes)
                            8 -> genCount = sf.asInt()
                            9 -> if (sf.wireType == WireCodec.WIRE_FIXED32) costUsd = sf.asFloat().toDouble()
                            10 -> pricingModel = WireCodec.ProtoReader(sf.bytes).readAll()
                                .firstOrNull { it.fieldNumber == 4 }?.asString().orEmpty()
                                .ifBlank { pricingModel }
                        }
                    }
                }
            }
        }

        return StreamUsageUpdate(
            estimatedTokensUsed = estUsed,
            maxContextTokens = maxCtx,
            estimatedAfterCompaction = afterCompaction,
            tokenBreakdownSummary = groupSummary,
            totalConsumedCredits = totalCredits,
            generationCount = genCount,
            inputTokens = inputTok,
            cacheReadTokens = cacheTok,
            outputTokens = outputTok,
            thinkingTokens = thinkTok,
            estimatedCostUsd = costUsd,
            activePricingModelName = pricingModel
        )
    }

    private fun readCostCategoryTokensProto(bytes: ByteArray): Long {
        return WireCodec.ProtoReader(bytes).readAll()
            .firstOrNull { it.fieldNumber == 1 }?.varint ?: 0L
    }

    private fun readJsonLong(obj: JSONObject, vararg keys: String): Long? {
        for (k in keys) {
            if (!obj.has(k)) continue
            val raw = obj.opt(k)
            when (raw) {
                is Number -> return raw.toLong()
                is String -> raw.trim().toLongOrNull()?.let { return it }
            }
        }
        return null
    }

    fun decodeStepProto(index: Int, trajectoryId: String, stepBytes: ByteArray): CascadeStepItem {
        val fields = WireCodec.ProtoReader(stepBytes).readAll()
        var typeCode = 0
        var stepStatus = StepStatus.UNSPECIFIED
        var userText = ""
        var thinking = ""
        var response = ""
        var toolName = ""
        var cmdLine = ""
        var cmdOut = ""
        var exitCode: Int? = null
        var filePath = ""
        var detailText = ""
        var errorText = ""
        var title = ""
        var createdAtMs = 0L
        var thinkDurSec = 0
        var additions = 0
        var deletions = 0
        var sawWriteToFile = false
        var clientMsgId = ""
        var pending: PendingInteraction? = null
        val artifactUris = ArrayList<String>()
        val userMedia = ArrayList<UserMediaAttachment>()

        for (f in fields) {
            when (f.fieldNumber) {
                1 -> typeCode = f.asInt()
                4 -> stepStatus = StepStatus.fromInt(f.asInt())
                5 -> { // metadata
                    val mf = WireCodec.ProtoReader(f.bytes).readAll()
                    for (m in mf) {
                        when (m.fieldNumber) {
                            1 -> if (createdAtMs == 0L) createdAtMs = readProtoTimestampMs(m.bytes)
                            4 -> if (toolName.isBlank()) toolName = readToolCallNameProto(m.bytes)
                            30 -> if (title.isBlank()) title = m.asString()
                        }
                    }
                }
                10 -> { // code_action
                    val cf = WireCodec.ProtoReader(f.bytes).readAll()
                    for (c in cf) {
                        when (c.fieldNumber) {
                            1 -> filePath = readActionSpecPathProto(c.bytes).ifBlank { filePath }
                            8 -> detailText = c.asString().ifBlank { detailText }
                            26 -> title = c.asString().ifBlank { title }
                            28 -> { // diff_stats
                                val df = WireCodec.ProtoReader(c.bytes).readAll()
                                df.firstOrNull { it.fieldNumber == 1 }?.let { additions = it.asInt() }
                                df.firstOrNull { it.fieldNumber == 2 }?.let { deletions = it.asInt() }
                            }
                        }
                    }
                }
                13 -> { // grep_search
                    val gf = WireCodec.ProtoReader(f.bytes).readAll()
                    var q = ""
                    var p = ""
                    for (g in gf) {
                        when (g.fieldNumber) {
                            1 -> q = g.asString()
                            11 -> p = g.asString()
                        }
                    }
                    detailText = q
                    filePath = p
                }
                14 -> { // view_file
                    val vf = WireCodec.ProtoReader(f.bytes).readAll()
                    for (v in vf) {
                        when (v.fieldNumber) {
                            1 -> filePath = v.asString()
                            4 -> detailText = v.asString().take(800)
                        }
                    }
                }
                15 -> { // list_directory
                    val lf = WireCodec.ProtoReader(f.bytes).readAll()
                    for (l in lf) {
                        if (l.fieldNumber == 1) filePath = l.asString()
                    }
                }
                19 -> { // user_input
                    val uf = WireCodec.ProtoReader(f.bytes).readAll()
                    val chunks = ArrayList<String>()
                    var q = ""
                    var ur = ""
                    for (u in uf) {
                        when (u.fieldNumber) {
                            1 -> q = u.asString()
                            2 -> ur = u.asString()
                            3 -> {
                                val itemFields = WireCodec.ProtoReader(u.bytes).readAll()
                                itemFields.firstOrNull { it.fieldNumber == 1 }?.asString()?.let { chunks.add(it) }
                            }
                            5 -> decodeImageDataProto(u.bytes)?.let { userMedia.add(it) }
                            9 -> decodeMediaProto(u.bytes)?.let { userMedia.add(it) }
                            19 -> if (clientMsgId.isBlank()) clientMsgId = u.asString()
                        }
                    }
                    userText = when {
                        chunks.isNotEmpty() -> chunks.joinToString("")
                        ur.isNotBlank() -> ur
                        else -> q
                    }
                }
                20 -> { // planner_response
                    val pf = WireCodec.ProtoReader(f.bytes).readAll()
                    var modResp = ""
                    var rawResp = ""
                    var rawThinking = ""
                    for (p in pf) {
                        when (p.fieldNumber) {
                            1 -> rawResp = p.asString()
                            3 -> thinking = p.asString()
                            7 -> if (toolName.isBlank()) toolName = readToolCallNameProto(p.bytes)
                            8 -> modResp = p.asString()
                            11 -> thinkDurSec = (readProtoDurationSec(p.bytes)).coerceAtLeast(thinkDurSec)
                            16 -> if (thinking.isBlank()) rawThinking = p.asString()
                        }
                    }
                    response = modResp.ifBlank { rawResp }
                    if (thinking.isBlank()) thinking = rawThinking
                }
                23 -> { // write_to_file
                    sawWriteToFile = true
                    val wf = WireCodec.ProtoReader(f.bytes).readAll()
                    val lines = ArrayList<String>()
                    for (w in wf) {
                        when (w.fieldNumber) {
                            1 -> {
                                filePath = w.asString()
                                if (filePath.isNotBlank()) artifactUris.add(filePath)
                            }
                            2 -> lines.add(w.asString())
                        }
                    }
                    detailText = lines.joinToString("\n").take(1200)
                }
                24, 31 -> { // error_message or error
                    val ef = WireCodec.ProtoReader(f.bytes).readAll()
                    val errSrc = if (f.fieldNumber == 24) {
                        ef.firstOrNull { it.fieldNumber == 3 }?.bytes ?: f.bytes
                    } else {
                        f.bytes
                    }
                    errorText = readErrorDetailsProto(errSrc).ifBlank { errorText }
                }
                28 -> { // run_command
                    val rf = WireCodec.ProtoReader(f.bytes).readAll()
                    var cmd = ""
                    var prop = ""
                    var cl = ""
                    var cwd = ""
                    var stdout = ""
                    var stderr = ""
                    var comb = ""
                    for (r in rf) {
                        when (r.fieldNumber) {
                            1 -> cmd = r.asString()
                            2 -> cwd = r.asString()
                            4 -> stdout = r.asString()
                            5 -> stderr = r.asString()
                            6 -> exitCode = r.asInt()
                            21, 26 -> comb = readRunCommandOutputProto(r.bytes).ifBlank { comb }
                            23 -> cl = r.asString()
                            25 -> prop = r.asString()
                        }
                    }
                    cmdLine = cl.ifBlank { prop }.ifBlank { cmd }
                    if (cwd.isNotBlank()) filePath = cwd
                    cmdOut = comb.ifBlank { (stdout + "\n" + stderr).trim() }
                }
                34 -> { // find
                    val ff = WireCodec.ProtoReader(f.bytes).readAll()
                    for (x in ff) {
                        when (x.fieldNumber) {
                            1 -> detailText = x.asString()
                            10 -> filePath = x.asString()
                        }
                    }
                }
                40 -> { // read_url_content
                    val rf = WireCodec.ProtoReader(f.bytes).readAll()
                    rf.firstOrNull { it.fieldNumber == 1 }?.asString()?.let { filePath = it }
                }
                42 -> { // search_web
                    val sf = WireCodec.ProtoReader(f.bytes).readAll()
                    sf.firstOrNull { it.fieldNumber == 1 }?.asString()?.let { detailText = it }
                }
                47 -> { // mcp_tool
                    val mf = WireCodec.ProtoReader(f.bytes).readAll()
                    for (m in mf) {
                        when (m.fieldNumber) {
                            1 -> toolName = m.asString()
                            2 -> {
                                val tc = readToolCallNameProto(m.bytes)
                                if (tc.isNotBlank()) toolName = if (toolName.isBlank()) tc else "$toolName/$tc"
                            }
                            3 -> detailText = m.asString().take(800)
                        }
                    }
                }
                56 -> { // requested_interaction
                    pending = decodeRequestedInteractionProto(index, trajectoryId, f.bytes, cmdLine)
                }
                93 -> { // task_boundary
                    val tf = WireCodec.ProtoReader(f.bytes).readAll()
                    for (t in tf) {
                        when (t.fieldNumber) {
                            1 -> title = t.asString()
                            2, 3 -> detailText = t.asString().ifBlank { detailText }
                        }
                    }
                }
                94 -> { // notify_user
                    val nf = WireCodec.ProtoReader(f.bytes).readAll()
                    for (n in nf) {
                        when (n.fieldNumber) {
                            1 -> n.asString().takeIf { it.isNotBlank() }?.let { artifactUris.add(it) }
                            2 -> response = n.asString()
                        }
                    }
                }
                143 -> { // invoke_subagent
                    val sf = WireCodec.ProtoReader(f.bytes).readAll()
                    var sub = ""
                    var pr = ""
                    for (x in sf) {
                        when (x.fieldNumber) {
                            1 -> sub = x.asString()
                            2 -> pr = x.asString()
                        }
                    }
                    if (sub.isNotBlank()) toolName = sub
                    if (pr.isNotBlank()) detailText = pr.take(400)
                }
            }
        }

        var kind = mapStepTypeCode(typeCode)
        if (sawWriteToFile && (kind == StepKind.CHECKPOINT || kind == StepKind.OTHER)) {
            kind = StepKind.WRITE_FILE
        }
        return CascadeStepItem(
            index = index,
            kind = kind,
            status = stepStatus,
            title = title.ifBlank { defaultStepTitle(kind, toolName, filePath) },
            userText = userText,
            thinkingText = thinking,
            responseText = response,
            toolName = toolName,
            commandLine = cmdLine,
            commandOutput = cmdOut,
            exitCode = exitCode,
            filePath = filePath,
            detailText = detailText,
            errorText = errorText,
            pendingInteraction = if (stepStatus == StepStatus.WAITING || pending != null) pending else null,
            createdAtMs = createdAtMs,
            thinkingDurationSec = thinkDurSec,
            additions = additions,
            deletions = deletions,
            clientMessageId = clientMsgId,
            artifactUris = artifactUris.distinct(),
            userMedia = userMedia.distinctBy { it.identityKey }
        )
    }

    private fun decodeRequestedInteractionProto(
        stepIndex: Int,
        trajectoryId: String,
        bytes: ByteArray,
        fallbackCommandLine: String
    ): PendingInteraction? {
        val fields = WireCodec.ProtoReader(bytes).readAll()
        var subTrajId = ""
        var subStepIdx: Int? = null
        for (f in fields) {
            if (f.fieldNumber == 1) subTrajId = f.asString()
            if (f.fieldNumber == 2) subStepIdx = f.asInt()
        }
        for (f in fields) {
            when (f.fieldNumber) {
                3, 5 -> return PendingInteraction.RunCommand(
                    trajectoryId = trajectoryId,
                    stepIndex = stepIndex,
                    proposedCommandLine = fallbackCommandLine,
                    sourceTrajectoryId = subTrajId,
                    sourceStepIndex = subStepIdx
                )
                19 -> {
                    val fpFields = WireCodec.ProtoReader(f.bytes).readAll()
                    val path = fpFields.firstOrNull { it.fieldNumber == 1 }?.asString()
                        ?: fpFields.firstOrNull { it.fieldNumber == 3 }?.asString().orEmpty()
                    val isDir = fpFields.firstOrNull { it.fieldNumber == 2 }?.asBool() ?: false
                    return PendingInteraction.FilePermission(
                        trajectoryId = trajectoryId,
                        stepIndex = stepIndex,
                        absolutePathUri = path,
                        isDirectory = isDir,
                        sourceTrajectoryId = subTrajId,
                        sourceStepIndex = subStepIdx
                    )
                }
                21 -> {
                    val pf = WireCodec.ProtoReader(f.bytes).readAll()
                    val reason = pf.firstOrNull { it.fieldNumber == 4 }?.asString().orEmpty()
                    val action = pf.firstOrNull { it.fieldNumber == 5 }?.asString().orEmpty()
                    return PendingInteraction.Permission(
                        trajectoryId = trajectoryId,
                        stepIndex = stepIndex,
                        actionDescription = action.ifBlank { bi("请求权限确认", "Permission confirmation required") },
                        reason = reason,
                        sourceTrajectoryId = subTrajId,
                        sourceStepIndex = subStepIdx
                    )
                }
                22 -> {
                    val af = WireCodec.ProtoReader(f.bytes).readAll()
                    val qs = af.filter { it.fieldNumber == 1 }.map { q ->
                        val qf = WireCodec.ProtoReader(q.bytes).readAll()
                        val text = qf.firstOrNull { it.fieldNumber == 1 }?.asString().orEmpty()
                        val multi = qf.firstOrNull { it.fieldNumber == 3 }?.asBool() ?: false
                        val rawOpts = qf.filter { it.fieldNumber == 2 }.mapIndexed { idx, ob ->
                            val of = WireCodec.ProtoReader(ob.bytes).readAll()
                            val rawLabel = of.firstOrNull { it.fieldNumber == 2 }?.asString()
                                ?: of.firstOrNull { it.fieldNumber == 1 }?.asString().orEmpty()
                            parseQuestionOptionPresentation(
                                id = of.firstOrNull { it.fieldNumber == 1 }?.asString() ?: idx.toString(),
                                rawLabel = rawLabel,
                                description = of.firstOrNull { it.fieldNumber == 3 }?.asString().orEmpty()
                            )
                        }
                        QuestionEntry(text, sortOptionsRecommendedFirst(rawOpts), multi)
                    }
                    return PendingInteraction.AskQuestion(
                        trajectoryId = trajectoryId,
                        stepIndex = stepIndex,
                        questions = qs,
                        sourceTrajectoryId = subTrajId,
                        sourceStepIndex = subStepIdx
                    )
                }
                4, 6, 7, 8, 9, 10, 13, 14, 15, 16, 17, 18, 23, 2, 11, 12 -> {
                    val mKey = when (f.fieldNumber) {
                        4 -> "deploy"
                        6 -> "openBrowserUrl"
                        7 -> "runExtensionCode"
                        8 -> "executeBrowserJavascript"
                        9 -> "captureBrowserScreenshot"
                        10 -> "clickBrowserPixel"
                        13 -> "browserAction"
                        14 -> "openBrowserSetup"
                        15 -> "confirmBrowserSetup"
                        16 -> "sendCommandInput"
                        17 -> "readUrlContent"
                        18 -> "mcp"
                        else -> "approvalInteraction"
                    }
                    return PendingInteraction.Approval(
                        trajectoryId = trajectoryId,
                        stepIndex = stepIndex,
                        description = bi("待确认操作 (Step #${stepIndex + 1})", "Pending confirmation (Step #${stepIndex + 1})"),
                        memberKey = mKey,
                        sourceTrajectoryId = subTrajId,
                        sourceStepIndex = subStepIdx
                    )
                }
            }
        }
        return null
    }

    private fun readProtoTimestampMs(bytes: ByteArray): Long {
        val fields = WireCodec.ProtoReader(bytes).readAll()
        val sec = fields.firstOrNull { it.fieldNumber == 1 }?.varint ?: return 0L
        val nanos = fields.firstOrNull { it.fieldNumber == 2 }?.varint ?: 0L
        return if (sec > 1_000_000_000L) sec * 1000L + nanos / 1_000_000L else 0L
    }

    private fun readProtoDurationSec(bytes: ByteArray): Int {
        val fields = WireCodec.ProtoReader(bytes).readAll()
        val sec = fields.firstOrNull { it.fieldNumber == 1 }?.varint?.toInt() ?: 0
        return sec.coerceAtLeast(0)
    }

    private fun readToolCallNameProto(bytes: ByteArray): String {
        val fields = WireCodec.ProtoReader(bytes).readAll()
        return fields.firstOrNull { it.fieldNumber == 2 }?.asString().orEmpty()
    }

    private fun readRunCommandOutputProto(bytes: ByteArray): String {
        val fields = WireCodec.ProtoReader(bytes).readAll()
        val full = fields.firstOrNull { it.fieldNumber == 1 }?.asString().orEmpty()
        if (full.isNotBlank()) return full
        return fields.firstOrNull { it.fieldNumber == 2 }?.asString().orEmpty()
    }

    private fun readActionSpecPathProto(bytes: ByteArray): String {
        val fields = WireCodec.ProtoReader(bytes).readAll()
        for (f in fields) {
            if (f.wireType == WireCodec.WIRE_BYTES) {
                val sub = WireCodec.ProtoReader(f.bytes).readAll()
                sub.firstOrNull { it.fieldNumber == 1 }?.asString()?.takeIf { it.isNotBlank() }?.let {
                    return it
                }
            }
        }
        return ""
    }

    private fun readErrorDetailsProto(bytes: ByteArray): String {
        val fields = WireCodec.ProtoReader(bytes).readAll()
        var userMsg = ""
        var shortErr = ""
        var fullErr = ""
        for (f in fields) {
            when (f.fieldNumber) {
                1 -> userMsg = f.asString()
                2 -> shortErr = f.asString()
                3 -> fullErr = f.asString()
            }
        }
        return userMsg.ifBlank { shortErr }.ifBlank { fullErr }
    }

    private fun decodeMediaProto(bytes: ByteArray): UserMediaAttachment? {
        if (bytes.isEmpty()) return null
        val fields = WireCodec.ProtoReader(bytes).readAll()
        var mimeType = ""
        var inlineBase64 = ""
        var description = ""
        var uri = ""
        var thumbnailBase64 = ""
        var displayName = ""
        var sourceUri = ""
        for (f in fields) {
            when (f.fieldNumber) {
                1 -> mimeType = f.asString()
                2 -> if (f.bytes.isNotEmpty()) inlineBase64 = WireCodec.b64Encode(f.bytes)
                4 -> description = f.asString()
                5 -> uri = f.asString()
                6 -> if (f.bytes.isNotEmpty()) thumbnailBase64 = WireCodec.b64Encode(f.bytes)
                9 -> displayName = f.asString()
                25 -> sourceUri = f.asString()
            }
        }
        if (inlineBase64.isBlank() && thumbnailBase64.isBlank() && uri.isBlank() &&
            sourceUri.isBlank() && displayName.isBlank() && description.isBlank()
        ) {
            return null
        }
        return UserMediaAttachment(
            mimeType = mimeType.ifBlank { "image/jpeg" },
            displayName = displayName,
            description = description,
            uri = uri,
            inlineBase64 = inlineBase64,
            thumbnailBase64 = thumbnailBase64,
            sourceUri = sourceUri
        )
    }

    private fun decodeImageDataProto(bytes: ByteArray): UserMediaAttachment? {
        if (bytes.isEmpty()) return null
        val fields = WireCodec.ProtoReader(bytes).readAll()
        var base64Data = ""
        var mimeType = ""
        var caption = ""
        var uri = ""
        for (f in fields) {
            when (f.fieldNumber) {
                1 -> base64Data = f.asString()
                2 -> mimeType = f.asString()
                3 -> caption = f.asString()
                4 -> uri = f.asString()
            }
        }
        if (base64Data.isBlank() && uri.isBlank() && caption.isBlank()) return null
        return UserMediaAttachment(
            mimeType = mimeType.ifBlank { "image/png" },
            description = caption,
            uri = uri,
            inlineBase64 = base64Data
        )
    }

    // -------------------------------------------------------------------------
    // Connect-JSON unary encoders/decoders
    // -------------------------------------------------------------------------

    fun encodeStartCascadeJson(workspaceUris: List<String> = emptyList()): String {
        return JSONObject().apply {
            put("source", "CORTEX_TRAJECTORY_SOURCE_CASCADE_CLIENT")
            if (workspaceUris.isNotEmpty()) {
                put("workspaceUris", JSONArray(workspaceUris))
            }
        }.toString()
    }

    fun encodeSendUserCascadeMessageJson(
        cascadeId: String,
        text: String,
        modelEnum: String?,
        clientMessageId: String? = null,
        attachments: List<PromptAttachment> = emptyList(),
        orchestratorOptions: OrchestratorOptions? = null,
        isOrchestratorModel: Boolean = modelEnum?.lowercase()?.let {
            it.contains("orchestrator") || it.contains("plan_execute")
        } == true
    ): String {
        val effectiveText = text.ifBlank {
            if (attachments.isNotEmpty()) "请查看附带的文件或图片内容。" else ""
        }
        val items = JSONArray().apply {
            if (effectiveText.isNotEmpty()) {
                put(JSONObject().apply { put("text", effectiveText) })
            }
            for (att in attachments) {
                val txt = att.inlineText
                if (txt != null) {
                    put(
                        JSONObject().apply {
                            put("text", "\n[附件文件: ${att.fileName}]\n```\n$txt\n```")
                        }
                    )
                }
            }
        }
        val mediaArray = JSONArray()
        for (att in attachments) {
            if (att.inlineText == null && att.base64Data.isNotBlank() && mediaArray.length() < 15) {
                // Server enforces: media[i] must not set uri; only inlineData is supported
                mediaArray.put(
                    JSONObject().apply {
                        put("mimeType", att.mimeType.ifBlank { "application/octet-stream" })
                        put("inlineData", att.base64Data)
                        if (att.fileName.isNotBlank()) put("description", att.fileName)
                    }
                )
            }
        }

        val includeOrchestratorConfig = orchestratorOptions != null &&
            (isOrchestratorModel || orchestratorOptions.hasCustomOverrides())

        val body = JSONObject().apply {
            put("cascadeId", cascadeId)
            put("items", items)
            if (mediaArray.length() > 0) {
                put("media", mediaArray)
            }
            if (!clientMessageId.isNullOrBlank()) {
                put("clientMessageId", clientMessageId)
            }
            if (!modelEnum.isNullOrBlank() || includeOrchestratorConfig) {
                val plannerCfg = JSONObject().apply {
                    if (!modelEnum.isNullOrBlank()) {
                        put("planModel", modelEnum)
                        put("requestedModel", JSONObject().put("model", modelEnum))
                    }
                    put("supportsLatexRendering", true)
                    if (includeOrchestratorConfig && orchestratorOptions != null) {
                        if (orchestratorOptions.executionModelEnum.isNotBlank()) {
                            put(
                                "planExecuteConfig",
                                JSONObject().put("executionModel", orchestratorOptions.executionModelEnum)
                            )
                        }
                        put(
                            "conversational",
                            JSONObject().apply {
                                put("agenticMode", orchestratorOptions.agenticMode && !orchestratorOptions.readOnlyPlanMode)
                                put(
                                    "plannerMode",
                                    if (orchestratorOptions.readOnlyPlanMode) {
                                        "CONVERSATIONAL_PLANNER_MODE_READ_ONLY"
                                    } else {
                                        "CONVERSATIONAL_PLANNER_MODE_DEFAULT"
                                    }
                                )
                            }
                        )
                        put("autonomous", orchestratorOptions.autonomous && !orchestratorOptions.readOnlyPlanMode)
                        if (orchestratorOptions.useAiCredits) {
                            put("useAiCredits", true)
                        }
                        if (orchestratorOptions.responseLanguage.isNotBlank()) {
                            put("responseLanguage", orchestratorOptions.responseLanguage)
                        }
                    }
                }
                put("cascadeConfig", JSONObject().apply {
                    put("plannerConfig", plannerCfg)
                })
            }
        }
        return body.toString()
    }

    fun encodeHandleInteractionWithCascadeJson(
        cascadeId: String,
        interaction: PendingInteraction,
        approve: Boolean,
        scope: String = "PERMISSION_SCOPE_ONCE",
        commandOverride: String? = null,
        selectedOptionId: String? = null,
        selectedOptionIds: List<String> = emptyList(),
        customResponse: String? = null
    ): String {
        val resolvedIds = when {
            selectedOptionIds.isNotEmpty() -> selectedOptionIds
            !selectedOptionId.isNullOrBlank() -> listOf(selectedOptionId)
            else -> emptyList()
        }
        val targetTrajectory = interaction.effectiveTargetCascadeId.ifBlank { cascadeId }
        val targetStepIdx = interaction.effectiveStepIndex
        val interactionJson = JSONObject().apply {
            put("trajectoryId", targetTrajectory)
            put("stepIndex", targetStepIdx)
            when (interaction) {
                is PendingInteraction.RunCommand -> {
                    val cmd = commandOverride?.takeIf { it.isNotBlank() } ?: interaction.proposedCommandLine
                    put("runCommand", JSONObject().apply {
                        put("confirm", approve)
                        put("proposedCommandLine", interaction.proposedCommandLine)
                        put("submittedCommandLine", cmd)
                    })
                }
                is PendingInteraction.FilePermission -> {
                    put("filePermission", JSONObject().apply {
                        put("allow", approve)
                        put("scope", scope)
                        put("absolutePathUri", interaction.absolutePathUri)
                    })
                }
                is PendingInteraction.Permission -> {
                    val shouldGrant = approve && !interaction.blockedPersist && interaction.persistPattern.isNotBlank() &&
                        (scope == "PERMISSION_SCOPE_CONVERSATION" || scope == "PERMISSION_SCOPE_GLOBAL")
                    put("permission", JSONObject().apply {
                        put("allow", approve)
                        put("scope", scope)
                        if (shouldGrant) {
                            put("grantPatterns", JSONArray().put(interaction.persistPattern))
                        }
                    })
                }
                is PendingInteraction.Approval -> {
                    val key = interaction.memberKey.ifBlank { "approvalInteraction" }
                    val confirmVal = if (key == "deploy") !approve else approve
                    put(key, JSONObject().apply {
                        put("confirm", confirmVal)
                    })
                }
                is PendingInteraction.AskQuestion -> {
                    val responses = JSONArray()
                    interaction.questions.forEach { q ->
                        responses.put(JSONObject().apply {
                            put("question", q.question)
                            put("skipped", !approve)
                            if (approve && resolvedIds.isNotEmpty()) {
                                val arr = JSONArray()
                                resolvedIds.forEach { arr.put(it) }
                                put("selectedOptionIds", arr)
                            }
                            if (approve && !customResponse.isNullOrBlank()) {
                                put("customResponse", customResponse)
                            }
                        })
                    }
                    put("askQuestion", JSONObject().apply {
                        put("responses", responses)
                        put("cancelled", !approve)
                    })
                }
            }
        }
        return JSONObject().apply {
            put("cascadeId", targetTrajectory)
            put("interaction", interactionJson)
        }.toString()
    }

    fun parseTrajectoriesJson(jsonStr: String, nowMs: Long = System.currentTimeMillis()): List<CascadeSummary> {
        val root = runCatching { JSONObject(jsonStr) }.getOrNull() ?: return emptyList()
        val list = ArrayList<CascadeSummary>()

        val mapObj = root.optJSONObject("trajectorySummaries")
            ?: root.optJSONObject("updates")
            ?: root.optJSONObject("summaries")
        if (mapObj != null) {
            val keys = mapObj.keys()
            while (keys.hasNext()) {
                val cid = keys.next()
                val v = mapObj.optJSONObject(cid) ?: continue
                parseSummaryEntry(cid, v, nowMs)?.let { list.add(it) }
            }
        }

        val arr = root.optJSONArray("summaries") ?: root.optJSONArray("trajectories")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val v = arr.optJSONObject(i) ?: continue
                val cid = v.optString("cascadeId", "").ifBlank { v.optString("conversationId", "") }
                if (cid.isNotBlank()) {
                    parseSummaryEntry(cid, v, nowMs)?.let { list.add(it) }
                }
            }
        }

        return sortSummaries(list)
    }

    data class JetboxSummariesDelta(
        val updates: List<CascadeSummary> = emptyList(),
        val deletes: List<String> = emptyList()
    )

    fun parseJetboxSummariesDeltaJson(
        jsonStr: String,
        nowMs: Long = System.currentTimeMillis()
    ): JetboxSummariesDelta {
        val root = runCatching { JSONObject(jsonStr) }.getOrNull() ?: return JetboxSummariesDelta()
        val updates = parseTrajectoriesJson(jsonStr, nowMs)
        val deletes = ArrayList<String>()
        root.optJSONArray("deletes")?.let { arr ->
            for (i in 0 until arr.length()) {
                val id = arr.optString(i, "").trim()
                if (id.isNotEmpty()) deletes.add(id)
            }
        }
        return JetboxSummariesDelta(updates = updates, deletes = deletes)
    }

    fun sortSummaries(items: List<CascadeSummary>): List<CascadeSummary> {
        return items.sortedWith(
            compareByDescending<CascadeSummary> { it.pinned }
                .thenByDescending { it.updatedAtMs }
                .thenByDescending { it.lastModifiedTime }
                .thenBy { it.cascadeId }
        )
    }

    private fun isHiddenSummary(obj: JSONObject): Boolean {
        val ann = obj.optJSONObject("annotations") ?: obj.optJSONObject("conversationAnnotations")
        val meta = obj.optJSONObject("trajectoryMetadata")
        val srcMeta = obj.optJSONObject("sourceMetadata") ?: obj.optJSONObject("source_metadata")
        val containers = listOfNotNull(obj, ann, meta, srcMeta)

        if (containers.any {
                it.optString("parentConversationId", "").isNotBlank() ||
                    it.optString("parentCascadeId", "").isNotBlank() ||
                    it.optBoolean("isBattleModeFork", false) ||
                    it.optBoolean("hideFromConversationList", false) ||
                    it.optBoolean("deleted", false) ||
                    it.optBoolean("isDeleted", false)
            }
        ) {
            return true
        }

        val source = (obj.optString("source", "") + " " + (meta?.optString("source", "") ?: "")).uppercase()
        if (source.contains("SIDE_QUESTION") || source.contains("COMMIT_MESSAGE_GENERATION")) {
            return true
        }
        return false
    }

    private fun parseSummaryEntry(
        cascadeId: String,
        v: JSONObject,
        nowMs: Long
    ): CascadeSummary? {
        if (isHiddenSummary(v)) return null
        val ann = v.optJSONObject("annotations") ?: v.optJSONObject("conversationAnnotations")
        val trajMeta = v.optJSONObject("trajectoryMetadata")

        val workspaces = ArrayList<String>()
        var branchName = ""
        v.optJSONArray("workspaces")?.let { arr ->
            for (i in 0 until arr.length()) {
                val ws = arr.optJSONObject(i)
                val uri = ws?.optString("workspaceFolderAbsoluteUri", "")
                    ?.ifBlank { ws.optString("workspaceUri", "") }
                    .orEmpty()
                val norm = ProjectUtils.normalizeWorkspacePath(uri)
                if (norm.isNotBlank() && !workspaces.contains(norm)) workspaces.add(norm)
                if (branchName.isBlank()) {
                    branchName = ws?.optString("gitBranch", "")
                        ?.ifBlank { ws.optString("branchName", "") }
                        .orEmpty()
                }
            }
        }
        if (workspaces.isEmpty()) {
            trajMeta?.optJSONArray("workspaceUris")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val norm = ProjectUtils.normalizeWorkspacePath(arr.optString(i, ""))
                    if (norm.isNotBlank() && !workspaces.contains(norm)) workspaces.add(norm)
                }
            }
        }

        val projectId = trajMeta?.optString("projectId", "")
            ?.ifBlank { trajMeta.optString("project_id", "") }
            ?.ifBlank { v.optString("projectId", "") }
            .orEmpty()
        val explicitProjName = ann?.optString("projectName", "")
            ?.ifBlank { v.optString("projectName", "") }
            .orEmpty()

        val firstUserPrompt = v.optJSONObject("firstUserInputStep")
            ?.let { extractPromptFromStepObj(it.optJSONObject("step") ?: it) }
            .orEmpty()
        val taskTitle = v.optJSONObject("latestTaskBoundaryStep")
            ?.optJSONObject("step")
            ?.optJSONObject("taskBoundary")
            ?.optString("taskName", "")
            .orEmpty()

        val title = listOf(
            ann?.optString("title", "").orEmpty(),
            ann?.optString("customTitle", "").orEmpty(),
            ann?.optString("summary", "").orEmpty(),
            v.optString("summary", ""),
            v.optString("title", ""),
            v.optString("displayName", ""),
            trajMeta?.optString("summary", "").orEmpty(),
            trajMeta?.optString("title", "").orEmpty(),
            firstUserPrompt,
            taskTitle
        ).map { it.trim().replace('\n', ' ') }
            .firstOrNull { it.isNotBlank() && !it.equals("Untitled", ignoreCase = true) }
            ?: (workspaces.firstOrNull()?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: bi("会话 ${cascadeId.take(6)}", "Session ${cascadeId.take(6)}"))

        val waitingArr = v.optJSONArray("waitingSteps")
        val waitingCount = waitingArr?.length() ?: v.optInt("waitingStepCount", 0)
        val firstWaiting = waitingArr?.optJSONObject(0)?.optJSONObject("step") ?: waitingArr?.optJSONObject(0)
        val pendingCmd = firstWaiting?.optJSONObject("runCommand")?.let { rc ->
            rc.optString("proposedCommandLine", "").ifBlank { rc.optString("commandLine", "") }
        }?.takeIf { it.isNotBlank() }
            ?: firstWaiting?.optJSONObject("metadata")?.optString("toolSummary", "").orEmpty()
        val pendingIdx = firstWaiting?.let { fw ->
            if (fw.has("stepIndex")) fw.optInt("stepIndex") else null
        }

        val lmt = v.optString("lastModifiedTime", "")
        val lut = v.optString("lastUserInputTime", "")
        val ct = v.optString("createdTime", "")
        val updatedAtMs = listOfNotNull(
            parseTimestampMs(v.opt("lastModifiedTime")),
            parseTimestampMs(v.opt("lastUserInputTime")),
            parseTimestampMs(v.opt("updatedAt")),
            parseTimestampMs(v.opt("createdTime")),
            parseTimestampMs(v.optJSONObject("latestNotifyUserStep")?.optJSONObject("step")?.optJSONObject("metadata")?.opt("createdAt"))
        ).maxOrNull() ?: 0L

        val pinned = v.optBoolean("isPinned", false) ||
            ann?.optBoolean("pinned", false) == true ||
            ann?.optBoolean("isPinned", false) == true
        val archived = v.optBoolean("isArchived", false) ||
            ann?.optBoolean("archived", false) == true ||
            ann?.optBoolean("isArchived", false) == true
        val isCloud = cascadeId.startsWith("v1/") ||
            v.optBoolean("isCloud", false) ||
            workspaces.any { it.startsWith("cloud://") }

        val lastUserIdx = when {
            v.has("lastUserInputStepIndex") -> v.optInt("lastUserInputStepIndex", -1).takeIf { it >= 0 }
            v.has("last_user_input_step_index") -> v.optInt("last_user_input_step_index", -1).takeIf { it >= 0 }
            else -> null
        }

        return CascadeSummary(
            cascadeId = cascadeId,
            trajectoryId = v.optString("trajectoryId", ""),
            title = title.take(96),
            status = CascadeRunStatus.fromWire(v.optString("status", "")),
            stepCount = v.optInt("stepCount", 0),
            workspaces = workspaces,
            lastModifiedTime = lmt.ifBlank { lut }.ifBlank { ct },
            waitingStepCount = waitingCount,
            updatedAtMs = updatedAtMs,
            pinned = pinned,
            archived = archived,
            branchName = branchName,
            relativeTimeLabel = formatRelativeTime(updatedAtMs, nowMs),
            isCloud = isCloud,
            pendingCommandPreview = pendingCmd,
            pendingStepIndex = pendingIdx,
            lastUserInputStepIndex = lastUserIdx,
            projectId = projectId,
            projectName = explicitProjName
        )
    }

    private fun extractPromptFromStepObj(stepObj: JSONObject): String {
        val ui = stepObj.optJSONObject("userInput") ?: return ""
        val items = ui.optJSONArray("items")
        if (items != null) {
            val sb = StringBuilder()
            for (i in 0 until items.length()) {
                sb.append(items.optJSONObject(i)?.optString("text", "").orEmpty())
            }
            if (sb.isNotEmpty()) return sb.toString()
        }
        return ui.optString("userResponse", "").ifBlank { ui.optString("query", "") }
    }

    fun parseTimestampMs(raw: Any?): Long? {
        return when (raw) {
            null, JSONObject.NULL -> null
            is Number -> {
                val n = raw.toLong()
                when {
                    n > 1_000_000_000_000L -> n
                    n > 1_000_000_000L -> n * 1000L
                    else -> null
                }
            }
            is JSONObject -> {
                val sec = raw.optString("seconds", "").toLongOrNull() ?: raw.optLong("seconds", 0L)
                val nanos = raw.optLong("nanos", 0L)
                if (sec > 1_000_000_000L) sec * 1000L + nanos / 1_000_000L else null
            }
            is String -> {
                val t = raw.trim()
                if (t.isEmpty()) return null
                t.toLongOrNull()?.let { n ->
                    return if (n > 1_000_000_000_000L) n else if (n > 1_000_000_000L) n * 1000L else null
                }
                runCatching { Instant.parse(t).toEpochMilli() }.getOrNull()
            }
            else -> null
        }
    }

    private fun bi(zh: String, en: String): String =
        if (com.agyclient.app.i18n.AppI18n.isEnglish) en else zh

    internal fun formatRelativeTime(epochMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        if (epochMs <= 1_000_000_000_000L) return ""
        val sec = ((nowMs - epochMs) / 1000L).coerceAtLeast(0L)
        return when {
            sec < 60L -> bi("刚刚", "Just now")
            sec < 3600L -> bi("${sec / 60L}分钟前", "${sec / 60L}m ago")
            sec < 86400L -> bi("${sec / 3600L}小时前", "${sec / 3600L}h ago")
            sec < 86400L * 30L -> bi("${sec / 86400L}天前", "${sec / 86400L}d ago")
            else -> ""
        }
    }

    fun parseModelConfigDataJson(jsonStr: String): List<ModelOption> {
        val root = JSONObject(jsonStr)
        val cfgArr = root.optJSONArray("clientModelConfigs") ?: return emptyList()

        // 1. Parse clientModelSorts -> groupName per label
        val labelToSortGroup = HashMap<String, String>()
        val sortArr = root.optJSONArray("clientModelSorts") ?: root.optJSONArray("client_model_sorts")
        if (sortArr != null && sortArr.length() > 0) {
            val primarySort = sortArr.optJSONObject(0)
            val groups = primarySort?.optJSONArray("groups")
            if (groups != null) {
                for (gIdx in 0 until groups.length()) {
                    val gObj = groups.optJSONObject(gIdx) ?: continue
                    val gName = gObj.optString("groupName", gObj.optString("group_name", "")).trim()
                    val mLabels = gObj.optJSONArray("modelLabels") ?: gObj.optJSONArray("model_labels") ?: continue
                    for (mIdx in 0 until mLabels.length()) {
                        val mLabel = mLabels.optString(mIdx, "").trim()
                        if (mLabel.isNotBlank() && gName.isNotBlank()) {
                            labelToSortGroup[mLabel.lowercase()] = gName
                        }
                    }
                }
            }
        }

        // 2. Parse groupedModels -> exact baseModelName & thinkingDisplayName per variant label/id
        data class GroupedVariantHint(
            val baseModelName: String,
            val thinkingDisplayName: String,
            val isDefaultThinking: Boolean
        )
        val variantHintsByLabel = HashMap<String, GroupedVariantHint>()
        val variantHintsById = HashMap<String, GroupedVariantHint>()
        val groupedObj = root.optJSONObject("groupedModels") ?: root.optJSONObject("grouped_models")
        if (groupedObj != null) {
            val keys = groupedObj.keys()
            while (keys.hasNext()) {
                val baseId = keys.next()
                val vList = groupedObj.optJSONObject(baseId) ?: continue
                val displayBase = vList.optString("displayName", vList.optString("display_name", "")).trim()
                val defaultSuffix = vList.optString("defaultThinkingSuffix", vList.optString("default_thinking_suffix", "")).trim()
                val levels = vList.optJSONArray("supportedThinkingLevels") ?: vList.optJSONArray("supported_thinking_levels")
                if (displayBase.isNotBlank() && levels != null && levels.length() > 0) {
                    for (lIdx in 0 until levels.length()) {
                        val lvl = levels.optJSONObject(lIdx) ?: continue
                        val tSuffix = lvl.optString("thinkingSuffix", lvl.optString("thinking_suffix", "")).trim()
                        val tName = lvl.optString("thinkingDisplayName", lvl.optString("thinking_display_name", "")).trim()
                            .ifBlank { tSuffix.trim('(', ')', ' ') }
                        val isDef = defaultSuffix.isNotBlank() && tSuffix.equals(defaultSuffix, ignoreCase = true)
                        val hint = GroupedVariantHint(displayBase, tName, isDef)
                        if (tSuffix.isNotBlank()) {
                            val candidateLabel = if (tSuffix.startsWith("(") || tSuffix.startsWith(" ")) {
                                "$displayBase $tSuffix".replace("  ", " ").trim()
                            } else {
                                "$displayBase ($tSuffix)"
                            }
                            variantHintsByLabel[candidateLabel.lowercase()] = hint
                            variantHintsByLabel["${displayBase.lowercase()} (${tName.lowercase()})"] = hint
                            variantHintsById["${baseId.lowercase()}_${tSuffix.lowercase()}"] = hint
                        } else {
                            variantHintsByLabel[displayBase.lowercase()] = hint
                            variantHintsById[baseId.lowercase()] = hint
                        }
                    }
                } else if (displayBase.isNotBlank()) {
                    val hint = GroupedVariantHint(displayBase, "", true)
                    variantHintsByLabel[displayBase.lowercase()] = hint
                    variantHintsById[baseId.lowercase()] = hint
                }
            }
        }

        val result = ArrayList<ModelOption>(cfgArr.length())
        for (i in 0 until cfgArr.length()) {
            val item = cfgArr.optJSONObject(i) ?: continue
            if (item.optBoolean("disabled", false)) continue
            val label = item.optString("label", "")
            val moa = item.optJSONObject("modelOrAlias")
            val modelEnum = moa?.optString("model", "").orEmpty()
            val modelId = item.optString("modelId", "").ifBlank { modelEnum }
            if (label.isBlank() && modelEnum.isBlank()) continue
            val quota = item.optJSONObject("quotaInfo") ?: item.optJSONObject("quota_info")
            val resetIso = normalizeResetTimestamp(quota?.opt("resetTime") ?: quota?.opt("reset_time"))
            val remaining = when {
                quota != null && quota.has("remainingFraction") ->
                    quota.optDouble("remainingFraction").takeIf { !it.isNaN() }
                quota != null && quota.has("remaining_fraction") ->
                    quota.optDouble("remaining_fraction").takeIf { !it.isNaN() }
                quota != null && resetIso.isNotBlank() -> 0.0
                else -> null
            }
            val multiplier = if (item.has("creditMultiplier") || item.has("credit_multiplier")) {
                item.optDouble("creditMultiplier", item.optDouble("credit_multiplier", Double.NaN))
                    .takeIf { !it.isNaN() && it > 0.0 }
            } else null
            val hint = variantHintsByLabel[label.trim().lowercase()]
                ?: variantHintsById[modelId.trim().lowercase()]
                ?: variantHintsById[modelEnum.trim().lowercase()]
            val sortGroup = labelToSortGroup[label.trim().lowercase()].orEmpty()
            result.add(
                ModelOption(
                    id = modelId,
                    label = label.ifBlank { modelEnum },
                    modelEnum = modelEnum,
                    description = item.optString("tagDescription", "").ifBlank { item.optString("description", "") },
                    remainingFraction = remaining,
                    resetTime = resetIso,
                    isRecommended = item.optBoolean("isRecommended", false),
                    isPremium = item.optBoolean("isPremium", false),
                    supportsImages = item.optBoolean("supportsImages", false),
                    creditMultiplier = multiplier,
                    sortGroupName = sortGroup,
                    baseModelName = hint?.baseModelName.orEmpty(),
                    thinkingLevelLabel = hint?.thinkingDisplayName.orEmpty(),
                    isDefaultThinking = hint?.isDefaultThinking ?: false
                )
            )
        }
        return result
    }

    fun parseFetchAvailableModelsQuotaMap(jsonStr: String): Map<String, Pair<Double?, String>> {
        val root = runCatching { JSONObject(jsonStr) }.getOrNull() ?: return emptyMap()
        val inner = root.optJSONObject("response") ?: root
        val modelsObj = inner.optJSONObject("models") ?: return emptyMap()
        val out = LinkedHashMap<String, Pair<Double?, String>>()
        val keys = modelsObj.keys()
        while (keys.hasNext()) {
            val id = keys.next()
            val details = modelsObj.optJSONObject(id) ?: continue
            val quota = details.optJSONObject("quotaInfo") ?: details.optJSONObject("quota_info") ?: continue
            val resetIso = normalizeResetTimestamp(quota.opt("resetTime") ?: quota.opt("reset_time"))
            val frac = when {
                quota.has("remainingFraction") -> quota.optDouble("remainingFraction").takeIf { !it.isNaN() }
                quota.has("remaining_fraction") -> quota.optDouble("remaining_fraction").takeIf { !it.isNaN() }
                resetIso.isNotBlank() -> 0.0
                else -> null
            }
            val pair = frac to resetIso
            if (id.isNotBlank()) out[id.trim().lowercase()] = pair
            val dName = details.optString("displayName", details.optString("display_name", "")).trim()
            if (dName.isNotBlank()) out[dName.lowercase()] = pair
            val enumVal = details.optString("model", "").trim()
            if (enumVal.isNotBlank()) out[enumVal.lowercase()] = pair
        }
        return out
    }

    private fun normalizeResetTimestamp(raw: Any?): String {
        return when (raw) {
            is String -> raw.trim()
            else -> parseTimestampMs(raw)?.let { Instant.ofEpochMilli(it).toString() }.orEmpty()
        }
    }

    fun parseUserQuotaSummaryJson(jsonStr: String): UsageSnapshot {
        val root = runCatching { JSONObject(jsonStr) }.getOrNull() ?: return UsageSnapshot()
        val summary = root.optJSONObject("summary") ?: root.optJSONObject("response") ?: root
        val inner = summary.optJSONObject("response") ?: summary
        val buckets = ArrayList<QuotaBucketItem>()
        val seen = HashSet<String>()

        fun addBucketObj(b: JSONObject, prefixLabel: String = "") {
            if (b.optBoolean("disabled", false)) return
            val modelFallback = b.optString("modelId", b.optString("model_id", "")).trim()
            val bid = b.optString("bucketId", b.optString("bucket_id", "")).ifBlank { modelFallback }
            val display = b.optString("displayName", b.optString("display_name", "")).ifBlank {
                b.optString("description", "")
            }.ifBlank { modelFallback }.ifBlank { bid }
            val fullLabel = if (prefixLabel.isNotBlank() && display.isNotBlank() && !display.equals(prefixLabel, true)) {
                "$prefixLabel · $display"
            } else {
                display.ifBlank { prefixLabel }
            }
            val window = b.optString("window", b.optString("windowDuration", b.optString("window_duration", "")))
            val resetIso = normalizeResetTimestamp(b.opt("resetTime") ?: b.opt("reset_time"))
            if (fullLabel.isBlank() && bid.isBlank()) return
            val key = "${prefixLabel.lowercase()}::${bid.ifBlank { fullLabel }.lowercase()}::${window.lowercase()}::${fullLabel.lowercase()}"
            if (!seen.add(key)) return
            val remAmount = readJsonLong(b, "remainingAmount", "remaining_amount")
            val frac = when {
                b.has("remainingFraction") -> b.optDouble("remainingFraction")
                b.has("remaining_fraction") -> b.optDouble("remaining_fraction")
                remAmount == null && resetIso.isNotBlank() -> 0.0
                else -> Double.NaN
            }.takeIf { !it.isNaN() }
            buckets.add(
                QuotaBucketItem(
                    id = bid.ifBlank { key },
                    label = fullLabel.ifBlank { bid },
                    remainingFraction = frac,
                    remainingAmount = remAmount,
                    resetTime = resetIso,
                    windowLabel = window
                )
            )
        }

        val topBuckets = inner.optJSONArray("buckets") ?: summary.optJSONArray("buckets")
        if (topBuckets != null) {
            for (i in 0 until topBuckets.length()) {
                topBuckets.optJSONObject(i)?.let { addBucketObj(it) }
            }
        }
        val groups = inner.optJSONArray("groups") ?: summary.optJSONArray("groups")
        if (groups != null) {
            for (i in 0 until groups.length()) {
                val g = groups.optJSONObject(i) ?: continue
                val gName = g.optString("displayName", g.optString("display_name", ""))
                val gBuckets = g.optJSONArray("buckets") ?: continue
                for (j in 0 until gBuckets.length()) {
                    gBuckets.optJSONObject(j)?.let { addBucketObj(it, gName) }
                }
            }
        }
        val desc = inner.optString("description", "").ifBlank { summary.optString("description", "") }
        return UsageSnapshot(
            quotaSummaryDescription = desc,
            quotaBuckets = buckets
        )
    }

    fun parseLoadCodeAssistJson(jsonStr: String): UsageSnapshot {
        val root = runCatching { JSONObject(jsonStr) }.getOrNull() ?: return UsageSnapshot()
        val resp = root.optJSONObject("response") ?: root
        val tier = resp.optJSONObject("currentTier") ?: resp.optJSONObject("current_tier")
        val planName = tier?.optString("name", "")?.takeIf { it.isNotBlank() }
            ?: tier?.optString("description", "").orEmpty()
        var creditsSum: Long? = null
        val creditsArr = tier?.optJSONArray("availableCredits") ?: tier?.optJSONArray("available_credits")
        if (creditsArr != null && creditsArr.length() > 0) {
            var sum = 0L
            for (i in 0 until creditsArr.length()) {
                val c = creditsArr.optJSONObject(i) ?: continue
                sum += readJsonLong(c, "creditAmount", "credit_amount") ?: 0L
            }
            creditsSum = sum
        }
        val rawProj = resp.opt("cloudaicompanionProject") ?: resp.opt("cloudaicompanion_project")
        val projStr = when (rawProj) {
            is String -> rawProj.trim()
            is JSONObject -> rawProj.optString("id", rawProj.optString("projectId", "")).trim()
            else -> ""
        }
        return UsageSnapshot(
            planName = planName,
            availableCredits = creditsSum,
            cloudAiCompanionProject = projStr
        )
    }

    fun mergeAccountUsageSnapshots(quota: UsageSnapshot?, codeAssist: UsageSnapshot?): UsageSnapshot {
        val q = quota ?: UsageSnapshot()
        val c = codeAssist ?: UsageSnapshot()
        return UsageSnapshot(
            planName = c.planName.ifBlank { q.planName },
            availableCredits = c.availableCredits ?: q.availableCredits,
            quotaSummaryDescription = q.quotaSummaryDescription.ifBlank { c.quotaSummaryDescription },
            quotaBuckets = if (q.quotaBuckets.isNotEmpty()) q.quotaBuckets else c.quotaBuckets,
            cloudAiCompanionProject = c.cloudAiCompanionProject.ifBlank { q.cloudAiCompanionProject },
            quotaFetchNote = q.quotaFetchNote.ifBlank { c.quotaFetchNote }
        )
    }

    fun parseWorkspaceInfosJson(jsonStr: String): List<String> {
        val root = JSONObject(jsonStr)
        val out = ArrayList<String>()
        (root.optJSONArray("workspaceInfos") ?: root.optJSONArray("workspaces"))?.let { arr ->
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i)
                val uri = obj?.optString("workspaceUri", "")
                    ?.ifBlank { obj.optString("workspaceFolderAbsoluteUri", "") }
                    .orEmpty()
                if (uri.isNotBlank()) out.add(uri)
            }
        }
        if (out.isEmpty()) {
            root.optString("homeDirUri", "").takeIf { it.isNotBlank() }?.let { out.add(it) }
        }
        return out
    }

    fun parseSearchConversationsJson(
        jsonStr: String,
        nowMs: Long = System.currentTimeMillis()
    ): List<CascadeSummary> {
        val root = runCatching { JSONObject(jsonStr) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray("results") ?: return emptyList()
        val out = ArrayList<CascadeSummary>(arr.length())
        for (i in 0 until arr.length()) {
            val r = arr.optJSONObject(i) ?: continue
            val cid = r.optString("cascadeId", r.optString("cascade_id", "")).trim()
            if (cid.isEmpty()) continue
            val title = r.optString("title", "").trim()
                .ifBlank { r.optString("snippet", "").trim().replace('\n', ' ').take(64) }
                .ifBlank { bi("会话 ${cid.take(6)}", "Session ${cid.take(6)}") }
            val wsRaw = r.optString("workspaceName", r.optString("workspace_name", "")).trim()
            val wsNorm = ProjectUtils.normalizeWorkspacePath(wsRaw)
            val lmt = r.optString("lastModifiedTime", r.optString("last_modified_time", ""))
            val updatedAtMs = parseTimestampMs(r.opt("lastModifiedTime") ?: r.opt("last_modified_time")) ?: 0L
            val archived = r.optBoolean("archived", false)
            val needsAttention = r.optBoolean("needsAttention", r.optBoolean("needs_attention", false))
            val isFolderLike = wsNorm.contains('/') || wsNorm.contains('\\') || wsRaw.startsWith("file://", true)
            out.add(
                CascadeSummary(
                    cascadeId = cid,
                    title = title.take(96),
                    status = CascadeRunStatus.IDLE,
                    workspaces = if (isFolderLike && wsNorm.isNotBlank()) listOf(wsNorm) else emptyList(),
                    lastModifiedTime = lmt,
                    waitingStepCount = if (needsAttention) 1 else 0,
                    updatedAtMs = updatedAtMs,
                    archived = archived,
                    relativeTimeLabel = formatRelativeTime(updatedAtMs, nowMs),
                    isCloud = cid.startsWith("v1/"),
                    projectName = if (!isFolderLike && wsRaw.isNotBlank()) wsRaw else ProjectUtils.displayFolderName(wsNorm)
                )
            )
        }
        return sortSummaries(out)
    }

    fun parseListProjectIdsJson(jsonStr: String): List<String> {
        val root = runCatching { JSONObject(jsonStr) }.getOrNull() ?: return emptyList()
        val ids = ArrayList<String>()
        root.optJSONArray("projectIds")?.let { arr ->
            for (i in 0 until arr.length()) {
                val id = arr.optString(i, "").trim()
                if (id.isNotEmpty()) ids.add(id)
            }
        }
        root.optJSONArray("projects")?.let { arr ->
            for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i)
                val id = p?.optString("id", "").orEmpty().trim()
                if (id.isNotEmpty() && !ids.contains(id)) ids.add(id)
            }
        }
        return ids
    }

    fun parseReadProjectsJson(jsonStr: String): List<ProjectItem> {
        val root = runCatching { JSONObject(jsonStr) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray("projects") ?: return emptyList()
        val out = ArrayList<ProjectItem>(arr.length())
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            val id = p.optString("id", "").trim()
            if (id.isEmpty()) continue
            val convIds = LinkedHashSet<String>()
            val convArr = (p.optJSONObject("projectConversations") ?: p.optJSONObject("project_conversations"))
                ?.optJSONArray("conversations")
            if (convArr != null) {
                for (j in 0 until convArr.length()) {
                    val cObj = convArr.optJSONObject(j)
                    val cid = cObj?.optString("conversationId", cObj.optString("conversation_id", "")).orEmpty().trim()
                    if (cid.isNotEmpty()) convIds.add(cid)
                }
            }
            var rawUri = ""
            fun scanResources(resObj: JSONObject?) {
                val rArr = resObj?.optJSONArray("resources") ?: return
                for (k in 0 until rArr.length()) {
                    val r = rArr.optJSONObject(k) ?: continue
                    val cand = r.optString("folderUri", r.optString("folder_uri", ""))
                        .ifBlank { (r.optJSONObject("gitFolder") ?: r.optJSONObject("git_folder"))?.optString("folderUri", "").orEmpty() }
                        .ifBlank { (r.optJSONObject("remoteResource") ?: r.optJSONObject("remote_resource"))?.optString("url", "").orEmpty() }
                    if (cand.isNotBlank()) {
                        rawUri = cand
                        return
                    }
                }
            }
            scanResources(p.optJSONObject("projectResources") ?: p.optJSONObject("project_resources"))
            if (rawUri.isBlank()) {
                val envObj = p.optJSONObject("environments")
                val envArr = envObj?.optJSONArray("environments") ?: p.optJSONArray("environments")
                if (envArr != null) {
                    for (eIdx in 0 until envArr.length()) {
                        val env = envArr.optJSONObject(eIdx) ?: continue
                        scanResources(env.optJSONObject("resources"))
                        if (rawUri.isNotBlank()) break
                    }
                }
            }
            val normPath = ProjectUtils.normalizeWorkspacePath(rawUri)
            val displayName = p.optString("name", "").trim()
                .ifBlank { ProjectUtils.displayFolderName(normPath) }
                .ifBlank { id }
            out.add(
                ProjectItem(
                    id = id,
                    name = displayName,
                    workspaceUri = rawUri.ifBlank { ProjectUtils.toFileUri(normPath) },
                    workspacePath = normPath,
                    archived = p.optBoolean("archived", false),
                    conversationIds = convIds
                )
            )
        }
        return out
    }

    fun mergeSummariesWithProjects(
        summaries: List<CascadeSummary>,
        projects: List<ProjectItem>,
        activeWorkspaces: List<String> = emptyList()
    ): List<CascadeSummary> {
        if (summaries.isEmpty()) return emptyList()
        val byConvId = HashMap<String, ProjectItem>()
        val byPath = HashMap<String, ProjectItem>()
        val byId = HashMap<String, ProjectItem>()
        for (p in projects) {
            byId[p.id] = p
            p.conversationIds.forEach { cid -> byConvId[cid] = p }
            if (p.workspacePath.isNotBlank()) {
                byPath[p.workspacePath.lowercase()] = p
            }
        }
        val activeNorm = activeWorkspaces.map { ProjectUtils.normalizeWorkspacePath(it) }.filter { it.isNotBlank() }
        val enriched = summaries.map { s ->
            val matched = byConvId[s.cascadeId]
                ?: s.projectId.takeIf { it.isNotBlank() }?.let { byId[it] }
                ?: s.workspaces.firstNotNullOfOrNull { w ->
                    val norm = ProjectUtils.normalizeWorkspacePath(w)
                    byPath[norm.lowercase()]
                }
            val nextWs = if (s.workspaces.isNotEmpty()) {
                s.workspaces.map { ProjectUtils.normalizeWorkspacePath(it) }.filter { it.isNotBlank() }.distinct()
            } else if (matched?.workspacePath?.isNotBlank() == true) {
                listOf(matched.workspacePath)
            } else if (matched == null && s.projectName.isNotBlank()) {
                val activeMatch = activeNorm.firstOrNull {
                    ProjectUtils.displayFolderName(it).equals(s.projectName, ignoreCase = true)
                }
                if (activeMatch != null) listOf(activeMatch) else emptyList()
            } else {
                emptyList()
            }
            s.copy(
                workspaces = nextWs,
                projectId = s.projectId.ifBlank { matched?.id.orEmpty() },
                projectName = s.projectName.ifBlank { matched?.name.orEmpty() }
            )
        }
        return sortSummaries(enriched)
    }

    fun parseCascadeTrajectoryStepsJson(
        jsonStr: String,
        trajectoryId: String = "",
        offset: Int = 0
    ): List<CascadeStepItem> {
        val root = JSONObject(jsonStr)
        val stepsArr = root.optJSONArray("steps")
            ?: root.optJSONObject("trajectory")?.optJSONArray("steps")
            ?: return emptyList()
        val tid = trajectoryId.ifBlank { root.optJSONObject("trajectory")?.optString("trajectoryId", "").orEmpty() }
        val result = ArrayList<CascadeStepItem>(stepsArr.length())
        for (i in 0 until stepsArr.length()) {
            val s = stepsArr.optJSONObject(i) ?: continue
            result.add(parseStepJson(offset + i, tid, s))
        }
        return result
    }

    fun parseStepJson(index: Int, trajectoryId: String, s: JSONObject): CascadeStepItem {
        val typeStr = s.optString("type", "")
        var kind = mapStepTypeWire(typeStr)
        val status = StepStatus.fromWire(s.optString("status", ""))
        val meta = s.optJSONObject("metadata")
        val subTrajId = s.optString("sourceTrajectoryId", "").ifBlank { s.optString("source_trajectory_id", "") }
        val subStepIdx = when {
            s.has("sourceStepIndex") -> s.optInt("sourceStepIndex")
            s.has("source_step_index") -> s.optInt("source_step_index")
            else -> null
        }
        var clientMsgId = meta?.optString("clientMessageId", "")
            ?.ifBlank { s.optString("clientMessageId", "") }
            .orEmpty()

        var title = meta?.optString("toolSummary", "").orEmpty()
        var userText = ""
        var thinkingText = ""
        var responseText = ""
        var toolName = meta?.optJSONObject("toolCall")?.optString("name", "").orEmpty()
        var cmdLine = ""
        var cmdOut = ""
        var exitCode: Int? = null
        var filePath = ""
        var detailText = ""
        var errorText = ""
        val createdAtMs = parseTimestampMs(meta?.opt("createdAt")) ?: 0L
        var thinkDurSec = 0
        var additions = 0
        var deletions = 0
        val artifactUris = ArrayList<String>()
        val userMedia = ArrayList<UserMediaAttachment>()

        (s.optJSONObject("userInput") ?: s.optJSONObject("user_input"))?.let { ui ->
            val items = ui.optJSONArray("items")
            val sb = StringBuilder()
            if (items != null) {
                for (i in 0 until items.length()) {
                    sb.append(items.optJSONObject(i)?.optString("text", "").orEmpty())
                }
            }
            userText = sb.toString()
                .ifBlank { ui.optString("userResponse", "").ifBlank { ui.optString("user_response", "") } }
                .ifBlank { ui.optString("query", "") }
            if (clientMsgId.isBlank()) {
                clientMsgId = ui.optString("clientMessageId", "").ifBlank { ui.optString("client_message_id", "") }
            }
            val mediaArr = ui.optJSONArray("media")
            if (mediaArr != null) {
                for (i in 0 until mediaArr.length()) {
                    val m = mediaArr.optJSONObject(i) ?: continue
                    val mime = m.optString("mimeType", "").ifBlank { m.optString("mime_type", "") }
                    val inlineB64 = m.optString("inlineData", "")
                        .ifBlank { m.optString("inline_data", "") }
                        .ifBlank { m.optString("data", "") }
                    val thumbB64 = m.optString("thumbnail", "")
                    val desc = m.optString("description", "")
                    val uri = m.optString("uri", "")
                    val disp = m.optString("displayName", "").ifBlank { m.optString("display_name", "") }
                    val srcUri = m.optString("sourceUri", "").ifBlank { m.optString("source_uri", "") }
                    if (inlineB64.isNotBlank() || thumbB64.isNotBlank() || uri.isNotBlank() ||
                        srcUri.isNotBlank() || disp.isNotBlank() || desc.isNotBlank()
                    ) {
                        userMedia.add(
                            UserMediaAttachment(
                                mimeType = mime.ifBlank { "image/jpeg" },
                                displayName = disp,
                                description = desc,
                                uri = uri,
                                inlineBase64 = inlineB64,
                                thumbnailBase64 = thumbB64,
                                sourceUri = srcUri
                            )
                        )
                    }
                }
            }
            val imgsArr = ui.optJSONArray("images")
            if (imgsArr != null) {
                for (i in 0 until imgsArr.length()) {
                    val img = imgsArr.optJSONObject(i) ?: continue
                    val b64 = img.optString("base64Data", "").ifBlank { img.optString("base64_data", "") }
                    val mime = img.optString("mimeType", "").ifBlank { img.optString("mime_type", "") }
                    val caption = img.optString("caption", "")
                    val uri = img.optString("uri", "")
                    if (b64.isNotBlank() || uri.isNotBlank() || caption.isNotBlank()) {
                        userMedia.add(
                            UserMediaAttachment(
                                mimeType = mime.ifBlank { "image/png" },
                                description = caption,
                                uri = uri,
                                inlineBase64 = b64
                            )
                        )
                    }
                }
            }
        }

        s.optJSONObject("plannerResponse")?.let { pr ->
            responseText = pr.optString("modifiedResponse", "").ifBlank { pr.optString("response", "") }
            thinkingText = pr.optString("thinking", "").ifBlank { pr.optString("rawThinking", "") }
            val td = pr.optString("thinkingDuration", "")
            if (td.endsWith("s")) {
                td.removeSuffix("s").toDoubleOrNull()?.let { thinkDurSec = it.toInt().coerceAtLeast(1) }
            }
            if (toolName.isBlank()) {
                toolName = pr.optJSONArray("toolCalls")?.optJSONObject(0)?.optString("name", "").orEmpty()
            }
        }

        s.optJSONObject("runCommand")?.let { rc ->
            cmdLine = rc.optString("commandLine", "")
                .ifBlank { rc.optString("proposedCommandLine", "") }
                .ifBlank { rc.optString("command", "") }
            filePath = rc.optString("cwd", "")
            val comb = rc.optJSONObject("combinedOutput")?.optString("full", "")
                ?: rc.optJSONObject("combinedOutputSnapshot")?.optString("full", "")
            val stdout = rc.optString("stdout", "")
            val stderr = rc.optString("stderr", "")
            cmdOut = comb?.takeIf { it.isNotBlank() } ?: listOf(stdout, stderr).filter { it.isNotBlank() }.joinToString("\n")
            if (rc.has("exitCode")) exitCode = rc.optInt("exitCode")
        }

        s.optJSONObject("viewFile")?.let { vf ->
            filePath = vf.optString("absolutePathUri", "")
            detailText = vf.optString("content", "").take(1000)
        }
        s.optJSONObject("viewCodeItem")?.let { vc ->
            filePath = vc.optString("absolutePathUri", "").ifBlank { vc.optString("filePath", "") }
            detailText = vc.optString("nodePaths", "").ifBlank { vc.optString("item", "") }
        }
        s.optJSONObject("writeToFile")?.let { wf ->
            if (kind == StepKind.CHECKPOINT || kind == StepKind.OTHER) kind = StepKind.WRITE_FILE
            filePath = wf.optString("targetFileUri", "")
            if (filePath.isNotBlank()) artifactUris.add(filePath)
            val arr = wf.optJSONArray("codeContent")
            if (arr != null) {
                detailText = (0 until arr.length()).joinToString("\n") { arr.optString(it, "") }.take(1200)
            }
        }
        s.optJSONObject("generateImage")?.let { gi ->
            val imgUri = gi.optString("imageUri", "").ifBlank { gi.optString("image_uri", "") }
            if (imgUri.isNotBlank()) {
                if (filePath.isBlank()) filePath = imgUri
                artifactUris.add(imgUri)
            }
            val arr = gi.optJSONArray("imagePaths") ?: gi.optJSONArray("image_paths")
            if (arr != null) {
                for (k in 0 until arr.length()) {
                    val p = arr.optString(k, "").trim()
                    if (p.isNotBlank()) {
                        if (filePath.isBlank()) filePath = p
                        artifactUris.add(p)
                    }
                }
            }
            val name = gi.optString("imageName", "").ifBlank { gi.optString("image_name", "") }
            val prompt = gi.optString("prompt", "")
            if (name.isNotBlank() && title.isBlank()) title = name
            if (prompt.isNotBlank() && detailText.isBlank()) detailText = prompt.take(300)
        }
        s.optJSONObject("codeAction")?.let { ca ->
            val spec = ca.optJSONObject("actionSpec")
            val createPath = spec?.optJSONObject("createFile")?.optString("path", "")
            val sedPath = spec?.optJSONObject("sed")?.optString("path", "")
            val replacePath = spec?.optJSONObject("replaceFile")?.optString("path", "")
            filePath = listOfNotNull(createPath, sedPath, replacePath).firstOrNull { it.isNotBlank() }.orEmpty()
            title = ca.optString("description", "").ifBlank { title }
            detailText = ca.optString("codeInstruction", "").ifBlank { detailText }
            ca.optJSONObject("diffStats")?.let { ds ->
                additions = ds.optInt("addedLines", ds.optInt("additions", 0))
                deletions = ds.optInt("removedLines", ds.optInt("deletions", 0))
            }
        }
        s.optJSONObject("listDirectory")?.let { filePath = it.optString("directoryPathUri", "") }
        s.optJSONObject("grepSearch")?.let {
            filePath = it.optString("searchPathUri", "")
            detailText = it.optString("query", "")
        }
        s.optJSONObject("find")?.let {
            filePath = it.optString("searchDirectory", "")
            detailText = it.optString("pattern", "")
        }
        s.optJSONObject("readUrlContent")?.let { ru ->
            filePath = ru.optString("url", "")
            detailText = ru.optString("title", "").ifBlank { ru.optString("content", "").take(400) }
        }
        s.optJSONObject("searchWeb")?.let { sw ->
            detailText = sw.optString("query", "")
        }
        s.optJSONObject("mcpTool")?.let { mcp ->
            val srv = mcp.optString("serverName", "")
            val tn = mcp.optJSONObject("toolCall")?.optString("name", "").orEmpty()
            toolName = listOf(srv, tn).filter { it.isNotBlank() }.joinToString("/")
            detailText = mcp.optString("resultString", "").ifBlank { mcp.optString("progressMessage", "") }.take(800)
        }
        s.optJSONObject("invokeSubagent")?.let { sub ->
            toolName = sub.optString("subagentName", "Subagent")
            detailText = sub.optString("prompt", "").take(400)
        }
        s.optJSONObject("taskBoundary")?.let { tb ->
            title = tb.optString("taskName", "").ifBlank { title }
            detailText = tb.optString("taskSummary", "").ifBlank { tb.optString("taskStatus", "") }
        }
        s.optJSONObject("notifyUser")?.let { nu ->
            responseText = nu.optString("notificationContent", "").ifBlank { responseText }
            val revArr = nu.optJSONArray("reviewAbsoluteUris")
                ?: nu.optJSONArray("review_absolute_uris")
                ?: nu.optJSONArray("pathsToReview")
            if (revArr != null) {
                for (k in 0 until revArr.length()) {
                    revArr.optString(k, "").trim().takeIf { it.isNotBlank() }?.let { artifactUris.add(it) }
                }
            }
        }
        (s.optJSONObject("errorMessage")?.optJSONObject("error") ?: s.optJSONObject("error"))?.let { err ->
            errorText = err.optString("userErrorMessage", "")
                .ifBlank { err.optString("shortError", "") }
                .ifBlank { err.optString("fullError", "") }
        }

        val reqInt = s.optJSONObject("requestedInteraction")
        val pending = if (reqInt != null) parseRequestedInteractionJson(index, trajectoryId, reqInt, cmdLine) else null

        return CascadeStepItem(
            index = index,
            kind = kind,
            status = status,
            title = title.ifBlank { defaultStepTitle(kind, toolName, filePath) },
            userText = userText,
            thinkingText = thinkingText,
            responseText = responseText,
            toolName = toolName,
            commandLine = cmdLine,
            commandOutput = cmdOut,
            exitCode = exitCode,
            filePath = filePath,
            detailText = detailText,
            errorText = errorText,
            pendingInteraction = pending,
            createdAtMs = createdAtMs,
            thinkingDurationSec = thinkDurSec,
            additions = additions,
            deletions = deletions,
            sourceTrajectoryId = subTrajId,
            sourceStepIndex = subStepIdx,
            clientMessageId = clientMsgId,
            artifactUris = artifactUris.distinct(),
            userMedia = userMedia.distinctBy { it.identityKey }
        )
    }

    private val recommendedRegex = Regex("""[ \t]*[(（][ \t]*(?:recommended|推荐)[ \t]*[)）][ \t]*""", RegexOption.IGNORE_CASE)

    fun parseQuestionOptionPresentation(
        id: String,
        rawLabel: String,
        description: String = ""
    ): QuestionOption {
        val trimmed = rawLabel.trim()
        val isRec = recommendedRegex.containsMatchIn(trimmed)
        val cleaned = trimmed.replace(recommendedRegex, " ").replace(Regex("[ \\t]{2,}"), " ").trim()
        val (title, sub) = when {
            cleaned.contains('\n') -> {
                val p = cleaned.split('\n', limit = 2)
                p[0].trim() to p[1].trim()
            }
            cleaned.contains(" — ") -> {
                val p = cleaned.split(" — ", limit = 2)
                p[0].trim() to p[1].trim()
            }
            cleaned.contains(" - ") && description.isBlank() -> {
                val p = cleaned.split(" - ", limit = 2)
                p[0].trim() to p[1].trim()
            }
            else -> cleaned to description.trim()
        }
        return QuestionOption(
            id = id,
            label = title.ifBlank { trimmed },
            description = description,
            subtitle = sub,
            isRecommended = isRec
        )
    }

    private fun sortOptionsRecommendedFirst(options: List<QuestionOption>): List<QuestionOption> {
        if (options.size <= 1) return options
        return options.filter { it.isRecommended } + options.filterNot { it.isRecommended }
    }

    private fun parseRequestedInteractionJson(
        stepIndex: Int,
        trajectoryId: String,
        ri: JSONObject,
        fallbackCmd: String
    ): PendingInteraction? {
        val subTrajId = ri.optString("trajectoryId", "")
            .ifBlank { ri.optString("sourceTrajectoryId", "") }
        val subStepIdx = if (ri.has("stepIndex")) ri.optInt("stepIndex") else null

        if (ri.has("runCommand")) {
            val rc = ri.optJSONObject("runCommand")
            val prop = rc?.optString("proposedCommandLine", "")?.takeIf { it.isNotBlank() } ?: fallbackCmd
            return PendingInteraction.RunCommand(
                trajectoryId = trajectoryId,
                stepIndex = stepIndex,
                proposedCommandLine = prop,
                sourceTrajectoryId = subTrajId,
                sourceStepIndex = subStepIdx
            )
        }
        ri.optJSONObject("filePermission")?.let { fp ->
            return PendingInteraction.FilePermission(
                trajectoryId = trajectoryId,
                stepIndex = stepIndex,
                absolutePathUri = fp.optString("absolutePathUri", ""),
                isDirectory = fp.optBoolean("isDirectory", false),
                sourceTrajectoryId = subTrajId,
                sourceStepIndex = subStepIdx
            )
        }
        ri.optJSONObject("permission")?.let { p ->
            val fallbackDesc = bi("请求权限确认", "Permission confirmation required")
            val act = p.optString("action", "").ifBlank { p.optString("actionDescription", fallbackDesc) }
            val pat = p.optString("suggestedPersistPattern", "").ifBlank { p.optString("target", "") }
            val formattedPat = if (pat.isNotBlank() && act.isNotBlank() && !pat.startsWith("$act(")) "$act($pat)" else pat
            val blocked = p.optString("persistSuggestionType", "").contains("BLOCKED", true)
            return PendingInteraction.Permission(
                trajectoryId = trajectoryId,
                stepIndex = stepIndex,
                actionDescription = p.optString("actionDescription", act),
                reason = p.optString("reason", ""),
                resourcePath = p.optJSONObject("resource")?.toString().orEmpty(),
                persistPattern = formattedPat,
                blockedPersist = blocked,
                sourceTrajectoryId = subTrajId,
                sourceStepIndex = subStepIdx
            )
        }
        (ri.optJSONObject("askQuestion") ?: ri.optJSONObject("elicitation"))?.let { aq ->
            val qArr = aq.optJSONArray("questions")
            val qs = ArrayList<QuestionEntry>()
            if (qArr != null) {
                for (i in 0 until qArr.length()) {
                    val qo = qArr.optJSONObject(i) ?: continue
                    val opts = ArrayList<QuestionOption>()
                    qo.optJSONArray("options")?.let { oa ->
                        for (j in 0 until oa.length()) {
                            val opt = oa.optJSONObject(j) ?: continue
                            opts.add(
                                parseQuestionOptionPresentation(
                                    id = opt.optString("id", j.toString()),
                                    rawLabel = opt.optString("label", opt.optString("id", "")),
                                    description = opt.optString("description", "")
                                )
                            )
                        }
                    }
                    qs.add(
                        QuestionEntry(
                            question = qo.optString("question", ""),
                            options = sortOptionsRecommendedFirst(opts),
                            isMultiSelect = qo.optBoolean("isMultiSelect", false)
                        )
                    )
                }
            }
            val member = if (ri.has("elicitation")) "elicitation" else "askQuestion"
            return PendingInteraction.AskQuestion(
                trajectoryId = trajectoryId,
                stepIndex = stepIndex,
                questions = qs,
                memberKey = member,
                sourceTrajectoryId = subTrajId,
                sourceStepIndex = subStepIdx
            )
        }
        val extraKeys = listOf(
            "approvalInteraction", "deploy", "openBrowserUrl", "runExtensionCode",
            "executeBrowserJavascript", "captureBrowserScreenshot", "clickBrowserPixel",
            "browserAction", "openBrowserSetup", "confirmBrowserSetup",
            "sendCommandInput", "readUrlContent", "mcp", "browserUpload", "workflowScript"
        )
        val matchedKey = extraKeys.firstOrNull { ri.has(it) }
        if (matchedKey != null) {
            return PendingInteraction.Approval(
                trajectoryId = trajectoryId,
                stepIndex = stepIndex,
                description = bi("待确认操作 ($matchedKey · Step #${stepIndex + 1})", "Pending confirmation ($matchedKey · Step #${stepIndex + 1})"),
                memberKey = matchedKey,
                sourceTrajectoryId = subTrajId,
                sourceStepIndex = subStepIdx
            )
        }
        return null
    }

    private fun mapStepTypeCode(code: Int): StepKind = when (code) {
        14 -> StepKind.USER_INPUT
        15 -> StepKind.PLANNER_RESPONSE
        21, 112 -> StepKind.RUN_COMMAND
        28 -> StepKind.COMMAND_STATUS
        5, 24, 86 -> StepKind.CODE_ACTION
        8, 32, 47 -> StepKind.VIEW_FILE
        13 -> StepKind.VIEW_CODE_ITEM
        9 -> StepKind.LIST_DIR
        7, 73, 84 -> StepKind.GREP_SEARCH
        25 -> StepKind.FIND_FILES
        31 -> StepKind.READ_URL
        33 -> StepKind.SEARCH_WEB
        38, 51, 52 -> StepKind.MCP_TOOL
        127 -> StepKind.INVOKE_SUBAGENT
        138 -> StepKind.ASK_QUESTION
        91 -> StepKind.GENERATE_IMAGE
        81 -> StepKind.TASK_BOUNDARY
        82 -> StepKind.NOTIFY_USER
        17 -> StepKind.ERROR_MESSAGE
        23, 55, 83, 98, 99 -> StepKind.CHECKPOINT
        132, 136 -> StepKind.GENERIC
        1, 2, 3, 27, 90, 100, 101, 102, 141 -> StepKind.SYSTEM
        else -> StepKind.OTHER
    }

    private fun mapStepTypeWire(type: String): StepKind = when (type) {
        "CORTEX_STEP_TYPE_USER_INPUT" -> StepKind.USER_INPUT
        "CORTEX_STEP_TYPE_PLANNER_RESPONSE" -> StepKind.PLANNER_RESPONSE
        "CORTEX_STEP_TYPE_RUN_COMMAND", "CORTEX_STEP_TYPE_SHELL_EXEC" -> StepKind.RUN_COMMAND
        "CORTEX_STEP_TYPE_COMMAND_STATUS" -> StepKind.COMMAND_STATUS
        "CORTEX_STEP_TYPE_CODE_ACTION", "CORTEX_STEP_TYPE_FILE_CHANGE" -> StepKind.CODE_ACTION
        "CORTEX_STEP_TYPE_WRITE_TO_FILE" -> StepKind.WRITE_FILE
        "CORTEX_STEP_TYPE_VIEW_FILE", "CORTEX_STEP_TYPE_VIEW_CONTENT_CHUNK", "CORTEX_STEP_TYPE_VIEW_FILE_OUTLINE" -> StepKind.VIEW_FILE
        "CORTEX_STEP_TYPE_VIEW_CODE_ITEM" -> StepKind.VIEW_CODE_ITEM
        "CORTEX_STEP_TYPE_LIST_DIRECTORY" -> StepKind.LIST_DIR
        "CORTEX_STEP_TYPE_GREP_SEARCH", "CORTEX_STEP_TYPE_CODE_SEARCH", "CORTEX_STEP_TYPE_INTERNAL_SEARCH" -> StepKind.GREP_SEARCH
        "CORTEX_STEP_TYPE_FIND" -> StepKind.FIND_FILES
        "CORTEX_STEP_TYPE_READ_URL_CONTENT" -> StepKind.READ_URL
        "CORTEX_STEP_TYPE_SEARCH_WEB" -> StepKind.SEARCH_WEB
        "CORTEX_STEP_TYPE_MCP_TOOL", "CORTEX_STEP_TYPE_LIST_RESOURCES", "CORTEX_STEP_TYPE_READ_RESOURCE" -> StepKind.MCP_TOOL
        "CORTEX_STEP_TYPE_INVOKE_SUBAGENT" -> StepKind.INVOKE_SUBAGENT
        "CORTEX_STEP_TYPE_ASK_QUESTION" -> StepKind.ASK_QUESTION
        "CORTEX_STEP_TYPE_GENERATE_IMAGE" -> StepKind.GENERATE_IMAGE
        "CORTEX_STEP_TYPE_TASK_BOUNDARY" -> StepKind.TASK_BOUNDARY
        "CORTEX_STEP_TYPE_NOTIFY_USER" -> StepKind.NOTIFY_USER
        "CORTEX_STEP_TYPE_ERROR_MESSAGE" -> StepKind.ERROR_MESSAGE
        "CORTEX_STEP_TYPE_CHECKPOINT",
        "CORTEX_STEP_TYPE_CODE_ACKNOWLEDGEMENT",
        "CORTEX_STEP_TYPE_CONVERSATION_HISTORY",
        "CORTEX_STEP_TYPE_KNOWLEDGE_ARTIFACTS",
        "CORTEX_STEP_TYPE_BRAIN_UPDATE" -> StepKind.CHECKPOINT
        "CORTEX_STEP_TYPE_GENERIC", "CORTEX_STEP_TYPE_RPC_ACTION" -> StepKind.GENERIC
        "CORTEX_STEP_TYPE_SYSTEM_MESSAGE",
        "CORTEX_STEP_TYPE_FINISH",
        "CORTEX_STEP_TYPE_DUMMY",
        "CORTEX_STEP_TYPE_EPHEMERAL_MESSAGE",
        "CORTEX_STEP_TYPE_CONFIG",
        "CORTEX_STEP_TYPE_WAIT",
        "CORTEX_STEP_TYPE_SEND_COMMAND_INPUT" -> StepKind.SYSTEM
        else -> StepKind.OTHER
    }

    private fun defaultStepTitle(kind: StepKind, toolName: String, filePath: String): String {
        val shortFile = filePath.removePrefix("file:///").substringAfterLast('/')
        return when (kind) {
            StepKind.USER_INPUT -> bi("用户", "User")
            StepKind.PLANNER_RESPONSE -> "Antigravity"
            StepKind.RUN_COMMAND -> bi("运行命令", "Run Command")
            StepKind.COMMAND_STATUS -> bi("命令状态", "Command Status")
            StepKind.CODE_ACTION -> if (shortFile.isNotBlank()) bi("编辑 $shortFile", "Edit $shortFile") else bi("编辑文件", "Edit File")
            StepKind.WRITE_FILE -> if (shortFile.isNotBlank()) bi("写入 $shortFile", "Write $shortFile") else bi("写入文件", "Write File")
            StepKind.VIEW_FILE -> if (shortFile.isNotBlank()) bi("读取 $shortFile", "Read $shortFile") else bi("读取文件", "Read File")
            StepKind.VIEW_CODE_ITEM -> if (shortFile.isNotBlank()) bi("查看符号 $shortFile", "View Symbol $shortFile") else bi("查看符号", "View Symbol")
            StepKind.LIST_DIR -> if (shortFile.isNotBlank()) bi("浏览目录 $shortFile", "List Dir $shortFile") else bi("浏览目录", "List Directory")
            StepKind.GREP_SEARCH -> bi("搜索代码", "Search Code")
            StepKind.FIND_FILES -> bi("查找文件", "Find Files")
            StepKind.READ_URL -> bi("读取网页", "Read URL")
            StepKind.SEARCH_WEB -> bi("网页搜索", "Web Search")
            StepKind.MCP_TOOL -> toolName.ifBlank { bi("MCP 工具", "MCP Tool") }
            StepKind.INVOKE_SUBAGENT -> if (toolName.isNotBlank()) bi("子任务: $toolName", "Subagent: $toolName") else bi("启动子智能体", "Invoke Subagent")
            StepKind.ASK_QUESTION -> bi("提问确认", "Ask Question")
            StepKind.GENERATE_IMAGE -> bi("生成图像", "Generate Image")
            StepKind.TASK_BOUNDARY -> bi("任务进度", "Task Progress")
            StepKind.NOTIFY_USER -> bi("通知回复", "Reply")
            StepKind.ERROR_MESSAGE -> bi("执行错误", "Execution Error")
            StepKind.CHECKPOINT -> bi("检查点", "Checkpoint")
            StepKind.GENERIC -> toolName.ifBlank { bi("工具执行", "Tool Execution") }
            StepKind.SYSTEM -> bi("系统", "System")
            StepKind.OTHER -> toolName.ifBlank { bi("执行步骤", "Step") }
        }
    }

    // -------------------------------------------------------------------------
    // V2.38+ Extensions: Annotations, Turn Diff, Git VCS, @ File Search, / Commands
    // -------------------------------------------------------------------------

    fun encodeUpdateAnnotationsJson(
        cascadeId: String,
        pinned: Boolean? = null,
        archived: Boolean? = null,
        title: String? = null
    ): String {
        val ann = JSONObject().apply {
            if (pinned != null) put("pinned", pinned)
            if (archived != null) put("archived", archived)
            if (title != null) put("title", title)
        }
        return JSONObject().apply {
            put("cascadeId", cascadeId)
            put("annotations", ann)
            put("mergeAnnotations", true)
        }.toString()
    }

    fun parseTurnDiffJson(jsonStr: String): List<FilePatchDiff> {
        val root = runCatching { JSONObject(jsonStr) }.getOrNull() ?: return emptyList()
        root.optJSONObject("fileDiffs")?.let { mapObj ->
            val out = ArrayList<FilePatchDiff>()
            val keys = mapObj.keys()
            while (keys.hasNext()) {
                val uri = keys.next()
                val obj = mapObj.optJSONObject(uri) ?: continue
                if (obj.optBoolean("isArtifactFile", false)) continue
                val orig = obj.optString("originalContents", obj.optString("originalContent", ""))
                val mod = obj.optString("modifiedContents", obj.optString("modifiedContent", ""))
                out.add(
                    buildFilePatchDiffFromContents(
                        path = uri,
                        originalContents = orig,
                        modifiedContents = mod,
                        explicitAdditions = obj.optInt("additions", 0),
                        explicitDeletions = obj.optInt("deletions", 0)
                    )
                )
            }
            return out
        }

        val arr = root.optJSONArray("files") ?: root.optJSONArray("diffs") ?: return emptyList()
        val out = ArrayList<FilePatchDiff>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            if (obj.optBoolean("isArtifactFile", false) ||
                obj.optBoolean("isKnowledgeFile", false) ||
                obj.optBoolean("isNoop", false)
            ) {
                continue
            }
            val path = obj.optString("filePath", "")
                .ifBlank { obj.optString("path", "") }
                .ifBlank { obj.optString("uri", "") }
            if (path.isBlank()) continue
            val orig = obj.optString("originalContent", obj.optString("originalContents", ""))
            val mod = obj.optString("modifiedContent", obj.optString("modifiedContents", ""))
            val rawPatch = obj.optString("patch", obj.optString("unifiedDiff", ""))
            if (orig.isNotEmpty() || mod.isNotEmpty() || rawPatch.isBlank()) {
                out.add(
                    buildFilePatchDiffFromContents(
                        path = path,
                        originalContents = orig,
                        modifiedContents = mod,
                        explicitAdditions = obj.optInt("additions", 0),
                        explicitDeletions = obj.optInt("deletions", 0),
                        isStaged = obj.optBoolean("isStaged", false)
                    )
                )
            } else {
                val parsed = parseUnifiedPatchText(rawPatch)
                val add = obj.optInt("additions", parsed.count { it.kind == DiffLineKind.ADD })
                val del = obj.optInt("deletions", parsed.count { it.kind == DiffLineKind.DELETE })
                out.add(
                    FilePatchDiff(
                        path = path,
                        statusLetter = obj.optString("statusLetter", "M").ifBlank { "M" },
                        additions = add,
                        deletions = del,
                        isStaged = obj.optBoolean("isStaged", false),
                        lines = parsed
                    )
                )
            }
        }
        return out
    }

    fun parseArtifactSnapshotsJson(jsonStr: String): List<ArtifactItem> {
        val root = runCatching { JSONObject(jsonStr) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray("artifactSnapshots")
            ?: root.optJSONArray("artifact_snapshots")
            ?: return emptyList()
        val now = System.currentTimeMillis()
        val out = ArrayList<ArtifactItem>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val uri = obj.optString("artifactAbsoluteUri", "")
                .ifBlank { obj.optString("artifact_absolute_uri", "") }
                .trim()
            val rawName = obj.optString("artifactName", "")
                .ifBlank { obj.optString("artifact_name", "") }
                .trim()
            val name = rawName.ifBlank {
                uri.removePrefix("file:///").replace('\\', '/').substringAfterLast('/')
            }.ifBlank { "artifact_$i" }
            val meta = obj.optJSONObject("artifactMetadata") ?: obj.optJSONObject("artifact_metadata")
            val summary = meta?.optString("summary", "")?.trim().orEmpty()
            val artType = meta?.optString("artifactType", "")
                ?.ifBlank { meta.optString("artifact_type", "") }
                ?.trim().orEmpty()
            val content = obj.optString("content", "")
            val updatedMs = parseTimestampMs(obj.opt("lastEdited") ?: meta?.opt("updatedAt")) ?: 0L
            val relTime = if (updatedMs > 0L) formatRelativeTime(updatedMs, now) else ""
            val bytes = content.toByteArray(Charsets.UTF_8)
            val key = uri.ifBlank { name }
            out.add(
                ArtifactItem(
                    id = "snap_$key",
                    name = name,
                    uri = uri.ifBlank { name },
                    summary = summary,
                    artifactType = artType,
                    updatedAtLabel = relTime,
                    contentText = content.takeIf { it.isNotEmpty() },
                    contentBytes = bytes.takeIf { it.isNotEmpty() },
                    sizeBytes = bytes.size.toLong(),
                    isImage = ArtifactDownloader.isImageFileName(name),
                    sourceLabel = bi("产物快照", "Snapshot")
                )
            )
        }
        return out
    }

    fun parseTurnArtifactDiffsJson(jsonStr: String): List<ArtifactItem> {
        val root = runCatching { JSONObject(jsonStr) }.getOrNull() ?: return emptyList()
        val out = ArrayList<ArtifactItem>()
        fun addItem(uri: String, mod: String, isArtifact: Boolean) {
            if (uri.isBlank() || mod.isEmpty()) return
            val name = uri.removePrefix("file:///").replace('\\', '/').substringAfterLast('/').ifBlank { uri }
            val bytes = mod.toByteArray(Charsets.UTF_8)
            out.add(
                ArtifactItem(
                    id = "diff_$uri",
                    name = name,
                    uri = uri,
                    summary = if (isArtifact) bi("会话产物文档", "Session artifact document") else bi("代码/文件变更", "Code / file changes"),
                    artifactType = if (isArtifact) "ARTIFACT" else "DIFF_FILE",
                    contentText = mod,
                    contentBytes = bytes,
                    sizeBytes = bytes.size.toLong(),
                    isImage = ArtifactDownloader.isImageFileName(name),
                    sourceLabel = if (isArtifact) bi("文档产物", "Artifact Doc") else bi("改动文件", "Modified File")
                )
            )
        }

        root.optJSONObject("fileDiffs")?.let { mapObj ->
            val keys = mapObj.keys()
            while (keys.hasNext()) {
                val uri = keys.next()
                val obj = mapObj.optJSONObject(uri) ?: continue
                val isArt = obj.optBoolean("isArtifactFile", false)
                val mod = obj.optString("modifiedContents", obj.optString("modifiedContent", ""))
                addItem(uri, mod, isArt)
            }
            return out
        }

        val arr = root.optJSONArray("files") ?: root.optJSONArray("diffs")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (obj.optBoolean("isNoop", false)) continue
                val uri = obj.optString("filePath", "")
                    .ifBlank { obj.optString("path", "") }
                    .ifBlank { obj.optString("uri", "") }
                val isArt = obj.optBoolean("isArtifactFile", false) || obj.optBoolean("isKnowledgeFile", false)
                val mod = obj.optString("modifiedContent", obj.optString("modifiedContents", ""))
                addItem(uri, mod, isArt)
            }
        }
        return out
    }

    fun decodeStatUriResponseJson(jsonStr: String, requestedUri: String): RemoteFilePayload {
        val obj = runCatching { JSONObject(jsonStr) }.getOrNull() ?: JSONObject()
        val normUri = obj.optString("normalizedUri", "")
            .ifBlank { obj.optString("normalized_uri", "") }
            .ifBlank { requestedUri }
        val fileName = normUri.removePrefix("file:///").replace('\\', '/').substringAfterLast('/').ifBlank { "artifact.txt" }
        val rawStr = obj.optString("content", "")
        val bytes = if (rawStr.isNotEmpty()) WireCodec.b64Decode(rawStr) else ByteArray(0)
        val size = obj.optString("size", "").toLongOrNull()
            ?: obj.optLong("size", bytes.size.toLong()).takeIf { it > 0L }
            ?: bytes.size.toLong()
        val text = ArtifactDownloader.decodeTextIfTextual(bytes, fileName)
        return RemoteFilePayload(
            uri = normUri,
            fileName = fileName,
            rawBytes = bytes,
            textContent = text,
            sizeBytes = size
        )
    }

    fun decodeReadFileResponseJson(jsonStr: String, requestedUri: String): RemoteFilePayload {
        val obj = runCatching { JSONObject(jsonStr) }.getOrNull() ?: JSONObject()
        val fileName = requestedUri.removePrefix("file:///").replace('\\', '/').substringAfterLast('/').ifBlank { "artifact.txt" }
        val rawStr = obj.optString("content", "")
        val bytes = if (rawStr.isNotEmpty()) WireCodec.b64Decode(rawStr) else ByteArray(0)
        val text = ArtifactDownloader.decodeTextIfTextual(bytes, fileName)
        return RemoteFilePayload(
            uri = requestedUri,
            fileName = fileName,
            rawBytes = bytes,
            textContent = text,
            sizeBytes = bytes.size.toLong(),
            language = obj.optString("language", ""),
            truncated = obj.optBoolean("truncated", false)
        )
    }

    private val markdownLocalLinkRegex = Regex("!?\\[([^\\]]*)\\]\\(((?:file:///|[A-Za-z]:[/\\\\]|/)[^)\\s]+)\\)")

    fun extractArtifactsFromSteps(steps: List<CascadeStepItem>): List<ArtifactItem> {
        val map = LinkedHashMap<String, ArtifactItem>()

        fun putUri(rawUri: String, labelHint: String = "", sourceLabel: String = bi("产物", "Artifact")) {
            val clean = rawUri.trim()
            if (clean.isBlank()) return
            if (clean.startsWith("http://", true) || clean.startsWith("https://", true)) return
            val key = clean.lowercase()
            val fallbackName = clean.removePrefix("file:///").replace('\\', '/').substringAfterLast('/').ifBlank { clean }
            val name = labelHint.takeIf { it.isNotBlank() && !it.contains('/') && !it.contains('\\') } ?: fallbackName
            if (!map.containsKey(key)) {
                map[key] = ArtifactItem(
                    id = "step_$key",
                    name = name,
                    uri = clean,
                    isImage = ArtifactDownloader.isImageFileName(fallbackName),
                    sourceLabel = sourceLabel
                )
            }
        }

        for (step in steps) {
            for (u in step.artifactUris) {
                val src = if (step.kind == StepKind.GENERATE_IMAGE) bi("生成图片", "Generated Image") else bi("待审产物", "Artifact")
                putUri(u, sourceLabel = src)
            }
            if ((step.kind == StepKind.WRITE_FILE || step.kind == StepKind.GENERATE_IMAGE) && step.filePath.isNotBlank()) {
                val src = if (step.kind == StepKind.GENERATE_IMAGE) bi("生成图片", "Generated Image") else bi("生成文件", "Created File")
                putUri(step.filePath, sourceLabel = src)
            }
            if (step.responseText.isNotBlank()) {
                for (m in markdownLocalLinkRegex.findAll(step.responseText)) {
                    val lbl = m.groupValues[1].trim()
                    val target = m.groupValues[2].trim()
                    putUri(target, labelHint = lbl, sourceLabel = bi("回复链接", "Reply Link"))
                }
            }
        }
        return map.values.toList()
    }

    fun buildFilePatchDiffFromContents(
        path: String,
        originalContents: String,
        modifiedContents: String,
        explicitAdditions: Int = 0,
        explicitDeletions: Int = 0,
        isStaged: Boolean = false
    ): FilePatchDiff {
        val status = when {
            originalContents.isEmpty() && modifiedContents.isNotEmpty() -> "A"
            originalContents.isNotEmpty() && modifiedContents.isEmpty() -> "D"
            else -> "M"
        }
        val lines = computeLineDiff(originalContents, modifiedContents)
        val addCount = if (explicitAdditions > 0) explicitAdditions else lines.count { it.kind == DiffLineKind.ADD }
        val delCount = if (explicitDeletions > 0) explicitDeletions else lines.count { it.kind == DiffLineKind.DELETE }
        return FilePatchDiff(
            path = path,
            statusLetter = status,
            additions = addCount,
            deletions = delCount,
            isStaged = isStaged,
            lines = lines,
            originalContents = originalContents,
            modifiedContents = modifiedContents
        )
    }

    private fun computeLineDiff(original: String, modified: String): List<DiffLine> {
        val oldLines = if (original.isEmpty()) emptyList() else original.lines()
        val newLines = if (modified.isEmpty()) emptyList() else modified.lines()
        if (oldLines.size > 600 || newLines.size > 600) {
            val out = ArrayList<DiffLine>()
            var id = 0
            out.add(DiffLine(id++, DiffLineKind.HUNK, text = "@@ -1,${oldLines.size} +1,${newLines.size} @@"))
            oldLines.take(80).forEachIndexed { i, l ->
                out.add(DiffLine(id++, DiffLineKind.DELETE, oldLine = i + 1, text = l))
            }
            newLines.take(120).forEachIndexed { i, l ->
                out.add(DiffLine(id++, DiffLineKind.ADD, newLine = i + 1, text = l))
            }
            return out
        }

        val m = oldLines.size
        val n = newLines.size
        val dp = Array(m + 1) { IntArray(n + 1) }
        for (i in m - 1 downTo 0) {
            for (j in n - 1 downTo 0) {
                dp[i][j] = if (oldLines[i] == newLines[j]) dp[i + 1][j + 1] + 1
                else maxOf(dp[i + 1][j], dp[i][j + 1])
            }
        }
        val raw = ArrayList<DiffLine>(m + n)
        var i = 0
        var j = 0
        var oldNum = 1
        var newNum = 1
        var id = 0
        while (i < m && j < n) {
            if (oldLines[i] == newLines[j]) {
                raw.add(DiffLine(id++, DiffLineKind.CONTEXT, oldNum++, newNum++, oldLines[i]))
                i++
                j++
            } else if (dp[i + 1][j] >= dp[i][j + 1]) {
                raw.add(DiffLine(id++, DiffLineKind.DELETE, oldNum++, null, oldLines[i]))
                i++
            } else {
                raw.add(DiffLine(id++, DiffLineKind.ADD, null, newNum++, newLines[j]))
                j++
            }
        }
        while (i < m) raw.add(DiffLine(id++, DiffLineKind.DELETE, oldNum++, null, oldLines[i++]))
        while (j < n) raw.add(DiffLine(id++, DiffLineKind.ADD, null, newNum++, newLines[j++]))

        // Collapse large context spans to +/- 3 lines around hunks
        val changedIndices = raw.indices.filter { raw[it].kind != DiffLineKind.CONTEXT }
        if (changedIndices.isEmpty()) return emptyList()
        val keep = BooleanArray(raw.size)
        for (c in changedIndices) {
            for (k in (c - 3).coerceAtLeast(0)..(c + 3).coerceAtMost(raw.lastIndex)) {
                keep[k] = true
            }
        }
        val compacted = ArrayList<DiffLine>()
        var inGap = true
        for (idx in raw.indices) {
            if (keep[idx]) {
                if (inGap) {
                    val ln = raw[idx].newLine ?: raw[idx].oldLine ?: 1
                    compacted.add(DiffLine(id++, DiffLineKind.HUNK, text = "@@ line $ln @@"))
                    inGap = false
                }
                compacted.add(raw[idx])
            } else {
                inGap = true
            }
        }
        return compacted
    }

    private fun parseUnifiedPatchText(patch: String): List<DiffLine> {
        val out = ArrayList<DiffLine>()
        var id = 0
        var oldNum = 1
        var newNum = 1
        for (line in patch.lines()) {
            when {
                line.startsWith("@@") -> out.add(DiffLine(id++, DiffLineKind.HUNK, text = line))
                line.startsWith("+") && !line.startsWith("+++") ->
                    out.add(DiffLine(id++, DiffLineKind.ADD, newLine = newNum++, text = line.drop(1)))
                line.startsWith("-") && !line.startsWith("---") ->
                    out.add(DiffLine(id++, DiffLineKind.DELETE, oldLine = oldNum++, text = line.drop(1)))
                !line.startsWith("+++") && !line.startsWith("---") -> {
                    val text = if (line.startsWith(" ")) line.drop(1) else line
                    out.add(DiffLine(id++, DiffLineKind.CONTEXT, oldLine = oldNum++, newLine = newNum++, text = text))
                }
            }
        }
        return out
    }

    fun parseSearchFilesJson(jsonStr: String, workspaceUri: String = ""): List<WorkspaceFileItem> {
        val root = runCatching { JSONObject(jsonStr) }.getOrNull() ?: return emptyList()
        val out = ArrayList<WorkspaceFileItem>()
        val seen = HashSet<String>()

        fun addArr(arr: JSONArray?, recent: Boolean) {
            if (arr == null) return
            for (i in 0 until arr.length()) {
                val raw = arr.opt(i)
                if (raw is String) {
                    val p = raw.trim()
                    if (p.isNotEmpty() && seen.add(p.lowercase())) {
                        val isDir = p.endsWith("/")
                        val name = p.trimEnd('/').substringAfterLast('/').let { if (isDir) "$it/" else it }
                        out.add(WorkspaceFileItem(p, name.ifBlank { p }, p, isDir, recent))
                    }
                } else if (raw is JSONObject) {
                    val relMap = raw.optJSONObject("workspaceUrisToRelativePaths")
                        ?: raw.optJSONObject("workspace_uris_to_relative_paths")
                    val mapped = relMap?.let { m ->
                        if (workspaceUri.isNotBlank() && m.has(workspaceUri)) m.optString(workspaceUri, "")
                        else m.keys().asSequence().firstOrNull()?.let { k -> m.optString(k, "") }
                    }?.takeIf { it.isNotBlank() }
                    val absUri = raw.optString("absoluteUri", "").ifBlank { raw.optString("absolute_uri", "") }
                    val p = mapped
                        ?: raw.optString("path", "").ifBlank { raw.optString("relativePath", "") }
                            .ifBlank { raw.optString("filePath", "") }
                            .ifBlank { absUri.removePrefix("file:///") }
                    if (p.isNotBlank() && seen.add(p.lowercase())) {
                        val isDir = raw.optBoolean("isDirectory", false) || raw.optBoolean("isDir", p.endsWith("/"))
                        val name = raw.optString("displayName", "")
                            .ifBlank { raw.optString("name", "") }
                            .ifBlank { p.trimEnd('/').substringAfterLast('/').let { if (isDir) "$it/" else it } }
                        out.add(
                            WorkspaceFileItem(
                                path = p,
                                displayName = name.ifBlank { p },
                                uri = absUri.ifBlank { p },
                                isDirectory = isDir,
                                isRecent = recent || raw.optBoolean("isRecent", false)
                            )
                        )
                    }
                }
            }
        }

        addArr(root.optJSONArray("recentFiles") ?: root.optJSONArray("recentlyOpened"), true)
        addArr(root.optJSONArray("results") ?: root.optJSONArray("files") ?: root.optJSONArray("items") ?: root.optJSONArray("matches"), false)
        return out
    }

    fun parseLiveSlashCommandsJson(jsonStr: String, kindHint: String = "command"): List<SlashCommandItem> {
        val root = runCatching { JSONObject(jsonStr) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray("commands")
            ?: root.optJSONArray("workflows")
            ?: root.optJSONArray("prompts")
            ?: return emptyList()
        val out = ArrayList<SlashCommandItem>()
        val seen = HashSet<String>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val info = obj.optJSONObject("info") ?: obj
            if (obj.optBoolean("disableSlashCommand", false)) continue
            val rawName = info.optString("name", "").ifBlank { obj.optString("name", "") }.removePrefix("/").trim()
            if (rawName.isBlank()) continue
            val cmd = "/$rawName"
            if (!seen.add(cmd.lowercase())) continue
            val isSkill = kindHint == "skill" || info.optString("type", "").contains("SKILL", true) || info.optInt("type", 0) == 2
            val title = info.optString("displayName", "").ifBlank { obj.optString("title", "") }.ifBlank { rawName }
            val summary = obj.optString("description", "").ifBlank { if (isSkill) "Skill" else kindHint }
            val scope = obj.optString("pluginName", "")
                .ifBlank { obj.optString("serverName", "") }
                .ifBlank { info.optJSONObject("plugin")?.optString("name", "").orEmpty() }
            out.add(SlashCommandItem(cmd, title, summary, isSkill, scope))
        }
        return out
    }

    // -------------------------------------------------------------------------
    // Terminal RPC Connect-JSON encoders/decoders (Option 1 >20 MiB chunking)
    // -------------------------------------------------------------------------

    fun encodeCreateTerminalJson(
        workspaceUri: String = "",
        conversationId: String = "",
        projectId: String = "",
        splitFromTerminalId: String = "",
        skipAdopt: Boolean = true
    ): String {
        return JSONObject().apply {
            if (workspaceUri.isNotBlank()) put("workspaceUri", workspaceUri)
            if (conversationId.isNotBlank()) put("conversationId", conversationId)
            if (projectId.isNotBlank()) put("projectId", projectId)
            if (splitFromTerminalId.isNotBlank()) put("splitFromTerminalId", splitFromTerminalId)
            put("skipAdopt", skipAdopt)
        }.toString()
    }

    fun decodeCreateTerminalResponseJson(jsonStr: String): TerminalInfo {
        val root = JSONObject(jsonStr)
        val obj = root.optJSONObject("terminal") ?: root
        val info = parseTerminalInfo(obj)
        if (info.terminalId.isBlank()) {
            throw IllegalStateException("CreateTerminal response missing terminal_id")
        }
        return info
    }

    fun encodeSendTerminalInputJson(
        terminalId: String,
        inputBytes: ByteArray,
        inputStreamId: String,
        inputOffset: Long = 0L
    ): String {
        require(terminalId.isNotBlank()) { "terminalId is required" }
        require(inputStreamId.isNotBlank()) { "inputStreamId is required" }
        return JSONObject().apply {
            put("terminalId", terminalId)
            put("input", WireCodec.b64Encode(inputBytes))
            put("inputStreamId", inputStreamId)
            put("inputOffset", inputOffset)
        }.toString()
    }

    fun decodeSendTerminalInputResponseJson(jsonStr: String): Long {
        val root = runCatching { JSONObject(jsonStr) }.getOrNull() ?: return 0L
        return root.optString("ackedOffset", "").toLongOrNull()
            ?: root.optString("acked_offset", "").toLongOrNull()
            ?: root.optLong("ackedOffset", root.optLong("acked_offset", 0L))
    }

    fun encodeCloseTerminalJson(terminalId: String, force: Boolean = true): String {
        return JSONObject().apply {
            put("terminalId", terminalId)
            put("force", force)
        }.toString()
    }

    fun encodeListTerminalsJson(
        conversationId: String = "",
        projectId: String = "",
        workspaceUri: String = ""
    ): String {
        return JSONObject().apply {
            if (conversationId.isNotBlank()) put("conversationId", conversationId)
            if (projectId.isNotBlank()) put("projectId", projectId)
            if (workspaceUri.isNotBlank()) put("workspaceUri", workspaceUri)
        }.toString()
    }

    fun decodeListTerminalsResponseJson(jsonStr: String): List<TerminalInfo> {
        val root = runCatching { JSONObject(jsonStr) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray("terminals") ?: return emptyList()
        val out = ArrayList<TerminalInfo>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val info = parseTerminalInfo(obj)
            if (info.terminalId.isNotBlank()) out.add(info)
        }
        return out
    }

    private fun parseTerminalInfo(obj: JSONObject): TerminalInfo {
        val pid = obj.optString("pid", "").toLongOrNull() ?: obj.optLong("pid", 0L)
        return TerminalInfo(
            terminalId = obj.optString("terminalId", "").ifBlank { obj.optString("terminal_id", "") },
            pid = pid,
            title = obj.optString("title", ""),
            conversationId = obj.optString("conversationId", "").ifBlank { obj.optString("conversation_id", "") },
            projectId = obj.optString("projectId", "").ifBlank { obj.optString("project_id", "") },
            cwd = obj.optString("cwd", ""),
            splitGroupId = obj.optString("splitGroupId", "").ifBlank { obj.optString("split_group_id", "") },
            workspaceUri = obj.optString("workspaceUri", "").ifBlank { obj.optString("workspace_uri", "") }
        )
    }

    fun encodeStreamTerminalOutputJson(terminalId: String): ByteArray {
        val body = JSONObject().put("terminalId", terminalId).toString()
        return WireCodec.encodeConnectEnvelope(body.toByteArray(Charsets.UTF_8))
    }

    fun decodeStreamTerminalOutputJson(jsonStr: String): TerminalOutputChunk? {
        val obj = runCatching { JSONObject(jsonStr) }.getOrNull() ?: return null
        val outB64 = obj.optString("output", "")
        val outBytes = if (outB64.isNotEmpty()) {
            runCatching { WireCodec.b64Decode(outB64) }.getOrDefault(ByteArray(0))
        } else {
            ByteArray(0)
        }
        val exitCode = when {
            obj.has("exitCode") && !obj.isNull("exitCode") -> obj.optInt("exitCode")
            obj.has("exit_code") && !obj.isNull("exit_code") -> obj.optInt("exit_code")
            else -> null
        }
        return TerminalOutputChunk(
            output = outBytes,
            exitCode = exitCode,
            title = obj.optString("title", ""),
            cwd = obj.optString("cwd", ""),
            isScrollback = obj.optBoolean("isScrollback", obj.optBoolean("is_scrollback", false))
        )
    }

    private val ANSI_ESCAPE_REGEX = Regex("""\u001B\[[0-9;?]*[ -/]*[@-~]|\u001B\][^\u0007\u001B]*(?:\u0007|\u001B\\)|\u001B[@-Z\\-_]""")

    fun stripAnsiEscapes(text: String): String =
        text.replace(ANSI_ESCAPE_REGEX, "").replace("\r\n", "\n").replace("\r", "\n")

    // -------------------------------------------------------------------------
    // FetchSandboxPort (localhost dev server preview) & Permission Presets
    // -------------------------------------------------------------------------

    fun encodeFetchSandboxPortJson(
        conversationId: String,
        port: Int,
        method: String = "GET",
        path: String = "/",
        headers: List<SandboxHttpHeader> = emptyList(),
        body: ByteArray? = null,
        userInitiated: Boolean = true
    ): String {
        val cleanPath = if (path.startsWith("/")) path else "/$path"
        return JSONObject().apply {
            if (conversationId.isNotBlank()) put("conversationId", conversationId)
            put("port", port)
            put("method", method)
            put("path", cleanPath)
            if (headers.isNotEmpty()) {
                val arr = JSONArray()
                headers.forEach { h ->
                    arr.put(JSONObject().put("name", h.name).put("value", h.value))
                }
                put("headers", arr)
            }
            if (body != null && body.isNotEmpty()) {
                put("body", WireCodec.b64Encode(body))
            }
            put("userInitiated", userInitiated)
            put("backgroundPoll", false)
        }.toString()
    }

    fun decodeFetchSandboxPortJson(jsonStr: String): SandboxPortResponse {
        val obj = JSONObject(jsonStr)
        val status = obj.optInt("statusCode", obj.optInt("status_code", 0))
        val hdrs = ArrayList<SandboxHttpHeader>()
        obj.optJSONArray("headers")?.let { arr ->
            for (i in 0 until arr.length()) {
                val h = arr.optJSONObject(i) ?: continue
                val n = h.optString("name", "")
                if (n.isNotEmpty()) hdrs.add(SandboxHttpHeader(n, h.optString("value", "")))
            }
        }
        val bodyB64 = obj.optString("body", "")
        val bodyBytes = if (bodyB64.isNotEmpty()) {
            runCatching { WireCodec.b64Decode(bodyB64) }.getOrDefault(ByteArray(0))
        } else {
            ByteArray(0)
        }
        return SandboxPortResponse(
            statusCode = status,
            headers = hdrs,
            body = bodyBytes,
            truncated = obj.optBoolean("truncated", false)
        )
    }

    fun decodePermissionSettingsPresetJson(jsonStr: String): AgentPermissionPresetMode {
        val obj = runCatching { JSONObject(jsonStr) }.getOrNull() ?: return AgentPermissionPresetMode.UNSPECIFIED
        val raw = obj.optString("globalPreset", "")
            .ifBlank { obj.optString("global_preset", "") }
            .ifBlank { obj.optJSONObject("global")?.optString("permissionPreset", "").orEmpty() }
            .ifBlank { obj.optString("preset", "") }
        return AgentPermissionPresetMode.fromWire(raw)
    }

    fun encodeUpdatePermissionSettingsJson(preset: AgentPermissionPresetMode): String {
        return JSONObject().apply {
            put("preset", preset.wireValue)
        }.toString()
    }
}
