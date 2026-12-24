package com.thekozugroup.popcornstash.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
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
import com.thekozugroup.popcornstash.ui.components.LoadFailed
import com.thekozugroup.popcornstash.ui.components.PageTopBar
import com.thekozugroup.popcornstash.ui.components.PageWithTopBar
import com.thekozugroup.popcornstash.ui.components.PrimaryButton
import com.thekozugroup.popcornstash.ui.components.SecondaryButton
import com.thekozugroup.popcornstash.ui.theme.Popcorn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class ConversionUi(
    val view: LibraryConversion? = null,
    val draft: ConversionPolicy? = null,
    val busy: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
    val loadError: String? = null,
    val conflict: Boolean = false,
)

internal class ConversionModel(private val api: ApiClient, private val id: String) : ViewModel() {
    val state = MutableStateFlow(ConversionUi())
    private var generation = 0
    suspend fun refresh() {
        if (state.value.busy) return
        val epoch = generation
        try {
            val view = withContext(Dispatchers.IO) { api.libraryConversion(id) }
            if (epoch == generation) state.update {
                val dirty = it.draft != null && it.draft != it.view?.policy
                it.copy(
                    view = view, draft = if (dirty) it.draft else view.policy, loadError = null,
                    conflict = dirty && (it.conflict || it.view?.policy != view.policy),
                )
            }
        } catch (error: ApiException) {
            if (epoch == generation) state.update {
                if (error.status in listOf(401, 403, 404)) ConversionUi(loadError = error.message)
                else it.copy(loadError = error.message)
            }
        }
    }
    fun useLatest() { state.update { it.copy(draft = it.view?.policy, conflict = false, error = null) } }
    fun change(policy: ConversionPolicy) { state.update { it.copy(draft = policy, notice = null) } }
    fun clearActivity() {
        if (state.value.busy || state.value.loadError != null) return
        generation += 1
        state.update { it.copy(busy = true, error = null, notice = null) }
        viewModelScope.launch {
            try {
                val next = withContext(Dispatchers.IO) { api.clearLibraryConversionActivity(id) }
                state.update {
                    it.copy(
                        view = next, notice = "Finished activity cleared. Storage savings are preserved.",
                        conflict = it.conflict || it.view?.policy != next.policy,
                    )
                }
            } catch (error: ApiException) {
                writeFailed(error)
            } finally {
                state.update { it.copy(busy = false) }
            }
        }
    }
    fun save(retry: Boolean = false) {
        val policy = state.value.draft ?: return
        val before = state.value.view?.policy ?: return
        if (!retry && (state.value.conflict || policy == before)) return
        if (state.value.busy || state.value.loadError != null) return
        generation += 1
        state.update { it.copy(busy = true, error = null, notice = null) }
        viewModelScope.launch {
            try {
                val latest = withContext(Dispatchers.IO) { api.libraryConversion(id) }
                if (latest.policy != before) {
                    state.update { it.copy(view = latest, conflict = true) }
                    return@launch
                }
                val next = withContext(Dispatchers.IO) {
                    if (retry) api.retryLibraryConversion(id) else api.saveLibraryConversion(id, policy)
                }
                state.update { it.copy(view = next, draft = if (retry) it.draft else next.policy, notice = if (retry) "Stopped conversions will be checked again." else "Changes saved.") }
            } catch (error: ApiException) {
                writeFailed(error)
            } finally {
                state.update { it.copy(busy = false) }
            }
        }
    }

    private fun writeFailed(error: ApiException) {
        state.update {
            if (error.status in listOf(401, 403, 404)) ConversionUi(loadError = error.message)
            else it.copy(error = error.message)
        }
    }
}

