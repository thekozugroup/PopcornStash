package com.thekozugroup.popcornstash.feature.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.thekozugroup.popcornstash.data.api.*
import com.thekozugroup.popcornstash.ui.components.ConfirmDialog
import com.thekozugroup.popcornstash.ui.components.LoadFailed
import com.thekozugroup.popcornstash.ui.components.PageTopBar
import com.thekozugroup.popcornstash.ui.components.PageWithTopBar
import com.thekozugroup.popcornstash.ui.components.PrimaryButton
import com.thekozugroup.popcornstash.ui.components.SecondaryButton
import com.thekozugroup.popcornstash.ui.components.SwitchRow
import com.thekozugroup.popcornstash.ui.theme.Popcorn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class ConversionOperation { Save, Clear, Retry }

internal data class ConversionUi(
    val view: LibraryConversion? = null,
    val draft: ConversionPolicy? = null,
    val busy: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
    val loadError: String? = null,
    val conflict: Boolean = false,
    val operation: ConversionOperation = ConversionOperation.Save,
) {
    val canEdit get() = !busy && loadError == null && !conflict && draft != null && view != null
    val canRetry get() = canEdit && view?.policy?.enabled == true && draft == view.policy
    val dirty get() = draft != null && draft != view?.policy
    val canSave get() = canEdit && dirty
}

internal class ConversionModel(private val api: ApiClient, private val id: String) : ViewModel() {
    val state = MutableStateFlow(ConversionUi())
    private var generation = 0
    suspend fun refresh() {
        if (state.value.busy) return
        load()
    }

    private suspend fun load() {
        val epoch = ++generation
        val before = state.value.view?.base
        try {
            val view = withContext(Dispatchers.IO) { api.reviewConversion(id, before) }
            if (epoch == generation) state.update {
                // Even if another owner saves exactly our draft, only an explicit
                // reload can authorize editing or retrying against that new base.
                val dirty = it.conflict || it.dirty
                it.copy(
                    view = view, draft = if (dirty) it.draft else view.policy, loadError = null,
                    conflict = it.conflict || (dirty && before != view.base),
                    notice = it.notice.takeIf { before == view.base },
                )
            }
        } catch (error: ApiException) {
            if (epoch == generation) state.update {
                if (error.status in listOf(401, 403, 404)) ConversionUi(loadError = error.message)
                else it.copy(loadError = error.message, notice = null)
            }
        }
    }
    fun useLatest() {
        state.update {
            if (it.busy || it.loadError != null) it
            else it.copy(draft = it.view?.policy, conflict = false, error = null, notice = null)
        }
    }

