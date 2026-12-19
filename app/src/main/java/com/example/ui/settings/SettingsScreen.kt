package com.example.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.R
import com.example.data.network.HtmlTextFormatter
import com.example.data.preferences.AppThemeMode
import com.example.data.preferences.ReaderFontStyle
import com.example.ui.components.ThemePreviewChip
import com.example.ui.theme.NotoSansJpFontFamily
import com.example.ui.theme.ShipporiMinchoFontFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    focusAiSettingsToken: Int = 0,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val prefs = uiState.preferences
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val snackbarHostState = remember { SnackbarHostState() }
    var showClearCacheConfirm by rememberSaveable { mutableStateOf(false) }
    var includeBodiesInBackup by rememberSaveable { mutableStateOf(true) }
    var pendingImportUri by remember { mutableStateOf<Uri?>(null) }

    LaunchedEffect(focusAiSettingsToken) {
        if (focusAiSettingsToken > 0) {
            listState.animateScrollToItem(index = 3)
        }
    }

    LaunchedEffect(uiState.snackbarMessage) {
        val msg = uiState.snackbarMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeSnackbar()
    }

    // Zero-permission Storage Access Framework launchers (Play Policy compliant)
    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val json = viewModel.generateBackupJson(includeDownloadedBodies = includeBodiesInBackup)
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(json.toByteArray(Charsets.UTF_8))
                    }
                }
                viewModel.showMessage("バックアップファイルを書き出しました。")
            } catch (e: Exception) {
                viewModel.showMessage("書き出しに失敗しました：${e.message ?: "エラー"}")
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        pendingImportUri = uri
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.settings_title),
                        style = MaterialTheme.typography.headlineSmall
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 720.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Theme & Live Reading Preview Card
                item(key = "theme_section") {
                    SettingsSectionCard(title = stringResource(R.string.settings_theme_title)) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            AppThemeMode.entries.forEach { mode ->
                                ThemePreviewChip(
                                    mode = mode,
                                    selected = prefs.themeMode == mode,
                                    onClick = { viewModel.setThemeMode(mode) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = stringResource(R.string.settings_font_title),
                            style = MaterialTheme.typography.labelLarge
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            ReaderFontStyle.entries.forEach { style ->
                                FilterChip(
                                    selected = prefs.fontStyle == style,
                                    onClick = { viewModel.setFontStyle(style) },
                                    label = { Text(style.label) },
                                    modifier = Modifier.testTag("settings_font_${style.id}")
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))
                        // Live preview box
                        Card(
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.background),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            val sampleRaw = "　静かな雨音が｜書斎《しょさい》の窓を叩いていた。ページをめくるたび、紙の温もりが指先に伝わる。"
                            val previewFont = when (prefs.fontStyle) {
                                ReaderFontStyle.MINCHO -> ShipporiMinchoFontFamily
                                ReaderFontStyle.GOTHIC -> NotoSansJpFontFamily
                            }
                            Text(
                                text = HtmlTextFormatter.renderForDisplay(sampleRaw, prefs.showRuby),
                                fontFamily = previewFont,
                                fontSize = prefs.fontSizeSp.sp,
                                lineHeight = (prefs.fontSizeSp * prefs.lineHeightMultiplier).sp,
                                color = MaterialTheme.colorScheme.onBackground,
                                modifier = Modifier.padding(14.dp)
                            )
                        }

                        Spacer(modifier = Modifier.height(14.dp))
                        Row(
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("文字サイズ", style = MaterialTheme.typography.labelLarge)
                            Text(
                                "${prefs.fontSizeSp.roundToInt()} pt",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Slider(
                            value = prefs.fontSizeSp,
                            onValueChange = viewModel::setFontSizeSp,
                            valueRange = 14f..24f,
                            steps = 9,
                            modifier = Modifier.testTag("settings_font_size_slider")
                        )

                        Row(
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("行間", style = MaterialTheme.typography.labelLarge)
                            Text(
                                String.format("%.2fx", prefs.lineHeightMultiplier),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Slider(
                            value = prefs.lineHeightMultiplier,
                            onValueChange = viewModel::setLineHeight,
                            valueRange = 1.5f..2.2f,
                            steps = 6,
                            modifier = Modifier.testTag("settings_line_height_slider")
                        )

                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )

                        SettingsToggleItem(
                            title = "ルビ（ふりがな）を表示",
                            checked = prefs.showRuby,
                            onCheckedChange = viewModel::setShowRuby,
                            tag = "settings_ruby_switch"
                        )
                        SettingsToggleItem(
                            title = "前書き・後書きを表示",
                            checked = prefs.showPrefaceAfterword,
                            onCheckedChange = viewModel::setShowPrefaceAfterword,
                            tag = "settings_preface_switch"
                        )
                        SettingsToggleItem(
                            title = "読書中は画面を消灯しない",
                            checked = prefs.keepScreenOn,
                            onCheckedChange = viewModel::setKeepScreenOn,
                            tag = "settings_keep_screen_switch"
                        )
                    }
                }

                // Automatic new-episode update notification section
                item(key = "notification_section") {
                    UpdateNotificationSettingsSection(
                        settings = uiState.notificationSettings,
                        totalNovels = uiState.totalNovels,
                        isCheckingNow = uiState.isCheckingUpdatesNow,
                        onToggleEnabled = viewModel::setUpdateNotificationEnabled,
                        onSelectIntervalHours = viewModel::setUpdateIntervalHours,
                        onSelectTargetScope = viewModel::setUpdateTargetScope,
                        onToggleWifiOnly = viewModel::setUpdateWifiOnly,
                        onToggleAutoDownload = viewModel::setUpdateAutoDownload,
                        onCheckNow = viewModel::runManualUpdateCheckNow
                    )
                }

                // Storage & Backup section
                item(key = "backup_section") {
                    SettingsSectionCard(title = stringResource(R.string.settings_backup_title)) {
                        Text(
                            text = "登録作品：${uiState.totalNovels}冊 ／ オフライン保存済み本文：${uiState.totalDownloadedEpisodes}話",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "端末変更や再インストールに備えて、本棚・各話の既読状態・栞の位置・読書設定をJSONファイルで書き出し・復元できます（オフラインで復元可能）。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        SettingsToggleItem(
                            title = "ダウンロード済み本文も含める",
                            checked = includeBodiesInBackup,
                            onCheckedChange = { includeBodiesInBackup = it },
                            tag = "settings_backup_include_bodies_switch"
                        )
                        if (uiState.isBusy) {
                            Spacer(modifier = Modifier.height(8.dp))
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val stamp = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
                                    exportLauncher.launch("webnovel_viewer_backup_$stamp.json")
                                },
                                enabled = !uiState.isBusy,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("settings_export_backup_button")
                            ) {
                                Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("書き出す")
                            }
                            OutlinedButton(
                                onClick = { importLauncher.launch(arrayOf("application/json", "text/*", "*/*")) },
                                enabled = !uiState.isBusy,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("settings_import_backup_button")
                            ) {
                                Icon(Icons.Rounded.FileDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("復元する")
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        TextButton(
                            onClick = { showClearCacheConfirm = true },
                            enabled = !uiState.isBusy && uiState.totalDownloadedEpisodes > 0,
                            modifier = Modifier.testTag("settings_clear_cache_button")
                        ) {
                            Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("保存済みの本文キャッシュのみ削除")
                        }
                    }
                }

                // AI Recommendation Feature (OFF by default; opt-in toggle reveals API settings & Recommend tab)
                item(key = "ai_api_section") {
                    AiSettingsSection(
                        savedSettings = uiState.aiSettings,
                        testState = uiState.aiTestState,
                        onToggleFeatureEnabled = viewModel::setAiFeatureEnabled,
                        onSaveSettings = viewModel::saveAiSettings,
                        onTestConnection = viewModel::testAiConnection,
                        onClearApiKey = viewModel::clearAiApiKey,
                        onClearTestState = viewModel::clearAiTestState
                    )
                }

                // About & Disclaimer (Google Play compliance)
                item(key = "about_section") {
                    SettingsSectionCard(title = stringResource(R.string.settings_about_title)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Info,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = "${stringResource(R.string.app_name)}  Version ${BuildConfig.VERSION_NAME}",
                                style = MaterialTheme.typography.titleSmall
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.settings_disclaimer),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                item(key = "bottom_pad") {
                    Spacer(modifier = Modifier.height(24.dp))
                }
            }
        }
    }

    if (showClearCacheConfirm) {
        AlertDialog(
            onDismissRequest = { showClearCacheConfirm = false },
            title = { Text("本文キャッシュを削除しますか？") },
            text = { Text("オフライン保存されている小説の本文データのみを削除します。本棚の作品一覧や栞の位置は保持されます。") },
            confirmButton = {
                Button(
                    onClick = {
                        showClearCacheConfirm = false
                        viewModel.clearDownloadedCache()
                    },
                    modifier = Modifier.testTag("confirm_clear_cache_button")
                ) {
                    Text("削除する")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearCacheConfirm = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    val importTargetUri = pendingImportUri
    if (importTargetUri != null) {
        AlertDialog(
            onDismissRequest = { pendingImportUri = null },
            title = { Text("バックアップから復元しますか？") },
            text = { Text("選択したJSONファイルから本棚・既読状態・栞の位置・読書設定を復元します。すでに本棚にある作品はデータが統合されます。") },
            confirmButton = {
                Button(
                    onClick = {
                        pendingImportUri = null
                        scope.launch {
                            try {
                                val text = withContext(Dispatchers.IO) {
                                    context.contentResolver.openInputStream(importTargetUri)
                                        ?.bufferedReader(Charsets.UTF_8)
                                        ?.use { it.readText() }
                                }
                                if (text.isNullOrBlank()) {
                                    viewModel.showMessage("ファイルが空です。")
                                } else {
                                    viewModel.restoreFromBackupJson(text)
                                }
                            } catch (e: Exception) {
                                viewModel.showMessage("読み込みに失敗しました：${e.message ?: "エラー"}")
                            }
                        }
                    },
                    modifier = Modifier.testTag("confirm_import_backup_button")
                ) {
                    Text("復元する")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingImportUri = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun SettingsToggleItem(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tag: String
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(tag)
        )
    }
}
