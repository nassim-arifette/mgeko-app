package app.mgeko.reader.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import app.mgeko.reader.data.HistoryEntry
import app.mgeko.reader.site.Chapter
import coil3.compose.AsyncImage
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
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
fun MangaScreen(app: App, slug: String, onRead: (String, Int, String) -> Unit, onManga: (String) -> Unit = {}, onGenre: (String) -> Unit = {}) {
    var state by remember(slug) { mutableStateOf<Load<MangaDetail>>(Load.Busy) }
    var attempt by remember { mutableIntStateOf(0) }
    var refreshing by remember { mutableStateOf(false) }
    val accountUser by app.prefs.user.collectAsState()
    var editBookmark by remember(slug, accountUser) { mutableStateOf(false) }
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
            if (state is Load.Ok) state else Load.Failed(e, "Could not load the series.")
        }
        refreshing = false
    }
    val context = LocalContext.current
    val toast = { text: String -> Toast.makeText(context, text, Toast.LENGTH_SHORT).show() }
    LaunchedEffect(state) {
        if (state is Load.Ok && app.http.servedStale("/manga/$slug/")) toast("Offline: showing cached data")
    }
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
                    scope.launch { toast(runCatching { app.site.rateManga(detail.id, n); "Rated $n/5" }.getOrElse { errorText(it, "Could not rate this series.") }) }
                }, contentPadding = PaddingValues(0.dp), modifier = Modifier.width(44.dp)) { Text("$n") }
            }
        },
        confirmButton = { TextButton({ rating = false }) { Text("Cancel") } },
    )
    LoadBox(state, { state = Load.Busy; attempt++ }) { d ->
        if (editBookmark) BookmarkEditor(app, slug, d.title) { editBookmark = false }
        val readIds = remember(read) { read.toHashSet() }
        val saved = remember(downloads) { downloads.associateBy { it.chapterId } }
        var tab by rememberSaveable { mutableIntStateOf(0) }
        var oldestFirst by rememberSaveable { mutableStateOf(false) }
        var tracking by remember { mutableStateOf(false) }
        var downloadMenu by remember { mutableStateOf(false) }
        var chapterMenu by remember { mutableStateOf<Chapter?>(null) }
        if (tracking) TrackingDialog(app, d.slug, d.title) { tracking = false }
        var bigBatch by remember { mutableStateOf<List<Chapter>?>(null) }
        val start = { list: List<Chapter> ->
            scope.launch { app.downloads.enqueue(d, list.map { it.id }) }
            toast("Downloading ${list.size} chapter${if (list.size == 1) "" else "s"}")
        }
        // A large batch can take gigabytes, so it is confirmed first.
        val enqueue = { list: List<Chapter> ->
            if (list.isEmpty()) toast("Nothing to download") else if (list.size > 20) bigBatch = list else start(list)
        }
        bigBatch?.let { list ->
            AlertDialog(
                onDismissRequest = { bigBatch = null },
                title = { Text("Download ${list.size} chapters?") },
                text = { Text("This can take a lot of storage and data.") },
                confirmButton = { TextButton({ bigBatch = null; start(list) }) { Text("Download") } },
                dismissButton = { TextButton({ bigBatch = null }) { Text("Cancel") } },
            )
        }
        if (downloadMenu) {
            val oldest = d.chapters.asReversed()
            val missing = oldest.filter { it.id !in saved }
            val unread = missing.filter { it.id !in readIds }
            val from = last?.let { h -> oldest.indexOfFirst { it.id == h.chapterId } } ?: -1
            val next = (if (from >= 0) oldest.drop(from).filter { it.id !in saved } else unread).take(10)
            Sheet("Download", { downloadMenu = false }, listOf(
                "Next 10" to { enqueue(next) },
                "All unread (${unread.size})" to { enqueue(unread) },
                "All (${missing.size})" to { enqueue(missing) },
            ))
        }
        chapterMenu?.let { c ->
            val seen = c.id in readIds
            val has = c.id in saved
            Sheet(c.name, { chapterMenu = null }, listOf(
                (if (seen) "Mark as unread" else "Mark as read") to { scope.launch { app.repo.setRead(d, listOf(c.id), !seen) }; Unit },
                "Mark read up to here" to { scope.launch { app.repo.setRead(d, d.chapters.drop(d.chapters.indexOf(c)).map { it.id }, true) }; Unit },
                (if (has) "Delete download" else "Download") to { if (has) { scope.launch { app.downloads.remove(c.id) }; Unit } else enqueue(listOf(c)) },
            ))
        }
        val target = remember(d, last, readIds) { resumeTarget(d, last, readIds) }
        val header: LazyListScope.() -> Unit = {
            item {
                Box {
                    AsyncImage(d.cover, null, Modifier.matchParentSize().blur(24.dp).alpha(0.35f), contentScale = ContentScale.Crop)
                    Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Transparent, MaterialTheme.colorScheme.background))))
                    Row(Modifier.statusBarsPadding().padding(start = 14.dp, end = 14.dp, top = 18.dp, bottom = 14.dp)) {
                        Cover(d.cover, Modifier.width(118.dp))
                        Column(Modifier.padding(start = 14.dp)) {
                            // A tap shows the title and the alternative titles in full, another one folds them back.
                            var fullTitles by rememberSaveable { mutableStateOf(false) }
                            Text(d.title, fontWeight = FontWeight.Bold, fontSize = 20.sp, lineHeight = 24.sp, maxLines = if (fullTitles) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.clickable { fullTitles = !fullTitles })
                            if (d.altTitle.isNotEmpty()) Text(d.altTitle, fontSize = 12.sp, lineHeight = 15.sp, maxLines = if (fullTitles) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp).clickable { fullTitles = !fullTitles })
                            if (d.author.isNotEmpty()) Text(d.author, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (d.rating != null) Row(
                                    Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                                        if (d.id == null) toast("Rating is unavailable for this series.") else if (app.prefs.user.value == null) toast("Sign in to rate this series.") else rating = true
                                    }.padding(vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Outlined.Star, null, Modifier.size(16.dp), tint = Color(0xFFFFC53D))
                                    Text(" ${d.rating}" + (d.ratingCount?.let { " ($it)" } ?: ""), fontSize = 13.sp)
                                }
                                if (d.views.isNotEmpty()) Text("${d.views} views", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            // How many readers of the site bookmarked the series.
                            if (d.bookmarks.isNotEmpty()) Text("${d.bookmarks} bookmarks", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (d.status.isNotEmpty()) Text(
                                d.status, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = 8.dp).clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)).padding(horizontal = 10.dp, vertical = 3.dp),
                            )
                        }
                    }
                }
            }
            item {
                Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    // The main action carries the app's pink-to-purple gradient, as the logo does.
                    Row(
                        Modifier.weight(1f).height(46.dp).clip(RoundedCornerShape(14.dp))
                            .background(Brush.linearGradient(listOf(Color(0xFFFF4F79), Color(0xFF8B5CFF))))
                            .clickable(enabled = target != null) { target?.let { (c, page, _) -> onRead(c.id, page, d.cover) } }.padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(Icons.Outlined.PlayArrow, null, Modifier.size(20.dp), tint = Color.White)
                        Text(target?.third ?: "No chapters", color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 6.dp))
                    }
                    FilledTonalIconButton({
                        scope.launch { app.repo.setFavorite(d, !favorite) }
                        toast(if (favorite) "Removed from library" else "Added to library")
                    }) { Icon(if (favorite) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder, if (favorite) "Remove from library" else "Add to library", tint = if (favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) }
                    FilledTonalIconButton({ downloadMenu = true }) { Icon(Icons.Outlined.FileDownload, "Download") }
                    FilledTonalIconButton({ tracking = true }) { Icon(Icons.Outlined.Link, "Tracking") }
                }
            }
            if (favorite && accountUser != null) item {
                TextButton({ editBookmark = true }, Modifier.padding(horizontal = 10.dp)) { Text("Edit status & collections") }
            }
            if (d.genres.isNotEmpty()) item {
                FlowRow(Modifier.padding(start = 14.dp, end = 14.dp, top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (g in d.genres) SuggestionChip({ onGenre(g) }, { Text(g, fontSize = 12.sp) }, modifier = Modifier.height(30.dp))
                }
            }
            if (d.summary.isNotEmpty()) item {
                Column(Modifier.clickable { expanded = !expanded }.padding(horizontal = 14.dp, vertical = 8.dp)) {
                    Text(d.summary, maxLines = if (expanded) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, lineHeight = 20.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(if (expanded) "Less" else "More", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 2.dp))
                }
            }
        }
        val tabs: @Composable () -> Unit = {
            TabRow(tab, containerColor = Color.Transparent) {
                listOf("Chapters", "Comments", "Similar").forEachIndexed { i, label -> Tab(tab == i, { tab = i }, text = { Text(label) }) }
            }
        }
        var chapterQuery by rememberSaveable(d.slug) { mutableStateOf("") }
        var unreadOnly by rememberSaveable(d.slug) { mutableStateOf(false) }
        val visibleChapters = remember(d.chapters, chapterQuery, unreadOnly, readIds, oldestFirst) {
            val term = chapterQuery.trim()
            val matching = d.chapters.filter { chapter ->
                (!unreadOnly || chapter.id !in readIds) && chapter.name.contains(term, ignoreCase = true)
            }
            if (oldestFirst) matching.asReversed() else matching
        }
        val chapters: LazyListScope.() -> Unit = {
            item {
                Row(Modifier.padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${d.chapters.size} chapters", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    val allRead = d.chapters.isNotEmpty() && d.chapters.all { it.id in readIds }
                    if (!unreadOnly && chapterQuery.isBlank()) IconButton({ scope.launch { app.repo.setRead(d, d.chapters.map { it.id }, !allRead) } }) { Icon(Icons.Outlined.DoneAll, if (allRead) "Mark all unread" else "Mark all read") }
                    IconButton({ oldestFirst = !oldestFirst }) { Icon(Icons.Outlined.SwapVert, if (oldestFirst) "Oldest first" else "Newest first") }
                }
            }
            if (d.chapters.isEmpty()) item { Text("No chapters available.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(14.dp)) }
            if (d.chapters.isNotEmpty()) item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.OutlinedTextField(
                        value = chapterQuery, onValueChange = { chapterQuery = it }, singleLine = true,
                        label = { Text("Find chapter") }, modifier = Modifier.weight(1f).padding(end = 8.dp),
                        trailingIcon = if (chapterQuery.isEmpty()) null else {
                            { TextButton({ chapterQuery = "" }) { Text("Clear") } }
                        },
                    )
                    androidx.compose.material3.FilterChip(unreadOnly, { unreadOnly = !unreadOnly }, { Text("Unread") })
                }
                if (visibleChapters.isEmpty()) Text("No matching chapters", Modifier.padding(14.dp))
            }
            // Lazy: only the visible rows of a 900-chapter series are composed.
            items(visibleChapters, key = { it.id }) { c ->
                val seen = c.id in readIds
                val current = last?.chapterId == c.id
                Row(Modifier.fillMaxWidth().combinedClickable(onLongClick = { chapterMenu = c }) { onRead(c.id, if (current) last?.page ?: 0 else 0, d.cover) }.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                        Text(
                            c.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (current) MaterialTheme.colorScheme.primary else if (seen) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f) else MaterialTheme.colorScheme.onSurface,
                        )
                        Text(shortAgo(c.ago).ifEmpty { c.date }, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (seen) 0.6f else 1f))
                    }
                    val dl = saved[c.id]
                    IconButton({
                        scope.launch {
                            when (dl?.state) {
                                null -> app.downloads.enqueue(d, listOf(c.id))
                                Download.STATE_FAILED -> app.downloads.retry()
                                else -> app.downloads.remove(c.id)
                            }
                        }
                    }) {
                        when (dl?.state) {
                            null -> Icon(Icons.Outlined.FileDownload, "Download", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Download.STATE_DONE -> Icon(Icons.Outlined.Check, "Downloaded", tint = MaterialTheme.colorScheme.primary)
                            Download.STATE_FAILED -> Icon(Icons.Outlined.ErrorOutline, "Failed, retry", tint = MaterialTheme.colorScheme.error)
                            Download.STATE_RUNNING ->
                                if (dl.pageCount > 0) CircularProgressIndicator({ dl.donePages.toFloat() / dl.pageCount }, Modifier.size(20.dp), strokeWidth = 2.5.dp)
                                else CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.5.dp)
                            else -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.5.dp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        val alike: LazyListScope.() -> Unit = {
            if (similar.isEmpty()) item { Text("No similar series found.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(14.dp)) }
            items(similar.chunked(3)) { row ->
                Row(Modifier.padding(horizontal = 14.dp, vertical = 7.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (m in row) Box(Modifier.weight(1f)) { MangaTile(m.title, m.cover, m.rating?.let { "★ $it" }) { onManga(m.slug) } }
                    repeat(3 - row.size) { Box(Modifier.weight(1f)) }
                }
            }
        }
        // Comments keep their own list and reply box, so they take the whole area under the tabs.
        val comments: @Composable () -> Unit = { CommentsScreen(app, d.commentSlug ?: d.slug) }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            if (maxWidth >= 720.dp) Row {
                PullToRefreshBox(refreshing, { refreshing = true; attempt++ }, Modifier.weight(1f).fillMaxHeight()) { LazyColumn(Modifier.fillMaxSize(), content = header) }
                Column(Modifier.weight(1f).fillMaxHeight().statusBarsPadding()) {
                    tabs()
                    if (tab == 1) comments() else LazyColumn(Modifier.fillMaxSize()) { if (tab == 0) chapters() else alike() }
                }
            } else if (tab == 1) CommentsScreen(app, d.commentSlug ?: d.slug) {
                // Same top part as the other two tabs.
                header()
                item { tabs() }
            } else PullToRefreshBox(refreshing, { refreshing = true; attempt++ }) {
                LazyColumn(Modifier.fillMaxSize()) {
                    header()
                    item { tabs() }
                    if (tab == 0) chapters() else alike()
                }
            }
        }
    }
}

/** A bottom sheet listing actions; picking one closes it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Sheet(title: String, onClose: () -> Unit, actions: List<Pair<String, () -> Unit>>) {
    ModalBottomSheet(onClose) {
        Text(title, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        for ((label, run) in actions) Text(label, Modifier.fillMaxWidth().clickable { onClose(); run() }.padding(horizontal = 20.dp, vertical = 14.dp))
        Box(Modifier.height(16.dp))
    }
}

/**
 * Where the main button sends the reader: back into the chapter in progress, on to the following one when that
 * chapter was finished, or to the first chapter of a series not started. Reading done elsewhere (the site, another
 * phone) counts: when a later chapter is marked read, the button follows it. Gives the chapter, the page and the label.
 */
fun resumeTarget(d: MangaDetail, last: HistoryEntry?, read: Set<String>): Triple<Chapter, Int, String>? {
    if (d.chapters.isEmpty()) return null
    val i = last?.let { h -> d.chapters.indexOfFirst { it.id == h.chapterId } } ?: -1
    // The most advanced chapter read anywhere: `read` also holds what the account viewed on the site.
    val top = d.chapters.indexOfFirst { it.id in read }
    if (top >= 0 && (i < 0 || top < i)) {
        return if (top > 0) Triple(d.chapters[top - 1], 0, "Continue · ${d.chapters[top - 1].name}")
        else Triple(d.chapters[0], 0, "Read again · ${d.chapters[0].name}")
    }
    if (last != null && i >= 0) {
        val finished = last.chapterId in read && last.pageCount > 0 && last.page >= last.pageCount - 1
        return if (finished && i > 0) Triple(d.chapters[i - 1], 0, "Continue · ${d.chapters[i - 1].name}")
        else Triple(d.chapters[i], last.page, "Resume · ${last.chapterName}")
    }
    val first = d.chapters.last()
    return Triple(first, 0, "Start · ${first.name}")
}