    fun change(policy: ConversionPolicy, reviewed: ConversionUi = state.value) {
        state.update {
            when {
                !it.canEdit || !reviewed.canEdit -> it
                it.view?.base != reviewed.view?.base -> it.copy(conflict = true, notice = null)
                else -> it.copy(draft = policy, error = null, notice = null)
            }
        }
    }
    fun clearActivity(reviewed: ConversionUi = state.value) {
        val before = reviewed.view?.base ?: return
        if (!reviewed.canEdit || !state.value.canEdit || state.value.view?.base != before) return
        generation += 1
        state.update { it.copy(busy = true, error = null, notice = null, operation = ConversionOperation.Clear) }
        viewModelScope.launch {
            try {
                val next = withContext(Dispatchers.IO) {
                    api.reviewConversion(id, before, api.clearLibraryConversionActivity(id))
                }
                state.update {
                    if (before != next.base) it.copy(view = next, conflict = true)
                    else it.copy(
                        view = next, notice = "Finished activity cleared. Storage savings are preserved.",
                    )
                }
            } catch (error: ApiException) {
                writeFailed(error)
            } finally {
                state.update { it.copy(busy = false) }
            }
        }
    }
    fun save(retry: Boolean = false, reviewed: ConversionUi = state.value) {
        val snapshot = state.value
        if (!snapshot.canEdit) return
        if (retry && !reviewed.canRetry || !retry && !reviewed.canSave) return
        val policy = reviewed.draft ?: return
        val before = reviewed.view?.base ?: return
        if (snapshot.view?.base != before) {
            state.update { it.copy(conflict = true, notice = null) }
            return
        }
        if (snapshot.draft != policy) return
        generation += 1
        val operation = if (retry) ConversionOperation.Retry else ConversionOperation.Save
        state.update { it.copy(busy = true, error = null, notice = null, operation = operation) }
        viewModelScope.launch {
            try {
                val latest = withContext(Dispatchers.IO) { api.reviewConversion(id, before) }
                if (latest.base != before) {
                    state.update { it.copy(view = latest, conflict = true) }
                    return@launch
                }
                val next = withContext(Dispatchers.IO) {
                    val response = if (retry) api.retryLibraryConversion(id, before.token)
                    else api.saveLibraryConversion(id, policy, before.token)
                    api.reviewConversion(id, before, response)
                }
                state.update {
                    if (!next.confirms(before, policy)) it.copy(view = next, conflict = true)
                    else it.copy(
                        view = next, draft = next.policy,
                        notice = if (retry) "Stopped conversions will be checked again." else "Changes saved.",
                    )
                }
            } catch (error: ApiException) {
                if (error.status == 409) {
                    state.update { it.copy(conflict = true) }
                    load()
                } else writeFailed(error)
            } finally {
                state.update { it.copy(busy = false) }
            }
        }
    }

    private fun writeFailed(error: ApiException) {
        state.update {
            if (error.status in listOf(401, 403, 404)) ConversionUi(loadError = error.message)
            else if (error.code == ApiException.CODE_UNEXPECTED) it.copy(loadError = error.message)
            else it.copy(error = error.message)
        }
    }
}

@Composable
internal fun LibraryConversionRoute(
    api: ApiClient,
    id: String,
    bottomClearance: Dp,
    active: Boolean,
    onBack: () -> Unit,
    pendingExit: (() -> Unit)?,
    onCancelExit: () -> Unit,
    showRetry: Boolean,
) {
    val model: ConversionModel = viewModel(key = "conversion $id", factory = viewModelFactory { initializer { ConversionModel(api, id) } })
    // Callbacks must capture the rendered values, even if a poll wins the race with a tap.
    val state = model.state.collectAsStateWithLifecycle().value
    BackHandler(enabled = active, onBack = onBack)
    // A save may already have reached the server. Wait for its outcome before
    // deciding whether there is a draft to discard.
    if (pendingExit != null && !state.busy) {
        if (state.dirty) {
            ConfirmDialog(
                title = "Discard changes?",
                text = "Your changes to video conversion settings won’t be saved.",
                confirm = "Discard",
                onConfirm = pendingExit,
                onDismiss = onCancelExit,
                destructive = true,
            )
        } else {
            LaunchedEffect(pendingExit) { pendingExit() }
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(lifecycle, model, reload) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (isActive) {
                model.refresh()
                if (model.state.value.view == null) break
                delay(2_000)
            }
        }
    }
    LibraryConversionPage(
        state, { model.change(it, state) }, { model.save(reviewed = state) }, { model.save(true, state) }, onBack, bottomClearance,
        { model.clearActivity(state) }, onReload = { reload++ }, onUseLatest = model::useLatest, showRetry = showRetry,
    )
}

