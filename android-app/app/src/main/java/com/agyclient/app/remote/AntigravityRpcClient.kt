package com.agyclient.app.remote

import com.agyclient.app.data.AgentPermissionPresetMode
import com.agyclient.app.data.ArtifactItem
import com.agyclient.app.data.CascadeStepItem
import com.agyclient.app.data.CascadeSummary
import com.agyclient.app.data.FilePatchDiff
import com.agyclient.app.data.ModelOption
import com.agyclient.app.data.OrchestratorOptions
import com.agyclient.app.data.PendingInteraction
import com.agyclient.app.data.ProjectItem
import com.agyclient.app.data.PromptAttachment
import com.agyclient.app.data.RemoteFilePayload
import com.agyclient.app.data.RemoteInstance
import com.agyclient.app.data.SandboxHttpHeader
import com.agyclient.app.data.SandboxPortResponse
import com.agyclient.app.data.SlashCommandItem
import com.agyclient.app.data.TerminalInfo
import com.agyclient.app.data.TerminalOutputChunk
import com.agyclient.app.data.TransportKind
import com.agyclient.app.data.UsageSnapshot
import com.agyclient.app.data.WorkspaceFileItem
import com.agyclient.app.diag.ConnectionLogStore
import com.agyclient.app.diag.TerminalChunkTransfer
import com.agyclient.app.proto.AntigravityProto
import com.agyclient.app.proto.BoqJspbCodec
import com.agyclient.app.proto.WireCodec
import com.agyclient.app.protocol.AdaptiveNetworkGuard
import com.agyclient.app.protocol.HostCapabilityRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * High-level Connect-RPC client combining:
 * 1) P2P WebRTC `"mesh-dc"` DataChannel when healthy
 * 2) Official Google Boq HTTP/2 `ProxyCommand` & `StreamProxyCommand` relay
 * 3) Direct 1-hop OnePlatform `JetskiRemoteAgentProxyService` for Cloud conversations
 * Backed by PocketIon-grade single-flight coalescing, host capability negative caching,
 * EWMA control/bulk RTT isolation, metadata shedding, and binary-first trajectory recovery.
 */
