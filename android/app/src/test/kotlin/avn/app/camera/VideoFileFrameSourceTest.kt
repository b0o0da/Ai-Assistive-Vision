package avn.app.camera

import android.graphics.Bitmap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** WS04-01/AVN-14: replay at a set FPS with timestamps; a slow consumer drops frames. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VideoFileFrameSourceTest {
    private class SyntheticDecoder(private val count: Int) : FrameDecoder {
        val reachedEnd = CompletableDeferred<Unit>()
        var closeCalls = 0

        override fun close() {
            closeCalls++
        }

        override fun decode(index: Int): Bitmap? {
            if (index >= count) {
                reachedEnd.complete(Unit)
                return null
            }
            return Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        }
    }

    @Test
    fun replaysEveryFrameWithFpsTimestamps() = runBlocking {
        val source = VideoFileFrameSource(SyntheticDecoder(5), fps = 100, startTimestampMs = 1_000L)

        val timestamps = source.frames().toList().map { it.timestampMs }

        assertEquals(listOf(1_000L, 1_010L, 1_020L, 1_030L, 1_040L), timestamps)
    }

    @Test
    fun aSlowConsumerDropsFramesInsteadOfBackPressuringTheReplay() = runBlocking {
        val decoder = SyntheticDecoder(20)
        val source = VideoFileFrameSource(decoder, fps = 200)
        val received = mutableListOf<Long>()

        source.frames().collect { frame ->
            received += frame.timestampMs
            // Stall on the first frame until the replay has decoded the whole clip. With
            // back-pressure the replay would block here and this would never complete.
            if (received.size == 1) decoder.reachedEnd.await()
        }

        // Only the first frame and the newest one survive; the 18 in between were dropped.
        assertEquals(listOf(0L, 19 * 1000L / 200), received)
    }

    @Test
    fun theDecoderIsClosedWhenTheReplayEndsAndCaptureStillKeepsWorking() = runBlocking {
        val decoder = SyntheticDecoder(3)
        val source = VideoFileFrameSource(decoder, fps = 100)

        source.frames().toList()

        assertEquals(1, decoder.closeCalls)
        assertEquals(20L, source.captureStill()?.timestampMs)
    }

    @Test
    fun captureStillReturnsAFrameBeforeReplayStarts() = runBlocking {
        assertNotNull(VideoFileFrameSource(SyntheticDecoder(3)).captureStill())
    }
}
