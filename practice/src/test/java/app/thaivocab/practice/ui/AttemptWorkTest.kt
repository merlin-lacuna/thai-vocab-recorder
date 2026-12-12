package app.thaivocab.practice.ui

import app.thaivocab.practice.Attempt
import app.thaivocab.practice.Heard
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

/**
 * [AttemptWork] with a server in memory. A "gate" stops one call of the server in the
 * middle until the test opens it, so the test can call the work during an upload.
 */
class AttemptWorkTest {
    /** The attempt rows and clips of the server, and the order of the calls. */
    private class Server : AttemptApi {
        /** Attempt id to score (null: no score). */
        val rows = linkedMapOf<String, Int?>()
        val clips = mutableSetOf<String>()
        val calls = mutableListOf<String>()
        /** The calls without `process`: the calls that the work makes one after the other. */
        val lockedCalls: List<String> get() = calls.filterNot { it.startsWith("process") }
        /** The save call number n (from 0) waits for the gate with the key n. The same for `process`. */
        val saveGates = mutableMapOf<Int, CompletableDeferred<Unit>>()
        val processGates = mutableMapOf<Int, CompletableDeferred<Unit>>()
        /** Save calls with these numbers upload the clip and then fail before the row is written. */
        val saveFails = mutableSetOf<Int>()
        var scoreFails = false
        var processFails = false
        var saves = 0
        var processes = 0
        /** Number of calls that have started and not ended. More than 1 at a moment: two steps ran at the same time. */
        var open = 0
        var mostOpen = 0

        private suspend fun <T> step(name: String, block: suspend () -> T): T {
            calls += name
            open++
            mostOpen = maxOf(mostOpen, open)
            try { return block() } finally { open-- }
        }

        override suspend fun saveAttempt(id: String, itemId: String, wav: File) = step("save $id") {
            val n = saves++
            if (!wav.exists()) throw IOException("no file for $id")
            saveGates[n]?.await()
            clips += id
            if (n in saveFails) throw IOException("row of $id not written")
            rows[id] = rows[id]
        }

        override suspend fun process(attemptId: String): Attempt {
            calls += "process $attemptId"
            val n = processes++
            processGates[n]?.await()
            if (processFails) throw IOException("no transcription")
            if (attemptId !in rows) throw IOException("Attempt not found")
            return Attempt(attemptId, "i1", "", rows[attemptId], "u/practice/$attemptId.wav", HEARD, HEARD, null, null)
        }

        override suspend fun setScore(attemptId: String, score: Int) = step("score $attemptId $score") {
            if (scoreFails) throw IOException("score not written")
            // As the real server: an update of a row that does not exist changes nothing and is no error.
            if (attemptId in rows) rows[attemptId] = score
        }

        override suspend fun deleteAttempt(attemptId: String) = step("delete $attemptId") {
            rows -= attemptId
            clips -= attemptId
            Unit
        }
    }

    private val server = Server()
    private var nextId = 1
    private val files = mutableListOf<File>()
    private var changes = 0

    private fun work(scope: CoroutineScope) = AttemptWork(server, scope, "i1", newId = { "a${nextId++}" }) { changes++ }

    private fun wav(): File = File.createTempFile("attempt", ".wav").also { it.writeBytes(ByteArray(44)); files += it }

    private fun test(block: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(10_000) { block() } }

    /** Lets the started coroutines run until [condition] is true. */
    private suspend fun until(condition: () -> Boolean) { while (!condition()) yield() }

    @Test fun `one recording and a score - the attempt is saved, then the score, and the transcription arrives`() = test {
        val w = work(this)
        w.newRecording(wav())
        w.setScore(4)
        w.join()
        assertEquals(mapOf("a1" to 4), server.rows)
        assertEquals(listOf("save a1", "score a1 4"), server.lockedCalls)
        assertEquals(1, server.processes)
        assertEquals("a1", w.result?.id)
        assertNull(w.error)
        assertTrue(w.settled)
        assertFalse(files[0].exists())
    }

    @Test fun `three quick recordings - only the third attempt stays on the server`() = test {
        val gate = CompletableDeferred<Unit>().also { server.saveGates[0] = it }
        val w = work(this)
        w.newRecording(wav())
        until { server.saves == 1 }          // the upload of recording 1 runs
        w.newRecording(wav())
        w.newRecording(wav())
        yield(); yield()
        assertEquals("no other call during the upload", listOf("save a1"), server.calls)
        gate.complete(Unit)
        w.join()
        assertEquals(setOf("a3"), server.rows.keys)
        assertEquals(setOf("a3"), server.clips)
        assertEquals("a3", w.attemptId)
        assertEquals("a3", w.result?.id)
        assertEquals(1, server.mostOpen)
        // Recording 2 was never uploaded, so no call for it.
        assertEquals(listOf("save a1", "delete a1", "save a3"), server.lockedCalls)
        assertEquals("only the third recording is transcribed", listOf("process a3"), server.calls - server.lockedCalls.toSet())
        assertTrue(files.none { it.exists() })
    }

    @Test fun `discard during the upload - no attempt stays on the server`() = test {
        val gate = CompletableDeferred<Unit>().also { server.saveGates[0] = it }
        val w = work(this)
        w.newRecording(wav())
        until { server.saves == 1 }
        val job = w.discard()
        gate.complete(Unit)
        job.join()
        w.join()
        assertTrue(server.rows.isEmpty())
        assertTrue(server.clips.isEmpty())
        assertEquals(listOf("save a1", "delete a1"), server.calls)
        assertTrue(w.settled)
        assertNull(w.attemptId)
        assertFalse(files[0].exists())
    }

