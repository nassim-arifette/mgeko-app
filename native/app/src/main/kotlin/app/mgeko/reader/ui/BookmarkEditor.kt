package app.mgeko.reader.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mgeko.reader.App
import app.mgeko.reader.site.ShelfConflict
import app.mgeko.reader.site.ShelfEdit
import app.mgeko.reader.site.readingStatuses
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun BookmarkEditor(app: App, slug: String?, title: String, dismiss: () -> Unit) {
    var original by remember { mutableStateOf<ShelfEdit?>(null) }
    var draft by remember { mutableStateOf<ShelfEdit?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var rename by remember { mutableStateOf<Int?>(null) }
    var deleting by remember { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(reload) {
        original = null
        draft = null
        error = null
        try {
            val state = app.prefs.withSession { app.site.openShelf(slug) }
            original = state
            draft = state
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = errorText(e, "Could not load bookmarks.")
        }
    }
    val state = draft
    val before = original
    AlertDialog(
        onDismissRequest = { if (!saving) dismiss() },
        title = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                when {
                    error != null -> {
                        Text(error.orEmpty(), color = MaterialTheme.colorScheme.error)
                        TextButton({ reload++ }) { Text("Reload from Mgeko") }
                    }
                    state == null || saving -> {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(if (saving) "Saving to Mgeko…" else "Loading bookmarks…", Modifier.padding(top = 12.dp))
                    }
                    else -> {
                        if (state.bookId != null) {
                            Text("Reading status", style = MaterialTheme.typography.titleMedium)
                            for (label in readingStatuses) Row(
                                Modifier.fillMaxWidth().clickable { draft = state.withStatus(label) }.heightIn(min = 48.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(label == state.status, null)
                                Text(label, Modifier.padding(start = 12.dp))
                            }
                            HorizontalDivider(Modifier.padding(vertical = 10.dp))
                            Text("Collections", style = MaterialTheme.typography.titleMedium)
                        }
                        state.folders.forEachIndexed { index, folder ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                if (state.bookId != null) {
                                    Row(Modifier.weight(1f).clickable { draft = state.toggle(index) }.heightIn(min = 48.dp),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(state.bookId in folder.ids, null)
                                        Text(folder.name, Modifier.padding(start = 12.dp))
                                    }
                                } else {
                                    Text("${folder.name} (${folder.ids.size})", Modifier.weight(1f))
                                    IconButton({ rename = index }) { Icon(Icons.Outlined.Edit, "Rename ${folder.name}") }
                                    IconButton({ deleting = index }) { Icon(Icons.Outlined.DeleteOutline, "Delete ${folder.name}") }
                                }
                            }
                        }
                        TextButton({ rename = -1 }) { Text("+ New collection") }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !saving && state != null && state != before && error == null, onClick = {
                if (before != null && state != null && !saving) {
                    saving = true
                    scope.launch {
                        try {
                            app.repo.saveShelf(slug, before, state)
                            dismiss()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: ShelfConflict) {
                            error = e.message
                        } catch (_: Exception) {
                            error = "Could not confirm the save. Reload to check your lists."
                        } finally {
                            saving = false
                        }
                    }
                }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(dismiss, enabled = !saving) { Text("Cancel") } },
    )
    if (state == null) return
    rename?.let { index ->
        var name by remember(index) { mutableStateOf(state.folders.getOrNull(index)?.name.orEmpty()) }
        val next = runCatching { state.rename(index.takeIf { it >= 0 }, name) }.getOrNull()
        AlertDialog(onDismissRequest = { rename = null },
            title = { Text(if (index < 0) "New collection" else "Rename collection") },
            text = {
                OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Name") },
                    isError = name.isNotEmpty() && next == null, supportingText = { Text("Unique name, 1–30 characters") })
            },
            confirmButton = { TextButton({ draft = next; rename = null }, enabled = next != null) { Text("Done") } },
            dismissButton = { TextButton({ rename = null }) { Text("Cancel") } })
    }
    deleting?.let { index ->
        AlertDialog(onDismissRequest = { deleting = null },
            title = { Text("Delete ${state.folders[index].name}?") },
            text = { Text("Your bookmarks will stay in your library. Tap Save to apply the change on Mgeko.") },
            confirmButton = { TextButton({ draft = state.remove(index); deleting = null }) { Text("Delete") } },
            dismissButton = { TextButton({ deleting = null }) { Text("Cancel") } })
    }
}
