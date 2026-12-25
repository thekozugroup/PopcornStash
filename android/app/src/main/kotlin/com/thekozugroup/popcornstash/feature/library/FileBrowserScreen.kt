package com.thekozugroup.popcornstash.feature.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.thekozugroup.popcornstash.data.api.*
import com.thekozugroup.popcornstash.ui.components.*
import com.thekozugroup.popcornstash.ui.icons.LibraryIcons
import com.thekozugroup.popcornstash.ui.icons.LucideIcon
import com.thekozugroup.popcornstash.ui.icons.PopcornIcons
import com.thekozugroup.popcornstash.ui.media.LocalPictures
import com.thekozugroup.popcornstash.ui.theme.Popcorn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Replay the previous depth using fresh cursors. Never publish a partial selection on a failed page. */
internal suspend fun ApiClient.restoreItemPages(first: ItemQuery, pages: Int, limit: Int = Int.MAX_VALUE): ItemPage {
    val loaded = linkedMapOf<String, Item>()
    var next: String? = null
    for (index in 0 until pages) {
        val page = items(first.copy(cursor = next, limit = minOf(requireNotNull(first.limit), limit - loaded.size)))
        for (item in page.items) loaded[item.id] = item
        next = page.nextCursor
        if (next == null || loaded.size >= limit) break
    }
    return ItemPage(loaded.values.toList(), next)
}

/** Keep the editable draft separate from the active request until the owner confirms. */
internal class SelectionChange(val reason: String, val draft: String? = null, val applyChange: () -> Unit)

@Composable
internal fun ClearSelectionDialog(change: SelectionChange, count: String, dismiss: () -> Unit) {
    ConfirmDialog(
        title = "Clear selection?",
        text = "${change.reason} clears your selection of $count. No files will change.",
        confirm = "Clear selection",
        onConfirm = { dismiss(); change.applyChange() },
        onDismiss = dismiss,
    )
}

