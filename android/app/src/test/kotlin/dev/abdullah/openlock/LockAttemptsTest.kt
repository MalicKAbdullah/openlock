package dev.abdullah.openlock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockAttemptsTest {

    private var clock = 0L
    private val attempts = LockAttempts { clock }

    @Test
    fun failuresAreCountedAcrossEveryScreenSharingTheLock() {
        var seenByOtherScreen = 0
        attempts.listeners += { seenByOtherScreen++ }
        assertEquals(1, attempts.recordFailure())
        assertEquals(2, attempts.recordFailure())
        assertEquals(2, seenByOtherScreen)
    }

    @Test
    fun noCooldownBeforeTheFifthFailure() {
        repeat(4) { attempts.recordFailure() }
        assertFalse(attempts.coolingDown())
        assertEquals(0, attempts.cooldownSecondsLeft())
    }

    @Test
    fun fifthFailureStartsAThirtySecondCooldownThatRunsOut() {
        repeat(5) { attempts.recordFailure() }
        assertTrue(attempts.coolingDown())
        assertEquals(30, attempts.cooldownSecondsLeft())
        clock += 29_001
        assertEquals(1, attempts.cooldownSecondsLeft())
        clock += 999
        assertFalse(attempts.coolingDown())
        assertEquals(0, attempts.cooldownSecondsLeft())
    }

    @Test
    fun cooldownDoublesWithEachFurtherFailure() {
        repeat(6) { attempts.recordFailure() }
        assertEquals(60, attempts.cooldownSecondsLeft())
    }
}
