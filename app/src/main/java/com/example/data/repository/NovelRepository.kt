package com.example.data.repository

import com.example.data.local.EpisodeEntity
import com.example.data.local.NovelDao
import com.example.data.local.NovelEntity
import com.example.data.model.ReadingStatus
import com.example.data.model.SiteType
import com.example.data.network.HamelnParser
import com.example.data.network.KakuyomuParser
import com.example.data.network.NarouParser
import com.example.data.network.NovelHttpClient
import com.example.data.network.NovelUrlParser
import com.example.data.network.ParsedEpisodeContent
import com.example.data.network.ParsedWorkToc
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class DownloadProgress(
    val novelId: Long,
    val novelTitle: String,
    val completedCount: Int,
    val totalTargetCount: Int,
    val currentEpisodeTitle: String = "",
    val errorMessage: String? = null
)

data class AddNovelResult(
    val novelId: Long,
    val title: String,
    val episodeCount: Int,
    val isNew: Boolean,
    val newEpisodesAdded: Int
)

data class UpdateCheckSummary(
    val checkedCount: Int,
    val updatedNovelsCount: Int,
    val totalNewEpisodes: Int,
    val failedCount: Int
)

data class BackupRestoreSummary(
    val restoredCount: Int,
    val skippedExistingCount: Int,
    val failedCount: Int
)

