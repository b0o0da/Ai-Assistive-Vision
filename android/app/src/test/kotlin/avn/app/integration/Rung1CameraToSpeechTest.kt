package avn.app.integration

import android.content.Context
import android.graphics.Bitmap
import avn.app.camera.Frame
import avn.app.camera.FrameDecoder
import avn.app.camera.VideoFileFrameSource
import avn.app.core.AppPriorityEngine
import avn.app.core.logging.JsonLinesLogger
import avn.app.pipeline.DetectionPipeline
import avn.app.vision.Detection
import avn.app.vision.DetectionSequence
import avn.app.vision.DetectionSequences
import avn.app.vision.Detector
import avn.app.vision.FakeDetector
import avn.app.vision.IouTracker
import avn.app.vision.TrackEventBuilder
import avn.app.voice.FakeSpeaker
import avn.contracts.DistanceBand
import avn.contracts.Level
import avn.contracts.Side
import avn.contracts.Source
import avn.engine.Clock
import avn.engine.Decision
import avn.engine.DecisionRecord
import avn.engine.Reason
import java.io.File
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * WS25-02/AVN-201, Rung 1 of the integration ladder and the Gate 1 claim "camera to speech works":
 * VideoFileFrameSource (synthetic frames) -> FakeDetector (car_from_right) -> IouTracker ->
 * TrackEventBuilder -> AppPriorityEngine -> FakeSpeaker, wired through the real DetectionPipeline.
 *
 * car_from_right is used because it crosses the Warning and Critical thresholds (risk.json: vehicle
 * approaching 95 x band x confidence x 1.1). chair_approach and person_close stay below the Warning
 * risk of 45 once confidence is applied, so the engine correctly holds them as Info.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Rung1CameraToSpeechTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val log = JsonLinesLogger(context)
    private val repoRoot = File(System.getProperty("avn.repoRoot"))
    private val carFromRight: DetectionSequence =
        DetectionSequences.parse(File(repoRoot, "tests/fixtures/detections/car_from_right.json").readText())

    /** The engine's time follows the replayed frames, so cooldowns are measured in clip time. */
    private val clock = object : Clock {
        @Volatile var now = 0L

        override fun nowMillis() = now
    }
    private val speaker = FakeSpeaker(log)
    private val engine = AppPriorityEngine(speaker, log, clock)

    /** Synthetic video: one blank upright frame per fixture frame, nothing decoded from disk. */
    private fun syntheticClip(sequence: DetectionSequence): FrameDecoder {
        val bitmap = Bitmap.createBitmap(sequence.frameWidth, sequence.frameHeight, Bitmap.Config.ARGB_8888)
        return FrameDecoder { index -> if (index < sequence.frames.size) bitmap else null }
    }

    /** Replays [sequence] at its own 10 fps through a fresh camera session into the shared engine. */
    private suspend fun replay(sequence: DetectionSequence, startTimestampMs: Long) {
        val fakeDetector = FakeDetector(log).apply { load(sequence) }
        val clockedDetector = object : Detector {
            override suspend fun detect(frame: Frame): List<Detection> {
                clock.now = frame.timestampMs
                return fakeDetector.detect(frame)
            }
        }
        val pipeline = DetectionPipeline(
            frameSource = VideoFileFrameSource(syntheticClip(sequence), fps = 10, startTimestampMs = startTimestampMs),
            detector = clockedDetector,
            tracker = IouTracker(),
            eventBuilder = TrackEventBuilder(),
            engineInput = engine,
            log = log
        )
        // Returns once the clip has ended and the pipeline has handled its last frame.
        coroutineScope { pipeline.start(this) }
    }

    @Test
    fun anApproachingCarIsSpokenWithSideAndBandAndADuplicateInsideCooldownIsSuppressed() = runBlocking {
        replay(carFromRight, startTimestampMs = 0L)

        val spoken = engine.decisions.value.filter { it.decision == Decision.SPOKEN }
        val all = engine.decisions.value.map(::brief)
        // The car is first announced as a Warning at medium range on the right ...
        val warning = spoken.singleOrNull { it.level == Level.WARNING }
        assertNotNull("no spoken Warning: $all", warning)
        assertEquals(Side.RIGHT, warning!!.side)
        assertEquals(DistanceBand.MEDIUM, warning.band)
        assertEquals(Source.CAMERA, warning.source)
        assertEquals("Vehicle approaching on your right", textOf(warning))
        // ... then escalates to the fixture's expected near/right as a Critical.
        val expected = carFromRight.expected.single()
        val critical = spoken.singleOrNull { it.side == expected.side && it.band == expected.band }
        assertNotNull("no spoken ${expected.side}/${expected.band}: $all", critical)
        assertEquals(Level.CRITICAL, critical!!.level)
        assertEquals("Vehicle approaching on your right, close", textOf(critical))

        // Same car again 2 s later, well inside the cooldown: the engine must not say it twice.
        val spokenBefore = speaker.spoken.value.size
        val decisionsBefore = engine.decisions.value.size
        replay(carFromRight, startTimestampMs = 2_000L)

        assertEquals(spokenBefore, speaker.spoken.value.size)
        val secondRun = engine.decisions.value.drop(decisionsBefore)
        assertTrue("second replay reached the engine", secondRun.isNotEmpty())
        assertTrue(
            "every repeat is suppressed as a cooldown or duplicate: ${secondRun.map(::brief)}",
            secondRun.all {
                it.decision == Decision.SUPPRESSED && it.reason in setOf(Reason.COOLDOWN, Reason.DUPLICATE)
            }
        )

        // Everything the speaker said came through an engine decision.
        val engineUtterances = engine.decisions.value.mapNotNull { it.utteranceId }.toSet()
        assertTrue(speaker.spoken.value.all { it.utteranceId in engineUtterances })
    }

    private fun textOf(record: DecisionRecord) = speaker.spoken.value.single {
        it.utteranceId == record.utteranceId
    }.text

    private fun brief(r: DecisionRecord) = "${r.type}/${r.side}/${r.band}/${r.level}/${r.decision}/${r.reason}"

    /** Architecture rule 2, "one speaker": nothing in :app calls SpeechOutput.speak; only :engine does. */
    @Test
    fun nothingOutsideTheEngineCallsSpeak() {
        val offenders = File(repoRoot, "android/app/src/main").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { file ->
                file.readLines().any { Regex("""\.speak\(""").containsMatchIn(it.substringBefore("//")) }
            }
            .map { it.name }
            .toList()
        assertEquals(emptyList<String>(), offenders)
    }
}
