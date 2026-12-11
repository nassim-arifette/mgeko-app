package app.mgeko.reader

import app.mgeko.reader.data.LibrarySync
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LibrarySyncTest {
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
