package dev.finevolume.app.shizuku

import android.content.Context
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.util.Log
import androidx.annotation.Keep
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import kotlin.system.exitProcess

/** Runs inside the Shizuku (shell/root) process; drives IPlayer.setVolume via cached reflection. */
@Keep
class FineVolumeUserService : IFineVolumeService.Stub() {

    private var audioManager: AudioManager? = null
    private var packageManager: android.content.pm.PackageManager? = null
    private var getPlayerProxyMethod: Method? = null
    private var setVolumeMethod: Method? = null
    private var isActiveMethod: Method? = null
    private var getPlayerStateMethod: Method? = null
    private var getClientUidMethod: Method? = null
    private var clientUidField: Field? = null

    private val appGainMap = ConcurrentHashMap<String, Float>()
    private val uidPackageCache = ConcurrentHashMap<Int, String>()

    init {
        try {
            if (android.os.Looper.myLooper() == null) android.os.Looper.prepare()
            val at = Class.forName("android.app.ActivityThread")
            val thread = at.getDeclaredMethod("systemMain").invoke(null)
            val systemContext = at.getDeclaredMethod("getSystemContext").invoke(thread) as Context
            audioManager = systemContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            packageManager = systemContext.packageManager
            val cls = AudioPlaybackConfiguration::class.java
            getPlayerProxyMethod = cls.findMethod("getPlayerProxy")
            isActiveMethod = cls.findMethod("isActive")
            getPlayerStateMethod = cls.findMethod("getPlayerState")
            getClientUidMethod = cls.findMethod("getClientUid")
            clientUidField = runCatching { cls.getDeclaredField("mClientUid").apply { isAccessible = true } }.getOrNull()
        } catch (_: Exception) {}
    }

    // Public method first, then declared: mirrors the OEM variance these hidden APIs ship with.
    private fun Class<*>.findMethod(name: String): Method? =
        runCatching { getMethod(name).apply { isAccessible = true } }.getOrNull()
            ?: runCatching { getDeclaredMethod(name).apply { isAccessible = true } }.getOrNull()

    private fun getUidForConfig(config: AudioPlaybackConfiguration): Int {
        try { (getClientUidMethod?.invoke(config) as? Int)?.takeIf { it > 0 }?.let { return it } } catch (_: Throwable) {}
        try { clientUidField?.getInt(config)?.takeIf { it > 0 }?.let { return it } } catch (_: Throwable) {}
        return -1
    }

    private fun getPackageNameForUid(uid: Int): String? {
        if (uid <= 1000) return null
        uidPackageCache[uid]?.let { return it }
        val pm = packageManager ?: return null
        return try {
            pm.getPackagesForUid(uid)?.firstOrNull { it !in SYSTEM_PACKAGES && !it.startsWith("com.android.keyguard") }
                ?.also { uidPackageCache[uid] = it }
        } catch (_: Throwable) { null }
    }

    private fun setGain(proxy: Any, gain: Float) {
        val m = setVolumeMethod ?: try {
            proxy.javaClass.getDeclaredMethod("setVolume", Float::class.java).apply { isAccessible = true }
                .also { setVolumeMethod = it }
        } catch (_: Throwable) { return }
        try { m.invoke(proxy, gain) } catch (_: Exception) {}
    }

    /** [gainFor] returns the gain to apply for a config, or null to skip it. Stream check happens before any proxy IPC. */
    private inline fun forEachGain(gainFor: (AudioPlaybackConfiguration) -> Float?) {
        val am = audioManager ?: return
        val proxyMethod = getPlayerProxyMethod ?: return
        try {
            for (config in am.activePlaybackConfigurations) {
                val gain = gainFor(config) ?: continue
                val proxy = proxyMethod.invoke(config) ?: continue
                setGain(proxy, gain)
            }
        } catch (_: Exception) {}
    }

    override fun applySessionGain(streamType: Int, gain: Float) {
        forEachGain { config ->
            if (streamType != AudioManager.STREAM_MUSIC) return@forEachGain null
            val attrs = config.audioAttributes ?: return@forEachGain null
            if (appGainMap.isEmpty()) gain else {
                val pkg = getPackageNameForUid(getUidForConfig(config)) ?: return@forEachGain gain
                (appGainMap[pkg] ?: 1.0f) * gain
            }
        }
    }

    override fun applyAppGain(packageName: String, gain: Float) {
        val clamped = gain.coerceIn(0f, 1f)
        appGainMap[packageName] = clamped
        forEachGain { config ->
            val uid = getUidForConfig(config)
            if (uid <= 0) return@forEachGain null
            if (getPackageNameForUid(uid) == packageName) clamped else null
        }
    }

    override fun getActiveAppPackages(): List<String> {
        val am = audioManager ?: return emptyList()
        val result = mutableSetOf<String>()
        try {
            for (config in am.activePlaybackConfigurations) {
                val uid = getUidForConfig(config)
                if (uid <= 0) continue
                val pkg = getPackageNameForUid(uid) ?: continue
                // Player state 2 = STARTED stays true even at gain 0; fall back to isActive/per-app gain.
                val playerState = runCatching { getPlayerStateMethod?.invoke(config) as? Int }.getOrNull()
                val isPlaying = if (playerState != null) playerState == 2 else {
                    (isActiveMethod?.invoke(config) as? Boolean ?: true) || appGainMap.containsKey(pkg)
                }
                if (isPlaying && pkg !in SYSTEM_PACKAGES) result.add(pkg)
            }
        } catch (_: Exception) {}
        return result.toList()
    }

    override fun getAppGain(packageName: String): Float = appGainMap[packageName] ?: 1.0f

    override fun getActiveSessionCount(streamType: Int): Int {
        val am = audioManager ?: return 0
        var count = 0
        try {
            for (config in am.activePlaybackConfigurations) {
                if (isActiveMethod?.invoke(config) as? Boolean == true) count++
            }
        } catch (_: Exception) {}
        return count
    }

    override fun destroy() {
        Log.i(TAG, "FineVolumeUserService destroy")
        exitProcess(0)
    }

    companion object {
        private const val TAG = "FineVolumeUserService"
        private val SYSTEM_PACKAGES = setOf("android", "com.android.systemui", "dev.finevolume.app")
    }
}
