package app.mgeko.reader.data

import kotlinx.coroutines.launch
import app.mgeko.reader.site.MangaCard
import app.mgeko.reader.site.MangaDetail
import app.mgeko.reader.site.SiteApi
import app.mgeko.reader.site.chapterTime

/** Library, history and read markers: local first, mirrored to the mgeko account when signed in. */
class Repo(private val db: Db, private val site: SiteApi, private val prefs: Prefs) {
    private fun LibraryEntry.updatedFrom(d: MangaDetail): LibraryEntry {
        val latest = d.chapters.firstOrNull()
        return copy(
            title = d.title,
            cover = d.cover.ifEmpty { cover },
            chapterCount = d.chapters.size,
            latestChapter = latest?.name,
            latestId = latest?.id,
            latestAt = latest?.let { c -> chapterTime(c.date, c.ago).takeIf { it > 0 } } ?: latestAt,
            latestOrder = latest?.order?.takeIf { it > 0 } ?: latestOrder,
            checkedAt = System.currentTimeMillis(),
        )
    }

    suspend fun setFavorite(d: MangaDetail, on: Boolean) {
        if (!on) db.library().remove(d.slug)
        else db.library().put(LibraryEntry(d.slug, d.title, d.cover, addedAt = System.currentTimeMillis()).updatedFrom(d))
        if (prefs.user.value != null && d.id != null) {
            val ok = runCatching { site.setRemoteBookmark(d.id, on) }.getOrDefault(false)
            if (on && ok) db.library().get(d.slug)?.let { db.library().put(it.copy(remote = true)) }
        }
    }

    /** Keeps the library card of a series in step with the page that was just loaded. */
    suspend fun seen(d: MangaDetail) {
        db.library().get(d.slug)?.let { db.library().put(it.updatedFrom(d)) }
        // The account's markers are the reference when the page carries them.
        val viewed = d.chapters.filter { it.viewed == true }.map { ReadChapter(d.slug, it.id) }
        if (viewed.isNotEmpty()) db.read().add(viewed)
    }

    /**
     * Makes the library follow the account's bookmarks: adds the new ones, removes those that came from the account and
     * were deleted on the site, and takes the latest chapter the bookmark page gives. Returns how many were new.
     */
    suspend fun importBookmarks(): Int {
        val remote = site.remoteBookmarks()
        val have = db.library().all().associateBy { it.slug }
        val now = System.currentTimeMillis()
        db.library().putAll(remote.map { m: MangaCard ->
            val e = have[m.slug] ?: LibraryEntry(m.slug, m.title, m.cover, addedAt = now)
            // Same latest chapter as known: nothing to look for on the series page.
            if (m.latestId == null || m.latestId != e.latestId) e.copy(remote = true)
            else e.copy(remote = true, checkedAt = now)
        })
        // An empty answer is not trusted to mean "everything was removed".
        if (remote.isNotEmpty()) {
            val slugs = remote.mapTo(HashSet()) { it.slug }
            for (e in have.values) if (e.remote == true && e.slug !in slugs) db.library().remove(e.slug)
        }
        return remote.count { it.slug !in have }
    }

    /** What the library check is doing ("12 / 80"), null when idle. */
    val syncing = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    private val syncLock = kotlinx.coroutines.sync.Mutex()

    /**
     * Account bookmarks, then new chapters. Only one runs at a time; a second call returns at once. Returns a short
     * message when something went wrong, null otherwise.
     */
    suspend fun sync(onError: (String, Throwable) -> Unit): String? {
        if (!syncLock.tryLock()) return null
        val started = System.currentTimeMillis()
        try {
            syncing.value = ""
            var problem: String? = null
            if (prefs.user.value != null) {
                try {
                    importBookmarks()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onError("bookmarks.import", e)
                    // No network: the series pages would fail the same way, one by one.
                    if (e is java.io.IOException) return "Offline: library not refreshed"
                    problem = "Account sync failed"
                }
            }
            val failed = refreshLibrary(started) { done, total -> syncing.value = "$done / $total" }
            if (failed != null) {
                onError("library.refresh", failed)
                problem = if (failed is java.io.IOException) "Offline: library not refreshed" else "Some series could not be checked"
            }
            return problem
        } finally {
            syncing.value = null
            syncLock.unlock()
        }
    }

    /**
     * Loads the page of every series not already checked since `since`. Stops at the first network failure, and gives
     * up after a few other errors; returns the error that stopped it or the last one met.
     */
    suspend fun refreshLibrary(since: Long = Long.MAX_VALUE, onProgress: (Int, Int) -> Unit = { _, _ -> }): Throwable? {
        val all = db.library().all().filter { (it.checkedAt ?: 0) < since }
        val gate = kotlinx.coroutines.sync.Semaphore(4)
        val done = java.util.concurrent.atomic.AtomicInteger(0)
        val errors = java.util.concurrent.atomic.AtomicInteger(0)
        var last: Throwable? = null
        try {
            kotlinx.coroutines.coroutineScope {
                for (e in all) launch {
                    gate.acquire()
                    try {
                        seen(site.manga(e.slug, fresh = true))
                    } catch (x: kotlinx.coroutines.CancellationException) {
                        throw x
                    } catch (x: Exception) {
                        last = x
                        if (x is java.io.IOException || errors.incrementAndGet() >= 5) throw Stopped(x)
                    } finally {
                        gate.release()
                    }
                    onProgress(done.incrementAndGet(), all.size)
                }
            }
        } catch (s: Stopped) {
            return s.cause
        }
        return last
    }

    private class Stopped(cause: Throwable) : RuntimeException(cause)

    suspend fun setRead(d: MangaDetail, chapterIds: List<String>, read: Boolean) {
        if (read) db.read().add(chapterIds.map { ReadChapter(d.slug, it) }) else db.read().remove(d.slug, chapterIds)
        if (prefs.user.value == null) return
        for (c in d.chapters.filter { it.id in chapterIds && it.order > 0 && it.viewed != read }) {
            // The site only offers a toggle, so a failed call is kept to be retried rather than guessed.
            runCatching { site.toggleViewed(c.order) }.onFailure { db.read().putPending(listOf(PendingViewed(d.slug, c.id, read))) }
        }
    }

    /** Marks a chapter read when its last pages are reached, on this device and on the account. */
    suspend fun finished(slug: String, chapterId: String) {
        if (chapterId in db.read().of(slug)) return
        db.read().add(listOf(ReadChapter(slug, chapterId)))
        if (prefs.user.value == null) return
        // The site only offers a toggle: read its current state first so a chapter already marked is not unmarked.
        runCatching {
            val (order, viewed) = site.viewedState(slug)[chapterId] ?: return
            if (!viewed) site.toggleViewed(order)
        }.onFailure { db.read().putPending(listOf(PendingViewed(slug, chapterId, true))) }
    }
}
