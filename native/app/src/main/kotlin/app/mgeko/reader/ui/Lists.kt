package app.mgeko.reader.ui

import app.mgeko.reader.SiteVerifyActivity
import app.mgeko.reader.site.SiteRestriction

import androidx.compose.material3.IconButton
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.Icon
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Close
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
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
import app.mgeko.reader.R
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.height
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Notifications
import app.mgeko.reader.data.Download
import app.mgeko.reader.site.BrowseFilters
import app.mgeko.reader.site.Catalogue
import app.mgeko.reader.site.MangaCard
import app.mgeko.reader.site.SiteJson
import app.mgeko.reader.site.tagValue
import app.mgeko.reader.site.enrichUpdates
import app.mgeko.reader.site.readingStatuses
import kotlinx.serialization.builtins.serializer
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private fun message(e: Throwable) = errorText(e)

@Composable
private fun Section(title: String) = Text(title, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, modifier = Modifier.padding(start = 12.dp, top = 18.dp, bottom = 8.dp))

@Composable
fun HomeScreen(
    app: App, onManga: (String) -> Unit, onRead: (String, Int, String) -> Unit = { _, _, _ -> }, onSearch: () -> Unit = {},
    onHistory: () -> Unit = {}, onSettings: () -> Unit = {}, onNotifications: () -> Unit = {},
) {
    // The lists of the last visit show at once; each section is then replaced as its own request comes back.
    val settings by app.prefs.settings.collectAsState()
    val safe = settings.safeMode
    val snapshot = remember(safe) { java.io.File(app.filesDir, "home-$safe.json") }
    val cards = remember { kotlinx.serialization.builtins.MapSerializer(String.serializer(), kotlinx.serialization.builtins.ListSerializer(MangaCard.serializer())) }
    var sections by remember(snapshot) {
        mutableStateOf(runCatching { SiteJson.decodeFromString(cards, snapshot.readText()) }.getOrDefault(emptyMap()))
    }
    var failed by remember { mutableStateOf<Load.Failed?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var refreshing by remember { mutableStateOf(false) }
    var period by rememberSaveable { mutableStateOf("1d") }
    LaunchedEffect(period, attempt, safe) {
        val key = "popular-$period"
        try {
            val popular = app.site.mostViewed(period).take(15)
            sections = sections + (key to popular)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            if (sections[key] == null) sections = sections + (key to emptyList())
        }
    }
    LaunchedEffect(attempt, safe) {
        failed = null
        coroutineScope {
            fun section(id: String, load: suspend () -> List<MangaCard>) = launch {
                try {
                    val list = load()
                    sections = sections + (id to list)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (sections[id] == null) sections = sections + (id to emptyList())
                    if (id == "latest") failed = Load.Failed(e)
                }
            }
            section("fresh") { app.site.browse(BrowseFilters(sort = "recently_added", safeMode = safe)).items.take(15) }
            section("top") { app.site.browse(BrowseFilters(sort = "rating", safeMode = safe)).items.take(15) }
            section("latest") {
                val latest = app.site.browse(BrowseFilters(safeMode = safe)).items
                sections = sections + ("latest" to latest.take(18))
                try {
                    val home = app.site.home(safe, latest)
                    sections = sections + ("spot" to home["spot"].orEmpty())
                    enrichUpdates(latest, home["updates"].orEmpty()).take(18)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    latest.take(18)
                }
            }
            section("hot") { app.site.hotChapters() }
        }
        refreshing = false
        val savedSections = sections
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { snapshot.writeText(SiteJson.encodeToString(cards, savedSections)) }
        }
    }
    val user by app.prefs.user.collectAsState()
    val history by app.db.history().watch().collectAsState(emptyList())
    val library by app.db.library().watch().collectAsState(emptyList())
    var forYou by remember { mutableStateOf<List<MangaCard>>(emptyList()) }
    var expandedHot by rememberSaveable { mutableStateOf(false) }
    var hot by rememberSaveable { mutableStateOf(false) }
    // Recomputed when the library changes, so the section appears right after a backup import.
    LaunchedEffect(library.size, history.size, attempt) {
        forYou = runCatching { app.recommender.forYou() }.onFailure { app.log.add("recommend", it) }.getOrDefault(forYou)
    }
    val readLatest: (MangaCard) -> Unit = { card ->
        card.latestId?.let { id ->
            val page = history.firstOrNull { it.chapterId == id }?.page ?: 0
            onRead(id, page, card.cover)
        }
    }
    val strip: @Composable (List<MangaCard>, Boolean) -> Unit = { list, ranked ->
        LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(list.size, key = { list[it].slug }) { i ->
                val m = list[i]
                Column(Modifier.width(112.dp)) { MangaTile(m.title, m.cover, m.latest, if (ranked) "${i + 1}" else null, m.rating) { onManga(m.slug) } }
            }
        }
    }
    run {
        PullToRefreshBox(refreshing, { refreshing = true; app.http.expire(); attempt++ }) {
            LazyColumn(Modifier.fillMaxSize()) {
                item {
                    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(R.mipmap.ic_launcher_foreground), null, Modifier.width(36.dp).graphicsLayer(scaleX = 1.7f, scaleY = 1.7f))
                        Text("Mgeko", Modifier.weight(1f).padding(start = 8.dp), fontWeight = FontWeight.Bold, fontSize = 22.sp)
                        if (user != null) {
                            // A dot on the bell when the account has notifications not read yet.
                            var unread by remember { mutableStateOf(false) }
                            LaunchedEffect(user) { unread = runCatching { app.comments.notifications(1).first.any { !it.read } }.getOrDefault(false) }
                            androidx.compose.material3.IconButton({ unread = false; onNotifications() }) {
                                androidx.compose.material3.BadgedBox({ if (unread) androidx.compose.material3.Badge() }) { androidx.compose.material3.Icon(Icons.Outlined.Notifications, "Notifications") }
                            }
                        }
                        androidx.compose.material3.IconButton(onSettings) {
                            val account by app.profile.collectAsState()
                            if (user != null) Avatar(account?.avatar.orEmpty(), account?.commentName ?: user!!, 30) else androidx.compose.material3.Icon(Icons.Outlined.AccountCircle, "Settings")
                        }
                    }
                }
                item {
                    androidx.compose.material3.Surface(
                        onClick = onSearch, shape = androidx.compose.foundation.shape.RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    ) { Text("Search manga, manhwa…", Modifier.padding(horizontal = 18.dp, vertical = 13.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                item {
                    LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(listOf("Action", "Fantasy", "Romance", "Isekai", "Adventure", "Comedy", "Drama", "Historical")) { genre ->
                            AssistChip({ app.browseRequest.value = "latest" to genre; onSearch() }, { Text(genre) })
                        }
                    }
                }
                val spot = sections["spot"].orEmpty().ifEmpty { sections["latest"].orEmpty().filter { it.latestId != null }.take(5) }
                if (spot.isNotEmpty()) item("spotlight") { Spotlight(spot, onManga, readLatest) }
                if (history.isNotEmpty()) {
                    item { SectionHead("Continue reading", onHistory) }
                    item {
                        LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(history.take(12), key = { it.slug }) { h ->
                                Column(Modifier.width(112.dp)) {
                                    MangaTile(h.title, h.cover, h.chapterName + if (h.pageCount > 0) " · p.${h.page + 1}/${h.pageCount}" else "") { onRead(h.chapterId, h.page, h.cover) }
                                }
                            }
                        }
                    }
                }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { Section("Most viewed") }
                        for ((id, label) in listOf("1d" to "Today", "1w" to "Week", "1m" to "Month")) {
                            FilterChip(period == id, { period = id }, { Text(label) }, Modifier.padding(top = 10.dp, end = 8.dp))
                        }
                    }
                }
                item {
                    val popular = sections["popular-$period"]
                    when {
                        popular == null -> Waiting()
                        popular.isEmpty() -> TextButton({ attempt++ }, Modifier.padding(horizontal = 12.dp)) { Text("Ranking unavailable · Retry") }
                        else -> strip(popular, true)
                    }
                }
                if (forYou.isNotEmpty()) {
                    item {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Section("For you")
                            Text(app.recommender.why.joinToString(" · "), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 10.dp, end = 12.dp, bottom = 10.dp))
                        }
                    }
                    item { strip(forYou, false) }
                }
                if (sections["fresh"]?.isEmpty() != true) {
                    item { SectionHead("New on Mgeko", { app.browseRequest.value = "recently_added" to null; onSearch() }) }
                    item { sections["fresh"]?.let { strip(it, false) } ?: Waiting() }
                }
                if (sections["top"]?.isEmpty() != true) {
                    item { SectionHead("Top rated", { app.browseRequest.value = "rating" to null; onSearch() }) }
                    item { sections["top"]?.let { strip(it, false) } ?: Waiting() }
                }
                val feed = if (hot) "hot" else "latest"
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Spacer(Modifier.width(12.dp))
                        FilterChip(!hot, { hot = false }, { Text("Latest updates") }, Modifier.padding(top = 10.dp, end = 8.dp))
                        FilterChip(hot, { hot = true }, { Text("Hot") }, Modifier.padding(top = 10.dp, end = 4.dp))
                        Spacer(Modifier.weight(1f))
                        if (!hot) {
                            TextButton({ app.browseRequest.value = "latest" to null; onSearch() }, Modifier.padding(top = 8.dp)) { Text("See all") }
                        } else if (sections["hot"].orEmpty().size > 18) {
                            TextButton({ expandedHot = !expandedHot }, Modifier.padding(top = 8.dp)) {
                                Text(if (expandedHot) "Show less" else "See all")
                            }
                        }
                    }
                }
                if (sections[feed] == null) item { Waiting() }
                if (!hot) failed?.let { m ->
                    item {
                        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(m.message, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                            TextButton({ attempt++ }) { Text("Retry") }
                        }
                    }
                }
                if (sections[feed]?.isEmpty() == true && (hot || failed == null)) item {
                    TextButton({ attempt++ }, Modifier.padding(horizontal = 12.dp)) { Text("No updates loaded · Retry") }
                }
                val updates = sections[feed].orEmpty()
                items(if (hot && !expandedHot) updates.take(18) else updates) { card -> UpdateRow(card, onManga, readLatest) }
            }
        }
    }
}

