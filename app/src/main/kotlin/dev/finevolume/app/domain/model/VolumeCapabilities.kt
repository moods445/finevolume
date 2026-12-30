package dev.finevolume.app.domain.model

enum class BackendType {
    NATIVE,
    SHIZUKU_PLAYER
}

/** [effectiveResolution] must never be overstated: native = stream max, Shizuku = 1000. */
data class VolumeCapabilities(
    val effectiveResolution: Int,
    val supportsSubStepGain: Boolean,
    val isBitPerfect: Boolean,
    val backendType: BackendType,
    val limitedReason: String?,
)
