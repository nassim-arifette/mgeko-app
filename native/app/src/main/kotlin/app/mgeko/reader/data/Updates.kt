package app.mgeko.reader.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings as SystemSettings
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.mgeko.reader.App
import app.mgeko.reader.site.HttpError
import app.mgeko.reader.BuildConfig
import app.mgeko.reader.MainActivity
import app.mgeko.reader.R
import app.mgeko.reader.site.MangaCard
import app.mgeko.reader.site.SiteJson
import app.mgeko.reader.site.await
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.buffer
import okio.sink
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** "Chapter 44.5" -> 44.5; null when the label has no number. */
fun chapterNumber(label: String?): Double? = label?.let { Regex("\\d+(?:\\.\\d+)?").find(it)?.value?.toDoubleOrNull() }

/** A library series whose newest chapter is not announced yet, with that chapter's label. */
fun unannounced(e: LibraryEntry, latest: String?, announced: Float?): String? {
    val now = chapterNumber(latest) ?: return null
    // Whichever is further: what was already notified, or what the library already shows.
    val known = listOfNotNull(announced?.toDouble(), chapterNumber(e.latestChapter)).maxOrNull() ?: return null
    return if (now > known + 1e-6) latest else null
}

class NewChapter(val entry: LibraryEntry, val label: String, val notify: Boolean)

/**
 * The library series with a chapter not announced yet. [bookmarks] are the account's bookmark cards and win over the
 * latest-releases [feed], which only speaks for the series that are not bookmarks. A chapter already viewed on the
 * site is recorded but not notified.
 */
fun newChapters(lib: Map<String, LibraryEntry>, bookmarks: List<MangaCard>, feed: List<MangaCard>, seen: Map<String, Float>): List<NewChapter> {
    val out = LinkedHashMap<String, NewChapter>()
    val covered = bookmarks.mapTo(HashSet()) { it.slug }
    fun check(m: MangaCard, viewed: Boolean) {
        val e = lib[m.slug] ?: return
        if (m.slug in out) return
        val label = unannounced(e, m.latest, seen[m.slug]) ?: return
        out[m.slug] = NewChapter(e, label, !viewed)
    }
    for (m in bookmarks) check(m, m.latestViewed == true)
    for (m in feed) if (m.slug !in covered) check(m, false)
    return out.values.toList()
}

/**
 * Background check for new chapters. Signed in, the account's bookmark pages give the latest chapter of every bookmarked series,
 * so none is missed however large the library; the latest-releases feed covers the series that are not bookmarks, and everything when signed out.
 */
class ChapterCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as App
        val lib = app.db.library().all().associateBy { it.slug }
        if (lib.isEmpty()) return Result.success()
        val prefs = app.getSharedPreferences("notified", Context.MODE_PRIVATE)
        val seen = HashMap<String, Float>()
        for ((k, v) in prefs.all) if (v is Float) seen[k] = v
        return try {
            val bookmarks = try {
                // Also writes them to the library, which is then up to date the next time the app is opened.
                if (app.prefs.user.value != null) app.repo.bookmarksIntoLibrary() else emptyList()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: IllegalStateException) {
                emptyList() // Signed out.
            }
            val covered = bookmarks.mapTo(HashSet()) { it.slug }
            val feed = if (lib.keys.any { it !in covered }) (1..PAGES).flatMap { app.site.latestReleases(it) } else emptyList()
            val found = newChapters(lib, bookmarks, feed, seen)
            if (found.isNotEmpty()) {
                prefs.edit().apply { for (f in found) putFloat(f.entry.slug, chapterNumber(f.label)!!.toFloat()) }.apply()
                val news = found.filter { it.notify }
                // A long absence can bring dozens at once: one line then, instead of a pile.
                if (news.size > MAX_SEPARATE) notifyMany(app, news) else for (f in news) notify(app, f.entry.slug, f.entry.title, f.label)
            }
            Result.success()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            app.log.add("chapters.check", e)
            // A denied request waits for the next scheduled check instead of retrying the same denial.
            if (e is HttpError && e.restriction != null) Result.success() else Result.retry()
        }
    }

    private fun notifyMany(ctx: Context, news: List<NewChapter>) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "New chapters", NotificationManager.IMPORTANCE_DEFAULT))
        val open = Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val titles = news.take(5).joinToString(", ") { it.entry.title } + if (news.size > 5) "…" else ""
        val n = NotificationCompat.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_stat_chapter).setContentTitle("${news.size} series have new chapters").setContentText(titles)
            .setStyle(NotificationCompat.BigTextStyle().bigText(titles)).setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(ctx, 0, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)).build()
        try {
            nm.notify(0, n)
        } catch (_: SecurityException) {
            // Notification permission not granted.
        }
    }

    private fun notify(ctx: Context, slug: String, title: String, chapter: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "New chapters", NotificationManager.IMPORTANCE_DEFAULT))
        val open = Intent(Intent.ACTION_VIEW, Uri.parse("mgeko://manga/$slug"), ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val n = NotificationCompat.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_stat_chapter).setContentTitle(title).setContentText("$chapter is out").setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(ctx, slug.hashCode(), open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)).build()
        try {
            nm.notify(slug.hashCode(), n)
        } catch (_: SecurityException) {
            // Notification permission not granted.
        }
    }

    companion object {
        private const val CHANNEL = "new-chapters"
        private const val PAGES = 4
        private const val MAX_SEPARATE = 6

        fun schedule(context: Context, on: Boolean) {
            val wm = WorkManager.getInstance(context)
            if (!on) return run { wm.cancelUniqueWork("chapter-check") }
            val work = PeriodicWorkRequestBuilder<ChapterCheckWorker>(3, TimeUnit.HOURS).setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
            wm.enqueueUniquePeriodicWork("chapter-check", ExistingPeriodicWorkPolicy.KEEP, work)
        }
    }
}

