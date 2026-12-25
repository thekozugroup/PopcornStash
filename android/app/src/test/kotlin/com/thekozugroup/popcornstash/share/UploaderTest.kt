package com.thekozugroup.popcornstash.share

import com.thekozugroup.popcornstash.data.api.ApiClient
import com.thekozugroup.popcornstash.data.api.ApiException
import com.thekozugroup.popcornstash.data.api.baseHttpClient
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/** One file through the resumable upload API, chunk by chunk, resuming where the server is. */
class UploaderTest {
    private val server = MockWebServer()
    private val fake = FakeUploadServer(chunkSize = 5)
    private lateinit var uploader: Uploader
    private val bytes = "the quick brown fox".toByteArray()
    private val source = lazy { BytesSource(bytes) }
    private val measure: () -> Long = { error("Size already known") }
    private val file = SharedFile(uri = "content://media/1", name = "fox.txt", size = bytes.size.toLong(), mime = "text/plain", lastModified = 1_700_000_000)

    @Before
    fun setUp() {
        fake.install(server)
        server.start()
        uploader = Uploader(ApiClient(server.url("/"), baseHttpClient("test")), retryDelays = listOf(0, 0, 0))
    }

    @After
    fun tearDown() = server.close()

    private fun puts() = fake.requests.filter { it.method == "PUT" }.map { it.url.queryParameter("offset")!!.toLong() }

    @Test
    fun aFileGoesUpInTheServersChunkSizeKeepingItsDate() = runBlocking {
        val created = mutableListOf<String>()
        val sent = mutableListOf<Long>()
        val size = uploader.upload(file, measure, source, { created += it }, { sent += it })
        assertEquals(bytes.size.toLong(), size)
        assertEquals("complete", fake.uploads.getValue("u1").state)
        assertEquals(listOf("u1"), created)
        assertEquals(listOf(0L, 5L, 10L, 15L), puts())
        assertEquals(4, source.value.reads)
        assertTrue(fake.requests.none { it.url.encodedPath.endsWith("/verify") })
        assertTrue(fake.requests.none { it.method == "GET" })
        assertArrayEquals(bytes, fake.uploads.getValue("u1").body.readByteArray())
        assertEquals(bytes.size.toLong(), sent.last())
        val create = fake.createBodies.single()
        assertTrue(create.contains("\"last_modified\":1700000000"))
        assertTrue(create.contains("\"mime\":\"text/plain\""))
        assertTrue(create.contains("\"filename\":\"fox.txt\""))
    }

    @Test
    fun aKnownUploadContinuesFromWhatTheServerHas() = runBlocking {
        fake.uploads["u7"] = FakeUploadServer.Upload("u7", "fox.txt", bytes.size.toLong()).also { it.body.write(bytes, 0, 10) }
        uploader.upload(file.copy(uploadId = "u7"), measure, source, {}, {})
        // A resumed upload does not know the server's chunk size: it sends up to 16 MiB at once.
        assertEquals(listOf(10L), puts())
        assertEquals(listOf(0L to 10L), fake.verifiedRanges)
        assertTrue(fake.createBodies.isEmpty())
        assertArrayEquals(bytes, fake.uploads.getValue("u7").body.readByteArray())
    }

    @Test
    fun everyPrefixRangeMustMatchIncludingTheLastShortRange() = runBlocking {
        val boundary = 16L * 1024 * 1024
        val received = boundary + 1
        val size = received + 1
        val upload = FakeUploadServer.Upload("u7", "fox.txt", size)
        val zeros = ByteArray(64 * 1024)
        repeat(256) { upload.body.write(zeros) }
        upload.body.writeByte(1)
        fake.uploads["u7"] = upload
        var position = 0L
        val reopened = object : ChunkSource {
            override fun read(offset: Long, length: Int): ByteArray {
                assertEquals(position, offset)
                position += length
                return ByteArray(length)
            }

            override fun close() = Unit
        }
        try {
            uploader.upload(file.copy(size = size, uploadId = "u7"), measure, lazy { reopened }, {}, {})
            fail("The last byte of the server prefix differs")
        } catch (_: SourceChangedException) {
        }
        assertEquals(listOf(0L to received, boundary to received), fake.verifiedRanges)
        assertEquals(received, position)
        assertEquals(listOf("GET", "POST", "POST"), fake.requests.map { it.method })
    }

    @Test
    fun stoppingDuringAPrefixReadSendsNoDigestOrFileData() = runBlocking {
        fake.uploads["u7"] = FakeUploadServer.Upload("u7", "fox.txt", bytes.size.toLong()).also { it.body.write(bytes, 0, 3) }
        try {
            uploader.upload(file.copy(uploadId = "u7"), measure, source, {}, {}, { !source.isInitialized() })
            fail("Stopped verification continued")
        } catch (_: UploadStoppedException) {
        }
        assertEquals(listOf("GET"), fake.requests.map { it.method })
    }

    @Test
    fun aMissingReceiptCannotAuthorizeADuplicateUpload() = runBlocking {
        try {
            uploader.upload(file.copy(uploadId = "u-gone"), measure, source, {}, {})
            fail("A new share must be confirmed after an ambiguous missing receipt")
        } catch (e: ApiException) {
            assertEquals(404, e.status)
        }
        assertTrue(fake.createBodies.isEmpty())
        assertTrue(puts().isEmpty())
    }

