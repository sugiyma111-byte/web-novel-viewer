package com.example

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.example.data.notification.DownloadNotificationHelper
import com.example.data.notification.UpdateNotificationHelper
import com.example.data.notification.UpdateNotificationSettings
import com.example.data.preferences.ReaderPreferences
import com.example.di.AppContainer
import com.example.ui.navigation.ShioriBunkoApp
import com.example.ui.theme.ShioriBunkoTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var appContainer: AppContainer
    private val sharedTextState = mutableStateOf<String?>(null)
    private val notificationTargetNovelIdState = mutableStateOf<Long?>(null)
    private val openLibraryFromNotificationState = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        appContainer = AppContainer.getInstance(applicationContext)
        UpdateNotificationHelper.ensureChannel(applicationContext)
        DownloadNotificationHelper.ensureChannel(applicationContext)

        lifecycleScope.launch {
            val notifySettings = appContainer.updateNotificationSettingsRepository.getCurrentSettings()
            appContainer.syncUpdateCheckSchedule(notifySettings)
        }

        handleIncomingIntent(intent)

        setContent {
            val preferences by appContainer.preferencesRepository.preferencesFlow
                .collectAsStateWithLifecycle(initialValue = ReaderPreferences())
            val notificationSettings by appContainer.updateNotificationSettingsRepository.settingsFlow
                .collectAsStateWithLifecycle(initialValue = UpdateNotificationSettings())

            val notificationPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission()
            ) { _ ->
                // Settings screen dynamically checks actual system permission state
            }

            // Politely ask for notification permission once on Android 13+ while notifications default to ON
            LaunchedEffect(notificationSettings.isEnabled, notificationSettings.hasPromptedPermission) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    notificationSettings.isEnabled &&
                    !notificationSettings.hasPromptedPermission &&
                    !UpdateNotificationHelper.hasNotificationPermission(applicationContext)
                ) {
                    appContainer.updateNotificationSettingsRepository.markPermissionPrompted()
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }

            ShioriBunkoTheme(themeMode = preferences.themeMode) {
                ShioriBunkoApp(
                    container = appContainer,
                    sharedText = sharedTextState.value,
                    onSharedTextConsumed = { sharedTextState.value = null },
                    notificationTargetNovelId = notificationTargetNovelIdState.value,
                    openLibraryFromNotification = openLibraryFromNotificationState.value,
                    onNotificationTargetConsumed = {
                        notificationTargetNovelIdState.value = null
                        openLibraryFromNotificationState.value = false
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!text.isNullOrBlank()) {
                sharedTextState.value = text
            }
        }
        val novelId = intent.getLongExtra(UpdateNotificationHelper.EXTRA_NOTIFICATION_NOVEL_ID, -1L)
        if (novelId > 0L) {
            notificationTargetNovelIdState.value = novelId
            openLibraryFromNotificationState.value = false
        } else if (intent.getBooleanExtra(UpdateNotificationHelper.EXTRA_OPEN_LIBRARY_FROM_NOTIFICATION, false)) {
            openLibraryFromNotificationState.value = true
            notificationTargetNovelIdState.value = null
        }
    }
}
