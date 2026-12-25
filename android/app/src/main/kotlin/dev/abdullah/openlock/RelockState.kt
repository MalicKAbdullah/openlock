package dev.abdullah.openlock

import java.util.concurrent.ConcurrentHashMap

/**
 * When each app was unlocked and left, and when the screen last turned off:
 * what the relock policy orders and measures.
 *
 * [now] must count on through sleep and ignore changes to the wall clock.
 */
class RelockState(private val now: () -> Long) {
    private val unlockedAt = ConcurrentHashMap<String, Long>()
    private val leftAt = HashMap<String, Long>()
    private var screenOffAt = 0L

    fun unlocked(packageName: String) {
        unlockedAt[packageName] = now()
    }

    fun left(packageName: String) {
        leftAt[packageName] = now()
    }

    fun screenTurnedOff() {
        screenOffAt = now()
    }

    fun forgetUnlocks() = unlockedAt.clear()

    /** Unlocked, and the screen has stayed on since. */
    fun unlockedSinceScreenOff(packageName: String): Boolean {
        val at = unlockedAt[packageName] ?: return false
        return screenOffAt <= at
    }

    fun isLocked(packageName: String, mode: String, timeoutMinutes: Int): Boolean =
        LockLogic.isLocked(
            mode = mode,
            timeoutMinutes = timeoutMinutes,
            unlockedAt = unlockedAt[packageName] ?: 0L,
            leftAppAt = leftAt[packageName] ?: 0L,
            screenOffAt = screenOffAt,
            now = now(),
        )
}
