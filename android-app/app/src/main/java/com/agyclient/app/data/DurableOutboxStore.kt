package com.agyclient.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.random.Random

/**
 * PocketIon-inspired durable client outbox & per-conversation draft persistence:
 * - Persists unsent / ambiguous-delivery messages across connectivity drops (Wi-Fi <-> 5G / elevator)
 * - Uses `clientMessageId` + step-index reconciliation (`UNKNOWN_PENDING_RECONCILIATION`) so lost HTTP
 *   responses never blind-duplicate prompts after reconnect
 * - Persists unsent composer drafts keyed by `cascadeId`
 */
class DurableOutboxStore(context: Context) {

    private val prefs = context.getSharedPreferences("agy_durable_outbox", Context.MODE_PRIVATE)
    private val draftPrefs = context.getSharedPreferences("agy_conversation_drafts", Context.MODE_PRIVATE)
    private val lock = Any()

    fun loadAll(): List<OutboxMessage> = synchronized(lock) {
        val raw = prefs.getString(KEY_OUTBOX, null) ?: return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val out = ArrayList<OutboxMessage>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id", "").trim()
            val cid = o.optString("cascadeId", "").trim()
            if (id.isEmpty() || cid.isEmpty()) continue
            val state = runCatching {
                OutboxDeliveryState.valueOf(o.optString("deliveryState", OutboxDeliveryState.PENDING.name))
            }.getOrDefault(OutboxDeliveryState.PENDING)
            val dispatchMode = runCatching {
                SendDispatchMode.valueOf(o.optString("dispatchMode", SendDispatchMode.QUEUE.name))
            }.getOrDefault(SendDispatchMode.QUEUE)
            out.add(
                OutboxMessage(
                    id = id,
                    clientMessageId = o.optString("clientMessageId", UUID.randomUUID().toString()),
                    cascadeId = cid,
                    instanceUuid = o.optString("instanceUuid", ""),
                    promptText = o.optString("promptText", ""),
                    modelEnum = o.optString("modelEnum", "").takeIf { it.isNotBlank() },
                    isCloud = o.optBoolean("isCloud", false),
                    knownStepCountBeforeSend = o.optInt("knownStepCountBeforeSend", 0),
                    dispatchMode = dispatchMode,
                    deliveryState = state,
                    attemptCount = o.optInt("attemptCount", 0),
                    createdAtMs = o.optLong("createdAtMs", 0L),
                    nextRetryAtMs = o.optLong("nextRetryAtMs", 0L),
                    lastError = o.optString("lastError", "").takeIf { it.isNotBlank() },
                    attachments = parseAttachmentsJson(o.optJSONArray("attachments")),
                    orchestratorOptions = parseOrchestratorJson(o.optJSONObject("orchestratorOptions"))
                )
            )
        }
        out.filter { it.deliveryState != OutboxDeliveryState.ACCEPTED }
    }

    fun forCascade(cascadeId: String): List<OutboxMessage> =
        loadAll().filter { it.cascadeId == cascadeId && it.deliveryState != OutboxDeliveryState.ACCEPTED }

    fun enqueue(
        cascadeId: String,
        instanceUuid: String,
        promptText: String,
        modelEnum: String?,
        isCloud: Boolean,
        knownStepCountBeforeSend: Int,
        dispatchMode: SendDispatchMode = SendDispatchMode.QUEUE,
        initialState: OutboxDeliveryState = OutboxDeliveryState.SENDING,
        attachments: List<PromptAttachment> = emptyList(),
        orchestratorOptions: OrchestratorOptions? = null
    ): OutboxMessage = synchronized(lock) {
        val item = OutboxMessage(
            id = UUID.randomUUID().toString(),
            clientMessageId = UUID.randomUUID().toString(),
            cascadeId = cascadeId,
            instanceUuid = instanceUuid,
            promptText = promptText,
            modelEnum = modelEnum,
            isCloud = isCloud,
            knownStepCountBeforeSend = knownStepCountBeforeSend,
            dispatchMode = dispatchMode,
            deliveryState = initialState,
            attemptCount = if (initialState == OutboxDeliveryState.QUEUED_WAIT_IDLE) 0 else 1,
            createdAtMs = System.currentTimeMillis(),
            nextRetryAtMs = 0L,
            attachments = attachments,
            orchestratorOptions = orchestratorOptions
        )
        val all = loadAll().toMutableList()
        all.add(item)
        persistLocked(all)
        item
    }

    fun promoteToSteer(id: String): Pair<List<OutboxMessage>, OutboxMessage?> = synchronized(lock) {
        var target: OutboxMessage? = null
        val list = loadAll().map { entry ->
            if (entry.id == id) {
                entry.copy(
                    dispatchMode = SendDispatchMode.STEER,
                    deliveryState = OutboxDeliveryState.SENDING,
                    nextRetryAtMs = 0L,
                    lastError = null
                ).also { target = it }
            } else {
                entry
            }
        }
        persistLocked(list)
        list to target
    }

    fun moveToQueue(id: String): List<OutboxMessage> = synchronized(lock) {
        val list = loadAll().map { entry ->
            if (entry.id == id) {
                entry.copy(
                    dispatchMode = SendDispatchMode.QUEUE,
                    deliveryState = OutboxDeliveryState.QUEUED_WAIT_IDLE,
                    nextRetryAtMs = 0L,
                    lastError = null
                )
            } else {
                entry
            }
        }
        persistLocked(list)
        list
    }

    fun takeNextQueuedForIdle(cascadeId: String): Pair<List<OutboxMessage>, OutboxMessage?> = synchronized(lock) {
        val all = loadAll()
        val next = all.filter {
            it.cascadeId == cascadeId && it.deliveryState == OutboxDeliveryState.QUEUED_WAIT_IDLE
        }.minByOrNull { it.createdAtMs } ?: return all to null

        val updated = next.copy(
            deliveryState = OutboxDeliveryState.SENDING,
            attemptCount = next.attemptCount + 1,
            nextRetryAtMs = 0L
        )
        val newList = all.map { if (it.id == next.id) updated else it }
        persistLocked(newList)
        newList to updated
    }

    fun markAccepted(id: String): List<OutboxMessage> = synchronized(lock) {
        val next = loadAll().filterNot { it.id == id }
        persistLocked(next)
        next
    }

    fun remove(id: String): List<OutboxMessage> = markAccepted(id)

    fun markRetryScheduled(
        id: String,
        ambiguousOutcome: Boolean,
        errorMessage: String,
        nowMs: Long = System.currentTimeMillis()
    ): List<OutboxMessage> = synchronized(lock) {
        val list = loadAll().map { entry ->
            if (entry.id != id) entry
            else {
                val nextAttempt = entry.attemptCount + 1
                val exhausted = nextAttempt > MAX_AUTO_RETRIES
                val delayMs = jitteredBackoffMs(nextAttempt - 1)
                entry.copy(
                    deliveryState = when {
                        ambiguousOutcome -> OutboxDeliveryState.UNKNOWN_PENDING_RECONCILIATION
                        exhausted -> OutboxDeliveryState.FAILED
                        else -> OutboxDeliveryState.PENDING
                    },
                    attemptCount = nextAttempt,
                    nextRetryAtMs = if (exhausted) Long.MAX_VALUE else nowMs + delayMs,
                    lastError = errorMessage
                )
            }
        }
        persistLocked(list)
        list
    }

    fun markSending(id: String): List<OutboxMessage> = synchronized(lock) {
        val list = loadAll().map { entry ->
            if (entry.id == id) entry.copy(deliveryState = OutboxDeliveryState.SENDING) else entry
        }
        persistLocked(list)
        list
    }

    /**
     * Reconciles `UNKNOWN_PENDING_RECONCILIATION` or `PENDING` items against fresh server steps:
     * if the prompt already exists on the server (matched by `clientMessageId` or matching `USER_INPUT`
     * text beyond `knownStepCountBeforeSend`), removes the duplicate outbox entry silently!
     */
    fun reconcileWithServerSteps(
        cascadeId: String,
        steps: List<CascadeStepItem>
    ): Pair<List<OutboxMessage>, Int> = synchronized(lock) {
        if (steps.isEmpty()) return loadAll() to 0
        val current = loadAll()
        var reconciledCount = 0
        val kept = current.filterNot { entry ->
            if (entry.cascadeId != cascadeId) return@filterNot false
            if (entry.deliveryState == OutboxDeliveryState.QUEUED_WAIT_IDLE) return@filterNot false
            val matchedByClientId = entry.clientMessageId.isNotBlank() &&
                steps.any { it.clientMessageId == entry.clientMessageId }
            val trimmedPrompt = entry.promptText.trim()
            val matchedByPrompt = trimmedPrompt.isNotEmpty() && steps.any { s ->
                s.kind == StepKind.USER_INPUT &&
                    s.index >= (entry.knownStepCountBeforeSend - 1).coerceAtLeast(0) &&
                    s.userText.trim() == trimmedPrompt
            }
            val confirmed = matchedByClientId || matchedByPrompt
            if (confirmed) reconciledCount++
            confirmed
        }
        if (reconciledCount > 0) {
            persistLocked(kept)
        }
        kept to reconciledCount
    }

    fun saveDraft(cascadeId: String, text: String) {
        if (cascadeId.isBlank()) return
        if (text.isEmpty()) {
            draftPrefs.edit().remove("draft_$cascadeId").apply()
        } else {
            draftPrefs.edit().putString("draft_$cascadeId", text).apply()
        }
    }

    fun loadDraft(cascadeId: String): String {
        if (cascadeId.isBlank()) return ""
        return draftPrefs.getString("draft_$cascadeId", "").orEmpty()
    }

    fun clearAllDrafts() = synchronized(lock) {
        draftPrefs.edit().clear().apply()
    }

    private fun persistLocked(items: List<OutboxMessage>) {
        val arr = JSONArray()
        for (e in items) {
            if (e.deliveryState == OutboxDeliveryState.ACCEPTED) continue
            arr.put(
                JSONObject().apply {
                    put("id", e.id)
                    put("clientMessageId", e.clientMessageId)
                    put("cascadeId", e.cascadeId)
                    put("instanceUuid", e.instanceUuid)
                    put("promptText", e.promptText)
                    if (!e.modelEnum.isNullOrBlank()) put("modelEnum", e.modelEnum)
                    put("isCloud", e.isCloud)
                    put("knownStepCountBeforeSend", e.knownStepCountBeforeSend)
                    put("dispatchMode", e.dispatchMode.name)
                    put("deliveryState", e.deliveryState.name)
                    put("attemptCount", e.attemptCount)
                    put("createdAtMs", e.createdAtMs)
                    put("nextRetryAtMs", e.nextRetryAtMs)
                    if (!e.lastError.isNullOrBlank()) put("lastError", e.lastError)
                    if (e.attachments.isNotEmpty()) {
                        val attArr = JSONArray()
                        for (a in e.attachments) {
                            attArr.put(
                                JSONObject().apply {
                                    put("id", a.id)
                                    put("fileName", a.fileName)
                                    put("mimeType", a.mimeType)
                                    put("sizeBytes", a.sizeBytes)
                                    if (a.base64Data.isNotBlank()) put("base64Data", a.base64Data)
                                    put("isImage", a.isImage)
                                    if (a.inlineText != null) put("inlineText", a.inlineText)
                                }
                            )
                        }
                        put("attachments", attArr)
                    }
                    e.orchestratorOptions?.let { opt ->
                        put(
                            "orchestratorOptions",
                            JSONObject().apply {
                                put("executionModelEnum", opt.executionModelEnum)
                                put("readOnlyPlanMode", opt.readOnlyPlanMode)
                                put("agenticMode", opt.agenticMode)
                                put("autonomous", opt.autonomous)
                                put("useAiCredits", opt.useAiCredits)
                                put("responseLanguage", opt.responseLanguage)
                            }
                        )
                    }
                }
            )
        }
        prefs.edit().putString(KEY_OUTBOX, arr.toString()).apply()
    }

    private fun parseAttachmentsJson(arr: JSONArray?): List<PromptAttachment> {
        if (arr == null || arr.length() == 0) return emptyList()
        val out = ArrayList<PromptAttachment>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("fileName", "").ifBlank { "attachment_$i" }
            val mime = o.optString("mimeType", "application/octet-stream").ifBlank { "application/octet-stream" }
            out.add(
                PromptAttachment(
                    id = o.optString("id", UUID.randomUUID().toString()),
                    fileName = name,
                    mimeType = mime,
                    sizeBytes = o.optLong("sizeBytes", 0L),
                    base64Data = o.optString("base64Data", ""),
                    isImage = o.optBoolean("isImage", false),
                    inlineText = if (o.has("inlineText")) o.optString("inlineText") else null
                )
            )
        }
        return out
    }

    private fun parseOrchestratorJson(o: JSONObject?): OrchestratorOptions? {
        if (o == null) return null
        return OrchestratorOptions(
            executionModelEnum = o.optString("executionModelEnum", ""),
            readOnlyPlanMode = o.optBoolean("readOnlyPlanMode", false),
            agenticMode = o.optBoolean("agenticMode", true),
            autonomous = o.optBoolean("autonomous", true),
            useAiCredits = o.optBoolean("useAiCredits", false),
            responseLanguage = o.optString("responseLanguage", "")
        )
    }

    companion object {
        private const val KEY_OUTBOX = "outbox_v1"
        private val BACKOFF_MS = longArrayOf(2_000L, 5_000L, 12_000L, 25_000L)
        const val MAX_AUTO_RETRIES = 4

        fun jitteredBackoffMs(attemptIndex: Int): Long {
            val base = BACKOFF_MS[attemptIndex.coerceIn(0, BACKOFF_MS.lastIndex)]
            val spread = (base * 15L) / 100L
            return if (spread <= 0L) base else (base - spread + Random.nextLong(0L, spread * 2L + 1L)).coerceAtLeast(250L)
        }

        fun isAmbiguousTransportError(err: Throwable): Boolean {
            val msg = err.message?.lowercase().orEmpty()
            if (msg.contains("not ready") || msg.contains("not open") || msg.contains("webRtc mesh-dc not".lowercase())) {
                return false
            }
            return err is java.net.SocketTimeoutException ||
                err is kotlinx.coroutines.TimeoutCancellationException ||
                msg.contains("timeout") ||
                msg.contains("timed out") ||
                msg.contains("connection reset") ||
                msg.contains("broken pipe") ||
                msg.contains("stream was reset") ||
                msg.contains("closed") ||
                msg.contains("eof")
        }
    }
}
