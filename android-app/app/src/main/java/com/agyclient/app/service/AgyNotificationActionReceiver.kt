package com.agyclient.app.service

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Handles one-tap notification actions (`ACTION_ALLOW`, `ACTION_DENY`, `ACTION_STOP`)
 * directly from Lock Screen / Notification Shade without blocking on UI navigation.
 */
class AgyNotificationActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val cascadeId = intent.getStringExtra(AgyKeepAliveService.EXTRA_CASCADE_ID).orEmpty()
        val stepIndex = intent.getIntExtra(AgyKeepAliveService.EXTRA_STEP_INDEX, -1)
        val appCtx = context.applicationContext
        val pendingResult = goAsync()

        scope.launch {
            try {
                when (action) {
                    ACTION_ALLOW, ACTION_DENY -> {
                        if (cascadeId.isNotBlank() && stepIndex >= 0) {
                            AgyActionBridge.resolveFromNotification(
                                appContext = appCtx,
                                cascadeId = cascadeId,
                                stepIndex = stepIndex,
                                approve = (action == ACTION_ALLOW)
                            )
                        }
                        val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                        nm?.cancel(AgyKeepAliveService.ALERT_NOTIFICATION_ID)
                    }
                    ACTION_STOP -> {
                        AgyActionBridge.cancelFromNotification(appCtx, cascadeId)
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_ALLOW = "com.agyclient.app.ACTION_ALLOW_INTERACTION"
        const val ACTION_DENY = "com.agyclient.app.ACTION_DENY_INTERACTION"
        const val ACTION_STOP = "com.agyclient.app.ACTION_STOP_RUN"

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
