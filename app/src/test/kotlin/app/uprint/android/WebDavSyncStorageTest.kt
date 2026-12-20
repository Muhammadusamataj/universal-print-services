package app.uprint.android

import java.io.FileNotFoundException
import java.util.Base64
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Exercises the real HTTP requests the WebDAV adapter sends, against MockWebServer. */
class WebDavSyncStorageTest {
    private val server = MockWebServer()
    private lateinit var storage: WebDavSyncStorage

    @Before
    fun setUp() {
        server.start()
        storage = WebDavSyncStorage(server.url("/dav/").toString(), "user", "pass")
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun multistatus(vararg names: String) = buildString {
        append("<?xml version=\"1.0\"?><d:multistatus xmlns:d=\"DAV:\">")
        append("<d:response><d:href>/dav/</d:href><d:propstat><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>")
        names.forEach { n ->
            append("<d:response><d:href>/dav/$n</d:href><d:propstat><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>")
        }
        append("</d:multistatus>")
    }

    @Test
    fun writeSendsAnAuthenticatedPutWithThePayload() {
        server.enqueue(MockResponse().setResponseCode(201))
        val payload = ByteArray(5000) { (it % 251).toByte() }

        storage.write("abc.psenc") { it.write(payload) }

        val request = server.takeRequest()
        assertEquals("PUT", request.method)
        assertEquals("/dav/abc.psenc", request.path)
        assertEquals("Basic " + Base64.getEncoder().encodeToString("user:pass".toByteArray()), request.getHeader("Authorization"))
        assertArrayEquals(payload, request.body.readByteArray())
    }

    @Test
    fun listParsesThePropfindAndSkipsTheCollection() {
        server.enqueue(MockResponse().setResponseCode(207).setHeader("Content-Type", "application/xml").setBody(multistatus("a.psenc", "b.psenc")))

        assertEquals(listOf("a.psenc", "b.psenc"), storage.list())

        val request = server.takeRequest()
        assertEquals("PROPFIND", request.method)
        assertEquals("1", request.getHeader("Depth"))
    }

    @Test
    fun existsUsesHead() {
        server.enqueue(MockResponse().setResponseCode(200))
        server.enqueue(MockResponse().setResponseCode(404))

        assertTrue(storage.exists("a.psenc"))
        assertFalse(storage.exists("gone.psenc"))
        assertEquals("HEAD", server.takeRequest().method)
        assertEquals("HEAD", server.takeRequest().method)
    }

    @Test
    fun readReturnsTheBody() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("payload"))
        assertEquals("payload", storage.read("a.psenc").use { it.readBytes().toString(Charsets.UTF_8) })
        assertEquals("GET", server.takeRequest().method)
    }

    @Test
    fun readingAMissingFileFails() {
        server.enqueue(MockResponse().setResponseCode(404))
        assertThrows(FileNotFoundException::class.java) { storage.read("missing.psenc") }
    }

    @Test
    fun deleteSendsDeleteAndIgnoresAMissingFile() {
        server.enqueue(MockResponse().setResponseCode(204))
        server.enqueue(MockResponse().setResponseCode(404))

        storage.delete("a.psenc")
        storage.delete("already-gone.psenc")

        val first = server.takeRequest()
        assertEquals("DELETE", first.method)
        assertEquals("/dav/a.psenc", first.path)
        assertEquals("/dav/already-gone.psenc", server.takeRequest().path)
    }

    @Test
    fun aServerErrorFailsTheWrite() {
        server.enqueue(MockResponse().setResponseCode(500))
        assertThrows(WebDavException::class.java) { storage.write("a.psenc") { it.write(byteArrayOf(1)) } }
    }

    @Test
    fun jpegLikeBinarySurvivesTheRoundTrip() {
        val payload = ByteArray(1024) { (it * 7).toByte() }
        server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(payload)))
        assertArrayEquals(payload, storage.read("x.psenc").use { it.readBytes() })
    }
}
