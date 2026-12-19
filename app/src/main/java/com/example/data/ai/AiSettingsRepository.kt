package com.example.data.ai

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.SiteType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

data class AiModelPreset(
    val id: String,
    val label: String
)

enum class AiProvider(
    val id: String,
    val displayName: String,
    val shortLabel: String,
    val defaultModel: String,
    val presetModels: List<AiModelPreset>
) {
    GEMINI(
        id = "gemini",
        displayName = "Google Gemini API",
        shortLabel = "Gemini",
        defaultModel = "gemini-4-hydrogen",
        presetModels = listOf(
            AiModelPreset("gemini-4-hydrogen", "Gemini 4 Hydrogen"),
            AiModelPreset("gemini-3.8-flash", "Gemini 3.8 Flash"),
            AiModelPreset("gemini-3.5-flash-lite", "Gemini 3.5 Flash-Lite")
        )
    ),
    OPENAI_COMPATIBLE(
        id = "openai",
        displayName = "OpenAI / 互換API",
        shortLabel = "OpenAI互換",
        defaultModel = "gpt-6-luna",
        presetModels = listOf(
            AiModelPreset("gpt-6-luna", "GPT-6 Luna"),
            AiModelPreset("gpt-6.1-terra", "GPT-6.1 Terra"),
            AiModelPreset("gpt-6.2-sol", "GPT-6.2 Sol")
        )
    );

    companion object {
        fun fromId(id: String?): AiProvider = entries.firstOrNull { it.id == id } ?: GEMINI
    }
}

data class AiApiSettings(
    val isFeatureEnabled: Boolean = false,
    val provider: AiProvider = AiProvider.GEMINI,
    val apiKey: String = "",
    val modelName: String = AiProvider.GEMINI.defaultModel,
    val openAiBaseUrl: String = DEFAULT_OPENAI_BASE_URL
) {
    val isConfigured: Boolean
        get() = apiKey.isNotBlank() && effectiveModelName.isNotBlank()

    val effectiveModelName: String
        get() = modelName.trim().ifBlank { provider.defaultModel }

    val effectiveOpenAiBaseUrl: String
        get() = openAiBaseUrl.trim().trimEnd('/').ifBlank { DEFAULT_OPENAI_BASE_URL }

    companion object {
        const val DEFAULT_OPENAI_BASE_URL = "https://api.openai.com/v1"
    }
}

enum class RecommendationSiteScope(val id: String, val label: String) {
    ALL("all", "すべて"),
    NAROU("narou", "なろう"),
    KAKUYOMU("kakuyomu", "カクヨム"),
    HAMELN("hameln", "ハーメルン");

    companion object {
        fun fromId(id: String?): RecommendationSiteScope =
            entries.firstOrNull { it.id == id } ?: ALL
    }
}

data class RecommendationItem(
    val id: String,
    val siteType: SiteType,
    val title: String,
    val author: String,
    val reason: String,
    val synopsis: String = "",
    val verifiedUrl: String? = null,
    val verifiedWorkId: String? = null,
    val searchQuery: String = "",
    val searchUrl: String = "",
    val episodeCount: Int? = null,
    val isCompleted: Boolean? = null,
    val isShortStory: Boolean = false,
    val isVerifiedReal: Boolean = false
)

data class RecommendationResult(
    val generatedAt: Long,
    val scopeLabel: String,
    val siteScopeLabel: String,
    val moodQuery: String,
    val tasteSummary: String,
    val tasteTags: List<String>,
    val items: List<RecommendationItem>,
    val noticeMessage: String? = null
)

private val Context.aiSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "web_novel_viewer_ai_settings"
)

/**
 * Isolated local storage for AI API credentials and cached recommendation results.
 * Intentionally separated from ReaderPreferences so API keys are NEVER exported in JSON backups.
 */
class AiSettingsRepository(private val context: Context) {

    private object Keys {
        val IS_FEATURE_ENABLED = booleanPreferencesKey("ai_feature_enabled")
        val PROVIDER = stringPreferencesKey("ai_provider")
        val ENCRYPTED_API_KEY = stringPreferencesKey("ai_api_key_enc")
        val MODEL_NAME = stringPreferencesKey("ai_model_name")
        val OPENAI_BASE_URL = stringPreferencesKey("ai_openai_base_url")
        val CACHED_RECOMMENDATION_JSON = stringPreferencesKey("ai_cached_recommendation_v1")
    }

    val settingsFlow: Flow<AiApiSettings> = context.aiSettingsDataStore.data.map { prefs ->
        val isFeatureEnabled = prefs[Keys.IS_FEATURE_ENABLED] ?: false
        val provider = AiProvider.fromId(prefs[Keys.PROVIDER])
        val encrypted = prefs[Keys.ENCRYPTED_API_KEY].orEmpty()
        val decryptedKey = ApiKeyCipher.decrypt(encrypted)
        val storedModel = prefs[Keys.MODEL_NAME].orEmpty().ifBlank { provider.defaultModel }
        val baseUrl = prefs[Keys.OPENAI_BASE_URL].orEmpty()
            .ifBlank { AiApiSettings.DEFAULT_OPENAI_BASE_URL }

        AiApiSettings(
            isFeatureEnabled = isFeatureEnabled,
            provider = provider,
            apiKey = decryptedKey,
            modelName = storedModel,
            openAiBaseUrl = baseUrl
        )
    }

    val cachedResultFlow: Flow<RecommendationResult?> = context.aiSettingsDataStore.data.map { prefs ->
        val raw = prefs[Keys.CACHED_RECOMMENDATION_JSON].orEmpty()
        if (raw.isBlank()) null else decodeRecommendationResult(raw)
    }

