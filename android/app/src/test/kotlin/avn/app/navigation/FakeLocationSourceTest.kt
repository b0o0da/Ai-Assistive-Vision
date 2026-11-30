package avn.app.navigation

import android.content.Context
import avn.app.core.logging.JsonLinesLogger
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * WS20-01: the bundled GPX resource (`android/app/src/main/resources/routes/pharmacy_walk.gpx`) loads,
 * and replays in GPX order at the configured rate (virtual time, no real waiting).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FakeLocationSourceTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val source = FakeLocationSource(JsonLinesLogger(context))

    @Test
    fun lastKnownReturnsTheFirstStoredFix() = runBlocking {
        val fix = source.lastKnown()

        assertNotNull(fix)
        assertEquals(30.0436, fix!!.lat, 1e-9)
        assertEquals(31.2359, fix.lon, 1e-9)
    }

    private val gpxFixes: List<LocationFix> =
        GpxTrack.parse(javaClass.getResourceAsStream("/routes/pharmacy_walk.gpx")!!.bufferedReader().readText())

    /** Replays [source] on a virtual clock; returns each fix with the virtual time it was emitted at. */
    private fun replay(intervalMs: Long): Pair<List<Pair<Long, LocationFix>>, Long> = runBlocking {
        var now = 0L
        val source = FakeLocationSource(JsonLinesLogger(context), intervalMs) { now += it }
        val emitted = source.locations().map { fix -> now to fix }.toList()
        emitted to now
    }

    @Test
    fun defaultRateIsTwoSeconds() {
        assertEquals(2_000L, FakeLocationSource.REPLAY_INTERVAL_MS)
    }

    @Test
    fun replaysEveryFixInGpxOrderAtTheDefaultRate() {
        val (emitted, end) = replay(FakeLocationSource.REPLAY_INTERVAL_MS)

        assertEquals(10, gpxFixes.size)
        assertEquals(gpxFixes, emitted.map { it.second })
        assertEquals(List(gpxFixes.size) { it * 2_000L }, emitted.map { it.first })
        assertEquals(gpxFixes.size * 2_000L, end)
    }

    @Test
    fun aFasterRateReplaysTheSameFixesSooner() {
        val (emitted, end) = replay(intervalMs = 250L)

        assertEquals(gpxFixes, emitted.map { it.second })
        assertEquals(List(gpxFixes.size) { it * 250L }, emitted.map { it.first })
        assertEquals(gpxFixes.size * 250L, end)
    }

    @Test(expected = IllegalArgumentException::class)
    fun aNonPositiveRateIsRejected() {
        FakeLocationSource(JsonLinesLogger(context), intervalMs = 0L)
    }
}
