package app.mgeko.reader.ui

import app.mgeko.reader.data.HistoryEntry
import app.mgeko.reader.data.LibraryEntry

internal fun librarySelection(
    entries: List<LibraryEntry>, query: String, read: Set<String>, sort: String, filter: String,
    history: Map<String, HistoryEntry>, offline: Set<String>,
    shelf: Map<String, app.mgeko.reader.site.ShelfProgress> = emptyMap(), group: String = "All",
    folder: String? = null,
): List<LibraryEntry> {
    val term = query.trim()
    return entries.filter { e ->
        val item = shelf[e.slug]
        e.title.contains(term, ignoreCase = true) && (group == "All" || item?.status == group) &&
            (folder == null || item?.folders?.contains(folder) == true) && when (filter) {
            "Caught up" -> item?.unread == 0
            "Not started" -> item?.read == 0 && item.unread > 0
            "10+ unread" -> (item?.unread ?: 0) >= 10
            "New" -> e.latestId != null && e.latestId !in read
            "Latest read" -> e.latestId != null && e.latestId in read
            "Continue" -> e.slug in history || (item?.status == "Reading" && item.next != null)
            "Bookmarks" -> e.remote == true
            "Offline" -> e.slug in offline
            else -> true
        }
    }.sortedWith(
        when (sort) {
            "az" -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.title }
            "recent" -> compareByDescending<LibraryEntry> { history[it.slug]?.updatedAt ?: 0L }.thenByDescending { shelf[it.slug]?.recent ?: 0L }
            "most" -> compareByDescending { shelf[it.slug]?.unread ?: -1 }
            "added" -> compareByDescending { it.addedAt }
            "updated" -> compareByDescending { it.latestAt ?: 0L }
            else -> compareByDescending<LibraryEntry> { it.latestId != null && it.latestId !in read }
                .thenByDescending { it.latestAt ?: 0L }
        },
    )
}
