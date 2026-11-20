package com.example.ui.recommend

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.ai.AiApiSettings
import com.example.data.ai.RecommendationFolderScope
import com.example.data.ai.RecommendationItem
import com.example.data.ai.RecommendationRepository
import com.example.data.ai.RecommendationResult
import com.example.data.ai.RecommendationSiteScope
import com.example.data.local.FolderEntity
import com.example.data.local.NovelEntity
import com.example.data.repository.NovelRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale

data class RecommendationUiState(
    val aiSettings: AiApiSettings = AiApiSettings(),
    val totalNovelsCount: Int = 0,
    val folders: List<FolderEntity> = emptyList(),
    val selectedFolderScope: RecommendationFolderScope = RecommendationFolderScope.All,
    val selectedSiteScope: RecommendationSiteScope = RecommendationSiteScope.ALL,
    val moodQuery: String = "",
    val isLoading: Boolean = false,
    val loadingStage: String = "",
    val errorMessage: String? = null,
    val result: RecommendationResult? = null,
    val ownedNovelIdsByWorkId: Map<String, Long> = emptyMap(),
    val addingItemIds: Set<String> = emptySet(),
    val snackbarMessage: String? = null
)

class RecommendationViewModel(
    private val novelRepository: NovelRepository,
    private val recommendationRepository: RecommendationRepository
) : ViewModel() {

    private val _selectedFolderScope = MutableStateFlow<RecommendationFolderScope>(RecommendationFolderScope.All)
    private val _selectedSiteScope = MutableStateFlow(RecommendationSiteScope.ALL)
    private val _moodQuery = MutableStateFlow("")
    private val _isLoading = MutableStateFlow(false)
    private val _loadingStage = MutableStateFlow("")
    private val _errorMessage = MutableStateFlow<String?>(null)
    private val _addingItemIds = MutableStateFlow<Set<String>>(emptySet())
    private val _snackbarMessage = MutableStateFlow<String?>(null)

    private var latestNovels: List<NovelEntity> = emptyList()
    private var latestFolders: List<FolderEntity> = emptyList()
    private var activeGenerationJob: Job? = null

    private val baseDataFlow = combine(
        recommendationRepository.settingsFlow,
        recommendationRepository.cachedResultFlow,
        novelRepository.allNovels,
        novelRepository.allFolders
    ) { settings, cached, novels, folders ->
        latestNovels = novels
        latestFolders = folders
        BaseData(settings, cached, novels, folders)
    }

    private val inputFlow = combine(
        _selectedFolderScope,
        _selectedSiteScope,
        _moodQuery
    ) { folderScope, siteScope, mood ->
        InputState(folderScope, siteScope, mood)
    }

    private val statusFlow = combine(
        _isLoading,
        _loadingStage,
        _errorMessage,
        _addingItemIds,
        _snackbarMessage
    ) { loading, stage, error, adding, snackbar ->
        StatusState(loading, stage, error, adding, snackbar)
    }

    val uiState: StateFlow<RecommendationUiState> = combine(
        baseDataFlow,
        inputFlow,
        statusFlow
    ) { base, input, status ->
        val validFolderIds = base.folders.map { it.id }.toSet()
        val effectiveScope = when (val scope = input.folderScope) {
            is RecommendationFolderScope.ByFolder -> {
                if (scope.folderId in validFolderIds) {
                    val freshName = base.folders.firstOrNull { it.id == scope.folderId }?.name ?: scope.folderName
                    RecommendationFolderScope.ByFolder(scope.folderId, freshName)
                } else {
                    RecommendationFolderScope.All
                }
            }
            else -> scope
        }

        val ownedMap = base.novels.associate { it.siteWorkId.lowercase(Locale.ROOT) to it.id }

        RecommendationUiState(
            aiSettings = base.settings,
            totalNovelsCount = base.novels.size,
            folders = base.folders,
            selectedFolderScope = effectiveScope,
            selectedSiteScope = input.siteScope,
            moodQuery = input.mood,
            isLoading = status.isLoading,
            loadingStage = status.loadingStage,
            errorMessage = status.errorMessage,
            result = base.cachedResult,
            ownedNovelIdsByWorkId = ownedMap,
            addingItemIds = status.addingIds,
            snackbarMessage = status.snackbarMessage
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = RecommendationUiState()
    )

    fun selectFolderScope(scope: RecommendationFolderScope) {
        _selectedFolderScope.value = scope
    }

    fun selectSiteScope(scope: RecommendationSiteScope) {
        _selectedSiteScope.value = scope
    }

    fun updateMoodQuery(query: String) {
        _moodQuery.value = query
    }

    fun appendMoodChip(chipText: String) {
        val current = _moodQuery.value.trim()
        if (current.contains(chipText)) return
        _moodQuery.value = if (current.isBlank()) chipText else "$current、$chipText"
    }

    fun generateRecommendations() {
        if (_isLoading.value) return
        activeGenerationJob?.cancel()
        activeGenerationJob = viewModelScope.launch {
            _isLoading.value = true
            _errorMessage.value = null
            _loadingStage.value = "分析を準備しています…"
            try {
                val res = recommendationRepository.generateRecommendations(
                    allNovels = latestNovels,
                    folders = latestFolders,
                    folderScope = uiState.value.selectedFolderScope,
                    siteScope = _selectedSiteScope.value,
                    moodQuery = _moodQuery.value,
                    onStageUpdate = { stage -> _loadingStage.value = stage }
                )
                if (res.items.isNotEmpty()) {
                    _snackbarMessage.value = "${res.items.size}件のおすすめ作品を作成しました。"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to generate AI recommendations", e)
                _errorMessage.value = e.message ?: "おすすめの生成に失敗しました。"
            } finally {
                _isLoading.value = false
                _loadingStage.value = ""
            }
        }
    }

    fun cancelGeneration() {
        activeGenerationJob?.cancel()
        activeGenerationJob = null
        _isLoading.value = false
        _loadingStage.value = ""
    }

    fun addVerifiedNovelToLibrary(item: RecommendationItem) {
        val targetUrl = item.verifiedUrl ?: return
        if (item.id in _addingItemIds.value) return

        viewModelScope.launch {
            _addingItemIds.update { it + item.id }
            try {
                val added = novelRepository.addOrRefreshNovelFromUrl(targetUrl)
                novelRepository.startDownloadMissingEpisodes(added.novelId)
                _snackbarMessage.value = "「${added.title}」を本棚に追加し、本文の保存を開始しました。"
            } catch (e: Exception) {
                Log.e(TAG, "Failed to add recommended novel", e)
                _snackbarMessage.value = e.message ?: "本棚への追加に失敗しました。"
            } finally {
                _addingItemIds.update { it - item.id }
            }
        }
    }

    fun dismissError() {
        _errorMessage.value = null
    }

    fun consumeSnackbar() {
        _snackbarMessage.value = null
    }

    private data class BaseData(
        val settings: AiApiSettings,
        val cachedResult: RecommendationResult?,
        val novels: List<NovelEntity>,
        val folders: List<FolderEntity>
    )

    private data class InputState(
        val folderScope: RecommendationFolderScope,
        val siteScope: RecommendationSiteScope,
        val mood: String
    )

    private data class StatusState(
        val isLoading: Boolean,
        val loadingStage: String,
        val errorMessage: String?,
        val addingIds: Set<String>,
        val snackbarMessage: String?
    )

    companion object {
        private const val TAG = "RecommendationVM"

        fun factory(
            novelRepository: NovelRepository,
            recommendationRepository: RecommendationRepository
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return RecommendationViewModel(novelRepository, recommendationRepository) as T
            }
        }
    }
}
