package com.thekozugroup.popcornstash.feature.downloads

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.DropdownMenu
import com.thekozugroup.popcornstash.ui.components.PopcornMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.thekozugroup.popcornstash.data.api.Download
import com.thekozugroup.popcornstash.data.api.DownloadKind
import com.thekozugroup.popcornstash.data.api.DownloadState
import com.thekozugroup.popcornstash.share.UploadBatchProgress
import com.thekozugroup.popcornstash.ui.components.BusyIndicator
import com.thekozugroup.popcornstash.ui.components.ConfirmDialog
import com.thekozugroup.popcornstash.ui.components.SecondaryButton
import com.thekozugroup.popcornstash.ui.icons.LibraryIcons
import com.thekozugroup.popcornstash.ui.icons.LucideGlyph
import com.thekozugroup.popcornstash.ui.icons.LucideGlyphs
import com.thekozugroup.popcornstash.ui.icons.LucideIcon
import com.thekozugroup.popcornstash.ui.icons.PopcornIcons
import com.thekozugroup.popcornstash.ui.theme.Popcorn

/** Keep the count attached to the title. Wrap the action below at large type. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DownloadsSectionHeader(title: String, count: Int?, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    FlowRow(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(start = Popcorn.spacing.gutter, end = Popcorn.spacing.xs, top = Popcorn.spacing.l),
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.padding(end = Popcorn.spacing.s), verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                style = Popcorn.type.title,
                color = Popcorn.colors.text,
                modifier = Modifier.weight(1f, fill = false).semantics { heading() },
            )
            if (count != null) {
                Spacer(Modifier.width(Popcorn.spacing.xs))
                Text(
                    count.toString(), style = Popcorn.type.metadata, fontWeight = FontWeight.Medium,
                    color = Popcorn.colors.textMuted, maxLines = 1,
                )
            }
        }
        action?.invoke()
    }
}

/**
 * A 4dp progress bar: ink on `progressTrack` while it moves (3:1 or more in both
 * themes), the muted text colour while it waits or is paused. [fraction] null draws the empty
 * track (size not known yet); nothing loops.
 */
@Composable
fun ThinProgress(fraction: Double?, moving: Boolean, label: String, modifier: Modifier = Modifier) {
    val colors = Popcorn.colors
    val value = (fraction ?: 0.0).toFloat().coerceIn(0f, 1f)
    Box(
        modifier
            .fillMaxWidth()
            .height(Popcorn.media.progressHeight)
            .background(colors.progressTrack, Popcorn.shapes.tag)
            .semantics {
                contentDescription = label
                progressBarRangeInfo = if (fraction == null) ProgressBarRangeInfo.Indeterminate
                    else ProgressBarRangeInfo(value, 0f..1f)
            },
    ) {
        if (value > 0f) {
            Box(
                Modifier
                    .fillMaxWidth(value)
                    .fillMaxHeight()
                    .background(if (moving) colors.accent else colors.textMuted, Popcorn.shapes.tag),
            )
        }
    }
}

/** Facts spaced 12dp apart ("64%  2.1 MB/s  12 min left"), wrapping on a narrow phone. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FactsStrip(facts: List<String>, modifier: Modifier = Modifier, color: Color = Popcorn.colors.textMuted) {
    FlowRow(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(Popcorn.spacing.s),
        verticalArrangement = Arrangement.spacedBy(Popcorn.spacing.xxs),
    ) {
        facts.forEach { Text(it, style = Popcorn.type.metadata, color = color) }
    }
}

/** A 48dp icon button for a row, with its name for screen readers and a tooltip. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RowIconButton(glyph: LucideGlyph, label: String, description: String, onClick: () -> Unit, busy: Boolean = false, enabled: Boolean = true) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(),
    ) {
        IconButton(
            onClick = onClick,
            enabled = enabled && !busy,
            modifier = Modifier.size(Popcorn.spacing.minTouch).semantics {
                contentDescription = description
                if (busy) stateDescription = "Working"
            },
        ) {
            if (busy) {
                BusyIndicator(color = Popcorn.colors.textMuted, modifier = Modifier.size(18.dp))
            } else {
                LucideIcon(glyph, contentDescription = null,
                    tint = if (enabled) Popcorn.colors.text else Popcorn.colors.textMuted, size = 18.dp)
            }
        }
    }
}

/** One choice in a row's More menu. */
data class MenuChoice(val label: String, val destructive: Boolean = false, val onClick: () -> Unit)

