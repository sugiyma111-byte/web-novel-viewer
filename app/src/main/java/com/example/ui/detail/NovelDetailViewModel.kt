package com.example.ui.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.EpisodeEntity
import com.example.data.local.FolderEntity
import com.example.data.local.NovelEntity
import com.example.data.model.ReadingStatus
import com.example.data.repository.DownloadProgress
import com.example.data.repository.NovelRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class NovelDetailUiState(
    val novel: NovelEntity? = null,
    val episodes: List<EpisodeEntity> = emptyList(),
    val folders: List<FolderEntity> = emptyList(),
    val isDescending: Boolean = false,
    val isRefreshingToc: Boolean = false,
    val downloadProgress: DownloadProgress? = null,
    val snackbarMessage: String? = null
)

class NovelDetailViewModel(
    private val novelId: Long,
    private val repository: NovelRepository
) : ViewModel() {

    private val _isDescending = MutableStateFlow(false)
    private val _isRefreshingToc = MutableStateFlow(false)
    private val _snackbarMessage = MutableStateFlow<String?>(null)

    init {
        viewModelScope.launch {
            repository.clearNewUpdatesFlag(novelId)
        }
    }

    val uiState: StateFlow<NovelDetailUiState> = combine(
        repository.observeNovel(novelId),
        repository.observeEpisodes(novelId),
        repository.allFolders,
        _isDescending,
        _isRefreshingToc,
        repository.downloadProgress,
        _snackbarMessage
    ) { values ->
        val novel = values[0] as NovelEntity?
        @Suppress("UNCHECKED_CAST")
        val rawEpisodes = values[1] as List<EpisodeEntity>
        @Suppress("UNCHECKED_CAST")
        val folders = values[2] as List<FolderEntity>
        val descending = values[3] as Boolean
        val refreshing = values[4] as Boolean
        val dlProgress = values[5] as DownloadProgress?
        val message = values[6] as String?

        NovelDetailUiState(
            novel = novel,
            episodes = if (descending) rawEpisodes.reversed() else rawEpisodes,
            folders = folders,
            isDescending = descending,
            isRefreshingToc = refreshing,
            downloadProgress = dlProgress?.takeIf { it.novelId == novelId },
            snackbarMessage = message
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = NovelDetailUiState()
    )

    fun toggleSortOrder() {
        _isDescending.value = !_isDescending.value
    }

    fun toggleFavorite() {
        val novel = uiState.value.novel ?: return
        viewModelScope.launch {
            repository.toggleFavorite(novel.id, !novel.isFavorite)
        }
    }

    fun setReadingStatus(status: ReadingStatus) {
        viewModelScope.launch {
            repository.setReadingStatus(novelId, status)
        }
    }

    fun moveToFolder(folderId: Long?, folderName: String?) {
        viewModelScope.launch {
            try {
                repository.moveNovelToFolder(novelId, folderId)
                _snackbarMessage.value = if (folderName.isNullOrBlank()) {
                    "「未分類」に移動しました。"
                } else {
                    "「$folderName」に移動しました。"
                }
            } catch (e: Exception) {
                _snackbarMessage.value = e.message ?: "フォルダの移動に失敗しました。"
            }
        }
    }

    fun createFolderAndMove(folderName: String) {
        viewModelScope.launch {
            try {
                val newFolderId = repository.createFolder(folderName)
                repository.moveNovelToFolder(novelId, newFolderId)
                _snackbarMessage.value = "フォルダ「${folderName.trim()}」を作成して移動しました。"
            } catch (e: Exception) {
                _snackbarMessage.value = e.message ?: "フォルダの作成・移動に失敗しました。"
            }
        }
    }

    fun refreshToc() {
        val novel = uiState.value.novel ?: return
        if (_isRefreshingToc.value) return
        viewModelScope.launch {
            _isRefreshingToc.value = true
            try {
                val res = repository.addOrRefreshNovelFromUrl(novel.url)
                _snackbarMessage.value = if (res.newEpisodesAdded > 0) {
                    "新着${res.newEpisodesAdded}話を追加しました。"
                } else {
                    "目次は最新です（全${res.episodeCount}話）。"
                }
            } catch (e: Exception) {
                _snackbarMessage.value = e.message ?: "目次の更新に失敗しました。"
            } finally {
                _isRefreshingToc.value = false
            }
        }
    }

    fun downloadMissingEpisodes() {
        repository.startDownloadMissingEpisodes(novelId)
    }

    fun cancelDownload() {
        repository.cancelDownload()
    }

    fun clearDownloadError() {
        repository.clearDownloadError()
    }

    fun deleteNovel(onDeleted: () -> Unit) {
        viewModelScope.launch {
            repository.deleteNovel(novelId)
            onDeleted()
        }
    }

    fun consumeSnackbar() {
        _snackbarMessage.value = null
    }

    companion object {
        fun factory(novelId: Long, repository: NovelRepository): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return NovelDetailViewModel(novelId, repository) as T
                }
            }
    }
}
