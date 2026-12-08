package app.mgeko.reader.data

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.mgeko.reader.App
import app.mgeko.reader.reader.PageStore
import app.mgeko.reader.site.ChapterData
import app.mgeko.reader.site.MangaDetail
import app.mgeko.reader.site.SiteJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/** Offline chapters: a folder per chapter holding `meta.json` and one file per page, written straight from the network. */
class Downloads(private val context: Context, private val db: Db, private val prefs: Prefs) {
    private val appDir = File(context.filesDir, "downloads")
    private val documentsDir = File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOCUMENTS), "Mgeko")

    private val found = java.util.concurrent.ConcurrentHashMap<String, File>()

    /**
     * The folder of a chapter: where it already is, else where new downloads go. In Documents that is
     * `Mgeko/<series>/<chapter>`, the layout of the 2.x app; 3.0.0 wrote `Mgeko/<chapter>`.
     */
    fun folder(chapterId: String, slug: String? = null): File {
        found[chapterId]?.takeIf { it.isDirectory }?.let { return it }
        val safe = chapterId.replace('/', '_')
        val flat = listOf(File(appDir, safe), File(documentsDir, safe))
        val existing = flat.firstOrNull { it.isDirectory }
            ?: documentsDir.listFiles()?.firstNotNullOfOrNull { s -> File(s, safe).takeIf { it.isDirectory } }
        if (existing != null) return existing.also { found[chapterId] = it }
        return if (prefs.settings.value.downloadDir == "documents" && DOCUMENTS_OK) File(File(documentsDir, slug ?: chapterId.substringBefore("-chapter-")), safe) else flat[0]
    }

    /** Whether Android lets the app read files in Documents that an earlier install of it wrote. */
    fun canReadAllFiles() = android.os.Build.VERSION.SDK_INT < 30 || android.os.Environment.isExternalStorageManager()

    /**
     * Adds the chapters found in Documents/Mgeko that the app does not list: those saved by the 2.x app, or by this one
     * before it was reinstalled. Returns how many were added.
     */
    suspend fun importDocuments(): Int = withContext(Dispatchers.IO) {
        var added = 0
        val dirs = documentsDir.listFiles()?.filter { it.isDirectory }.orEmpty()
        // A folder holding pages is a chapter (3.0.0 layout); otherwise it is a series holding chapter folders.
        val chapters = dirs.flatMap { d -> if (pageCount(d) > 0) listOf(null to d) else d.listFiles()?.filter { it.isDirectory }.orEmpty().map { d.name to it } }
        for ((series, dir) in chapters) {
            val id = dir.name
            val n = pageCount(dir)
            if (n == 0 || db.downloads().get(id) != null) continue
            val old = runCatching { SiteJson.decodeFromString(ChapterData.serializer(), File(dir, "meta.json").readText()) }.getOrNull()
            val slug = old?.mangaSlug ?: series ?: id.substringBefore("-chapter-")
            val entry = db.library().get(slug)
            val title = old?.mangaTitle ?: entry?.title ?: slug.split('-').joinToString(" ") { it.replaceFirstChar(Char::uppercase) }
            val name = old?.name ?: app.mgeko.reader.site.chapterLabel(id)
            found[id] = dir
            if (old == null) runCatching { File(dir, "meta.json").writeText(SiteJson.encodeToString(ChapterData.serializer(), ChapterData(id, null, slug, title, name, List(n) { "" }, null, null))) }
                .onFailure { found.remove(id) }.getOrNull() ?: continue
            db.downloads().put(Download(id, slug, title, entry?.cover.orEmpty(), name, n, n, dir.listFiles()?.sumOf { it.length() } ?: 0L, Download.STATE_DONE, createdAt = dir.lastModified()))
            added++
        }
        added
    }

    private fun pageCount(dir: File) = dir.list()?.count { it.endsWith(".img") } ?: 0

    private fun meta(chapterId: String) = File(folder(chapterId), "meta.json")

    /** The saved chapter, when all of it is on disk. */
    suspend fun saved(chapterId: String): ChapterData? = withContext(Dispatchers.IO) {
        if (db.downloads().get(chapterId)?.state != Download.STATE_DONE) return@withContext null
        runCatching { SiteJson.decodeFromString(ChapterData.serializer(), meta(chapterId).readText()) }.getOrNull()
    }

    fun writeMeta(c: ChapterData) {
        meta(c.id).apply { parentFile?.mkdirs() }.writeText(SiteJson.encodeToString(ChapterData.serializer(), c))
    }

    suspend fun enqueue(d: MangaDetail, chapterIds: List<String>) {
        val now = System.currentTimeMillis()
        d.chapters.filter { it.id in chapterIds }.reversed().forEachIndexed { i, c ->
            if (db.downloads().get(c.id) == null) db.downloads().put(Download(c.id, d.slug, d.title, d.cover, c.name, createdAt = now + i))
        }
        start()
    }

    suspend fun retry() {
        db.downloads().requeue()
        start()
    }

    suspend fun remove(chapterId: String) {
        db.downloads().remove(chapterId)
        withContext(Dispatchers.IO) { folder(chapterId).deleteRecursively() }
    }

    /** One worker drains the queue; it survives the app being closed and waits for the network it is allowed to use. */
    fun start() {
        val network = if (prefs.settings.value.wifiOnlyDownloads) NetworkType.UNMETERED else NetworkType.CONNECTED
        val work = OneTimeWorkRequestBuilder<DownloadWorker>().setConstraints(Constraints.Builder().setRequiredNetworkType(network).build()).build()
        WorkManager.getInstance(context).enqueueUniqueWork("downloads", ExistingWorkPolicy.KEEP, work)
    }

    companion object {
        /** From Android 11 an app may write its own files under Documents without any permission. */
        val DOCUMENTS_OK = android.os.Build.VERSION.SDK_INT >= 30
    }
}

