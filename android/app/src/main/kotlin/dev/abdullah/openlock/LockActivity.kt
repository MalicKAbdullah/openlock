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

    /**
     * The top resumed activity: the one the user acts in. Several activities
     * can be resumed at once (split screen, pop-up windows), and SystemUI
     * shows the biometric prompt for the top one alone.
     */
    private var onTop = false

    /** The prompt has been asked for and opens once the lock is on top. */
    private var biometricWanted = false

    /** The prompt that is up, until its result callback. */
    private var prompt: BiometricPrompt? = null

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
        // Only the monitor and the overlay start this lock, naming the app.
        // When the system brings the activity back by itself after the
        // process was replaced, the intent names none and there is nothing
        // here to lock.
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
        screen = LockScreen(
            this,
            target,
            LockSession.attempts(target),
            onLeave = ::goHome,
            onBiometric = ::promptBiometric,
            promptOnOpen = true,
        ).also { setContentView(it.view) }
        if (intent.getBooleanExtra(EXTRA_PROMPT, false)) promptBiometric()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // The overlay asking for the prompt (its fingerprint button, or its
        // PIN pad revealed from the decoy), for this lock's app.
        if (intent.getStringExtra(EXTRA_PACKAGE) == lockedPackage &&
            intent.getBooleanExtra(EXTRA_PROMPT, false)
        ) {
            promptBiometric()
        }
    }

    override fun onResume() {
        super.onResume()
        LockSession.lockActivity = this
        // Before Q only one activity is resumed at a time: the top one.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) onTopChanged(true)
    }

    override fun onTopResumedActivityChanged(isTopResumedActivity: Boolean) {
        super.onTopResumedActivityChanged(isTopResumedActivity)
        onTopChanged(isTopResumedActivity)
    }

    override fun onPause() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) onTopChanged(false)
        // Behind something else (Recents, a call) it no longer holds the lock.
        LockSession.lockActivity = null
        super.onPause()
    }

    override fun onStop() {
        // Out of sight it covers nothing, and the monitor starts a new one
        // when the locked app is back on screen.
        if (!isChangingConfigurations) finish()
        super.onStop()
    }

    override fun onDestroy() {
        if (LockSession.lockActivity === this) LockSession.lockActivity = null
        // The prompt goes with the activity, and may not report back.
        if (prompt != null) {
            prompt = null
            LockSession.setBiometricPromptUp(false)
        }
        LockSession.unlockListeners -= onUnlocked
        screen?.dispose()
        super.onDestroy()
    }

    /**
     * The prompt is up only while the lock is the activity the user acts in.
     * Once another one is (a pop-up window or a split-screen pane of the
     * locked app, which SystemUI does not treat as leaving the prompt's
     * owner), the overlay returns above everything at once and the prompt
     * closes, to open again when the lock is back on top. The lock also
     * leaves the top for a moment while the system delivers it a new start,
     * and comes back with its prompt.
     */
    private fun onTopChanged(top: Boolean) {
        onTop = top
        if (top) {
            if (biometricWanted) showBiometricPrompt()
        } else if (prompt != null) {
            biometricWanted = true
            LockSession.setBiometricPromptUp(false)
            prompt!!.cancelAuthentication()
        }
    }

    /**
     * Asks for the biometric prompt for this lock's PIN pad: it opens now if
     * the lock is on top, else as soon as it is.
     */
    fun promptBiometric() {
        biometricWanted = true
        if (onTop) showBiometricPrompt()
    }

    private fun showBiometricPrompt() {
        if (prompt != null) return
        biometricWanted = false
        hideWindowsBeneath(true)
        // The overlay steps beneath the prompt before the prompt's window is
        // added, so the prompt is the newer window of any layer they share.
        LockSession.setBiometricPromptUp(true)
        val shown = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(
                    result: BiometricPrompt.AuthenticationResult,
                ) {
                    LockSession.markUnlocked(lockedPackage)
                    onPromptEnded()
                }

                // Cancel, "Use PIN", lockout, or the prompt closed because the
                // user went Home, to Recents or to another window: back to
                // the PIN pad. A prompt closed by the lock leaving the top
                // opens again once it is back; any other waits for the user.
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    onPromptEnded()
                }
            },
        )
        prompt = shown
        val label = packageManager.getApplicationLabel(
            packageManager.getApplicationInfo(lockedPackage, 0),
        )
        shown.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle("Unlock $label")
                .setSubtitle("Use your fingerprint or enter your PIN")
                .setNegativeButtonText("Use PIN")
                .setAllowedAuthenticators(AUTHENTICATORS)
                .build(),
        )
    }

    private fun onPromptEnded() {
        prompt = null
        LockSession.setBiometricPromptUp(false)
        if (biometricWanted && onTop) {
            showBiometricPrompt()
        } else if (onTop) {
            hideWindowsBeneath(false)
        }
    }

    /**
     * While its prompt is up, or wanted again once the lock is back on top,
     * the lock activity occludes the windows beneath it.
     *
     * The overlay then covering the locked app is an app overlay, which any
     * visible window that hides overlays hides (Settings beneath the lock,
     * for one). Occluded, such a window is no longer visible, so the app
     * overlay keeps covering the locked app even when the app is brought
     * above the lock activity in a pop-up window, before the lock hears it
     * has lost the top. Otherwise the lock activity is translucent to the
     * system ([R.style.LockTheme]), so it occludes nothing once the user
     * closes the prompt.
     */
    private fun hideWindowsBeneath(hide: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) setTranslucent(!hide)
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
        private const val EXTRA_PROMPT = "prompt"

        const val AUTHENTICATORS = BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.BIOMETRIC_WEAK

        /**
         * Starts the lock for [lockedPackage], or brings it on top. With
         * [prompt] it also asks for the biometric prompt, which opens once
         * the lock is on top.
         */
        fun start(context: Context, lockedPackage: String, prompt: Boolean = false) {
            context.startActivity(
                Intent(context, LockActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                    putExtra(EXTRA_PACKAGE, lockedPackage)
                    putExtra(EXTRA_PROMPT, prompt)
                },
            )
        }
    }
}
