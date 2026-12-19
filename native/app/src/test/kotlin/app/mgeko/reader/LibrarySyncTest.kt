package app.mgeko.reader

import app.mgeko.reader.data.LibrarySync
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LibrarySyncTest {
    @Test fun signInFinishesBeforeALocalSeriesFails() = runBlocking {
        val pending = CompletableDeferred<String>()
        val sync = LibrarySync<String>(this) { onImported ->
            onImported("638 added")
            pending.await()
        }
        val full = async(start = CoroutineStart.UNDISPATCHED) { sync.run() }
        assertEquals("638 added", kotlinx.coroutines.withTimeout(2000) { sync.run(bookmarksOnly = true) })
        pending.complete("Page not found")
        assertEquals("Page not found", full.await())
    }

    @Test fun failedBookmarkImportAlsoReachesSignIn() = runBlocking {
        val sync = LibrarySync<String>(this) { "Access denied" }
        assertEquals("Access denied", sync.run(bookmarksOnly = true))
    }

    @Test fun signInReplacesPublicScanAndSharesImportWithLibrary() = runBlocking {
        var version = 0L
        var calls = 0
        val started = CompletableDeferred<Unit>()
        val result = CompletableDeferred<Int>()
        val sync = LibrarySync(this, { version }) {
            if (++calls == 1) {
                started.complete(Unit)
                awaitCancellation()
            }
            result.await()
        }
        val foreground = async { sync.run() }
        started.await()
        version++
        val login = async(start = CoroutineStart.UNDISPATCHED) { sync.run() }
        val library = async(start = CoroutineStart.UNDISPATCHED) { sync.run() }
        result.complete(638)
        assertEquals(638, foreground.await())
        assertEquals(638, login.await())
        assertEquals(638, library.await())
        assertEquals(2, calls)
    }

    @Test fun returningCallerGetsTheActualRefusalAndCanRetryLater() = runBlocking {
        val response = CompletableDeferred<String?>()
        var calls = 0
        val sync = LibrarySync(this) { if (++calls == 1) response.await() else null }
        val foreground = async(start = CoroutineStart.UNDISPATCHED) { sync.run() }
        val afterReturn = async(start = CoroutineStart.UNDISPATCHED) { sync.run() }
        foreground.cancelAndJoin()
        response.complete("Access denied")
        assertEquals("Access denied", afterReturn.await())
        assertEquals(1, calls)
        assertNull(sync.run())
        assertEquals(2, calls)
    }
}
