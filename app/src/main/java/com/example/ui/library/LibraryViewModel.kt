package com.example.ui.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.FolderEntity
import com.example.data.local.NovelEntity
import com.example.data.model.ReadingStatus
import com.example.data.repository.DownloadProgress
import com.example.data.repository.NovelRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class LibraryFilter(val label: String) {
    ALL("すべて"),
    READING("読書中"),
    UNREAD("積読"),
    COMPLETED("読了"),
    FAVORITE("お気に入り")
}

sealed interface FolderFilter {
    data object All : FolderFilter
    data object Unassigned : FolderFilter
    data class ByFolder(val folderId: Long) : FolderFilter
}

data class LibraryUiState(
    val novels: List<NovelEntity> = emptyList(),
    val totalCount: Int = 0,
    val folders: List<FolderEntity> = emptyList(),
    val folderCounts: Map<Long, Int> = emptyMap(),
    val unassignedCount: Int = 0,
    val selectedFolderFilter: FolderFilter = FolderFilter.All,
    val selectedFilter: LibraryFilter = LibraryFilter.ALL,
    val searchQuery: String = "",
    val isAddingNovel: Boolean = false,
    val isCheckingUpdates: Boolean = false,
    val downloadProgress: DownloadProgress? = null,
    val snackbarMessage: String? = null
)

