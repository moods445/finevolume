package dev.finevolume.app.domain

import android.os.SystemClock
import dev.finevolume.app.backend.BackendSelector
import dev.finevolume.app.data.SettingsRepository
import dev.finevolume.app.domain.model.AudioStream
import dev.finevolume.app.domain.model.VolumeState
import dev.finevolume.app.ui.overlay.VolumeOverlayController
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Singleton
class VolumeController @Inject constructor(
    private val backendSelector: BackendSelector,
    private val settingsRepository: SettingsRepository,
    private val volumeOverlayController: VolumeOverlayController
) {
    private val backend get() = backendSelector.activeBackend.value
    private val mutex = Mutex()
    // Precise fractional position survives native quantization for 1.5s bursts.
    private val precisePositions = mutableMapOf<AudioStream, Float>()
    private val lastUpdateTime = mutableMapOf<AudioStream, Long>()

    suspend fun getState(stream: AudioStream): VolumeState = backend.getState(stream)

    suspend fun stepUp(stream: AudioStream, steps: Int) = step(stream, steps)
    suspend fun stepDown(stream: AudioStream, steps: Int) = step(stream, -steps)

    private suspend fun step(stream: AudioStream, signedSteps: Int) {
        val requested = settingsRepository.cachedSettings.mediaResolution.coerceAtLeast(1)
        val delta = signedSteps.toFloat() / requested
        val now = SystemClock.uptimeMillis()
        val newPosition = mutex.withLock {
            val current = if (now - (lastUpdateTime[stream] ?: 0L) < 1500L) {
                precisePositions[stream] ?: backend.getState(stream).position
            } else backend.getState(stream).position
            (current + delta).coerceIn(0f, 1f).also {
                precisePositions[stream] = it
                lastUpdateTime[stream] = now
            }
        }
        backend.setPosition(stream, newPosition)
        volumeOverlayController.show(newPosition)
    }

    suspend fun setAbsolute(stream: AudioStream, position: Float) {
        val pos = position.coerceIn(0f, 1f)
        mutex.withLock {
            precisePositions[stream] = pos
            lastUpdateTime[stream] = SystemClock.uptimeMillis()
        }
        backend.setPosition(stream, pos)
    }
}
