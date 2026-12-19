package com.example.data.notification

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

enum class UpdateCheckTargetScope(val id: String, val label: String) {
    ALL("all", "すべての作品"),
    ACTIVE_ONLY("active", "読了以外"),
    FAVORITES_ONLY("favorites", "お気に入りのみ");

    companion object {
        fun fromId(id: String?): UpdateCheckTargetScope =
            entries.firstOrNull { it.id == id } ?: ALL
    }
}

data class UpdateNotificationSettings(
    val isEnabled: Boolean = true,
    val intervalHours: Int = DEFAULT_INTERVAL_HOURS,
    val targetScope: UpdateCheckTargetScope = UpdateCheckTargetScope.ALL,
    val wifiOnly: Boolean = false,
    val autoDownloadNewEpisodes: Boolean = false,
    val hasPromptedPermission: Boolean = false,
    val lastCheckedAt: Long = 0L,
    val lastCheckSummary: String = ""
) {
    companion object {
        const val DEFAULT_INTERVAL_HOURS = 6
        val SUPPORTED_INTERVAL_HOURS = listOf(1, 3, 6, 12, 24)
    }
}

private val Context.updateNotificationDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "web_novel_viewer_update_notifications"
)

class UpdateNotificationSettingsRepository(private val context: Context) {

    private object Keys {
        val IS_ENABLED = booleanPreferencesKey("notify_enabled")
        val INTERVAL_HOURS = intPreferencesKey("notify_interval_hours")
        val TARGET_SCOPE = stringPreferencesKey("notify_target_scope")
        val WIFI_ONLY = booleanPreferencesKey("notify_wifi_only")
        val AUTO_DOWNLOAD = booleanPreferencesKey("notify_auto_download")
        val HAS_PROMPTED_PERMISSION = booleanPreferencesKey("notify_prompted_permission")
        val LAST_CHECKED_AT = longPreferencesKey("notify_last_checked_at")
        val LAST_CHECK_SUMMARY = stringPreferencesKey("notify_last_check_summary")
    }

    val settingsFlow: Flow<UpdateNotificationSettings> =
        context.updateNotificationDataStore.data.map { prefs ->
            val rawInterval = prefs[Keys.INTERVAL_HOURS] ?: UpdateNotificationSettings.DEFAULT_INTERVAL_HOURS
            val validInterval = if (rawInterval in UpdateNotificationSettings.SUPPORTED_INTERVAL_HOURS) {
                rawInterval
            } else {
                UpdateNotificationSettings.DEFAULT_INTERVAL_HOURS
            }
            UpdateNotificationSettings(
                isEnabled = prefs[Keys.IS_ENABLED] ?: true,
                intervalHours = validInterval,
                targetScope = UpdateCheckTargetScope.fromId(prefs[Keys.TARGET_SCOPE]),
                wifiOnly = prefs[Keys.WIFI_ONLY] ?: false,
                autoDownloadNewEpisodes = prefs[Keys.AUTO_DOWNLOAD] ?: false,
                hasPromptedPermission = prefs[Keys.HAS_PROMPTED_PERMISSION] ?: false,
                lastCheckedAt = prefs[Keys.LAST_CHECKED_AT] ?: 0L,
                lastCheckSummary = prefs[Keys.LAST_CHECK_SUMMARY].orEmpty()
            )
        }

    suspend fun getCurrentSettings(): UpdateNotificationSettings = settingsFlow.first()

    suspend fun setEnabled(enabled: Boolean): UpdateNotificationSettings {
        context.updateNotificationDataStore.edit { it[Keys.IS_ENABLED] = enabled }
        return getCurrentSettings()
    }

    suspend fun setIntervalHours(hours: Int): UpdateNotificationSettings {
        val safeHours = if (hours in UpdateNotificationSettings.SUPPORTED_INTERVAL_HOURS) {
            hours
        } else {
            UpdateNotificationSettings.DEFAULT_INTERVAL_HOURS
        }
        context.updateNotificationDataStore.edit { it[Keys.INTERVAL_HOURS] = safeHours }
        return getCurrentSettings()
    }

    suspend fun setTargetScope(scope: UpdateCheckTargetScope): UpdateNotificationSettings {
        context.updateNotificationDataStore.edit { it[Keys.TARGET_SCOPE] = scope.id }
        return getCurrentSettings()
    }

    suspend fun setWifiOnly(wifiOnly: Boolean): UpdateNotificationSettings {
        context.updateNotificationDataStore.edit { it[Keys.WIFI_ONLY] = wifiOnly }
        return getCurrentSettings()
    }

    suspend fun setAutoDownloadNewEpisodes(enabled: Boolean): UpdateNotificationSettings {
        context.updateNotificationDataStore.edit { it[Keys.AUTO_DOWNLOAD] = enabled }
        return getCurrentSettings()
    }

    suspend fun markPermissionPrompted() {
        context.updateNotificationDataStore.edit { it[Keys.HAS_PROMPTED_PERMISSION] = true }
    }

    suspend fun recordCheckResult(timestampMs: Long, summaryText: String) {
        context.updateNotificationDataStore.edit {
            it[Keys.LAST_CHECKED_AT] = timestampMs
            it[Keys.LAST_CHECK_SUMMARY] = summaryText
        }
    }
}
