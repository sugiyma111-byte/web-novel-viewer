package com.example

import com.example.data.model.SiteType
import com.example.data.network.HtmlTextFormatter
import com.example.data.network.NovelUrlParser
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class NovelParsersUnitTest {

    @Test
    fun parsesNarouWorkAndEpisodeUrls() {
        val work = NovelUrlParser.parse("https://ncode.syosetu.com/n9669bk/")
        assertNotNull(work)
        assertEquals(SiteType.NAROU, work!!.siteType)
        assertEquals("n9669bk", work.workId)
        assertEquals("https://ncode.syosetu.com/n9669bk/", work.canonicalWorkUrl)

        val shared = NovelUrlParser.parse("作品タイトル - 小説家になろう https://ncode.syosetu.com/n9669bk/12/")
        assertNotNull(shared)
        assertEquals(SiteType.NAROU, shared!!.siteType)
        assertEquals("n9669bk", shared.workId)
        assertEquals("12", shared.episodeRemoteId)
    }

    @Test
    fun parsesHamelnUrls() {
        val match = NovelUrlParser.parse("https://syosetu.org/novel/123456/3.html")
        assertNotNull(match)
        assertEquals(SiteType.HAMELN, match!!.siteType)
        assertEquals("123456", match.workId)
        assertEquals("https://syosetu.org/novel/123456/", match.canonicalWorkUrl)
        assertEquals("3", match.episodeRemoteId)
    }

    @Test
    fun parsesKakuyomuUrls() {
        val match = NovelUrlParser.parse("https://kakuyomu.jp/works/1177354054881162325/episodes/1177354054881162399")
        assertNotNull(match)
        assertEquals(SiteType.KAKUYOMU, match!!.siteType)
        assertEquals("1177354054881162325", match.workId)
        assertEquals("https://kakuyomu.jp/works/1177354054881162325", match.canonicalWorkUrl)
        assertEquals("1177354054881162399", match.episodeRemoteId)
    }

    @Test
    fun rejectsUnsupportedUrls() {
        assertNull(NovelUrlParser.parse("https://example.com/books/1"))
        assertNull(NovelUrlParser.parse("not a url"))
    }

    @Test
    fun formatsRubyAndTogglesVisibility() {
        val html = "<div class='p-novel__body'><p id='L1'>静かな<ruby><rb>書斎</rb><rp>(</rp><rt>しょさい</rt><rp>)</rp></ruby>で読む。</p><p id='L2'>次の一行。</p></div>"
        val doc = Jsoup.parse(html)
        val raw = HtmlTextFormatter.extractFormattedText(doc.selectFirst(".p-novel__body"))
        assertEquals("静かな｜書斎《しょさい》で読む。\n次の一行。", raw)
        assertEquals("静かな書斎（しょさい）で読む。\n次の一行。", HtmlTextFormatter.renderForDisplay(raw, showRuby = true))
        assertEquals("静かな書斎で読む。\n次の一行。", HtmlTextFormatter.renderForDisplay(raw, showRuby = false))
    }
}
