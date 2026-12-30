package dev.finevolume.app.service

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.provider.Settings
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import dagger.hilt.android.AndroidEntryPoint
import dev.finevolume.app.MainActivity
import dev.finevolume.app.data.SettingsRepository
import dev.finevolume.app.domain.VolumeController
import dev.finevolume.app.domain.model.AudioStream
import dev.finevolume.app.ui.overlay.VolumeOverlayController
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@AndroidEntryPoint
class AccessibilityVolumeService : AccessibilityService() {

    @Inject lateinit var volumeController: VolumeController
    @Inject lateinit var settingsRepository: SettingsRepository
    @Inject lateinit var hapticFeedbackManager: HapticFeedbackManager
    @Inject lateinit var volumeOverlayController: VolumeOverlayController

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val dragChannel = Channel<Float>(Channel.CONFLATED)
    private var repeatJob: Job? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        // Keep the process alive in the background (notably while heavy media apps are foreground);
        // without it the system may kill us and volume keys fall back to the OEM panel until restart.
        try {
            startForegroundService(Intent(this, VolumeControlForegroundService::class.java))
        } catch (_: Exception) {}
        try {
            volumeOverlayController.attachContext(this)
            // Warm the backend proxy now (first Shizuku IPC includes binder connect + reflection
            // setup and can take 1-2s under CPU pressure from a launching app if deferred to the
            // first key press).
            scope.launch(Dispatchers.IO) {
                try { volumeController.getState(AudioStream.MUSIC) } catch (_: Exception) {}
            }
            scope.launch {
                for (newVolume in dragChannel) {
                    try { volumeController.setAbsolute(AudioStream.MUSIC, newVolume) } catch (_: Exception) {}
                }
            }
            volumeOverlayController.onVolumeChange = { dragChannel.trySend(it) }
            volumeOverlayController.onSettingsClick = {
                val intent = Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                try { startActivity(intent) } catch (_: Exception) {
                    try { startActivity(Intent(Settings.ACTION_SOUND_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
                }
            }
            volumeOverlayController.onMuteClick = {
                try {
                    (getSystemService(Context.AUDIO_SERVICE) as? AudioManager)?.adjustStreamVolume(
                        AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, 0
                    )
                } catch (_: Exception) {}
            }
        } catch (_: Exception) {}
    }

    override fun onKeyEvent(event: KeyEvent?): Boolean {
        event ?: return false
        val keyCode = event.keyCode
        if (keyCode == KeyEvent.KEYCODE_BACK && volumeOverlayController.isExpanded) {
            if (event.action == KeyEvent.ACTION_UP) volumeOverlayController.dismissExpanded()
            return true
        }
        if (keyCode != KeyEvent.KEYCODE_VOLUME_UP && keyCode != KeyEvent.KEYCODE_VOLUME_DOWN) return false
        val settings = settingsRepository.cachedSettings
        if (!settings.isEnabled) return false
        val up = keyCode == KeyEvent.KEYCODE_VOLUME_UP
        val steps = settings.mediaIncrement.coerceAtLeast(1)
        return try {
            when (event.action) {
                KeyEvent.ACTION_DOWN -> {
                    if (event.repeatCount > 0) return true // suppress OS auto-repeat; loop below owns repeats
                    scope.launch { step(up, steps, settings.hapticLevel) }
                    repeatJob?.cancel()
                    val interval = settings.longPressRepeatIntervalMs.coerceIn(20, 500).toLong()
                    val haptic = settings.hapticLevel
                    repeatJob = scope.launch {
                        delay(350L)
                        while (isActive) {
                            step(up, steps, haptic)
                            delay(interval)
                        }
                    }
                    true
                }
                KeyEvent.ACTION_UP -> { repeatJob?.cancel(); repeatJob = null; true }
                else -> false
            }
        } catch (_: Exception) { false }
    }

    private suspend fun step(up: Boolean, steps: Int, hapticLevel: Int) {
        try {
            // Optimistic panel: show the estimated position before the backend round-trip so a slow
            // first IPC (cold Shizuku proxy, CPU saturated by a launching app) cannot delay the panel.
            // VolumeController re-shows the authoritative position when its step completes.
            try {
                val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                val res = settingsRepository.cachedSettings.mediaResolution.coerceAtLeast(1)
                val idx = am?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
                val maxIdx = am?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 1
                val cur = (idx.toFloat() / maxIdx * res).roundToInt()
                val est = (cur + if (up) steps else -steps).coerceIn(0, res).toFloat() / res
                volumeOverlayController.show(est)
            } catch (_: Exception) {}
            if (up) volumeController.stepUp(AudioStream.MUSIC, steps) else volumeController.stepDown(AudioStream.MUSIC, steps)
            hapticFeedbackManager.vibrate(hapticLevel)
        } catch (_: Exception) {}
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        repeatJob?.cancel(); repeatJob = null
        scope.coroutineContext[Job]?.cancelChildren()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        repeatJob?.cancel(); repeatJob = null
        dragChannel.close()
        scope.cancel()
        volumeOverlayController.detachContext()
        super.onDestroy()
    }
}
