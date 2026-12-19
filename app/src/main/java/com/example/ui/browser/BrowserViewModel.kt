package com.example.ui.browser

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.model.SiteType
import com.example.data.network.NovelUrlMatch
import com.example.data.network.NovelUrlParser
import com.example.data.repository.NovelRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class BrowserUiState(
    val currentUrl: String = SiteType.NAROU.homeUrl,
    val pageTitle: String = SiteType.NAROU.displayName,
    val detectedMatch: NovelUrlMatch? = null,
    val existingSavedNovelId: Long? = null,
    val isSaving: Boolean = false,
    val snackbarMessage: String? = null
)

class BrowserViewModel(
    private val repository: NovelRepository
) : ViewModel() {

    private val _localState = MutableStateFlow(BrowserUiState())

    val uiState: StateFlow<BrowserUiState> = combine(
        _localState,
        repository.allNovels
    ) { local, novels ->
        val match = local.detectedMatch
        val liveSavedId = if (match != null) {
            novels.firstOrNull {
                it.siteType == match.siteType.id && it.siteWorkId == match.workId
            }?.id
        } else {
            null
        }
        local.copy(existingSavedNovelId = liveSavedId)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = BrowserUiState()
    )

    fun onPageUrlChanged(url: String, title: String? = null) {
        val match = NovelUrlParser.parse(url)
        _localState.update { state ->
            state.copy(
                currentUrl = url,
                pageTitle = title?.ifBlank { state.pageTitle } ?: state.pageTitle,
                detectedMatch = match
            )
        }
    }

    fun saveCurrentDetectedNovel(onSaved: (Long) -> Unit) {
        val match = _localState.value.detectedMatch ?: return
        if (_localState.value.isSaving) return
        viewModelScope.launch {
            _localState.update { it.copy(isSaving = true) }
            try {
                val res = repository.addOrRefreshNovelFromUrl(match.canonicalWorkUrl)
                repository.startDownloadMissingEpisodes(res.novelId)
                _localState.update {
                    it.copy(
                        isSaving = false,
                        snackbarMessage = "「${res.title}」を本棚に保存し、本文の取得を開始しました。"
                    )
                }
                onSaved(res.novelId)
            } catch (e: Exception) {
                _localState.update {
                    it.copy(
                        isSaving = false,
                        snackbarMessage = e.message ?: "作品の保存に失敗しました。"
                    )
                }
            }
        }
    }

    fun consumeSnackbar() {
        _localState.update { it.copy(snackbarMessage = null) }
    }

    companion object {
        fun factory(repository: NovelRepository): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return BrowserViewModel(repository) as T
                }
            }
    }
}
