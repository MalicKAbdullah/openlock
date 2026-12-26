package dev.abdullah.openlock

import android.hardware.biometrics.BiometricPrompt
import dev.abdullah.openlock.LockLogic.PromptEnd
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockPromptTest {

    private fun due(
        wanted: Boolean = true,
        onTop: Boolean = true,
        inView: Boolean = true,
        screenOn: Boolean = true,
    ) = LockLogic.promptDue(wanted, onTop, inView, screenOn)

    @Test
    fun promptOpensOnceTheLockIsOnTopAndInView() {
        assertTrue(due())
    }

    @Test
    fun promptWaitsForTheLockToBeInView() {
        // On top but not drawn yet: the task list still puts the app first.
        assertFalse(due(inView = false))
    }

    @Test
    fun promptWaitsForTheTopAndTheScreen() {
        assertFalse(due(onTop = false))
        assertFalse(due(screenOn = false))
    }

    @Test
    fun promptStaysClosedOnceTheUserChoseThePin() {
        assertFalse(due(wanted = false))
    }

    @Test
    fun promptTakenByTheSystemIsNotTheUserDismissingIt() {
        assertEquals(
            PromptEnd.TAKEN,
            LockLogic.promptEnd(BiometricPrompt.BIOMETRIC_ERROR_CANCELED),
        )
        assertEquals(
            PromptEnd.DISMISSED,
            LockLogic.promptEnd(BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED),
        )
    }

    @Test
    fun promptThatCannotRunLeavesThePinPad() {
        for (error in listOf(
            BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT,
            BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT_PERMANENT,
            BiometricPrompt.BIOMETRIC_ERROR_TIMEOUT,
            BiometricPrompt.BIOMETRIC_ERROR_NO_BIOMETRICS,
            BiometricPrompt.BIOMETRIC_ERROR_HW_UNAVAILABLE,
        )) {
            assertEquals(PromptEnd.DECLINED, LockLogic.promptEnd(error))
        }
    }
}
