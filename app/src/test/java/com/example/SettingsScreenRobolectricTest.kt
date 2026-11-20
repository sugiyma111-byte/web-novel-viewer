package com.example

import android.content.Context
import androidx.compose.foundation.verticalScroll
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
import com.example.di.AppContainer
import com.example.ui.settings.AiConnectionTestState
import com.example.ui.settings.AiSettingsSection
import com.example.ui.settings.SettingsScreen
import com.example.ui.settings.SettingsViewModel
import com.example.ui.theme.ShioriBunkoTheme
import org.junit.Assert.assertEquals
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
    fun settingsScreen_rendersAiSectionAndThemeWithoutCrash() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)
        val viewModel = SettingsViewModel(
            novelRepository = container.novelRepository,
            preferencesRepository = container.preferencesRepository,
            aiSettingsRepository = container.aiSettingsRepository,
            recommendationRepository = container.recommendationRepository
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
    }

    @Test
    fun aiSettingsSection_switchesProvidersAndSelectsGpt6Presets() {
        var testedSettings: AiApiSettings? = null

        composeTestRule.setContent {
            ShioriBunkoTheme {
                androidx.compose.foundation.layout.Column(
                    modifier = androidx.compose.ui.Modifier.verticalScroll(
                        androidx.compose.foundation.rememberScrollState()
                    )
                ) {
                    AiSettingsSection(
                        savedSettings = AiApiSettings(),
                        testState = AiConnectionTestState.Idle,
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

        assertEquals(AiProvider.OPENAI_COMPATIBLE, testedSettings?.provider)
        assertEquals("gpt-6.2-sol", testedSettings?.effectiveModelName)
        assertEquals("sk-dummy-test-key", testedSettings?.apiKey)
    }

    @Test
    fun aiSettingsSection_displaysErrorBannerCleanly() {
        composeTestRule.setContent {
            ShioriBunkoTheme {
                AiSettingsSection(
                    savedSettings = AiApiSettings(provider = AiProvider.OPENAI_COMPATIBLE),
                    testState = AiConnectionTestState.Error("テストエラー詳細"),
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
}
