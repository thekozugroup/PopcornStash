package com.thekozugroup.popcornstash.share

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.thekozugroup.popcornstash.PopcornStashApplication
import com.thekozugroup.popcornstash.data.api.ApiClient
import com.thekozugroup.popcornstash.data.session.SessionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Uploads one confirmed share-sheet batch ([UploadRunner]) as a foreground job with a
 * progress notification. It runs only for the person who confirmed the batch, on the same
 * server; for anyone else, or nobody, it sends nothing and drops the batch.
 */
class UploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val notifications = UploadNotifications(context)
    private val batchId: String? get() = inputData.getString(KEY_BATCH)

    override suspend fun getForegroundInfo(): ForegroundInfo =
        notifications.foreground(batchId ?: "unknown", startingProgress(), stopIntent())

    override suspend fun doWork(): Result {
        val id = batchId ?: return Result.failure()
        val app = applicationContext as? PopcornStashApplication ?: return Result.failure()
        val queue = app.container.uploads
        // Kept for the read grants: the runner forgets the batch itself once it ends.
        val batch = queue.store.load(id) ?: return Result.success()
        // A long upload outlives the app on screen; without a foreground service it would be cut off.
        runCatching { setForeground(notifications.foreground(id, startingProgress(), stopIntent())) }
        var lastNotified = 0L
        val runner = UploadRunner(
            store = queue.store,
            apiFor = { batch -> apiFor(app, batch) },
            open = { file -> ContentChunkSource(applicationContext.contentResolver, file.uri.toUri(), file) },
            measure = { file -> ContentChunkSource(applicationContext.contentResolver, file.uri.toUri()).use { it.measure() } },
        )
        return runAttempt(queue, batch) {
            runner.run(id) { progress ->
                setProgress(
                    workDataOf(
                        KEY_BATCH to id,
                        KEY_SENT to progress.sentBytes,
                        KEY_TOTAL to (progress.totalBytes ?: -1L),
                        KEY_DONE to progress.doneFiles,
                    ),
                )
                val now = System.currentTimeMillis()
                if (now - lastNotified >= NOTIFY_EVERY_MS) {
                    lastNotified = now
                    notifications.update(id, progress, stopIntent())
                }
            }
        }
    }

    internal suspend fun runAttempt(queue: UploadQueue, batch: UploadBatch, run: suspend () -> UploadOutcome): Result {
        val id = batch.id
        val outcome = try {
            currentCoroutineContext().ensureActive()
            // Work may start long after the previous retry was scheduled. Check the saved
            // batch before any request as well as when deciding to schedule the next retry.
            val result = if (eligible(batch, runAttemptCount)) run()
                else if (batch.files.any { it.publishing }) UploadOutcome.PublicationUnconfirmed
                else UploadOutcome.Failed("Upload expired. Check Downloads before sharing again.")
            if (result is UploadOutcome.RetryLater) currentCoroutineContext().ensureActive()
            result
        } catch (e: CancellationException) {
            // WorkManager can interrupt a job when connectivity changes. Only an explicit
            // Stop or session teardown owns cancellation of the batch and its read grants.
            notifications.cancel(id)
            throw e
        }
        val final = if (outcome is UploadOutcome.RetryLater) {
            // The runner can have learned that publication started during this attempt.
            val current = queue.store.load(id)
            when {
                current == null -> UploadOutcome.Stopped
                eligible(current, runAttemptCount + 1) -> {
                    if (outcome.verificationUnavailable) notifications.finished(id, outcome) else notifications.cancel(id)
                    return Result.retry()
                }
                current.files.any { it.publishing } -> UploadOutcome.PublicationUnconfirmed
                else -> UploadOutcome.Failed(outcome.message)
            }
        } else outcome
        queue.store.delete(id)
        queue.release(batch)
        notifications.finished(id, final)
        return if (final is UploadOutcome.Done) Result.success() else Result.failure()
    }

    // WorkManager's attempt counter includes network-constraint interruptions.
    // If a partial is known, retry that same upload through the server's recovery
    // window. Never extend the budget to send another potentially ambiguous POST.
    private fun eligible(batch: UploadBatch, attempt: Int): Boolean {
        if (attempt >= MAX_PARTIAL_ATTEMPTS) return false
        val age = System.currentTimeMillis() / 1000 - batch.createdAt
        if (batch.createdAt > 0 && age >= PARTIAL_LIFETIME_SECONDS) return false
        if (attempt <= MAX_ATTEMPTS) return true
        val pending = batch.files.firstOrNull { !it.done } ?: return false
        return !pending.uploadId.isNullOrBlank() && batch.createdAt > 0 && age >= 0
    }

    private fun startingProgress(): UploadBatchProgress? {
        val id = batchId ?: return null
        val app = applicationContext as? PopcornStashApplication ?: return null
        val batch = app.container.uploads.store.load(id) ?: return null
        val sizes = batch.files.map { it.size }
        return UploadBatchProgress(
            id = id,
            names = batch.files.map { it.name },
            doneFiles = batch.files.count { it.done },
            sentBytes = 0,
            totalBytes = if (sizes.all { it != null }) sizes.sumOf { it ?: 0 } else null,
            waiting = false,
            publishing = batch.files.any { it.publishing },
        )
    }

    private fun stopIntent() = batchId?.let {
        PendingIntent.getBroadcast(
            applicationContext,
            0,
            Intent(applicationContext, UploadStopReceiver::class.java)
                .setData(Uri.fromParts("upload-stop", it, null)),
            PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        const val KEY_BATCH = "batch"
        const val KEY_SENT = "sent"
        const val KEY_TOTAL = "total"
        const val KEY_DONE = "done"
        private const val NOTIFY_EVERY_MS = 1_000L
        private const val MAX_ATTEMPTS = 8
        private const val PARTIAL_LIFETIME_SECONDS = 7 * 86_400L
        // A separate cap bounds retries if the clock changes during the week.
        private const val MAX_PARTIAL_ATTEMPTS = 48

        /** The signed-in session's API, only when it is the person who confirmed [batch]. */
        suspend fun apiFor(app: PopcornStashApplication, batch: UploadBatch): ApiClient? {
            val sessions = app.container.sessions
            val state = withTimeoutOrNull(15_000) { sessions.state.first { it !is SessionState.Restoring } } ?: return null
            val session = (state as? SessionState.SignedIn)?.session ?: return null
            if (session.user.value.id != batch.userId || session.server.toString() != batch.server) return null
            return session.api
        }
    }
}

/** The notification targets one batch even if its worker has already been interrupted. */
class UploadStopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? PopcornStashApplication ?: return
        val id = intent.data?.takeIf { it.scheme == "upload-stop" }?.schemeSpecificPart ?: return
        val pending = goAsync()
        app.container.appScope.launch(Dispatchers.IO) {
            try {
                val queue = app.container.uploads
                val batch = queue.store.load(id) ?: return@launch
                // Leave time for both bounded cleanup steps before finishing the broadcast.
                val api = withTimeoutOrNull(2_000) { UploadWorker.apiFor(app, batch) } ?: return@launch
                queue.stop(id, api)
            } finally {
                pending.finish()
            }
        }
    }
}
