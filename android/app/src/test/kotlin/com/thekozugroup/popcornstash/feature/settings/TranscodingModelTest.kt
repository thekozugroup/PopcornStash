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
    private val library = "/api/libraries/films"
    private val films = SettingsFixtures.MOVIES.replace(SettingsFixtures.MOVIES_ID, "films")
    private val conversion = "$library/conversion"
    private val header = "X-Stash-Policy-Token"
    private val original = "a".repeat(64)
    private val updated = "b".repeat(64)
    private fun overview(token: String) = F.overview.replace("\"policy\":", """"policy_token":"$token","policy":""")
    private fun detail(token: String) = F.detail.replaceFirst("{", """{"library_name":"Movies","policy_token":"$token","retryable":1,""")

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
            assertNull(model.state.awaitUntil { it.editable && it.overview?.generatedAt == 1760400141L }.actionError)
            val save = routes.nextWrite()
            assertEquals("PUT /api/libraries/films/conversion", "${save.method} ${save.path}")
            assertNull(save.headers[header])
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

    @Test fun dashboardChecksBothWriteResponseAndRefreshedIdentity() = runBlocking {
        val saved = F.detail.replace("high", "small")
        val current = F.overview.replace("high", "small")
        for ((response, overview) in listOf(
            saved.replace("hardware", "cpu") to current,
            saved.replaceFirst("{", """{"library_name":"Renamed",""") to current,
            saved to current.replace("Movies", "Renamed"),
            saved to current.replace("hardware", "cpu"),
        )) {
            routes.only("GET", path, F.overview).on("GET", path, F.overview).on("GET", path, overview)
                .only("PUT", conversion, response)
            val dashboard = main.keep { TranscodingModel(api) }
            val watching = launch { dashboard.watch(emptyFlow()) }
            try {
                val row = dashboard.state.awaitUntil { it.editable }.overview!!.libraries.first()
                dashboard.confirm(TranscodingAction.Change(row, row.policy.copy(quality = "small")))
                val result = dashboard.state.awaitUntil { !it.busy }
                assertEquals(LIBRARY_CHANGED, result.actionError)
                assertEquals(listOf("PUT $conversion"), routes.drain().filterNot { it.startsWith("GET ") })
            } finally { watching.cancelAndJoin() }
        }
    }

    @Test fun dashboardRejectsTokenOnlyChanges() = runBlocking {
        routes.on("GET", path, overview(original)).on("GET", path, overview(updated))
        val watching = launch { model.watch(emptyFlow()) }
        try {
            val library = model.state.awaitUntil { it.editable }.overview!!.libraries.first()
            model.confirm(TranscodingAction.Change(library, library.policy.copy(enabled = false)))
            val result = model.state.awaitUntil { !it.busy && it.actionError != null }
            assertEquals(updated, result.overview!!.libraries.first().policyToken)
            assertTrue(routes.drain().all { it == "GET $path" })
        } finally { watching.cancel() }
    }

    @Test fun dashboardCannotDowngradeToAnUnguardedWrite() = runBlocking {
        routes.on("GET", path, overview(original)).on("GET", path, F.overview)
        val watching = launch { model.watch(emptyFlow()) }
        try {
            val library = model.state.awaitUntil { it.editable }.overview!!.libraries.first()
            model.confirm(TranscodingAction.Change(library, library.policy.copy(enabled = false)))
            val result = model.state.awaitUntil { !it.busy && it.loadError != null }
            assertFalse(result.editable)
            assertEquals(original, result.overview!!.libraries.first().policyToken)
            assertTrue(routes.drain().all { it == "GET $path" })
        } finally { watching.cancel() }
    }

    @Test fun dashboardConflictReloadsWithoutReplayingTheWrite() = runBlocking {
        routes.on("GET", path, overview(original)).on("GET", path, overview(original))
            .on("PUT", conversion, "Settings changed.", 409).on("GET", path, overview(updated))
        val watching = launch { model.watch(emptyFlow()) }
        try {
            val library = model.state.awaitUntil { it.editable }.overview!!.libraries.first()
            model.confirm(TranscodingAction.Change(library, library.policy.copy(enabled = false)))
            val result = model.state.awaitUntil { it.editable && it.overview!!.libraries.first().policyToken == updated }
            assertTrue(result.actionError!!.contains("Review its settings"))
            assertEquals(original, routes.nextWrite().headers[header])
            assertTrue(routes.drain().all { it == "GET $path" })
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

    @Test fun writeFailuresStayWithTheirActionAcrossPolls() = runBlocking {
        routes.on("GET", conversion, detail(original))
            .on("POST", "$conversion/retry", code = 503)
            .on("POST", "$conversion/clear", code = 503)
            .on("PUT", conversion, code = 503)
        val options = main.keep { ConversionModel(api, "films") }
        options.refresh()
        suspend fun checkFailure(operation: ConversionOperation) {
            options.state.awaitUntil { !it.busy }
            options.refresh()
            assertNotNull(options.state.value.error)
            assertEquals(operation, options.state.value.operation)
        }
        options.save(retry = true)
        checkFailure(ConversionOperation.Retry)
        options.clearActivity()
        checkFailure(ConversionOperation.Clear)
        val draft = options.state.value.draft!!.copy(quality = "small")
        options.change(draft)
        options.save()
        checkFailure(ConversionOperation.Save)
        assertEquals(draft, options.state.value.draft)
        assertTrue(options.state.value.canSave)
    }

    @Test fun optionsSaveAndRetryUseTheirOwnReviewedTokens() = runBlocking {
        val saved = detail(updated).replace("high", "small")
        routes.on("GET", conversion, detail(original)).on("GET", conversion, detail(original))
            .on("PUT", conversion, saved).on("GET", conversion, saved).on("POST", "$conversion/retry", saved)
        val options = main.keep { ConversionModel(api, "films") }
        options.refresh()
        options.change(options.state.value.draft!!.copy(quality = "small"))
        options.save()
        val after = options.state.awaitUntil { !it.busy }
        assertTrue(after.canRetry)
        assertEquals("Movies", after.view!!.libraryName)
        val save = routes.nextWrite()
        assertEquals(original, save.headers[header])
        assertEquals(Json.parseToJsonElement(F.policy.replace("high", "small")), Json.parseToJsonElement(save.bodyText))
        options.save(retry = true)
        options.state.awaitUntil { !it.busy }
        val retry = routes.nextWrite()
        assertEquals(updated, retry.headers[header])
        assertEquals("{}", retry.bodyText)
    }

    @Test fun retryConflictRequiresExplicitReloadEvenAfterPolling() = runBlocking {
        routes.on("GET", conversion, detail(original)).on("GET", conversion, detail(original))
            .on("POST", "$conversion/retry", "Settings changed.", 409).on("GET", conversion, detail(updated))
        val options = main.keep { ConversionModel(api, "films") }
        options.refresh()
        options.save(retry = true)
        val failed = options.state.awaitUntil { !it.busy }
        assertEquals(updated, failed.view!!.policyToken)
        assertTrue(failed.conflict)
        options.refresh()
        assertFalse(options.state.value.canRetry)
        options.save(retry = true)
        assertEquals(original, routes.nextWrite().headers[header])
        assertTrue(routes.drain().all { it == "GET $conversion" })
        options.useLatest()
        assertTrue(options.state.value.canRetry)
    }

    @Test fun optionsRejectChangedBaseWithoutBorrowingTheNewToken() = runBlocking {
        for (fresh in listOf(detail(updated), detail(original).replace("Movies", "Renamed"), F.detail)) {
            routes.only("GET", conversion, detail(original)).on("GET", conversion, fresh)
            val options = main.keep { ConversionModel(api, "films") }
            options.refresh()
            val draft = options.state.value.draft!!.copy(enabled = false)
            options.change(draft)
            options.save()
            val result = options.state.awaitUntil { !it.busy }
            assertFalse(result.canEdit)
            assertEquals(draft, result.draft)
            assertEquals(listOf("GET $conversion", "GET $conversion"), routes.drain())
        }
    }

    @Test fun aRetryTapCannotAdoptATokenFromAnInterveningPoll() = runBlocking {
        routes.on("GET", conversion, detail(original)).on("GET", conversion, detail(updated))
        val options = main.keep { ConversionModel(api, "films") }
        options.refresh()
        val reviewed = options.state.value
        options.refresh()
        options.save(retry = true, reviewed = reviewed)
        assertTrue(options.state.value.conflict)
        assertEquals(listOf("GET $conversion", "GET $conversion"), routes.drain())
    }

    @Test fun legacyRetryStillPreflightsAndRequiresReviewAfterServerUpgrade() = runBlocking {
        routes.on("GET", library, films).on("GET", conversion, F.detail).on("GET", conversion, F.detail)
            .on("POST", "$conversion/retry", F.detail).on("GET", conversion, detail(updated))
        val options = main.keep { ConversionModel(api, "films") }
        options.refresh()
        options.save(retry = true)
        assertEquals("Movies", options.state.awaitUntil { !it.busy }.view!!.libraryName)
        assertNull(routes.nextWrite().headers[header])
        assertEquals(listOf("GET $library"), routes.drain())
        options.save(retry = true)
        assertTrue(options.state.awaitUntil { !it.busy }.conflict)
        assertEquals(listOf("GET $conversion"), routes.drain())
    }

    @Test fun conflictingLegacyWriteKeepsDraftUntilExplicitReload() = runBlocking {
        for (retry in listOf(false, true)) {
            for (rename in listOf(false, true)) {
                val expected = if (retry) F.detail else F.detail.replace("high", "small")
                val returned = if (rename) expected else expected.replace("hardware", "cpu")
                val method = if (retry) "POST" else "PUT"
                val endpoint = if (retry) "$conversion/retry" else conversion
                routes.only("GET", conversion, F.detail)
                    .only("GET", library, films).on("GET", library, films)
                    .on("GET", library, if (rename) films.replace("Movies", "Renamed") else films)
                    .only(method, endpoint, returned)
                val options = main.keep { ConversionModel(api, "films") }
                options.refresh()
                if (!retry) options.change(options.state.value.draft!!.copy(quality = "small"))
                val draft = options.state.value.draft
                options.save(retry)
                val result = options.state.awaitUntil { !it.busy }
                assertTrue(result.conflict)
                assertNull(result.notice)
                assertEquals(draft, result.draft)
                options.refresh()
                assertFalse(options.state.value.canEdit)
                assertEquals(draft, options.state.value.draft)
                assertEquals(listOf("$method $endpoint"), routes.drain().filterNot { it.startsWith("GET ") })
            }
        }
    }

    @Test fun guardedResponsesMustMatchTheReviewedLibraryAndRevisionChange() = runBlocking {
        for ((retry, response) in listOf(
            true to detail(updated),
            true to detail(original).replace("high", "small"),
            false to detail(updated).replace("high", "small").replace("Movies", "Renamed"),
            false to detail(original).replace("high", "small"),
        )) {
            routes.only("GET", conversion, detail(original))
                .only("POST", "$conversion/retry", response).only("PUT", conversion, response)
            val options = main.keep { ConversionModel(api, "films") }
            options.refresh()
            if (!retry) options.change(options.state.value.draft!!.copy(quality = "small"))
            val draft = options.state.value.draft
            options.save(retry)
            val result = options.state.awaitUntil { !it.busy }
            assertTrue(result.conflict)
            assertNull(result.notice)
            assertEquals(draft, result.draft)
            assertEquals(original, routes.nextWrite().headers[header])
        }
    }

    @Test fun successSurvivesProgressButExpiresWhenSettingsChange() = runBlocking {
        for (retry in listOf(false, true)) {
            val saved = if (retry) detail(original) else detail(updated).replace("high", "small")
            routes.only("GET", conversion, detail(original))
                .only("POST", "$conversion/retry", saved).only("PUT", conversion, saved)
            val options = main.keep { ConversionModel(api, "films") }
            options.refresh()
            if (!retry) options.change(options.state.value.draft!!.copy(quality = "small"))
            options.save(retry)
            val notice = options.state.awaitUntil { !it.busy }.notice
            assertNotNull(notice)
            routes.only("GET", conversion, saved.replace("\"pending\":4", "\"pending\":3"))
                .on("GET", conversion, saved.replace(if (retry) original else updated, "c".repeat(64)))
            options.refresh()
            assertEquals(3, options.state.value.view!!.pending)
            assertEquals(notice, options.state.value.notice)
            options.refresh()
            assertNull(options.state.value.notice)
            assertTrue(options.state.value.canEdit)
        }
    }

    @Test fun staleDraftStillNeedsDiscard() = runBlocking {
        routes.on("GET", conversion, detail(original)).on("GET", conversion, code = 503)
        val options = main.keep { ConversionModel(api, "films") }
        options.refresh()
        assertFalse(options.state.value.dirty)
        options.change(options.state.value.draft!!.copy(quality = "small"))
        options.refresh()
        assertNotNull(options.state.value.loadError)
        assertFalse(options.state.value.canSave)
        assertTrue(options.state.value.dirty)
    }

    @Test fun legacyRenameBlocksEnablingSavingAndRetrying() = runBlocking {
        for (action in listOf("enable", "save", "retry")) {
            val detail = if (action == "enable") F.detail.replace("true", "false") else F.detail
            routes.only("GET", conversion, detail)
                .only("GET", library, films).on("GET", library, films.replace("Movies", "Renamed"))
            val options = main.keep { ConversionModel(api, "films") }
            options.refresh()
            assertEquals("Movies", options.state.value.view!!.libraryName)
            val policy = options.state.value.draft!!
            when (action) {
                "enable" -> options.change(policy.copy(enabled = true))
                "save" -> options.change(policy.copy(quality = "small"))
            }
            val draft = options.state.value.draft
            options.save(retry = action == "retry")
            val result = options.state.awaitUntil { !it.busy }
            assertTrue(result.conflict)
            assertEquals("Renamed", result.view!!.libraryName)
            assertEquals(draft, result.draft)
            assertFalse(result.canEdit)
            assertEquals(listOf("GET $conversion", "GET $library", "GET $conversion", "GET $library"), routes.drain())
        }
    }

    @Test fun legacyRecheckRequiresMatchingIdAndSuccessfulLookup() = runBlocking {
        routes.on("GET", conversion, F.detail)
        for ((body, code) in listOf(SettingsFixtures.MOVIES to 200, "" to 503)) {
            routes.only("GET", library, films).on("GET", library, body, code)
            val options = main.keep { ConversionModel(api, "films") }
            options.refresh()
            options.change(options.state.value.draft!!.copy(quality = "small"))
            options.save()
            val result = options.state.awaitUntil { !it.busy }
            assertNotNull(result.loadError ?: result.error)
            assertTrue(result.dirty)
            assertTrue(routes.drain().all { it.startsWith("GET ") })
        }
    }

    @Test fun verifiedLegacySaveRetainsTheReviewedName() = runBlocking {
        routes.on("GET", library, films).on("GET", conversion, F.detail)
            .on("PUT", conversion, F.detail.replace("high", "small"))
        val options = main.keep { ConversionModel(api, "films") }
        options.refresh()
        options.change(options.state.value.draft!!.copy(quality = "small"))
        options.save()
        val saved = options.state.awaitUntil { !it.busy }
        assertEquals("Movies", saved.view!!.libraryName)
        assertFalse(saved.dirty)
        assertEquals("Changes saved.", saved.notice)
        assertNull(routes.nextWrite().headers[header])
        routes.only("GET", conversion, F.detail.replace("high", "small"))
            .only("GET", library, films.replace("Movies", "Renamed"))
        options.refresh()
        assertNull(options.state.value.notice)
        assertEquals("Renamed", options.state.value.view!!.libraryName)
    }

    @Test fun invalidTokensCannotFallBackToLegacyWrites() = runBlocking {
        for (invalid in listOf("null", "\"\"", "\"${original.uppercase()}\"", "\"${original} \"")) {
            routes.only("GET", conversion, detail(original).replace("\"$original\"", invalid))
            val options = main.keep { ConversionModel(api, "films") }
            options.refresh()
            assertNotNull(options.state.value.loadError)
            assertFalse(options.state.value.canEdit)
        }
    }

    @Test fun optionRefreshPreservesDraftAndRequiresReviewOfRemoteChanges() = runBlocking {
        routes.on("GET", library, films).on("GET", conversion, F.detail).on("GET", conversion, F.detail.replace("hardware", "auto"))
        val options = main.keep { ConversionModel(api, "films") }
        options.refresh()
        val edit = options.state.value.draft!!.copy(quality = "small")
        options.change(edit)
        options.refresh()
        assertEquals(edit, options.state.value.draft)
        assertTrue(options.state.value.conflict)
        options.save()
        assertEquals(listOf("GET $conversion", "GET $library", "GET $conversion", "GET $library"), routes.drain())
        options.useLatest()
        assertEquals("auto", options.state.value.draft!!.compute)
        assertFalse(options.state.value.conflict)
    }
}
