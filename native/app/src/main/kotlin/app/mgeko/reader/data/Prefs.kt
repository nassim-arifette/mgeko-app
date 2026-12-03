package app.mgeko.reader.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable

private val Context.store: DataStore<Preferences> by preferencesDataStore("settings")

/** Same names and values as the settings of the backup file. */
@Serializable
data class Settings(
    val safeMode: Boolean = true,
    val readerGap: Boolean = false,
    val keepScreenOn: Boolean = true,
    /** `vertical`, `paged-ltr` or `paged-rtl`. */
    val readerMode: String = "vertical",
    val wifiOnlyDownloads: Boolean = false,
    val notifyNewChapters: Boolean = false,
    val autoUpdate: Boolean = true,
    /** `system`, `light` or `dark`. */
    val theme: String = "system",
    /** `app` (private storage) or `documents` (Documents/Mgeko, visible to file managers). */
    val downloadDir: String = "app",
    /** Vertical reader zoom, 1 = fit width. */
    val readerZoom: Float = 1f,
    /** Paged reader zoom, 1 = whole page. */
    val pagedZoom: Float = 1f,
)

class Prefs(context: Context, scope: CoroutineScope) {
    private val store = context.applicationContext.store

    private object K {
        val safeMode = booleanPreferencesKey("safeMode")
        val readerGap = booleanPreferencesKey("readerGap")
        val keepScreenOn = booleanPreferencesKey("keepScreenOn")
        val readerMode = stringPreferencesKey("readerMode")
        val wifiOnly = booleanPreferencesKey("wifiOnlyDownloads")
        val notify = booleanPreferencesKey("notifyNewChapters")
        val autoUpdate = booleanPreferencesKey("autoUpdate")
        val theme = stringPreferencesKey("theme")
        val downloadDir = stringPreferencesKey("downloadDir")
        val readerZoom = floatPreferencesKey("readerZoom")
        val pagedZoom = floatPreferencesKey("pagedZoom")
        val user = stringPreferencesKey("user")
        val recent = stringPreferencesKey("recentSearches")
    }

    private fun Preferences.settings(): Settings {
        val d = Settings()
        return Settings(
            this[K.safeMode] ?: d.safeMode, this[K.readerGap] ?: d.readerGap, this[K.keepScreenOn] ?: d.keepScreenOn,
            this[K.readerMode] ?: d.readerMode, this[K.wifiOnly] ?: d.wifiOnlyDownloads, this[K.notify] ?: d.notifyNewChapters,
            this[K.autoUpdate] ?: d.autoUpdate, this[K.theme] ?: d.theme,
            this[K.downloadDir] ?: d.downloadDir, this[K.readerZoom] ?: d.readerZoom,
            this[K.pagedZoom] ?: d.pagedZoom,
        )
    }

    /** Loaded synchronously once so the first frame already has the right theme. */
    val settings: StateFlow<Settings> = store.data.map { it.settings() }
        .stateIn(scope, SharingStarted.Eagerly, runBlocking { store.data.first().settings() })

    /** Name of the signed-in account, or null. */
    val user: StateFlow<String?> = store.data.map { it[K.user] }.stateIn(scope, SharingStarted.Eagerly, null)

    val recentSearches: StateFlow<List<String>> = store.data.map { it[K.recent]?.split('\n')?.filter(String::isNotEmpty).orEmpty() }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    suspend fun update(f: (Settings) -> Settings) {
        store.edit {
            val s = f(it.settings())
            it[K.safeMode] = s.safeMode
            it[K.readerGap] = s.readerGap
            it[K.keepScreenOn] = s.keepScreenOn
            it[K.readerMode] = s.readerMode
            it[K.wifiOnly] = s.wifiOnlyDownloads
            it[K.notify] = s.notifyNewChapters
            it[K.autoUpdate] = s.autoUpdate
            it[K.theme] = s.theme
            it[K.downloadDir] = s.downloadDir
            it[K.readerZoom] = s.readerZoom
            it[K.pagedZoom] = s.pagedZoom
        }
    }

    suspend fun setUser(name: String?) {
        store.edit { if (name == null) it.remove(K.user) else it[K.user] = name }
    }

    suspend fun pushRecentSearch(q: String) {
        val t = q.trim().replace('\n', ' ')
        if (t.isEmpty()) return
        store.edit { p ->
            val old = p[K.recent]?.split('\n').orEmpty()
            p[K.recent] = (listOf(t) + old.filter { !it.equals(t, ignoreCase = true) && it.isNotEmpty() }).take(8).joinToString("\n")
        }
    }

    suspend fun clearRecentSearches() {
        store.edit { it.remove(K.recent) }
    }
}
