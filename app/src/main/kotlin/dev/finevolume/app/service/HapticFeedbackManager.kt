package dev.finevolume.app.service

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class HapticFeedbackManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val vibrator: Vibrator? by lazy {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION") context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
        } catch (_: Exception) { null }
    }

    private val effects by lazy {
        intArrayOf(40, 100, 200).map { VibrationEffect.createOneShot(20L, it) }
    }

    /** level: 0=off, 1=light, 2=medium, 3=strong */
    fun vibrate(level: Int) {
        if (level !in 1..3) return
        try { vibrator?.vibrate(effects[level - 1]) } catch (_: Exception) {}
    }
}
