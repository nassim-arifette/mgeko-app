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
     * Makes the library follow the account's bookmarks: adds the new ones and removes those that came from the account
     * and were deleted on the site. Returns how many were new.
     */
    suspend fun importBookmarks(): Int {
        val have = db.library().all().associateBy { it.slug }
        val remote = site.remoteBookmarks()
        val now = System.currentTimeMillis()
        db.library().putAll(remote.map { m: MangaCard -> have[m.slug]?.copy(remote = true) ?: LibraryEntry(m.slug, m.title, m.cover, addedAt = now, remote = true) })
        // An empty answer is not trusted to mean "everything was removed".
        if (remote.isNotEmpty()) {
            val slugs = remote.mapTo(HashSet()) { it.slug }
            for (e in have.values) if (e.remote == true && e.slug !in slugs) db.library().remove(e.slug)
        }
        return remote.count { it.slug !in have }
    }

    suspend fun refreshLibrary(onError: (Throwable) -> Unit = {}, onProgress: (Int, Int) -> Unit = { _, _ -> }) {
        val all = db.library().all()
        val gate = kotlinx.coroutines.sync.Semaphore(4)
        val done = java.util.concurrent.atomic.AtomicInteger(0)
        kotlinx.coroutines.coroutineScope {
            for (e in all) launch {
                gate.acquire()
                try {
                    runCatching { site.manga(e.slug, fresh = true) }.onSuccess { seen(it) }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it else onError(it) }
                } finally {
                    gate.release()
                }
                onProgress(done.incrementAndGet(), all.size)
            }
        }
    }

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
