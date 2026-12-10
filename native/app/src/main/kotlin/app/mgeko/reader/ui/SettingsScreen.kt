package app.mgeko.reader.ui

import app.mgeko.reader.SiteVerifyActivity
import app.mgeko.reader.data.Downloads
import androidx.compose.runtime.LaunchedEffect
import app.mgeko.reader.data.TrackerSync
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.size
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
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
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

/** A titled block of settings on its own rounded surface. */
@Composable
private fun Panel(title: String, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Group(title)
    androidx.compose.material3.Surface(
        shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
    ) { Column(Modifier.padding(vertical = 8.dp), content = content) }
}

/** A full-width row that opens or does something. */
@Composable
private fun Item(label: String, sub: String? = null, danger: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            if (sub != null) Text(sub, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!danger) Text("›", fontSize = 20.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ZoomRow(label: String, value: Float, min: Float, max: Float, step: Float, set: (Float) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        TextButton({ set((Math.round((value - step) * 20) / 20f).coerceIn(min, max)) }, enabled = value > min) { Text("−", fontSize = 20.sp) }
        TextButton({ set(1f) }) { Text("${Math.round(value * 100)}%") }
        TextButton({ set((Math.round((value + step) * 20) / 20f).coerceIn(min, max)) }, enabled = value < max) { Text("+", fontSize = 20.sp) }
    }
}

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
            note = try { block() } catch (e: Exception) { errorText(e) }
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
    var profile by remember { mutableStateOf<app.mgeko.reader.site.Profile?>(null) }
    var trackNote by rememberSaveable { mutableStateOf("") }
    var unmatched by remember { mutableStateOf(emptyList<Pair<String, String>>()) }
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
            val account by app.profile.collectAsState()
            LaunchedEffect(user) { runCatching { app.site.profile() }.onSuccess(app::setProfile) }
            val syncing by app.repo.syncing.collectAsState()
            // Header: picture in the middle over the app gradient, then the names.
            Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(18.dp))
                .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(androidx.compose.ui.graphics.Color(0xFFFF4F79), androidx.compose.ui.graphics.Color(0xFF8B5CFF))))
                .clickable(enabled = !busy) { run { profile = app.site.profile().also(app::setProfile); "" } }.padding(vertical = 22.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.clip(androidx.compose.foundation.shape.CircleShape).background(androidx.compose.ui.graphics.Color.White).padding(3.dp)) { Avatar(account?.avatar.orEmpty(), account?.commentName ?: user!!, 84) }
                    Text(account?.commentName ?: user!!, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = androidx.compose.ui.graphics.Color.White, modifier = Modifier.padding(top = 10.dp))
                    val under = listOfNotNull(user!!.takeIf { account?.commentName != null && account?.commentName != user }, account?.email?.takeIf { it.isNotEmpty() && it != user })
                    if (under.isNotEmpty()) Text(under.joinToString(" · "), fontSize = 13.sp, color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.85f), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 16.dp))
                }
            }
            androidx.compose.material3.Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f), modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 10.dp)) {
                Column(Modifier.padding(vertical = 4.dp)) {
                    Item("Edit profile", "Picture, comment name, email, password", enabled = !busy) { run { profile = app.site.profile().also(app::setProfile); "" } }
                    Item("Notifications", "Replies and votes on your comments", onClick = onNotifications)
                    Item("Sync bookmarks", if (syncing != null) syncing!!.ifEmpty { "Syncing…" } else "Library follows your mgeko bookmarks", enabled = !busy && syncing == null) {
                        run {
                            val problem = app.repo.sync { where, e -> app.log.add(where, e) }
                            if (problem == null) {
                                app.libraryRefreshedAt = System.currentTimeMillis()
                                "Library synced with your bookmarks."
                            } else problem
                        }
                    }
                    Item("Sign out", danger = true, enabled = !busy) { run { app.site.logout(); app.prefs.setUser(null); app.setProfile(null); "Signed out." } }
                }
            }
        } else {
            var name by rememberSaveable { mutableStateOf("") }
            var pass by rememberSaveable { mutableStateOf("") }
            var email by rememberSaveable { mutableStateOf("") }
            var creating by rememberSaveable { mutableStateOf(false) }
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Username") }, singleLine = true, modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.Username })
                OutlinedTextField(
                    pass, { pass = it }, label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.Password },
                )
                if (creating) OutlinedTextField(email, { email = it }, label = { Text("Email") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth())
                val siteLogin = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
                    if (r.resultCode == Activity.RESULT_OK) run { "Signed in. ${app.repo.importBookmarks()} series added from your bookmarks." }
                }
                if (creating) Button(enabled = !busy && name.isNotBlank() && email.isNotBlank() && pass.isNotEmpty(), onClick = {
                    run {
                        val (session, message) = app.site.signup(name.trim(), email.trim(), pass)
                        if (!session.loggedIn) throw IllegalStateException(message.ifEmpty { "The account could not be created." })
                        app.prefs.setUser(session.user ?: name.trim())
                        pass = ""
                        "Account created."
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("Create account") }
                else Button(enabled = !busy && name.isNotBlank() && pass.isNotEmpty(), onClick = {
                    run {
                        val session = app.site.login(name.trim(), pass)
                        if (!session.loggedIn) throw IllegalStateException("Wrong username or password.")
                        app.prefs.setUser(session.user ?: name.trim())
                        pass = ""
                        "Signed in. ${app.repo.importBookmarks()} series added from your bookmarks."
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("Sign in") }
                if (!creating) OutlinedButton(enabled = !busy, onClick = { siteLogin.launch(Intent(app, SiteLoginActivity::class.java)) }, modifier = Modifier.fillMaxWidth()) { Text("Use a saved password") }
                TextButton(onClick = { creating = !creating }) { Text(if (creating) "I have an account" else "Create an account") }
            }
        }
        profile?.let { p ->
            var mail by remember(p) { mutableStateOf(p.email) }
            var display by remember(p) { mutableStateOf(p.commentName ?: "") }
            var newPass by remember(p) { mutableStateOf("") }
            var again by remember(p) { mutableStateOf("") }
            var picture by remember(p) { mutableStateOf(p.avatar) }
            val context = androidx.compose.ui.platform.LocalContext.current
            val pickPicture = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()) { uri ->
                if (uri != null) run {
                    val bytes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }
                        ?: throw java.io.IOException("Could not read the picture.")
                    picture = app.site.uploadAvatar(bytes, context.contentResolver.getType(uri) ?: "image/jpeg")
                    app.setProfile(p.copy(avatar = picture))
                    "Picture changed."
                }
            }
            AlertDialog(
                onDismissRequest = { profile = null },
                title = { Text("Profile") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (p.commentName != null) Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (picture.isNotEmpty()) coil3.compose.AsyncImage(picture, null, Modifier.size(56.dp).clip(androidx.compose.foundation.shape.CircleShape), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                            OutlinedButton(enabled = !busy, onClick = {
                                pickPicture.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly))
                            }) { Text("Change picture") }
                        } else Text("The name and picture shown on comments can be set after your first comment.", style = MaterialTheme.typography.bodySmall)
                        if (p.commentName != null) OutlinedTextField(display, { display = it }, label = { Text("Name shown on comments") }, singleLine = true)
                        OutlinedTextField(mail, { mail = it }, label = { Text("Email") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                        OutlinedTextField(newPass, { newPass = it }, label = { Text("New password (optional)") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                        if (newPass.isNotEmpty()) OutlinedTextField(again, { again = it }, label = { Text("Confirm new password") }, singleLine = true, isError = again.isNotEmpty() && again != newPass, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                    }
                },
                confirmButton = {
                    TextButton(enabled = !busy, onClick = {
                        run {
                            if (newPass.isNotEmpty() && again != newPass) throw IllegalStateException("The two passwords do not match.")
                            if (p.commentName != null && display.trim() != p.commentName && display.isNotBlank()) app.site.changeCommentName(display.trim())
                            if (mail.trim() != p.email || newPass.isNotEmpty()) app.site.updateAccount(mail.trim(), newPass)
                            profile = null
                            runCatching { app.site.profile() }.onSuccess(app::setProfile)
                            "Profile saved."
                        }
                    }) { Text("Save") }
                },
                dismissButton = { TextButton(onClick = { profile = null }) { Text("Cancel") } },
            )
        }
        if (note.isNotEmpty()) Text(note, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))

        val blocked by app.repo.blocked.collectAsState()
        val verifySite = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            if (r.resultCode == Activity.RESULT_OK) note = "Verified. Syncing library…"
        }
        Panel("App") {
            Item(
                "Verify on mgeko.cc",
                if (blocked) "Cloudflare check needed to sync" else "Open mgeko.cc if requests fail with 403",
                enabled = !busy,
            ) { verifySite.launch(Intent(app, SiteVerifyActivity::class.java)) }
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
        Text("Checked about every 3 hours, when the phone is online.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))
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
        val logged by app.log.entries.collectAsState()
        var showLog by remember { mutableStateOf(false) }
        Item("Error log", if (logged.isEmpty()) "No errors recorded" else "${logged.size} recorded") { showLog = true }
        if (showLog) ErrorLogDialog(app) { showLog = false }
        }

        Panel("Downloads") {
        Toggle("Wi-Fi only", s.wifiOnlyDownloads) { v -> set { it.copy(wifiOnlyDownloads = v) } }
        if (Downloads.DOCUMENTS_OK) Choice("Save to", listOf("app" to "App storage", "documents" to "Documents/Mgeko"), s.downloadDir) { v -> set { it.copy(downloadDir = v) } }
        if (Downloads.DOCUMENTS_OK) {
            var found by remember { mutableStateOf<String?>(null) }
            val context = androidx.compose.ui.platform.LocalContext.current
            Row(Modifier.padding(horizontal = 4.dp)) {
                TextButton({
                    scope.launch {
                        val n = runCatching { app.downloads.importDocuments() }.onFailure { app.log.add("downloads.import", it) }.getOrDefault(0)
                        found = if (n > 0) "$n chapters added" else if (app.downloads.canReadAllFiles()) "Nothing new in Documents/Mgeko" else "Nothing readable. After a reinstall, allow file access first."
                    }
                }) { Text("Find chapters in Documents") }
                if (!app.downloads.canReadAllFiles()) TextButton({
                    context.startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, android.net.Uri.parse("package:" + context.packageName)))
                }) { Text("Allow file access") }
            }
            found?.let { Text(it, Modifier.padding(horizontal = 16.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        }

        Panel("Reader") {
        Choice("Mode", listOf("vertical" to "Vertical", "paged-ltr" to "Pages →", "paged-rtl" to "Pages ←"), s.readerMode) { v -> set { it.copy(readerMode = v) } }
        // The same two values as the − / + of the reader, one per mode.
        ZoomRow("Zoom · vertical", s.readerZoom, 0.5f, 3f, 0.1f) { v -> set { it.copy(readerZoom = v) } }
        ZoomRow("Zoom · pages", s.pagedZoom, 1f, 3f, 0.25f) { v -> set { it.copy(pagedZoom = v) } }
        Toggle("Gap between pages", s.readerGap) { v -> set { it.copy(readerGap = v) } }
        Toggle("Keep screen on", s.keepScreenOn) { v -> set { it.copy(keepScreenOn = v) } }
        }

        Panel("Backup") {
        Item("Export", "Library, history, read chapters and settings in one file", enabled = !busy) { exporter.launch("mgeko-backup.json") }
        Item("Import", "From a backup of this app or of version 2", enabled = !busy) { importer.launch(arrayOf("application/json", "text/plain", "*/*")) }
        }

        Panel("Tracking") {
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
                    unmatched = r.missing
                    trackNote = if (r.exported == 0) "No read series could be matched." else {
                        listSaver.launch("mgeko-list.xml")
                        "${r.exported} series in the file" + if (r.missing.isEmpty()) "." else ", ${r.missing.size} not found."
                    }
                    ""
                }
            }) { Text("Export a list file") }
            if (trackNote.isNotEmpty()) Text(trackNote, style = MaterialTheme.typography.bodySmall)
            TrackerAccounts(app, busy, ::run, unmatched.map { Triple(it.first, it.second, FILE) }) { slug -> unmatched = unmatched.filter { it.first != slug } }
        }
        }
    }
}

