package com.example.data.download

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit

interface NovelDownloadScheduler {
    fun enqueueDownload(novelId: Long): Boolean
    fun cancelAllDownloads()
    fun cancelDownloadForNovel(novelId: Long)
    fun getQueuedNovelsCount(): Int
}

class WorkManagerNovelDownloadScheduler(
    context: Context
) : NovelDownloadScheduler {

    private val appContext = context.applicationContext

    override fun enqueueDownload(novelId: Long): Boolean {
        return runCatching {
            val workManager = WorkManager.getInstance(appContext)
            val novelTag = novelTag(novelId)

            // Skip enqueueing a duplicate job if this novel is already queued or running
            val existingForNovel = runCatching {
                workManager.getWorkInfosByTag(novelTag).get()
            }.getOrDefault(emptyList())
            if (existingForNovel.any { !it.state.isFinished }) {
                return@runCatching true
            }

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = OneTimeWorkRequestBuilder<NovelDownloadWorker>()
                .setInputData(workDataOf(NovelDownloadWorker.KEY_NOVEL_ID to novelId))
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
                .addTag(TAG_ALL_DOWNLOADS)
                .addTag(novelTag)
                .build()

            // Chain sequentially so adding multiple works downloads them one by one
            // without hitting novel sites concurrently or cancelling the active download.
            workManager.enqueueUniqueWork(
                UNIQUE_DOWNLOAD_QUEUE_NAME,
                ExistingWorkPolicy.APPEND_OR_REPLACE,
                request
            )
            true
        }.getOrDefault(false)
    }

    override fun cancelAllDownloads() {
        runCatching {
            val workManager = WorkManager.getInstance(appContext)
            workManager.cancelUniqueWork(UNIQUE_DOWNLOAD_QUEUE_NAME)
            workManager.cancelAllWorkByTag(TAG_ALL_DOWNLOADS)
        }
    }

    override fun cancelDownloadForNovel(novelId: Long) {
        runCatching {
            WorkManager.getInstance(appContext).cancelAllWorkByTag(novelTag(novelId))
        }
    }

    override fun getQueuedNovelsCount(): Int {
        return runCatching {
            val infos = WorkManager.getInstance(appContext)
                .getWorkInfosForUniqueWork(UNIQUE_DOWNLOAD_QUEUE_NAME)
                .get()
            infos.count { it.state == WorkInfo.State.ENQUEUED }
        }.getOrDefault(0)
    }

    companion object {
        const val UNIQUE_DOWNLOAD_QUEUE_NAME = "web_novel_background_download_queue"
        const val TAG_ALL_DOWNLOADS = "novel_download_all"

        fun novelTag(novelId: Long): String = "novel_download_$novelId"
    }
}
