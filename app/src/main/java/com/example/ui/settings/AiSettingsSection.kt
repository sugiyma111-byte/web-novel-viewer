package com.example.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.ai.AiApiSettings
import com.example.data.ai.AiProvider

sealed interface AiConnectionTestState {
    data object Idle : AiConnectionTestState
    data object Testing : AiConnectionTestState
    data class Success(val message: String) : AiConnectionTestState
    data class Error(val message: String) : AiConnectionTestState
}

@Composable
fun AiSettingsSection(
    savedSettings: AiApiSettings,
    testState: AiConnectionTestState,
    onToggleFeatureEnabled: (Boolean) -> Unit,
    onSaveSettings: (AiApiSettings) -> Unit,
    onTestConnection: (AiApiSettings) -> Unit,
    onClearApiKey: () -> Unit,
    onClearTestState: () -> Unit,
    modifier: Modifier = Modifier
) {
    var providerId by rememberSaveable { mutableStateOf(savedSettings.provider.id) }
    var apiKeyInput by rememberSaveable { mutableStateOf(savedSettings.apiKey) }
    var modelInput by rememberSaveable { mutableStateOf(savedSettings.modelName) }
    var baseUrlInput by rememberSaveable { mutableStateOf(savedSettings.openAiBaseUrl) }
    var showApiKey by rememberSaveable { mutableStateOf(false) }

    // Sync local draft whenever persisted settings change (initial DataStore load or clear)
    LaunchedEffect(
        savedSettings.provider,
        savedSettings.apiKey,
        savedSettings.modelName,
        savedSettings.openAiBaseUrl
    ) {
        providerId = savedSettings.provider.id
        apiKeyInput = savedSettings.apiKey
        modelInput = savedSettings.modelName
        baseUrlInput = savedSettings.openAiBaseUrl
    }

    val selectedProvider = AiProvider.fromId(providerId)
    val draftSettings = AiApiSettings(
        isFeatureEnabled = savedSettings.isFeatureEnabled,
        provider = selectedProvider,
        apiKey = apiKeyInput.trim(),
        modelName = modelInput.trim().ifBlank { selectedProvider.defaultModel },
        openAiBaseUrl = baseUrlInput.trim().ifBlank { AiApiSettings.DEFAULT_OPENAI_BASE_URL }
    )
    val hasUnsavedChanges = draftSettings != savedSettings

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
            .fillMaxWidth()
            .testTag("settings_ai_section_card")
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = if (savedSettings.isFeatureEnabled) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(R.string.settings_ai_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                Switch(
                    checked = savedSettings.isFeatureEnabled,
                    onCheckedChange = onToggleFeatureEnabled,
                    modifier = Modifier.testTag("settings_ai_enabled_switch")
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = if (savedSettings.isFeatureEnabled) {
                    stringResource(R.string.settings_ai_subtitle)
                } else {
                    stringResource(R.string.settings_ai_disabled_subtitle)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (!savedSettings.isFeatureEnabled) {
                return@Column
            }

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "AIサービス",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (savedSettings.isConfigured) {
                        MaterialTheme.colorScheme.tertiary.copy(alpha = 0.14f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    }
                ) {
                    Text(
                        text = if (savedSettings.isConfigured) "APIキー登録済み" else "APIキー未設定",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (savedSettings.isConfigured) {
                            MaterialTheme.colorScheme.tertiary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                AiProvider.entries.forEach { provider ->
                    FilterChip(
                        selected = selectedProvider == provider,
                        onClick = {
                            if (selectedProvider != provider) {
                                val wasPreviousDefault = modelInput.isBlank() ||
                                    selectedProvider.presetModels.any { it.id == modelInput.trim() }
                                providerId = provider.id
                                if (wasPreviousDefault) {
                                    modelInput = provider.defaultModel
                                }
                                onClearTestState()
                            }
                        },
                        label = { Text(provider.displayName) },
                        modifier = Modifier.testTag("settings_ai_provider_${provider.id}")
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            OutlinedTextField(
                value = apiKeyInput,
                onValueChange = {
                    apiKeyInput = it
                    onClearTestState()
                },
                label = { Text("APIキー") },
                placeholder = {
                    Text(
                        if (selectedProvider == AiProvider.GEMINI) "AIza..." else "sk-..."
                    )
                },
                singleLine = true,
                visualTransformation = if (showApiKey) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailingIcon = {
                    IconButton(
                        onClick = { showApiKey = !showApiKey },
                        modifier = Modifier.testTag("settings_ai_toggle_key_visibility")
                    ) {
                        Icon(
                            imageVector = if (showApiKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = if (showApiKey) "APIキーを隠す" else "APIキーを表示"
                        )
                    }
                },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_ai_api_key_input")
            )

            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "使用モデル",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                selectedProvider.presetModels.forEach { preset ->
                    FilterChip(
                        selected = modelInput.trim() == preset.id,
                        onClick = {
                            modelInput = preset.id
                            onClearTestState()
                        },
                        label = { Text(preset.label) },
                        modifier = Modifier.testTag("settings_ai_model_preset_${preset.id}")
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = modelInput,
                onValueChange = {
                    modelInput = it
                    onClearTestState()
                },
                label = { Text("モデル名（自由入力可）") },
                placeholder = { Text(selectedProvider.defaultModel) },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_ai_model_input")
            )

            if (selectedProvider == AiProvider.OPENAI_COMPATIBLE) {
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = baseUrlInput,
                    onValueChange = {
                        baseUrlInput = it
                        onClearTestState()
                    },
                    label = { Text("Base URL（OpenAI互換エンドポイント）") },
                    placeholder = { Text(AiApiSettings.DEFAULT_OPENAI_BASE_URL) },
                    supportingText = {
                        Text("OpenAI公式のほか、OpenRouter・Groq等の互換URLも指定できます。")
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_ai_base_url_input")
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "APIキーは端末内のみで暗号化保存され、バックアップJSONや外部へは送信されません。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (testState !is AiConnectionTestState.Idle) {
                Spacer(modifier = Modifier.height(10.dp))
                ConnectionTestStatusBanner(testState = testState)
            }

            Spacer(modifier = Modifier.height(12.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Button(
                    onClick = { onSaveSettings(draftSettings) },
                    enabled = apiKeyInput.isNotBlank() && (hasUnsavedChanges || !savedSettings.isConfigured),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("settings_ai_save_button")
                ) {
                    Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("保存する")
                }

                OutlinedButton(
                    onClick = { onTestConnection(draftSettings) },
                    enabled = apiKeyInput.isNotBlank() && testState !is AiConnectionTestState.Testing,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("settings_ai_test_button")
                ) {
                    if (testState is AiConnectionTestState.Testing) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp)
                        )
                    } else {
                        Icon(
                            Icons.Rounded.NetworkCheck,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("接続テスト")
                }
            }

            if (savedSettings.isConfigured) {
                Spacer(modifier = Modifier.height(6.dp))
                TextButton(
                    onClick = {
                        apiKeyInput = ""
                        onClearApiKey()
                    },
                    modifier = Modifier.testTag("settings_ai_clear_key_button")
                ) {
                    Icon(
                        Icons.Rounded.DeleteOutline,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("登録済みのAPIキーを削除")
                }
            }
        }
    }
}

@Composable
private fun ConnectionTestStatusBanner(testState: AiConnectionTestState) {
    val (containerColor, contentColor, icon, text) = when (testState) {
        AiConnectionTestState.Idle -> return
        AiConnectionTestState.Testing -> Quad(
            MaterialTheme.colorScheme.surfaceContainerHigh,
            MaterialTheme.colorScheme.onSurface,
            null,
            "AIサーバーへ接続テストを送信しています…"
        )
        is AiConnectionTestState.Success -> Quad(
            MaterialTheme.colorScheme.tertiary.copy(alpha = 0.14f),
            MaterialTheme.colorScheme.tertiary,
            Icons.Rounded.CheckCircle,
            testState.message
        )
        is AiConnectionTestState.Error -> Quad(
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
            Icons.Rounded.ErrorOutline,
            testState.message
        )
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = containerColor,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_ai_test_status")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(18.dp)
                )
            } else {
                CircularProgressIndicator(
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(16.dp)
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = contentColor
            )
        }
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
