package app.mgeko.reader.data

import kotlinx.coroutines.launch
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

    private suspend fun syncBookmarks(
        onProgress: (Int, Int) -> Unit = { _, _ -> },
        onPage: (List<MangaCard>) -> Unit = {},
        prefetchedRatings: Map<String, Double> = emptyMap(),
        writtenRatings: MutableSet<String>? = null,
    ): Synced {
        val have = db.library().all().associateByTo(HashMap()) { it.slug }
        val known = have.keys.toHashSet()
        val alreadyRead = db.read().all().mapTo(HashSet()) { it.slug to it.chapterId }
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
                if (e.rating == null) {
                    prefetchedRatings[m.slug]?.let { r ->
                        e = e.copy(rating = r)
                        writtenRatings?.add(m.slug)
                    }
                }
                if (m.latestId != null) {
                    covered += m.slug
                    if (m.latestId != e.latestId || e.latestAt == null) e = e.copy(
                        latestChapter = m.latest ?: chapterLabel(m.latestId),
                        latestId = m.latestId,
                        latestAt = chapterTime("", m.updated.orEmpty(), now).takeIf { it > 0 } ?: e.latestAt,
                        checkedAt = now,
                    )
                    if (m.latestViewed == true && alreadyRead.add(m.slug to m.latestId)) viewed += ReadChapter(m.slug, m.latestId)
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
                    site.remoteBookmarks(onProgress, { onPage(it); arrived.trySend(it) }, if (gentle) 2 else 12)
                }
            } catch (e: Throwable) {
                writer.cancel()
                throw e
            } finally {
                arrived.close()
            }
        }
        // An empty answer is not trusted to mean "everything was removed".
        if (remote.isNotEmpty()) {
            val slugs = remote.mapTo(HashSet()) { it.slug }
            for (slug in known) if (have[slug]?.remote == true && slug !in slugs) db.library().remove(slug)
        }
        return Synced(added, covered, remote)
    }

    /** The account's bookmark cards, after the library was brought in step with them. For the background check. */
    suspend fun bookmarksIntoLibrary(): List<MangaCard> = syncBookmarks().remote

    suspend fun importBookmarks(): Int = syncBookmarks().added.also {
        blocked.compareAndSet(SiteRestriction.ACCOUNT_PAGE, null)
    }

    /** What the library check is doing ("12 / 80"), null when idle. */
    val syncing = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    /** Kept until a native sync succeeds, including across trips to the browser. */
    val blocked = kotlinx.coroutines.flow.MutableStateFlow<SiteRestriction?>(null)

    /**
     * Account bookmarks, new chapters, and missing ratings. Ratings for unrated series are pipelined while bookmark
     * pages arrive. Called through LibrarySync. Returns a short message when something went wrong, null otherwise.
     */
    suspend fun sync(onError: (String, Throwable) -> Unit): String? {
        if (prefs.sessionExpired.value) return SessionExpired().message
        try {
            syncing.value = ""
            var problem: String? = null
            var covered = emptySet<String>()
            val alreadyRated = db.library().ratedSlugs().toHashSet()
            val ratingQueue = kotlinx.coroutines.channels.Channel<String>(kotlinx.coroutines.channels.Channel.UNLIMITED)
            val queued = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
            val fetchedRatings = java.util.concurrent.ConcurrentHashMap<String, Double>()
            val writtenRatings = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
            val ratingTotal = java.util.concurrent.atomic.AtomicInteger(0)
            val ratingDone = java.util.concurrent.atomic.AtomicInteger(0)
            val ratingErrors = java.util.concurrent.atomic.AtomicInteger(0)
            val dbReady = java.util.concurrent.atomic.AtomicBoolean(false)
            val showRatingProgress = java.util.concurrent.atomic.AtomicBoolean(false)
            val stopRatings = java.util.concurrent.atomic.AtomicBoolean(false)
            val ratingDenial = java.util.concurrent.atomic.AtomicReference<HttpError?>(null)
            val pending = ArrayList<Pair<String, Double>>(100)
            var flushedOnce = false
            val lock = Any()
            suspend fun flush(force: Boolean) {
                val batch = synchronized(lock) {
                    val threshold = if (flushedOnce) 100 else 24
                    if (pending.isEmpty() || (!force && pending.size < threshold)) null
                    else {
                        flushedOnce = true
                        pending.toList().also { pending.clear() }
                    }
                }
                if (batch != null) db.library().setRatings(batch)
            }
            fun enqueueRating(slug: String) {
                if (slug !in alreadyRated && queued.add(slug)) {
                    ratingTotal.incrementAndGet()
                    ratingQueue.trySend(slug)
                }
            }
            kotlinx.coroutines.coroutineScope {
                val ratingJob = launch {
                    try {
                        kotlinx.coroutines.coroutineScope {
                            repeat(64) {
                                launch {
                                    for (slug in ratingQueue) {
                                        if (stopRatings.get()) continue
                                        try {
                                            val r = site.rating(slug) ?: 0.0
                                            fetchedRatings[slug] = r
                                            if (dbReady.get()) {
                                                synchronized(lock) { pending += slug to r }
                                                flush(false)
                                            }
                                        } catch (x: kotlinx.coroutines.CancellationException) {
                                            throw x
                                        } catch (x: HttpError) {
                                            if (x.restriction != null) {
                                                ratingDenial.compareAndSet(null, x)
                                                stopRatings.set(true)
                                            } else if (x.status == 404) {
                                                fetchedRatings[slug] = 0.0
                                                if (dbReady.get()) {
                                                    synchronized(lock) { pending += slug to 0.0 }
                                                    flush(false)
                                                }
                                            } else {
                                                stopRatings.set(true)
                                            }
                                        } catch (_: java.io.IOException) {
                                            stopRatings.set(true)
                                        } catch (_: Exception) {
                                            if (ratingErrors.incrementAndGet() >= 5) stopRatings.set(true)
                                        }
                                        val n = ratingDone.incrementAndGet()
                                        val tot = ratingTotal.get()
                                        if (showRatingProgress.get() && (n == tot || n % 25 == 0)) {
                                            syncing.value = "Loading ratings · $n / $tot"
                                        }
                                    }
                                }
                            }
                        }
                    } finally {
                        if (dbReady.get()) {
                            synchronized(lock) {
                                for ((slug, r) in fetchedRatings) if (writtenRatings.add(slug)) pending += slug to r
                            }
                            flush(true)
                        }
                    }
                }
                if (prefs.user.value != null) {
                    try {
                        covered = syncBookmarks(
                            onProgress = { done, total -> syncing.value = "Syncing bookmarks · $done / $total" },
                            onPage = { cards -> for (m in cards) enqueueRating(m.slug) },
                            prefetchedRatings = fetchedRatings,
                            writtenRatings = writtenRatings,
                        ).covered
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        ratingQueue.close()
                        ratingJob.cancel()
                        throw e
                    } catch (e: Exception) {
                        if (e !is SessionExpired) onError("bookmarks.import", e)
                        // No network or Cloudflare 403: the series pages would fail the same way, one by one.
                        if (e is java.io.IOException) {
                            stopRatings.set(true)
                            ratingQueue.close()
                            ratingJob.cancel()
                            val restriction = (e as? HttpError)?.restriction
                            if (restriction != null) {
                                blocked.value = restriction
                                problem = restriction.syncMessage
                            } else {
                                problem = if (e is HttpError) e.message else "Offline: library not refreshed"
                            }
                        } else if (e is AccountPageUnavailable) {
                            blocked.value = SiteRestriction.ACCOUNT_PAGE
                            problem = SiteRestriction.ACCOUNT_PAGE.syncMessage
                        } else if (e is SessionExpired) {
                            blocked.compareAndSet(SiteRestriction.ACCOUNT_PAGE, null)
                            problem = e.message
                        } else {
                            problem = "Account sync failed"
                        }
                    }
                }
                if (problem == null) {
                    if (prefs.user.value != null) flushPendingViewed(onError)
                    val failed = refreshLibrary(covered) { done, total -> syncing.value = "Checking new chapters · $done / $total" }
                    if (failed != null) {
                        onError("library.refresh", failed)
                        val restriction = (failed as? HttpError)?.restriction
                        if (restriction != null) {
                            blocked.value = restriction
                            problem = restriction.syncMessage
                        } else {
                            problem = when (failed) {
                                is HttpError -> failed.message
                                is java.io.IOException -> "Offline: library not refreshed"
                                else -> "Some series could not be checked"
                            }
                        }
                    }
                }
                if (problem == null) {
                    dbReady.set(true)
                    for (slug in db.library().unrated()) enqueueRating(slug)
                    showRatingProgress.set(true)
                    val done = ratingDone.get()
                    val tot = ratingTotal.get()
                    if (tot > done) syncing.value = "Loading ratings · $done / $tot"
                } else {
                    stopRatings.set(true)
                }
                ratingQueue.close()
                ratingJob.join()
            }
            if (problem == null) {
                val error = ratingDenial.get()
                blocked.value = error?.restriction
                if (error != null) {
                    onError("ratings", error)
                    problem = error.restriction?.syncMessage
                }
            }
            return problem
        } finally {
            syncing.value = null
        }
    }

    /**
     * Loads the page of every series except those in `skip` (already brought up to date by the bookmark page). Stops at
     * the first network failure, and gives up after a few other errors; returns the error that stopped it or the last one.
     */
    suspend fun refreshLibrary(skip: Set<String> = emptySet(), onProgress: (Int, Int) -> Unit = { _, _ -> }): Throwable? {
        val all = db.library().all().filter { it.slug !in skip }
        val gate = kotlinx.coroutines.sync.Semaphore(if (gentle) 2 else 6)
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
