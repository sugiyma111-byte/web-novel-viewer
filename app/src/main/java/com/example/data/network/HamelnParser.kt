package com.example.data.network

import com.example.data.model.SiteType
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.net.URI

class HamelnParser(private val httpClient: NovelHttpClient) {

    suspend fun fetchWorkToc(match: NovelUrlMatch): ParsedWorkToc {
        val html = httpClient.fetchHtml(match.canonicalWorkUrl)
        val doc = Jsoup.parse(html, match.canonicalWorkUrl)

        val title = doc.selectFirst("span[itemprop=name], a[itemprop=name], .ss h1, #maind h1")
            ?.text()?.trim()?.ifBlank { null }
            ?: doc.title().substringBefore(" - ハーメルン").trim().ifBlank { "無題の作品" }

        val author = doc.selectFirst("span[itemprop=author] a, span[itemprop=author], a[href*='/user/']")
            ?.text()?.trim()?.ifBlank { null }
            ?: "作者不明"

        val synopsis = extractSynopsis(doc)

        // Check for short story (single page with #honbun directly)
        val directHonbun = doc.selectFirst("#honbun")
        val episodeLinks = doc.select("a[href]")
            .filter { link ->
                val href = link.attr("href")
                Regex("""^(?:\./)?(\d+)\.html$""").matches(href) ||
                    Regex("""/novel/${Regex.escape(match.workId)}/(\d+)\.html$""").containsMatchIn(href)
            }

        if (episodeLinks.isEmpty() && directHonbun != null) {
            val inlineContent = parseEpisodeDocument(doc, title)
            val singleEp = ParsedEpisodeSummary(
                episodeNumber = 1,
                remoteId = "1",
                chapterTitle = "",
                title = title,
                url = match.canonicalWorkUrl
            )
            return ParsedWorkToc(
                siteType = SiteType.HAMELN,
                siteWorkId = match.workId,
                canonicalUrl = match.canonicalWorkUrl,
                title = title,
                author = author,
                synopsis = synopsis,
                isShortStory = true,
                episodes = listOf(singleEp),
                inlineShortStoryContent = inlineContent
            )
        }

        val episodes = mutableListOf<ParsedEpisodeSummary>()
        val seenRemoteIds = mutableSetOf<String>()
        var currentChapter = ""
        var seq = 1

        // Prefer structured table rows in TOC so chapter headers and dates are preserved
        val tocRows = doc.select(".ss table tr, #maind table tr")
        for (row in tocRows) {
            val link = row.selectFirst("a[href]")
            val href = link?.attr("href").orEmpty()
            val remoteIdMatch = Regex("""(?:^|\./|/novel/${Regex.escape(match.workId)}/)(\d+)\.html$""")
                .find(href)
            if (link != null && remoteIdMatch != null) {
                val remoteId = remoteIdMatch.groupValues[1]
                if (seenRemoteIds.add(remoteId)) {
                    val epUrl = link.absUrl("href").ifBlank {
                        resolveUrl(match.canonicalWorkUrl, "$remoteId.html")
                    }
                    val dateCell = row.select("td").lastOrNull()?.takeIf { it.selectFirst("a") == null }
                    val publishedAt = dateCell?.text()?.trim().orEmpty()
                    episodes.add(
                        ParsedEpisodeSummary(
                            episodeNumber = seq++,
                            remoteId = remoteId,
                            chapterTitle = currentChapter,
                            title = link.text().trim().ifBlank { "第${seq - 1}話" },
                            url = epUrl,
                            publishedAt = publishedAt
                        )
                    )
                }
            } else {
                val headerText = row.selectFirst("strong, td[colspan]")?.text()?.trim().orEmpty()
                if (headerText.isNotBlank() && headerText.length <= 120) {
                    currentChapter = headerText
                }
            }
        }

        // Fallback if table rows did not capture links
        if (episodes.isEmpty()) {
            for (link in episodeLinks) {
                val href = link.attr("href")
                val remoteId = Regex("""(\d+)\.html$""").find(href)?.groupValues?.getOrNull(1) ?: continue
                if (seenRemoteIds.add(remoteId)) {
                    val epUrl = link.absUrl("href").ifBlank {
                        resolveUrl(match.canonicalWorkUrl, "$remoteId.html")
                    }
                    episodes.add(
                        ParsedEpisodeSummary(
                            episodeNumber = seq++,
                            remoteId = remoteId,
                            chapterTitle = "",
                            title = link.text().trim().ifBlank { "第${seq - 1}話" },
                            url = epUrl
                        )
                    )
                }
            }
        }

        return ParsedWorkToc(
            siteType = SiteType.HAMELN,
            siteWorkId = match.workId,
            canonicalUrl = match.canonicalWorkUrl,
            title = title,
            author = author,
            synopsis = synopsis,
            isShortStory = false,
            episodes = episodes
        )
    }

    suspend fun fetchEpisodeContent(episodeUrl: String, referer: String): ParsedEpisodeContent {
        val html = httpClient.fetchHtml(episodeUrl, referer = referer)
        val doc = Jsoup.parse(html, episodeUrl)
        return parseEpisodeDocument(doc)
    }

    private fun parseEpisodeDocument(doc: Document, fallbackTitle: String = ""): ParsedEpisodeContent {
        val title = doc.selectFirst("#maind span[style*='font-size:120%'], .ss h2, #maind h1")
            ?.text()?.trim()?.ifBlank { fallbackTitle } ?: fallbackTitle

        val preface = HtmlTextFormatter.extractFormattedText(doc.selectFirst("#maegaki"))
        val afterword = HtmlTextFormatter.extractFormattedText(doc.selectFirst("#atogaki"))
        val bodyContainer = doc.selectFirst("#honbun, .ss_body")
        val body = HtmlTextFormatter.extractFormattedText(bodyContainer)

        return ParsedEpisodeContent(
            title = title,
            preface = preface,
            body = body,
            afterword = afterword
        )
    }

    private fun extractSynopsis(doc: Document): String {
        val ssBlocks = doc.select("div.ss")
        if (ssBlocks.size >= 2) {
            val candidate = ssBlocks[1].clone()
            candidate.select("table, script, style").remove()
            val text = HtmlTextFormatter.extractFormattedText(candidate)
            if (text.isNotBlank()) return text
        }
        return doc.selectFirst("meta[name=description]")?.attr("content")?.trim().orEmpty()
    }

    private fun resolveUrl(baseUrl: String, relative: String): String {
        return runCatching { URI(baseUrl).resolve(relative).toString() }.getOrDefault(relative)
    }
}
