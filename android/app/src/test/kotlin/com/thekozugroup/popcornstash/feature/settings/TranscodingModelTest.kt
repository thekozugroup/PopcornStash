package com.thekozugroup.popcornstash.feature.settings

import com.thekozugroup.popcornstash.data.api.ApiClient
import com.thekozugroup.popcornstash.data.api.ApiException
import com.thekozugroup.popcornstash.data.api.StashEvent
import com.thekozugroup.popcornstash.data.api.baseHttpClient
import com.thekozugroup.popcornstash.data.api.parseStashEvent
import com.thekozugroup.popcornstash.data.repo.StashData
import com.thekozugroup.popcornstash.testing.MainDispatcherRule
import com.thekozugroup.popcornstash.testing.awaitUntil
import com.thekozugroup.popcornstash.testing.bodyText
import com.thekozugroup.popcornstash.testing.keep
import com.thekozugroup.popcornstash.testing.path
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.serialization.json.Json
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import com.thekozugroup.popcornstash.feature.settings.TranscodingFixtures as F

class TranscodingModelTest {
    @get:Rule val main = MainDispatcherRule()
    private val server = MockWebServer()
    private val routes = Routes()
    private lateinit var api: ApiClient
    private lateinit var model: TranscodingModel
    private val path = "/api/transcoding"

    @Before fun start() {
        server.dispatcher = routes
        server.start()
        api = ApiClient(server.url("/"), baseHttpClient("test"))
        model = main.keep { TranscodingModel(api) }
    }

    @After fun stop() = server.close()

    @Test fun wireShapeAndClearPreserveActiveWorkAndSavings() = runBlocking {
        routes.on("GET", path, F.overview)
            .on("POST", "$path/clear", F.overview.replace(",${F.complete},${F.kept}", ""))
        val view = api.transcoding()
        assertEquals(1760400140L, view.generatedAt)
        assertEquals(140_000_000_000L, view.savings.originalBytes)
        assertEquals(37.5, view.savings.percent, 0.0)
        assertEquals(4L, view.libraries.first().pending)
        assertEquals("hardware", view.libraries.first().policy.compute)
        val job = view.jobs.first()
        assertEquals("films", job.libraryId)
        assertEquals("Movies", job.libraryName)
        assertNull(job.resultBytes)
        assertEquals(7_500_000_000L, job.originalBytes)
        assertEquals(1760400120L, job.updatedAt)
        assertEquals(2_800_000_000L, view.jobs[2].resultBytes)
        val cleared = api.clearTranscodingActivity()
        assertEquals(view.jobs.take(2), cleared.jobs)
        assertEquals(view.savings, cleared.savings)
        assertEquals(listOf("GET $path", "POST $path/clear"), routes.drain())
    }

    @Test fun missingPolicyFieldsCannotBecomeWritableDefaults() = runBlocking {
        routes.on("GET", path, F.overview.replace(F.policy, """{"enabled":true}"""))
        try {
            api.transcoding()
            fail("An incomplete policy must not be edited")
        } catch (e: ApiException) {
            assertEquals(ApiException.CODE_UNEXPECTED, e.code)
        }
    }

