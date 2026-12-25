package app.mgeko.reader.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mgeko.reader.site.MangaCard

@Composable
internal fun Spotlight(cards: List<MangaCard>, details: (String) -> Unit, read: (MangaCard) -> Unit) {
    val pager = rememberPagerState { cards.size }
    HorizontalPager(pager, contentPadding = PaddingValues(horizontal = 12.dp), pageSpacing = 8.dp) { index ->
        val card = cards[index]
        Surface(
            onClick = { details(card.slug) }, shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth(),
        ) {
            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Cover(card.cover, Modifier.width(100.dp))
                Column(Modifier.weight(1f).padding(start = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("SPOTLIGHT   ${index + 1} / ${cards.size}", style = MaterialTheme.typography.labelSmall,
                        letterSpacing = 1.sp, fontWeight = FontWeight.Bold)
                    Text(card.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                        maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(stars(card.rating), card.badge, card.latest).joinToString("  ·  "),
                        style = MaterialTheme.typography.bodySmall)
                    if (card.latestId != null) Button({ read(card) }) { Text("Read latest") }
                    else TextButton({ details(card.slug) }) { Text("Series details") }
                }
            }
        }
    }
}

@Composable
internal fun UpdateRow(card: MangaCard, details: (String) -> Unit, read: (MangaCard) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { details(card.slug) }.padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Cover(card.cover, Modifier.width(64.dp))
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(card.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
            val facts = listOfNotNull(stars(card.rating), card.views?.let { "♥ $it" }, card.updated)
            if (facts.isNotEmpty()) Text(facts.joinToString("   ·   "), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (card.latestId != null) {
                TextButton({ read(card) }, contentPadding = PaddingValues(horizontal = 0.dp)) {
                    Text(card.latest ?: "Read latest", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            } else card.latest?.let { Text(it, style = MaterialTheme.typography.labelMedium) }
        }
    }
}