@Composable
private fun Waiting() = Box(Modifier.fillMaxWidth().padding(vertical = 60.dp), contentAlignment = Alignment.Center) { androidx.compose.material3.CircularProgressIndicator() }

internal fun stars(rating: Double?) = rating?.takeIf { it > 0 }?.let { "★ %.1f".format(java.util.Locale.US, it) }

@Composable
private fun SectionHead(title: String, onAll: () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.weight(1f)) { Section(title) }
    TextButton(onAll, Modifier.padding(top = 8.dp)) { Text("See all") }
}

@Composable
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
fun BrowseScreen(app: App, onManga: (String) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf("latest") }
    var items by remember { mutableStateOf<List<MangaCard>>(emptyList()) }
    var page by remember { mutableIntStateOf(0) }
    var pages by remember { mutableIntStateOf(1) }
    var state by remember { mutableStateOf<Load<Unit>>(Load.Busy) }
    var attempt by remember { mutableIntStateOf(0) }
    var more by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val grid = rememberLazyGridState()
    var type by rememberSaveable { mutableStateOf("") }
    var status by rememberSaveable { mutableStateOf("") }
    var genres by rememberSaveable { mutableStateOf(listOf<String>()) }
    var excluded by rememberSaveable { mutableStateOf(listOf<String>()) }
    var showFilters by rememberSaveable { mutableStateOf(false) }
    var total by remember { mutableIntStateOf(0) }
    var minChapters by rememberSaveable { mutableIntStateOf(0) }
    var tags by rememberSaveable { mutableStateOf(listOf<String>()) }
    val recent by app.prefs.recentSearches.collectAsState()
    val open = { slug: String -> if (query.isNotBlank()) scope.launch { app.prefs.pushRecentSearch(query) }; onManga(slug) }
    fun filters() = BrowseFilters(q = query.trim(), sort = sort, type = type, status = status, includeGenres = genres, excludeGenres = excluded, safeMode = app.prefs.settings.value.safeMode, minChapters = minChapters, tags = tags.map(::tagValue))

    val request by app.browseRequest.collectAsState()
    LaunchedEffect(request) {
        val (wantedSort, genre) = request ?: return@LaunchedEffect
        app.browseRequest.value = null
        query = ""; type = ""; status = ""; excluded = emptyList(); minChapters = 0; tags = emptyList()
        sort = wantedSort
        genres = listOfNotNull(genre)
        grid.scrollToItem(0)
    }
    LaunchedEffect(query, sort, type, status, genres, excluded, minChapters, tags, attempt) {
        if (query.isNotEmpty()) delay(350)
        state = Load.Busy
        state = try {
            val r = app.site.browse(filters(), 1)
            items = r.items
            page = 1
            pages = r.numPages
            total = r.total
            Load.Ok(Unit)
        } catch (e: Exception) {
            Load.Failed(e)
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
        val active = genres.size + excluded.size + (if (type.isEmpty()) 0 else 1) + (if (status.isEmpty()) 0 else 1) + (if (minChapters > 0) 1 else 0) + tags.size
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(active > 0, { showFilters = true }, { Text(if (active > 0) "Filters · $active" else "Filters") })
            FilterChip(false, { showFilters = true }, { Text(Catalogue.SORTS.firstOrNull { it.first == sort }?.second ?: "Sort") })
            if (state is Load.Ok && total > 0) Text("$total series", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        // The filters in use, each removed by a tap.
        if (active > 0) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val chip: @Composable (String, () -> Unit) -> Unit = { label, remove ->
                androidx.compose.material3.InputChip(true, remove, { Text(label, fontSize = 12.sp) }, trailingIcon = { Icon(Icons.Outlined.Close, "Remove", Modifier.width(14.dp)) })
            }
            if (type.isNotEmpty()) chip(Catalogue.TYPES.firstOrNull { it.first == type }?.second ?: type) { type = "" }
            if (status.isNotEmpty()) chip(Catalogue.STATUSES.firstOrNull { it.first == status }?.second ?: status) { status = "" }
            if (minChapters > 0) chip("$minChapters+ chapters") { minChapters = 0 }
            for (t in tags) chip("# $t") { tags = tags - t }
            for (g in genres) chip(g) { genres = genres - g }
            for (g in excluded) chip("− $g") { excluded = excluded - g }
        }
        if (showFilters) androidx.compose.material3.ModalBottomSheet({ showFilters = false }) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                val group: @Composable (String, @Composable () -> Unit) -> Unit = { title, chips ->
                    Text(title, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { chips() }
                }
                group("Sort by") { for ((id, label) in Catalogue.SORTS) FilterChip(sort == id, { sort = id; scope.launch { grid.scrollToItem(0) } }, { Text(label) }) }
                group("Type") { for ((id, label) in Catalogue.TYPES) FilterChip(type == id, { type = id }, { Text(label) }) }
                group("Status") { for ((id, label) in Catalogue.STATUSES) FilterChip(status == id, { status = id }, { Text(label) }) }
                group("Chapters") { for (n in listOf(0, 20, 50, 100, 300)) FilterChip(minChapters == n, { minChapters = n }, { Text(if (n == 0) "Any" else "$n+") }) }
                // One tap includes a genre, a second excludes it, a third clears it.
                group("Genres · tap again to exclude") {
                    for (g in (Catalogue.GENRES + genres + excluded).distinct()) FilterChip(g in genres || g in excluded, {
                        when (g) {
                            in genres -> { genres = genres - g; excluded = excluded + g }
                            in excluded -> excluded = excluded - g
                            else -> genres = genres + g
                        }
                    }, { Text(if (g in excluded) "Not $g" else g) })
                }
                // Tags are looked up on the site by name; several tags must all match.
                var term by remember { mutableStateOf("") }
                var found by remember { mutableStateOf<List<String>>(emptyList()) }
                LaunchedEffect(term) {
                    found = emptyList()
                    if (term.trim().length < 2) return@LaunchedEffect
                    delay(300)
                    found = runCatching { app.site.tags(term.trim()) }.getOrDefault(emptyList())
                }
                Text("Tags", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                // Above the field: the keyboard covers what is under it.
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (t in tags) FilterChip(true, { tags = tags - t }, { Text("# $t") })
                    for (t in found.filter { it !in tags }.take(12)) FilterChip(false, { tags = tags + t; term = "" }, { Text(t) })
                }
                OutlinedTextField(term, { term = it }, placeholder = { Text("Search a tag: system, regression, OP MC…") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    androidx.compose.material3.OutlinedButton({ sort = "latest"; type = ""; status = ""; genres = emptyList(); excluded = emptyList(); minChapters = 0; tags = emptyList() }, Modifier.weight(1f)) { Text("Reset") }
                    androidx.compose.material3.Button({ showFilters = false }, Modifier.weight(1f)) { Text("Apply") }
                }
            }
        }
        if (query.isEmpty() && recent.isNotEmpty()) LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(recent) { q -> AssistChip({ query = q }, { Text(q) }) }
            item { AssistChip({ scope.launch { app.prefs.clearRecentSearches() } }, { Text("Clear") }) }
        }
        LoadBox(state, { attempt++ }) {
            MangaGrid(state = grid) {
                items(items, key = { it.slug }) { m -> MangaTile(m.title, m.cover, m.latest ?: m.rating?.let { "★ $it" }, m.badge) { open(m.slug) } }
                if (items.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { Text("No series found.", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}

@Composable
fun LibraryScreen(app: App, onManga: (String) -> Unit, onRead: (String, Int, String) -> Unit, onSettings: () -> Unit = {}) {
    val user by app.prefs.user.collectAsState()
    val expired by app.prefs.sessionExpired.collectAsState()
    val entries by remember(app) { app.db.library().watch() }.collectAsState(emptyList())
    val read by remember(app) { app.db.read().watchLatestRead() }.collectAsState(emptyList())
    var query by rememberSaveable { mutableStateOf("") }
    val context = androidx.compose.ui.platform.LocalContext.current
    val toast = { text: String -> android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_SHORT).show() }
    val readIds = remember(read) { read.toHashSet() }
    val history by remember(app) { app.db.history().watch() }.collectAsState(emptyList())
    val last = remember(history) { history.associateBy { it.slug } }
    val downloads by remember(app) { app.db.read().watchOfflineSeries() }.collectAsState(emptyList())
    val offline = remember(downloads) { downloads.toHashSet() }
    var sort by rememberSaveable { mutableStateOf("unread") }
    var filter by rememberSaveable { mutableStateOf("All") }
    val layoutPrefs = remember(app) { app.getSharedPreferences("library-layout", android.content.Context.MODE_PRIVATE) }
    var listMode by rememberSaveable { mutableStateOf(layoutPrefs.getBoolean("list", false)) }
    var sortMenu by remember { mutableStateOf(false) }
    var editing by remember(user) { mutableStateOf<app.mgeko.reader.data.LibraryEntry?>(null) }
    var collections by remember(user) { mutableStateOf(false) }
    if (collections) BookmarkEditor(app, null, "Collections") { collections = false }
    editing?.let { book -> BookmarkEditor(app, book.slug, book.title) { editing = null } }
    val synced by app.repo.shelf.collectAsState()
    val shelf = if (user == null) emptyMap() else synced
    val folders = remember(shelf) { shelf.values.flatMap { it.folders }.distinct() }
    var folder by rememberSaveable(user) { mutableStateOf<String?>(null) }
    var group by rememberSaveable(user) { mutableStateOf("All") }
    val sorts = mapOf("most" to "Most unread", "unread" to "Unread first", "recent" to "Last read", "updated" to "Updated", "added" to "Added", "az" to "A–Z")
    val grid = rememberLazyGridState()
    var resetScroll by remember { mutableStateOf(false) }
    LaunchedEffect(query, sort, filter, listMode, group, folder) {
        if (resetScroll) grid.scrollToItem(0)
        resetScroll = true
    }
    LaunchedEffect(user) {
        if (user == null && filter in listOf("Caught up", "Not started", "10+ unread")) filter = "All"
    }
    val shown = remember(entries, query, readIds, sort, filter, last, offline, shelf, group, folder) {
        librarySelection(entries, query, readIds, sort,
            if (shelf.isEmpty() && filter in listOf("Caught up", "Not started", "10+ unread")) "All" else filter, last, offline, shelf,
            if (shelf.isEmpty()) "All" else group, folder?.takeIf { it in folders })
    }
    val progress by app.repo.syncing.collectAsState()
    val blocked by app.repo.blocked.collectAsState()
    val refreshing = progress != null
    var pulled by remember { mutableStateOf(false) }
    val refresh: () -> Unit = {
        // On the app scope: leaving the tab does not stop the check half way.
        app.scope.launch {
            val problem = app.syncLibrary()
            pulled = false
            if (problem != null) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { toast(problem) }
        }
    }
    // Opening the tab checks for new chapters, unless that was done in the last minute.
    LaunchedEffect(Unit) { if (!expired && app.repo.blocked.value == null && System.currentTimeMillis() - app.libraryRefreshedAt > 60_000L) refresh() }
    PullToRefreshBox(pulled && refreshing, { pulled = true; refresh() }) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    query, { query = it }, placeholder = { Text("Search your library") }, singleLine = true, modifier = Modifier.weight(1f),
                    trailingIcon = { if (query.isNotEmpty()) IconButton({ query = "" }) { Icon(Icons.Outlined.Close, "Clear search") } },
                )
                if (refreshing) androidx.compose.material3.CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
                else IconButton(refresh) { Icon(Icons.Outlined.Refresh, "Check for new chapters") }
                if (user != null) IconButton({ collections = true }) { Icon(Icons.Outlined.FolderOpen, "Manage collections") }
            }
            if (!expired && entries.isEmpty() && blocked == null) Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(enabled = !refreshing, onClick = { if (user == null) onSettings() else refresh() }) {
                    Text(if (refreshing) "Syncing…" else if (user == null) "Sign in to import bookmarks" else "Import bookmarks")
                }
            }
            val restriction = blocked
            if (expired) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Your mgeko session expired. Bookmark sync is paused.", Modifier.weight(1f), fontSize = 13.sp)
                    TextButton(onSettings) { Text("Sign in") }
                }
            } else if (restriction == SiteRestriction.BROWSER_CHECK && !refreshing) {
                val ctx = androidx.compose.ui.platform.LocalContext.current
                val verify = androidx.activity.compose.rememberLauncherForActivityResult(
                    androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
                ) { if (it.resultCode == android.app.Activity.RESULT_OK) refresh() }
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 4.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(restriction.syncMessage, Modifier.weight(1f), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton({ verify.launch(android.content.Intent(ctx, SiteVerifyActivity::class.java)) }) { Text("Verify") }
                    TextButton(refresh) { Text("Retry") }
                }
            } else if (restriction != null && !refreshing) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 4.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(restriction.syncMessage, Modifier.weight(1f), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(refresh) { Text("Retry") }
                }
            }
            if (refreshing && entries.isNotEmpty()) Text(if (progress.isNullOrEmpty()) "Syncing bookmarks…" else progress!!, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 14.dp, bottom = 4.dp))
            MangaGrid(state = grid) {
                if (entries.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Library · ${shown.size}", Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Box {
                                TextButton({ sortMenu = true }) { Text(sorts.getValue(sort)) }
                                androidx.compose.material3.DropdownMenu(sortMenu, { sortMenu = false }) {
                                    for ((id, label) in sorts) androidx.compose.material3.DropdownMenuItem(
                                        text = { Text(label) }, onClick = { sort = id; sortMenu = false },
                                    )
                                }
                            }
                            TextButton({
                                listMode = !listMode
                                layoutPrefs.edit().putBoolean("list", listMode).apply()
                            }) { Text(if (listMode) "Grid" else "List") }
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(listOf("All", "New", "Continue", "Bookmarks", "Offline", "Latest read") +
                                if (shelf.isEmpty()) emptyList() else listOf("Caught up", "Not started", "10+ unread")) { label ->
                                FilterChip(filter == label, { filter = label }, { Text(label) })
                            }
                        }
                        if (shelf.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(listOf("All") + readingStatuses) { status ->
                                FilterChip(group == status, { group = status }, { Text(if (status == "All") "Any status" else status) })
                            }
                        }
                        if (folders.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(folders) { name -> FilterChip(folder == name, { folder = if (folder == name) null else name }, { Text(name) }) }
                        }
                    }
                }
                items(shown, key = { it.slug }, span = { GridItemSpan(if (listMode) maxLineSpan else 1) }) { e ->
                    if (!refreshing && restriction == null && e.rating == null) {
                        LaunchedEffect(e.slug) {
                            kotlinx.coroutines.delay(300)
                            app.repo.loadRating(e.slug)
                        }
                    }
                    val sub = listOfNotNull(e.latestChapter, e.latestAt?.let(::timeAgo)).joinToString(" · ")
                    val isNew = e.latestId != null && e.latestId !in readIds
                    val book = shelf[e.slug]
                    Box {
                        if (listMode) LibraryBook(e, last[e.slug], book, isNew, e.slug in offline, { onManga(e.slug) }, onRead)
                        else MangaTile(e.title, e.cover, sub, book?.unread?.takeIf { it > 0 }?.let { "$it unread" } ?: if (isNew) "New" else null, e.rating) { onManga(e.slug) }
                        if (user != null && e.remote == true) {
                            IconButton({ editing = e }, Modifier.align(if (listMode) Alignment.TopStart else Alignment.TopEnd)) {
                                Icon(Icons.Outlined.Edit, "Edit bookmark for ${e.title}",
                                    Modifier.background(androidx.compose.ui.graphics.Color.Black.copy(alpha = .8f),
                                        androidx.compose.foundation.shape.CircleShape).padding(7.dp).size(16.dp),
                                    tint = androidx.compose.ui.graphics.Color.White)
                            }
                        }
                    }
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
    val groups = remember(entries) { val now = System.currentTimeMillis(); entries.groupBy { historyBucket(it.updatedAt, now) } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 16.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("History", fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                    if (entries.isNotEmpty()) Text("${entries.size} series", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (entries.isNotEmpty()) TextButton({ clearing = true }) {
                    Icon(Icons.Outlined.DeleteOutline, null, Modifier.size(18.dp))
                    Text("Clear", Modifier.padding(start = 6.dp))
                }
            }
        }
        for ((bucket, list) in groups) {
            item(key = "h-$bucket") {
                Text(bucket, Modifier.padding(start = 16.dp, top = 14.dp, bottom = 4.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
            }
            items(list, key = { it.slug }) { e ->
                Row(
                    Modifier.animateItem().padding(horizontal = 12.dp, vertical = 4.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerLow).clickable { onRead(e.chapterId, e.page, e.cover) }.padding(start = 8.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Cover(e.cover, Modifier.width(52.dp).clickable { onManga(e.slug) })
                    Column(Modifier.padding(start = 12.dp).weight(1f)) {
                        Text(e.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 19.sp)
                        Text("${e.chapterName} · ${timeAgo(e.updatedAt)}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
                        if (e.pageCount > 0) Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            val done = e.page + 1 >= e.pageCount
                            androidx.compose.material3.LinearProgressIndicator(
                                { ((e.page + 1f) / e.pageCount).coerceIn(0f, 1f) }, Modifier.weight(1f).height(4.dp).clip(RoundedCornerShape(2.dp)),
                                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest, gapSize = 0.dp, drawStopIndicator = {},
                            )
                            Text(if (done) "Finished" else "${e.page + 1} / ${e.pageCount}", Modifier.padding(start = 10.dp), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    androidx.compose.material3.IconButton({ scope.launch { app.db.history().remove(e.slug) } }, Modifier.size(40.dp)) {
                        Icon(Icons.Outlined.Close, "Remove from history", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        if (entries.isEmpty()) item {
            Column(Modifier.fillMaxWidth().padding(top = 96.dp, start = 32.dp, end = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Outlined.History, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Nothing read yet", Modifier.padding(top = 12.dp), fontWeight = FontWeight.Medium)
                Text("Chapters you read appear here, so you can pick them up again.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
    }
}

/** Section of the history list an entry read at [at] belongs to. */
fun historyBucket(at: Long, now: Long, zone: java.util.TimeZone = java.util.TimeZone.getDefault()): String {
    fun day(t: Long) = Math.floorDiv(t + zone.getOffset(t), 86_400_000L)
    return when (day(now) - day(at)) {
        in Long.MIN_VALUE..0L -> "Today"
        1L -> "Yesterday"
        in 2L..6L -> "This week"
        in 7L..29L -> "This month"
        else -> "Earlier"
    }
}

@Composable
fun DownloadsScreen(app: App, onRead: (String, Int, String) -> Unit) {
    val all by app.db.downloads().watch().collectAsState(emptyList())
    val scope = rememberCoroutineScope()
    val pending = remember(all) { all.filter { it.state != Download.STATE_DONE } }
    val groups = remember(all) { all.filter { it.state == Download.STATE_DONE }.groupBy { it.mangaSlug }.values.toList() }
    var confirm by remember { mutableStateOf<List<Download>?>(null) }
    confirm?.let { list ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Delete ${list.size} chapter${if (list.size == 1) "" else "s"}?") },
            text = { Text("${list[0].mangaTitle} · ${list.sumOf { it.bytes } / 1_048_576} MB") },
            confirmButton = { TextButton({ confirm = null; scope.launch { for (d in list) app.downloads.remove(d.chapterId) } }) { Text("Delete") } },
            dismissButton = { TextButton({ confirm = null }) { Text("Cancel") } },
        )
    }
    val head: @Composable (String, String?, (() -> Unit)?) -> Unit = { title, action, run ->
        Row(Modifier.padding(start = 14.dp, top = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(vertical = 10.dp))
            if (action != null && run != null) TextButton(run) { Text(action) }
        }
    }
    LazyColumn(Modifier.fillMaxSize()) {
        if (pending.isNotEmpty()) {
            item(key = "pending") { val failed = pending.any { it.state == Download.STATE_FAILED }
                head("In progress · ${pending.size}", if (failed) "Retry failed" else "Cancel all") {
                    scope.launch { if (failed) app.downloads.retry() else pending.forEach { app.downloads.remove(it.chapterId) } }
                } }
            items(pending, key = { it.chapterId }) { d ->
                Row(Modifier.fillMaxWidth().padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                        Text("${d.mangaTitle} · ${d.name}", maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
                        if (d.state == Download.STATE_RUNNING && d.pageCount > 0) androidx.compose.material3.LinearProgressIndicator({ d.donePages.toFloat() / d.pageCount }, Modifier.fillMaxWidth().padding(top = 6.dp))
                        Text(
                            when (d.state) {
                                Download.STATE_FAILED -> d.error ?: "Failed"
                                Download.STATE_RUNNING -> if (d.pageCount > 0) "${d.donePages} / ${d.pageCount} pages" else "Starting…"
                                else -> "Queued"
                            },
                            fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = if (d.state == Download.STATE_FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton({ scope.launch { app.downloads.remove(d.chapterId) } }) { Icon(Icons.Outlined.Close, "Cancel") }
                }
            }
        }
        for (g in groups) {
            item(key = "h-" + g[0].mangaSlug) { head(g[0].mangaTitle, "Delete all · ${g.sumOf { it.bytes } / 1_048_576} MB") { confirm = g } }
            items(g, key = { it.chapterId }) { d ->
                Row(Modifier.fillMaxWidth().clickable { onRead(d.chapterId, 0, d.cover) }.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(d.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${d.pageCount} pages", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    IconButton({ scope.launch { app.downloads.remove(d.chapterId) } }) { Icon(Icons.Outlined.DeleteOutline, "Delete", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
        if (all.isEmpty()) item { Text("Chapters you save for offline reading appear here.", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}