/** Search and explicit file organization share the same scoped, cursor-paged file list. */
@Composable
fun FileBrowserScreen(
    services: LibraryServices,
    bottomClearance: Dp,
    isOwner: Boolean,
    onOpen: (Item) -> Unit,
    libraryId: String? = null,
    libraryName: String = "Search",
    organize: Boolean = false,
    inbox: Boolean = false,
    onBack: (() -> Unit)? = null,
    onSettings: (() -> Unit)? = null,
    reselect: Int = 0,
) {
    val api = services.api
    val libraries by services.data.libraries.collectAsStateWithLifecycle()
    var scopeId by rememberSaveable(libraryId) { mutableStateOf(libraryId) }
    var query by rememberSaveable { mutableStateOf("") }
    var folder by rememberSaveable { mutableStateOf("") }
    var kind by rememberSaveable { mutableStateOf("all") }
    var pending by remember(scopeId, folder, inbox, organize, isOwner) { mutableStateOf<SelectionChange?>(null) }
    var pages by rememberSaveable(scopeId, folder, query, kind, inbox, organize) { mutableIntStateOf(1) }
    var selected by rememberSaveable(scopeId, folder, query, kind, inbox, organize, isOwner) { mutableStateOf(emptyList<String>()) }
    var files by remember { mutableStateOf(emptyList<Item>()) }
    var folders by remember { mutableStateOf(emptyList<String>()) }
    var cursor by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember(scopeId, folder, query, kind) { mutableStateOf<String?>(null) }
    var notice by remember(scopeId, folder, query, kind) { mutableStateOf<String?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var moreError by remember { mutableStateOf<String?>(null) }
    var revealed by remember(scopeId, folder, query, kind) { mutableStateOf<String?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var refreshPending by remember { mutableStateOf(false) }
    var scopeMenu by remember { mutableStateOf(false) }
    var typeMenu by remember { mutableStateOf(false) }
    var movePicker by remember { mutableStateOf(false) }
    var destination by remember { mutableStateOf("") }
    var createFolder by remember { mutableStateOf(false) }
    var newName by rememberSaveable { mutableStateOf("") }
    var confirmMove by remember { mutableStateOf(false) }
    var confirmTrash by remember { mutableStateOf(false) }
    val actions = rememberCoroutineScope()
    val types = listOf("all" to "All types", "video" to "Videos", "photo" to "Images", "subtitle" to "Subtitles", "audio" to "Audio", "other" to "Other files")
    // Older servers ignore file_type. Keep both selection and restoration scoped to matching rows.
    val visible = remember(files, kind) { files.filter { kind == "all" || fileKind(it) == kind } }
    val canOrganize = organize && libraryId != null
    val selecting = isOwner && (canOrganize || inbox)
    val shown = remember(visible) { visible.mapTo(hashSetOf()) { it.id } }
    val canSubmit = selecting && !busy && !loading && selected.size in 1..500 && shown.containsAll(selected)
    val list = rememberLazyListState()
    val focusManager = LocalFocusManager.current
    var handled by rememberSaveable { mutableIntStateOf(reselect) }
    // An empty id denotes the query field. Restore once, only when returning to Search.
    var lastFocus by rememberSaveable(scopeId, kind, folder) { mutableStateOf<String?>(null) }
    // A delayed restore never takes priority over a new search or scope change.
    var restoreFocus by remember(scopeId, kind, folder) {
        mutableStateOf(if (canOrganize || inbox) null else lastFocus)
    }
    LaunchedEffect(reselect) {
        if (handled != reselect) {
            handled = reselect
            restoreFocus = null
            if (!lastFocus.isNullOrEmpty()) {
                focusManager.clearFocus()
                lastFocus = null
            }
            list.scrollToItem(0)
        }
    }
    val title = if (inbox) "Manage Inbox" else if (organize) libraryName else "Search"
    fun request(pageCursor: String? = null) = ItemQuery(
        libraryId = scopeId, folder = if (canOrganize) folder else null,
        includeInbox = inbox || scopeId == null, place = if (inbox) Place.Incoming else null,
        fileType = kind.takeUnless { it == "all" }, q = query.trim(), sort = "title", order = "asc", cursor = pageCursor,
        limit = if (pageCursor == null || (!organize && !inbox)) 200 else minOf(200, 500 - files.size),
    )
    fun message(e: Exception): String {
        if (e is CancellationException) throw e
        return (e as? ApiException)?.message ?: "PopcornStash did not answer. Try again."
    }
    LaunchedEffect(services) { if (libraryId == null && !inbox) services.data.refreshLibraries() }
    fun refresh() {
        if (busy) {
            refreshPending = true
            return
        }
        refreshPending = false
        loading = true
        revision++
    }
    fun finishAction() {
        busy = false
        if (refreshPending) refresh()
    }
    fun requestChange(reason: String, draft: String? = null, change: () -> Unit) {
        if (busy) return
        if (selected.isEmpty()) change()
        else pending = SelectionChange(reason, draft) {
            selected = emptyList()
            change()
        }
    }
    fun changeFilters(search: String = query, type: String = kind) {
        if (search == query && type == kind) return
        requestChange("Changing the search or file type", search) {
            if (search != query) lastFocus = ""
            restoreFocus = null
            query = search
            kind = type
            refresh()
        }
    }
    val guardedBack: (() -> Unit)? = when {
        onBack == null || !selecting -> onBack
        busy -> null
        else -> ({ requestChange("Going back", change = onBack) })
    }
    BackHandler(onBack != null && selecting && (busy || selected.isNotEmpty())) { guardedBack?.invoke() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh() }
    LaunchedEffect(services, query, kind, scopeId, folder, revision, inbox, organize) {
        val current = revision
        loading = true
        loadError = null; moreError = null; revealed = null
        movePicker = false; confirmMove = false; confirmTrash = false
        files = emptyList(); folders = emptyList(); cursor = null
        delay(300)
        try {
            val page = api.restoreItemPages(request(), pages, if (canOrganize || inbox) 500 else Int.MAX_VALUE)
            val children = if (canOrganize) api.libraryFolders(requireNotNull(libraryId), folder).folders else emptyList()
            if (!isActive || current != revision) return@LaunchedEffect
            if (selected.isNotEmpty()) {
                val available = page.items.filter { kind == "all" || fileKind(it) == kind }.mapTo(hashSetOf()) { it.id }
                if (!available.containsAll(selected)) {
                    selected = selected.filter { it in available }
                    loadError = "Some files are no longer shown. Review your selection."
                }
            }
            files = page.items; cursor = page.nextCursor; folders = children
        } catch (e: Exception) { if (isActive && current == revision) loadError = message(e) }
        finally { if (isActive && current == revision) loading = false }
    }
    LaunchedEffect(loading, restoreFocus, visible) {
        val id = restoreFocus ?: return@LaunchedEffect
        if (loading || id.isEmpty()) return@LaunchedEffect
        val index = visible.indexOfFirst { it.id == id }
        if (index < 0) {
            restoreFocus = null
            return@LaunchedEffect
        }
        // Wait for the result rows to replace the loading row before seeking past it.
        val rowIndex = index + 2 // Search field and filters
        snapshotFlow { list.layoutInfo.totalItemsCount }.first { it > rowIndex }
        if (restoreFocus == id && list.layoutInfo.visibleItemsInfo.none { it.key == id }) list.scrollToItem(rowIndex)
    }
    fun changeFolder(value: String) {
        if (value == folder) return
        requestChange("Changing folders") {
            folder = value
            files = emptyList()
            folders = emptyList()
            refresh()
        }
    }
    fun more() {
        val next = cursor ?: return
        if (busy || loading) return
        val current = revision
        val nextRequest = request(next)
        busy = true; moreError = null
        actions.launch {
            try {
                val page = api.items(nextRequest)
                if (current != revision || loading || next != cursor) return@launch
                files = (files + page.items).distinctBy { it.id }; cursor = page.nextCursor
                pages++
            } catch (e: Exception) {
                if (current == revision && !loading && next == cursor) moreError = message(e)
            }
            finally { finishAction() }
        }
    }
    fun checkedIds(): List<String>? {
        if (busy || loading || !canSubmit || selected.isEmpty()) return null
        return selected.takeIf { shown.containsAll(it) }
    }
    fun submitMove() {
        if (!confirmMove || !canOrganize) return
        val ids = checkedIds() ?: return
        val target = destination
        busy = true; error = null; notice = null
        actions.launch {
            try {
                val result = api.moveLibraryFiles(requireNotNull(libraryId), ids, target)
                selected = ids.intersect(result.failed.map { it.id }.toSet()).toList()
                notice = "${services.format.count(result.completed.size.toLong(), "file")} moved. Watch history is preserved."
                if (result.failed.isNotEmpty()) error = "${services.format.count(result.failed.size.toLong(), "file")} did not move. ${result.failed.first().message}"
                refresh()
            } catch (e: Exception) { error = message(e) }
            finally { finishAction(); confirmMove = false }
        }
    }
    fun submitTrash() {
        if (!confirmTrash || !inbox) return
        val ids = checkedIds() ?: return
        busy = true; error = null; notice = null
        actions.launch {
            try {
                val result = api.trashInboxFiles(ids)
                files = files.filterNot { it.id in result.completed }
                selected = ids.intersect(result.failed.map { it.id }.toSet()).toList()
                notice = "${services.format.count(result.completed.size.toLong(), "file")} moved to Trash."
                if (result.failed.isNotEmpty()) error = "${services.format.count(result.failed.size.toLong(), "file")} stayed in Inbox. ${result.failed.first().message}"
                if (loading) refresh()
                services.data.refreshInbox()
            } catch (e: Exception) { error = message(e) }
            finally { finishAction(); confirmTrash = false }
        }
    }
    val gutter = Modifier.padding(horizontal = Popcorn.spacing.gutter, vertical = Popcorn.spacing.s)
    PageWithTopBar(Modifier.testTag("file browser"), header = {
        PageTopBar(title = title, onBack = guardedBack, onSettings = onSettings, actions = {
            if (busy || loading) {
                IconButton(onClick = {}, enabled = false, modifier = Modifier.size(48.dp)) {
                    LucideIcon(PopcornIcons.StartAgain, "Refresh files", tint = LocalContentColor.current)
                }
            } else TopBarAction(PopcornIcons.StartAgain, "Refresh files") {
                if (!busy && !loading) { error = null; notice = null; refresh() }
            }
        })
    }) { top ->
        LazyColumn(Modifier.testTag("file results"), state = list, contentPadding = PaddingValues(top = top, bottom = bottomClearance)) {
            item("search") {
                val focus = remember { FocusRequester() }
                SearchField(
                    // Echo the draft to the editor so Cancel resets even an identical retry.
                    // Only the confirmed query drives loading and selection.
                    value = pending?.draft ?: query,
                    onValueChange = { changeFilters(search = it) },
                    label = if (canOrganize) "Search this folder and subfolders" else "Search titles and filenames",
                    enabled = !busy,
                    modifier = Modifier.padding(horizontal = Popcorn.spacing.gutter).padding(top = Popcorn.spacing.xs)
                        .focusRequester(focus).onFocusChanged {
                            if (it.isFocused) {
                                restoreFocus = null
                                lastFocus = ""
                            }
                        },
                )
                if (restoreFocus == "") LaunchedEffect(Unit) {
                    focus.requestFocus()
                    restoreFocus = null
                }
            }
            if (canOrganize) {
                item("folder") {
                    Column(gutter, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(folder.ifEmpty { "Library root" }, style = Popcorn.type.item, color = Popcorn.colors.text)
                        if (folder.isNotEmpty()) QuietButton("Up one folder", { changeFolder(folder.substringBeforeLast('/', "")) }, enabled = !busy)
                        if (isOwner) SecondaryButton("Create subfolder", { newName = ""; createFolder = true }, enabled = !busy && !loading)
                    }
                }
                items(folders, key = { "folder-$it" }) { child ->
                    ListRow(title = child.substringAfterLast('/'), onClick = if (busy) null else ({ changeFolder(child) }), leading = { LucideIcon(PopcornIcons.Folder, contentDescription = null) })
                }
            }
            item("filters") {
                Column(gutter, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Popcorn.spacing.xs)) {
                        if (libraryId == null && !inbox) {
                            Box {
                                FileFilterButton(
                                    if (scopeId == null) "All libraries and Inbox"
                                    else libraries.valueOrNull?.firstOrNull { it.id == scopeId }?.name ?: "Selected library",
                                    active = scopeId != null,
                                    enabled = !busy,
                                ) { scopeMenu = true }
                                DropdownMenu(expanded = scopeMenu, onDismissRequest = { scopeMenu = false }, shape = Popcorn.shapes.panel, containerColor = Popcorn.colors.surface) {
                                    PopcornChoiceMenuItem("All libraries and Inbox", scopeId == null) {
                                        if (scopeId != null) { scopeId = null; selected = emptyList(); loading = true }
                                        scopeMenu = false
                                    }
                                    libraries.valueOrNull.orEmpty().forEach { library ->
                                        PopcornChoiceMenuItem(library.name, scopeId == library.id) {
                                            if (scopeId != library.id) { scopeId = library.id; selected = emptyList(); loading = true }
                                            scopeMenu = false
                                        }
                                    }
                                }
                            }
                        }
                        Box {
                            FileFilterButton(types.first { it.first == kind }.second, active = kind != "all", enabled = !busy) { typeMenu = true }
                            DropdownMenu(expanded = typeMenu, onDismissRequest = { typeMenu = false }, shape = Popcorn.shapes.panel, containerColor = Popcorn.colors.surface) {
                                types.forEach { (value, label) ->
                                    PopcornChoiceMenuItem(label, kind == value) { typeMenu = false; changeFilters(type = value) }
                                }
                            }
                        }
                    }
                    if (selecting) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SecondaryButton("Select shown (${visible.size})", { selected = visible.map { it.id } }, enabled = !busy && !loading && visible.isNotEmpty(), modifier = Modifier.weight(1f))
                            QuietButton("Clear", { selected = emptyList() }, enabled = !busy && selected.isNotEmpty())
                        }
                        Text("${selected.size} selected", style = Popcorn.type.metadata, color = Popcorn.colors.textMuted)
                        if (canOrganize) PrimaryButton("Move selected", { destination = folder; movePicker = true }, enabled = canSubmit)
                        if (inbox) SecondaryButton("Delete selected", { confirmTrash = true }, enabled = canSubmit)
                    }
                    loadError?.let { Text(it, color = Popcorn.colors.error, style = Popcorn.type.body) }
                    error?.let { Text(it, color = Popcorn.colors.error, style = Popcorn.type.body) }
                    notice?.let { Text(it, color = Popcorn.colors.textMuted, style = Popcorn.type.body) }
                }
            }
            if (loading) item("loading") { Text("Loading files…", modifier = gutter, color = Popcorn.colors.textMuted) }
            else {
                val canLoadMore = (!organize && !inbox) || files.size < 500
                if (visible.isEmpty() && loadError == null && (cursor == null || canLoadMore)) item("empty") {
                    Text(if (cursor != null) "No matches in the files shown. Load more or change the file type."
                        else "No files match. Change the search or file type.", modifier = gutter, color = Popcorn.colors.textMuted)
                }
                items(visible, key = { it.id }) { file ->
                    val focus = remember { FocusRequester() }
                    val title = services.format.displayTitle(file)
                    val library = libraries.valueOrNull?.firstOrNull { it.id == file.libraryId }
                    val source = when {
                        inbox || file.place == Place.Incoming -> "Inbox"
                        canOrganize -> libraryName
                        file.place == Place.OtherFiles -> "Other files"
                        else -> library?.name
                    }
                    val checked = file.id in selected
                    val showPath = revealed == file.id
                    val open = { lastFocus = file.id; onOpen(file) }
                    Row(Modifier.padding(horizontal = Popcorn.spacing.gutter), verticalAlignment = Alignment.CenterVertically) {
                        val row = Modifier.weight(1f)
                            .focusProperties { canFocus = !busy }
                            .focusRequester(focus)
                            .onFocusChanged {
                                if (it.isFocused) {
                                    restoreFocus = null
                                    lastFocus = file.id
                                }
                            }
                        ListRow(
                            title = title, horizontalPadding = 0.dp,
                            supporting = services.format.resultLine(file, source),
                            modifier = if (selecting) row.toggleable(value = checked, enabled = !busy, role = Role.Checkbox,
                                onValueChange = { if (!busy) selected = if (it) selected + file.id else selected - file.id }) else row,
                            leading = {
                                if (selecting) Checkbox(checked = checked, enabled = !busy, onCheckedChange = null)
                                else {
                                    val glyph = when {
                                        library != null -> LibraryIcons.glyph(library.icon)
                                        file.kind == MediaKind.Video -> LibraryIcons.glyph("clapperboard")
                                        file.kind == MediaKind.Photo -> LibraryIcons.glyph("image")
                                        else -> fileGlyph(file)
                                    }
                                    MediaPicture(LocalPictures.current.thumb(file), TileShape.Square, glyph,
                                        modifier = Modifier.size(48.dp), progress = services.format.watchedFraction(file.progress))
                                }
                            },
                            onClick = if (busy || selecting) null else open,
                        )
                        if (file.relPath.isNotBlank()) IconButton(
                            onClick = { revealed = if (showPath) null else file.id }, enabled = !busy,
                        ) {
                            LucideIcon(if (showPath) PopcornIcons.Close else PopcornIcons.Details,
                                if (showPath) "Hide file path for $title" else "Show file path for $title", tint = Popcorn.colors.textMuted)
                        }
                        if (selecting) IconButton(onClick = open, enabled = !busy) {
                            LucideIcon(PopcornIcons.Open, "Open $title")
                        }
                    }
                    if (showPath) Text(file.relPath, modifier = gutter, style = Popcorn.type.metadata, color = Popcorn.colors.textMuted)
                    if (restoreFocus == file.id) LaunchedEffect(file.id) {
                        snapshotFlow { list.layoutInfo.visibleItemsInfo.any { it.key == file.id } }.first { it }
                        if (restoreFocus == file.id) focus.requestFocus()
                        restoreFocus = null
                    }
                    RowDivider(inset = false)
                }
                if (cursor != null) item("more") {
                    if (canLoadMore) {
                        Column(gutter, verticalArrangement = Arrangement.spacedBy(Popcorn.spacing.xs)) {
                            moreError?.let {
                                Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                    color = Popcorn.colors.error, style = Popcorn.type.body)
                            }
                            SecondaryButton(if (moreError == null) "Load more files" else "Retry loading files", ::more, enabled = !busy)
                        }
                    } else {
                        val hint = when {
                            visible.size < files.size -> "Only the first 500 files were checked. Narrow the search."
                            !selecting -> "Showing 500 files. Narrow the search to see more."
                            inbox -> "Showing 500 files. Narrow the search or delete selected files."
                            else -> "Showing 500 files. Narrow the search or move this selection before continuing."
                        }
                        Text(hint, modifier = gutter, color = Popcorn.colors.textMuted)
                    }
                }
            }
        }
    }
    if (isOwner && createFolder) ConfirmDialog(title = "Create subfolder", confirm = "Create", onConfirm = {
        if (busy || loading) return@ConfirmDialog
        busy = true
        actions.launch {
            try { api.createLibraryFolder(requireNotNull(libraryId), folder, newName.trim()); createFolder = false; notice = "Folder created."; refresh() }
            catch (e: Exception) { error = message(e); createFolder = false }
            finally { finishAction() }
        }
    }, onDismiss = { if (!busy) createFolder = false }, enabled = !busy, confirmEnabled = !busy && !loading && newName.isNotBlank()) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Inside ${folder.ifEmpty { "Library root" }}")
            TextField(newName, { newName = it }, label = { Text("Folder name") }, singleLine = true, enabled = !busy, colors = popcornFieldColors(), shape = Popcorn.shapes.control)
        }
    }
    val count = services.format.count(selected.size.toLong(), "file")
    pending?.let { ClearSelectionDialog(it, count) { pending = null } }
    if (canSubmit && movePicker) {
        val shownFolder = destination
        FolderDestination(api, requireNotNull(libraryId), shownFolder, { destination = it }, { movePicker = false }) {
            if (destination == shownFolder && !loading && !busy) {
                movePicker = false
                confirmMove = true
            }
        }
    }
    if (selecting && confirmMove) ConfirmDialog("Move $count?", "Move files", ::submitMove, { if (!busy) confirmMove = false }, enabled = !busy, confirmEnabled = canSubmit) {
        Text("Move to ${destination.ifEmpty { "Library root" }}. Existing files are never overwritten. Only selected files move.",
            modifier = Modifier.verticalScroll(rememberScrollState()))
    }
    if (selecting && confirmTrash) ConfirmDialog("Delete $count?", "Selected files move to Trash and leave Inbox. Owners can restore them in Settings.", "Move to Trash", ::submitTrash, { if (!busy) confirmTrash = false }, destructive = true, enabled = canSubmit)
}

