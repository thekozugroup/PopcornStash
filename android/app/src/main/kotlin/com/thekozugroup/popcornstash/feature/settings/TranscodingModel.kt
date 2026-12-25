package com.thekozugroup.popcornstash.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.thekozugroup.popcornstash.data.api.ApiClient
import com.thekozugroup.popcornstash.data.api.ApiException
import com.thekozugroup.popcornstash.data.api.ConversionPolicy
import com.thekozugroup.popcornstash.data.api.LibraryConversion
import com.thekozugroup.popcornstash.data.api.TranscodingLibrary
import com.thekozugroup.popcornstash.data.api.TranscodingOverview
import com.thekozugroup.popcornstash.data.api.fallbackMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal const val LIBRARY_CHANGED = "The library changed. Review its settings and try again."

// Progress, savings and pending counts can change without invalidating a review.
internal data class ConversionBase(val name: String?, val policy: ConversionPolicy, val token: String?)
internal val TranscodingLibrary.base get() = ConversionBase(name, policy, policyToken)
internal val LibraryConversion.base get() = ConversionBase(libraryName, policy, policyToken)

internal fun LibraryConversion.checkedAfter(before: ConversionBase?): LibraryConversion {
    if (before?.token != null && policyToken == null) throw ApiException.unexpected(200)
    if (libraryName != null && libraryName.isBlank()) throw ApiException.unexpected(200)
    return this
}

// A retry leaves the reviewed revision intact. A changed policy gets a new token.
internal fun LibraryConversion.confirms(before: ConversionBase, requested: ConversionPolicy): Boolean =
    libraryName == before.name && policy == requested && when {
        requested == before.policy -> policyToken == before.token
        before.token == null -> true
        else -> policyToken != null && policyToken != before.token
    }

// Legacy responses omit the name. Resolve it independently even after a write:
// the library could have been renamed since the last review.
internal suspend fun ApiClient.reviewConversion(
    id: String, before: ConversionBase?, response: LibraryConversion? = null,
): LibraryConversion {
    val detail = (response ?: libraryConversion(id)).checkedAfter(before)
    if (detail.libraryName != null) return detail
    val current = library(id)
    if (current.id != id || current.name.isBlank()) throw ApiException.unexpected(200)
    return detail.copy(libraryName = current.name)
}

internal fun TranscodingOverview.matches(reviewed: TranscodingLibrary) =
    libraries.singleOrNull { it.id == reviewed.id }?.base == reviewed.base

internal data class TranscodingUi(
    val overview: TranscodingOverview? = null,
    val loadError: String? = null,
    val actionError: String? = null,
    val busy: Boolean = false,
    val unavailable: Boolean = false,
) {
    val editable get() = overview != null && !busy && loadError == null
}

internal sealed interface TranscodingAction {
    data class Change(val library: TranscodingLibrary, val next: ConversionPolicy) : TranscodingAction
    data object Clear : TranscodingAction
}

internal class TranscodingModel(private val api: ApiClient) : ViewModel() {
    private val mutable = MutableStateFlow(TranscodingUi())
    val state = mutable.asStateFlow()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val requests = Mutex()

    // Owned by the visible page. Event bursts queue at most one follow-up read, even
    // during a slow request. The fallback timer starts after each read completes.
    suspend fun watch(changes: Flow<Unit>) = coroutineScope {
        launch { changes.collect { if (!state.value.unavailable) retry() } }
        while (isActive) {
            requests.withLock {
                if (!state.value.busy) refresh()
            }
            if (state.value.unavailable) wake.receive()
            else withTimeoutOrNull(2_000) { wake.receive() }
        }
    }

    fun retry() {
        if (state.value.overview == null) mutable.update { it.copy(loadError = null) }
        wake.trySend(Unit)
    }
    fun dismissError() { mutable.update { it.copy(actionError = null) } }

    private fun deny(error: ApiException) {
        mutable.value = TranscodingUi(loadError = error.message, unavailable = true)
    }

