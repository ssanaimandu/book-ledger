package com.bookledger.data.local.prefs

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.bookledger.domain.model.ApiKeysConfig
import com.bookledger.domain.model.CoverRecognitionEngine
import com.bookledger.domain.model.RecognitionSettingsHelper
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
                nlApiKey = prefs[KEY_NL_API_KEY].orEmpty(),
                geminiApiKey = prefs[KEY_GEMINI_API_KEY].orEmpty(),
                openRouterApiKey = prefs[KEY_OPENROUTER_API_KEY].orEmpty()
            )
        }

    val recognitionEngineOrder: Flow<List<CoverRecognitionEngine>> = context.dataStore.data
        .map { prefs -> RecognitionSettingsHelper.decodeEngineOrder(prefs[KEY_ENGINE_ORDER]) }

    val geminiModels: Flow<List<String>> = context.dataStore.data
        .map { prefs ->
            RecognitionSettingsHelper.decodeModelList(
                prefs[KEY_GEMINI_MODELS],
                RecognitionSettingsHelper.DEFAULT_GEMINI_MODELS
            )
        }

    val openRouterModels: Flow<List<String>> = context.dataStore.data
        .map { prefs ->
            RecognitionSettingsHelper.decodeModelList(
                prefs[KEY_OPENROUTER_MODELS],
                RecognitionSettingsHelper.DEFAULT_OPENROUTER_MODELS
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
            prefs[KEY_GEMINI_API_KEY] = config.geminiApiKey.trim()
            prefs[KEY_OPENROUTER_API_KEY] = config.openRouterApiKey.trim()
        }
    }

    suspend fun getRecognitionEngineOrder(): List<CoverRecognitionEngine> = recognitionEngineOrder.first()

    suspend fun setRecognitionEngineOrder(order: List<CoverRecognitionEngine>) {
        context.dataStore.edit { prefs ->
            prefs[KEY_ENGINE_ORDER] = RecognitionSettingsHelper.encodeEngineOrder(order)
        }
    }

    suspend fun getGeminiModels(): List<String> = geminiModels.first()

    suspend fun setGeminiModels(models: List<String>) {
        val cleaned = models.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            .ifEmpty { RecognitionSettingsHelper.DEFAULT_GEMINI_MODELS }
        context.dataStore.edit { prefs ->
            prefs[KEY_GEMINI_MODELS] = RecognitionSettingsHelper.encodeModelList(cleaned)
        }
    }

    suspend fun getOpenRouterModels(): List<String> = openRouterModels.first()

    suspend fun setOpenRouterModels(models: List<String>) {
        val cleaned = models.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            .ifEmpty { RecognitionSettingsHelper.DEFAULT_OPENROUTER_MODELS }
        context.dataStore.edit { prefs ->
            prefs[KEY_OPENROUTER_MODELS] = RecognitionSettingsHelper.encodeModelList(cleaned)
        }
    }

    companion object {
        private val KEY_DAY_CUTOFF_HOUR = intPreferencesKey("day_cutoff_hour")
        private val KEY_NL_API_KEY = stringPreferencesKey("nl_api_key")
        private val KEY_GEMINI_API_KEY = stringPreferencesKey("gemini_api_key")
        private val KEY_OPENROUTER_API_KEY = stringPreferencesKey("openrouter_api_key")
        private val KEY_ENGINE_ORDER = stringPreferencesKey("recognition_engine_order")
        private val KEY_GEMINI_MODELS = stringPreferencesKey("gemini_models")
        private val KEY_OPENROUTER_MODELS = stringPreferencesKey("openrouter_models")
    }
}
