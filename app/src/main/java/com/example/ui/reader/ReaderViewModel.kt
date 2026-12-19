package com.example.ui.reader

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.EpisodeEntity
import com.example.data.local.NovelEntity
import com.example.data.preferences.AppThemeMode
import com.example.data.preferences.ReaderFontStyle
import com.example.data.preferences.ReaderPreferences
import com.example.data.preferences.ReaderPreferencesRepository
import com.example.data.repository.NovelRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ReaderUiState(
    val novel: NovelEntity? = null,
    val allEpisodes: List<EpisodeEntity> = emptyList(),
    val currentEpisodeNumber: Int = 1,
    val currentEpisode: EpisodeEntity? = null,
    val isLoadingEpisode: Boolean = false,
    val errorMessage: String? = null,
    val preferences: ReaderPreferences = ReaderPreferences()
) {
    val hasPrev: Boolean
        get() = allEpisodes.any { it.episodeNumber < currentEpisodeNumber }
    val hasNext: Boolean
        get() = allEpisodes.any { it.episodeNumber > currentEpisodeNumber }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderViewModel(
    private val novelId: Long,
    initialEpisodeNumber: Int,
    private val repository: NovelRepository,
    private val preferencesRepository: ReaderPreferencesRepository
) : ViewModel() {

    private val _currentEpisodeNumber = MutableStateFlow(initialEpisodeNumber.coerceAtLeast(1))
    private val _isLoadingEpisode = MutableStateFlow(false)
    private val _errorMessage = MutableStateFlow<String?>(null)
    private var loadEpisodeJob: Job? = null

    private val currentEpisodeFlow = _currentEpisodeNumber.flatMapLatest { epNum ->
        repository.observeEpisode(novelId, epNum)
    }

    val uiState: StateFlow<ReaderUiState> = combine(
        repository.observeNovel(novelId),
        repository.observeEpisodes(novelId),
        _currentEpisodeNumber,
        currentEpisodeFlow,
        _isLoadingEpisode,
        _errorMessage,
        preferencesRepository.preferencesFlow
    ) { values ->
        val novel = values[0] as NovelEntity?
        @Suppress("UNCHECKED_CAST")
        val allEpisodes = values[1] as List<EpisodeEntity>
        val epNum = values[2] as Int
        val currentEp = values[3] as EpisodeEntity?
        val loading = values[4] as Boolean
        val err = values[5] as String?
        val prefs = values[6] as ReaderPreferences

        ReaderUiState(
            novel = novel,
            allEpisodes = allEpisodes,
            currentEpisodeNumber = epNum,
            currentEpisode = currentEp,
            isLoadingEpisode = loading,
            errorMessage = err,
            preferences = prefs
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = ReaderUiState(currentEpisodeNumber = initialEpisodeNumber.coerceAtLeast(1))
    )

    init {
        ensureCurrentEpisodeLoaded(initialEpisodeNumber.coerceAtLeast(1))
    }

    fun selectEpisode(episodeNumber: Int) {
        if (episodeNumber < 1) return
        _errorMessage.value = null
        _currentEpisodeNumber.value = episodeNumber
        ensureCurrentEpisodeLoaded(episodeNumber)
    }

    fun goToPreviousEpisode() {
        val prev = uiState.value.allEpisodes
            .lastOrNull { it.episodeNumber < _currentEpisodeNumber.value }
            ?: return
        selectEpisode(prev.episodeNumber)
    }

    fun goToNextEpisode() {
        val next = uiState.value.allEpisodes
            .firstOrNull { it.episodeNumber > _currentEpisodeNumber.value }
            ?: return
        selectEpisode(next.episodeNumber)
    }

    fun retryLoadCurrentEpisode() {
        ensureCurrentEpisodeLoaded(_currentEpisodeNumber.value, forceFetch = true)
    }

    private fun ensureCurrentEpisodeLoaded(episodeNumber: Int, forceFetch: Boolean = false) {
        loadEpisodeJob?.cancel()
        loadEpisodeJob = viewModelScope.launch {
            _errorMessage.value = null
            // Read directly from Room so already-downloaded episodes open offline immediately
            val cached = repository.getEpisodeOnce(novelId, episodeNumber)
            if (!forceFetch && cached != null && cached.isDownloaded && cached.body.isNotBlank()) {
                _isLoadingEpisode.value = false
                repository.saveReadingPosition(
                    novelId = novelId,
                    episodeNumber = episodeNumber,
                    itemIndex = cached.scrollItemIndex,
                    itemOffset = cached.scrollItemOffset,
                    markAsRead = false
                )
                return@launch
            }

            _isLoadingEpisode.value = true
            try {
                val loaded = repository.downloadSingleEpisode(novelId, episodeNumber)
                if (_currentEpisodeNumber.value == episodeNumber) {
                    repository.saveReadingPosition(
                        novelId = novelId,
                        episodeNumber = episodeNumber,
                        itemIndex = loaded.scrollItemIndex,
                        itemOffset = loaded.scrollItemOffset,
                        markAsRead = false
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (_currentEpisodeNumber.value == episodeNumber) {
                    val fallback = repository.getEpisodeOnce(novelId, episodeNumber)
                    if (fallback == null || !fallback.isDownloaded || fallback.body.isBlank()) {
                        _errorMessage.value = e.message ?: "本文の読み込みに失敗しました。"
                    }
                }
            } finally {
                if (_currentEpisodeNumber.value == episodeNumber) {
                    _isLoadingEpisode.value = false
                }
            }
        }
    }

    fun saveScrollProgress(
        episodeNumber: Int,
        itemIndex: Int,
        itemOffset: Int,
        reachedEnd: Boolean
    ) {
        if (episodeNumber < 1) return
        viewModelScope.launch {
            repository.saveReadingPosition(
                novelId = novelId,
                episodeNumber = episodeNumber,
                itemIndex = itemIndex,
                itemOffset = itemOffset,
                markAsRead = reachedEnd
            )
        }
    }

    // Preference shortcuts for in-reader settings sheet
    fun setThemeMode(mode: AppThemeMode) = viewModelScope.launch { preferencesRepository.setThemeMode(mode) }
    fun setFontStyle(style: ReaderFontStyle) = viewModelScope.launch { preferencesRepository.setFontStyle(style) }
    fun setFontSizeSp(size: Float) = viewModelScope.launch { preferencesRepository.setFontSizeSp(size) }
    fun setLineHeight(mult: Float) = viewModelScope.launch { preferencesRepository.setLineHeightMultiplier(mult) }
    fun setHorizontalPadding(dp: Int) = viewModelScope.launch { preferencesRepository.setHorizontalPaddingDp(dp) }
    fun setShowRuby(show: Boolean) = viewModelScope.launch { preferencesRepository.setShowRuby(show) }
    fun setShowPrefaceAfterword(show: Boolean) = viewModelScope.launch { preferencesRepository.setShowPrefaceAfterword(show) }
    fun setKeepScreenOn(keep: Boolean) = viewModelScope.launch { preferencesRepository.setKeepScreenOn(keep) }

    companion object {
        fun factory(
            novelId: Long,
            episodeNumber: Int,
            repository: NovelRepository,
            preferencesRepository: ReaderPreferencesRepository
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return ReaderViewModel(novelId, episodeNumber, repository, preferencesRepository) as T
            }
        }
    }
}
