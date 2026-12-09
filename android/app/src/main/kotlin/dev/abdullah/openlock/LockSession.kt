package dev.abdullah.openlock

import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap

/**
 * Shared, in-memory session state between [OpenLockMonitorService], the lock
 * overlay it shows and [LockActivity]. Deliberately not persisted: unlocks live
 * only for the current boot/session so a reboot re-locks everything.
 */
object LockSession {
    private val unlockedAt = ConcurrentHashMap<String, Long>()

    /** Told of every unlock, on the main thread, so the lock comes down at once. */
    val unlockListeners = LinkedHashSet<(String) -> Unit>()

    /**
     * The [LockActivity] up, from its creation until it is destroyed. It
     * finishes once out of sight, so meanwhile it is in front of the app it
     * locks, and the lock must stay up for that long. Main thread only.
     */
    var lockActivity: LockActivity? = null
        private set

    fun lockActivityCreated(activity: LockActivity) {
        lockActivity = activity
    }

    fun lockActivityDestroyed(activity: LockActivity) {
        if (lockActivity === activity) lockActivity = null
    }

    /** The lock activity is on top with its biometric prompt up. Main thread only. */
    var biometricPromptUp = false
        private set

    /** Told, on the main thread, when [biometricPromptUp] changes. */
    val biometricPromptListeners = LinkedHashSet<() -> Unit>()

    fun setBiometricPromptUp(up: Boolean) {
        if (biometricPromptUp == up) return
        biometricPromptUp = up
        for (listener in biometricPromptListeners.toList()) listener()
    }

    private val attempts = HashMap<String, LockAttempts>()

    /** The wrong-PIN count shared by the lock screens up for [packageName]. Main thread only. */
    fun attempts(packageName: String): LockAttempts =
        attempts.getOrPut(packageName) { LockAttempts(SystemClock::elapsedRealtime) }

    /** Starts a new count as a lock goes up for [packageName]. Main thread only. */
    fun resetAttempts(packageName: String) {
        attempts.remove(packageName)
    }

    fun markUnlocked(packageName: String) {
        unlockedAt[packageName] = System.currentTimeMillis()
        for (listener in unlockListeners.toList()) listener(packageName)
    }

    fun unlockedAt(packageName: String): Long = unlockedAt[packageName] ?: 0L

    fun clear(packageName: String) {
        unlockedAt.remove(packageName)
    }

    fun clearAll() = unlockedAt.clear()
}
