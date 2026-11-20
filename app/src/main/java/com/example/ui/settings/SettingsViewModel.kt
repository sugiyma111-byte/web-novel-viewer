package com.example.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.ai.AiApiSettings
import com.example.data.ai.AiSettingsRepository
import com.example.data.ai.RecommendationRepository
import com.example.data.preferences.AppThemeMode
import com.example.data.preferences.ReaderFontStyle
import com.example.data.preferences.ReaderPreferences
import com.example.data.preferences.ReaderPreferencesRepository
import com.example.data.repository.NovelRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SettingsUiState(
    val preferences: ReaderPreferences = ReaderPreferences(),
    val aiSettings: AiApiSettings = AiApiSettings(),
    val aiTestState: AiConnectionTestState = AiConnectionTestState.Idle,
    val totalNovels: Int = 0,
    val totalDownloadedEpisodes: Int = 0,
    val isBusy: Boolean = false,
    val snackbarMessage: String? = null
)

class SettingsViewModel(
    private val novelRepository: NovelRepository,
    private val preferencesRepository: ReaderPreferencesRepository,
    private val aiSettingsRepository: AiSettingsRepository,
    private val recommendationRepository: RecommendationRepository
) : ViewModel() {

    private val _isBusy = MutableStateFlow(false)
    private val _snackbarMessage = MutableStateFlow<String?>(null)
    private val _aiTestState = MutableStateFlow<AiConnectionTestState>(AiConnectionTestState.Idle)

    private val readerAndLibraryFlow = combine(
        preferencesRepository.preferencesFlow,
        novelRepository.allNovels,
        novelRepository.totalDownloadedEpisodes
    ) { prefs, novels, downloadedCount ->
        Triple(prefs, novels.size, downloadedCount)
    }

    val uiState: StateFlow<SettingsUiState> = combine(
        readerAndLibraryFlow,
        aiSettingsRepository.settingsFlow,
        _aiTestState,
        _isBusy,
        _snackbarMessage
    ) { (prefs, totalNovels, downloadedCount), aiSettings, testState, busy, snackbar ->
        SettingsUiState(
            preferences = prefs,
            aiSettings = aiSettings,
            aiTestState = testState,
            totalNovels = totalNovels,
            totalDownloadedEpisodes = downloadedCount,
            isBusy = busy,
            snackbarMessage = snackbar
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = SettingsUiState()
    )

    fun setThemeMode(mode: AppThemeMode) = viewModelScope.launch { preferencesRepository.setThemeMode(mode) }
    fun setFontStyle(style: ReaderFontStyle) = viewModelScope.launch { preferencesRepository.setFontStyle(style) }
    fun setFontSizeSp(size: Float) = viewModelScope.launch { preferencesRepository.setFontSizeSp(size) }
    fun setLineHeight(mult: Float) = viewModelScope.launch { preferencesRepository.setLineHeightMultiplier(mult) }
    fun setShowRuby(show: Boolean) = viewModelScope.launch { preferencesRepository.setShowRuby(show) }
    fun setShowPrefaceAfterword(show: Boolean) = viewModelScope.launch { preferencesRepository.setShowPrefaceAfterword(show) }
    fun setKeepScreenOn(keep: Boolean) = viewModelScope.launch { preferencesRepository.setKeepScreenOn(keep) }

    fun saveAiSettings(settings: AiApiSettings) {
        viewModelScope.launch {
            try {
                aiSettingsRepository.saveSettings(settings)
                _snackbarMessage.value = "AI API設定を端末内に暗号化保存しました。"
            } catch (e: Exception) {
                _snackbarMessage.value = "AI設定の保存に失敗しました：${e.message ?: "エラー"}"
            }
        }
    }

    fun clearAiApiKey() {
        viewModelScope.launch {
            aiSettingsRepository.clearApiKey()
            _aiTestState.value = AiConnectionTestState.Idle
            _snackbarMessage.value = "登録済みのAPIキーを削除しました。"
        }
    }

    fun testAiConnection(settings: AiApiSettings) {
        if (_aiTestState.value is AiConnectionTestState.Testing) return
        viewModelScope.launch {
            _aiTestState.value = AiConnectionTestState.Testing
            try {
                val message = recommendationRepository.testConnection(settings)
                _aiTestState.value = AiConnectionTestState.Success(message)
            } catch (e: CancellationException) {
                _aiTestState.value = AiConnectionTestState.Idle
                throw e
            } catch (e: Exception) {
                _aiTestState.value = AiConnectionTestState.Error(
                    e.message ?: "接続テストに失敗しました。"
                )
            }
        }
    }

    fun clearAiTestState() {
        if (_aiTestState.value !is AiConnectionTestState.Idle) {
            _aiTestState.value = AiConnectionTestState.Idle
        }
    }

    suspend fun generateBackupJson(includeDownloadedBodies: Boolean): String {
        _isBusy.value = true
        return try {
            val prefs = preferencesRepository.getCurrentPreferences()
            novelRepository.exportBackupJson(
                preferences = prefs,
                includeDownloadedBodies = includeDownloadedBodies
            )
        } finally {
            _isBusy.value = false
        }
    }

    fun restoreFromBackupJson(jsonText: String) {
        if (_isBusy.value) return
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val res = novelRepository.importBackupJson(
                    jsonText = jsonText,
                    onRestorePreferences = { prefs ->
                        preferencesRepository.restorePreferences(prefs)
                    }
                )
                val parts = buildList {
                    if (res.restoredCount > 0) add("新規${res.restoredCount}件")
                    if (res.updatedCount > 0) add("統合${res.updatedCount}件")
                    if (res.skippedExistingCount > 0) add("登録済み${res.skippedExistingCount}件")
                    if (res.restoredPreferences) add("読書設定を復元")
                }
                val summary = if (parts.isEmpty()) "変更なし" else parts.joinToString("・")
                val failSuffix = if (res.failedCount > 0) "（失敗${res.failedCount}件）" else ""
                _snackbarMessage.value = "復元完了：$summary$failSuffix"
            } catch (e: Exception) {
                _snackbarMessage.value = "バックアップの読み込みに失敗しました：${e.message ?: "形式が不正です"}"
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun clearDownloadedCache() {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                novelRepository.clearDownloadedCache()
                _snackbarMessage.value = "保存済みの本文キャッシュを削除しました（本棚と栞は保持されています）。"
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun showMessage(message: String) {
        _snackbarMessage.value = message
    }

    fun consumeSnackbar() {
        _snackbarMessage.value = null
    }

    companion object {
        fun factory(
            novelRepository: NovelRepository,
            preferencesRepository: ReaderPreferencesRepository,
            aiSettingsRepository: AiSettingsRepository,
            recommendationRepository: RecommendationRepository
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return SettingsViewModel(
                    novelRepository = novelRepository,
                    preferencesRepository = preferencesRepository,
                    aiSettingsRepository = aiSettingsRepository,
                    recommendationRepository = recommendationRepository
                ) as T
            }
        }
    }
}