    @Test fun onlyConversionEventsInvalidateAndPollingEndsWithThePage() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val data = StashData(api, emptyFlow(), scope)
        routes.on("GET", path, F.overview)
        val watching = launch { model.watch(data.conversionChanges) }
        try {
            model.state.awaitUntil { it.editable }
            data.apply(StashEvent.JobChanged("thumbnail", "done", null))
            assertEquals(listOf("GET $path"), routes.drain())
            routes.only("GET", path, F.overview.replace("0.42", "0.66"))
            data.apply(checkNotNull(parseStashEvent("job", """{"kind":"library_conversion","state":"encoding","item_id":null}""")))
            withTimeout(1_500) { model.state.awaitUntil { it.overview?.jobs?.first()?.progress == .66 } }
            routes.only("GET", path, F.overview.replace("0.42", "0.93"))
            model.state.awaitUntil { it.overview?.jobs?.first()?.progress == .93 }
            watching.cancelAndJoin()
            routes.drain()
            data.apply(StashEvent.JobChanged("library_conversion", "done", null))
            delay(2_100)
            assertTrue(routes.drain().isEmpty())
        } finally {
            watching.cancel()
            scope.cancel()
        }
    }

    @Test fun staleSnapshotIsReadOnlyUntilRetryAndForbiddenDropsIt() = runBlocking {
        routes.on("GET", path, F.overview).on("GET", path, code = 503)
            .on("GET", path, F.overview).on("GET", path, code = 403)
        val watching = launch { model.watch(emptyFlow()) }
        try {
            model.state.awaitUntil { it.editable }
            model.retry()
            val stale = model.state.awaitUntil { it.loadError != null }
            assertEquals(F.data, stale.overview)
            assertFalse(stale.editable)
            model.confirm(TranscodingAction.Clear)
            model.retry()
            model.state.awaitUntil { it.editable }
            model.retry()
            assertNull(model.state.awaitUntil { it.unavailable }.overview)
            assertTrue(routes.drain().all { it == "GET $path" })
        } finally { watching.cancel() }
    }

    @Test fun unavailableServerWaitsForExplicitRetry() = runBlocking {
        routes.on("GET", path, code = 404).on("GET", path, F.overview)
        val watching = launch { model.watch(emptyFlow()) }
        try {
            assertTrue(model.state.awaitUntil { it.unavailable }.loadError!!.contains("Update the server"))
            delay(2_100)
            assertEquals(listOf("GET $path"), routes.drain())
            model.retry()
            assertEquals(F.data, model.state.awaitUntil { it.editable }.overview)
        } finally { watching.cancel() }
    }

    @Test fun turningOffPreservesCodecQualityAndComputeAndClearNeverWritesPolicy() = runBlocking {
        val off = F.policy.replace("true", "false")
        val changed = F.overview.replace(F.policy, off).replace("1760400140", "1760400141")
        val cleared = changed.replace(",${F.complete},${F.kept}", "")
        routes.on("GET", path, F.overview).on("GET", path, F.overview)
            .on("GET", path, changed).on("GET", path, cleared)
            .on("PUT", "/api/libraries/films/conversion", F.detail.replace(F.policy, off))
            .on("POST", "$path/clear", cleared)
        val watching = launch { model.watch(emptyFlow()) }
        try {
            val library = model.state.awaitUntil { it.editable }.overview!!.libraries.first()
            model.confirm(TranscodingAction.Change(library, library.policy.copy(enabled = false)))
            model.state.awaitUntil { it.editable && it.overview?.generatedAt == 1760400141L }
            val save = routes.nextWrite()
            assertEquals("PUT /api/libraries/films/conversion", "${save.method} ${save.path}")
            assertEquals(Json.parseToJsonElement(off), Json.parseToJsonElement(save.bodyText))
            model.confirm(TranscodingAction.Clear)
            val result = model.state.awaitUntil { it.editable && it.overview!!.jobs.size == 2 }.overview!!
            val clear = routes.nextWrite()
            assertEquals("POST $path/clear", "${clear.method} ${clear.path}")
            assertEquals(F.data.savings, result.savings)
            assertEquals(F.data.jobs.take(2), result.jobs)
            assertFalse(result.libraries.first().policy.enabled)
        } finally { watching.cancel() }
    }

    @Test fun confirmationIsRejectedIfAnotherOwnerChangedThePolicy() = runBlocking {
        routes.on("GET", path, F.overview).on("GET", path, F.overview.replace("hardware", "cpu"))
        val watching = launch { model.watch(emptyFlow()) }
        try {
            val library = model.state.awaitUntil { it.editable }.overview!!.libraries.first()
            model.confirm(TranscodingAction.Change(library, library.policy.copy(codec = "hevc")))
            val state = model.state.awaitUntil { it.actionError != null && !it.busy }
            assertEquals("cpu", state.overview!!.libraries.first().policy.compute)
            assertTrue(routes.drain().none { it.startsWith("PUT") })
        } finally { watching.cancel() }
    }

    @Test fun failedWriteIsNotOptimisticAndReadSuccessDoesNotEraseError() = runBlocking {
        routes.on("GET", path, F.overview)
            .on("PUT", "/api/libraries/films/conversion", """{"error":{"message":"Library offline."}}""", 409)
        val watching = launch { model.watch(emptyFlow()) }
        try {
            val library = model.state.awaitUntil { it.editable }.overview!!.libraries.first()
            val change = TranscodingAction.Change(library, library.policy.copy(codec = "hevc"))
            model.confirm(change)
            model.confirm(change)
            val failed = model.state.awaitUntil { it.actionError != null && !it.busy }
            assertEquals(library.policy, failed.overview!!.libraries.first().policy)
            val request = routes.nextWrite()
            assertEquals("PUT /api/libraries/films/conversion", "${request.method} ${request.path}")
            assertEquals(Json.parseToJsonElement(F.policy.replace("av1", "hevc")), Json.parseToJsonElement(request.bodyText))
            routes.only("GET", path, F.overview.replace("0.42", "0.57"))
            model.retry()
            val refreshed = model.state.awaitUntil { it.overview?.jobs?.first()?.progress == .57 }
            assertTrue(refreshed.actionError!!.contains("Library offline."))
            assertTrue(routes.drain().none { it.startsWith("PUT") })
        } finally { watching.cancel() }
    }

    @Test fun optionRefreshPreservesDraftAndRequiresReviewOfRemoteChanges() = runBlocking {
        val detail = "/api/libraries/films/conversion"
        routes.on("GET", detail, F.detail).on("GET", detail, F.detail.replace("hardware", "auto"))
        val options = main.keep { ConversionModel(api, "films") }
        options.refresh()
        val edit = options.state.value.draft!!.copy(quality = "small")
        options.change(edit)
        options.refresh()
        assertEquals(edit, options.state.value.draft)
        assertTrue(options.state.value.conflict)
        options.save()
        assertEquals(listOf("GET $detail", "GET $detail"), routes.drain())
        options.useLatest()
        assertEquals("auto", options.state.value.draft!!.compute)
        assertFalse(options.state.value.conflict)
    }
}
