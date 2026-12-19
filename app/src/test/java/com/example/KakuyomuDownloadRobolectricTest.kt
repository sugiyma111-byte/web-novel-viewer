package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.network.NovelHttpClient
import com.example.data.network.NovelHttpException
import com.example.data.repository.NovelRepository
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class KakuyomuDownloadRobolectricTest {

    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun recoversFromRateLimitAndContinuesPastLockedEpisode() = runBlocking {
        var ep2Attempts = 0
        val fakeClient = object : NovelHttpClient() {
            override suspend fun fetchHtml(url: String, referer: String?): String {
                return when {
                    url == "https://kakuyomu.jp/works/777001" -> buildKakuyomuWorkHtml(
                        workId = "777001",
                        episodes = listOf(
                            "1001" to "第一話",
                            "1002" to "第二話",
                            "1003" to "第三話（限定）",
                            "1004" to "第四話"
                        )
                    )
                    url.endsWith("/episodes/1001") -> episodeHtml("第一話", "第一話の本文です。")
                    url.endsWith("/episodes/1002") -> {
                        ep2Attempts++
                        if (ep2Attempts == 1) {
                            throw NovelHttpException(429, "アクセスが集中しています（429）", retryAfterMs = 1000L)
                        }
                        episodeHtml("第二話", "429から回復した本文です。")
                    }
                    url.endsWith("/episodes/1003") ->
                        "<html><body><div class='Paywall'>サポーター限定エピソードです</div></body></html>"
                    url.endsWith("/episodes/1004") -> episodeHtml("第四話", "第四話の本文です。")
                    else -> throw NovelHttpException(404, "Not found")
                }
            }
        }

        val repository = NovelRepository(db.novelDao(), fakeClient)
        val added = repository.addOrRefreshNovelFromUrl("https://kakuyomu.jp/works/777001")
        assertEquals(4, added.episodeCount)

        val keptBanner = repository.downloadMissingEpisodesForSingleNovel(
            novelId = added.novelId,
            delayProvider = { /* no real sleep in test */ }
        )

        assertTrue(keptBanner)
        val episodes = db.novelDao().getEpisodesForNovelOnce(added.novelId)
        assertEquals(4, episodes.size)
        assertTrue(episodes[0].isDownloaded)
        assertTrue(episodes[1].isDownloaded)
        assertEquals("429から回復した本文です。", episodes[1].body)
        assertEquals(false, episodes[2].isDownloaded)
        assertTrue(episodes[3].isDownloaded)

        val progress = repository.downloadProgress.value
        assertNotNull(progress)
        assertEquals(3, progress!!.completedCount)
        assertEquals(1, progress.skippedCount)
        val errorMsg = progress.errorMessage
        assertNotNull(errorMsg)
        assertTrue(errorMsg!!.contains("3話を保存"))
        assertTrue(errorMsg.contains("1話"))
    }

    @Test
    fun tocRefreshRemovesDeletedEpisodeAndPreservesReorderedDownloadedBody() = runBlocking {
        var refreshStage = 1
        val fakeClient = object : NovelHttpClient() {
            override suspend fun fetchHtml(url: String, referer: String?): String {
                return when {
                    url == "https://kakuyomu.jp/works/777002" && refreshStage == 1 -> buildKakuyomuWorkHtml(
                        workId = "777002",
                        episodes = listOf(
                            "2001" to "旧第一話",
                            "2002" to "旧第二話",
                            "2003" to "削除予定話"
                        )
                    )
                    url == "https://kakuyomu.jp/works/777002" && refreshStage == 2 -> buildKakuyomuWorkHtml(
                        workId = "777002",
                        episodes = listOf(
                            "2000" to "新プロローグ",
                            "2002" to "旧第二話（改題）"
                        )
                    )
                    url.endsWith("/episodes/2002") -> episodeHtml("旧第二話", "保存済みの大切な本文")
                    else -> episodeHtml("話", "本文")
                }
            }
        }

        val repository = NovelRepository(db.novelDao(), fakeClient)
        val initial = repository.addOrRefreshNovelFromUrl("https://kakuyomu.jp/works/777002")
        repository.downloadSingleEpisode(initial.novelId, 2)
        repository.saveReadingPosition(initial.novelId, 2, itemIndex = 5, itemOffset = 12, markAsRead = true)

        // Author adds a prologue before ep 2002 and deletes ep 2001 & ep 2003
        refreshStage = 2
        val refreshed = repository.addOrRefreshNovelFromUrl("https://kakuyomu.jp/works/777002")
        assertEquals(2, refreshed.episodeCount)
        assertEquals(1, refreshed.newEpisodesAdded)

        val episodes = db.novelDao().getEpisodesForNovelOnce(initial.novelId)
        assertEquals(2, episodes.size)
        assertEquals("2000", episodes[0].remoteId)
        assertEquals(false, episodes[0].isDownloaded)

        assertEquals("2002", episodes[1].remoteId)
        assertEquals(2, episodes[1].episodeNumber)
        assertTrue(episodes[1].isDownloaded)
        assertEquals("保存済みの大切な本文", episodes[1].body)
        assertTrue(episodes[1].isRead)
        assertEquals(5, episodes[1].scrollItemIndex)
    }

    private fun buildKakuyomuWorkHtml(
        workId: String,
        episodes: List<Pair<String, String>>
    ): String {
        val refs = episodes.joinToString(",") { (id, _) -> """{"__ref":"Episode:$id"}""" }
        val epEntries = episodes.joinToString(",") { (id, title) ->
            """"Episode:$id":{"id":"$id","title":"$title","publishedAt":"2026-01-01T00:00:00Z"}"""
        }
        val json = """
            {
              "props": {
                "pageProps": {
                  "__APOLLO_STATE__": {
                    "User:1": {"activityName": "作者A"},
                    "Work:$workId": {
                      "id": "$workId",
                      "title": "テスト作品",
                      "author": {"__ref": "User:1"},
                      "tableOfContentsV2": [{"__ref": "TableOfContentsChapter:1"}]
                    },
                    "TableOfContentsChapter:1": {
                      "episodeUnions": [$refs]
                    },
                    $epEntries
                  }
                }
              }
            }
        """.trimIndent()
        return """<html><body><script id="__NEXT_DATA__" type="application/json">$json</script></body></html>"""
    }

    private fun episodeHtml(title: String, body: String): String =
        """<html><body><header><h1>$title</h1></header><div class="widget-episodeBody"><p>$body</p></div></body></html>"""
}
