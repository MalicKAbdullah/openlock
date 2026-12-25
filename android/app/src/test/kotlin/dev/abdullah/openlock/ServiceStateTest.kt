package dev.abdullah.openlock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceStateTest {

    private val state = ServiceState()
    private val replies = ArrayList<Boolean>()

    private fun replyWhen(running: Boolean) =
        state.whenRunning(running) { replies.add(state.isRunning) }

    @Test
    fun aStartIsAnsweredOnlyOnceTheServiceRuns() {
        replyWhen(true)
        assertTrue(replies.isEmpty())

        state.set(true)
        assertEquals(listOf(true), replies)
    }

    @Test
    fun aStopIsAnsweredOnlyOnceTheServiceIsGone() {
        state.set(true)
        replyWhen(false)
        assertTrue(replies.isEmpty())

        state.set(false)
        assertEquals(listOf(false), replies)
    }

    @Test
    fun nothingWaitsForAStateThatAlreadyHoldsAndNoOneIsAnsweredTwice() {
        replyWhen(false)
        assertEquals(listOf(false), replies)
        assertFalse(state.isRunning)

        replyWhen(true)
        state.set(true)
        state.set(true)
        assertEquals(listOf(false, true), replies)
    }
}
