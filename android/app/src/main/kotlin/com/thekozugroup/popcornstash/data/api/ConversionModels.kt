package com.thekozugroup.popcornstash.data.api

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Required
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encoding.Decoder

internal val policyTokenPattern = Regex("[0-9a-f]{64}")

// Only omission indicates a legacy server. Reject explicit null and malformed
// strings before they can become an unguarded write or an invalid HTTP header.
private object PolicyTokenSerializer : KSerializer<String?> by String.serializer().nullable {
    override fun deserialize(decoder: Decoder): String =
        decoder.decodeString().also { require(policyTokenPattern.matches(it)) }
}

@Serializable
data class ConversionPolicy(
    @Required val enabled: Boolean = false,
    @Required val codec: String = "av1",
    @Required val quality: String = "balanced",
    @Required val compute: String = "auto",
)

@Serializable
data class ConversionEncoder(val codec: String, val name: String, val label: String, val hardware: Boolean, val device: String? = null)

@Serializable
data class ConversionJob(
    val id: String,
    val itemId: String? = null,
    val title: String,
    val state: String,
    val progress: Double = 0.0,
    val encoder: String? = null,
    val message: String? = null,
    val savedBytes: Long = 0,
    val originalBytes: Long = 0,
    val resultBytes: Long? = null,
    val updatedAt: Long = 0,
    // Added to the same job by the cross-library overview.
    val libraryId: String? = null,
    val libraryName: String? = null,
)

@Serializable
data class ConversionSavings(
    val videos: Long = 0,
    val originalBytes: Long = 0,
    val currentBytes: Long = 0,
    val savedBytes: Long = 0,
    val percent: Double = 0.0,
)

@Serializable
data class LibraryConversion(
    @Required val policy: ConversionPolicy = ConversionPolicy(),
    val encoders: List<ConversionEncoder> = emptyList(),
    val pending: Int = 0,
    val jobs: List<ConversionJob> = emptyList(),
    val savings: ConversionSavings = ConversionSavings(),
    val retryable: Int = 0,
    @Serializable(with = PolicyTokenSerializer::class) val policyToken: String? = null,
    val libraryName: String? = null,
)

@Serializable
data class TranscodingLibrary(
    val id: String,
    val name: String,
    val policy: ConversionPolicy,
    val pending: Long,
    val savings: ConversionSavings,
    @Serializable(with = PolicyTokenSerializer::class) val policyToken: String? = null,
)

@Serializable
data class TranscodingOverview(
    val libraries: List<TranscodingLibrary>,
    val jobs: List<ConversionJob>,
    val savings: ConversionSavings,
    val generatedAt: Long,
)
