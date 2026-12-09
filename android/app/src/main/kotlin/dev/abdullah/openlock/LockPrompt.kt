package dev.abdullah.openlock

import android.os.Build
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

/**
 * One biometric prompt for a lock: opened by [open], ended by [cancel] or by
 * one of its results. A prompt reports at most one result, and none once
 * cancelled.
 *
 * From Android 9 the prompt is SystemUI's, opened through the platform
 * [android.hardware.biometrics.BiometricPrompt]: every [open] is a new
 * authentication of its own. SystemUI closes a prompt whose app is not the
 * top activity, and reports that as the user cancelling, or not at all
 * (BiometricService drops the error of a session that is no longer
 * current), so no state here waits on a result. androidx.biometric's prompt
 * does: it ignores every later request from the same activity while it still
 * counts its last prompt as showing.
 *
 * Before Android 9 the prompt is androidx.biometric's fingerprint dialog, a
 * fragment of the lock activity.
 */
class LockPrompt(
    private val activity: FragmentActivity,
    private val title: String,
    private val onSucceeded: () -> Unit,
    /** The user chose the PIN pad ("Use PIN"), or biometrics cannot be used now (a lockout, no sensor). */
    private val onDeclined: () -> Unit,
    /**
     * It closed without an answer: the user dismissed it, or SystemUI did
     * because another activity took the top. The two report the same error.
     */
    private val onClosed: () -> Unit,
) {
    private var ended = false
    private var cancelSignal: () -> Unit = {}

    fun open() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) openPlatform() else openCompat()
    }

    /** Ends the prompt; it reports nothing more. */
    fun cancel() {
        if (ended) return
        ended = true
        cancelSignal()
    }

    private fun report(result: () -> Unit) {
        if (ended) return
        ended = true
        result()
    }

    private fun openPlatform() {
        val executor = ContextCompat.getMainExecutor(activity)
        val builder = android.hardware.biometrics.BiometricPrompt.Builder(activity)
            .setTitle(title)
            .setSubtitle(SUBTITLE)
            .setNegativeButton(NEGATIVE, executor) { _, _ -> report(onDeclined) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setAllowedAuthenticators(LockActivity.AUTHENTICATORS)
        }
        val signal = CancellationSignal()
        cancelSignal = signal::cancel
        builder.build().authenticate(
            signal,
            executor,
            object : android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(
                    result: android.hardware.biometrics.BiometricPrompt.AuthenticationResult,
                ) = report(onSucceeded)

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) =
                    report(if (errorCode in CLOSED_ERRORS) onClosed else onDeclined)
            },
        )
    }

    private fun openCompat() {
        val prompt = androidx.biometric.BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(activity),
            object : androidx.biometric.BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(
                    result: androidx.biometric.BiometricPrompt.AuthenticationResult,
                ) = report(onSucceeded)

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) =
                    report(if (errorCode in CLOSED_ERRORS) onClosed else onDeclined)
            },
        )
        cancelSignal = prompt::cancelAuthentication
        prompt.authenticate(
            androidx.biometric.BiometricPrompt.PromptInfo.Builder()
                .setTitle(title)
                .setSubtitle(SUBTITLE)
                .setNegativeButtonText(NEGATIVE)
                .setAllowedAuthenticators(LockActivity.AUTHENTICATORS)
                .build(),
        )
    }

    private companion object {
        const val SUBTITLE = "Use your fingerprint or enter your PIN"
        const val NEGATIVE = "Use PIN"

        /**
         * The errors of a prompt closed without an answer. The platform and
         * androidx.biometric share these values; "Use PIN" reports through
         * the negative button on the platform and as ERROR_NEGATIVE_BUTTON on
         * androidx, which is a decline.
         */
        val CLOSED_ERRORS = setOf(
            android.hardware.biometrics.BiometricPrompt.BIOMETRIC_ERROR_CANCELED,
            android.hardware.biometrics.BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED,
        )
    }
}
