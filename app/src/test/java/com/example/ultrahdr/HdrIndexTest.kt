package com.example.ultrahdr

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.ultrahdr.processing.HdrIndex
import com.example.ultrahdr.processing.HdrStrength
import com.example.ultrahdr.processing.ImageExifHelper
import com.example.ultrahdr.processing.LocalPhoto
import com.example.ultrahdr.processing.LocalPhotos
import com.example.ultrahdr.processing.UltraHdrContainer
import com.example.ultrahdr.processing.UltraHdrEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream

/** Finding the photos that aren't HDR yet, for the picker's "Not HDR" tab. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HdrIndexTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        HdrIndex.forget()
        File(context.cacheDir, "hdr_index").delete()
    }

    private fun jpeg(kind: Int = TestScenes.LAMP, grain: Boolean = false): ByteArray {
        val out = ByteArrayOutputStream()
        val picture = TestScenes.bitmap(kind, 800, 600).copy(Bitmap.Config.ARGB_8888, true)
        if (grain) {
            // Camera grain makes a file as big as a real photo's, far past the header.
            val noise = java.util.Random(7)
            val pixels = IntArray(800 * 600)
            picture.getPixels(pixels, 0, 800, 0, 0, 800, 600)
            for (i in pixels.indices) pixels[i] = pixels[i] xor (noise.nextInt() and 0x1F1F1F)
            picture.setPixels(pixels, 0, 800, 0, 0, 800, 600)
        }
        picture.compress(Bitmap.CompressFormat.JPEG, 97, out)
        return out.toByteArray()
    }

    private fun hdr(original: ByteArray): ByteArray {
        val out = tmp.newFile()
        val layout = (UltraHdrContainer.inspect(original) as UltraHdrContainer.Inspection.Ready).layout
        assertTrue(UltraHdrEngine.writeLossless(original, layout, UltraHdrEngine.plan(UltraHdrEngine.decodeSmall(original)!!, HdrStrength.BALANCED), out))
        return out.readBytes()
    }

    /** [size] also makes the key change, as converting a photo does. */
    private fun listed(id: Long, bytes: ByteArray?): LocalPhoto {
        val uri = Uri.parse("content://media/external/images/media/$id")
        if (bytes != null) shadowOf(context.contentResolver).registerInputStreamSupplier(uri) { ByteArrayInputStream(bytes) }
        return LocalPhoto(id, uri, "Camera", 1000L - id, 1000L, bytes?.size?.toLong() ?: 0)
    }

    @Test
    fun onlyTheHeaderIsReadAndTheLabelsAreStillFound() {
        val plain = jpeg(grain = true)
        val converted = hdr(plain)
        assertTrue("big enough to show the difference", plain.size > 200_000)
        val head = ByteArray(256 * 1024)
        for (bytes in listOf(plain, converted)) {
            val read = LocalPhotos.readHeader(ByteArrayInputStream(bytes), head)
            assertTrue("read $read of ${bytes.size}", read <= 64 * 1024)
            assertEquals(ImageExifHelper.looksLikeUltraHdr(bytes), ImageExifHelper.looksLikeUltraHdr(head, read))
        }
    }

    /** Files arrive a few bytes at a time from some providers. */
    @Test
    fun aSlowStreamReadsTheSameHeader() {
        val converted = hdr(jpeg())
        val slow = object : InputStream() {
            private val all = ByteArrayInputStream(converted)
            override fun read(): Int = all.read()
            override fun read(b: ByteArray, off: Int, len: Int): Int = all.read(b, off, minOf(len, 7))
        }
        val head = ByteArray(256 * 1024)
        assertTrue(ImageExifHelper.looksLikeUltraHdr(head, LocalPhotos.readHeader(slow, head)))
    }

    @Test
    fun aFileThatIsNotAJpegIsReadWithoutTrouble() {
        val head = ByteArray(1024)
        assertEquals(0, LocalPhotos.readHeader(ByteArrayInputStream(ByteArray(0)), head))
        assertEquals(1024, LocalPhotos.readHeader(ByteArrayInputStream(ByteArray(5000)), head))
        assertEquals(1024, LocalPhotos.readHeader(ByteArrayInputStream(ByteArray(5000) { -1 }), head))
    }

    @Test
    fun answersAreRememberedBetweenLaunches() {
        val plain = listed(1, jpeg())
        val done = listed(2, hdr(jpeg()))
        assertNull(HdrIndex.known(plain))
        assertEquals(false, HdrIndex.check(context, plain))
        assertEquals(true, HdrIndex.check(context, done))
        HdrIndex.save(context, listOf(plain, done))

        HdrIndex.forget()
        assertNull(HdrIndex.known(plain))
        HdrIndex.load(context)
        assertEquals(false, HdrIndex.known(plain))
        assertEquals(true, HdrIndex.known(done))
    }

    @Test
    fun aConvertedPhotoIsReadAgain() {
        val original = jpeg()
        assertEquals(false, HdrIndex.check(context, listed(1, original)))
        // Same photo and last-change time, but the gain map made the file bigger.
        val after = listed(1, hdr(original))
        assertNull(HdrIndex.known(after))
        assertEquals(true, HdrIndex.check(context, after))
    }

    @Test
    fun photosThatAreGoneAreDroppedFromTheFile() {
        val kept = listed(1, jpeg())
        val deleted = listed(2, jpeg(TestScenes.SUNSET))
        HdrIndex.check(context, kept)
        HdrIndex.check(context, deleted)
        HdrIndex.save(context, listOf(kept))
        assertEquals(1, File(context.cacheDir, "hdr_index").readLines().size)
    }

    /** Not remembered, so a photo that couldn't be opened once isn't listed as "Not HDR" for good. */
    @Test
    fun aPhotoThatCannotBeOpenedStaysUnknown() {
        val gone = LocalPhoto(9, Uri.fromFile(File(tmp.root, "missing.jpg")), "Camera", 0, 0, 1)
        assertNull(HdrIndex.check(context, gone))
        assertNull(HdrIndex.known(gone))
    }

    @Test
    fun aDamagedIndexIsIgnored() {
        File(context.cacheDir, "hdr_index").writeText("\n1\nnonsense\n1:1000:5 0\n")
        HdrIndex.load(context)
        assertFalse(HdrIndex.known(LocalPhoto(1, Uri.EMPTY, "", 0, 1000, 5))!!)
    }
}
