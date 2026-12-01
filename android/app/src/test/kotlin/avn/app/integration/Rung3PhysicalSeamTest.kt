package avn.app.integration

import android.content.Context
import android.graphics.Bitmap
import avn.app.camera.Frame
import avn.app.camera.FrameDecoder
import avn.app.camera.VideoFileFrameSource
import avn.app.core.AppPriorityEngine
import avn.app.core.logging.JsonLinesLogger
import avn.app.perf.PerfLogger
import avn.app.pipeline.DetectionPipeline
import avn.app.vision.Detection
import avn.app.vision.DetectionSequence
import avn.app.vision.DetectionSequences
import avn.app.vision.Detector
import avn.app.vision.EventBuilder
import avn.app.vision.FakeDetector
import avn.app.vision.FakeEventBuilder
import avn.app.vision.FakeTracker
import avn.app.vision.IouTracker
import avn.app.vision.Track
import avn.app.vision.TrackEventBuilder
import avn.app.vision.Tracker
import avn.app.voice.FakeSpeaker
import avn.contracts.DistanceBand
import avn.contracts.Event
import avn.contracts.EventType
import avn.contracts.Level
import avn.contracts.Side
import avn.contracts.Source
import avn.contracts.SpeechCandidate
import avn.engine.Clock
import avn.engine.Decision
import avn.engine.DecisionRecord
import avn.engine.EngineConfig
import avn.engine.EngineInput
import avn.engine.Reason
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * WS25-04/AVN-203, Rung 3 of the integration ladder: the physical seams one at a time, on the
 * detection fixtures, on the JVM (Robolectric, injected clock, no phone). Rung 1 proved the whole
 * chain on one fixture; this test isolates each seam so a failure has one suspect:
 *
 * - S2 detector -> tracker: fixture detections into the real [IouTracker].
 * - S3 tracker -> engine: real tracker + [TrackEventBuilder] into [AppPriorityEngine].
 * - S4 engine -> speech: [AppPriorityEngine] into [FakeSpeaker].
 * - Then the same timeline end to end through [DetectionPipeline], swapping one real part at a
 *   time against its fake. FakeDetector stays: the real ONNX detector needs model files.
 *
 * Time per seam goes to [PerfLogger] and is printed as a table (no pass/fail on timing).
 * The assertions describe what the code does **today**; known gaps are named where they are pinned.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Rung3PhysicalSeamTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val log = JsonLinesLogger(context)
    private val perf = PerfLogger(log)
    private val repoRoot = File(System.getProperty("avn.repoRoot"))
    private val warningRisk = EngineConfig.load().warningRisk

    private val clock = object : Clock {
        @Volatile var now = 0L

        override fun nowMillis() = now
    }
    private val speaker = FakeSpeaker(log)
    private val engine = AppPriorityEngine(speaker, log, clock)

    private fun fixture(name: String): DetectionSequence =
        DetectionSequences.parse(File(repoRoot, "tests/fixtures/detections/$name.json").readText())

    // ---- timing --------------------------------------------------------------------------------

    /** Times [block] for [seam] into [PerfLogger] and the summary table. */
    private inline fun <T> timed(seam: String, block: () -> T): T {
        val start = System.nanoTime()
        val result = block()
        val nanos = System.nanoTime() - start
        perf.record("rung3", seam, nanos / 1_000_000)
        synchronized(timings) { timings[seam] = (timings[seam] ?: 0L) + nanos }
        return result
    }

    private fun countFrame(seam: String, n: Int = 1) = synchronized(frames) { frames[seam] = (frames[seam] ?: 0) + n }

    // ---- S2: detector -> tracker --------------------------------------------------------------

    /** Every frame of [sequence] through a fresh real tracker; the tracks seen per frame. */
    private fun trackFrames(sequence: DetectionSequence): List<List<Track>> {
        val tracker = IouTracker()
        countFrame("detector->tracker", sequence.frames.size)
        return sequence.frames.map { f -> timed("detector->tracker") { tracker.update(f.detections, f.timestampMs) } }
    }

    @Test
    fun s2_singleObjectFixturesKeepOneStableTrackId() {
        for (name in listOf("chair_approach", "person_close", "car_from_right")) {
            val perFrame = trackFrames(fixture(name))
            assertTrue("$name: one track on every frame", perFrame.all { it.size == 1 })
            val ids = perFrame.map { it.single().id }.toSet()
            assertEquals("$name: no id swap or re-birth across the clip", 1, ids.size)
        }
    }

    @Test
    fun s2_crowdedKeepsSixIdsAndNoIdJumpsToAnotherPerson() {
        val perFrame = trackFrames(fixture("crowded"))
        val ids = perFrame.first().map { it.id }.toSet()
        assertEquals(6, ids.size)
        perFrame.forEach { tracks -> assertEquals(ids, tracks.map { it.id }.toSet()) }
        // An id swap would make a box jump between people, who are much further apart than their drift.
        perFrame.zipWithNext().forEach { (before, after) ->
            val previous = before.associateBy { it.id }
            after.forEach { t ->
                val p = previous.getValue(t.id).lastBox
                val b = t.lastBox
                assertTrue("id ${t.id} jumped", abs(b.x - p.x) < p.w / 2 && abs(b.y - p.y) < p.h / 2)
            }
        }
    }

    @Test
    fun s2_emptyGivesNoTracks() {
        assertTrue(trackFrames(fixture("empty")).all { it.isEmpty() })
    }

    /**
     * Known gap (found by this rung): every `night` detection is 0.30-0.40, below the tracker's
     * `highConfidence` 0.45 (`config/tracker.json`), and by ByteTrack design only high-confidence
     * boxes can start a track. So a dim person is never tracked and never reaches the engine,
     * although the fixture expects person/medium/right. Pinned here so a tuning change shows up.
     */
    @Test
    fun s2_nightPersonIsNeverTrackedBecauseNoBoxReachesHighConfidence_knownGap() {
        assertTrue(trackFrames(fixture("night")).all { it.isEmpty() })
    }

    // ---- S3: tracker -> engine ----------------------------------------------------------------

    /** Real tracker + event builder into the shared engine, clock following the clip; returns new decisions. */
    private fun replayIntoEngine(sequence: DetectionSequence, offsetMs: Long = 0L): List<DecisionRecord> {
        val before = engine.decisions.value.size
        val tracker = IouTracker()
        val builder = TrackEventBuilder()
        for (f in sequence.frames) {
            val ts = f.timestampMs + offsetMs
            clock.now = ts
            val tracks = tracker.update(f.detections.map { it.copy(timestampMs = ts) }, ts)
            val events = tracks.mapNotNull {
                builder.build(it, sequence.frameWidth.toFloat(), sequence.frameHeight.toFloat())
            }
            countFrame("tracker->engine")
            timed("tracker->engine") { events.forEach(engine::submit) }
        }
        return engine.decisions.value.drop(before)
    }

    @Test
    fun s3_carFromRightIsSpokenAsWarningThenCriticalAndARepeatIsSuppressed() {
        val first = replayIntoEngine(fixture("car_from_right"))
        val spoken = first.filter { it.decision == Decision.SPOKEN }
        assertEquals(listOf(Level.WARNING, Level.CRITICAL), spoken.map { it.level })
        assertTrue(spoken.all { it.side == Side.RIGHT && it.type == EventType.VEHICLE_APPROACHING })
        assertEquals(listOf(DistanceBand.MEDIUM, DistanceBand.NEAR), spoken.map { it.band })

        val repeat = replayIntoEngine(fixture("car_from_right"), offsetMs = 2_000L)
        assertTrue(repeat.isNotEmpty())
        assertTrue(
            repeat.map(::brief).toString(),
            repeat.all { it.decision == Decision.SUPPRESSED && it.reason in setOf(Reason.COOLDOWN, Reason.DUPLICATE) }
        )
        assertEquals(2, speaker.spoken.value.size)
    }

    /**
     * Known gap for WS16-15 (Marwan): risk is multiplied by detection confidence, so a close person
     * (~41-42) and an approaching chair (~38) stay below the Warning threshold (45) and are held as
     * Info. Asserted as the engine behaves today; do not tune thresholds here.
     */
    @Test
    fun s3_closePersonAndChairStayBelowWarningAndAreHeldAsInfo_knownGapWs1615() {
        for (name in listOf("person_close", "chair_approach")) {
            val decisions = replayIntoEngine(fixture(name))
            assertTrue("$name reached the engine", decisions.isNotEmpty())
            assertTrue(
                "$name: ${decisions.map(::brief)}",
                decisions.all { it.level == Level.INFO && it.decision == Decision.HELD && it.risk!! < warningRisk }
            )
        }
        val nearPerson = engine.decisions.value.single { it.label == "person" && it.band == DistanceBand.NEAR }
        assertTrue("near person risk ${nearPerson.risk}", nearPerson.risk!! in 35 until warningRisk)
        assertTrue(speaker.spoken.value.isEmpty())
    }

    @Test
    fun s3_whileWalkingBelowWarningHazardsAreSuppressedWithReason() {
        engine.updateContext(
            listening = false,
            speaking = false,
            moving = true,
            navigationActive = false,
            offline = false,
            sosActive = false
        )
        val decisions =
            replayIntoEngine(fixture("crowded")) + replayIntoEngine(fixture("person_close"), offsetMs = 5_000L)
        assertTrue(decisions.isNotEmpty())
        assertTrue(
            decisions.map(::brief).toString(),
            decisions.all { it.decision == Decision.SUPPRESSED && it.reason == Reason.BELOW_THRESHOLD }
        )
        assertTrue(speaker.spoken.value.isEmpty())
    }

    @Test
    fun s3_emptyAndNightReachNothing() {
        assertTrue(replayIntoEngine(fixture("empty")).isEmpty())
        assertTrue(replayIntoEngine(fixture("night")).isEmpty())
        assertTrue(speaker.spoken.value.isEmpty())
    }

    // ---- S4: engine -> speech -----------------------------------------------------------------

    private fun vehicle(id: String, side: Side) = Event(
        id = id,
        timestamp = clock.now,
        source = Source.CAMERA,
        type = EventType.VEHICLE_APPROACHING,
        label = "vehicle",
        side = side,
        distanceBand = DistanceBand.NEAR,
        confidence = 0.9,
        risk = 0
    )

    @Test
    fun s4_oneUtteranceAtATimeCriticalInterruptsInfoAndOnlyEngineDecisionsAreSpoken() {
        speaker.autoFinish = false
        clock.now = 1_000L
        timed("engine->speech") {
            engine.submit(SpeechCandidate("Answer one.", Source.SYSTEM, EventType.SYSTEM_NOTICE, userRequested = true))
        }
        val info = speaker.currentUtteranceId
        assertNotNull("the Info answer is speaking", info)

        clock.now = 1_100L
        timed("engine->speech") {
            engine.submit(SpeechCandidate("Answer two.", Source.SYSTEM, EventType.SYSTEM_NOTICE, userRequested = true))
        }
        assertEquals("a second Info waits, it does not talk over the first", info, speaker.currentUtteranceId)

        clock.now = 1_200L
        timed("engine->speech") { engine.submit(vehicle("evt_car", Side.LEFT)) }
        countFrame("engine->speech", 3)
        val critical = speaker.requests.last().request
        assertEquals(Level.CRITICAL, critical.level)
        assertEquals(critical.utteranceId, speaker.currentUtteranceId)
        assertTrue(
            "Info was cut by the Critical: ${speaker.interruptions}",
            speaker.interruptions.any {
                it.utteranceId ==
                    info
            }
        )

        // Drain: finish whatever is speaking until the engine has nothing left.
        repeat(5) {
            val current = speaker.currentUtteranceId ?: return@repeat
            speaker.finishCurrent()
            engine.onUtteranceFinished(current)
        }
        assertEquals("never two utterances at once", 0, speaker.overlaps)
        val decided = engine.decisions.value.mapNotNull { it.utteranceId }.toSet()
        assertTrue(speaker.requests.all { it.request.utteranceId in decided })
    }

    // ---- End to end through DetectionPipeline, one real part at a time -----------------------

    private fun syntheticClip(sequence: DetectionSequence): FrameDecoder {
        val bitmap = Bitmap.createBitmap(sequence.frameWidth, sequence.frameHeight, Bitmap.Config.ARGB_8888)
        return FrameDecoder { index -> if (index < sequence.frames.size) bitmap else null }
    }

    private suspend fun runPipeline(
        sequence: DetectionSequence,
        tracker: Tracker,
        builder: EventBuilder
    ): List<DecisionRecord> {
        val before = engine.decisions.value.size
        val fakeDetector = FakeDetector(log).apply { load(sequence) }
        val detector = object : Detector {
            override suspend fun detect(frame: Frame): List<Detection> {
                clock.now = frame.timestampMs
                countFrame("pipeline:detector")
                val start = System.nanoTime()
                return fakeDetector.detect(frame).also { addTime("pipeline:detector", start) }
            }
        }
        val timedTracker = object : Tracker {
            override fun update(detections: List<Detection>, timestampMs: Long) = timed("pipeline:tracker") {
                tracker.update(detections, timestampMs)
            }.also { countFrame("pipeline:tracker") }
        }
        val timedBuilder = object : EventBuilder {
            override fun build(track: Track, frameWidthPx: Float, frameHeightPx: Float) =
                timed("pipeline:event_builder") { builder.build(track, frameWidthPx, frameHeightPx) }
        }
        val timedEngine = object : EngineInput by engine {
            override fun submit(event: Event) = timed("pipeline:engine+speech") { engine.submit(event) }
        }
        DetectionPipeline(
            frameSource = VideoFileFrameSource(syntheticClip(sequence), fps = 10, startTimestampMs = 0L),
            detector = detector,
            tracker = timedTracker,
            eventBuilder = timedBuilder,
            engineInput = timedEngine,
            log = log
        ).let { pipeline -> coroutineScope { pipeline.start(this) } }
        return engine.decisions.value.drop(before)
    }

    private fun addTime(seam: String, startNanos: Long) {
        val nanos = System.nanoTime() - startNanos
        perf.record("rung3", seam, nanos / 1_000_000)
        synchronized(timings) { timings[seam] = (timings[seam] ?: 0L) + nanos }
    }

    @Test
    fun pipeline_swapsOneRealPartAtATime() = runBlocking {
        val car = fixture("car_from_right")

        // FakeDetector + FakeTracker + FakeEventBuilder: the fakes are inert, nothing reaches the engine.
        assertTrue(runPipeline(car, FakeTracker(log), FakeEventBuilder(log)).isEmpty())

        // Real IouTracker, fake event builder: tracks exist but no event is built.
        val tracks = mutableListOf<Int>()
        val counting = object : Tracker {
            val real = IouTracker()
            override fun update(detections: List<Detection>, timestampMs: Long) =
                real.update(detections, timestampMs).also { tracks += it.map(Track::id) }
        }
        assertTrue(runPipeline(car, counting, FakeEventBuilder(log)).isEmpty())
        assertEquals(setOf(1), tracks.toSet())

        // Real tracker + real TrackEventBuilder: the Rung 1 result, Warning then Critical on the right.
        val decisions = runPipeline(car, IouTracker(perf = perf), TrackEventBuilder())
        val spoken = decisions.filter { it.decision == Decision.SPOKEN }
        assertEquals(listOf(Level.WARNING, Level.CRITICAL), spoken.map { it.level })
        assertTrue(spoken.all { it.side == Side.RIGHT })
        assertEquals(
            listOf("Vehicle approaching on your right", "Vehicle approaching on your right, close"),
            speaker.spoken.value.map {
                it.text
            }
        )
    }

    private fun brief(r: DecisionRecord) =
        "${r.label}/${r.side}/${r.band}/r${r.risk}/${r.level}/${r.decision}/${r.reason}"

    companion object {
        private val timings = linkedMapOf<String, Long>()
        private val frames = linkedMapOf<String, Int>()

        /** Prints ms per frame per seam once all tests in this class ran. Informational only. */
        @JvmStatic
        @AfterClass
        fun printTimingTable() {
            val table = buildString {
                appendLine("Rung 3 time per seam (JVM, Robolectric; informational, no pass/fail)")
                appendLine("| Seam | Frames | Total ms | ms / frame |")
                appendLine("| --- | --- | --- | --- |")
                for ((seam, nanos) in timings) {
                    // Builder and engine run per event; pipeline seams are reported per camera frame.
                    val n = frames[seam] ?: if (seam.startsWith("pipeline:")) frames["pipeline:detector"] ?: 0 else 0
                    val total = nanos / 1e6
                    val per = if (n > 0) total / n else 0.0
                    appendLine("| $seam | $n | ${"%.2f".format(total)} | ${"%.3f".format(per)} |")
                }
            }
            println(table)
            File(System.getProperty("java.io.tmpdir"), "rung3-timings.md").writeText(table)
        }
    }
}
