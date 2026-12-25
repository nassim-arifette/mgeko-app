package app.mgeko.reader.data

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

@Serializable
@Entity(tableName = "library")
data class LibraryEntry(
    @PrimaryKey val slug: String,
    val title: String,
    val cover: String,
    val addedAt: Long = 0,
    val chapterCount: Int = 0,
    val latestChapter: String? = null,
    /** Id of the newest chapter, to tell whether it has been read. */
    val latestId: String? = null,
    /** Release time of the latest chapter (epoch ms). */
    val latestAt: Long? = null,
    /** Site-wide id of the latest chapter; grows with upload time, so it orders series by update. */
    val latestOrder: Long? = null,
    val checkedAt: Long? = null,
    /** True once the series is known to be bookmarked on the mgeko account. */
    val remote: Boolean? = null,
    /** Site rating out of 5, from the series page. */
    val rating: Double? = null,
)

@Serializable
@Entity(tableName = "history")
data class HistoryEntry(
    @PrimaryKey val slug: String,
    val title: String,
    val cover: String,
    val chapterId: String,
    val chapterName: String,
    val page: Int = 0,
    val pageCount: Int = 0,
    val updatedAt: Long = 0,
)

@Entity(tableName = "read", primaryKeys = ["slug", "chapterId"])
data class ReadChapter(val slug: String, val chapterId: String)

/** A read/unread change waiting to be sent to the account. */
@Entity(tableName = "pending_viewed", primaryKeys = ["slug", "chapterId"])
data class PendingViewed(val slug: String, val chapterId: String, val read: Boolean)

@Entity(tableName = "http_cache")
data class HttpCacheEntry(@PrimaryKey val path: String, val at: Long, val body: String)

@Entity(tableName = "downloads")
data class Download(
    @PrimaryKey val chapterId: String,
    val mangaSlug: String,
    val mangaTitle: String,
    val cover: String,
    val name: String,
    val pageCount: Int = 0,
    val donePages: Int = 0,
    val bytes: Long = 0,
    /** One of the `STATE_` constants. */
    val state: Int = STATE_QUEUED,
    val error: String? = null,
    @ColumnInfo(index = true) val createdAt: Long = 0,
) {
    companion object {
        const val STATE_QUEUED = 0
        const val STATE_RUNNING = 1
        const val STATE_DONE = 2
        const val STATE_FAILED = 3
    }
}

@Dao
interface LibraryDao {
    @Query("SELECT * FROM library") fun watch(): Flow<List<LibraryEntry>>
    @Query("SELECT * FROM library") suspend fun all(): List<LibraryEntry>
    @Query("SELECT * FROM library WHERE slug = :slug") suspend fun get(slug: String): LibraryEntry?
    @Query("SELECT EXISTS(SELECT 1 FROM library WHERE slug = :slug)") fun watchIsFavorite(slug: String): Flow<Boolean>
    @Query("SELECT slug FROM library") suspend fun slugs(): List<String>
    @Query("UPDATE library SET rating = :rating WHERE slug = :slug AND rating IS NULL") suspend fun setRating(slug: String, rating: Double)
    @Upsert suspend fun put(e: LibraryEntry)
    @Upsert suspend fun putAll(e: List<LibraryEntry>)
    @Query("DELETE FROM library WHERE slug = :slug") suspend fun remove(slug: String)
}

@Dao
interface HistoryDao {
    @Query("SELECT * FROM history ORDER BY updatedAt DESC") fun watch(): Flow<List<HistoryEntry>>
    @Query("SELECT * FROM history ORDER BY updatedAt DESC") suspend fun all(): List<HistoryEntry>
    @Query("SELECT * FROM history WHERE slug = :slug") fun watchFor(slug: String): Flow<HistoryEntry?>
    @Query("SELECT * FROM history WHERE slug = :slug") suspend fun get(slug: String): HistoryEntry?
    @Upsert suspend fun put(e: HistoryEntry)
    @Upsert suspend fun putAll(e: List<HistoryEntry>)
    @Query("DELETE FROM history WHERE slug = :slug") suspend fun remove(slug: String)
    @Query("DELETE FROM history") suspend fun clear()
}

data class MostRead(val slug: String, val title: String, val chapters: Int)

data class ReadingTotals(val chapters: Int, val series: Int, val saved: Int, val offline: Int, val newSeries: Int)

@Dao
interface ReadDao {
    @Query("""
        SELECT COUNT(*) AS chapters, COUNT(DISTINCT slug) AS series,
          (SELECT COUNT(*) FROM library) AS saved,
          (SELECT COUNT(*) FROM downloads WHERE state = ${Download.STATE_DONE}) AS offline,
          (SELECT COUNT(*) FROM library l WHERE l.latestId IS NOT NULL AND NOT EXISTS
            (SELECT 1 FROM read r WHERE r.slug = l.slug AND r.chapterId = l.latestId)) AS newSeries
        FROM read
    """)
    fun watchTotals(): Flow<ReadingTotals>

