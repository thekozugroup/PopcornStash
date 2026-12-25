package com.thekozugroup.popcornstash.share

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import com.thekozugroup.popcornstash.PopcornStashApplication
import com.thekozugroup.popcornstash.data.session.SessionState
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** The upload job in the app's own process: it never uploads for someone who is not signed in. */
@RunWith(RobolectricTestRunner::class)
class UploadWorkerTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val app = context as PopcornStashApplication

    @Test
    fun schedulerInterruptionKeepsBatchAndReadGrant() = runBlocking {
        val revoked = mutableListOf<Uri>()
        val recording = object : ContextWrapper(context) {
            override fun revokeUriPermission(targetPackage: String, uri: Uri, modeFlags: Int) {
                revoked += uri
            }
        }
        val store = app.container.uploads.store
        val queue = UploadQueue(recording, store, this)
        val file = SharedFile("content://media/1", "first.txt", 10, uploadId = "u1")
        val batch = UploadBatch("interrupted", "u1", "Ana", "https://stash.example/", listOf(file))
        store.save(batch)
        val worker = TestListenableWorkerBuilder<UploadWorker>(context)
            .setInputData(workDataOf(UploadWorker.KEY_BATCH to batch.id))
            .build()
        val attempt = launch(start = CoroutineStart.UNDISPATCHED) {
            worker.runAttempt(queue, batch) { awaitCancellation() }
        }
        attempt.cancelAndJoin()
        assertEquals(batch, store.load(batch.id))
        assertTrue(revoked.isEmpty())
        worker.runAttempt(queue, batch) { UploadOutcome.Stopped }
        assertNull(store.load(batch.id))
        assertEquals(listOf(Uri.parse(file.uri)), revoked)
    }

    @Test
    fun onlyAnIdentifiedPartialCanOutliveTheOrdinaryRetryBudget() = runBlocking {
        val store = app.container.uploads.store
        val queue = UploadQueue(context, store, this)
        val now = System.currentTimeMillis() / 1000
        val file = SharedFile("content://media/2", "fixture.txt", 10, uploadId = "partial")
        val batch = UploadBatch("retry-partial", "u1", "Ana", "https://stash.example/", listOf(file), createdAt = now)
        var requests = 0
        suspend fun run(saved: UploadBatch, attempts: Int): ListenableWorker.Result {
            store.save(saved)
            val worker = TestListenableWorkerBuilder<UploadWorker>(context)
                .setInputData(workDataOf(UploadWorker.KEY_BATCH to saved.id))
                .setRunAttemptCount(attempts)
                .build()
            return worker.runAttempt(queue, saved) {
                requests++
                UploadOutcome.RetryLater("Connection interrupted.")
            }
        }
        assertEquals(ListenableWorker.Result.retry(), run(batch, 8))
        assertEquals(batch, store.load(batch.id))
        assertEquals(ListenableWorker.Result.failure(), run(batch.copy(createdAt = now - 7 * 86_400), 9))
        assertNull(store.load(batch.id))
        assertEquals(ListenableWorker.Result.failure(), run(batch.copy(files = listOf(file.copy(uploadId = null))), 8))
        assertNull(store.load(batch.id))
        assertEquals(ListenableWorker.Result.retry(), run(batch, 46))
        assertEquals(ListenableWorker.Result.failure(), run(batch, 47))
        assertEquals(4, requests)
        // A stale WorkManager record can still be launched. Never open the source or POST.
        assertEquals(ListenableWorker.Result.failure(), run(batch, 48))
        assertEquals(ListenableWorker.Result.failure(), run(batch.copy(createdAt = now - 7 * 86_400), 0))
        assertEquals(ListenableWorker.Result.failure(), run(batch.copy(files = listOf(file.copy(uploadId = null))), 9))
        assertEquals(4, requests)
        assertNull(store.load(batch.id))
        assertNull(store.load(batch.id))
    }

    @Test
    fun publicationChecksExpireWithPrivateGuidanceAndNoStopAction() = runBlocking {
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val queue = app.container.uploads
        val file = SharedFile("content://media/1", "fixture.txt", 10, uploadId = "u7", publishing = true)
        val batch = UploadBatch("publishing", "u1", "Ana", "https://stash.example/", listOf(file), System.currentTimeMillis() / 1000)
        queue.store.save(batch)
        fun worker(attempt: Int) = TestListenableWorkerBuilder<UploadWorker>(context)
            .setInputData(workDataOf(UploadWorker.KEY_BATCH to batch.id))
            .setRunAttemptCount(attempt)
            .build()
        val foreground = worker(46).getForegroundInfo().notification
        assertTrue(foreground.actions.isNullOrEmpty())
        assertEquals("Finishing upload", foreground.extras.getString(Notification.EXTRA_TITLE))
        val check = suspend { UploadOutcome.RetryLater("fixture.txt") }
        assertEquals(ListenableWorker.Result.retry(), worker(46).runAttempt(queue, batch, check))
        assertEquals(batch, queue.store.load(batch.id))
        assertEquals(ListenableWorker.Result.failure(), worker(47).runAttempt(queue, batch, check))
        assertNull(queue.store.load(batch.id))
        val expired = batch.copy(createdAt = batch.createdAt - 7 * 86_400)
        queue.store.save(expired)
        assertEquals(ListenableWorker.Result.failure(), worker(1).runAttempt(queue, expired) { error("Expired check") })
        assertNull(queue.store.load(batch.id))
        val notification = context.getSystemService(NotificationManager::class.java)!!.activeNotifications
            .single { it.tag == UploadNotifications.TAG && it.id == UploadNotifications.endId(batch.id) }.notification
        assertEquals("Upload not confirmed", notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("The server may still finish. Check Downloads and server storage before sharing again.",
            notification.extras.getString(Notification.EXTRA_TEXT))
    }

    @Test
    fun legacyVerificationKeepsReceiptAndGrantForABoundedRetry() = runBlocking {
        val revoked = mutableListOf<Uri>()
        val recording = object : ContextWrapper(context) {
            override fun revokeUriPermission(targetPackage: String, uri: Uri, modeFlags: Int) {
                revoked += uri
            }
        }
        val store = app.container.uploads.store
        val queue = UploadQueue(recording, store, this)
        val file = SharedFile("content://media/1", "fixture.txt", 10, uploadId = "known")
        val batch = UploadBatch("legacy", "u1", "Ana", "https://stash.example/", listOf(file), System.currentTimeMillis() / 1000)
        store.save(batch)
        val worker = TestListenableWorkerBuilder<UploadWorker>(context)
            .setInputData(workDataOf(UploadWorker.KEY_BATCH to batch.id))
            .setRunAttemptCount(8)
            .build()
        val paused = UploadOutcome.RetryLater("fixture.txt", verificationUnavailable = true)
        assertEquals(ListenableWorker.Result.retry(), worker.runAttempt(queue, batch) { paused })
        assertEquals(batch, store.load(batch.id))
        assertTrue(revoked.isEmpty())
        assertEquals("Upload paused" to "The server couldn’t verify this upload. Check for a server update.",
            UploadNotifications.endWords(paused))
        assertEquals(ListenableWorker.Result.failure(), worker.runAttempt(queue, batch) { UploadOutcome.SourceChanged })
        assertNull(store.load(batch.id))
        assertEquals(listOf(Uri.parse(file.uri)), revoked)
    }

    @Test
    fun notificationStopTargetsOnlyItsOwnBatch() = runBlocking {
        suspend fun stop(id: String) = checkNotNull(
            TestListenableWorkerBuilder<UploadWorker>(context)
                .setInputData(workDataOf(UploadWorker.KEY_BATCH to id))
                .build().getForegroundInfo().notification.actions.single().actionIntent,
        )

        val first = stop("batch-one")
        val second = stop("batch-two")
        assertTrue(first != second)
        val intent = shadowOf(first).savedIntent
        assertEquals(UploadStopReceiver::class.java.name, intent.component?.className)
        assertEquals("batch-one", intent.data?.schemeSpecificPart)
        assertEquals("batch-two", shadowOf(second).savedIntent.data?.schemeSpecificPart)
    }

    @Test
    fun withNobodySignedInTheJobSendsNothingAndForgetsTheBatch() = runBlocking {
        withTimeout(10_000) { app.container.sessions.state.first { it is SessionState.SignedOut } }
        val store = app.container.uploads.store
        store.save(
            UploadBatch(
                id = "batch-signed-out",
                userId = "u-ana",
                userName = "Ana Ribeiro",
                server = "https://stash.example.com/",
                files = listOf(SharedFile("content://media/external/images/1", "PXL_1.jpg", 10)),
            ),
        )
        val worker = TestListenableWorkerBuilder<UploadWorker>(context)
            .setInputData(workDataOf(UploadWorker.KEY_BATCH to "batch-signed-out"))
            .build()
        val result = worker.doWork()
        assertEquals(ListenableWorker.Result.failure(), result)
        assertNull(store.load("batch-signed-out"))
    }

    @Test
    fun aBatchThatIsGoneEndsTheJobQuietly() = runBlocking {
        val worker = TestListenableWorkerBuilder<UploadWorker>(context)
            .setInputData(workDataOf(UploadWorker.KEY_BATCH to "batch-gone"))
            .build()
        assertTrue(worker.doWork() is ListenableWorker.Result.Success)
    }
}
