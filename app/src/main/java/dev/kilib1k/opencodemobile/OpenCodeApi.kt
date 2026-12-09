package dev.kilib1k.opencodemobile

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class OpenCodeApi {
    private val http = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(180, TimeUnit.SECONDS).build()
    private val json = "application/json; charset=utf-8".toMediaType()
    private val base = "http://127.0.0.1:4096"

    private suspend fun call(path: String, method: String = "GET", body: JSONObject? = null): String = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(base + path)
        if (body != null) request.method(method, body.toString().toRequestBody(json))
        else if (method != "GET") request.method(method, ByteArray(0).toRequestBody(null))
        http.newCall(request.build()).execute().use { response ->
            val responseText = response.body?.string().orEmpty()
            if (!response.isSuccessful) error("OpenCode API ${response.code}: $responseText")
            responseText
        }
    }

    suspend fun health(): Boolean = runCatching { call("/api/info"); true }.getOrDefault(false)

    suspend fun newSession(directory: String, model: String): String {
        val body = JSONObject()
        if (model.contains("/")) {
            body.put("model", JSONObject()
                .put("providerID", model.substringBefore("/"))
                .put("id", model.substringAfter("/")))
        }
        val response = JSONObject(call("/api/session?location[directory]=${enc(directory)}", "POST", body))
        val data = response.optJSONObject("data") ?: response.optJSONObject("session") ?: response
        val id = data.optString("id").ifBlank { data.optString("sessionID") }
        check(id.matches(Regex("ses_[A-Za-z0-9]+"))) {
            "OpenCode вернул некорректный ID сессии: ${response.toString().take(500)}"
        }
        return id
    }

    suspend fun prompt(id: String, directory: String, text: String, model: String): String {
        require(text.isNotBlank()) { "Сообщение пустое" }

        // OpenCode 2.x expects PromptInput as an object under the prompt property.
        val body = JSONObject()
            .put("prompt", JSONObject().put("text", text))
            .put("delivery", "steer")

        val safeId = enc(id)
        call("/api/session/$safeId/prompt?location[directory]=${enc(directory)}", "POST", body)
        call("/api/experimental/session/$safeId/wait?location[directory]=${enc(directory)}", "POST")

        val messages = call("/api/session/$safeId/message?limit=50&order=desc&location[directory]=${enc(directory)}")
        return extractAssistantText(messages)
    }

    private fun extractAssistantText(raw: String): String = runCatching {
        val root = JSONObject(raw)
        val items = root.optJSONArray("data") ?: root.optJSONArray("items") ?: root.optJSONArray("messages") ?: root.optJSONArray("content")
        val candidates = if (items != null) (0 until items.length()).mapNotNull { items.optJSONObject(it) } else listOf(root)
        val assistant = candidates.firstOrNull {
            it.optString("type") == "assistant" || it.optString("role") == "assistant"
        } ?: candidates.firstOrNull()
        if (assistant == null) return@runCatching raw

        val parts = assistant.optJSONArray("parts") ?: assistant.optJSONArray("content")
        if (parts == null) {
            assistant.optString("text").takeIf { it.isNotBlank() } ?: assistant.toString()
        } else buildString {
            for (i in 0 until parts.length()) {
                val part = parts.optJSONObject(i) ?: continue
                when (part.optString("type")) {
                    "text" -> append(part.optString("text")).append('\n')
                    "reasoning" -> append("[REASONING] ").append(part.optString("text")).append('\n')
                    "tool" -> append("[TOOL] ").append(part.optString("name", "tool")).append('\n')
                }
            }
        }.ifBlank { assistant.toString() }
    }.getOrDefault(raw)

    suspend fun providers() = JSONObject(call("/api/provider"))
    suspend fun models() = call("/api/model")

    suspend fun connect(id: String, key: String) {
        val body = JSONObject().put("fields", JSONObject().put("key", key))
        runCatching { call("/api/integration/$id/connect/key", "POST", body) }
            .getOrElse { call("/auth/$id", "PUT", JSONObject().put("type", "api").put("key", key)) }
    }

    suspend fun listFiles(directory: String, path: String): JSONObject =
        JSONObject(call("/api/fs/list?path=${enc(path)}&location[directory]=${enc(directory)}"))

    suspend fun readFile(directory: String, path: String): String =
        call("/api/fs/read/${path.removePrefix(directory).trimStart('/').split("/").joinToString("/") { enc(it) }}?location[directory]=${enc(directory)}")

    private fun enc(value: String) = URLEncoder.encode(value, "UTF-8")
}