/** The row's More button and its menu. */
@Composable
fun RowMoreMenu(name: String, choices: List<MenuChoice>, enabled: Boolean = true) {
    var open by remember { mutableStateOf(false) }
    Box {
        RowIconButton(PopcornIcons.More, "More", "More for $name", onClick = { open = true }, enabled = enabled)
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            containerColor = Popcorn.colors.surface,
            shape = Popcorn.shapes.panel,
            shadowElevation = 8.dp,
        ) {
            choices.forEach { choice ->
                PopcornMenuItem(
                    text = { Text(choice.label, style = Popcorn.type.item) },
                    onClick = {
                        open = false
                        choice.onClick()
                    },
                    colors = MenuDefaults.itemColors(textColor = if (choice.destructive) Popcorn.colors.error else Popcorn.colors.text),
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }
    }
}

// ------------------------------------------------------------------- VPN ----

/**
 * The VPN line under the top bar, in the web's words, with the status dot beside the label.
 * For the owner it opens the VPN settings on the web (trailing `external-link`).
 */
@Composable
fun VpnLineRow(line: VpnLine, onOpenSettings: (() -> Unit)?, modifier: Modifier = Modifier) {
    val colors = Popcorn.colors
    val (dot, words) = when (line.tone) {
        VpnTone.Connected -> colors.connectedDot to colors.text
        VpnTone.Warning -> colors.warningDot to colors.warning
        VpnTone.Error -> colors.errorDot to colors.error
        VpnTone.Neutral -> colors.textMuted to colors.textMuted
    }
    val opens = line.opensSettings && onOpenSettings != null
    Row(
        modifier
            .fillMaxWidth()
            .then(
                if (opens) {
                    Modifier.clickable(onClickLabel = "Open VPN settings on the web", role = Role.Button, onClick = onOpenSettings)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = Popcorn.spacing.gutter)
            .padding(top = Popcorn.spacing.s)
            .background(colors.subtle, Popcorn.shapes.panel)
            .heightIn(min = 56.dp)
            .padding(horizontal = Popcorn.spacing.m, vertical = Popcorn.spacing.s)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
            .testTag("vpn line"),
        verticalAlignment = if (line.detail.isEmpty()) Alignment.CenterVertically else Alignment.Top,
    ) {
        val firstLine = with(LocalDensity.current) { Popcorn.type.action.lineHeight.toDp() }
        Box(Modifier.height(firstLine), contentAlignment = Alignment.Center) {
            Box(Modifier.size(8.dp).background(dot, Popcorn.shapes.avatar))
        }
        Spacer(Modifier.width(Popcorn.spacing.xs))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Popcorn.spacing.xxs)) {
            Text(line.label, style = Popcorn.type.action, color = words)
            if (line.detail.isNotEmpty()) Text(line.detail, style = Popcorn.type.metadata, color = colors.textMuted)
        }
        if (opens) {
            Spacer(Modifier.width(Popcorn.spacing.s))
            LucideIcon(PopcornIcons.OpenOnWeb, contentDescription = null, tint = colors.textMuted,
                size = 16.dp, modifier = Modifier.align(Alignment.CenterVertically))
        }
    }
}

// ---------------------------------------------------------------- transfers ----

