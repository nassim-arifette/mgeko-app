package app.mgeko.reader.ui

import app.mgeko.reader.rememberOpenSite

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mgeko.reader.App
import app.mgeko.reader.site.Comment
import app.mgeko.reader.site.threadOrder
import app.mgeko.reader.site.Notif
import app.mgeko.reader.site.notifParts
import app.mgeko.reader.site.shortAge
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch

private val SORTS = listOf("top" to "Top", "newest" to "Newest", "oldest" to "Oldest")

/** Replaces the comment `id` anywhere in the thread tree; `change` returning null removes it. */
private fun List<Comment>.edit(id: Long, change: (Comment) -> Comment?): List<Comment> = mapNotNull { c ->
    if (c.id == id) change(c) else if (c.replies.isEmpty()) c else c.copy(replies = c.replies.edit(id, change))
}

/**
 * `composerFirst` puts the comment field under the sort chips instead of under the list. `embedded` also lays everything out at
 * full height without scrolling, for a parent that does the scrolling.
 * `header` is shown above the comments and scrolls away with them (the series page puts its top part there).
 */
@Composable
fun CommentsScreen(app: App, location: String, composerFirst: Boolean = false, embedded: Boolean = false, header: (androidx.compose.foundation.lazy.LazyListScope.() -> Unit)? = null) {
    var sort by rememberSaveable { mutableStateOf("top") }
    var items by remember { mutableStateOf<List<Comment>>(emptyList()) }
    var page by remember { mutableIntStateOf(1) }
    var lastPage by remember { mutableIntStateOf(1) }
    var state by remember { mutableStateOf<Load<Unit>>(Load.Busy) }
    var attempt by remember { mutableIntStateOf(0) }
    var draft by rememberSaveable { mutableStateOf("") }
    var spoiler by rememberSaveable { mutableStateOf(false) }
    var replyTo by remember { mutableStateOf<Comment?>(null) }
    var editing by remember { mutableStateOf<Comment?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val user by app.prefs.user.collectAsState()
    val scope = rememberCoroutineScope()

    val retryComments: () -> Unit = { state = Load.Busy; attempt++ }
    val openSite = rememberOpenSite(onReturn = retryComments)
    val sitePath = if (composerFirst) "/reader/en/${android.net.Uri.encode(location)}/" else "/"
    fun act(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        note = null
        scope.launch {
            try {
                block()
            } catch (e: Exception) {
                note = errorText(e)
            }
            busy = false
        }
    }

    LaunchedEffect(location, sort, attempt) {
        state = try {
            val r = app.comments.list(location, 1, sort)
            items = r.items
            page = r.page
            lastPage = r.lastPage
            Load.Ok(Unit)
        } catch (e: Exception) {
            Load.Failed(e, "Could not load the comments.")
        }
    }

    Column(if (embedded) Modifier.fillMaxWidth().imePadding() else Modifier.fillMaxSize().imePadding()) {
        val sorts: @Composable () -> Unit = {
            LazyRow(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(SORTS) { (id, label) -> FilterChip(sort == id, { sort = id; state = Load.Busy }, { Text(label) }) }
            }
        }
        val row: @Composable (Comment) -> Unit = { c ->
            CommentRow(
                c, depth = 0,
                onVote = { t, up -> act { val (l, d, _) = app.comments.vote(t.id, up); items = items.edit(t.id) { it.copy(likes = l, dislikes = d) } } },
                onReply = { t -> editing = null; replyTo = t },
                onEdit = { t -> act { val full = if (t.truncated) app.comments.full(location, t.id) else t; replyTo = null; editing = full; draft = full.text } },
                onDelete = { t -> act { app.comments.delete(t.id); items = items.edit(t.id) { null } } },
                onExpand = { t -> act { val full = app.comments.full(location, t.id); items = items.edit(t.id) { it.copy(text = full.text, images = full.images, truncated = false) } } },
                onMoreReplies = { t ->
                    act {
                        val (more, next) = app.comments.replies(location, t.id, t.nextReplyPage ?: 1)
                        val have = t.replies.mapTo(HashSet()) { it.id }
                        items = items.edit(t.id) { it.copy(replies = it.replies + more.filter { r -> r.id !in have }, nextReplyPage = next) }
                    }
                },
            )
        }
        val more: @Composable () -> Unit = {
            TextButton({ act { val r = app.comments.list(location, page + 1, sort); val have = items.mapTo(HashSet()) { it.id }; items = items + r.items.filter { it.id !in have }; page = r.page; lastPage = r.lastPage } }, Modifier.fillMaxWidth()) { Text("More comments") }
        }
        val composer: @Composable () -> Unit = {
            note?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 12.dp)) }
            if (user == null) {
                Text("Sign in from Settings to comment.", Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
            } else {
                val target = editing ?: replyTo
                if (target != null) Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (editing != null) "Editing your comment" else "Replying to ${target.author}", Modifier.weight(1f), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton({ if (editing != null) draft = ""; editing = null; replyTo = null }) { Text("Cancel") }
                }
                Row(Modifier.padding(start = 12.dp, end = 4.dp, bottom = 6.dp), verticalAlignment = Alignment.Bottom) {
                    OutlinedTextField(draft, { draft = it }, placeholder = { Text("Add a comment") }, modifier = Modifier.weight(1f).heightIn(max = 140.dp))
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (editing == null) Text(if (spoiler) "Spoiler ✓" else "Spoiler", fontSize = 11.sp, color = if (spoiler) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.clickable { spoiler = !spoiler }.padding(6.dp))
                        TextButton(enabled = !busy && draft.isNotBlank(), onClick = {
                            act {
                                val text = draft.trim()
                                val e = editing
                                val r = replyTo
                                if (e != null) {
                                    app.comments.edit(e.id, text)
                                    items = items.edit(e.id) { it.copy(text = text, truncated = false) }
                                } else {
                                    val made = app.comments.add(location, text, spoiler, r?.id)
                                    // A reply is attached to its thread; anything the site does not echo back is fetched again.
                                    if (made == null) attempt++
                                    else if (r == null) items = listOf(made) + items
                                    else {
                                        val root = items.firstOrNull { it.id == r.id || it.replies.any { x -> x.id == r.id } }
                                        if (root == null) attempt++ else items = items.edit(root.id) { it.copy(replies = it.replies + made, replyCount = it.replyCount + 1) }
                                    }
                                }
                                draft = ""; spoiler = false; editing = null; replyTo = null
                            }
                        }) { Text(if (editing != null) "Save" else "Send") }
                    }
                }
            }
        }
        if (embedded) {
            sorts()
            composer()
            when (val now = state) {
                Load.Busy -> Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { androidx.compose.material3.CircularProgressIndicator() }
                is Load.Failed -> Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(now.message, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (now.challenge) TextButton({ openSite(sitePath) }) { Text("Open in browser") }
                    TextButton(retryComments) { Text("Retry") }
                }
                is Load.Ok -> {
                    if (items.isEmpty()) Text("No comments yet.", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    for (c in items) androidx.compose.runtime.key(c.id) { row(c) }
                    if (page < lastPage) more()
                }
            }
            return@Column
        }
        if (header == null) sorts()
        if (composerFirst) composer()
        // Under a header the list is always there, so the header stays while the comments load or fail.
        LoadBox(if (header == null) state else Load.Ok(Unit), retryComments, Modifier.weight(1f), sitePath) {
            LazyColumn(Modifier.weight(1f)) {
                if (header != null) {
                    header()
                    item { sorts() }
                    val now = state
                    if (now == Load.Busy) item { Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { androidx.compose.material3.CircularProgressIndicator() } }
                    if (now is Load.Failed) item {
                        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(now.message, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (now.challenge) TextButton({ openSite(sitePath) }) { Text("Open in browser") }
                            TextButton(retryComments) { Text("Retry") }
                        }
                    }
                    if (now !is Load.Ok) return@LazyColumn
                }
                if (items.isEmpty()) item { Text("No comments yet.", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(items, key = { it.id }) { c -> row(c) }
                if (page < lastPage) item { more() }
            }
        }
        if (!composerFirst) composer()
    }
}

@Composable
private fun CommentRow(
    c: Comment,
    depth: Int,
    onVote: (Comment, Boolean) -> Unit,
    onReply: (Comment) -> Unit,
    onEdit: (Comment) -> Unit,
    onDelete: (Comment) -> Unit,
    onExpand: (Comment) -> Unit,
    onMoreReplies: (Comment) -> Unit,
) {
    var revealed by remember(c.id) { mutableStateOf(!c.spoiler) }
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    // Deep answers stop moving right after a few levels, so the text keeps a readable width.
    Column(Modifier.fillMaxWidth().padding(start = (12 + 22 * minOf(depth, 4)).dp, end = 12.dp, top = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(c.thumb.ifEmpty { null }, null, contentScale = ContentScale.Crop, modifier = Modifier.size(28.dp).clip(CircleShape))
            Text(c.author, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false).padding(start = 8.dp))
            if (c.role.isNotEmpty()) Text(c.role, fontSize = 10.sp, maxLines = 1, softWrap = false, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 6.dp))
            Text(c.added, fontSize = 11.sp, maxLines = 1, softWrap = false, color = dim, modifier = Modifier.padding(start = 8.dp))
        }
        if (c.replyTo != null && depth > 0) Text("@${c.replyTo}", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 4.dp))
        if (!revealed) {
            Text("Spoiler: tap to show", color = dim, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp).clickable { revealed = true })
        } else {
            if (c.text.isNotEmpty()) Text(c.text, fontSize = 14.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 4.dp))
            for (src in c.images) AsyncImage(src, null, contentScale = ContentScale.Fit, modifier = Modifier.padding(top = 6.dp).heightIn(max = 220.dp).clip(RoundedCornerShape(8.dp)))
            if (c.truncated) Text("Show more", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp, modifier = Modifier.clickable { onExpand(c) }.padding(vertical = 4.dp))
        }
        Row(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("👍 ${c.likes}", fontSize = 12.sp, color = dim, modifier = Modifier.clickable { onVote(c, true) }.padding(vertical = 6.dp))
            Text("👎 ${c.dislikes}", fontSize = 12.sp, color = dim, modifier = Modifier.clickable { onVote(c, false) }.padding(vertical = 6.dp))
            Text("Reply", fontSize = 12.sp, color = dim, modifier = Modifier.clickable { onReply(c) }.padding(vertical = 6.dp))
            if (c.canEdit) Text("Edit", fontSize = 12.sp, color = dim, modifier = Modifier.clickable { onEdit(c) }.padding(vertical = 6.dp))
            if (c.canDelete) Text("Delete", fontSize = 12.sp, color = dim, modifier = Modifier.clickable { onDelete(c) }.padding(vertical = 6.dp))
        }
    }
    if (depth == 0) {
        for ((r, d) in remember(c.replies) { threadOrder(c) }) androidx.compose.runtime.key(r.id) { CommentRow(r, d, onVote, onReply, onEdit, onDelete, onExpand, onMoreReplies) }
        if (c.nextReplyPage != null) Text("More replies", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp, modifier = Modifier.padding(start = 40.dp).clickable { onMoreReplies(c) }.padding(vertical = 6.dp))
    }
}

