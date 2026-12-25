package com.thekozugroup.popcornstash.feature.downloads

import com.thekozugroup.popcornstash.data.api.TorrentFileKind
import com.thekozugroup.popcornstash.data.api.ApiClient
import com.thekozugroup.popcornstash.data.api.ApiException
import com.thekozugroup.popcornstash.data.api.Download
import com.thekozugroup.popcornstash.data.api.DownloadKind
import com.thekozugroup.popcornstash.data.api.DownloadState
import com.thekozugroup.popcornstash.data.api.EventStream
import com.thekozugroup.popcornstash.data.api.Inbox
import com.thekozugroup.popcornstash.data.api.InboxAction
import com.thekozugroup.popcornstash.data.api.ItemDetail
import com.thekozugroup.popcornstash.data.api.Library
import com.thekozugroup.popcornstash.data.api.Role
import com.thekozugroup.popcornstash.data.api.StashEvent
import com.thekozugroup.popcornstash.data.api.User
import com.thekozugroup.popcornstash.data.api.VpnStatus
import com.thekozugroup.popcornstash.data.repo.Loadable
import com.thekozugroup.popcornstash.data.repo.StashData
import com.thekozugroup.popcornstash.share.UploadBatchProgress
import com.thekozugroup.popcornstash.share.UploadProgress
import com.thekozugroup.popcornstash.share.UploadStop
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch

/** What an import row is busy with. */
enum class RowBusy { Accept, Ignore }

internal fun Download.awaitingFileReview() = canChooseTorrentFiles() && error == "Ready to choose files."

/** One file in Ready to import (or under "Left where they are"), as the row shows it. */
data class ImportRow(
    val item: ItemDetail,
    val fileName: String,
    /** Why it waits, in the web's words; null when it only needs accepting. */
    val reason: String?,
    val choices: List<ImportTarget>,
    /** What the picker shows; Accept sends exactly this. Null: "Choose a library". */
    val target: ImportTarget?,
    /** A series needs a show and an episode first: Accept opens Edit ("Add details"). */
    val wantsDetails: Boolean,
    val busy: RowBusy?,
    val ignored: Boolean,
    val moveError: String? = null,
) {
    val ready: Boolean get() = target != null && !wantsDetails
}

/** A finished download and where it went. */
data class FinishedRow(val download: Download, val outcome: FinishedOutcome)

data class AddLinkState(
    val text: String = "",
    /** The field was filled from the clipboard when the sheet opened. */
    val fromClipboard: Boolean = false,
    val fileTypes: List<TorrentFileKind> = TorrentFileKind.Default,
    val rules: TorrentRuleDraft = TorrentRuleDraft(),
    val error: String? = null,
    val busy: Boolean = false,
    val libraryId: String? = null,
    val originalText: String = if (fromClipboard) text else "",
) {
    val dirty: Boolean get() = text != originalText || libraryId != null ||
        fileTypes.toSet() != TorrentFileKind.Default.toSet() || rules != TorrentRuleDraft()
}

data class EditState(
    val itemId: String,
    val form: MoveForm,
    val errors: Map<MoveField, String> = emptyMap(),
    /** A failure that names no field. */
    val error: String? = null,
    val busy: Boolean = false,
    val original: MoveForm = form,
    val confirmingDiscard: Boolean = false,
) {
    val dirty: Boolean get() = form != original
}

private data class MoveFailure(val action: InboxAction, val message: String)

data class AcceptAllState(val total: Int, val done: Int = 0, val running: Boolean = false, val unchosen: Int = 0)

/** Keep even the unready rows: changing one can change what "all" means. */
private data class AcceptAllReview(
    val rows: List<ImportRow>,
    val requests: List<Pair<String, InboxAction>>,
    val dialog: AcceptAllState,
)

private data class ImportInputs(
    val items: List<ItemDetail>?,
    val libraries: List<Library>?,
    val isOwner: Boolean,
    val chosen: Map<String, String?>,
)

private const val IMPORTS_CHANGED = "The import list changed. Review the files and destinations again."

