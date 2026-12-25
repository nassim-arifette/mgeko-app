package app.mgeko.reader.data

import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import app.mgeko.reader.site.ShelfEdit
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import app.mgeko.reader.site.MangaCard
import app.mgeko.reader.site.HttpError
import app.mgeko.reader.site.SiteRestriction
import app.mgeko.reader.site.MangaDetail
import app.mgeko.reader.site.SiteApi
import app.mgeko.reader.site.SessionExpired
import app.mgeko.reader.site.AccountPageUnavailable
import app.mgeko.reader.site.chapterLabel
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
            rating = d.rating ?: rating ?: 0.0,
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
     * were deleted on the site. The bookmark page names the latest chapter of each series, its age and whether the
     * account viewed it, so these series need no page of their own. Returns how many were new and the series covered.
     */
    private class Synced(val added: Int, val covered: Set<String>, val remote: List<MangaCard>)

    /** True while a chapter is being read: the sync then uses few connections and leaves the bandwidth to the pages. */
    @Volatile var gentle = false

    val shelf = kotlinx.coroutines.flow.MutableStateFlow<Map<String, app.mgeko.reader.site.ShelfProgress>>(emptyMap())

    private val shelfLock = Mutex()

    suspend fun saveShelf(slug: String?, original: ShelfEdit, draft: ShelfEdit) = shelfLock.withLock {
        val version = prefs.sessionVersion()
        prefs.withSession {
            site.saveShelf(original, draft, slug)
            if (version != prefs.sessionVersion()) throw SessionExpired()
            val cards = site.remoteBookmarks()
            if (version != prefs.sessionVersion()) throw SessionExpired()
            shelf.value = cards.mapNotNull { card -> card.progress?.let { card.slug to it } }.toMap()
        }
    }

    private suspend fun syncBookmarks(onProgress: (Int, Int) -> Unit = { _, _ -> }): Synced =
        shelfLock.withLock { importBookmarks(onProgress) }

    private suspend fun importBookmarks(onProgress: (Int, Int) -> Unit): Synced {
        val session = prefs.sessionVersion()
        val have = db.library().all().associateByTo(HashMap()) { it.slug }
        val known = have.keys.toHashSet()
        // Don't restore a marker the reader removed while bookmark requests were in flight.
        val alreadyRead = db.read().all().toHashSet()
        val covered = HashSet<String>()
        var added = 0
        // Each bookmark page is written as it arrives, so the library fills up while the others load.
        suspend fun write(cards: List<MangaCard>) {
            val now = System.currentTimeMillis()
            val changed = ArrayList<LibraryEntry>()
            val viewed = ArrayList<ReadChapter>()
            for (m in cards) {
                val old = have[m.slug]
                if (old == null) added++
                var e = (old ?: LibraryEntry(m.slug, m.title, m.cover, addedAt = now)).copy(remote = true)
                m.progress?.let { progress ->
                    e = e.copy(title = m.title, cover = m.cover.ifEmpty { e.cover },
                        latestAt = progress.updatedAt.takeIf { it > 0 } ?: e.latestAt)
                }
                if (m.latestId != null) {
                    covered += m.slug
                    if (m.latestId != e.latestId || e.latestAt == null) e = e.copy(
                        latestChapter = m.latest ?: chapterLabel(m.latestId),
                        latestId = m.latestId,
                        latestAt = m.progress?.updatedAt?.takeIf { it > 0 } ?: chapterTime("", m.updated.orEmpty(), now).takeIf { it > 0 } ?: e.latestAt,
                        checkedAt = now,
                    )
                    if (m.latestViewed == true) {
                        val marker = ReadChapter(m.slug, m.latestId)
                        if (alreadyRead.add(marker)) viewed += marker
                    }
                }
                // Unchanged rows are left alone: the library screen is not redrawn for nothing.
                if (e != old) {
                    changed += e
                    have[m.slug] = e
                }
            }
            if (changed.isNotEmpty()) db.library().putAll(changed)
            if (viewed.isNotEmpty()) db.read().add(viewed)
        }
        val arrived = kotlinx.coroutines.channels.Channel<List<MangaCard>>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        val remote = kotlinx.coroutines.coroutineScope {
            val writer = launch { for (cards in arrived) write(cards) }
            try {
                prefs.withSession {
                    site.remoteBookmarks(onProgress, { arrived.trySend(it) }, if (gentle) 2 else 12)
                }
            } catch (e: Throwable) {
                writer.cancel()
                throw e
            } finally {
                arrived.close()
            }
        }
        if (prefs.sessionVersion() != session) throw SessionExpired()
        shelf.value = remote.mapNotNull { card -> card.progress?.let { card.slug to it } }.toMap()
        // An empty answer is not trusted to mean "everything was removed".
        if (remote.isNotEmpty()) {
            val slugs = remote.mapTo(HashSet()) { it.slug }
            for (slug in known) if (have[slug]?.remote == true && slug !in slugs) db.library().remove(slug)
        }
        return Synced(added, covered, remote)
    }

    /** The account's bookmark cards, after the library was brought in step with them. For the background check. */
    suspend fun bookmarksIntoLibrary(): List<MangaCard> = syncBookmarks().remote

    /** What the library check is doing ("12 / 80"), null when idle. */
    val syncing = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    /** Kept until a native sync succeeds, including across trips to the browser. */
    val blocked = kotlinx.coroutines.flow.MutableStateFlow<SiteRestriction?>(null)

    private val ratings = Semaphore(4)
    @Volatile private var ratingsPaused = false

    /** Only tiles that stay on screen need a separate rating request. */
    suspend fun loadRating(slug: String) = ratings.withPermit {
        if (ratingsPaused || syncing.value != null || blocked.value != null) return@withPermit
        val rating = try {
            site.rating(slug) ?: 0.0
        } catch (e: java.io.IOException) {
            if (e !is HttpError || e.status != 404 || e.challenge) {
                ratingsPaused = true
                return@withPermit
            }
            0.0
        }
        db.library().setRating(slug, rating)
    }

    data class SyncResult(val added: Int = 0, val problem: String? = null)

    suspend fun sync(onImported: (SyncResult) -> Unit = {}, onError: (String, Throwable) -> Unit): SyncResult {
        try {
            syncing.value = ""
            val bookmarks = if (!prefs.signedIn()) null else try {
                syncBookmarks { done, total -> syncing.value = "Syncing bookmarks · $done / $total" }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: SessionExpired) {
                blocked.compareAndSet(SiteRestriction.ACCOUNT_PAGE, null)
                return SyncResult(problem = e.message)
            } catch (e: Exception) {
                onError("bookmarks.import", e)
                return SyncResult(problem = failure(e, "Account sync failed"))
            }
            if (bookmarks != null) {
                blocked.compareAndSet(SiteRestriction.ACCOUNT_PAGE, null)
                onImported(SyncResult(bookmarks.added))
                flushPendingViewed(onError)
            }
            val failed = refreshLibrary(bookmarks?.covered.orEmpty()) { done, total ->
                syncing.value = "Checking new chapters · $done / $total"
            }
            val added = bookmarks?.added ?: 0
            if (failed != null) {
                onError("library.refresh", failed)
                return SyncResult(added, failure(failed, "Some series could not be checked"))
            }
            blocked.value = null
            ratingsPaused = false
            return SyncResult(added)
        } finally {
            syncing.value = null
        }
    }

    private fun failure(error: Throwable, fallback: String): String {
        val restriction = if (error is AccountPageUnavailable) SiteRestriction.ACCOUNT_PAGE else (error as? HttpError)?.restriction
        if (restriction != null) {
            blocked.value = restriction
            return restriction.syncMessage
        }
        return when (error) {
            is HttpError -> error.message ?: fallback
            is java.io.IOException -> "Offline: library not refreshed"
            else -> fallback
        }
    }

    /**
     * Loads the page of every series except those in `skip` (already brought up to date by the bookmark page). Stops at
     * the first network failure, and gives up after a few other errors; returns the error that stopped it or the last one.
     */
    suspend fun refreshLibrary(skip: Set<String> = emptySet(), onProgress: (Int, Int) -> Unit = { _, _ -> }): Throwable? {
        val all = db.library().slugs().filterNot { it in skip }
        val gate = Semaphore(if (gentle) 2 else 6)
        val done = java.util.concurrent.atomic.AtomicInteger(0)
        val errors = java.util.concurrent.atomic.AtomicInteger(0)
        var last: Throwable? = null
        try {
            kotlinx.coroutines.coroutineScope {
                for (slug in all) launch {
                    gate.acquire()
                    try {
                        seen(site.manga(slug, fresh = true))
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

    /** Sends read/unread markers that failed while offline once the account is reachable again. */
    suspend fun flushPendingViewed(onError: (String, Throwable) -> Unit = { _, _ -> }) {
        val grouped = db.read().pending().groupBy { it.slug }
        if (grouped.isEmpty()) return
        for ((slug, list) in grouped) {
            val state = try {
                site.viewedState(slug)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: java.io.IOException) {
                onError("viewed.flush", e)
                return
            } catch (e: Exception) {
                onError("viewed.flush", e)
                continue
            }
            if (state.isEmpty()) continue
            for (p in list) {
                val cur = state[p.chapterId]
                if (cur == null) {
                    db.read().removePending(p.slug, p.chapterId)
                    continue
                }
                val (order, viewed) = cur
                try {
                    if (viewed != p.read) site.toggleViewed(order)
                    db.read().removePending(p.slug, p.chapterId)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: java.io.IOException) {
                    onError("viewed.flush", e)
                    return
                } catch (e: Exception) {
                    onError("viewed.flush", e)
                }
            }
        }
    }
}
