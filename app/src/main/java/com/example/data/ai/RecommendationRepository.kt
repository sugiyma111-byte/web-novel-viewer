package com.example.data.ai

import com.example.data.local.FolderEntity
import com.example.data.local.NovelEntity
import com.example.data.model.ReadingStatus
import com.example.data.model.SiteType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

sealed interface RecommendationFolderScope {
    data object All : RecommendationFolderScope
    data object Favorites : RecommendationFolderScope
    data class ByFolder(val folderId: Long, val folderName: String) : RecommendationFolderScope

    fun displayLabel(): String = when (this) {
        All -> "本棚全体"
        Favorites -> "お気に入りのみ"
        is ByFolder -> "フォルダ「$folderName」"
    }
}

class RecommendationRepository(
    private val aiLlmClient: AiLlmClient,
    private val narouApiClient: NarouOfficialApiClient,
    private val aiSettingsRepository: AiSettingsRepository
) {
    val settingsFlow = aiSettingsRepository.settingsFlow
    val cachedResultFlow = aiSettingsRepository.cachedResultFlow

    suspend fun testConnection(settings: AiApiSettings): String =
        aiLlmClient.testConnection(settings)

    suspend fun clearCachedResult() {
        aiSettingsRepository.clearCachedResult()
    }

    suspend fun generateRecommendations(
        allNovels: List<NovelEntity>,
        folders: List<FolderEntity>,
        folderScope: RecommendationFolderScope,
        siteScope: RecommendationSiteScope,
        moodQuery: String,
        onStageUpdate: (String) -> Unit
    ): RecommendationResult = withContext(Dispatchers.IO) {
        val settings = aiSettingsRepository.getCurrentSettings()
        if (!settings.isConfigured) {
            throw AiApiException(message = "AIサービスのAPIキーが設定されていません。設定タブから登録してください。")
        }

        val scopedNovels = filterNovelsByScope(allNovels, folderScope)
        val trimmedMood = moodQuery.trim()
        if (scopedNovels.isEmpty() && trimmedMood.isBlank()) {
            throw IllegalStateException(
                "分析対象の本棚に作品がありません。本棚に作品を登録するか、「今の気分・リクエスト」を入力してください。"
            )
        }

        val ownedWorkIds = allNovels.map { it.siteWorkId.lowercase(Locale.ROOT) }.toSet()
        val ownedNormalizedTitles = allNovels.map { normalizeTitle(it.title) }.toSet()
        val folderNamesById = folders.associate { it.id to it.name }

        val bookshelfDigest = buildBookshelfDigest(
            novels = scopedNovels,
            folderNamesById = folderNamesById
        )

        // Stage 1: AI Taste Analysis + Narou Search Queries + Cross-Site Picks
        onStageUpdate("本棚の傾向を分析しています…")
        val stage1Json = aiLlmClient.generateJson(
            settings = settings,
            systemInstruction = STAGE1_SYSTEM_PROMPT,
            userPrompt = buildStage1UserPrompt(
                bookshelfDigest = bookshelfDigest,
                scopeLabel = folderScope.displayLabel(),
                siteScope = siteScope,
                moodQuery = trimmedMood
            )
        )

        val tasteSummary = stage1Json.optString("tasteSummary").trim()
            .ifBlank { "本棚の傾向とリクエストをもとに、相性の良さそうな作品をピックアップしました。" }
        val tasteTags = parseStringArray(stage1Json.optJSONArray("tasteTags"))
            .map { if (it.startsWith("#")) it else "#$it" }
            .distinct()
            .take(5)

        val narouQueries = parseNarouQueries(stage1Json.optJSONArray("narouSearchQueries"))
        val rawCrossSite = parseCrossSiteSuggestions(
            array = stage1Json.optJSONArray("crossSiteSuggestions"),
            siteScope = siteScope,
            ownedNormalizedTitles = ownedNormalizedTitles
        )

        // Stage 2: Official Narou API Grounded Lookup (when ALL or NAROU is requested)
        val shouldSearchNarou = siteScope == RecommendationSiteScope.ALL ||
            siteScope == RecommendationSiteScope.NAROU
        val verifiedNarouCandidates = mutableListOf<NarouApiNovel>()
        var narouApiFailed = false

        if (shouldSearchNarou) {
            val queriesToRun = narouQueries.ifEmpty {
                // Fallback query derived from taste tags or mood when model omits queries
                val fallbackWord = trimmedMood.take(20).ifBlank {
                    tasteTags.firstOrNull()?.removePrefix("#").orEmpty()
                }
                if (fallbackWord.isNotBlank()) listOf(NarouSearchQuery(word = fallbackWord)) else emptyList()
            }.take(3)

            if (queriesToRun.isNotEmpty()) {
                onStageUpdate("なろう公式APIで実在作品を検索しています…")
                val seenNcodes = mutableSetOf<String>()
                for ((index, q) in queriesToRun.withIndex()) {
                    try {
                        val found = narouApiClient.searchNovels(q, limit = 8)
                        for (novel in found) {
                            val normCode = novel.normalizedNcode
                            val normTitle = normalizeTitle(novel.title)
                            if (normCode in ownedWorkIds || normTitle in ownedNormalizedTitles) continue
                            if (seenNcodes.add(normCode)) {
                                verifiedNarouCandidates.add(novel)
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        narouApiFailed = true
                    }
                    if (index < queriesToRun.lastIndex) {
                        delay(450L)
                    }
                }
            }
        }

        // Stage 3: AI Reranking & Personalized Pitch for Verified Narou Candidates
        val verifiedNarouItems: List<RecommendationItem> = if (verifiedNarouCandidates.isNotEmpty()) {
            onStageUpdate("見つかった実在作品からあなた向けを厳選しています…")
            selectAndPitchVerifiedNarou(
                settings = settings,
                bookshelfDigest = bookshelfDigest,
                moodQuery = trimmedMood,
                candidates = verifiedNarouCandidates.take(15),
                targetCount = if (siteScope == RecommendationSiteScope.NAROU) 6 else 4
            )
        } else {
            emptyList()
        }

        // Combine verified Narou items + cross-site items (deduplicated by title)
        val combinedItems = mutableListOf<RecommendationItem>()
        val usedTitles = mutableSetOf<String>()

        verifiedNarouItems.forEach { item ->
            if (usedTitles.add(normalizeTitle(item.title))) {
                combinedItems.add(item)
            }
        }

        val crossSiteFiltered = rawCrossSite.filter { suggestion ->
            // If we already got verified Narou works from the official API, avoid unverified Narou duplicates
            if (suggestion.siteType == SiteType.NAROU && verifiedNarouItems.isNotEmpty()) {
                false
            } else {
                usedTitles.add(normalizeTitle(suggestion.title))
            }
        }
        combinedItems.addAll(crossSiteFiltered.take(if (siteScope == RecommendationSiteScope.ALL) 4 else 6))

        val notice = when {
            narouApiFailed && verifiedNarouItems.isEmpty() && shouldSearchNarou ->
                "なろう公式APIへの接続が一部失敗したため、検索キーワード付きの提案を表示しています。"
            combinedItems.isEmpty() ->
                "条件に合う作品が見つかりませんでした。気分キーワードを少し変えてお試しください。"
            else -> null
        }

        val result = RecommendationResult(
            generatedAt = System.currentTimeMillis(),
            scopeLabel = folderScope.displayLabel(),
            siteScopeLabel = siteScope.label,
            moodQuery = trimmedMood,
            tasteSummary = tasteSummary,
            tasteTags = tasteTags,
            items = combinedItems,
            noticeMessage = notice
        )

        aiSettingsRepository.saveCachedResult(result)
        result
    }

    private suspend fun selectAndPitchVerifiedNarou(
        settings: AiApiSettings,
        bookshelfDigest: String,
        moodQuery: String,
        candidates: List<NarouApiNovel>,
        targetCount: Int
    ): List<RecommendationItem> {
        val candidateByCode = candidates.associateBy { it.normalizedNcode }
        val candidatesText = candidates.joinToString("\n") { c ->
            val statusStr = when {
                c.isShortStory -> "短編"
                c.isCompleted -> "完結(${c.episodeCount}話)"
                else -> "連載中(${c.episodeCount}話)"
            }
            val shortSynopsis = c.synopsis.replace(Regex("\\s+"), " ").take(130)
            "- ncode:${c.normalizedNcode} | 題名:${c.title} | 作者:${c.author} | $statusStr | タグ:${c.keywords.take(60)} | あらすじ:$shortSynopsis"
        }

        val userPrompt = buildString {
            appendLine("【ユーザーの本棚傾向】")
            appendLine(bookshelfDigest)
            if (moodQuery.isNotBlank()) {
                appendLine("【今回の気分・リクエスト】$moodQuery")
            }
            appendLine()
            appendLine("【なろう公式APIで取得した実在候補一覧】")
            appendLine(candidatesText)
            appendLine()
            appendLine("上記の実在候補の中からユーザーの本棚に最も合う作品を最大${targetCount}件選び、JSONで返してください。")
            appendLine("出力形式: {\"picks\": [{\"ncode\": \"n...\", \"reason\": \"ユーザーの本棚作品や好みに結びつけた推薦理由（60〜110文字）\"}]}")
        }

        val pickedItems = runCatching {
            val json = aiLlmClient.generateJson(
                settings = settings,
                systemInstruction = STAGE3_SYSTEM_PROMPT,
                userPrompt = userPrompt
            )
            val picksArr = json.optJSONArray("picks") ?: JSONArray()
            val mapped = mutableListOf<RecommendationItem>()
            val usedCodes = mutableSetOf<String>()
            for (i in 0 until picksArr.length()) {
                val obj = picksArr.optJSONObject(i) ?: continue
                val code = obj.optString("ncode").trim().lowercase(Locale.ROOT)
                val novel = candidateByCode[code] ?: continue
                if (!usedCodes.add(code)) continue
                val reason = obj.optString("reason").trim()
                    .ifBlank { "本棚の読書傾向とキーワードの一致度が高い実在作品です。" }
                mapped.add(novel.toRecommendationItem(reason))
            }
            mapped
        }.getOrElse { emptyList() }

        // Graceful fallback if Stage 3 LLM formatting failed
        if (pickedItems.isNotEmpty()) return pickedItems
        return candidates.take(targetCount).map { novel ->
            novel.toRecommendationItem("本棚の傾向から抽出した検索条件に一致した実在作品です。")
        }
    }

    private fun NarouApiNovel.toRecommendationItem(reason: String): RecommendationItem {
        return RecommendationItem(
            id = "narou_$normalizedNcode",
            siteType = SiteType.NAROU,
            title = title,
            author = author,
            reason = reason,
            synopsis = synopsis.replace(Regex("\\s+"), " ").take(240),
            verifiedUrl = workUrl,
            verifiedWorkId = normalizedNcode,
            searchQuery = title,
            searchUrl = buildSiteSearchUrl(SiteType.NAROU, title),
            episodeCount = episodeCount,
            isCompleted = isCompleted,
            isShortStory = isShortStory,
            isVerifiedReal = true
        )
    }

    private fun buildStage1UserPrompt(
        bookshelfDigest: String,
        scopeLabel: String,
        siteScope: RecommendationSiteScope,
        moodQuery: String
    ): String = buildString {
        appendLine("【分析対象】$scopeLabel")
        appendLine("【対象サイト希望】${siteScope.label}")
        if (moodQuery.isNotBlank()) {
            appendLine("【ユーザーの今の気分・リクエスト】$moodQuery")
        }
        appendLine()
        appendLine("【本棚の登録作品リスト】")
        appendLine(bookshelfDigest)
        appendLine()
        appendLine("以下のJSON形式で必ず日本語で出力してください。")
        appendLine(
            """
            {
              "tasteSummary": "本棚から読み取れる好みの傾向を2〜3文で温かみのある書店員風にまとめる",
              "tasteTags": ["傾向タグ1", "傾向タグ2", "傾向タグ3", "傾向タグ4"],
              "narouSearchQueries": [
                {"word": "なろう公式API検索用のスペース区切り単語（1〜2語、例: 異世界 領地経営）", "notword": "除外語があれば（なければ空文字）", "order": "hyoka または favnovelcnt または weekly"}
              ],
              "crossSiteSuggestions": [
                {
                  "site": "kakuyomu または hameln または narou",
                  "title": "実在する有名・定番作品名または具体的な作品候補",
                  "author": "作者名（不明なら空文字）",
                  "reason": "本棚のどの作品や傾向に合うかを具体的に説明する推薦文（60〜110文字）",
                  "searchQuery": "対象サイトの検索欄にそのまま入れて探せる短い検索キーワード（作品名またはジャンル語）"
                }
              ]
            }
            """.trimIndent()
        )
        when (siteScope) {
            RecommendationSiteScope.ALL -> {
                appendLine("・narouSearchQueries は角度の異なる2〜3個を作成してください（各wordは1〜2語にしてヒット率を高める）。")
                appendLine("・crossSiteSuggestions は kakuyomu と hameln を中心に計3〜4件提案してください（本棚に既にある作品は絶対に含めない）。")
            }
            RecommendationSiteScope.NAROU -> {
                appendLine("・narouSearchQueries は角度の異なる3個を作成してください（各wordは1〜2語）。")
                appendLine("・crossSiteSuggestions は site=\"narou\" の予備候補を2件だけ入れてください。")
            }
            RecommendationSiteScope.KAKUYOMU -> {
                appendLine("・narouSearchQueries は空配列 [] にしてください。")
                appendLine("・crossSiteSuggestions はすべて site=\"kakuyomu\" で5件提案してください。")
            }
            RecommendationSiteScope.HAMELN -> {
                appendLine("・narouSearchQueries は空配列 [] にしてください。")
                appendLine("・crossSiteSuggestions はすべて site=\"hameln\" で5件提案してください。")
            }
        }
    }

    private fun parseNarouQueries(array: JSONArray?): List<NarouSearchQuery> {
        if (array == null) return emptyList()
        val list = mutableListOf<NarouSearchQuery>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val word = obj.optString("word").trim()
            if (word.isBlank()) continue
            list.add(
                NarouSearchQuery(
                    word = word,
                    notWord = obj.optString("notword").trim(),
                    order = obj.optString("order", "hyoka").trim()
                )
            )
        }
        return list
    }

    private fun parseCrossSiteSuggestions(
        array: JSONArray?,
        siteScope: RecommendationSiteScope,
        ownedNormalizedTitles: Set<String>
    ): List<RecommendationItem> {
        if (array == null) return emptyList()
        val items = mutableListOf<RecommendationItem>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val title = obj.optString("title").trim()
            if (title.isBlank()) continue
            if (normalizeTitle(title) in ownedNormalizedTitles) continue

            val site = when (obj.optString("site").trim().lowercase(Locale.ROOT)) {
                "kakuyomu", "カクヨム" -> SiteType.KAKUYOMU
                "hameln", "ハーメルン" -> SiteType.HAMELN
                "narou", "なろう", "小説家になろう" -> SiteType.NAROU
                else -> when (siteScope) {
                    RecommendationSiteScope.KAKUYOMU -> SiteType.KAKUYOMU
                    RecommendationSiteScope.HAMELN -> SiteType.HAMELN
                    else -> SiteType.KAKUYOMU
                }
            }

            if (siteScope == RecommendationSiteScope.KAKUYOMU && site != SiteType.KAKUYOMU) continue
            if (siteScope == RecommendationSiteScope.HAMELN && site != SiteType.HAMELN) continue
            if (siteScope == RecommendationSiteScope.NAROU && site != SiteType.NAROU) continue

            val searchQuery = obj.optString("searchQuery").trim().ifBlank { title }
            items.add(
                RecommendationItem(
                    id = "ai_${site.id}_$i",
                    siteType = site,
                    title = title,
                    author = obj.optString("author").trim(),
                    reason = obj.optString("reason").trim()
                        .ifBlank { "本棚の読書傾向に近いテーマの作品です。" },
                    searchQuery = searchQuery,
                    searchUrl = buildSiteSearchUrl(site, searchQuery),
                    isVerifiedReal = false
                )
            )
        }
        return items
    }

    private fun parseStringArray(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        return (0 until array.length()).mapNotNull { idx ->
            array.optString(idx).trim().takeIf { it.isNotBlank() }
        }
    }

    companion object {
        private const val STAGE1_SYSTEM_PROMPT =
            "あなたは日本のWeb小説（小説家になろう・カクヨム・ハーメルン）に精通した書店員です。" +
                "ユーザーの本棚の傾向を分析し、必ず指定のJSONオブジェクトのみを返してください。" +
                "URLは捏造せず、検索キーワードと正確な作品候補を提案してください。"

        private const val STAGE3_SYSTEM_PROMPT =
            "あなたは日本のWeb小説に精通した書店員です。" +
                "提供された実在候補一覧のncodeのみを使い、ユーザーの本棚に最も合う作品を厳選して指定のJSONオブジェクトのみを返してください。"

        fun filterNovelsByScope(
            allNovels: List<NovelEntity>,
            scope: RecommendationFolderScope
        ): List<NovelEntity> = when (scope) {
            RecommendationFolderScope.All -> allNovels
            RecommendationFolderScope.Favorites -> allNovels.filter { it.isFavorite }
            is RecommendationFolderScope.ByFolder -> allNovels.filter { it.folderId == scope.folderId }
        }

        fun buildBookshelfDigest(
            novels: List<NovelEntity>,
            folderNamesById: Map<Long, String>
        ): String {
            if (novels.isEmpty()) return "（本棚に対象作品なし）"
            val prioritized = novels.sortedWith(
                compareByDescending<NovelEntity> { it.isFavorite }
                    .thenByDescending { it.status == ReadingStatus.COMPLETED.id }
                    .thenByDescending { it.status == ReadingStatus.READING.id }
                    .thenByDescending { it.lastReadAt }
                    .thenByDescending { it.addedAt }
            ).take(35)

            return prioritized.joinToString("\n") { novel ->
                val site = SiteType.fromId(novel.siteType).shortLabel
                val status = ReadingStatus.fromId(novel.status).label
                val fav = if (novel.isFavorite) "★お気に入り" else ""
                val folder = novel.folderId?.let { folderNamesById[it] }?.let { "フォルダ:$it" }.orEmpty()
                val meta = listOf(site, status, fav, folder).filter { it.isNotBlank() }.joinToString("/")
                val shortSynopsis = novel.synopsis.replace(Regex("\\s+"), " ").take(80)
                if (shortSynopsis.isNotBlank()) {
                    "- 『${novel.title}』(${novel.author.ifBlank { "作者不明" }}) [$meta] あらすじ:$shortSynopsis"
                } else {
                    "- 『${novel.title}』(${novel.author.ifBlank { "作者不明" }}) [$meta]"
                }
            }
        }

        fun buildSiteSearchUrl(siteType: SiteType, query: String): String {
            val encoded = URLEncoder.encode(query.trim(), "UTF-8")
            return when (siteType) {
                SiteType.NAROU -> "https://yomou.syosetu.com/search.php?word=$encoded"
                SiteType.KAKUYOMU -> "https://kakuyomu.jp/search?q=$encoded"
                SiteType.HAMELN -> "https://syosetu.org/search/?word=$encoded"
            }
        }

        fun normalizeTitle(title: String): String =
            title.lowercase(Locale.ROOT)
                .replace(Regex("[\\s　「」『』【】()（）・:：!！?？〜~\\-]"), "")
    }
}
