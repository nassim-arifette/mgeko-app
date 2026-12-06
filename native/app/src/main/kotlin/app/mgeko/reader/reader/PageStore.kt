package app.mgeko.reader.reader

import android.graphics.BitmapFactory
import app.mgeko.reader.site.await
import app.mgeko.reader.site.withFallbackHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.buffer
import okio.sink
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** A page image on disk with its pixel size, which is all the reader needs to lay it out before decoding anything. */
class PageFile(val file: File, val width: Int, val height: Int)

/**
 * Reader images as files: a page is streamed from the network straight to disk (never held whole in memory) and decoded from
 * there by region. Downloaded chapters are served from their own folder; everything else lives in a size-bounded cache.
 */
class PageStore(private val client: OkHttpClient, private val cacheDir: File, private val folder: (String) -> File) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val network = Semaphore(4)
    private val ahead = Semaphore(2)
    private val flying = HashMap<String, Deferred<PageFile>>()

    /** Pages a visible holder is waiting for. Read-ahead downloads wait while there are any, so they never share its bandwidth. */
    private val urgent = MutableStateFlow(emptySet<String>())

    /** A saved page: `0007.img`, or `7.img` as written by 3.0.0. */
    fun downloadedFile(chapterId: String, index: Int): File {
        val dir = folder(chapterId)
        return File(dir, "$index.img").takeIf { it.exists() } ?: File(dir, "%04d.img".format(index))
    }

    private fun cacheFile(url: String): File {
        val h = MessageDigest.getInstance("SHA-1").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(cacheDir, h)
    }

    /**
     * The page as a local file, fetching it first when needed. Calls for one page share a single download, which keeps going
     * when a caller is cancelled (a page scrolled away is usually scrolled back to). `visible` is false for read-ahead.
     */
    suspend fun get(chapterId: String, index: Int, url: String, visible: Boolean = true): PageFile {
        val key = "$chapterId/$index"
        if (visible) urgent.update { it + key }
        try {
            val job = synchronized(flying) {
                flying[key] ?: scope.async(start = CoroutineStart.LAZY) { load(key, chapterId, index, url) }.also { d ->
                    flying[key] = d
                    d.invokeOnCompletion { synchronized(flying) { if (flying[key] === d) flying.remove(key) } }
                    d.start()
                }
            }
            return job.await()
        } finally {
            if (visible) urgent.update { it - key }
        }
    }

    private suspend fun load(key: String, chapterId: String, index: Int, url: String): PageFile {
        val saved = downloadedFile(chapterId, index)
        val file = if (saved.exists()) saved else cacheFile(url)
        if (!file.exists()) {
            val now = urgent.first { it.isEmpty() || key in it }
            if (key in now) network.withPermit { fetch(url, file) } else ahead.withPermit { network.withPermit { fetch(url, file) } }
        }
        file.setLastModified(System.currentTimeMillis())
        return measure(file) ?: run {
            if (file != saved) file.delete()
            throw IOException("Not an image")
        }
    }

    /** Drops the cached file of a page that could not be shown. A downloaded chapter's file is kept. */
    fun forget(chapterId: String, index: Int, url: String) {
        if (!downloadedFile(chapterId, index).exists()) cacheFile(url).delete()
    }

    /** Stops the downloads still running; call when the reader closes. */
    fun close() = scope.cancel()

    /** Streams `url` to `target`, trying the site's second image host when the first one fails. */
    suspend fun fetch(url: String, target: File) {
        target.parentFile?.mkdirs()
        val tmp = File(target.path + ".part")
        var last: IOException? = null
        // Both hosts, twice: a mobile connection often drops one request and serves the next.
        for ((n, u) in (listOf(url, withFallbackHost(url)).distinct().let { it + it }).withIndex()) {
            if (n == 2) kotlinx.coroutines.delay(600)
            try {
                client.newCall(Request.Builder().url(u).build()).await().use { r ->
                    if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                    tmp.sink().buffer().use { it.writeAll(r.body.source()) }
                }
                if (!tmp.renameTo(target)) throw IOException("Could not store the page")
                return
            } catch (e: IOException) {
                last = e
                tmp.delete()
            }
        }
        throw last ?: IOException("Download failed")
    }

    private fun measure(file: File): PageFile? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, o)
        return if (o.outWidth > 0 && o.outHeight > 0) PageFile(file, o.outWidth, o.outHeight) else null
    }

    /** Drops the least recently read cached pages beyond `maxBytes`. */
    suspend fun trim(maxBytes: Long = 300L * 1024 * 1024) = withContext(Dispatchers.IO) {
        val files = cacheDir.listFiles()?.sortedByDescending { it.lastModified() } ?: return@withContext
        var total = 0L
        for (f in files) {
            total += f.length()
            if (total > maxBytes || f.name.endsWith(".part")) f.delete()
        }
    }
}
