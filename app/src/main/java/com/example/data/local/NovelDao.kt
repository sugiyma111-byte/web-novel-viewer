package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface NovelDao {
    @Query("SELECT * FROM novels ORDER BY CASE WHEN lastReadAt > 0 THEN lastReadAt ELSE addedAt END DESC")
    fun observeAllNovels(): Flow<List<NovelEntity>>

    @Query("SELECT * FROM novels ORDER BY addedAt DESC")
    suspend fun getAllNovelsOnce(): List<NovelEntity>

    @Query("SELECT * FROM novels WHERE id = :novelId LIMIT 1")
    fun observeNovelById(novelId: Long): Flow<NovelEntity?>

    @Query("SELECT * FROM novels WHERE id = :novelId LIMIT 1")
    suspend fun getNovelById(novelId: Long): NovelEntity?

    @Query("SELECT * FROM novels WHERE siteType = :siteType AND siteWorkId = :siteWorkId LIMIT 1")
    suspend fun getNovelBySiteAndWorkId(siteType: String, siteWorkId: String): NovelEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertNovel(novel: NovelEntity): Long

    @Update
    suspend fun updateNovel(novel: NovelEntity)

    @Query("DELETE FROM novels WHERE id = :novelId")
    suspend fun deleteNovelById(novelId: Long)

    @Query("UPDATE novels SET isFavorite = :isFavorite WHERE id = :novelId")
    suspend fun setFavorite(novelId: Long, isFavorite: Boolean)

    @Query("UPDATE novels SET status = :status WHERE id = :novelId")
    suspend fun setStatus(novelId: Long, status: String)

    @Query("UPDATE novels SET hasNewUpdates = :hasNewUpdates WHERE id = :novelId")
    suspend fun setHasNewUpdates(novelId: Long, hasNewUpdates: Boolean)

    // Episodes
    @Query("SELECT * FROM episodes WHERE novelId = :novelId ORDER BY episodeNumber ASC")
    fun observeEpisodesForNovel(novelId: Long): Flow<List<EpisodeEntity>>

    @Query("SELECT * FROM episodes WHERE novelId = :novelId ORDER BY episodeNumber ASC")
    suspend fun getEpisodesForNovelOnce(novelId: Long): List<EpisodeEntity>

    @Query("SELECT * FROM episodes WHERE novelId = :novelId AND episodeNumber = :episodeNumber LIMIT 1")
    fun observeEpisode(novelId: Long, episodeNumber: Int): Flow<EpisodeEntity?>

    @Query("SELECT * FROM episodes WHERE novelId = :novelId AND episodeNumber = :episodeNumber LIMIT 1")
    suspend fun getEpisode(novelId: Long, episodeNumber: Int): EpisodeEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEpisodes(episodes: List<EpisodeEntity>)

    @Query("DELETE FROM episodes WHERE novelId = :novelId")
    suspend fun deleteEpisodesForNovel(novelId: Long)

    @Transaction
    suspend fun replaceEpisodesForNovel(novelId: Long, episodes: List<EpisodeEntity>) {
        deleteEpisodesForNovel(novelId)
        if (episodes.isNotEmpty()) {
            insertEpisodes(episodes)
        }
    }

    @Update
    suspend fun updateEpisode(episode: EpisodeEntity)

    @Query(
        """
        UPDATE episodes
        SET preface = :preface, body = :body, afterword = :afterword,
            isDownloaded = 1, downloadedAt = :downloadedAt
        WHERE novelId = :novelId AND episodeNumber = :episodeNumber
        """
    )
    suspend fun saveEpisodeContent(
        novelId: Long,
        episodeNumber: Int,
        preface: String,
        body: String,
        afterword: String,
        downloadedAt: Long
    )

    @Query(
        """
        UPDATE episodes
        SET scrollItemIndex = :itemIndex, scrollItemOffset = :itemOffset
        WHERE novelId = :novelId AND episodeNumber = :episodeNumber
        """
    )
    suspend fun saveScrollPosition(
        novelId: Long,
        episodeNumber: Int,
        itemIndex: Int,
        itemOffset: Int
    )

    @Query(
        """
        UPDATE episodes
        SET isRead = :isRead
        WHERE novelId = :novelId AND episodeNumber = :episodeNumber
        """
    )
    suspend fun setEpisodeRead(novelId: Long, episodeNumber: Int, isRead: Boolean)

    @Query("SELECT COUNT(*) FROM episodes WHERE novelId = :novelId")
    suspend fun countEpisodes(novelId: Long): Int

    @Query("SELECT COUNT(*) FROM episodes WHERE novelId = :novelId AND isRead = 1")
    suspend fun countReadEpisodes(novelId: Long): Int

    @Query("SELECT COUNT(*) FROM episodes WHERE novelId = :novelId AND isDownloaded = 1")
    suspend fun countDownloadedEpisodes(novelId: Long): Int

    @Query(
        """
        UPDATE novels
        SET totalEpisodes = :total, readEpisodes = :readCount, downloadedEpisodes = :downloadedCount
        WHERE id = :novelId
        """
    )
    suspend fun updateNovelCounts(
        novelId: Long,
        total: Int,
        readCount: Int,
        downloadedCount: Int
    )

    @Query(
        """
        UPDATE novels
        SET lastReadEpisodeNumber = :episodeNumber, lastReadAt = :timestamp,
            status = CASE WHEN status = 'unread' THEN 'reading' ELSE status END
        WHERE id = :novelId
        """
    )
    suspend fun markLastRead(novelId: Long, episodeNumber: Int, timestamp: Long)

    @Query("SELECT COUNT(*) FROM episodes WHERE isDownloaded = 1")
    fun observeTotalDownloadedEpisodes(): Flow<Int>

    @Query(
        """
        UPDATE episodes
        SET preface = '', body = '', afterword = '', isDownloaded = 0, downloadedAt = 0
        """
    )
    suspend fun clearAllDownloadedBodies()

    @Query("UPDATE novels SET downloadedEpisodes = 0")
    suspend fun resetAllDownloadedCounts()

    // Folders
    @Query("SELECT * FROM folders ORDER BY sortOrder ASC, createdAt ASC")
    fun observeAllFolders(): Flow<List<FolderEntity>>

    @Query("SELECT * FROM folders ORDER BY sortOrder ASC, createdAt ASC")
    suspend fun getAllFoldersOnce(): List<FolderEntity>

    @Query("SELECT * FROM folders WHERE name = :name LIMIT 1")
    suspend fun getFolderByName(name: String): FolderEntity?

    @Query("SELECT COALESCE(MAX(sortOrder), -1) + 1 FROM folders")
    suspend fun getNextFolderSortOrder(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertFolder(folder: FolderEntity): Long

    @Query("UPDATE folders SET name = :newName WHERE id = :folderId")
    suspend fun renameFolder(folderId: Long, newName: String)

    @Query("UPDATE novels SET folderId = NULL WHERE folderId = :folderId")
    suspend fun clearFolderFromNovels(folderId: Long)

    @Query("DELETE FROM folders WHERE id = :folderId")
    suspend fun deleteFolderById(folderId: Long)

    @Query("UPDATE novels SET folderId = :folderId WHERE id = :novelId")
    suspend fun setNovelFolder(novelId: Long, folderId: Long?)
}
