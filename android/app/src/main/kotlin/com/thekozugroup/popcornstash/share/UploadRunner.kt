package com.thekozugroup.popcornstash.share

import com.thekozugroup.popcornstash.data.api.ApiClient
import com.thekozugroup.popcornstash.data.api.ApiException
import com.thekozugroup.popcornstash.data.api.UploadCreate
import com.thekozugroup.popcornstash.data.api.UploadStarted
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException

/** How a batch ended. */
sealed interface UploadOutcome {
    /** Every file arrived; the server sorts them on its own. */
    data class Done(val count: Int) : UploadOutcome

    /** Nobody, or someone else, is signed in now: nothing was sent and the batch is dropped. */
    data object NotSignedIn : UploadOutcome

    /** The batch was stopped (by the person, or by signing out). */
    data object Stopped : UploadOutcome

    /** The sharing app's read grant is gone: "Share the file again to finish uploading." */
    data class SourceGone(val name: String) : UploadOutcome

    /** A changed file cannot safely continue this upload. */
    data object SourceChanged : UploadOutcome

    /** The server refused a file, with its sentence. */
    data class Failed(val message: String) : UploadOutcome

    /** The connection dropped: try the whole batch again later; done files are skipped. */
    data class RetryLater(val message: String, val verificationUnavailable: Boolean = false) : UploadOutcome

    /** The server may still finish after the phone stops checking. */
    data object PublicationUnconfirmed : UploadOutcome
}

/**
 * Uploads one confirmed batch, file by file, keeping each file's upload id and whether it is
 * done in [store], so a job that is stopped and started again continues where it was.
 *
 * [apiFor] answers the API of the signed-in session only when it is the person who confirmed
 * the batch, on the same server; otherwise nothing is sent. The batch's file in [store] is
 * also the switch that keeps it going: once it is gone (signed out, or stopped), no further
 * file data is sent. A late creation reply may still need a DELETE.
 */