@Composable
internal fun LibraryConversionPage(
    state: ConversionUi,
    onChange: (ConversionPolicy) -> Unit,
    onSave: () -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    bottomClearance: Dp = 24.dp,
    onClearActivity: () -> Unit = {},
    name: String = "Video library",
    onReload: () -> Unit = {},
    onUseLatest: () -> Unit = {},
    showRetry: Boolean = false,
) {
    PageWithTopBar(Modifier.fillMaxSize().background(Popcorn.colors.page), header = {
        PageTopBar("Video conversion", onBack = onBack)
    }) { top ->
        val scroll = rememberScrollState()
        LaunchedEffect(state.loadError, state.conflict) {
            if (state.loadError != null || state.conflict) scroll.scrollTo(0)
        }
        // Focus and bringIntoView must use the area clear of the header and floating dock.
        Column(Modifier.fillMaxSize().padding(top = top, bottom = bottomClearance)
            .verticalScroll(scroll).padding(horizontal = Popcorn.spacing.gutter)) {
            val p = state.draft
            val view = state.view
            if (p == null || view == null) {
                if (state.loadError != null) LoadFailed(state.loadError, onReload, Modifier.conversionAlert(state.loadError))
                else Text("Loading conversion settings…", modifier = Modifier.padding(vertical = 24.dp))
                return@Column
            }
            if (state.loadError != null) {
                FieldError("Showing the last update. ${state.loadError}", Modifier.conversionAlert(state.loadError).padding(8.dp))
                SecondaryButton("Try again", onClick = onReload, enabled = !state.busy)
            } else if (state.conflict) {
                val message = "These settings changed elsewhere. Load the latest settings before editing again."
                FieldError(message, Modifier.conversionAlert(message).padding(8.dp))
                SecondaryButton("Load latest settings", onClick = onUseLatest, enabled = !state.busy)
            }
            val libraryName = view.libraryName ?: name
            FormSection(libraryName, "Applies to existing videos and completed downloads.", first = true) {
                if (showRetry) RetryControls(state, view, onRetry, onUseLatest, showStatus = true)
                SwitchRow("Automatic conversion", checked = p.enabled, onCheckedChange = { onChange(p.copy(enabled = it)) },
                    enabled = state.canEdit, horizontalPadding = 0.dp)
                Text(MKV_EXPLANATION, style = Popcorn.type.metadata, color = Popcorn.colors.textMuted)
                Spacer(Modifier.height(Popcorn.spacing.xs))
                Text("Titles, folders, favourites and watch progress stay intact. HDR and rotated videos stay as they are.", style = Popcorn.type.metadata, color = Popcorn.colors.textMuted)
            }
            FormSection("Format and quality", "Re-encoding can reduce picture quality. Higher quality keeps more detail.") {
                ConversionChoices("Video format", listOf("av1" to "AV1", "hevc" to "H.265 (HEVC)"), p.codec, state.canEdit) { onChange(p.copy(codec = it)) }
                ConversionChoices("Quality", listOf("high" to "Higher quality", "balanced" to "Balanced", "small" to "Smaller files"), p.quality, state.canEdit) { onChange(p.copy(quality = it)) }
            }
            FormSection("Processing", "Runs on this server. Automatic prefers a tested GPU, with CPU fallback when no compatible GPU is available.") {
                ConversionChoices("Use", listOf("auto" to "Automatic", "hardware" to "GPU only", "cpu" to "CPU only"), p.compute, state.canEdit) { onChange(p.copy(compute = it)) }
                val encoder = view.encoders.firstOrNull { it.codec == p.codec && (p.compute == "auto" || it.hardware == (p.compute == "hardware")) }
                Text(encoder?.let { "Available: ${it.label}" } ?: "No working encoder for this choice. Only compatible streams can be copied.", style = Popcorn.type.metadata, color = Popcorn.colors.textMuted)
                Spacer(Modifier.height(Popcorn.spacing.xs))
                Text("Turning conversion off stops active conversions safely. Completed replacements remain.", style = Popcorn.type.metadata, color = Popcorn.colors.textMuted)
            }
            Spacer(Modifier.height(16.dp))
            var confirming by remember(view.base, libraryName, p, state.canSave) { mutableStateOf(false) }
            ConversionActionRow(state, ConversionOperation.Save) { busy ->
                PrimaryButton("Save changes", onClick = { confirming = true }, enabled = state.canSave, busy = busy)
            }
            if (confirming && state.canSave) {
                ConversionConfirmation(libraryName, view.policy, p, state.canSave, {
                    confirming = false
                    onSave()
                }, { confirming = false })
            }
            FormSection("Storage savings", "Verified replacements for videos still in this library.") {
                StorageSummary(view.savings)
            }
            val waiting = when {
                !view.policy.enabled -> "Automatic conversion is off."
                view.pending == 1 -> "1 video waiting to be checked."
                else -> "${view.pending} videos waiting to be checked."
            }
            FormSection("Activity", waiting) {
                val canClear = state.canEdit && view.jobs.any { it.finished }
                var clearing by remember(view.base, libraryName, canClear) { mutableStateOf(false) }
                ConversionActionRow(state, ConversionOperation.Clear) { busy ->
                    SecondaryButton("Clear finished activity", onClick = { clearing = true }, enabled = canClear, busy = busy)
                }
                if (clearing && canClear) {
                    ConfirmDialog(
                        title = "Clear finished activity?", confirm = "Clear activity",
                        onConfirm = { clearing = false; onClearActivity() },
                        onDismiss = { clearing = false },
                    ) {
                        Text("Hides finished entries in $libraryName. Active work and storage savings stay.",
                            Modifier.verticalScroll(rememberScrollState()))
                    }
                }
                Text("Clears finished entries. Active tasks and storage savings stay.", style = Popcorn.type.metadata, color = Popcorn.colors.textMuted)
                if (view.jobs.isEmpty()) Text("No recent activity.", color = Popcorn.colors.textMuted)
                view.jobs.forEach { job ->
                    ActivityRow(job, gutter = 0.dp)
                }
                if (!showRetry) RetryControls(state, view, onRetry, onUseLatest)
            }
        }
    }
}

