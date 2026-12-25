package com.example.ultrahdr

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import com.example.ultrahdr.ui.ConversionSession
import com.example.ultrahdr.ui.Phase
import com.example.ultrahdr.ui.UiState
import com.example.ultrahdr.ui.UltraHdrViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Pressing Stop part way through a batch has to end on the result screen, not stay on "Converting". */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StopTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @After
    fun tearDown() {
        ConversionSession.convertJob?.cancel()
        ConversionSession.state.value = UiState()
    }

    private fun waitFor(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (!done()) {
            assertTrue("Timed out: $what, at ${ConversionSession.state.value.phase}", System.currentTimeMillis() < end)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(2)
        }
    }

    @Test
    fun stopEndsOnTheResultScreen() {
        val context: Application = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putBoolean("asked_about_prompts", true).commit()
        val photos = List(12) {
            val file = tmp.newFile("photo_$it.jpg")
            file.outputStream().use { out -> TestScenes.bitmap(TestScenes.LAMP, 800, 600).compress(Bitmap.CompressFormat.JPEG, 90, out) }
            Uri.fromFile(file)
        }
        val viewModel = UltraHdrViewModel(context)
        viewModel.addPhotos(photos)
        waitFor("two photos done") { viewModel.state.value.results.size >= 2 }

        viewModel.stop()
        waitFor("the result screen") { viewModel.state.value.phase is Phase.Finished }

        val state = viewModel.state.value
        assertEquals(Phase.Finished(stopped = true), state.phase)
        assertTrue("stopped before the end", state.results.size < photos.size)
        // And the app is usable again.
        viewModel.done()
        assertEquals(Phase.Idle, viewModel.state.value.phase)
    }
}
