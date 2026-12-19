package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Downloading
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.SiteType
import com.example.data.preferences.AppThemeMode
import com.example.data.repository.DownloadProgress
import com.example.ui.theme.DarkAccent
import com.example.ui.theme.DarkBackground
import com.example.ui.theme.DarkInk
import com.example.ui.theme.KinariAccent
import com.example.ui.theme.KinariBackground
import com.example.ui.theme.KinariInk
import com.example.ui.theme.SiteHamelnDark
import com.example.ui.theme.SiteHamelnLight
import com.example.ui.theme.SiteKakuyomuDark
import com.example.ui.theme.SiteKakuyomuLight
import com.example.ui.theme.SiteNarouDark
import com.example.ui.theme.SiteNarouLight
import com.example.ui.theme.WhiteAccent
import com.example.ui.theme.WhiteBackground
import com.example.ui.theme.WhiteInk

@Composable
fun siteAccentColor(siteType: SiteType): Color {
    val isDarkSurface = MaterialTheme.colorScheme.background.luminance() < 0.5f
    return when (siteType) {
        SiteType.NAROU -> if (isDarkSurface) SiteNarouDark else SiteNarouLight
        SiteType.HAMELN -> if (isDarkSurface) SiteHamelnDark else SiteHamelnLight
        SiteType.KAKUYOMU -> if (isDarkSurface) SiteKakuyomuDark else SiteKakuyomuLight
    }
}

@Composable
fun SiteBadge(
    siteType: SiteType,
    modifier: Modifier = Modifier
) {
    val accent = siteAccentColor(siteType)
    Surface(
        modifier = modifier,
        color = accent.copy(alpha = 0.14f),
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(0.5.dp, accent.copy(alpha = 0.35f))
    ) {
        Text(
            text = siteType.shortLabel,
            style = MaterialTheme.typography.labelSmall,
            color = accent,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
fun DownloadProgressBanner(
    progress: DownloadProgress,
    onCancel: () -> Unit,
    onDismissError: () -> Unit,
    onRetry: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val hasError = progress.errorMessage != null
    val isPartial = hasError && progress.completedCount > 0 && progress.skippedCount > 0
    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("download_progress_banner"),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (hasError) {
                MaterialTheme.colorScheme.errorContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            }
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = if (hasError) Icons.Rounded.ErrorOutline else Icons.Rounded.Downloading,
                    contentDescription = null,
                    tint = if (hasError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    val queueSuffix = if (!hasError && progress.queuedNovelsCount > 0) {
                        "・待機${progress.queuedNovelsCount}作品"
                    } else {
                        ""
                    }
                    Text(
                        text = when {
                            isPartial -> "一部エピソードの保存が完了しました（${progress.completedCount}/${progress.totalTargetCount}話）"
                            hasError -> "保存を中断しました（${progress.completedCount}/${progress.totalTargetCount}話）"
                            else -> "オフライン保存中（${progress.completedCount}/${progress.totalTargetCount}話$queueSuffix）"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = if (hasError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = progress.errorMessage ?: progress.currentEpisodeTitle.ifBlank { progress.novelTitle },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (hasError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (hasError) {
                    if (onRetry != null) {
                        TextButton(
                            onClick = onRetry,
                            modifier = Modifier.testTag("retry_download_button")
                        ) {
                            Text("再開")
                        }
                    }
                    IconButton(
                        onClick = onDismissError,
                        modifier = Modifier.testTag("dismiss_download_error_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "閉じる",
                            tint = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                } else {
                    TextButton(
                        onClick = onCancel,
                        modifier = Modifier.testTag("cancel_download_button")
                    ) {
                        Text("停止")
                    }
                }
            }
            if (!hasError && progress.totalTargetCount > 0) {
                Spacer(modifier = Modifier.height(8.dp))
                val processedCount = progress.completedCount + progress.skippedCount
                val fraction = (processedCount.toFloat() / progress.totalTargetCount.toFloat())
                    .coerceIn(0f, 1f)
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(CircleShape),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.outlineVariant
                )
            }
        }
    }
}

@Composable
fun ThemePreviewChip(
    mode: AppThemeMode,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val (bg, ink, accent) = when (mode) {
        AppThemeMode.KINARI -> Triple(KinariBackground, KinariInk, KinariAccent)
        AppThemeMode.WHITE -> Triple(WhiteBackground, WhiteInk, WhiteAccent)
        AppThemeMode.DARK -> Triple(DarkBackground, DarkInk, DarkAccent)
    }

    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .testTag("theme_option_${mode.id}"),
        shape = RoundedCornerShape(14.dp),
        color = bg,
        border = BorderStroke(
            width = if (selected) 2.dp else 1.dp,
            color = if (selected) accent else MaterialTheme.colorScheme.outline
        ),
        tonalElevation = if (selected) 2.dp else 0.dp
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .width(6.dp)
                        .height(16.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(accent)
                )
                if (selected) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = "選択中",
                        tint = accent,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            // Miniature paper text lines
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.85f)
                    .height(3.dp)
                    .clip(CircleShape)
                    .background(ink.copy(alpha = 0.65f))
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.65f)
                    .height(3.dp)
                    .clip(CircleShape)
                    .background(ink.copy(alpha = 0.35f))
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = mode.label,
                style = MaterialTheme.typography.labelMedium,
                color = ink,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
            )
        }
    }
}