    suspend fun getCurrentSettings(): AiApiSettings = settingsFlow.first()

    suspend fun setFeatureEnabled(enabled: Boolean) {
        context.aiSettingsDataStore.edit { prefs ->
            prefs[Keys.IS_FEATURE_ENABLED] = enabled
        }
    }

    suspend fun saveSettings(settings: AiApiSettings) {
        val trimmedKey = settings.apiKey.trim()
        val encrypted = if (trimmedKey.isBlank()) "" else ApiKeyCipher.encrypt(trimmedKey)
        val model = settings.effectiveModelName
        val baseUrl = settings.effectiveOpenAiBaseUrl

        context.aiSettingsDataStore.edit { prefs ->
            prefs[Keys.IS_FEATURE_ENABLED] = settings.isFeatureEnabled
            prefs[Keys.PROVIDER] = settings.provider.id
            prefs[Keys.ENCRYPTED_API_KEY] = encrypted
            prefs[Keys.MODEL_NAME] = model
            prefs[Keys.OPENAI_BASE_URL] = baseUrl
        }
    }

    suspend fun clearApiKey() {
        context.aiSettingsDataStore.edit { prefs ->
            prefs.remove(Keys.ENCRYPTED_API_KEY)
        }
    }

    suspend fun saveCachedResult(result: RecommendationResult) {
        val json = encodeRecommendationResult(result)
        context.aiSettingsDataStore.edit { prefs ->
            prefs[Keys.CACHED_RECOMMENDATION_JSON] = json
        }
    }

    suspend fun clearCachedResult() {
        context.aiSettingsDataStore.edit { prefs ->
            prefs.remove(Keys.CACHED_RECOMMENDATION_JSON)
        }
    }

    companion object {
        fun encodeRecommendationResult(result: RecommendationResult): String {
            val root = JSONObject().apply {
                put("generatedAt", result.generatedAt)
                put("scopeLabel", result.scopeLabel)
                put("siteScopeLabel", result.siteScopeLabel)
                put("moodQuery", result.moodQuery)
                put("tasteSummary", result.tasteSummary)
                put("noticeMessage", result.noticeMessage ?: JSONObject.NULL)
                put("tasteTags", JSONArray().apply { result.tasteTags.forEach { put(it) } })
                put(
                    "items",
                    JSONArray().apply {
                        result.items.forEach { item ->
                            put(
                                JSONObject().apply {
                                    put("id", item.id)
                                    put("siteType", item.siteType.id)
                                    put("title", item.title)
                                    put("author", item.author)
                                    put("reason", item.reason)
                                    put("synopsis", item.synopsis)
                                    put("verifiedUrl", item.verifiedUrl ?: JSONObject.NULL)
                                    put("verifiedWorkId", item.verifiedWorkId ?: JSONObject.NULL)
                                    put("searchQuery", item.searchQuery)
                                    put("searchUrl", item.searchUrl)
                                    put("episodeCount", item.episodeCount ?: JSONObject.NULL)
                                    put("isCompleted", item.isCompleted ?: JSONObject.NULL)
                                    put("isShortStory", item.isShortStory)
                                    put("isVerifiedReal", item.isVerifiedReal)
                                }
                            )
                        }
                    }
                )
            }
            return root.toString()
        }

        fun decodeRecommendationResult(rawJson: String): RecommendationResult? = runCatching {
            val root = JSONObject(rawJson)
            val tagsArr = root.optJSONArray("tasteTags") ?: JSONArray()
            val tags = (0 until tagsArr.length()).mapNotNull { i ->
                tagsArr.optString(i).takeIf { it.isNotBlank() }
            }
            val itemsArr = root.optJSONArray("items") ?: JSONArray()
            val items = (0 until itemsArr.length()).mapNotNull { i ->
                val obj = itemsArr.optJSONObject(i) ?: return@mapNotNull null
                val title = obj.optString("title").trim()
                if (title.isBlank()) return@mapNotNull null
                RecommendationItem(
                    id = obj.optString("id").ifBlank { "rec_$i" },
                    siteType = SiteType.fromId(obj.optString("siteType")),
                    title = title,
                    author = obj.optString("author"),
                    reason = obj.optString("reason"),
                    synopsis = obj.optString("synopsis"),
                    verifiedUrl = obj.optString("verifiedUrl").takeIf { it.isNotBlank() && !obj.isNull("verifiedUrl") },
                    verifiedWorkId = obj.optString("verifiedWorkId").takeIf { it.isNotBlank() && !obj.isNull("verifiedWorkId") },
                    searchQuery = obj.optString("searchQuery"),
                    searchUrl = obj.optString("searchUrl"),
                    episodeCount = if (obj.isNull("episodeCount")) null else obj.optInt("episodeCount"),
                    isCompleted = if (obj.isNull("isCompleted")) null else obj.optBoolean("isCompleted"),
                    isShortStory = obj.optBoolean("isShortStory", false),
                    isVerifiedReal = obj.optBoolean("isVerifiedReal", false)
                )
            }
            RecommendationResult(
                generatedAt = root.optLong("generatedAt", 0L),
                scopeLabel = root.optString("scopeLabel"),
                siteScopeLabel = root.optString("siteScopeLabel"),
                moodQuery = root.optString("moodQuery"),
                tasteSummary = root.optString("tasteSummary"),
                tasteTags = tags,
                items = items,
                noticeMessage = root.optString("noticeMessage")
                    .takeIf { it.isNotBlank() && !root.isNull("noticeMessage") }
            )
        }.getOrNull()
    }
}
