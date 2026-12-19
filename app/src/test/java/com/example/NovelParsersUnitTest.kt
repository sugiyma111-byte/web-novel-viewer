package com.example

import com.example.data.model.SiteType
import com.example.data.network.EpisodeUnavailableException
import com.example.data.network.HtmlTextFormatter
import com.example.data.network.KakuyomuParser
import com.example.data.network.NovelHttpClient
import com.example.data.network.NovelUrlParser
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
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

        val indexMatch = NovelUrlParser.parse("https://syosetu.org/novel/123456/index.html")
        assertNotNull(indexMatch)
        assertEquals(SiteType.HAMELN, indexMatch!!.siteType)
        assertEquals("123456", indexMatch.workId)
        assertNull(indexMatch.episodeRemoteId)
    }

    @Test
    fun parsesKakuyomuUrls() {
        val match = NovelUrlParser.parse("https://kakuyomu.jp/works/1177354054881162325/episodes/1177354054881162399")
        assertNotNull(match)
        assertEquals(SiteType.KAKUYOMU, match!!.siteType)
        assertEquals("1177354054881162325", match.workId)
        assertEquals("https://kakuyomu.jp/works/1177354054881162325", match.canonicalWorkUrl)
        assertEquals("1177354054881162399", match.episodeRemoteId)

        val wwwMatch = NovelUrlParser.parse("https://www.kakuyomu.jp/works/1177354054881162325")
        assertNotNull(wwwMatch)
        assertEquals(SiteType.KAKUYOMU, wwwMatch!!.siteType)
        assertEquals("1177354054881162325", wwwMatch.workId)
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

    @Test
    fun formatterPreservesBareTextWhenMixedWithParagraphs() {
        val html = "<div id='honbun'>本文一行目<br>本文二行目<p>注釈ボックス</p>本文三行目</div>"
        val doc = Jsoup.parse(html)
        val text = HtmlTextFormatter.extractFormattedText(doc.selectFirst("#honbun"))
        assertTrue(text.contains("本文一行目"))
        assertTrue(text.contains("本文二行目"))
        assertTrue(text.contains("注釈ボックス"))
        assertTrue(text.contains("本文三行目"))
    }

    @Test
    fun kakuyomuParsesTableOfContentsV2OverPartialDomPreview() {
        val match = NovelUrlParser.parse("https://kakuyomu.jp/works/999001")!!
        val nextDataJson = """
            {
              "props": {
                "pageProps": {
                  "__APOLLO_STATE__": {
                    "User:u1": { "activityName": "テスト作者" },
                    "Work:999001": {
                      "id": "999001",
                      "title": "長編テスト小説",
                      "catchphrase": "キャッチコピー",
                      "introduction": "あらすじ本文",
                      "author": { "__ref": "User:u1" },
                      "tableOfContentsV2": [
                        { "__ref": "TableOfContentsChapter:c1" },
                        { "__ref": "TableOfContentsChapter:c2" }
                      ]
                    },
                    "Chapter:ch1": { "title": "第一章" },
                    "Chapter:ch2": { "title": "第二章" },
                    "TableOfContentsChapter:c1": {
                      "chapter": { "__ref": "Chapter:ch1" },
                      "episodeUnions": [
                        { "__ref": "Episode:101" },
                        { "__ref": "Episode:102" }
                      ]
                    },
                    "TableOfContentsChapter:c2": {
                      "chapter": { "__ref": "Chapter:ch2" },
                      "episodeUnions": [
                        { "__ref": "Episode:103" },
                        { "__ref": "Episode:104" }
                      ]
                    },
                    "Episode:101": { "id": "101", "title": "プロローグ", "publishedAt": "2026-01-01T00:00:00Z" },
                    "Episode:102": { "id": "102", "title": "旅立ち", "publishedAt": "2026-01-02T00:00:00Z" },
                    "Episode:103": { "id": "103", "title": "新たな出会い", "publishedAt": "2026-01-03T00:00:00Z" },
                    "Episode:104": { "id": "104", "title": "決戦", "publishedAt": "2026-01-04T00:00:00Z" }
                  }
                }
              }
            }
        """.trimIndent()
        // Simulate modern Kakuyomu SSR HTML that only renders episode 1 in static DOM
        val html = """
            <html>
              <body>
                <a href="/works/999001/episodes/104">最新話を読む</a>
                <section class="widget-toc">
                  <ol class="widget-toc-items">
                    <li><a href="/works/999001/episodes/101">プロローグ</a></li>
                  </ol>
                </section>
                <script id="__NEXT_DATA__" type="application/json">$nextDataJson</script>
              </body>
            </html>
        """.trimIndent()

        val parser = KakuyomuParser(NovelHttpClient())
        val toc = parser.parseWorkTocHtml(html, match)

        assertEquals("長編テスト小説", toc.title)
        assertEquals("テスト作者", toc.author)
        assertEquals(4, toc.episodes.size)
        assertEquals("101", toc.episodes[0].remoteId)
        assertEquals("第一章", toc.episodes[0].chapterTitle)
        assertEquals("104", toc.episodes[3].remoteId)
        assertEquals("第二章", toc.episodes[3].chapterTitle)
    }

    @Test
    fun kakuyomuDomFallbackUsesScopedTocOrderNotTopLatestLink() {
        val match = NovelUrlParser.parse("https://kakuyomu.jp/works/888002")!!
        val html = """
            <html>
              <head><title>DOM小説 - カクヨム</title></head>
              <body>
                <a href="/works/888002/episodes/202">最新話を読む</a>
                <section class="widget-toc">
                  <ol class="widget-toc-items">
                    <li class="widget-toc-chapter">序章</li>
                    <li><a href="/works/888002/episodes/201"><span class="widget-toc-episode-titleLabel">第一話</span></a></li>
                    <li><a href="/works/888002/episodes/202"><span class="widget-toc-episode-titleLabel">第二話</span></a></li>
                  </ol>
                </section>
              </body>
            </html>
        """.trimIndent()

        val parser = KakuyomuParser(NovelHttpClient())
        val toc = parser.parseWorkTocHtml(html, match)

        assertEquals(2, toc.episodes.size)
        assertEquals("201", toc.episodes[0].remoteId)
        assertEquals("第一話", toc.episodes[0].title)
        assertEquals("序章", toc.episodes[0].chapterTitle)
        assertEquals("202", toc.episodes[1].remoteId)
    }

    @Test
    fun kakuyomuHandlesIllustrationOnlyAndLockedEpisodes() {
        val parser = KakuyomuParser(NovelHttpClient())

        val illustrationHtml = """
            <html><body>
              <header><h1>挿絵回</h1></header>
              <div class="widget-episodeBody"><p><img src="https://example.com/a.jpg"/></p></div>
            </body></html>
        """.trimIndent()
        val parsedIllustration = parser.parseEpisodeHtml(
            illustrationHtml,
            "https://kakuyomu.jp/works/999001/episodes/101"
        )
        assertTrue(parsedIllustration.body.contains("挿絵"))

        val lockedHtml = """
            <html><body>
              <div class="PaywallBanner">このエピソードを読むにはサポーター限定プランへの加入が必要です。</div>
            </body></html>
        """.trimIndent()
        try {
            parser.parseEpisodeHtml(lockedHtml, "https://kakuyomu.jp/works/999001/episodes/102")
            fail("Expected EpisodeUnavailableException for locked episode")
        } catch (e: EpisodeUnavailableException) {
            assertTrue(e.message.contains("限定"))
        }
    }
}
