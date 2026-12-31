package dev.abdullah.openlock

import dev.abdullah.openlock.ForegroundTracker.Companion.ACTIVITY_PAUSED
import dev.abdullah.openlock.ForegroundTracker.Companion.ACTIVITY_RESUMED
import dev.abdullah.openlock.ForegroundTracker.Companion.ACTIVITY_STOPPED
import dev.abdullah.openlock.ForegroundTracker.Companion.SCREEN_NON_INTERACTIVE
import org.junit.Assert.assertEquals
import org.junit.Test

class ForegroundTrackerTest {

    private val tracker = ForegroundTracker(isHome = { it == "home" })
    private val log = ArrayList<ForegroundTracker.Event>()
    private var clock = 0L

    /** Applies [events] as one poll, each a millisecond after the last. */
    private fun poll(vararg events: Pair<Int, String>) {
        for ((type, activity) in events) log(++clock, type, activity)
        refresh()
    }

    private fun log(time: Long, type: Int, activity: String) {
        val (packageName, className) = activity.split('/')
        log.add(ForegroundTracker.Event(time, type, packageName, className))
    }

    private fun refresh() = tracker.refresh(now = clock, bootTime = 0L) { begin, end ->
        log.filter { it.time >= begin && it.time < end }
    }

    private fun onScreen() = tracker.resumedPackages()

    private fun inView() = tracker.visiblePackages()

    @Test
    fun appPausedBeneathTheLockIsStillInViewUntilItStops() {
        poll(ACTIVITY_RESUMED to "shop/Main", ACTIVITY_RESUMED to "mail/Inbox")
        // The lock activity pauses both split panes; its own events are not fed.
        poll(ACTIVITY_PAUSED to "shop/Main", ACTIVITY_PAUSED to "mail/Inbox")
        assertEquals(emptySet<String>(), onScreen())
        assertEquals(setOf("shop", "mail"), inView())
        // After the unlock one pane resumes a poll before the other.
        poll(ACTIVITY_RESUMED to "shop/Main")
        assertEquals(setOf("shop", "mail"), inView())
        poll(ACTIVITY_RESUMED to "mail/Inbox")
        assertEquals(setOf("shop", "mail"), inView())
    }

    @Test
    fun appLeavesViewWhenItStops() {
        poll(ACTIVITY_RESUMED to "shop/Main")
        poll(ACTIVITY_PAUSED to "shop/Main", ACTIVITY_RESUMED to "home/Launcher")
        assertEquals(setOf("shop", "home"), inView())
        poll(ACTIVITY_STOPPED to "shop/Main")
        assertEquals(setOf("home"), inView())
    }

    @Test
    fun movingBetweenActivitiesOfAnAppKeepsItInView() {
        poll(ACTIVITY_RESUMED to "shop/Main")
        poll(ACTIVITY_PAUSED to "shop/Main")
        assertEquals(setOf("shop"), inView())
        poll(ACTIVITY_RESUMED to "shop/Cart", ACTIVITY_STOPPED to "shop/Main")
        assertEquals(setOf("shop"), inView())
    }

    @Test
    fun screenOffTakesEveryAppOutOfView() {
        poll(ACTIVITY_RESUMED to "shop/Main")
        poll(ACTIVITY_PAUSED to "shop/Main", SCREEN_NON_INTERACTIVE to "android/")
        assertEquals(emptySet<String>(), inView())
    }

    @Test
    fun fullScreenAppIsOnScreenUntilItPauses() {
        poll(ACTIVITY_RESUMED to "shop/Main")
        assertEquals(setOf("shop"), onScreen())
        poll(ACTIVITY_PAUSED to "shop/Main", ACTIVITY_RESUMED to "home/Launcher")
        assertEquals(setOf("home"), onScreen())
        poll(ACTIVITY_STOPPED to "shop/Main")
        assertEquals(setOf("home"), onScreen())
    }

