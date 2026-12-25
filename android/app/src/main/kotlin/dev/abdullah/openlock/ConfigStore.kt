package dev.abdullah.openlock

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * The enforcement config the native monitor reads, the intruder log and the
 * new-app lock's records, stored in [EncryptedStores.ENFORCEMENT]. The Flutter
 * app is the source of truth for the config and pushes the enforcement subset
 * here via the MethodChannel.
 *
 * One instance per process ([get]): building EncryptedSharedPreferences
 * (MasterKey lookup + Tink keyset decrypts through the Keystore) is the
 * expensive part, and the monitor service, the notification listener, the
 * lock overlay and the Flutter plugin all run in this process. Because every write to the prefs file goes
 * through this instance, the parsed config can be cached and replaced on
 * [saveConfig].
 *
 * While the store cannot be read ([isReadable] is false) there is nothing to
 * enforce from and nothing is written; [open] tries it again.
 */
class ConfigStore private constructor(private val context: Context) {

    @Volatile
    private var opened: SharedPreferences? = null

    @Volatile
    private var config: JSONObject? = null

    val isReadable: Boolean
        get() = opened != null

    init {
        open()
    }

    @Synchronized
    fun open(): Boolean {
        if (opened == null) {
            EncryptedStores.open(context, EncryptedStores.ENFORCEMENT)?.let {
                config = it.getString(KEY_CONFIG, null)?.let(::JSONObject)
                opened = it
            }
        }
        return isReadable
    }

    private val prefs: SharedPreferences
        get() = checkNotNull(opened) { "The enforcement store cannot be read" }

    fun saveConfig(json: String) {
        open()
        prefs.edit().putString(KEY_CONFIG, json).apply()
        config = JSONObject(json)
    }

    fun hasConfig(): Boolean = config != null

    /** The pushed locks, and new apps the app has not yet folded into them. */
    fun lockedPackages(): Set<String> {
        val set = HashSet(newLocks())
        val array = config?.optJSONArray("lockedPackages") ?: return set
        for (i in 0 until array.length()) set.add(array.optString(i))
        return set
    }

    fun lockNewApps(): Boolean = config?.optBoolean("lockNewApps", false) ?: false

    fun newLocks(): Set<String> =
        opened?.getStringSet(KEY_NEW_LOCKS, null)?.toSet() ?: emptySet()

    @Synchronized
    fun addNewLocks(packages: Set<String>) {
        prefs.edit().putStringSet(KEY_NEW_LOCKS, newLocks() + packages).apply()
    }

    @Synchronized
    fun removeNewLocks(packages: Set<String>) {
        prefs.edit().putStringSet(KEY_NEW_LOCKS, newLocks() - packages).apply()
    }

    /** Package to first-install time at the last look, or null before one. */
    fun knownApps(): Map<String, Long>? {
        val raw = prefs.getString(KEY_KNOWN_APPS, null) ?: return null
        val json = JSONObject(raw)
        return json.keys().asSequence().associateWith { json.getLong(it) }
    }

    fun saveKnownApps(apps: Map<String, Long>) {
        prefs.edit().putString(KEY_KNOWN_APPS, JSONObject(apps).toString()).apply()
    }

    fun forgetKnownApps() {
        prefs.edit().remove(KEY_KNOWN_APPS).apply()
    }

    fun schedules(): JSONArray = config?.optJSONArray("schedules") ?: JSONArray()

    fun relockMode(): String = config?.optString("relockMode", "immediately") ?: "immediately"

    fun relockTimeoutMinutes(): Int = config?.optInt("relockTimeoutMinutes", 1) ?: 1

    fun randomizeKeypad(): Boolean = config?.optBoolean("randomizeKeypad", false) ?: false

    fun intruderCaptureEnabled(): Boolean =
        config?.optBoolean("intruderCaptureEnabled", false) ?: false

    fun intruderThreshold(): Int = config?.optInt("intruderThreshold", 3) ?: 3

