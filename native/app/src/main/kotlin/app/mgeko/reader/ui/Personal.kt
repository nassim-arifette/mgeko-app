package app.mgeko.reader.ui

import androidx.compose.foundation.clickable
import app.mgeko.reader.site.ShelfProgress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mgeko.reader.App
import app.mgeko.reader.data.HistoryEntry
import app.mgeko.reader.data.LibraryEntry

@Composable
internal fun LibraryBook(
    book: LibraryEntry, history: HistoryEntry?, progress: ShelfProgress?, isNew: Boolean, offline: Boolean,
    details: () -> Unit, read: (String, Int, String) -> Unit,
) {
    Row(Modifier.fillMaxWidth().clickable(onClick = details), verticalAlignment = Alignment.CenterVertically) {
        Cover(book.cover, Modifier.width(78.dp))
        Column(Modifier.weight(1f).padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(book.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
            val facts = listOfNotNull(stars(book.rating), if (offline) "Offline" else null,
                progress?.status ?: if (book.remote == true) "Bookmarked" else null)
            if (facts.isNotEmpty()) Text(facts.joinToString("  ·  "), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            val latest = listOfNotNull(if (isNew) "New" else null, book.latestChapter, book.latestAt?.let(::timeAgo))
            if (latest.isNotEmpty()) Text(latest.joinToString("  ·  "), style = MaterialTheme.typography.bodySmall,
                color = if (isNew) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            if (progress != null) {
                Text("${progress.read} read · ${progress.unread} unread", style = MaterialTheme.typography.bodySmall)
            }
            if (history != null) {
                val count = history.pageCount
                if (count > 0) LinearProgressIndicator(
                    progress = { ((history.page + 1f) / count).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().padding(top = 5.dp),
                )
                TextButton({ read(history.chapterId, history.page, book.cover) }, contentPadding = PaddingValues(0.dp)) {
                    Text("Resume · ${history.chapterName}" + if (count > 0) " · p. ${history.page + 1}/$count" else "",
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            } else if (progress?.next != null && progress.status != "Completed") {
                TextButton({ read(progress.next, 0, book.cover) }, contentPadding = PaddingValues(0.dp)) {
                    Text(if (progress.read == 0) "Start reading" else "Continue · Ch. ${progress.start}")
                }
            } else if (book.latestId != null) {
                TextButton({ read(book.latestId, 0, book.cover) }, contentPadding = PaddingValues(0.dp)) { Text("Read latest") }
            }
        }
    }
}
