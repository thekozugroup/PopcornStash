package com.thekozugroup.popcornstash.share

import android.content.ContentResolver
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.system.Os
import android.system.OsConstants
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream

/**
 * Whether PopcornStash may read [uri] for an upload: only `content://` URIs from another
 * app's provider. A `file://` path, or one of this app's own providers, could make the app
 * upload its own private files (a token, someone's cached pictures), so those are refused.
 */
fun isShareableUri(context: Context, uri: Uri): Boolean {
    if (uri.scheme != ContentResolver.SCHEME_CONTENT) return false
    val authority = uri.authority ?: return false
    val own = context.packageName
    if (authority == own || authority.startsWith("$own.")) return false
    val packages = context.packageManager
    val provider = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packages.resolveContentProvider(authority, PackageManager.ComponentInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            packages.resolveContentProvider(authority, 0)
        }
    }.getOrNull()
    return provider?.packageName != own
}

/** Reads a shared file's name, size, type and last change from its provider. */
fun describeSharedFile(resolver: ContentResolver, uri: Uri, fallbackName: String): SharedFile {
    val metadata = querySharedFile(resolver, uri, fallbackName)
    val size = metadata.size ?: runCatching {
        resolver.openAssetFileDescriptor(uri, "r")?.use { it.length.takeIf { length -> length >= 0 } }
    }.getOrNull()
    return metadata.copy(size = size, mime = runCatching { resolver.getType(uri) }.getOrNull())
}

/** A metadata check must not open a second stream from a one-shot provider. */
private fun querySharedFile(resolver: ContentResolver, uri: Uri, fallbackName: String): SharedFile {
    var name: String? = null
    var size: Long? = null
    var modified: Long? = null
    var generation: Long? = null
    runCatching {
        resolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                fun column(name: String) = cursor.getColumnIndex(name).takeIf { it >= 0 && !cursor.isNull(it) }
                column(OpenableColumns.DISPLAY_NAME)?.let { name = cursor.getString(it) }
                column(OpenableColumns.SIZE)?.let { size = cursor.getLong(it).takeIf { bytes -> bytes >= 0 } }
                // Documents say milliseconds; MediaStore says seconds.
                modified = column(DocumentsContract.Document.COLUMN_LAST_MODIFIED)?.let { cursor.getLong(it) / 1000 }
                    ?: column(MediaStore.MediaColumns.DATE_MODIFIED)?.let { cursor.getLong(it) }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    generation = column(MediaStore.MediaColumns.GENERATION_MODIFIED)?.let { cursor.getLong(it) }
                }
            }
        }
    }
    return SharedFile(
        uri = uri.toString(),
        name = cleanFileName(name ?: uri.lastPathSegment ?: fallbackName, fallbackName),
        size = size,
        lastModified = modified?.takeIf { it > 0 },
        providerGeneration = generation,
    )
}

/** A name the server can take: the last path part, no control characters, never empty. */
fun cleanFileName(raw: String, fallback: String): String {
    val last = raw.substringAfterLast('/').substringAfterLast('\\')
    val clean = last.filterNot { it.isISOControl() }.trim()
    return clean.ifEmpty { fallback }.take(200)
}

/**
 * Keep one handle from the first prefix check through the last PUT. A path replacement
 * cannot redirect an open descriptor. For regular files also detect in-place edits.
 */
class ContentChunkSource(
    private val resolver: ContentResolver,
    private val uri: Uri,
    private val expected: SharedFile? = null,
) : ChunkSource {
    private var stream: InputStream? = null
    private var position = 0L
    private var stamp: FileStamp? = null

    private data class FileStamp(val size: Long, val seconds: Long, val nanos: Long)

    private fun stampOf(input: InputStream): FileStamp? {
        if (input !is FileInputStream) return null
        return runCatching {
            val stat = Os.fstat(input.fd)
            if (OsConstants.S_ISREG(stat.st_mode)) FileStamp(stat.st_size, stat.st_mtim.tv_sec, stat.st_mtim.tv_nsec) else null
        }.getOrNull()
    }

    override fun read(offset: Long, length: Int): ByteArray {
        // A transfer must consume the verified stream in order, never seek past an unchecked prefix.
        if (expected != null && offset != position) throw SourceChangedException()
        val input = positionAt(offset)
        val buffer = ByteArray(length)
        var filled = 0
        while (filled < length) {
            val count = input.read(buffer, filled, length - filled)
            if (count < 0) break
            filled += count
        }
        position += filled
        if (stamp != null && stampOf(input) != stamp) throw SourceChangedException()
        if (position == expected?.size && input.read() != -1) throw SourceChangedException()
        return if (filled == length) buffer else buffer.copyOf(filled)
    }

    private fun positionAt(offset: Long): InputStream {
        val current = stream
        if (current != null && offset == position) return current
        if (current is FileInputStream) {
            try {
                // A provider may expose a slice beginning at a nonzero file offset.
                current.channel.position(current.channel.position() - position + offset)
                position = offset
                return current
            } catch (_: IOException) {
                // A pipe can only move forwards.
            }
        }
        if (current != null && offset > position) {
            skipFully(current, offset - position)
            position = offset
            return current
        }
        if (current != null) throw SourceChangedException()
        if (expected != null) {
            val now = querySharedFile(resolver, uri, expected.name)
            if ((now.size != null && expected.size != null && now.size != expected.size) ||
                (now.providerGeneration != null && expected.providerGeneration != null && now.providerGeneration != expected.providerGeneration) ||
                (now.lastModified != null && expected.lastModified != null && now.lastModified != expected.lastModified)
            ) throw SourceChangedException()
        }
        val opened = open()
        stream = opened
        stamp = stampOf(opened)
        position = 0
        skipFully(opened, offset)
        position = offset
        return opened
    }

    private fun open(): InputStream = try {
        resolver.openInputStream(uri) ?: throw SourceUnreadableException("The shared file is not there any more.")
    } catch (e: SecurityException) {
        throw SourceUnreadableException("PopcornStash may no longer read the shared file.", e)
    } catch (e: FileNotFoundException) {
        throw SourceUnreadableException("The shared file is not there any more.", e)
    }

    private fun skipFully(input: InputStream, bytes: Long) {
        if (bytes == 0L) return
        var left = bytes
        val scratch = ByteArray(64 * 1024)
        while (left > 0) {
            val skipped = input.skip(left)
            if (skipped > 0) {
                left -= skipped
                continue
            }
            val count = input.read(scratch, 0, minOf(scratch.size.toLong(), left).toInt())
            if (count < 0) throw SourceUnreadableException("The shared file is shorter than before.")
            left -= count
        }
    }

    /** Counts the bytes when the provider did not say how big the file is. */
    fun measure(): Long {
        close()
        val input = open()
        var total = 0L
        val scratch = ByteArray(64 * 1024)
        input.use {
            while (true) {
                val count = it.read(scratch)
                if (count < 0) break
                total += count
            }
        }
        return total
    }

    override fun close() {
        runCatching { stream?.close() }
        stream = null
        stamp = null
        position = 0
    }
}
