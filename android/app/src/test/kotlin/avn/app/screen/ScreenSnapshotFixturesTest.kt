package avn.app.screen

import android.content.Context
import avn.app.core.logging.JsonLinesLogger
import avn.contracts.ScreenType
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * WS17-04/AVN-26: the screen fixtures parse into the Kotlin [avn.contracts.ScreenSnapshot] model
 * (Python checks the same files in `scripts/validate_contracts.py`) and [FakeScreenReader] replays them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScreenSnapshotFixturesTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val dir = File(System.getProperty("avn.repoRoot"), "tests/fixtures/screens")
    private val files = dir.listFiles { f -> f.extension == "json" }!!.sortedBy { it.name }
    private val snapshots = files.associate { it.nameWithoutExtension to ScreenFixtures.parse(it.readText()) }

    @Test
    fun theRequiredScreenKindsAreCovered() {
        assertTrue("expected >= 5 fixtures, got ${files.size}", files.size >= 5)
        assertEquals("com.whatsapp", snapshots.getValue("whatsapp_chat_list").packageName)
        assertEquals(ScreenType.FEED_POST, snapshots.getValue("facebook_feed_post").screenType)
        assertEquals("avn.mock.messaging", snapshots.getValue("mock_messaging_thread").packageName)
        val empty = snapshots.getValue("empty_tree")
        assertTrue(empty.nodes.isEmpty() && empty.flags.empty)
        val blocked = snapshots.getValue("banking_blocked")
        assertEquals(ScreenType.BLOCKED, blocked.screenType)
        assertTrue(blocked.flags.denyListed)
    }

    @Test
    fun fakeScreenReaderReplaysLoadedFixturesThenTheEmptyScreen() = runBlocking {
        val reader = FakeScreenReader(JsonLinesLogger(context)).apply { load(snapshots.values.toList()) }

        val replayed = snapshots.values.map { reader.snapshot() }

        assertEquals(snapshots.values.toList(), replayed)
        assertTrue(reader.snapshot().flags.empty)
    }
}
