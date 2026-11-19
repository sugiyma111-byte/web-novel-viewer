package com.example.data.network

import com.example.data.model.SiteType
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.net.URI

class KakuyomuParser(private val httpClient: NovelHttpClient) {

    suspend fun fetchWorkToc(match: NovelUrlMatch): ParsedWorkToc {
        val html = httpClient.fetchHtml(match.canonicalWorkUrl)
        val doc = Jsoup.parse(html, match.canonicalWorkUrl)

        // Primary strategy: parse Next.js __NEXT_DATA__ Apollo state (resilient to CSS changes)
        parseFromNextData(doc, match)?.let { return it }

        // Fallback strategy: DOM selectors
        return parseFromDom(doc, match)
    }

    suspend fun fetchEpisodeContent(episodeUrl: String, referer: String): ParsedEpisodeContent {
        val html = httpClient.fetchHtml(episodeUrl, referer = referer)
        val doc = Jsoup.parse(html, episodeUrl)

        val title = doc.selectFirst(".widget-episodeTitle, header h1, h1")
            ?.text()?.trim().orEmpty()

        val bodyContainer = doc.selectFirst(".widget-episodeBody, .js-episode-body, div[class*='episodeBody']")
        val body = HtmlTextFormatter.extractFormattedText(bodyContainer)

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
            val apolloState = root.optJSONObject("props")
                ?.optJSONObject("pageProps")
                ?.optJSONObject("__APOLLO_STATE__")
                ?: return null

            val workObj = apolloState.optJSONObject("Work:${match.workId}") ?: return null
            val title = workObj.optString("title").ifBlank { "無題の作品" }
            val catchphrase = workObj.optString("catchphrase").trim()
            val introduction = workObj.optString("introduction").trim()
            val synopsis = listOf(catchphrase, introduction)
                .filter { it.isNotBlank() }
                .joinToString("\n\n")

            val authorRef = workObj.optJSONObject("author")?.optString("__ref").orEmpty()
            val authorObj = apolloState.optJSONObject(authorRef)
            val author = authorObj?.optString("activityName")
                ?.ifBlank { authorObj.optString("name") }
                ?.ifBlank { null }
                ?: "作者不明"

            val episodes = mutableListOf<ParsedEpisodeSummary>()
            var seq = 1

            val tocChapters = workObj.optJSONArray("tableOfContents")
            if (tocChapters != null) {
                for (i in 0 until tocChapters.length()) {
                    val tocRef = tocChapters.optJSONObject(i)?.optString("__ref") ?: continue
                    val tocObj = apolloState.optJSONObject(tocRef) ?: continue

                    val chapterRef = tocObj.optJSONObject("chapter")?.optString("__ref")
                    val chapterTitle = if (!chapterRef.isNullOrBlank()) {
                        apolloState.optJSONObject(chapterRef)?.optString("title").orEmpty()
                    } else {
                        ""
                    }

                    val epUnions = tocObj.optJSONArray("episodeUnions") ?: continue
                    for (j in 0 until epUnions.length()) {
                        val epRef = epUnions.optJSONObject(j)?.optString("__ref") ?: continue
                        val epObj = apolloState.optJSONObject(epRef) ?: continue
                        val epId = epObj.optString("id").ifBlank { continue }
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

    private fun resolveUrl(baseUrl: String, relative: String): String {
        return runCatching { URI(baseUrl).resolve(relative).toString() }.getOrDefault(relative)
    }
}
