package avn.app.data

import avn.engine.DecisionRecord
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Persists engine decisions, spoken and suppressed, with their reason (WS03-05). */
interface AlertLogger {
    suspend fun record(record: DecisionRecord)
}

/** Numbers for the alert log store, from `config/alert_log.json` (PROPOSED). */
data class AlertLogConfig(val maxRows: Int) {
    companion object {
        val DEFAULT = AlertLogConfig(maxRows = 2_000)

        fun load(resourcePath: String = "/config/alert_log.json"): AlertLogConfig {
            val text = AlertLogConfig::class.java.getResourceAsStream(resourcePath)
                ?.bufferedReader()
                ?.use { it.readText() }
                ?: return DEFAULT
            return runCatching {
                AlertLogConfig(Json.parseToJsonElement(text).jsonObject.getValue("maxRows").jsonPrimitive.int)
                    .also { require(it.maxRows > 0) }
            }.getOrDefault(DEFAULT)
        }
    }
}

/**
 * Labels, enums and ids only. [DecisionRecord.label] is already null for non-camera sources, and
 * [DecisionRecord.note] is a fixed code (e.g. `invalid_event`), never content.
 */
fun DecisionRecord.toAlertLogEntity() = AlertLogEntity(
    timestamp = atMs,
    eventId = id,
    source = source.name.lowercase(),
    type = type.name.lowercase(),
    label = label.orEmpty(),
    level = level?.name?.lowercase() ?: "none",
    decision = decision.name.lowercase(),
    reason = reason?.wire ?: note,
    side = side?.name?.lowercase(),
    band = band?.name?.lowercase(),
    risk = risk,
    utteranceId = utteranceId
)

@Singleton
class RoomAlertLogger(private val dao: AlertLogDao, private val config: AlertLogConfig) : AlertLogger {
    @Inject constructor(dao: AlertLogDao) : this(dao, AlertLogConfig.load())

    override suspend fun record(record: DecisionRecord) {
        dao.insert(record.toAlertLogEntity())
        dao.pruneTo(config.maxRows)
    }
}

/** In-memory stand-in for tests and graphs without a database. */
class FakeAlertLogger : AlertLogger {
    private val mutableRows = MutableStateFlow<List<AlertLogEntity>>(emptyList())
    val rows: StateFlow<List<AlertLogEntity>> = mutableRows

    override suspend fun record(record: DecisionRecord) = mutableRows.update { it + record.toAlertLogEntity() }
}