class UploadRunner(
    private val store: UploadBatchStore,
    private val apiFor: suspend (UploadBatch) -> ApiClient?,
    private val open: (SharedFile) -> ChunkSource,
    private val measure: (SharedFile) -> Long,
    private val uploader: (ApiClient) -> Uploader = { Uploader(it) },
) {
    suspend fun run(batchId: String, onProgress: suspend (UploadBatchProgress) -> Unit): UploadOutcome {
        // A replacement worker can start while the interrupted worker is still saving
        // the create reply. Wait for its id before reading the batch or creating another.
        store.creation(batchId)?.await()
        currentCoroutineContext().ensureActive()
        val first = store.load(batchId) ?: return UploadOutcome.Stopped
        val api = apiFor(first) ?: run {
            store.delete(batchId)
            return UploadOutcome.NotSignedIn
        }
        val sizes = first.files.map { it.size }.toMutableList()
        val sent = LongArray(first.files.size) { index -> if (first.files[index].done) sizes[index] ?: 0 else 0 }
        suspend fun report(batch: UploadBatch) {
            val total = if (sizes.all { it != null }) sizes.sumOf { it ?: 0 } else null
            onProgress(
                UploadBatchProgress(
                    id = batch.id,
                    names = batch.files.map { it.name },
                    doneFiles = batch.files.count { it.done },
                    sentBytes = sent.sum(),
                    totalBytes = total,
                    waiting = false,
                    publishing = batch.files.any { it.publishing },
                ),
            )
        }
        report(first)
        for (index in first.files.indices) {
            val batch = store.load(batchId) ?: return UploadOutcome.Stopped
            val file = batch.files[index]
            if (file.done) continue
            val source = lazy { open(file) }
            try {
                val size = uploader(api).upload(
                    file = file,
                    measure = { measure(file) },
                    source = source,
                    create = { request -> createUpload(api, batchId, index, request) },
                    onSent = { bytes -> sent[index] = bytes },
                    stillWanted = { store.load(batchId) != null },
                )
                sizes[index] = size
                sent[index] = size
                val updated = try {
                    store.update(batchId, index) { it.copy(done = true, size = size, publishing = false) } ?: return UploadOutcome.Stopped
                } catch (_: IOException) {
                    // The server already accepted /complete. Retrying could duplicate this file.
                    store.delete(batchId)
                    return UploadOutcome.Failed("File uploaded, but this phone couldn’t save progress. Check Downloads.")
                }
                report(updated)
            } catch (e: CancellationException) {
                throw e
            } catch (_: UploadStoppedException) {
                return UploadOutcome.Stopped
            } catch (e: UploadPublishingException) {
                if (!file.publishing) {
                    try {
                        store.update(batchId, index) { it.copy(publishing = true, size = e.size) }
                            ?: return UploadOutcome.Stopped
                    } catch (_: IOException) {
                        // Never retry from the older, writable receipt.
                        store.delete(batchId)
                        return UploadOutcome.PublicationUnconfirmed
                    }
                }
                currentCoroutineContext().ensureActive()
                return UploadOutcome.RetryLater("Finishing upload")
            } catch (_: SourceChangedException) {
                // End the local job only. No DELETE, replacement POST or automatic retry.
                currentCoroutineContext().ensureActive()
                if (store.load(batchId) == null) return UploadOutcome.Stopped
                store.delete(batchId)
                return UploadOutcome.SourceChanged
            } catch (_: VerificationUnavailableException) {
                // An older server can still own the partial. Keep its id and grants.
                return UploadOutcome.RetryLater("The server could not verify this upload.", verificationUnavailable = true)
            } catch (_: SourceUnreadableException) {
                currentCoroutineContext().ensureActive()
                return gone(api, batchId, index, file)
            } catch (_: IOException) {
                return UploadOutcome.RetryLater("Could not save upload progress on this phone.")
            } catch (e: ApiException) {
                currentCoroutineContext().ensureActive()
                if (store.load(batchId) == null) return UploadOutcome.Stopped
                if (e is ResumableUploadException || e.isNetwork || e.status in RETRY_STATUSES) {
                    return UploadOutcome.RetryLater(e.message)
                }
                if (file.publishing) {
                    store.delete(batchId)
                    return UploadOutcome.PublicationUnconfirmed
                }
                // Never delete on the strength of an untrusted status or a rejected session.
                if (e.code == ApiException.CODE_UNEXPECTED || e.status in setOf(401, 403, 404)) {
                    store.delete(batchId)
                } else {
                    drop(api, batchId, index)
                }
                return UploadOutcome.Failed(e.message)
            } finally {
                if (source.isInitialized()) runCatching { source.value.close() }
            }
        }
        val finished = store.load(batchId) ?: return UploadOutcome.Stopped
        store.delete(batchId)
        return UploadOutcome.Done(finished.files.size)
    }

    /** Only the create handshake survives worker cancellation. Never shield file transfer. */
    private suspend fun createUpload(api: ApiClient, batchId: String, index: Int, request: UploadCreate): UploadStarted {
        val pending = store.beginCreation(batchId, index)
        var cleaned = false
        try {
            return withContext(NonCancellable) {
                val started = api.startUpload(request)
                val saved = try {
                    synchronized(store) {
                        if (store.creation(batchId) !== pending) throw UploadStoppedException()
                        store.update(batchId, index) {
                            it.copy(uploadId = started.id, size = request.size, unresolvedCreates = it.unresolvedCreates - 1)
                        }
                    }
                } catch (e: UploadStoppedException) {
                    throw e
                } catch (e: IOException) {
                    api.deletePartial(started.id)
                    throw e
                }
                if (saved == null) {
                    // Stop took the batch before we could save the id. We own this DELETE.
                    cleaned = api.deletePartial(started.id)
                    throw UploadStoppedException()
                }
                started
            }
        } finally {
            store.endCreation(batchId, pending)
            pending.complete(cleaned)
            currentCoroutineContext().ensureActive()
        }
    }

    private suspend fun gone(api: ApiClient, batchId: String, index: Int, file: SharedFile): UploadOutcome {
        drop(api, batchId, index)
        return UploadOutcome.SourceGone(file.name)
    }

    /** Ends the batch: the server deletes the part of the file it already has. */
    private suspend fun drop(api: ApiClient, batchId: String, index: Int) {
        val uploadId = store.load(batchId)?.files?.getOrNull(index)?.uploadId
        store.delete(batchId)
        if (uploadId != null) api.deletePartial(uploadId)
    }

    private companion object {
        val RETRY_STATUSES = setOf(408, 429, 500, 502, 503, 504)
    }
}
