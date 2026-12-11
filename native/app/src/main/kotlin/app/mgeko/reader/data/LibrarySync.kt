package app.mgeko.reader.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async

/** The foreground timer and user actions share the result of one application-scoped sync. */
internal class LibrarySync(private val scope: CoroutineScope, private val refresh: suspend () -> String?) {
    private var current: Deferred<String?>? = null

    suspend fun run(): String? {
        val job = synchronized(this) {
            current?.takeUnless { it.isCompleted } ?: scope.async { refresh() }.also { current = it }
        }
        return job.await()
    }
}
