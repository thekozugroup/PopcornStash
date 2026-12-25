package com.thekozugroup.popcornstash.share

import com.thekozugroup.popcornstash.data.api.ApiClient
import com.thekozugroup.popcornstash.data.api.ApiException
import com.thekozugroup.popcornstash.data.api.DownloadKind
import com.thekozugroup.popcornstash.data.api.DownloadState
import com.thekozugroup.popcornstash.data.api.UploadCreate
import com.thekozugroup.popcornstash.data.api.UploadStarted
import com.thekozugroup.popcornstash.data.api.UploadStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okio.BufferedSink
import java.io.Closeable
import java.io.IOException
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/** One handle per attempt. Resumes read from zero to verify the prefix before appending. */
interface ChunkSource : Closeable {
    /** Reads up to [length] bytes from [offset]; fewer only at the end of the file. */
    @Throws(IOException::class)
    fun read(offset: Long, length: Int): ByteArray
}

/** The sharing app's read grant is gone (the app was killed, or the file was deleted). */
open class SourceUnreadableException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** A changed source is not a lost grant. Leave the server's partial untouched. */
internal class SourceChangedException : SourceUnreadableException("The shared file no longer matches this upload.")

internal class VerificationUnavailableException : Exception()

/** The upload was stopped here or on the server. Nothing more may be sent. */
class UploadStoppedException : IOException("The upload was stopped.")

/** Server owns publication. Yield to WorkManager rather than repeating /complete. */
internal class UploadPublishingException(val size: Long) : Exception()

/** GET confirmed a live upload, but this run exhausted its retries. */
internal class ResumableUploadException(error: ApiException) :
    ApiException(error.status, error.code, error.message, error.field, error.received)

/**
 * Sends one file through the resumable upload API (docs/architecture.md section 8):
 * `POST /api/uploads`, `PUT /api/uploads/:id?offset=` in the server's chunk size (16 MiB),
 * then `/complete`. A chunk that did not get through is tried again after 1, 2, 5, 10 and
 * 30 seconds; when the server holds a different amount (an earlier try did arrive) it goes
 * on from what the server has. After an interruption, `GET /api/uploads/:id` says where.
 */
