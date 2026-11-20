package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "novels",
    foreignKeys = [
        ForeignKey(
            entity = FolderEntity::class,
            parentColumns = ["id"],
            childColumns = ["folderId"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [
        Index(value = ["siteType", "siteWorkId"], unique = true),
        Index(value = ["folderId"])
    ]
)
data class NovelEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val siteType: String,
    val siteWorkId: String,
    val url: String,
    val title: String,
    val author: String,
    val synopsis: String = "",
    val status: String = "unread", // unread, reading, completed
    val isFavorite: Boolean = false,
    val totalEpisodes: Int = 0,
    val readEpisodes: Int = 0,
    val downloadedEpisodes: Int = 0,
    val lastReadEpisodeNumber: Int = 0, // 0 means not started yet
    val hasNewUpdates: Boolean = false,
    val isShortStory: Boolean = false,
    val addedAt: Long = System.currentTimeMillis(),
    val lastReadAt: Long = 0L,
    val lastCheckedAt: Long = System.currentTimeMillis(),
    val folderId: Long? = null
)
