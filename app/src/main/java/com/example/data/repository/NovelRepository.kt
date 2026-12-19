package com.example.data.repository

import com.example.data.download.NovelDownloadScheduler
import com.example.data.local.EpisodeEntity
import com.example.data.local.FolderEntity
import com.example.data.local.NovelDao
import com.example.data.local.NovelEntity
import com.example.data.model.ReadingStatus
import com.example.data.model.SiteType
import com.example.data.network.EpisodeUnavailableException
import com.example.data.network.HamelnParser
import com.example.data.network.KakuyomuParser
import com.example.data.network.NarouParser
import com.example.data.network.NovelHttpClient
import com.example.data.network.NovelHttpException
import com.example.data.network.NovelUrlParser
import com.example.data.network.ParsedEpisodeContent
import com.example.data.network.ParsedWorkToc
import com.example.data.notification.UpdateCheckTargetScope
import com.example.data.preferences.AppThemeMode
import com.example.data.preferences.ReaderFontStyle
import com.example.data.preferences.ReaderPreferences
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
import kotlin.random.Random

data class DownloadProgress(
    val novelId: Long,
    val novelTitle: String,
    val completedCount: Int,
    val totalTargetCount: Int,
    val currentEpisodeTitle: String = "",
    val skippedCount: Int = 0,
    val queuedNovelsCount: Int = 0,
    val errorMessage: String? = null
)

data class AddNovelResult(
    val novelId: Long,
    val title: String,
    val episodeCount: Int,
    val isNew: Boolean,
    val newEpisodesAdded: Int
)

data class UpdatedNovelInfo(
    val novelId: Long,
    val title: String,
    val newEpisodesAdded: Int,
    val totalEpisodes: Int
)

data class UpdateCheckSummary(
    val checkedCount: Int,
    val updatedNovelsCount: Int,
    val totalNewEpisodes: Int,
    val failedCount: Int,
    val updatedNovels: List<UpdatedNovelInfo> = emptyList()
)

data class BackupRestoreSummary(
    val restoredCount: Int,
    val updatedCount: Int = 0,
    val skippedExistingCount: Int = 0,
    val failedCount: Int = 0,
    val restoredPreferences: Boolean = false
)

