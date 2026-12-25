package com.thekozugroup.popcornstash.feature.downloads

import com.thekozugroup.popcornstash.data.api.ApiException
import com.thekozugroup.popcornstash.data.api.Download
import com.thekozugroup.popcornstash.data.api.DownloadKind
import com.thekozugroup.popcornstash.data.api.FinishCompletedRequest
import com.thekozugroup.popcornstash.data.api.TorrentFile
import com.thekozugroup.popcornstash.data.api.TorrentFileKind
import com.thekozugroup.popcornstash.data.api.TorrentFileSelection
import com.thekozugroup.popcornstash.data.api.TorrentFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

private const val PROGRESS_VALID_MS = 9_000L
private const val REQUEST_TIMEOUT_MS = 15_000L

private fun List<TorrentFile>.selectedIndices(): Set<Int> = mapNotNullTo(mutableSetOf()) { if (it.selected) it.index else null }

enum class TorrentFilesOperation { Submit, Skip, Finish }

data class TorrentFilesState(
    val download: Download,
    val loading: Boolean = true,
    val ready: Boolean = false,
    val files: List<TorrentFile> = emptyList(),
    val selected: Set<Int> = emptySet(),
    val operation: TorrentFilesOperation? = null,
    val error: String? = null,
    val filterError: String? = null,
    val originalFilters: FilterSnapshot? = null,
    val reviewRequired: Boolean = false,
    val draft: TorrentRuleDraft = TorrentRuleDraft(),
    val types: List<TorrentFileKind> = listOf(TorrentFileKind.Video, TorrentFileKind.Subtitle),
    val filtersBeforeEdit: FilterSnapshot? = null,
    val refreshing: Boolean = false,
    val needsRefresh: Boolean = false,
    val requiresReopen: Boolean = false,
) {
    data class FilterSnapshot(val draft: TorrentRuleDraft, val types: Set<TorrentFileKind>) {
        fun matches(value: TorrentRuleDraft, kinds: List<TorrentFileKind>): Boolean =
            draft.copy(enabled = true) == value.copy(enabled = true) && types == kinds.toSet()
    }
    val filtersPending: Boolean get() = filtersBeforeEdit != null
    val filtersEdited: Boolean get() = filtersPending || originalFilters != null
    val busy: Boolean get() = operation != null
    val expectedSelected: Set<Int> by lazy { files.selectedIndices() }
    val changed: Boolean by lazy { selected != expectedSelected }
    // Save only sends indices. Applied rules alone cannot be saved on an active transfer.
    val selectionUnchanged: Boolean get() = !reviewRequired && !changed && !filtersPending && originalFilters != null
    val hasDraft: Boolean get() = changed || filtersPending || (reviewRequired && filtersEdited)
    val canEdit: Boolean get() = ready && !loading && !busy && !requiresReopen
    val canSave: Boolean get() = canEdit && !needsRefresh && !filtersPending && filterError == null && selected.isNotEmpty() && (changed || reviewRequired)
    val hasFileProgress: Boolean by lazy { files.any { it.complete != null } }
    private val canManageFiles: Boolean get() = canEdit && !reviewRequired && !needsRefresh &&
        !hasDraft && filterError == null
    val finishPlan: FinishFilesPlan? by lazy {
        if (!canManageFiles) return@lazy null
        val wanted = files.filter { it.selected }
        if (wanted.any { !it.isVerifiedComplete && !it.isVerifiedIncomplete }) return@lazy null
        val completed = wanted.filter { it.isVerifiedComplete }.map { it.index }.toSet()
        if (completed.isEmpty()) null else FinishFilesPlan(selected, completed)
    }

    private val incompleteSelection by lazy { files.filter { it.selected && it.isVerifiedIncomplete }.map { it.index }.toSet() }
    fun canSkip(index: Int): Boolean = canManageFiles && selected.size > 1 && index in incompleteSelection

    /** A refresh can change progress, but it must still be the file the user reviewed. */
    fun canSkip(file: TorrentFile): Boolean = file.selected && file.isVerifiedIncomplete && canSkip(file.index) &&
        files.singleOrNull { it.index == file.index }?.let { it.path == file.path && it.size == file.size } == true
}

