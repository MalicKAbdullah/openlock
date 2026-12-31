package dev.abdullah.openlock

import android.content.SharedPreferences

/** Preferences in memory. A commit applies all of an editor's changes at once. */
class FakePreferences : SharedPreferences {
    private val values = HashMap<String, Any>()
    var commits = 0
        private set
    var commitSucceeds = true

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val changes = HashMap<String, Any?>()

        private fun change(key: String?, value: Any?) = apply { changes[key!!] = value }

        override fun putString(key: String?, value: String?) = change(key, value)
        override fun putStringSet(key: String?, value: MutableSet<String>?) = change(key, value)
        override fun putInt(key: String?, value: Int) = change(key, value)
        override fun putLong(key: String?, value: Long) = change(key, value)
        override fun putFloat(key: String?, value: Float) = change(key, value)
        override fun putBoolean(key: String?, value: Boolean) = change(key, value)
        override fun remove(key: String?) = change(key, null)
        override fun clear() = apply { values.clear() }

        override fun commit(): Boolean {
            commits++
            for ((key, value) in changes) {
                if (value == null) values.remove(key) else values[key] = value
            }
            return commitSucceeds
        }

        override fun apply(): Unit = error("Lend mode is written with commit")
    }

    override fun getAll(): MutableMap<String, *> = HashMap(values)
    override fun getString(key: String?, fallback: String?) = values[key] as String? ?: fallback

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, fallback: MutableSet<String>?) =
        values[key] as MutableSet<String>? ?: fallback

    override fun getInt(key: String?, fallback: Int) = values[key] as Int? ?: fallback
    override fun getLong(key: String?, fallback: Long) = values[key] as Long? ?: fallback
    override fun getFloat(key: String?, fallback: Float) = values[key] as Float? ?: fallback
    override fun getBoolean(key: String?, fallback: Boolean) = values[key] as Boolean? ?: fallback
    override fun contains(key: String?) = key in values

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit
}
