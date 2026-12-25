package com.thekozugroup.popcornstash.feature.downloads

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.SegmentedButton
import com.thekozugroup.popcornstash.ui.components.choiceSegmentColors
import com.thekozugroup.popcornstash.ui.components.ChoiceSegmentMark
import com.thekozugroup.popcornstash.ui.components.ChoiceSegments
import com.thekozugroup.popcornstash.ui.components.choiceSegmentTarget
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.imePadding
import com.thekozugroup.popcornstash.data.api.TorrentFileKind
import com.thekozugroup.popcornstash.data.api.TorrentFile
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.thekozugroup.popcornstash.feature.settings.CheckRow
import com.thekozugroup.popcornstash.feature.settings.FieldError
import com.thekozugroup.popcornstash.ui.components.PrimaryButton
import com.thekozugroup.popcornstash.ui.components.QuietButton
import com.thekozugroup.popcornstash.ui.components.SearchField
import com.thekozugroup.popcornstash.ui.components.SecondaryButton
import com.thekozugroup.popcornstash.ui.components.ConfirmDialog
import com.thekozugroup.popcornstash.ui.components.actionFocus
import com.thekozugroup.popcornstash.ui.theme.Popcorn

@Composable
internal fun TorrentFilesDialog(controller: TorrentFilesController) {
    val state by controller.state.collectAsStateWithLifecycle()
    state?.let { manifest ->
        TorrentFilesSheet(
            manifest, onToggle = controller::toggle, onSave = controller::submit,
            onCancel = controller::close, onRetry = controller::refresh, onDraft = controller::draft,
            onReopen = { controller.open(manifest.download) },
            onType = controller::type, onFilter = controller::filter,
            onDiscardFilterChanges = controller::discardFilterChanges,
            onFinish = controller::finishCompleted, onSkip = { controller.skipFile(manifest.download.id, it) },
        )
    }
}

