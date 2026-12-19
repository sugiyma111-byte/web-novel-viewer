package com.example

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.download.NovelDownloadScheduler
import com.example.data.local.AppDatabase
import com.example.data.network.NovelHttpClient
import com.example.data.network.NovelHttpException
import com.example.data.notification.DownloadNotificationHelper
import com.example.data.repository.DownloadProgress
import com.example.data.repository.NovelRepository
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BackgroundDownloadRobolectricTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun repositoryDelegatesDownloadsAndCancellationToBackgroundScheduler() = runBlocking {
        val enqueuedIds = mutableListOf<Long>()
        val cancelledForNovel = mutableListOf<Long>()
        var cancelledAllCount = 0

        val fakeScheduler = object : NovelDownloadScheduler {
            override fun enqueueDownload(novelId: Long): Boolean {
                enqueuedIds.add(novelId)
                return true
            }

            override fun cancelAllDownloads() {
                cancelledAllCount++
            }

            override fun cancelDownloadForNovel(novelId: Long) {
                cancelledForNovel.add(novelId)
            }

            override fun getQueuedNovelsCount(): Int = (enqueuedIds.size - 1).coerceAtLeast(0)
        }

        val fakeClient = object : NovelHttpClient() {
            override suspend fun fetchHtml(url: String, referer: String?): String {
                return """
                    <html><body><script id="__NEXT_DATA__" type="application/json">
                    {
                      "props": {"pageProps": {"__APOLLO_STATE__": {
                        "User:1": {"activityName": "作者"},
                        "Work:555001": {
                          "id": "555001",
                          "title": "バックグラウンド検証作品",
                          "author": {"__ref": "User:1"},
                          "tableOfContentsV2": [{"__ref": "TableOfContentsChapter:1"}]
                        },
                        "TableOfContentsChapter:1": {"episodeUnions": [{"__ref": "Episode:1"}, {"__ref": "Episode:2"}]},
                        "Episode:1": {"id": "1", "title": "第一話", "publishedAt": "2026-01-01"},
                        "Episode:2": {"id": "2", "title": "第二話", "publishedAt": "2026-01-02"}
                      }}}
                    }
                    </script></body></html>
                """.trimIndent()
            }
        }

        val repository = NovelRepository(db.novelDao(), fakeClient, fakeScheduler)
        val added = repository.addOrRefreshNovelFromUrl("https://kakuyomu.jp/works/555001")

        repository.startDownloadMissingEpisodes(added.novelId)
        assertEquals(listOf(added.novelId), enqueuedIds)

        repository.cancelDownload()
        assertEquals(1, cancelledAllCount)
        assertNull(repository.downloadProgress.value)

        repository.deleteNovel(added.novelId)
        assertEquals(listOf(added.novelId), cancelledForNovel)
    }

    @Test
    fun emitsLiveProgressUpdatesForForegroundNotificationSync() = runBlocking {
        val fakeClient = object : NovelHttpClient() {
            override suspend fun fetchHtml(url: String, referer: String?): String {
                return when {
                    url == "https://kakuyomu.jp/works/555002" -> """
                        <html><body><script id="__NEXT_DATA__" type="application/json">
                        {
                          "props": {"pageProps": {"__APOLLO_STATE__": {
                            "User:1": {"activityName": "作者"},
                            "Work:555002": {
                              "id": "555002",
                              "title": "進捗同期テスト",
                              "author": {"__ref": "User:1"},
                              "tableOfContentsV2": [{"__ref": "TableOfContentsChapter:1"}]
                            },
                            "TableOfContentsChapter:1": {"episodeUnions": [{"__ref": "Episode:1"}, {"__ref": "Episode:2"}]},
                            "Episode:1": {"id": "1", "title": "第一話", "publishedAt": "2026-01-01"},
                            "Episode:2": {"id": "2", "title": "第二話", "publishedAt": "2026-01-02"}
                          }}}
                        }
                        </script></body></html>
                    """.trimIndent()
                    url.endsWith("/episodes/1") -> "<html><body><div class='widget-episodeBody'><p>本文1</p></div></body></html>"
                    url.endsWith("/episodes/2") -> "<html><body><div class='widget-episodeBody'><p>本文2</p></div></body></html>"
                    else -> throw NovelHttpException(404, "Not found")
                }
            }
        }

        val repository = NovelRepository(db.novelDao(), fakeClient)
        val added = repository.addOrRefreshNovelFromUrl("https://kakuyomu.jp/works/555002")

        val progressEvents = mutableListOf<DownloadProgress>()
        val keptBanner = repository.downloadMissingEpisodesForSingleNovel(
            novelId = added.novelId,
            delayProvider = {},
            onProgressUpdate = { progressEvents.add(it) }
        )

        assertEquals(false, keptBanner)
        assertTrue(progressEvents.any { it.completedCount == 1 && it.totalTargetCount == 2 })
        assertTrue(progressEvents.any { it.completedCount == 2 && it.totalTargetCount == 2 })
        assertNull(repository.downloadProgress.value)
    }

    @Test
    fun buildsDataSyncForegroundInfoWithProgressNotification() {
        val info = DownloadNotificationHelper.createForegroundInfo(
            context = context,
            workId = UUID.randomUUID(),
            novelId = 42L,
            novelTitle = "長編カクヨム作品",
            completedCount = 15,
            totalTargetCount = 100,
            currentEpisodeTitle = "第16話",
            queuedNovelsCount = 1
        )

        assertEquals(DownloadNotificationHelper.NOTIFICATION_ID_PROGRESS, info.notificationId)
        assertNotNull(info.notification)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC, info.foregroundServiceType)
        }
    }
}
