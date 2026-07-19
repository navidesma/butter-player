package ir.navid.lightplayer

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

@Database(entities = [PlaybackProgress::class], version = 1, exportSchema = false)
abstract class PlaybackDatabase : RoomDatabase() {
    abstract fun playbackProgressDao(): PlaybackProgressDao

    companion object {
        @Volatile
        private var instance: PlaybackDatabase? = null

        fun get(context: Context): PlaybackDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                PlaybackDatabase::class.java,
                "light-player.db",
            ).build().also { instance = it }
        }
    }
}

class PlaybackProgressRepository(context: Context) {
    private val dao = PlaybackDatabase.get(context).playbackProgressDao()

    suspend fun find(uri: String): PlaybackProgress? = dao.find(uri)

    suspend fun save(progress: PlaybackProgress) = dao.upsert(progress)

    suspend fun all(): List<PlaybackProgress> = dao.all()

}
