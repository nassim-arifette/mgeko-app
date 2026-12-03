package app.mgeko.reader.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mgeko.reader.App
import app.mgeko.reader.data.Download
import app.mgeko.reader.site.BrowseFilters
import app.mgeko.reader.site.Catalogue
import app.mgeko.reader.site.MangaCard
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private fun message(e: Throwable) = errorText(e)

@Composable
private fun Section(title: String) = Text(title, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, modifier = Modifier.padding(start = 12.dp, top = 18.dp, bottom = 8.dp))

@Composable
fun HomeScreen(app: App, onManga: (String) -> Unit) {
    data class Home(val popular: List<MangaCard>, val latest: List<MangaCard>)
    var state by remember { mutableStateOf<Load<Home>>(Load.Busy) }
    var attempt by remember { mutableIntStateOf(0) }
    var refreshing by remember { mutableStateOf(false) }
    var period by rememberSaveable { mutableStateOf("1w") }
    LaunchedEffect(attempt, period) {
        state = try {
            coroutineScope {
                val popular = async { app.site.mostViewed(period) }
                val latest = async { app.site.browse(BrowseFilters(safeMode = app.prefs.settings.value.safeMode)).items }
                Load.Ok(Home(popular.await(), latest.await()))
            }
        } catch (e: Exception) {
            if (state is Load.Ok) state else Load.Failed(message(e))
        }
        refreshing = false
    }
    var forYou by remember { mutableStateOf<List<MangaCard>>(emptyList()) }
    LaunchedEffect(Unit) { forYou = runCatching { app.recommender.forYou() }.onFailure { app.log.add("recommend", it) }.getOrDefault(emptyList()) }
    LoadBox(state, { state = Load.Busy; attempt++ }) { home ->
        PullToRefreshBox(refreshing, { refreshing = true; app.http.expire(); attempt++ }) {
            LazyColumn(Modifier.fillMaxSize()) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { Section("Popular") }
                        for ((id, label) in listOf("1d" to "Today", "1w" to "Week", "1m" to "Month")) {
                            FilterChip(period == id, { period = id }, { Text(label) }, Modifier.padding(top = 10.dp, end = 8.dp))
                        }
                    }
                }
                item {
                    LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(home.popular, key = { it.slug }) { m -> Column(Modifier.width(112.dp)) { MangaTile(m.title, m.cover, m.latest) { onManga(m.slug) } } }
                    }
                }
                if (forYou.isNotEmpty()) {
                    item { Section("For you") }
                    item {
                        LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(forYou, key = { it.slug }) { m -> Column(Modifier.width(112.dp)) { MangaTile(m.title, m.cover, m.rating?.let { "★ $it" }) { onManga(m.slug) } } }
                        }
                    }
                }
                item { Section("Latest updates") }
                items(home.latest, key = { it.slug }) { m ->
                    Row(Modifier.fillMaxWidth().clickable { onManga(m.slug) }.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Cover(m.cover, Modifier.width(56.dp))
                        Column(Modifier.padding(start = 12.dp)) {
                            Text(m.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                            Text(listOfNotNull(m.rating?.let { "★ $it" }, m.views).joinToString(" · "), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun BrowseScreen(app: App, onManga: (String) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf("latest") }
    var items by remember { mutableStateOf<List<MangaCard>>(emptyList()) }
    var page by remember { mutableIntStateOf(0) }
    var pages by remember { mutableIntStateOf(1) }
    var state by remember { mutableStateOf<Load<Unit>>(Load.Busy) }
    var more by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val grid = rememberLazyGridState()
    var type by rememberSaveable { mutableStateOf("") }
    var status by rememberSaveable { mutableStateOf("") }
    var genres by rememberSaveable { mutableStateOf(listOf<String>()) }
    var excluded by rememberSaveable { mutableStateOf(listOf<String>()) }
    var showFilters by rememberSaveable { mutableStateOf(false) }
    val recent by app.prefs.recentSearches.collectAsState()
    val open = { slug: String -> if (query.isNotBlank()) scope.launch { app.prefs.pushRecentSearch(query) }; onManga(slug) }
    fun filters() = BrowseFilters(q = query.trim(), sort = sort, type = type, status = status, includeGenres = genres, excludeGenres = excluded, safeMode = app.prefs.settings.value.safeMode)

    LaunchedEffect(query, sort, type, status, genres, excluded) {
        if (query.isNotEmpty()) delay(350)
        state = Load.Busy
        state = try {
            val r = app.site.browse(filters(), 1)
            items = r.items
            page = 1
            pages = r.numPages
            Load.Ok(Unit)
        } catch (e: Exception) {
            Load.Failed(message(e))
        }
    }
    val nearEnd by remember { derivedStateOf { (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= grid.layoutInfo.totalItemsCount - 9 } }
    LaunchedEffect(nearEnd, page) {
        if (!nearEnd || more || page == 0 || page >= pages) return@LaunchedEffect
        more = true
        runCatching { app.site.browse(filters(), page + 1) }.onSuccess { r ->
            val have = items.mapTo(HashSet()) { it.slug }
            items = items + r.items.filter { it.slug !in have }
            page++
        }
        more = false
    }
    Column {
        OutlinedTextField(query, { query = it }, placeholder = { Text("Search series") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                val n = genres.size + excluded.size + (if (type.isEmpty()) 0 else 1) + (if (status.isEmpty()) 0 else 1)
                FilterChip(showFilters || n > 0, { showFilters = !showFilters }, { Text(if (n > 0) "Filters · $n" else "Filters") })
            }
            items(Catalogue.SORTS) { (id, label) -> FilterChip(sort == id, { sort = id; scope.launch { grid.scrollToItem(0) } }, { Text(label) }) }
        }
        if (showFilters) {
            LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(Catalogue.TYPES) { (id, label) -> FilterChip(type == id, { type = id }, { Text(label) }) }
            }
            LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(Catalogue.STATUSES) { (id, label) -> FilterChip(status == id, { status = id }, { Text(label) }) }
            }
            LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // One tap includes a genre, a second excludes it, a third clears it.
                items(Catalogue.GENRES) { g ->
                    FilterChip(g in genres || g in excluded, {
                        when (g) {
                            in genres -> { genres = genres - g; excluded = excluded + g }
                            in excluded -> excluded = excluded - g
                            else -> genres = genres + g
                        }
                    }, { Text(if (g in excluded) "Not $g" else g) })
                }
            }
        }
        if (query.isEmpty() && recent.isNotEmpty()) LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(recent) { q -> AssistChip({ query = q }, { Text(q) }) }
            item { AssistChip({ scope.launch { app.prefs.clearRecentSearches() } }, { Text("Clear") }) }
        }
        LoadBox(state, { query = query.trim() + " " }) {
            MangaGrid(state = grid) {
                items(items, key = { it.slug }) { m -> MangaTile(m.title, m.cover, m.latest ?: m.rating?.let { "★ $it" }, m.badge) { open(m.slug) } }
                if (items.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { Text("No series found.", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}

@Composable
fun LibraryScreen(app: App, onManga: (String) -> Unit) {
    val entries by app.db.library().watch().collectAsState(emptyList())
    val read by app.db.read().watchAll().collectAsState(emptyList())
    var query by rememberSaveable { mutableStateOf("") }
    var refreshing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val readIds = remember(read) { read.mapTo(HashSet()) { it.chapterId } }
    var sort by rememberSaveable { mutableStateOf("unread") }
    val shown = remember(entries, query, readIds, sort) {
        entries.filter { it.title.contains(query.trim(), ignoreCase = true) }.sortedWith(
            when (sort) {
                "az" -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.title }
                "added" -> compareByDescending { it.addedAt }
                "updated" -> compareByDescending { it.latestOrder ?: 0L }
                else -> compareByDescending<app.mgeko.reader.data.LibraryEntry> { it.latestId != null && it.latestId !in readIds }.thenByDescending { it.latestOrder ?: 0L }
            },
        )
    }
    PullToRefreshBox(refreshing, { refreshing = true; scope.launch { runCatching { app.repo.refreshLibrary() }.onFailure { app.log.add("library.refresh", it) }; refreshing = false } }) {
        Column(Modifier.fillMaxSize()) {
            OutlinedTextField(query, { query = it }, placeholder = { Text("Search your library") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp))
            if (entries.isNotEmpty()) LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(listOf("unread" to "Unread first", "updated" to "Updated", "added" to "Added", "az" to "A–Z")) { (id, label) -> FilterChip(sort == id, { sort = id }, { Text(label) }) }
            }
            MangaGrid {
                items(shown, key = { it.slug }) { e ->
                    val sub = listOfNotNull(e.latestChapter, e.latestAt?.let(::timeAgo)).joinToString(" · ")
                    MangaTile(e.title, e.cover, sub, if (e.latestId != null && e.latestId !in readIds) "New" else null) { onManga(e.slug) }
                }
                if (shown.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(if (entries.isEmpty()) "Series you bookmark appear here." else "No series match.", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
fun HistoryScreen(app: App, onManga: (String) -> Unit, onRead: (String, Int, String) -> Unit) {
    val entries by app.db.history().watch().collectAsState(emptyList())
    val scope = rememberCoroutineScope()
    var clearing by remember { mutableStateOf(false) }
    if (clearing) AlertDialog(
        onDismissRequest = { clearing = false },
        title = { Text("Clear the history?") },
        text = { Text("Chapters stay marked as read.") },
        confirmButton = { TextButton({ clearing = false; scope.launch { app.db.history().clear() } }) { Text("Clear") } },
        dismissButton = { TextButton({ clearing = false }) { Text("Cancel") } },
    )
    LazyColumn(Modifier.fillMaxSize()) {
        if (entries.isNotEmpty()) item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.End) { TextButton({ clearing = true }) { Text("Clear history") } }
        }
        items(entries, key = { it.slug }) { e ->
            Row(Modifier.fillMaxWidth().clickable { onRead(e.chapterId, e.page, e.cover) }.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Cover(e.cover, Modifier.width(56.dp).clickable { onManga(e.slug) })
                Column(Modifier.padding(start = 12.dp).weight(1f)) {
                    Text(e.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                    Text("${e.chapterName} · page ${e.page + 1}/${e.pageCount} · ${timeAgo(e.updatedAt)}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton({ scope.launch { app.db.history().remove(e.slug) } }) { Text("Remove") }
            }
        }
        if (entries.isEmpty()) item { Text("Chapters you read appear here.", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
fun DownloadsScreen(app: App, onRead: (String, Int, String) -> Unit) {
    val all by app.db.downloads().watch().collectAsState(emptyList())
    val scope = rememberCoroutineScope()
    val groups = remember(all) { all.groupBy { it.mangaSlug }.values.toList() }
    LazyColumn(Modifier.fillMaxSize()) {
        if (all.any { it.state == Download.STATE_FAILED }) item {
            Text("Retry failed downloads", color = MaterialTheme.colorScheme.primary, modifier = Modifier.clickable { scope.launch { app.downloads.retry() } }.padding(16.dp))
        }
        for (g in groups) {
            item(key = "h-" + g[0].mangaSlug) {
                Text("${g[0].mangaTitle} · ${g.sumOf { it.bytes } / 1_048_576} MB", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 12.dp, top = 16.dp, end = 12.dp, bottom = 4.dp))
            }
            items(g, key = { it.chapterId }) { d ->
                val done = d.state == Download.STATE_DONE
                Row(Modifier.fillMaxWidth().clickable(enabled = done) { onRead(d.chapterId, 0, d.cover) }.padding(horizontal = 12.dp, vertical = 10.dp)) {
                    Text(d.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        when (d.state) {
                            Download.STATE_DONE -> "${d.pageCount} pages"
                            Download.STATE_FAILED -> d.error ?: "Failed"
                            Download.STATE_RUNNING -> "${d.donePages}/${d.pageCount}"
                            else -> "Queued"
                        },
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                    )
                    Text("Delete", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 14.dp).clickable { scope.launch { app.downloads.remove(d.chapterId) } })
                }
            }
        }
        if (all.isEmpty()) item { Text("Chapters you save for offline reading appear here.", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}
