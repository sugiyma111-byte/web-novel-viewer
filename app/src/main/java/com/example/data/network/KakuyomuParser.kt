package com.example.data.network

import com.example.data.model.SiteType
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.net.URI

class KakuyomuParser(private val httpClient: NovelHttpClient) {

    suspend fun fetchWorkToc(match: NovelUrlMatch): ParsedWorkToc {
        val html = httpClient.fetchHtml(match.canonicalWorkUrl)
        return parseWorkTocHtml(html, match)
    }

    suspend fun fetchEpisodeContent(episodeUrl: String, referer: String): ParsedEpisodeContent {
        val html = httpClient.fetchHtml(episodeUrl, referer = referer)
        return parseEpisodeHtml(html, episodeUrl)
    }

    internal fun parseWorkTocHtml(html: String, match: NovelUrlMatch): ParsedWorkToc {
        val doc = Jsoup.parse(html, match.canonicalWorkUrl)

        val nextDataToc = parseFromNextData(doc, match)
        val domToc = parseFromDom(doc, match)

        // Prefer Next.js __APOLLO_STATE__ (which includes all episodes even when SSR DOM only shows a preview),
        // unless DOM somehow found more episodes.
        return when {
            nextDataToc != null && nextDataToc.episodes.size >= domToc.episodes.size -> nextDataToc
            domToc.episodes.isNotEmpty() -> domToc
            nextDataToc != null -> nextDataToc
            else -> domToc
        }
    }

    internal fun parseEpisodeHtml(html: String, episodeUrl: String): ParsedEpisodeContent {
        val doc = Jsoup.parse(html, episodeUrl)

        val title = doc.selectFirst(".widget-episodeTitle, header h1, h1")
            ?.text()?.trim().orEmpty()

        val bodyContainer = doc.selectFirst(
            ".widget-episodeBody, .js-episode-body, div[class*='episodeBody'], div[class*='EpisodeBody'], [data-testid='episode-body'], article .widget-episodeBody-inner"
        )

        var body = HtmlTextFormatter.extractFormattedText(bodyContainer)

        // Handle illustration-only or author-intentionally-blank episodes when the body container IS present
        if (body.isBlank() && bodyContainer != null) {
            body = if (bodyContainer.selectFirst("img, figure") != null) {
                "［挿絵・画像のみのエピソードです。ブラウザで表示してご確認ください］"
            } else {
                "（本文なし）"
            }
        }

        // Fallback: try extracting body from Next.js JSON payload if rendered client-side
        if (body.isBlank()) {
            body = extractEpisodeBodyFromNextData(doc, episodeUrl).orEmpty()
        }

        // Detect Kakuyomu Next / supporter-only / locked episodes when body is absent
        if (body.isBlank() && isLockedOrPaywalledEpisode(doc)) {
            throw EpisodeUnavailableException("会員限定・有料エピソードのため取得できませんでした。")
        }

        return ParsedEpisodeContent(
            title = title,
            preface = "",
            body = body,
            afterword = ""
        )
    }

