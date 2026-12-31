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
import android.provider.Settings
import android.util.Log
import java.util.Calendar
import kotlin.concurrent.thread

/**
 * Persistent foreground service that keeps [LockOverlay] over every locked
 * app on screen that is not in an unlocked session (per relock policy +
 * schedules), and [LockActivity] beneath it. Where Android lets it add no
 * window, only the lock activity is left, where Android still starts it.
 * It learns which apps are on screen from [UsageStatsManager].
 */
class OpenLockMonitorService : Service() {

    private lateinit var store: ConfigStore
    private lateinit var usageStatsManager: UsageStatsManager
    private lateinit var tracker: ForegroundTracker
    private lateinit var overlay: LockOverlay
    private val handler = Handler(Looper.getMainLooper())

    /** The app the lock is wanted on, whether or not a window can show it. */
    private var lockTarget: String? = null

    private val onUnlocked: (String) -> Unit = {
        if (lockTarget == it) {
            lockTarget = null
            overlay.hide()
        }
    }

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
                    LockSession.relock.screenTurnedOff()
                    syncLock()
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
                EssentialApps.invalidate()
                LendMode.engine(context)?.reconcile()
                NewApps.reconcileInBackground(context)
            }
        }
    }

    /** A store that could not be read may be readable again. */
    private fun reopenStore() {
        if (!store.isReadable && store.open()) NewApps.reconcileInBackground(this)
        // Installs and default apps can have changed unseen.
        EssentialApps.invalidate()
        LendMode.engine(this)?.reconcile()
    }

    /** What the notification on screen says. */
    private var notified = Protection.GUARDING

    private enum class Protection { GUARDING, LENDING, UNREADABLE, CANNOT_LOCK }

    /** Whether locked apps can be locked. */
    private fun protection(): Protection {
        if (!store.isReadable) return Protection.UNREADABLE
        val window = LockLogic.overlayWindow(
            accessibilityHost = OpenLockGuardAccessibilityService.connected != null,
            overlayAllowed = Settings.canDrawOverlays(this),
        )
        return when {
            window == null && !LockLogic.activityStartsWithoutAWindow(Build.VERSION.SDK_INT) ->
                Protection.CANNOT_LOCK
            LendMode.lentApps(store) != null -> Protection.LENDING
            else -> Protection.GUARDING
        }
    }

    private val poller = object : Runnable {
        override fun run() {
            try {
                // The app reopens or rebuilds the store too.
                if (protection() != notified) {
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
        tracker = ForegroundTracker(isHome = { it in EssentialApps.of(this).homes })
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
        LendMode.engine(this)?.reconcile()
        startForeground(NOTIFICATION_ID, buildNotification())
        NewApps.reconcileInBackground(this)
        sealIntruderPhotosInBackground()
        state.set(true)
        handler.removeCallbacks(poller)
        if ((getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive) {
            handler.post(poller)
        }
        return START_STICKY
    }

    /** After an update, without waiting for the app to be opened. */
    private fun sealIntruderPhotosInBackground() {
        if (!store.isReadable) return
        thread(name = "openlock-seal-photos") {
            // Left in the clear, a photo is sealed at the next start.
            runCatching { store.sealIntruderPhotos(IntruderPhotos.of(this)) }
                .onFailure { Log.e(TAG, "Intruder photos could not be sealed", it) }
        }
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
        val current = refreshForeground()
        val visible = tracker.visiblePackages()
        val lent = LendMode.lentApps(store) != null
        foregroundPackages = if (lent) {
            LockLogic.onScreenWhileLent(current, visible, urgentScreenIn(current))
        } else {
            current
        }

        // Track departures from the screen for the relock policy. An app
        // leaves when it goes out of view, not when it is paused: the lock
        // pauses every app beneath it without the user leaving any of them.
        val inView = if (lent) {
            LockLogic.inViewWhileLent(current, visible, EssentialApps.of(this).homes)
        } else {
            visible
        }
        for (pkg in lastInView) {
            if (pkg in inView) continue
            LockSession.relock.left(pkg)
            LockSession.lockActivity?.takeIf { it.lockedPackage == pkg }?.lockedAppLeftView()
        }
        lastInView = inView
        // Once the user is in an app, its hidden-notification backlog is stale —
        // clear OpenLock's redacted notice for it. (No-op when the listener is
        // off or nothing was hidden.)
        for (pkg in current) OpenLockNotificationListenerService.onAppForegrounded(pkg)

        syncLock()
        // The lock is the overlay and the lock activity together: the
        // activity is (re)started for as long as the locked app is on screen
        // without it, and closed once the lock is no longer wanted on its app.
        val target = lockTarget
        val lockActivity = LockSession.lockActivity
        if (lockActivity != null && lockActivity.lockedPackage != target) {
            lockActivity.finish()
        } else if (lockActivity == null && target != null && target in current) {
            LockActivity.start(this, target)
        }
    }

    /** Whether a call or emergency screen is in front. */
    private fun urgentScreenIn(resumed: Set<String>): Boolean {
        val essentials = EssentialApps.of(this)
        val calling = EssentialApps.callInProgress(this)
        return resumed.any { pkg ->
            (calling && pkg in essentials.callApps) ||
                tracker.resumedClasses(pkg).any { "$pkg/$it" in essentials.emergencyScreens }
        }
    }

    /**
     * Puts the lock overlay where [LockLogic.lockTarget] says. Level-
     * triggered: it runs on every poll against every app on screen, so no
     * way of bringing a locked app on screen has to be noticed as it happens.
     */
    private fun syncLock() {
        val shownFor = lockTarget
        val target = LockLogic.lockTarget(
            shownFor = shownFor,
            onScreen = foregroundPackages,
            held = shownFor != null && LockSession.lockActivity?.lockedPackage == shownFor,
            needsLock = { it != packageName && needsLock(it) },
        )
        lockTarget = target
        if (target == null) overlay.hide() else overlay.show(target)
    }

    private fun needsLock(pkg: String): Boolean {
        // No PIN configured yet → nothing to enforce.
        if (store.pinHash() == null) return false

        val lentTo = LendMode.lentApps(store)

        // Uninstall protection: guard the OS screens about OpenLock itself
        // (App info, permission and access pages, uninstall dialog), as read
        // by OpenLockGuardAccessibilityService. Checked before the locked set
        // because Settings is not in it.
        if (store.preventUninstall() && GuardedScreen.isShowing(pkg)) {
            // An unlock, or the owner being sent here by OpenLock itself,
            // holds while the user stays in that app.
            return LockSession.relock.isLocked(pkg, "immediately", 0)
        }

        val locked = if (lentTo != null) {
            LockLogic.needsLockWhileLent(
                packageName = pkg,
                showing = tracker.visibleClasses(pkg),
                chosen = lentTo,
                essentials = EssentialApps.of(this),
                callInProgress = EssentialApps.callInProgress(this),
            )
        } else {
            store.lockedPackages().contains(pkg) ||
                LockLogic.scheduledLockedPackages(store.schedules(), Calendar.getInstance())
                    .contains(pkg)
        }
        return locked &&
            LockSession.relock.isLocked(
                pkg,
                LockLogic.relockMode(lentTo != null, store.relockMode()),
                store.relockTimeoutMinutes(),
            )
    }

    /** Feeds the lifecycle events since the last poll to [tracker]; returns the apps on screen. */
    private fun refreshForeground(): Set<String> {
        // Usage events are the one thing here stamped by the wall clock.
        val now = System.currentTimeMillis()
        tracker.refresh(now, now - SystemClock.elapsedRealtime(), ::usageEvents)
        return tracker.resumedPackages()
    }

    private fun usageEvents(begin: Long, end: Long): List<ForegroundTracker.Event> {
        val events = usageStatsManager.queryEvents(begin, end)
        val event = UsageEvents.Event()
        val result = ArrayList<ForegroundTracker.Event>()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            // The lock activity is the lock, not an app on screen.
            if (event.className == LOCK_ACTIVITY) continue
            result.add(
                ForegroundTracker.Event(
                    event.timeStamp,
                    event.eventType,
                    event.packageName,
                    event.className.orEmpty(),
                ),
            )
        }
        return result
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

        notified = protection()
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val (title, text) = when (notified) {
            Protection.GUARDING ->
                "OpenLock is protecting your apps" to "Locked apps stay behind your PIN."
            Protection.LENDING ->
                "Lend mode is on" to "Other apps ask for your PIN. Tap to open OpenLock."
            Protection.UNREADABLE ->
                "Your apps are not locked" to
                    "OpenLock can't read its lock settings. Open it to fix this."
            Protection.CANNOT_LOCK ->
                "Your apps are not locked" to
                    "Allow OpenLock to display over other apps."
        }
        return builder
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setOngoing(true)
            .setContentIntent(pending)
            .build()
    }

    companion object {
        val state = ServiceState()

        private const val TAG = "OpenLockMonitor"
        private const val CHANNEL_ID = "openlock_monitor"
        private const val NOTIFICATION_ID = 4711
        private const val POLL_INTERVAL_MS = 300L
        private val LOCK_ACTIVITY = LockActivity::class.java.name
    }
}
