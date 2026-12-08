package com.syspulse.monitor.data.db

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "battery_samples")
data class BatterySampleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestampMs: Long,
    val levelPercent: Int,
    val currentMa: Int,
    val voltageMv: Int,
    val watts: Float,
    val tempCelsius: Float,
    val isCharging: Boolean,
    val isScreenOn: Boolean
)

@Dao
interface BatteryHistoryDao {
    @Insert
    suspend fun insert(sample: BatterySampleEntity)

    @Query("SELECT * FROM battery_samples WHERE timestampMs >= :sinceMs ORDER BY timestampMs ASC")
    fun observeSince(sinceMs: Long): Flow<List<BatterySampleEntity>>

    @Query("SELECT * FROM battery_samples WHERE timestampMs >= :sinceMs ORDER BY timestampMs ASC")
    suspend fun getSince(sinceMs: Long): List<BatterySampleEntity>

    @Query("DELETE FROM battery_samples WHERE timestampMs < :olderThanMs")
    suspend fun pruneOlderThan(olderThanMs: Long)
}

@Database(entities = [BatterySampleEntity::class], version = 1, exportSchema = false)
abstract class SysPulseDatabase : RoomDatabase() {
    abstract fun batteryHistoryDao(): BatteryHistoryDao

    companion object {
        @Volatile private var instance: SysPulseDatabase? = null
        fun get(context: Context): SysPulseDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    SysPulseDatabase::class.java,
                    "syspulse.db"
                ).build().also { instance = it }
            }
    }
}
