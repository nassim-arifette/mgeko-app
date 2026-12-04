package app.mgeko.reader

import android.app.Application
import app.mgeko.reader.data.Db
import app.mgeko.reader.data.Prefs
import app.mgeko.reader.site.Http
import app.mgeko.reader.site.PersistentCookieJar
import app.mgeko.reader.site.SiteApi
import app.mgeko.reader.site.USER_AGENT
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
import okhttp3.OkHttpClient
import okio.Path.Companion.toOkioPath
import java.io.File
import java.util.concurrent.TimeUnit

class App : Application(), SingletonImageLoader.Factory {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val db by lazy { Db.open(this) }
    val prefs by lazy { Prefs(this, scope) }
    val cookies by lazy { PersistentCookieJar(File(filesDir, "cookies.json")) }

    /** One client for pages, covers, reader images and downloads, so they share the connection pool. */
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dispatcher(okhttp3.Dispatcher().apply { maxRequests = 64; maxRequestsPerHost = 12 })
            .cookieJar(cookies)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .addInterceptor { chain -> chain.proceed(chain.request().newBuilder().header("User-Agent", USER_AGENT).build()) }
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

    fun setProfile(p: app.mgeko.reader.site.Profile?) {
        profile.value = p
        runCatching { if (p == null) profileFile.delete() else profileFile.writeText(listOf(p.email, p.commentName.orEmpty(), p.avatar).joinToString("\n")) }
    }

    val log by lazy { app.mgeko.reader.data.ErrorLog(File(filesDir, "errors.json")) }
    val trackerSync by lazy { app.mgeko.reader.data.TrackerSync(db, site, client, java.io.File(filesDir, "tracker-sync.json")) }
    val trackers by lazy { app.mgeko.reader.data.Trackers(db, site, client, java.io.File(filesDir, "tracker-links.json")) }
    val repo by lazy { app.mgeko.reader.data.Repo(db, site, prefs) }

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    /** Covers: decoded at the size they are shown, in a memory cache capped at 15% of the heap and a 100 MB disk cache. */
    override fun newImageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .components { add(OkHttpNetworkFetcherFactory(callFactory = { client })) }
        .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.15).build() }
        .diskCache { DiskCache.Builder().directory(File(cacheDir, "covers").toOkioPath()).maxSizeBytes(100L * 1024 * 1024).build() }
        .crossfade(true)
        .build()

    companion object {
        lateinit var instance: App
            private set
    }
}
