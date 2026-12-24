package com.agyclient.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import com.agyclient.app.MainActivity
import com.agyclient.app.i18n.AppI18n
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Foreground keep-alive & Live Progress service:
 * - Holds PartialWakeLock + WifiLock + ConnectivityManager callback with 1500ms handoff debounce
 * - Displays real-time progress bar & status updates in the Android notification shade
 * - Surfaces 1-tap Allow / Deny / Stop actions via [AgyNotificationActionReceiver]
 */
class AgyKeepAliveService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var connectivityManager: ConnectivityManager? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingRestoredRunnable: Runnable? = null
    private var lastNetworkHandle: Long? = null
    private var sawInitialCallback = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels(this)
        acquireLocks()
        registerNetworkMonitor()
        _isRunning.value = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val s = AppI18n.current
        val title = intent?.getStringExtra(EXTRA_TITLE) ?: s.serviceKeepAliveTitle
        val subtitle = intent?.getStringExtra(EXTRA_SUBTITLE) ?: s.serviceKeepAliveSubtitle
        val progress = intent?.getIntExtra(EXTRA_PROGRESS, -1) ?: -1
        val progressMax = intent?.getIntExtra(EXTRA_PROGRESS_MAX, 0) ?: 0
        val running = intent?.getBooleanExtra(EXTRA_IS_RUNNING, false) ?: false
        val cascadeId = intent?.getStringExtra(EXTRA_CASCADE_ID).orEmpty()

        val notification = buildOngoingNotification(
            context = this,
            title = title,
            subtitle = subtitle,
            progress = progress,
            progressMax = progressMax,
            isRunningTask = running,
            cascadeId = cascadeId
        )
        val started = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (_: Throwable) {
            runCatching {
                startForeground(NOTIFICATION_ID, notification)
                true
            }.getOrDefault(false)
        }
        if (!started) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        _isRunning.value = false
        pendingRestoredRunnable?.let { mainHandler.removeCallbacks(it) }
        unregisterNetworkMonitor()
        releaseLocks()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun acquireLocks() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PocketAntigravity::RemoteLinkWakeLock").apply {
                setReferenceCounted(false)
                acquire(6 * 60 * 60 * 1000L)
            }
        } catch (_: Exception) {
        }
        try {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION")
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm.createWifiLock(mode, "PocketAntigravity::WifiKeepAlive").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseLocks() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
        }
        wakeLock = null
        try {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        } catch (_: Exception) {
        }
        wifiLock = null
    }

    private fun registerNetworkMonitor() {
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            connectivityManager = cm
            val activeNet = cm.activeNetwork
            val activeCaps = activeNet?.let { cm.getNetworkCapabilities(it) }
            val initiallyOnline = activeCaps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
            _isNetworkAvailable.value = initiallyOnline
            lastNetworkHandle = activeNet?.networkHandle
            sawInitialCallback = false
            _isMeteredOrCellular.value = cm.isActiveNetworkMetered ||
                (activeCaps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true &&
                    activeCaps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == false)

            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val wasOnline = _isNetworkAvailable.value
                    val prevHandle = lastNetworkHandle
                    val newHandle = network.networkHandle
                    lastNetworkHandle = newHandle
                    _isNetworkAvailable.value = true
                    updateMeteredState(cm)

                    // Ignore redundant initial onAvailable on startup for the exact same active network
                    if (!sawInitialCallback && wasOnline && prevHandle == newHandle) {
                        sawInitialCallback = true
                        return
                    }
                    sawInitialCallback = true
                    if (wasOnline && prevHandle == newHandle) return

                    pendingRestoredRunnable?.let { mainHandler.removeCallbacks(it) }
                    val r = Runnable {
                        _networkRestoredEvents.tryEmit(System.currentTimeMillis())
                    }
                    pendingRestoredRunnable = r
                    mainHandler.postDelayed(r, HANDOFF_SETTLE_DEBOUNCE_MS)
                }

                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    updateMeteredState(cm)
                }

                override fun onLost(network: Network) {
                    sawInitialCallback = true
                    val stillOnline = cm.activeNetwork?.let {
                        cm.getNetworkCapabilities(it)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    } == true
                    _isNetworkAvailable.value = stillOnline
                    if (!stillOnline) lastNetworkHandle = null
                    updateMeteredState(cm)
                }
            }
            networkCallback = callback
            val req = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(req, callback)
        } catch (_: Exception) {
        }
    }

    private fun updateMeteredState(cm: ConnectivityManager) {
        val caps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        _isMeteredOrCellular.value = cm.isActiveNetworkMetered ||
            (caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true &&
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == false)
    }

    private fun unregisterNetworkMonitor() {
        try {
            networkCallback?.let { connectivityManager?.unregisterNetworkCallback(it) }
        } catch (_: Exception) {
        }
        networkCallback = null
    }

    companion object {
        private const val CHANNEL_ONGOING = "agy_keepalive_channel"
        private const val CHANNEL_ALERTS = "agy_agent_alerts_v2"
        private const val NOTIFICATION_ID = 7001
        const val ALERT_NOTIFICATION_ID = 7002
        private const val HANDOFF_SETTLE_DEBOUNCE_MS = 1_500L

        const val ACTION_STOP = "com.agyclient.app.STOP_KEEPALIVE"
        const val EXTRA_TITLE = "title"
        const val EXTRA_SUBTITLE = "subtitle"
        const val EXTRA_PROGRESS = "progress"
        const val EXTRA_PROGRESS_MAX = "progress_max"
        const val EXTRA_IS_RUNNING = "is_running"
        const val EXTRA_CASCADE_ID = "cascade_id"
        const val EXTRA_STEP_INDEX = "step_index"

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        private val _isNetworkAvailable = MutableStateFlow(true)
        val isNetworkAvailable: StateFlow<Boolean> = _isNetworkAvailable.asStateFlow()

        private val _isMeteredOrCellular = MutableStateFlow(false)
        val isMeteredOrCellular: StateFlow<Boolean> = _isMeteredOrCellular.asStateFlow()

        private val _networkRestoredEvents = MutableSharedFlow<Long>(extraBufferCapacity = 16)
        val networkRestoredEvents: SharedFlow<Long> = _networkRestoredEvents.asSharedFlow()

        private fun buildOngoingNotification(
            context: Context,
            title: String,
            subtitle: String,
            progress: Int,
            progressMax: Int,
            isRunningTask: Boolean,
            cascadeId: String
        ): Notification {
            val launchIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val contentPi = PendingIntent.getActivity(
                context,
                100,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val stopServiceIntent = Intent(context, AgyKeepAliveService::class.java).apply { action = ACTION_STOP }
            val stopServicePi = PendingIntent.getService(
                context,
                101,
                stopServiceIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val builder = NotificationCompat.Builder(context, CHANNEL_ONGOING)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle(title)
                .setContentText(subtitle)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(contentPi)

            if (isRunningTask) {
                if (progressMax > 0 && progress >= 0) {
                    builder.setProgress(progressMax, progress.coerceIn(0, progressMax), false)
                } else {
                    builder.setProgress(0, 0, true)
                }
                if (cascadeId.isNotBlank()) {
                    val cancelRunIntent = Intent(context, AgyNotificationActionReceiver::class.java).apply {
                        action = AgyNotificationActionReceiver.ACTION_STOP
                        putExtra(EXTRA_CASCADE_ID, cascadeId)
                    }
                    val cancelRunPi = PendingIntent.getBroadcast(
                        context,
                        103,
                        cancelRunIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    val s = AppI18n.current
                    builder.addAction(android.R.drawable.ic_media_pause, s.serviceActionStop, cancelRunPi)
                }
            } else {
                builder.setProgress(0, 0, false)
            }
            val s = AppI18n.current
            builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, s.serviceActionDisconnect, stopServicePi)
            return builder.build()
        }

        fun createNotificationChannels(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val s = AppI18n.current
                val nm = context.getSystemService(NotificationManager::class.java)
                val ongoing = NotificationChannel(
                    CHANNEL_ONGOING,
                    s.serviceChProgressName,
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = s.serviceChProgressDesc
                }
                val alerts = NotificationChannel(
                    CHANNEL_ALERTS,
                    s.serviceChAlertsName,
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = s.serviceChAlertsDesc
                }
                nm.createNotificationChannel(ongoing)
                nm.createNotificationChannel(alerts)
            }
        }

        fun startOrUpdate(
            context: Context,
            title: String,
            subtitle: String,
            progress: Int = -1,
            progressMax: Int = 0,
            isRunningTask: Boolean = false,
            cascadeId: String = ""
        ) {
            try {
                createNotificationChannels(context)
                if (_isRunning.value) {
                    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    val n = buildOngoingNotification(
                        context = context,
                        title = title,
                        subtitle = subtitle,
                        progress = progress,
                        progressMax = progressMax,
                        isRunningTask = isRunningTask,
                        cascadeId = cascadeId
                    )
                    nm.notify(NOTIFICATION_ID, n)
                    return
                }
                val intent = Intent(context, AgyKeepAliveService::class.java).apply {
                    putExtra(EXTRA_TITLE, title)
                    putExtra(EXTRA_SUBTITLE, subtitle)
                    putExtra(EXTRA_PROGRESS, progress)
                    putExtra(EXTRA_PROGRESS_MAX, progressMax)
                    putExtra(EXTRA_IS_RUNNING, isRunningTask)
                    putExtra(EXTRA_CASCADE_ID, cascadeId)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Throwable) {
                runCatching {
                    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    val n = buildOngoingNotification(
                        context = context,
                        title = title,
                        subtitle = subtitle,
                        progress = progress,
                        progressMax = progressMax,
                        isRunningTask = isRunningTask,
                        cascadeId = cascadeId
                    )
                    nm.notify(NOTIFICATION_ID, n)
                }
            }
        }

        fun start(context: Context, title: String, subtitle: String) =
            startOrUpdate(context, title, subtitle)

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, AgyKeepAliveService::class.java))
            }
        }

        private fun buildReplyAction(
            context: Context,
            requestCode: Int,
            cascadeId: String
        ): NotificationCompat.Action {
            val s = AppI18n.current
            val remoteInput = RemoteInput.Builder(AgyNotificationActionReceiver.KEY_REPLY_TEXT)
                .setLabel(s.serviceReplyHint)
                .build()
            val replyIntent = Intent(context, AgyNotificationActionReceiver::class.java).apply {
                action = AgyNotificationActionReceiver.ACTION_REPLY
                putExtra(EXTRA_CASCADE_ID, cascadeId)
            }
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val replyPi = PendingIntent.getBroadcast(context, requestCode, replyIntent, flags)
            return NotificationCompat.Action.Builder(
                android.R.drawable.ic_menu_send,
                s.serviceReply,
                replyPi
            )
                .addRemoteInput(remoteInput)
                .setAllowGeneratedReplies(false)
                .build()
        }

        private fun buildPublicAlert(
            context: Context,
            summaryText: String,
            iconRes: Int
        ): Notification {
            return NotificationCompat.Builder(context, CHANNEL_ALERTS)
                .setSmallIcon(iconRes)
                .setContentTitle("PocketAntigravity")
                .setContentText(summaryText)
                .setAutoCancel(true)
                .build()
        }

        fun postReplyConfirmation(
            context: Context,
            replyText: String,
            cascadeId: String
        ) {
            try {
                createNotificationChannels(context)
                val s = AppI18n.current
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val launchIntent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                val pi = PendingIntent.getActivity(
                    context,
                    102,
                    launchIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val builder = NotificationCompat.Builder(context, CHANNEL_ALERTS)
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle("PocketAntigravity")
                    .setContentText(s.serviceReplySent)
                    .setRemoteInputHistory(arrayOf(replyText))
                    .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                    .setPublicVersion(buildPublicAlert(context, s.serviceReplySent, android.R.drawable.ic_dialog_info))
                    .setAutoCancel(true)
                    .setOnlyAlertOnce(true)
                    .setContentIntent(pi)
                    .addAction(buildReplyAction(context, 204, cascadeId))
                nm.notify(ALERT_NOTIFICATION_ID, builder.build())
            } catch (_: Exception) {
            }
        }

        fun postAgentAlert(context: Context, title: String, message: String, cascadeId: String = "") {
            try {
                createNotificationChannels(context)
                val s = AppI18n.current
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val launchIntent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                val pi = PendingIntent.getActivity(
                    context,
                    102,
                    launchIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val n = NotificationCompat.Builder(context, CHANNEL_ALERTS)
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle(title)
                    .setContentText(message)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                    .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                    .setPublicVersion(buildPublicAlert(context, s.servicePublicAlertReply, android.R.drawable.ic_dialog_info))
                    .setAutoCancel(true)
                    .setContentIntent(pi)
                    .addAction(buildReplyAction(context, 203, cascadeId))
                    .build()
                nm.notify(ALERT_NOTIFICATION_ID, n)
            } catch (_: Exception) {
            }
        }

        fun postApprovalAlert(
            context: Context,
            title: String,
            message: String,
            cascadeId: String,
            stepIndex: Int,
            isHighRisk: Boolean
        ) {
            try {
                createNotificationChannels(context)
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val launchIntent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                val pi = PendingIntent.getActivity(
                    context,
                    102,
                    launchIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )

                val allowIntent = Intent(context, AgyNotificationActionReceiver::class.java).apply {
                    action = AgyNotificationActionReceiver.ACTION_ALLOW
                    putExtra(EXTRA_CASCADE_ID, cascadeId)
                    putExtra(EXTRA_STEP_INDEX, stepIndex)
                }
                val allowPi = PendingIntent.getBroadcast(
                    context,
                    201,
                    allowIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )

                val denyIntent = Intent(context, AgyNotificationActionReceiver::class.java).apply {
                    action = AgyNotificationActionReceiver.ACTION_DENY
                    putExtra(EXTRA_CASCADE_ID, cascadeId)
                    putExtra(EXTRA_STEP_INDEX, stepIndex)
                }
                val denyPi = PendingIntent.getBroadcast(
                    context,
                    202,
                    denyIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )

                val s = AppI18n.current
                val allowLabel = if (isHighRisk) s.serviceHighRiskAllow else s.serviceAllow
                val builder = NotificationCompat.Builder(context, CHANNEL_ALERTS)
                    .setSmallIcon(android.R.drawable.ic_dialog_alert)
                    .setContentTitle(title)
                    .setContentText(message)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                    .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                    .setPublicVersion(buildPublicAlert(context, s.servicePublicAlertApproval, android.R.drawable.ic_dialog_alert))
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setAutoCancel(true)
                    .setContentIntent(pi)
                    .addAction(android.R.drawable.ic_input_add, allowLabel, allowPi)
                    .addAction(android.R.drawable.ic_delete, s.serviceDeny, denyPi)
                    .addAction(buildReplyAction(context, 205, cascadeId))

                nm.notify(ALERT_NOTIFICATION_ID, builder.build())
            } catch (_: Exception) {
            }
        }
    }
}
