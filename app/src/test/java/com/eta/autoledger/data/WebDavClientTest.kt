package com.eta.autoledger.data

import java.io.IOException
import java.nio.charset.StandardCharsets.UTF_8
import java.util.concurrent.TimeUnit
import okhttp3.Credentials
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class WebDavClientTest {

    private lateinit var server: MockWebServer
    private val authorization = Credentials.basic("user", "密码", UTF_8)

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun testConnectionUsesPropfindMkcolPutAndDelete() {
        server.enqueue(MockResponse().setResponseCode(207))
        server.enqueue(MockResponse().setResponseCode(207))
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setResponseCode(201))
        server.enqueue(MockResponse().setResponseCode(201))
        server.enqueue(MockResponse().setResponseCode(204))

        assertEquals("连接正常", WebDavClient.test(target("/dav/already-exists/backup")))

        val requests = List(6) { requireNotNull(server.takeRequest(1, TimeUnit.SECONDS)) }
        assertEquals(
            listOf("PROPFIND", "PROPFIND", "PROPFIND", "MKCOL", "PUT", "DELETE"),
            requests.map { it.method },
        )
        assertEquals(
            listOf(
                "/dav",
                "/dav/already-exists",
                "/dav/already-exists/backup",
                "/dav/already-exists/backup",
                "/dav/already-exists/backup/.autoledger_probe",
                "/dav/already-exists/backup/.autoledger_probe",
            ),
            requests.map { it.path },
        )
        requests.forEach { request ->
            assertEquals(authorization, request.getHeader("Authorization"))
        }
        assertEquals("ok", requests[4].body.readUtf8())
    }

    @Test
    fun existingRootIsNotRecreated() {
        server.enqueue(MockResponse().setResponseCode(207))

        WebDavClient.ensureDir(target("/dav"))

        val request = server.takeRequest()
        assertEquals("PROPFIND", request.method)
        assertEquals("0", request.getHeader("Depth"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun forbiddenExistingRootDoesNotFallThroughToMkcol() {
        server.enqueue(MockResponse().setResponseCode(403))

        val error = assertThrows(IOException::class.java) {
            WebDavClient.ensureDir(target("/dav"))
        }

        assertTrue(error.message.orEmpty().contains("访问目录失败"))
        assertTrue(error.message.orEmpty().contains("HTTP 403"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun listUsesPropfindAndParsesFileNames() {
        server.enqueue(
            MockResponse()
                .setResponseCode(207)
                .setBody(
                    """
                    <?xml version="1.0" encoding="utf-8"?>
                    <d:multistatus xmlns:d="DAV:">
                      <d:response><d:href>/dav/backup/</d:href></d:response>
                      <d:response><d:href>/dav/backup/autoledger-backup-20261130.json</d:href></d:response>
                      <d:response><d:href>/dav/backup/autoledger-backup-20261129.json</d:href></d:response>
                    </d:multistatus>
                    """.trimIndent(),
                ),
        )

        assertEquals(
            listOf(
                "autoledger-backup-20261130.json",
                "autoledger-backup-20261129.json",
            ),
            WebDavClient.list(target()),
        )

        val request = server.takeRequest()
        assertEquals("PROPFIND", request.method)
        assertEquals("/dav/backup", request.path)
        assertEquals("1", request.getHeader("Depth"))
        assertEquals("application/xml; charset=utf-8", request.getHeader("Content-Type"))
        assertTrue(request.body.readUtf8().contains("<d:propfind"))
    }

    @Test
    fun ensureDirReportsUnexpectedMkcolStatus() {
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setResponseCode(409))

        val error = assertThrows(IOException::class.java) {
            WebDavClient.ensureDir(target("/blocked"))
        }

        assertTrue(error.message.orEmpty().contains("HTTP 409"))
    }

    @Test
    fun listReportsPropfindFailureWhenResponseBodyIsEmpty() {
        server.enqueue(MockResponse().setResponseCode(403))

        val error = assertThrows(IOException::class.java) {
            WebDavClient.list(target())
        }

        assertTrue(error.message.orEmpty().contains("HTTP 403"))
    }

    @Test
    fun deleteReportsUnexpectedResponse() {
        server.enqueue(MockResponse().setResponseCode(403))

        val error = assertThrows(IOException::class.java) {
            WebDavClient.delete(target(), "old-backup.json")
        }

        assertTrue(error.message.orEmpty().contains("HTTP 403"))
    }

    @Test
    fun directoryPrefixesPreserveIpv6AndEncodedPathSegments() {
        assertEquals(
            listOf(
                "https://[::1]:8443/dav",
                "https://[::1]:8443/dav/folder%20one",
                "https://[::1]:8443/dav/folder%20one/a%2Fb",
            ),
            WebDavClient.directoryPrefixes(
                "https://user:pass@[::1]:8443/dav/folder%20one/a%2Fb?ignored=1#fragment",
            ),
        )
    }

    @Test
    fun downloadDistinguishesPayloadNotFoundAndFailure() {
        server.enqueue(MockResponse().setBody("backup"))
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setResponseCode(403))

        assertArrayEquals(
            "backup".toByteArray(),
            WebDavClient.download(target(), "autoledger-backup.json"),
        )
        assertNull(WebDavClient.download(target(), "missing.json"))

        val error = assertThrows(IOException::class.java) {
            WebDavClient.download(target(), "forbidden.json")
        }
        assertTrue(error.message.orEmpty().contains("HTTP 403"))
    }

    @Test
    fun conditionalUploadUsesEtagAndRejectsLostUpdate() {
        server.enqueue(MockResponse().setResponseCode(204))
        WebDavClient.uploadConditional(
            target = target(),
            name = WebDavSyncManager.FILE_DATA,
            bytes = "data".toByteArray(),
            etag = "\"revision-1\"",
            createOnly = false,
        )
        assertEquals("\"revision-1\"", server.takeRequest().getHeader("If-Match"))

        server.enqueue(MockResponse().setResponseCode(412))
        assertThrows(WebDavClient.PreconditionFailedException::class.java) {
            WebDavClient.uploadConditional(
                target = target(),
                name = WebDavSyncManager.FILE_DATA,
                bytes = "data".toByteArray(),
                etag = "\"revision-1\"",
                createOnly = false,
            )
        }
    }

    @Test
    fun createOnlyUploadUsesIfNoneMatchAndDownloadKeepsEtag() {
        server.enqueue(MockResponse().setResponseCode(201))
        WebDavClient.uploadConditional(
            target = target(),
            name = WebDavSyncManager.FILE_DATA,
            bytes = "data".toByteArray(),
            etag = null,
            createOnly = true,
        )
        assertEquals("*", server.takeRequest().getHeader("If-None-Match"))

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("remote")
                .addHeader("ETag", "\"revision-2\""),
        )
        val remote = requireNotNull(
            WebDavClient.downloadWithMetadata(target(), WebDavSyncManager.FILE_DATA),
        )
        assertEquals("remote", remote.bytes.toString(Charsets.UTF_8))
        assertEquals("\"revision-2\"", remote.etag)
    }

    private fun target(path: String = "/dav/backup"): WebDavClient.Target =
        WebDavClient.Target(server.url(path).toString().trimEnd('/'), "user", "密码")
}
