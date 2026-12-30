package dev.finevolume.app.backend

import dev.finevolume.app.domain.model.AudioStream
import dev.finevolume.app.domain.model.BackendType
import dev.finevolume.app.domain.model.VolumeCapabilities
import dev.finevolume.app.domain.model.VolumeState

interface VolumeBackend {
    suspend fun getState(stream: AudioStream): VolumeState
    suspend fun setPosition(stream: AudioStream, position: Float): Result<Unit>
    fun capabilities(): VolumeCapabilities
    val type: BackendType
}
