package dev.abdullah.openlock

import org.junit.Assert.assertEquals
import org.junit.Test

class OwnerVisitTest {
    private var over = 0
    private val visit = OwnerVisit.Visit { over++ }

    @Test
    fun leavingEndsTheVisit() {
        visit.resumed()
        visit.stopped()
        assertEquals(1, over)
    }

    @Test
    fun aSystemScreenOpenLockOpenedIsPartOfTheVisit() {
        visit.sentToSystemScreen()
        visit.stopped()
        visit.resumed()
        assertEquals(0, over)
        visit.stopped()
        assertEquals(1, over)
    }

    @Test
    fun aDialogOverOpenLockDoesNotExcuseLeavingLater() {
        visit.sentToSystemScreen()
        visit.resumed()
        visit.stopped()
        assertEquals(1, over)
    }

    @Test
    fun theScreenTurningOffOnASystemScreenEndsTheVisit() {
        visit.sentToSystemScreen()
        visit.stopped()
        visit.screenOff()
        assertEquals(1, over)
    }
}
