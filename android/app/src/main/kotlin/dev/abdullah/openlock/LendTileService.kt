package dev.abdullah.openlock

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log

/**
 * The quick settings tile. It starts Lend mode with the last choice, also on
 * the phone's lock screen. It never ends it: it opens OpenLock, which asks for
 * the PIN. Only SystemUI can bind it (BIND_QUICK_SETTINGS_TILE).
 */
class LendTileService : TileService() {

    override fun onStartListening() = sync()

    override fun onClick() {
        val tap = try {
            LendMode.engine(this)?.tileTapped() ?: LendEngine.Tap.OPEN_APP
        } catch (e: IllegalStateException) {
            // Android refused to start the monitor, or the state was not
            // saved. OpenLock, opened, shows where Lend mode stands.
            Log.e(TAG, "Lend mode did not start", e)
            LendEngine.Tap.OPEN_APP
        }
        sync()
        if (tap == LendEngine.Tap.OPEN_APP) {
            if (isLocked) unlockAndRun(::openApp) else openApp()
        }
    }

    private fun sync() {
        val tile = qsTile ?: return
        val active = LendMode.engine(this)?.state?.active == true
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    private fun openApp() {
        val intent = checkNotNull(packageManager.getLaunchIntentForPackage(packageName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(
                PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE),
            )
        } else {
            @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
            startActivityAndCollapse(intent)
        }
    }

    private companion object {
        const val TAG = "OpenLockLend"
    }
}