data class FinishFilesPlan(val selected: Set<Int>, val completed: Set<Int>) {
    /** Additional verified files can safely join the same selection. Losing a reviewed file requires confirmation again. */
    fun stillAppliesTo(latest: FinishFilesPlan?): Boolean =
        latest != null && selected == latest.selected && latest.completed.containsAll(completed)
}

fun Download.canChooseTorrentFiles(): Boolean = kind == DownloadKind.Torrent && isActive()

/**
 * File choices are local until Save. Opening never applies new-torrent defaults to an
 * existing torrent. The caller supplies the session API's GET and PUT operations.
 */
class TorrentFilesController(
    private val load: suspend (String) -> TorrentFiles,
    private val save: suspend (String, TorrentFileSelection) -> Unit,
    private val scope: CoroutineScope,
    private val onSaved: () -> Unit = {},
    private val start: suspend (String, TorrentFileSelection) -> Unit = save,
    private val finish: (suspend (String, FinishCompletedRequest) -> Unit)? = null,
    private val skip: (suspend (String, Int) -> Unit)? = null,
) {
    private val mutableState = MutableStateFlow<TorrentFilesState?>(null)
    val state: StateFlow<TorrentFilesState?> = mutableState.asStateFlow()
    private var loadJob: Job? = null
    private var expiryJob: Job? = null
    private var generation = 0L

    // Bound the wait even if a cancelled transport is slow to return. Only the waiter
    // can publish a result or continue from a preflight to a write.
    private suspend fun <T> request(timeout: Long = REQUEST_TIMEOUT_MS, call: suspend () -> T): T {
        val response = scope.async(start = CoroutineStart.UNDISPATCHED) { runCatching { call() } }
        return try {
            withTimeout(timeout) { response.await() }.getOrThrow()
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            throw ApiException.network()
        } finally {
            response.cancel()
        }
    }

    fun open(download: Download) {
        if (!download.canChooseTorrentFiles() || mutableState.value?.busy == true) return
        generation++
        loadJob?.cancel()
        expiryJob?.cancel()
        loadJob = null
        mutableState.value = TorrentFilesState(download)
        refresh()
    }

    fun refresh() = reload(actionConflict = null)

    private fun reload(actionConflict: ApiException?) {
        val current = mutableState.value ?: return
        if (current.busy || current.refreshing || current.requiresReopen) return
        val message = actionConflict?.message
        generation++
        loadJob?.cancel()
        val requestGeneration = generation
        mutableState.value = current.copy(loading = !current.ready && (current.loading || current.needsRefresh), refreshing = true, error = message)
        loadJob = scope.launch {
            try {
                val manifest = request { load(current.download.id) }
                if (generation == requestGeneration) {
                    val latest = mutableState.value ?: return@launch
                    val monitoring = !latest.reviewRequired && latest.hasFileProgress
                    publish(latest.withManifest(manifest, allowNewSelection = monitoring || actionConflict != null, message = message))
                }
            } catch (e: ApiException) {
                if (generation == requestGeneration) reportFailure(e, priorMessage = message)
            }
        }
    }

    private fun TorrentFilesState.withManifest(
        manifest: TorrentFiles,
        allowNewSelection: Boolean,
        message: String? = null,
    ): TorrentFilesState {
        val next = copy(loading = false, refreshing = false, operation = null, needsRefresh = false, error = message)
        if (ready && !manifest.ready) {
            return next.copy(needsRefresh = true, error = "File details are unavailable. Refresh files to check your choices.")
        }
        val byIndex = manifest.files.associateBy { it.index }
        if (byIndex.size != manifest.files.size) {
            return next.copy(needsRefresh = true, error = "The file list has duplicate entries. Refresh files to try again.")
        }
        // Only an unedited progress view can adopt other choices. A draft stays
        // attached to the reviewed files, regardless of row order or progress.
        val keepReview = ready && (!allowNewSelection || hasDraft)
        if (keepReview) {
            val conflict = when {
                reviewRequired != manifest.reviewRequired -> "The download status changed."
                files.size != byIndex.size || files.any { file ->
                    val row = byIndex[file.index]
                    row == null || row.path != file.path || row.size != file.size || row.kind != file.kind
                } -> "The file list changed."
                files.any { it.selected != byIndex.getValue(it.index).selected } -> "The file selection changed."
                else -> null
            }
            if (conflict != null) {
                val recovery = if (hasDraft) "Discard your edits and reopen to review the latest files."
                    else "To see the latest files, reopen the list."
                return next.copy(needsRefresh = true, requiresReopen = true, error = "$conflict $recovery")
            }
        }
        return next.copy(
            ready = manifest.ready, files = manifest.files, reviewRequired = manifest.reviewRequired,
            draft = if (filtersEdited) draft else manifest.rules?.toDraft() ?: TorrentRuleDraft(),
            types = if (filtersEdited) types else manifest.rules?.fileTypes ?: types,
            selected = if (keepReview) selected else manifest.files.selectedIndices(),
        )
    }

    private fun publish(next: TorrentFilesState) {
        expiryJob?.cancel()
        mutableState.value = next
        if (next.ready && !next.needsRefresh && !next.reviewRequired && next.hasFileProgress) expiryJob = scope.launch {
            delay(PROGRESS_VALID_MS)
            mutableState.update { it?.copy(needsRefresh = true) }
        }
    }

    private fun reportFailure(error: ApiException, priorMessage: String? = null) {
        mutableState.update { current ->
            if (current == null) return@update null
            if (error.status in setOf(401, 403, 404)) {
                TorrentFilesState(current.download, loading = false, needsRefresh = true, error = error.message)
            } else current.copy(
                loading = false, refreshing = false, operation = null, needsRefresh = true,
                error = if (priorMessage == null) error.message else "$priorMessage ${error.message}",
            )
        }
    }

    fun toggle(index: Int) {
        mutableState.update { current ->
            if (current == null || !current.canEdit || current.files.none { it.index == index }) {
                current
            } else {
                current.copy(selected = if (index in current.selected) current.selected - index else current.selected + index,
                    error = current.error.takeIf { current.needsRefresh })
            }
        }
    }

    fun draft(value: TorrentRuleDraft) {
        mutableState.update { current -> current?.editFilters(value, current.types) }
    }

    fun type(value: TorrentFileKind) {
        mutableState.update { current -> current?.editFilters(current.draft, if (value in current.types) current.types - value else current.types + value) }
    }

    fun discardFilterChanges() {
        mutableState.update { current ->
            when {
                current == null || !current.canEdit -> current
                current.filtersBeforeEdit != null -> current.restoreFilters(current.filtersBeforeEdit)
                current.selectionUnchanged && current.originalFilters != null ->
                    current.restoreFilters(current.originalFilters).copy(originalFilters = null)
                else -> current
            }
        }
    }

    private fun TorrentFilesState.restoreFilters(before: TorrentFilesState.FilterSnapshot) = copy(
        draft = before.draft, types = before.types.toList(),
        filtersBeforeEdit = null, filterError = null,
    )

    private fun TorrentFilesState.editFilters(value: TorrentRuleDraft, nextTypes: List<TorrentFileKind>): TorrentFilesState {
        if (!canEdit) return this
        // Rechecking types in a different order still restores the same rules and manual choices.
        val before = filtersBeforeEdit ?: TorrentFilesState.FilterSnapshot(draft, types.toSet())
        if (before.matches(value, nextTypes)) return restoreFilters(before)
        return copy(
            draft = value.copy(enabled = true), types = nextTypes, filterError = null, error = error.takeIf { needsRefresh },
            filtersBeforeEdit = before,
        )
    }

    /** Null means validation failed or the sheet was unavailable. An empty match is a successful Filter. */
    fun filter(): Set<Int>? {
        val result = mutableState.updateAndGet { current ->
            if (current == null || !current.canEdit) return null
            val rules = try {
                current.draft.selectionRules(current.types)
            } catch (e: IllegalArgumentException) {
                return@updateAndGet current.copy(filterError = e.message)
            }
            val matches = if (current.types.isEmpty()) emptySet() else
                current.files.filter { rules.matches(it) }.map { it.index }.toSet()
            // Applying the original filters again should not leave a permanent discard prompt.
            val original = current.originalFilters ?: current.filtersBeforeEdit
            if (original != null && original.matches(current.draft, current.types)) {
                current.restoreFilters(original).copy(selected = matches, originalFilters = null)
            } else current.copy(selected = matches, originalFilters = original, filtersBeforeEdit = null, filterError = null)
        }
        return result?.takeIf { it.filterError == null }?.selected
    }

    fun close() {
        if (mutableState.value?.busy == true) return
        generation++
        loadJob?.cancel()
        expiryJob?.cancel()
        mutableState.value = null
    }

    fun submit() {
        val current = mutableState.value ?: return
        if (!current.canSave) return
        val selection = TorrentFileSelection(current.selected.sorted(), current.expectedSelected.sorted())
        // Older servers ignore expected_selected. Check the same review immediately
        // before writing, and still send the original expectation for atomic checks.
        mutate(current, TorrentFilesOperation.Submit, recheck = { it.canSave }) {
            if (current.reviewRequired) start(current.download.id, selection)
            else save(current.download.id, selection)
            current.selected.takeIf { current.reviewRequired }
        }
    }

    fun finishCompleted(confirmed: FinishFilesPlan) {
        val finish = finish ?: return
        val current = mutableState.value ?: return
        if (!confirmed.stillAppliesTo(current.finishPlan)) return
        mutate(current, TorrentFilesOperation.Finish, recheck = { confirmed.stillAppliesTo(it.finishPlan) }) {
            finish(current.download.id, FinishCompletedRequest(
                expectedSelected = confirmed.selected.sorted(),
                expectedComplete = confirmed.completed.sorted(),
            ))
            null
        }
    }

    fun skipFile(downloadId: String, reviewed: TorrentFile) {
        val skip = skip ?: return
        val current = mutableState.value ?: return
        if (current.download.id != downloadId || !current.canSkip(reviewed)) return
        mutate(current, TorrentFilesOperation.Skip, recheck = { it.canSkip(reviewed) }) { latest ->
            skip(downloadId, reviewed.index)
            latest.selected - reviewed.index
        }
    }

    private fun mutate(
        current: TorrentFilesState,
        operation: TorrentFilesOperation,
        recheck: (TorrentFilesState) -> Boolean,
        action: suspend (TorrentFilesState) -> Set<Int>?,
    ) {
        generation++
        loadJob?.cancel()
        expiryJob?.cancel()
        val allowNewSelection = operation != TorrentFilesOperation.Submit
        mutableState.value = current.copy(operation = operation, refreshing = false, error = null)
        scope.launch {
            try {
                val manifest = request(PROGRESS_VALID_MS) { load(current.download.id) }
                val latest = current.withManifest(manifest, allowNewSelection)
                if (!recheck(latest)) {
                    publish(latest.copy(error = latest.error ?: "The file status changed. Review the latest progress and try again."))
                    return@launch
                }
                val committedSelection = request { action(latest) }
                if (committedSelection != null) {
                    // Start and Skip have committed even if the next progress read fails.
                    val active = if (latest.reviewRequired) TorrentFilesState(latest.download) else latest
                    mutableState.value = active.copy(
                        loading = false, ready = true, refreshing = false, needsRefresh = true, error = null,
                        files = latest.files.map { it.copy(selected = it.index in committedSelection) },
                        selected = committedSelection,
                    )
                    refresh()
                } else {
                    expiryJob?.cancel()
                    mutableState.value = null
                }
                onSaved()
            } catch (e: ApiException) {
                val conflict = e.status == 409
                reportFailure(e, priorMessage = if (conflict && !allowNewSelection) "Refresh files to check your choices." else null)
                if (allowNewSelection && conflict) reload(actionConflict = e)
            }
        }
    }
}
