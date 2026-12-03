package app.mgeko.reader.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.Manifest
import androidx.compose.foundation.layout.FlowRow
import android.app.Activity
import android.content.Intent
import app.mgeko.reader.SiteLoginActivity
import android.os.Build
import app.mgeko.reader.App
import app.mgeko.reader.BuildConfig
import app.mgeko.reader.data.ChapterCheckWorker
import app.mgeko.reader.data.Backup
import app.mgeko.reader.data.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun Group(title: String) = Text(title, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 16.dp, top = 22.dp, bottom = 4.dp))

@Composable
private fun Toggle(label: String, on: Boolean, set: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { set(!on) }.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(on, set)
    }
}

@Composable
private fun Choice(label: String, options: List<Pair<String, String>>, value: String, set: (String) -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
        Text(label)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for ((id, name) in options) FilterChip(value == id, { set(id) }, { Text(name) }) }
    }
}

@Composable
fun SettingsScreen(app: App, onNotifications: () -> Unit = {}) {
    val s by app.prefs.settings.collectAsState()
    val user by app.prefs.user.collectAsState()
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    fun set(f: (Settings) -> Settings) { scope.launch { app.prefs.update(f) } }
    fun run(block: suspend () -> String) {
        if (busy) return
        busy = true
        scope.launch {
            note = try { block() } catch (e: Exception) { e.message ?: "Something went wrong." }
            busy = false
        }
    }
    val backup = remember { Backup(app.db, app.prefs) }
    val listSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/xml")) { uri ->
        if (uri != null) run {
            withContext(Dispatchers.IO) { app.contentResolver.openOutputStream(uri)!!.use { it.write(app.trackers.lastXml.toByteArray()) } }
            "List file saved."
        }
    }
    var trackNote by rememberSaveable { mutableStateOf("") }
    var unmatched by rememberSaveable { mutableStateOf("") }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) run {
            val text = backup.export()
            withContext(Dispatchers.IO) { app.contentResolver.openOutputStream(uri)!!.use { it.write(text.toByteArray()) } }
            "Backup saved."
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) run {
            val text = withContext(Dispatchers.IO) { app.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() } }
            "Backup imported: ${backup.import(text)} series."
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        Group("Account")
        if (user != null) {
            Text(user!!, Modifier.padding(horizontal = 16.dp), fontWeight = FontWeight.Medium)
            FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = !busy, onClick = { run { "${app.repo.importBookmarks()} new series added from your bookmarks." } }) { Text("Import bookmarks") }
                OutlinedButton(onClick = onNotifications) { Text("Notifications") }
                OutlinedButton(enabled = !busy, onClick = { run { app.site.logout(); app.prefs.setUser(null); "Signed out." } }) { Text("Sign out") }
            }
        } else {
            var name by rememberSaveable { mutableStateOf("") }
            var pass by rememberSaveable { mutableStateOf("") }
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Username") }, singleLine = true, modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.Username })
                OutlinedTextField(
                    pass, { pass = it }, label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.Password },
                )
                val siteLogin = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
                    if (r.resultCode == Activity.RESULT_OK) run { "Signed in. ${app.repo.importBookmarks()} series added from your bookmarks." }
                }
                OutlinedButton(enabled = !busy, onClick = { siteLogin.launch(Intent(app, SiteLoginActivity::class.java)) }, modifier = Modifier.fillMaxWidth()) { Text("Use a saved password") }
                Button(enabled = !busy && name.isNotBlank() && pass.isNotEmpty(), onClick = {
                    run {
                        val session = app.site.login(name.trim(), pass)
                        if (!session.loggedIn) throw IllegalStateException("Wrong username or password.")
                        app.prefs.setUser(session.user ?: name.trim())
                        pass = ""
                        "Signed in. ${app.repo.importBookmarks()} series added from your bookmarks."
                    }
                }) { Text("Sign in") }
            }
        }
        if (note.isNotEmpty()) Text(note, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))

        Group("App")
        Choice("Theme", listOf("system" to "System", "light" to "Light", "dark" to "Dark"), s.theme) { v -> set { it.copy(theme = v) } }
        Toggle("Hide mature series", s.safeMode) { v -> set { it.copy(safeMode = v) } }

        val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            set { it.copy(notifyNewChapters = ok) }
            ChapterCheckWorker.schedule(app, ok)
            if (!ok) note = "Notifications are blocked for Mgeko in Android's settings."
        }
        Toggle("Notify new chapters", s.notifyNewChapters) { v ->
            if (v && Build.VERSION.SDK_INT >= 33) askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
            else { set { it.copy(notifyNewChapters = v) }; ChapterCheckWorker.schedule(app, v) }
        }
        Toggle("Check for updates at launch", s.autoUpdate) { v -> set { it.copy(autoUpdate = v) } }
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Version ${BuildConfig.VERSION_NAME}", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(enabled = !busy, onClick = {
                run {
                    val r = app.updater.check() ?: return@run "Mgeko is up to date."
                    app.updater.install(r)
                    "Update ${r.version} downloaded: confirm the installation."
                }
            }) { Text("Update") }
        }

        Group("Downloads")
        Toggle("Wi-Fi only", s.wifiOnlyDownloads) { v -> set { it.copy(wifiOnlyDownloads = v) } }

        Group("Reader")
        Choice("Mode", listOf("vertical" to "Vertical", "paged-ltr" to "Pages →", "paged-rtl" to "Pages ←"), s.readerMode) { v -> set { it.copy(readerMode = v) } }
        Toggle("Gap between pages", s.readerGap) { v -> set { it.copy(readerGap = v) } }
        Toggle("Keep screen on", s.keepScreenOn) { v -> set { it.copy(keepScreenOn = v) } }

        Group("Backup")
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(enabled = !busy, onClick = { exporter.launch("mgeko-backup.json") }) { Text("Export") }
            OutlinedButton(enabled = !busy, onClick = { importer.launch(arrayOf("application/json", "text/plain", "*/*")) }) { Text("Import") }
        }

        Group("Tracking")
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("A list file for MyAnimeList, AniList or Kitsu with the last chapter read of each bookmarked series.", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(enabled = !busy, onClick = {
                run {
                    val r = try {
                        app.trackers.exportList { done, total -> trackNote = "Matching series $done / $total" }
                    } catch (e: java.io.IOException) {
                        trackNote = e.message ?: "Could not reach AniList."
                        return@run ""
                    }
                    unmatched = r.missing.joinToString(", ")
                    trackNote = if (r.exported == 0) "No read series could be matched." else {
                        listSaver.launch("mgeko-list.xml")
                        "${r.exported} series in the file" + if (r.missing.isEmpty()) "." else ", ${r.missing.size} not found."
                    }
                    ""
                }
            }) { Text("Export a list file") }
            if (trackNote.isNotEmpty()) Text(trackNote, style = MaterialTheme.typography.bodySmall)
            if (unmatched.isNotEmpty()) Text("Not found: $unmatched", style = MaterialTheme.typography.bodySmall)
        }
    }
}