@Composable
private fun FolderDestination(api: ApiClient, id: String, folder: String, choose: (String) -> Unit, close: () -> Unit, confirm: () -> Unit) {
    var attempt by remember(id, folder) { mutableIntStateOf(0) }
    var folders by remember(id, folder, attempt) { mutableStateOf<List<String>?>(null) }
    var error by remember(id, folder, attempt) { mutableStateOf<String?>(null) }
    LaunchedEffect(id, folder, attempt) {
        try { folders = api.libraryFolders(id, folder).folders }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = (e as? ApiException)?.message ?: "Could not read this folder. Try again." }
    }
    ConfirmDialog(title = "Choose destination", confirm = "Use this folder", onConfirm = confirm, onDismiss = close, confirmEnabled = folders != null && error == null) {
        key(folder) {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 400.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item { Text(folder.ifEmpty { "Library root" }) }
                if (folder.isNotEmpty()) item { QuietButton("Up one folder", { choose(folder.substringBeforeLast('/', "")) }) }
                items(folders.orEmpty()) { child -> SecondaryButton(child.substringAfterLast('/'), { choose(child) }, glyph = PopcornIcons.Folder) }
                error?.let { message ->
                    item {
                        Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = Popcorn.colors.error)
                        SecondaryButton("Retry loading folder", { attempt++ })
                    }
                }
                if (folders == null && error == null) item { Text("Reading folders…") }
            }
        }
    }
}

