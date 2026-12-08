package dev.abdullah.openlock

/**
 * The wrong PINs entered against one lock, and the cooldown they earn.
 *
 * The lock for an app is two [LockScreen]s, the overlay's and the lock
 * activity's, and the user types on whichever is in front. Both count here,
 * so the intruder threshold and the cooldown see every attempt.
 *
 * [now] is a monotonic clock in milliseconds. Main thread only.
 */
class LockAttempts(private val now: () -> Long) {
    private var failed = 0
    private var cooldownUntil = 0L

    /** Told after every wrong PIN. */
    val listeners = LinkedHashSet<() -> Unit>()

    /** Counts a wrong PIN and returns how many there have been. */
    fun recordFailure(): Int {
        failed++
        cooldownUntil = now() + cooldownSeconds(failed) * 1000L
        for (listener in listeners.toList()) listener()
        return failed
    }

    fun coolingDown(): Boolean = now() < cooldownUntil

    /** Whole seconds of cooldown left, rounded up; 0 when none is running. */
    fun cooldownSecondsLeft(): Int = ((cooldownUntil - now() + 999) / 1000).coerceAtLeast(0).toInt()

    companion object {
        private const val MAX_FREE_ATTEMPTS = 5

        /** Mirror of the Dart escalating cooldown: 30s at the 5th failure,
         *  doubling, capped at 15 minutes. */
        fun cooldownSeconds(attempts: Int): Int {
            if (attempts < MAX_FREE_ATTEMPTS) return 0
            var seconds = 30
            repeat(attempts - MAX_FREE_ATTEMPTS) {
                seconds *= 2
                if (seconds >= 900) return 900
            }
            return seconds
        }
    }
}
