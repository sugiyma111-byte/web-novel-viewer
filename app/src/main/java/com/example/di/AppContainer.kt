package com.example.di

import android.content.Context
import com.example.data.ai.AiLlmClient
import com.example.data.ai.AiSettingsRepository
import com.example.data.ai.NarouOfficialApiClient
import com.example.data.ai.RecommendationRepository
import com.example.data.download.NovelDownloadScheduler
import com.example.data.download.WorkManagerNovelDownloadScheduler
import com.example.data.local.AppDatabase
import com.example.data.network.NovelHttpClient
import com.example.data.notification.UpdateCheckScheduler
import com.example.data.notification.UpdateNotificationHelper
import com.example.data.notification.UpdateNotificationSettings
import com.example.data.notification.UpdateNotificationSettingsRepository
import com.example.data.preferences.ReaderPreferencesRepository
import com.example.data.repository.NovelRepository
import com.example.data.repository.UpdatedNovelInfo

class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    private val database: AppDatabase by lazy { AppDatabase.getInstance(appContext) }
    private val httpClient: NovelHttpClient by lazy { NovelHttpClient() }
    private val aiLlmClient: AiLlmClient by lazy { AiLlmClient() }
    private val narouOfficialApiClient: NarouOfficialApiClient by lazy { NarouOfficialApiClient() }

    val downloadScheduler: NovelDownloadScheduler by lazy {
        WorkManagerNovelDownloadScheduler(appContext)
    }

    val novelRepository: NovelRepository by lazy {
        NovelRepository(database.novelDao(), httpClient, downloadScheduler)
    }

    val preferencesRepository: ReaderPreferencesRepository by lazy {
        ReaderPreferencesRepository(appContext)
    }

    val aiSettingsRepository: AiSettingsRepository by lazy {
        AiSettingsRepository(appContext)
    }

    val updateNotificationSettingsRepository: UpdateNotificationSettingsRepository by lazy {
        UpdateNotificationSettingsRepository(appContext)
    }

    val recommendationRepository: RecommendationRepository by lazy {
        RecommendationRepository(
            aiLlmClient = aiLlmClient,
            narouApiClient = narouOfficialApiClient,
            aiSettingsRepository = aiSettingsRepository
        )
    }

    fun syncUpdateCheckSchedule(settings: UpdateNotificationSettings) {
        UpdateCheckScheduler.syncSchedule(appContext, settings)
    }

    fun showUpdatesNotification(updatedNovels: List<UpdatedNovelInfo>): Boolean {
        return UpdateNotificationHelper.showUpdatesNotification(appContext, updatedNovels)
    }

    companion object {
        @Volatile
        private var instance: AppContainer? = null

        fun getInstance(context: Context): AppContainer {
            return instance ?: synchronized(this) {
                instance ?: AppContainer(context.applicationContext).also { instance = it }
            }
        }
    }
}
