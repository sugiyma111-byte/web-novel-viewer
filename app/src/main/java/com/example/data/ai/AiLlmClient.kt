package com.example.data.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

class AiApiException(
    val statusCode: Int? = null,
    override val message: String
) : IOException(message)

/**
 * Lightweight OkHttp-based LLM client supporting both Google Gemini REST API
 * and OpenAI / OpenAI-compatible Chat Completions endpoints using user-supplied API keys.
 */
class AiLlmClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun generateJson(
        settings: AiApiSettings,
        systemInstruction: String,
        userPrompt: String
    ): JSONObject = withContext(Dispatchers.IO) {
        if (!settings.isConfigured) {
            throw AiApiException(message = "AIサービスのAPIキーが設定されていません。設定タブから登録してください。")
        }
        val rawText = try {
            when (settings.provider) {
                AiProvider.GEMINI -> callGemini(settings, systemInstruction, userPrompt, jsonMode = true)
                AiProvider.OPENAI_COMPATIBLE -> callOpenAiCompatible(settings, systemInstruction, userPrompt, jsonMode = true)
            }
        } catch (e: AiApiException) {
            throw e
        } catch (e: SocketTimeoutException) {
            throw AiApiException(message = "AIサーバーからの応答がタイムアウトしました。少し時間をおいて再度お試しください。")
        } catch (e: UnknownHostException) {
            throw AiApiException(message = "AIサーバーに接続できませんでした。ネットワーク接続やBase URLを確認してください。")
        } catch (e: Exception) {
            throw AiApiException(message = e.message ?: "AIとの通信に失敗しました。")
        }

        extractJsonObject(rawText)
            ?: throw AiApiException(message = "AIの応答を解析できませんでした。別のモデルを試すか、もう一度実行してください。")
    }

    suspend fun testConnection(settings: AiApiSettings): String = withContext(Dispatchers.IO) {
        if (settings.apiKey.isBlank()) {
            throw AiApiException(message = "APIキーを入力してください。")
        }
        val model = settings.effectiveModelName
        val responseText = try {
            when (settings.provider) {
                AiProvider.GEMINI -> callGemini(
                    settings = settings,
                    systemInstruction = "Respond with OK only.",
                    userPrompt = "Reply with OK.",
                    jsonMode = false
                )
                AiProvider.OPENAI_COMPATIBLE -> callOpenAiCompatible(
                    settings = settings,
                    systemInstruction = "Respond with OK only.",
                    userPrompt = "Reply with OK.",
                    jsonMode = false
                )
            }
        } catch (e: AiApiException) {
            throw e
        } catch (e: SocketTimeoutException) {
            throw AiApiException(message = "接続テストがタイムアウトしました。ネットワーク接続を確認してください。")
        } catch (e: UnknownHostException) {
            throw AiApiException(message = "サーバーが見つかりません。インターネット接続やBase URLを確認してください。")
        } catch (e: Exception) {
            throw AiApiException(message = e.message ?: "接続テストに失敗しました。")
        }

        if (responseText.isBlank()) {
            throw AiApiException(message = "応答はありましたが内容が空でした。モデル名をご確認ください。")
        }
        "接続に成功しました（${settings.provider.shortLabel} / $model）"
    }

    private fun callGemini(
        settings: AiApiSettings,
        systemInstruction: String,
        userPrompt: String,
        jsonMode: Boolean
    ): String {
        val encodedModel = URLEncoder.encode(settings.effectiveModelName, "UTF-8")
            .replace("+", "%20")
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$encodedModel:generateContent"

        val payload = JSONObject().apply {
            if (systemInstruction.isNotBlank()) {
                put(
                    "systemInstruction",
                    JSONObject().put(
                        "parts",
                        JSONArray().put(JSONObject().put("text", systemInstruction))
                    )
                )
            }
            put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", userPrompt)))
                )
            )
            put(
                "generationConfig",
                JSONObject().apply {
                    put("temperature", if (jsonMode) 0.7 else 0.1)
                    if (jsonMode) {
                        put("responseMimeType", "application/json")
                    }
                }
            )
        }

        val request = Request.Builder()
            .url(url)
            .header("Content-Type", "application/json")
            .header("x-goog-api-key", settings.apiKey.trim())
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()

        client.newCall(request).execute().use { response ->
            val bodyStr = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw AiApiException(
                    statusCode = response.code,
                    message = formatHttpError("Gemini API", response.code, bodyStr)
                )
            }
            val root = JSONObject(bodyStr)
            val candidates = root.optJSONArray("candidates")
            val firstCandidate = candidates?.optJSONObject(0)
            val parts = firstCandidate?.optJSONObject("content")?.optJSONArray("parts")
            val sb = StringBuilder()
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    sb.append(parts.optJSONObject(i)?.optString("text").orEmpty())
                }
            }
            val text = sb.toString().trim()
            if (text.isBlank()) {
                throw AiApiException(message = "Gemini APIから空の応答が返りました。")
            }
            return text
        }
    }

    private fun callOpenAiCompatible(
        settings: AiApiSettings,
        systemInstruction: String,
        userPrompt: String,
        jsonMode: Boolean
    ): String {
        val baseUrl = settings.effectiveOpenAiBaseUrl
        if (!baseUrl.startsWith("https://") && !baseUrl.startsWith("http://")) {
            throw AiApiException(message = "Base URL は https:// または http:// から始まるURLを入力してください。")
        }
        val endpoint = if (baseUrl.endsWith("/chat/completions")) {
            baseUrl
        } else {
            "$baseUrl/chat/completions"
        }

        fun executeCall(useResponseFormat: Boolean): Pair<Int, String> {
            val messages = JSONArray().apply {
                if (systemInstruction.isNotBlank()) {
                    put(JSONObject().put("role", "system").put("content", systemInstruction))
                }
                put(JSONObject().put("role", "user").put("content", userPrompt))
            }
            val payload = JSONObject().apply {
                put("model", settings.effectiveModelName)
                put("messages", messages)
                put("temperature", if (jsonMode) 0.7 else 0.1)
                if (useResponseFormat) {
                    put("response_format", JSONObject().put("type", "json_object"))
                }
            }

            val request = Request.Builder()
                .url(endpoint)
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer ${settings.apiKey.trim()}")
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()

            client.newCall(request).execute().use { response ->
                return response.code to response.body?.string().orEmpty()
            }
        }

        var (statusCode, bodyStr) = executeCall(useResponseFormat = jsonMode)
        // Some OpenAI-compatible servers reject response_format=json_object with HTTP 400; retry cleanly
        if (jsonMode && statusCode == 400) {
            val retry = executeCall(useResponseFormat = false)
            statusCode = retry.first
            bodyStr = retry.second
        }

        if (statusCode !in 200..299) {
            throw AiApiException(
                statusCode = statusCode,
                message = formatHttpError("OpenAI互換API", statusCode, bodyStr)
            )
        }

        val root = JSONObject(bodyStr)
        val choices = root.optJSONArray("choices")
        val messageObj = choices?.optJSONObject(0)?.optJSONObject("message")
        val content = messageObj?.optString("content").orEmpty().trim()
        if (content.isBlank()) {
            throw AiApiException(message = "AIサーバーから空の応答が返りました。")
        }
        return content
    }

    private fun formatHttpError(providerLabel: String, code: Int, body: String): String {
        val detail = runCatching {
            val obj = JSONObject(body)
            obj.optJSONObject("error")?.optString("message")
                ?.takeIf { it.isNotBlank() }
                ?: obj.optString("message").takeIf { it.isNotBlank() }
        }.getOrNull()?.take(140)

        val base = when (code) {
            400 -> "$providerLabel のリクエスト形式エラー（400）。モデル名や設定をご確認ください。"
            401 -> "APIキーの認証に失敗しました（401）。キーが正しいかご確認ください。"
            403 -> "APIキーにアクセス権限がありません（403）。キーの有効状態や利用制限をご確認ください。"
            404 -> "指定されたモデルまたはURLが見つかりません（404）。モデル名やBase URLをご確認ください。"
            429 -> "APIの利用上限（レート制限またはクォータ）に達しました（429）。少し時間をおくか課金設定をご確認ください。"
            in 500..599 -> "$providerLabel のサーバーが一時的に応答できません（$code）。"
            else -> "$providerLabel でエラーが発生しました（HTTP $code）。"
        }
        return if (detail.isNullOrBlank()) base else "$base\n詳細: $detail"
    }

    companion object {
        fun extractJsonObject(rawText: String): JSONObject? {
            val trimmed = rawText.trim()
            if (trimmed.isBlank()) return null

            // 1. Direct parse
            runCatching { return JSONObject(trimmed) }

            // 2. Strip optional markdown code fences (```json ... ```)
            val cleaned = trimmed
                .removePrefix("```json")
                .removePrefix("```JSON")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            runCatching { return JSONObject(cleaned) }

            // 3. Slice outermost JSON object braces
            val start = cleaned.indexOf('{')
            val end = cleaned.lastIndexOf('}')
            if (start >= 0 && end > start) {
                runCatching { return JSONObject(cleaned.substring(start, end + 1)) }
            }
            return null
        }
    }
}
