package dev.abdullah.openlock

import android.content.Context
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle

/**
 * The lock as a full-screen activity, up beneath [LockOverlay] for as long
 * as a locked app is on screen. It does what the overlay cannot:
 *
 * - It stays visible when a window that hides app overlays (Settings, a
 *   permission dialog, a banking app guarding its own screen) hides the
 *   overlay. Being a task, it then covers a locked app that is full screen
 *   beneath it, but not one the system shows beside it in split screen or
 *   above it in a freeform window.
 * - It is a foreground activity, which Android requires for the biometric
 *   prompt and for the camera behind the intruder photo.
 */
class LockActivity : FragmentActivity() {

    /** The app this lock is for. */
    lateinit var lockedPackage: String
        private set
    private var screen: LockScreen? = null

    /** The PIN pad (not the decoy) has been reached, so biometrics apply. */
    private var biometricWanted = false

    /** A BiometricPrompt is currently up; guards against double-prompting. */
    private var biometricInFlight = false

    private val onUnlocked: (String) -> Unit = { if (it == lockedPackage) finish() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        // Shown over the keyguard so a locked app is never visible above it,
        // but never turning the screen on: the lock waits for the user.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        }
        // Only the monitor starts this lock, naming the app. When the system
        // brings the activity back by itself after the process was replaced,
        // the intent names none and there is nothing here to lock.
        val target = intent.getStringExtra(EXTRA_PACKAGE)
        if (target == null) {
            finish()
            return
        }
        lockedPackage = target
        LockSession.unlockListeners += onUnlocked

        // LockTheme's window background follows the device night mode; a
        // forced Light/Dark appearance can differ, so the window takes the
        // resolved palette before any content is set and the first frame
        // never shows the other mode's background.
        applyWindowColors(LockPalette.resolve(this))
        screen = LockScreen(this, target, LockSession.attempts(target), onLeave = ::goHome, onBiometric = ::promptBiometric)
            .also { setContentView(it.view) }
    }

    override fun onResume() {
        super.onResume()
        LockSession.lockActivity = this
        // The prompt returns every time the PIN pad comes back in front.
        if (biometricWanted) promptBiometric()
    }

    override fun onPause() {
        // Behind something else (Recents, a call) it no longer holds the lock.
        // Its own biometric prompt is part of the lock: some devices (Samsung)
        // pause the activity beneath the prompt, and dropping the hold then
        // makes the monitor start the lock again, which cancels the prompt.
        if (!biometricInFlight) LockSession.lockActivity = null
        super.onPause()
    }

    override fun onStop() {
        // Out of sight it covers nothing, and the monitor starts a new one
        // when the locked app is back on screen.
        if (!isChangingConfigurations) finish()
        super.onStop()
    }

    override fun onDestroy() {
        releaseHold()
        LockSession.unlockListeners -= onUnlocked
        screen?.dispose()
        super.onDestroy()
    }

    private fun releaseHold() {
        if (LockSession.lockActivity === this) LockSession.lockActivity = null
    }

    /**
     * Shows the biometric prompt, for this lock's own PIN pad or the
     * overlay's. Idempotent while a prompt is up.
     */
    fun promptBiometric() {
        biometricWanted = true
        if (biometricInFlight || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        biometricInFlight = true
        val prompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(
                    result: BiometricPrompt.AuthenticationResult,
                ) {
                    biometricInFlight = false
                    LockSession.markUnlocked(lockedPackage)
                }

                // Cancel / "Use PIN" / lockout: back to the PIN pad, with no
                // new prompt until the lock comes back in front.
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    biometricInFlight = false
                    // The prompt was all that held the lock while paused.
                    if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                        releaseHold()
                    }
                }
            },
        )
        val label = packageManager.getApplicationLabel(
            packageManager.getApplicationInfo(lockedPackage, 0),
        )
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle("Unlock $label")
                .setSubtitle("Use your fingerprint or enter your PIN")
                .setNegativeButtonText("Use PIN")
                .setAllowedAuthenticators(AUTHENTICATORS)
                .build(),
        )
    }

    /** Colours the status and navigation bars like the lock background. */
    private fun applyWindowColors(p: LockPalette) {
        window.setBackgroundDrawable(ColorDrawable(p.background))
        WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION")
        window.statusBarColor = p.background
        @Suppress("DEPRECATION")
        window.navigationBarColor = p.background
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !p.isDark
            isAppearanceLightNavigationBars = !p.isDark
        }
    }

    private fun goHome() {
        startActivity(
            Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
        finish()
    }

    companion object {
        private const val EXTRA_PACKAGE = "package"

        const val AUTHENTICATORS = BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.BIOMETRIC_WEAK

        fun start(context: Context, lockedPackage: String) {
            context.startActivity(
                Intent(context, LockActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                    putExtra(EXTRA_PACKAGE, lockedPackage)
                },
            )
        }
    }
}
