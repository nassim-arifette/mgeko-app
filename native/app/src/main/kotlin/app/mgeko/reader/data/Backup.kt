package app.mgeko.reader.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The version-1 backup file, shared with the previous (Capacitor) app so its backups import here. */
@Serializable
data class BackupFile(
    val version: Int = 0,
    val library: Map<String, LibraryEntry> = emptyMap(),
    val history: Map<String, HistoryEntry> = emptyMap(),
    val read: Map<String, List<String>> = emptyMap(),
    val settings: Settings? = null,
    val pendingViewed: Map<String, Map<String, Boolean>> = emptyMap(),
)

class Backup(private val db: Db, private val prefs: Prefs) {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; explicitNulls = false }

    suspend fun export(): String = json.encodeToString(
        BackupFile.serializer(),
        BackupFile(
            version = 1,
            library = db.library().all().associateBy { it.slug },
            // The file counts pages from 1, as the previous app did; the database counts from 0.
            history = db.history().all().associateBy({ it.slug }, { it.copy(page = it.page + 1) }),
            read = db.read().all().groupBy({ it.slug }, { it.chapterId }),
            settings = prefs.settings.value,
            pendingViewed = db.read().pending().groupBy { it.slug }.mapValues { (_, v) -> v.associate { it.chapterId to it.read } },
        ),
    )

    /** Merges a backup into this device; returns the number of series it held. */
    suspend fun import(text: String): Int {
        val b = runCatching { json.decodeFromString(BackupFile.serializer(), text) }.getOrNull()
        if (b == null || b.version != 1) throw IllegalArgumentException("This is not a Mgeko backup file.")
        // Markers still waiting on this device win over the backup's.
        val waiting = db.read().pending()
        db.library().putAll(b.library.values.toList())
        db.history().putAll(b.history.values.map { it.copy(page = (it.page - 1).coerceAtLeast(0)) })
        db.read().add(b.read.flatMap { (slug, ids) -> ids.map { ReadChapter(slug, it) } })
        db.read().putPending(b.pendingViewed.flatMap { (slug, m) -> m.map { (id, read) -> PendingViewed(slug, id, read) } })
        db.read().putPending(waiting)
        b.settings?.let { s -> prefs.update { s } }
        return b.library.size
    }
}
