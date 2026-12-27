package com.bookledger.data.local.prefs

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.bookledger.domain.model.ApiKeysConfig
import com.bookledger.domain.model.DueDateAlarmSettings
import com.bookledger.domain.model.HomeServerConfig
import com.bookledger.domain.model.LibraryViewMode
import com.bookledger.ui.theme.AppThemeStyle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "book_ledger_prefs")

class UserPreferencesRepository(private val context: Context) {

    val dayCutoffHour: Flow<Int> = context.dataStore.data
        .map { prefs -> (prefs[KEY_DAY_CUTOFF_HOUR] ?: 0).coerceIn(0, 4) }

    val apiKeys: Flow<ApiKeysConfig> = context.dataStore.data
        .map { prefs ->
            ApiKeysConfig(
                nlApiKey = prefs[KEY_NL_API_KEY].orEmpty()
            )
        }

    val homeServerConfig: Flow<HomeServerConfig> = context.dataStore.data
        .map { prefs ->
            HomeServerConfig(
                enabled = prefs[KEY_HS_ENABLED] ?: true,
                baseUrl = prefs[KEY_HS_BASE_URL]?.takeIf { it.isNotBlank() } ?: HomeServerConfig.DEFAULT_BASE_URL,
                apiToken = prefs[KEY_HS_API_TOKEN].orEmpty(),
                autoBackupEnabled = prefs[KEY_HS_AUTO_BACKUP] ?: false,
                fallbackToDirectKeys = prefs[KEY_HS_FALLBACK_DIRECT] ?: true
            )
        }

    val appThemeStyle: Flow<AppThemeStyle> = context.dataStore.data
        .map { prefs -> AppThemeStyle.fromName(prefs[KEY_APP_THEME_STYLE]) }

    val libraryViewMode: Flow<LibraryViewMode> = context.dataStore.data
        .map { prefs -> LibraryViewMode.fromName(prefs[KEY_LIBRARY_VIEW_MODE]) }

    val dueDateAlarmSettings: Flow<DueDateAlarmSettings> = context.dataStore.data
        .map { prefs ->
            DueDateAlarmSettings(
                enabled = prefs[KEY_DUE_ALARM_ENABLED] ?: true,
                daysBefore = (prefs[KEY_DUE_ALARM_DAYS_BEFORE] ?: 1).coerceIn(0, 30),
                hour = (prefs[KEY_DUE_ALARM_HOUR] ?: 12).coerceIn(0, 23)
            )
        }

    suspend fun getDayCutoffHour(): Int = dayCutoffHour.first()

    suspend fun setDayCutoffHour(hour: Int) {
        require(hour in 0..4) { "dayCutoffHour must be between 0 and 4" }
        context.dataStore.edit { prefs -> prefs[KEY_DAY_CUTOFF_HOUR] = hour }
    }

    suspend fun getApiKeys(): ApiKeysConfig = apiKeys.first()

    suspend fun saveApiKeys(config: ApiKeysConfig) {
        context.dataStore.edit { prefs ->
            prefs[KEY_NL_API_KEY] = config.nlApiKey.trim()
            clearLegacyLlmKeys(prefs)
        }
    }

    suspend fun saveNlApiKey(nlApiKey: String) {
        context.dataStore.edit { prefs ->
            prefs[KEY_NL_API_KEY] = nlApiKey.trim()
            clearLegacyLlmKeys(prefs)
        }
    }

    suspend fun getHomeServerConfig(): HomeServerConfig = homeServerConfig.first()

    suspend fun saveHomeServerConfig(config: HomeServerConfig) {
        context.dataStore.edit { prefs ->
            prefs[KEY_HS_ENABLED] = config.enabled
            prefs[KEY_HS_BASE_URL] = config.normalizedBaseUrl
            prefs[KEY_HS_API_TOKEN] = config.apiToken.trim()
            prefs[KEY_HS_AUTO_BACKUP] = config.autoBackupEnabled
            prefs[KEY_HS_FALLBACK_DIRECT] = config.fallbackToDirectKeys
            clearLegacyLlmKeys(prefs)
        }
    }

    suspend fun getAppThemeStyle(): AppThemeStyle = appThemeStyle.first()

    suspend fun setAppThemeStyle(style: AppThemeStyle) {
        context.dataStore.edit { prefs -> prefs[KEY_APP_THEME_STYLE] = style.name }
    }

    suspend fun setLibraryViewMode(mode: LibraryViewMode) {
        context.dataStore.edit { prefs -> prefs[KEY_LIBRARY_VIEW_MODE] = mode.name }
    }

    suspend fun getDueDateAlarmSettings(): DueDateAlarmSettings = dueDateAlarmSettings.first()

    suspend fun saveDueDateAlarmSettings(settings: DueDateAlarmSettings) {
        context.dataStore.edit { prefs ->
            prefs[KEY_DUE_ALARM_ENABLED] = settings.enabled
            prefs[KEY_DUE_ALARM_DAYS_BEFORE] = settings.daysBefore.coerceIn(0, 30)
            prefs[KEY_DUE_ALARM_HOUR] = settings.hour.coerceIn(0, 23)
        }
    }

    private fun clearLegacyLlmKeys(prefs: MutablePreferences) {
        prefs.remove(KEY_GEMINI_API_KEY)
        prefs.remove(KEY_OPENROUTER_API_KEY)
        prefs.remove(KEY_ENGINE_ORDER)
        prefs.remove(KEY_GEMINI_MODELS)
        prefs.remove(KEY_OPENROUTER_MODELS)
    }

    companion object {
        private val KEY_DAY_CUTOFF_HOUR = intPreferencesKey("day_cutoff_hour")
        private val KEY_NL_API_KEY = stringPreferencesKey("nl_api_key")
        private val KEY_GEMINI_API_KEY = stringPreferencesKey("gemini_api_key")
        private val KEY_OPENROUTER_API_KEY = stringPreferencesKey("openrouter_api_key")
        private val KEY_ENGINE_ORDER = stringPreferencesKey("recognition_engine_order")
        private val KEY_GEMINI_MODELS = stringPreferencesKey("gemini_models")
        private val KEY_OPENROUTER_MODELS = stringPreferencesKey("openrouter_models")
        private val KEY_HS_ENABLED = booleanPreferencesKey("hs_enabled")
        private val KEY_HS_BASE_URL = stringPreferencesKey("hs_base_url")
        private val KEY_HS_API_TOKEN = stringPreferencesKey("hs_api_token")
        private val KEY_HS_AUTO_BACKUP = booleanPreferencesKey("hs_auto_backup")
        private val KEY_HS_FALLBACK_DIRECT = booleanPreferencesKey("hs_fallback_direct")
        private val KEY_APP_THEME_STYLE = stringPreferencesKey("app_theme_style")
        private val KEY_LIBRARY_VIEW_MODE = stringPreferencesKey("library_view_mode")
        private val KEY_DUE_ALARM_ENABLED = booleanPreferencesKey("due_alarm_enabled")
        private val KEY_DUE_ALARM_DAYS_BEFORE = intPreferencesKey("due_alarm_days_before")
        private val KEY_DUE_ALARM_HOUR = intPreferencesKey("due_alarm_hour")
    }
}
