package ir.navid.butterplayer

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Entity(tableName = "playback_progress")
data class PlaybackProgress(
    @PrimaryKey val uri: String,
    val displayName: String,
    val positionMs: Long,
    val durationMs: Long,
    val lastPlayedAtEpochMs: Long,
)

@Dao
interface PlaybackProgressDao {
    @Query("SELECT * FROM playback_progress WHERE uri = :uri")
    suspend fun find(uri: String): PlaybackProgress?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(progress: PlaybackProgress)

    @Query("SELECT * FROM playback_progress ORDER BY lastPlayedAtEpochMs DESC")
    suspend fun all(): List<PlaybackProgress>

}

@Entity(tableName = "track_preferences")
data class TrackPreferences(
    @PrimaryKey val uri: String,
    val audioTrackKey: String?,
    val subtitleTrackKey: String?,
    val subtitlesDisabled: Boolean,
    val externalSubtitleUri: String?,
    val externalSubtitleName: String?,
)

@Dao
interface TrackPreferencesDao {
    @Query("SELECT * FROM track_preferences WHERE uri = :uri")
    suspend fun find(uri: String): TrackPreferences?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(preferences: TrackPreferences)
}

@Database(entities = [PlaybackProgress::class, TrackPreferences::class], version = 2, exportSchema = false)
abstract class PlaybackDatabase : RoomDatabase() {
    abstract fun playbackProgressDao(): PlaybackProgressDao
    abstract fun trackPreferencesDao(): TrackPreferencesDao

    companion object {
        @Volatile
        private var instance: PlaybackDatabase? = null

        fun get(context: Context): PlaybackDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                PlaybackDatabase::class.java,
                "butter-player.db",
            ).addMigrations(MIGRATION_1_2).build().also { instance = it }
        }

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS track_preferences (
                        uri TEXT NOT NULL,
                        audioTrackKey TEXT,
                        subtitleTrackKey TEXT,
                        subtitlesDisabled INTEGER NOT NULL,
                        externalSubtitleUri TEXT,
                        externalSubtitleName TEXT,
                        PRIMARY KEY(uri)
                    )
                    """.trimIndent(),
                )
            }
        }
    }
}

class PlaybackProgressRepository(context: Context) {
    private val dao = PlaybackDatabase.get(context).playbackProgressDao()

    suspend fun find(uri: String): PlaybackProgress? = dao.find(uri)

    suspend fun save(progress: PlaybackProgress) = dao.upsert(progress)

    suspend fun all(): List<PlaybackProgress> = dao.all()

}

class TrackPreferencesRepository(context: Context) {
    private val dao = PlaybackDatabase.get(context).trackPreferencesDao()

    suspend fun find(uri: String): TrackPreferences? = dao.find(uri)

    suspend fun save(preferences: TrackPreferences) = dao.upsert(preferences)
}
