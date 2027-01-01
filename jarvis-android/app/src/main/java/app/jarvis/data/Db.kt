package app.jarvis.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "conversations")
data class Conversation(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "messages",
    foreignKeys = [ForeignKey(Conversation::class, ["id"], ["conversationId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("conversationId")],
)
data class Message(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: Long,
    /** user | assistant | error */
    val role: String,
    val text: String,
    val createdAt: Long = System.currentTimeMillis(),
)

/** Catégories : PREFERENCE, INFO, PROJET, CONTACT, PERSO. */
@Entity(tableName = "memories")
data class Memory(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val category: String,
    val content: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "tasks")
data class Task(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val dueAt: Long? = null,
    val done: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
)

/** Minuteur (kind = TIMER) ou rappel (kind = REMINDER). */
@Entity(tableName = "schedules")
data class Schedule(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: String,
    val label: String,
    val triggerAt: Long,
    /** NONE, DAILY, WEEKDAYS, WEEKLY */
    val repeat: String = "NONE",
    val active: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "actions")
data class ActionLog(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val tool: String,
    val label: String,
    val result: String,
    val success: Boolean,
    val createdAt: Long = System.currentTimeMillis(),
)

@Dao
interface ConversationDao {
    @Insert suspend fun insert(c: Conversation): Long
    @Insert suspend fun insert(m: Message): Long
    @Query("SELECT * FROM conversations ORDER BY updatedAt DESC") fun all(): Flow<List<Conversation>>
    @Query("SELECT * FROM conversations ORDER BY updatedAt DESC LIMIT 1") suspend fun latest(): Conversation?
    @Query("SELECT * FROM messages WHERE conversationId = :id ORDER BY id") fun messages(id: Long): Flow<List<Message>>
    @Query("SELECT * FROM (SELECT * FROM messages WHERE conversationId = :id AND role != 'error' ORDER BY id DESC LIMIT :n) ORDER BY id")
    suspend fun recent(id: Long, n: Int): List<Message>
    @Query("UPDATE conversations SET updatedAt = :t WHERE id = :id") suspend fun touch(id: Long, t: Long = System.currentTimeMillis())
    @Query("UPDATE conversations SET title = :title WHERE id = :id") suspend fun rename(id: Long, title: String)
    @Query("DELETE FROM conversations WHERE id = :id") suspend fun delete(id: Long)
    @Query("DELETE FROM conversations") suspend fun clear()
    @Query("DELETE FROM conversations WHERE updatedAt < :before") suspend fun purge(before: Long)
    @Query("SELECT m.* FROM messages m WHERE m.text LIKE '%' || :q || '%' AND m.role != 'error' ORDER BY m.id DESC LIMIT 20")
    suspend fun search(q: String): List<Message>
}

@Dao
interface MemoryDao {
    @Insert suspend fun insert(m: Memory): Long
    @Update suspend fun update(m: Memory)
    @Delete suspend fun delete(m: Memory)
    @Query("SELECT * FROM memories ORDER BY category, updatedAt DESC") fun all(): Flow<List<Memory>>
    @Query("SELECT * FROM memories ORDER BY updatedAt DESC") suspend fun list(): List<Memory>
    @Query("SELECT * FROM memories WHERE id = :id") suspend fun get(id: Long): Memory?
    @Query("DELETE FROM memories") suspend fun clear()
}

@Dao
interface TaskDao {
    @Insert suspend fun insert(t: Task): Long
    @Update suspend fun update(t: Task)
    @Delete suspend fun delete(t: Task)
    @Query("SELECT * FROM tasks ORDER BY done, dueAt IS NULL, dueAt, id") fun all(): Flow<List<Task>>
    @Query("SELECT * FROM tasks ORDER BY done, dueAt IS NULL, dueAt, id") suspend fun list(): List<Task>
    @Query("SELECT * FROM tasks WHERE id = :id") suspend fun get(id: Long): Task?
}

@Dao
interface ScheduleDao {
    @Insert suspend fun insert(s: Schedule): Long
    @Update suspend fun update(s: Schedule)
    @Query("SELECT * FROM schedules WHERE active = 1 ORDER BY triggerAt") fun active(): Flow<List<Schedule>>
    @Query("SELECT * FROM schedules WHERE active = 1 ORDER BY triggerAt") suspend fun listActive(): List<Schedule>
    @Query("SELECT * FROM schedules WHERE id = :id") suspend fun get(id: Long): Schedule?
    @Query("DELETE FROM schedules WHERE active = 0 AND triggerAt < :before") suspend fun purge(before: Long)
}

@Dao
interface ActionDao {
    @Insert suspend fun insert(a: ActionLog): Long
    @Query("SELECT * FROM actions ORDER BY id DESC LIMIT 300") fun all(): Flow<List<ActionLog>>
    @Query("SELECT * FROM actions WHERE createdAt > :since ORDER BY id DESC LIMIT :n") suspend fun recent(since: Long, n: Int): List<ActionLog>
    @Query("DELETE FROM actions") suspend fun clear()
    @Query("DELETE FROM actions WHERE createdAt < :before") suspend fun purge(before: Long)
}

@Database(
    entities = [Conversation::class, Message::class, Memory::class, Task::class, Schedule::class, ActionLog::class],
    version = 1,
)
abstract class JarvisDb : RoomDatabase() {
    abstract fun conversations(): ConversationDao
    abstract fun memories(): MemoryDao
    abstract fun tasks(): TaskDao
    abstract fun schedules(): ScheduleDao
    abstract fun actions(): ActionDao

    companion object {
        fun open(context: Context) = Room.databaseBuilder(context, JarvisDb::class.java, "jarvis.db").build()
    }
}
