package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "tinyscribe_prefs")

data class UserSettings(
    val languageCode: String = "en",
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val autoSaveEditor: Boolean = true,
    val preferOfflineOnly: Boolean = true,
    val keepLocalAudioCopy: Boolean = true,
)

class AppPreferences(private val context: Context) {

    private object Keys {
        val LANGUAGE_CODE = stringPreferencesKey("language_code")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val AUTO_SAVE = booleanPreferencesKey("auto_save_editor")
        val PREFER_OFFLINE = booleanPreferencesKey("prefer_offline_only")
        val KEEP_AUDIO_COPY = booleanPreferencesKey("keep_local_audio_copy")
    }

    val settingsFlow: Flow<UserSettings> = context.dataStore.data.map { prefs ->
        val themeStr = prefs[Keys.THEME_MODE] ?: ThemeMode.SYSTEM.name
        val theme = runCatching { ThemeMode.valueOf(themeStr) }.getOrDefault(ThemeMode.SYSTEM)
        UserSettings(
            languageCode = prefs[Keys.LANGUAGE_CODE] ?: "en",
            themeMode = theme,
            autoSaveEditor = prefs[Keys.AUTO_SAVE] ?: true,
            preferOfflineOnly = prefs[Keys.PREFER_OFFLINE] ?: true,
            keepLocalAudioCopy = prefs[Keys.KEEP_AUDIO_COPY] ?: true,
        )
    }

    suspend fun setLanguageCode(code: String) {
        context.dataStore.edit { it[Keys.LANGUAGE_CODE] = code }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setAutoSave(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_SAVE] = enabled }
    }

    suspend fun setPreferOfflineOnly(enabled: Boolean) {
        context.dataStore.edit { it[Keys.PREFER_OFFLINE] = enabled }
    }

    suspend fun setKeepLocalAudioCopy(enabled: Boolean) {
        context.dataStore.edit { it[Keys.KEEP_AUDIO_COPY] = enabled }
    }
}
