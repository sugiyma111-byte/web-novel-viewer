package com.example.ui.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.local.EpisodeEntity
import com.example.data.network.HtmlTextFormatter
import com.example.data.preferences.AppThemeMode
import com.example.data.preferences.ReaderFontStyle
import com.example.data.preferences.ReaderPreferences
import com.example.ui.components.ThemePreviewChip
import com.example.ui.theme.NotoSansJpFontFamily
import com.example.ui.theme.ShipporiMinchoFontFamily
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    viewModel: ReaderViewModel,
    onNavigateBack: () -> Unit,
    onOpenInBrowser: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val prefs = uiState.preferences
    val episode = uiState.currentEpisode

    var showChrome by rememberSaveable { mutableStateOf(true) }
    var showSettingsSheet by rememberSaveable { mutableStateOf(false) }
    var showTocSheet by rememberSaveable { mutableStateOf(false) }

    val view = LocalView.current
    DisposableEffect(prefs.keepScreenOn) {
        val prev = view.keepScreenOn
        view.keepScreenOn = prefs.keepScreenOn
        onDispose {
            view.keepScreenOn = prev
        }
    }

    val listState = rememberLazyListState()
    var restoredForEpisodeNumber by remember { mutableStateOf(-1) }

    val paragraphs = remember(episode?.body, prefs.showRuby) {
        val raw = episode?.body.orEmpty()
        if (raw.isBlank()) {
            emptyList()
        } else {
            HtmlTextFormatter.renderForDisplay(raw, prefs.showRuby).split("\n")
        }
    }

    // Restore saved scroll position when episode changes and content is available
    LaunchedEffect(episode?.episodeNumber, episode?.isDownloaded) {
        if (episode != null && episode.isDownloaded && restoredForEpisodeNumber != episode.episodeNumber) {
            restoredForEpisodeNumber = episode.episodeNumber
            if (episode.scrollItemIndex > 0 || episode.scrollItemOffset > 0) {
                listState.scrollToItem(
                    index = episode.scrollItemIndex.coerceAtLeast(0),
                    scrollOffset = episode.scrollItemOffset.coerceAtLeast(0)
                )
            } else {
                listState.scrollToItem(0, 0)
            }
        }
    }

    // Save scroll progress as the user reads (only after initial scroll position for this episode is restored)
    @Suppress("OPT_IN_USAGE")
    LaunchedEffect(episode?.episodeNumber, episode?.isDownloaded, restoredForEpisodeNumber, listState) {
        if (episode == null || !episode.isDownloaded || restoredForEpisodeNumber != episode.episodeNumber) {
            return@LaunchedEffect
        }
        val trackedEpisodeNumber = episode.episodeNumber
        snapshotFlow {
            val layoutInfo = listState.layoutInfo
            val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val totalItems = layoutInfo.totalItemsCount
            Triple(
                listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset,
                totalItems > 0 && lastVisible >= totalItems - 2
            )
        }
            .distinctUntilChanged()
            .debounce(450L)
            .collect { (index, offset, reachedEnd) ->
                viewModel.saveScrollProgress(trackedEpisodeNumber, index, offset, reachedEnd)
            }
    }

    // Also persist on leaving the episode or screen (bound explicitly to the disposed episodeNumber)
    DisposableEffect(episode?.episodeNumber, episode?.isDownloaded) {
        val disposedEpisodeNumber = episode?.episodeNumber
        val wasDownloaded = episode?.isDownloaded == true
        onDispose {
            if (disposedEpisodeNumber != null && wasDownloaded && restoredForEpisodeNumber == disposedEpisodeNumber) {
                val layoutInfo = listState.layoutInfo
                val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                val totalItems = layoutInfo.totalItemsCount
                viewModel.saveScrollProgress(
                    episodeNumber = disposedEpisodeNumber,
                    itemIndex = listState.firstVisibleItemIndex,
                    itemOffset = listState.firstVisibleItemScrollOffset,
                    reachedEnd = totalItems > 0 && lastVisible >= totalItems - 2
                )
            }
        }
    }

    val readerFontFamily = when (prefs.fontStyle) {
        ReaderFontStyle.MINCHO -> ShipporiMinchoFontFamily
        ReaderFontStyle.GOTHIC -> NotoSansJpFontFamily
    }
    val bodyFontSize = prefs.fontSizeSp.sp
    val bodyLineHeight = (prefs.fontSizeSp * prefs.lineHeightMultiplier).sp

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        when {
            uiState.isLoadingEpisode && (episode == null || !episode.isDownloaded) -> {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator()
                        Text(
                            text = "第${uiState.currentEpisodeNumber}話を読み込んでいます…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            uiState.errorMessage != null && (episode == null || !episode.isDownloaded) -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.widthIn(max = 360.dp)
                    ) {
                        Text(
                            text = "本文を読み込めませんでした",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = uiState.errorMessage.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = viewModel::retryLoadCurrentEpisode,
                                modifier = Modifier.testTag("reader_retry_button")
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("再試行")
                            }
                            val targetUrl = episode?.url ?: uiState.novel?.url
                            if (!targetUrl.isNullOrBlank()) {
                                OutlinedButton(
                                    onClick = { onOpenInBrowser(targetUrl) },
                                    modifier = Modifier.testTag("reader_fallback_browser_button")
                                ) {
                                    Icon(Icons.Rounded.Language, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("ブラウザで開く")
                                }
                            }
                        }
                    }
                }
            }

            episode != null -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { showChrome = !showChrome }
                        ),
                    contentAlignment = Alignment.TopCenter
                ) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 640.dp)
                            .testTag("reader_content_list"),
                        contentPadding = PaddingValues(
                            start = prefs.horizontalPaddingDp.dp,
                            end = prefs.horizontalPaddingDp.dp,
                            top = 88.dp,
                            bottom = 110.dp
                        )
                    ) {
                        // Chapter & Episode Title Header
                        item(key = "ep_header") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 24.dp)
                            ) {
                                if (episode.chapterTitle.isNotBlank()) {
                                    Text(
                                        text = episode.chapterTitle,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                }
                                Text(
                                    text = "第${episode.episodeNumber}話",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = episode.title,
                                    fontFamily = ShipporiMinchoFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = (prefs.fontSizeSp + 4f).sp,
                                    lineHeight = ((prefs.fontSizeSp + 4f) * 1.45f).sp,
                                    color = MaterialTheme.colorScheme.onBackground
                                )
                                Spacer(modifier = Modifier.height(16.dp))
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            }
                        }

                        // Optional Preface (前書き)
                        if (prefs.showPrefaceAfterword && episode.preface.isNotBlank()) {
                            item(key = "ep_preface") {
                                AuthorNoteCard(
                                    label = stringResource(R.string.reader_preface_label),
                                    text = HtmlTextFormatter.renderForDisplay(episode.preface, prefs.showRuby),
                                    fontFamily = readerFontFamily,
                                    fontSizeSp = (prefs.fontSizeSp - 1.5f).coerceAtLeast(12f),
                                    lineHeightMultiplier = prefs.lineHeightMultiplier
                                )
                                Spacer(modifier = Modifier.height(22.dp))
                            }
                        }

                        // Episode body paragraphs
                        itemsIndexed(
                            items = paragraphs,
                            key = { idx, _ -> "p_${episode.episodeNumber}_$idx" }
                        ) { _, line ->
                            if (line.isBlank()) {
                                Spacer(modifier = Modifier.height((prefs.fontSizeSp * 0.7f).dp))
                            } else {
                                Text(
                                    text = line,
                                    fontFamily = readerFontFamily,
                                    fontSize = bodyFontSize,
                                    lineHeight = bodyLineHeight,
                                    letterSpacing = 0.35.sp,
                                    color = MaterialTheme.colorScheme.onBackground,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = (prefs.fontSizeSp * 0.35f).dp)
                                )
                            }
                        }

                        // Optional Afterword (後書き)
                        if (prefs.showPrefaceAfterword && episode.afterword.isNotBlank()) {
                            item(key = "ep_afterword") {
                                Spacer(modifier = Modifier.height(20.dp))
                                AuthorNoteCard(
                                    label = stringResource(R.string.reader_afterword_label),
                                    text = HtmlTextFormatter.renderForDisplay(episode.afterword, prefs.showRuby),
                                    fontFamily = readerFontFamily,
                                    fontSizeSp = (prefs.fontSizeSp - 1.5f).coerceAtLeast(12f),
                                    lineHeightMultiplier = prefs.lineHeightMultiplier
                                )
                            }
                        }

                        // End-of-episode navigation footer
                        item(key = "ep_footer") {
                            Spacer(modifier = Modifier.height(36.dp))
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Spacer(modifier = Modifier.height(20.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                OutlinedButton(
                                    onClick = viewModel::goToPreviousEpisode,
                                    enabled = uiState.hasPrev,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(50.dp)
                                        .testTag("reader_footer_prev_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(stringResource(R.string.reader_prev_episode))
                                }

                                Button(
                                    onClick = {
                                        viewModel.saveScrollProgress(
                                            episodeNumber = episode.episodeNumber,
                                            itemIndex = listState.firstVisibleItemIndex,
                                            itemOffset = listState.firstVisibleItemScrollOffset,
                                            reachedEnd = true
                                        )
                                        viewModel.goToNextEpisode()
                                    },
                                    enabled = uiState.hasNext,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(50.dp)
                                        .testTag("reader_footer_next_button")
                                ) {
                                    Text(stringResource(R.string.reader_next_episode))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Top Floating Chrome (Immersive toggle)
        AnimatedVisibility(
            visible = showChrome,
            enter = slideInVertically { -it } + fadeIn(),
            exit = slideOutVertically { -it } + fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                tonalElevation = 4.dp,
                shadowElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                ) {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("reader_back_button")
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "戻る")
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = uiState.novel?.title.orEmpty(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = episode?.title ?: "第${uiState.currentEpisodeNumber}話",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = { showTocSheet = true },
                        modifier = Modifier.testTag("reader_toc_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.FormatListBulleted,
                            contentDescription = stringResource(R.string.reader_toc_title)
                        )
                    }
                    IconButton(
                        onClick = { showSettingsSheet = true },
                        modifier = Modifier.testTag("reader_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.TextFields,
                            contentDescription = stringResource(R.string.reader_settings_title)
                        )
                    }
                }
            }
        }

        // Bottom Floating Chrome
        AnimatedVisibility(
            visible = showChrome,
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                tonalElevation = 4.dp,
                shadowElevation = 4.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    IconButton(
                        onClick = viewModel::goToPreviousEpisode,
                        enabled = uiState.hasPrev,
                        modifier = Modifier.testTag("reader_bar_prev_button")
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.reader_prev_episode))
                    }

                    Text(
                        text = "第${uiState.currentEpisodeNumber}話 / 全${uiState.allEpisodes.size}話",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    IconButton(
                        onClick = viewModel::goToNextEpisode,
                        enabled = uiState.hasNext,
                        modifier = Modifier.testTag("reader_bar_next_button")
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = stringResource(R.string.reader_next_episode))
                    }
                }
            }
        }
    }

    // In-Reader Display Settings Sheet
    if (showSettingsSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showSettingsSheet = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surface,
            contentWindowInsets = { WindowInsets(0, 0, 0, 0) }
        ) {
            ReaderSettingsSheetContent(
                preferences = prefs,
                onThemeSelected = viewModel::setThemeMode,
                onFontSelected = viewModel::setFontStyle,
                onFontSizeChanged = viewModel::setFontSizeSp,
                onLineHeightChanged = viewModel::setLineHeight,
                onHorizontalPaddingChanged = viewModel::setHorizontalPadding,
                onShowRubyChanged = viewModel::setShowRuby,
                onShowPrefaceAfterwordChanged = viewModel::setShowPrefaceAfterword,
                onKeepScreenOnChanged = viewModel::setKeepScreenOn
            )
        }
    }

    // In-Reader Quick TOC Sheet
    if (showTocSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showTocSheet = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            ReaderTocSheetContent(
                episodes = uiState.allEpisodes,
                currentEpisodeNumber = uiState.currentEpisodeNumber,
                onSelectEpisode = { epNum ->
                    showTocSheet = false
                    viewModel.selectEpisode(epNum)
                }
            )
        }
    }
}

