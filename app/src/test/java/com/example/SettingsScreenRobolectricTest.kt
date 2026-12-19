package com.example

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.data.ai.AiApiSettings
import com.example.data.ai.AiProvider
import com.example.data.local.NovelEntity
import com.example.data.model.ReadingStatus
import com.example.data.model.SiteType
import com.example.data.notification.NovelUpdateWorker
import com.example.data.notification.UpdateCheckTargetScope
import com.example.data.notification.UpdateNotificationSettings
import com.example.data.repository.NovelRepository
import com.example.data.repository.UpdateCheckSummary
import com.example.di.AppContainer
import com.example.ui.navigation.ShioriBunkoApp
import com.example.ui.settings.AiConnectionTestState
import com.example.ui.settings.AiSettingsSection
import com.example.ui.settings.SettingsScreen
import com.example.ui.settings.SettingsViewModel
import com.example.ui.settings.UpdateNotificationSettingsSection
import com.example.ui.theme.ShioriBunkoTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SettingsScreenRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun appDefaultNavigation_showsThreeTabsWithoutRecommendTab() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)

        composeTestRule.setContent {
            ShioriBunkoTheme {
                ShioriBunkoApp(
                    container = container,
                    sharedText = null,
                    onSharedTextConsumed = {}
                )
            }
        }

        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("nav_tab_library").assertExists()
        composeTestRule.onNodeWithTag("nav_tab_browser").assertExists()
        composeTestRule.onNodeWithTag("nav_tab_settings").assertExists()
        composeTestRule.onNodeWithTag("nav_tab_recommend").assertDoesNotExist()
    }

    @Test
    fun settingsScreen_rendersNotificationAndAiSectionsWithoutCrash() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)
        val viewModel = SettingsViewModel(
            novelRepository = container.novelRepository,
            preferencesRepository = container.preferencesRepository,
            aiSettingsRepository = container.aiSettingsRepository,
            recommendationRepository = container.recommendationRepository,
            updateNotificationSettingsRepository = container.updateNotificationSettingsRepository
        )

        composeTestRule.setContent {
            ShioriBunkoTheme {
                SettingsScreen(
                    viewModel = viewModel,
                    focusAiSettingsToken = 1
                )
            }
        }

        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("設定").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_ai_section_card").assertExists()
        composeTestRule.onNodeWithTag("settings_ai_enabled_switch").assertExists()
    }

    @Test
    fun aiSettingsSection_isCollapsedByDefaultAndExpandsWhenEnabled() {
        var toggledValue: Boolean? = null

        composeTestRule.setContent {
            ShioriBunkoTheme {
                AiSettingsSection(
                    savedSettings = AiApiSettings(),
                    testState = AiConnectionTestState.Idle,
                    onToggleFeatureEnabled = { toggledValue = it },
                    onSaveSettings = {},
                    onTestConnection = {},
                    onClearApiKey = {},
                    onClearTestState = {}
                )
            }
        }

        composeTestRule.waitForIdle()

        // Default AiApiSettings has isFeatureEnabled = false; API key input is hidden
        assertFalse(AiApiSettings().isFeatureEnabled)
        composeTestRule.onNodeWithTag("settings_ai_enabled_switch").assertExists()
        composeTestRule.onNodeWithTag("settings_ai_api_key_input").assertDoesNotExist()

        composeTestRule.onNodeWithTag("settings_ai_enabled_switch").performClick()
        composeTestRule.waitForIdle()
        assertEquals(true, toggledValue)
    }

    @Test
    fun aiSettingsSection_switchesProvidersAndSelectsGpt6PresetsWhenEnabled() {
        var testedSettings: AiApiSettings? = null

        composeTestRule.setContent {
            ShioriBunkoTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    AiSettingsSection(
                        savedSettings = AiApiSettings(isFeatureEnabled = true),
                        testState = AiConnectionTestState.Idle,
                        onToggleFeatureEnabled = {},
                        onSaveSettings = {},
                        onTestConnection = { testedSettings = it },
                        onClearApiKey = {},
                        onClearTestState = {}
                    )
                }
            }
        }

        composeTestRule.waitForIdle()

        // Default is Gemini 4 Hydrogen
        composeTestRule.onNodeWithTag("settings_ai_model_preset_gemini-4-hydrogen").assertExists()

        // Switch to OpenAI / 互換API
        composeTestRule.onNodeWithTag("settings_ai_provider_openai").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // GPT-6 presets and Base URL field appear
        composeTestRule.onNodeWithTag("settings_ai_model_preset_gpt-6-luna").assertExists()
        composeTestRule.onNodeWithTag("settings_ai_model_preset_gpt-6.1-terra").assertExists()
        composeTestRule.onNodeWithTag("settings_ai_model_preset_gpt-6.2-sol").assertExists()
        composeTestRule.onNodeWithTag("settings_ai_base_url_input").assertExists()

        // Select GPT-6.2 Sol and enter a dummy key
        composeTestRule.onNodeWithTag("settings_ai_model_preset_gpt-6.2-sol").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("settings_ai_api_key_input").performScrollTo().performTextInput("sk-dummy-test-key")
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("settings_ai_test_button")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        composeTestRule.waitForIdle()

        assertEquals(true, testedSettings?.isFeatureEnabled)
        assertEquals(AiProvider.OPENAI_COMPATIBLE, testedSettings?.provider)
        assertEquals("gpt-6.2-sol", testedSettings?.effectiveModelName)
        assertEquals("sk-dummy-test-key", testedSettings?.apiKey)
    }

    @Test
    fun aiSettingsSection_displaysErrorBannerCleanly() {
        composeTestRule.setContent {
            ShioriBunkoTheme {
                AiSettingsSection(
                    savedSettings = AiApiSettings(
                        isFeatureEnabled = true,
                        provider = AiProvider.OPENAI_COMPATIBLE
                    ),
                    testState = AiConnectionTestState.Error("テストエラー詳細"),
                    onToggleFeatureEnabled = {},
                    onSaveSettings = {},
                    onTestConnection = {},
                    onClearApiKey = {},
                    onClearTestState = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_ai_test_status").assertExists()
        composeTestRule.onNodeWithText("テストエラー詳細").assertExists()
    }

    @Test
    fun updateNotificationSettings_defaultsAndSectionInteractionsWork() {
        val defaults = UpdateNotificationSettings()
        assertTrue(defaults.isEnabled)
        assertEquals(6, defaults.intervalHours)
        assertEquals(UpdateCheckTargetScope.ALL, defaults.targetScope)
        assertFalse(defaults.wifiOnly)
        assertFalse(defaults.autoDownloadNewEpisodes)

        var selectedHours: Int? = null
        var selectedScope: UpdateCheckTargetScope? = null
        var wifiOnlyChanged: Boolean? = null

        composeTestRule.setContent {
            ShioriBunkoTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    UpdateNotificationSettingsSection(
                        settings = defaults,
                        totalNovels = 3,
                        isCheckingNow = false,
                        onToggleEnabled = {},
                        onSelectIntervalHours = { selectedHours = it },
                        onSelectTargetScope = { selectedScope = it },
                        onToggleWifiOnly = { wifiOnlyChanged = it },
                        onToggleAutoDownload = {},
                        onCheckNow = {}
                    )
                }
            }
        }

        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("settings_notify_interval_12h").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("settings_notify_scope_favorites").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("settings_notify_wifi_only_switch").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        assertEquals(12, selectedHours)
        assertEquals(UpdateCheckTargetScope.FAVORITES_ONLY, selectedScope)
        assertEquals(true, wifiOnlyChanged)
    }

    @Test
    fun updateCheckScopeFilterAndSummaryFormatter_workCorrectly() {
        val novels = listOf(
            NovelEntity(
                id = 1L,
                siteType = SiteType.NAROU.id,
                siteWorkId = "n1000aa",
                url = "https://ncode.syosetu.com/n1000aa/",
                title = "連載作品",
                author = "作者A",
                status = ReadingStatus.READING.id,
                isFavorite = true
            ),
            NovelEntity(
                id = 2L,
                siteType = SiteType.KAKUYOMU.id,
                siteWorkId = "2000",
                url = "https://kakuyomu.jp/works/2000",
                title = "読了作品",
                author = "作者B",
                status = ReadingStatus.COMPLETED.id,
                isFavorite = false
            )
        )

        assertEquals(2, NovelRepository.filterNovelsForUpdateCheck(novels, UpdateCheckTargetScope.ALL).size)
        assertEquals(1, NovelRepository.filterNovelsForUpdateCheck(novels, UpdateCheckTargetScope.ACTIVE_ONLY).size)
        assertEquals(1, NovelRepository.filterNovelsForUpdateCheck(novels, UpdateCheckTargetScope.FAVORITES_ONLY).size)

        val summary = UpdateCheckSummary(
            checkedCount = 2,
            updatedNovelsCount = 1,
            totalNewEpisodes = 3,
            failedCount = 0
        )
        assertEquals("1作品で計3話の新着を検知", NovelUpdateWorker.formatCheckSummary(summary))
    }
}