@Composable
internal fun FileFilterButton(label: String, active: Boolean, enabled: Boolean, modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE, onClick: () -> Unit) {
    val colors = Popcorn.colors
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = Popcorn.shapes.control,
        contentPadding = PaddingValues(horizontal = Popcorn.spacing.s, vertical = Popcorn.spacing.xs),
        colors = ButtonDefaults.buttonColors(containerColor = if (active) colors.tint else colors.subtle,
            contentColor = if (active) colors.focus else colors.textMuted),
    ) {
        Text(label, Modifier.weight(1f, fill = false), maxLines = maxLines, overflow = TextOverflow.Ellipsis,
            style = if (active) Popcorn.type.item else Popcorn.type.item.copy(fontWeight = FontWeight.Normal))
        Spacer(Modifier.width(Popcorn.spacing.xs))
        LucideIcon(PopcornIcons.Expand, contentDescription = null, size = 16.dp)
    }
}

private fun MediaFormat.resultLine(file: Item, source: String?): String {
    val type = when (fileKind(file)) {
        "video" -> "Video"
        "photo" -> "Image"
        "subtitle" -> "Subtitle"
        "audio" -> "Audio"
        else -> "File"
    }
    val detail = when {
        file.category == Category.Episode -> join(file.showName, MediaFormat.episodeCode(file.season, file.episode))
        file.year != null -> file.year.toString()
        file.capturedAt != null && !MediaFormat.hasFileNameTitle(file) -> file.capturedAt?.let { date(it) }
        else -> MediaFormat.fileType(file.relPath)
    }
    return join(type, source, detail, duration(file.durationS).ifEmpty { file.size.takeIf { it > 0 }?.let { bytes(it) }.orEmpty() })
}

private val subtitleExtensions = setOf("srt", "ass", "ssa", "sub", "idx", "vtt", "sup", "smi", "ttml")

private fun fileKind(file: Item): String = when (file.kind) {
    MediaKind.Video -> "video"
    MediaKind.Photo -> "photo"
    MediaKind.Audio -> "audio"
    MediaKind.Other -> if (file.relPath.substringAfterLast('.', "").lowercase() in subtitleExtensions) "subtitle" else "other"
    MediaKind.Unknown -> "unknown"
}