@Composable
private fun AuthorNoteCard(
    label: String,
    text: String,
    fontFamily: androidx.compose.ui.text.font.FontFamily,
    fontSizeSp: Float,
    lineHeightMultiplier: Float
) {
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)),
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = text,
                fontFamily = fontFamily,
                fontSize = fontSizeSp.sp,
                lineHeight = (fontSizeSp * lineHeightMultiplier).sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ReaderSettingsSheetContent(
    preferences: ReaderPreferences,
    onThemeSelected: (AppThemeMode) -> Unit,
    onFontSelected: (ReaderFontStyle) -> Unit,
    onFontSizeChanged: (Float) -> Unit,
    onLineHeightChanged: (Float) -> Unit,
    onHorizontalPaddingChanged: (Int) -> Unit,
    onShowRubyChanged: (Boolean) -> Unit,
    onShowPrefaceAfterwordChanged: (Boolean) -> Unit,
    onKeepScreenOnChanged: (Boolean) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = stringResource(R.string.reader_settings_title),
            style = MaterialTheme.typography.titleLarge
        )

        // Theme chips
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(text = "紙面テーマ", style = MaterialTheme.typography.labelLarge)
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                AppThemeMode.entries.forEach { mode ->
                    ThemePreviewChip(
                        mode = mode,
                        selected = preferences.themeMode == mode,
                        onClick = { onThemeSelected(mode) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Font selector
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(text = "フォント", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ReaderFontStyle.entries.forEach { style ->
                    FilterChip(
                        selected = preferences.fontStyle == style,
                        onClick = { onFontSelected(style) },
                        label = { Text(style.label) },
                        modifier = Modifier.testTag("reader_font_${style.id}")
                    )
                }
            }
        }

        // Font size slider
        Column {
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(text = "文字サイズ", style = MaterialTheme.typography.labelLarge)
                Text(
                    text = "${preferences.fontSizeSp.roundToInt()} pt",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Slider(
                value = preferences.fontSizeSp,
                onValueChange = onFontSizeChanged,
                valueRange = 14f..24f,
                steps = 9,
                modifier = Modifier.testTag("reader_font_size_slider")
            )
        }

        // Line height slider
        Column {
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(text = "行間", style = MaterialTheme.typography.labelLarge)
                Text(
                    text = String.format("%.2fx", preferences.lineHeightMultiplier),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Slider(
                value = preferences.lineHeightMultiplier,
                onValueChange = onLineHeightChanged,
                valueRange = 1.5f..2.2f,
                steps = 6,
                modifier = Modifier.testTag("reader_line_height_slider")
            )
        }

        // Horizontal padding slider
        Column {
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(text = "左右の余白", style = MaterialTheme.typography.labelLarge)
                Text(
                    text = "${preferences.horizontalPaddingDp} dp",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Slider(
                value = preferences.horizontalPaddingDp.toFloat(),
                onValueChange = { onHorizontalPaddingChanged(it.roundToInt()) },
                valueRange = 14f..36f,
                steps = 10,
                modifier = Modifier.testTag("reader_margin_slider")
            )
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        // Switches
        SettingSwitchRow(
            title = "ルビ（ふりがな）を表示",
            checked = preferences.showRuby,
            onCheckedChange = onShowRubyChanged,
            testTag = "reader_ruby_switch"
        )
        SettingSwitchRow(
            title = "前書き・後書きを表示",
            checked = preferences.showPrefaceAfterword,
            onCheckedChange = onShowPrefaceAfterwordChanged,
            testTag = "reader_preface_switch"
        )
        SettingSwitchRow(
            title = "読書中は画面を消灯しない",
            checked = preferences.keepScreenOn,
            onCheckedChange = onKeepScreenOnChanged,
            testTag = "reader_keep_screen_switch"
        )

        Spacer(modifier = Modifier.height(12.dp))
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}

@Composable
private fun ReaderTocSheetContent(
    episodes: List<EpisodeEntity>,
    currentEpisodeNumber: Int,
    onSelectEpisode: (Int) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp)
    ) {
        Text(
            text = "${stringResource(R.string.reader_toc_title)}（全${episodes.size}話）",
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(bottom = 12.dp)
        )
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .height(420.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {
            items(episodes, key = { "${it.remoteId}_${it.episodeNumber}" }) { ep ->
                val isCurrent = ep.episodeNumber == currentEpisodeNumber
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (isCurrent) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelectEpisode(ep.episodeNumber) }
                        .testTag("reader_toc_item_${ep.episodeNumber}")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = "第${ep.episodeNumber}話",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isCurrent) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.width(62.dp)
                        )
                        Text(
                            text = ep.title,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (isCurrent) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}
