package com.thekozugroup.popcornstash.data.api

import kotlinx.serialization.Serializable

/** A torrent's relative file manifest, including the server's saved choices. */
@Serializable
data class TorrentFiles(val ready: Boolean, val files: List<TorrentFile> = emptyList(), val rules: TorrentFileRules? = null, val reviewRequired: Boolean = false)

@Serializable
data class TorrentFile(
    val index: Int,
    val path: String,
    val size: Long,
    val kind: TorrentFileKind,
    val selected: Boolean,
    val verifiedBytes: Long? = null,
    val complete: Boolean? = null,
) {
    val isVerifiedComplete: Boolean get() = complete == true && size >= 0 && verifiedBytes == size
    val isVerifiedIncomplete: Boolean get() = complete == false && verifiedBytes != null && verifiedBytes >= 0 && verifiedBytes < size
}

/** Start and Save compare the reviewed server choices with the current ones before replacing them. */
@Serializable
data class TorrentFileSelection(val indices: List<Int>, val expectedSelected: List<Int>)

/** Selection must match exactly. Confirmed complete files must still be complete. */
@Serializable
data class FinishCompletedRequest(
    val expectedSelected: List<Int>? = null,
    val expectedComplete: List<Int>? = null,
)