/** A bounded, lazy list keeps large torrents usable and the confirmation action visible. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TorrentFilesSheet(
    state: TorrentFilesState,
    onToggle: (Int) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onDraft: (TorrentRuleDraft) -> Unit = {},
    onType: (TorrentFileKind) -> Unit = {},
    onFilter: () -> Set<Int>? = { null },
    onFinish: (FinishFilesPlan) -> Unit = {},
    onSkip: (TorrentFile) -> Unit = {},
    onReopen: () -> Unit = onCancel,
    onDiscardFilterChanges: (() -> Unit)? = null,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val refresh by rememberUpdatedState(onRetry)
    var confirmDiscard by rememberSaveable(state.download.id, state.hasDraft) { mutableStateOf(false) }
    // Scrim taps can hide the sheet before onDismissRequest. Keep it visible behind the dialog.
    val canDismiss by rememberUpdatedState<() -> Boolean> {
        if (!state.busy && state.hasDraft) confirmDiscard = true
        !state.busy && !state.hasDraft
    }
    val requestClose: () -> Unit = { if (canDismiss()) onCancel() }
    val poll = !state.busy && state.error == null && (!state.ready || (!state.reviewRequired && state.hasFileProgress))
    LaunchedEffect(state.download.id, lifecycle, poll) {
        if (poll) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                delay(5_000)
                refresh()
            }
        }
    }
    ModalBottomSheet(
        onDismissRequest = requestClose,
        // Give the file list the entire vertical gesture, including the fling at its edges.
        sheetGesturesEnabled = false,
        dragHandle = null,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { it != SheetValue.Hidden || canDismiss() }),
        containerColor = Popcorn.colors.surface,
        contentColor = Popcorn.colors.text,
        shape = Popcorn.shapes.sheet,
        scrimColor = Popcorn.colors.stage.copy(alpha = 0.4f),
    ) {
        TorrentFilesContent(
            state, onToggle, onSave, requestClose, onRetry,
            modifier = Modifier.onPreviewKeyEvent {
                if (it.key != Key.Escape) return@onPreviewKeyEvent false
                if (it.type == KeyEventType.KeyUp) requestClose()
                true
            }.semantics {
                if (!state.busy) dismiss { requestClose(); true }
            },
            onDraft = onDraft, onType = onType, onFilter = onFilter, onFinish = onFinish, onSkip = onSkip, onReopen = onReopen,
            onDiscardFilterChanges = onDiscardFilterChanges,
        )
    }
    if (confirmDiscard && state.hasDraft && !state.busy) {
        ConfirmDialog(
            title = "Discard changes?",
            text = "Your selection and filters won’t be saved.",
            confirm = "Discard",
            onConfirm = { confirmDiscard = false; onCancel() },
            onDismiss = { confirmDiscard = false },
            destructive = true,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TorrentFilesContent(
    state: TorrentFilesState,
    onToggle: (Int) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    onDraft: (TorrentRuleDraft) -> Unit = {},
    onType: (TorrentFileKind) -> Unit = {},
    onFilter: () -> Set<Int>? = { null },
    onFinish: (FinishFilesPlan) -> Unit = {},
    onSkip: (TorrentFile) -> Unit = {},
    onReopen: () -> Unit = onCancel,
    onDiscardFilterChanges: (() -> Unit)? = null,
) {
    val window = LocalWindowInfo.current.containerSize
    val compact = with(LocalDensity.current) {
        fontScale > 1.3f || window.width.toDp() < 380.dp * fontScale.coerceAtLeast(1f) || window.height.toDp() < 720.dp
    }
    val maxHeight = with(LocalDensity.current) { (window.height * if (compact) 0.95f else 0.85f).toDp() }
    val short = with(LocalDensity.current) {
        maxHeight - maxOf(WindowInsets.ime.getBottom(this), WindowInsets.navigationBars.getBottom(this)).toDp() < 380.dp
    }
    var search by rememberSaveable(state.download.id, state.reviewRequired) { mutableStateOf("") }
    var editing by rememberSaveable(state.download.id, state.reviewRequired) { mutableStateOf<Boolean?>(null) }
    var nameFiltersOverride by rememberSaveable(state.download.id, state.reviewRequired) { mutableStateOf<Boolean?>(null) }
    val showNameFilters = nameFiltersOverride ?: (state.draft.include.isNotBlank() || state.draft.exclude.isNotBlank())
    val hasProgress = state.hasFileProgress && !state.reviewRequired
    val managing = hasProgress && !(editing ?: state.hasDraft) && !(state.requiresReopen && state.hasDraft)
    val pending = when (state.operation) {
        TorrentFilesOperation.Skip -> "Skipping file…"
        TorrentFilesOperation.Finish -> "Finishing completed files…"
        else -> null
    }
    var confirmFiles by remember(state.download.id) { mutableStateOf<FinishFilesPlan?>(null) }
    var skipFile by remember(state.download.id) { mutableStateOf<TorrentFile?>(null) }
    LaunchedEffect(state.finishPlan) {
        if (confirmFiles?.stillAppliesTo(state.finishPlan) == false) confirmFiles = null
    }
    confirmFiles?.takeIf { it.stillAppliesTo(state.finishPlan) }?.let { plan ->
        ConfirmDialog(
            title = "Finish completed files?",
            confirm = "Finish completed",
            onConfirm = { confirmFiles = null; onFinish(plan) },
            onDismiss = { confirmFiles = null },
            destructive = true,
        ) {
            val total = plan.selected.size
            val count = if (total == 1) "1 selected file" else "$total selected files"
            val complete = plan.completed.size
            Text("$complete of $count verified. Skipped and unfinished files will be discarded. Downloading and sharing stop. The server sorts only verified, complete files.",
                modifier = Modifier.verticalScroll(rememberScrollState()))
        }
    }
    skipFile?.let { file ->
        val canSkip = state.canSkip(file)
        ConfirmDialog(
            title = "Skip this file?",
            confirm = "Skip file",
            onConfirm = { skipFile = null; if (canSkip) onSkip(file) },
            onDismiss = { skipFile = null },
            confirmEnabled = canSkip,
            destructive = true,
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Popcorn.spacing.s)) {
                Text(if (canSkip) "This file won’t finish downloading or be imported. Other choices stay the same."
                     else "The selection changed. Cancel and review the latest files.")
                Text(file.path, style = Popcorn.type.item, color = Popcorn.colors.text)
            }
        }
    }
    Column(
        modifier.fillMaxWidth()
            .heightIn(max = maxHeight)
            .windowInsetsPadding(WindowInsets.navigationBars).imePadding()
            .padding(horizontal = Popcorn.spacing.gutter, vertical = if (short) Popcorn.spacing.xs else Popcorn.spacing.m)
            .testTag("torrent files"),
    ) {
        val hasFiles = state.ready && !state.loading && state.files.isNotEmpty()
        // Show the server selection while monitoring, keeping unsaved choices in the editor.
        val selected = if (managing) state.expectedSelected else state.selected
        val bytes = remember(state.files, selected) {
            state.files.sumOf { if (it.index in selected) it.size else 0L }
        }
        val selection: @Composable () -> Unit = {
            Spacer(Modifier.height(Popcorn.spacing.xs))
            if (short) {
                Text("${formatBytes(bytes)} selected", style = Popcorn.type.metadata, color = Popcorn.colors.textMuted)
            } else {
                val count = if (compact) "${selected.size}/${state.files.size}" else "${selected.size} of ${state.files.size}"
                Text("$count selected · ${formatBytes(bytes)}", style = Popcorn.type.action.copy(fontFeatureSettings = "tnum"),
                    color = Popcorn.colors.text, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            if (!managing && !state.requiresReopen && state.filterError == null) {
                if (state.filtersPending) {
                    val hint = if (onDiscardFilterChanges == null) "Tap Filter to update selection." else "Choose Filter or discard changes."
                    Text(hint, style = Popcorn.type.metadata, color = Popcorn.colors.textMuted)
                } else if (state.selected.isEmpty()) FieldError("Select at least one file.")
            }
        }
        val visible = remember(state.files, search) {
            if (search.isEmpty()) state.files else state.files.filter { it.path.contains(search, ignoreCase = true) }
        }
        val listState = key(state.download.id, state.reviewRequired) { rememberLazyListState() }
        val focus = LocalFocusManager.current
        val input = LocalInputModeManager.current
        val reopenFocus = remember { FocusRequester() }
        var destination by remember(state.download.id, state.reviewRequired, search, managing, state.canEdit) {
            mutableStateOf<FilterDestination?>(null)
        }
        LaunchedEffect(state.error, state.requiresReopen) {
            if (state.requiresReopen) {
                if (input.inputMode == InputMode.Keyboard) reopenFocus.requestFocus() else focus.clearFocus()
            }
            if (state.error != null) listState.scrollToItem(0)
        }
        LazyColumn(Modifier.weight(1f, fill = false).testTag("torrent file list"), state = listState) {
            item(key = "heading") {
                Text(if (state.reviewRequired) "Review torrent" else if (managing) "Torrent files" else "Choose files",
                    style = Popcorn.type.title, color = Popcorn.colors.text, modifier = Modifier.semantics { heading() })
                Text(state.download.name, style = Popcorn.type.item, color = Popcorn.colors.text,
                    maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                Spacer(Modifier.height(Popcorn.spacing.xs))
                when {
                    state.loading -> Column(verticalArrangement = Arrangement.spacedBy(Popcorn.spacing.s)) {
                        Text("Loading files…", style = Popcorn.type.metadata, color = Popcorn.colors.textMuted)
                        repeat(3) { Box(Modifier.fillMaxWidth().height(48.dp).background(Popcorn.colors.subtle, Popcorn.shapes.control)) }
                    }
                    !hasFiles && state.error == null && !state.needsRefresh -> {
                        Text(if (state.ready) "No files are available to choose." else "Fetching torrent details. Waiting for a peer to share the file list.",
                            style = Popcorn.type.body, color = Popcorn.colors.textMuted)
                        QuietButton("Check again", onClick = onRetry, enabled = !state.refreshing)
                    }
                }
                FieldError(state.error)
                if (!state.requiresReopen && (state.error != null || state.needsRefresh) && !state.loading && !state.refreshing) {
                    QuietButton("Refresh files", onClick = onRetry, enabled = !state.busy)
                }
            }
            if (hasFiles) {
                item(key = "filters") {
                    if (!state.reviewRequired && !state.requiresReopen) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(Popcorn.spacing.s)) {
                            if (hasProgress) {
                                val label = when {
                                    !managing -> "Back to progress"
                                    state.hasDraft -> "Resume editing"
                                    else -> "Edit selection"
                                }
                                QuietButton(label, enabled = !state.busy, onClick = {
                                    if (input.inputMode != InputMode.Keyboard) focus.clearFocus()
                                    editing = managing
                                    listState.requestScrollToItem(0)
                                })
                            }
                            if (state.refreshing || (state.error == null && !state.needsRefresh)) {
                                QuietButton(if (state.refreshing) "Refreshing…" else "Refresh", onClick = onRetry, enabled = !state.busy && !state.refreshing)
                            }
                            if (managing) state.finishPlan?.let { plan ->
                                QuietButton("Finish completed", onClick = { confirmFiles = plan })
                            }
                        }
                    }
                    if (!managing) {
                        TorrentRules(state, compact, showNameFilters, { nameFiltersOverride = !showNameFilters },
                            onDraft, onType, onDiscardFilterChanges) {
                            val matches = onFilter() ?: return@TorrentRules
                            // Heading, rules, search (with the inline summary on short screens), then files.
                            val first = visible.indexOfFirst { it.index in matches }
                            if (input.inputMode == InputMode.Keyboard) {
                                // Empty results still need a place to continue editing the selection.
                                val target = first.coerceAtLeast(0)
                                destination = FilterDestination(visible.getOrNull(target)?.index)
                                listState.requestScrollToItem(if (visible.isEmpty()) 2 else 3 + target)
                            } else {
                                focus.clearFocus()
                                val unchanged = !state.reviewRequired && matches == state.expectedSelected
                                listState.requestScrollToItem(if (unchanged || first <= 0) 2 else 3 + first)
                            }
                        }
                    }
                }
                item(key = "find") {
                    if (!managing && state.selectionUnchanged && !state.requiresReopen) {
                        Text("Selection unchanged", style = Popcorn.type.metadata, color = Popcorn.colors.textMuted,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                        if (onDiscardFilterChanges != null) {
                            QuietButton("Reset filters", onClick = onDiscardFilterChanges, enabled = state.canEdit)
                        }
                    }
                    // Keep file indices stable while the keyboard opens or closes.
                    if (short && pending == null) selection()
                    Spacer(Modifier.height(Popcorn.spacing.xs))
                    SearchField(search, { search = it }, "Find files", enabled = !state.busy,
                        modifier = Modifier.afterFilter(destination != null && destination?.index == null) { destination = null })
                    if (visible.isEmpty()) Text("No matching files.", style = Popcorn.type.body, color = Popcorn.colors.textMuted)
                }
                items(visible, key = { it.index }, contentType = { managing }) { file ->
                    if (managing) {
                        TorrentFileProgressRow(file, canSkip = state.canSkip(file.index), onSkip = { skipFile = file })
                    } else CheckRow(
                        label = breakableName(file.path),
                        checked = file.index in state.selected,
                        onToggle = { onToggle(file.index) },
                        description = if (state.reviewRequired) "${file.kind.label} · ${formatBytes(file.size)}"
                            else file.transferDescription(file.index in state.selected),
                        enabled = state.canEdit,
                        modifier = Modifier.testTag("torrent file ${file.index}")
                            .afterFilter(destination?.index == file.index) { destination = null },
                    )
                }
            }
        }
        if (pending != null) {
            Text(pending, style = Popcorn.type.action, color = Popcorn.colors.text,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        } else if (hasFiles && !short) selection()
        Spacer(Modifier.height(if (compact) Popcorn.spacing.xs else Popcorn.spacing.m))
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Popcorn.spacing.xs, Alignment.End)) {
            if (short && hasFiles && pending == null) {
                Text("${selected.size}/${state.files.size}", style = Popcorn.type.action.copy(fontFeatureSettings = "tnum"),
                    color = Popcorn.colors.text, modifier = Modifier.weight(1f).align(Alignment.CenterVertically).clearAndSetSemantics {
                        contentDescription = "${selected.size} of ${state.files.size} selected"
                        liveRegion = LiveRegionMode.Polite
                    })
            }
            val action = if (short) Modifier else Modifier.fillMaxWidth()
            if (state.requiresReopen) {
                val label = if (state.hasDraft) "Discard and reopen" else "Reopen files"
                PrimaryButton(label, onClick = onReopen, modifier = action.focusRequester(reopenFocus))
            } else if (!managing) {
                PrimaryButton(if (state.reviewRequired) "Start download" else "Save", onClick = onSave, enabled = state.canSave, busy = state.busy, modifier = action)
            }
            QuietButton(if (managing || state.requiresReopen) "Close" else "Cancel", onClick = onCancel, enabled = !state.busy, modifier = action)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TorrentRules(
    state: TorrentFilesState,
    compact: Boolean,
    expanded: Boolean,
    onExpand: () -> Unit,
    onDraft: (TorrentRuleDraft) -> Unit,
    onType: (TorrentFileKind) -> Unit,
    onDiscardFilterChanges: (() -> Unit)?,
    onFilter: () -> Unit,
) {
    val draft = state.draft
    val enabled = state.canEdit
    val unit = if (draft.gigabytes) "GB" else "MB"
    val space = Popcorn.spacing
    Column(verticalArrangement = Arrangement.spacedBy(space.xs)) {
        if (!compact || expanded) {
            Column(Modifier.fillMaxWidth().background(Popcorn.colors.subtle, Popcorn.shapes.panel)
                .padding(horizontal = space.s, vertical = space.xs)) {
                Text("Match file types", style = Popcorn.type.action, color = Popcorn.colors.text,
                    modifier = Modifier.semantics { heading() })
                TorrentFileKind.entries.chunked(if (compact) 1 else 2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(space.s)) {
                        pair.forEach { kind ->
                            CheckRow(kind.label, kind in state.types, onToggle = { onType(kind) },
                                enabled = enabled, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        ChoiceSegments {
            listOf("MB", "GB").forEach { label ->
                val selected = label == unit
                SegmentedButton(
                    selected = selected, onClick = { onDraft(draft.copy(gigabytes = label == "GB")) },
                    enabled = enabled, modifier = Modifier.choiceSegmentTarget(selected),
                    shape = Popcorn.shapes.control, colors = choiceSegmentColors(),
                    icon = { ChoiceSegmentMark(selected) }, label = { Text(label) },
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(space.s)) {
            Box(Modifier.weight(1f)) {
                RuleField(if (compact) "Min" else "Minimum ($unit)", draft.minimum,
                    { onDraft(draft.copy(minimum = it)) }, enabled, decimal = true)
            }
            Box(Modifier.weight(1f)) {
                RuleField(if (compact) "Max" else "Maximum ($unit)", draft.maximum,
                    { onDraft(draft.copy(maximum = it)) }, enabled, decimal = true)
            }
        }
        if (expanded) {
            RuleField("Name contains", draft.include, { onDraft(draft.copy(include = it)) }, enabled)
            RuleField("Name excludes", draft.exclude, { onDraft(draft.copy(exclude = it)) }, enabled)
            Text("Matches file and folder names. Use commas.", style = Popcorn.type.metadata, color = Popcorn.colors.textMuted)
        }
        if (state.types.isNotEmpty()) Text("Filter replaces manual choices.", style = Popcorn.type.metadata, color = Popcorn.colors.textMuted)
        FieldError(state.filterError)
        val scope = when {
            state.types.isEmpty() -> "No file types selected. Filter will clear all choices."
            TorrentFileKind.entries.all { it in state.types } -> "All file types"
            else -> state.types.joinToString(", ", prefix = "Types · ") { it.label }
        }
        if (state.types.isEmpty()) {
            Text(scope, style = Popcorn.type.metadata, color = Popcorn.colors.warning,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        } else if (compact) Text(scope, style = Popcorn.type.metadata, color = Popcorn.colors.text)
        val names = buildList {
            val included = draft.include.split(',').count { it.isNotBlank() }
            val excluded = draft.exclude.split(',').count { it.isNotBlank() }
            if (included > 0) add("$included included")
            if (excluded > 0) add("$excluded excluded")
        }.joinToString(", ")
        val nameScope = if (names.isEmpty()) "" else "Names · $names"
        if (nameScope.isNotEmpty() && (!expanded || compact)) {
            Text(nameScope, style = Popcorn.type.metadata, color = Popcorn.colors.text)
        }
        val filterFocus = remember { FocusRequester() }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            val toggle = if (compact) {
                if (expanded) "Hide rules" else "More rules"
            } else if (expanded) "Hide name filters" else "Name filters"
            QuietButton(toggle, onClick = onExpand, enabled = enabled)
            SecondaryButton("Filter", onClick = onFilter, enabled = enabled,
                modifier = Modifier.focusRequester(filterFocus).heightIn(min = space.minTouch).semantics {
                    stateDescription = if (nameScope.isEmpty()) scope else "$scope. $nameScope"
                })
        }
        if (state.filtersPending && !state.requiresReopen && onDiscardFilterChanges != null) {
            val focus = LocalFocusManager.current
            val input = LocalInputModeManager.current
            QuietButton("Discard filter changes", enabled = enabled, onClick = {
                if (input.inputMode == InputMode.Keyboard) filterFocus.requestFocus() else focus.clearFocus()
                onDiscardFilterChanges()
            })
        }
    }
}

// A null index targets Find files when the current search hides every row.
private data class FilterDestination(val index: Int?)

/** Ask for focus after the lazy list composes the destination, including offscreen matches. */
@Composable
private fun Modifier.afterFilter(requested: Boolean, onDone: () -> Unit): Modifier {
    val requester = remember { FocusRequester() }
    if (requested) LaunchedEffect(requester) {
        requester.requestFocus()
        onDone()
    }
    return focusRequester(requester)
}

