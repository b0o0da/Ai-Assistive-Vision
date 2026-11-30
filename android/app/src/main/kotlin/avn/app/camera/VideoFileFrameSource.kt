package avn.app.camera

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import androidx.lifecycle.LifecycleOwner
import java.io.Closeable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onCompletion

/** Returns frame [index] of a clip, or null past the last frame. JVM tests feed synthetic bitmaps. */
fun interface FrameDecoder : Closeable {
    fun decode(index: Int): Bitmap?

    override fun close() = Unit
}

/** Real decoder over a local video file. Frames stay in memory only. Returns null once closed. */
class MediaFrameDecoder(path: String) : FrameDecoder {
    private val retriever = MediaMetadataRetriever().apply { setDataSource(path) }
    private val count = retriever
        .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toIntOrNull() ?: 0

    @Volatile private var closed = false

    @Synchronized
    override fun decode(index: Int): Bitmap? = if (!closed && index < count) retriever.getFrameAtIndex(index) else null

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        retriever.release()
    }
}

/**
 * WS04-01/AVN-14: replays a recorded clip as if it were the camera, at [fps], with timestamps
 * `startTimestampMs + index * 1000 / fps`. Same [FrameSource] contract as [CameraXFrameSource]:
 * drop-oldest, so a slow consumer only ever sees the newest frame and never slows the replay.
 */
class VideoFileFrameSource(
    private val decoder: FrameDecoder,
    private val fps: Int = 15,
    private val startTimestampMs: Long = 0L
) : FrameSource {
    init {
        require(fps > 0) { "fps must be positive" }
    }

    @Volatile private var latest: Frame? = null

    override fun bind(lifecycleOwner: LifecycleOwner) = Unit

    override fun frames(): Flow<Frame> = flow {
        var index = 0
        while (true) {
            val bitmap = decoder.decode(index) ?: break
            val frame = Frame(bitmap, rotationDegrees = 0, timestampMs = startTimestampMs + index * 1000L / fps)
            latest = frame
            emit(frame)
            index++
            delay(1000L / fps)
        }
    }.onCompletion { decoder.close() }.flowOn(Dispatchers.Default).conflate()

    /**
     * The frame most recently replayed, or the clip's first frame before replay starts. Still works
     * after the replay has ended and closed the decoder, because the last frame is kept in memory.
     */
    override suspend fun captureStill(): Frame? =
        latest ?: decoder.decode(0)?.let { Frame(it, rotationDegrees = 0, timestampMs = startTimestampMs) }
}
