package avn.app.core.logging

import android.content.Context
import android.util.Log
import avn.app.privacy.SafeLogger
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val MAX_FILE_BYTES = 2_000_000L

/** Every field goes through [SafeLogger] (WS28-02): ids, labels, counts and flags only, never content. */
internal fun formatLine(ts: Long, module: String, event: String, traceId: String, fields: Map<String, Any?>): String =
    buildJsonObject {
        put("ts", ts)
        put("module", module)
        put("event", event)
        put("trace", traceId)
        for ((key, value) in fields) put(key, SafeLogger.sanitize(key, value))
    }.toString()

/** JSON lines, one trace ID per request or event chain. Never pass frames, screen text or transcripts. */
@Singleton
class JsonLinesLogger @Inject constructor(@ApplicationContext context: Context) {
    private val file = File(context.filesDir, "logs/avn.jsonl")
    private val io = Executors.newSingleThreadExecutor()

    fun newTraceId(): String = UUID.randomUUID().toString().take(8)

    fun log(module: String, event: String, traceId: String = newTraceId(), fields: Map<String, Any?> = emptyMap()) {
        val line = formatLine(System.currentTimeMillis(), module, event, traceId, fields)
        Log.d("AVN", line)
        io.execute {
            runCatching {
                file.parentFile?.mkdirs()
                if (file.length() > MAX_FILE_BYTES) file.renameTo(File(file.path + ".1"))
                file.appendText(line + "\n")
            }
        }
    }
}