@Composable
internal fun LibraryConversionRoute(api: ApiClient, id: String, onBack: () -> Unit, bottomClearance: Dp, name: String) {
    val model: ConversionModel = viewModel(key = "conversion $id", factory = viewModelFactory { initializer { ConversionModel(api, id) } })
    val state by model.state.collectAsStateWithLifecycle()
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
        state, model::change, { model.save() }, { model.save(true) }, onBack, bottomClearance,
        model::clearActivity, name, onReload = { reload++ }, onUseLatest = model::useLatest,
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
    name: String = "this library",
    onReload: () -> Unit = {},
    onUseLatest: () -> Unit = {},
) {
    PageWithTopBar(Modifier.fillMaxSize().background(Popcorn.colors.page), header = {
        PageTopBar("Video conversion", onBack = onBack)
    }) { top ->
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = top).padding(horizontal = Popcorn.spacing.gutter).padding(bottom = bottomClearance)) {
            state.error?.let { Text(it, color = Popcorn.colors.error, modifier = Modifier.padding(vertical = 16.dp)) }
            val p = state.draft
            val view = state.view
            if (p == null || view == null) {
                if (state.loadError != null) LoadFailed(state.loadError, onReload)
                else Text("Loading conversion settings…", modifier = Modifier.padding(vertical = 24.dp))
                return@Column
            }
            state.loadError?.let { FieldError("Showing the last update. $it") }
            FormSection("Automatic conversion", "Applies to existing videos and new imports after downloads finish.", first = true) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text("Convert this library automatically", style = Popcorn.type.action, modifier = Modifier.weight(1f))
                    Switch(modifier = Modifier.semantics { contentDescription = "Convert this library automatically" }, checked = p.enabled, onCheckedChange = { onChange(p.copy(enabled = it)) }, enabled = !state.busy)
                }
                Text(MKV_EXPLANATION, style = Popcorn.type.metadata, color = Popcorn.colors.textMuted)
                Spacer(Modifier.height(Popcorn.spacing.xs))
                Text("Titles, folders, favourites and watch progress stay with the video. HDR and rotated videos are kept unchanged.", style = Popcorn.type.metadata, color = Popcorn.colors.textMuted)
            }
            FormSection("Format and quality", "Re-encoding can reduce picture quality. Higher quality keeps more detail.") {
                ConversionChoices("Video format", listOf("av1" to "AV1", "hevc" to "H.265 (HEVC)"), p.codec, !state.busy) { onChange(p.copy(codec = it)) }
                ConversionChoices("Quality", listOf("high" to "Higher quality", "balanced" to "Balanced", "small" to "Smaller files"), p.quality, !state.busy) { onChange(p.copy(quality = it)) }
            }
            FormSection("Processing", "Runs on this server. Automatic prefers a tested GPU, with CPU fallback when no compatible GPU is available.") {
                ConversionChoices("Use", listOf("auto" to "Automatic", "hardware" to "GPU only", "cpu" to "CPU only"), p.compute, !state.busy) { onChange(p.copy(compute = it)) }
                val encoder = view.encoders.firstOrNull { it.codec == p.codec && (p.compute == "auto" || it.hardware == (p.compute == "hardware")) }
                Text(encoder?.let { "Available: ${it.label}" } ?: "No working encoder for this choice. Only compatible streams can be copied.", style = Popcorn.type.metadata, color = Popcorn.colors.textMuted)
                Spacer(Modifier.height(Popcorn.spacing.xs))
                Text("Turning conversion off stops active conversions safely. Completed replacements remain.", style = Popcorn.type.metadata, color = Popcorn.colors.textMuted)
            }
            Spacer(Modifier.height(16.dp))
            var confirming by remember(view.policy, p) { mutableStateOf(false) }
            val canSave = !state.busy && !state.conflict && state.loadError == null && p != view.policy
            if (state.conflict) {
                FieldError("These settings changed elsewhere. Load the latest settings before editing again.")
                SecondaryButton("Load latest settings", onClick = onUseLatest)
            }
            PrimaryButton(if (state.busy) "Saving…" else "Save changes", onClick = { confirming = true }, enabled = canSave)
            if (confirming) {
                ConversionConfirmation(name, view.policy, p, canSave, {
                    confirming = false
                    onSave()
                }, { confirming = false })
            }
            state.notice?.let { Text(it, modifier = Modifier.padding(vertical = 16.dp)) }
            FormSection("Storage savings", "Verified replacements for videos still in this library.") {
                ConversionStorageSavings(view.savings)
            }
            FormSection("Activity", if (view.policy.enabled) "${view.pending} videos waiting to be checked." else "Automatic conversion is off.") {
                SecondaryButton("Clear finished activity", onClick = onClearActivity, enabled = !state.busy && state.loadError == null && view.jobs.any { it.finished })
                Text("Clears finished entries. Active tasks and storage savings stay.", style = Popcorn.type.metadata, color = Popcorn.colors.textMuted)
                if (view.jobs.isEmpty()) Text("No recent activity.", color = Popcorn.colors.textMuted)
                view.jobs.forEach { job ->
                    ActivityRow(job, gutter = 0.dp)
                }
                if (view.retryable > 0 || view.jobs.any { it.state == "failed" || it.state == "cancelled" }) SecondaryButton("Retry stopped conversions", onClick = onRetry, enabled = !state.busy && state.loadError == null && view.policy.enabled)
            }
        }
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

@Composable
private fun ConversionStorageSavings(savings: ConversionSavings) {
    val original = com.thekozugroup.popcornstash.feature.downloads.formatBytes(savings.originalBytes)
    val current = com.thekozugroup.popcornstash.feature.downloads.formatBytes(savings.currentBytes)
    val saved = com.thekozugroup.popcornstash.feature.downloads.formatBytes(savings.savedBytes)
    val percent = java.text.NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }.format(savings.percent)
    val fraction = if (savings.originalBytes > 0) (savings.currentBytes.toDouble() / savings.originalBytes).toFloat().coerceIn(0f, 1f) else 0f
    Column(
        Modifier.fillMaxWidth().background(Popcorn.colors.subtle, Popcorn.shapes.panel).padding(Popcorn.spacing.gutter),
        verticalArrangement = Arrangement.spacedBy(Popcorn.spacing.xs),
    ) {
        Text("Space saved: $saved · $percent%", style = Popcorn.type.section.copy(fontFeatureSettings = "tnum"))
        Text("Original size: $original", style = Popcorn.type.metadata, color = Popcorn.colors.textMuted)
        Text("Current size: $current", style = Popcorn.type.metadata, color = Popcorn.colors.textMuted)
        LinearProgressIndicator(
            progress = { fraction }, gapSize = 0.dp, drawStopIndicator = {},
            modifier = Modifier.fillMaxWidth().height(6.dp).semantics {
                contentDescription = "Current storage $current of $original original. $saved saved, $percent percent."
            },
            color = Popcorn.colors.accent, trackColor = Popcorn.colors.outline,
        )
    }
}
