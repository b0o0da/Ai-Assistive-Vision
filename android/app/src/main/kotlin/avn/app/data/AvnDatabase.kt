package avn.app.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

object SettingKeys {
    const val BACKEND_URL = "backend_url"

    // ponytail: per-install key kept in app-private storage (allowBackup=false), not the Keystore.
    // Move to a Keystore-wrapped value if the threat model grows beyond a research prototype.
    const val API_KEY = "api_key"
    const val EMERGENCY_CONTACTS = "emergency_contacts"
    const val SPEECH_RATE = "speech_rate"
    const val MOCK_SCENARIO = "mock_scenario"
}

@Entity(tableName = "settings")
data class SettingEntity(@PrimaryKey val name: String, val value: String)

/**
 * One row per engine decision, spoken or suppressed (WS03-05). Labels, enums and ids only: there is
 * deliberately no column for free text, screen or message content, images or audio.
 */
@Entity(tableName = "alert_log", indices = [Index("timestamp")])
data class AlertLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long,
    val eventId: String,
    val source: String,
    val type: String,
    val label: String,
    val level: String,
    val decision: String,
    val reason: String?,
    val side: String? = null,
    val band: String? = null,
    val risk: Int? = null,
    val utteranceId: String? = null
)

/** Embeddings only. There is deliberately no image column. */
@Entity(tableName = "known_people_cache")
class KnownPersonEntity(
    @PrimaryKey val personId: String,
    val displayName: String,
    val embedding: ByteArray,
    val modelVersion: String,
    val consentAt: Long
)

@Dao
interface SettingsDao {
    @Query("SELECT value FROM settings WHERE name = :name")
    fun observe(name: String): Flow<String?>

    @Query("SELECT value FROM settings WHERE name = :name")
    suspend fun get(name: String): String?

    @Upsert
    suspend fun put(setting: SettingEntity)
}

@Dao
interface AlertLogDao {
    @Insert
    suspend fun insert(entry: AlertLogEntity): Long

    @Query("SELECT * FROM alert_log ORDER BY timestamp DESC, id DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<AlertLogEntity>>

    /** Rows with `from <= timestamp <= to`, newest first. */
    @Query("SELECT * FROM alert_log WHERE timestamp BETWEEN :from AND :to ORDER BY timestamp DESC, id DESC")
    suspend fun between(from: Long, to: Long): List<AlertLogEntity>

    /** [decision] is the lowercase engine decision, e.g. `spoken` or `suppressed`. Newest first. */
    @Query("SELECT * FROM alert_log WHERE decision = :decision ORDER BY timestamp DESC, id DESC LIMIT :limit")
    suspend fun byDecision(decision: String, limit: Int = 500): List<AlertLogEntity>

    @Query("SELECT COUNT(*) FROM alert_log")
    suspend fun count(): Int

    /** Deletes every row except the newest [keep]. */
    @Query(
        "DELETE FROM alert_log WHERE id NOT IN " +
            "(SELECT id FROM alert_log ORDER BY timestamp DESC, id DESC LIMIT :keep)"
    )
    suspend fun pruneTo(keep: Int): Int
}

@Dao
interface KnownPeopleDao {
    @Upsert
    suspend fun upsert(person: KnownPersonEntity)

    @Query("SELECT * FROM known_people_cache")
    suspend fun all(): List<KnownPersonEntity>

    @Query("DELETE FROM known_people_cache WHERE personId = :personId")
    suspend fun delete(personId: String)
}

@Database(
    entities = [SettingEntity::class, AlertLogEntity::class, KnownPersonEntity::class],
    version = 2,
    exportSchema = false
)
abstract class AvnDatabase : RoomDatabase() {
    abstract fun settings(): SettingsDao

    abstract fun alertLog(): AlertLogDao

    abstract fun knownPeople(): KnownPeopleDao
}

/** v1 -> v2 (WS03-05): side, band, risk, utteranceId on `alert_log`, plus an index on `timestamp`. */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `alert_log` ADD COLUMN `side` TEXT")
        db.execSQL("ALTER TABLE `alert_log` ADD COLUMN `band` TEXT")
        db.execSQL("ALTER TABLE `alert_log` ADD COLUMN `risk` INTEGER")
        db.execSQL("ALTER TABLE `alert_log` ADD COLUMN `utteranceId` TEXT")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_alert_log_timestamp` ON `alert_log` (`timestamp`)")
    }
}
