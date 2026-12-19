package com.example.data.notification

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import com.example.MainActivity
import com.example.R
import java.util.UUID

object DownloadNotificationHelper {
    const val CHANNEL_ID = "novel_download_channel"
    const val NOTIFICATION_ID_PROGRESS = 2002
    const val NOTIFICATION_ID_RESULT = 2003

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return

        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.notification_channel_download_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = context.getString(R.string.notification_channel_download_description)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    fun buildProgressNotification(
        context: Context,
        workId: UUID,
        novelId: Long,
        novelTitle: String,
        completedCount: Int,
        totalTargetCount: Int,
        currentEpisodeTitle: String = "",
        queuedNovelsCount: Int = 0
    ): Notification {
        ensureChannel(context)

        val openPendingIntent = createOpenNovelPendingIntent(
            context = context,
            novelId = novelId,
            requestCode = NOTIFICATION_ID_PROGRESS
        )

        val cancelPendingIntent = runCatching {
            WorkManager.getInstance(context).createCancelPendingIntent(workId)
        }.getOrNull()

        val queueSuffix = if (queuedNovelsCount > 0) "・待機${queuedNovelsCount}作品" else ""
        val title = if (totalTargetCount > 0) {
            "オフライン保存中（$completedCount/${totalTargetCount}話$queueSuffix）"
        } else {
            "オフライン保存を準備中…"
        }
        val contentText = buildString {
            append(novelTitle)
            if (currentEpisodeTitle.isNotBlank()) {
                append("：")
                append(currentEpisodeTitle)
            }
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_book)
            .setContentTitle(title)
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(openPendingIntent)

        if (totalTargetCount > 0) {
            builder.setProgress(totalTargetCount, completedCount.coerceIn(0, totalTargetCount), false)
        } else {
            builder.setProgress(0, 0, true)
        }

        if (cancelPendingIntent != null) {
            builder.addAction(0, "停止", cancelPendingIntent)
        }

        return builder.build()
    }

    fun createForegroundInfo(
        context: Context,
        workId: UUID,
        novelId: Long,
        novelTitle: String,
        completedCount: Int,
        totalTargetCount: Int,
        currentEpisodeTitle: String = "",
        queuedNovelsCount: Int = 0
    ): ForegroundInfo {
        val notification = buildProgressNotification(
            context = context,
            workId = workId,
            novelId = novelId,
            novelTitle = novelTitle,
            completedCount = completedCount,
            totalTargetCount = totalTargetCount,
            currentEpisodeTitle = currentEpisodeTitle,
            queuedNovelsCount = queuedNovelsCount
        )
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                NOTIFICATION_ID_PROGRESS,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(NOTIFICATION_ID_PROGRESS, notification)
        }
    }

    @SuppressLint("MissingPermission")
    fun showResultNotification(
        context: Context,
        novelId: Long,
        novelTitle: String,
        title: String,
        message: String
    ): Boolean {
        if (!UpdateNotificationHelper.hasNotificationPermission(context)) return false
        ensureChannel(context)

        val openPendingIntent = createOpenNovelPendingIntent(
            context = context,
            novelId = novelId,
            requestCode = NOTIFICATION_ID_RESULT + (novelId % 1000).toInt()
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_book)
            .setContentTitle(title)
            .setContentText("$novelTitle：$message")
            .setStyle(NotificationCompat.BigTextStyle().bigText("『$novelTitle』\n$message"))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(openPendingIntent)
            .build()

        return runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID_RESULT, notification)
            true
        }.getOrDefault(false)
    }

    private fun createOpenNovelPendingIntent(
        context: Context,
        novelId: Long,
        requestCode: Int
    ): PendingIntent {
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (novelId > 0L) {
                putExtra(UpdateNotificationHelper.EXTRA_NOTIFICATION_NOVEL_ID, novelId)
            } else {
                putExtra(UpdateNotificationHelper.EXTRA_OPEN_LIBRARY_FROM_NOTIFICATION, true)
            }
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getActivity(context, requestCode, launchIntent, flags)
    }
}