    private fun parseFromNextData(doc: Document, match: NovelUrlMatch): ParsedWorkToc? {
        val scriptJson = doc.selectFirst("script#__NEXT_DATA__")?.data()?.trim()
            ?.takeIf { it.isNotEmpty() } ?: return null

        return runCatching {
            val root = JSONObject(scriptJson)
            val pageProps = root.optJSONObject("props")?.optJSONObject("pageProps") ?: return null
            val apolloState = pageProps.optJSONObject("__APOLLO_STATE__") ?: return null

            val workObj = findWorkObject(apolloState, match.workId) ?: return null
            val title = workObj.optString("title").ifBlank { "無題の作品" }
            val catchphrase = workObj.optString("catchphrase").trim()
            val introduction = workObj.optString("introduction").trim()
            val synopsis = listOf(catchphrase, introduction)
                .filter { it.isNotBlank() }
                .joinToString("\n\n")

            val authorObj = resolveObject(apolloState, workObj.opt("author"))
            val author = authorObj?.optString("activityName")
                ?.ifBlank { authorObj.optString("name") }
                ?.ifBlank { null }
                ?: "作者不明"

            val episodes = mutableListOf<ParsedEpisodeSummary>()
            val seenIds = mutableSetOf<String>()
            var seq = 1

            fun appendEpisodeFromRaw(rawEntry: Any?, chapterTitle: String) {
                val epObj = resolveObject(apolloState, rawEntry) ?: return
                val refString = (rawEntry as? JSONObject)?.optString("__ref").orEmpty()
                val typeName = epObj.optString("__typename")

                // Skip pure chapter-separator items if mixed into a union array
                if (typeName.equals("Chapter", ignoreCase = true) ||
                    typeName.equals("TableOfContentsChapter", ignoreCase = true)
                ) {
                    return
                }

                val epId = epObj.optString("id")
                    .ifBlank { refString.substringAfter(":", "").takeIf { it.all(Char::isDigit) }.orEmpty() }
                    .ifBlank { return }

                if (!seenIds.add(epId)) return

                val epTitle = epObj.optString("title").ifBlank { "第${seq}話" }
                val publishedAt = epObj.optString("publishedAt").take(10)
                episodes.add(
                    ParsedEpisodeSummary(
                        episodeNumber = seq++,
                        remoteId = epId,
                        chapterTitle = chapterTitle,
                        title = epTitle,
                        url = "https://kakuyomu.jp/works/${match.workId}/episodes/$epId",
                        publishedAt = publishedAt
                    )
                )
            }

            fun appendFromChapterNode(rawChapterNode: Any?) {
                val tocObj = resolveObject(apolloState, rawChapterNode) ?: return
                val nodeType = tocObj.optString("__typename")

                // Handle flat Episode arrays directly inside TOC
                if (nodeType.equals("Episode", ignoreCase = true) ||
                    (tocObj.has("id") && tocObj.has("publishedAt") && !hasEpisodeArray(tocObj))
                ) {
                    appendEpisodeFromRaw(rawChapterNode, "")
                    return
                }

                val chapterObj = resolveObject(apolloState, tocObj.opt("chapter"))
                val chapterTitle = chapterObj?.optString("title")?.trim()
                    ?.ifBlank { tocObj.optString("title").trim() }
                    .orEmpty()

                val epArray = findEpisodeArray(tocObj)
                if (epArray != null) {
                    for (j in 0 until epArray.length()) {
                        appendEpisodeFromRaw(epArray.opt(j), chapterTitle)
                    }
                }
            }

            // Primary: tableOfContentsV2 (current Kakuyomu schema), then legacy tableOfContents,
            // including parameterized Apollo field names such as tableOfContentsV2({...}).
            val tocArrays = findTocArrays(workObj)
            for (tocArray in tocArrays) {
                for (i in 0 until tocArray.length()) {
                    appendFromChapterNode(tocArray.opt(i))
                }
                if (episodes.isNotEmpty()) break
            }

            // Secondary Apollo fallback: TableOfContentsChapter:* entries directly in __APOLLO_STATE__
            if (episodes.isEmpty()) {
                val keys = apolloState.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    if (key.startsWith("TableOfContentsChapter:")) {
                        appendFromChapterNode(apolloState.optJSONObject(key))
                    }
                }
            }

            // Tertiary Apollo fallback: Episode:* entries directly in __APOLLO_STATE__
            if (episodes.isEmpty()) {
                val directEpisodes = mutableListOf<Pair<String, JSONObject>>()
                val keys = apolloState.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    if (key.startsWith("Episode:")) {
                        val epObj = apolloState.optJSONObject(key) ?: continue
                        val workRef = epObj.optJSONObject("work")?.optString("__ref").orEmpty()
                        if (workRef.isNotEmpty() && workRef != "Work:${match.workId}") continue
                        directEpisodes.add(key to epObj)
                    }
                }
                directEpisodes
                    .sortedWith(
                        compareBy<Pair<String, JSONObject>> { it.second.optString("publishedAt") }
                            .thenBy { it.second.optString("id").toLongOrNull() ?: Long.MAX_VALUE }
                    )
                    .forEach { (_, epObj) ->
                        appendEpisodeFromRaw(epObj, "")
                    }
            }

