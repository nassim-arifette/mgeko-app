package app.mgeko.reader.data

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
    private val refresh: suspend () -> T,
) {
    private val lock = Mutex()
    private val running = Mutex()
    private var current: Deferred<T>? = null
    private var version: Long? = null

    suspend fun run(): T {
        var job = lock.withLock {
            val next = sessionVersion()
            val previous = current
            if (version == next && previous != null && !previous.isCompleted) return@withLock previous
            version = next
            previous?.cancel()
            scope.async { running.withLock { refresh() } }.also { current = it }
        }
        while (true) {
            try {
                return job.await()
            } catch (e: kotlinx.coroutines.CancellationException) {
                currentCoroutineContext().ensureActive()
                job = lock.withLock { current?.takeUnless { it === job } ?: throw e }
            }
        }
    }
}