/** The Downloads tab, as the screen draws it. */
data class DownloadsUiState(
    val isOwner: Boolean = false,
    /** Nothing loaded yet: placeholder rows. */
    val loading: Boolean = true,
    /** Downloads could not be loaded and there is nothing to show. */
    val loadError: String? = null,
    val refreshing: Boolean = false,
    /** The VPN line; null while the server does not answer and its VPN status is unknown. */
    val vpn: VpnLine? = vpnLine(null, unavailable = false, isOwner = false),
    /** Torrents run without a VPN on this server (the add sheet's sentence changes). */
    val noVpnMode: Boolean = false,
    val connectionLost: Boolean = false,
    val uploads: List<UploadBatchProgress> = emptyList(),
    val stoppingUploads: Set<String> = emptySet(),
    val inProgress: List<Download> = emptyList(),
    val busyDownloads: Set<String> = emptySet(),
    val imports: List<ImportRow> = emptyList(),
    val ignored: List<ImportRow> = emptyList(),
    /** The Inbox could not be loaded (the rest of the page still shows). */
    val importsError: String? = null,
    val finished: List<FinishedRow> = emptyList(),
    val moreFinished: Boolean = false,
    val removing: Download? = null,
    val removeBusy: Boolean = false,
    val add: AddLinkState? = null,
    val edit: EditState? = null,
    val acceptAll: AcceptAllState? = null,
    val destinationLibraries: List<Library> = emptyList(),
) {
    /** Files whose row is ready to accept as it is: what "Accept all" moves. */
    val readyToAccept: List<ImportRow> get() = imports.filter { it.ready }

    /** Nothing at all: no download, no upload, nothing to import. */
    val isEmpty: Boolean
        get() = !loading && loadError == null && inProgress.isEmpty() && uploads.isEmpty() && imports.isEmpty() &&
            ignored.isEmpty() && finished.isEmpty()

    /** The row being edited, while the sheet is open. */
    val editing: ImportRow? get() = edit?.let { e -> (imports + ignored).firstOrNull { it.item.id == e.itemId } }
}

/** What the person changed on this page, kept beside what the server says. */
private data class Local(
    /** Picker choices the person made, by item id (null: they cleared it). */
    val chosen: Map<String, String?> = emptyMap(),
    /** Files accepted or ignored here, hidden until the Inbox reloads without them. */
    val decided: Set<String> = emptySet(),
    val rowBusy: Map<String, RowBusy> = emptyMap(),
    val moveFailures: Map<String, MoveFailure> = emptyMap(),
    val stoppingUploads: Set<String> = emptySet(),
    val busyDownloads: Set<String> = emptySet(),
    val removing: Download? = null,
    val removeBusy: Boolean = false,
    val add: AddLinkState? = null,
    val edit: EditState? = null,
    val acceptAll: AcceptAllReview? = null,
    val finishedShown: Int = FINISHED_PAGE,
    /** The VPN status was asked for at least once. */
    val vpnAsked: Boolean = false,
)

private const val FINISHED_PAGE = 20

/**
 * The Downloads tab (android/DESIGN.md, Downloads; docs/architecture.md section 10): what is
 * downloading, live from `download`, `vpn` and `inbox` events through [data]; the files ready
 * to import with the library each goes to; and finished downloads with where they went.
 *
 * Every accept names the place and library the row shows (section 8, Inbox accept), so a
 * file never moves somewhere the person did not see on screen.
 */
