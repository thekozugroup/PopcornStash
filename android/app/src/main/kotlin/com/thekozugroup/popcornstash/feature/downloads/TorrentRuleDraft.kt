package com.thekozugroup.popcornstash.feature.downloads

import com.thekozugroup.popcornstash.data.api.TorrentFileKind
import com.thekozugroup.popcornstash.data.api.TorrentFileRules
import java.math.BigDecimal
import java.math.RoundingMode

data class TorrentRuleDraft(
    val enabled: Boolean = false,
    val include: String = "",
    val exclude: String = "",
    val minimum: String = "",
    val maximum: String = "",
    val gigabytes: Boolean = false,
) {
    fun rules(types: List<TorrentFileKind>): TorrentFileRules? {
        if (!enabled) return null
        require(types.isNotEmpty()) { "Choose at least one file type for the rules." }
        return selectionRules(types)
    }

    /** The local picker allows no types (select none), but still validates every other field. */
    internal fun selectionRules(types: List<TorrentFileKind>): TorrentFileRules {
        fun names(text: String): List<String> = text.split(',').map(String::trim).filter(String::isNotEmpty).also { names ->
            require(names.size <= 32 && names.all { name ->
                name.any(Char::isLetterOrDigit) && name.toByteArray(Charsets.UTF_8).size <= 128 && name.none(Char::isISOControl)
            }) { "Use up to 32 names per field, each up to 128 bytes and containing letters or numbers." }
        }
        fun size(text: String): Long? {
            val input = text.trim()
            if (input.isEmpty()) return null
            require(input.length <= 32) { "File size is too large." }
            // A single separator is always decimal, as on the web. Never strip grouping marks.
            val value = buildString {
                for (c in input) append(when (c) {
                    ',', '\u066B' -> '.'
                    else -> c.digitToIntOrNull()?.digitToChar() ?: c
                })
            }
            require(Regex("(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)").matches(value)) {
                "Use zero or a positive size without thousands separators, or leave it blank."
            }
            val bytes = BigDecimal(value).multiply(BigDecimal(if (gigabytes) 1_000_000_000L else 1_000_000L)).setScale(0, RoundingMode.HALF_UP)
            require(bytes <= BigDecimal(9_007_199_254_740_991L)) { "File size is too large." }
            return bytes.longValueExact()
        }
        val min = size(minimum)
        val max = size(maximum)
        require(min == null || max == null || min <= max) { "Minimum size must be no greater than maximum size." }
        return TorrentFileRules(types, names(include), names(exclude), min, max)
    }
}

internal fun TorrentFileRules.toDraft() = TorrentRuleDraft(
    enabled = true,
    include = nameContains.joinToString(", "), exclude = nameExcludes.joinToString(", "),
    minimum = minSize?.let { BigDecimal(it).divide(BigDecimal(1_000_000)).stripTrailingZeros().toPlainString() } ?: "",
    maximum = maxSize?.let { BigDecimal(it).divide(BigDecimal(1_000_000)).stripTrailingZeros().toPlainString() } ?: "",
)

internal fun TorrentFileRules.matches(file: com.thekozugroup.popcornstash.data.api.TorrentFile): Boolean {
    fun normalized(s: String) = s.lowercase(java.util.Locale.ROOT).map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("").split(Regex("\\s+")).filter(String::isNotEmpty).joinToString(" ")
    val name = normalized(file.path)
    return (fileTypes == null || file.kind in fileTypes) && (minSize == null || file.size >= minSize) && (maxSize == null || file.size <= maxSize) &&
        (nameContains.isEmpty() || nameContains.any { normalized(it) in name }) && nameExcludes.none { normalized(it) in name }
}