@Composable
private fun TorrentFileProgressRow(file: TorrentFile, canSkip: Boolean, onSkip: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = Popcorn.spacing.s),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Popcorn.spacing.s),
    ) {
        var expanded by remember(file.path) { mutableStateOf(false) }
        var clipped by remember(file.path) { mutableStateOf(false) }
        val details = if (clipped || expanded) {
            Modifier.heightIn(min = Popcorn.spacing.minTouch).actionFocus().clickable(role = Role.Button) { expanded = !expanded }
        } else Modifier.semantics(mergeDescendants = true) {}
        Column(Modifier.weight(1f).then(details), verticalArrangement = Arrangement.spacedBy(Popcorn.spacing.xxs)) {
            Text(file.path, maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis,
                style = Popcorn.type.item, color = Popcorn.colors.text,
                onTextLayout = { if (!expanded) clipped = it.hasVisualOverflow })
            if (clipped || expanded) Text(if (expanded) "Collapse path" else "Show full path",
                style = Popcorn.type.action, color = Popcorn.colors.text)
            Text(file.transferDescription(file.selected), style = Popcorn.type.metadata, color = Popcorn.colors.textMuted)
            if (file.selected && file.size > 0) {
                val verified = file.verifiedBytes?.takeIf { it in 1..file.size }
                if (verified != null) {
                    Spacer(Modifier.height(Popcorn.spacing.xxs))
                    Box(Modifier.clearAndSetSemantics { }) {
                        ThinProgress(verified.toDouble() / file.size, moving = true, label = "")
                    }
                }
            }
        }
        if (file.selected && file.isVerifiedIncomplete) QuietButton(
            "Skip", onClick = onSkip, enabled = canSkip,
            modifier = Modifier.semantics { contentDescription = "Skip ${file.path}" },
        )
    }
}

internal fun TorrentFile.transferDescription(wanted: Boolean): String {
    val status = when {
        !wanted && selected -> "Will skip"
        !wanted -> "Skipped"
        !selected -> "Will download"
        isVerifiedComplete -> "Complete"
        verifiedBytes == null || verifiedBytes !in 0..size -> "Progress unavailable"
        verifiedBytes == size -> "Verifying"
        verifiedBytes == 0L -> "Waiting"
        else -> "Incomplete"
    }
    val done = verifiedBytes?.takeIf { it in 0..size }
    val progress = when {
        done == null -> formatBytes(size)
        isVerifiedComplete -> "100% · ${formatBytes(size)}"
        done == size -> formatBytes(size)
        else -> "${formatPercent(done.toDouble() / size)} · ${formatBytesOf(done, size)}"
    }
    return "$status · $progress"
}
