package dev.finevolume.app.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

private val MEDIA_RES = intPreferencesKey("media_resolution")
private val MEDIA_INC = intPreferencesKey("media_increment")
private val LONG_PRESS_INTERVAL = intPreferencesKey("long_press_interval_ms")
private val HAPTIC_LVL = intPreferencesKey("haptic_level")
private val IS_ENABLED = booleanPreferencesKey("is_finevolume_enabled")

@Singleton
class SettingsRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // Single upstream collection shared by UI and hot-path readers; cachedSettings stays sync.
    val settings: StateFlow<AppSettings> = dataStore.data.map { prefs ->
        AppSettings(
            mediaResolution = prefs[MEDIA_RES] ?: 120,
            mediaIncrement = prefs[MEDIA_INC] ?: 1,
            longPressRepeatIntervalMs = prefs[LONG_PRESS_INTERVAL] ?: 60,
            hapticLevel = prefs[HAPTIC_LVL] ?: 1,
            isEnabled = prefs[IS_ENABLED] ?: true
        )
    }.stateIn(scope, SharingStarted.Eagerly, AppSettings())

    val cachedSettings: AppSettings get() = settings.value

    suspend fun updateIsEnabled(enabled: Boolean) { dataStore.edit { it[IS_ENABLED] = enabled } }
    suspend fun updateMediaResolution(res: Int) { dataStore.edit { it[MEDIA_RES] = res } }
    suspend fun updateMediaIncrement(inc: Int) { dataStore.edit { it[MEDIA_INC] = inc } }
    suspend fun updateLongPressRepeatInterval(ms: Int) {
        dataStore.edit { it[LONG_PRESS_INTERVAL] = ms.coerceIn(20, 500) }
    }
    suspend fun updateHapticLevel(lvl: Int) { dataStore.edit { it[HAPTIC_LVL] = lvl } }
}