class NovelRepository(
    private val novelDao: NovelDao,
    private val httpClient: NovelHttpClient,
    private val downloadScheduler: NovelDownloadScheduler? = null
) {
    private val narouParser = NarouParser(httpClient)
    private val hamelnParser = HamelnParser(httpClient)
    private val kakuyomuParser = KakuyomuParser(httpClient)

    private val downloadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queueLock = Any()
    private val downloadQueue = ArrayDeque<Long>()
    private var activeDownloadNovelId: Long? = null
    private var activeDownloadJob: Job? = null

    private val _downloadProgress = MutableStateFlow<DownloadProgress?>(null)
    val downloadProgress: StateFlow<DownloadProgress?> = _downloadProgress.asStateFlow()

    val allNovels: Flow<List<NovelEntity>> = novelDao.observeAllNovels()
    val allFolders: Flow<List<FolderEntity>> = novelDao.observeAllFolders()
    val totalDownloadedEpisodes: Flow<Int> = novelDao.observeTotalDownloadedEpisodes()

    fun observeNovel(novelId: Long): Flow<NovelEntity?> = novelDao.observeNovelById(novelId)

    fun observeEpisodes(novelId: Long): Flow<List<EpisodeEntity>> = novelDao.observeEpisodesForNovel(novelId)

    fun observeEpisode(novelId: Long, episodeNumber: Int): Flow<EpisodeEntity?> =
        novelDao.observeEpisode(novelId, episodeNumber)

    suspend fun getNovelOnce(novelId: Long): NovelEntity? =
        withContext(Dispatchers.IO) {
            novelDao.getNovelById(novelId)
        }

    suspend fun countMissingEpisodes(novelId: Long): Int =
        withContext(Dispatchers.IO) {
            novelDao.getEpisodesForNovelOnce(novelId).count { !it.isDownloaded }
        }

    suspend fun getEpisodeOnce(novelId: Long, episodeNumber: Int): EpisodeEntity? =
        withContext(Dispatchers.IO) {
            novelDao.getEpisode(novelId, episodeNumber)
        }

    suspend fun findNovelByUrl(rawUrl: String): NovelEntity? {
        val match = NovelUrlParser.parse(rawUrl) ?: return null
        return novelDao.getNovelBySiteAndWorkId(match.siteType.id, match.workId)
    }

    suspend fun addOrRefreshNovelFromUrl(
        rawInput: String,
        initialFolderId: Long? = null
    ): AddNovelResult = withContext(Dispatchers.IO) {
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
        val existingEpisodesByRemoteId: Map<String, EpisodeEntity>
        val newAdded: Int

        if (existing == null) {
            isNew = true
            existingEpisodesByRemoteId = emptyMap()
            newAdded = parsedToc.episodes.size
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
                    lastCheckedAt = now,
                    folderId = initialFolderId
                )
            )
        } else {
            isNew = false
            novelId = existing.id
            existingEpisodesByRemoteId = novelDao.getEpisodesForNovelOnce(novelId)
                .associateBy { it.remoteId }
            val genuinelyNewCount = parsedToc.episodes.count { it.remoteId !in existingEpisodesByRemoteId }
            newAdded = maxOf(genuinelyNewCount, (parsedToc.episodes.size - existing.totalEpisodes).coerceAtLeast(0))
            val hasNew = newAdded > 0
            val clampedLastRead = existing.lastReadEpisodeNumber.coerceAtMost(parsedToc.episodes.size)
            novelDao.updateNovel(
                existing.copy(
                    title = parsedToc.title,
                    author = parsedToc.author,
                    synopsis = parsedToc.synopsis.ifBlank { existing.synopsis },
                    totalEpisodes = parsedToc.episodes.size,
                    lastReadEpisodeNumber = clampedLastRead,
                    isShortStory = parsedToc.isShortStory,
                    hasNewUpdates = existing.hasNewUpdates || hasNew,
                    lastCheckedAt = now
                )
            )
        }

        val mergedEpisodes = parsedToc.episodes.map { parsedEp ->
            val old = existingEpisodesByRemoteId[parsedEp.remoteId]
            val inlineBody = if (parsedToc.isShortStory && parsedEp.episodeNumber == 1) {
                parsedToc.inlineShortStoryContent
            } else {
                null
            }
            EpisodeEntity(
                id = 0L,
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

        novelDao.replaceEpisodesForNovel(novelId, mergedEpisodes)
        refreshNovelCounts(novelId)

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
        val scheduler = downloadScheduler
        if (scheduler != null && scheduler.enqueueDownload(novelId)) {
            downloadScope.launch {
                val novel = novelDao.getNovelById(novelId) ?: return@launch
                val missingCount = novelDao.getEpisodesForNovelOnce(novelId).count { !it.isDownloaded }
                if (missingCount <= 0) return@launch
                val current = _downloadProgress.value
                if (current == null || current.errorMessage != null) {
                    _downloadProgress.value = DownloadProgress(
                        novelId = novelId,
                        novelTitle = novel.title,
                        completedCount = 0,
                        totalTargetCount = missingCount,
                        currentEpisodeTitle = "バックグラウンド保存を準備中…",
                        queuedNovelsCount = scheduler.getQueuedNovelsCount()
                    )
                } else if (current.novelId != novelId) {
                    _downloadProgress.value = current.copy(
                        queuedNovelsCount = scheduler.getQueuedNovelsCount().coerceAtLeast(1)
                    )
                }
            }
            return
        }

        // Fallback in-process sequential queue (used in unit tests without WorkManager)
        synchronized(queueLock) {
            if (activeDownloadJob?.isActive == true) {
                if (activeDownloadNovelId == novelId || downloadQueue.contains(novelId)) {
                    return
                }
                downloadQueue.addLast(novelId)
                _downloadProgress.value = _downloadProgress.value?.copy(
                    queuedNovelsCount = downloadQueue.size
                )
                return
            }
            downloadQueue.remove(novelId)
            downloadQueue.addLast(novelId)
            activeDownloadJob = downloadScope.launch {
                runDownloadQueueLoop()
            }
        }
    }

    private suspend fun runDownloadQueueLoop() {
        while (true) {
            val nextNovelId: Long
            val remainingQueueCount: Int
            synchronized(queueLock) {
                if (downloadQueue.isEmpty()) {
                    activeDownloadNovelId = null
                    return
                }
                nextNovelId = downloadQueue.removeFirst()
                activeDownloadNovelId = nextNovelId
                remainingQueueCount = downloadQueue.size
            }

            val shouldStopQueue = downloadMissingEpisodesForSingleNovel(
                novelId = nextNovelId,
                initialQueuedCount = remainingQueueCount
            )
            if (shouldStopQueue) {
                synchronized(queueLock) {
                    activeDownloadNovelId = null
                }
                return
            }
        }
    }

    /**
     * Downloads all missing episodes for a single novel.
     * Returns true if the error banner should remain visible (stopping auto-clear).
     */
    internal suspend fun downloadMissingEpisodesForSingleNovel(
        novelId: Long,
        initialQueuedCount: Int = 0,
        queuedCountProvider: () -> Int = { synchronized(queueLock) { downloadQueue.size } },
        delayProvider: suspend (Long) -> Unit = { delay(it) },
        onProgressUpdate: (suspend (DownloadProgress) -> Unit)? = null
    ): Boolean {
        val novel = novelDao.getNovelById(novelId) ?: return false
        val siteType = SiteType.fromId(novel.siteType)
        val missing = novelDao.getEpisodesForNovelOnce(novelId).filter { !it.isDownloaded }
        if (missing.isEmpty()) {
            _downloadProgress.value = null
            return false
        }

        val total = missing.size
        var completed = 0
        var skipped = 0
        var consecutiveNetworkErrors = 0
        var rateLimitHits = 0
        var lastSkipReason: String? = null

        suspend fun publishProgress(progress: DownloadProgress) {
            _downloadProgress.value = progress
            onProgressUpdate?.invoke(progress)
        }

        try {
            for ((index, episode) in missing.withIndex()) {
                val queuedNow = queuedCountProvider()
                publishProgress(
                    DownloadProgress(
                        novelId = novelId,
                        novelTitle = novel.title,
                        completedCount = completed,
                        totalTargetCount = total,
                        currentEpisodeTitle = episode.title,
                        skippedCount = skipped,
                        queuedNovelsCount = maxOf(queuedNow, initialQueuedCount.coerceAtMost(queuedNow))
                    )
                )

                var fetchedContent: ParsedEpisodeContent? = null
                var episodeError: Exception? = null

                // Up to 2 outer attempts per episode in case a site rate-limit cooldown recovers it
                for (outerAttempt in 0 until 2) {
                    try {
                        fetchedContent = fetchEpisodeContentBySite(
                            siteType = siteType,
                            episodeUrl = episode.url,
                            referer = novel.url
                        )
                        episodeError = null
                        break
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: EpisodeUnavailableException) {
                        episodeError = e
                        break
                    } catch (e: NovelHttpException) {
                        episodeError = e
                        if (e.statusCode == 429 && outerAttempt == 0) {
                            rateLimitHits++
                            val cooldownMs = (e.retryAfterMs ?: 12_000L).coerceIn(8_000L, 45_000L)
                            publishProgress(
                                DownloadProgress(
                                    novelId = novelId,
                                    novelTitle = novel.title,
                                    completedCount = completed,
                                    totalTargetCount = total,
                                    currentEpisodeTitle = "アクセス制限を回避するため待機中…（${episode.title}）",
                                    skippedCount = skipped,
                                    queuedNovelsCount = queuedCountProvider()
                                )
                            )
                            delayProvider(cooldownMs)
                            continue
                        }
                        break
                    } catch (e: Exception) {
                        episodeError = e
                        if (outerAttempt == 0) {
                            delayProvider(3_000L)
                            continue
                        }
                        break
                    }
                }

                when {
                    fetchedContent != null && fetchedContent.body.isNotBlank() -> {
                        novelDao.saveEpisodeContent(
                            novelId = novelId,
                            episodeNumber = episode.episodeNumber,
                            preface = fetchedContent.preface,
                            body = fetchedContent.body,
                            afterword = fetchedContent.afterword,
                            downloadedAt = System.currentTimeMillis()
                        )
                        completed++
                        consecutiveNetworkErrors = 0
                        refreshNovelCounts(novelId)
                        publishProgress(
                            DownloadProgress(
                                novelId = novelId,
                                novelTitle = novel.title,
                                completedCount = completed,
                                totalTargetCount = total,
                                currentEpisodeTitle = episode.title,
                                skippedCount = skipped,
                                queuedNovelsCount = queuedCountProvider()
                            )
                        )
                    }

                    episodeError is EpisodeUnavailableException -> {
                        skipped++
                        consecutiveNetworkErrors = 0
                        lastSkipReason = episodeError.message
                    }

                    episodeError is NovelHttpException && episodeError.statusCode == 404 -> {
                        skipped++
                        consecutiveNetworkErrors = 0
                        lastSkipReason = "ページが見つかりません（404）"
                    }

                    episodeError is NovelHttpException && episodeError.statusCode == 403 -> {
                        publishProgress(
                            DownloadProgress(
                                novelId = novelId,
                                novelTitle = novel.title,
                                completedCount = completed,
                                totalTargetCount = total,
                                skippedCount = skipped,
                                queuedNovelsCount = queuedCountProvider(),
                                errorMessage = episodeError.message
                            )
                        )
                        return true
                    }

                    episodeError != null -> {
                        consecutiveNetworkErrors++
                        skipped++
                        lastSkipReason = episodeError.message ?: "通信エラー"
                        if (consecutiveNetworkErrors >= 3) {
                            val progressNote = if (completed > 0) "${completed}話まで保存済み。" else ""
                            publishProgress(
                                DownloadProgress(
                                    novelId = novelId,
                                    novelTitle = novel.title,
                                    completedCount = completed,
                                    totalTargetCount = total,
                                    skippedCount = skipped,
                                    queuedNovelsCount = queuedCountProvider(),
                                    errorMessage = "${progressNote}${lastSkipReason}"
                                )
                            )
                            return true
                        }
                        delayProvider(4_000L)
                    }

                    else -> {
                        // Body was blank despite HTTP 200 and no explicit paywall marker
                        skipped++
                        lastSkipReason = "本文を抽出できなかった話があります"
                    }
                }

                // Polite per-site pacing with jitter (Kakuyomu uses stricter WAF rate limiting)
                if (index < missing.lastIndex) {
                    val paceDelayMs = computeEpisodePacingDelayMs(siteType, rateLimitHits)
                    delayProvider(paceDelayMs)
                }
            }

            if (skipped > 0) {
                val reasonSuffix = lastSkipReason?.let { "（$it）" }.orEmpty()
                val summaryMsg = if (completed > 0) {
                    "${completed}話を保存しましたが、${skipped}話は取得できませんでした$reasonSuffix"
                } else {
                    "${skipped}話の本文を取得できませんでした$reasonSuffix"
                }
                publishProgress(
                    DownloadProgress(
                        novelId = novelId,
                        novelTitle = novel.title,
                        completedCount = completed,
                        totalTargetCount = total,
                        skippedCount = skipped,
                        queuedNovelsCount = queuedCountProvider(),
                        errorMessage = summaryMsg
                    )
                )
                return true
            }

            _downloadProgress.value = null
            return false
        } catch (e: CancellationException) {
            _downloadProgress.value = null
            throw e
        } catch (e: Exception) {
            publishProgress(
                DownloadProgress(
                    novelId = novelId,
                    novelTitle = novel.title,
                    completedCount = completed,
                    totalTargetCount = total,
                    skippedCount = skipped,
                    queuedNovelsCount = queuedCountProvider(),
                    errorMessage = e.message ?: "ダウンロード中にエラーが発生しました。"
                )
            )
            return true
        }
    }

    private fun computeEpisodePacingDelayMs(siteType: SiteType, rateLimitHits: Int): Long {
        val (minMs, maxMs) = when (siteType) {
            SiteType.KAKUYOMU -> if (rateLimitHits > 0) 2_600L to 3_600L else 1_500L to 2_100L
            SiteType.NAROU -> 1_100L to 1_500L
            SiteType.HAMELN -> 1_200L to 1_650L
        }
        return Random.nextLong(minMs, maxMs)
    }

    fun cancelDownload() {
        downloadScheduler?.cancelAllDownloads()
        synchronized(queueLock) {
            downloadQueue.clear()
            activeDownloadNovelId = null
            activeDownloadJob?.cancel()
            activeDownloadJob = null
        }
        _downloadProgress.value = null
    }

    fun clearProgressIfActiveFor(novelId: Long) {
        val current = _downloadProgress.value
        if (current != null && current.novelId == novelId && current.errorMessage == null) {
            _downloadProgress.value = null
        }
    }

    fun clearDownloadError() {
        if (_downloadProgress.value?.errorMessage != null) {
            _downloadProgress.value = null
        }
    }

    suspend fun checkAllNovelsForUpdates(): UpdateCheckSummary =
        checkNovelsForUpdates(
            targetScope = UpdateCheckTargetScope.ALL,
            autoDownloadNewEpisodes = false
        )

    suspend fun checkNovelsForUpdates(
        targetScope: UpdateCheckTargetScope = UpdateCheckTargetScope.ALL,
        autoDownloadNewEpisodes: Boolean = false
    ): UpdateCheckSummary = withContext(Dispatchers.IO) {
        val allNovels = novelDao.getAllNovelsOnce()
        val novels = filterNovelsForUpdateCheck(allNovels, targetScope)
        var updatedCount = 0
        var totalNew = 0
        var failed = 0
        val updatedList = mutableListOf<UpdatedNovelInfo>()

        for ((index, novel) in novels.withIndex()) {
            try {
                val res = addOrRefreshNovelFromUrl(novel.url)
                if (res.newEpisodesAdded > 0) {
                    updatedCount++
                    totalNew += res.newEpisodesAdded
                    updatedList.add(
                        UpdatedNovelInfo(
                            novelId = res.novelId,
                            title = res.title,
                            newEpisodesAdded = res.newEpisodesAdded,
                            totalEpisodes = res.episodeCount
                        )
                    )
                    if (autoDownloadNewEpisodes) {
                        downloadLatestMissingEpisodesSilently(
                            novelId = res.novelId,
                            maxEpisodes = res.newEpisodesAdded.coerceAtMost(10)
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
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
            failedCount = failed,
            updatedNovels = updatedList
        )
    }

    private suspend fun downloadLatestMissingEpisodesSilently(
        novelId: Long,
        maxEpisodes: Int
    ) {
        if (maxEpisodes <= 0) return
        val novel = novelDao.getNovelById(novelId) ?: return
        val siteType = SiteType.fromId(novel.siteType)
        val targets = novelDao.getEpisodesForNovelOnce(novelId)
            .filter { !it.isDownloaded }
            .takeLast(maxEpisodes)

        for ((idx, episode) in targets.withIndex()) {
            try {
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
                    refreshNovelCounts(novelId)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Best-effort background prefetch; keep notification delivery intact
            }
            if (idx < targets.lastIndex) {
                delay(1100L)
            }
        }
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
        downloadScheduler?.cancelDownloadForNovel(novelId)
        synchronized(queueLock) {
            downloadQueue.remove(novelId)
        }
        if (activeDownloadNovelId == novelId) {
            cancelDownload()
        } else if (_downloadProgress.value?.novelId == novelId) {
            _downloadProgress.value = null
        }
        novelDao.deleteNovelById(novelId)
    }

    suspend fun createFolder(rawName: String): Long = withContext(Dispatchers.IO) {
        val name = rawName.trim()
        if (name.isEmpty()) {
            throw IllegalArgumentException("フォルダ名を入力してください。")
        }
        if (name.length > 30) {
            throw IllegalArgumentException("フォルダ名は30文字以内で入力してください。")
        }
        val existing = novelDao.getFolderByName(name)
        if (existing != null) {
            throw IllegalArgumentException("同じ名前のフォルダがすでに存在します。")
        }
        val nextOrder = novelDao.getNextFolderSortOrder()
        novelDao.insertFolder(
            FolderEntity(
                name = name,
                sortOrder = nextOrder,
                createdAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun renameFolder(folderId: Long, rawName: String) = withContext(Dispatchers.IO) {
        val name = rawName.trim()
        if (name.isEmpty()) {
            throw IllegalArgumentException("フォルダ名を入力してください。")
        }
        if (name.length > 30) {
            throw IllegalArgumentException("フォルダ名は30文字以内で入力してください。")
        }
        val existing = novelDao.getFolderByName(name)
        if (existing != null && existing.id != folderId) {
            throw IllegalArgumentException("同じ名前のフォルダがすでに存在します。")
        }
        novelDao.renameFolder(folderId, name)
    }

    suspend fun deleteFolder(folderId: Long) = withContext(Dispatchers.IO) {
        novelDao.clearFolderFromNovels(folderId)
        novelDao.deleteFolderById(folderId)
    }

    suspend fun moveNovelToFolder(novelId: Long, folderId: Long?) = withContext(Dispatchers.IO) {
        novelDao.setNovelFolder(novelId, folderId)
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

    suspend fun exportBackupJson(
        preferences: ReaderPreferences? = null,
        includeDownloadedBodies: Boolean = true
    ): String = withContext(Dispatchers.IO) {
        val folders = novelDao.getAllFoldersOnce()
        val folderNameById = folders.associate { it.id to it.name }
        val foldersArray = JSONArray()
        for (folder in folders) {
            foldersArray.put(
                JSONObject().apply {
                    put("name", folder.name)
                    put("sortOrder", folder.sortOrder)
                    put("createdAt", folder.createdAt)
                }
            )
        }

        val novels = novelDao.getAllNovelsOnce()
        val novelsArray = JSONArray()
        for (novel in novels) {
            val episodes = novelDao.getEpisodesForNovelOnce(novel.id)
            val episodesArray = JSONArray()
            for (ep in episodes) {
                val epObj = JSONObject().apply {
                    put("episodeNumber", ep.episodeNumber)
                    put("remoteId", ep.remoteId)
                    put("chapterTitle", ep.chapterTitle)
                    put("title", ep.title)
                    put("url", ep.url)
                    put("publishedAt", ep.publishedAt)
                    put("isRead", ep.isRead)
                    put("scrollItemIndex", ep.scrollItemIndex)
                    put("scrollItemOffset", ep.scrollItemOffset)
                    if (includeDownloadedBodies && ep.isDownloaded) {
                        put("isDownloaded", true)
                        put("downloadedAt", ep.downloadedAt)
                        put("preface", ep.preface)
                        put("body", ep.body)
                        put("afterword", ep.afterword)
                    } else {
                        put("isDownloaded", false)
                    }
                }
                episodesArray.put(epObj)
            }

            val obj = JSONObject().apply {
                put("url", novel.url)
                put("siteType", novel.siteType)
                put("siteWorkId", novel.siteWorkId)
                put("title", novel.title)
                put("author", novel.author)
                put("synopsis", novel.synopsis)
                put("status", novel.status)
                put("isFavorite", novel.isFavorite)
                put("lastReadEpisodeNumber", novel.lastReadEpisodeNumber)
                put("hasNewUpdates", novel.hasNewUpdates)
                put("isShortStory", novel.isShortStory)
                put("addedAt", novel.addedAt)
                put("lastReadAt", novel.lastReadAt)
                put("lastCheckedAt", novel.lastCheckedAt)
                val folderName = novel.folderId?.let { folderNameById[it] }
                if (!folderName.isNullOrBlank()) {
                    put("folderName", folderName)
                }
                put("episodes", episodesArray)
            }
            novelsArray.put(obj)
        }

        val root = JSONObject().apply {
            put("app", "ShioriBunko")
            put("version", 2)
            put("exportedAt", System.currentTimeMillis())
            put("includesBodies", includeDownloadedBodies)
            if (preferences != null) {
                put(
                    "preferences",
                    JSONObject().apply {
                        put("themeMode", preferences.themeMode.id)
                        put("fontStyle", preferences.fontStyle.id)
                        put("fontSizeSp", preferences.fontSizeSp.toDouble())
                        put("lineHeightMultiplier", preferences.lineHeightMultiplier.toDouble())
                        put("horizontalPaddingDp", preferences.horizontalPaddingDp)
                        put("showRuby", preferences.showRuby)
                        put("showPrefaceAfterword", preferences.showPrefaceAfterword)
                        put("keepScreenOn", preferences.keepScreenOn)
                    }
                )
            }
            put("folders", foldersArray)
            put("novels", novelsArray)
        }
        if (includeDownloadedBodies) root.toString() else root.toString(2)
    }

    suspend fun importBackupJson(
        jsonText: String,
        onRestorePreferences: (suspend (ReaderPreferences) -> Unit)? = null
    ): BackupRestoreSummary = withContext(Dispatchers.IO) {
        val root = JSONObject(jsonText)
        val appName = root.optString("app", "")
        if (appName.isNotEmpty() && appName != "ShioriBunko" && appName != "WebNovelViewer") {
            throw IllegalArgumentException("このアプリのバックアップファイルではありません。")
        }
        if (!root.has("novels") && !root.has("preferences")) {
            throw IllegalArgumentException("復元可能なデータが見つかりませんでした。")
        }

        var restoredPreferences = false
        val prefsObj = root.optJSONObject("preferences")
        if (prefsObj != null && onRestorePreferences != null) {
            val defaults = ReaderPreferences()
            val restoredPrefs = ReaderPreferences(
                themeMode = AppThemeMode.fromId(prefsObj.optString("themeMode", defaults.themeMode.id)),
                fontStyle = ReaderFontStyle.fromId(prefsObj.optString("fontStyle", defaults.fontStyle.id)),
                fontSizeSp = prefsObj.optDouble("fontSizeSp", defaults.fontSizeSp.toDouble()).toFloat(),
                lineHeightMultiplier = prefsObj.optDouble("lineHeightMultiplier", defaults.lineHeightMultiplier.toDouble()).toFloat(),
                horizontalPaddingDp = prefsObj.optInt("horizontalPaddingDp", defaults.horizontalPaddingDp),
                showRuby = prefsObj.optBoolean("showRuby", defaults.showRuby),
                showPrefaceAfterword = prefsObj.optBoolean("showPrefaceAfterword", defaults.showPrefaceAfterword),
                keepScreenOn = prefsObj.optBoolean("keepScreenOn", defaults.keepScreenOn)
            )
            onRestorePreferences(restoredPrefs)
            restoredPreferences = true
        }

        val folderIdByName = mutableMapOf<String, Long>()
        novelDao.getAllFoldersOnce().forEach { folderIdByName[it.name] = it.id }

        val foldersArray = root.optJSONArray("folders")
        if (foldersArray != null) {
            for (i in 0 until foldersArray.length()) {
                val fObj = foldersArray.optJSONObject(i) ?: continue
                val fName = fObj.optString("name", "").trim()
                if (fName.isEmpty() || folderIdByName.containsKey(fName)) continue
                val nextOrder = novelDao.getNextFolderSortOrder()
                val newId = novelDao.insertFolder(
                    FolderEntity(
                        name = fName,
                        sortOrder = fObj.optInt("sortOrder", nextOrder),
                        createdAt = fObj.optLong("createdAt", System.currentTimeMillis())
                    )
                )
                folderIdByName[fName] = newId
            }
        }

        val array = root.optJSONArray("novels") ?: JSONArray()
        var restored = 0
        var updated = 0
        var skipped = 0
        var failed = 0

        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val folderName = item.optString("folderName", "").trim()
            val resolvedFolderId = if (folderName.isNotEmpty()) {
                folderIdByName[folderName] ?: run {
                    val nextOrder = novelDao.getNextFolderSortOrder()
                    val createdId = novelDao.insertFolder(
                        FolderEntity(
                            name = folderName,
                            sortOrder = nextOrder,
                            createdAt = System.currentTimeMillis()
                        )
                    )
                    folderIdByName[folderName] = createdId
                    createdId
                }
            } else {
                null
            }

            val episodesArray = item.optJSONArray("episodes")
            if (episodesArray != null) {
                try {
                    val wasUpdated = restoreFullNovelItem(item, episodesArray, resolvedFolderId)
                    if (wasUpdated) updated++ else restored++
                } catch (_: Exception) {
                    failed++
                }
            } else {
                // Backward-compatible v1 restore (fetches TOC from network)
                val url = item.optString("url")
                if (url.isBlank()) continue
                val existing = findNovelByUrl(url)
                if (existing != null) {
                    skipped++
                    continue
                }
                try {
                    val res = addOrRefreshNovelFromUrl(url, initialFolderId = resolvedFolderId)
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
        }
        BackupRestoreSummary(
            restoredCount = restored,
            updatedCount = updated,
            skippedExistingCount = skipped,
            failedCount = failed,
            restoredPreferences = restoredPreferences
        )
    }

    private suspend fun restoreFullNovelItem(
        item: JSONObject,
        episodesArray: JSONArray,
        resolvedFolderId: Long?
    ): Boolean {
        val url = item.optString("url", "")
        val parsedMatch = if (url.isNotBlank()) NovelUrlParser.parse(url) else null
        val siteType = item.optString("siteType", "").ifBlank { parsedMatch?.siteType?.id ?: SiteType.NAROU.id }
        val siteWorkId = item.optString("siteWorkId", "").ifBlank { parsedMatch?.workId ?: "" }
        if (siteWorkId.isBlank()) {
            throw IllegalArgumentException("作品IDが不足しています。")
        }

        val now = System.currentTimeMillis()
        val existing = novelDao.getNovelBySiteAndWorkId(siteType, siteWorkId)
        val statusStr = item.optString("status", ReadingStatus.UNREAD.id)
        val isFav = item.optBoolean("isFavorite", false)
        val lastReadEp = item.optInt("lastReadEpisodeNumber", 0)
        val backupLastReadAt = item.optLong("lastReadAt", 0L)
        val backupAddedAt = item.optLong("addedAt", now).takeIf { it > 0L } ?: now
        val backupCheckedAt = item.optLong("lastCheckedAt", now).takeIf { it > 0L } ?: now

        val novelId: Long
        val existingEpisodesByNum: Map<Int, EpisodeEntity>
        val isUpdate: Boolean

        if (existing == null) {
            isUpdate = false
            existingEpisodesByNum = emptyMap()
            novelId = novelDao.insertNovel(
                NovelEntity(
                    siteType = siteType,
                    siteWorkId = siteWorkId,
                    url = url.ifBlank { parsedMatch?.canonicalWorkUrl ?: "" },
                    title = item.optString("title", "無題"),
                    author = item.optString("author", ""),
                    synopsis = item.optString("synopsis", ""),
                    status = statusStr,
                    isFavorite = isFav,
                    lastReadEpisodeNumber = lastReadEp,
                    hasNewUpdates = item.optBoolean("hasNewUpdates", false),
                    isShortStory = item.optBoolean("isShortStory", false),
                    addedAt = backupAddedAt,
                    lastReadAt = backupLastReadAt,
                    lastCheckedAt = backupCheckedAt,
                    folderId = resolvedFolderId
                )
            )
        } else {
            isUpdate = true
            novelId = existing.id
            existingEpisodesByNum = novelDao.getEpisodesForNovelOnce(existing.id)
                .associateBy { it.episodeNumber }
            val useBackupProgress = backupLastReadAt >= existing.lastReadAt && lastReadEp > 0
            novelDao.updateNovel(
                existing.copy(
                    title = item.optString("title", existing.title).ifBlank { existing.title },
                    author = item.optString("author", existing.author).ifBlank { existing.author },
                    synopsis = item.optString("synopsis", existing.synopsis).ifBlank { existing.synopsis },
                    status = if (useBackupProgress || existing.status == ReadingStatus.UNREAD.id) statusStr else existing.status,
                    isFavorite = existing.isFavorite || isFav,
                    lastReadEpisodeNumber = if (useBackupProgress) lastReadEp else existing.lastReadEpisodeNumber.takeIf { it > 0 } ?: lastReadEp,
                    lastReadAt = maxOf(existing.lastReadAt, backupLastReadAt),
                    lastCheckedAt = maxOf(existing.lastCheckedAt, backupCheckedAt),
                    folderId = existing.folderId ?: resolvedFolderId
                )
            )
        }

        val episodesToInsert = ArrayList<EpisodeEntity>(episodesArray.length())
        for (j in 0 until episodesArray.length()) {
            val epObj = episodesArray.optJSONObject(j) ?: continue
            val epNum = epObj.optInt("episodeNumber", j + 1)
            val prev = existingEpisodesByNum[epNum]
            val backupDownloaded = epObj.optBoolean("isDownloaded", false)
            val backupBody = epObj.optString("body", "")
            val hasBackupBody = backupDownloaded && backupBody.isNotEmpty()
            val keepExistingBody = prev != null && prev.isDownloaded && !hasBackupBody

            episodesToInsert += EpisodeEntity(
                id = prev?.id ?: 0L,
                novelId = novelId,
                episodeNumber = epNum,
                remoteId = epObj.optString("remoteId", prev?.remoteId ?: epNum.toString()),
                chapterTitle = epObj.optString("chapterTitle", prev?.chapterTitle ?: ""),
                title = epObj.optString("title", prev?.title ?: "第${epNum}話"),
                url = epObj.optString("url", prev?.url ?: ""),
                publishedAt = epObj.optString("publishedAt", prev?.publishedAt ?: ""),
                preface = when {
                    hasBackupBody -> epObj.optString("preface", "")
                    keepExistingBody -> prev.preface
                    else -> ""
                },
                body = when {
                    hasBackupBody -> backupBody
                    keepExistingBody -> prev.body
                    else -> ""
                },
                afterword = when {
                    hasBackupBody -> epObj.optString("afterword", "")
                    keepExistingBody -> prev.afterword
                    else -> ""
                },
                isDownloaded = hasBackupBody || keepExistingBody,
                isRead = (prev?.isRead == true) || epObj.optBoolean("isRead", false),
                scrollItemIndex = epObj.optInt("scrollItemIndex", 0).takeIf { it > 0 } ?: (prev?.scrollItemIndex ?: 0),
                scrollItemOffset = epObj.optInt("scrollItemOffset", 0).takeIf { it > 0 } ?: (prev?.scrollItemOffset ?: 0),
                downloadedAt = when {
                    hasBackupBody -> epObj.optLong("downloadedAt", now)
                    keepExistingBody -> prev.downloadedAt
                    else -> 0L
                }
            )
        }

        if (episodesToInsert.isNotEmpty()) {
            novelDao.insertEpisodes(episodesToInsert)
        }
        refreshNovelCounts(novelId)
        return isUpdate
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

    companion object {
        fun filterNovelsForUpdateCheck(
            novels: List<NovelEntity>,
            targetScope: UpdateCheckTargetScope
        ): List<NovelEntity> = when (targetScope) {
            UpdateCheckTargetScope.ALL -> novels
            UpdateCheckTargetScope.ACTIVE_ONLY -> novels.filter { it.status != ReadingStatus.COMPLETED.id }
            UpdateCheckTargetScope.FAVORITES_ONLY -> novels.filter { it.isFavorite }
        }
    }
}
