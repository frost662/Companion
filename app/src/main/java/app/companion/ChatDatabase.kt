package app.companion

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

const val ROLE_USER = "user"
const val ROLE_COMPANION = "companion"

/** One chat message. characterId 0 is the default companion's chat. */
@Entity(tableName = "messages")
data class ChatMessage(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val role: String,
    val text: String,
    val createdAt: Long = System.currentTimeMillis(),
    val characterId: Long = 0,
    @ColumnInfo(defaultValue = "0") val favorite: Boolean = false,
)

@Dao
interface ChatDao {
    @Query("SELECT * FROM messages WHERE characterId = :chatId ORDER BY id ASC")
    fun observe(chatId: Long): Flow<List<ChatMessage>>

    /** Newest first. */
    @Query("SELECT * FROM messages WHERE characterId = :chatId ORDER BY id DESC LIMIT :limit")
    suspend fun latest(chatId: Long, limit: Int): List<ChatMessage>

    @Query("SELECT COUNT(*) FROM messages WHERE characterId = :chatId")
    suspend fun count(chatId: Long): Int

    @Insert
    suspend fun insert(message: ChatMessage): Long

    @Query("UPDATE messages SET text = :text WHERE id = :id")
    suspend fun updateText(id: Long, text: String)

    @Query("UPDATE messages SET favorite = :favorite WHERE id = :id")
    suspend fun setFavorite(id: Long, favorite: Boolean)

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM messages WHERE characterId = :chatId")
    suspend fun deleteChat(chatId: Long)
}

@Database(entities = [ChatMessage::class], version = 3, exportSchema = false)
abstract class ChatDatabase : RoomDatabase() {
    abstract fun chatDao(): ChatDao

    companion object {
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Existing messages belong to the default companion (id 0).
                db.execSQL("ALTER TABLE messages ADD COLUMN characterId INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE messages ADD COLUMN favorite INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun create(context: Context): ChatDatabase =
            Room.databaseBuilder(context, ChatDatabase::class.java, "companion.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                .build()
    }
}
