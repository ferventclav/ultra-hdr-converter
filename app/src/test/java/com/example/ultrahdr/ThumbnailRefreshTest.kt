package com.example.ultrahdr

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil.Coil
import coil.ImageLoader
import coil.decode.DataSource
import coil.fetch.DrawableResult
import coil.fetch.Fetcher
import com.example.ultrahdr.ui.PhotoThumbnail
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

/** A converted photo keeps its address, so its tile has to be told to read the file again. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ThumbnailRefreshTest {

    @get:Rule
    val compose = createComposeRule()

    @After
    fun tearDown() = Coil.reset()

    @Test
    fun aFinishedTileReadsTheNewFile() {
        val reads = AtomicInteger()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        Coil.setImageLoader(
            ImageLoader.Builder(context).components {
                add(Fetcher.Factory<Uri> { _, options, _ ->
                    Fetcher {
                        reads.incrementAndGet()
                        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
                        DrawableResult(BitmapDrawable(options.context.resources, bitmap), false, DataSource.DISK)
                    }
                })
            }.build()
        )
        var changed by mutableStateOf(false)
        compose.setContent {
            PhotoThumbnail(Uri.parse("content://media/external/images/media/1"), changed, Modifier.size(100.dp))
        }
        waitFor { reads.get() == 1 }

        changed = true
        waitFor { reads.get() == 2 }
        assertEquals(2, reads.get())
    }

    /** Pictures load on other threads and come back through the main one, which only runs when asked. */
    private fun waitFor(done: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!done() && System.currentTimeMillis() < end) {
            compose.waitForIdle()
            Thread.sleep(20)
        }
        repeat(5) {
            compose.waitForIdle()
            Thread.sleep(20)
        }
    }
}
