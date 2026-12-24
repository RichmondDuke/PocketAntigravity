package com.agyclient.app.launch

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.agyclient.app.MainActivity

/**
 * Quick Settings tile launching a new PocketAntigravity conversation directly.
 */
class NewRunTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        launchWithAction(this, MainActivity.ACTION_NEW_RUN, 3101)
    }
}

/**
 * Quick Settings tile launching PocketAntigravity directly into voice prompt dictation.
 */
class VoiceRunTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        launchWithAction(this, MainActivity.ACTION_VOICE_RUN, 3102)
    }
}

private fun launchWithAction(service: TileService, action: String, requestCode: Int) {
    val intent = Intent(service, MainActivity::class.java).apply {
        this.action = action
        addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
        )
    }
    if (Build.VERSION.SDK_INT >= 34) {
        val pi = PendingIntent.getActivity(
            service,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val launched = runCatching {
            TileService::class.java
                .getMethod("startActivityAndCollapse", PendingIntent::class.java)
                .invoke(service, pi)
            true
        }.getOrDefault(false)
        if (launched) return
    }
    @Suppress("DEPRECATION")
    runCatching { service.startActivityAndCollapse(intent) }
}