    @Test
    fun everySplitPaneAndFreeformWindowIsOnScreen() {
        poll(
            ACTIVITY_RESUMED to "home/Launcher",
            ACTIVITY_RESUMED to "shop/Main",
            ACTIVITY_RESUMED to "notes/Editor",
        )
        assertEquals(setOf("home", "shop", "notes"), onScreen())
    }

    @Test
    fun appBehindADialogOfAnotherAppIsNotOnScreenUntilItReturns() {
        poll(ACTIVITY_RESUMED to "shop/Main")
        poll(ACTIVITY_PAUSED to "shop/Main", ACTIVITY_RESUMED to "system/Permission")
        assertEquals(setOf("system"), onScreen())
        poll(ACTIVITY_PAUSED to "system/Permission", ACTIVITY_RESUMED to "shop/Main")
        poll(ACTIVITY_STOPPED to "system/Permission")
        assertEquals(setOf("shop"), onScreen())
    }

    @Test
    fun activityRecreatedOverItselfStaysOnScreen() {
        // A notification tap or an app restarting its own screen: the new
        // instance resumes before the old one of the same class stops.
        poll(ACTIVITY_RESUMED to "shop/Main")
        poll(
            ACTIVITY_PAUSED to "shop/Main",
            ACTIVITY_RESUMED to "shop/Main",
            ACTIVITY_STOPPED to "shop/Main",
        )
        assertEquals(setOf("shop"), onScreen())
    }

    @Test
    fun closingOneOfTwoWindowsOfTheSameActivityKeepsTheAppOnScreen() {
        poll(ACTIVITY_RESUMED to "shop/Main", ACTIVITY_RESUMED to "shop/Main")
        poll(ACTIVITY_PAUSED to "shop/Main", ACTIVITY_STOPPED to "shop/Main")
        assertEquals(setOf("shop"), onScreen())
        poll(ACTIVITY_PAUSED to "shop/Main", ACTIVITY_STOPPED to "shop/Main")
        assertEquals(emptySet<String>(), onScreen())
    }

    @Test
    fun appThatDiesWhileResumedLeavesTheScreen() {
        // A process death stops the activity without pausing it.
        poll(ACTIVITY_RESUMED to "shop/Main")
        poll(ACTIVITY_STOPPED to "shop/Main", ACTIVITY_RESUMED to "home/Launcher")
        assertEquals(setOf("home"), onScreen())
    }

    /** Paused by a dialog, back in front, then its process dies: it stops without pausing. */
    private fun dieAfterADialog() = poll(
        ACTIVITY_RESUMED to "shop/Main",
        ACTIVITY_PAUSED to "shop/Main",
        ACTIVITY_RESUMED to "shop/Main",
        ACTIVITY_STOPPED to "shop/Main",
    )

    @Test
    fun appThatDiedIsGoneOnceTheHomeScreenIsUp() {
        dieAfterADialog()
        poll(ACTIVITY_RESUMED to "home/Launcher")
        assertEquals(setOf("home"), inView())
        poll(ACTIVITY_PAUSED to "home/Launcher", ACTIVITY_RESUMED to "mail/Inbox", ACTIVITY_STOPPED to "home/Launcher")
        assertEquals(setOf("mail"), inView())
    }

    @Test
    fun appThatDiesWithTheHomeScreenAlreadyUpIsGone() {
        poll(ACTIVITY_RESUMED to "shop/Main", ACTIVITY_PAUSED to "shop/Main", ACTIVITY_RESUMED to "shop/Main")
        poll(ACTIVITY_RESUMED to "home/Launcher", ACTIVITY_STOPPED to "shop/Main")
        assertEquals(setOf("home"), inView())
    }

    @Test
    fun popUpWindowOverTheHomeScreenStaysOnScreen() {
        poll(ACTIVITY_RESUMED to "shop/Main", ACTIVITY_RESUMED to "home/Launcher")
        assertEquals(setOf("shop", "home"), onScreen())
        dieAfterADialog()
        poll(ACTIVITY_RESUMED to "shop/Main")
        assertEquals(setOf("shop", "home"), onScreen())
    }

