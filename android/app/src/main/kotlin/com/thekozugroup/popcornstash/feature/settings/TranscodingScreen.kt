package com.thekozugroup.popcornstash.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.thekozugroup.popcornstash.data.api.ConversionJob
import com.thekozugroup.popcornstash.data.api.ConversionPolicy
import com.thekozugroup.popcornstash.data.api.ConversionSavings
import com.thekozugroup.popcornstash.data.api.TranscodingLibrary
import com.thekozugroup.popcornstash.feature.downloads.formatBytes
import com.thekozugroup.popcornstash.ui.components.*
import com.thekozugroup.popcornstash.ui.icons.LucideIcon
import com.thekozugroup.popcornstash.ui.icons.PopcornIcons
import com.thekozugroup.popcornstash.ui.theme.Popcorn
import com.thekozugroup.popcornstash.ui.theme.PopcornCorners
import java.text.NumberFormat
import kotlin.math.roundToInt

internal const val MKV_EXPLANATION = "Only smaller, verified MKV files replace originals."

// Keep keyboard focus on the explanation, never on an action that changes files or discards a draft.
@Composable
internal fun Modifier.conversionAlert(message: String): Modifier {
    val alert = semantics { liveRegion = LiveRegionMode.Polite }
    val input = LocalInputModeManager.current
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(message) {
        if (input.inputMode == InputMode.Keyboard) focus.requestFocus()
    }
    return alert.focusRequester(focus).onFocusChanged { focused = it.isFocused }
        .then(if (focused) Modifier.border(2.dp, Popcorn.colors.focus, Popcorn.shapes.control) else Modifier)
        .focusable(enabled = input.inputMode == InputMode.Keyboard)
}

@Composable
internal fun TranscodingRoute(
    services: SettingsServices,
    bottomClearance: Dp,
    onBack: () -> Unit,
    onOptions: (String) -> Unit,
    onReviewRetry: (String) -> Unit,
) {
    val model: TranscodingModel = viewModel(factory = viewModelFactory { initializer { TranscodingModel(services.api) } })
    val state by model.state.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, model) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            model.watch(services.data.conversionChanges)
        }
    }
    TranscodingPage(state, bottomClearance, onBack, onOptions, model::retry, model::dismissError, model::confirm, onReviewRetry)
}