    fun fakeCoverEnabled(): Boolean = config?.optBoolean("fakeCoverEnabled", false) ?: false

    fun preventUninstall(): Boolean = config?.optBoolean("preventUninstall", false) ?: false

    /** Global default for hiding locked apps' notification content. */
    fun hideNotifications(): Boolean = config?.optBoolean("hideNotifications", false) ?: false

    /** Per-package explicit overrides of [hideNotifications]; package → on/off. */
    private fun notificationOverrides(): Map<String, Boolean> {
        val obj = config?.optJSONObject("notificationOverrides") ?: return emptyMap()
        val map = HashMap<String, Boolean>(obj.length())
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            map[key] = obj.optBoolean(key)
        }
        return map
    }

    /**
     * Whether the notification listener should redact notifications from [pkg].
     * Only locked apps qualify; the per-app override wins over the global flag.
     * Mirror of the Dart `LockConfig.hidesNotificationsFor`.
     */
    fun shouldHideNotificationsFor(pkg: String): Boolean {
        if (!lockedPackages().contains(pkg)) return false
        return notificationOverrides()[pkg] ?: hideNotifications()
    }

    fun biometricEnabled(): Boolean = config?.optBoolean("biometricEnabled", false) ?: false

    fun pinHash(): String? = config?.optString("pinHash")?.ifBlank { null }

    fun pinSalt(): String? = config?.optString("pinSalt")?.ifBlank { null }

    fun pinIterations(): Int = config?.optInt("pinIterations", 120000) ?: 120000

    // --- Intruder log -------------------------------------------------------

    private fun intruderArray(): JSONArray {
        val raw = prefs.getString(KEY_INTRUDERS, null) ?: return JSONArray()
        return try {
            JSONArray(raw)
        } catch (e: Exception) {
            JSONArray()
        }
    }

    fun addIntruder(packageName: String, timestamp: Long, photoPath: String?) {
        val array = intruderArray()
        val entry = JSONObject().apply {
            put("id", UUID.randomUUID().toString())
            put("package", packageName)
            put("timestamp", timestamp)
            put("photoPath", photoPath ?: JSONObject.NULL)
        }
        array.put(entry)
        prefs.edit().putString(KEY_INTRUDERS, array.toString()).apply()
    }

    fun intruderRecords(): List<Map<String, Any?>> {
        val array = intruderArray()
        val list = ArrayList<Map<String, Any?>>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            list.add(
                mapOf(
                    "id" to obj.optString("id"),
                    "package" to obj.optString("package"),
                    "timestamp" to obj.optLong("timestamp"),
                    "photoPath" to obj.opt("photoPath").let {
                        if (it == JSONObject.NULL) null else it as? String
                    },
                ),
            )
        }
        return list
    }

    fun deleteIntruder(id: String) {
        val array = intruderArray()
        val kept = JSONArray()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            if (obj.optString("id") != id) {
                kept.put(obj)
            } else {
                (obj.opt("photoPath") as? String)?.let { path ->
                    runCatching { java.io.File(path).delete() }
                }
            }
        }
        prefs.edit().putString(KEY_INTRUDERS, kept.toString()).apply()
    }

    fun clearIntruders() {
        val array = intruderArray()
        for (i in 0 until array.length()) {
            (array.optJSONObject(i)?.opt("photoPath") as? String)?.let { path ->
                runCatching { java.io.File(path).delete() }
            }
        }
        prefs.edit().remove(KEY_INTRUDERS).apply()
    }

    companion object {
        @Volatile
        private var instance: ConfigStore? = null

        fun get(context: Context): ConfigStore =
            instance ?: synchronized(this) {
                instance ?: ConfigStore(context.applicationContext).also { instance = it }
            }

        private const val KEY_CONFIG = "config"
        private const val KEY_INTRUDERS = "intruders"
        private const val KEY_NEW_LOCKS = "new_locks"
        private const val KEY_KNOWN_APPS = "known_apps"
    }
}
