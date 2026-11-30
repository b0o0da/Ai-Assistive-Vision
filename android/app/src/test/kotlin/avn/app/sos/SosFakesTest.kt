package avn.app.sos

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** WS21-01: the SMS and location fakes the SOS state machine is tested against. */
class SosFakesTest {
    private val logged = mutableListOf<Pair<String, Map<String, Any?>>>()
    private var now = 1_000L
    private val sms = FakeSmsSender({ _, event, fields -> logged.add(event to fields) }, { now++ })

    @Test
    fun everyMessageIsRecordedWithItsTime() = runBlocking {
        assertEquals(SmsResult.Sent, sms.send("+201000000001", "I need help: maps link"))
        assertEquals(SmsResult.Sent, sms.send("+201000000002", "I need help: maps link"))

        assertEquals(
            listOf(
                SentSms("+201000000001", "I need help: maps link", 1_000L, SmsResult.Sent),
                SentSms("+201000000002", "I need help: maps link", 1_001L, SmsResult.Sent)
            ),
            sms.messages
        )
        sms.assertSentTo("+201000000002")
    }

    @Test
    fun failOnceThenSucceed() = runBlocking {
        sms.failNext("no signal")

        assertEquals(SmsResult.Failed("no signal"), sms.send("+201000000001", "help"))
        assertEquals(SmsResult.Sent, sms.send("+201000000001", "help"))
        assertEquals(2, sms.messages.size)
        assertEquals(1, sms.sent.size)
    }

    @Test
    fun scriptedResultsAreUsedInOrderThenDefaultToSent() = runBlocking {
        sms.script(SmsResult.Failed("a"), SmsResult.Sent, SmsResult.Failed("b"))

        val results = List(4) { sms.send("+201000000001", "help") }

        assertEquals(listOf(SmsResult.Failed("a"), SmsResult.Sent, SmsResult.Failed("b"), SmsResult.Sent), results)
    }

    @Test
    fun resetClearsRecordsAndScript() = runBlocking {
        sms.failNext()
        sms.reset()

        sms.assertNothingSent()
        assertEquals(SmsResult.Sent, sms.send("+201000000001", "help"))
    }

    @Test
    fun neitherTheNumberNorTheTextIsLogged() = runBlocking {
        sms.failNext("carrier rejected +201000000001")
        sms.send("+201000000001", "I need help at https://maps.google.com/?q=30.0,31.0")
        sms.send("+201000000001", "I need help at https://maps.google.com/?q=30.0,31.0")

        assertEquals(2, logged.size)
        val everything = logged.joinToString { "${it.first} ${it.second}" }
        assertTrue(everything, "201000000001" !in everything && "help" !in everything && "maps" !in everything)
        assertEquals(listOf("failed", "sent"), logged.map { it.second["result"] })
    }

    @Test
    fun locationFixerReturnsScriptedLocationsThenTheFallback() = runBlocking {
        val fixer = FakeSosLocationFixer()
        val old = FakeSosLocationFixer.SAMPLE_FIX.copy(ageMs = 120_000L)
        fixer.script(SosLocation.Unavailable, old)

        assertEquals(SosLocation.Unavailable, fixer.fetch())
        assertEquals(old, fixer.fetch())
        assertEquals(FakeSosLocationFixer.SAMPLE_FIX, fixer.fetch())
        assertEquals("https://maps.google.com/?q=30.044400,31.235700", (fixer.fetch() as SosLocation.Fix).mapsLink)
        assertEquals(4, fixer.fetchCount)

        fixer.fallback = SosLocation.Unavailable
        assertEquals(SosLocation.Unavailable, fixer.fetch())
    }
}
