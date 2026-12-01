package avn.app.sos

import javax.inject.Inject
import javax.inject.Singleton

/**
 * WS21-01: scripted [SosLocation]s for SOS tests and the all-fakes build. Each [fetch] returns the
 * next scripted location; once the script is used up it returns [fallback] (a fresh fix by default).
 */
@Singleton
class FakeSosLocationFixer @Inject constructor() : SosLocationFixer {
    private val lock = Any()
    private val scripted = ArrayDeque<SosLocation>()
    private var calls = 0

    var fallback: SosLocation = SAMPLE_FIX

    val fetchCount: Int get() = synchronized(lock) { calls }

    override suspend fun fetch(): SosLocation = synchronized(lock) {
        calls++
        scripted.removeFirstOrNull() ?: fallback
    }

    fun script(vararg locations: SosLocation) = synchronized(lock) { scripted.addAll(locations) }

    fun reset() = synchronized(lock) {
        scripted.clear()
        calls = 0
        fallback = SAMPLE_FIX
    }

    companion object {
        val SAMPLE_FIX = SosLocation.Fix(
            lat = 30.0444,
            lon = 31.2357,
            accuracyM = 5f,
            ageMs = 0,
            mapsLink = "https://maps.google.com/?q=30.044400,31.235700"
        )
    }
}
