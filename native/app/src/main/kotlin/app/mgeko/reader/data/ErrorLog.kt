package app.mgeko.reader.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class LogEntry(val at: Long, val context: String, val message: String, val count: Int = 1)

/** Failures the app otherwise hides (background sync, downloads, checks), kept for the Settings screen. */
class ErrorLog(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _entries = MutableStateFlow(runCatching { json.decodeFromString(ListSerializer(LogEntry.serializer()), file.readText()) }.getOrDefault(emptyList()))

    /** Oldest first. */
    val entries: StateFlow<List<LogEntry>> = _entries

    /** Never throws. */
    @Synchronized
    fun add(context: String, e: Throwable) {
        if (e is kotlinx.coroutines.CancellationException) return
        _entries.value = added(_entries.value, context, (e.message ?: e.javaClass.simpleName).take(MAX_MESSAGE), System.currentTimeMillis())
        save()
    }

    @Synchronized
    fun clear() {
        _entries.value = emptyList()
        save()
    }

    private fun save() {
        runCatching { file.writeText(json.encodeToString(ListSerializer(LogEntry.serializer()), _entries.value)) }
    }

    companion object {
        const val MAX_ENTRIES = 100
        const val MAX_MESSAGE = 500

        /** A failure repeating in a row is counted on its last entry instead of filling the log. */
        fun added(list: List<LogEntry>, context: String, message: String, at: Long): List<LogEntry> {
            val last = list.lastOrNull()
            return if (last != null && last.context == context && last.message == message) list.dropLast(1) + last.copy(at = at, count = last.count + 1)
            else (list + LogEntry(at, context, message)).takeLast(MAX_ENTRIES)
        }
    }
}
