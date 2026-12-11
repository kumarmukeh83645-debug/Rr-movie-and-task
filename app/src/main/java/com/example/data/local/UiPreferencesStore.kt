package com.example.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.ui.strings.AppLanguage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.uiPrefsDataStore by preferencesDataStore(name = "voxstudio_ui_prefs")

class UiPreferencesStore(private val context: Context) {
    private val keyDarkMode = booleanPreferencesKey("dark_mode")
    private val keyUiLanguage = stringPreferencesKey("ui_language")
    private val keyDemoMode = booleanPreferencesKey("demo_mode_active")
    private val keyQuotaSaver = booleanPreferencesKey("quota_saver_single_call")

    val darkModeFlow: Flow<Boolean> = context.uiPrefsDataStore.data.map { prefs ->
        prefs[keyDarkMode] ?: false // Default ElevenLabs clean Light Mode
    }

    val uiLanguageFlow: Flow<AppLanguage> = context.uiPrefsDataStore.data.map { prefs ->
        when (prefs[keyUiLanguage]) {
            AppLanguage.HINDI.name -> AppLanguage.HINDI
            else -> AppLanguage.ENGLISH // Default clean English UI
        }
    }

    val demoModeFlow: Flow<Boolean> = context.uiPrefsDataStore.data.map { prefs ->
        prefs[keyDemoMode] ?: false
    }

    val quotaSaverFlow: Flow<Boolean> = context.uiPrefsDataStore.data.map { prefs ->
        prefs[keyQuotaSaver] ?: true // Default ON to save Gemini TTS quota
    }

    suspend fun setDarkMode(enabled: Boolean) {
        context.uiPrefsDataStore.edit { prefs ->
            prefs[keyDarkMode] = enabled
        }
    }

    suspend fun setUiLanguage(language: AppLanguage) {
        context.uiPrefsDataStore.edit { prefs ->
            prefs[keyUiLanguage] = language.name
        }
    }

    suspend fun setDemoMode(enabled: Boolean) {
        context.uiPrefsDataStore.edit { prefs ->
            prefs[keyDemoMode] = enabled
        }
    }

    suspend fun setQuotaSaver(enabled: Boolean) {
        context.uiPrefsDataStore.edit { prefs ->
            prefs[keyQuotaSaver] = enabled
        }
    }
}
