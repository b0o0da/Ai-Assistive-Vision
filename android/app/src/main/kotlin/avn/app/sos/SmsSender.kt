package avn.app.sos

import avn.app.core.logging.JsonLinesLogger
import avn.app.voice.VoiceLog
import avn.app.voice.asVoiceLog
import javax.inject.Inject
import javax.inject.Singleton

sealed interface SmsResult {
    data object Sent : SmsResult

    data class Failed(val reason: String) : SmsResult
}

/**
 * WS21-01: sends one SMS to one contact from settings. The real `SmsManager` sender is WS21-06 and
 * sends only to allow-listed team numbers. Implementations never log the number or the text.
 */
interface SmsSender {
    suspend fun send(to: String, text: String): SmsResult
}

/** One [FakeSmsSender.send] call, kept in memory only (never logged). */
data class SentSms(val to: String, val text: String, val atMs: Long, val result: SmsResult)

/**
 * Records every message in memory and answers with scripted results ([script], [failNext]);
 * once the script is used up every send succeeds. Logs only the text length and the result.
 */
@Singleton
class FakeSmsSender(private val log: VoiceLog, private val clock: () -> Long = System::currentTimeMillis) :
    SmsSender {
    @Inject
    constructor(logger: JsonLinesLogger) : this(logger.asVoiceLog())

    private val lock = Any()
    private val records = mutableListOf<SentSms>()
    private val scripted = ArrayDeque<SmsResult>()

    /** Every attempt, sent or failed, in call order. */
    val messages: List<SentSms> get() = synchronized(lock) { records.toList() }

    val sent: List<SentSms> get() = messages.filter { it.result == SmsResult.Sent }

    override suspend fun send(to: String, text: String): SmsResult {
        val result = synchronized(lock) {
            val next = scripted.removeFirstOrNull() ?: SmsResult.Sent
            records.add(SentSms(to, text, clock(), next))
            next
        }
        log("sms", "fake_send", mapOf("chars" to text.length, "result" to result.label()))
        return result
    }

    /** Results for the next sends, in order. */
    fun script(vararg results: SmsResult) = synchronized(lock) { scripted.addAll(results) }

    fun failNext(reason: String = "fake failure") = script(SmsResult.Failed(reason))

    fun reset() = synchronized(lock) {
        records.clear()
        scripted.clear()
    }

    fun assertSentTo(to: String) {
        if (sent.none { it.to == to }) throw AssertionError("expected an SMS sent to a contact, sent ${sent.size}")
    }

    fun assertNothingSent() {
        if (sent.isNotEmpty()) throw AssertionError("expected no SMS, sent ${sent.size}")
    }
}

private fun SmsResult.label() = when (this) {
    SmsResult.Sent -> "sent"
    is SmsResult.Failed -> "failed"
}
