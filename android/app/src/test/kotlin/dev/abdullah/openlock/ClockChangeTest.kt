package dev.abdullah.openlock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClockChangeTest {

    private val store = FakeUsageStore()
    private val tracker = ForegroundTracker()
    private val relock = RelockState { store.elapsed }

    /** The service's poll. */
    private fun poll(): Set<String> {
        store.pass(300)
        tracker.refresh(store.wall, store.bootTime) { begin, end ->
            store.query(begin, end).map { (time, type, activity) ->
                val (pkg, name) = activity.split('/')
                ForegroundTracker.Event(time, type, pkg, name)
            }
        }
        return tracker.resumedPackages()
    }

    private fun open(pkg: String) = store.report(ForegroundTracker.ACTIVITY_RESUMED, "$pkg/Main")

    private fun close(pkg: String) {
        store.report(ForegroundTracker.ACTIVITY_PAUSED, "$pkg/Main")
        store.report(ForegroundTracker.ACTIVITY_STOPPED, "$pkg/Main")
    }

    private fun move(from: String, to: String) {
        close(from)
        open(to)
    }

    /** Home, then a clock change, then the user goes on using the phone. */
    private fun appsAreSeenAcross(change: Long) {
        open("home")
        assertEquals(setOf("home"), poll())
        store.changeClock(change)
        move("home", "bank")
        assertEquals(setOf("bank"), poll())
        move("bank", "home")
        assertEquals(setOf("home"), poll())
        move("home", "bank")
        assertEquals(setOf("bank"), poll())
    }

    @Test
    fun clockBackAnHour() = appsAreSeenAcross(-3_600_000)

    @Test
    fun clockBackADay() = appsAreSeenAcross(-86_400_000)

    @Test
    fun clockForwardADay() = appsAreSeenAcross(86_400_000)

    @Test
    fun aChangeTooSmallForTheStoreToMoveItsStamps() = appsAreSeenAcross(-1_500)

    @Test
    fun aChangeTheStoreHasNotNoticedBeforeTheNextPoll() {
        open("bank")
        assertEquals(setOf("bank"), poll())
        store.changeClock(-3_600_000)
        assertEquals(setOf("bank"), poll())
        move("bank", "home")
        assertEquals(setOf("home"), poll())
    }

    @Test
    fun anAppStillOpenKeepsItsCountOnceAcrossAChange() {
        open("bank")
        poll()
        store.changeClock(86_400_000)
        poll()
        close("bank")
        assertEquals(emptySet<String>(), poll())
    }

    private fun locked(mode: String) = relock.isLocked("bank", mode, 1)

    @Test
    fun screenOffAfterTheClockWentBackStillRelocks() {
        relock.unlocked("bank")
        store.changeClock(-86_400_000)
        store.pass(1_000)
        relock.screenTurnedOff()
        assertTrue(locked("onScreenOff"))
        assertFalse(relock.unlockedSinceScreenOff("bank"))
    }

    @Test
    fun leavingRelocksAcrossAClockChange() {
        relock.unlocked("bank")
        store.changeClock(-86_400_000)
        store.pass(1_000)
        relock.left("bank")
        assertTrue(locked("immediately"))
    }

    @Test
    fun theTimeoutCountsTimePassedNotClockTime() {
        relock.unlocked("bank")
        store.pass(1_000)
        relock.left("bank")
        store.changeClock(86_400_000)
        store.pass(59_000)
        assertFalse(locked("afterTimeout"))
        store.changeClock(-172_800_000)
        store.pass(1_000)
        assertTrue(locked("afterTimeout"))
    }
}
