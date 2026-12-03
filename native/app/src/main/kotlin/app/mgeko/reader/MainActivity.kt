package app.mgeko.reader

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.NavigationBar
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
import app.mgeko.reader.ui.HistoryScreen
import app.mgeko.reader.ui.HomeScreen
import app.mgeko.reader.ui.LibraryScreen
import app.mgeko.reader.ui.MangaScreen
import app.mgeko.reader.ui.MgekoTheme
import app.mgeko.reader.ui.SettingsScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as App
        val tabs = listOf("home" to "Home", "browse" to "Browse", "library" to "Library", "history" to "History", "settings" to "Settings")
        setContent {
            val settings by app.prefs.settings.collectAsState()
            MgekoTheme(settings.theme) {
                val nav = rememberNavController()
                val route = nav.currentBackStackEntryAsState().value?.destination?.route
                val openManga = { slug: String -> nav.navigate("manga/$slug") }
                val read = { chapter: String, page: Int, cover: String -> startActivity(ReaderActivity.intent(this, chapter, page, cover)) }
                Scaffold(bottomBar = {
                    NavigationBar {
                        for ((id, label) in tabs) NavigationBarItem(
                            selected = route == id,
                            onClick = { nav.navigate(id) { popUpTo("home") { saveState = true }; launchSingleTop = true; restoreState = true } },
                            icon = { Text(label.take(1), fontSize = 18.sp) },
                            label = { Text(label) },
                        )
                    }
                }) { pad ->
                    Box(Modifier.fillMaxSize().padding(pad)) {
                        NavHost(nav, "home") {
                            composable("home") { HomeScreen(app, openManga) }
                            composable("browse") { BrowseScreen(app, openManga) }
                            composable("library") { LibraryScreen(app, openManga) }
                            composable("history") { HistoryScreen(app, openManga, read) }
                            composable("settings") { SettingsScreen(app) }
                            composable("manga/{slug}") { MangaScreen(app, it.arguments?.getString("slug").orEmpty(), read) }
                        }
                    }
                }
            }
        }
    }
}
