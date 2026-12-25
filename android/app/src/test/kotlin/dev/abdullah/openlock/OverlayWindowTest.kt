package dev.abdullah.openlock

import dev.abdullah.openlock.LockLogic.OverlayWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayWindowTest {

    @Test
    fun accessibilityOverlayWhileTheGuardHostsIt() {
        // It needs no permission to draw over apps.
        for (allowed in listOf(true, false)) {
            assertEquals(
                OverlayWindow.ACCESSIBILITY,
                LockLogic.overlayWindow(accessibilityHost = true, overlayAllowed = allowed),
            )
        }
    }

    @Test
    fun appOverlayWithoutTheGuard() {
        assertEquals(
            OverlayWindow.APPLICATION,
            LockLogic.overlayWindow(accessibilityHost = false, overlayAllowed = true),
        )
    }

    @Test
    fun noWindowWithoutTheGuardOrTheOverlayPermission() {
        assertNull(LockLogic.overlayWindow(accessibilityHost = false, overlayAllowed = false))
    }

    @Test
    fun withoutAWindowTheLockActivityCanStartOnlyBeforeAndroid10() {
        assertTrue(LockLogic.activityStartsWithoutAWindow(sdk = 28))
        assertFalse(LockLogic.activityStartsWithoutAWindow(sdk = 29))
    }

    @Test
    fun accessibilityOverlayStepsAsideOnlyWhileThePromptIsUp() {
        assertTrue(LockLogic.hiddenForPrompt(OverlayWindow.ACCESSIBILITY, biometricPromptUp = true))
        assertFalse(LockLogic.hiddenForPrompt(OverlayWindow.ACCESSIBILITY, biometricPromptUp = false))
    }

    @Test
    fun appOverlayIsAlreadyBeneathThePrompt() {
        assertFalse(LockLogic.hiddenForPrompt(OverlayWindow.APPLICATION, biometricPromptUp = true))
        assertFalse(LockLogic.hiddenForPrompt(OverlayWindow.APPLICATION, biometricPromptUp = false))
    }
}