class Uploader(
    private val api: ApiClient,
    private val retryDelays: List<Long> = listOf(1_000, 2_000, 5_000, 10_000, 30_000),
) {
    /**
     * Returns the completed byte count. A restarted job may no longer have read access,
     * so check the saved id before measuring or opening the file.
     * [onCreated] gets the upload id as soon as the server made it (kept so a restart
     * continues); [onSent] how many bytes the server holds. [stillWanted] is asked before
     * every request: false stops the upload with [UploadStoppedException].
     */
    suspend fun upload(
        file: SharedFile,
        measure: () -> Long,
        source: Lazy<ChunkSource>,
        onCreated: (String) -> Unit = {},
        onSent: (Long) -> Unit,
        stillWanted: () -> Boolean = { true },
        create: suspend (UploadCreate) -> UploadStarted = api::startUpload,
    ): Long {
        suspend fun check() {
            coroutineContext.ensureActive()
            if (!stillWanted()) throw UploadStoppedException()
        }
        fun read(offset: Long, length: Int): ByteArray {
            val bytes = try {
                source.value.read(offset, length)
            } catch (e: SourceUnreadableException) {
                throw e
            } catch (e: IOException) {
                throw SourceUnreadableException("The shared file could not be read.", e)
            }
            if (bytes.size != length) throw SourceChangedException()
            return bytes
        }
        suspend fun status(id: String, size: Long?): UploadStatus {
            check()
            val result = try {
                api.uploadStatus(id)
            } catch (e: ApiException) {
                if (e.isPublishing && size != null) throw UploadPublishingException(size)
                throw e
            }
            check()
            if (size != null && result.size != size) throw ApiException.unexpected(200)
            if (result.filename.isNotEmpty() && result.filename != file.name.trim()) throw ApiException.unexpected(200)
            when (result.state) {
                "complete" -> Unit
                "publishing" -> throw UploadPublishingException(result.size)
                // A stale response must never turn a publication check into a transfer.
                "receiving" -> if (file.publishing) throw UploadPublishingException(result.size)
                "cancelled" -> throw UploadStoppedException()
                else -> throw ApiException.unexpected(200)
            }
            return result
        }
        // A missing session can be an expired receipt for an upload that already finished.
        // Only an explicit new share may create another upload for that file.
        if (file.publishing && file.uploadId.isNullOrBlank()) throw ApiException.unexpected(200)
        val previous = file.uploadId?.let { known -> status(known, file.size) }
        check()
        if (previous?.state == "complete") return previous.size.also(onSent)
        val size = previous?.size ?: file.size ?: measure()
        val uploadId: String
        var received: Long
        var chunk = DEFAULT_CHUNK
        if (previous == null) {
            check()
            val started = create(UploadCreate(file.name, size, file.mime, file.lastModified, file.libraryId))
            uploadId = started.id
            received = started.received
            if (started.chunkSize > 0) chunk = started.chunkSize.coerceAtMost(MAX_CHUNK)
            onCreated(started.id)
        } else {
            uploadId = previous.id
            received = previous.received
        }
        // A fresh handle proves the whole prefix. After an ambiguous PUT only the
        // bytes past the last acknowledgement need proof. Consume buffered bytes
        // first so even a non-seekable provider stays on the same open stream.
        suspend fun verify(from: Long, count: Long, buffered: ByteArray? = null, skip: Int = 0) {
            var offset = from
            val digest = MessageDigest.getInstance("SHA-256")
            while (offset < count) {
                check()
                val end = offset + minOf(DEFAULT_CHUNK, count - offset)
                var cursor = offset
                if (buffered != null && cursor - from < buffered.size - skip) {
                    val index = skip + (cursor - from).toInt()
                    val length = minOf(buffered.size - index, (end - cursor).toInt())
                    digest.update(buffered, index, length)
                    cursor += length
                }
                while (cursor < end) {
                    coroutineContext.ensureActive()
                    val length = minOf(256 * 1024, (end - cursor).toInt())
                    digest.update(read(cursor, length))
                    cursor += length
                }
                check()
                val matches = try {
                    api.verifyUpload(uploadId, offset, count, digest.digest().toHexString())
                } catch (e: ApiException) {
                    check()
                    when {
                        e.isPublishing -> throw UploadPublishingException(size)
                        e.status == 409 -> throw ResumableUploadException(e) // GET a fresh count on the next run.
                        e.status == 404 || e.status == 405 -> throw VerificationUnavailableException()
                        e.isNetwork || e.status in RETRY_STATUSES || e.isUnauthorized -> throw e
                        // Refusal to verify never authorizes deleting a partial.
                        else -> throw ApiException.unexpected(e.status)
                    }
                }
                check()
                if (!matches) throw SourceChangedException()
                offset = end
            }
        }
        if (received > 0) verify(0, received)
        onSent(received)

        while (received < size) {
            check()
            val start = received
            val bytes = read(start, minOf(size - start, chunk).toInt())
            val end = start + bytes.size
            var failures = 0
            while (received < end) {
                val offset = received
                val skip = (offset - start).toInt()
                check()
                try {
                    received = api.uploadChunk(uploadId, offset, CountingBody(bytes, skip) { sent -> onSent(start + sent) }).received
                    if (received != end) throw ApiException.unexpected(200)
                } catch (e: ApiException) {
                    if (e.isPublishing) throw UploadPublishingException(size)
                    // Only a PUT can report a stalled chunk. The hint must fit this request.
                    val stalled = e.status == 400 && e.code == "bad_request" && e.field == null &&
                        e.received != null && e.received in offset..end
                    val reconcile = stalled || e.status == 409
                    if (!reconcile) {
                        if (!e.isNetwork && e.status !in RETRY_STATUSES) throw e
                        if (failures >= retryDelays.size) throw e
                        delay(retryDelays[failures])
                    }
                    // The server may hold part of the chunk that was cut off: continue from its count.
                    val current = status(uploadId, size)
                    if (current.state == "complete") return size.also(onSent)
                    // Never reopen a stream and skip ahead on a rewind. The next
                    // bounded worker attempt will verify from byte zero.
                    if (current.received < offset) throw ResumableUploadException(e)
                    if (current.received > offset) {
                        verify(offset, current.received, bytes, skip)
                        received = current.received
                    }
                    // Even tiny partial advances consume this chunk's retry budget.
                    if (received < end) {
                        if (failures >= retryDelays.size) throw ResumableUploadException(e)
                        if (reconcile && received == offset) delay(retryDelays[failures])
                        failures++
                    }
                }
                onSent(received)
            }
        }
        check()
        try {
            val saved = api.completeUpload(uploadId)
            // Older servers assigned a separate download ID. Resolve those through the original receipt below.
            if (saved.id != uploadId || saved.kind != DownloadKind.Upload || saved.doneBytes != size || saved.totalBytes != size ||
                saved.state !in setOf(DownloadState.Completed, DownloadState.Sorting, DownloadState.Sorted)
            ) throw ApiException.unexpected(200)
            return size
        } catch (e: ApiException) {
            if (e.isPublishing) throw UploadPublishingException(size)
            // A lost or unreadable response can follow a committed /complete.
            if (!e.isNetwork && e.status !in RETRY_STATUSES && e.status != 507 && e.status != 409 && e.status !in 200..299) throw e
            val current = status(uploadId, size)
            if (current.state == "complete") return size.also(onSent)
            if (e.status == 409) throw ResumableUploadException(e)
            throw e
        }
    }

    private val ApiException.isPublishing: Boolean get() = status == 503 && code == "upload_publishing"

    private class CountingBody(private val bytes: ByteArray, private val skip: Int, private val onSent: (Long) -> Unit) : RequestBody() {
        override fun contentType(): MediaType = OCTET_STREAM

        override fun contentLength(): Long = (bytes.size - skip).toLong()

        override fun writeTo(sink: BufferedSink) {
            var written = skip
            while (written < bytes.size) {
                val count = minOf(SLICE, bytes.size - written)
                sink.write(bytes, written, count)
                sink.flush()
                written += count
                onSent(written.toLong())
            }
        }
    }

    companion object {
        const val DEFAULT_CHUNK = 16L * 1024 * 1024
        const val MAX_CHUNK = 64L * 1024 * 1024
        private const val SLICE = 64 * 1024
        private val OCTET_STREAM = "application/octet-stream".toMediaType()

        /** Answers worth another try: a timeout, too many requests, or the server or a proxy failing. */
        private val RETRY_STATUSES = setOf(408, 429, 500, 502, 503, 504)
    }
}
