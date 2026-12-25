package dev.abdullah.openlock

import java.io.File
import javax.crypto.KeyGenerator
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class IntruderPhotosTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val photos by lazy { IntruderPhotos(folder.root) { key } }
    private val jpeg = ByteArray(4_000) { (it % 251).toByte() }

    private fun plaintext(name: String) = File(folder.root, name).apply { writeBytes(jpeg) }

    private fun onDisk() = folder.root.listFiles()!!.toList()

    private fun holdsPlaintext(file: File) =
        String(file.readBytes(), Charsets.ISO_8859_1)
            .contains(String(jpeg.copyOfRange(0, 64), Charsets.ISO_8859_1))

    @Test
    fun aPhotoIsStoredSealedAndReadBackWhole() {
        val path = photos.write(jpeg, "intruder_1")
        assertFalse(holdsPlaintext(File(path)))
        assertEquals(listOf(File(path)), onDisk())
        assertArrayEquals(jpeg, photos.read(path))
    }

    @Test
    fun migratingSealsEveryReferencedPhotoAndLeavesNoPlaintext() {
        val old = plaintext("intruder_1.jpg").absolutePath
        plaintext("intruder_orphan.jpg")
        var moved = emptyMap<String, String?>()

        photos.migrate(listOf(old)) { moved = it; true }

        assertArrayEquals(jpeg, photos.read(moved.getValue(old)!!))
        assertEquals(1, onDisk().size)
        assertFalse(holdsPlaintext(onDisk().single()))
    }

    @Test
    fun theOriginalStaysUntilTheNewPathIsSaved() {
        val old = plaintext("intruder_1.jpg")
        photos.migrate(listOf(old.absolutePath)) { false }
        assertTrue(old.exists())
        var moved = emptyMap<String, String?>()
        photos.migrate(listOf(old.absolutePath)) { moved = it; true }
        assertFalse(old.exists())
        assertArrayEquals(jpeg, photos.read(moved.getValue(old.absolutePath)!!))
    }

    @Test
    fun aPhotoThatIsAlreadyGoneIsForgotten() {
        val gone = File(folder.root, "intruder_1.jpg").absolutePath
        var moved = emptyMap<String, String?>()
        photos.migrate(listOf(gone)) { moved = it; true }
        assertTrue(moved.containsKey(gone))
        assertNull(moved[gone])
    }

    @Test
    fun sealedPhotosAreLeftAlone() {
        val path = photos.write(jpeg, "intruder_1")
        val before = File(path).readBytes()
        var saves = 0
        photos.migrate(listOf(path)) { saves++; true }
        assertEquals(0, saves)
        assertArrayEquals(before, File(path).readBytes())
    }
}
