package com.thekozugroup.popcornstash.feature.downloads

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.TextField
import com.thekozugroup.popcornstash.ui.components.popcornFieldColors
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.thekozugroup.popcornstash.data.api.Category
import com.thekozugroup.popcornstash.data.api.Download
import com.thekozugroup.popcornstash.data.api.Structure
import com.thekozugroup.popcornstash.ui.components.ChoiceSegmentMark
import com.thekozugroup.popcornstash.ui.components.ChoiceSegments
import com.thekozugroup.popcornstash.ui.components.choiceSegmentTarget
import com.thekozugroup.popcornstash.ui.components.ConfirmDialog
import com.thekozugroup.popcornstash.ui.components.choiceSegmentColors
import com.thekozugroup.popcornstash.ui.components.PrimaryButton
import com.thekozugroup.popcornstash.ui.components.QuietButton
import com.thekozugroup.popcornstash.ui.icons.LucideIcon
import com.thekozugroup.popcornstash.ui.icons.PopcornIcons
import com.thekozugroup.popcornstash.ui.theme.Popcorn

/** A Popcorn bottom sheet: `surface`, rounded top corners, the content clear of the keyboard and the navigation bar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsSheet(
    onDismiss: () -> Unit,
    tag: String,
    gesturesEnabled: Boolean = true,
    guardDismiss: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val requestClose by rememberUpdatedState(onDismiss)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = if (!guardDismiss) Modifier else Modifier.onPreviewKeyEvent {
            if (it.key != Key.Escape) return@onPreviewKeyEvent false
            if (it.type == KeyEventType.KeyUp) requestClose()
            true
        },
        sheetGesturesEnabled = gesturesEnabled,
        dragHandle = if (gesturesEnabled) ({ androidx.compose.material3.BottomSheetDefaults.DragHandle() }) else null,
        // A drag or scrim tap can hide the sheet before onDismissRequest. Keep the
        // editor mounted until the controller accepts the close, including after Back.
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { next ->
            if (guardDismiss && next == SheetValue.Hidden) {
                requestClose()
                false
            } else true
        }),
        containerColor = Popcorn.colors.surface,
        contentColor = Popcorn.colors.text,
        shape = Popcorn.shapes.sheet,
        scrimColor = Popcorn.colors.stage.copy(alpha = 0.4f),
    ) {
        SheetBody(tag, content)
    }
}

/** The sheet's content column, also drawn on its own by the screenshot tests. */
@Composable
fun SheetBody(tag: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(start = Popcorn.spacing.gutter, end = Popcorn.spacing.gutter, top = Popcorn.spacing.m, bottom = Popcorn.spacing.m)
            .testTag(tag),
        content = content,
    )
}

@Composable
private fun SheetTitle(text: String) {
    Text(
        text,
        style = Popcorn.type.title,
        color = Popcorn.colors.text,
        modifier = Modifier
            .padding(bottom = Popcorn.spacing.m)
            .semantics { heading() },
    )
}

// ------------------------------------------------------------- add a link ----

/**
 * "Add a link": one "Link or magnet" field (URL keyboard, filled from the clipboard when it
 * holds a link) and "Add" (android/DESIGN.md, Downloads). Under the field, what the link is
 * ("Magnet link. Downloads as a torrent, only through the VPN."), or why it cannot be added.
 */
@Composable
fun AddLinkContent(state: AddLinkState, viaVpn: Boolean, onText: (String) -> Unit, onAdd: () -> Unit, onCancel: () -> Unit, libraries: List<com.thekozugroup.popcornstash.data.api.Library> = emptyList(), onLibrary: (String?) -> Unit = {}, onFileType: (com.thekozugroup.popcornstash.data.api.TorrentFileKind) -> Unit = {}, onRules: (TorrentRuleDraft) -> Unit = {}) {
    SheetTitle("Add a link")
    val check = checkLink(state.text)
    val helper = when {
        state.error != null -> state.error
        check is LinkCheck.Ok -> {
            val what = describeLink(check.link, viaVpn)
            when {
                state.fromClipboard -> "From your clipboard. $what"
                check.extracted -> "Uses the first link in what you pasted. $what"
                else -> what
            }
        }
        else -> "A web link (http or https) or a magnet link."
    }
    TextField(
        value = state.text,
        onValueChange = onText,
        label = { Text("Link or magnet") },
        placeholder = { Text("https://… or magnet:?xt=…") },
        singleLine = true,
        enabled = !state.busy,
        isError = state.error != null,
        supportingText = { Text(helper, modifier = Modifier.semantics { if (state.error != null) liveRegion = LiveRegionMode.Polite }) },
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Uri,
            imeAction = ImeAction.Go,
            autoCorrectEnabled = false,
            capitalization = KeyboardCapitalization.None,
        ),
        keyboardActions = KeyboardActions(onGo = { onAdd() }),
        shape = Popcorn.shapes.control,
        colors = popcornFieldColors(),
        modifier = Modifier.fillMaxWidth().testTag("link field"),
    )
    if (check is LinkCheck.Ok && check.link.kind != LinkKind.Http) {
        Spacer(Modifier.height(Popcorn.spacing.s))
        Text("Fetch the file list, then choose filters and individual files before starting.", style = Popcorn.type.metadata, color = Popcorn.colors.textMuted)
    }
    Spacer(Modifier.height(Popcorn.spacing.l))
    com.thekozugroup.popcornstash.ui.components.DownloadDestinationPicker(libraries, state.libraryId, onLibrary, enabled = !state.busy)
    Spacer(Modifier.height(Popcorn.spacing.l))
    PrimaryButton(if (check is LinkCheck.Ok && check.link.kind != LinkKind.Http) "Review torrent" else "Add", onClick = onAdd, busy = state.busy, modifier = Modifier.fillMaxWidth())
    Spacer(Modifier.height(Popcorn.spacing.xxs))
    QuietButton("Cancel", onClick = onCancel, enabled = !state.busy, modifier = Modifier.fillMaxWidth())
}