@Composable
private fun RetryControls(
    state: ConversionUi, view: LibraryConversion, onRetry: () -> Unit, onUseLatest: () -> Unit,
    showStatus: Boolean = false,
) {
    val retryable = view.retryable > 0 || view.jobs.any { it.stopped }
    if (retryable && state.canSave) {
        Text("Save or undo your changes before retrying.", style = Popcorn.type.metadata, color = Popcorn.colors.textMuted)
        SecondaryButton("Undo changes", onClick = onUseLatest)
    } else if (showStatus && state.canEdit && state.notice == null) {
        val message = when {
            !retryable -> "No stopped conversions to retry."
            !view.policy.enabled -> "Automatic conversion is off."
            else -> "Retries all stopped conversions in this library, including hidden entries."
        }
        Text(message, style = Popcorn.type.metadata, color = Popcorn.colors.textMuted)
    }
    ConversionActionRow(state, ConversionOperation.Retry) { busy ->
        if (retryable) SecondaryButton("Retry stopped conversions", onClick = onRetry, enabled = state.canRetry, busy = busy)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ConversionActionRow(state: ConversionUi, operation: ConversionOperation, button: @Composable (Boolean) -> Unit) {
    val reveal = remember { BringIntoViewRequester() }
    val message = (state.error ?: state.notice).takeIf {
        state.operation == operation && !state.conflict && state.loadError == null
    }
    Column(Modifier.bringIntoViewRequester(reveal)) {
        if (message != null) {
            LaunchedEffect(message) {
                withFrameNanos { } // Measure the new message and button together before scrolling.
                reveal.bringIntoView()
            }
            if (state.error != null) {
                FieldError(message, Modifier.conversionAlert(message).padding(8.dp))
            } else {
                Text(message, Modifier.padding(vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite })
            }
        }
        button(state.busy && state.operation == operation)
    }
}

@Composable
private fun ConversionChoices(label: String, options: List<Pair<String, String>>, value: String, enabled: Boolean, onChange: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().selectableGroup().padding(bottom = Popcorn.spacing.s)) {
        Text(label, style = Popcorn.type.action, modifier = Modifier.semantics { heading() })
        options.forEach { (key, title) ->
            RadioRow(title, selected = value == key, onClick = { onChange(key) }, enabled = enabled)
        }
    }
}
