package dev.abdullah.openlock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LockTargetTest {

    private fun target(
        shownFor: String?,
        onScreen: Set<String>,
        held: Boolean = false,
        locked: Set<String> = setOf("shop", "bank"),
    ) = LockLogic.lockTarget(shownFor, onScreen, held) { it in locked }

    @Test
    fun noLockWhileNoLockedAppIsOnScreen() {
        assertNull(target(shownFor = null, onScreen = setOf("home", "notes")))
        assertNull(target(shownFor = null, onScreen = emptySet()))
    }

    @Test
    fun lockedAppIsLockedWhereverItShows() {
        // Full screen, a split-screen pane beside another app, a freeform
        // window over the home screen: all are just "on screen".
        assertEquals("shop", target(shownFor = null, onScreen = setOf("shop")))
        assertEquals("shop", target(shownFor = null, onScreen = setOf("notes", "shop")))
        assertEquals("shop", target(shownFor = null, onScreen = setOf("home", "shop")))
    }

    @Test
    fun lockComesDownOnceTheAppIsUnlockedOrGone() {
        assertNull(target(shownFor = "shop", onScreen = setOf("shop"), locked = emptySet()))
        assertNull(target(shownFor = "shop", onScreen = setOf("home")))
    }

    @Test
    fun lockMovesToTheNextLockedAppOnScreen() {
        assertEquals("shop", target(shownFor = "shop", onScreen = setOf("shop", "bank")))
        assertEquals(
            "bank",
            target(shownFor = "shop", onScreen = setOf("shop", "bank"), locked = setOf("bank")),
        )
    }

    @Test
    fun lockHoldsWhileNothingIsKnownToBeOnScreen() {
        assertEquals("shop", target(shownFor = "shop", onScreen = emptySet()))
    }

    @Test
    fun lockHoldsWhileTheLockActivityCoversItsApp() {
        assertEquals(
            "shop",
            target(shownFor = "shop", onScreen = setOf("home"), held = true),
        )
        assertNull(target(shownFor = "shop", onScreen = setOf("home")))
    }
}