class AntigravityRpcClient(
    private val boqApi: BoqApiClient,
    private val meshClient: MeshWebRtcClient,
    val directCloud: DirectCloudClient = DirectCloudClient(boqApi)
) {
    private val _activeTransport = MutableStateFlow(TransportKind.DISCONNECTED)
    val activeTransport: StateFlow<TransportKind> = _activeTransport.asStateFlow()

    val hostCapabilities = HostCapabilityRegistry()
    val networkGuard = AdaptiveNetworkGuard()

    @Volatile
    var preferWebRtcP2p: Boolean = false

    private val singleFlightMutex = Mutex()
    private val inflightTrajectories = HashMap<String, CompletableDeferred<List<CascadeSummary>>>()
    private val inflightWorkspaces = HashMap<String, CompletableDeferred<List<String>>>()

    fun startMeshUpgrade(instanceUuid: String, force: Boolean = false) {
        if (!preferWebRtcP2p) {
            meshClient.disconnect()
            _activeTransport.value = TransportKind.HTTP2_RELAY
            return
        }
        _activeTransport.value = TransportKind.CONNECTING
        if (force) meshClient.reconnect(instanceUuid) else meshClient.connect(instanceUuid)
    }

    fun isMeshHealthy(instanceUuid: String): Boolean = meshClient.isConnectionHealthy(instanceUuid)

    suspend fun probeMeshHealth(instanceUuid: String, timeoutMs: Long = 2_500L): Boolean =
        meshClient.probeHealth(instanceUuid, timeoutMs)

    fun teardownMesh(reason: String) {
        meshClient.markStaleAndTeardown(reason)
        if (_activeTransport.value == TransportKind.WEBRTC_MESH) {
            _activeTransport.value = TransportKind.HTTP2_RELAY
        }
    }

    fun evictStaleConnections() {
        boqApi.evictIdleConnections()
    }

    fun disconnectMesh() {
        meshClient.disconnect()
        _activeTransport.value = TransportKind.DISCONNECTED
    }

    suspend fun listRemoteInstances(): List<RemoteInstance> {
        val startMs = System.currentTimeMillis()
        return try {
            val list = boqApi.listInstances()
            networkGuard.recordControlRtt(System.currentTimeMillis() - startMs, timedOut = false)
            list
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            val isTimeout = e.message?.contains("timeout", ignoreCase = true) == true || e is java.net.SocketTimeoutException
            networkGuard.recordControlRtt(System.currentTimeMillis() - startMs, timedOut = isTimeout)
            throw e
        }
    }

    suspend fun getStatus(instanceUuid: String): Boolean {
        val startMs = System.currentTimeMillis()
        return try {
            unaryJson(instanceUuid, "/exa.language_server_pb.LanguageServerService/GetStatus", "{}")
            networkGuard.recordControlRtt(System.currentTimeMillis() - startMs, timedOut = false)
            true
        } catch (_: Exception) {
            networkGuard.recordControlRtt(System.currentTimeMillis() - startMs, timedOut = true)
            false
        }
    }

    suspend fun getModelConfigs(instanceUuid: String): List<ModelOption> {
        if (networkGuard.isMetadataSheddingActive()) return emptyList()
        return try {
            val raw = unaryJson(
                instanceUuid,
                "/exa.language_server_pb.LanguageServerService/GetCascadeModelConfigData",
                "{}"
            )
            networkGuard.recordMetadataOutcome(true)
            var models = AntigravityProto.parseModelConfigDataJson(raw)
            val missingReset = models.any { it.remainingFraction != null && it.resetTime.isBlank() }
            if (models.isNotEmpty() && (missingReset || models.all { it.baseModelName.isBlank() })) {
                val availMap = fetchAvailableModelsQuotaFallback(instanceUuid)
                if (availMap.isNotEmpty()) {
                    models = models.map { m ->
                        val match = availMap[m.id.trim().lowercase()]
                            ?: availMap[m.modelEnum.trim().lowercase()]
                            ?: availMap[m.label.trim().lowercase()]
                        if (match != null) {
                            m.copy(
                                remainingFraction = m.remainingFraction ?: match.first,
                                resetTime = m.resetTime.ifBlank { match.second }
                            )
                        } else m
                    }
                }
            }
            val resetCount = models.count { it.resetTime.isNotBlank() }
            ConnectionLogStore.info("QUOTA", "Models parsed count=${models.size} withReset=$resetCount")
            models
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            networkGuard.recordMetadataOutcome(false)
            throw e
        }
    }

    private suspend fun fetchAvailableModelsQuotaFallback(instanceUuid: String): Map<String, Pair<Double?, String>> {
        if (!hostCapabilities.isMethodUnsupported(instanceUuid, "GetAvailableModels")) {
            try {
                val raw = unaryJson(
                    instanceUuid,
                    "/exa.language_server_pb.LanguageServerService/GetAvailableModels",
                    JSONObject().put("forceRefresh", true).toString()
                )
                val map = AntigravityProto.parseFetchAvailableModelsQuotaMap(raw)
                if (map.isNotEmpty()) return map
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                if (HostCapabilityRegistry.isMethodUnimplementedError(t)) {
                    hostCapabilities.recordMethodUnsupported(instanceUuid, "GetAvailableModels")
                }
                ConnectionLogStore.warn("QUOTA", "GetAvailableModels failed: ${t.message}")
            }
        }
        return runCatching {
            val directRaw = boqApi.postDirectCloudCodeJson("fetchAvailableModels", "{}")
            AntigravityProto.parseFetchAvailableModelsQuotaMap(directRaw)
        }.getOrDefault(emptyMap())
    }

    suspend fun getUserQuotaSnapshot(instanceUuid: String): UsageSnapshot = coroutineScope {
        if (networkGuard.isMetadataSheddingActive()) return@coroutineScope UsageSnapshot()
        val notes = ArrayList<String>()

        // 1. Resolve CodeAssist tier, available credits, and cloudaicompanionProject
        var codeAssist: UsageSnapshot? = null
        if (!hostCapabilities.isMethodUnsupported(instanceUuid, "GetLoadCodeAssist")) {
            try {
                val raw = unaryJson(
                    instanceUuid,
                    "/exa.language_server_pb.LanguageServerService/GetLoadCodeAssist",
                    JSONObject().put("forceRefresh", true).toString()
                )
                codeAssist = AntigravityProto.parseLoadCodeAssistJson(raw)
                ConnectionLogStore.info(
                    "QUOTA",
                    "GetLoadCodeAssist ok plan='${codeAssist.planName}' proj='${codeAssist.cloudAiCompanionProject.take(32)}' credits=${codeAssist.availableCredits}"
                )
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                if (HostCapabilityRegistry.isMethodUnimplementedError(t)) {
                    hostCapabilities.recordMethodUnsupported(instanceUuid, "GetLoadCodeAssist")
                }
                ConnectionLogStore.warn("QUOTA", "GetLoadCodeAssist failed: ${t.message}")
                notes.add("LoadCodeAssist:${t.message?.take(48)}")
            }
        }
        if (codeAssist == null || codeAssist.cloudAiCompanionProject.isBlank()) {
            try {
                val directRaw = boqApi.postDirectCloudCodeJson("loadCodeAssist", "{}")
                val directCa = AntigravityProto.parseLoadCodeAssistJson(directRaw)
                codeAssist = AntigravityProto.mergeAccountUsageSnapshots(codeAssist, directCa)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                ConnectionLogStore.warn("QUOTA", "Direct loadCodeAssist failed: ${t.message}")
            }
        }

        val project = codeAssist?.cloudAiCompanionProject.orEmpty()
        var quotaSnap: UsageSnapshot? = null

        // 2. Try desktop LanguageServerService/RetrieveUserQuotaSummary (official 5h + weekly + resetTime)
        if (!hostCapabilities.isMethodUnsupported(instanceUuid, "RetrieveUserQuotaSummary")) {
            try {
                val reqObj = JSONObject().apply {
                    put("forceRefresh", true)
                    if (project.isNotBlank()) {
                        put("request", JSONObject().put("project", project))
                    } else {
                        put("request", JSONObject())
                    }
                }
                val raw = unaryJson(
                    instanceUuid,
                    "/exa.language_server_pb.LanguageServerService/RetrieveUserQuotaSummary",
                    reqObj.toString()
                )
                val parsed = AntigravityProto.parseUserQuotaSummaryJson(raw)
                val withReset = parsed.quotaBuckets.count { it.resetTime.isNotBlank() }
                ConnectionLogStore.info(
                    "QUOTA",
                    "RetrieveUserQuotaSummary ok buckets=${parsed.quotaBuckets.size} withReset=$withReset"
                )
                if (parsed.quotaBuckets.isNotEmpty() || parsed.quotaSummaryDescription.isNotBlank()) {
                    quotaSnap = parsed
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                if (HostCapabilityRegistry.isMethodUnimplementedError(t)) {
                    hostCapabilities.recordMethodUnsupported(instanceUuid, "RetrieveUserQuotaSummary")
                }
                ConnectionLogStore.warn("QUOTA", "RetrieveUserQuotaSummary failed: ${t.message}")
                notes.add("RetrieveSummary:${t.message?.take(48)}")
            }
        }

        // 3. Fallback to desktop LanguageServerService/GetUserQuotaSummary
        if ((quotaSnap == null || quotaSnap.quotaBuckets.isEmpty()) &&
            !hostCapabilities.isMethodUnsupported(instanceUuid, "GetUserQuotaSummary")
        ) {
            try {
                val raw = unaryJson(
                    instanceUuid,
                    "/exa.language_server_pb.LanguageServerService/GetUserQuotaSummary",
                    "{}"
                )
                val parsed = AntigravityProto.parseUserQuotaSummaryJson(raw)
                ConnectionLogStore.info(
                    "QUOTA",
                    "GetUserQuotaSummary ok buckets=${parsed.quotaBuckets.size}"
                )
                if (parsed.quotaBuckets.isNotEmpty() || parsed.quotaSummaryDescription.isNotBlank()) {
                    quotaSnap = parsed
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                if (HostCapabilityRegistry.isMethodUnimplementedError(t)) {
                    hostCapabilities.recordMethodUnsupported(instanceUuid, "GetUserQuotaSummary")
                }
                ConnectionLogStore.warn("QUOTA", "GetUserQuotaSummary failed: ${t.message}")
                notes.add("GetSummary:${t.message?.take(48)}")
            }
        }

        // 4. Fallback directly to Google CloudCode OnePlatform `v1internal:retrieveUserQuotaSummary`
        if (quotaSnap == null || quotaSnap.quotaBuckets.isEmpty()) {
            try {
                val body = if (project.isNotBlank()) {
                    JSONObject().put("project", project).toString()
                } else "{}"
                val raw = boqApi.postDirectCloudCodeJson("retrieveUserQuotaSummary", body)
                val parsed = AntigravityProto.parseUserQuotaSummaryJson(raw)
                val withReset = parsed.quotaBuckets.count { it.resetTime.isNotBlank() }
                ConnectionLogStore.info(
                    "QUOTA",
                    "Direct v1internal:retrieveUserQuotaSummary ok buckets=${parsed.quotaBuckets.size} withReset=$withReset"
                )
                if (parsed.quotaBuckets.isNotEmpty() || parsed.quotaSummaryDescription.isNotBlank()) {
                    quotaSnap = parsed
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                ConnectionLogStore.warn("QUOTA", "Direct retrieveUserQuotaSummary failed: ${t.message}")
                notes.add("DirectSummary:${t.message?.take(48)}")
            }
        }

        // 5. Fallback directly to Google CloudCode OnePlatform `v1internal:retrieveUserQuota`
        if (quotaSnap == null || quotaSnap.quotaBuckets.isEmpty()) {
            try {
                val body = if (project.isNotBlank()) {
                    JSONObject().put("project", project).toString()
                } else "{}"
                val raw = boqApi.postDirectCloudCodeJson("retrieveUserQuota", body)
                val parsed = AntigravityProto.parseUserQuotaSummaryJson(raw)
                val withReset = parsed.quotaBuckets.count { it.resetTime.isNotBlank() }
                ConnectionLogStore.info(
                    "QUOTA",
                    "Direct v1internal:retrieveUserQuota ok buckets=${parsed.quotaBuckets.size} withReset=$withReset"
                )
                if (parsed.quotaBuckets.isNotEmpty()) {
                    quotaSnap = parsed
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                ConnectionLogStore.warn("QUOTA", "Direct retrieveUserQuota failed: ${t.message}")
                notes.add("DirectQuota:${t.message?.take(48)}")
            }
        }

        val merged = AntigravityProto.mergeAccountUsageSnapshots(quotaSnap, codeAssist)
        if (merged.quotaBuckets.isEmpty() && notes.isNotEmpty()) {
            merged.copy(quotaFetchNote = notes.distinct().joinToString("; "))
        } else {
            merged
        }
    }

    suspend fun getWorkspaceInfos(instanceUuid: String): List<String> {
        val existing: CompletableDeferred<List<String>>?
        var created: CompletableDeferred<List<String>>? = null
        singleFlightMutex.withLock {
            existing = inflightWorkspaces[instanceUuid]
            if (existing == null) {
                created = CompletableDeferred()
                inflightWorkspaces[instanceUuid] = created!!
            }
        }
        if (existing != null) return existing.await()

        val deferred = created!!
        return try {
            val raw = unaryJson(
                instanceUuid,
                "/exa.language_server_pb.LanguageServerService/GetWorkspaceInfos",
                "{}"
            )
            val parsed = AntigravityProto.parseWorkspaceInfosJson(raw)
            deferred.complete(parsed)
            parsed
        } catch (t: Throwable) {
            deferred.completeExceptionally(t)
            throw t
        } finally {
            singleFlightMutex.withLock {
                if (inflightWorkspaces[instanceUuid] === deferred) {
                    inflightWorkspaces.remove(instanceUuid)
                }
            }
        }
    }

    /**
     * Single-flight coalesced conversation fetch merging:
     * 1) Desktop `GetAllCascadeTrajectories({})`
     * 2) Desktop `JetboxSubscribeToSummaries` persisted histories
     * 3) Direct Cloud `JetskiRemoteAgentProxyService/ListConversations`
     */
    suspend fun getAllCascadeTrajectories(
        instanceUuid: String,
        waitForFullHistory: Boolean = true,
        onPartialUpdate: (suspend (List<CascadeSummary>) -> Unit)? = null
    ): List<CascadeSummary> {
        val existing: CompletableDeferred<List<CascadeSummary>>?
        var created: CompletableDeferred<List<CascadeSummary>>? = null
        singleFlightMutex.withLock {
            existing = inflightTrajectories[instanceUuid]
            if (existing == null) {
                created = CompletableDeferred()
                inflightTrajectories[instanceUuid] = created!!
            }
        }
        if (existing != null) return existing.await()

        val deferred = created!!
        return try {
            val result = withTimeout(if (waitForFullHistory) 22_000L else 12_000L) {
                fetchMergedTrajectoriesUncoalesced(
                    instanceUuid = instanceUuid,
                    waitForFullHistory = waitForFullHistory,
                    onPartialUpdate = onPartialUpdate
                )
            }
            deferred.complete(result)
            result
        } catch (t: Throwable) {
            deferred.completeExceptionally(t)
            throw t
        } finally {
            singleFlightMutex.withLock {
                if (inflightTrajectories[instanceUuid] === deferred) {
                    inflightTrajectories.remove(instanceUuid)
                }
            }
        }
    }

    suspend fun listProjects(instanceUuid: String): List<ProjectItem> {
        if (hostCapabilities.isMethodUnsupported(instanceUuid, "ListProjects")) {
            return emptyList()
        }
        return try {
            val rawIds = unaryJson(
                instanceUuid,
                "/exa.language_server_pb.LanguageServerService/ListProjects",
                "{}"
            )
            val ids = AntigravityProto.parseListProjectIdsJson(rawIds)
            if (ids.isEmpty()) return emptyList()
            if (hostCapabilities.isMethodUnsupported(instanceUuid, "ReadProjects")) {
                return ids.map { ProjectItem(id = it, name = it) }
            }
            val result = ArrayList<ProjectItem>(ids.size)
            for (batch in ids.chunked(50)) {
                val reqBody = JSONObject().put("ids", JSONArray(batch)).toString()
                val rawProj = unaryJson(
                    instanceUuid,
                    "/exa.language_server_pb.LanguageServerService/ReadProjects",
                    reqBody
                )
                result.addAll(AntigravityProto.parseReadProjectsJson(rawProj))
            }
            ConnectionLogStore.info("RPC", "listProjects ok count=${result.size}")
            result
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            ConnectionLogStore.warn("RPC", "listProjects skipped: ${t.message}")
            emptyList()
        }
    }

    suspend fun searchAllConversations(
        instanceUuid: String,
        query: String = "",
        limit: Int = 200
    ): List<CascadeSummary> = coroutineScope {
        if (hostCapabilities.isMethodUnsupported(instanceUuid, "SearchConversations")) {
            return@coroutineScope emptyList()
        }
        val activeDef = async {
            runCatching {
                val body = JSONObject().apply {
                    put("query", query)
                    put("limit", limit)
                    put("filters", JSONObject().put("includeSideQuestions", false))
                }.toString()
                val raw = unaryJson(
                    instanceUuid,
                    "/exa.language_server_pb.LanguageServerService/SearchConversations",
                    body
                )
                AntigravityProto.parseSearchConversationsJson(raw)
            }.getOrDefault(emptyList())
        }
        val archivedDef = async {
            if (query.isNotBlank()) emptyList() else runCatching {
                val body = JSONObject().apply {
                    put("query", "")
                    put("limit", 100)
                    put("filters", JSONObject().put("archivedOnly", true).put("includeSideQuestions", false))
                }.toString()
                val raw = unaryJson(
                    instanceUuid,
                    "/exa.language_server_pb.LanguageServerService/SearchConversations",
                    body
                )
                AntigravityProto.parseSearchConversationsJson(raw)
            }.getOrDefault(emptyList())
        }
        val merged = LinkedHashMap<String, CascadeSummary>()
        for (item in archivedDef.await() + activeDef.await()) {
            merged[item.cascadeId] = mergeSummary(merged[item.cascadeId], item)
        }
        merged.values.toList()
    }

    private suspend fun fetchMergedTrajectoriesUncoalesced(
        instanceUuid: String,
        waitForFullHistory: Boolean,
        onPartialUpdate: (suspend (List<CascadeSummary>) -> Unit)? = null
    ): List<CascadeSummary> = coroutineScope {
        val merged = LinkedHashMap<String, CascadeSummary>()
        val mergeLock = Mutex()
        val startMs = System.currentTimeMillis()
        ConnectionLogStore.info("RPC", "getAllCascadeTrajectories start uuid=${instanceUuid.take(12)} full=$waitForFullHistory")

        suspend fun publishMerged(items: List<CascadeSummary>, preferNewerTitle: Boolean) {
            if (items.isEmpty()) return
            val snapshot = mergeLock.withLock {
                for (item in items) {
                    merged[item.cascadeId] = if (preferNewerTitle) {
                        mergeSummary(merged[item.cascadeId], item)
                    } else {
                        merged[item.cascadeId]?.let { existing -> mergeSummary(item, existing) } ?: item
                    }
                }
                AntigravityProto.sortSummaries(merged.values.toList())
            }
            if (onPartialUpdate != null && snapshot.isNotEmpty()) {
                runCatching { onPartialUpdate(snapshot) }
            }
        }

        var unaryErr: Throwable? = null
        var unaryCount = 0
        var unaryMs = 0L
        val unaryDeferred = async {
            val t0 = System.currentTimeMillis()
            try {
                val reqBody = JSONObject().put("excludeSubtrajectories", true).toString()
                val raw = withTimeoutOrNull(14_000L) {
                    unaryJson(
                        instanceUuid,
                        "/exa.language_server_pb.LanguageServerService/GetAllCascadeTrajectories",
                        reqBody
                    )
                } ?: throw BoqApiClient.BoqRpcException(504, 4, "GetAllCascadeTrajectories timeout (14s)")
                val list = AntigravityProto.parseTrajectoriesJson(raw)
                unaryMs = System.currentTimeMillis() - t0
                unaryCount = list.size
                networkGuard.recordControlRtt(unaryMs, timedOut = false)
                publishMerged(list, preferNewerTitle = true)
                list
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                unaryMs = System.currentTimeMillis() - t0
                networkGuard.recordControlRtt(unaryMs, timedOut = true)
                unaryErr = t
                ConnectionLogStore.warn("RPC", "GetAllCascadeTrajectories failed ${unaryMs}ms: ${t.message}")
                emptyList()
            }
        }

        var jetboxCount = 0
        var jetboxMs = 0L
        val jetboxDeferred = async {
            val t0 = System.currentTimeMillis()
            val list = fetchJetboxSummariesSnapshot(
                instanceUuid = instanceUuid,
                maxWaitMs = if (waitForFullHistory) 9_500L else 3_200L,
                idleQuiesceMs = if (waitForFullHistory) 1_100L else 550L,
                onBatch = { batch -> publishMerged(batch, preferNewerTitle = true) }
            )
            jetboxMs = System.currentTimeMillis() - t0
            jetboxCount = list.size
            publishMerged(list, preferNewerTitle = true)
            list
        }

        var searchCount = 0
        var searchMs = 0L
        val searchDeferred = async {
            if (!waitForFullHistory) return@async emptyList<CascadeSummary>()
            val t0 = System.currentTimeMillis()
            val list = runCatching {
                withTimeoutOrNull(10_000L) { searchAllConversations(instanceUuid, "", 200) } ?: emptyList()
            }.getOrDefault(emptyList())
            searchMs = System.currentTimeMillis() - t0
            searchCount = list.size
            publishMerged(list, preferNewerTitle = false)
            list
        }

        var cloudCount = 0
        var cloudMs = 0L
        val cloudDeferred = async {
            if (directCloud.directCloudUnavailable) {
                return@async emptyList<CascadeSummary>()
            }
            val t0 = System.currentTimeMillis()
            val list = runCatching {
                withTimeoutOrNull(4_000L) { directCloud.listConversations(50) } ?: emptyList()
            }.getOrDefault(emptyList())
            cloudMs = System.currentTimeMillis() - t0
            cloudCount = list.size
            publishMerged(list, preferNewerTitle = false)
            list
        }

        val unaryList = unaryDeferred.await()
        val jetboxList = jetboxDeferred.await()
        val searchList = searchDeferred.await()
        val cloudList = cloudDeferred.await()
        val totalMs = System.currentTimeMillis() - startMs

        if (unaryList.isEmpty() && jetboxList.isEmpty() && searchList.isEmpty() && cloudList.isEmpty() && unaryErr != null) {
            ConnectionLogStore.error(
                "RPC",
                "getAllCascadeTrajectories FAILED ${totalMs}ms (unary=${unaryMs}ms, jetbox=${jetboxMs}ms, search=${searchMs}ms, cloud=${cloudMs}ms)",
                unaryErr
            )
            throw unaryErr!!
        }

        val finalSorted = mergeLock.withLock {
            for (item in searchList) merged[item.cascadeId] = merged[item.cascadeId]?.let { mergeSummary(item, it) } ?: item
            for (item in cloudList) merged[item.cascadeId] = merged[item.cascadeId]?.let { mergeSummary(item, it) } ?: item
            for (item in jetboxList) merged[item.cascadeId] = mergeSummary(merged[item.cascadeId], item)
            for (item in unaryList) merged[item.cascadeId] = mergeSummary(merged[item.cascadeId], item)
            AntigravityProto.sortSummaries(merged.values.toList())
        }
        ConnectionLogStore.info(
            "RPC",
            "getAllCascadeTrajectories done ${totalMs}ms total=${finalSorted.size} " +
                "(unary=$unaryCount/${unaryMs}ms jetbox=$jetboxCount/${jetboxMs}ms search=$searchCount/${searchMs}ms cloud=$cloudCount/${cloudMs}ms)"
        )
        finalSorted
    }

    private fun mergeSummary(older: CascadeSummary?, newer: CascadeSummary): CascadeSummary {
        if (older == null) return newer
        return CascadeSummary(
            cascadeId = newer.cascadeId,
            trajectoryId = newer.trajectoryId.ifBlank { older.trajectoryId },
            title = if ((newer.title.startsWith("会话 ") || newer.title.startsWith("Session ")) &&
                !(older.title.startsWith("会话 ") || older.title.startsWith("Session "))
            ) older.title else newer.title,
            status = if (newer.status != com.agyclient.app.data.CascadeRunStatus.UNSPECIFIED) newer.status else older.status,
            stepCount = maxOf(older.stepCount, newer.stepCount),
            workspaces = newer.workspaces.ifEmpty { older.workspaces },
            lastModifiedTime = newer.lastModifiedTime.ifBlank { older.lastModifiedTime },
            waitingStepCount = maxOf(older.waitingStepCount, newer.waitingStepCount),
            updatedAtMs = maxOf(older.updatedAtMs, newer.updatedAtMs),
            pinned = newer.pinned || older.pinned,
            archived = newer.archived || older.archived,
            branchName = newer.branchName.ifBlank { older.branchName },
            relativeTimeLabel = newer.relativeTimeLabel.ifBlank { older.relativeTimeLabel },
            isCloud = newer.isCloud || older.isCloud,
            pendingCommandPreview = newer.pendingCommandPreview.ifBlank { older.pendingCommandPreview },
            pendingStepIndex = newer.pendingStepIndex ?: older.pendingStepIndex,
            lastUserInputStepIndex = newer.lastUserInputStepIndex ?: older.lastUserInputStepIndex,
            projectId = newer.projectId.ifBlank { older.projectId },
            projectName = newer.projectName.ifBlank { older.projectName }
        )
    }

    private suspend fun fetchJetboxSummariesSnapshot(
        instanceUuid: String,
        maxWaitMs: Long,
        idleQuiesceMs: Long,
        onBatch: (suspend (List<CascadeSummary>) -> Unit)? = null
    ): List<CascadeSummary> {
        if (hostCapabilities.isMethodUnsupported(instanceUuid, "JetboxSubscribeToSummaries")) {
            return emptyList()
        }
        val collector = LinkedHashMap<String, CascadeSummary>()
        val rpcPath = "/exa.language_server_pb.LanguageServerService/JetboxSubscribeToSummaries"
        val reqBytes = WireCodec.encodeConnectEnvelope("{}".toByteArray(Charsets.UTF_8))
        val headers = mapOf(
            "x-is-streaming" to "true",
            "content-type" to "application/connect+json",
            "connect-protocol-version" to "1",
            "connect-accept-encoding" to "gzip",
            "x-jetski-remote-control-user-agent" to "PocketAntigravity-Android/2.0"
        )
        val decoder = WireCodec.ConnectStreamDecoder()
        val settleDone = CompletableDeferred<Unit>()

        withTimeoutOrNull<Unit>(maxWaitMs) {
            coroutineScope {
                var settleJob: Job? = null
                val streamJob = launch {
                    val chunkHandler: suspend (BoqJspbCodec.ProxyResponseData) -> Unit = { resp ->
                        if (resp.payload.isNotEmpty()) {
                            val raw = WireCodec.decompressGzipIfNeeded(resp.payload)
                            val txt = String(raw, Charsets.UTF_8).trimStart()
                            val batch = ArrayList<CascadeSummary>()
                            if (txt.startsWith("{")) {
                                val delta = AntigravityProto.parseJetboxSummariesDeltaJson(txt)
                                delta.updates.forEach {
                                    collector[it.cascadeId] = it
                                    batch.add(it)
                                }
                                delta.deletes.forEach { collector.remove(it) }
                            } else {
                                for (frame in decoder.feed(raw)) {
                                    if (frame.flags == 0 || frame.flags == 1) {
                                        val frameBytes = if ((frame.flags and 1) != 0) {
                                            WireCodec.decompressGzipIfNeeded(frame.payload)
                                        } else {
                                            frame.payload
                                        }
                                        val jsonStr = String(frameBytes, Charsets.UTF_8)
                                        val delta = AntigravityProto.parseJetboxSummariesDeltaJson(jsonStr)
                                        delta.updates.forEach {
                                            collector[it.cascadeId] = it
                                            batch.add(it)
                                        }
                                        delta.deletes.forEach { collector.remove(it) }
                                    } else if ((frame.flags and 2) != 0) {
                                        settleDone.complete(Unit)
                                    }
                                }
                            }
                            if (batch.isNotEmpty() && onBatch != null) {
                                runCatching { onBatch(batch) }
                            }
                            if (collector.isNotEmpty()) {
                                settleJob?.cancel()
                                settleJob = launch {
                                    delay(idleQuiesceMs)
                                    settleDone.complete(Unit)
                                }
                            }
                        }
                    }
                    try {
                        if (preferWebRtcP2p && meshClient.isMeshReady.value) {
                            try {
                                meshClient.streamProxyCommand(instanceUuid, rpcPath, reqBytes, headers, chunkHandler)
                            } catch (c: CancellationException) {
                                throw c
                            } catch (_: Exception) {
                                boqApi.streamProxyCommand(instanceUuid, rpcPath, reqBytes, headers, chunkHandler)
                            }
                        } else {
                            boqApi.streamProxyCommand(instanceUuid, rpcPath, reqBytes, headers, chunkHandler)
                        }
                    } catch (c: CancellationException) {
                        throw c
                    } catch (t: Throwable) {
                        if (HostCapabilityRegistry.isMethodUnimplementedError(t)) {
                            hostCapabilities.recordMethodUnsupported(instanceUuid, "JetboxSubscribeToSummaries")
                        }
                    } finally {
                        settleDone.complete(Unit)
                    }
                }
                settleDone.await()
                settleJob?.cancel()
                streamJob.cancel()
            }
        }
        return collector.values.toList()
    }

    suspend fun streamJetboxSummaries(
        instanceUuid: String,
        onDelta: suspend (AntigravityProto.JetboxSummariesDelta) -> Unit
    ) {
        if (hostCapabilities.isMethodUnsupported(instanceUuid, "JetboxSubscribeToSummaries")) return
        val rpcPath = "/exa.language_server_pb.LanguageServerService/JetboxSubscribeToSummaries"
        val reqBytes = WireCodec.encodeConnectEnvelope("{}".toByteArray(Charsets.UTF_8))
        val headers = mapOf(
            "x-is-streaming" to "true",
            "content-type" to "application/connect+json",
            "connect-protocol-version" to "1",
            "connect-accept-encoding" to "gzip",
            "x-jetski-remote-control-user-agent" to "PocketAntigravity-Android/2.0"
        )
        val decoder = WireCodec.ConnectStreamDecoder()
        val chunkHandler: suspend (BoqJspbCodec.ProxyResponseData) -> Unit = { resp ->
            if (resp.payload.isNotEmpty()) {
                val raw = WireCodec.decompressGzipIfNeeded(resp.payload)
                val txt = String(raw, Charsets.UTF_8).trimStart()
                if (txt.startsWith("{")) {
                    val delta = AntigravityProto.parseJetboxSummariesDeltaJson(txt)
                    if (delta.updates.isNotEmpty() || delta.deletes.isNotEmpty()) onDelta(delta)
                } else {
                    for (frame in decoder.feed(raw)) {
                        if (frame.flags == 0 || frame.flags == 1) {
                            val frameBytes = if ((frame.flags and 1) != 0) {
                                WireCodec.decompressGzipIfNeeded(frame.payload)
                            } else {
                                frame.payload
                            }
                            val delta = AntigravityProto.parseJetboxSummariesDeltaJson(String(frameBytes, Charsets.UTF_8))
                            if (delta.updates.isNotEmpty() || delta.deletes.isNotEmpty()) onDelta(delta)
                        }
                    }
                }
            }
        }
        try {
            if (preferWebRtcP2p && meshClient.isMeshReady.value) {
                try {
                    meshClient.streamProxyCommand(instanceUuid, rpcPath, reqBytes, headers, chunkHandler)
                    return
                } catch (c: CancellationException) {
                    throw c
                } catch (_: Exception) {
                }
            }
            boqApi.streamProxyCommand(instanceUuid, rpcPath, reqBytes, headers, chunkHandler)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            if (HostCapabilityRegistry.isMethodUnimplementedError(t)) {
                hostCapabilities.recordMethodUnsupported(instanceUuid, "JetboxSubscribeToSummaries")
            }
            throw t
        }
    }

    suspend fun loadTrajectory(instanceUuid: String, cascadeId: String) {
        if (hostCapabilities.isWoken(instanceUuid, cascadeId)) return
        unaryJson(
            instanceUuid,
            "/exa.language_server_pb.LanguageServerService/LoadTrajectory",
            JSONObject().put("cascadeId", cascadeId).toString()
        )
        hostCapabilities.markWoken(instanceUuid, cascadeId)
    }

    suspend fun getCascadeTrajectoryStepsProto(
        instanceUuid: String,
        cascadeId: String,
        trajectoryId: String = "",
        stepOffset: Int = 0
    ): List<CascadeStepItem> {
        val profile = hostCapabilities.profile(instanceUuid)
        if (!profile.protoStepsUnsupported) {
            val reqBytes = AntigravityProto.encodeGetStepsProtoRequest(cascadeId, stepOffset)
            val headers = mapOf(
                "x-is-streaming" to "false",
                "content-type" to "application/proto",
                "accept" to "application/proto",
                "connect-protocol-version" to "1",
                "accept-encoding" to "gzip",
                "x-jetski-remote-control-user-agent" to "PocketAntigravity-Android/2.0"
            )
            val rpcPath = "/exa.language_server_pb.LanguageServerService/GetCascadeTrajectorySteps"
            try {
                val res = if (preferWebRtcP2p && meshClient.isMeshReady.value) {
                    try {
                        meshClient.proxyCommand(instanceUuid, rpcPath, reqBytes, headers)
                    } catch (_: Exception) {
                        boqApi.proxyCommand(instanceUuid, rpcPath, reqBytes, headers)
                    }
                } else {
                    boqApi.proxyCommand(instanceUuid, rpcPath, reqBytes, headers)
                }
                val payload = WireCodec.decompressGzipIfNeeded(res.payload)
                val txt = String(payload, Charsets.UTF_8).trimStart()
                return if (txt.startsWith("{")) {
                    AntigravityProto.parseCascadeTrajectoryStepsJson(txt, trajectoryId, stepOffset)
                } else {
                    AntigravityProto.decodeGetStepsProtoResponse(payload, trajectoryId, stepOffset)
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                if (HostCapabilityRegistry.isBinaryProtoUnsupportedError(t)) {
                    profile.protoStepsUnsupported = true
                } else {
                    throw t
                }
            }
        }
        return getCascadeTrajectoryStepsJsonAdaptive(instanceUuid, cascadeId, trajectoryId, stepOffset)
    }

    private suspend fun getCascadeTrajectoryStepsJsonAdaptive(
        instanceUuid: String,
        cascadeId: String,
        trajectoryId: String,
        stepOffset: Int
    ): List<CascadeStepItem> {
        val raw = try {
            val body = JSONObject().apply {
                put("cascadeId", cascadeId)
                put("stepOffset", stepOffset)
                put("trajectoryVerbosity", "CLIENT_TRAJECTORY_VERBOSITY_PROD_UI")
            }.toString()
            unaryJson(
                instanceUuid,
                "/exa.language_server_pb.LanguageServerService/GetCascadeTrajectorySteps",
                body
            )
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            if (HostCapabilityRegistry.isJsonPayloadLimitError(t)) {
                val adaptiveCount = (networkGuard.recommendedHistoryPageSize() / 2).coerceAtLeast(8)
                hostCapabilities.recordJsonCeiling(instanceUuid, cascadeId, adaptiveCount)
            }
            throw t
        }
        val parsed = AntigravityProto.parseCascadeTrajectoryStepsJson(raw, trajectoryId, stepOffset)
        HostCapabilityRegistry.extractJsonTruncationCeiling(raw, parsed.size)?.let { ceiling ->
            hostCapabilities.recordJsonCeiling(instanceUuid, cascadeId, ceiling)
        }
        return parsed
    }

    suspend fun fetchBoundedStepsPage(
        instanceUuid: String,
        cascadeId: String,
        startIndex: Int,
        endIndexExclusive: Int
    ): List<CascadeStepItem> {
        val pageSize = (endIndexExclusive - startIndex).coerceAtLeast(1)
            .coerceAtMost(networkGuard.recommendedHistoryPageSize())
        val effectiveStart = (endIndexExclusive - pageSize).coerceAtLeast(0)
        val collected = LinkedHashMap<Int, CascadeStepItem>()
        val done = CompletableDeferred<Unit>()
        try {
            withTimeoutOrNull<Unit>(8_000L) {
                coroutineScope {
                    var settleJob: Job? = null
                    val job = launch {
                        try {
                            streamAgentStateUpdates(
                                instanceUuid = instanceUuid,
                                conversationId = cascadeId,
                                subscriberId = "page-${UUID.randomUUID()}",
                                startIndex = effectiveStart,
                                endIndexExclusive = endIndexExclusive.coerceAtLeast(effectiveStart + 1)
                            ) { ev ->
                                for (s in ev.updatedSteps) {
                                    if (s.index in effectiveStart until endIndexExclusive) {
                                        collected[s.index] = s
                                    }
                                }
                                if (collected.size >= (endIndexExclusive - effectiveStart)) {
                                    settleJob?.cancel()
                                    done.complete(Unit)
                                } else if (collected.isNotEmpty() && settleJob == null) {
                                    settleJob = launch {
                                        delay(100L)
                                        done.complete(Unit)
                                    }
                                }
                            }
                        } catch (_: Exception) {
                        } finally {
                            done.complete(Unit)
                        }
                    }
                    done.await()
                    settleJob?.cancel()
                    job.cancel()
                }
            }
        } catch (_: Exception) {
        }
        if (collected.isNotEmpty()) {
            return collected.entries.sortedBy { it.key }.map { it.value }
        }
        return getCascadeTrajectoryStepsProto(instanceUuid, cascadeId, "", effectiveStart)
            .filter { it.index in effectiveStart until endIndexExclusive }
    }

    suspend fun requestAgentStatePageUpdate(
        instanceUuid: String,
        conversationId: String,
        subscriberId: String,
        startIndex: Int,
        endIndexExclusive: Int
    ) {
        val body = AntigravityProto.encodeRequestAgentStatePageUpdateJson(
            conversationId = conversationId,
            subscriberId = subscriberId,
            startIndex = startIndex,
            endIndexExclusive = endIndexExclusive
        )
        unaryJson(
            instanceUuid = instanceUuid,
            rpcPath = "/exa.language_server_pb.LanguageServerService/RequestAgentStatePageUpdate",
            jsonBody = body
        )
    }

    suspend fun startCascade(
        instanceUuid: String,
        workspaceUris: List<String> = emptyList(),
        initialPrompt: String = "",
        modelEnum: String? = null,
        isCloud: Boolean = false
    ): String {
        if (isCloud || workspaceUris.any { it.startsWith("cloud://") }) {
            return runCatching {
                directCloud.startCascade(initialPrompt, modelEnum)
            }.getOrElse {
                startDesktopCascade(instanceUuid, workspaceUris)
            }
        }
        return startDesktopCascade(instanceUuid, workspaceUris)
    }

    private suspend fun startDesktopCascade(instanceUuid: String, workspaceUris: List<String>): String {
        val raw = unaryJson(
            instanceUuid,
            "/exa.language_server_pb.LanguageServerService/StartCascade",
            AntigravityProto.encodeStartCascadeJson(workspaceUris)
        )
        val cid = JSONObject(raw).optString("cascadeId", "")
        require(cid.isNotBlank()) { "StartCascade returned empty cascadeId" }
        return cid
    }

    suspend fun sendUserMessage(
        instanceUuid: String,
        cascadeId: String,
        text: String,
        modelEnum: String?,
        clientMessageId: String = UUID.randomUUID().toString(),
        isCloud: Boolean = DirectCloudClient.isCloudCascadeId(cascadeId),
        attachments: List<PromptAttachment> = emptyList(),
        orchestratorOptions: OrchestratorOptions? = null,
        isOrchestratorModel: Boolean = false
    ) {
        val hasBinaryMedia = attachments.any { it.inlineText == null && it.base64Data.isNotBlank() }
        val textWithInlineAttachments = buildString {
            append(text.ifBlank { if (attachments.isNotEmpty()) "请查看附带的文件/截图。" else "" })
            attachments.forEach { att ->
                val txt = att.inlineText
                if (txt != null) {
                    if (isNotEmpty()) append("\n")
                    append("\n[附件文件: ").append(att.fileName).append("]\n```\n")
                    append(txt).append("\n```")
                }
            }
        }
        if ((isCloud || DirectCloudClient.isCloudCascadeId(cascadeId)) && !hasBinaryMedia) {
            try {
                directCloud.sendUserMessage(cascadeId, textWithInlineAttachments, modelEnum, clientMessageId)
                _activeTransport.value = TransportKind.HTTP2_RELAY
                return
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                if (instanceUuid.isBlank()) throw e
                // Fall back to Desktop Relay if available
            }
        }
        val body = AntigravityProto.encodeSendUserCascadeMessageJson(
            cascadeId = cascadeId,
            text = text,
            modelEnum = modelEnum,
            clientMessageId = clientMessageId,
            attachments = attachments,
            orchestratorOptions = orchestratorOptions,
            isOrchestratorModel = isOrchestratorModel
        )
        unaryJson(
            instanceUuid,
            "/exa.language_server_pb.LanguageServerService/SendUserCascadeMessage",
            body
        )
    }

    suspend fun handleUserInteraction(
        instanceUuid: String,
        cascadeId: String,
        interaction: PendingInteraction,
        approve: Boolean,
        scope: String = "PERMISSION_SCOPE_ONCE",
        commandOverride: String? = null,
        selectedOptionId: String? = null,
        selectedOptionIds: List<String> = emptyList(),
        customResponse: String? = null,
        isCloud: Boolean = DirectCloudClient.isCloudCascadeId(cascadeId)
    ) {
        val ids = when {
            selectedOptionIds.isNotEmpty() -> selectedOptionIds
            !selectedOptionId.isNullOrBlank() -> listOf(selectedOptionId)
            else -> emptyList()
        }
        if (isCloud || DirectCloudClient.isCloudCascadeId(cascadeId)) {
            try {
                directCloud.handleUserInteraction(
                    cascadeId = cascadeId,
                    interaction = interaction,
                    approve = approve,
                    scope = scope,
                    commandOverride = commandOverride,
                    selectedOptionIds = ids,
                    customResponse = customResponse
                )
                return
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                if (instanceUuid.isBlank()) throw e
            }
        }
        val body = AntigravityProto.encodeHandleInteractionWithCascadeJson(
            cascadeId = cascadeId,
            interaction = interaction,
            approve = approve,
            scope = scope,
            commandOverride = commandOverride,
            selectedOptionId = selectedOptionId,
            selectedOptionIds = ids,
            customResponse = customResponse
        )
        unaryJson(
            instanceUuid,
            "/exa.language_server_pb.LanguageServerService/HandleCascadeUserInteraction",
            body
        )
    }

    suspend fun cancelInvocation(
        instanceUuid: String,
        cascadeId: String,
        isCloud: Boolean = DirectCloudClient.isCloudCascadeId(cascadeId)
    ) {
        if (isCloud || DirectCloudClient.isCloudCascadeId(cascadeId)) {
            try {
                directCloud.cancelCascade(cascadeId)
                return
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                if (instanceUuid.isBlank()) throw e
            }
        }
        unaryJson(
            instanceUuid,
            "/exa.language_server_pb.LanguageServerService/CancelCascadeInvocation",
            JSONObject().put("cascadeId", cascadeId).toString()
        )
    }

    // -------------------------------------------------------------------------
    // Annotations, Lifecycle & History Manipulation
    // -------------------------------------------------------------------------

    suspend fun pinCascade(
        instanceUuid: String,
        cascadeId: String,
        pinned: Boolean,
        isCloud: Boolean = DirectCloudClient.isCloudCascadeId(cascadeId)
    ) {
        if (isCloud || DirectCloudClient.isCloudCascadeId(cascadeId)) {
            runCatching { directCloud.upsertConversationConfig(cascadeId, pinned = pinned); return }
        }
        unaryJson(
            instanceUuid,
            "/exa.language_server_pb.LanguageServerService/UpdateConversationAnnotations",
            AntigravityProto.encodeUpdateAnnotationsJson(cascadeId, pinned = pinned)
        )
    }

    suspend fun archiveCascade(
        instanceUuid: String,
        cascadeId: String,
        archived: Boolean,
        isCloud: Boolean = DirectCloudClient.isCloudCascadeId(cascadeId)
    ) {
        if (isCloud || DirectCloudClient.isCloudCascadeId(cascadeId)) {
            runCatching { directCloud.upsertConversationConfig(cascadeId, archived = archived); return }
        }
        unaryJson(
            instanceUuid,
            "/exa.language_server_pb.LanguageServerService/UpdateConversationAnnotations",
            AntigravityProto.encodeUpdateAnnotationsJson(cascadeId, archived = archived)
        )
    }

    suspend fun renameCascade(
        instanceUuid: String,
        cascadeId: String,
        newTitle: String,
        isCloud: Boolean = DirectCloudClient.isCloudCascadeId(cascadeId)
    ) {
        if (isCloud || DirectCloudClient.isCloudCascadeId(cascadeId)) {
            runCatching { directCloud.upsertConversationConfig(cascadeId, title = newTitle); return }
        }
        unaryJson(
            instanceUuid,
            "/exa.language_server_pb.LanguageServerService/UpdateConversationAnnotations",
            AntigravityProto.encodeUpdateAnnotationsJson(cascadeId, title = newTitle)
        )
    }

    suspend fun deleteCascade(
        instanceUuid: String,
        cascadeId: String,
        isCloud: Boolean = DirectCloudClient.isCloudCascadeId(cascadeId)
    ) {
        if (isCloud || DirectCloudClient.isCloudCascadeId(cascadeId)) {
            runCatching { directCloud.deleteConversation(cascadeId); return }
        }
        unaryJson(
            instanceUuid,
            "/exa.language_server_pb.LanguageServerService/DeleteCascadeTrajectory",
            JSONObject().put("cascadeId", cascadeId).toString()
        )
    }

    suspend fun revertToStep(
        instanceUuid: String,
        cascadeId: String,
        stepIndex: Int,
        conversationOnly: Boolean = false,
        isCloud: Boolean = DirectCloudClient.isCloudCascadeId(cascadeId)
    ) {
        if (isCloud || DirectCloudClient.isCloudCascadeId(cascadeId)) {
            directCloud.revertCascadeToStep(cascadeId, stepIndex, conversationOnly)
            return
        }
        val body = JSONObject().apply {
            put("cascadeId", cascadeId)
            put("stepIndex", stepIndex)
            put("conversationOnly", conversationOnly)
        }.toString()
        unaryJson(instanceUuid, "/exa.language_server_pb.LanguageServerService/RevertToCascadeStep", body)
    }

    suspend fun forkConversation(
        instanceUuid: String,
        cascadeId: String,
        forkAtStepIndex: Int? = null,
        isCloud: Boolean = DirectCloudClient.isCloudCascadeId(cascadeId)
    ): String {
        if (isCloud || DirectCloudClient.isCloudCascadeId(cascadeId)) {
            val id = directCloud.forkConversation(cascadeId, forkAtStepIndex)
            if (id.isNotBlank()) return id
        }
        val body = JSONObject().apply {
            put("sourceConversationId", cascadeId)
            if (forkAtStepIndex != null && forkAtStepIndex >= 0) {
                put("forkAtStepIndex", forkAtStepIndex)
            }
        }.toString()
        val raw = unaryJson(instanceUuid, "/exa.language_server_pb.LanguageServerService/ForkConversation", body)
        val obj = JSONObject(raw)
        return obj.optString("newConversationId", "")
            .ifBlank { obj.optString("cascadeId", "") }
    }

    // -------------------------------------------------------------------------
    // Turn Diff Review & Git VCS
    // -------------------------------------------------------------------------

    suspend fun getTurnDiff(
        instanceUuid: String,
        cascadeId: String,
        stepIndex: Int? = null,
        isCloud: Boolean = DirectCloudClient.isCloudCascadeId(cascadeId)
    ): List<FilePatchDiff> {
        if (isCloud || DirectCloudClient.isCloudCascadeId(cascadeId)) {
            runCatching { return directCloud.getTurnDiff(cascadeId, stepIndex) }
        }
        if (stepIndex == null && !hostCapabilities.isMethodUnsupported(instanceUuid, "GetTrajectoryFileDiffs")) {
            try {
                val raw = unaryJson(
                    instanceUuid,
                    "/exa.language_server_pb.LanguageServerService/GetTrajectoryFileDiffs",
                    JSONObject().put("conversationId", cascadeId).toString()
                )
                return AntigravityProto.parseTurnDiffJson(raw)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                if (HostCapabilityRegistry.isMethodUnimplementedError(t)) {
                    hostCapabilities.recordMethodUnsupported(instanceUuid, "GetTrajectoryFileDiffs")
                } else {
                    throw t
                }
            }
        }
        val body = JSONObject().apply {
            put("conversationId", cascadeId)
            if (stepIndex != null && stepIndex >= 0) put("stepIndex", stepIndex)
        }.toString()
        val raw = unaryJson(instanceUuid, "/exa.language_server_pb.LanguageServerService/GetTurnDiff", body)
        return AntigravityProto.parseTurnDiffJson(raw)
    }

    suspend fun getArtifactSnapshots(
        instanceUuid: String,
        cascadeId: String
    ): List<ArtifactItem> {
        if (hostCapabilities.isMethodUnsupported(instanceUuid, "GetArtifactSnapshots")) {
            return emptyList()
        }
        return try {
            val body = JSONObject().put("cascadeId", cascadeId).toString()
            val raw = unaryJson(instanceUuid, "/exa.language_server_pb.LanguageServerService/GetArtifactSnapshots", body)
            AntigravityProto.parseArtifactSnapshotsJson(raw)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            if (HostCapabilityRegistry.isMethodUnimplementedError(t)) {
                hostCapabilities.recordMethodUnsupported(instanceUuid, "GetArtifactSnapshots")
            }
            emptyList()
        }
    }

    suspend fun getTurnArtifactDiffs(
        instanceUuid: String,
        cascadeId: String
    ): List<ArtifactItem> {
        if (!hostCapabilities.isMethodUnsupported(instanceUuid, "GetTrajectoryFileDiffs")) {
            try {
                val raw = unaryJson(
                    instanceUuid,
                    "/exa.language_server_pb.LanguageServerService/GetTrajectoryFileDiffs",
                    JSONObject().put("conversationId", cascadeId).toString()
                )
                return AntigravityProto.parseTurnArtifactDiffsJson(raw)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                if (HostCapabilityRegistry.isMethodUnimplementedError(t)) {
                    hostCapabilities.recordMethodUnsupported(instanceUuid, "GetTrajectoryFileDiffs")
                }
            }
        }
        return runCatching {
            val body = JSONObject().put("conversationId", cascadeId).toString()
            val raw = unaryJson(instanceUuid, "/exa.language_server_pb.LanguageServerService/GetTurnDiff", body)
            AntigravityProto.parseTurnArtifactDiffsJson(raw)
        }.getOrDefault(emptyList())
    }

    data class RemoteFileMeta(
        val uri: String,
        val fileName: String,
        val sizeBytes: Long
    )

    suspend fun statRemoteFileMeta(
        instanceUuid: String,
        cascadeId: String,
        rawPathOrUri: String,
        workspaceUri: String = ""
    ): RemoteFileMeta? {
        val uri = toDesktopFileUri(rawPathOrUri, workspaceUri)
        if (hostCapabilities.isMethodUnsupported(instanceUuid, "StatUri")) return null
        val t0 = System.currentTimeMillis()
        return try {
            val body = JSONObject().apply {
                put("uri", uri)
                if (cascadeId.isNotBlank()) put("conversationId", cascadeId)
                put("userInitiated", true)
                put("maxContentBytes", 0)
            }.toString()
            val raw = unaryJson(instanceUuid, "/exa.language_server_pb.LanguageServerService/StatUri", body)
            val parsed = AntigravityProto.decodeStatUriResponseJson(raw, uri)
            ConnectionLogStore.info(
                "RPC",
                "StatUri(meta) ok ${System.currentTimeMillis() - t0}ms size=${parsed.sizeBytes} ${parsed.fileName}"
            )
            RemoteFileMeta(
                uri = parsed.uri,
                fileName = parsed.fileName,
                sizeBytes = parsed.sizeBytes
            )
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            if (HostCapabilityRegistry.isMethodUnimplementedError(t)) {
                hostCapabilities.recordMethodUnsupported(instanceUuid, "StatUri")
            }
            null
        }
    }

    suspend fun readRemoteFile(
        instanceUuid: String,
        cascadeId: String,
        rawPathOrUri: String,
        workspaceUri: String = "",
        expectedSizeBytes: Long = 0L,
        onProgress: ((receivedBytes: Long, totalBytes: Long) -> Unit)? = null
    ): RemoteFilePayload {
        val uri = toDesktopFileUri(rawPathOrUri, workspaceUri)
        val t0 = System.currentTimeMillis()
        if (onProgress == null &&
            expectedSizeBytes <= 8_388_608L &&
            !hostCapabilities.isMethodUnsupported(instanceUuid, "StatUri")
        ) {
            try {
                val body = JSONObject().apply {
                    put("uri", uri)
                    if (cascadeId.isNotBlank()) put("conversationId", cascadeId)
                    put("userInitiated", true)
                    put("maxContentBytes", 8_388_608)
                }.toString()
                val raw = unaryJson(instanceUuid, "/exa.language_server_pb.LanguageServerService/StatUri", body)
                val parsed = AntigravityProto.decodeStatUriResponseJson(raw, uri)
                if (parsed.rawBytes.isNotEmpty() || parsed.sizeBytes == 0L) {
                    ConnectionLogStore.info(
                        "RPC",
                        "StatUri ok ${System.currentTimeMillis() - t0}ms size=${parsed.sizeBytes} ${parsed.fileName}"
                    )
                    return parsed
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                if (HostCapabilityRegistry.isMethodUnimplementedError(t)) {
                    hostCapabilities.recordMethodUnsupported(instanceUuid, "StatUri")
                }
            }
        }

        val readBody = JSONObject().apply {
            put("uri", uri)
            if (cascadeId.isNotBlank()) put("conversationId", cascadeId)
            put("userInitiated", true)
        }.toString()
        val rawRead = if (onProgress != null) {
            unaryJsonWithProgress(
                instanceUuid = instanceUuid,
                rpcPath = "/exa.language_server_pb.LanguageServerService/ReadFile",
                jsonBody = readBody,
                expectedDecodedBytes = expectedSizeBytes,
                onProgress = onProgress
            )
        } else {
            unaryJson(instanceUuid, "/exa.language_server_pb.LanguageServerService/ReadFile", readBody)
        }
        val payload = AntigravityProto.decodeReadFileResponseJson(rawRead, uri)
        onProgress?.invoke(
            payload.rawBytes.size.toLong(),
            maxOf(expectedSizeBytes, payload.rawBytes.size.toLong())
        )
        ConnectionLogStore.info(
            "RPC",
            "ReadFile ok ${System.currentTimeMillis() - t0}ms bytes=${payload.rawBytes.size} ${payload.fileName}"
        )
        return payload
    }

    private suspend fun unaryJsonWithProgress(
        instanceUuid: String,
        rpcPath: String,
        jsonBody: String,
        expectedDecodedBytes: Long,
        onProgress: (receivedBytes: Long, totalBytes: Long) -> Unit
    ): String {
        val bytes = jsonBody.toByteArray(Charsets.UTF_8)
        val headers = mapOf(
            "x-is-streaming" to "false",
            "content-type" to "application/json",
            "connect-protocol-version" to "1",
            "accept-encoding" to "gzip",
            "x-jetski-remote-control-user-agent" to "PocketAntigravity-Android/2.0"
        )
        if (preferWebRtcP2p && meshClient.isMeshReady.value) {
            try {
                onProgress(0L, expectedDecodedBytes)
                val res = meshClient.proxyCommand(instanceUuid, rpcPath, bytes, headers, timeoutMs = 90_000L)
                _activeTransport.value = TransportKind.WEBRTC_MESH
                val out = String(WireCodec.decompressGzipIfNeeded(res.payload), Charsets.UTF_8)
                onProgress(expectedDecodedBytes.coerceAtLeast(1L), expectedDecodedBytes.coerceAtLeast(1L))
                return out
            } catch (c: CancellationException) {
                throw c
            } catch (e: BoqApiClient.BoqRpcException) {
                throw e
            } catch (e: Exception) {
                meshClient.markStaleAndTeardown("download error: ${e.message ?: e.javaClass.simpleName}")
            }
        }
        val res = boqApi.proxyCommandWithProgress(instanceUuid, rpcPath, bytes, headers) { wireRead, wireTotal ->
            if (wireTotal > 0L) {
                onProgress(wireRead, wireTotal)
            } else if (expectedDecodedBytes > 0L) {
                val estDecoded = (wireRead * 3L / 4L).coerceAtMost((expectedDecodedBytes * 99L) / 100L)
                onProgress(estDecoded, expectedDecodedBytes)
            } else {
                onProgress(wireRead, 0L)
            }
        }
        _activeTransport.value = TransportKind.HTTP2_RELAY
        return String(WireCodec.decompressGzipIfNeeded(res.payload), Charsets.UTF_8)
    }

    private fun toDesktopFileUri(rawPathOrUri: String, workspaceUri: String): String {
        val trimmed = rawPathOrUri.trim()
        if (trimmed.startsWith("file://", ignoreCase = true)) return trimmed
        if (trimmed.length > 2 && trimmed[1] == ':') {
            return "file:///${trimmed.replace('\\', '/')}"
        }
        if (trimmed.startsWith("/")) {
            return "file://$trimmed"
        }
        val cleanWs = workspaceUri.trim()
        if (cleanWs.isNotBlank()) {
            val base = toFileUri(cleanWs).trimEnd('/')
            return "$base/${trimmed.trimStart('/')}"
        }
        return toFileUri(trimmed)
    }

    suspend fun gitStageFile(instanceUuid: String, cascadeId: String, filePath: String) {
        val uri = toFileUri(filePath)
        if (!hostCapabilities.isMethodUnsupported(instanceUuid, "GitStage")) {
            try {
                val body = JSONObject().apply {
                    put("conversationId", cascadeId)
                    put("uris", JSONArray().put(uri))
                }.toString()
                unaryJson(instanceUuid, "/exa.language_server_pb.LanguageServerService/GitStage", body)
                return
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                if (HostCapabilityRegistry.isMethodUnimplementedError(t)) {
                    hostCapabilities.recordMethodUnsupported(instanceUuid, "GitStage")
                } else throw t
            }
        }
        unaryJson(
            instanceUuid,
            "/exa.language_server_pb.LanguageServerService/GitStageFile",
            JSONObject().put("cascadeId", cascadeId).put("filePath", filePath).toString()
        )
    }

    suspend fun gitUnstageFile(instanceUuid: String, cascadeId: String, filePath: String) {
        val uri = toFileUri(filePath)
        if (!hostCapabilities.isMethodUnsupported(instanceUuid, "GitUnstage")) {
            try {
                val body = JSONObject().apply {
                    put("conversationId", cascadeId)
                    put("uris", JSONArray().put(uri))
                }.toString()
                unaryJson(instanceUuid, "/exa.language_server_pb.LanguageServerService/GitUnstage", body)
                return
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                if (HostCapabilityRegistry.isMethodUnimplementedError(t)) {
                    hostCapabilities.recordMethodUnsupported(instanceUuid, "GitUnstage")
                } else throw t
            }
        }
        unaryJson(
            instanceUuid,
            "/exa.language_server_pb.LanguageServerService/GitUnstageFile",
            JSONObject().put("cascadeId", cascadeId).put("filePath", filePath).toString()
        )
    }

    suspend fun gitDiscardFile(instanceUuid: String, cascadeId: String, filePath: String) {
        val uri = toFileUri(filePath)
        if (!hostCapabilities.isMethodUnsupported(instanceUuid, "GitDiscard")) {
            try {
                val body = JSONObject().apply {
                    put("conversationId", cascadeId)
                    put("uris", JSONArray().put(uri))
                }.toString()
                unaryJson(instanceUuid, "/exa.language_server_pb.LanguageServerService/GitDiscard", body)
                return
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                if (HostCapabilityRegistry.isMethodUnimplementedError(t)) {
                    hostCapabilities.recordMethodUnsupported(instanceUuid, "GitDiscard")
                } else throw t
            }
        }
        unaryJson(
            instanceUuid,
            "/exa.language_server_pb.LanguageServerService/GitDiscardFile",
            JSONObject().put("cascadeId", cascadeId).put("filePath", filePath).toString()
        )
    }

    suspend fun gitCommitChanges(
        instanceUuid: String,
        cascadeId: String,
        message: String,
        includeUnstaged: Boolean = true,
        amend: Boolean = false
    ) {
        val body = JSONObject().apply {
            put("conversationId", cascadeId)
            put("cascadeId", cascadeId)
            put("message", message)
            put("includeUnstaged", includeUnstaged)
            put("amend", amend)
        }.toString()
        unaryJson(instanceUuid, "/exa.language_server_pb.LanguageServerService/GitCommit", body)
    }

    suspend fun gitPushBranch(instanceUuid: String, cascadeId: String, branchName: String = "") {
        val body = JSONObject().apply {
            put("conversationId", cascadeId)
            put("cascadeId", cascadeId)
            if (branchName.isNotBlank()) put("branchName", branchName)
        }.toString()
        unaryJson(instanceUuid, "/exa.language_server_pb.LanguageServerService/GitPush", body)
    }

    private fun toFileUri(raw: String): String {
        val trimmed = raw.trim()
        return when {
            trimmed.startsWith("file://", ignoreCase = true) -> trimmed
            trimmed.startsWith("/") -> "file://$trimmed"
            trimmed.length > 2 && trimmed[1] == ':' -> "file:///${trimmed.replace('\\', '/')}"
            else -> trimmed
        }
    }

    // -------------------------------------------------------------------------
    // Terminal RPCs & Boq Gateway Probe (Option 1 >20 MiB Chunked Download)
    // -------------------------------------------------------------------------

    data class TerminalProbeResult(
        val ok: Boolean,
        val stage: String,
        val elapsedMs: Long,
        val shellKind: TerminalChunkTransfer.ShellKind? = null,
        val detail: String = "",
        val gatewayBlocked: Boolean = false
    )

    suspend fun createTerminal(
        instanceUuid: String,
        workspaceUri: String = "",
        conversationId: String = "",
        projectId: String = "",
        splitFromTerminalId: String = "",
        skipAdopt: Boolean = true
    ): TerminalInfo {
        val body = AntigravityProto.encodeCreateTerminalJson(
            workspaceUri = workspaceUri,
            conversationId = conversationId,
            projectId = projectId,
            splitFromTerminalId = splitFromTerminalId,
            skipAdopt = skipAdopt
        )
        val raw = unaryJson(
            instanceUuid,
            "/exa.language_server_pb.LanguageServerService/CreateTerminal",
            body
        )
        return AntigravityProto.decodeCreateTerminalResponseJson(raw)
    }

    suspend fun sendTerminalInput(
        instanceUuid: String,
        terminalId: String,
        inputBytes: ByteArray,
        inputStreamId: String,
        inputOffset: Long = 0L
    ): Long {
        val body = AntigravityProto.encodeSendTerminalInputJson(
            terminalId = terminalId,
            inputBytes = inputBytes,
            inputStreamId = inputStreamId,
            inputOffset = inputOffset
        )
        val raw = unaryJson(
            instanceUuid,
            "/exa.language_server_pb.LanguageServerService/SendTerminalInput",
            body
        )
        return AntigravityProto.decodeSendTerminalInputResponseJson(raw)
    }

    suspend fun sendTerminalCommand(
        instanceUuid: String,
        terminalId: String,
        command: String,
        inputStreamId: String,
        initialOffset: Long = 0L,
        maxSliceBytes: Int = 512
    ): Long {
        val bytes = command.toByteArray(Charsets.UTF_8)
        var offset = initialOffset
        var idx = 0
        while (idx < bytes.size) {
            val end = (idx + maxSliceBytes).coerceAtMost(bytes.size)
            val slice = bytes.copyOfRange(idx, end)
            val ack = sendTerminalInput(instanceUuid, terminalId, slice, inputStreamId, offset)
            val nextExpected = offset + slice.size
            offset = if (ack >= nextExpected) ack else nextExpected
            idx = end
        }
        return offset
    }

    suspend fun closeTerminal(
        instanceUuid: String,
        terminalId: String,
        force: Boolean = true
    ) {
        val body = AntigravityProto.encodeCloseTerminalJson(terminalId = terminalId, force = force)
        unaryJson(
            instanceUuid,
            "/exa.language_server_pb.LanguageServerService/CloseTerminal",
            body
        )
    }

    suspend fun listTerminals(
        instanceUuid: String,
        conversationId: String = "",
        projectId: String = "",
        workspaceUri: String = ""
    ): List<TerminalInfo> {
        val body = AntigravityProto.encodeListTerminalsJson(conversationId, projectId, workspaceUri)
        val raw = unaryJson(
            instanceUuid,
            "/exa.language_server_pb.LanguageServerService/ListTerminals",
            body
        )
        return AntigravityProto.decodeListTerminalsResponseJson(raw)
    }

    suspend fun streamTerminalOutput(
        instanceUuid: String,
        terminalId: String,
        onChunk: suspend (TerminalOutputChunk) -> Unit
    ) {
        val rpcPath = "/exa.language_server_pb.LanguageServerService/StreamTerminalOutput"
        val reqBytes = AntigravityProto.encodeStreamTerminalOutputJson(terminalId)
        val headers = mapOf(
            "x-is-streaming" to "true",
            "content-type" to "application/connect+json",
            "connect-protocol-version" to "1",
            "connect-accept-encoding" to "gzip",
            "x-jetski-remote-control-user-agent" to "PocketAntigravity-Android/2.0"
        )
        val decoder = WireCodec.ConnectStreamDecoder()
        val chunkHandler: suspend (BoqJspbCodec.ProxyResponseData) -> Unit = { resp ->
            val raw = WireCodec.decompressGzipIfNeeded(resp.payload)
            if (raw.isNotEmpty()) {
                val peek = String(raw, Charsets.UTF_8).trimStart()
                if (!decoder.hasBufferedBytes() && peek.startsWith("{")) {
                    AntigravityProto.decodeStreamTerminalOutputJson(peek)?.let { onChunk(it) }
                } else {
                    for (frame in decoder.feed(raw)) {
                        val frameBytes = if ((frame.flags and 1) != 0) {
                            WireCodec.decompressGzipIfNeeded(frame.payload)
                        } else {
                            frame.payload
                        }
                        if ((frame.flags and 2) != 0) {
                            val errObj = runCatching {
                                JSONObject(String(frameBytes, Charsets.UTF_8)).optJSONObject("error")
                            }.getOrNull()
                            if (errObj != null) {
                                throw IllegalStateException(errObj.optString("message", "Terminal stream error"))
                            }
                        } else {
                            val txt = String(frameBytes, Charsets.UTF_8)
                            if (txt.trimStart().startsWith("{")) {
                                AntigravityProto.decodeStreamTerminalOutputJson(txt)?.let { onChunk(it) }
                            }
                        }
                    }
                }
            }
        }
        if (preferWebRtcP2p && meshClient.isMeshReady.value) {
            try {
                meshClient.streamProxyCommand(instanceUuid, rpcPath, reqBytes, headers, chunkHandler)
                return
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
            }
        }
        boqApi.streamProxyCommand(instanceUuid, rpcPath, reqBytes, headers, chunkHandler)
    }

    suspend fun fetchSandboxPort(
        instanceUuid: String,
        conversationId: String,
        port: Int,
        method: String = "GET",
        path: String = "/",
        headers: List<SandboxHttpHeader> = emptyList(),
        body: ByteArray? = null
    ): SandboxPortResponse {
        val reqJson = AntigravityProto.encodeFetchSandboxPortJson(
            conversationId = conversationId,
            port = port,
            method = method,
            path = path,
            headers = headers,
            body = body
        )
        val raw = unaryJson(
            instanceUuid,
            "/exa.language_server_pb.LanguageServerService/FetchSandboxPort",
            reqJson
        )
        return AntigravityProto.decodeFetchSandboxPortJson(raw)
    }

    suspend fun getPermissionPreset(instanceUuid: String): AgentPermissionPresetMode {
        return try {
            val raw = unaryJson(
                instanceUuid,
                "/exa.language_server_pb.LanguageServerService/GetPermissionSettings",
                "{}"
            )
            AntigravityProto.decodePermissionSettingsPresetJson(raw)
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
            AgentPermissionPresetMode.UNSPECIFIED
        }
    }

    suspend fun setPermissionPreset(
        instanceUuid: String,
        preset: AgentPermissionPresetMode
    ) {
        val body = AntigravityProto.encodeUpdatePermissionSettingsJson(preset)
        unaryJson(
            instanceUuid,
            "/exa.language_server_pb.LanguageServerService/UpdatePermissionSettings",
            body
        )
    }

    suspend fun probeTerminalChannel(
        instanceUuid: String,
        conversationId: String = "",
        workspaceUri: String = "",
        pollTimeoutMs: Long = 15_000L,
        pollIntervalMs: Long = 500L
    ): TerminalProbeResult {
        val t0 = System.currentTimeMillis()
        // Clear cached negative capability so user-initiated probes always test live gateway behavior
        listOf("CreateTerminal", "SendTerminalInput", "CloseTerminal", "ListTerminals").forEach {
            hostCapabilities.clearMethodUnsupported(instanceUuid, it)
        }
        var terminalId: String? = null
        var shellKind: TerminalChunkTransfer.ShellKind? = null
        var tempDirPath: String? = null
        val streamId = "agy-probe-${UUID.randomUUID().toString().take(8)}"
        var cmdOffset = 0L
        val stageRef = java.util.concurrent.atomic.AtomicReference("CreateTerminal")
        ConnectionLogStore.info("TERMINAL", "Probe start uuid=${instanceUuid.take(12)}")
        return try {
            val term = createTerminal(
                instanceUuid = instanceUuid,
                workspaceUri = workspaceUri,
                conversationId = conversationId,
                skipAdopt = true
            )
            terminalId = term.terminalId
            shellKind = TerminalChunkTransfer.detectShellKind(term.title, term.cwd, workspaceUri)
            ConnectionLogStore.info(
                "TERMINAL",
                "CreateTerminal ok id=${term.terminalId.take(12)} title='${term.title}' cwd='${term.cwd}' shell=$shellKind"
            )

            stageRef.set("SendTerminalInput")
            val token = UUID.randomUUID().toString().replace("-", "").take(10)
            val probeDir = TerminalChunkTransfer.buildTempDirPath(
                sourceFilePath = workspaceUri,
                cwd = term.cwd,
                shellKind = shellKind,
                token = "probe$token"
            )
            tempDirPath = probeDir
            val expectedContent = "agy-probe-$token"
            val writeCmd = TerminalChunkTransfer.buildProbeWriteCommand(shellKind, probeDir, expectedContent)
            // Brief settle for newly spawned shell PTY prompt
            delay(400L)
            cmdOffset = sendTerminalCommand(instanceUuid, term.terminalId, writeCmd, streamId, cmdOffset)
            ConnectionLogStore.info("TERMINAL", "SendTerminalInput ok ackOffset=$cmdOffset dir=$probeDir")

            stageRef.set("VerifyProbeFile")
            val probeFileUri = TerminalChunkTransfer.toDesktopFileUri(
                TerminalChunkTransfer.joinChildPath(probeDir, TerminalChunkTransfer.PROBE_FILE_NAME, shellKind)
            )
            val deadline = System.currentTimeMillis() + pollTimeoutMs
            var verified = false
            var lastErr: String? = null
            while (System.currentTimeMillis() < deadline) {
                val meta = statRemoteFileMeta(instanceUuid, conversationId, probeFileUri, workspaceUri)
                if (meta != null && meta.sizeBytes > 0L) {
                    val payload = runCatching {
                        readRemoteFile(instanceUuid, conversationId, probeFileUri, workspaceUri, meta.sizeBytes)
                    }.onFailure { lastErr = it.message }.getOrNull()
                    val text = payload?.rawBytes?.let { String(it, Charsets.UTF_8).trim() }.orEmpty()
                    if (text == expectedContent) {
                        verified = true
                        break
                    }
                    lastErr = "content mismatch (len=${text.length})"
                }
                delay(pollIntervalMs)
            }
            val elapsed = System.currentTimeMillis() - t0
            if (verified) {
                ConnectionLogStore.info("TERMINAL", "Probe SUCCESS in ${elapsed}ms shell=$shellKind")
                TerminalProbeResult(
                    ok = true,
                    stage = "OK",
                    elapsedMs = elapsed,
                    shellKind = shellKind,
                    detail = "CreateTerminal + SendTerminalInput + ReadFile verified (${elapsed}ms, $shellKind)"
                )
            } else {
                val detail = "Probe file not observed within ${pollTimeoutMs}ms (${lastErr ?: "no file"})"
                ConnectionLogStore.warn("TERMINAL", "Probe TIMEOUT ${stageRef.get()}: $detail")
                TerminalProbeResult(
                    ok = false,
                    stage = stageRef.get(),
                    elapsedMs = elapsed,
                    shellKind = shellKind,
                    detail = detail
                )
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            val elapsed = System.currentTimeMillis() - t0
            val blocked = isTerminalGatewayBlockedError(t)
            val detail = "${t.javaClass.simpleName}: ${t.message}"
            val failedStage = stageRef.get()
            ConnectionLogStore.error("TERMINAL", "Probe FAILED at $failedStage (blocked=$blocked, ${elapsed}ms): $detail")
            TerminalProbeResult(
                ok = false,
                stage = failedStage,
                elapsedMs = elapsed,
                shellKind = shellKind,
                detail = detail,
                gatewayBlocked = blocked
            )
        } finally {
            withContext(NonCancellable) {
                val tid = terminalId
                val sk = shellKind
                val dir = tempDirPath
                if (tid != null && sk != null && dir != null) {
                    runCatching {
                        val cleanup = TerminalChunkTransfer.buildCleanupCommand(sk, dir)
                        sendTerminalCommand(instanceUuid, tid, cleanup, streamId, cmdOffset)
                        delay(200L)
                    }
                }
                if (tid != null) {
                    runCatching { closeTerminal(instanceUuid, tid, force = true) }
                        .onFailure { ConnectionLogStore.warn("TERMINAL", "CloseTerminal failed: ${it.message}") }
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // @ File Search & / Live Slash Commands
    // -------------------------------------------------------------------------

    suspend fun searchWorkspaceFiles(
        instanceUuid: String,
        query: String,
        workspaceUri: String = ""
    ): List<WorkspaceFileItem> {
        if (workspaceUri.startsWith("cloud://")) return emptyList()
        if (!hostCapabilities.isMethodUnsupported(instanceUuid, "SearchFiles")) {
            try {
                val body = JSONObject().apply {
                    put("query", query.trim())
                    if (workspaceUri.isNotBlank()) put("workspaceUri", workspaceUri)
                    put("maxResults", 24)
                    put("includeDirectories", true)
                }.toString()
                val raw = unaryJson(instanceUuid, "/exa.language_server_pb.LanguageServerService/SearchFiles", body)
                return AntigravityProto.parseSearchFilesJson(raw, workspaceUri)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                if (HostCapabilityRegistry.isMethodUnimplementedError(t)) {
                    hostCapabilities.recordMethodUnsupported(instanceUuid, "SearchFiles")
                } else throw t
            }
        }
        val body = JSONObject().apply {
            put("query", query.trim())
            if (workspaceUri.isNotBlank()) put("workspaceUri", workspaceUri)
            put("limit", 24)
        }.toString()
        val raw = unaryJson(instanceUuid, "/exa.language_server_pb.LanguageServerService/SearchWorkspaceFiles", body)
        return AntigravityProto.parseSearchFilesJson(raw, workspaceUri)
    }

    suspend fun fetchLiveSlashCommands(
        instanceUuid: String,
        workspaceUris: List<String>,
        cascadeId: String?,
        modelEnum: String? = null
    ): List<SlashCommandItem> = coroutineScope {
        if (networkGuard.isMetadataSheddingActive()) return@coroutineScope emptyList()
        val cleanWs = workspaceUris.filter { it.isNotBlank() && !it.startsWith("cloud://") }.distinct()
        val dSlash = async {
            val canQuerySlash = !cascadeId.isNullOrBlank() || !modelEnum.isNullOrBlank()
            if (!canQuerySlash || hostCapabilities.isMethodUnsupported(instanceUuid, "GetSlashCommands")) emptyList()
            else runCatching {
                val body = JSONObject().apply {
                    if (!cascadeId.isNullOrBlank()) put("cascadeId", cascadeId)
                    if (cleanWs.isNotEmpty()) put("workspaceUris", JSONArray(cleanWs))
                    if (!modelEnum.isNullOrBlank()) {
                        put("cascadeConfig", JSONObject().apply {
                            put("plannerConfig", JSONObject().apply {
                                put("planModel", modelEnum)
                                put("requestedModel", JSONObject().put("model", modelEnum))
                            })
                        })
                    }
                }.toString()
                AntigravityProto.parseLiveSlashCommandsJson(
                    unaryJson(instanceUuid, "/exa.language_server_pb.LanguageServerService/GetSlashCommands", body),
                    "command"
                )
            }.getOrDefault(emptyList())
        }
        val dWorkflows = async {
            if (hostCapabilities.isMethodUnsupported(instanceUuid, "GetAllWorkflows")) emptyList()
            else runCatching {
                val body = JSONObject().apply {
                    if (cleanWs.isNotEmpty()) put("workspaceUris", JSONArray(cleanWs))
                }.toString()
                AntigravityProto.parseLiveSlashCommandsJson(
                    unaryJson(instanceUuid, "/exa.language_server_pb.LanguageServerService/GetAllWorkflows", body),
                    "workflow"
                )
            }.getOrDefault(emptyList())
        }
        val dMcp = async {
            if (hostCapabilities.isMethodUnsupported(instanceUuid, "ListMcpPrompts")) emptyList()
            else runCatching {
                AntigravityProto.parseLiveSlashCommandsJson(
                    unaryJson(instanceUuid, "/exa.language_server_pb.LanguageServerService/ListMcpPrompts", "{}"),
                    "MCP"
                )
            }.getOrDefault(emptyList())
        }
        val merged = ArrayList<SlashCommandItem>()
        val seen = HashSet<String>()
        for (item in dSlash.await() + dWorkflows.await() + dMcp.await()) {
            if (seen.add(item.command.lowercase())) merged.add(item)
        }
        merged
    }

    // -------------------------------------------------------------------------
    // Streaming & Transport Core
    // -------------------------------------------------------------------------

    suspend fun streamAgentStateUpdates(
        instanceUuid: String,
        conversationId: String,
        subscriberId: String = UUID.randomUUID().toString(),
        startIndex: Int = -networkGuard.recommendedInitialWindow(),
        endIndexExclusive: Int = 0,
        onEvent: suspend (AntigravityProto.AgentStateStreamEvent) -> Unit
    ) {
        if (DirectCloudClient.isCloudCascadeId(conversationId)) {
            try {
                _activeTransport.value = TransportKind.HTTP2_RELAY
                directCloud.streamAgentStateUpdates(
                    cascadeId = conversationId,
                    startIndex = startIndex.takeIf { it >= 0 },
                    onEvent = onEvent
                )
                return
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                if (instanceUuid.isBlank()) throw e
            }
        }

        val profile = hostCapabilities.profile(instanceUuid)
        val effectiveStart = if (profile.negativeSliceUnsupported && startIndex < 0) 0 else startIndex
        val useBinaryProto = !profile.protoStreamUnsupported

        val reqBytes = if (useBinaryProto) {
            AntigravityProto.encodeStreamAgentStateUpdatesRequest(
                conversationId = conversationId,
                subscriberId = subscriberId,
                startIndex = effectiveStart,
                endIndexExclusive = endIndexExclusive
            )
        } else {
            AntigravityProto.encodeStreamAgentStateUpdatesRequestJson(
                conversationId = conversationId,
                subscriberId = subscriberId,
                startIndex = effectiveStart,
                endIndexExclusive = endIndexExclusive
            )
        }
        val headers = mapOf(
            "x-is-streaming" to "true",
            "content-type" to if (useBinaryProto) "application/connect+proto" else "application/connect+json",
            "connect-protocol-version" to "1",
            "connect-accept-encoding" to "gzip",
            "x-jetski-remote-control-user-agent" to "PocketAntigravity-Android/2.0"
        )
        val decoder = WireCodec.ConnectStreamDecoder()

        val chunkHandler: suspend (BoqJspbCodec.ProxyResponseData) -> Unit = { resp ->
            val rawPayload = WireCodec.decompressGzipIfNeeded(resp.payload)
            if (rawPayload.isNotEmpty()) {
                val peek = String(rawPayload, Charsets.UTF_8).trimStart()
                if (!decoder.hasBufferedBytes() && peek.startsWith("{")) {
                    val directObj = runCatching { JSONObject(peek) }.getOrNull()
                    val err = directObj?.optJSONObject("error")
                    if (err != null) {
                        throw IllegalStateException(err.optString("message", "Stream error"))
                    }
                    AntigravityProto.decodeStreamAgentStateUpdatesJson(peek, conversationId, effectiveStart)
                        ?.let { onEvent(it) }
                } else {
                    for (frame in decoder.feed(rawPayload)) {
                        val frameBytes = if ((frame.flags and 1) != 0) {
                            WireCodec.decompressGzipIfNeeded(frame.payload)
                        } else {
                            frame.payload
                        }
                        if ((frame.flags and 2) != 0) {
                            val trailer = String(frameBytes, Charsets.UTF_8)
                            val errObj = runCatching { JSONObject(trailer).optJSONObject("error") }.getOrNull()
                            if (errObj != null) {
                                throw IllegalStateException(errObj.optString("message", "Stream closed with error"))
                            }
                        } else {
                            val text = String(frameBytes, Charsets.UTF_8)
                            if (text.trimStart().startsWith("{")) {
                                AntigravityProto.decodeStreamAgentStateUpdatesJson(text, conversationId, effectiveStart)
                                    ?.let { onEvent(it) }
                            } else {
                                AntigravityProto.decodeStreamAgentStateUpdatesResponse(frameBytes)
                                    ?.let { onEvent(it) }
                            }
                        }
                    }
                }
            }
        }

        val rpcPath = "/exa.language_server_pb.LanguageServerService/StreamAgentStateUpdates"
        try {
            if (preferWebRtcP2p && meshClient.isMeshReady.value) {
                try {
                    _activeTransport.value = TransportKind.WEBRTC_MESH
                    val sawFirstMeshChunk = AtomicBoolean(false)
                    val ttfbTimedOut = AtomicBoolean(false)
                    coroutineScope {
                        lateinit var meshJob: Job
                        val ttfbGuard = launch {
                            delay(4_000L)
                            if (!sawFirstMeshChunk.get()) {
                                ttfbTimedOut.set(true)
                                meshClient.markStaleAndTeardown("mesh stream TTFB > 4000ms")
                                meshJob.cancel()
                            }
                        }
                        meshJob = launch {
                            meshClient.streamProxyCommand(instanceUuid, rpcPath, reqBytes, headers) { resp ->
                                if (sawFirstMeshChunk.compareAndSet(false, true)) {
                                    ttfbGuard.cancel()
                                }
                                chunkHandler(resp)
                            }
                        }
                        meshJob.join()
                        ttfbGuard.cancel()
                    }
                    if (!ttfbTimedOut.get()) {
                        return
                    }
                } catch (t: kotlinx.coroutines.TimeoutCancellationException) {
                    meshClient.markStaleAndTeardown("stream timeout: ${t.message}")
                } catch (c: CancellationException) {
                    throw c
                } catch (e: BoqApiClient.BoqRpcException) {
                    throw e
                } catch (e: Exception) {
                    meshClient.markStaleAndTeardown("stream error: ${e.message ?: e.javaClass.simpleName}")
                }
            }
            _activeTransport.value = TransportKind.HTTP2_RELAY
            boqApi.streamProxyCommand(instanceUuid, rpcPath, reqBytes, headers, chunkHandler)
        } catch (t: kotlinx.coroutines.TimeoutCancellationException) {
            throw java.io.IOException("Stream timed out", t)
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            if (useBinaryProto && HostCapabilityRegistry.isBinaryProtoUnsupportedError(e)) {
                profile.protoStreamUnsupported = true
                ConnectionLogStore.warn("RPC", "StreamAgentStateUpdates connect+proto unsupported, falling back to connect+json")
                streamAgentStateUpdates(instanceUuid, conversationId, subscriberId, startIndex, endIndexExclusive, onEvent)
                return
            }
            val lower = e.message?.lowercase().orEmpty()
            if (effectiveStart < 0 && (lower.contains("startindex") || lower.contains("invalid") || lower.contains("bounds"))) {
                profile.negativeSliceUnsupported = true
            }
            throw e
        }
    }

    private suspend fun unaryJson(
        instanceUuid: String,
        rpcPath: String,
        jsonBody: String
    ): String {
        val methodName = rpcPath.substringAfterLast('/')
        if (hostCapabilities.isMethodUnsupported(instanceUuid, methodName)) {
            throw BoqApiClient.BoqRpcException(404, 12, "$methodName is unsupported on this host")
        }
        val bytes = jsonBody.toByteArray(Charsets.UTF_8)
        val headers = mapOf(
            "x-is-streaming" to "false",
            "content-type" to "application/json",
            "connect-protocol-version" to "1",
            "accept-encoding" to "gzip",
            "x-jetski-remote-control-user-agent" to "PocketAntigravity-Android/2.0"
        )
        return try {
            if (preferWebRtcP2p && meshClient.isMeshReady.value) {
                try {
                    val res = meshClient.proxyCommand(instanceUuid, rpcPath, bytes, headers)
                    _activeTransport.value = TransportKind.WEBRTC_MESH
                    return String(WireCodec.decompressGzipIfNeeded(res.payload), Charsets.UTF_8)
                } catch (t: kotlinx.coroutines.TimeoutCancellationException) {
                    meshClient.markStaleAndTeardown("unary timeout on $methodName")
                } catch (c: CancellationException) {
                    throw c
                } catch (e: BoqApiClient.BoqRpcException) {
                    throw e
                } catch (e: Exception) {
                    meshClient.markStaleAndTeardown("unary error on $methodName: ${e.message ?: e.javaClass.simpleName}")
                }
            }
            val res = try {
                boqApi.proxyCommand(instanceUuid, rpcPath, bytes, headers)
            } catch (ioe: java.io.IOException) {
                if (ioe is BoqApiClient.BoqRpcException || !isDisconnectError(ioe)) throw ioe
                // Pooled HTTP/2 socket may have gone half-open across screen-off/NAT idle -> evict and retry once cleanly
                ConnectionLogStore.warn("BOQ", "Evicting stale HTTP/2 connections after IO failure on $methodName: ${ioe.message}")
                boqApi.evictIdleConnections()
                boqApi.proxyCommand(instanceUuid, rpcPath, bytes, headers)
            }
            _activeTransport.value = if (preferWebRtcP2p && meshClient.isMeshReady.value) {
                TransportKind.WEBRTC_MESH
            } else {
                TransportKind.HTTP2_RELAY
            }
            String(WireCodec.decompressGzipIfNeeded(res.payload), Charsets.UTF_8)
        } catch (t: kotlinx.coroutines.TimeoutCancellationException) {
            throw java.io.IOException("RPC $methodName timed out", t)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            if (HostCapabilityRegistry.isMethodUnimplementedError(t) &&
                methodName !in AdaptiveNetworkGuard.INTERACTIVE_WRITE_METHODS
            ) {
                hostCapabilities.recordMethodUnsupported(instanceUuid, methodName)
            }
            throw t
        }
    }

    companion object {
        fun isDisconnectError(t: Throwable?): Boolean {
            var cur: Throwable? = t
            while (cur != null) {
                if (cur is BoqApiClient.BoqRpcException) {
                    return cur.httpStatus in listOf(408, 502, 503, 504) ||
                        cur.canonicalCode == 14 ||
                        cur.canonicalCode == 4
                }
                if (cur is java.io.IOException || cur is kotlinx.coroutines.TimeoutCancellationException) return true
                val msg = cur.message?.lowercase().orEmpty()
                if (msg.contains("timeout") ||
                    msg.contains("timed out") ||
                    msg.contains("not ready") ||
                    msg.contains("closed") ||
                    msg.contains("reset") ||
                    msg.contains("broken pipe") ||
                    msg.contains("eof") ||
                    msg.contains("disconnect") ||
                    msg.contains("unable to resolve") ||
                    msg.contains("failed to connect") ||
                    msg.contains("network") ||
                    msg.contains("abort")
                ) {
                    return true
                }
                cur = cur.cause
            }
            return false
        }

        fun isNotFoundError(t: Throwable?): Boolean {
            var cur: Throwable? = t
            while (cur != null) {
                if (cur is BoqApiClient.BoqRpcException && (cur.httpStatus == 404 || cur.canonicalCode == 5)) {
                    return true
                }
                val msg = cur.message?.lowercase().orEmpty()
                if (msg.contains("not found") || msg.contains("not_found") || msg.contains("404")) {
                    return true
                }
                cur = cur.cause
            }
            return false
        }

        fun isTerminalGatewayBlockedError(t: Throwable?): Boolean {
            var cur: Throwable? = t
            while (cur != null) {
                if (cur is BoqApiClient.BoqRpcException) {
                    if (cur.httpStatus in listOf(403, 404, 405, 501) ||
                        cur.canonicalCode in listOf(5, 7, 12)
                    ) {
                        return true
                    }
                }
                if (HostCapabilityRegistry.isMethodUnimplementedError(cur)) return true
                val msg = cur.message?.lowercase().orEmpty()
                if (msg.contains("permission_denied") ||
                    msg.contains("permission denied") ||
                    msg.contains("forbidden") ||
                    msg.contains("blocked") ||
                    msg.contains("not allowed") ||
                    msg.contains("403")
                ) {
                    return true
                }
                cur = cur.cause
            }
            return false
        }
    }
}
