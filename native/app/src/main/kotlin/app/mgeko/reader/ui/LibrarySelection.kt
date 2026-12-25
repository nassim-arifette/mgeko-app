package app.mgeko.reader.ui

import app.mgeko.reader.data.HistoryEntry
import app.mgeko.reader.data.LibraryEntry

internal fun librarySelection(
    entries: List<LibraryEntry>, query: String, read: Set<String>, sort: String, filter: String,
    history: Map<String, HistoryEntry>, offline: Set<String>,
): List<LibraryEntry> {
    val term = query.trim()
    return entries.filter { e ->
        e.title.contains(term, ignoreCase = true) && when (filter) {
            "New" -> e.latestId != null && e.latestId !in read
            "Latest read" -> e.latestId != null && e.latestId in read
            "Continue" -> e.slug in history
            "Bookmarks" -> e.remote == true
            "Offline" -> e.slug in offline
            else -> true
        }
    }.sortedWith(
        when (sort) {
            "az" -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.title }
            "recent" -> compareByDescending { history[it.slug]?.updatedAt ?: 0L }
            "added" -> compareByDescending { it.addedAt }
            "updated" -> compareByDescending { it.latestAt ?: 0L }
            else -> compareByDescending<LibraryEntry> { it.latestId != null && it.latestId !in read }
                .thenByDescending { it.latestAt ?: 0L }
        },
    )
}