class DownloadsController(
    private val api: ApiClient,
    private val data: StashData,
    private val user: StateFlow<User>,
    connection: StateFlow<EventStream.Status>,
    private val uploads: StateFlow<List<UploadBatchProgress>>,
    private val onStopUpload: (String) -> Unit,
    private val scope: CoroutineScope,
) {
    private val local = MutableStateFlow(Local())
    private val _messages = Channel<String>(Channel.BUFFERED)

    /** One sentence for a snackbar after an action ("Moved to Kids."). */
    val messages: Flow<String> = _messages.receiveAsFlow()

    private val sources = combine(data.downloads, data.inbox, data.vpn, data.libraries, user) { downloads, inbox, vpn, libraries, person ->
        Sources(downloads, inbox, vpn, libraries, person)
    }

    val state: StateFlow<DownloadsUiState> =
        combine(sources, connection, uploads, local) { s, status, running, l ->
            val ui = build(s, status, running, l)
            val review = l.acceptAll
            if (review != null && !review.dialog.running && review.rows != ui.imports) {
                if (local.compareAndSet(l, l.copy(acceptAll = null))) _messages.trySend(IMPORTS_CHANGED)
                ui.copy(acceptAll = null)
            } else ui
        }
            .stateIn(scope, SharingStarted.Eagerly, DownloadsUiState())

    val torrentFiles = TorrentFilesController(
        load = api::torrentFiles, save = api::selectTorrentFiles, scope = scope,
        onSaved = { refresh() },
        start = { id, indices -> data.apply(StashEvent.DownloadChanged(api.startTorrent(id, indices))) },
        skip = api::skipTorrentFile,
        finish = { id, request -> data.apply(StashEvent.DownloadChanged(api.finishCompletedTorrentFiles(id, request))) },
    )

    private var lastStatus: EventStream.Status = connection.value

    init {
        if (uploads is UploadProgress) scope.launch(start = CoroutineStart.UNDISPATCHED) {
            uploads.stops.collect { (id, result) ->
                if (id !in local.value.stoppingUploads) return@collect
                local.update { it.copy(stoppingUploads = it.stoppingUploads - id) }
                _messages.trySend(when (result) {
                    UploadStop.Stopped -> "Upload stopped."
                    UploadStop.Inactive -> "Upload is no longer active."
                    UploadStop.CleanupUnconfirmed -> "Upload stopped. The server may still have partial files."
                    UploadStop.Failed -> "Couldn’t confirm the upload stopped. Check Downloads."
                })
            }
        }
        scope.launch {
            connection.collect { status ->
                // Back after a lost connection: events may have been missed, so read everything again.
                if (status == EventStream.Status.Connected && lastStatus == EventStream.Status.Waiting) refresh()
                lastStatus = status
            }
        }
    }

    /** Loads what the tab shows, in the background (when the tab first shows, after a lost connection). */
    fun refresh() {
        scope.launch { refreshNow() }
    }

    /** Loads everything again and returns when it is done (pull to refresh, "Try again"). */
    suspend fun refreshNow() {
        listOf(data.refreshDownloads(), data.refreshInbox(), data.refreshLibraries(), data.refreshVpn()).joinAll()
        local.update { it.copy(vpnAsked = true) }
    }

    // ---------------------------------------------------------------- downloads ----

    fun pauseOrResume(download: Download) {
        if (download.id in local.value.busyDownloads || download.isPublishingUpload()) return
        // An upload can enter publication between drawing the row and tapping it.
        if (download.kind == DownloadKind.Upload &&
            data.downloads.value.valueOrNull?.any { it.id == download.id && it.isPublishingUpload() } == true
        ) return
        if (download.awaitingFileReview()) { torrentFiles.open(download); return }
        local.update { it.copy(busyDownloads = it.busyDownloads + download.id) }
        scope.launch {
            try {
                val next = if (download.canResume()) api.resumeDownload(download.id) else api.pauseDownload(download.id)
                data.apply(StashEvent.DownloadChanged(next))
            } catch (e: ApiException) {
                _messages.trySend(e.message)
            } finally {
                local.update { it.copy(busyDownloads = it.busyDownloads - download.id) }
            }
        }
    }

    /** A failed link or magnet: restart it in place, or add the same link again. */
    fun retry(download: Download) {
        if (!download.canRetry() || download.id in local.value.busyDownloads) return
        local.update { it.copy(busyDownloads = it.busyDownloads + download.id) }
        scope.launch {
            try {
                data.apply(StashEvent.DownloadChanged(api.resumeDownload(download.id)))
            } catch (e: ApiException) {
                // A missing row or unrelated conflict must never create a duplicate.
                if (download.kind != DownloadKind.Torrent || e.status != 409 ||
                    e.message != "This download cannot be resumed. Add it again."
                ) {
                    _messages.trySend(e.message)
                    return@launch
                }
                val next = try {
                    api.addDownload(download.source, libraryId = download.libraryId)
                } catch (second: ApiException) {
                    _messages.trySend(second.message)
                    return@launch
                }
                data.apply(StashEvent.DownloadChanged(next))
                if (next.id == download.id) return@launch
                try {
                    api.removeDownload(download.id, deleteFiles = false)
                } catch (remove: ApiException) {
                    if (remove.status != 404) {
                        _messages.trySend("Added again. Couldn’t remove the previous entry.")
                        return@launch
                    }
                }
                data.apply(StashEvent.DownloadRemoved(download.id))
            } finally {
                local.update { it.copy(busyDownloads = it.busyDownloads - download.id) }
            }
        }
    }

    fun askRemove(download: Download) = local.update { it.copy(removing = download) }

    fun dismissRemove() = local.update { if (it.removeBusy) it else it.copy(removing = null) }

    fun confirmRemove() {
        val download = local.value.removing ?: return
        if (local.value.removeBusy) return
        val live = data.downloads.value.valueOrNull?.firstOrNull { it.id == download.id }
        if (live == null || !canRemove(live) || live.name != download.name ||
            removeDeletesFiles(live) != removeDeletesFiles(download)
        ) {
            dismissRemove()
            _messages.trySend("This download changed. Review it before removing it.")
            return
        }
        local.update { it.copy(removeBusy = true) }
        scope.launch {
            try {
                api.removeDownload(download.id, deleteFiles = removeDeletesFiles(download))
                data.apply(StashEvent.DownloadRemoved(download.id))
                _messages.trySend("Download removed.")
            } catch (e: ApiException) {
                _messages.trySend(e.message)
            } finally {
                local.update { it.copy(removing = null, removeBusy = false) }
            }
        }
    }

    fun showMoreFinished() = local.update { it.copy(finishedShown = it.finishedShown + FINISHED_PAGE) }

    fun stopUpload(batchId: String) {
        if (batchId in local.value.stoppingUploads || uploads.value.none { it.id == batchId }) return
        if (uploads is UploadProgress) local.update { it.copy(stoppingUploads = it.stoppingUploads + batchId) }
        onStopUpload(batchId)
        if (uploads !is UploadProgress) _messages.trySend("Stop requested.")
    }

    // ----------------------------------------------------------- add a link ----

    /** Opens the add sheet, filled with [clipboard] when it holds a link. */
    fun openAdd(clipboard: CharSequence?) {
        val link = findLink(clipboard)
        local.update { it.copy(add = AddLinkState(text = link?.url.orEmpty(), fromClipboard = link != null)) }
    }

    fun onAddLibrary(id: String?) = local.update { l -> l.copy(add = l.add?.takeIf { !it.busy }?.copy(libraryId = id, error = null) ?: l.add) }

    fun onAddFileType(kind: TorrentFileKind) = local.update { l ->
        val add = l.add ?: return@update l
        if (add.busy) l else l.copy(add = add.copy(fileTypes = if (kind in add.fileTypes) add.fileTypes - kind else add.fileTypes + kind))
    }

    fun onAddRules(rules: TorrentRuleDraft) = local.update { l -> l.copy(add = l.add?.takeIf { !it.busy }?.copy(rules = rules, error = null) ?: l.add) }

    fun onAddText(text: String) = local.update { l -> l.copy(add = l.add?.copy(text = text, fromClipboard = false, error = null)) }

    fun closeAdd() = local.update { if (it.add?.busy == true) it else it.copy(add = null) }

    fun submitAdd() {
        val add = local.value.add ?: return
        if (add.busy) return
        val link = when (val check = checkLink(add.text)) {
            LinkCheck.Empty -> {
                local.update { it.copy(add = add.copy(error = "Paste a web link or a magnet link.")) }
                return
            }
            is LinkCheck.Invalid -> {
                local.update { it.copy(add = add.copy(error = check.message)) }
                return
            }
            is LinkCheck.Ok -> check.link
        }
        val rules = try { if (link.kind != LinkKind.Http) add.rules.rules(add.fileTypes) else null }
        catch (e: IllegalArgumentException) {
            local.update { it.copy(add = add.copy(error = e.message)) }
            return
        }
        local.update { it.copy(add = add.copy(busy = true, error = null)) }
        scope.launch {
            try {
                val download = api.addDownload(link.url, libraryId = add.libraryId, fileTypes = add.fileTypes.takeIf { link.kind != LinkKind.Http }, fileRules = rules)
                data.apply(StashEvent.DownloadChanged(download))
                local.update { it.copy(add = null) }
                if (download.kind == DownloadKind.Torrent) torrentFiles.open(download)
                _messages.trySend("Added ${download.name}.")
            } catch (e: ApiException) {
                val message = if (e.code == "vpn_unavailable") {
                    "Torrents are turned off on this server. Web links and uploads still work."
                } else {
                    e.message
                }
                local.update { l -> l.copy(add = l.add?.copy(busy = false, error = message)) }
            }
        }
    }

    // --------------------------------------------------------------- imports ----

    fun choose(itemId: String, target: ImportTarget) = local.update {
        val sameDestination = it.moveFailures[itemId]?.action == acceptAction(target)
        it.copy(
            chosen = it.chosen + (itemId to target.key),
            moveFailures = if (sameDestination) it.moveFailures else it.moveFailures - itemId,
        )
    }

    fun accept(row: ImportRow) {
        val target = row.target ?: return
        if (row.wantsDetails) {
            openEdit(row)
            return
        }
        if (local.value.rowBusy.isNotEmpty() || local.value.acceptAll != null) return
        local.update { it.copy(rowBusy = it.rowBusy + (row.item.id to RowBusy.Accept)) }
        scope.launch {
            try {
                api.inboxAction(row.item.id, acceptAction(target))
                decided(row.item.id)
                _messages.trySend("Moved to ${target.name}.")
            } catch (e: ApiException) {
                if (row.moveError != null) {
                    val failure = MoveFailure(acceptAction(target), e.message)
                    local.update { it.copy(moveFailures = it.moveFailures + (row.item.id to failure)) }
                }
                _messages.trySend(e.message)
                // A target that changed meanwhile (a claim moved, a library was hidden): show what is true now.
                if (e.status == 404 || e.status == 409) data.refreshInbox()
            } finally {
                local.update { it.copy(rowBusy = it.rowBusy - row.item.id) }
            }
        }
    }

    fun ignore(row: ImportRow) {
        if (local.value.rowBusy.isNotEmpty() || local.value.acceptAll != null) return
        local.update { it.copy(rowBusy = it.rowBusy + (row.item.id to RowBusy.Ignore)) }
        scope.launch {
            try {
                api.inboxAction(row.item.id, InboxAction(action = "ignore"))
                local.update { it.copy(moveFailures = it.moveFailures - row.item.id) }
                data.refreshInbox()
                _messages.trySend("Ignored. ${row.fileName} stays where it is.")
            } catch (e: ApiException) {
                _messages.trySend(e.message)
            } finally {
                local.update { it.copy(rowBusy = it.rowBusy - row.item.id) }
            }
        }
    }

    fun openEdit(row: ImportRow) = local.update {
        if (it.edit != null || it.acceptAll != null || it.rowBusy.isNotEmpty()) it
        else it.copy(edit = EditState(row.item.id, initialMoveForm(row.item, row.target)))
    }

    fun onEditForm(form: MoveForm) = local.update { l ->
        val edit = l.edit ?: return@update l
        if (edit.busy || edit.confirmingDiscard) l
        else l.copy(edit = edit.copy(form = form, errors = emptyMap(), error = null))
    }

    fun closeEdit() = local.update {
        val edit = it.edit ?: return@update it
        when {
            edit.busy || edit.confirmingDiscard -> it
            edit.dirty -> it.copy(edit = edit.copy(confirmingDiscard = true))
            else -> it.copy(edit = null)
        }
    }

    fun resolveDiscard(prompt: EditState, discard: Boolean) = local.update {
        if (it.edit !== prompt || !prompt.confirmingDiscard) it
        else it.copy(edit = if (discard) null else prompt.copy(confirmingDiscard = false))
    }

    fun submitEdit() {
        val edit = local.value.edit ?: return
        if (edit.busy || edit.confirmingDiscard) return
        val row = state.value.editing?.takeIf { it.item.id == edit.itemId } ?: return
        val inbox = data.inbox.value.valueOrNull ?: return
        val live = (if (row.ignored) inbox.ignored else inbox.items).firstOrNull { it.id == edit.itemId }
        val libraries = data.libraries.value.valueOrNull ?: return
        if (live != row.item || targetChoices(row.item, libraries, user.value.role == Role.Owner) != row.choices) {
            local.update { it.copy(edit = edit.copy(error = IMPORTS_CHANGED)) }
            return
        }
        val check = validateMove(edit.form, row.choices)
        val action = check.action
        if (action == null) {
            local.update { it.copy(edit = edit.copy(errors = check.errors)) }
            return
        }
        val target = row.choices.first { it.key == edit.form.targetKey }
        local.update { it.copy(edit = edit.copy(busy = true, errors = emptyMap(), error = null)) }
        scope.launch {
            try {
                api.inboxAction(row.item.id, action)
                local.update { it.copy(edit = null) }
                decided(row.item.id)
                _messages.trySend("Moved to ${target.name}.")
            } catch (e: ApiException) {
                val field = fieldOfServerError(e.field)
                local.update { l ->
                    l.copy(
                        edit = l.edit?.copy(
                            busy = false,
                            errors = field?.let { mapOf(it to e.message) } ?: emptyMap(),
                            error = if (field == null) e.message else null,
                        ),
                    )
                }
            }
        }
    }

    fun askAcceptAll(shown: List<ImportRow> = state.value.imports) {
        val rows = shown.toList()
        val requests = rows.filter { it.ready }.map { it.item.id to acceptAction(requireNotNull(it.target)) }
        if (requests.size < 2 || rows.any { it.busy != null } || rows.distinctBy { it.item.id }.size != rows.size) return
        val dialog = AcceptAllState(total = requests.size, unchosen = rows.size - requests.size)
        local.update {
            if (it.acceptAll != null || it.rowBusy.isNotEmpty() || it.edit != null) it
            else it.copy(acceptAll = AcceptAllReview(rows, requests, dialog))
        }
    }

    fun dismissAcceptAll() = local.update { if (it.acceptAll?.dialog?.running == true) it else it.copy(acceptAll = null) }

    /** Claim this exact dialog once, before dispatching any work. */
    fun confirmAcceptAll(dialog: AcceptAllState? = local.value.acceptAll?.dialog) {
        val before = local.value
        val review = before.acceptAll ?: return
        if (review.dialog !== dialog || review.dialog.running) return
        val running = review.copy(dialog = review.dialog.copy(running = true))
        if (!local.compareAndSet(before, before.copy(acceptAll = running))) return
        scope.launch {
            var moved = 0
            // Publish errors when the review ends so they cannot invalidate its own row snapshot.
            val failures = mutableMapOf<String, MoveFailure>()
            var checked: ImportInputs? = null
            for ((id, action) in review.requests) {
                // The combined UI flow may lag behind the Inbox or picker. Recheck on
                // changes, excluding only successful moves from this batch.
                val current = local.value
                val inputs = ImportInputs(
                    data.inbox.value.valueOrNull?.items, data.libraries.value.valueOrNull,
                    user.value.role == Role.Owner, current.chosen,
                )
                if (inputs != checked) {
                    val live = importRows(inputs.items, inputs.libraries, inputs.isOwner, current)
                    val expected = review.rows.filterNot { it.item.id in current.decided && it.item.id !in before.decided }
                    if (live != expected) {
                        local.update { it.copy(acceptAll = null, moveFailures = (it.moveFailures - it.decided) + failures) }
                        val progress = if (moved > 0) "${countOf(moved.toLong(), "file")} moved. " else ""
                        _messages.trySend(progress + IMPORTS_CHANGED)
                        if (moved > 0 || failures.isNotEmpty()) data.refreshInbox()
                        return@launch
                    }
                    checked = inputs
                }
                try {
                    api.inboxAction(id, action)
                    moved++
                    local.update { it.copy(decided = it.decided + id) }
                } catch (e: ApiException) {
                    failures[id] = MoveFailure(action, e.message)
                }
                local.update { it.copy(acceptAll = running.copy(dialog = running.dialog.copy(done = moved + failures.size))) }
            }
            local.update { it.copy(acceptAll = null, moveFailures = failures) }
            data.refreshInbox()
            val failed = failures.size
            _messages.trySend(
                if (failed == 0) {
                    "${countOf(moved.toLong(), "file")} moved to the places shown."
                } else {
                    "${countOf(moved.toLong(), "file")} moved. ${countOf(failed.toLong(), "file")} did not move and " +
                        "${if (failed == 1) "is" else "are"} still here."
                },
            )
        }
    }

    private fun decided(itemId: String) {
        local.update { it.copy(decided = it.decided + itemId, moveFailures = it.moveFailures - itemId) }
        data.refreshInbox()
    }

    // ----------------------------------------------------------------- state ----

    private data class Sources(
        val downloads: Loadable<List<Download>>,
        val inbox: Loadable<Inbox>,
        val vpn: VpnStatus?,
        val libraries: Loadable<List<Library>>,
        val user: User,
    )

    private fun importRows(
        items: List<ItemDetail>?,
        libraries: List<Library>?,
        isOwner: Boolean,
        l: Local,
        ignored: Boolean = false,
    ): List<ImportRow> {
        // Rows wait for the libraries: before they arrive a video would offer only Other files.
        if (libraries == null) return emptyList()
        return items.orEmpty().filterNot { it.id in l.decided }.map { item ->
            val choices = targetChoices(item, libraries, isOwner)
            val chosen = item.id in l.chosen
            val target = rowTarget(choices, suggestedTarget(item, libraries), l.chosen[item.id], chosen)
            ImportRow(
                item = item,
                fileName = item.relPath.substringAfterLast('/').ifBlank { item.title },
                reason = if (ignored) null else waitingReason(item.suggestion, isOwner),
                choices = choices,
                target = target,
                wantsDetails = target != null && needsDetails(target, item),
                busy = l.rowBusy[item.id],
                ignored = ignored,
                moveError = l.moveFailures[item.id]?.takeIf {
                    !ignored && target != null && it.action == acceptAction(target)
                }?.message,
            )
        }
    }

    private fun build(s: Sources, status: EventStream.Status, running: List<UploadBatchProgress>, l: Local): DownloadsUiState {
        val isOwner = s.user.role == Role.Owner
        val downloads = s.downloads.valueOrNull
        val libraries = s.libraries.valueOrNull.orEmpty()
        val inbox = s.inbox.valueOrNull
        val librariesFailed = (s.libraries as? Loadable.Failed)?.takeIf { it.previous == null }?.message
        val loadError = (s.downloads as? Loadable.Failed)?.takeIf { it.previous == null }?.message
        // The server did not answer: the page failed to load, or the live events are cut off.
        val serverQuiet = loadError != null || status == EventStream.Status.Waiting
        val all = downloads.orEmpty()
        val finished = all.filterNot { it.isActive() }
            .sortedByDescending { it.completedAt ?: it.createdAt }
        return DownloadsUiState(
            destinationLibraries = libraries,
            isOwner = isOwner,
            loading = downloads == null && (s.downloads is Loadable.Idle || s.downloads is Loadable.Loading),
            loadError = loadError,
            refreshing = (s.downloads as? Loadable.Ready)?.refreshing == true || (s.inbox as? Loadable.Ready)?.refreshing == true,
            vpn = pageVpnLine(s.vpn, asked = l.vpnAsked, serverQuiet = serverQuiet, isOwner = isOwner),
            noVpnMode = isNoVpnMode(s.vpn),
            connectionLost = status == EventStream.Status.Waiting,
            uploads = running,
            stoppingUploads = l.stoppingUploads,
            inProgress = all.filter { it.isActive() }.sortedByDescending { it.createdAt },
            busyDownloads = l.busyDownloads,
            imports = importRows(inbox?.items, s.libraries.valueOrNull, isOwner, l),
            ignored = importRows(inbox?.ignored, s.libraries.valueOrNull, isOwner, l, ignored = true),
            importsError = (s.inbox as? Loadable.Failed)?.takeIf { it.previous == null }?.message
                ?: librariesFailed?.takeIf { inbox?.items.orEmpty().isNotEmpty() || inbox?.ignored.orEmpty().isNotEmpty() },
            finished = finished.take(l.finishedShown).map { FinishedRow(it, it.finishedOutcome(libraries, isOwner)) },
            moreFinished = finished.size > l.finishedShown,
            removing = l.removing,
            removeBusy = l.removeBusy,
            add = l.add,
            edit = l.edit,
            acceptAll = l.acceptAll?.dialog,
        )
    }
}

/**
 * Whether removing [download] also deletes what it downloaded. While it is in progress (or
 * failed), what arrived so far goes; sorted files already live in a library and never do.
 */
fun removeDeletesFiles(download: Download): Boolean = download.isActive() || download.state == DownloadState.Failed

/** The server owns the files while publishing an upload or sorting a completed download. */
fun canRemove(download: Download): Boolean =
    !download.isPublishingUpload() && download.state != DownloadState.Completed && download.state != DownloadState.Sorting

/** The confirm dialog's sentence for removing [download]. */
fun removeExplanation(download: Download): String = when {
    removeDeletesFiles(download) -> "What was downloaded so far is deleted."
    download.state == DownloadState.Sorted -> "It leaves this list. The sorted files stay in your library."
    else -> "It leaves this list."
}
