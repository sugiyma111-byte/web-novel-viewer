package com.example.data.network

import android.webkit.CookieManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

class NovelHttpException(
    val statusCode: Int,
    override val message: String
) : IOException(message)

class NovelHttpClient {
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"
    }

    suspend fun fetchHtml(url: String, referer: String? = null): String = withContext(Dispatchers.IO) {
        val cookieHeader = buildCookieHeader(url)
        val requestBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "ja,en-US;q=0.8,en;q=0.6")
        if (!referer.isNullOrBlank()) {
            requestBuilder.header("Referer", referer)
        }
        if (cookieHeader.isNotBlank()) {
            requestBuilder.header("Cookie", cookieHeader)
        }

        client.newCall(requestBuilder.build()).execute().use { response ->
            val bodyString = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val friendly = when (response.code) {
                    403 -> "サイト側でアクセスが制限されました（403）。「探す」タブのアプリ内ブラウザで一度対象ページを開いてから再度お試しください。"
                    404 -> "作品またはエピソードが見つかりませんでした（404）。URLをご確認ください。"
                    429 -> "アクセスが集中しています（429）。少し時間をおいてから再度お試しください。"
                    in 500..599 -> "投稿サイトのサーバーが一時的に応答できません（${response.code}）。"
                    else -> "ページの取得に失敗しました（HTTP ${response.code}）。"
                }
                throw NovelHttpException(response.code, friendly)
            }
            bodyString
        }
    }

    private fun buildCookieHeader(url: String): String {
        val cookies = mutableListOf<String>()
        runCatching {
            val webViewCookies = CookieManager.getInstance().getCookie(url)
            if (!webViewCookies.isNullOrBlank()) {
                cookies.add(webViewCookies)
            }
        }
        if (url.contains("novel18.syosetu.com", ignoreCase = true) &&
            cookies.none { it.contains("over18=") }
        ) {
            cookies.add("over18=yes")
        }
        if (url.contains("syosetu.org", ignoreCase = true) &&
            cookies.none { it.contains("over18=") }
        ) {
            cookies.add("over18=off")
        }
        return cookies.joinToString("; ")
    }
}
