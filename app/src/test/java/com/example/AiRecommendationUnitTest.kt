package com.example

import com.example.data.ai.AiLlmClient
import com.example.data.ai.AiSettingsRepository
import com.example.data.ai.NarouOfficialApiClient
import com.example.data.ai.RecommendationFolderScope
import com.example.data.ai.RecommendationItem
import com.example.data.ai.RecommendationRepository
import com.example.data.ai.RecommendationResult
import com.example.data.local.NovelEntity
import com.example.data.model.ReadingStatus
import com.example.data.model.SiteType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

@RunWith(RobolectricTestRunner::class)
class AiRecommendationUnitTest {

    @Test
    fun narouApiParser_skipsMetadataAndParsesWorks() {
        val sampleJson = """
            [
              {"allcount": 2},
              {
                "title": "星屑の領地経営記",
                "ncode": "N1234AB",
                "writer": "テスト作者A",
                "story": "辺境の領主が魔法と科学で街を発展させる物語。",
                "keyword": "異世界 領地経営 内政",
                "general_all_no": 120,
                "end": 0,
                "noveltype": 1,
                "global_point": 54000
              },
              {
                "title": "雨夜の短編",
                "ncode": "n9999zz",
                "writer": "テスト作者B",
                "story": "静かな夜の一話完結。",
                "keyword": "短編 シリアス",
                "general_all_no": 1,
                "end": 1,
                "noveltype": 2,
                "global_point": 1200
              }
            ]
        """.trimIndent()

        val works = NarouOfficialApiClient.parseApiResponse(sampleJson)
        assertEquals(2, works.size)

        assertEquals("n1234ab", works[0].normalizedNcode)
        assertEquals("https://ncode.syosetu.com/n1234ab/", works[0].workUrl)
        assertTrue(works[0].isCompleted)
        assertFalse(works[0].isShortStory)
        assertEquals(120, works[0].episodeCount)

        assertEquals("n9999zz", works[1].normalizedNcode)
        assertTrue(works[1].isShortStory)
        assertTrue(works[1].isCompleted)
    }

    @Test
    fun narouApiClient_decodesBothGzipAndPlainBytes() {
        val original = """[{"allcount":0}]"""
        assertEquals(original, NarouOfficialApiClient.decodePossibleGzip(original.toByteArray(Charsets.UTF_8)))

        val baos = ByteArrayOutputStream()
        GZIPOutputStream(baos).use { it.write(original.toByteArray(Charsets.UTF_8)) }
        assertEquals(original, NarouOfficialApiClient.decodePossibleGzip(baos.toByteArray()))
    }

    @Test
    fun llmClient_extractsJsonFromRawAndFencedResponses() {
        val raw = """{"tasteSummary":"重厚な世界観が好みです","tasteTags":["ファンタジー"]}"""
        val parsedRaw = AiLlmClient.extractJsonObject(raw)
        assertNotNull(parsedRaw)
        assertEquals("重厚な世界観が好みです", parsedRaw?.getString("tasteSummary"))

        val fenced = "こちらが結果です：\n```json\n{\"picks\":[{\"ncode\":\"n1234ab\"}]}\n```"
        val parsedFenced = AiLlmClient.extractJsonObject(fenced)
        assertNotNull(parsedFenced)
        assertEquals(1, parsedFenced?.getJSONArray("picks")?.length())

        assertNull(AiLlmClient.extractJsonObject("not json at all"))
    }

