package dev.abdullah.openlock

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationManagerCompat
import java.util.concurrent.Executors

/**
 * "Lock newly installed apps". Compares what is installed with what was
 * installed at the last look, so an install is caught whether or not OpenLock
 * was running when it happened. Only this user profile's apps are visible.
 *
 * A new app is locked at once, as a pending lock in [ConfigStore]; the app,
 * which owns the config, folds it in and acknowledges it.
 */
object NewApps {

    /** Main thread: told after new apps were locked. */
    val listeners = LinkedHashSet<() -> Unit>()

    private val worker by lazy { Executors.newSingleThreadExecutor() }
    private val main by lazy { Handler(Looper.getMainLooper()) }

    private const val CHANNEL_ID = "openlock_new_apps"
    private const val NOTIFICATION_TAG = "new-app"

    /**
     * The packages installed since [known] was taken. A reinstall has a new
     * first-install time; an update keeps the old one.
     */
    fun appeared(known: Map<String, Long>, installed: Map<String, Long>): Set<String> =
        installed.filter { (pkg, installedAt) -> known[pkg] != installedAt }.keys

    fun reconcileInBackground(context: Context) {
        val app = context.applicationContext
        worker.execute { reconcile(app) }
    }

    @Synchronized
    fun reconcile(context: Context) {
        val store = ConfigStore.get(context)
        if (!store.open()) return
        if (!store.lockNewApps()) {
            store.forgetKnownApps()
            return
        }
        val installed = installedApps(context)
        // No earlier look: the option was just turned on, and it covers what
        // is installed from here on.
        val known = store.knownApps()
        if (known != null) {
            val added = appeared(known, installed)
                .filter { isLockable(context, it) }
                .toSet() - store.lockedPackages()
            if (added.isNotEmpty()) {
                store.addNewLocks(added)
                added.forEach { announce(context, it) }
                main.post { listeners.forEach { it() } }
            }
        }
        store.saveKnownApps(installed)
    }

    private fun installedApps(context: Context): Map<String, Long> =
        context.packageManager.getInstalledPackages(0)
            .associate { it.packageName to it.firstInstallTime }

    /**
     * Apps the user can open. System components stay out, and so does anything
     * whose lock could shut the user out of the phone, such as a new launcher.
     */
    private fun isLockable(context: Context, pkg: String): Boolean {
        val pm = context.packageManager
        if (pkg == context.packageName || pm.getLaunchIntentForPackage(pkg) == null) return false
        val info = pm.getApplicationInfo(pkg, 0)
        return info.flags and ApplicationInfo.FLAG_SYSTEM == 0 &&
            pkg !in LockoutRisks.of(context)
    }

    private fun announce(context: Context, pkg: String) {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Newly locked apps", NotificationManager.IMPORTANCE_LOW),
            )
            Notification.Builder(context, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE)
        }
        val pm = context.packageManager
        val label = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0))
        manager.notify(
            NOTIFICATION_TAG,
            pkg.hashCode(),
            builder
                .setContentTitle("$label is now locked")
                .setContentText("OpenLock locks newly installed apps.")
                .setSmallIcon(android.R.drawable.ic_lock_lock)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
    }
}
