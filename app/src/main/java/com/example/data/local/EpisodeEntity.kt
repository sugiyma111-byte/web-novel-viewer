package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "episodes",
    foreignKeys = [
        ForeignKey(
            entity = NovelEntity::class,
            parentColumns = ["id"],
            childColumns = ["novelId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["novelId"]),
        Index(value = ["novelId", "episodeNumber"], unique = true)
    ]
)
data class EpisodeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val novelId: Long,
    val episodeNumber: Int, // 1-based sequential order
    val remoteId: String, // e.g., "1", "1681670042874923..."
    val chapterTitle: String = "",
    val title: String,
    val url: String,
    val publishedAt: String = "",
    val preface: String = "",
    val body: String = "",
    val afterword: String = "",
    val isDownloaded: Boolean = false,
    val isRead: Boolean = false,
    val scrollItemIndex: Int = 0,
    val scrollItemOffset: Int = 0,
    val downloadedAt: Long = 0L
)
