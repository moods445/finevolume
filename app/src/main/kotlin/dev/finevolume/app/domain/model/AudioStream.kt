package dev.finevolume.app.domain.model

import android.media.AudioManager

/** Streams FineVolume controls via backends. Only MUSIC is routed through VolumeController. */
enum class AudioStream(val androidStream: Int, val displayName: String) {
    MUSIC(AudioManager.STREAM_MUSIC, "Media")
}
