package com.example.data.download

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.example.data.notification.DownloadNotificationHelper
import com.example.di.AppContainer
import kotlinx.coroutines.CancellationException

class NovelDownloadWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val novelId = inputData.getLong(KEY_NOVEL_ID, -1L)
        return DownloadNotificationHelper.createForegroundInfo(
            context = applicationContext,
            workId = id,
            novelId = novelId,
            novelTitle = "作品を準備中",
            completedCount = 0,
            totalTargetCount = 0
        )
    }

    override suspend fun doWork(): Result {
        val novelId = inputData.getLong(KEY_NOVEL_ID, -1L)
        if (novelId <= 0L) return Result.failure()

        val container = AppContainer.getInstance(applicationContext)
        val repository = container.novelRepository
        val novel = repository.getNovelOnce(novelId) ?: return Result.success()
        val missingCount = repository.countMissingEpisodes(novelId)
        if (missingCount <= 0) {
            return Result.success()
        }

        val initialQueued = container.downloadScheduler.getQueuedNovelsCount()
        promoteToForegroundSafely(
            novelId = novelId,
            novelTitle = novel.title,
            completedCount = 0,
            totalTargetCount = missingCount,
            currentEpisodeTitle = "",
            queuedNovelsCount = initialQueued
        )

        var lastNotifiedCompleted = -1
        var lastNotificationMs = 0L

        return try {
            val keptErrorBanner = repository.downloadMissingEpisodesForSingleNovel(
                novelId = novelId,
                initialQueuedCount = initialQueued,
                queuedCountProvider = { container.downloadScheduler.getQueuedNovelsCount() },
                onProgressUpdate = { progress ->
                    val now = System.currentTimeMillis()
                    val shouldUpdateNotification =
                        progress.completedCount != lastNotifiedCompleted ||
                            (now - lastNotificationMs) >= 1500L
                    if (shouldUpdateNotification && progress.errorMessage == null) {
                        lastNotifiedCompleted = progress.completedCount
                        lastNotificationMs = now
                        promoteToForegroundSafely(
                            novelId = progress.novelId,
                            novelTitle = progress.novelTitle,
                            completedCount = progress.completedCount,
                            totalTargetCount = progress.totalTargetCount,
                            currentEpisodeTitle = progress.currentEpisodeTitle,
                            queuedNovelsCount = progress.queuedNovelsCount
                        )
                    }
                }
            )

            val finalProgress = repository.downloadProgress.value
            if (keptErrorBanner && finalProgress != null && finalProgress.novelId == novelId) {
                val title = if (finalProgress.completedCount > 0 && finalProgress.skippedCount > 0) {
                    "一部のエピソードを保存しました"
                } else {
                    "オフライン保存が中断されました"
                }
                DownloadNotificationHelper.showResultNotification(
                    context = applicationContext,
                    novelId = novelId,
                    novelTitle = novel.title,
                    title = title,
                    message = finalProgress.errorMessage ?: "一部の話を取得できませんでした。"
                )
            } else {
                val refreshed = repository.getNovelOnce(novelId)
                val totalCount = refreshed?.totalEpisodes ?: novel.totalEpisodes
                DownloadNotificationHelper.showResultNotification(
                    context = applicationContext,
                    novelId = novelId,
                    novelTitle = novel.title,
                    title = "オフライン保存が完了しました",
                    message = "全${totalCount}話の保存が完了しました。"
                )
            }

            Result.success()
        } catch (e: CancellationException) {
            repository.clearProgressIfActiveFor(novelId)
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Background novel download failed unexpectedly for novelId=$novelId", e)
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }

    private suspend fun promoteToForegroundSafely(
        novelId: Long,
        novelTitle: String,
        completedCount: Int,
        totalTargetCount: Int,
        currentEpisodeTitle: String,
        queuedNovelsCount: Int
    ) {
        val foregroundInfo = DownloadNotificationHelper.createForegroundInfo(
            context = applicationContext,
            workId = id,
            novelId = novelId,
            novelTitle = novelTitle,
            completedCount = completedCount,
            totalTargetCount = totalTargetCount,
            currentEpisodeTitle = currentEpisodeTitle,
            queuedNovelsCount = queuedNovelsCount
        )
        runCatching {
            setForeground(foregroundInfo)
        }.onFailure { err ->
            // On Android 12+/15+, promoting to FGS from a strictly backgrounded state may be restricted;
            // keep running as a standard WorkManager worker instead of crashing.
            Log.w(TAG, "Unable to promote download worker to foreground: ${err.message}")
        }
    }

    companion object {
        private const val TAG = "NovelDownloadWorker"
        const val KEY_NOVEL_ID = "novel_id"
    }
}
