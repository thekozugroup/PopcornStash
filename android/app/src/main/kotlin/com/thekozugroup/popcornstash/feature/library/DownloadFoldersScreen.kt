package com.thekozugroup.popcornstash.feature.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.thekozugroup.popcornstash.data.api.*
import com.thekozugroup.popcornstash.feature.settings.CheckRow
import com.thekozugroup.popcornstash.ui.components.*
import com.thekozugroup.popcornstash.ui.icons.LucideIcon
import com.thekozugroup.popcornstash.ui.icons.PopcornIcons
import com.thekozugroup.popcornstash.ui.theme.Popcorn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Source download roots with optional collapsed browsing and explicit physical edits. */
@Composable
fun DownloadFoldersScreen(id: String, name: String, services: LibraryServices, isOwner: Boolean, bottomClearance: Dp,
    onBack: () -> Unit, onView: (VideoLibraryView) -> Unit, onFiles: () -> Unit, onOpen: (Item) -> Unit,
    initialKey: String = "", view: VideoLibraryView = VideoLibraryView.Folders,
    onGone: () -> Unit = {}) {
    var key by rememberSaveable(id, initialKey) { mutableStateOf(initialKey) }
    var folder by rememberSaveable(id, key) { mutableStateOf("") }
    var collapsed by rememberSaveable(id, key) { mutableStateOf(true) }
    var tree by remember(id, key, folder) { mutableStateOf<DownloadTree?>(null) }
    var preview by remember(id, key, folder) { mutableStateOf<RenameFolderPreview?>(null) }
    // Keep the folder list alive while a collection has its own search and ordering.
    val folderQuery = rememberSaveable(id, initialKey) { mutableStateOf("") }
    val folderSort = rememberSaveable(id, initialKey) { mutableStateOf("title") }
    val videoQuery = rememberSaveable(id, key) { mutableStateOf("") }
    val videoSort = rememberSaveable(id, key) { mutableStateOf("title") }
    var query by if (key.isEmpty()) folderQuery else videoQuery
    var sort by if (key.isEmpty()) folderSort else videoSort
    val folderGrid = rememberSaveable(
        id, initialKey, folderQuery.value, folderSort.value, saver = LazyGridState.Saver,
    ) { LazyGridState() }
    val videoGrid = rememberSaveable(
        id, key, folder, collapsed, videoQuery.value, videoSort.value, saver = LazyGridState.Saver,
    ) { LazyGridState() }
    var groups by remember(id) { mutableStateOf<List<DownloadFolder>?>(null) }
    var files by remember(id, key, folder, collapsed, query, sort) { mutableStateOf(emptyList<Item>()) }
    var cursor by remember(id, key, folder, collapsed, query, sort) { mutableStateOf<String?>(null) }
    var pages by rememberSaveable(id, key, folder, collapsed, query) { mutableIntStateOf(1) }
    var selected by rememberSaveable(id, key, folder, collapsed, query, isOwner) { mutableStateOf(emptyList<String>()) }
    var selecting by rememberSaveable(id, key, folder, collapsed, isOwner) { mutableStateOf(false) }
    var target by rememberSaveable(id, key, folder, collapsed, query, isOwner) { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    var refreshPending by remember { mutableStateOf(false) }
    var pending by remember(id, key, folder, collapsed, isOwner) { mutableStateOf<SelectionChange?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var moreError by remember { mutableStateOf<String?>(null) }
    var moveError by remember(id, key, folder, query, selected) { mutableStateOf<String?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var generation by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf<String?>(null) }
    var newName by rememberSaveable { mutableStateOf("") }
    var flattening by remember(id, key, folder) { mutableStateOf(false) }
    var targetMenu by remember(id, key, folder, collapsed, query) { mutableStateOf(false) }
    var sortMenu by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val api = services.api
    val pictures = com.thekozugroup.popcornstash.ui.media.LocalPictures.current
    val group = groups?.firstOrNull { it.key == key }
    fun folderSummary(count: Int, size: Long) =
        "${services.format.count(count.toLong(), "video")} · ${services.format.bytes(size)}"

    fun message(e: Exception): String { if (e is CancellationException) throw e; return (e as? ApiException)?.message ?: "PopcornStash did not answer. Try again." }
    fun request(after: String? = null) = ItemQuery(libraryId = id, downloadGroup = key, downloadFolder = if (collapsed) null else folder, q = query.trim(), sort = sort, order = if (sort == "title") "asc" else "desc", limit = 60, cursor = after)
    fun clearSelection() {
        selecting = false; selected = emptyList(); target = ""; targetMenu = false
    }
    fun requestChange(reason: String, draft: String? = null, change: () -> Unit) {
        if (busy) return
        if (selected.isEmpty()) change()
        else pending = SelectionChange(reason, draft, change)
    }
    fun changeQuery(value: String) {
        if (value == query) return
        requestChange("Changing the search", value) {
            selected = emptyList()
            target = ""
            query = value
            loading = true
        }
    }
    fun changeFolder(path: String) {
        if (path == folder) return
        requestChange("Changing folders") {
            clearSelection()
            loading = true
            folder = path
        }
    }
    fun up() {
        if (folder.isNotEmpty()) changeFolder(folder.substringBeforeLast('/', ""))
        else requestChange("Going back") {
            clearSelection()
            if (key.isNotEmpty() && key != initialKey) key = "" else onBack()
        }
    }
    BackHandler(key.isNotEmpty() || busy) { if (!busy) up() }
    fun refresh() {
        // Coalesce resume and library events while paging or writing. Replay the
        // final page depth only once the operation has settled.
        if (busy) {
            refreshPending = true
            return
        }
        refreshPending = false
        generation++
        loading = true
        revision++
    }
    fun setBusy(value: Boolean) {
        busy = value
        if (!value && refreshPending) refresh()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh() }
    LaunchedEffect(services) { services.events.collect { event -> if (event is StashEvent.LibraryChanged || event is StashEvent.LibrariesChanged) refresh() } }
    LaunchedEffect(services) { services.reconnects.collect { refresh() } }
    LaunchedEffect(services, id, key, folder, collapsed, query, sort, revision) {
        val current = ++generation
        loading = true; error = null; loadError = null; moreError = null; targetMenu = false
        val first = request()
        delay(250)
        try {
            val nextGroups = api.downloadFolders(id)
            // A valid library can lose a collection while it is open. Leave
            // that collection without treating the entire library as gone.
            if (current != generation || first != request()) return@LaunchedEffect
            if (key.isNotEmpty() && nextGroups.none { it.key == key }) {
                groups = nextGroups
                files = emptyList()
                cursor = null
                tree = null
                editing = null
                clearSelection()
                if (key == initialKey) onBack() else key = ""
                return@LaunchedEffect
            }
            val page = if (key.isNotEmpty()) api.restoreItemPages(first, pages) else null
            if (current != generation || first != request()) return@LaunchedEffect
            val nextTree = if (key.isNotEmpty() && !collapsed) api.downloadTree(id,key,folder) else null
            if (current == generation && first == request()) {
                groups = nextGroups; tree = nextTree; files = page?.items.orEmpty(); cursor = page?.nextCursor
                if (target.isNotEmpty() && nextGroups.none { it.key == target }) target = ""
                if (selected.isNotEmpty()) {
                    val shown = files.mapTo(hashSetOf()) { it.id }
                    if (!shown.containsAll(selected)) {
                        selected = selected.filter { it in shown }
                        target = ""
                        error = "Some videos are no longer shown. Review your selection."
                    }
                }
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            if (current == generation) {
                files = emptyList(); tree = null; cursor = null
                loadError = message(e)
                if (e is ApiException && e.isNotFound) {
                    groups = null; clearSelection()
                    if (key.isEmpty()) onGone()
                    else if (key == initialKey) onBack()
                    else key = ""
                }
            }
        }
        finally { if (current == generation) loading = false }
    }
    fun saveName() {
        if (busy || loading || !isOwner || editing == null || newName.isBlank()) return
        busy = true; error = null
        scope.launch {
            try {
                if (editing == "rename") {
                    val value=preview
                    if(value==null) {preview=api.previewFolderRename(id,key,folder,newName.trim());return@launch}
                    api.renameDirectory(id,key,folder,newName.trim(),value.token)
                    if(folder.isNotEmpty()) {val parent=folder.substringBeforeLast('/',"");folder=if(parent.isEmpty())newName.trim() else "$parent/${newName.trim()}"}
                } else {
                    val existingGroup = key.isNotEmpty()
                    val child = newName.trim()
                    key = api.createDownloadDirectory(id, child, key.ifEmpty { null }, folder)
                    if (existingGroup) {
                        collapsed = false
                        folder = if (folder.isEmpty()) child else "$folder/$child"
                    }
                }
                clearSelection()
                editing = null; preview = null; refresh()
            }
            catch (e: Exception) { preview = null; error = message(e) }
            finally { setBusy(false) }
        }
    }
    fun move() {
        if (busy || loading || !isOwner || !selecting || target == key || target.isEmpty() ||
            groups.orEmpty().none { it.key == target } || selected.size !in 1..500 ||
            !files.mapTo(hashSetOf()) { it.id }.containsAll(selected)) return
        val ids = selected
        val destination = target
        busy = true; moving = true; error = null; moveError = null
        scope.launch {
            try { api.moveToDownloadFolder(id, destination, ids); clearSelection(); refresh() }
            catch (e: Exception) {
                moveError = message(e)
                target = ""
                refresh()
            }
            finally { moving = false; setBusy(false) }
        }
    }
    fun editName(mode: String, name: String = "") {
        flattening = false; editing = mode; newName = name; preview = null
    }
    fun more() {
        val next = cursor ?: return
        if (busy || loading) return
        busy = true
        moreError = null
        val current = generation
        val nextRequest = request(next)
        scope.launch {
            try {
                val page = api.items(nextRequest)
                if (current == generation && nextRequest == request(cursor)) {
                    files = (files + page.items).distinctBy { it.id }
                    cursor = page.nextCursor
                    pages++
                }
            } catch (e: Exception) {
                if (current == generation && nextRequest == request(cursor)) moreError = message(e)
            } finally { setBusy(false) }
        }
    }
    val folderActions = buildList<Pair<String, () -> Unit>> {
        if (group != null) {
            add((if (collapsed) "Show subfolders" else "Collapse subfolders") to {
                requestChange("Changing the folder view") {
                    clearSelection(); collapsed = !collapsed; folder = ""; loading = true
                }
            })
            if (isOwner) add((if (selecting) "Done selecting" else "Select videos") to {
                if (selecting) requestChange("Leaving selection mode", change = ::clearSelection)
                else { flattening = false; selecting = true }
            })
        }
        if (isOwner && (key.isEmpty() || group != null)) {
            add((if (group == null) "New folder…" else "New subfolder…") to { editName("create") })
            if (group != null) {
                add("Rename folder…" to { editName("rename", folder.substringAfterLast('/').ifEmpty { group.name }) })
                add("Flatten files…" to {
                    requestChange("Opening Flatten files") { clearSelection(); flattening = true }
                })
            }
        }
        add((if (isOwner) "Organize files" else "Browse files") to onFiles)
        if (!loading && loadError == null) add("Refresh folders" to { refresh() })
    }
    val gutter = Modifier.padding(vertical = Popcorn.spacing.s)
    val showSelection = isOwner && selecting && key.isNotEmpty()
    PageWithTopBar(scrolling = !showSelection, header = {
        PageTopBar(title = folder.substringAfterLast('/').ifEmpty { group?.name ?: name }, onBack = if (busy) null else ::up,
            actions = {
                if (!busy) VideoLibraryMenu(view, { next ->
                    if (next != view || initialKey.isNotEmpty()) requestChange("Changing the library view") {
                        clearSelection()
                        onView(next)
                    }
                }, folderActions)
            })
    }) { top ->
        val results: LazyGridScope.() -> Unit = {
            // A new scope gets a fresh editor, without carrying over focus or IME composition.
            item("view:$id:$key", span = { GridItemSpan(maxLineSpan) }) {
                Column(gutter, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment = Alignment.CenterVertically) {
                        SearchField(
                            value = pending?.draft ?: query,
                            onValueChange = ::changeQuery,
                            label = if (key.isEmpty()) "Find a download folder" else "Search this folder",
                            enabled = !busy,
                            modifier = Modifier.weight(1f),
                        )
                        Box {
                            val options = listOf("title" to "Name", "added" to "Recently added", "size" to "Largest first")
                            val current = options.first { it.first == sort }.second
                            FileFilterButton(
                                label = if (LocalDensity.current.fontScale > 1.3f) "Sort" else current,
                                active = sort != "title", enabled = !busy,
                                modifier = Modifier.widthIn(max = 164.dp).semantics {
                                    contentDescription = if (key.isEmpty()) "Sort folders" else "Sort videos"
                                    stateDescription = current
                                },
                            ) { sortMenu = true }
                            DropdownMenu(sortMenu, { sortMenu = false }, shape = Popcorn.shapes.panel, containerColor = Popcorn.colors.surface) {
                                options.forEach { (value, label) ->
                                    PopcornChoiceMenuItem(label, sort == value) {
                                        if (sort != value) { sort = value; loading = true }
                                        sortMenu = false
                                    }
                                }
                            }
                        }
                    }
                    if (group != null) {
                        if(folder.isNotEmpty()) FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            QuietButton(group.name, { changeFolder("") }, enabled = !busy)
                            val parts = folder.split('/')
                            parts.forEachIndexed { index, part ->
                                val path = parts.take(index + 1).joinToString("/")
                                QuietButton(part, { changeFolder(path) }, enabled = !busy && index < parts.lastIndex)
                            }
                        }
                    }
                    if (isOwner && group != null && flattening) {
                        FlattenDownloadFiles(id, key, api, onMoved = ::refresh, onBusy = ::setBusy, onClose = { flattening = false })
                    }
                    if (editing == null) error?.let { Text(it, color = Popcorn.colors.error, style = Popcorn.type.body) }
                    loadError?.let {
                        Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = Popcorn.colors.error, style = Popcorn.type.body)
                        SecondaryButton("Refresh folders", { if (!busy && !loading) refresh() }, enabled = !busy && !loading)
                    }
                }
            }
            if (loading) item("loading", span = { GridItemSpan(maxLineSpan) }) { Text("Loading folders…", modifier = gutter, color = Popcorn.colors.textMuted) }
            else if (key.isEmpty()) {
                val visible = groups.orEmpty().filter { it.name.contains(query, ignoreCase = true) }.let { values -> when (sort) { "size" -> values.sortedByDescending { it.size }; "added" -> values.sortedByDescending { it.addedAt }; else -> values.sortedBy { it.name.lowercase() } } }
                items(visible, key = { it.key }, span = { GridItemSpan(maxLineSpan) }) { folder ->
                    Column {
                        ListRow(folder.name, horizontalPadding = 0.dp, supporting = folderSummary(folder.itemCount, folder.size), onClick = if (busy) null else ({ key = folder.key }), leading = { LucideIcon(PopcornIcons.Folder, null) })
                        RowDivider(inset = false)
                    }
                }
                if (visible.isEmpty() && loadError == null) item("empty", span = { GridItemSpan(maxLineSpan) }) { Text("No download folders match. New downloads appear here after import.", modifier = gutter, color = Popcorn.colors.textMuted) }
            } else {
                if(!collapsed) items(tree?.folders.orEmpty(),key={"folder:${it.folder}"},span={GridItemSpan(maxLineSpan)}) { child ->
                    Column {
                        ListRow(child.name, horizontalPadding = 0.dp, supporting = folderSummary(child.itemCount, child.size),
                            onClick = if (busy) null else ({ changeFolder(child.folder) }), leading = { LucideIcon(PopcornIcons.Folder, null) })
                        RowDivider(inset = false)
                    }
                }
                items(files, key = { it.id }) { item ->
                    Column {
                        if (isOwner && selecting) CheckRow("Select ${item.title}", item.id in selected, { selected = if (item.id in selected) selected - item.id else selected + item.id }, enabled = !busy && (selected.size < 500 || item.id in selected))
                        MediaTile(item.title, services.format.tileLine(item), pictures.thumb(item, large = true), TileShape.Frame, com.thekozugroup.popcornstash.ui.icons.LibraryIcons.glyph("clapperboard"), { if (!busy) onOpen(item) }, progress = services.format.watchedFraction(item.progress))
                    }
                }
                if (files.isEmpty() && loadError == null && error == null) item("empty", span = { GridItemSpan(maxLineSpan) }) { Text(if (query.isBlank()) if(collapsed) "This download folder has no videos yet." else "Open a subfolder or choose Collapse subfolders in Library view." else "No videos match your search.", modifier = gutter, color = Popcorn.colors.textMuted) }
                if (cursor != null) item("more", span = { GridItemSpan(maxLineSpan) }) {
                    Column(gutter, verticalArrangement = Arrangement.spacedBy(Popcorn.spacing.xs)) {
                        moreError?.let {
                            Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = Popcorn.colors.error, style = Popcorn.type.body)
                        }
                        SecondaryButton(if (moreError == null) "Load more videos" else "Retry loading videos", ::more, enabled = !busy)
                    }
                }
            }
        }
        Column {
            if (showSelection) {
                val destinations = groups.orEmpty().filter { it.key != key }
                val destination = destinations.firstOrNull { it.key == target }
                val ready = !busy && !loading && loadError == null
                Column(Modifier.padding(horizontal = Popcorn.spacing.gutter)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("${selected.size} selected", Modifier.align(Alignment.CenterVertically), style = Popcorn.type.metadata, color = Popcorn.colors.textMuted)
                        QuietButton("Select shown", { selected = files.map { it.id } }, enabled = ready && files.size in 1..500)
                        QuietButton("Clear", { selected = emptyList(); target = "" }, enabled = !busy && selected.isNotEmpty())
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box {
                            FileFilterButton(destination?.name ?: "Move to folder", active = destination != null,
                                enabled = ready && destinations.isNotEmpty(), maxLines = 2) { targetMenu = true }
                            DropdownMenu(targetMenu, { targetMenu = false }, shape = Popcorn.shapes.panel, containerColor = Popcorn.colors.surface) {
                                destinations.forEach { dest ->
                                    PopcornChoiceMenuItem(dest.name, target == dest.key) { target = dest.key; targetMenu = false }
                                }
                            }
                        }
                        PrimaryButton("Move selected", ::move, busy = moving,
                            enabled = ready && destination != null && files.isNotEmpty() && selected.size in 1..500)
                    }
                    if (ready && destinations.isEmpty()) Text("Create another folder to move videos.", style = Popcorn.type.metadata, color = Popcorn.colors.textMuted)
                    moveError?.let { Text(it, color = Popcorn.colors.error, style = Popcorn.type.body) }
                }
            }
            LazyVerticalGrid(
                modifier = Modifier.testTag("folder results"),
                // Measuring a short placeholder would clamp a saved result position to the top.
                state = when {
                    loading || loadError != null -> remember { LazyGridState() }
                    key.isEmpty() -> folderGrid
                    else -> videoGrid
                },
                columns = GridCells.Adaptive(180.dp),
                contentPadding = PaddingValues(top = top, start = Popcorn.spacing.gutter, end = Popcorn.spacing.gutter, bottom = bottomClearance),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = results,
            )
        }
    }
    pending?.let { ClearSelectionDialog(it, services.format.count(selected.size.toLong(), "video")) { pending = null } }
    if (editing != null) ConfirmDialog(
        title = if (editing == "create") "New folder" else "Rename folder",
        confirm = when {
            editing == "create" -> "Create folder"
            preview == null -> "Preview rename"
            else -> "Rename on your server"
        },
        onConfirm = ::saveName,
        onDismiss = { if (!busy) editing = null },
        enabled = !busy,
        confirmEnabled = newName.isNotBlank() && !loading && !busy && preview?.blocked.orEmpty().isEmpty(),
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if(editing=="rename") "Renames the actual folder on your server, including subfolders and other files. Video details and watch history stay with each video." else "Creates a folder on your server inside this location.", style = Popcorn.type.metadata)
            if (selected.isNotEmpty()) Text("Saving this change clears your video selection.", style = Popcorn.type.metadata)
            preview?.let { value ->
                Text("From: ${value.from}",style=Popcorn.type.metadata)
                Text("To: ${value.to}",style=Popcorn.type.metadata)
                val files = services.format.count(value.fileCount.toLong(), "file")
                val folders = services.format.count(value.folderCount.toLong(), "folder")
                Text("$files in $folders", style = Popcorn.type.metadata)
                value.blocked.forEach{Text(it,color=Popcorn.colors.error,style=Popcorn.type.metadata)}
            }
            TextField(newName, { newName = it;preview=null }, label = { Text("Folder name") }, singleLine = true, enabled = !busy, colors = popcornFieldColors(), shape = Popcorn.shapes.control)
            error?.let { Text(it, color = Popcorn.colors.error) }
        }
    }
}