class LibraryViewModel(
    private val repository: NovelRepository
) : ViewModel() {

    private val _selectedFolderFilter = MutableStateFlow<FolderFilter>(FolderFilter.All)
    private val _selectedFilter = MutableStateFlow(LibraryFilter.ALL)
    private val _searchQuery = MutableStateFlow("")
    private val _isAddingNovel = MutableStateFlow(false)
    private val _isCheckingUpdates = MutableStateFlow(false)
    private val _snackbarMessage = MutableStateFlow<String?>(null)

    private val _pendingSharedUrl = MutableStateFlow<String?>(null)
    val pendingSharedUrl: StateFlow<String?> = _pendingSharedUrl.asStateFlow()

    val uiState: StateFlow<LibraryUiState> = combine(
        repository.allNovels,
        repository.allFolders,
        _selectedFolderFilter,
        _selectedFilter,
        _searchQuery,
        _isAddingNovel,
        _isCheckingUpdates,
        repository.downloadProgress,
        _snackbarMessage
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val allNovels = values[0] as List<NovelEntity>
        @Suppress("UNCHECKED_CAST")
        val allFolders = values[1] as List<FolderEntity>
        val rawFolderFilter = values[2] as FolderFilter
        val filter = values[3] as LibraryFilter
        val query = values[4] as String
        val adding = values[5] as Boolean
        val checking = values[6] as Boolean
        val dlProgress = values[7] as DownloadProgress?
        val snackbar = values[8] as String?

        // Reset folder selection gracefully if the selected folder was deleted
        val validFolderIds = allFolders.map { it.id }.toSet()
        val effectiveFolderFilter = when (rawFolderFilter) {
            is FolderFilter.ByFolder -> {
                if (rawFolderFilter.folderId in validFolderIds) rawFolderFilter else FolderFilter.All
            }
            else -> rawFolderFilter
        }

        val folderCounts = allNovels
            .mapNotNull { it.folderId }
            .groupingBy { it }
            .eachCount()
        val unassignedCount = allNovels.count { it.folderId == null }

        val filtered = allNovels.filter { novel ->
            val matchesFolder = when (effectiveFolderFilter) {
                FolderFilter.All -> true
                FolderFilter.Unassigned -> novel.folderId == null
                is FolderFilter.ByFolder -> novel.folderId == effectiveFolderFilter.folderId
            }
            val matchesFilter = when (filter) {
                LibraryFilter.ALL -> true
                LibraryFilter.READING -> novel.status == ReadingStatus.READING.id
                LibraryFilter.UNREAD -> novel.status == ReadingStatus.UNREAD.id
                LibraryFilter.COMPLETED -> novel.status == ReadingStatus.COMPLETED.id
                LibraryFilter.FAVORITE -> novel.isFavorite
            }
            val matchesQuery = query.isBlank() ||
                novel.title.contains(query, ignoreCase = true) ||
                novel.author.contains(query, ignoreCase = true)
            matchesFolder && matchesFilter && matchesQuery
        }

        LibraryUiState(
            novels = filtered,
            totalCount = allNovels.size,
            folders = allFolders,
            folderCounts = folderCounts,
            unassignedCount = unassignedCount,
            selectedFolderFilter = effectiveFolderFilter,
            selectedFilter = filter,
            searchQuery = query,
            isAddingNovel = adding,
            isCheckingUpdates = checking,
            downloadProgress = dlProgress,
            snackbarMessage = snackbar
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = LibraryUiState()
    )

    fun selectFolderFilter(folderFilter: FolderFilter) {
        _selectedFolderFilter.value = folderFilter
    }

    fun selectFilter(filter: LibraryFilter) {
        _selectedFilter.value = filter
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun onSharedTextReceived(text: String) {
        _pendingSharedUrl.value = text
    }

    fun consumePendingSharedUrl() {
        _pendingSharedUrl.value = null
    }

    fun createFolder(name: String) {
        viewModelScope.launch {
            try {
                repository.createFolder(name)
                _snackbarMessage.value = "フォルダ「${name.trim()}」を作成しました。"
            } catch (e: Exception) {
                _snackbarMessage.value = e.message ?: "フォルダの作成に失敗しました。"
            }
        }
    }

    fun renameFolder(folderId: Long, newName: String) {
        viewModelScope.launch {
            try {
                repository.renameFolder(folderId, newName)
                _snackbarMessage.value = "フォルダ名を「${newName.trim()}」に変更しました。"
            } catch (e: Exception) {
                _snackbarMessage.value = e.message ?: "フォルダ名の変更に失敗しました。"
            }
        }
    }

    fun deleteFolder(folderId: Long) {
        viewModelScope.launch {
            try {
                if ((_selectedFolderFilter.value as? FolderFilter.ByFolder)?.folderId == folderId) {
                    _selectedFolderFilter.value = FolderFilter.All
                }
                repository.deleteFolder(folderId)
                _snackbarMessage.value = "フォルダを削除しました（中の小説は本棚に残ります）。"
            } catch (e: Exception) {
                _snackbarMessage.value = e.message ?: "フォルダの削除に失敗しました。"
            }
        }
    }

    fun moveNovelToFolder(novelId: Long, folderId: Long?, folderName: String?) {
        viewModelScope.launch {
            try {
                repository.moveNovelToFolder(novelId, folderId)
                _snackbarMessage.value = if (folderName.isNullOrBlank()) {
                    "作品を「未分類」に移動しました。"
                } else {
                    "作品を「$folderName」に移動しました。"
                }
            } catch (e: Exception) {
                _snackbarMessage.value = e.message ?: "フォルダの移動に失敗しました。"
            }
        }
    }

    fun createFolderAndMoveNovel(novelId: Long, folderName: String) {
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

    fun addNovelFromUrl(
        rawUrl: String,
        autoDownload: Boolean = true,
        onAdded: ((Long) -> Unit)? = null
    ) {
        if (_isAddingNovel.value) return
        val activeFolderId = (_selectedFolderFilter.value as? FolderFilter.ByFolder)?.folderId
        viewModelScope.launch {
            _isAddingNovel.value = true
            try {
                val result = repository.addOrRefreshNovelFromUrl(rawUrl, initialFolderId = activeFolderId)
                val msg = if (result.isNew) {
                    "「${result.title}」を本棚に追加しました（全${result.episodeCount}話）"
                } else if (result.newEpisodesAdded > 0) {
                    "「${result.title}」を更新しました（新着${result.newEpisodesAdded}話）"
                } else {
                    "「${result.title}」はすでに本棚に登録されています"
                }
                _snackbarMessage.value = msg
                if (autoDownload) {
                    repository.startDownloadMissingEpisodes(result.novelId)
                }
                onAdded?.invoke(result.novelId)
            } catch (e: Exception) {
                _snackbarMessage.value = e.message ?: "作品の追加に失敗しました。"
            } finally {
                _isAddingNovel.value = false
            }
        }
    }

    fun checkAllForUpdates() {
        if (_isCheckingUpdates.value) return
        viewModelScope.launch {
            _isCheckingUpdates.value = true
            try {
                val summary = repository.checkAllNovelsForUpdates()
                _snackbarMessage.value = when {
                    summary.checkedCount == 0 -> "本棚に作品がありません。"
                    summary.updatedNovelsCount > 0 ->
                        "${summary.updatedNovelsCount}作品で合計${summary.totalNewEpisodes}話の新着が見つかりました。"
                    summary.failedCount > 0 ->
                        "更新チェック完了（${summary.failedCount}件は取得できませんでした）"
                    else -> "すべての作品は最新です。"
                }
            } catch (e: Exception) {
                _snackbarMessage.value = e.message ?: "更新チェック中にエラーが発生しました。"
            } finally {
                _isCheckingUpdates.value = false
            }
        }
    }

    fun toggleFavorite(novel: NovelEntity) {
        viewModelScope.launch {
            repository.toggleFavorite(novel.id, !novel.isFavorite)
        }
    }

    fun cancelDownload() {
        repository.cancelDownload()
    }

    fun retryDownload(novelId: Long) {
        repository.clearDownloadError()
        repository.startDownloadMissingEpisodes(novelId)
    }

    fun clearDownloadError() {
        repository.clearDownloadError()
    }

    fun consumeSnackbar() {
        _snackbarMessage.value = null
    }

    companion object {
        fun factory(repository: NovelRepository): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return LibraryViewModel(repository) as T
                }
            }
    }
}
