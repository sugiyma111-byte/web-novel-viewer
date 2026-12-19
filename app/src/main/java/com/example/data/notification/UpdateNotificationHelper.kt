package com.example.data.notification

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.repository.UpdatedNovelInfo

object UpdateNotificationHelper {
    const val CHANNEL_ID = "novel_updates_channel"
    const val NOTIFICATION_ID_UPDATES = 2001
    const val EXTRA_NOTIFICATION_NOVEL_ID = "extra_notification_novel_id"
    const val EXTRA_OPEN_LIBRARY_FROM_NOTIFICATION = "extra_open_library_from_notification"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        val existing = manager.getNotificationChannel(CHANNEL_ID)
        if (existing != null) return

        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.notification_channel_updates_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = context.getString(R.string.notification_channel_updates_description)
        }
        manager.createNotificationChannel(channel)
    }

    fun hasNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission")
    fun showUpdatesNotification(
        context: Context,
        updatedNovels: List<UpdatedNovelInfo>
    ): Boolean {
        if (updatedNovels.isEmpty()) return false
        if (!hasNotificationPermission(context)) return false

        ensureChannel(context)

        val totalNewEpisodes = updatedNovels.sumOf { it.newEpisodesAdded }
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (updatedNovels.size == 1) {
                putExtra(EXTRA_NOTIFICATION_NOVEL_ID, updatedNovels.first().novelId)
            } else {
                putExtra(EXTRA_OPEN_LIBRARY_FROM_NOTIFICATION, true)
            }
        }

        val pendingIntentFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pendingIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID_UPDATES,
            launchIntent,
            pendingIntentFlags
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_book)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)

        if (updatedNovels.size == 1) {
            val novel = updatedNovels.first()
            builder
                .setContentTitle("新着エピソード（+${novel.newEpisodesAdded}話）")
                .setContentText("『${novel.title}』に新しい話が追加されました")
                .setStyle(
                    NotificationCompat.BigTextStyle()
                        .bigText("『${novel.title}』に新着 ${novel.newEpisodesAdded}話 が公開されました（全${novel.totalEpisodes}話）。タップして詳細を開きます。")
                )
        } else {
            val inboxStyle = NotificationCompat.InboxStyle()
                .setBigContentTitle("${updatedNovels.size}作品に新着エピソード（計+${totalNewEpisodes}話）")
            updatedNovels.take(5).forEach { novel ->
                inboxStyle.addLine("『${novel.title}』 +${novel.newEpisodesAdded}話")
            }
            if (updatedNovels.size > 5) {
                inboxStyle.setSummaryText("ほか ${updatedNovels.size - 5} 作品")
            }
            val firstTitle = updatedNovels.first().title
            builder
                .setContentTitle("${updatedNovels.size}作品に新着エピソード（計+${totalNewEpisodes}話）")
                .setContentText("『$firstTitle』ほか ${updatedNovels.size - 1}作品が更新されました")
                .setStyle(inboxStyle)
        }

        return runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID_UPDATES, builder.build())
            true
        }.getOrDefault(false)
    }
}
