package com.thekozugroup.popcornstash.share

import com.thekozugroup.popcornstash.data.api.StashJson
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.Serializable
import java.io.File
import java.io.IOException

/** One file someone shared to PopcornStash, as the share sheet read it from its provider. */
@Serializable
data class SharedFile(
    /** A `content://` URI from the sharing app; never a `file://` path. */
    val uri: String,
    val name: String,
    /** Bytes, when the provider says; the upload measures the file itself otherwise. */
    val size: Long? = null,
    val mime: String? = null,
    /** Unix seconds, when the provider knows when the file was last changed. */
    val lastModified: Long? = null,
    /** The server's upload id once `POST /api/uploads` answered, so a restart continues it. */
    val uploadId: String? = null,
    /** Uploaded and completed (`/complete` answered). */
    val done: Boolean = false,
    val libraryId: String? = null,
    /** POSTs without a recorded answer. A retry cannot resolve an earlier lost response. */
    val unresolvedCreates: Int = 0,
    /** All bytes are on the server. Only a status check may follow, even after restart. */
    val publishing: Boolean = false,
    /** Local MediaStore revision when available. Never sent with UploadCreate. */
    val providerGeneration: Long? = null,
)

/**
 * Files one person confirmed in the share sheet, uploaded by one WorkManager job. It names
 * who confirmed it and on which server, so a job never continues under someone else.
 */
@Serializable
data class UploadBatch(
    val id: String,
    val userId: String,
    val userName: String,
    val server: String,
    val files: List<SharedFile>,
    val createdAt: Long = 0,
)

/** How far a batch is, for the Downloads tab and the notification. */
data class UploadBatchProgress(
    val id: String,
    val names: List<String>,
    val doneFiles: Int,
    val sentBytes: Long,
    /** Null while a file's size is still unknown. */
    val totalBytes: Long?,
    /** Queued but not running yet (waiting for a connection, or for the job to start). */
    val waiting: Boolean,
    val publishing: Boolean = false,
) {
    val totalFiles: Int get() = names.size

    /** "Holiday.mov", or "Holiday.mov and 2 more". */
    val label: String get() = names.singleOrNull() ?: "${names.firstOrNull().orEmpty()} and ${names.size - 1} more"

    val fraction: Double? get() = totalBytes?.takeIf { it > 0 }?.let { (sentBytes.toDouble() / it).coerceIn(0.0, 1.0) }
}

/**
 * The batches waiting or running, one JSON file each in a private folder under
 * `noBackupFilesDir` (they hold file names and the sharing apps' URIs). Everything here
 * belongs to the person signed in; signing out deletes the folder.
 */
class UploadBatchStore(private val dir: File) {
    // One runner per batch. Only a live request can reconcile a pending POST after Stop.
    private val creations = mutableMapOf<String, CompletableDeferred<Boolean>>()

    @Synchronized
    internal fun beginCreation(id: String, index: Int): CompletableDeferred<Boolean> {
        if (id in creations) throw UploadStoppedException()
        update(id, index) { it.copy(unresolvedCreates = it.unresolvedCreates + 1) }
            ?: throw UploadStoppedException()
        return CompletableDeferred<Boolean>().also { creations[id] = it }
    }

    @Synchronized
    internal fun creation(id: String) = creations[id]

    @Synchronized
    internal fun endCreation(id: String, pending: CompletableDeferred<Boolean>) {
        if (creations[id] === pending) creations.remove(id)
    }

    /** Explicit sign-out can still clean up late replies before logout. */
    @Synchronized
    internal fun takeForSignOut(): Pair<List<UploadBatch>, List<CompletableDeferred<Boolean>>> {
        val batches = all()
        dir.deleteRecursively()
        return batches to creations.values.toList()
    }

    @Synchronized
    fun save(batch: UploadBatch) {
        dir.mkdirs()
        val target = file(batch.id)
        val temporary = File(dir, "${batch.id}.tmp")
        try {
            temporary.writeText(StashJson.encodeToString(UploadBatch.serializer(), batch))
            if (!temporary.renameTo(target)) throw IOException("Could not save upload progress.")
        } finally {
            temporary.delete()
        }
    }

    @Synchronized
    fun load(id: String): UploadBatch? = file(id).takeIf { it.isFile }?.let { file ->
        runCatching { StashJson.decodeFromString(UploadBatch.serializer(), file.readText()) }.getOrNull()
    }

    @Synchronized
    fun all(): List<UploadBatch> =
        dir.listFiles { file -> file.name.endsWith(".json") }.orEmpty().mapNotNull { load(it.name.removeSuffix(".json")) }
            .sortedBy { it.createdAt }

    /** Records progress on one file of a batch (its upload id, or that it is done). */
    @Synchronized
    fun update(id: String, index: Int, change: (SharedFile) -> SharedFile): UploadBatch? {
        val batch = load(id) ?: return null
        val files = batch.files.toMutableList()
        if (index !in files.indices) return batch
        files[index] = change(files[index])
        return batch.copy(files = files).also(::save)
    }

    @Synchronized
    fun delete(id: String) {
        file(id).delete()
    }

    @Synchronized
    fun clear() {
        // Session revoked or replaced. No late request may act on a subsequent session.
        creations.clear()
        dir.deleteRecursively()
    }

    private fun file(id: String): File {
        require(id.matches(Regex("[A-Za-z0-9-]{1,64}"))) { "Not a batch id" }
        return File(dir, "$id.json")
    }
}
