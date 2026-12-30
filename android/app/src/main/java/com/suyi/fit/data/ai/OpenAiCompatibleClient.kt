package com.suyi.fit.data.ai

import com.suyi.fit.data.backup.Json
import com.suyi.fit.data.backup.array
import com.suyi.fit.data.backup.asObject
import com.suyi.fit.data.backup.obj
import com.suyi.fit.data.backup.string
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class HttpResponse(val code: Int, val body: String)

fun interface AiHttpTransport {
    suspend fun execute(method: String, url: String, apiKey: String, body: String?): HttpResponse
}

/**
 * 零新增依赖的 OpenAI Compatible API 客户端（DeepSeek / OpenAI / 任意兼容端点）。
 * 禁止将 API Key 写入日志或错误信息。
 */
class OpenAiCompatibleClient(
    private val transport: AiHttpTransport = DefaultAiHttpTransport
) {

    suspend fun listModels(baseUrl: String, apiKey: String): Result<List<String>> {
        val endpoint = normalizeBaseUrl(baseUrl)
        if (endpoint.isBlank() || apiKey.isBlank()) {
            return Result.failure(IllegalArgumentException("请先填写 Base URL 和 API Key"))
        }
        return runCatching {
            val res = transport.execute("GET", "$endpoint/models", apiKey, null)
            if (res.code !in 200..299) {
                error(parseErrorMessage(res.code))
            }
            val root = Json.parse(res.body)?.asObject() ?: error("模型列表响应不是有效 JSON")
            val models = root.array("data")
                .mapNotNull { it.asObject()?.string("id")?.trim()?.takeIf { id -> id.isNotEmpty() } }
                .distinct()
                .sorted()
            if (models.isEmpty()) error("未返回可用模型列表")
            models
        }
    }

    suspend fun testConnection(baseUrl: String, apiKey: String, model: String): Result<String> {
        val endpoint = normalizeBaseUrl(baseUrl)
        if (endpoint.isBlank() || apiKey.isBlank()) {
            return Result.failure(IllegalArgumentException("请先填写 Base URL 和 API Key"))
        }
        val targetModel = model.trim()
        if (targetModel.isBlank()) {
            return listModels(endpoint, apiKey).map { models -> "连接成功（发现 ${models.size} 个模型）" }
        }
        return runCatching {
            val payload = Json.write(
                Json.obj(
                    "model" to Json.str(targetModel),
                    "messages" to Json.arr(
                        listOf(
                            Json.obj("role" to Json.str("user"), "content" to Json.str("Reply OK"))
                        )
                    ),
                    "max_tokens" to Json.int(8),
                    "temperature" to Json.num(0.0)
                )
            )
            val res = transport.execute("POST", "$endpoint/chat/completions", apiKey, payload)
            if (res.code !in 200..299) {
                error(parseErrorMessage(res.code))
            }
            val content = extractChatContent(res.body) ?: error("响应格式异常")
            "连接成功（$targetModel · ${content.take(24)}）"
        }
    }

    suspend fun completeText(
        baseUrl: String, apiKey: String, model: String, systemPrompt: String, userPrompt: String
    ): Result<String> = runCatching {
        val endpoint = normalizeBaseUrl(baseUrl)
        require(endpoint.isNotBlank() && apiKey.isNotBlank() && model.isNotBlank()) { "请先完善 AI 设置" }
        val body = buildChatPayload(model.trim(), systemPrompt, userPrompt, useJsonFormat = false)
        val res = transport.execute("POST", "$endpoint/chat/completions", apiKey, body)
        if (res.code !in 200..299) error(parseErrorMessage(res.code))
        extractChatContent(res.body) ?: error("模型未返回有效文本内容")
    }

    suspend fun completeStructured(
        baseUrl: String,
        apiKey: String,
        model: String,
        systemPrompt: String,
        userPrompt: String
    ): Result<String> {
        val endpoint = normalizeBaseUrl(baseUrl)
        if (endpoint.isBlank() || apiKey.isBlank() || model.isBlank()) {
            return Result.failure(IllegalArgumentException("请完善 AI API 配置（URL / Key / 模型）"))
        }
        return runCatching {
            val bodyWithFormat = buildChatPayload(model.trim(), systemPrompt, userPrompt, useJsonFormat = true)
            var res = transport.execute("POST", "$endpoint/chat/completions", apiKey, bodyWithFormat)
            if (res.code in listOf(400, 422) && res.body.contains("response_format", ignoreCase = true)) {
                val fallbackBody = buildChatPayload(model.trim(), systemPrompt, userPrompt, useJsonFormat = false)
                res = transport.execute("POST", "$endpoint/chat/completions", apiKey, fallbackBody)
            }
            if (res.code !in 200..299) {
                error(parseErrorMessage(res.code))
            }
            extractChatContent(res.body) ?: error("模型未返回有效文本内容")
        }
    }

    private fun buildChatPayload(
        model: String,
        systemPrompt: String,
        userPrompt: String,
        useJsonFormat: Boolean
    ): String {
        val fields = linkedMapOf(
            "model" to Json.str(model),
            "messages" to Json.arr(
                listOf(
                    Json.obj("role" to Json.str("system"), "content" to Json.str(systemPrompt)),
                    Json.obj("role" to Json.str("user"), "content" to Json.str(userPrompt))
                )
            ),
            "temperature" to Json.num(0.2)
        )
        if (useJsonFormat) {
            fields["response_format"] = Json.obj("type" to Json.str("json_object"))
        }
        return Json.write(com.suyi.fit.data.backup.JsonValue.Obj(fields))
    }

    private fun extractChatContent(raw: String): String? {
        val root = Json.parse(raw)?.asObject() ?: return null
        val firstChoice = root.array("choices").firstOrNull()?.asObject() ?: return null
        if (firstChoice.string("finish_reason") == "length") error("模型回复被截断，请缩小本次调整范围")
        return firstChoice.obj("message")?.string("content")?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun parseErrorMessage(code: Int): String = when (code) {
        401, 403 -> "接口拒绝访问，请检查 API Key 和模型权限（HTTP $code）"
        404 -> "未找到接口或模型，请检查 API 地址与模型名称（HTTP 404）"
        429 -> "请求受限，请检查额度或稍后重试（HTTP 429）"
        else -> "API 请求失败 (HTTP $code)"
    }

    companion object {
        fun normalizeBaseUrl(raw: String): String = raw.trim().trimEnd('/').removeSuffix("/chat/completions")
    }
}

private object DefaultAiHttpTransport : AiHttpTransport {
    override suspend fun execute(method: String, url: String, apiKey: String, body: String?): HttpResponse =
        withContext(Dispatchers.IO) {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 15_000
                readTimeout = 60_000
                setRequestProperty("Authorization", "Bearer $apiKey")
                setRequestProperty("Accept", "application/json")
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
            }
            try {
                if (body != null) {
                    conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                    val buffer = CharArray(8192)
                    buildString {
                        while (true) {
                            val n = reader.read(buffer)
                            if (n < 0) break
                            check(length + n <= 1_048_576) { "接口返回内容过大，请缩小请求范围" }
                            append(buffer, 0, n)
                        }
                    }
                }.orEmpty()
                HttpResponse(code, text)
            } finally {
                conn.disconnect()
            }
        }
}
