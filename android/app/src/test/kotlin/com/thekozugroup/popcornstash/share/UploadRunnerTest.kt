package com.thekozugroup.popcornstash.share

import com.thekozugroup.popcornstash.data.api.ApiClient
import com.thekozugroup.popcornstash.data.api.baseHttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** A confirmed batch, file by file, for the person who confirmed it and nobody else. */
class UploadRunnerTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val server = MockWebServer()
    private val fake = FakeUploadServer(chunkSize = 4)
    private lateinit var api: ApiClient
    private lateinit var store: UploadBatchStore
    private val contents = mapOf(
        "content://media/1" to "first file".toByteArray(),
        "content://media/2" to "second, longer file".toByteArray(),
    )
    private val opened = mutableListOf<BytesSource>()

    private val batch get() = UploadBatch(
        id = "batch-1",
        userId = "u-ana",
        userName = "Ana Ribeiro",
        server = api.server.toString(),
        files = listOf(
            SharedFile("content://media/1", "first.txt", size = 10),
            // The provider did not say how big this one is.
            SharedFile("content://media/2", "second.txt", size = null),
        ),
    )

    @Before
    fun setUp() {
        fake.install(server)
        server.start()
        api = ApiClient(server.url("/"), baseHttpClient("test"))
        store = UploadBatchStore(folder.newFolder("uploads"))
    }

    @After
    fun tearDown() = server.close()

    private fun runner(apiFor: suspend (UploadBatch) -> ApiClient? = { api }, open: (SharedFile) -> ChunkSource = ::source) =
        UploadRunner(
            store = store,
            apiFor = apiFor,
            open = open,
            measure = { file -> contents.getValue(file.uri).size.toLong() },
            uploader = { Uploader(it, retryDelays = listOf(0)) },
        )

    private fun source(file: SharedFile): ChunkSource = BytesSource(contents.getValue(file.uri)).also { opened += it }

    // The server has already created the upload, but the worker cannot know its id yet.
    private fun duringCreation(action: suspend (Deferred<UploadOutcome>, () -> Unit) -> Unit) = runBlocking {
        val created = CompletableDeferred<Unit>()
        val reply = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val response = fake.dispatch(request)
                if (request.method == "POST" && request.url.encodedPath == "/api/uploads") {
                    created.complete(Unit)
                    check(reply.await(10, TimeUnit.SECONDS))
                }
                return response
            }
        }
        store.save(batch)
        val worker = async { runner().run(batch.id) {} }
        try {
            withTimeout(5_000) { created.await() }
            action(worker, reply::countDown)
        } finally {
            reply.countDown()
            worker.join()
        }
    }

    @Test
    fun networkInterruptionDuringCreateResumesWithTheSameId() = duringCreation { worker, reply ->
        worker.cancel()
        coroutineScope {
            val replacement = async(start = CoroutineStart.UNDISPATCHED) { runner().run(batch.id) {} }
            reply()
            assertEquals(UploadOutcome.Done(2), replacement.await())
        }
        assertEquals(2, fake.createBodies.size)
        assertTrue(fake.requests.none { it.method == "DELETE" })
        assertEquals("/api/uploads/u1", fake.requests.first { it.method == "GET" }.url.encodedPath)
    }

    @Test
    fun stopDeletesLateCreationEvenWhenWorkIsCancelled() = duringCreation { worker, reply ->
        val result = stopBatch(store, batch.id, api, batch.userId, {}) {
            assertNull(store.load(batch.id))
            worker.cancel()
            reply()
        }
        assertEquals(UploadStop.Stopped, result)
        assertTrue(fake.uploads.isEmpty())
        assertEquals(listOf("POST", "DELETE"), fake.requests.map { it.method })
        assertNull(store.load(batch.id))
    }

    @Test
    fun lateDeleteFailureDoesNotConfirmAStop() = duringCreation { worker, reply ->
        fake.override("DELETE", "/api/uploads/u1", MockResponse.Builder().code(503).build())
        assertEquals(UploadStop.Failed, stopBatch(store, batch.id, api, batch.userId, {}) { reply() })
        assertEquals(UploadOutcome.Stopped, worker.await())
        assertEquals(listOf("POST", "DELETE"), fake.requests.map { it.method })
    }

    @Test
    fun interruptedCreationIsNotMistakenForAnUnstartedUpload() = runBlocking {
        store.save(batch)
        fake.override("POST", "/api/uploads", MockResponse.Builder().code(503).build())
        assertTrue(runner().run(batch.id) {} is UploadOutcome.RetryLater)
        val restarted = UploadBatchStore(folder.root.resolve("uploads"))
        assertEquals(UploadStop.CleanupUnconfirmed, stopBatch(restarted, batch.id, api, batch.userId, {}) {})
        restarted.save(batch)
        assertEquals(UploadStop.Stopped, stopBatch(restarted, batch.id, api, batch.userId, {}) {})
    }

    @Test
    fun signOutWaitsForLateDeletion() = duringCreation { worker, reply ->
        stopForSignOut(store, api, batch.userId, {}) {
            worker.cancel()
            reply()
        }
        assertTrue(fake.uploads.isEmpty())
        assertNull(store.load(batch.id))
    }

    @Test
    fun expiredSessionCannotActOnALateReply() = duringCreation { worker, reply ->
        store.clear()
        reply()
        assertEquals(UploadOutcome.Stopped, worker.await())
        assertEquals(listOf("POST"), fake.requests.map { it.method })
        assertNull(store.load(batch.id))
    }

    @Test
    fun stoppingDropsOnlyUnfinishedUploadsAndDoesNotRepeatCleanup() = runBlocking {
        val active = batch.copy(files = listOf(
            batch.files.first().copy(uploadId = "complete", done = true),
            batch.files.last().copy(uploadId = "partial"),
        ))
        store.save(active)
        fake.override("GET", "/api/uploads/partial", uploadStatus("partial", "cancelled"))
        val released = mutableListOf<UploadBatch>()
        var cancellations = 0
        suspend fun stop() = stopBatch(store, batch.id, api, batch.userId, { released += it }) {
            assertNull(store.load(batch.id))
            cancellations++
        }
        assertEquals(UploadStop.Stopped, stop())
        assertEquals(UploadStop.Inactive, stop())
        assertEquals(1, cancellations)
        assertEquals(listOf(active), released)
        assertEquals(listOf("DELETE /api/uploads/partial", "GET /api/uploads/partial"), fake.requests.map { "${it.method} ${it.url.encodedPath}" })
    }

    private fun uploadStatus(id: String, state: String, received: Long = 10) = MockResponse.Builder()
        .body("""{"id":"$id","filename":"first.txt","size":10,"received":$received,"state":"$state"}""").build()

    private fun savedUpload() = batch.copy(files = listOf(batch.files.first().copy(uploadId = "u7")))

    @Test
    fun publishingSurvivesRestartAndOnlyChecksStatusUntilComplete() = runBlocking {
        store.save(batch.copy(files = batch.files.take(1)))
        fake.override("POST", "/api/uploads/u1/complete", MockResponse.Builder().code(503).build())
        fake.override("GET", "/api/uploads/u1", uploadStatus("u1", "publishing"))
        assertTrue(runner().run(batch.id) {} is UploadOutcome.RetryLater)
        val parked = batch.files.first().copy(uploadId = "u1", publishing = true)
        store = UploadBatchStore(folder.root.resolve("uploads"))
        val restarted = runner(open = { error("No read grant") })
        for (reply in listOf(
            MockResponse.Builder().code(503).build(),
            uploadStatus("u1", "receiving", 3),
            uploadStatus("u1", "receiving"),
            uploadStatus("u1", "publishing"),
        )) {
            assertEquals(parked, store.load(batch.id)!!.files.single())
            fake.override("GET", "/api/uploads/u1", reply)
            assertTrue(restarted.run(batch.id) { assertEquals(0, it.doneFiles) } is UploadOutcome.RetryLater)
        }
        fake.override("GET", "/api/uploads/u1", uploadStatus("u1", "complete"))
        assertEquals(UploadOutcome.Done(1), restarted.run(batch.id) {})
        assertEquals(listOf("POST", "PUT", "PUT", "PUT", "POST") + List(6) { "GET" }, fake.requests.map { it.method })
        assertNull(store.load(batch.id))
    }

    @Test
    fun publishingHoldsLaterFilesUntilTheSameReceiptCompletes() = runBlocking {
        store.save(batch.copy(files = listOf(savedUpload().files.single(), batch.files.last())))
        fake.override("GET", "/api/uploads/u7", uploadStatus("u7", "publishing"))
        assertTrue(runner().run(batch.id) {} is UploadOutcome.RetryLater)
        assertTrue(opened.isEmpty())
        assertEquals(listOf("GET"), fake.requests.map { it.method })
        fake.override("GET", "/api/uploads/u7", uploadStatus("u7", "complete"))
        assertEquals(UploadOutcome.Done(2), runner().run(batch.id) {})
        assertEquals(listOf("second.txt"), fake.uploads.values.map { it.filename })
        assertEquals(1, opened.size)
    }

    @Test
    fun publishingRequiresMatchingFullReceipt() = runBlocking {
        for (response in listOf(uploadStatus("u7", "publishing", 9), uploadStatus("other", "publishing"))) {
            store.save(savedUpload())
            fake.override("GET", "/api/uploads/u7", response)
            assertTrue(runner().run(batch.id) {} is UploadOutcome.Failed)
        }
        assertTrue(opened.isEmpty())
        assertEquals(listOf("GET", "GET"), fake.requests.map { it.method })
    }

    @Test
    fun publishingAfterChunkConflictCannotBeStoppedOrDeletedAtSignOut() = runBlocking {
        store.save(savedUpload())
        fake.override("GET", "/api/uploads/u7", uploadStatus("u7", "receiving", 0))
        fake.override("PUT", "/api/uploads/u7", MockResponse.Builder().code(409).build())
        fake.override("GET", "/api/uploads/u7", uploadStatus("u7", "publishing"))
        assertTrue(runner().run(batch.id) {} is UploadOutcome.RetryLater)
        assertEquals(UploadStop.Failed, stopBatch(store, batch.id, api, batch.userId, {}) { error("Stale Stop") })
        val parked = store.load(batch.id)!!
        assertTrue(parked.files.single().publishing)
        val released = mutableListOf<UploadBatch>()
        stopForSignOut(store, api, batch.userId, { released += it }) {}
        assertEquals(listOf(parked), released)
        assertNull(store.load(batch.id))
        assertEquals(listOf("GET", "PUT", "GET"), fake.requests.map { it.method })
    }

    @Test
    fun stopDuringPublicationRaceDoesNotClaimCancellation() = runBlocking {
        store.save(savedUpload())
        fake.override("DELETE", "/api/uploads/u7", MockResponse.Builder().code(503).build())
        assertEquals(UploadStop.Failed, stopBatch(store, batch.id, api, batch.userId, {}) {})
        assertEquals(listOf("DELETE"), fake.requests.map { it.method })
    }

    private fun stalled(received: Int) = MockResponse.Builder().code(400)
        .body("""{"error":{"code":"bad_request","message":"Connection stalled.","received":$received},"received":$received}""")
        .build()

    @Test
    fun changedBytesAtTheSameUriStopWithoutAppendingOrDeleting() = runBlocking {
        val file = savedUpload()
        for (received in listOf(4, 10)) {
            store.save(file)
            val original = contents.getValue(file.files.single().uri)
            val changed = original.copyOf().also { it[received - 1] = 0 }
            val partial = FakeUploadServer.Upload("u7", "first.txt", 10).also { it.body.write(original, 0, received) }
            fake.uploads["u7"] = partial
            val start = fake.requests.size
            val source = BytesSource(changed)
            val result = runner(open = { source }).run(batch.id) {}
            assertEquals(UploadOutcome.SourceChanged, result)
            assertTrue(source.closed)
            assertNull(store.load(batch.id))
            assertEquals(UploadOutcome.Stopped, runner().run(batch.id) {})
            assertEquals(listOf("GET /api/uploads/u7", "POST /api/uploads/u7/verify"),
                fake.requests.drop(start).map { "${it.method} ${it.url.encodedPath}" })
            assertArrayEquals(original.copyOf(received), partial.body.readByteArray())
            assertEquals("Upload stopped" to "The file no longer matches the upload. Check Downloads before sharing it again.",
                UploadNotifications.endWords(result))
        }
    }

    @Test
    fun aPausedWriterCannotSupplyConflictingBytesAfterTheLastAck() = runBlocking {
        store.save(batch.copy(files = batch.files.take(1)))
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "PUT" && request.url.queryParameter("offset") == "4") {
                    // A previous request arrived first. Even the full byte count is not proof.
                    fake.uploads.getValue("u1").body.writeUtf8("other!")
                }
                return fake.dispatch(request)
            }
        }
        assertEquals(UploadOutcome.SourceChanged, runner().run(batch.id) {})
        assertEquals(listOf(4L to 10L), fake.verifiedRanges)
        assertEquals(listOf("POST", "PUT", "PUT", "GET", "POST"), fake.requests.map { it.method })
        assertEquals("/api/uploads/u1/verify", fake.requests.last().url.encodedPath)
        assertEquals("receiving", fake.uploads.getValue("u1").state)
        assertNull(store.load(batch.id))
    }

    @Test
    fun unavailableVerificationKeepsTheSameReceiptUntilTheServerCanCheckIt() = runBlocking {
        store.save(savedUpload())
        val bytes = contents.getValue(batch.files.first().uri)
        fake.uploads["u7"] = FakeUploadServer.Upload("u7", "first.txt", 10).also { it.body.write(bytes, 0, 3) }
        for (code in listOf(404, 405, 503, 409)) {
            fake.override("POST", "/api/uploads/u7/verify", MockResponse.Builder().code(code).build())
            val outcome = runner().run(batch.id) {}
            assertTrue(outcome is UploadOutcome.RetryLater)
            assertEquals(code == 404 || code == 405, (outcome as UploadOutcome.RetryLater).verificationUnavailable)
            assertEquals(savedUpload(), store.load(batch.id))
            assertTrue(fake.requests.all { it.method == "GET" || it.url.encodedPath == "/api/uploads/u7/verify" })
        }
        assertEquals(UploadOutcome.Done(1), runner().run(batch.id) {})
        assertEquals(listOf(0L to 3L), fake.verifiedRanges)
        assertArrayEquals(bytes, fake.uploads.getValue("u7").body.readByteArray())
    }

    @Test
    fun explicitPublishingErrorParksBeforeAnyFurtherRequest() = runBlocking {
        store.save(batch.copy(files = batch.files.take(1)))
        fake.override("POST", "/api/uploads/u1/complete", MockResponse.Builder().code(503)
            .body("""{"error":{"code":"upload_publishing"}}""").build())
        assertTrue(runner().run(batch.id) {} is UploadOutcome.RetryLater)
        assertTrue(store.load(batch.id)!!.files.single().publishing)
        fake.override("GET", "/api/uploads/u1", uploadStatus("u1", "complete"))
        assertEquals(UploadOutcome.Done(1), runner(open = { error("No grant") }).run(batch.id) {})
        assertEquals(listOf("POST", "PUT", "PUT", "PUT", "POST", "GET"), fake.requests.map { it.method })
    }

    @Test
    fun stalledChunkResumesFromConfirmedOffset() = runBlocking {
        store.save(savedUpload())
        val bytes = contents.getValue(batch.files.first().uri)
        // The initial GET saw zero. By reconciliation the server holds more than the error reported.
        fake.uploads["u7"] = FakeUploadServer.Upload("u7", "first.txt", 10).also { it.body.write(bytes, 0, 3) }
        fake.override("GET", "/api/uploads/u7", uploadStatus("u7", "receiving", 0))
        fake.override("PUT", "/api/uploads/u7", stalled(2))

        assertEquals(UploadOutcome.Done(1), runner().run(batch.id) {})
        assertEquals(listOf("GET", "PUT", "GET", "POST", "PUT", "POST"), fake.requests.map { it.method })
        assertEquals(listOf(0L to 3L), fake.verifiedRanges)
        assertEquals(1, opened.single().reads)
        assertEquals(listOf("0", "3"), fake.requests.filter { it.method == "PUT" }.map { it.url.queryParameter("offset") })
        assertArrayEquals(bytes, fake.uploads.getValue("u7").body.readByteArray())
    }

    @Test
    fun tinyAdvancesUseOneHandleAndCannotResetTheChunkRetryLimit() = runBlocking {
        store.save(savedUpload())
        val bytes = contents.getValue(batch.files.first().uri)
        val upload = FakeUploadServer.Upload("u7", "first.txt", 10)
        fake.uploads["u7"] = upload
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.method == "PUT") {
                    upload.body.write(bytes, upload.body.size.toInt(), 1)
                    fake.override("PUT", "/api/uploads/u7", stalled(upload.body.size.toInt()))
                }
                return fake.dispatch(request)
            }
        }
        assertTrue(runner().run(batch.id) {} is UploadOutcome.RetryLater)
        assertEquals(listOf(0L to 1L, 1L to 2L), fake.verifiedRanges)
        assertEquals(1, opened.single().reads)
        assertTrue(opened.single().closed)
        assertEquals(savedUpload(), store.load(batch.id))

        fake.install(server)
        assertEquals(UploadOutcome.Done(1), runner().run(batch.id) {})
        assertEquals(0L to 2L, fake.verifiedRanges.last())
        assertArrayEquals(bytes, upload.body.readByteArray())
    }

    @Test
    fun unchangedStalledChunkPreservesBatchForRetry() = runBlocking {
        for (offset in listOf(0, 3)) {
            store.save(savedUpload())
            val bytes = contents.getValue(batch.files.first().uri)
            fake.uploads["u7"] = FakeUploadServer.Upload("u7", "first.txt", 10).also { it.body.write(bytes, 0, offset) }
            repeat(2) { fake.override("PUT", "/api/uploads/u7", stalled(offset)) }
            val start = fake.requests.size
            assertTrue(runner().run(batch.id) {} is UploadOutcome.RetryLater)
            val initial = if (offset == 0) listOf("GET") else listOf("GET", "POST")
            assertEquals(initial + listOf("PUT", "GET", "PUT", "GET"), fake.requests.drop(start).map { it.method })
            store = UploadBatchStore(folder.root.resolve("uploads"))
            assertEquals(savedUpload(), store.load(batch.id))
            assertEquals(UploadOutcome.Done(1), runner().run(batch.id) {})
            assertEquals(offset.toString(), fake.requests.last { it.method == "PUT" }.url.queryParameter("offset"))
            assertArrayEquals(bytes, fake.uploads.getValue("u7").body.readByteArray())
        }
        assertTrue(fake.createBodies.isEmpty())
    }

    @Test
    fun transientStatusFailureAfterStallKeepsTheUploadId() = runBlocking {
        store.save(batch.copy(files = batch.files.take(1)))
        fake.override("PUT", "/api/uploads/u1", stalled(0))
        fake.override("GET", "/api/uploads/u1", MockResponse.Builder().code(503).build())
        assertTrue(runner().run(batch.id) {} is UploadOutcome.RetryLater)
        assertEquals("u1", store.load(batch.id)!!.files.single().uploadId)
        assertEquals(UploadOutcome.Done(1), runner().run(batch.id) {})
        assertEquals(listOf("POST", "PUT", "GET", "GET", "PUT", "POST"), fake.requests.map { it.method })
    }

    @Test
    fun stalledChunkRejectsMismatchedIdentityOrSize() = runBlocking {
        for (status in listOf(
            uploadStatus("other", "receiving", 2),
            MockResponse.Builder().body("""{"id":"u7","size":11,"received":2,"state":"receiving"}""").build(),
            MockResponse.Builder().body("""{"id":"u7","filename":"other.txt","size":10,"received":2,"state":"receiving"}""").build(),
        )) {
            store.save(savedUpload())
            fake.override("GET", "/api/uploads/u7", uploadStatus("u7", "receiving", 0))
            fake.override("PUT", "/api/uploads/u7", stalled(2))
            fake.override("GET", "/api/uploads/u7", status)
            val start = fake.requests.size
            assertTrue(runner().run(batch.id) {} is UploadOutcome.Failed)
            assertEquals(listOf("GET", "PUT", "GET"), fake.requests.drop(start).map { it.method })
        }
    }

    @Test
    fun cancelledStalledUploadNeverResumes() = runBlocking {
        store.save(batch)
        fake.override("PUT", "/api/uploads/u1", stalled(2))
        fake.override("GET", "/api/uploads/u1", uploadStatus("u1", "cancelled", 2))
        assertEquals(UploadOutcome.Stopped, runner().run(batch.id) {})
        assertEquals(listOf("POST", "PUT", "GET"), fake.requests.map { it.method })
    }

    @Test
    fun ordinaryBadRequestRemainsTerminal() = runBlocking {
        for ((index, count) in listOf(null, "null", "\"0\"", "-1", "1.5", "5", "9223372036854775808").withIndex()) {
            store.save(batch)
            val extra = count?.let { ",\"received\":$it" }.orEmpty()
            val body = """{"error":{"code":"bad_request","message":"Invalid chunk."}$extra}"""
            fake.override("PUT", "/api/uploads/u${index + 1}", MockResponse.Builder().code(400).body(body).build())
            val start = fake.requests.size
            assertEquals(UploadOutcome.Failed("Invalid chunk."), runner().run(batch.id) {})
            assertEquals(listOf("POST", "PUT", "DELETE"), fake.requests.drop(start).map { it.method })
            assertNull(store.load(batch.id))
        }
    }

    @Test
    fun stopAndSignOutStillDeleteAfterWorkerInterruption() = runBlocking {
        for (signOut in listOf(false, true)) {
            val saved = savedUpload()
            store.save(saved)
            val worker = async(start = CoroutineStart.UNDISPATCHED) {
                runner().run(batch.id) { awaitCancellation() }
            }
            worker.cancelAndJoin()
            assertEquals(saved, store.load(batch.id))
            val released = mutableListOf<UploadBatch>()
            if (signOut) {
                stopForSignOut(store, api, batch.userId, { released += it }) {}
            } else {
                fake.override("GET", "/api/uploads/u7", uploadStatus("u7", "cancelled", 4))
                assertEquals(UploadStop.Stopped, stopBatch(store, batch.id, api, batch.userId, { released += it }) {})
            }
            assertEquals(listOf(saved), released)
            assertNull(store.load(batch.id))
        }
        assertEquals(listOf("DELETE", "GET", "DELETE"), fake.requests.map { it.method })
    }

    @Test
    fun stopAfterCompletionIsInactiveOnBothServerVersions() = runBlocking {
        for (code in listOf(409, 204)) {
            store.save(savedUpload())
            fake.override("DELETE", "/api/uploads/u7", MockResponse.Builder().code(code).build())
            if (code == 204) fake.override("GET", "/api/uploads/u7", uploadStatus("u7", "complete"))
            val restarted = UploadBatchStore(folder.root.resolve("uploads"))
            assertEquals(UploadStop.Inactive, stopBatch(restarted, batch.id, api, batch.userId, {}) {})
            assertNull(restarted.load(batch.id))
        }
        assertEquals(listOf("DELETE", "DELETE", "GET"), fake.requests.map { it.method })
    }

    @Test
    fun stopRequiresConfirmationForTheSameId() = runBlocking {
        for (response in listOf(
            uploadStatus("other", "cancelled"),
            uploadStatus("u7", "receiving"),
            uploadStatus("u7", "complete", 4),
            uploadStatus("u7", "cancelled", 11),
            MockResponse.Builder().code(503).build(),
        )) {
            store.save(savedUpload())
            fake.override("GET", "/api/uploads/u7", response)
            assertEquals(UploadStop.Failed, stopBatch(store, batch.id, api, batch.userId, {}) {})
        }
        assertEquals(10, fake.requests.size)
    }

    @Test
    fun stopAndSignOutNeverDeleteForAnotherAccountOrServer() = runBlocking {
        for (foreign in listOf(savedUpload().copy(userId = "other"), savedUpload().copy(server = "https://other.example/"))) {
            store.save(foreign)
            assertEquals(UploadStop.Failed, stopBatch(store, batch.id, api, batch.userId, {}) {})
            assertEquals(foreign, store.load(batch.id))
            stopForSignOut(store, api, batch.userId, {}) {}
            assertTrue(fake.requests.isEmpty())
        }
    }

    @Test
    fun neitherServerNorWorkerFailureConfirmsAStop() = runBlocking {
        store.save(batch.copy(files = listOf(batch.files.first().copy(uploadId = "partial"))))
        fake.override("DELETE", "/api/uploads/partial", MockResponse.Builder().code(500).build())
        assertEquals(UploadStop.Failed, stopBatch(store, batch.id, api, batch.userId, {}) {})
        store.save(batch)
        assertEquals(UploadStop.Failed, stopBatch(store, batch.id, api, batch.userId, {}) { error("Worker unavailable") })
    }

    @Test
    fun everyFileGoesUpAndTheBatchIsForgotten() = runBlocking {
        store.save(batch)
        val progress = mutableListOf<UploadBatchProgress>()
        val outcome = runner().run("batch-1") { progress += it }
        assertEquals(UploadOutcome.Done(2), outcome)
        assertArrayEquals(contents.getValue("content://media/1"), fake.uploads.getValue("u1").body.readByteArray())
        assertArrayEquals(contents.getValue("content://media/2"), fake.uploads.getValue("u2").body.readByteArray())
        assertNull(store.load("batch-1"))
        assertEquals(2, progress.last().doneFiles)
        assertEquals(29L, progress.last().totalBytes)
        assertTrue(opened.all { it.closed })
    }

    @Test
    fun nobodyOrSomeoneElseSignedInSendsNothing() = runBlocking {
        store.save(batch)
        val outcome = runner(apiFor = { null }).run("batch-1") {}
        assertEquals(UploadOutcome.NotSignedIn, outcome)
        assertTrue(fake.requests.isEmpty())
        assertNull(store.load("batch-1"))
    }

    @Test
    fun aFileAlreadyDoneIsSkippedAfterARestart() = runBlocking {
        store.save(batch.copy(files = listOf(batch.files[0].copy(done = true, uploadId = "u-old"), batch.files[1])))
        assertEquals(UploadOutcome.Done(2), runner().run("batch-1") {})
        assertEquals(listOf("second.txt"), fake.uploads.values.map { it.filename })
    }

    @Test
    fun anotherUploadsSuccessCannotFinishOrDeleteThisFile() = runBlocking {
        store.save(batch.copy(files = batch.files.take(1)))
        fake.override("POST", "/api/uploads/u1/complete", differentDownload())
        assertTrue(runner().run(batch.id) {} is UploadOutcome.Failed)
        assertEquals("receiving", fake.uploads.getValue("u1").state)
        assertEquals(listOf("POST", "PUT", "PUT", "PUT", "POST", "GET"), fake.requests.map { it.method })
        assertEquals("/api/uploads/u1", fake.requests.last().url.encodedPath)
    }

    @Test
    fun olderServerCanConfirmADifferentDownloadIdThroughTheOriginalReceipt() = runBlocking {
        store.save(batch.copy(files = batch.files.take(1)))
        fake.override("POST", "/api/uploads/u1/complete", differentDownload())
        fake.override("GET", "/api/uploads/u1", uploadStatus("u1", "complete"))
        assertEquals(UploadOutcome.Done(1), runner().run(batch.id) {})
        assertEquals(listOf("POST", "PUT", "PUT", "PUT", "POST", "GET"), fake.requests.map { it.method })
        assertEquals("/api/uploads/u1", fake.requests.last().url.encodedPath)
    }

    private fun differentDownload() = MockResponse.Builder()
        .body("""{"id":"other","kind":"upload","name":"first.txt","state":"completed","total_bytes":10,"done_bytes":10}""")
        .build()

    @Test
    fun unreadableFinishReplyChecksTheSameUploadOnce() = runBlocking {
        store.save(batch.copy(files = batch.files.take(1)))
        fake.override("POST", "/api/uploads/u1/complete", MockResponse.Builder().body("{").build())
        fake.override("GET", "/api/uploads/u1", uploadStatus("u1", "complete"))
        assertEquals(UploadOutcome.Done(1), runner().run(batch.id) {})
        assertEquals(listOf("POST", "PUT", "PUT", "PUT", "POST", "GET"), fake.requests.map { it.method })
        assertEquals("/api/uploads/u1", fake.requests.last().url.encodedPath)
    }

    @Test
    fun lostFinishReplyCannotConfirmPartialBytes() = runBlocking {
        store.save(batch.copy(files = batch.files.take(1)))
        fake.override("POST", "/api/uploads/u1/complete", MockResponse.Builder().code(503).build())
        fake.override("GET", "/api/uploads/u1", uploadStatus("u1", "complete", 4))
        assertTrue(runner().run(batch.id) {} is UploadOutcome.Failed)
        assertEquals(listOf("POST", "PUT", "PUT", "PUT", "POST", "GET"), fake.requests.map { it.method })
    }

    @Test
    fun restartRejectsInconsistentCompletionWithoutReadingOrDeleting() = runBlocking {
        for (received in listOf(-1L, 4L, 11L)) {
            store.save(savedUpload())
            fake.override("GET", "/api/uploads/u7", uploadStatus("u7", "complete", received))
            assertTrue(runner().run(batch.id) {} is UploadOutcome.Failed)
        }
        assertTrue(opened.isEmpty())
        assertEquals(listOf("GET", "GET", "GET"), fake.requests.map { it.method })
    }

    @Test
    fun lostFinishReplyIsReconciledBeforeReopeningAfterRestart() = runBlocking {
        store.save(batch.copy(files = batch.files.take(1)))
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val response = fake.dispatch(request)
                // The server committed the file, but the proxy lost the reply.
                return if (request.url.encodedPath.endsWith("/complete")) MockResponse.Builder().code(502).build() else response
            }
        }
        fake.override("GET", "/api/uploads/u1", MockResponse.Builder().code(503).build())
        assertTrue(runner().run(batch.id) {} is UploadOutcome.RetryLater)
        assertEquals("complete", fake.uploads.getValue("u1").state)
        store = UploadBatchStore(folder.root.resolve("uploads"))
        assertEquals("u1", store.load(batch.id)!!.files.single().uploadId)
        val progress = mutableListOf<UploadBatchProgress>()
        val outcome = runner(open = { error("Read grant lost") }).run(batch.id) { progress += it }
        assertEquals(UploadOutcome.Done(1), outcome)
        assertEquals(1, progress.last().doneFiles)
        assertEquals(10L, progress.last().sentBytes)
        assertEquals(listOf("POST", "PUT", "PUT", "PUT", "POST", "GET", "GET"), fake.requests.map { it.method })
        assertNull(store.load(batch.id))
    }

    @Test
    fun completeWithoutLocalSizeNeedsNeitherMeasurementNorReadGrant() = runBlocking {
        val file = savedUpload().files.single().copy(size = null, uri = "content://media/missing")
        store.save(batch.copy(files = listOf(file)))
        fake.override("GET", "/api/uploads/u7", uploadStatus("u7", "complete"))
        val progress = mutableListOf<UploadBatchProgress>()
        assertEquals(UploadOutcome.Done(1), runner().run(batch.id) { progress += it })
        assertEquals(10L, progress.last().totalBytes)
        assertEquals(listOf("GET"), fake.requests.map { it.method })
    }

    @Test
    fun ambiguousStatusCannotReplaceOrCompleteAnUploadByName() = runBlocking {
        store.save(savedUpload())
        fake.override("GET", "/api/uploads/u7", MockResponse.Builder().code(503).build())
        assertTrue(runner().run(batch.id) {} is UploadOutcome.RetryLater)
        assertEquals(savedUpload(), store.load(batch.id))
        fake.override("GET", "/api/uploads/u7", uploadStatus("other", "complete"))
        assertTrue(runner().run(batch.id) {} is UploadOutcome.Failed)
        assertTrue(opened.isEmpty())
        assertEquals(listOf("GET", "GET"), fake.requests.map { it.method })
    }

    @Test
    fun interruptedTransferResumesFromLastAcceptedChunk() = runBlocking {
        store.save(batch.copy(files = batch.files.take(1)))
        val bytes = contents.getValue(batch.files.first().uri)
        val transfer = async {
            runner(open = {
                object : ChunkSource {
                    override fun read(offset: Long, length: Int): ByteArray {
                        if (offset != 0L) throw CancellationException("Connection lost")
                        return bytes.copyOf(length)
                    }

                    override fun close() = Unit
                }
            }).run(batch.id) {}
        }
        transfer.join()
        assertTrue(transfer.isCancelled)
        assertEquals("u1", store.load(batch.id)!!.files.single().uploadId)
        assertEquals(UploadOutcome.Done(1), runner().run(batch.id) {})
        assertEquals(listOf("POST", "PUT", "GET", "POST", "PUT", "POST"), fake.requests.map { it.method })
        assertEquals(listOf(0L to 4L), fake.verifiedRanges)
        assertEquals("4", fake.requests[4].url.queryParameter("offset"))
        assertArrayEquals(bytes, fake.uploads.getValue("u1").body.readByteArray())
    }

    @Test
    fun theUploadIdIsKeptSoAnInterruptedJobContinues() = runBlocking {
        store.save(batch)
        // The connection drops on the second file's first chunk.
        fake.override("PUT", "/api/uploads/u2", MockResponse.Builder().code(503).build())
        fake.override("PUT", "/api/uploads/u2", MockResponse.Builder().code(503).build())
        val outcome = runner().run("batch-1") {}
        assertTrue(outcome is UploadOutcome.RetryLater)
        val kept = store.load("batch-1")!!
        assertTrue(kept.files[0].done)
        assertEquals("u2", kept.files[1].uploadId)
        assertEquals(19L, kept.files[1].size)
        // The next run goes on with the same upload.
        assertEquals(UploadOutcome.Done(2), runner().run("batch-1") {})
        assertEquals(2, fake.uploads.size)
    }

    @Test
    fun aReadGrantThatIsGoneAsksToShareAgainAndTheServerDropsThePart() = runBlocking {
        store.save(batch)
        var reads = 0
        val outcome = runner(open = { file ->
            object : ChunkSource {
                override fun read(offset: Long, length: Int): ByteArray {
                    if (file.uri.endsWith("2") && ++reads > 1) throw SourceUnreadableException("gone")
                    return contents.getValue(file.uri).copyOfRange(offset.toInt(), (offset + length).toInt().coerceAtMost(contents.getValue(file.uri).size))
                }

                override fun close() = Unit
            }
        }).run("batch-1") {}
        assertEquals(UploadOutcome.SourceGone("second.txt"), outcome)
        assertTrue(fake.requests.any { it.method == "DELETE" && it.url.encodedPath == "/api/uploads/u2" })
        assertNull(store.load("batch-1"))
    }

    @Test
    fun aBatchRemovedWhileRunningStopsBeforeTheNextRequest() = runBlocking {
        store.save(batch)
        val outcome = runner().run("batch-1") { progress ->
            // Signing out removes the batch while the first file is done.
            if (progress.doneFiles == 1) store.delete("batch-1")
        }
        assertEquals(UploadOutcome.Stopped, outcome)
        assertEquals(1, fake.uploads.size)
    }

    @Test
    fun aRefusedFileEndsTheBatchWithTheServersSentence() = runBlocking {
        store.save(batch)
        fake.override(
            "POST",
            "/api/uploads",
            MockResponse.Builder().code(413).addHeader("Content-Type", "application/json")
                .body("""{"error":{"code":"payload_too_large","message":"There is not enough free space on the stash for this file."}}""").build(),
        )
        assertEquals(UploadOutcome.Failed("There is not enough free space on the stash for this file."), runner().run("batch-1") {})
        assertNull(store.load("batch-1"))
    }
}
