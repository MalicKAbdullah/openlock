package dev.abdullah.openlock

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import java.util.Calendar

/**
 * Persistent foreground service that keeps [LockOverlay] over every locked
 * app on screen that is not in an unlocked session (per relock policy +
 * schedules), and [LockActivity] beneath it.
 * It learns which apps are on screen from [UsageStatsManager].
 */
class OpenLockMonitorService : Service() {

    private lateinit var store: ConfigStore
    private lateinit var usageStatsManager: UsageStatsManager
    private lateinit var tracker: ForegroundTracker
    private lateinit var overlay: LockOverlay
    private val handler = Handler(Looper.getMainLooper())

    private val onUnlocked: (String) -> Unit = { if (overlay.shownFor == it) overlay.hide() }

    private val leftAppAt = HashMap<String, Long>()
    private var screenOffAt: Long = 0L
    private var foregroundPackages: Set<String> = emptySet()

    /** The apps in view at the last poll. */
    private var lastInView: Set<String> = emptySet()

    // Apps are only watched while the screen is on; polling with it off would
    // only spend battery. Turning it off relocks, so the lock goes up over
    // the apps still on screen right away, not at the first poll after the
    // screen is back on.
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    handler.removeCallbacks(poller)
                    val now = System.currentTimeMillis()
                    screenOffAt = now
                    syncOverlay(now)
                }
                Intent.ACTION_SCREEN_ON -> {
                    reopenStore()
                    handler.removeCallbacks(poller)
                    handler.post(poller)
                }
            }
        }
    }

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // An update removes and adds the same app; neither is an install.
            if (!intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) {
                NewApps.reconcileInBackground(context)
            }
        }
    }

    /** A store that could not be read may be readable again. */
    private fun reopenStore() {
        if (!store.isReadable && store.open()) NewApps.reconcileInBackground(this)
    }

    /** Whether the notification on screen says the store can be read. */
    private var notifiedReadable = true

    private val poller = object : Runnable {
        override fun run() {
            try {
                // The app reopens or rebuilds the store too.
                if (store.isReadable != notifiedReadable) {
                    startForeground(NOTIFICATION_ID, buildNotification())
                }
                tick()
            } catch (_: Exception) {
                // Never let a transient failure kill the loop.
            }
            handler.postDelayed(this, POLL_INTERVAL_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        store = ConfigStore.get(this)
        usageStatsManager = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        // An app resumed hours ago and never paused is still on screen, so the
        // first replay starts at boot.
        tracker = ForegroundTracker(System.currentTimeMillis() - SystemClock.elapsedRealtime())
        overlay = LockOverlay(this)
        LockSession.unlockListeners += onUnlocked
        registerReceiver(
            packageReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addDataScheme("package")
            },
        )
        registerReceiver(
            screenReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            },
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        store.open()
        startForeground(NOTIFICATION_ID, buildNotification())
        NewApps.reconcileInBackground(this)
        state.set(true)
        handler.removeCallbacks(poller)
        if ((getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive) {
            handler.post(poller)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        state.set(false)
        handler.removeCallbacks(poller)
        unregisterReceiver(screenReceiver)
        unregisterReceiver(packageReceiver)
        LockSession.unlockListeners -= onUnlocked
        overlay.destroy()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun tick() {
        val now = System.currentTimeMillis()
        val current = refreshForeground(now)
        foregroundPackages = current

        // Track departures from the screen for the relock policy. An app
        // leaves when it goes out of view, not when it is paused: the lock
        // pauses every app beneath it without the user leaving any of them.
        val inView = tracker.visiblePackages()
        for (pkg in lastInView) {
            if (pkg !in inView) leftAppAt[pkg] = now
        }
        lastInView = inView
        // Once the user is in an app, its hidden-notification backlog is stale —
        // clear OpenLock's redacted notice for it. (No-op when the listener is
        // off or nothing was hidden.)
        for (pkg in current) OpenLockNotificationListenerService.onAppForegrounded(pkg)

        syncOverlay(now)
        // The lock is the overlay and the lock activity together: the
        // activity is (re)started for as long as the locked app is on screen
        // without it, and closed once the overlay is no longer up for its app.
        val target = overlay.shownFor
        val lockActivity = LockSession.lockActivity
        if (lockActivity != null && lockActivity.lockedPackage != target) {
            lockActivity.finish()
        } else if (lockActivity == null && target != null && target in current) {
            LockActivity.start(this, target)
        }
    }

    /**
     * Puts the lock overlay where [LockLogic.lockTarget] says. Level-
     * triggered: it runs on every poll against every app on screen, so no
     * way of bringing a locked app on screen has to be noticed as it happens.
     */
    private fun syncOverlay(now: Long) {
        val shownFor = overlay.shownFor
        val target = LockLogic.lockTarget(
            shownFor = shownFor,
            onScreen = foregroundPackages,
            held = shownFor != null && LockSession.lockActivity?.lockedPackage == shownFor,
            needsLock = { it != packageName && needsLock(it, now) },
        )
        if (target == null) overlay.hide() else overlay.show(target)
    }

    private fun needsLock(pkg: String, now: Long): Boolean {
        // No PIN configured yet → nothing to enforce.
        if (store.pinHash() == null) return false

        // Uninstall protection: guard the OS screens about OpenLock itself
        // (App info, uninstall dialog, device-admin deactivation), as read by
        // OpenLockGuardAccessibilityService. Checked before the locked set
        // because Settings is not in it.
        if (store.preventUninstall() && GuardedScreen.isShowing(pkg)) {
            // Respect an in-session unlock so the user can actually reach the
            // deactivate screen after authenticating; re-lock once the screen
            // has turned off since.
            val unlockedAt = LockSession.unlockedAt(pkg)
            return unlockedAt == 0L || screenOffAt > unlockedAt
        }

        val locked = store.lockedPackages().contains(pkg) ||
            LockLogic.scheduledLockedPackages(store.schedules(), Calendar.getInstance())
                .contains(pkg)
        return locked && LockLogic.isLocked(
            mode = store.relockMode(),
            timeoutMinutes = store.relockTimeoutMinutes(),
            unlockedAt = LockSession.unlockedAt(pkg),
            leftAppAt = leftAppAt[pkg] ?: 0L,
            screenOffAt = screenOffAt,
            now = now,
        )
    }

    /** Feeds the lifecycle events since the last poll to [tracker]; returns the apps on screen. */
    private fun refreshForeground(now: Long): Set<String> {
        val events = usageStatsManager.queryEvents(tracker.cursor, now)
        val event = UsageEvents.Event()
        tracker.beginBatch()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            // The lock activity is the lock, not an app on screen.
            if (event.className == LOCK_ACTIVITY) continue
            tracker.accept(
                event.timeStamp,
                event.eventType,
                event.packageName,
                event.className.orEmpty(),
            )
        }
        return tracker.resumedPackages()
    }

    private fun buildNotification(): Notification {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "App lock protection",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Shown while OpenLock is guarding your apps."
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }

        val openIntent = packageManager.getLaunchIntentForPackage(packageName)
        val pending = openIntent?.let {
            PendingIntent.getActivity(
                this,
                0,
                it,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }

        notifiedReadable = store.isReadable
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle(
                if (store.isReadable) "OpenLock is protecting your apps"
                else "Your apps are not locked",
            )
            .setContentText(
                if (store.isReadable) "Locked apps stay behind your PIN."
                else "OpenLock can't read its lock settings. Open it to fix this.",
            )
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setOngoing(true)
            .setContentIntent(pending)
            .build()
    }

    companion object {
        val state = ServiceState()

        private const val CHANNEL_ID = "openlock_monitor"
        private const val NOTIFICATION_ID = 4711
        private const val POLL_INTERVAL_MS = 300L
        private val LOCK_ACTIVITY = LockActivity::class.java.name
    }
}
