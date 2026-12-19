package com.example.data.notification

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.data.repository.UpdateCheckSummary
import com.example.di.AppContainer

class NovelUpdateWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val container = AppContainer.getInstance(applicationContext)
        val settingsRepo = container.updateNotificationSettingsRepository
        val settings = settingsRepo.getCurrentSettings()
        if (!settings.isEnabled) {
            return Result.success()
        }

        return try {
            val summary = container.novelRepository.checkNovelsForUpdates(
                targetScope = settings.targetScope,
                autoDownloadNewEpisodes = settings.autoDownloadNewEpisodes
            )

            val summaryText = formatCheckSummary(summary)
            settingsRepo.recordCheckResult(
                timestampMs = System.currentTimeMillis(),
                summaryText = summaryText
            )

            if (summary.updatedNovels.isNotEmpty()) {
                UpdateNotificationHelper.showUpdatesNotification(
                    context = applicationContext,
                    updatedNovels = summary.updatedNovels
                )
            }
            Result.success()
        } catch (e: Exception) {
            Log.e(TAG, "Background novel update check failed", e)
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }

    companion object {
        private const val TAG = "NovelUpdateWorker"

        fun formatCheckSummary(summary: UpdateCheckSummary): String = when {
            summary.checkedCount == 0 -> "対象作品なし"
            summary.updatedNovelsCount > 0 ->
                "${summary.updatedNovelsCount}作品で計${summary.totalNewEpisodes}話の新着を検知"
            summary.failedCount == summary.checkedCount ->
                "通信エラーにより確認できませんでした"
            summary.failedCount > 0 ->
                "新着なし（${summary.checkedCount - summary.failedCount}件確認・${summary.failedCount}件失敗）"
            else ->
                "${summary.checkedCount}作品を確認・新着なし"
        }
    }
}
