package com.example.data.network

import com.example.data.model.SiteType

object NovelUrlParser {
    private val urlExtractorRegex = Regex("""https?://[^\s\u3000"<>]+""")

    private val narouRegex = Regex(
        """^https?://(ncode\.syosetu\.com|novel18\.syosetu\.com)/(n[a-z0-9]+)/?(?:(\d+)/?)?(?:[?#].*)?$""",
        RegexOption.IGNORE_CASE
    )
    private val hamelnRegex = Regex(
        """^https?://(?:www\.|h\.)?syosetu\.org/novel/(\d+)/?(?:index\.html|(\d+)\.html)?(?:[?#].*)?$""",
        RegexOption.IGNORE_CASE
    )
    private val kakuyomuRegex = Regex(
        """^https?://(?:www\.)?kakuyomu\.jp/works/(\d+)(?:/episodes/(\d+))?/?(?:[?#].*)?$""",
        RegexOption.IGNORE_CASE
    )

    fun extractFirstUrl(text: String): String? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        return urlExtractorRegex.find(trimmed)?.value?.trimEnd(')', '」', '』', '。', ',')
            ?: trimmed.takeIf { it.startsWith("http://") || it.startsWith("https://") }
    }

    fun parse(rawInput: String): NovelUrlMatch? {
        val url = extractFirstUrl(rawInput) ?: return null

        narouRegex.find(url)?.let { match ->
            val host = match.groupValues[1].lowercase()
            val ncode = match.groupValues[2].lowercase()
            val ep = match.groupValues[3].ifBlank { null }
            return NovelUrlMatch(
                siteType = SiteType.NAROU,
                workId = if (host.startsWith("novel18")) "r18_$ncode" else ncode,
                canonicalWorkUrl = "https://$host/$ncode/",
                host = host,
                episodeRemoteId = ep
            )
        }

        hamelnRegex.find(url)?.let { match ->
            val workId = match.groupValues[1]
            val ep = match.groupValues[2].ifBlank { null }
            return NovelUrlMatch(
                siteType = SiteType.HAMELN,
                workId = workId,
                canonicalWorkUrl = "https://syosetu.org/novel/$workId/",
                host = "syosetu.org",
                episodeRemoteId = ep
            )
        }

        kakuyomuRegex.find(url)?.let { match ->
            val workId = match.groupValues[1]
            val epId = match.groupValues[2].ifBlank { null }
            return NovelUrlMatch(
                siteType = SiteType.KAKUYOMU,
                workId = workId,
                canonicalWorkUrl = "https://kakuyomu.jp/works/$workId",
                host = "kakuyomu.jp",
                episodeRemoteId = epId
            )
        }

        return null
    }
}
