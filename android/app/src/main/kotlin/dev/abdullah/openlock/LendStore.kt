package dev.abdullah.openlock

import android.content.SharedPreferences

/**
 * Lend mode as stored: whether it is on, and the apps chosen for it. While off,
 * [chosen] is the last choice; null before there has been one. A chosen app is
 * kept with its first-install time, which a reinstall changes.
 */
data class LendState(val active: Boolean, val chosen: Map<String, Long>?) {
    /** The apps that open while the phone is lent; null while it is not. */
    val lentApps: Set<String>?
        get() = if (active) checkNotNull(chosen).keys else null
}

/**
 * [LendState] in the enforcement preferences. Both keys are written in one
 * commit, on disk before the call returns, and readers take [state], which is
 * replaced whole. Written on the main thread only.
 */
class LendStore(private val prefs: SharedPreferences) {

    @Volatile
    var state: LendState = read()
        private set

    fun write(next: LendState) {
        val editor = prefs.edit().putBoolean(KEY_ACTIVE, next.active)
        val chosen = next.chosen
        if (chosen == null) {
            editor.remove(KEY_CHOSEN)
        } else {
            editor.putString(KEY_CHOSEN, chosen.entries.joinToString(",") { "${it.key}@${it.value}" })
        }
        val saved = editor.commit()
        state = next
        check(saved) { "Lend mode could not be saved" }
    }

    // Package names hold neither ',' nor '@'.
    private fun read() = LendState(
        active = prefs.getBoolean(KEY_ACTIVE, false),
        chosen = prefs.getString(KEY_CHOSEN, null)
            ?.split(',')
            ?.filter { it.isNotEmpty() }
            ?.associate { it.substringBefore('@') to it.substringAfter('@').toLong() },
    )

    private companion object {
        const val KEY_ACTIVE = "lend_active"
        const val KEY_CHOSEN = "lend_chosen"
    }
}
