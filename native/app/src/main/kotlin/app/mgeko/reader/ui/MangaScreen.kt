package app.mgeko.reader.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mgeko.reader.App
import app.mgeko.reader.data.Download
import app.mgeko.reader.site.MangaDetail
import kotlinx.coroutines.launch

@Composable
fun MangaScreen(app: App, slug: String, onRead: (String, Int, String) -> Unit) {
    var state by remember(slug) { mutableStateOf<Load<MangaDetail>>(Load.Busy) }
    var attempt by remember { mutableIntStateOf(0) }
    var refreshing by remember { mutableStateOf(false) }
    val favorite by app.db.library().watchIsFavorite(slug).collectAsState(false)
    val read by app.db.read().watch(slug).collectAsState(emptyList())
    val last by app.db.history().watchFor(slug).collectAsState(null)
    val scope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf(false) }
    val downloads by app.db.downloads().watchFor(slug).collectAsState(emptyList())

    LaunchedEffect(slug, attempt) {
        state = try {
            Load.Ok(app.site.manga(slug, fresh = attempt > 0).also { app.repo.seen(it) })
        } catch (e: Exception) {
            if (state is Load.Ok) state else Load.Failed(e.message ?: "Could not load the series.")
        }
        refreshing = false
    }
    LoadBox(state, { state = Load.Busy; attempt++ }) { d ->
        val readIds = remember(read) { read.toHashSet() }
        val saved = remember(downloads) { downloads.associateBy { it.chapterId } }
        PullToRefreshBox(refreshing, { refreshing = true; attempt++ }) {
            LazyColumn(Modifier.fillMaxSize()) {
                item {
                    Row(Modifier.padding(12.dp)) {
                        Cover(d.cover, Modifier.width(120.dp))
                        Column(Modifier.padding(start = 14.dp)) {
                            Text(d.title, fontWeight = FontWeight.SemiBold, fontSize = 19.sp, lineHeight = 23.sp)
                            if (d.author.isNotEmpty()) Text(d.author, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                            Text(
                                listOfNotNull(d.rating?.let { "★ $it" + (d.ratingCount?.let { n -> " ($n)" } ?: "") }, d.status.ifEmpty { null }, d.views.ifEmpty { null }?.let { "$it views" }).joinToString(" · "),
                                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp),
                            )
                            Text(d.genres.joinToString(", "), fontSize = 12.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                        }
                    }
                }
                item {
                    Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        val resume = last
                        val first = d.chapters.lastOrNull()
                        Button(onClick = { if (resume != null) onRead(resume.chapterId, resume.page, d.cover) else first?.let { onRead(it.id, 0, d.cover) } }, enabled = resume != null || first != null, modifier = Modifier.weight(1f)) {
                            Text(if (resume != null) "Continue ${resume.chapterName}" else "Start reading", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(onClick = { scope.launch { app.repo.setFavorite(d, !favorite) } }) { Text(if (favorite) "Bookmarked" else "Bookmark") }
                    }
                }
                if (d.summary.isNotEmpty()) item {
                    Text(d.summary, maxLines = if (expanded) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, modifier = Modifier.clickable { expanded = !expanded }.padding(12.dp))
                }
                item { Text("${d.chapters.size} chapters", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 12.dp, top = 8.dp, bottom = 4.dp)) }
                // Lazy: only the visible rows of a 900-chapter series are composed.
                items(d.chapters, key = { it.id }) { c ->
                    val seen = c.id in readIds
                    Row(Modifier.fillMaxWidth().clickable { onRead(c.id, 0, d.cover) }.padding(horizontal = 12.dp, vertical = 12.dp)) {
                        Text(c.name, Modifier.weight(1f), color = if (seen) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(c.ago.ifEmpty { c.date }, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        val dl = saved[c.id]
                        Text(
                            when (dl?.state) {
                                null -> "Save"
                                Download.STATE_DONE -> "Saved"
                                Download.STATE_FAILED -> "Failed"
                                Download.STATE_RUNNING -> if (dl.pageCount > 0) "${dl.donePages}/${dl.pageCount}" else "…"
                                else -> "Queued"
                            },
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 12.dp).clickable {
                                scope.launch {
                                    when (dl?.state) {
                                        null -> app.downloads.enqueue(d, listOf(c.id))
                                        Download.STATE_FAILED -> app.downloads.retry()
                                        else -> app.downloads.remove(c.id)
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}
