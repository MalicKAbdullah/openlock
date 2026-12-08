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
import java.util.concurrent.ConcurrentHashMap

/**
 * Persistent foreground service that detects the current foreground app via
 * [UsageStatsManager] and throws up [LockActivity] over any locked app that is
 * not currently in an unlocked session (per relock policy + schedules).
 */
class OpenLockMonitorService : Service() {

    private lateinit var store: ConfigStore
    private lateinit var usageStatsManager: UsageStatsManager
    private val handler = Handler(Looper.getMainLooper())

    private val leftAppAt = ConcurrentHashMap<String, Long>()
    @Volatile private var screenOffAt: Long = 0L

    /**
     * The apps on screen, from the activity lifecycle events replayed since
     * [eventsFrom]. Split screen and freeform windows show several apps at once,
     * so every one of them is checked, not just the one that resumed last.
     */
    private val resumedActivities = HashSet<String>()
    private var foregroundPackages: Set<String> = emptySet()
    private var eventsFrom: Long = 0L
    private val lastLaunchAt = HashMap<String, Long>()

    // The foreground app is only watched while the screen is on: with it
    // off, a lock launched for the app still on top would wake the display
    // (and polling would only spend battery). Turning it on resumes polling,
    // so the lock appears as soon as the user can see the app.
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenOffAt = System.currentTimeMillis()
                    handler.removeCallbacks(poller)
                }
                Intent.ACTION_SCREEN_ON -> {
                    handler.removeCallbacks(poller)
                    handler.post(poller)
                }
            }
        }
    }

    private val poller = object : Runnable {
        override fun run() {
            try {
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
        eventsFrom = System.currentTimeMillis() - SystemClock.elapsedRealtime()
        registerReceiver(
            screenReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            },
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, buildNotification())
        isRunning = true
        handler.removeCallbacks(poller)
        if ((getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive) {
            handler.post(poller)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        handler.removeCallbacks(poller)
        runCatching { unregisterReceiver(screenReceiver) }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun tick() {
        val now = System.currentTimeMillis()
        val previous = foregroundPackages
        val current = refreshForeground(now)
        foregroundPackages = current

        // Track departures from the foreground for the relock policy.
        for (pkg in previous) {
            if (pkg !in current) leftAppAt[pkg] = now
        }

        // The lock is level-triggered: every app on screen is checked on every
        // poll, so an app that stays visible after its lock screen went away
        // without an unlock is locked again.
        for (pkg in current) {
            // Once the user is in an app, its hidden-notification backlog is stale —
            // clear OpenLock's redacted notice for it. (No-op when the listener is
            // off or nothing was hidden.)
            OpenLockNotificationListenerService.onAppForegrounded(pkg)
            // Never lock ourselves.
            if (pkg != packageName) enforce(pkg, now)
        }
    }

    private fun enforce(current: String, now: Long) {
        // Uninstall protection: guard the OS screens about OpenLock itself
        // (App info, uninstall dialog, device-admin deactivation), as read by
        // OpenLockGuardAccessibilityService. Runs before the normal locked-app
        // check because Settings is not in the locked set.
        if (store.pinHash() != null && store.preventUninstall() &&
            GuardedScreen.isShowing(current)
        ) {
            // Respect an in-session unlock so the user can actually reach the
            // deactivate screen after authenticating; re-lock once the screen
            // has turned off since.
            val unlockedAt = LockSession.unlockedAt(current)
            val stillUnlocked = unlockedAt != 0L && screenOffAt <= unlockedAt
            if (!stillUnlocked) launchLockOnce(current, now)
            return
        }

        val locked = HashSet(store.lockedPackages())
        locked.addAll(LockLogic.scheduledLockedPackages(store.schedules(), Calendar.getInstance()))
        if (!locked.contains(current)) return

        // No PIN configured yet → nothing to enforce.
        if (store.pinHash() == null) return

        val shouldLock = LockLogic.isLocked(
            mode = store.relockMode(),
            timeoutMinutes = store.relockTimeoutMinutes(),
            unlockedAt = LockSession.unlockedAt(current),
            leftAppAt = leftAppAt[current] ?: 0L,
            screenOffAt = screenOffAt,
            now = now,
        )
        if (shouldLock) launchLockOnce(current, now)
    }

    /** Shows the lock unless one is already up for [pkg] or was launched a moment ago. */
    private fun launchLockOnce(pkg: String, now: Long) {
        if (LockSession.isShownFor(pkg)) return
        if (now - (lastLaunchAt[pkg] ?: 0L) < RELAUNCH_GUARD_MS) return
        lastLaunchAt[pkg] = now
        launchLock(pkg)
    }

    private fun launchLock(packageName: String) {
        val intent = Intent(this, LockActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
            putExtra(LockActivity.EXTRA_PACKAGE, packageName)
        }
        runCatching { startActivity(intent) }
    }

    /**
     * Replays the lifecycle events since the last poll into [resumedActivities]
     * and returns the packages with an activity on screen. Replaying from the
     * last event's own timestamp is safe: applying an event twice leaves the
     * same set.
     */
    private fun refreshForeground(now: Long): Set<String> {
        val events = usageStatsManager.queryEvents(eventsFrom, now)
        val event = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            val activity = "${event.packageName}/${event.className.orEmpty()}"
            when (event.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> resumedActivities.add(activity)
                UsageEvents.Event.ACTIVITY_PAUSED,
                UsageEvents.Event.ACTIVITY_STOPPED,
                ACTIVITY_DESTROYED,
                -> resumedActivities.remove(activity)
            }
            eventsFrom = maxOf(eventsFrom, event.timeStamp)
        }
        return resumedActivities.mapTo(HashSet()) { it.substringBefore('/') }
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

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("OpenLock is protecting your apps")
            .setContentText("Locked apps stay behind your PIN.")
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setOngoing(true)
            .setContentIntent(pending)
            .build()
    }

    companion object {
        @Volatile
        var isRunning: Boolean = false
            private set

        private const val CHANNEL_ID = "openlock_monitor"
        private const val NOTIFICATION_ID = 4711
        /** UsageEvents.Event.ACTIVITY_DESTROYED, which the SDK does not expose. */
        private const val ACTIVITY_DESTROYED = 24
        private const val POLL_INTERVAL_MS = 300L
        private const val RELAUNCH_GUARD_MS = 1_500L
    }
}
