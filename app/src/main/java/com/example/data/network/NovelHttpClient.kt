package com.example.data.network

import android.webkit.CookieManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlin.random.Random

class NovelHttpException(
    val statusCode: Int,
    override val message: String,
    val retryAfterMs: Long? = null
) : IOException(message)

class EpisodeUnavailableException(
    override val message: String
) : IOException(message)

open class NovelHttpClient {
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"

        private const val MAX_ATTEMPTS = 4

        internal fun parseRetryAfterMs(headerValue: String?): Long? {
            val seconds = headerValue?.trim()?.toLongOrNull() ?: return null
            return (seconds.coerceIn(1L, 60L)) * 1000L
        }

        internal fun computeBackoffDelayMs(
            attemptIndex: Int,
            statusCode: Int?,
            retryAfterMs: Long?
        ): Long {
            if (retryAfterMs != null && retryAfterMs > 0L) {
                return retryAfterMs.coerceIn(1_500L, 60_000L)
            }
            val base = when (statusCode) {
                429 -> 3_000L shl attemptIndex.coerceAtMost(3) // 3s, 6s, 12s, 24s
                in 500..599, 408 -> 1_800L shl attemptIndex.coerceAtMost(3) // 1.8s, 3.6s, 7.2s
                else -> 1_500L shl attemptIndex.coerceAtMost(2) // transient IOException
            }
            val jitter = Random.nextLong(250L, 950L)
            return (base + jitter).coerceAtMost(30_000L)
        }
    }

    open suspend fun fetchHtml(url: String, referer: String? = null): String = withContext(Dispatchers.IO) {
        var lastError: Exception? = null

        for (attempt in 0 until MAX_ATTEMPTS) {
            try {
                return@withContext executeOnce(url, referer)
            } catch (e: CancellationException) {
                throw e
            } catch (e: NovelHttpException) {
                lastError = e
                val retryableStatus = e.statusCode == 429 || e.statusCode == 408 || e.statusCode in 500..599
                if (!retryableStatus || attempt >= MAX_ATTEMPTS - 1) {
                    throw e
                }
                val waitMs = computeBackoffDelayMs(attempt, e.statusCode, e.retryAfterMs)
                delay(waitMs)
            } catch (e: IOException) {
                lastError = e
                val maxIoAttempts = if (e is UnknownHostException) 2 else MAX_ATTEMPTS
                if (attempt >= maxIoAttempts - 1) {
                    val friendly = when (e) {
                        is SocketTimeoutException -> "通信がタイムアウトしました。電波状況をご確認のうえ再度お試しください。"
                        is UnknownHostException -> "サーバーに接続できませんでした。インターネット接続をご確認ください。"
                        else -> e.message ?: "通信エラーが発生しました。"
                    }
                    throw IOException(friendly, e)
                }
                val waitMs = computeBackoffDelayMs(attempt, null, null)
                delay(waitMs)
            }
        }

        throw lastError ?: IOException("ページの取得に失敗しました。")
    }

    private fun executeOnce(url: String, referer: String?): String {
        val cookieHeader = buildCookieHeader(url)
        val requestBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8")
            .header("Accept-Language", "ja,en-US;q=0.8,en;q=0.6")
            .header("Upgrade-Insecure-Requests", "1")
            .header("Sec-Fetch-Dest", "document")
            .header("Sec-Fetch-Mode", "navigate")
            .header("Sec-Fetch-Site", if (!referer.isNullOrBlank()) "same-origin" else "none")
        if (!referer.isNullOrBlank()) {
            requestBuilder.header("Referer", referer)
        }
        if (cookieHeader.isNotBlank()) {
            requestBuilder.header("Cookie", cookieHeader)
        }

        client.newCall(requestBuilder.build()).execute().use { response ->
            val bodyString = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val retryAfterMs = parseRetryAfterMs(response.header("Retry-After"))
                val friendly = when (response.code) {
                    403 -> "サイト側でアクセスが制限されました（403）。「探す」タブのアプリ内ブラウザで一度対象ページを開いてから再度お試しください。"
                    404 -> "作品またはエピソードが見つかりませんでした（404）。URLをご確認ください。"
                    429 -> "アクセスが集中しています（429）。少し時間をおいてから再度お試しください。"
                    in 500..599 -> "投稿サイトのサーバーが一時的に応答できません（${response.code}）。"
                    else -> "ページの取得に失敗しました（HTTP ${response.code}）。"
                }
                throw NovelHttpException(response.code, friendly, retryAfterMs)
            }
            return bodyString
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