@Composable
internal fun RuleField(label: String, value: String, onValue: (String) -> Unit, enabled: Boolean, decimal: Boolean = false) {
    TextField(value = value, onValueChange = onValue, label = { Text(label) },
        singleLine = true, enabled = enabled, shape = Popcorn.shapes.control, colors = popcornFieldColors(),
        keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Text),
        modifier = Modifier.fillMaxWidth().padding(bottom = Popcorn.spacing.s))
}

// ------------------------------------------------------------------ edit ----

/**
 * Edit where a waiting file goes: the same library picker, the details that library needs
 * (a title and year for a movie; show, season and episode for a series), and the live
 * preview "Will move to Kids", the one place that says the destination in words.
 */
@Composable
fun EditImportContent(
    row: ImportRow,
    edit: EditState,
    isOwner: Boolean,
    onForm: (MoveForm) -> Unit,
    onSubmit: () -> Unit,
    onCancel: () -> Unit,
) {
    val form = edit.form
    val target = row.choices.firstOrNull { it.key == form.targetKey }
    val category = target?.let { categoryAt(it, form) }
    SheetTitle("Where does it go?")
    Row(verticalAlignment = Alignment.CenterVertically) {
        MediaThumb(row.item.thumb, glyphForKind(row.item.kind), size = 40.dp)
        Spacer(Modifier.width(Popcorn.spacing.s))
        Text(
            breakableName(row.fileName),
            style = Popcorn.type.item,
            color = Popcorn.colors.text,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
    Spacer(Modifier.height(Popcorn.spacing.m))
    FieldLabel("Library")
    LibraryPicker(
        choices = row.choices,
        selected = target,
        onChoose = { onForm(form.copy(targetKey = it.key)) },
        enabled = !edit.busy,
        fileName = row.fileName,
        error = edit.errors[MoveField.Target] != null,
    )
    edit.errors[MoveField.Target]?.let { FieldError(it) }

    if (target?.library?.structure == Structure.OneOffs) {
        Spacer(Modifier.height(Popcorn.spacing.m))
        FieldLabel("What is this file?")
        KindChoice(selected = if (category == Category.HomeVideo) Category.HomeVideo else Category.Movie, enabled = !edit.busy) {
            onForm(form.copy(category = it))
        }
    }

    when (category) {
        Category.Movie -> {
            Spacer(Modifier.height(Popcorn.spacing.m))
            Row(horizontalArrangement = Arrangement.spacedBy(Popcorn.spacing.s)) {
                Field("Title", form.title, edit.errors[MoveField.Title], !edit.busy, modifier = Modifier.weight(2f), tag = "title field") {
                    onForm(form.copy(title = it))
                }
                Field("Year", form.year, edit.errors[MoveField.Year], !edit.busy, numeric = true, placeholder = "1995", modifier = Modifier.weight(1f), tag = "year field") {
                    onForm(form.copy(year = it))
                }
            }
        }
        Category.Episode -> {
            Spacer(Modifier.height(Popcorn.spacing.m))
            Field("Show", form.show, edit.errors[MoveField.Show], !edit.busy, tag = "show field") { onForm(form.copy(show = it)) }
            Spacer(Modifier.height(Popcorn.spacing.s))
            Row(horizontalArrangement = Arrangement.spacedBy(Popcorn.spacing.s)) {
                Field("Season", form.season, edit.errors[MoveField.Season], !edit.busy, numeric = true, placeholder = "1", modifier = Modifier.weight(1f)) {
                    onForm(form.copy(season = it))
                }
                Field("Episode", form.episode, edit.errors[MoveField.Episode], !edit.busy, numeric = true, modifier = Modifier.weight(1f), tag = "episode field") {
                    onForm(form.copy(episode = it))
                }
            }
        }
        else -> Unit
    }

    Spacer(Modifier.height(Popcorn.spacing.m))
    Preview(target?.let { previewMove(it, form, row.item, showFolder = isOwner) }, edit.errors)
    if (edit.error != null) {
        Spacer(Modifier.height(Popcorn.spacing.s))
        Text(
            edit.error,
            style = Popcorn.type.body,
            color = Popcorn.colors.error,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
    Spacer(Modifier.height(Popcorn.spacing.l))
    PrimaryButton("Move it there", onClick = onSubmit, busy = edit.busy, modifier = Modifier.fillMaxWidth())
    Spacer(Modifier.height(Popcorn.spacing.xxs))
    QuietButton("Cancel", onClick = onCancel, enabled = !edit.busy, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun FieldLabel(text: String) {
    Text(text, style = Popcorn.type.action, color = Popcorn.colors.text, modifier = Modifier.padding(bottom = Popcorn.spacing.xs))
}

@Composable
private fun FieldError(text: String) {
    Text(
        text,
        style = Popcorn.type.metadata,
        color = Popcorn.colors.error,
        modifier = Modifier
            .padding(top = Popcorn.spacing.xxs)
            .semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun Field(
    label: String,
    value: String,
    error: String?,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    numeric: Boolean = false,
    placeholder: String? = null,
    tag: String? = null,
    onChange: (String) -> Unit,
) {
    TextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it) } },
        singleLine = true,
        enabled = enabled,
        isError = error != null,
        supportingText = error?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(
            keyboardType = if (numeric) KeyboardType.Number else KeyboardType.Text,
            capitalization = if (numeric) KeyboardCapitalization.None else KeyboardCapitalization.Words,
            imeAction = ImeAction.Next,
        ),
        shape = Popcorn.shapes.control,
        colors = popcornFieldColors(),
        modifier = modifier.fillMaxWidth().then(if (tag != null) Modifier.testTag(tag) else Modifier),
    )
}

/** "A movie" or "A camera video", inside a One-offs library. */
@Composable
private fun KindChoice(selected: Category, enabled: Boolean, onSelect: (Category) -> Unit) {
    val options = listOf(Category.Movie to "A movie", Category.HomeVideo to "A camera video")
    ChoiceSegments {
        options.forEach { (category, label) ->
            SegmentedButton(
                selected = selected == category,
                modifier = Modifier.choiceSegmentTarget(selected == category),
                onClick = { onSelect(category) },
                enabled = enabled,
                shape = Popcorn.shapes.control,
                colors = choiceSegmentColors(),
                icon = { ChoiceSegmentMark(selected == category) },
                label = { Text(label, style = Popcorn.type.item) },
            )
        }
    }
}

/**
 * The live preview: "Will move to Kids", the folder for owners, and the new
 * name or what is missing (unless the field that is missing already says so under it).
 */
@Composable
private fun Preview(preview: MovePreview?, errors: Map<MoveField, String>) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(Popcorn.colors.subtle, Popcorn.shapes.panel)
            .padding(Popcorn.spacing.m)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
            .testTag("move preview"),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            LucideIcon(PopcornIcons.Folder, contentDescription = null, tint = Popcorn.colors.textMuted, size = 18.dp, modifier = Modifier.padding(top = 2.dp))
            Spacer(Modifier.width(Popcorn.spacing.xs))
            Column(verticalArrangement = Arrangement.spacedBy(Popcorn.spacing.xxs)) {
                Text(preview?.title ?: "Choose where it goes", style = Popcorn.type.item, color = Popcorn.colors.text)
                preview?.folder?.let { Text(it, style = Popcorn.type.metadata, color = Popcorn.colors.textMuted) }
                val last = if (preview?.hint != null) preview.hintBeside(errors) else preview?.fileName?.let { "Renamed to $it" }
                last?.let { Text(it, style = Popcorn.type.metadata, color = Popcorn.colors.textMuted) }
            }
        }
    }
}

// --------------------------------------------------------------- dialogs ----

/** "Remove this download?" with what happens to its files; Remove is destructive. */
@Composable
fun RemoveDownloadDialog(download: Download, busy: Boolean, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    ConfirmDialog(
        title = "Remove this download?",
        confirm = if (busy) "Removing" else "Remove",
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        destructive = true,
        enabled = !busy,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(removeExplanation(download), style = Popcorn.type.body, color = Popcorn.colors.text)
            Spacer(Modifier.height(Popcorn.spacing.xs))
            Text(breakableName(download.name), style = Popcorn.type.metadata, color = Popcorn.colors.textMuted)
        }
    }
}

/** "Accept all 4 suggestions?", then "Moving 2 of 4". */
@Composable
fun AcceptAllDialog(state: AcceptAllState, ready: List<ImportRow>, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    ConfirmDialog(
        title = "Accept all ${state.total} suggestions?",
        confirm = "Accept all",
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        enabled = !state.running,
    ) {
        if (state.running) {
            Text(
                "Moving ${(state.done + 1).coerceAtMost(state.total)} of ${state.total}.",
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        } else {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Popcorn.spacing.xs)) {
                ready.groupingBy { requireNotNull(it.target) }.eachCount().forEach { (target, count) ->
                    Text("${countOf(count.toLong(), "file")} to ${target.name}", color = Popcorn.colors.text)
                }
                if (state.unchosen > 0) Text("${countOf(state.unchosen.toLong(), "file")} left for review.")
            }
        }
    }
}
