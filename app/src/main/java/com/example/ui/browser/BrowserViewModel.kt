package com.example.ui.browser

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.model.SiteType
import com.example.data.network.NovelUrlMatch
import com.example.data.network.NovelUrlParser
import com.example.data.repository.NovelRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

    private val _uiState = MutableStateFlow(BrowserUiState())
    val uiState: StateFlow<BrowserUiState> = _uiState.asStateFlow()

    fun onPageUrlChanged(url: String, title: String? = null) {
        val match = NovelUrlParser.parse(url)
        _uiState.update { state ->
            state.copy(
                currentUrl = url,
                pageTitle = title?.ifBlank { state.pageTitle } ?: state.pageTitle,
                detectedMatch = match,
                existingSavedNovelId = if (match == null) null else state.existingSavedNovelId
            )
        }
        if (match != null) {
            viewModelScope.launch {
                val saved = repository.findNovelByUrl(match.canonicalWorkUrl)
                _uiState.update { state ->
                    if (state.detectedMatch?.canonicalWorkUrl == match.canonicalWorkUrl) {
                        state.copy(existingSavedNovelId = saved?.id)
                    } else {
                        state
                    }
                }
            }
        }
    }

    fun saveCurrentDetectedNovel(onSaved: (Long) -> Unit) {
        val match = _uiState.value.detectedMatch ?: return
        if (_uiState.value.isSaving) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }
            try {
                val res = repository.addOrRefreshNovelFromUrl(match.canonicalWorkUrl)
                repository.startDownloadMissingEpisodes(res.novelId)
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        existingSavedNovelId = res.novelId,
                        snackbarMessage = "「${res.title}」を本棚に保存し、本文の取得を開始しました。"
                    )
                }
                onSaved(res.novelId)
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isSaving = false,
                        snackbarMessage = e.message ?: "作品の保存に失敗しました。"
                    )
                }
            }
        }
    }

    fun consumeSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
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