    private fun checkedOverview(fresh: TranscodingOverview): TranscodingOverview {
        // A legacy server omits all tokens. Do not downgrade a guarded page
        // or treat one incomplete row as permission for an unconditional PUT.
        if (fresh.libraries.any { it.policyToken == null } &&
            (fresh.libraries.any { it.policyToken != null } || state.value.overview?.libraries?.any { it.policyToken != null } == true)
        ) throw ApiException.unexpected(200)
        return fresh
    }

    private suspend fun refresh() {
        try {
            val fresh = checkedOverview(withContext(Dispatchers.IO) { api.transcoding() })
            mutable.update { it.copy(overview = fresh, loadError = null, unavailable = false) }
        } catch (error: ApiException) {
            when (error.status) {
                401, 403 -> deny(error)
                404, 405 -> mutable.update {
                    it.copy(loadError = "Transcoding is unavailable on this server. Update the server and try again.", unavailable = true)
                }
                else -> mutable.update {
                    it.copy(loadError = error.message, unavailable = error.code == ApiException.CODE_UNEXPECTED)
                }
            }
        }
    }

    // Writes survive rotation, but belong to this page's session. A read already
    // in flight must finish first and can never replace a newer write response.
    fun confirm(action: TranscodingAction) {
        if (!state.value.editable) return
        mutable.update { it.copy(busy = true, actionError = null) }
        viewModelScope.launch {
            requests.withLock {
                var refreshed = false
                try {
                    if (state.value.loadError != null) return@withLock
                    when (action) {
                        TranscodingAction.Clear -> {
                            val fresh = checkedOverview(withContext(Dispatchers.IO) { api.clearTranscodingActivity() })
                            mutable.update { it.copy(overview = fresh) }
                        }
                        is TranscodingAction.Change -> refreshed = change(action)
                    }
                } catch (error: ApiException) {
                    if (error.status == 401 || error.status == 403) {
                        deny(error)
                    } else if (error.code == ApiException.CODE_UNEXPECTED) {
                        mutable.update { it.copy(loadError = error.message) }
                    } else if (error.status == 409 && action is TranscodingAction.Change) {
                        val message = if (error.message == fallbackMessage(409)) LIBRARY_CHANGED else error.message
                        mutable.update { it.copy(actionError = "Could not save changes. $message") }
                        refresh()
                        refreshed = true
                    } else {
                        val task = if (action == TranscodingAction.Clear) "clear activity" else "save changes"
                        mutable.update { it.copy(actionError = "Could not $task. ${error.message}") }
                    }
                } finally {
                    mutable.update { it.copy(busy = false) }
                    if (!refreshed && !state.value.unavailable) retry()
                }
            }
        }
    }

    private suspend fun change(action: TranscodingAction.Change): Boolean {
        // PUT replaces the entire policy. Do not apply an old confirmation to a
        // renamed library or silently overwrite someone else's quality or compute.
        val before = action.library
        if (state.value.overview?.matches(before) != true) {
            mutable.update { it.copy(actionError = LIBRARY_CHANGED) }
            return false
        }
        val fresh = checkedOverview(withContext(Dispatchers.IO) { api.transcoding() })
        if (!fresh.matches(before)) {
            mutable.update { it.copy(overview = fresh, actionError = LIBRARY_CHANGED) }
            return true
        }
        val saved = withContext(Dispatchers.IO) {
            api.saveLibraryConversion(before.id, action.next, before.policyToken)
        }.checkedAfter(before.base)
        // Use the normal post-write overview to verify the ID and any name
        // omitted by legacy servers. Never publish an unverified switch state.
        refresh()
        mutable.update {
            val current = it.overview ?: return@update it
            val row = current.libraries.singleOrNull { library -> library.id == before.id }
            val result = saved.copy(libraryName = saved.libraryName ?: row?.name)
            when {
                it.loadError != null -> it.copy(actionError = "Could not verify changes. Review the library settings.")
                !result.confirms(before.base, action.next) || row?.base != result.base -> it.copy(actionError = LIBRARY_CHANGED)
                else -> it
            }
        }
        return true
    }
}