class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as App
        val dao = app.db.downloads()
        val store = PageStore(app.client, File(app.cacheDir, "pages"), app.downloads::folder)
        dao.requeueRunning()
        while (true) {
            val d = dao.next() ?: return Result.success()
            dao.put(d.copy(state = Download.STATE_RUNNING, error = null))
            try {
                val c = app.site.chapter(d.chapterId)
                app.downloads.folder(c.id, d.mangaSlug).mkdirs()
                if (c.pages.isEmpty()) throw IllegalStateException("No pages")
                val done = AtomicInteger(0)
                val gate = Semaphore(3)
                coroutineScope {
                    c.pages.mapIndexed { i, url ->
                        async(Dispatchers.IO) {
                            gate.withPermit {
                                val f = store.downloadedFile(c.id, i)
                                if (!f.exists()) store.fetch(url, f)
                                val n = done.incrementAndGet()
                                if (n % 5 == 0) dao.progress(c.id, n, c.pages.size)
                            }
                        }
                    }.awaitAll()
                }
                val bytes = withContext(Dispatchers.IO) {
                    app.downloads.writeMeta(c)
                    app.downloads.folder(c.id).listFiles()?.sumOf { it.length() } ?: 0L
                }
                // The row may have been removed while its pages were coming in.
                if (dao.get(c.id) != null) dao.put(d.copy(state = Download.STATE_DONE, pageCount = c.pages.size, donePages = c.pages.size, bytes = bytes, error = null))
                else app.downloads.folder(c.id).deleteRecursively()
            } catch (e: CancellationException) {
                withContext(NonCancellable) { dao.requeueRunning() }
                throw e
            } catch (e: Exception) {
                app.log.add("downloads", e)
                if (dao.get(d.chapterId) != null) dao.put(d.copy(state = Download.STATE_FAILED, error = e.message ?: "Download failed"))
            }
        }
    }
}
