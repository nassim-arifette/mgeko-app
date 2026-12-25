package app.mgeko.reader

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.DownloadDone
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.mgeko.reader.data.Release
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.sp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.mgeko.reader.reader.ReaderActivity
import app.mgeko.reader.ui.BrowseScreen
import app.mgeko.reader.ui.CommentsScreen
import app.mgeko.reader.ui.NotificationsScreen
import app.mgeko.reader.ui.DownloadsScreen
import app.mgeko.reader.ui.HistoryScreen
import app.mgeko.reader.ui.HomeScreen
import app.mgeko.reader.ui.LibraryScreen
import app.mgeko.reader.ui.MangaScreen
import app.mgeko.reader.ui.MgekoTheme
import app.mgeko.reader.ui.SettingsScreen

class MainActivity : ComponentActivity() {
    /** Route opened from a `mgeko://manga/{slug}` or `mgeko://comments/{location}` link. */
    private val deepLink = MutableStateFlow<String?>(null)

    private fun handle(intent: Intent?) {
        val u = intent?.data ?: return
        if (u.scheme == "mgeko" && (u.host == "anilist" || u.host == "mal")) {
            val app = application as App
            app.scope.launch(kotlinx.coroutines.Dispatchers.Main) {
                val text = try { app.trackerSync.handleAuthUrl(u.toString())?.let { "$it connected." } } catch (e: Exception) { e.message }
                if (text != null) android.widget.Toast.makeText(this@MainActivity, text, android.widget.Toast.LENGTH_LONG).show()
            }
            return
        }
        val id = u.pathSegments.firstOrNull() ?: return
        if (u.scheme == "mgeko" && (u.host == "manga" || u.host == "comments")) deepLink.value = "${u.host}/${Uri.encode(id)}"
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handle(intent)
        val app = application as App
        val tabs = listOf("home" to "Home", "browse" to "Browse", "library" to "Library", "history" to "History", "downloads" to "Downloads")
        setContent {
            val settings by app.prefs.settings.collectAsState()
            MgekoTheme(settings.theme) {
                val nav = rememberNavController()
                val link by deepLink.collectAsState()
                LaunchedEffect(link) { link?.let { nav.navigate(it); deepLink.value = null } }
                var update by remember { mutableStateOf<Release?>(null) }
                LaunchedEffect(Unit) { if (settings.autoUpdate) update = runCatching { app.updater.check() }.getOrNull() }
                update?.let { r ->
                    AlertDialog(
                        onDismissRequest = { update = null },
                        title = { Text("Update to v${r.version}?") },
                        text = { Text(r.notes.take(600)) },
                        confirmButton = {
                            TextButton({
                                update = null
                                android.widget.Toast.makeText(this@MainActivity, "Downloading v${r.version}…", android.widget.Toast.LENGTH_SHORT).show()
                                app.scope.launch {
                                    val err = runCatching { app.updater.install(r) }.exceptionOrNull()
                                    if (err != null) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                        android.widget.Toast.makeText(this@MainActivity, err.message ?: "Update failed.", android.widget.Toast.LENGTH_LONG).show()
                                    }
                                }
                            }) { Text("Download and install") }
                        },
                        dismissButton = { TextButton({ update = null }) { Text("Later") } },
                    )
                }
                val route = nav.currentBackStackEntryAsState().value?.destination?.route
                val openManga = { slug: String -> nav.navigate("manga/$slug") }
                val openComments = { location: String -> nav.navigate("comments/" + Uri.encode(location)) }
                val read = { chapter: String, page: Int, cover: String -> startActivity(ReaderActivity.intent(this, chapter, page, cover)) }
                val go = { id: String -> nav.navigate(id) { popUpTo("home"); launchSingleTop = true } }
                val tabIcon: @Composable (String) -> Unit = { id ->
                    Icon(
                        when (id) {
                            "home" -> Icons.Outlined.Home
                            "browse" -> Icons.Outlined.Search
                            "library" -> Icons.Outlined.BookmarkBorder
                            "history" -> Icons.Outlined.History
                            "downloads" -> Icons.Outlined.DownloadDone
                            else -> Icons.Outlined.Settings
                        },
                        contentDescription = null,
                    )
                }
                // A side rail on tablets and landscape, the bottom bar on phones.
                val wide = LocalConfiguration.current.screenWidthDp >= 720
                Scaffold(bottomBar = {
                    if (!wide) NavigationBar {
                        for ((id, label) in tabs) NavigationBarItem(selected = route == id, onClick = { go(id) }, icon = { tabIcon(id) }, label = { Text(label) })
                    }
                }) { pad ->
                    Row(Modifier.fillMaxSize().padding(pad)) {
                        if (wide) NavigationRail {
                            for ((id, label) in tabs) NavigationRailItem(selected = route == id, onClick = { go(id) }, icon = { tabIcon(id) }, label = { Text(label) })
                        }
                        NavHost(nav, "home", Modifier.weight(1f)) {
                            composable("home") { HomeScreen(app, openManga, read, { go("browse") }, { go("history") }, { nav.navigate("settings") }, { nav.navigate("notifications") }) }
                            composable("browse") { BrowseScreen(app, openManga) }
                            composable("library") { LibraryScreen(app, openManga, read) { nav.navigate("settings") } }
                            composable("history") { HistoryScreen(app, openManga, read) }
                            composable("downloads") { DownloadsScreen(app, read) }
                            composable("settings") { SettingsScreen(app, openManga) { nav.navigate("notifications") } }
                            composable("manga/{slug}") { MangaScreen(app, it.arguments?.getString("slug").orEmpty(), read, openManga) { genre -> app.browseRequest.value = "popular_all_time" to genre; go("browse") } }
                            composable("comments/{location}") { CommentsScreen(app, it.arguments?.getString("location").orEmpty()) }
                            composable("notifications") { NotificationsScreen(app, openComments) }
                        }
                    }
                }
            }
        }
    }
}
