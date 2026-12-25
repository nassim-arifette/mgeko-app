package app.mgeko.reader.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mgeko.reader.App
import app.mgeko.reader.site.Profile
import app.mgeko.reader.site.ReaderStats

@Composable
internal fun ProfileTabs(selected: Int, signedIn: Boolean, change: (Int) -> Unit) {
    Row(Modifier.widthIn(max = 760.dp).fillMaxWidth().padding(12.dp)
        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(18.dp)).padding(4.dp)) {
        listOf(if (signedIn) "Profile" else "Sign in", "Device", "Settings").forEachIndexed { index, label ->
            val active = selected == index
            Surface(selected = active, onClick = { change(index) }, modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp),
                color = if (active) MaterialTheme.colorScheme.surface else Color.Transparent,
                contentColor = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                shadowElevation = if (active) 2.dp else 0.dp) {
                Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                    Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
private fun Banner(content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.padding(horizontal = 12.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp))
        .background(Brush.linearGradient(listOf(Color(0xFF221A40), Color(0xFF513078), Color(0xFF862553))))) {
        Canvas(Modifier.matchParentSize()) {
            val center = Offset(size.width * .93f, size.height * .13f)
            for (i in 0..4) drawCircle(Color.White.copy(alpha = .065f), (46 + i * 18).dp.toPx(), center,
                style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
            for (x in 0..9) for (y in 0..5) {
                drawCircle(Color.White.copy(alpha = .16f), (1.7f - .12f * x).dp.toPx(),
                    Offset(size.width - (8 + x * 10).dp.toPx(), (9 + y * 10).dp.toPx()))
            }
        }
        Column(Modifier.fillMaxWidth().padding(18.dp), content = content)
    }
}

@Composable
internal fun GuestHeader() {
    Banner {
        Icon(Icons.Outlined.AutoStories, null, tint = Color.White, modifier = Modifier.size(32.dp))
        Text("Your Mgeko library", color = Color.White, style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 8.dp))
        Text("Sign in to sync your bookmarks and see your reading stats.", color = Color.White,
            style = MaterialTheme.typography.bodyMedium)
    }
    Spacer(Modifier.height(16.dp))
}

@Composable
private fun Metrics(values: List<Pair<String, String>>, columns: Int, onBanner: Boolean) {
    val ink = if (onBanner) Color.White else MaterialTheme.colorScheme.onSurface
    val scale = LocalDensity.current.fontScale
    val count = if (scale > 1.4f) 1 else columns
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for (line in values.chunked(count)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((name, value) in line) Column(Modifier.weight(1f)) {
                    Text(value, fontSize = 23.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, color = ink)
                    Text(name, style = MaterialTheme.typography.bodySmall, color = ink.copy(alpha = .85f))
                }
            }
        }
    }
}

