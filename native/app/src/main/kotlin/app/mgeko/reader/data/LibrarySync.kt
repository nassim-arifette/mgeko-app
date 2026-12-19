package app.mgeko.reader.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Share requests within a session, but don't make sign-in wait for an old public chapter scan. */
internal class LibrarySync<T>(
    private val scope: CoroutineScope,
    private val sessionVersion: suspend () -> Long = { 0L },
    private val refresh: suspend (onImported: (T) -> Unit) -> T,
) {
    private class Run<T>(val version: Long, val imported: Deferred<T>, val finished: Deferred<T>)
    private val lock = Mutex()
    private val running = Mutex()
    private var current: Run<T>? = null

    suspend fun run(bookmarksOnly: Boolean = false): T {
        var job = lock.withLock {
            val next = sessionVersion()
            val previous = current
            if (previous?.version == next && !previous.finished.isCompleted) return@withLock previous
            previous?.finished?.cancel()
            val imported = CompletableDeferred<T>()
            val finished = scope.async {
                running.withLock { refresh { imported.complete(it) } }.also { imported.complete(it) }
            }
            finished.invokeOnCompletion { cause -> if (cause != null) imported.completeExceptionally(cause) }
            Run(next, imported, finished).also { current = it }
        }
        while (true) {
            try {
                return if (bookmarksOnly) job.imported.await() else job.finished.await()
            } catch (e: kotlinx.coroutines.CancellationException) {
                currentCoroutineContext().ensureActive()
                job = lock.withLock { current?.takeUnless { it === job } ?: throw e }
            }
        }
    }
}
