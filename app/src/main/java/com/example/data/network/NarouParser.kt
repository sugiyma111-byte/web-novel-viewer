package com.example.data.network

import com.example.data.model.SiteType
import kotlinx.coroutines.delay
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.net.URI

class NarouParser(private val httpClient: NovelHttpClient) {

    suspend fun fetchWorkToc(match: NovelUrlMatch): ParsedWorkToc {
        val firstHtml = httpClient.fetchHtml(match.canonicalWorkUrl)
        val firstDoc = Jsoup.parse(firstHtml, match.canonicalWorkUrl)

        val title = firstDoc.selectFirst(".p-novel__title, h1.p-novel__title, .novel_title, #novel_title")
            ?.text()?.trim()
            ?.ifBlank { null }
            ?: firstDoc.title().substringBefore(" - ").trim().ifBlank { "無題の作品" }

        val author = extractAuthor(firstDoc)
        val synopsis = HtmlTextFormatter.extractFormattedText(
            firstDoc.selectFirst(".p-novel__summary, #novel_ex")
        )

        val episodes = mutableListOf<ParsedEpisodeSummary>()
        var currentChapter = ""
        var nextEpisodeNumber = 1

        fun collectEpisodesFromDoc(doc: Document) {
            // New BEM layout (2024+)
            val newListContainer = doc.selectFirst(".p-eplist")
            if (newListContainer != null) {
                for (child in newListContainer.children()) {
                    when {
                        child.hasClass("p-eplist__chapter-title") -> {
                            currentChapter = child.text().trim()
                        }
                        child.hasClass("p-eplist__sublist") -> {
                            val link = child.selectFirst("a.p-eplist__subtitle, a[href]") ?: continue
                            val epTitle = link.text().trim()
                            val epUrl = link.absUrl("href").ifBlank { resolveUrl(match.canonicalWorkUrl, link.attr("href")) }
                            val remoteId = extractEpisodeNumberFromUrl(epUrl) ?: nextEpisodeNumber.toString()
                            val dateText = child.selectFirst(".p-eplist__update")?.ownText()?.trim().orEmpty()
                            episodes.add(
                                ParsedEpisodeSummary(
                                    episodeNumber = nextEpisodeNumber++,
                                    remoteId = remoteId,
                                    chapterTitle = currentChapter,
                                    title = epTitle.ifBlank { "第${nextEpisodeNumber - 1}話" },
                                    url = epUrl,
                                    publishedAt = dateText
                                )
                            )
                        }
                    }
                }
                return
            }

            // Legacy layout fallback
            val legacyBox = doc.selectFirst(".index_box")
            if (legacyBox != null) {
                for (child in legacyBox.children()) {
                    when {
                        child.hasClass("chapter_title") -> {
                            currentChapter = child.text().trim()
                        }
                        child.hasClass("novel_sublist2") -> {
                            val link = child.selectFirst("dd.subtitle a, a[href]") ?: continue
                            val epTitle = link.text().trim()
                            val epUrl = link.absUrl("href").ifBlank { resolveUrl(match.canonicalWorkUrl, link.attr("href")) }
                            val remoteId = extractEpisodeNumberFromUrl(epUrl) ?: nextEpisodeNumber.toString()
                            val dateText = child.selectFirst("dt.long_update")?.ownText()?.trim().orEmpty()
                            episodes.add(
                                ParsedEpisodeSummary(
                                    episodeNumber = nextEpisodeNumber++,
                                    remoteId = remoteId,
                                    chapterTitle = currentChapter,
                                    title = epTitle.ifBlank { "第${nextEpisodeNumber - 1}話" },
                                    url = epUrl,
                                    publishedAt = dateText
                                )
                            )
                        }
                    }
                }
            }
        }

        collectEpisodesFromDoc(firstDoc)

        // Handle paginated Narou TOC (?p=2, ?p=3, ...)
        var pageDoc = firstDoc
        var pagesFetched = 1
        while (pagesFetched < 100) {
            val nextHref = (
                pageDoc.selectFirst("a.c-pager__item--next[href]")
                    ?: pageDoc.selectFirst(".novelview_pager-next a[href], a.novelview_pager-next[href]")
                )?.absUrl("href")
                ?.ifBlank { null }
                ?: break
            if (nextHref == pageDoc.location()) break
            delay(550L)
            val nextHtml = httpClient.fetchHtml(nextHref, referer = match.canonicalWorkUrl)
            pageDoc = Jsoup.parse(nextHtml, nextHref)
            val beforeCount = episodes.size
            collectEpisodesFromDoc(pageDoc)
            if (episodes.size == beforeCount) break
            pagesFetched++
        }

        // Check if this is a short story (短編) with body directly on the work page
        if (episodes.isEmpty()) {
            val bodyContent = parseEpisodeDocument(firstDoc, title)
            if (bodyContent.body.isNotBlank()) {
                val singleEp = ParsedEpisodeSummary(
                    episodeNumber = 1,
                    remoteId = "1",
                    chapterTitle = "",
                    title = title,
                    url = match.canonicalWorkUrl,
                    publishedAt = ""
                )
                return ParsedWorkToc(
                    siteType = SiteType.NAROU,
                    siteWorkId = match.workId,
                    canonicalUrl = match.canonicalWorkUrl,
                    title = title,
                    author = author,
                    synopsis = synopsis,
                    isShortStory = true,
                    episodes = listOf(singleEp),
                    inlineShortStoryContent = bodyContent
                )
            }
        }

        return ParsedWorkToc(
            siteType = SiteType.NAROU,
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
        val title = doc.selectFirst(".p-novel__title, .novel_subtitle, h1")
            ?.text()?.trim()?.ifBlank { fallbackTitle } ?: fallbackTitle

        val prefaceEl = doc.selectFirst(".p-novel__text--preface, #novel_p")
        val afterwordEl = doc.selectFirst(".p-novel__text--afterword, #novel_a")

        val bodyContainer = doc.selectFirst(".p-novel__body, #novel_honbun")
        val bodyText = if (bodyContainer != null) {
            // In new Narou layout, .p-novel__body may contain preface, main (.js-novel-text not preface/afterword), and afterword
            val mainTextBlocks = bodyContainer.select(".p-novel__text:not(.p-novel__text--preface):not(.p-novel__text--afterword)")
            if (mainTextBlocks.isNotEmpty()) {
                mainTextBlocks.joinToString("\n\n") { HtmlTextFormatter.extractFormattedText(it) }.trim()
            } else {
                // Clone and remove preface/afterword if nested inside bodyContainer
                val clone = bodyContainer.clone()
                clone.select(".p-novel__text--preface, .p-novel__text--afterword, #novel_p, #novel_a").remove()
                HtmlTextFormatter.extractFormattedText(clone)
            }
        } else {
            ""
        }

        return ParsedEpisodeContent(
            title = title,
            preface = HtmlTextFormatter.extractFormattedText(prefaceEl),
            body = bodyText,
            afterword = HtmlTextFormatter.extractFormattedText(afterwordEl)
        )
    }

    private fun extractAuthor(doc: Document): String {
        val authorEl = doc.selectFirst(".p-novel__author a, .p-novel__author, .novel_writername a, .novel_writername")
        val raw = authorEl?.text()?.trim().orEmpty()
        return raw.removePrefix("作者：").removePrefix("作者:").trim().ifBlank { "作者不明" }
    }

    private fun extractEpisodeNumberFromUrl(url: String): String? {
        return Regex("""/(\d+)/?$""").find(url)?.groupValues?.getOrNull(1)
    }

    private fun resolveUrl(baseUrl: String, relative: String): String {
        return runCatching { URI(baseUrl).resolve(relative).toString() }.getOrDefault(relative)
    }
}
