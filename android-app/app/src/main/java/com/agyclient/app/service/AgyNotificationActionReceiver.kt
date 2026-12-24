package com.agyclient.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Handles notification actions (`ACTION_ALLOW`, `ACTION_DENY`, `ACTION_STOP`, `ACTION_REPLY`)
 * from Lock Screen / Notification Shade by dispatching them to [AgyNotificationActionJobService]
 * (falling back to an immediate IO coroutine if scheduling fails).
 */
class AgyNotificationActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val cascadeId = intent.getStringExtra(AgyKeepAliveService.EXTRA_CASCADE_ID).orEmpty()
        val stepIndex = intent.getIntExtra(AgyKeepAliveService.EXTRA_STEP_INDEX, -1)
        val replyText = if (action == ACTION_REPLY) {
            RemoteInput.getResultsFromIntent(intent)
                ?.getCharSequence(KEY_REPLY_TEXT)
                ?.toString()
                ?.trim()
                .orEmpty()
        } else {
            ""
        }
        val appCtx = context.applicationContext
        val scheduled = runCatching {
            AgyNotificationActionJobService.schedule(
                context = appCtx,
                action = action,
                cascadeId = cascadeId,
                stepIndex = stepIndex,
                replyText = replyText
            )
        }.getOrDefault(false)
        if (scheduled) return

        val pendingResult = goAsync()
        scope.launch {
            try {
                AgyNotificationActionJobService.executeAction(
                    appCtx = appCtx,
                    action = action,
                    cascadeId = cascadeId,
                    stepIndex = stepIndex,
                    replyText = replyText
                )
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_ALLOW = "com.agyclient.app.ACTION_ALLOW_INTERACTION"
        const val ACTION_DENY = "com.agyclient.app.ACTION_DENY_INTERACTION"
        const val ACTION_STOP = "com.agyclient.app.ACTION_STOP_RUN"
        const val ACTION_REPLY = "com.agyclient.app.ACTION_REPLY_RUN"
        const val KEY_REPLY_TEXT = "agy_notification_reply_text"

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
