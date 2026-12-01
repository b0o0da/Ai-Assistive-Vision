package avn.app.privacy

import avn.app.vision.CocoLabels
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * WS28-02 (AVN-271): the no-content policy for every log line. A log field may carry an id, a
 * label, a count, a flag, an enum or a short code-like token -- never text a person wrote, said,
 * saw or received (android/CLAUDE.md rule 7; architecture.md "Privacy").
 *
 * Two layers:
 * 1. **Key deny-list.** A field named like content (`text`, `transcript`, `body`, ...) is always
 *    `[redacted]`, whatever its value.
 * 2. **Value filter.** Numbers, booleans, null and enums pass. A string passes only if it is a
 *    single token (no whitespace, at most [MAX_TOKEN_CHARS] characters from a code-like set) or a
 *    known multi-word detector label ("traffic light"). So sentences, OCR lines and transcripts
 *    always become `[redacted]`. A single token is still redacted when it looks like personal
 *    data or a secret: an e-mail address, a phone number (7+ digits, with or without `-`, `.`,
 *    `+`, `(`, `)` separators; ISO dates and versions still pass), or a long mixed
 *    letter-and-digit string (API keys, tokens).
 *
 * **What it does not guarantee:** a single plain word still passes -- a name ("Ahmed"), one OCR
 * word ("PHARMACY") or a long letters-only key. The value filter cannot tell such a word from a
 * label or a reason code; only the key deny-list and callers that never pass content prevent it.
 * `SafeLoggerTest.singleWordsAreAKnownLimit` documents this; a per-key allow-list is the
 * planned follow-up.
 *
 * Pure Kotlin, no Android, so it is tested on the JVM.
 */
object SafeLogger {
    const val REDACTED = "[redacted]"
    const val MAX_TOKEN_CHARS = 64

    val CONTENT_KEYS = setOf(
        "text", "transcript", "image", "screenshot", "embedding", "question", "answer",
        "body", "message", "sender", "title", "summary", "description", "content", "utterance_text",
        "caption", "contact", "phone", "email", "address", "name", "api_key", "apikey",
        "password", "token", "secret"
    )

    /** Multi-word labels the detector can emit; every other multi-word string is treated as text. */
    private val KNOWN_LABELS: Set<String> = CocoLabels.names.map { it.lowercase() }.toSet()

    private val TOKEN = Regex("^[A-Za-z0-9_.:/#+-]{1,$MAX_TOKEN_CHARS}$")
    private val EMAIL = Regex("[^\\s@]+@[^\\s@]+")
    private val PHONE_LIKE = Regex("\\d{6,}")

    /** Only digits and phone separators: "0100-123-4567", "+20-100-123-4567", "010.0123.4567". */
    private val PHONE_SHAPED = Regex("^[\\d().+-]+$")
    private val ISO_DATE = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    private const val PHONE_MIN_DIGITS = 7
    private const val SECRET_MIN_CHARS = 20

    /** What may be written for [key] = [value]. */
    fun sanitize(key: String, value: Any?): JsonElement = when {
        key.lowercase() in CONTENT_KEYS -> JsonPrimitive(REDACTED)
        value == null -> JsonNull
        value is Number -> JsonPrimitive(value)
        value is Boolean -> JsonPrimitive(value)
        value is Enum<*> -> JsonPrimitive(value.name)
        // Collections keep their shape; every element and map key is checked the same way.
        value is Iterable<*> -> JsonArray(value.map { sanitize(key, it) })
        value is Map<*, *> -> JsonObject(
            value.entries.associate { (k, v) -> sanitizeString(k.toString()) to sanitize(k.toString(), v) }
        )
        else -> JsonPrimitive(sanitizeString(value.toString()))
    }

    fun sanitizeString(raw: String): String {
        val value = raw.trim()
        if (value.isEmpty()) return value
        if (value.lowercase() in KNOWN_LABELS) return value
        if (!TOKEN.matches(value)) return REDACTED
        if (EMAIL.containsMatchIn(value) || PHONE_LIKE.containsMatchIn(value) || looksLikePhone(value)) return REDACTED
        if (looksLikeSecret(value)) return REDACTED
        return value
    }

    /** True when nothing in [value] (including list elements and map keys/values) would be redacted. */
    fun isSafe(key: String, value: Any?): Boolean = !containsRedaction(sanitize(key, value))

    private fun containsRedaction(element: JsonElement): Boolean = when (element) {
        is JsonPrimitive -> element.isString && element.content == REDACTED
        is JsonArray -> element.any(::containsRedaction)
        is JsonObject -> element.keys.any { it == REDACTED } || element.values.any(::containsRedaction)
        else -> false
    }

    private fun looksLikePhone(value: String): Boolean =
        PHONE_SHAPED.matches(value) && !ISO_DATE.matches(value) && value.count { it.isDigit() } >= PHONE_MIN_DIGITS

    private fun looksLikeSecret(value: String): Boolean {
        val core = value.filter { it.isLetterOrDigit() }
        return core.length >= SECRET_MIN_CHARS && core.any { it.isDigit() } && core.any { it.isLetter() }
    }
}
