package com.thekozugroup.popcornstash.share

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.await
import androidx.work.workDataOf
import com.thekozugroup.popcornstash.PopcornStashApplication
import com.thekozugroup.popcornstash.data.api.ApiClient
import com.thekozugroup.popcornstash.data.api.ApiException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

internal enum class UploadStop { Stopped, Inactive, CleanupUnconfirmed, Failed }

// The tab dispatches a stop asynchronously. Keep its receipts scoped to this queue, separate
// from row disappearance (a batch can also finish or fail while confirmation is open).
@OptIn(ExperimentalForInheritanceCoroutinesApi::class)
internal class UploadProgress(
    batches: StateFlow<List<UploadBatchProgress>>,
    val stops: Flow<Pair<String, UploadStop>>,
) : StateFlow<List<UploadBatchProgress>> by batches

/**
 * The share sheet's uploads (docs/architecture.md section 10, Share sheet): each confirmed
 * batch is a WorkManager job ([UploadWorker]) with a progress notification. A batch belongs
 * to the person who confirmed it: signing out stops every job and deletes what the server
 * holds of them ([stopAll]), and nothing of it is kept ([forget]).
 */
class UploadQueue(
    private val context: Context,
    val store: UploadBatchStore,
    scope: CoroutineScope,
) {
    private val work by lazy { WorkManager.getInstance(context) }
    private val stops = MutableSharedFlow<Pair<String, UploadStop>>()
    private val stopping = mutableSetOf<String>()

    /** Batches waiting or running, for the Downloads tab. */
    val progress: StateFlow<List<UploadBatchProgress>> by lazy {
        val batches = work.getWorkInfosByTagFlow(TAG)
            .map { infos -> infos.mapNotNull(::progressOf) }
            .stateIn(scope, SharingStarted.Eagerly, emptyList())
        UploadProgress(batches, stops)
    }

    /** Keeps [batch] and starts its job. The share sheet has already kept its read grants. */
    fun enqueue(batch: UploadBatch) {
        store.save(batch)
        val request = OneTimeWorkRequestBuilder<UploadWorker>()
            .setInputData(workDataOf(UploadWorker.KEY_BATCH to batch.id))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .addTag(TAG)
            .addTag(BATCH_TAG_PREFIX + batch.id)
            .build()
        work.enqueueUniqueWork(workName(batch.id), ExistingWorkPolicy.KEEP, request)
    }

    /** Downloads and the notification can both request Stop for the same batch. */
    suspend fun stop(batchId: String, api: ApiClient?) {
        if (!synchronized(stopping) { stopping.add(batchId) }) return
        try {
            val result = try {
                withContext(Dispatchers.IO) {
                    stopBatch(store, batchId, api, currentUserId(api), ::release) {
                        UploadNotifications(context).cancel(batchId)
                        work.cancelUniqueWork(workName(batchId)).await()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                UploadStop.Failed
            }
            stops.emit(batchId to result)
        } finally {
            synchronized(stopping) { stopping.remove(batchId) }
        }
    }

    /**
     * Signing out, while the session still works: every job stops and the server deletes the
     * partial uploads. The batch files go first, so a job between two chunks sends nothing more.
     */
    suspend fun stopAll(api: ApiClient) {
        stopForSignOut(store, api, currentUserId(api), ::release) {
            runCatching { work.cancelAllWorkByTag(TAG) }
        }
    }

    private fun currentUserId(api: ApiClient?): String? {
        val app = context.applicationContext as? PopcornStashApplication ?: return null
        val session = app.container.sessions.current ?: return null
        return session.user.value.id.takeIf { session.api === api }
    }

    /** The session ended (sign-out, a 401, someone else signing in): nothing of it stays. */
    fun forget() {
        store.all().forEach(::release)
        store.clear()
        // WorkManager may not be set up yet in a process that never uploaded anything.
        runCatching { work.cancelAllWorkByTag(TAG) }
        UploadNotifications(context).cancelAll()
    }

    /** Gives back the read grants the share sheet kept for [batch]. */
    fun release(batch: UploadBatch) {
        batch.files.forEach { file ->
            runCatching {
                context.revokeUriPermission(context.packageName, file.uri.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
    }

    private fun progressOf(info: WorkInfo): UploadBatchProgress? {
        if (info.state.isFinished) return null
        val batchId = info.tags.firstOrNull { it.startsWith(BATCH_TAG_PREFIX) }?.removePrefix(BATCH_TAG_PREFIX)
            ?: info.progress.getString(UploadWorker.KEY_BATCH)
            ?: return null
        val batch = store.load(batchId) ?: return null
        // The server now shows the parked file in Downloads. Only subsequent files
        // are still waiting on this phone and eligible for Stop.
        if (batch.files.any { it.publishing }) {
            val remaining = batch.files.filter { !it.done && !it.publishing }
            if (remaining.isEmpty()) return null
            return UploadBatchProgress(batch.id, remaining.map { it.name }, 0, 0, null, waiting = true, publishing = true)
        }
        val running = info.state == WorkInfo.State.RUNNING
        val sent = info.progress.getLong(UploadWorker.KEY_SENT, -1)
        val total = info.progress.getLong(UploadWorker.KEY_TOTAL, -1)
        val sizes = batch.files.map { it.size }
        return UploadBatchProgress(
            id = batch.id,
            names = batch.files.map { it.name },
            doneFiles = if (running) info.progress.getInt(UploadWorker.KEY_DONE, batch.files.count { it.done }) else batch.files.count { it.done },
            sentBytes = sent.coerceAtLeast(0),
            totalBytes = total.takeIf { it >= 0 } ?: if (sizes.all { it != null }) sizes.sumOf { it ?: 0 } else null,
            waiting = !running,
        )
    }

    companion object {
        const val TAG = "popcornstash-upload"
        const val BATCH_TAG_PREFIX = "batch:"

        fun workName(batchId: String) = "upload-$batchId"

        fun newBatchId(): String = UUID.randomUUID().toString()

        /** Where batches are kept: never backed up, deleted on sign-out. */
        fun storeDir(context: Context) = File(context.noBackupFilesDir, "uploads")
    }
}

internal suspend fun stopForSignOut(
    store: UploadBatchStore,
    api: ApiClient,
    userId: String?,
    release: (UploadBatch) -> Unit,
    cancelWork: () -> Unit,
) {
    val (batches, pending) = store.takeForSignOut()
    cancelWork()
    batches.forEach(release)
    withTimeoutOrNull(3_000) {
        for (batch in batches) {
            if (batch.userId != userId || batch.server != api.server.toString()) continue
            for (file in batch.files) {
                if (!file.done && !file.publishing) file.uploadId?.let { api.deletePartial(it) }
            }
        }
        pending.forEach { it.await() }
    }
}

internal suspend fun stopBatch(
    store: UploadBatchStore,
    batchId: String,
    api: ApiClient?,
    userId: String?,
    release: (UploadBatch) -> Unit,
    cancelWork: suspend () -> Unit,
): UploadStop {
    if (api == null || userId == null) return UploadStop.Failed
    // Take the latest upload ids and remove the runner's permission to continue atomically.
    val (batch, pending) = synchronized(store) {
        val current = store.load(batchId) ?: return UploadStop.Inactive
        if (current.userId != userId || current.server != api.server.toString()) return UploadStop.Failed
        // A stale notification must not interrupt a status-only job.
        if (current.files.any { it.publishing } && current.files.all { it.done || it.publishing }) return UploadStop.Failed
        store.delete(batchId)
        if (store.load(batchId) != null) return UploadStop.Failed
        current to store.creation(batchId)
    }
    release(batch)
    val cancelled = try {
        withTimeoutOrNull(3_000) { cancelWork() } != null
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        false
    }
    return withTimeoutOrNull(3_000) {
        var outcome = UploadStop.Stopped
        for (file in batch.files) {
            if (file.done || file.publishing) continue
            val id = file.uploadId ?: continue
            when (api.stopKnownUpload(id, file.size)) {
                UploadStop.Stopped -> Unit
                UploadStop.Inactive -> outcome = UploadStop.Inactive
                else -> return@withTimeoutOrNull UploadStop.Failed
            }
        }
        // A lost creation reply leaves no id and no way to send file data. A live
        // runner can still report a failed DELETE, which must not read as success.
        val unresolved = batch.files.sumOf { it.unresolvedCreates }
        when {
            !cancelled -> UploadStop.Failed
            outcome == UploadStop.Inactive || batch.files.all { it.done } -> UploadStop.Inactive
            unresolved == 0 -> UploadStop.Stopped
            pending == null -> UploadStop.CleanupUnconfirmed
            !pending.await() -> UploadStop.Failed
            unresolved > 1 -> UploadStop.CleanupUnconfirmed
            else -> UploadStop.Stopped
        }
    } ?: UploadStop.Failed
}

private suspend fun ApiClient.stopKnownUpload(id: String, size: Long?): UploadStop {
    try {
        cancelUpload(id)
    } catch (e: ApiException) {
        return if (e.status == 409) UploadStop.Inactive else UploadStop.Failed
    }
    // Older servers also return 204 when /complete won the race. Only a check
    // after DELETE can distinguish that result from a confirmed cancellation.
    val status = try {
        uploadStatus(id)
    } catch (_: ApiException) {
        return UploadStop.Failed
    }
    if (size != null && status.size != size) return UploadStop.Failed
    return when (status.state) {
        "cancelled" -> UploadStop.Stopped
        "complete" -> UploadStop.Inactive
        else -> UploadStop.Failed
    }
}

internal suspend fun ApiClient.deletePartial(id: String): Boolean = try {
    cancelUpload(id)
    true
} catch (_: ApiException) {
    false
}