/** Keep the status beside its name and let the metrics and bar use both page gutters. */
@Composable
private fun TransferRowLayout(
    name: String,
    glyph: LucideGlyph,
    fraction: Double?,
    moving: Boolean,
    modifier: Modifier,
    supporting: @Composable () -> Unit,
    nameLines: Int = 1,
    showProgress: Boolean = true,
    metrics: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit,
) {
    val space = Popcorn.spacing
    val largeText = LocalDensity.current.fontScale > 1.3f
    val maxNameLines = if (largeText) 3 else nameLines
    Column(
        modifier.fillMaxWidth().padding(start = space.gutter, end = space.xxs, top = space.m, bottom = space.m),
        verticalArrangement = Arrangement.spacedBy(space.xs),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(Popcorn.media.rowGlyph).background(Popcorn.colors.subtle, Popcorn.shapes.avatar),
                contentAlignment = Alignment.Center,
            ) {
                LucideIcon(glyph, contentDescription = null, size = 18.dp, tint = Popcorn.colors.textMuted)
            }
            Spacer(Modifier.width(space.s))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    remember(name, maxNameLines) { if (maxNameLines > 1) breakableName(name) else name },
                    // Keep display-only break opportunities out of the accessible filename.
                    modifier = Modifier.semantics { text = AnnotatedString(name) },
                    style = Popcorn.type.action,
                    color = Popcorn.colors.text,
                    maxLines = maxNameLines,
                    overflow = if (maxNameLines == 1) TextOverflow.MiddleEllipsis else TextOverflow.Ellipsis,
                )
                if (!largeText) supporting()
            }
            if (!largeText) {
                Spacer(Modifier.width(space.xxs))
                actions()
            } else {
                Spacer(Modifier.width(space.gutter - space.xxs))
            }
        }
        if (largeText) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { supporting() }
                Spacer(Modifier.width(space.xs))
                actions()
            }
        }
        Column(
            Modifier.fillMaxWidth().padding(end = space.gutter - space.xxs),
            verticalArrangement = Arrangement.spacedBy(space.xs),
        ) {
            metrics?.invoke()
            if (showProgress) ThinProgress(fraction, moving, label = "$name progress")
        }
    }
}

/** A torrent or web download on its way in, live from `download` events. */
@Composable
fun DownloadRow(
    download: Download,
    busy: Boolean,
    onPauseOrResume: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
    onChooseFiles: () -> Unit = {},
) {
    val resumable = download.canResume()
    val review = download.awaitingFileReview()
    val publishing = download.isPublishingUpload()
    TransferRowLayout(
        name = download.name,
        nameLines = 2,
        glyph = when {
            publishing -> LucideGlyphs.ArrowUp
            download.kind == DownloadKind.Torrent -> LucideGlyphs.Magnet
            else -> PopcornIcons.Link
        },
        fraction = download.knownProgress(),
        moving = download.state == DownloadState.Downloading || download.state == DownloadState.Seeding,
        modifier = modifier.testTag("download ${download.id}"),
        supporting = {
            Text(if (review) "Ready to choose files" else download.activeStatus(),
                style = Popcorn.type.metadata, color = Popcorn.colors.textMuted)
        },
        showProgress = !publishing,
        metrics = {
            if (publishing) Text(download.publicationGuidance(), style = Popcorn.type.metadata, color = Popcorn.colors.textMuted)
            else NetworkChips(download)
        },
    ) {
        if (publishing) return@TransferRowLayout
        if (review || resumable || download.canPause()) {
            val action = if (review) "Review files" else if (resumable) "Resume" else "Pause"
            RowIconButton(
                glyph = if (review) PopcornIcons.ReadyToImport else if (resumable) PopcornIcons.Play else PopcornIcons.Pause,
                label = action,
                description = if (review) "$action for ${download.name}" else "$action ${download.name}",
                onClick = if (review) onChooseFiles else onPauseOrResume,
                busy = busy,
            )
        }
        val choices = buildList {
            if (download.canChooseTorrentFiles()) {
                val label = if (review) "Choose files" else "Files and progress"
                add(MenuChoice(label, onClick = onChooseFiles))
            }
            add(MenuChoice("Remove", destructive = true, onClick = onRemove))
        }
        RowMoreMenu(download.name, choices, enabled = !busy)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NetworkChips(download: Download) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Popcorn.spacing.s),
        verticalArrangement = Arrangement.spacedBy(Popcorn.spacing.xxs),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        download.knownProgress()?.let {
            NetworkChip(formatPercent(it), null, Popcorn.colors.text, "Progress")
        }
        NetworkChip("${formatBytes(download.downBps)}/s", LucideGlyphs.ArrowDown,
            if (download.downBps > 0) Popcorn.colors.connected else Popcorn.colors.textMuted, "Download speed")
        if (download.kind == DownloadKind.Torrent) {
            NetworkChip("${formatBytes(download.upBps)}/s", LucideGlyphs.ArrowUp,
                if (download.upBps > 0) Popcorn.colors.link else Popcorn.colors.textMuted, "Upload speed")
            NetworkChip(download.peers?.let { countOf(it, "peer") } ?: "Peers pending", LucideGlyphs.Users,
                Popcorn.colors.textMuted, if (download.peers == null) "Connected peers not reported yet" else "Connected peers")
        }
    }
}

