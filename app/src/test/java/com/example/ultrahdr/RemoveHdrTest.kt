package com.example.ultrahdr

import android.Manifest
import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import com.example.ultrahdr.processing.BatchConverter
import com.example.ultrahdr.processing.ConvertOptions
import com.example.ultrahdr.processing.HdrStrength
import com.example.ultrahdr.processing.Outcome
import com.example.ultrahdr.processing.PLAIN_HDR_NOTE
import com.example.ultrahdr.processing.PhotoItem
import com.example.ultrahdr.processing.PhotoResult
import com.example.ultrahdr.processing.PhotoTarget
import com.example.ultrahdr.processing.UltraHdrContainer
import com.example.ultrahdr.processing.UltraHdrEngine
import com.example.ultrahdr.processing.UndoStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File

/** Whole runs on real files: convert, convert again, take the HDR out, undo. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RemoveHdrTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var context: Application

    private val convert = ConvertOptions(replaceOriginal = true, strength = HdrStrength.BALANCED, redo = true)
    private val remove = convert.copy(removeHdr = true)

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        shadowOf(context).grantPermissions(Manifest.permission.ACCESS_MEDIA_LOCATION)
        UndoStore.clear(context)
    }

    private fun scene(kind: Int = TestScenes.LAMP): ByteArray {
        val out = ByteArrayOutputStream()
        TestScenes.bitmap(kind, 800, 600).compress(Bitmap.CompressFormat.JPEG, 92, out)
        return out.toByteArray()
    }

    private fun photo(bytes: ByteArray): File = tmp.newFile().apply {
        writeBytes(bytes)
        setLastModified(LONG_AGO)
    }

    /** The PC's decoder can't see gain maps in kept pictures, so the labels stand in for it here. */
    private fun run(file: File, options: ConvertOptions): PhotoResult = runBlocking {
        BatchConverter(context, verify = { UltraHdrEngine.hdrChecks(it.readBytes()).isNotEmpty() })
            .convertOne(PhotoItem(Uri.fromFile(file), file.name, checked = true, target = PhotoTarget(file, null)), options)
    }

    @Test
    fun removingHdrGivesBackTheExactFileFromBefore() {
        val original = scene()
        val file = photo(original)

        assertEquals(Outcome.UPDATED, run(file, convert).outcome)
        assertTrue(UltraHdrEngine.hdrChecks(file.readBytes()).isNotEmpty())
        // Undo is gone once the result screen is left. Removing HDR doesn't need it.
        UndoStore.clear(context)

        val result = run(file, remove)
        assertEquals(Outcome.HDR_REMOVED, result.outcome)
        assertTrue(result.changed)
        assertFalse("not counted as converted", result.converted)
        assertArrayEquals("byte for byte", original, file.readBytes())
        assertEquals("stays on its day in Gallery", LONG_AGO, file.lastModified())
    }

    @Test
    fun removingHdrCanBeUndone() {
        val file = photo(scene())
        run(file, convert)
        val hdr = file.readBytes()
        UndoStore.clear(context)
        run(file, remove)

        val report = runBlocking { UndoStore.undo(context) }
        assertEquals(1, report.putBack)
        assertArrayEquals(hdr, file.readBytes())
    }

    @Test
    fun aPhotoWithoutHdrIsLeftAlone() {
        val original = scene()
        val file = photo(original)
        val result = run(file, remove)
        assertEquals(Outcome.LEFT_ALONE, result.outcome)
        assertEquals(BatchConverter.NOT_HDR, result.note)
        assertArrayEquals(original, file.readBytes())
    }

    /** Laid out just like this app's files, but the gain map was written by something else. */
    @Test
    fun hdrFromElsewhereIsLeftAlone() {
        val file = photo(scene())
        run(file, convert)
        val text = String(file.readBytes(), Charsets.ISO_8859_1)
        val at = text.lastIndexOf("Adobe XMP Core 5.1.2")
        file.writeBytes((text.substring(0, at) + "Some Other Camera 1.0" .take(20) + text.substring(at + 20)).toByteArray(Charsets.ISO_8859_1))
        val before = file.readBytes()
        val result = run(file, remove)
        assertEquals(Outcome.LEFT_ALONE, result.outcome)
        assertEquals(BatchConverter.NOT_OURS, result.note)
        assertArrayEquals(before, file.readBytes())
    }

    @Test
    fun convertingAgainChangesNothingAndSaysSo() {
        val file = photo(scene())
        run(file, convert)
        val hdr = file.readBytes()
        UndoStore.clear(context)

        val again = run(file, convert)
        assertEquals(Outcome.ALREADY_HDR, again.outcome)
        assertEquals(PLAIN_HDR_NOTE, again.note)
        assertArrayEquals(hdr, file.readBytes())
        assertFalse("the file was never written, so there is nothing to undo", UndoStore.any(context))
    }

    /** A gain map from an older version still gets replaced by the current one. */
    @Test
    fun anOlderVersionsGainMapIsStillRedone() {
        val original = scene()
        val layout = (UltraHdrContainer.inspect(original) as UltraHdrContainer.Inspection.Ready).layout
        val old = tmp.newFile()
        val plan = UltraHdrEngine.plan(UltraHdrEngine.decodeSmall(original)!!, HdrStrength.SUBTLE)
        assertTrue(UltraHdrEngine.writeLossless(original, layout, plan, old))
        val file = photo(old.readBytes())

        assertEquals(Outcome.UPDATED, run(file, convert).outcome)
        assertArrayEquals(original, UltraHdrContainer.strip(file.readBytes()))
    }

    private companion object {
        const val LONG_AGO = 1_700_000_000_000L
    }
}
