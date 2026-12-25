package app.mgeko.reader

import android.app.Application
import app.mgeko.reader.data.Db
import app.mgeko.reader.data.LibrarySync
import app.mgeko.reader.data.Prefs
import app.mgeko.reader.site.Http
import app.mgeko.reader.site.PersistentCookieJar
import app.mgeko.reader.site.SiteApi
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okio.Path.Companion.toOkioPath
import java.io.File
import java.util.concurrent.TimeUnit

class App : Application(), SingletonImageLoader.Factory {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val db by lazy { Db.open(this) }
    val prefs by lazy { Prefs(this, scope) { setProfile(null); clearShelf() } }
    val cookies by lazy { PersistentCookieJar(File(filesDir, "cookies.json")) }

    /** The WebView's own User-Agent, used for every app request so a Cloudflare clearance earned in the
     * verification screen stays valid for OkHttp (mgeko binds it to IP + User-Agent only). */
    val userAgent: String by lazy {
        runCatching { android.webkit.WebSettings.getDefaultUserAgent(this) }
            .getOrDefault("MgekoReader/${BuildConfig.VERSION_NAME} (Android)")
    }

    /** One client for pages, covers, reader images and downloads, so they share the connection pool. */
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dispatcher(okhttp3.Dispatcher().apply { maxRequests = 96; maxRequestsPerHost = 64 })
            .cookieJar(cookies)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .addInterceptor { chain -> chain.proceed(chain.request().newBuilder().header("User-Agent", userAgent).build()) }
            .build()
    }
    val http by lazy { Http(client, cookies, db.httpCache()) }
    val site by lazy { SiteApi(http) }
    val comments by lazy { app.mgeko.reader.site.Comments(http) }
    val downloads by lazy { app.mgeko.reader.data.Downloads(this, db, prefs) }
    val updater by lazy { app.mgeko.reader.data.Updater(this, client) }
    val recommender by lazy { app.mgeko.reader.data.Recommender(db, site, prefs, app.mgeko.reader.data.AniListRecs(client, site)) }
    private val profileFile by lazy { File(filesDir, "profile.txt") }

    /** The signed-in account as last read from the site (email, comment name, picture), kept so it shows without a request. */
    val profile by lazy {
        kotlinx.coroutines.flow.MutableStateFlow(
            runCatching { profileFile.readLines() }.getOrNull()?.takeIf { it.size == 3 }?.let { app.mgeko.reader.site.Profile(it[0], it[1].ifEmpty { null }, it[2]) },
        )
    }

    /** A sort and genre the Browse tab should open on, set by a genre chip or a "See all" link; Browse clears it. */
    val browseRequest = kotlinx.coroutines.flow.MutableStateFlow<Pair<String, String?>?>(null)

    /** When the library was last checked for new chapters, so opening its tab again shortly after does not repeat it. */
    @Volatile var libraryRefreshedAt = 0L

    private fun clearShelf() { repo.shelf.value = emptyMap() }

    suspend fun loadProfile() = prefs.withSession { site.profile() }.also(::setProfile)

    fun setProfile(p: app.mgeko.reader.site.Profile?) {
        profile.value = p
        runCatching { if (p == null) profileFile.delete() else profileFile.writeText(listOf(p.email, p.commentName.orEmpty(), p.avatar).joinToString("\n")) }
    }

    val log by lazy { app.mgeko.reader.data.ErrorLog(File(filesDir, "errors.json")) }
    val trackerSync by lazy { app.mgeko.reader.data.TrackerSync(db, site, client, java.io.File(filesDir, "tracker-sync.json")) }
    val trackers by lazy { app.mgeko.reader.data.Trackers(db, site, client, java.io.File(filesDir, "tracker-links.json")) }
    val repo by lazy { app.mgeko.reader.data.Repo(db, site, prefs) }
    private val librarySync = LibrarySync<app.mgeko.reader.data.Repo.SyncResult>(scope, { prefs.sessionVersion() }) { onImported ->
        repo.sync(onImported) { where, e -> log.add(where, e) }.also { result ->
            if (result.problem == null) libraryRefreshedAt = System.currentTimeMillis()
        }
    }

    suspend fun syncLibrary(): String? = librarySync.run().problem

    suspend fun syncAfterSignIn(): String {
        val result = librarySync.run(bookmarksOnly = true)
        return result.problem ?: "Signed in. ${result.added} series added from your bookmarks."
    }

    /** Called once the verification screen got a real answer from mgeko: unblocks sync and starts it. */
    fun onVerified() {
        repo.blocked.value = null
        scope.launch { syncLibrary() }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            private var shown = 0
            private var readers = 0
            private var syncLoop: kotlinx.coroutines.Job? = null

            override fun onActivityStarted(a: android.app.Activity) {
                if (a is app.mgeko.reader.reader.ReaderActivity) repo.gentle = ++readers > 0
                if (++shown == 1) syncLoop = scope.launch {
                    // While the app is on screen the library follows the account: at launch, then every few minutes.
                    var nextTry = 0L
                    while (true) {
                        val now = System.currentTimeMillis()
                        if (!prefs.sessionExpired.value && repo.blocked.value == null && now >= nextTry && now - libraryRefreshedAt > SYNC_EVERY) {
                            if (syncLibrary() != null) nextTry = System.currentTimeMillis() + 120_000L
                        }
                        kotlinx.coroutines.delay(30_000)
                    }
                }
            }

            override fun onActivityStopped(a: android.app.Activity) {
                if (a is app.mgeko.reader.reader.ReaderActivity) repo.gentle = --readers > 0
                // The check under way goes on to its end; only the next ones wait for the app to come back.
                if (--shown == 0) syncLoop?.cancel()
            }

            override fun onActivityCreated(a: android.app.Activity, b: android.os.Bundle?) {}
            override fun onActivityResumed(a: android.app.Activity) {}
            override fun onActivityPaused(a: android.app.Activity) {}
            override fun onActivitySaveInstanceState(a: android.app.Activity, b: android.os.Bundle) {}
            override fun onActivityDestroyed(a: android.app.Activity) {}
        })
    }

    /** Covers: decoded at the size they are shown, in a memory cache capped at 15% of the heap and a 100 MB disk cache. */
    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .components { add(OkHttpNetworkFetcherFactory(callFactory = { client })) }
        .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.15).build() }
        .diskCache { DiskCache.Builder().directory(File(cacheDir, "covers").toOkioPath()).maxSizeBytes(100L * 1024 * 1024).build() }
        .crossfade(true)
        .build()

    companion object {
        const val SYNC_EVERY = 10 * 60_000L
        lateinit var instance: App
            private set
    }
}
