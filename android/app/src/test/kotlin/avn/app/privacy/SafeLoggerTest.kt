package avn.app.privacy

import android.content.Context
import avn.app.core.logging.JsonLinesLogger
import avn.app.core.logging.formatLine
import avn.contracts.Level
import java.io.File
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** WS28-02 (AVN-271): the log keeps ids, labels and counts, and never content. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SafeLoggerTest {
    /** Content a user could produce; none of it may ever be written to the log. */
    private val seeded = listOf(
        "PHARMACY Open until 10 PM",
        "call mom when you get home",
        "Ahmed: are you coming tonight?",
        "01001234567",
        "+201001234567",
        "0100-123-4567",
        "+20-100-123-4567",
        "010.0123.4567",
        "(010)1234567",
        "someone@example.com",
        "sk-live-AbCdEf1234567890XyZ",
        "ghp_4f9KzQ2LmN8pR1sT6vW3xY7aB0cD5eF",
        "Take one tablet twice a day"
    )

    @Test
    fun test_logger_rejects_content() {
        // Under content keys: always redacted, even for harmless-looking values.
        for (key in listOf("text", "transcript", "body", "message", "title", "phone", "email", "api_key")) {
            assertEquals(key, JsonPrimitive(SafeLogger.REDACTED), SafeLogger.sanitize(key, "ok"))
        }
        // Under innocent keys: every seeded value is still redacted.
        for (secret in seeded) {
            assertFalse(secret, SafeLogger.isSafe("value", secret))
        }
    }

    @Test
    fun idsLabelsCountsAndFlagsAreKept() {
        val line = formatLine(
            1L,
            "pipeline",
            "frame_processed",
            "abc",
            mapOf(
                "id" to "evt_car_1",
                "label" to "traffic light",
                "source" to "mlkit",
                "package" to "com.whatsapp",
                "detections" to 3,
                "ms" to 12.5,
                "spoken" to true,
                "level" to Level.CRITICAL,
                "reason" to null,
                "error" to "IllegalStateException",
                "types" to listOf("car", "person"),
                "modules" to mapOf("ocr" to "ok", "camera" to "degraded")
            )
        )
        for (kept in listOf(
            "\"id\":\"evt_car_1\"",
            "\"label\":\"traffic light\"",
            "\"package\":\"com.whatsapp\"",
            "\"detections\":3",
            "\"ms\":12.5",
            "\"spoken\":true",
            "\"level\":\"CRITICAL\"",
            "\"reason\":null",
            "\"error\":\"IllegalStateException\"",
            "\"types\":[\"car\",\"person\"]",
            "\"modules\":{\"ocr\":\"ok\",\"camera\":\"degraded\"}"
        )) {
            assertTrue("$kept in $line", line.contains(kept))
        }
    }

    @Test
    fun test_log_redaction_seeded() {
        val context: Context = RuntimeEnvironment.getApplication()
        val logFile = File(context.filesDir, "logs/avn.jsonl")
        logFile.delete()
        val log = JsonLinesLogger(context)

        // Seed every secret under content keys, innocent keys, inside lists and as map keys.
        seeded.forEachIndexed { i, secret ->
            log.log(
                "privacy_test",
                "seeded_$i",
                fields = mapOf(
                    "text" to secret,
                    "note" to secret,
                    "label" to secret,
                    "items" to listOf("ok", secret),
                    "by_key" to mapOf(secret to 1)
                )
            )
        }
        log.log("privacy_test", "done", fields = mapOf("count" to seeded.size))

        var written = ""
        for (attempt in 0 until 100) {
            written = if (logFile.exists()) logFile.readText() else ""
            if (written.contains("\"event\":\"done\"")) break
            Thread.sleep(20)
        }
        assertTrue("log written", written.contains("\"event\":\"done\""))
        for (secret in seeded) {
            assertFalse("leaked: $secret", written.contains(secret))
        }
        // Spot-check the pieces that would identify someone even when split.
        for (fragment in listOf(
            "PHARMACY", "mom", "Ahmed", "1001234567", "123-4567", "0123.4567", "example.com", "AbCdEf", "4f9KzQ2"
        )) {
            assertFalse("leaked fragment: $fragment", written.contains(fragment))
        }
        assertEquals(seeded.size + 1, written.lines().count { it.contains("\"module\":\"privacy_test\"") })
    }

    @Test
    fun shortCodeTokensAreNotMistakenForSecrets() {
        for (ok in listOf("utt_12", "ocr_1", "no_text", "bypass", "a1b2c3", "v1.3.0", "2026-12-01", "1.2.3-4")) {
            assertTrue(ok, SafeLogger.isSafe("value", ok))
        }
    }

    @Test
    fun isSafeLooksInsideListsAndMaps() {
        assertTrue(SafeLogger.isSafe("types", listOf("car", "person")))
        assertFalse(SafeLogger.isSafe("types", listOf("car", "0100-123-4567")))
        assertFalse(SafeLogger.isSafe("by_key", mapOf("someone@example.com" to 1)))
    }

    /**
     * Documents the limit stated in SafeLogger's KDoc: a single plain word cannot be told apart from
     * a label or a reason code, so it passes under an innocent key. Only the key deny-list (and
     * callers never passing content) protects it. A per-key allow-list is the planned follow-up;
     * when it lands, flip these to assertFalse.
     */
    @Test
    fun singleWordsAreAKnownLimit() {
        for (word in listOf("Ahmed", "PHARMACY", "abcdefghijklmnopqrstuvwxyzab")) {
            assertTrue("$word passes the value filter today", SafeLogger.isSafe("value", word))
            assertFalse("$word is still redacted under a content key", SafeLogger.isSafe("name", word))
        }
    }
}