    @Test fun `discard after two recordings during the second upload - no attempt stays`() = test {
        val gate = CompletableDeferred<Unit>().also { server.saveGates[1] = it }
        val w = work(this)
        w.newRecording(wav())
        w.join()
        w.newRecording(wav())
        until { server.saves == 2 }
        w.discard()
        gate.complete(Unit)
        w.join()
        assertTrue(server.rows.isEmpty())
        assertTrue(server.clips.isEmpty())
        assertEquals(1, server.mostOpen)
    }

    @Test fun `a score tapped during the upload is written after the save`() = test {
        val gate = CompletableDeferred<Unit>().also { server.saveGates[0] = it }
        val w = work(this)
        w.newRecording(wav())
        until { server.saves == 1 }
        w.setScore(2)
        yield(); yield()
        assertEquals(listOf("save a1"), server.calls)
        assertFalse(w.settled)
        gate.complete(Unit)
        w.join()
        assertEquals(mapOf("a1" to 2), server.rows)
        assertEquals(listOf("save a1", "score a1 2"), server.lockedCalls)
        assertTrue(w.settled)
    }

    @Test fun `a second score replaces the first score`() = test {
        val w = work(this)
        w.newRecording(wav())
        w.setScore(2)
        w.join()
        w.setScore(5)
        assertFalse(w.settled)
        w.join()
        assertEquals(mapOf("a1" to 5), server.rows)
        assertTrue(w.settled)
        assertEquals("the same score again makes no call", server.calls, server.calls.also { w.setScore(5); w.join() })
    }

    @Test fun `a new recording does not wait for the transcription of the old one and drops its late answer`() = test {
        val gate = CompletableDeferred<Unit>().also { server.processGates[0] = it }
        val w = work(this)
        w.newRecording(wav())
        until { server.processes == 1 }      // `process` of recording 1 runs and does not end
        w.newRecording(wav())
        until { server.processes == 2 }
        // Recording 2 is saved and its transcription has arrived, while the first `process` call still runs.
        until { w.result != null }
        assertEquals(setOf("a2"), server.rows.keys)
        assertEquals("a2", w.result?.id)
        gate.complete(Unit)
        w.join()
        assertEquals("a2", w.result?.id)
        assertNull(w.error)
    }

    @Test fun `a late failure of the old transcription is not shown`() = test {
        val gate = CompletableDeferred<Unit>().also { server.processGates[0] = it }
        val w = work(this)
        w.newRecording(wav())
        until { server.processes == 1 }
        w.newRecording(wav())
        until { w.result != null }
        gate.complete(Unit)                  // the server answers "Attempt not found" for the deleted attempt 1
        w.join()
        assertNull(w.error)
        assertEquals("a2", w.result?.id)
    }

    @Test fun `a save that failed after the upload runs again with the same id`() = test {
        // The new recording and the score start one run each; each run tries the save one time.
        server.saveFails += setOf(0, 1)
        val w = work(this)
        w.newRecording(wav())
        w.setScore(3)
        w.join()
        assertEquals("row of a1 not written", w.saveError)
        assertFalse(w.settled)
        assertTrue("the file stays for the next try", files[0].exists())
        assertEquals(setOf("a1"), server.clips)
        w.retry()
        w.join()
        assertNull(w.error)
        assertEquals(listOf("save a1", "save a1", "save a1", "score a1 3"), server.lockedCalls)
        assertEquals(setOf("a1"), server.clips)
        assertEquals(mapOf("a1" to 3), server.rows)
        assertTrue(w.settled)
    }

    @Test fun `discard after a failed save deletes the uploaded clip and the file`() = test {
        server.saveFails += setOf(0, 1)
        val w = work(this)
        w.newRecording(wav())
        w.setScore(3)
        w.join()
        assertNotNull(w.saveError)
        w.discard()
        w.join()
        assertTrue(server.clips.isEmpty())
        assertTrue(server.rows.isEmpty())
        assertFalse(files[0].exists())
        assertTrue(w.settled)
        assertNull(w.error)
    }

    @Test fun `a failed score write is an error of the save and a retry writes the score`() = test {
        server.scoreFails = true
        val w = work(this)
        w.newRecording(wav())
        w.setScore(4)
        w.join()
        assertEquals("score not written", w.saveError)
        assertFalse(w.settled)
        server.scoreFails = false
        w.retry()
        w.join()
        assertEquals(mapOf("a1" to 4), server.rows)
        assertTrue(w.settled)
        assertEquals("the attempt is not saved a second time", 1, server.saves)
    }

    @Test fun `a failed transcription alone leaves the work settled and a retry asks again`() = test {
        server.processFails = true
        val w = work(this)
        w.newRecording(wav())
        w.setScore(4)
        w.join()
        assertNull(w.saveError)
        assertEquals("no transcription", w.processError)
        assertEquals("no transcription", w.error)
        assertTrue(w.settled)
        server.processFails = false
        w.retry()
        w.join()
        assertNull(w.error)
        assertEquals("a1", w.result?.id)
        assertEquals(2, server.processes)
    }

    @Test fun `a round without a recording has nothing to delete`() = test {
        val w = work(this)
        w.discard().join()
        assertTrue(server.calls.isEmpty())
        assertTrue(w.settled)
    }

    private companion object {
        val HEARD = Heard("ข้าว", true, null)
    }
}
