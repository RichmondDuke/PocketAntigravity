package com.agyclient.app.service

import android.content.Context
import com.agyclient.app.auth.GoogleAuthManager
import com.agyclient.app.data.PendingInteraction
import com.agyclient.app.remote.AntigravityRpcClient
import com.agyclient.app.remote.BoqApiClient
import com.agyclient.app.remote.MeshWebRtcClient

/**
 * Process-wide bridge allowing notification shade actions (`ACTION_ALLOW` / `ACTION_DENY` / `ACTION_STOP`)
 * in [AgyNotificationActionReceiver] to dispatch immediately into the active [com.agyclient.app.ui.MainViewModel]
 * or fall back to direct HTTP/2 Boq Cloud Relay when the UI is detached.
 */
object AgyActionBridge {

    data class PendingContext(
        val instanceUuid: String,
        val cascadeId: String,
        val interaction: PendingInteraction
    )

    @Volatile
    private var liveResolveHandler: (suspend (cascadeId: String, stepIndex: Int, approve: Boolean) -> Boolean)? = null

    @Volatile
    private var liveCancelHandler: (suspend (cascadeId: String) -> Boolean)? = null

    @Volatile
    private var liveReplyHandler: (suspend (cascadeId: String, text: String) -> Boolean)? = null

    @Volatile
    var latestPending: PendingContext? = null

    @Volatile
    var activeInstanceUuid: String = ""

    @Volatile
    var activeCascadeId: String = ""

    fun registerHandlers(
        onResolve: suspend (cascadeId: String, stepIndex: Int, approve: Boolean) -> Boolean,
        onCancel: suspend (cascadeId: String) -> Boolean,
        onReply: (suspend (cascadeId: String, text: String) -> Boolean)? = null
    ) {
        liveResolveHandler = onResolve
        liveCancelHandler = onCancel
        liveReplyHandler = onReply
    }

    fun clearHandlers() {
        liveResolveHandler = null
        liveCancelHandler = null
        liveReplyHandler = null
    }

    suspend fun resolveFromNotification(
        appContext: Context,
        cascadeId: String,
        stepIndex: Int,
        approve: Boolean
    ): Boolean {
        val handledByVm = runCatching {
            liveResolveHandler?.invoke(cascadeId, stepIndex, approve)
        }.getOrNull() == true
        if (handledByVm) return true

        val snap = latestPending ?: return false
        if (snap.cascadeId != cascadeId || snap.interaction.stepIndex != stepIndex) return false
        return runCatching {
            val auth = GoogleAuthManager(appContext)
            val boq = BoqApiClient(auth)
            val mesh = MeshWebRtcClient(appContext, boq, com.agyclient.app.crypto.MeshKeyManager(appContext))
            val rpc = AntigravityRpcClient(boq, mesh)
            rpc.handleUserInteraction(
                instanceUuid = snap.instanceUuid,
                cascadeId = snap.cascadeId,
                interaction = snap.interaction,
                approve = approve,
                scope = "PERMISSION_SCOPE_ONCE"
            )
            true
        }.getOrDefault(false)
    }

    suspend fun cancelFromNotification(appContext: Context, cascadeId: String): Boolean {
        val handledByVm = runCatching {
            liveCancelHandler?.invoke(cascadeId)
        }.getOrNull() == true
        if (handledByVm) return true

        val uuid = activeInstanceUuid
        val cid = cascadeId.ifBlank { activeCascadeId }
        if (uuid.isBlank() || cid.isBlank()) return false
        return runCatching {
            val auth = GoogleAuthManager(appContext)
            val boq = BoqApiClient(auth)
            val mesh = MeshWebRtcClient(appContext, boq, com.agyclient.app.crypto.MeshKeyManager(appContext))
            AntigravityRpcClient(boq, mesh).cancelInvocation(uuid, cid)
            true
        }.getOrDefault(false)
    }

    suspend fun sendReplyFromNotification(
        appContext: Context,
        cascadeId: String,
        text: String
    ): Boolean {
        val clean = text.trim()
        if (clean.isEmpty()) return false
        val targetCid = cascadeId.ifBlank { activeCascadeId }
        val handledByVm = runCatching {
            liveReplyHandler?.invoke(targetCid, clean)
        }.getOrNull() == true
        if (handledByVm) return true

        val uuid = activeInstanceUuid
        if (uuid.isBlank() || targetCid.isBlank()) return false
        return runCatching {
            val auth = GoogleAuthManager(appContext)
            val boq = BoqApiClient(auth)
            val mesh = MeshWebRtcClient(appContext, boq, com.agyclient.app.crypto.MeshKeyManager(appContext))
            AntigravityRpcClient(boq, mesh).sendUserMessage(
                instanceUuid = uuid,
                cascadeId = targetCid,
                text = clean,
                modelEnum = null
            )
            true
        }.getOrDefault(false)
    }
}
