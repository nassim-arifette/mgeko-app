package app.mgeko.reader.ui

import androidx.compose.foundation.clickable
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
private fun Metrics(title: String, values: List<Pair<String, String>>, footer: String? = null) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 10.dp),
        shape = RoundedCornerShape(18.dp), color = colors.surfaceContainerHigh) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            for (pair in values.chunked(2)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for ((name, value) in pair) Column(Modifier.weight(1f)) {
                        Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = colors.primary)
                        Text(name, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                }
            }
            if (footer != null) Text(footer, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
internal fun ProfileStats(app: App, signedIn: Boolean, onManga: (String) -> Unit) {
    val account by app.profile.collectAsState()
    val totals by remember(app) { app.db.read().watchTotals() }.collectAsState(null)
    val leaders by remember(app) { app.db.read().watchMostRead() }.collectAsState(emptyList())
    val stats = account?.stats.orEmpty()
    if (signedIn && stats.isNotEmpty()) Metrics("Mgeko account", stats.toList())
    totals?.let { t ->
        Metrics("Reading on this device", listOf(
            "Chapters marked read" to t.chapters.toString(),
            "Series with read chapters" to t.series.toString(),
            "Library series" to t.saved.toString(),
            "Offline chapters" to t.offline.toString(),
        ), "${t.newSeries} of ${t.saved} library series have an unread latest chapter. Includes synced and imported records.")
    }
    if (leaders.isNotEmpty()) {
        Surface(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 10.dp),
            shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.padding(vertical = 10.dp)) {
                Text("Most read in library and history", Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                leaders.forEachIndexed { index, series ->
                    Row(Modifier.fillMaxWidth().clickable { onManga(series.slug) }.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("#${index + 1}", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                        Text(series.title, Modifier.weight(1f).padding(horizontal = 12.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(if (series.chapters == 1) "1 chapter" else "${series.chapters} chapters", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
internal fun LibraryBook(
    book: LibraryEntry, history: HistoryEntry?, isNew: Boolean, offline: Boolean,
    details: () -> Unit, read: (String, Int, String) -> Unit,
) {
    Row(Modifier.fillMaxWidth().clickable(onClick = details), verticalAlignment = Alignment.CenterVertically) {
        Cover(book.cover, Modifier.width(78.dp))
        Column(Modifier.weight(1f).padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(book.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
            val facts = listOfNotNull(stars(book.rating), if (offline) "Offline" else null,
                if (book.remote == true) "Bookmarked" else null)
            if (facts.isNotEmpty()) Text(facts.joinToString("  ·  "), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            val latest = listOfNotNull(if (isNew) "New" else null, book.latestChapter, book.latestAt?.let(::timeAgo))
            if (latest.isNotEmpty()) Text(latest.joinToString("  ·  "), style = MaterialTheme.typography.bodySmall,
                color = if (isNew) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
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
            } else if (book.latestId != null) {
                TextButton({ read(book.latestId, 0, book.cover) }, contentPadding = PaddingValues(0.dp)) { Text("Read latest") }
            }
        }
    }
}