@Composable
internal fun TranscodingPage(
    state: TranscodingUi,
    bottomClearance: Dp,
    onBack: () -> Unit,
    onOptions: (String) -> Unit,
    onRetry: () -> Unit,
    onDismissError: () -> Unit,
    onConfirm: (TranscodingAction) -> Unit,
    onReviewRetry: (String) -> Unit = onOptions,
) {
    val list = rememberLazyListState()
    var pending by remember { mutableStateOf<TranscodingAction?>(null) }
    var reviewExpired by remember { mutableStateOf(false) }
    val overview = state.overview
    val gutter = Popcorn.spacing.gutter
    PageWithTopBar(
        Modifier.fillMaxSize().background(Popcorn.colors.page),
        header = {
            PageTopBar("Transcoding", onBack = onBack, scrolled = list.canScrollBackward) {
                if (state.busy) {
                    Text(
                        "Updating…", style = Popcorn.type.metadata, color = Popcorn.colors.textMuted,
                        modifier = Modifier.padding(end = 16.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
        },
    ) { top ->
        val warning = state.loadError ?: state.actionError ?: LIBRARY_CHANGED.takeIf { reviewExpired }
        val banner = overview != null && warning != null
        Column(Modifier.fillMaxSize()) {
            if (banner) {
                Row(
                    Modifier.fillMaxWidth().padding(top = top, start = gutter, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val message = if (state.loadError == null) warning else "Showing the last update. $warning"
                    Text(
                        message, Modifier.weight(1f).conversionAlert(message).padding(8.dp),
                        style = Popcorn.type.metadata, color = Popcorn.colors.error,
                    )
                    if (state.loadError != null) QuietButton("Try again", onRetry)
                    else QuietButton("Dismiss", { reviewExpired = false; onDismissError() })
                }
            }
            LazyColumn(
                state = list,
                modifier = Modifier.fillMaxSize().testTag("transcoding"),
                contentPadding = PaddingValues(top = if (banner) 0.dp else top, bottom = bottomClearance),
            ) {
                if (overview == null) {
                    item {
                        if (state.loadError != null) LoadFailed(state.loadError, onRetry,
                            modifier = Modifier.conversionAlert(state.loadError), title = "Transcoding did not load")
                        else LoadingTranscoding()
                    }
                    return@LazyColumn
                }
                item("storage") {
                    StorageSummary(overview.savings, Modifier.padding(horizontal = gutter).padding(top = Popcorn.spacing.s))
                }
                val (active, recent) = overview.jobs.partition { it.active }
                if (active.isNotEmpty()) {
                    item("running") { DashboardHeading("In progress") }
                    items(active, key = { it.id }) { job ->
                        ActivityRow(job)
                    }
                }
                item("libraries") {
                    DashboardHeading("Video libraries")
                    if (overview.libraries.isNotEmpty()) {
                        Text(MKV_EXPLANATION, Modifier.padding(horizontal = gutter).padding(bottom = Popcorn.spacing.m),
                            style = Popcorn.type.metadata, color = Popcorn.colors.textMuted)
                    }
                }
                if (overview.libraries.isEmpty()) {
                    item { Note("Create a video library in Settings to start converting videos.") }
                }
                itemsIndexed(overview.libraries, key = { _, library -> "library ${library.id}" }) { index, library ->
                    // Join the rows into one inset surface without giving up lazy composition.
                    val topRadius = if (index == 0) PopcornCorners.panel else 0.dp
                    val bottomRadius = if (index == overview.libraries.lastIndex) PopcornCorners.panel else 0.dp
                    val shape = RoundedCornerShape(topRadius, topRadius, bottomRadius, bottomRadius)
                    val group = Modifier.padding(horizontal = gutter).clip(shape).background(Popcorn.colors.subtle)
                    LibraryControls(library, state.editable, onOptions, group) {
                        pending = TranscodingAction.Change(library, it)
                    }
                }
                item("activity") {
                    FlowRow(
                        Modifier.fillMaxWidth().padding(start = gutter, end = 8.dp, top = Popcorn.spacing.l).heightIn(min = 48.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.Center,
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Recent activity", Modifier.semantics { heading() }, style = Popcorn.type.title)
                        if (recent.any { it.finished }) {
                            QuietButton("Clear finished", { pending = TranscodingAction.Clear }, enabled = state.editable)
                        }
                    }
                    if (recent.isEmpty()) Note("No finished activity.")
                }
                items(recent, key = { it.id }) { job ->
                    ActivityRow(job)
                    if (job.stopped) {
                        val library = overview.libraries.singleOrNull { it.id == job.libraryId }
                        if (library != null && library.policy.enabled) {
                            QuietButton(
                                "Review retry options", { onReviewRetry(library.id) },
                                Modifier.padding(start = gutter).semantics {
                                    contentDescription = "Review retry options for ${library.name}"
                                },
                                enabled = state.editable,
                            )
                        }
                    }
                }
            }
        }
    }

    val action = pending
    val expired = action is TranscodingAction.Change && overview?.matches(action.library) != true
    LaunchedEffect(state.loadError, expired) {
        if (state.loadError != null || expired) {
            pending = null
            reviewExpired = expired && state.loadError == null
        }
    }
    if (action != null && overview != null && !expired && state.loadError == null) {
        val cancel = { pending = null }
        val confirm = {
            pending = null
            reviewExpired = false
            onConfirm(action)
        }
        when (action) {
            TranscodingAction.Clear -> ConfirmDialog(
                title = "Clear finished activity?",
                confirm = "Clear activity", onConfirm = confirm, onDismiss = cancel,
                confirmEnabled = state.editable && overview.jobs.any { it.finished },
            ) {
                Text("Hides finished entries across all video libraries. Active work and storage savings stay.")
            }
            is TranscodingAction.Change -> ConversionConfirmation(
                action.library.name, action.library.policy, action.next, state.editable, confirm, cancel,
            )
        }
    }
}

@Composable
private fun DashboardHeading(title: String) {
    Text(
        title, style = Popcorn.type.title,
        modifier = Modifier.padding(horizontal = Popcorn.spacing.gutter)
            .padding(top = Popcorn.spacing.xl, bottom = Popcorn.spacing.xs).semantics { heading() },
    )
}

@Composable
private fun Note(text: String) {
    Text(text, Modifier.padding(horizontal = Popcorn.spacing.gutter, vertical = 8.dp),
        style = Popcorn.type.metadata, color = Popcorn.colors.textMuted)
}

@Composable
private fun LoadingTranscoding() {
    Column(
        Modifier.fillMaxWidth().padding(Popcorn.spacing.gutter).semantics {
            contentDescription = "Loading transcoding"
            liveRegion = LiveRegionMode.Polite
        },
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        repeat(5) { index ->
            Spacer(Modifier.fillMaxWidth(if (index == 0) .6f else 1f).height(if (index == 0) 24.dp else 48.dp)
                .background(Popcorn.colors.subtle, Popcorn.shapes.control))
        }
    }
}

private fun ConversionSavings.percentLabel(): String =
    NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }.format(percent) + "%"

@Composable
internal fun StorageSummary(savings: ConversionSavings, modifier: Modifier = Modifier) {
    val original = formatBytes(savings.originalBytes)
    val current = formatBytes(savings.currentBytes)
    val saved = formatBytes(savings.savedBytes)
    val count = if (savings.videos == 1L) "1 video" else "${savings.videos} videos"
    val fraction = if (savings.originalBytes > 0) savings.currentBytes.toDouble() / savings.originalBytes else 0.0
    Column(
        modifier.fillMaxWidth()
            .background(Popcorn.colors.subtle, Popcorn.shapes.panel).padding(Popcorn.spacing.gutter)
            .semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(Popcorn.spacing.s),
    ) {
        val amount = Popcorn.type.headline
        val percentage = Popcorn.type.action
        val muted = Popcorn.colors.textMuted
        Text(
            buildAnnotatedString {
                append("$saved saved ")
                withStyle(percentage.toSpanStyle().copy(color = muted)) { append("(${savings.percentLabel()})") }
            },
            style = amount.copy(fontFeatureSettings = "tnum"),
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Popcorn.spacing.s, Alignment.Start),
            verticalArrangement = Arrangement.spacedBy(Popcorn.spacing.xxs),
        ) {
            Text(
                "Using ${current.replace(' ', '\u00a0')} of ${original.replace(' ', '\u00a0')}",
                style = Popcorn.type.metadata,
                color = Popcorn.colors.text,
            )
            Text(count, style = Popcorn.type.metadata, color = muted)
        }
        LinearProgressIndicator(
            progress = { fraction.toFloat().coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().height(6.dp).clearAndSetSemantics {
                contentDescription = "Current storage $current of $original original"
                progressBarRangeInfo = ProgressBarRangeInfo(fraction.toFloat().coerceIn(0f, 1f), 0f..1f)
            },
            color = Popcorn.colors.accent, trackColor = Popcorn.colors.outline,
            gapSize = 0.dp, drawStopIndicator = {},
        )
    }
}

private fun codecLabel(codec: String) = when (codec) {
    "av1" -> "AV1"
    "hevc" -> "H.265"
    else -> "Unknown"
}

@Composable
private fun LibraryControls(
    library: TranscodingLibrary,
    enabled: Boolean,
    onOptions: (String) -> Unit,
    modifier: Modifier = Modifier,
    onChange: (ConversionPolicy) -> Unit,
) {
    val policy = library.policy
    val savings = library.savings
    val supporting = buildList {
        if (policy.enabled && library.pending > 0) add("${library.pending} waiting")
        add(when {
            savings.videos == 0L -> "No videos"
            savings.savedBytes > 0 -> "${formatBytes(savings.savedBytes)} saved\u00a0(${savings.percentLabel()})"
            savings.videos == 1L -> "1 video"
            else -> "${savings.videos} videos"
        })
    }.joinToString("\n")
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val stacked = maxWidth <= 304.dp || LocalDensity.current.fontScale > 1.3f
        Column {
            Row(Modifier.fillMaxWidth().padding(end = Popcorn.spacing.xxs), verticalAlignment = Alignment.CenterVertically) {
                SwitchRow(
                    label = library.name,
                    checked = policy.enabled,
                    onCheckedChange = { onChange(policy.copy(enabled = it)) },
                    modifier = Modifier.weight(1f).semantics {
                        if (stacked) contentDescription = "Automatic conversion for ${library.name}"
                    },
                    enabled = enabled,
                    supporting = supporting,
                    horizontalPadding = Popcorn.spacing.m,
                )
                if (!stacked) FormatMenu(library, enabled, onOptions, onChange)
            }
            if (stacked) FormatMenu(library, enabled, onOptions, onChange, stacked = true)
        }
    }
}

@Composable
private fun FormatMenu(
    library: TranscodingLibrary,
    enabled: Boolean,
    onOptions: (String) -> Unit,
    onChange: (ConversionPolicy) -> Unit,
    stacked: Boolean = false,
) {
    val policy = library.policy
    val colors = Popcorn.colors
    var menu by remember(library.base, enabled) { mutableStateOf(false) }
    Box {
        TextButton(
            onClick = { menu = true }, enabled = enabled,
            modifier = Modifier.heightIn(min = 48.dp)
                .then(if (stacked) Modifier.fillMaxWidth() else Modifier)
                .semantics {
                    contentDescription = "Format and options for ${library.name}"
                    stateDescription = codecLabel(policy.codec)
                },
            contentPadding = PaddingValues(horizontal = if (stacked) Popcorn.spacing.m else 8.dp, vertical = 4.dp),
            colors = ButtonDefaults.textButtonColors(contentColor = colors.text, disabledContentColor = colors.textMuted),
        ) {
            if (stacked) {
                Text("Options", Modifier.weight(1f), style = Popcorn.type.action)
                Text(codecLabel(policy.codec), style = Popcorn.type.action)
            } else {
                Column(horizontalAlignment = Alignment.End) {
                    Text("Options", style = Popcorn.type.action)
                    Text(codecLabel(policy.codec), style = Popcorn.type.metadata, color = colors.textMuted)
                }
            }
            Spacer(Modifier.width(4.dp))
            LucideIcon(PopcornIcons.Expand, contentDescription = null, size = 16.dp)
        }
        DropdownMenu(
            expanded = menu && enabled, onDismissRequest = { menu = false },
            shape = Popcorn.shapes.panel, containerColor = colors.surface,
            shadowElevation = 8.dp,
        ) {
            for (codec in listOf("av1", "hevc")) {
                val checked = policy.codec == codec
                PopcornMenuItem(
                    text = { Text(codecLabel(codec), style = Popcorn.type.item) },
                    modifier = Modifier.semantics { selected = checked },
                    trailingIcon = if (checked) { { LucideIcon(PopcornIcons.Chosen, contentDescription = null) } } else null,
                    onClick = {
                        menu = false
                        if (!checked) onChange(policy.copy(codec = codec))
                    },
                )
            }
            HorizontalDivider(color = colors.divider)
            PopcornMenuItem(
                text = { Text("More options", style = Popcorn.type.item) },
                onClick = { menu = false; onOptions(library.id) },
                trailingIcon = { LucideIcon(PopcornIcons.Open, contentDescription = null, size = 18.dp) },
            )
        }
    }
}

@Composable
internal fun ConversionConfirmation(
    name: String,
    before: ConversionPolicy,
    next: ConversionPolicy,
    enabled: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val codec = codecLabel(next.codec)
    val (title, action, detail) = when {
        !next.enabled && before.enabled -> Triple(
            "Turn off conversion?", "Turn off",
            "Stops work in $name before replacement. Videos already replaced stay converted.",
        )
        !next.enabled -> Triple(
            "Save $codec settings?", "Save changes", "Conversion stays off for $name. No videos will change.",
        )
        else -> Triple(
            when {
                !before.enabled -> "Turn on $codec conversion?"
                before.codec != next.codec -> "Change conversion to $codec?"
                else -> "Change $codec settings?"
            },
            if (before.enabled) "Save changes" else "Turn on",
            "This replaces originals in $name and can reduce picture quality. You can’t undo replacements.\n\n" +
                "Applies to existing videos and new imports. $MKV_EXPLANATION" +
                if (before.enabled) " Changing settings stops current work and checks videos again." else "",
        )
    }
    ConfirmDialog(title, action, onConfirm, onDismiss, confirmEnabled = enabled) {
        Text(detail, Modifier.verticalScroll(rememberScrollState()))
    }
}

private val ConversionJob.active get() = state == "encoding" || state == "verifying" || state == "publishing"
internal val ConversionJob.stopped get() = state == "failed" || state == "cancelled"
internal val ConversionJob.finished get() = state == "complete" || state == "skipped" || stopped

@Composable
internal fun ActivityRow(job: ConversionJob, gutter: Dp = Popcorn.spacing.gutter) {
    val progress = job.progress.coerceIn(0.0, 1.0).toFloat()
    val percent = "${(progress * 100).roundToInt()}%"
    val copying = job.encoder == "MKV · Stream copy"
    val status = when (job.state) {
        "encoding" -> if (copying) "Copying to MKV · $percent" else "Converting · $percent"
        "verifying" -> "Checking video · $percent"
        "publishing" -> "Replacing original"
        "complete" -> "Complete"
        "skipped" -> "Original kept"
        "failed" -> "Needs attention"
        "cancelled" -> "Stopped"
        else -> "Status unavailable"
    }
    val colors = Popcorn.colors
    Column(
        Modifier.fillMaxWidth().padding(horizontal = gutter, vertical = Popcorn.spacing.m)
            .semantics(mergeDescendants = true) {
                if (job.active) {
                    progressBarRangeInfo = if (job.state == "publishing") ProgressBarRangeInfo.Indeterminate
                    else ProgressBarRangeInfo(progress, 0f..1f)
                }
            },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(job.title, style = Popcorn.type.action)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Popcorn.spacing.s),
            verticalArrangement = Arrangement.spacedBy(Popcorn.spacing.xxs),
        ) {
            val summary = buildAnnotatedString {
                job.libraryName?.let { append("$it · ") }
                val tone = when {
                    job.state == "failed" -> colors.error
                    job.active -> colors.text
                    else -> colors.textMuted
                }
                val weight = if (job.active || job.state == "failed") FontWeight.SemiBold else FontWeight.Medium
                withStyle(SpanStyle(color = tone, fontWeight = weight)) { append(status) }
                if (job.savedBytes > 0) append(" · ${formatBytes(job.savedBytes)} saved")
            }
            Text(summary, style = Popcorn.type.metadata, color = colors.textMuted)
            if (job.active && !(copying && job.state == "encoding")) {
                job.encoder?.let { Text(it, style = Popcorn.type.metadata, color = colors.textMuted) }
            }
        }
        if (job.active) {
            val bar = Modifier.fillMaxWidth().padding(top = Popcorn.spacing.xs).height(Popcorn.media.progressHeight).clearAndSetSemantics {}
            if (job.state == "publishing") {
                if (Popcorn.reduceMotion) Spacer(bar.background(colors.textMuted, Popcorn.shapes.control))
                else LinearProgressIndicator(modifier = bar, color = colors.accent, trackColor = colors.divider)
            } else {
                LinearProgressIndicator(
                    progress = { progress }, modifier = bar, color = colors.accent, trackColor = colors.divider,
                    gapSize = 0.dp, drawStopIndicator = {},
                )
            }
        }
        val info = listOfNotNull(
            job.resultBytes?.takeIf { job.state == "complete" && job.originalBytes > 0 }
                ?.let { "Original ${formatBytes(job.originalBytes)} · Now ${formatBytes(it)}" },
            job.message?.takeIf { it.isNotBlank() },
        )
        if (info.isNotEmpty()) Text(info.joinToString(" · "), style = Popcorn.type.metadata, color = colors.textMuted)
    }
}
