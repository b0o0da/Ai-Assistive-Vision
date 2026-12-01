package avn.app.pipeline

import android.content.Context
import avn.app.core.di.ModulesModule
import avn.app.core.di.RealSeams
import avn.app.core.logging.JsonLinesLogger
import avn.app.perf.PerfLogger
import avn.app.vision.BandThresholds
import avn.app.vision.Detection
import avn.app.vision.DetectionPostprocessor
import avn.app.vision.DetectorConfig
import avn.app.vision.FakeEventBuilder
import avn.app.vision.FakeMotionEstimator
import avn.app.vision.FakeTracker
import avn.app.vision.IouTracker
import avn.app.vision.TrackEventBuilder
import avn.app.vision.YoloDecoder
import avn.contracts.DistanceBand
import avn.contracts.Event
import avn.contracts.EventType
import avn.contracts.Side
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * WS05-10 (AVN-11): the real detector's output, decoded exactly as `YoloV8OnnxDetector` does
 * ([YoloDecoder] with the shipped `detector.json`, then [DetectionPostprocessor]), feeds the real
 * tracker and event builder. The model itself is replaced by a recorded-style output tensor, so the
 * seam is tested on the JVM without the ONNX asset.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DetectorTrackerSeamTest {
    private val frame = 640
    private val config = DetectorConfig.load("/config/detector.json")

    /** One anchor, `[4 + 80, 1]`: a COCO "car" box centred at (cx, cy) with the given size. */
    private fun carTensor(cx: Float, cy: Float, w: Float, h: Float, score: Float = 0.9f): Array<FloatArray> {
        val out = Array(4 + config.labels.size) { FloatArray(1) }
        out[0][0] = cx
        out[1][0] = cy
        out[2][0] = w
        out[3][0] = h
        out[4 + config.labels.indexOf("car")][0] = score
        return out
    }

    /** A car on the right, getting bigger and lower in the frame every 100 ms: it is approaching. */
    private fun approachingCar(): List<List<Detection>> {
        val post = DetectionPostprocessor()
        return (0 until 8).map { i ->
            val w = 80f + i * 30f
            val h = w * 0.8f
            val cx = 500f
            val cy = 300f + i * 20f
            post.apply(YoloDecoder.decode(carTensor(cx, cy, w, h), frame, frame, 1_000L + i * 100L, 1f, 0f, 0f, config))
        }
    }

    @Test
    fun detector_tracker_seam_test() {
        val tracker = IouTracker()
        val events = TrackEventBuilder()
        val emitted = mutableListOf<Event>()
        val ids = mutableSetOf<Int>()

        approachingCar().forEachIndexed { i, detections ->
            // Schema (WS05-02): one detection per frame, display label from classMap, pixel box, timestamp.
            val d = detections.single()
            assertEquals("transportation", d.label)
            assertEquals(1_000L + i * 100L, d.timestampMs)
            assertTrue(d.w > 0 && d.h > 0 && d.x >= 0 && d.y >= 0)

            val tracks = tracker.update(detections, d.timestampMs)
            ids += tracks.map { it.id }
            tracks.forEach { track -> events.build(track, frame.toFloat(), frame.toFloat())?.let(emitted::add) }
        }

        assertEquals("one stable track across the clip", 1, ids.size)
        assertTrue("events: $emitted", emitted.isNotEmpty())
        assertTrue(emitted.all { it.label == "transportation" && it.side == Side.RIGHT })
        assertTrue(
            "the real detector's 'transportation' must be flagged approaching: ${emitted.map { it.type }}",
            emitted.any { it.type == EventType.VEHICLE_APPROACHING }
        )
        assertNotEquals(DistanceBand.FAR, emitted.last().distanceBand)
    }

    @Test
    fun transportationUsesTheCalibratedVehicleBands() {
        val bands = BandThresholds.load()
        assertEquals(bands.forClass("car"), bands.forClass("transportation"))
        assertNotEquals(bands.forClass("bench"), bands.forClass("transportation"))
    }

    @Test
    fun fixtureModeIsStillSelectableByFlag() {
        val context: Context = RuntimeEnvironment.getApplication()
        val log = JsonLinesLogger(context)
        val perf = PerfLogger(log)
        val motion = FakeMotionEstimator()
        val fakeTracker = FakeTracker(log)
        val fakeEvents = FakeEventBuilder(log)

        val fixtures = RealSeams.parse("camera,detector")
        assertTrue(ModulesModule.tracker(fixtures, perf, motion, fakeTracker) === fakeTracker)
        assertTrue(ModulesModule.eventBuilder(fixtures, fakeEvents) === fakeEvents)

        val real = RealSeams.parse("camera,detector,tracker")
        assertTrue(ModulesModule.tracker(real, perf, motion, fakeTracker) is IouTracker)
        assertTrue(ModulesModule.eventBuilder(real, fakeEvents) is TrackEventBuilder)
    }
}