    @Test
    fun aChunkThatFailsIsTriedAgainFromWhatTheServerHas() = runBlocking {
        // A proxy answered 503 to the first chunk: the status says nothing arrived, so it goes again from 0.
        fake.override(
            "PUT",
            "/api/uploads/u1",
            MockResponse.Builder().code(503).build(),
        )
        uploader.upload(file, measure, source, {}, {})
        assertEquals(listOf(0L, 0L, 5L, 10L, 15L), puts())
        assertArrayEquals(bytes, fake.uploads.getValue("u1").body.readByteArray())
    }

    @Test
    fun aMismatchedOffsetFollowsTheServersCount() = runBlocking {
        fake.uploads["u7"] = FakeUploadServer.Upload("u7", "fox.txt", bytes.size.toLong()).also { it.body.write(bytes, 0, 10) }
        // Another writer advanced after GET but before the prefix check. No blind PUT at 5.
        fake.override(
            "GET",
            "/api/uploads/u7",
            MockResponse.Builder().body("""{"id":"u7","size":19,"received":5,"state":"receiving"}""").build(),
        )
        try {
            uploader.upload(file.copy(uploadId = "u7"), measure, source, {}, {})
            fail("The receipt changed during verification")
        } catch (e: ResumableUploadException) {
            assertEquals(409, e.status)
        }
        assertTrue(puts().isEmpty())
        uploader.upload(file.copy(uploadId = "u7"), measure, lazy { BytesSource(bytes) }, {}, {})
        assertEquals(listOf(10L), puts())
        assertEquals(listOf("GET", "POST", "GET", "POST", "PUT", "POST"), fake.requests.map { it.method })
        assertEquals(listOf(0L to 10L), fake.verifiedRanges)
        assertArrayEquals(bytes, fake.uploads.getValue("u7").body.readByteArray())
    }

    @Test
    fun cancelledConflictStopsBeforeAnotherChunk() = runBlocking {
        fake.override("PUT", "/api/uploads/u1", MockResponse.Builder().code(409).body("""{"received":0}""").build())
        fake.override("GET", "/api/uploads/u1", MockResponse.Builder()
            .body("""{"id":"u1","size":19,"received":0,"state":"cancelled"}""").build())
        try {
            uploader.upload(file, measure, source, {}, {})
            fail("Cancelled upload continued")
        } catch (_: UploadStoppedException) {
        }
        assertEquals(listOf("POST", "PUT", "GET"), fake.requests.map { it.method })
    }

    @Test
    fun unchangedConflictExhaustsTheRetryBudget() = runBlocking {
        repeat(5) {
            fake.override("PUT", "/api/uploads/u1", MockResponse.Builder().code(409).body("""{"received":0}""").build())
        }
        try {
            uploader.upload(file, measure, source, {}, {})
            fail("An unchanged offset reset the retry budget")
        } catch (e: ApiException) {
            assertEquals(409, e.status)
        }
        assertEquals(listOf(0L, 0L, 0L, 0L), puts())
        assertEquals(4, fake.requests.count { it.method == "GET" })
        assertTrue(fake.requests.none { it.url.encodedPath.endsWith("/complete") })
    }

    @Test
    fun invalidChunkAcknowledgementCannotSkipBytesOrRepeatForever() = runBlocking {
        for ((index, count) in listOf(0, 6, 20).withIndex()) {
            val path = "/api/uploads/u${index + 1}"
            fake.override("PUT", path, MockResponse.Builder().body("""{"received":$count}""").build())
            try {
                uploader.upload(file, measure, source, {}, {})
                fail("Accepted $count bytes for a 5-byte chunk")
            } catch (e: ApiException) {
                assertEquals(ApiException.CODE_UNEXPECTED, e.code)
            }
        }
        assertEquals(listOf(0L, 0L, 0L), puts())
        assertTrue(fake.requests.none { it.url.encodedPath.endsWith("/complete") })
    }

    @Test
    fun aRefusedFileStopsWithTheServersSentence() = runBlocking {
        fake.override(
            "POST",
            "/api/uploads",
            MockResponse.Builder().code(413).addHeader("Content-Type", "application/json")
                .body("""{"error":{"code":"payload_too_large","message":"There is not enough free space on the stash for this file."}}""").build(),
        )
        try {
            uploader.upload(file, measure, source, {}, {})
            fail("The upload should have stopped")
        } catch (e: ApiException) {
            assertEquals("There is not enough free space on the stash for this file.", e.message)
        }
    }

    @Test
    fun nothingIsSentOnceTheUploadIsNoLongerWanted() = runBlocking {
        var wanted = true
        try {
            uploader.upload(file, measure, source, {}, { sent -> if (sent >= 5) wanted = false }, { wanted })
            fail("The upload should have stopped")
        } catch (_: UploadStoppedException) {
        }
        assertEquals(listOf(0L), puts())
        assertTrue(fake.requests.none { it.url.encodedPath.endsWith("/complete") })
    }

    @Test
    fun aFileThatShrankStopsTheUpload() = runBlocking {
        try {
            uploader.upload(file.copy(size = bytes.size.toLong() + 10), measure, source, {}, {})
            fail("The upload should have stopped")
        } catch (_: SourceUnreadableException) {
        }
    }
}
