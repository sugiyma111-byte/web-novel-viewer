package com.example.di

import android.content.Context
import com.example.data.local.AppDatabase
import com.example.data.network.NovelHttpClient
import com.example.data.preferences.ReaderPreferencesRepository
import com.example.data.repository.NovelRepository

class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    private val database: AppDatabase by lazy { AppDatabase.getInstance(appContext) }
    private val httpClient: NovelHttpClient by lazy { NovelHttpClient() }

    val novelRepository: NovelRepository by lazy {
        NovelRepository(database.novelDao(), httpClient)
    }

    val preferencesRepository: ReaderPreferencesRepository by lazy {
        ReaderPreferencesRepository(appContext)
    }
}