    @Test
    fun recommendationCache_roundTripsJsonCleanly() {
        val result = RecommendationResult(
            generatedAt = 1700000000000L,
            scopeLabel = "本棚全体",
            siteScopeLabel = "すべて",
            moodQuery = "完結済み",
            tasteSummary = "内政と群像劇を好む傾向があります。",
            tasteTags = listOf("#内政", "#完結済み"),
            items = listOf(
                RecommendationItem(
                    id = "narou_n1234ab",
                    siteType = SiteType.NAROU,
                    title = "星屑の領地経営記",
                    author = "テスト作者A",
                    reason = "本棚のファンタジー作品と相性が良いです。",
                    synopsis = "辺境の領主の物語。",
                    verifiedUrl = "https://ncode.syosetu.com/n1234ab/",
                    verifiedWorkId = "n1234ab",
                    searchQuery = "星屑の領地経営記",
                    searchUrl = RecommendationRepository.buildSiteSearchUrl(SiteType.NAROU, "星屑の領地経営記"),
                    episodeCount = 120,
                    isCompleted = true,
                    isShortStory = false,
                    isVerifiedReal = true
                )
            ),
            noticeMessage = null
        )

        val encoded = AiSettingsRepository.encodeRecommendationResult(result)
        val decoded = AiSettingsRepository.decodeRecommendationResult(encoded)
        assertNotNull(decoded)
        assertEquals(result.tasteSummary, decoded?.tasteSummary)
        assertEquals(result.tasteTags, decoded?.tasteTags)
        assertEquals(1, decoded?.items?.size)
        assertEquals("n1234ab", decoded?.items?.first()?.verifiedWorkId)
        assertTrue(decoded?.items?.first()?.isVerifiedReal == true)
    }

    @Test
    fun scopeFilterAndSearchUrlBuilders_workAsExpected() {
        val novels = listOf(
            NovelEntity(
                id = 1L,
                siteType = SiteType.NAROU.id,
                siteWorkId = "n1111aa",
                url = "https://ncode.syosetu.com/n1111aa/",
                title = "作品A",
                author = "作者A",
                status = ReadingStatus.READING.id,
                isFavorite = true,
                folderId = 10L
            ),
            NovelEntity(
                id = 2L,
                siteType = SiteType.KAKUYOMU.id,
                siteWorkId = "999999",
                url = "https://kakuyomu.jp/works/999999",
                title = "作品B",
                author = "作者B",
                status = ReadingStatus.UNREAD.id,
                isFavorite = false,
                folderId = null
            )
        )

        assertEquals(2, RecommendationRepository.filterNovelsByScope(novels, RecommendationFolderScope.All).size)
        assertEquals(1, RecommendationRepository.filterNovelsByScope(novels, RecommendationFolderScope.Favorites).size)
        assertEquals(
            1,
            RecommendationRepository.filterNovelsByScope(
                novels,
                RecommendationFolderScope.ByFolder(10L, "ファンタジー")
            ).size
        )

        val kakuyomuSearch = RecommendationRepository.buildSiteSearchUrl(SiteType.KAKUYOMU, "異世界")
        assertTrue(kakuyomuSearch.startsWith("https://kakuyomu.jp/search?q="))

        val hamelnSearch = RecommendationRepository.buildSiteSearchUrl(SiteType.HAMELN, "転生")
        assertTrue(hamelnSearch.startsWith("https://syosetu.org/search/?word="))

        assertEquals(
            RecommendationRepository.normalizeTitle("『星屑の物語』"),
            RecommendationRepository.normalizeTitle("星屑の物語")
        )
    }

    @Test
    fun llmClient_filtersGeminiThoughtPartsAndParsesOpenAiFormats() {
        val geminiThinkingBody = """
            {
              "candidates": [{
                "content": {
                  "parts": [
                    {"text": "内部思考プロセス...", "thought": true},
                    {"text": "{\"tasteSummary\":\"OK\"}"}
                  ]
                }
              }]
            }
        """.trimIndent()
        assertEquals("{\"tasteSummary\":\"OK\"}", AiLlmClient.extractGeminiResponseText(geminiThinkingBody))

        val openAiChatBody = """
            {
              "choices": [{
                "message": {
                  "content": "OK"
                }
              }]
            }
        """.trimIndent()
        assertEquals("OK", AiLlmClient.extractOpenAiChatText(openAiChatBody))

        val openAiResponsesBody = """
            {
              "output": [{
                "type": "message",
                "content": [{
                  "type": "output_text",
                  "text": "{\"picks\":[]}"
                }]
              }]
            }
        """.trimIndent()
        assertEquals("{\"picks\":[]}", AiLlmClient.extractOpenAiResponsesText(openAiResponsesBody))

        assertTrue(
            AiLlmClient.shouldFallbackToResponsesApi(
                """{"error":{"message":"This model is only supported in v1/responses and not in v1/chat/completions."}}"""
            )
        )
    }
}