@Composable
fun NotificationsScreen(app: App, onOpen: (String) -> Unit) {
    var items by remember { mutableStateOf<List<Notif>>(emptyList()) }
    var state by remember { mutableStateOf<Load<Unit>>(Load.Busy) }
    var attempt by remember { mutableIntStateOf(0) }
    var page by remember { mutableIntStateOf(1) }
    var hasNext by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(attempt) {
        state = try {
            val (list, next) = app.comments.notifications(1)
            items = list; page = 1; hasNext = next
            Load.Ok(Unit)
        } catch (e: Exception) {
            if (app.prefs.user.value == null) Load.Failed("Sign in from Settings to see your notifications.")
            else Load.Failed(e, "Could not load notifications.")
        }
    }
    LoadBox(state, { state = Load.Busy; attempt++ }) {
        val unread = items.count { !it.read }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
            item {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Notifications", fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                        if (items.isNotEmpty()) Text(if (unread > 0) "$unread unread" else "All read", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (unread > 0) TextButton({ scope.launch { runCatching { app.comments.readAllNotifications() }; items = items.map { it.copy(read = true) } } }) {
                        Icon(Icons.Outlined.DoneAll, null, Modifier.size(18.dp))
                        Text("Mark all read", Modifier.padding(start = 6.dp))
                    }
                }
            }
            if (items.isEmpty()) item {
                Column(Modifier.fillMaxWidth().padding(top = 96.dp, start = 32.dp, end = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Outlined.Notifications, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("No notifications", Modifier.padding(top = 12.dp), fontWeight = FontWeight.Medium)
                    Text("Replies and likes on your comments appear here.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                }
            }
            items(items, key = { it.id }) { n ->
                val p = remember(n.text) { notifParts(n.text) }
                val accent = if (p.liked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary
                Row(
                    Modifier.animateItem().padding(horizontal = 12.dp, vertical = 4.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp))
                        .background(if (n.read) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surfaceContainerHigh)
                        .clickable {
                            scope.launch { runCatching { app.comments.readNotification(n.id) } }
                            items = items.map { if (it.id == n.id) it.copy(read = true) else it }
                            if (n.location.isNotEmpty()) onOpen(n.location)
                        }.padding(start = 12.dp, top = 12.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Box(Modifier.size(38.dp).clip(CircleShape).background(accent.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                        Icon(if (p.liked) Icons.Outlined.FavoriteBorder else Icons.AutoMirrored.Outlined.Reply, null, Modifier.size(20.dp), tint = accent)
                    }
                    Column(Modifier.padding(start = 12.dp).weight(1f)) {
                        Text(
                            buildAnnotatedString {
                                if (p.actor.isNotEmpty()) { withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(p.actor) }; append(" ") }
                                append(p.action)
                            },
                            fontSize = 14.sp, lineHeight = 19.sp, color = if (n.read) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        )
                        p.title?.let { Text(listOfNotNull(it, p.chapter).joinToString(" · "), fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp)) }
                        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (!n.read) Box(Modifier.padding(end = 6.dp).size(7.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                            Text(shortAge(n.created), fontSize = 12.sp, color = if (n.read) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary)
                        }
                    }
                    IconButton({
                        scope.launch { runCatching { app.comments.deleteNotification(n.id) } }
                        items = items.filter { it.id != n.id }
                    }, Modifier.size(40.dp)) { Icon(Icons.Outlined.Close, "Delete notification", Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
            if (hasNext) item {
                TextButton({
                    if (!loadingMore) scope.launch {
                        loadingMore = true
                        runCatching { app.comments.notifications(page + 1) }.onSuccess { (l, nx) -> items = (items + l).distinctBy { it.id }; page++; hasNext = nx }
                        loadingMore = false
                    }
                }, Modifier.fillMaxWidth()) { Text(if (loadingMore) "Loading…" else "Load more") }
            }
        }
    }
}
