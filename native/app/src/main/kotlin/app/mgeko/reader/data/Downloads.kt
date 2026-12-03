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
    val dir = File(context.filesDir, "downloads")

    private fun meta(chapterId: String) = File(File(dir, chapterId), "meta.json")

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
        withContext(Dispatchers.IO) { File(dir, chapterId).deleteRecursively() }
    }

    /** One worker drains the queue; it survives the app being closed and waits for the network it is allowed to use. */
    fun start() {
        val network = if (prefs.settings.value.wifiOnlyDownloads) NetworkType.UNMETERED else NetworkType.CONNECTED
        val work = OneTimeWorkRequestBuilder<DownloadWorker>().setConstraints(Constraints.Builder().setRequiredNetworkType(network).build()).build()
        WorkManager.getInstance(context).enqueueUniqueWork("downloads", ExistingWorkPolicy.KEEP, work)
    }
}

class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as App
        val dao = app.db.downloads()
        val store = PageStore(app.client, File(app.cacheDir, "pages"), app.downloads.dir)
        dao.requeueRunning()
        while (true) {
            val d = dao.next() ?: return Result.success()
            dao.put(d.copy(state = Download.STATE_RUNNING, error = null))
            try {
                val c = app.site.chapter(d.chapterId)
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
                    File(app.downloads.dir, c.id).listFiles()?.sumOf { it.length() } ?: 0L
                }
                // The row may have been removed while its pages were coming in.
                if (dao.get(c.id) != null) dao.put(d.copy(state = Download.STATE_DONE, pageCount = c.pages.size, donePages = c.pages.size, bytes = bytes, error = null))
                else File(app.downloads.dir, c.id).deleteRecursively()
            } catch (e: CancellationException) {
                dao.requeueRunning()
                throw e
            } catch (e: Exception) {
                if (dao.get(d.chapterId) != null) dao.put(d.copy(state = Download.STATE_FAILED, error = e.message ?: "Download failed"))
            }
        }
    }
}
