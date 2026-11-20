package com.example.data.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

data class NarouSearchQuery(
    val word: String,
    val notWord: String = "",
    val order: String = "hyoka",
    val reasonHint: String = ""
)

data class NarouApiNovel(
    val ncode: String,
    val title: String,
    val author: String,
    val synopsis: String,
    val keywords: String,
    val episodeCount: Int,
    val isCompleted: Boolean,
    val isShortStory: Boolean,
    val globalPoint: Int
) {
    val normalizedNcode: String
        get() = ncode.lowercase(Locale.ROOT)

    val workUrl: String
        get() = "https://ncode.syosetu.com/$normalizedNcode/"
}

/**
 * Client for the official Syosetu ni Narou public JSON API (https://api.syosetu.com/novelapi/api/).
 * Used to verify and fetch real, existing works rather than relying on LLM-hallucinated URLs.
 */
class NarouOfficialApiClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
) {
    suspend fun searchNovels(
        query: NarouSearchQuery,
        limit: Int = 8
    ): List<NarouApiNovel> = withContext(Dispatchers.IO) {
        val cleanWord = query.word.trim()
        if (cleanWord.isBlank()) return@withContext emptyList()

        val validOrder = when (query.order.trim().lowercase(Locale.ROOT)) {
            "hyoka", "favnovelcnt", "weekly", "monthly", "new", "reviewcnt", "impressioncnt" ->
                query.order.trim().lowercase(Locale.ROOT)
            else -> "hyoka"
        }

        val urlBuilder = ENDPOINT.toHttpUrl().newBuilder()
            .addQueryParameter("out", "json")
            .addQueryParameter("gzip", "5")
            .addQueryParameter("of", "t-n-w-s-k-ga-e-nt-gp")
            .addQueryParameter("lim", limit.coerceIn(1, 20).toString())
            .addQueryParameter("word", cleanWord)
            .addQueryParameter("order", validOrder)

        val cleanNotWord = query.notWord.trim()
        if (cleanNotWord.isNotBlank()) {
            urlBuilder.addQueryParameter("notword", cleanNotWord)
        }

        val request = Request.Builder()
            .url(urlBuilder.build())
            .header("User-Agent", "WebNovelViewerAndroid/1.0")
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("なろう公式APIエラー (HTTP ${response.code})")
            }
            val rawBytes = response.body?.bytes() ?: return@withContext emptyList()
            val jsonText = decodePossibleGzip(rawBytes)
            parseApiResponse(jsonText)
        }
    }

    companion object {
        private const val ENDPOINT = "https://api.syosetu.com/novelapi/api/"

        fun decodePossibleGzip(bytes: ByteArray): String {
            if (bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) {
                return GZIPInputStream(ByteArrayInputStream(bytes)).bufferedReader(Charsets.UTF_8).use {
                    it.readText()
                }
            }
            return String(bytes, Charsets.UTF_8)
        }

        fun parseApiResponse(jsonText: String): List<NarouApiNovel> {
            val trimmed = jsonText.trim()
            if (!trimmed.startsWith("[")) return emptyList()
            val array = JSONArray(trimmed)
            if (array.length() <= 1) return emptyList()

            val results = mutableListOf<NarouApiNovel>()
            // Index 0 is metadata: {"allcount": N}
            for (i in 1 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val ncode = obj.optString("ncode").trim()
                val title = obj.optString("title").trim()
                if (ncode.isBlank() || title.isBlank()) continue

                val novelType = obj.optInt("noveltype", 1) // 1 = serial, 2 = short story
                val endFlag = obj.optInt("end", 1) // 0 = completed, 1 = ongoing
                val isShort = novelType == 2
                val isCompleted = isShort || endFlag == 0

                results.add(
                    NarouApiNovel(
                        ncode = ncode.lowercase(Locale.ROOT),
                        title = title,
                        author = obj.optString("writer").trim(),
                        synopsis = obj.optString("story").trim(),
                        keywords = obj.optString("keyword").trim(),
                        episodeCount = obj.optInt("general_all_no", 1).coerceAtLeast(1),
                        isCompleted = isCompleted,
                        isShortStory = isShort,
                        globalPoint = obj.optInt("global_point", 0)
                    )
                )
            }
            return results
        }
    }
}
