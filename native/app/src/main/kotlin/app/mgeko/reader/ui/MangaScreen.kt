package app.mgeko.reader.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import app.mgeko.reader.site.MangaCard
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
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
fun MangaScreen(app: App, slug: String, onRead: (String, Int, String) -> Unit, onComments: (String) -> Unit = {}, onManga: (String) -> Unit = {}) {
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
            if (state is Load.Ok) state else Load.Failed(errorText(e, "Could not load the series."))
        }
        refreshing = false
    }
    var note by remember { mutableStateOf<String?>(null) }
    var rating by remember { mutableStateOf(false) }
    var similar by remember { mutableStateOf<List<MangaCard>>(emptyList()) }
    val detail = (state as? Load.Ok)?.value
    LaunchedEffect(detail?.slug) {
        val d = detail ?: return@LaunchedEffect
        similar = runCatching { app.recommender.similar(d) }.getOrDefault(emptyList())
    }
    if (rating && detail?.id != null) AlertDialog(
        onDismissRequest = { rating = false },
        title = { Text("Rate ${detail.title}") },
        text = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (n in 1..5) OutlinedButton({
                    rating = false
                    scope.launch { note = runCatching { app.site.rateManga(detail.id, n); "Rated $n/5." }.getOrElse { it.message } }
                }, contentPadding = PaddingValues(0.dp), modifier = Modifier.width(44.dp)) { Text("$n") }
            }
        },
        confirmButton = { TextButton({ rating = false }) { Text("Cancel") } },
    )
    LoadBox(state, { state = Load.Busy; attempt++ }) { d ->
        val readIds = remember(read) { read.toHashSet() }
        val saved = remember(downloads) { downloads.associateBy { it.chapterId } }
        PullToRefreshBox(refreshing, { refreshing = true; attempt++ }) {
            var tracking by remember { mutableStateOf(false) }
            if (tracking) TrackingDialog(app, d.slug, d.title) { tracking = false }
            val header: LazyListScope.() -> Unit = {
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
                item {
                    Row(Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton({ onComments(d.commentSlug ?: d.slug) }) { Text("Comments") }
                        OutlinedButton({ tracking = true }) { Text("Tracking") }
                        if (d.id != null) OutlinedButton({ if (app.prefs.user.value == null) note = "Sign in from Settings to rate." else rating = true }) { Text("Rate") }
                        OutlinedButton({ scope.launch { app.repo.setRead(d, d.chapters.map { it.id }, readIds.size < d.chapters.size) } }) { Text(if (readIds.size < d.chapters.size) "Mark all read" else "Mark all unread") }
                    }
                    note?.let { Text(it, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) }
                }
                if (similar.isNotEmpty()) item {
                    Text("Similar series", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 12.dp, top = 12.dp, bottom = 6.dp))
                    LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(similar, key = { it.slug }) { m -> Column(Modifier.width(104.dp)) { MangaTile(m.title, m.cover, m.rating?.let { "★ $it" }) { onManga(m.slug) } } }
                    }
                }
            }
            var oldestFirst by rememberSaveable { mutableStateOf(false) }
            val chapters: LazyListScope.() -> Unit = {
                item {
                    Row(Modifier.padding(start = 12.dp, end = 4.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text("${d.chapters.size} chapters", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        val unread = d.chapters.filter { it.id !in readIds && it.id !in saved }
                        if (unread.isNotEmpty()) androidx.compose.material3.TextButton({ scope.launch { app.downloads.enqueue(d, unread.map { it.id }) } }) { Text("Save unread (${unread.size})") }
                        androidx.compose.material3.TextButton({ oldestFirst = !oldestFirst }) { Text(if (oldestFirst) "Oldest first" else "Newest first") }
                    }
                }
                // Lazy: only the visible rows of a 900-chapter series are composed.
                items(if (oldestFirst) d.chapters.asReversed() else d.chapters, key = { it.id }) { c ->
                    val seen = c.id in readIds
                    Row(Modifier.fillMaxWidth().combinedClickable(onLongClick = { scope.launch { app.repo.setRead(d, listOf(c.id), !seen) } }) { onRead(c.id, 0, d.cover) }.padding(horizontal = 12.dp, vertical = 12.dp)) {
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
            BoxWithConstraints(Modifier.fillMaxSize()) {
                if (maxWidth >= 720.dp) Row {
                    LazyColumn(Modifier.weight(1f).fillMaxHeight(), content = header)
                    LazyColumn(Modifier.weight(1f).fillMaxHeight(), content = chapters)
                } else LazyColumn(Modifier.fillMaxSize()) { header(); chapters() }
            }
        }
    }
}