    @Query("""
        SELECT r.slug AS slug, COALESCE(l.title, h.title, r.slug) AS title, COUNT(*) AS chapters
        FROM read r LEFT JOIN library l ON r.slug = l.slug LEFT JOIN history h ON r.slug = h.slug
        WHERE l.slug IS NOT NULL OR h.slug IS NOT NULL
        GROUP BY r.slug ORDER BY chapters DESC, title COLLATE NOCASE, r.slug LIMIT 3
    """)
    fun watchMostRead(): Flow<List<MostRead>>

    @Query("SELECT DISTINCT mangaSlug FROM downloads WHERE state = ${Download.STATE_DONE}")
    fun watchOfflineSeries(): Flow<List<String>>

    @Query("SELECT chapterId FROM read WHERE slug = :slug") fun watch(slug: String): Flow<List<String>>
    @Query("SELECT chapterId FROM read WHERE slug = :slug") suspend fun of(slug: String): List<String>
    @Query("SELECT * FROM read") suspend fun all(): List<ReadChapter>
    @Query("SELECT * FROM read") fun watchAll(): Flow<List<ReadChapter>>
    /** The latest chapters of library series that are read: all the "New" badges need. */
    @Query("SELECT r.chapterId FROM read r JOIN library l ON l.slug = r.slug AND l.latestId = r.chapterId") fun watchLatestRead(): Flow<List<String>>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun add(e: List<ReadChapter>)
    @Query("DELETE FROM read WHERE slug = :slug AND chapterId IN (:ids)") suspend fun remove(slug: String, ids: List<String>)

    @Query("SELECT * FROM pending_viewed") suspend fun pending(): List<PendingViewed>
    @Upsert suspend fun putPending(e: List<PendingViewed>)
    @Query("DELETE FROM pending_viewed WHERE slug = :slug AND chapterId = :chapterId") suspend fun removePending(slug: String, chapterId: String)
}

@Dao
interface HttpCacheDao {
    @Query("SELECT * FROM http_cache WHERE path = :path") suspend fun get(path: String): HttpCacheEntry?
    @Upsert suspend fun put(e: HttpCacheEntry)
    @Query("DELETE FROM http_cache WHERE path LIKE :prefix || '%'") suspend fun removePrefix(prefix: String)
    @Query("DELETE FROM http_cache WHERE path NOT IN (SELECT path FROM http_cache ORDER BY at DESC LIMIT :keep)") suspend fun trim(keep: Int)
}

@Dao
interface DownloadDao {
    @Query("SELECT * FROM downloads ORDER BY createdAt") fun watch(): Flow<List<Download>>
    @Query("SELECT * FROM downloads WHERE mangaSlug = :slug") fun watchFor(slug: String): Flow<List<Download>>
    @Query("SELECT * FROM downloads WHERE chapterId = :id") suspend fun get(id: String): Download?
    @Query("SELECT * FROM downloads WHERE state = ${Download.STATE_QUEUED} ORDER BY createdAt LIMIT 1") suspend fun next(): Download?
    @Upsert suspend fun put(e: Download)
    @Query("UPDATE downloads SET state = ${Download.STATE_QUEUED}, error = NULL WHERE state IN (${Download.STATE_RUNNING}, ${Download.STATE_FAILED})") suspend fun requeue()
    @Query("DELETE FROM downloads WHERE chapterId = :id") suspend fun remove(id: String)
    @Query("UPDATE downloads SET state = ${Download.STATE_QUEUED} WHERE state = ${Download.STATE_RUNNING}") suspend fun requeueRunning()
    @Query("UPDATE downloads SET donePages = :done, pageCount = :total WHERE chapterId = :id") suspend fun progress(id: String, done: Int, total: Int)
}

@Database(
    entities = [LibraryEntry::class, HistoryEntry::class, ReadChapter::class, PendingViewed::class, HttpCacheEntry::class, Download::class],
    version = 2,
)
abstract class Db : RoomDatabase() {
    abstract fun library(): LibraryDao
    abstract fun history(): HistoryDao
    abstract fun read(): ReadDao
    abstract fun httpCache(): HttpCacheDao
    abstract fun downloads(): DownloadDao

    companion object {
        private val ADD_RATING = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) = db.execSQL("ALTER TABLE library ADD COLUMN rating REAL")
        }

        fun open(context: Context): Db = Room.databaseBuilder(context, Db::class.java, "mgeko.db").addMigrations(ADD_RATING).build()
    }
}
