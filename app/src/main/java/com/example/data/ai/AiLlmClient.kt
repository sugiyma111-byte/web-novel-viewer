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
import java.util.Locale
import java.util.concurrent.TimeUnit

class AiApiException(
    val statusCode: Int? = null,
    override val message: String
) : IOException(message)

/**
 * Lightweight OkHttp-based LLM client supporting both Google Gemini REST API
 * (including Gemini 4 Hydrogen thinking models) and OpenAI / OpenAI-compatible APIs
 * (including GPT-6 family models via Chat Completions with automatic Responses API fallback).
 */
class AiLlmClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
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
            if (jsonMode) {
                put(
                    "generationConfig",
                    JSONObject().put("responseMimeType", "application/json")
                )
            }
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
            val text = extractGeminiResponseText(bodyStr)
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

        // If the user explicitly entered a /responses endpoint, call Responses API directly.
        if (baseUrl.endsWith("/responses")) {
            return callOpenAiResponsesApi(
                endpoint = baseUrl,
                settings = settings,
                systemInstruction = systemInstruction,
                userPrompt = userPrompt,
                jsonMode = jsonMode
            )
        }

        val chatEndpoint = if (baseUrl.endsWith("/chat/completions")) {
            baseUrl
        } else {
            "$baseUrl/chat/completions"
        }

        fun executeChatCall(useResponseFormat: Boolean): Pair<Int, String> {
            val messages = JSONArray().apply {
                if (systemInstruction.isNotBlank()) {
                    put(JSONObject().put("role", "system").put("content", systemInstruction))
                }
                put(JSONObject().put("role", "user").put("content", userPrompt))
            }
            // Intentionally omit `temperature` so reasoning/GPT-6/GPT-5/o-series models
            // never fail with HTTP 400 "Unsupported value: 'temperature'".
            val payload = JSONObject().apply {
                put("model", settings.effectiveModelName)
                put("messages", messages)
                if (useResponseFormat) {
                    put("response_format", JSONObject().put("type", "json_object"))
                }
            }

            val request = Request.Builder()
                .url(chatEndpoint)
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer ${settings.apiKey.trim()}")
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()

            client.newCall(request).execute().use { response ->
                return response.code to response.body?.string().orEmpty()
            }
        }

        var (statusCode, bodyStr) = executeChatCall(useResponseFormat = jsonMode)

        // If the model only supports /v1/responses, transparently fall back to Responses API.
        if ((statusCode == 400 || statusCode == 404) &&
            !baseUrl.endsWith("/chat/completions") &&
            shouldFallbackToResponsesApi(bodyStr)
        ) {
            return callOpenAiResponsesApi(
                endpoint = "$baseUrl/responses",
                settings = settings,
                systemInstruction = systemInstruction,
                userPrompt = userPrompt,
                jsonMode = jsonMode
            )
        }

        // Some OpenAI-compatible servers reject response_format=json_object with HTTP 400; retry without it.
        if (jsonMode && statusCode == 400) {
            val retry = executeChatCall(useResponseFormat = false)
            statusCode = retry.first
            bodyStr = retry.second
        }

        if (statusCode !in 200..299) {
            val extraHint = if (statusCode == 404 || (statusCode == 403 && bodyStr.contains("model", ignoreCase = true))) {
                fetchOpenAiModelHint(baseUrl, settings.apiKey.trim())
            } else {
                null
            }
            throw AiApiException(
                statusCode = statusCode,
                message = formatHttpError("OpenAI互換API", statusCode, bodyStr, extraHint)
            )
        }

        val text = extractOpenAiChatText(bodyStr)
        if (text.isBlank()) {
            throw AiApiException(message = "AIサーバーから空の応答が返りました。")
        }
        return text
    }

    private fun callOpenAiResponsesApi(
        endpoint: String,
        settings: AiApiSettings,
        systemInstruction: String,
        userPrompt: String,
        jsonMode: Boolean
    ): String {
        fun executeResponsesCall(useJsonFormat: Boolean): Pair<Int, String> {
            val payload = JSONObject().apply {
                put("model", settings.effectiveModelName)
                if (systemInstruction.isNotBlank()) {
                    put("instructions", systemInstruction)
                }
                put("input", userPrompt)
                if (useJsonFormat) {
                    put(
                        "text",
                        JSONObject().put("format", JSONObject().put("type", "json_object"))
                    )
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

        var (statusCode, bodyStr) = executeResponsesCall(useJsonFormat = jsonMode)
        if (jsonMode && statusCode == 400) {
            val retry = executeResponsesCall(useJsonFormat = false)
            statusCode = retry.first
            bodyStr = retry.second
        }

        if (statusCode !in 200..299) {
            val baseForModels = endpoint.removeSuffix("/responses")
            val extraHint = if (statusCode == 404 || (statusCode == 403 && bodyStr.contains("model", ignoreCase = true))) {
                fetchOpenAiModelHint(baseForModels, settings.apiKey.trim())
            } else {
                null
            }
            throw AiApiException(
                statusCode = statusCode,
                message = formatHttpError("OpenAI API", statusCode, bodyStr, extraHint)
            )
        }

        val text = extractOpenAiResponsesText(bodyStr)
        if (text.isBlank()) {
            throw AiApiException(message = "OpenAI Responses APIから空の応答が返りました。")
        }
        return text
    }

    private fun fetchOpenAiModelHint(baseUrl: String, apiKey: String): String? = runCatching {
        val modelsEndpoint = "${baseUrl.trimEnd('/')}/models"
        val request = Request.Builder()
            .url(modelsEndpoint)
            .header("Authorization", "Bearer $apiKey")
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@runCatching null
            val body = response.body?.string().orEmpty()
            val data = JSONObject(body).optJSONArray("data") ?: return@runCatching null
            val ids = (0 until data.length())
                .mapNotNull { data.optJSONObject(it)?.optString("id")?.takeIf { id -> id.isNotBlank() } }
                .filter { id ->
                    val lower = id.lowercase(Locale.ROOT)
                    (lower.startsWith("gpt-") || lower.startsWith("o3") || lower.startsWith("o4")) &&
                        !lower.contains("audio") &&
                        !lower.contains("realtime") &&
                        !lower.contains("image") &&
                        !lower.contains("tts") &&
                        !lower.contains("transcribe")
                }
                .distinct()
                .sortedDescending()
                .take(5)
            if (ids.isNotEmpty()) {
                "このキーで利用可能なモデル例: ${ids.joinToString(", ")}"
            } else {
                null
            }
        }
    }.getOrNull()

    private fun formatHttpError(
        providerLabel: String,
        code: Int,
        body: String,
        extraHint: String? = null
    ): String {
        val detail = runCatching {
            val obj = JSONObject(body)
            obj.optJSONObject("error")?.optString("message")
                ?.takeIf { it.isNotBlank() }
                ?: obj.optString("message").takeIf { it.isNotBlank() }
        }.getOrNull()?.take(260)

        val base = when (code) {
            400 -> "$providerLabel のリクエスト形式エラー（400）。モデル名や設定をご確認ください。"
            401 -> "APIキーの認証に失敗しました（401）。キーが正しいかご確認ください。"
            403 -> "APIキーにアクセス権限がありません（403）。キーの有効状態や利用制限をご確認ください。"
            404 -> "指定されたモデルまたはURLが見つかりません（404）。モデル名やBase URLをご確認ください。"
            429 -> "APIの利用上限（レート制限または残高不足）に達しました（429）。少し時間をおくか課金設定をご確認ください。"
            in 500..599 -> "$providerLabel のサーバーが一時的に応答できません（$code）。"
            else -> "$providerLabel でエラーが発生しました（HTTP $code）。"
        }

        return buildString {
            append(base)
            if (!detail.isNullOrBlank()) {
                append("\n詳細: ")
                append(detail)
            }
            if (!extraHint.isNullOrBlank()) {
                append("\n")
                append(extraHint)
            }
        }
    }

    companion object {
        fun shouldFallbackToResponsesApi(errorBody: String): Boolean {
            val lower = errorBody.lowercase(Locale.ROOT)
            return lower.contains("v1/responses") ||
                lower.contains("responses endpoint") ||
                lower.contains("responses api") ||
                lower.contains("not a chat model") ||
                lower.contains("only supported in v1/responses") ||
                lower.contains("not supported in the v1/chat/completions") ||
                lower.contains("does not support chat completions")
        }

        fun extractGeminiResponseText(bodyStr: String): String {
            val root = JSONObject(bodyStr)
            val candidates = root.optJSONArray("candidates") ?: return ""
            val firstCandidate = candidates.optJSONObject(0) ?: return ""
            val parts = firstCandidate.optJSONObject("content")?.optJSONArray("parts") ?: return ""

            val answerBuilder = StringBuilder()
            val fallbackBuilder = StringBuilder()
            for (i in 0 until parts.length()) {
                val part = parts.optJSONObject(i) ?: continue
                val text = part.optString("text").orEmpty()
                if (text.isEmpty()) continue
                fallbackBuilder.append(text)
                if (!part.optBoolean("thought", false)) {
                    answerBuilder.append(text)
                }
            }
            return answerBuilder.toString().trim().ifBlank { fallbackBuilder.toString().trim() }
        }

        fun extractOpenAiChatText(bodyStr: String): String {
            val root = JSONObject(bodyStr)
            val choices = root.optJSONArray("choices") ?: return ""
            val messageObj = choices.optJSONObject(0)?.optJSONObject("message") ?: return ""
            val rawContent = messageObj.opt("content")
            return when (rawContent) {
                is String -> rawContent.trim()
                is JSONArray -> {
                    val sb = StringBuilder()
                    for (i in 0 until rawContent.length()) {
                        val part = rawContent.optJSONObject(i) ?: continue
                        val partText = part.optString("text").orEmpty()
                        if (partText.isNotEmpty()) sb.append(partText)
                    }
                    sb.toString().trim()
                }
                else -> ""
            }
        }

        fun extractOpenAiResponsesText(bodyStr: String): String {
            val root = JSONObject(bodyStr)
            val topLevel = root.optString("output_text").trim()
            if (topLevel.isNotBlank()) return topLevel

            val output = root.optJSONArray("output") ?: return ""
            val sb = StringBuilder()
            for (i in 0 until output.length()) {
                val item = output.optJSONObject(i) ?: continue
                if (item.optString("type") == "reasoning") continue
                val content = item.optJSONArray("content") ?: continue
                for (j in 0 until content.length()) {
                    val block = content.optJSONObject(j) ?: continue
                    val type = block.optString("type")
                    if (type == "output_text" || type == "text" || type.isBlank()) {
                        val text = block.optString("text").orEmpty()
                        if (text.isNotEmpty()) sb.append(text)
                    }
                }
            }
            return sb.toString().trim()
        }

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
