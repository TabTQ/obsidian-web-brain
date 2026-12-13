package dev.brain.core.network

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class BrainClientTest {
    private lateinit var server: MockWebServer
    private lateinit var client: BrainClient

    @Before fun setUp() {
        server = MockWebServer()
        server.start()
        client = BrainClient(server.url("/").toString(), "brk_test")
    }

    @After fun tearDown() = server.shutdown()

    @Test fun sendsKeyAndReadsNote() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"path":"Ideas/Plan.md","content":"# Plan","etag":"abc","mtime":1,"extra":true}"""))
        val note = client.note("Ideas/Plan.md")
        assertEquals("Plan", note.title)
        val req = server.takeRequest()
        assertEquals("Bearer brk_test", req.getHeader("Authorization"))
        assertEquals("1", req.getHeader("X-Brain-Request"))
        assertEquals("/api/v1/note?path=Ideas%2FPlan.md", req.path)
    }

    @Test fun staleSaveIsReported() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(409).setBody("""{"error":"Stale write rejected","code":"stale"}"""))
        try {
            client.save("a.md", "x", "old")
            fail("expected an error")
        } catch (e: BrainApiException) {
            assertTrue(e.isStale)
        }
        val body = server.takeRequest().body.readUtf8()
        assertTrue(body.contains("\"etag\":\"old\""))
    }

    @Test fun captureSendsIdempotencyKey() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"ok":true,"path":"Daily/2026-12-13.md","etag":"e","replayed":true}"""))
        val r = client.capture("milk", "daily", "id-1")
        assertTrue(r.replayed)
        val req = server.takeRequest()
        assertEquals("id-1", req.getHeader("Idempotency-Key"))
        assertEquals("POST", req.method)
    }

    @Test fun searchAsksForRelevance() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"query":"x","results":[{"path":"b.md","matches":[{"line":3,"text":"x y","ranges":[[0,1]]}],"nameMatch":false,"score":12.5}]}"""))
        val r = client.search("x")
        assertEquals(12.5, r.results.single().score, 0.0)
        assertTrue(server.takeRequest().path!!.contains("sort=relevance"))
    }

    @Test fun pairingNeedsNoKey() = runBlocking {
        val anon = BrainClient(server.url("/").toString(), null)
        server.enqueue(MockResponse().setBody("""{"key":"brk_new","device":{"id":"d1","name":"Pixel","scope":"write","hint":"brk_new","createdAt":1}}"""))
        val r = anon.finishPairing("123456", "Pixel")
        assertEquals("brk_new", r.key)
        assertNull(server.takeRequest().getHeader("Authorization"))
    }

    @Test fun readsLiveEvents() = runBlocking {
        server.enqueue(
            MockResponse().setHeader("Content-Type", "text/event-stream")
                .setBody("event: hello\ndata: {}\n\nevent: vault\ndata: {\"type\":\"change\",\"path\":\"a.md\"}\n\n"),
        )
        val e = client.events().first()
        assertEquals("a.md", e.path)
    }
}