    @Test
    fun aSecondWindowOfAnActivityStaysOnScreenAwayFromHome() {
        poll(ACTIVITY_RESUMED to "shop/Main", ACTIVITY_PAUSED to "shop/Main", ACTIVITY_RESUMED to "shop/Main")
        poll(ACTIVITY_STOPPED to "shop/Main")
        assertEquals(setOf("shop"), onScreen())
        // Going home pauses it first; it is in view until it stops.
        poll(ACTIVITY_PAUSED to "shop/Main", ACTIVITY_RESUMED to "home/Launcher")
        assertEquals(setOf("home"), onScreen())
        assertEquals(setOf("shop", "home"), inView())
        poll(ACTIVITY_STOPPED to "shop/Main")
        assertEquals(setOf("home"), inView())
    }

    @Test
    fun screenOffEndsAnOverCount() {
        // Back from a dialog and then dead: the stop is charged to the pause
        // before it, so the app is still counted until the screen turns off.
        poll(ACTIVITY_RESUMED to "shop/Main")
        poll(ACTIVITY_PAUSED to "shop/Main", ACTIVITY_RESUMED to "shop/Main")
        poll(ACTIVITY_STOPPED to "shop/Main")
        assertEquals(setOf("shop"), onScreen())
        poll(SCREEN_NON_INTERACTIVE to "android/")
        assertEquals(emptySet<String>(), onScreen())
    }

    @Test
    fun screenOffThenOnBringsBackOnlyWhatResumes() {
        poll(ACTIVITY_RESUMED to "shop/Main")
        poll(
            SCREEN_NON_INTERACTIVE to "android/",
            ACTIVITY_PAUSED to "shop/Main",
            ACTIVITY_STOPPED to "shop/Main",
        )
        assertEquals(emptySet<String>(), onScreen())
        poll(ACTIVITY_RESUMED to "shop/Main")
        assertEquals(setOf("shop"), onScreen())
        poll(ACTIVITY_PAUSED to "shop/Main", ACTIVITY_STOPPED to "shop/Main")
        assertEquals(emptySet<String>(), onScreen())
    }

    @Test
    fun eventsSharingTheCursorTimestampAreAppliedOnce() {
        // Each poll queries from the newest timestamp seen, so it gets that
        // instant's events again, plus any logged in the same millisecond since.
        log(5, ACTIVITY_RESUMED, "shop/Main")
        log(5, ACTIVITY_RESUMED, "notes/Editor")
        clock = 6
        refresh()
        log(5, ACTIVITY_PAUSED, "notes/Editor")
        log(6, ACTIVITY_STOPPED, "notes/Editor")
        refresh()
        assertEquals(setOf("shop"), onScreen())
        log(7, ACTIVITY_PAUSED, "shop/Main")
        log(7, ACTIVITY_STOPPED, "shop/Main")
        clock = 7
        refresh()
        refresh()
        assertEquals(emptySet<String>(), onScreen())
    }

    @Test
    fun theActivitiesShowingAreToldApartFromTheRestOfTheApp() {
        poll(
            ForegroundTracker.ACTIVITY_RESUMED to "phone/Settings",
            ForegroundTracker.ACTIVITY_PAUSED to "phone/Settings",
            ForegroundTracker.ACTIVITY_RESUMED to "phone/EmergencyDialer",
        )
        assertEquals(setOf("Settings", "EmergencyDialer"), tracker.visibleClasses("phone"))
        assertEquals(setOf("EmergencyDialer"), tracker.resumedClasses("phone"))

        poll(ForegroundTracker.ACTIVITY_STOPPED to "phone/Settings")
        assertEquals(setOf("EmergencyDialer"), tracker.visibleClasses("phone"))
    }
}