data class Release(val version: String, val notes: String, val url: String)

/** "2.10.1" > "2.9.3". */
fun isNewer(candidate: String, current: String): Boolean {
    val a = candidate.split('.').map { it.toIntOrNull() ?: 0 }
    val b = current.split('.').map { it.toIntOrNull() ?: 0 }
    for (i in 0 until maxOf(a.size, b.size)) {
        val d = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
        if (d != 0) return d > 0
    }
    return false
}

class Updater(private val context: Context, private val client: OkHttpClient) {
    @Serializable private data class Latest(val tag_name: String = "", val body: String = "")

    /** The latest GitHub release when it is newer than this build. */
    suspend fun check(): Release? {
        val text = client.newCall(Request.Builder().url("https://api.github.com/repos/$REPO/releases/latest").header("Accept", "application/vnd.github+json").build()).await().use {
            if (!it.isSuccessful) throw IllegalStateException("Could not check for updates (GitHub ${it.code})")
            it.body.string()
        }
        val d = SiteJson.decodeFromString(Latest.serializer(), text)
        val version = d.tag_name.removePrefix("v")
        if (version.isEmpty() || !isNewer(version, BuildConfig.VERSION_NAME)) return null
        return Release(version, d.body.trim(), "https://github.com/$REPO/releases/download/${d.tag_name}/mgeko-${d.tag_name}.apk")
    }

    /** Downloads the APK to the cache, checks it is this app signed with the same certificate, and opens the installer. */
    suspend fun install(r: Release) {
        if (!context.packageManager.canRequestPackageInstalls()) {
            context.startActivity(Intent(SystemSettings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            throw IllegalStateException("Allow Mgeko to install apps, then try again.")
        }
        val apk = withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "updates").apply { deleteRecursively(); mkdirs() }
            val f = File(dir, "mgeko-${r.version}.apk")
            client.newCall(Request.Builder().url(r.url).build()).await().use { res ->
                if (!res.isSuccessful) throw IllegalStateException("Download failed (${res.code})")
                f.sink().buffer().use { it.writeAll(res.body.source()) }
            }
            verify(f)
            f
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun verify(apk: File) {
        val pm = context.packageManager
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val update = pm.getPackageArchiveInfo(apk.path, flags) ?: throw IllegalStateException("Update rejected: not a valid APK")
        val installed = pm.getPackageInfo(context.packageName, flags)
        if (update.packageName != context.packageName) throw IllegalStateException("Update rejected: not this app")
        val offered = certificates(update)
        if (offered.isEmpty() || offered != certificates(installed)) throw IllegalStateException("Update rejected: the APK is not signed with the same certificate as the installed app")
        if (update.longVersionCode < installed.longVersionCode) throw IllegalStateException("Update rejected: the APK is older than the installed app")
    }

    /** SHA-256 of the current signing certificates of a package. */
    private fun certificates(info: PackageInfo): Set<String> {
        val s = info.signingInfo ?: return emptySet()
        // With a rotated key the history lists old certificates first: only the current one counts.
        val signatures = if (s.hasMultipleSigners()) s.apkContentsSigners.toList() else s.signingCertificateHistory?.takeLast(1).orEmpty()
        val sha = MessageDigest.getInstance("SHA-256")
        return signatures.mapTo(HashSet()) { sig -> sha.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) } }
    }

    companion object {
        private const val REPO = "nassim-arifette/mgeko-app"
    }
}
