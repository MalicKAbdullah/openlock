package dev.abdullah.openlock

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The intruder photos in [dir], each sealed with AES-GCM: the nonce, then the
 * ciphertext. No photo is ever written to disk in the clear.
 */
class IntruderPhotos(private val dir: File, private val key: () -> SecretKey) {

    /** Seals [jpeg] as [name] and returns its path. */
    fun write(jpeg: ByteArray, name: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        dir.mkdirs()
        val file = File(dir, name + SEALED)
        // A reader must never see a half-written file under the final name.
        val partial = File(dir, file.name + PARTIAL)
        partial.writeBytes(cipher.iv + cipher.doFinal(jpeg))
        check(partial.renameTo(file)) { "Could not move ${file.name} into place" }
        return file.absolutePath
    }

    fun read(path: String): ByteArray {
        val sealed = File(path).readBytes()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, sealed, 0, NONCE_BYTES))
        return cipher.doFinal(sealed, NONCE_BYTES, sealed.size - NONCE_BYTES)
    }

    /**
     * Seals the photos in [paths] that are still in the clear. [save] records
     * where each now is (null if it no longer exists) and says whether that
     * is durable; only then are the files in the clear deleted, including any
     * no record names.
     */
    fun migrate(paths: List<String>, save: (Map<String, String?>) -> Boolean) {
        val moved = paths.filterNot { it.endsWith(SEALED) }.associateWith { path ->
            val plain = File(path)
            if (plain.exists()) write(plain.readBytes(), plain.name) else null
        }
        if (moved.isNotEmpty() && !save(moved)) return
        dir.listFiles().orEmpty()
            .filterNot { it.name.endsWith(SEALED) || it.name.endsWith(SEALED + PARTIAL) }
            .forEach { check(it.delete()) { "Could not delete ${it.name}" } }
    }

    companion object {
        private const val SEALED = ".sealed"
        private const val PARTIAL = ".part"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val NONCE_BYTES = 12
        private const val TAG_BITS = 128
        private const val KEY_ALIAS = "openlock_intruder_photos"
        private const val KEYSTORE = "AndroidKeyStore"

        fun of(context: Context) =
            IntruderPhotos(File(context.filesDir, "intruders"), ::keystoreKey)

        @Synchronized
        private fun keystoreKey(): SecretKey {
            val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
            (store.getKey(KEY_ALIAS, null) as SecretKey?)?.let { return it }
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
            generator.init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            return generator.generateKey()
        }
    }
}
