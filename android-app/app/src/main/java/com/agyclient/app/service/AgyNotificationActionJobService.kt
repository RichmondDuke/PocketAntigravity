package com.agyclient.app.service

import android.app.NotificationManager
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.PersistableBundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Executes notification actions (`ACTION_ALLOW`, `ACTION_DENY`, `ACTION_STOP`, `ACTION_REPLY`)
 * inside a [JobService] so network RPCs finish reliably instead of being killed by
 * BroadcastReceiver's short execution window.
 */
class AgyNotificationActionJobService : JobService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = HashMap<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        val extras = params.extras
        val action = extras.getString(KEY_ACTION, "").orEmpty()
        val cascadeId = extras.getString(KEY_CASCADE_ID, "").orEmpty()
        val stepIndex = extras.getInt(KEY_STEP_INDEX, -1)
        val replyText = extras.getString(KEY_REPLY_TEXT, "").orEmpty()
        val appCtx = applicationContext

        val job = scope.launch {
            try {
                executeAction(appCtx, action, cascadeId, stepIndex, replyText)
            } finally {
                synchronized(activeJobs) { activeJobs.remove(params.jobId) }
                jobFinished(params, false)
            }
        }
        synchronized(activeJobs) { activeJobs[params.jobId] = job }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        val cancelled = synchronized(activeJobs) { activeJobs.remove(params.jobId) }
        cancelled?.cancel()
        return false
    }

    companion object {
        private const val KEY_ACTION = "action"
        private const val KEY_CASCADE_ID = "cascade_id"
        private const val KEY_STEP_INDEX = "step_index"
        private const val KEY_REPLY_TEXT = "reply_text"
        private const val BASE_JOB_ID = 9200

        fun schedule(
            context: Context,
            action: String,
            cascadeId: String,
            stepIndex: Int,
            replyText: String = ""
        ): Boolean {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
                ?: return false
            val extras = PersistableBundle().apply {
                putString(KEY_ACTION, action)
                putString(KEY_CASCADE_ID, cascadeId)
                putInt(KEY_STEP_INDEX, stepIndex)
                putString(KEY_REPLY_TEXT, replyText)
            }
            val slot = ((action.hashCode() xor cascadeId.hashCode() xor stepIndex) and 0x0FFF)
            val jobId = BASE_JOB_ID + slot
            val info = JobInfo.Builder(
                jobId,
                ComponentName(context, AgyNotificationActionJobService::class.java)
            )
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setOverrideDeadline(1_000L)
                .setExtras(extras)
                .build()
            return scheduler.schedule(info) == JobScheduler.RESULT_SUCCESS
        }

        suspend fun executeAction(
            appCtx: Context,
            action: String,
            cascadeId: String,
            stepIndex: Int,
            replyText: String
        ) {
            val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            when (action) {
                AgyNotificationActionReceiver.ACTION_ALLOW,
                AgyNotificationActionReceiver.ACTION_DENY -> {
                    if (cascadeId.isNotBlank() && stepIndex >= 0) {
                        AgyActionBridge.resolveFromNotification(
                            appContext = appCtx,
                            cascadeId = cascadeId,
                            stepIndex = stepIndex,
                            approve = (action == AgyNotificationActionReceiver.ACTION_ALLOW)
                        )
                    }
                    nm?.cancel(AgyKeepAliveService.ALERT_NOTIFICATION_ID)
                }
                AgyNotificationActionReceiver.ACTION_STOP -> {
                    AgyActionBridge.cancelFromNotification(appCtx, cascadeId)
                }
                AgyNotificationActionReceiver.ACTION_REPLY -> {
                    val trimmed = replyText.trim()
                    if (trimmed.isNotEmpty()) {
                        val ok = AgyActionBridge.sendReplyFromNotification(appCtx, cascadeId, trimmed)
                        if (ok) {
                            AgyKeepAliveService.postReplyConfirmation(appCtx, trimmed, cascadeId)
                        }
                    }
                }
            }
        }
    }
}