class NovelRepository(
    private val novelDao: NovelDao,
    private val httpClient: NovelHttpClient
) {
    private val narouParser = NarouParser(httpClient)
    private val hamelnParser = HamelnParser(httpClient)
    private val kakuyomuParser = KakuyomuParser(httpClient)

    private val downloadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeDownloadJob: Job? = null

    private val _downloadProgress = MutableStateFlow<DownloadProgress?>(null)
    val downloadProgress: StateFlow<DownloadProgress?> = _downloadProgress.asStateFlow()

    val allNovels: Flow<List<NovelEntity>> = novelDao.observeAllNovels()
    val totalDownloadedEpisodes: Flow<Int> = novelDao.observeTotalDownloadedEpisodes()

    fun observeNovel(novelId: Long): Flow<NovelEntity?> = novelDao.observeNovelById(novelId)

    fun observeEpisodes(novelId: Long): Flow<List<EpisodeEntity>> = novelDao.observeEpisodesForNovel(novelId)

    fun observeEpisode(novelId: Long, episodeNumber: Int): Flow<EpisodeEntity?> =
        novelDao.observeEpisode(novelId, episodeNumber)

    suspend fun findNovelByUrl(rawUrl: String): NovelEntity? {
        val match = NovelUrlParser.parse(rawUrl) ?: return null
        return novelDao.getNovelBySiteAndWorkId(match.siteType.id, match.workId)
    }

    suspend fun addOrRefreshNovelFromUrl(rawInput: String): AddNovelResult = withContext(Dispatchers.IO) {
        val match = NovelUrlParser.parse(rawInput)
            ?: throw IllegalArgumentException("対応していないURLです。小説家になろう・ハーメルン・カクヨムの作品URLを入力してください。")

        val parsedToc: ParsedWorkToc = when (match.siteType) {
            SiteType.NAROU -> narouParser.fetchWorkToc(match)
            SiteType.HAMELN -> hamelnParser.fetchWorkToc(match)
            SiteType.KAKUYOMU -> kakuyomuParser.fetchWorkToc(match)
        }

        if (parsedToc.episodes.isEmpty()) {
            throw IllegalStateException("目次（エピソード一覧）を取得できませんでした。作品が非公開またはサイト構造が変更された可能性があります。")
        }

        val now = System.currentTimeMillis()
        val existing = novelDao.getNovelBySiteAndWorkId(parsedToc.siteType.id, parsedToc.siteWorkId)

        val novelId: Long
        val isNew: Boolean
        val previousEpisodeCount: Int

        if (existing == null) {
            isNew = true
            previousEpisodeCount = 0
            novelId = novelDao.insertNovel(
                NovelEntity(
                    siteType = parsedToc.siteType.id,
                    siteWorkId = parsedToc.siteWorkId,
                    url = parsedToc.canonicalUrl,
                    title = parsedToc.title,
                    author = parsedToc.author,
                    synopsis = parsedToc.synopsis,
                    status = ReadingStatus.UNREAD.id,
                    totalEpisodes = parsedToc.episodes.size,
                    isShortStory = parsedToc.isShortStory,
                    addedAt = now,
                    lastCheckedAt = now
                )
            )
        } else {
            isNew = false
            novelId = existing.id
            previousEpisodeCount = existing.totalEpisodes
            val hasNew = parsedToc.episodes.size > existing.totalEpisodes
            novelDao.updateNovel(
                existing.copy(
                    title = parsedToc.title,
                    author = parsedToc.author,
                    synopsis = parsedToc.synopsis.ifBlank { existing.synopsis },
                    totalEpisodes = parsedToc.episodes.size,
                    isShortStory = parsedToc.isShortStory,
                    hasNewUpdates = existing.hasNewUpdates || hasNew,
                    lastCheckedAt = now
                )
            )
        }

        val existingEpisodesByRemoteId = novelDao.getEpisodesForNovelOnce(novelId)
            .associateBy { it.remoteId }

        val mergedEpisodes = parsedToc.episodes.map { parsedEp ->
            val old = existingEpisodesByRemoteId[parsedEp.remoteId]
            val inlineBody = if (parsedToc.isShortStory && parsedEp.episodeNumber == 1) {
                parsedToc.inlineShortStoryContent
            } else {
                null
            }
            EpisodeEntity(
                id = old?.id ?: 0L,
                novelId = novelId,
                episodeNumber = parsedEp.episodeNumber,
                remoteId = parsedEp.remoteId,
                chapterTitle = parsedEp.chapterTitle,
                title = parsedEp.title,
                url = parsedEp.url,
                publishedAt = parsedEp.publishedAt,
                preface = inlineBody?.preface ?: old?.preface.orEmpty(),
                body = inlineBody?.body ?: old?.body.orEmpty(),
                afterword = inlineBody?.afterword ?: old?.afterword.orEmpty(),
                isDownloaded = inlineBody != null || (old?.isDownloaded ?: false),
                isRead = old?.isRead ?: false,
                scrollItemIndex = old?.scrollItemIndex ?: 0,
                scrollItemOffset = old?.scrollItemOffset ?: 0,
                downloadedAt = if (inlineBody != null) now else (old?.downloadedAt ?: 0L)
            )
        }

        novelDao.insertEpisodes(mergedEpisodes)
        refreshNovelCounts(novelId)

        val newAdded = (parsedToc.episodes.size - previousEpisodeCount).coerceAtLeast(0)
        AddNovelResult(
            novelId = novelId,
            title = parsedToc.title,
            episodeCount = parsedToc.episodes.size,
            isNew = isNew,
            newEpisodesAdded = newAdded
        )
    }

    suspend fun downloadSingleEpisode(novelId: Long, episodeNumber: Int): EpisodeEntity =
        withContext(Dispatchers.IO) {
            val novel = novelDao.getNovelById(novelId)
                ?: throw IllegalStateException("作品が見つかりません。")
            val episode = novelDao.getEpisode(novelId, episodeNumber)
                ?: throw IllegalStateException("指定された話が見つかりません。")

            val content = fetchEpisodeContentBySite(
                siteType = SiteType.fromId(novel.siteType),
                episodeUrl = episode.url,
                referer = novel.url
            )

            if (content.body.isBlank()) {
                throw IllegalStateException("本文を取得できませんでした。アプリ内ブラウザでページを確認してみてください。")
            }

            val now = System.currentTimeMillis()
            novelDao.saveEpisodeContent(
                novelId = novelId,
                episodeNumber = episodeNumber,
                preface = content.preface,
                body = content.body,
                afterword = content.afterword,
                downloadedAt = now
            )
            refreshNovelCounts(novelId)
            novelDao.getEpisode(novelId, episodeNumber) ?: episode.copy(
                preface = content.preface,
                body = content.body,
                afterword = content.afterword,
                isDownloaded = true,
                downloadedAt = now
            )
        }

    fun startDownloadMissingEpisodes(novelId: Long) {
        activeDownloadJob?.cancel()
        activeDownloadJob = downloadScope.launch {
            val novel = novelDao.getNovelById(novelId) ?: return@launch
            val siteType = SiteType.fromId(novel.siteType)
            val missing = novelDao.getEpisodesForNovelOnce(novelId).filter { !it.isDownloaded }
            if (missing.isEmpty()) {
                _downloadProgress.value = null
                return@launch
            }

            val total = missing.size
            var completed = 0
            try {
                for (episode in missing) {
                    _downloadProgress.value = DownloadProgress(
                        novelId = novelId,
                        novelTitle = novel.title,
                        completedCount = completed,
                        totalTargetCount = total,
                        currentEpisodeTitle = episode.title
                    )
                    val content = fetchEpisodeContentBySite(
                        siteType = siteType,
                        episodeUrl = episode.url,
                        referer = novel.url
                    )
                    if (content.body.isNotBlank()) {
                        novelDao.saveEpisodeContent(
                            novelId = novelId,
                            episodeNumber = episode.episodeNumber,
                            preface = content.preface,
                            body = content.body,
                            afterword = content.afterword,
                            downloadedAt = System.currentTimeMillis()
                        )
                        completed++
                        refreshNovelCounts(novelId)
                    }
                    // Polite delay between episode fetches to respect site servers
                    if (completed < total) {
                        delay(1100L)
                    }
                }
                _downloadProgress.value = null
            } catch (e: CancellationException) {
                _downloadProgress.value = null
                throw e
            } catch (e: Exception) {
                _downloadProgress.value = DownloadProgress(
                    novelId = novelId,
                    novelTitle = novel.title,
                    completedCount = completed,
                    totalTargetCount = total,
                    errorMessage = e.message ?: "ダウンロード中にエラーが発生しました。"
                )
            }
        }
    }

    fun cancelDownload() {
        activeDownloadJob?.cancel()
        activeDownloadJob = null
        _downloadProgress.value = null
    }

    fun clearDownloadError() {
        if (_downloadProgress.value?.errorMessage != null) {
            _downloadProgress.value = null
        }
    }

    suspend fun checkAllNovelsForUpdates(): UpdateCheckSummary = withContext(Dispatchers.IO) {
        val novels = novelDao.getAllNovelsOnce()
        var updatedCount = 0
        var totalNew = 0
        var failed = 0
        for ((index, novel) in novels.withIndex()) {
            try {
                val res = addOrRefreshNovelFromUrl(novel.url)
                if (res.newEpisodesAdded > 0) {
                    updatedCount++
                    totalNew += res.newEpisodesAdded
                }
            } catch (_: Exception) {
                failed++
            }
            if (index < novels.lastIndex) {
                delay(900L)
            }
        }
        UpdateCheckSummary(
            checkedCount = novels.size,
            updatedNovelsCount = updatedCount,
            totalNewEpisodes = totalNew,
            failedCount = failed
        )
    }

    suspend fun toggleFavorite(novelId: Long, isFavorite: Boolean) {
        novelDao.setFavorite(novelId, isFavorite)
    }

    suspend fun setReadingStatus(novelId: Long, status: ReadingStatus) {
        novelDao.setStatus(novelId, status.id)
    }

    suspend fun clearNewUpdatesFlag(novelId: Long) {
        novelDao.setHasNewUpdates(novelId, false)
    }

    suspend fun deleteNovel(novelId: Long) {
        if (_downloadProgress.value?.novelId == novelId) {
            cancelDownload()
        }
        novelDao.deleteNovelById(novelId)
    }

    suspend fun saveReadingPosition(
        novelId: Long,
        episodeNumber: Int,
        itemIndex: Int,
        itemOffset: Int,
        markAsRead: Boolean
    ) {
        novelDao.saveScrollPosition(novelId, episodeNumber, itemIndex, itemOffset)
        novelDao.markLastRead(novelId, episodeNumber, System.currentTimeMillis())
        if (markAsRead) {
            novelDao.setEpisodeRead(novelId, episodeNumber, true)
            refreshNovelCounts(novelId)
            val novel = novelDao.getNovelById(novelId)
            if (novel != null && novel.totalEpisodes > 0 && novel.readEpisodes >= novel.totalEpisodes) {
                novelDao.setStatus(novelId, ReadingStatus.COMPLETED.id)
            }
        }
    }

    suspend fun clearDownloadedCache() = withContext(Dispatchers.IO) {
        cancelDownload()
        novelDao.clearAllDownloadedBodies()
        novelDao.resetAllDownloadedCounts()
    }

    suspend fun exportBackupJson(): String = withContext(Dispatchers.IO) {
        val novels = novelDao.getAllNovelsOnce()
        val array = JSONArray()
        for (novel in novels) {
            val obj = JSONObject().apply {
                put("url", novel.url)
                put("siteType", novel.siteType)
                put("siteWorkId", novel.siteWorkId)
                put("title", novel.title)
                put("author", novel.author)
                put("status", novel.status)
                put("isFavorite", novel.isFavorite)
                put("lastReadEpisodeNumber", novel.lastReadEpisodeNumber)
            }
            array.put(obj)
        }
        JSONObject().apply {
            put("app", "ShioriBunko")
            put("version", 1)
            put("exportedAt", System.currentTimeMillis())
            put("novels", array)
        }.toString(2)
    }

    suspend fun importBackupJson(jsonText: String): BackupRestoreSummary = withContext(Dispatchers.IO) {
        val root = JSONObject(jsonText)
        val array = root.optJSONArray("novels") ?: JSONArray()
        var restored = 0
        var skipped = 0
        var failed = 0

        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val url = item.optString("url")
            if (url.isBlank()) continue
            val existing = findNovelByUrl(url)
            if (existing != null) {
                skipped++
                continue
            }
            try {
                val res = addOrRefreshNovelFromUrl(url)
                val statusStr = item.optString("status", ReadingStatus.UNREAD.id)
                val isFav = item.optBoolean("isFavorite", false)
                val lastEp = item.optInt("lastReadEpisodeNumber", 0)
                novelDao.setStatus(res.novelId, statusStr)
                novelDao.setFavorite(res.novelId, isFav)
                if (lastEp > 0) {
                    novelDao.markLastRead(res.novelId, lastEp, System.currentTimeMillis())
                }
                restored++
                delay(700L)
            } catch (_: Exception) {
                failed++
            }
        }
        BackupRestoreSummary(restored, skipped, failed)
    }

    private suspend fun fetchEpisodeContentBySite(
        siteType: SiteType,
        episodeUrl: String,
        referer: String
    ): ParsedEpisodeContent {
        return when (siteType) {
            SiteType.NAROU -> narouParser.fetchEpisodeContent(episodeUrl, referer)
            SiteType.HAMELN -> hamelnParser.fetchEpisodeContent(episodeUrl, referer)
            SiteType.KAKUYOMU -> kakuyomuParser.fetchEpisodeContent(episodeUrl, referer)
        }
    }

    private suspend fun refreshNovelCounts(novelId: Long) {
        val total = novelDao.countEpisodes(novelId)
        val readCount = novelDao.countReadEpisodes(novelId)
        val downloadedCount = novelDao.countDownloadedEpisodes(novelId)
        novelDao.updateNovelCounts(novelId, total, readCount, downloadedCount)
    }
}
