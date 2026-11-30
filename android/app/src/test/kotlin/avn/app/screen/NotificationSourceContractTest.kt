package avn.app.screen

import android.content.Context
import avn.app.core.logging.JsonLinesLogger
import avn.contracts.Event
import avn.engine.RiskScorer
import java.io.File
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/** WS19-01/AVN-210: NotificationSource items, the fake's replay, the event contract and no text in logs. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NotificationSourceContractTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val fixture =
        File(System.getProperty("avn.repoRoot"), "contracts/fixtures/events/notification_whatsapp.json")

    // Invented content, never a real message.
    private val whatsapp = AppNotification("com.whatsapp", "Ahmed", "See you at the lecture", 1_760_000_001_000L)
    private val sms =
        AppNotification("com.google.android.apps.messaging", "Mona", "Running 5 minutes late", 1_760_000_002_000L)

    @Test
    fun aNotificationBecomesTheContractEventOnceTheEngineScoresIt() {
        val expected = Json.decodeFromString(Event.serializer(), fixture.readText())

        val event = whatsapp.toEvent(id = expected.id)

        assertEquals(0, event.risk) // producers send 0
        assertEquals(expected, RiskScorer().scored(event))
        assertFalse(
            "sender or text leaked into the event",
            event.toString().contains("Ahmed") || event.toString().contains("lecture")
        )
    }

    @Test
    fun theFakeReplaysItsListUntilMarkedRead() {
        val source = FakeNotificationSource(JsonLinesLogger(context))
        assertTrue(source.pending().isEmpty())

        source.load(listOf(whatsapp, sms))

        val items = source.pending()
        assertEquals(listOf(whatsapp, sms), items)
        items.forEach {
            assertTrue(
                it.packageName.isNotBlank() && it.sender.isNotBlank() && it.text.isNotBlank() && it.timestampMs > 0
            )
        }
        assertEquals(items, source.pending()) // reading does not consume
        source.markRead()
        assertTrue(source.pending().isEmpty())
    }

    @Test
    fun notificationTextAndSenderAreNeverLogged() {
        ShadowLog.clear()
        val source = FakeNotificationSource(JsonLinesLogger(context)).apply { load(listOf(whatsapp, sms)) }
        source.pending()
        source.markRead()

        val logged = ShadowLog.getLogs().joinToString("\n") { it.msg }
        assertTrue("expected the fake's count lines in the log", logged.contains("fake_pending"))
        listOf(whatsapp, sms).forEach {
            assertFalse(logged.contains(it.text))
            assertFalse(logged.contains(it.sender))
        }
    }
}
