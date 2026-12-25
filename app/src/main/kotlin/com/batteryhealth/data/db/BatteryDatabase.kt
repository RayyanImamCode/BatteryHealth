package com.batteryhealth.data.db

import androidx.room.AutoMigration
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Database(
    entities = [
        BatterySampleEntity::class,
        BatterySessionEntity::class,
        InternalResistanceSampleEntity::class,
        DiagnosticLogEntity::class,
    ],
    version = 2,
    // 2: screen on/off use per session.
    autoMigrations = [AutoMigration(from = 1, to = 2)],
)
abstract class BatteryDatabase : RoomDatabase() {
    abstract fun sampleDao(): BatterySampleDao
    abstract fun sessionDao(): BatterySessionDao
    abstract fun resistanceDao(): InternalResistanceSampleDao
    abstract fun diagnosticLogDao(): DiagnosticLogDao
}

@Dao
interface BatterySampleDao {
    @Insert
    suspend fun insert(sample: BatterySampleEntity): Long

    @Query("SELECT * FROM battery_samples WHERE timestamp BETWEEN :fromMs AND :toMs ORDER BY timestamp")
    suspend fun between(fromMs: Long, toMs: Long): List<BatterySampleEntity>

    @Query("SELECT * FROM battery_samples WHERE id > :afterId ORDER BY id LIMIT :limit")
    suspend fun page(afterId: Long, limit: Int): List<BatterySampleEntity>

    /** Means per [bucketMs] since [fromMs], so a chart never loads thousands of rows. */
    @Query(
        "SELECT (timestamp - :fromMs) / :bucketMs AS x, AVG(normalizedVoltageMv) AS voltageMv, " +
            "AVG(normalizedCurrentMa) AS currentMa, AVG(powerW) AS powerW, AVG(tempC) AS tempC " +
            "FROM battery_samples WHERE timestamp BETWEEN :fromMs AND :toMs GROUP BY 1 ORDER BY 1",
    )
    suspend fun averageByTime(fromMs: Long, toMs: Long, bucketMs: Long): List<SampleAverage>

    @Query(
        "SELECT CAST(level AS INTEGER) AS x, AVG(normalizedVoltageMv) AS voltageMv, " +
            "AVG(normalizedCurrentMa) AS currentMa, AVG(powerW) AS powerW, AVG(tempC) AS tempC " +
            "FROM battery_samples WHERE timestamp BETWEEN :fromMs AND :toMs AND level IS NOT NULL GROUP BY 1 ORDER BY 1",
    )
    suspend fun averageBySoc(fromMs: Long, toMs: Long): List<SampleAverage>

    /** Keeps one sample per [bucketMs] among samples older than [beforeMs]. */
    @Query(
        "DELETE FROM battery_samples WHERE timestamp < :beforeMs AND id NOT IN " +
            "(SELECT MIN(id) FROM battery_samples WHERE timestamp < :beforeMs GROUP BY timestamp / :bucketMs)",
    )
    suspend fun downsample(beforeMs: Long, bucketMs: Long)
}

@Dao
interface BatterySessionDao {
    @Insert
    suspend fun insert(session: BatterySessionEntity): Long

    @Update
    suspend fun update(session: BatterySessionEntity)

    @Query("SELECT * FROM battery_sessions WHERE userDeleted = 0 ORDER BY startTimestamp DESC")
    fun observeAll(): Flow<List<BatterySessionEntity>>

    @Query("SELECT * FROM battery_sessions WHERE id = :id")
    fun observe(id: Long): Flow<BatterySessionEntity?>

    /** Hides a session from every list and from health, and keeps the row so that the user can undo it. */
    @Query("UPDATE battery_sessions SET userDeleted = :deleted WHERE id = :id")
    suspend fun setDeleted(id: Long, deleted: Boolean)
}

@Dao
interface InternalResistanceSampleDao {
    @Insert
    suspend fun insert(sample: InternalResistanceSampleEntity): Long

    @Query("SELECT * FROM internal_resistance_samples ORDER BY timestamp")
    fun observeAll(): Flow<List<InternalResistanceSampleEntity>>
}

@Dao
interface DiagnosticLogDao {
    @Insert
    suspend fun insert(log: DiagnosticLogEntity): Long

    @Query(
        "DELETE FROM diagnostic_logs WHERE tag = :tag AND id NOT IN " +
            "(SELECT id FROM diagnostic_logs WHERE tag = :tag ORDER BY id DESC LIMIT :keep)",
    )
    suspend fun trim(tag: String, keep: Int)

    @Transaction
    suspend fun insertAndTrim(log: DiagnosticLogEntity, keep: Int) {
        insert(log)
        trim(log.tag, keep)
    }

    @Query("SELECT * FROM diagnostic_logs WHERE tag = :tag ORDER BY id DESC LIMIT :limit")
    fun observeLatest(tag: String, limit: Int): Flow<List<DiagnosticLogEntity>>
}