@Composable
private fun Heading(label: String, detail: String = "") {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 22.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun ReaderProfile(
    app: App, user: String, account: Profile?, canEdit: Boolean, edit: () -> Unit,
    notifications: () -> Unit, onManga: (String) -> Unit,
) {
    var panel by remember(user) { mutableStateOf<ReaderStats?>(null) }
    var attempt by remember(user) { mutableIntStateOf(0) }
    var loading by remember(user) { mutableStateOf(true) }
    var failed by remember(user) { mutableStateOf(false) }
    LaunchedEffect(user, attempt) {
        loading = true
        failed = false
        try {
            panel = app.prefs.withSession { app.site.readerStats() }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        } finally {
            loading = false
        }
    }
    val name = account?.commentName?.takeIf { it.isNotBlank() } ?: user
    Banner {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.clip(CircleShape).background(Color.White).padding(3.dp)) {
                Avatar(account?.avatar.orEmpty(), name, 64)
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = Color.White,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(if (name == user) "Mgeko reader" else "@$user", style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = .85f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(notifications, Modifier.background(Color.Black.copy(alpha = .2f), CircleShape)) {
                Icon(Icons.Outlined.Notifications, "Notifications", tint = Color.White)
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 16.dp), color = Color.White.copy(alpha = .2f))
        panel?.let { Metrics(it.totals.toList(), 3, true) }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp), color = Color.White, trackColor = Color.White.copy(alpha = .18f))
        if (failed) Text("Could not refresh Mgeko stats.", color = Color.White)
        Row(Modifier.fillMaxWidth().padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(edit, enabled = canEdit, colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF41245F))) {
                Icon(Icons.Outlined.Edit, null, Modifier.size(16.dp))
                Text("Edit profile", Modifier.padding(start = 6.dp))
            }
            Spacer(Modifier.weight(1f))
            IconButton({ attempt++ }, enabled = !loading) {
                Icon(Icons.Outlined.Refresh, "Refresh reading stats", tint = Color.White)
            }
        }
    }
    panel?.let { stats ->
        if (stats.top.isNotEmpty()) {
            Heading("Most read", "Top ${stats.top.size}")
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                itemsIndexed(stats.top) { i, book ->
                    Column(Modifier.width(116.dp).clip(RoundedCornerShape(14.dp)).clickable { onManga(book.slug) }) {
                        Box {
                            Cover(book.cover, Modifier.fillMaxWidth())
                            Text("#${i + 1}", Modifier.padding(7.dp).background(if (i == 0) Color(0xFFFFCF68) else Color(0xFF201B30),
                                RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
                                color = if (i == 0) Color(0xFF372514) else Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                        Text(book.title, Modifier.padding(top = 8.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        Text(book.latest.orEmpty(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        } else Text("Your most-read series will appear here.", Modifier.padding(16.dp))
        if (stats.medals.isNotEmpty()) Achievements(stats.medals)
    }
}

@Composable
private fun Achievements(medals: Map<String, Boolean>) {
    val earned = medals.values.count { it }
    Heading("Achievements", "$earned / ${medals.size}")
    val colors = MaterialTheme.colorScheme
    LinearProgressIndicator({ earned.toFloat() / medals.size }, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        trackColor = colors.surfaceVariant)
    val columns = if (LocalDensity.current.fontScale > 1.25f) 1 else 2
    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (line in medals.toList().chunked(columns)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((label, unlocked) in line) {
                    Row(Modifier.weight(1f).background(if (unlocked) colors.secondaryContainer else colors.surfaceVariant,
                        RoundedCornerShape(16.dp)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (unlocked) Icons.Outlined.EmojiEvents else Icons.Outlined.Lock, null,
                            Modifier.size(26.dp), tint = if (unlocked) colors.onSecondaryContainer else colors.onSurfaceVariant)
                        Column(Modifier.padding(start = 9.dp)) {
                            Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                            Text(if (unlocked) "Earned" else "Locked", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun DeviceStats(app: App, onManga: (String) -> Unit) {
    val totals by remember(app) { app.db.read().watchTotals() }.collectAsState(null)
    val leaders by remember(app) { app.db.read().watchMostRead() }.collectAsState(emptyList())
    totals?.let { t ->
        Heading("On this device")
        Surface(Modifier.padding(horizontal = 14.dp), shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.padding(18.dp)) {
                Metrics(listOf("Chapters marked read" to t.chapters.toString(), "Series read" to t.series.toString(),
                    "Library series" to t.saved.toString(), "Offline chapters" to t.offline.toString()), 2, false)
                HorizontalDivider(Modifier.padding(vertical = 14.dp))
                Text("${t.newSeries} of ${t.saved} library series have an unread latest chapter. Includes synced and imported records.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (leaders.isNotEmpty()) {
        Heading("Most read", "Library & history")
        leaders.forEachIndexed { i, series ->
            Row(Modifier.fillMaxWidth().clickable { onManga(series.slug) }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("#${i + 1}", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                Text(series.title, Modifier.weight(1f).padding(horizontal = 12.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(if (series.chapters == 1) "1 chapter" else "${series.chapters} chapters", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
