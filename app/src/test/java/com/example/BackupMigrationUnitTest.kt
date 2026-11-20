package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.EpisodeEntity
import com.example.data.local.NovelEntity
import com.example.data.network.NovelHttpClient
import com.example.data.preferences.AppThemeMode
import com.example.data.preferences.ReaderFontStyle
import com.example.data.preferences.ReaderPreferences
import com.example.data.repository.NovelRepository
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BackupMigrationUnitTest {

    private lateinit var sourceDb: AppDatabase
    private lateinit var targetDb: AppDatabase
    private lateinit var sourceRepo: NovelRepository
    private lateinit var targetRepo: NovelRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        sourceDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        targetDb = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        sourceRepo = NovelRepository(sourceDb.novelDao(), NovelHttpClient())
        targetRepo = NovelRepository(targetDb.novelDao(), NovelHttpClient())
    }

    @After
    fun tearDown() {
        sourceDb.close()
        targetDb.close()
    }

    @Test
    fun roundTripFullBackupWithBodiesAndPreferences() = runTest {
        val novelId = sourceDb.novelDao().insertNovel(
            NovelEntity(
                siteType = "narou",
                siteWorkId = "n1234ab",
                url = "https://ncode.syosetu.com/n1234ab/",
                title = "テスト小説",
                author = "テスト作者",
                synopsis = "あらすじテスト",
                status = "reading",
                isFavorite = true,
                totalEpisodes = 2,
                readEpisodes = 1,
                downloadedEpisodes = 1,
                lastReadEpisodeNumber = 2,
                addedAt = 1000L,
                lastReadAt = 2000L,
                lastCheckedAt = 3000L
            )
        )
        sourceDb.novelDao().insertEpisodes(
            listOf(
                EpisodeEntity(
                    novelId = novelId,
                    episodeNumber = 1,
                    remoteId = "1",
                    chapterTitle = "第一章",
                    title = "第一話",
                    url = "https://ncode.syosetu.com/n1234ab/1/",
                    preface = "前書き",
                    body = "本文テストです。",
                    afterword = "後書き",
                    isDownloaded = true,
                    isRead = true,
                    scrollItemIndex = 0,
                    scrollItemOffset = 0,
                    downloadedAt = 1500L
                ),
                EpisodeEntity(
                    novelId = novelId,
                    episodeNumber = 2,
                    remoteId = "2",
                    chapterTitle = "第一章",
                    title = "第二話",
                    url = "https://ncode.syosetu.com/n1234ab/2/",
                    isDownloaded = false,
                    isRead = false,
                    scrollItemIndex = 4,
                    scrollItemOffset = 180
                )
            )
        )

        val customPrefs = ReaderPreferences(
            themeMode = AppThemeMode.DARK,
            fontStyle = ReaderFontStyle.GOTHIC,
            fontSizeSp = 20f,
            lineHeightMultiplier = 2.0f,
            horizontalPaddingDp = 26,
            showRuby = false,
            showPrefaceAfterword = false,
            keepScreenOn = true
        )

        val json = sourceRepo.exportBackupJson(
            preferences = customPrefs,
            includeDownloadedBodies = true
        )

        var restoredPrefs: ReaderPreferences? = null
        val summary = targetRepo.importBackupJson(json) { restoredPrefs = it }

        assertEquals(1, summary.restoredCount)
        assertEquals(0, summary.updatedCount)
        assertEquals(0, summary.failedCount)
        assertTrue(summary.restoredPreferences)
        assertEquals(customPrefs, restoredPrefs)

        val restoredNovel = targetDb.novelDao().getNovelBySiteAndWorkId("narou", "n1234ab")
        assertNotNull(restoredNovel)
        assertEquals("テスト小説", restoredNovel!!.title)
        assertEquals("reading", restoredNovel.status)
        assertTrue(restoredNovel.isFavorite)
        assertEquals(2, restoredNovel.lastReadEpisodeNumber)
        assertEquals(2, restoredNovel.totalEpisodes)
        assertEquals(1, restoredNovel.readEpisodes)
        assertEquals(1, restoredNovel.downloadedEpisodes)

        val episodes = targetDb.novelDao().getEpisodesForNovelOnce(restoredNovel.id)
        assertEquals(2, episodes.size)
        assertTrue(episodes[0].isDownloaded)
        assertTrue(episodes[0].isRead)
        assertEquals("本文テストです。", episodes[0].body)
        assertEquals("前書き", episodes[0].preface)
        assertEquals("後書き", episodes[0].afterword)

        assertFalse(episodes[1].isDownloaded)
        assertEquals(4, episodes[1].scrollItemIndex)
        assertEquals(180, episodes[1].scrollItemOffset)
    }

    @Test
    fun lightweightBackupMergePreservesExistingDownloadedBodies() = runTest {
        val srcId = sourceDb.novelDao().insertNovel(
            NovelEntity(
                siteType = "kakuyomu",
                siteWorkId = "99999",
                url = "https://kakuyomu.jp/works/99999",
                title = "統合テスト",
                author = "作者",
                status = "completed",
                lastReadEpisodeNumber = 1,
                lastReadAt = 5000L
            )
        )
        sourceDb.novelDao().insertEpisodes(
            listOf(
                EpisodeEntity(
                    novelId = srcId,
                    episodeNumber = 1,
                    remoteId = "ep1",
                    title = "第一話",
                    url = "https://kakuyomu.jp/works/99999/episodes/ep1",
                    body = "ソース本文",
                    isDownloaded = true,
                    isRead = true
                )
            )
        )

        val dstId = targetDb.novelDao().insertNovel(
            NovelEntity(
                siteType = "kakuyomu",
                siteWorkId = "99999",
                url = "https://kakuyomu.jp/works/99999",
                title = "統合テスト",
                author = "作者",
                status = "unread",
                lastReadEpisodeNumber = 0,
                lastReadAt = 1000L
            )
        )
        targetDb.novelDao().insertEpisodes(
            listOf(
                EpisodeEntity(
                    novelId = dstId,
                    episodeNumber = 1,
                    remoteId = "ep1",
                    title = "第一話",
                    url = "https://kakuyomu.jp/works/99999/episodes/ep1",
                    body = "既存端末の保存済み本文",
                    isDownloaded = true,
                    isRead = false
                )
            )
        )

        val lightweightJson = sourceRepo.exportBackupJson(includeDownloadedBodies = false)
        val summary = targetRepo.importBackupJson(lightweightJson)

        assertEquals(0, summary.restoredCount)
        assertEquals(1, summary.updatedCount)

        val mergedNovel = targetDb.novelDao().getNovelBySiteAndWorkId("kakuyomu", "99999")!!
        assertEquals("completed", mergedNovel.status)
        assertEquals(1, mergedNovel.readEpisodes)
        assertEquals(1, mergedNovel.downloadedEpisodes)

        val mergedEp = targetDb.novelDao().getEpisodesForNovelOnce(mergedNovel.id).single()
        assertTrue(mergedEp.isRead)
        assertTrue(mergedEp.isDownloaded)
        assertEquals("既存端末の保存済み本文", mergedEp.body)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsForeignAppBackupFile() = runTest {
        targetRepo.importBackupJson("""{"app":"OtherApp","novels":[]}""")
    }

    @Test
    fun foldersAndAssignmentsRoundTripInBackup() = runTest {
        val fantasyId = sourceRepo.createFolder("異世界ファンタジー")
        sourceRepo.createFolder("空フォルダ")

        val novelId = sourceDb.novelDao().insertNovel(
            NovelEntity(
                siteType = "narou",
                siteWorkId = "n5555zz",
                url = "https://ncode.syosetu.com/n5555zz/",
                title = "フォルダ付き作品",
                author = "作者A",
                folderId = fantasyId
            )
        )
        sourceDb.novelDao().insertEpisodes(
            listOf(
                EpisodeEntity(
                    novelId = novelId,
                    episodeNumber = 1,
                    remoteId = "1",
                    title = "第一話",
                    url = "https://ncode.syosetu.com/n5555zz/1/",
                    body = "本文",
                    isDownloaded = true
                )
            )
        )

        val json = sourceRepo.exportBackupJson(includeDownloadedBodies = true)
        val summary = targetRepo.importBackupJson(json)

        assertEquals(1, summary.restoredCount)
        val restoredFolders = targetDb.novelDao().getAllFoldersOnce()
        assertEquals(listOf("異世界ファンタジー", "空フォルダ"), restoredFolders.map { it.name })

        val restoredNovel = targetDb.novelDao().getNovelBySiteAndWorkId("narou", "n5555zz")
        assertNotNull(restoredNovel)
        val expectedFolderId = restoredFolders.first { it.name == "異世界ファンタジー" }.id
        assertEquals(expectedFolderId, restoredNovel!!.folderId)
    }

    @Test
    fun deletingFolderKeepsNovelsAsUnassigned() = runTest {
        val folderId = sourceRepo.createFolder("一時フォルダ")
        val novelId = sourceDb.novelDao().insertNovel(
            NovelEntity(
                siteType = "hameln",
                siteWorkId = "77777",
                url = "https://syosetu.org/novel/77777/",
                title = "消えない作品",
                author = "作者B",
                folderId = folderId
            )
        )

        sourceRepo.deleteFolder(folderId)

        val remainingNovel = sourceDb.novelDao().getNovelById(novelId)
        assertNotNull(remainingNovel)
        assertEquals(null, remainingNovel!!.folderId)
        assertTrue(sourceDb.novelDao().getAllFoldersOnce().isEmpty())
    }
}