@Composable
private fun NetworkChip(text: String, icon: LucideGlyph?, tint: Color, description: String) {
    Row(
        Modifier
            .then(
                if (icon == null) Modifier.background(Popcorn.colors.subtle, Popcorn.shapes.tag)
                    .padding(horizontal = Popcorn.spacing.xs)
                else Modifier,
            )
            .padding(vertical = 2.dp)
            .clearAndSetSemantics { contentDescription = "$description: $text" },
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            val size = (12 * LocalDensity.current.fontScale).coerceIn(12f, 16f).dp
            LucideIcon(icon, contentDescription = null, size = size, tint = tint)
        }
        Text(text, style = Popcorn.type.metadata, color = tint,
            fontWeight = if (icon == null) FontWeight.SemiBold else FontWeight.Normal)
    }
}

/** Files shared from this phone while they upload (the WorkManager job's progress). */
@Composable
fun UploadRow(upload: UploadBatchProgress, onStop: () -> Unit, modifier: Modifier = Modifier, stopping: Boolean = false) {
    var confirming by remember(upload.id) { mutableStateOf(false) }
    if (confirming && !stopping) {
        // The runner completes files in order. Keep the split live while the dialog is open.
        val done = upload.doneFiles.coerceIn(0, upload.totalFiles)
        ConfirmDialog(
            title = "Stop uploading?",
            confirm = "Stop uploading",
            confirmEnabled = done < upload.totalFiles,
            onConfirm = { confirming = false; onStop() },
            onDismiss = { confirming = false },
            destructive = true,
        ) {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(Popcorn.spacing.s)) {
                if (done < upload.totalFiles) {
                    item { Text("Unfinished uploads lose their progress. Share them again to start over.", Modifier.semantics { heading() }) }
                    items(upload.names.subList(done, upload.totalFiles)) { name ->
                        Text(name, Modifier.semantics { stateDescription = "Unfinished" }, style = Popcorn.type.item, color = Popcorn.colors.text)
                    }
                }
                if (done > 0) {
                    item { Text("Completed files stay.", Modifier.semantics { heading() }) }
                    items(upload.names.subList(0, done)) { name ->
                        Text(name, Modifier.semantics { stateDescription = "Completed" }, style = Popcorn.type.item, color = Popcorn.colors.text)
                    }
                }
            }
        }
    }
    val facts = if (stopping) {
        listOf("Stopping upload…")
    } else if (upload.publishing) {
        listOf("Waiting for the previous upload to finish.")
    } else if (upload.waiting) {
        listOf("Waiting for a connection to upload.")
    } else {
        listOfNotNull(
            "Uploading",
            upload.fraction?.let(::formatPercent),
            if (upload.totalFiles > 1) "${upload.doneFiles} of ${upload.totalFiles} done" else null,
        )
    }
    TransferRowLayout(
        name = upload.label,
        glyph = LucideGlyphs.ArrowUp,
        fraction = upload.fraction,
        moving = !upload.waiting && !stopping,
        modifier = modifier.testTag("upload ${upload.id}"),
        supporting = { FactsStrip(facts) },
    ) {
        RowMoreMenu(upload.label, listOf(MenuChoice("Stop uploading", destructive = true) { confirming = true }),
            enabled = !stopping)
    }
}

// ----------------------------------------------------------------- finished ----

/**
 * A finished download: "Finished 3 min ago", then where it went as a tappable line with the
 * library's 16dp icon ("In Kids", "In Other files", "2 waiting to import", or "Sorted").
 */
@Composable
fun FinishedRowView(
    row: FinishedRow,
    nowSeconds: Long,
    busy: Boolean,
    onOpenPlace: ((OutcomePlace) -> Unit)?,
    onShowWaiting: () -> Unit,
    onRetry: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val download = row.download
    Row(
        modifier
            .fillMaxWidth()
            .padding(start = Popcorn.spacing.gutter, end = Popcorn.spacing.xxs, top = Popcorn.spacing.s, bottom = Popcorn.spacing.xs)
            .testTag("finished ${download.id}"),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Popcorn.spacing.xxs)) {
            Text(
                download.name,
                style = Popcorn.type.action,
                color = Popcorn.colors.text,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
            FactsStrip(listOfNotNull(download.finishedWhen(nowSeconds), download.totalBytes?.takeIf { it > 0 }?.let { formatBytes(it) }))
            OutcomeLine(row.outcome, onOpenPlace, onShowWaiting)
            if (download.canRetry()) {
                SecondaryButton(
                    "Try again",
                    onClick = onRetry,
                    busy = busy,
                    modifier = Modifier.heightIn(min = Popcorn.spacing.minTouch).semantics {
                        contentDescription = "Try again for ${download.name}"
                    },
                )
            }
        }
        Spacer(Modifier.width(Popcorn.spacing.xxs))
        if (canRemove(download)) {
            RowMoreMenu(
                download.name,
                listOf(MenuChoice("Remove", destructive = true, onClick = onRemove)),
                enabled = !busy,
            )
        }
    }
}

