package com.example.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Dao
interface SavedSampleDao {
    @Query("SELECT * FROM saved_voice_samples WHERE userId = :userId ORDER BY createdAtMs DESC")
    fun observeByUser(userId: String): Flow<List<SavedSampleEntity>>

    @Query("SELECT * FROM saved_voice_samples WHERE userId = :userId AND voiceId = :voiceId LIMIT 1")
    suspend fun getByVoiceId(userId: String, voiceId: String): SavedSampleEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: SavedSampleEntity)

    @Query("DELETE FROM saved_voice_samples WHERE userId = :userId")
    suspend fun clearUserSamples(userId: String)

    @Query("DELETE FROM saved_voice_samples")
    suspend fun clearAllSamples()
}

@Dao
interface SpeechHistoryDao {
    @Query("SELECT * FROM speech_history WHERE userId = :userId ORDER BY createdAtMs DESC")
    fun observeByUser(userId: String): Flow<List<SpeechHistoryEntity>>

    @Query("SELECT * FROM speech_history WHERE userId = :userId AND id = :id LIMIT 1")
    suspend fun getById(userId: String, id: String): SpeechHistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: SpeechHistoryEntity)

    @Query("DELETE FROM speech_history WHERE userId = :userId AND id = :id")
    suspend fun deleteById(userId: String, id: String)

    @Query("DELETE FROM speech_history WHERE userId = :userId")
    suspend fun clearUserHistory(userId: String)
}

@Dao
interface ClonedVoiceDao {
    @Query("SELECT * FROM cloned_voices WHERE userId = :userId OR userId = 'demo_local_user' ORDER BY createdAtMs DESC")
    fun observeByUser(userId: String): Flow<List<ClonedVoiceEntity>>

    @Query("SELECT * FROM cloned_voices WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ClonedVoiceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ClonedVoiceEntity)

    @Query("UPDATE cloned_voices SET name = :newName WHERE id = :id")
    suspend fun renameById(id: String, newName: String)

    @Query("DELETE FROM cloned_voices WHERE id = :id")
    suspend fun deleteByIdAnyUser(id: String)

    @Query("DELETE FROM cloned_voices WHERE userId = :userId AND id = :id")
    suspend fun deleteById(userId: String, id: String)
}

@Dao
interface GeneratedSfxDao {
    @Query("SELECT * FROM generated_sfx WHERE userId = :userId ORDER BY createdAtMs DESC")
    fun observeByUser(userId: String): Flow<List<GeneratedSfxEntity>>

    @Query("SELECT * FROM generated_sfx WHERE userId = :userId AND id = :id LIMIT 1")
    suspend fun getById(userId: String, id: String): GeneratedSfxEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: GeneratedSfxEntity)

    @Query("DELETE FROM generated_sfx WHERE userId = :userId AND id = :id")
    suspend fun deleteById(userId: String, id: String)

    @Query("DELETE FROM generated_sfx WHERE userId = :userId")
    suspend fun clearByUser(userId: String)
}

@Dao
interface DesignedVoiceDao {
    @Query("SELECT * FROM designed_voices WHERE userId = :userId ORDER BY createdAtMs DESC")
    fun observeByUser(userId: String): Flow<List<DesignedVoiceEntity>>

    @Query("SELECT * FROM designed_voices WHERE userId = :userId AND id = :id LIMIT 1")
    suspend fun getById(userId: String, id: String): DesignedVoiceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: DesignedVoiceEntity)

    @Query("DELETE FROM designed_voices WHERE userId = :userId AND id = :id")
    suspend fun deleteById(userId: String, id: String)
}

@Dao
interface LongFormProjectDao {
    @Query("SELECT * FROM long_form_projects WHERE userId = :userId ORDER BY updatedAtMs DESC")
    fun observeByUser(userId: String): Flow<List<LongFormProjectEntity>>

    @Query("SELECT * FROM long_form_projects WHERE userId = :userId AND id = :id LIMIT 1")
    suspend fun getById(userId: String, id: String): LongFormProjectEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: LongFormProjectEntity)

    @Query("DELETE FROM long_form_projects WHERE userId = :userId AND id = :id")
    suspend fun deleteById(userId: String, id: String)

    @Query("DELETE FROM long_form_projects WHERE userId = :userId")
    suspend fun clearByUser(userId: String)
}

@Database(
    entities = [
        SavedSampleEntity::class,
        SpeechHistoryEntity::class,
        ClonedVoiceEntity::class,
        GeneratedSfxEntity::class,
        DesignedVoiceEntity::class,
        LongFormProjectEntity::class,
    ],
    version = 3,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun savedSampleDao(): SavedSampleDao
    abstract fun speechHistoryDao(): SpeechHistoryDao
    abstract fun clonedVoiceDao(): ClonedVoiceDao
    abstract fun generatedSfxDao(): GeneratedSfxDao
    abstract fun designedVoiceDao(): DesignedVoiceDao
    abstract fun longFormProjectDao(): LongFormProjectDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `cloned_voices` (
                        `id` TEXT NOT NULL,
                        `userId` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `spacePresetId` TEXT NOT NULL,
                        `customSpaceUrl` TEXT NOT NULL,
                        `languageCode` TEXT NOT NULL,
                        `sampleFilePath` TEXT NOT NULL,
                        `sampleDurationSec` REAL NOT NULL,
                        `sampleRmsDb` REAL NOT NULL,
                        `sampleQualityStatus` TEXT NOT NULL,
                        `lastOutputFilePath` TEXT,
                        `lastSynthesizedText` TEXT NOT NULL,
                        `createdAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `generated_sfx` (
                        `id` TEXT NOT NULL,
                        `userId` TEXT NOT NULL,
                        `prompt` TEXT NOT NULL,
                        `durationSec` REAL NOT NULL,
                        `spaceLabel` TEXT NOT NULL,
                        `variationIndex` INTEGER NOT NULL,
                        `seed` INTEGER NOT NULL,
                        `localFilePath` TEXT NOT NULL,
                        `createdAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `designed_voices` (
                        `id` TEXT NOT NULL,
                        `userId` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `ageGroup` TEXT NOT NULL,
                        `genderLabel` TEXT NOT NULL,
                        `accentTag` TEXT NOT NULL,
                        `styleTag` TEXT NOT NULL,
                        `promptDescription` TEXT NOT NULL,
                        `prebuiltVoiceName` TEXT NOT NULL,
                        `languageCode` TEXT,
                        `styleInstruction` TEXT NOT NULL,
                        `sampleText` TEXT NOT NULL,
                        `bassGainDb` REAL NOT NULL,
                        `clarityGainDb` REAL NOT NULL,
                        `sampleWavPath` TEXT NOT NULL,
                        `createdAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `long_form_projects` (
                        `id` TEXT NOT NULL,
                        `userId` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `rawScript` TEXT NOT NULL,
                        `paragraphsJson` TEXT NOT NULL,
                        `mergedAudioPath` TEXT,
                        `mergedDurationMs` INTEGER NOT NULL,
                        `updatedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
            }
        }

        @Volatile
        private var instance: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "voxstudio_cache.db",
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