            if (episodes.isEmpty()) return null

            ParsedWorkToc(
                siteType = SiteType.KAKUYOMU,
                siteWorkId = match.workId,
                canonicalUrl = match.canonicalWorkUrl,
                title = title,
                author = author,
                synopsis = synopsis,
                isShortStory = episodes.size == 1,
                episodes = episodes
            )
        }.getOrNull()
    }

    private fun parseFromDom(doc: Document, match: NovelUrlMatch): ParsedWorkToc {
        val title = doc.selectFirst("#workTitle a, .widget-workTitle, h1")
            ?.text()?.trim()?.ifBlank { null }
            ?: doc.title().substringBefore(" - カクヨム").trim().ifBlank { "無題の作品" }

        val author = doc.selectFirst("#workAuthor-activityName a, .widget-workAuthor-name, a[href*='/users/']")
            ?.text()?.trim()?.ifBlank { null }
            ?: "作者不明"

        val synopsis = HtmlTextFormatter.extractFormattedText(
            doc.selectFirst("#introduction, .widget-work-introduction")
        ).ifBlank {
            doc.selectFirst("meta[name=description]")?.attr("content")?.trim().orEmpty()
        }

        val episodes = mutableListOf<ParsedEpisodeSummary>()
        val seenIds = mutableSetOf<String>()
        var seq = 1
        var currentChapter = ""

        // Prefer dedicated TOC container so top CTA links ("最新話を読む" etc.) do not scramble episode order
        val tocItems = doc.select(
            "ol.widget-toc-items > li, section.widget-toc li, [class*='TableOfContents'] a[href*='/works/${match.workId}/episodes/']"
        )
        if (tocItems.isNotEmpty()) {
            for (item in tocItems) {
                if (item.hasClass("widget-toc-chapter")) {
                    currentChapter = item.text().trim()
                    continue
                }
                val link = if (item.tagName().equals("a", ignoreCase = true)) {
                    item
                } else {
                    item.selectFirst("a[href*='/works/${match.workId}/episodes/']")
                } ?: continue
                val href = link.attr("href")
                val epId = Regex("""/episodes/(\d+)""").find(href)?.groupValues?.getOrNull(1) ?: continue
                if (seenIds.add(epId)) {
                    val epUrl = link.absUrl("href").ifBlank {
                        resolveUrl(match.canonicalWorkUrl, href)
                    }
                    val epTitle = link.selectFirst(".widget-toc-episode-titleLabel, [class*='title']")?.text()?.trim()
                        ?.ifBlank { null }
                        ?: link.text().trim().ifBlank { "第${seq}話" }
                    val dateText = link.selectFirst("time")?.text()?.trim().orEmpty()
                    episodes.add(
                        ParsedEpisodeSummary(
                            episodeNumber = seq++,
                            remoteId = epId,
                            chapterTitle = currentChapter,
                            title = epTitle,
                            url = epUrl,
                            publishedAt = dateText
                        )
                    )
                }
            }
        }

        // Last-resort fallback: scan all matching episode links on page
        if (episodes.isEmpty()) {
            val epLinks = doc.select("a[href*='/works/${match.workId}/episodes/']")
            for (link in epLinks) {
                val href = link.attr("href")
                val epId = Regex("""/episodes/(\d+)""").find(href)?.groupValues?.getOrNull(1) ?: continue
                if (seenIds.add(epId)) {
                    val epUrl = link.absUrl("href").ifBlank {
                        resolveUrl(match.canonicalWorkUrl, href)
                    }
                    val epTitle = link.selectFirst(".widget-toc-episode-titleLabel")?.text()?.trim()
                        ?: link.text().trim().ifBlank { "第${seq}話" }
                    val dateText = link.selectFirst("time")?.text()?.trim().orEmpty()
                    episodes.add(
                        ParsedEpisodeSummary(
                            episodeNumber = seq++,
                            remoteId = epId,
                            chapterTitle = "",
                            title = epTitle,
                            url = epUrl,
                            publishedAt = dateText
                        )
                    )
                }
            }
        }

        return ParsedWorkToc(
            siteType = SiteType.KAKUYOMU,
            siteWorkId = match.workId,
            canonicalUrl = match.canonicalWorkUrl,
            title = title,
            author = author,
            synopsis = synopsis,
            isShortStory = episodes.size == 1,
            episodes = episodes
        )
    }

    private fun findWorkObject(apolloState: JSONObject, workId: String): JSONObject? {
        apolloState.optJSONObject("Work:$workId")?.let { return it }
        val keys = apolloState.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (key.startsWith("Work:")) {
                val obj = apolloState.optJSONObject(key) ?: continue
                if (obj.optString("id") == workId) return obj
            }
        }
        return null
    }

    private fun findTocArrays(workObj: JSONObject): List<JSONArray> {
        val arrays = mutableListOf<JSONArray>()
        val preferredExactKeys = listOf("tableOfContentsV2", "tableOfContents", "episodeUnions", "episodes")
        for (key in preferredExactKeys) {
            workObj.optJSONArray(key)?.let { arrays.add(it) }
        }
        // Also match Apollo parameterized field names like tableOfContentsV2({...})
        val keyIterator = workObj.keys()
        while (keyIterator.hasNext()) {
            val key = keyIterator.next()
            if (key in preferredExactKeys) continue
            if (key.startsWith("tableOfContentsV2") ||
                key.startsWith("tableOfContents") ||
                key.startsWith("episodeUnions")
            ) {
                workObj.optJSONArray(key)?.let { arrays.add(it) }
            }
        }
        return arrays
    }

    private fun hasEpisodeArray(obj: JSONObject): Boolean = findEpisodeArray(obj) != null

    private fun findEpisodeArray(tocObj: JSONObject): JSONArray? {
        tocObj.optJSONArray("episodeUnions")?.let { return it }
        tocObj.optJSONArray("episodes")?.let { return it }
        tocObj.optJSONArray("items")?.let { return it }
        val keys = tocObj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (key.startsWith("episodeUnions") || key.startsWith("episodes")) {
                tocObj.optJSONArray(key)?.let { return it }
            }
        }
        return null
    }

    private fun resolveObject(apolloState: JSONObject, raw: Any?): JSONObject? {
        val obj = raw as? JSONObject ?: return null
        val ref = obj.optString("__ref")
        return if (ref.isNotBlank()) apolloState.optJSONObject(ref) else obj
    }

    private fun extractEpisodeBodyFromNextData(doc: Document, episodeUrl: String): String? {
        val scriptJson = doc.selectFirst("script#__NEXT_DATA__")?.data()?.trim()
            ?.takeIf { it.isNotEmpty() } ?: return null
        val epId = Regex("""/episodes/(\d+)""").find(episodeUrl)?.groupValues?.getOrNull(1)
        return runCatching {
            val root = JSONObject(scriptJson)
            val apolloState = root.optJSONObject("props")
                ?.optJSONObject("pageProps")
                ?.optJSONObject("__APOLLO_STATE__")
                ?: return null
            val epObj = epId?.let { apolloState.optJSONObject("Episode:$it") }
            val rawBody = epObj?.optString("body")?.takeIf { it.isNotBlank() }
                ?: epObj?.optString("content")?.takeIf { it.isNotBlank() }
                ?: return null
            if (rawBody.contains("<p") || rawBody.contains("<br") || rawBody.contains("<ruby")) {
                HtmlTextFormatter.extractFormattedText(Jsoup.parseBodyFragment(rawBody).body())
            } else {
                rawBody.trim()
            }
        }.getOrNull()
    }

    private fun isLockedOrPaywalledEpisode(doc: Document): Boolean {
        val pageText = doc.body()?.text().orEmpty()
        return doc.selectFirst("[class*='Paywall'], [class*='paywall'], [class*='Locked'], [class*='Loyalty'], [class*='NextBanner']") != null ||
            pageText.contains("サポーター限定") ||
            pageText.contains("カクヨムネクスト") && pageText.contains("会員登録") ||
            pageText.contains("このエピソードを読むには")
    }

    private fun resolveUrl(baseUrl: String, relative: String): String {
        return runCatching { URI(baseUrl).resolve(relative).toString() }.getOrDefault(relative)
    }
}