@Composable
private fun OutcomeLine(outcome: FinishedOutcome, onOpenPlace: ((OutcomePlace) -> Unit)?, onShowWaiting: () -> Unit) {
    val colors = Popcorn.colors
    when (outcome) {
        is FinishedOutcome.Note -> Text(
            outcome.text,
            style = Popcorn.type.metadata,
            color = if (outcome.tone == NoteTone.Error) colors.error else colors.textMuted,
            modifier = Modifier.padding(vertical = Popcorn.spacing.xxs),
        )
        is FinishedOutcome.Waiting -> OutcomeTarget(PopcornIcons.ReadyToImport, outcome.text(), "Show the files ready to import", onShowWaiting)
        is FinishedOutcome.Sorted -> {
            if (outcome.places.isEmpty()) {
                OutcomeTarget(LucideGlyphs.Check, "Sorted", null, null)
            } else {
                outcome.places.forEach { place ->
                    val glyph = if (place.libraryId == null) PopcornIcons.OtherFiles else LibraryIcons.glyph(place.icon)
                    OutcomeTarget(
                        glyph = glyph,
                        text = "In ${place.name}",
                        clickLabel = "Open ${place.name}",
                        onClick = onOpenPlace?.let { open -> { open(place) } },
                    )
                }
            }
        }
    }
}

/** The "In Kids" line: a 48dp target when it opens something, the 16dp icon and the words. */
@Composable
private fun OutcomeTarget(glyph: LucideGlyph, text: String, clickLabel: String?, onClick: (() -> Unit)?) {
    Row(
        Modifier
            .heightIn(min = if (onClick != null) 48.dp else 32.dp)
            .widthIn(min = 48.dp)
            .then(if (onClick != null) Modifier.clickable(onClickLabel = clickLabel, role = Role.Button, onClick = onClick) else Modifier)
            .padding(end = Popcorn.spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LucideIcon(glyph, contentDescription = null, tint = Popcorn.colors.textMuted, size = 16.dp)
        Spacer(Modifier.width(Popcorn.spacing.xs))
        Text(text, style = Popcorn.type.item, color = Popcorn.colors.text)
        if (onClick != null) {
            Spacer(Modifier.width(Popcorn.spacing.xxs))
            LucideIcon(PopcornIcons.Open, contentDescription = null, tint = Popcorn.colors.textMuted, size = 16.dp)
        }
    }
}

// --------------------------------------------------------- loading and errors ----

/** Placeholder rows at their final sizes while nothing is loaded (no spinner on the page). */
@Composable
fun DownloadsPlaceholder(modifier: Modifier = Modifier) {
    Column(
        modifier
            .fillMaxWidth()
            .clearAndSetSemantics { contentDescription = "Loading downloads" },
    ) {
        Row(Modifier.padding(start = Popcorn.spacing.gutter, top = Popcorn.spacing.l, bottom = Popcorn.spacing.s)) {
            Bar(widthFraction = 0.32f, height = 20.dp)
        }
        repeat(3) { index ->
            Column(Modifier.padding(horizontal = Popcorn.spacing.gutter, vertical = Popcorn.spacing.s)) {
                Bar(widthFraction = if (index == 1) 0.5f else 0.72f, height = 14.dp)
                Spacer(Modifier.height(Popcorn.spacing.s))
                Bar(widthFraction = 0.4f, height = 12.dp)
                Spacer(Modifier.height(Popcorn.spacing.xs))
                Bar(widthFraction = 1f, height = Popcorn.media.progressHeight)
            }
        }
    }
}

@Composable
private fun Bar(widthFraction: Float, height: androidx.compose.ui.unit.Dp) {
    Box(
        Modifier
            .fillMaxWidth(widthFraction)
            .height(height)
            .background(Popcorn.colors.subtle, Popcorn.shapes.tag),
    )
}
