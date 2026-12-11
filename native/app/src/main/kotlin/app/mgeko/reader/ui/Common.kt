package app.mgeko.reader.ui

import app.mgeko.reader.SiteVerifyActivity
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.filled.Star
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage

/** What a screen shows while its data is on the way, or after it failed. */
sealed interface Load<out T> {
    data object Busy : Load<Nothing>
    data class Ok<T>(val value: T) : Load<T>
    data class Failed(val message: String) : Load<Nothing> {
        constructor(error: Throwable, fallback: String = "Something went wrong.") : this(errorText(error, fallback))
    }
}

@Composable
fun <T> LoadBox(state: Load<T>, onRetry: () -> Unit, modifier: Modifier = Modifier, content: @Composable (T) -> Unit) {
    when (state) {
        is Load.Ok -> content(state.value)
        Load.Busy -> Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        is Load.Failed -> {
            val ctx = androidx.compose.ui.platform.LocalContext.current
            val verify = androidx.activity.compose.rememberLauncherForActivityResult(
                androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
            ) { if (it.resultCode == android.app.Activity.RESULT_OK) onRetry() }
            Column(modifier.fillMaxSize().padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                Text(state.message, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (state.message.contains("security check")) {
                    Button(
                        onClick = { verify.launch(android.content.Intent(ctx, SiteVerifyActivity::class.java)) },
                        modifier = Modifier.padding(top = 16.dp),
                    ) { Text("Verify on mgeko.cc") }
                    androidx.compose.material3.OutlinedButton(onClick = onRetry, modifier = Modifier.padding(top = 8.dp)) { Text("Retry") }
                } else {
                    Button(onClick = onRetry, modifier = Modifier.padding(top = 16.dp)) { Text("Retry") }
                }
            }
        }
    }
}

@Composable
fun Cover(url: String, modifier: Modifier = Modifier) {
    AsyncImage(
        model = url,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier.aspectRatio(0.7f).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
    )
}

@Composable
fun MangaTile(title: String, cover: String, sub: String?, badge: String? = null, rating: Double? = null, onClick: () -> Unit) {
    Column(Modifier.clickable(onClick = onClick)) {
        Box {
            Cover(cover, Modifier.fillMaxWidth())
            if (rating != null && rating > 0) Row(
                Modifier.align(Alignment.BottomStart).padding(6.dp).clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = 0.65f)).padding(horizontal = 5.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.Star, null, Modifier.size(12.dp), tint = Color(0xFFFFC94D))
                Text(String.format(java.util.Locale.US, "%.1f", rating), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 2.dp))
            }
            if (badge != null) Text(
                badge, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(6.dp).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.primary).padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 6.dp))
        if (!sub.isNullOrEmpty()) Text(sub, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Cover grid whose column count follows the width, so phones get 3 columns and tablets more. */
@Composable
fun MangaGrid(modifier: Modifier = Modifier, state: LazyGridState = rememberLazyGridState(), padding: PaddingValues = PaddingValues(12.dp), content: LazyGridScope.() -> Unit) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(104.dp), state = state, modifier = modifier.fillMaxSize(), contentPadding = padding,
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(14.dp), content = content,
    )
}

/** The site's "2 months, 3 weeks" shortened to its first unit: "2 months". */
fun shortAgo(ago: String): String {
    val m = Regex("^(\\d+)\\s+(year|month|week|day|hour|minute|second)s?", RegexOption.IGNORE_CASE).find(ago.trim()) ?: return ago.substringBefore(',').trim()
    val n = m.groupValues[1]
    return when (val unit = m.groupValues[2].lowercase()) {
        "minute" -> "$n min"
        "second" -> "$n s"
        else -> "$n $unit" + if (n == "1") "" else "s"
    }
}

fun timeAgo(at: Long, now: Long = System.currentTimeMillis()): String {
    val m = (now - at) / 60_000
    return when {
        m < 1 -> "just now"
        m < 60 -> "${m}m ago"
        m < 1440 -> "${m / 60}h ago"
        m < 43_200 -> "${m / 1440}d ago"
        m < 525_600 -> "${m / 43_200}mo ago"
        else -> "${m / 525_600}y ago"
    }
}

/** A sentence for the user: network failures read the same everywhere instead of showing the resolver's text. */
fun errorText(e: Throwable, fallback: String = "Something went wrong."): String = when (e) {
    is java.net.UnknownHostException, is java.net.ConnectException, is java.net.SocketTimeoutException -> "No connection. Saved chapters stay readable."
    else -> e.message ?: fallback
}

/** The account picture as a disc, or the first letter of `name` when there is none. */
@Composable
fun Avatar(url: String, name: String, size: Int) {
    val shape = androidx.compose.foundation.shape.CircleShape
    if (url.isNotEmpty()) AsyncImage(url, null, Modifier.size(size.dp).clip(shape), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
    else Box(Modifier.size(size.dp).clip(shape).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
        Text(name.take(1).uppercase(), color = MaterialTheme.colorScheme.onPrimary, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, fontSize = (size * 0.42f).sp)
    }
}
