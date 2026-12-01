package avn.app.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import avn.app.core.AppPriorityEngine
import avn.app.core.logging.JsonLinesLogger
import avn.app.voice.FakeSpeaker
import avn.contracts.DistanceBand
import avn.contracts.Event
import avn.contracts.EventType
import avn.contracts.Level
import avn.contracts.Side
import avn.contracts.Source
import avn.engine.Clock
import avn.engine.Decision
import avn.engine.DecisionRecord
import avn.engine.EngineContext
import avn.engine.Reason
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** WS03-05: the alert log store keeps spoken and suppressed decisions with their reason, labels only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AlertLogStoreTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val db = Room.inMemoryDatabaseBuilder(context, AvnDatabase::class.java).allowMainThreadQueries().build()
    private val dao = db.alertLog()

    @After
    fun close() = db.close()

    private fun row(ts: Long, decision: String = "spoken", reason: String? = null) =
        AlertLogEntity(0, ts, "evt_$ts", "camera", "obstacle_ahead", "chair", "warning", decision, reason)

    private fun record(at: Long, decision: Decision, reason: Reason? = null) = DecisionRecord(
        atMs = at,
        id = "evt_$at",
        source = Source.CAMERA,
        type = EventType.OBSTACLE_AHEAD,
        label = "chair",
        side = Side.LEFT,
        band = DistanceBand.NEAR,
        confidence = 0.8,
        risk = 38,
        level = Level.INFO,
        threshold = "-",
        context = EngineContext(),
        decision = decision,
        reason = reason,
        utteranceId = null
    )

    @Test
    fun insertAndQueryByTimeNewestFirst() = runBlocking {
        listOf(100L, 200L, 300L, 400L).forEach { dao.insert(row(it)) }

        assertEquals(listOf(300L, 200L), dao.between(150, 300).map { it.timestamp })
        assertEquals(4, dao.count())
    }

    @Test
    fun queryByDecision() = runBlocking {
        dao.insert(row(1, "spoken"))
        dao.insert(row(2, "suppressed", "cooldown"))
        dao.insert(row(3, "suppressed", "duplicate"))

        assertEquals(listOf(3L, 2L), dao.byDecision("suppressed").map { it.timestamp })
        assertEquals(listOf(1L), dao.byDecision("spoken").map { it.timestamp })
    }

    @Test
    fun suppressedRecordIsStoredWithItsReasonSideBandAndRisk() = runBlocking {
        RoomAlertLogger(dao, AlertLogConfig.DEFAULT).record(record(5, Decision.SUPPRESSED, Reason.COOLDOWN))

        val stored = dao.byDecision("suppressed").single()
        assertEquals("cooldown", stored.reason)
        assertEquals("left", stored.side)
        assertEquals("near", stored.band)
        assertEquals(38, stored.risk)
        assertEquals("info", stored.level)
    }

    @Test
    fun pruningKeepsExactlyTheNewest2000() = runBlocking {
        (1L..2_050L).forEach { dao.insert(row(it)) }

        dao.pruneTo(2_000)

        assertEquals(2_000, dao.count())
        assertEquals(51L, dao.between(0, Long.MAX_VALUE).last().timestamp)
        assertEquals(2_050L, dao.between(0, Long.MAX_VALUE).first().timestamp)
    }

    @Test
    fun roomLoggerPrunesToTheConfiguredCap() = runBlocking {
        assertEquals(2_000, AlertLogConfig.load().maxRows)
        val logger = RoomAlertLogger(dao, AlertLogConfig(maxRows = 3))
        (1L..5L).forEach { logger.record(record(it, Decision.SPOKEN)) }

        assertEquals(listOf(5L, 4L, 3L), dao.between(0, 10).map { it.timestamp })
    }

    @Test
    fun entityHasNoColumnThatCanHoldContent() {
        val forbidden = setOf("text", "message", "image", "audio", "frame", "transcript", "body", "embedding")
        val columns = AlertLogEntity::class.java.declaredFields.map { it.name.lowercase() }
        assertTrue(columns.toString(), columns.none { c -> forbidden.any { c.contains(it) } })
    }

    @Test
    fun migrationFrom1To2KeepsOldRows() = runBlocking {
        val name = "alert-log-migration.db"
        context.deleteDatabase(name)
        // The v1 schema exactly as Room 2.8 generated it for AvnDatabase version 1.
        val file = context.getDatabasePath(name).apply { parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { v1 ->
            v1.execSQL("CREATE TABLE `settings` (`name` TEXT NOT NULL, `value` TEXT NOT NULL, PRIMARY KEY(`name`))")
            v1.execSQL(
                "CREATE TABLE `alert_log` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`timestamp` INTEGER NOT NULL, " +
                    "`eventId` TEXT NOT NULL, `source` TEXT NOT NULL, `type` TEXT NOT NULL, `label` TEXT NOT NULL, " +
                    "`level` TEXT NOT NULL, `decision` TEXT NOT NULL, `reason` TEXT)"
            )
            v1.execSQL(
                "CREATE TABLE `known_people_cache` (`personId` TEXT NOT NULL, `displayName` TEXT NOT NULL, " +
                    "`embedding` BLOB NOT NULL, `modelVersion` TEXT NOT NULL, `consentAt` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`personId`))"
            )
            v1.execSQL(
                "INSERT INTO alert_log (timestamp, eventId, source, type, label, level, decision, reason) " +
                    "VALUES (7, 'evt_old', 'camera', 'person_close', 'person', 'info', 'suppressed', 'cooldown')"
            )
            v1.version = 1
        }

        val v2 = Room.databaseBuilder(context, AvnDatabase::class.java, name)
            .addMigrations(MIGRATION_1_2)
            .allowMainThreadQueries()
            .build()
        try {
            val old = v2.alertLog().between(0, 10).single()
            assertEquals("evt_old", old.eventId)
            assertEquals("cooldown", old.reason)
            assertEquals(null, old.side)
            v2.alertLog().insert(row(8).copy(side = "right", band = "far", risk = 20, utteranceId = "u1"))
            assertEquals(2, v2.alertLog().count())
        } finally {
            v2.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun everyEngineDecisionReachesTheStoreIncludingSuppressedWithReason() = runBlocking {
        val log = JsonLinesLogger(context)
        val speaker = FakeSpeaker(log)
        val clock = object : Clock {
            var now = 1_000L
            override fun nowMillis() = now
        }
        val store = FakeAlertLogger()
        val engine = AppPriorityEngine(speaker, log, clock, store)
        val car = Event(
            id = "evt_car",
            timestamp = clock.now,
            source = Source.CAMERA,
            type = EventType.VEHICLE_APPROACHING,
            label = "car",
            side = Side.RIGHT,
            distanceBand = DistanceBand.NEAR,
            confidence = 0.9,
            risk = 0
        )

        engine.submit(car)
        clock.now += 500
        engine.submit(car.copy(id = "evt_car_2", timestamp = clock.now))
        engine.submit(car.copy(id = "evt_low", label = "chair", type = EventType.OBSTACLE_AHEAD, confidence = 0.1))

        val rows = withTimeout(5_000) { store.rows.first { it.size == engine.decisions.value.size } }
        assertEquals(engine.decisions.value.map { it.id }, rows.map { it.eventId })
        assertEquals("spoken", rows[0].decision)
        assertTrue(rows[1].toString(), rows[1].decision != "spoken" && rows[1].reason != null)
        assertEquals("low_confidence", rows[2].reason)
        assertEquals(1, speaker.spoken.value.size)
    }

    @Test
    fun aFailingStoreNeverBreaksSpeech() {
        val log = JsonLinesLogger(context)
        val speaker = FakeSpeaker(log)
        val broken = object : AlertLogger {
            override suspend fun record(record: DecisionRecord) = error("disk full")
        }
        val engine = AppPriorityEngine(speaker, log, alertLogger = broken)

        repeat(3) { i ->
            engine.submit(
                Event(
                    id = "evt_$i",
                    timestamp = System.currentTimeMillis(),
                    source = Source.CAMERA,
                    type = EventType.VEHICLE_APPROACHING,
                    label = listOf("car", "bus", "truck")[i],
                    side = listOf(Side.LEFT, Side.RIGHT, Side.CENTER)[i],
                    distanceBand = DistanceBand.NEAR,
                    confidence = 0.9,
                    risk = 0
                )
            )
        }

        assertEquals(3, speaker.spoken.value.size)
    }
}
