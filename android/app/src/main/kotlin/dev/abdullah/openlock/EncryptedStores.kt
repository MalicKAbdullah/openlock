package dev.abdullah.openlock

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.security.KeyStore

/**
 * The two encrypted preference files: the enforcement config, and the one
 * flutter_secure_storage keeps the app's PIN verifier and keys in. Both are
 * sealed by the same Keystore master key.
 *
 * A file that cannot be opened is unreadable, never empty: nothing is read
 * from or written to anything in its place.
 */
object EncryptedStores {
    const val ENFORCEMENT = "openlock_enforcement"
    const val APP_SECRETS = "FlutterSecureStorage"

    private val ALL = listOf(ENFORCEMENT, APP_SECRETS)
    private const val TAG = "OpenLockStores"

    /** The store [name], or null if it cannot be opened and decrypted. */
    fun open(context: Context, name: String): SharedPreferences? = try {
        EncryptedSharedPreferences.create(
            context,
            name,
            MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        ).also { it.all }
    } catch (e: Exception) {
        Log.e(TAG, "$name cannot be read", e)
        null
    }

    /**
     * Deletes the stores that cannot be opened, on the user's explicit choice.
     * With none left to keep, the master key goes too: it may be what broke.
     */
    fun resetUnreadable(context: Context) {
        val broken = ALL.filter { open(context, it) == null }
        broken.forEach { context.deleteSharedPreferences(it) }
        if (broken.size == ALL.size) {
            KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                .deleteEntry(MasterKey.DEFAULT_MASTER_KEY_ALIAS)
        }
    }
}