/** Direct sync: one row per service to connect or disconnect an account, and a button to send the progress now. */
@Composable
private fun TrackerAccounts(app: App, busy: Boolean, run: (suspend () -> String) -> Unit, fileMissing: List<Triple<String, String, String>>, onFileLinked: (String) -> Unit) {
    val sync = app.trackerSync
    val state by sync.state.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    var dialog by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("") }
    Text("Or send your progress straight to an account after each chapter.", style = MaterialTheme.typography.bodySmall)
    for (id in TrackerSync.ORDER) {
        val account = state.accounts[id]
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(TrackerSync.NAMES.getValue(id))
                Text(account?.user?.ifEmpty { "Connected" } ?: "Not connected", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (account != null) TextButton(onClick = { sync.disconnect(id) }) { Text("Disconnect") } else TextButton(onClick = { dialog = id }) { Text("Connect") }
        }
    }
    if (state.accounts.isNotEmpty()) {
        OutlinedButton(enabled = !busy, onClick = {
            run {
                val r = sync.sync { progress = it }
                progress = ""
                result = (listOf("${r.updated} updated") + (if (r.unmatched > 0) listOf("${r.unmatched} not found") else emptyList()) + r.errors).joinToString(", ") + "."
                ""
            }
        }) { Text("Sync now") }
        (progress.ifEmpty { result }).let { if (it.isNotEmpty()) Text(it, style = MaterialTheme.typography.bodySmall) }
    }
    var missing by remember { mutableStateOf(emptyList<Triple<String, String, String>>()) }
    LaunchedEffect(state.links, state.accounts) { missing = sync.unmatched() }
    var linking by remember { mutableStateOf<Triple<String, String, String>?>(null) }
    val toLink = fileMissing + missing
    if (toLink.isNotEmpty()) {
        Text("To link by hand", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        for (m in toLink) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(m.second, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    Text(if (m.third == FILE) "List file" else TrackerSync.NAMES.getValue(m.third), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = { linking = m }) { Text("Link") }
            }
        }
    }
    linking?.let { (slug, title, service) ->
        TrackerLinkDialog(app, slug, title, service, onLinked = { if (service == FILE) onFileLinked(slug) }) { linking = null }
    }
    dialog?.let { id ->
        val name = TrackerSync.NAMES.getValue(id)
        var first by remember(id) { mutableStateOf(if (id == TrackerSync.KITSU_KEY) "" else sync.clientId(id)) }
        var second by remember(id) { mutableStateOf("") }
        var error by remember(id) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (id == TrackerSync.KITSU_KEY) {
                        OutlinedTextField(first, { first = it }, label = { Text("Kitsu email") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                        OutlinedTextField(second, { second = it }, label = { Text("Kitsu password") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                    } else {
                        Text(
                            if (id == TrackerSync.ANILIST) "Create a client in AniList > Settings > Developer with mgeko://anilist as redirect URL, and paste its ID."
                            else "Create a client in MyAnimeList > API (type \"other\") with mgeko://mal as redirect URL, and paste its ID.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        OutlinedTextField(first, { first = it }, label = { Text("Client ID") }, singleLine = true)
                        if (id == TrackerSync.ANILIST) {
                            OutlinedTextField(second, { second = it }, label = { Text("Or paste an access token") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                            TextButton(enabled = !busy && second.isNotBlank(), onClick = {
                                run {
                                    try { sync.connectAniList(second); dialog = null } catch (e: java.io.IOException) { error = errorText(e) }
                                    ""
                                }
                            }) { Text("Use this token") }
                        }
                    }
                    if (error.isNotEmpty()) Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = {
                TextButton(enabled = !busy && first.isNotBlank(), onClick = {
                    run {
                        try {
                            if (id == TrackerSync.KITSU_KEY) {
                                sync.connectKitsu(first.trim(), second)
                            } else {
                                sync.setClientId(id, first)
                                context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(sync.signInUrl(id))))
                            }
                            dialog = null
                        } catch (e: java.io.IOException) {
                            error = errorText(e)
                        }
                        ""
                    }
                }) { Text(if (id == TrackerSync.KITSU_KEY) "Sign in" else "Continue") }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } },
        )
    }
}

private const val FILE = "file"

/** Picks by hand the entry of a series on a service, or in the list file when `service` is [FILE]. */
@Composable
fun TrackerLinkDialog(app: App, slug: String, title: String, service: String, onLinked: () -> Unit = {}, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var query by remember(slug, service) { mutableStateOf(title) }
    var results by remember(slug, service) { mutableStateOf<List<app.mgeko.reader.data.TrackerMatch>?>(null) }
    var error by remember(slug, service) { mutableStateOf("") }
    LaunchedEffect(query) {
        kotlinx.coroutines.delay(600)
        if (query.isBlank()) return@LaunchedEffect
        error = ""
        // The list file needs MyAnimeList ids, which AniList's public search gives.
        results = try { app.trackerSync.search(if (service == FILE) TrackerSync.ANILIST else service, query.trim()) } catch (e: java.io.IOException) { error = errorText(e); emptyList() }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(query, { query = it }, label = { Text("Search") }, singleLine = true)
                if (error.isNotEmpty()) Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                if (results?.isEmpty() == true && error.isEmpty()) Text("No result. Try another title.", style = MaterialTheme.typography.bodySmall)
                for (m in results.orEmpty().take(6)) {
                    val usable = service != FILE || m.malId != null
                    TextButton(enabled = usable, onClick = {
                        scope.launch {
                            if (service == FILE) app.trackers.setLink(slug, m) else app.trackerSync.setLink(slug, service, m.id.toString())
                            onLinked()
                            onClose()
                        }
                    }) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(m.title, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            (if (usable) m.alt.firstOrNull() else "No MyAnimeList page")?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (service != FILE) TextButton({ app.trackerSync.setLink(slug, service, TrackerSync.SKIP); onLinked(); onClose() }) { Text("Do not track") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Close") } },
    )
}

/** The trackers a series can be linked on: the list file and every connected account. */
@Composable
fun TrackingDialog(app: App, slug: String, title: String, onClose: () -> Unit) {
    val state by app.trackerSync.state.collectAsState()
    var service by remember { mutableStateOf<String?>(null) }
    service?.let { return TrackerLinkDialog(app, slug, title, it, onClose = onClose) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Tracking") },
        text = {
            Column {
                for (id in listOf(FILE) + TrackerSync.ORDER.filter { it in state.accounts }) {
                    val linked = if (id == FILE) null else state.links[slug]?.get(id)
                    TextButton({ service = id }) {
                        Text((if (id == FILE) "List file" else TrackerSync.NAMES.getValue(id)) + when { linked == TrackerSync.SKIP -> " · not tracked"; linked.isNullOrEmpty() -> ""; else -> " · linked" })
                    }
                }
                if (state.accounts.isEmpty()) Text("Connect AniList, MyAnimeList or Kitsu in Settings to link this series on an account.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onClose) { Text("Close") } },
    )
}

@Composable
private fun ErrorLogDialog(app: App, onClose: () -> Unit) {
    val entries by app.log.entries.collectAsState()
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Error log") },
        text = {
            androidx.compose.foundation.lazy.LazyColumn {
                if (entries.isEmpty()) item { Text("No errors recorded.") }
                items(entries.size) { i ->
                    val e = entries[entries.size - 1 - i]
                    Column(Modifier.padding(vertical = 6.dp)) {
                        Text(e.context + (if (e.count > 1) " ×${e.count}" else "") + " · " + timeAgo(e.at), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(e.message, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = { if (entries.isNotEmpty()) TextButton({ app.log.clear() }) { Text("Clear log") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Close") } },
    )
}
