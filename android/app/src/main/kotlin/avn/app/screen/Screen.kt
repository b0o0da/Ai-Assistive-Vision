package avn.app.screen

import android.graphics.Bitmap
import avn.app.core.logging.JsonLinesLogger
import avn.contracts.Event
import avn.contracts.EventType
import avn.contracts.ScreenFlags
import avn.contracts.ScreenSnapshot
import avn.contracts.ScreenType
import avn.contracts.Source
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

enum class ScrollDirection { FORWARD, BACKWARD }

enum class SummarySource { TREE, OCR, VLM }

data class ScreenSummary(val text: String, val source: SummarySource)

/** In memory only, never persisted. [sender] and [text] are never logged or put in an [Event]. */
data class AppNotification(val packageName: String, val sender: String, val text: String, val timestampMs: Long) {
    /**
     * WS19-01: the engine event for this notification, the shape of
     * `contracts/fixtures/events/notification_whatsapp.json`. It carries the app only; the engine
     * fills in `risk` (producers send 0).
     */
    // ponytail: label is the package's last segment (com.whatsapp -> whatsapp); add a package->name
    // map when an app's last segment is not its spoken name (e.g. com.facebook.orca).
    fun toEvent(id: String) = Event(
        id = id,
        source = Source.NOTIFICATION,
        type = EventType.NOTIFICATION,
        label = packageName.substringAfterLast('.'),
        side = null,
        distanceBand = null,
        confidence = 1.0,
        risk = 0,
        timestamp = timestampMs
    )
}

interface ScreenReader {
    /** A blocked screen (password, secure window, deny-listed package) returns no nodes and no text. */
    suspend fun snapshot(): ScreenSnapshot
}

/** Every action is announced through the engine before it runs. Each returns false when it could not run. */
interface ScreenActions {
    suspend fun scroll(direction: ScrollDirection): Boolean

    suspend fun back(): Boolean

    suspend fun tap(label: String): Boolean
}

/** TD-004 picks the default implementation. Null when the screen is secure, blank or consent is missing. */
interface ScreenCapture {
    suspend fun capture(): Bitmap?
}

interface ScreenAi {
    suspend fun summarize(snapshot: ScreenSnapshot, question: String): ScreenSummary
}

/** Read-only. There is no reply or write path. */
interface NotificationSource {
    fun pending(): List<AppNotification>

    fun markRead()
}

@Singleton
class FakeScreenReader @Inject constructor(private val log: JsonLinesLogger) : ScreenReader {
    private val pending = ArrayDeque<ScreenSnapshot>()

    /**
     * WS17-04: queues [snapshots] (for example the `tests/fixtures/screens` files via
     * [ScreenFixtures.parse]); each [snapshot] call returns the next one, then the empty screen.
     */
    @Synchronized
    fun load(snapshots: List<ScreenSnapshot>) {
        pending.addAll(snapshots)
    }

    override suspend fun snapshot(): ScreenSnapshot {
        log.log("screen", "fake_snapshot")
        return synchronized(this) { pending.removeFirstOrNull() } ?: EMPTY
    }

    private companion object {
        val EMPTY = ScreenSnapshot("fake", ScreenType.OTHER, emptyList(), "", emptyList(), ScreenFlags(empty = true))
    }
}

/** Reads the `snapshot` of a `tests/fixtures/screens` golden file. Throws on a broken file. */
object ScreenFixtures {
    fun parse(json: String): ScreenSnapshot = Json.decodeFromJsonElement(
        ScreenSnapshot.serializer(),
        Json.parseToJsonElement(json).jsonObject.getValue("snapshot")
    )
}

@Singleton
class FakeScreenActions @Inject constructor(private val log: JsonLinesLogger) : ScreenActions {
    override suspend fun scroll(direction: ScrollDirection): Boolean = fake("scroll")

    override suspend fun back(): Boolean = fake("back")

    override suspend fun tap(label: String): Boolean = fake("tap")

    private fun fake(action: String): Boolean {
        log.log("screen", "fake_action", fields = mapOf("action" to action))
        return false
    }
}

@Singleton
class FakeScreenCapture @Inject constructor(private val log: JsonLinesLogger) : ScreenCapture {
    override suspend fun capture(): Bitmap? {
        log.log("screen", "fake_capture")
        return null
    }
}

@Singleton
class FakeScreenAi @Inject constructor(private val log: JsonLinesLogger) : ScreenAi {
    override suspend fun summarize(snapshot: ScreenSnapshot, question: String): ScreenSummary {
        log.log("screen", "fake_summarize")
        return ScreenSummary(snapshot.text, SummarySource.TREE)
    }
}

@Singleton
class FakeNotificationSource @Inject constructor(private val log: JsonLinesLogger) : NotificationSource {
    private val unread = mutableListOf<AppNotification>()

    /** WS19-01: notifications to replay, in order, until [markRead]. Only counts are logged, never text. */
    @Synchronized
    fun load(items: List<AppNotification>) {
        unread += items
    }

    @Synchronized
    override fun pending(): List<AppNotification> {
        log.log("notifications", "fake_pending", fields = mapOf("count" to unread.size))
        return unread.toList()
    }

    @Synchronized
    override fun markRead() {
        log.log("notifications", "fake_mark_read", fields = mapOf("count" to unread.size))
        unread.clear()
    }
}
