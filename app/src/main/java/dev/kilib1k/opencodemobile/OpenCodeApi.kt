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
            if (!response.isSuccessful) error("OpenCode API ${response.code} [$method $path]: $responseText")
            responseText
        }
    }

    suspend fun health(): Boolean = runCatching { call("/api/info"); true }.getOrDefault(false)

    suspend fun newSession(directory: String, model: String): String {
        val body = JSONObject().put("location", JSONObject().put("directory", directory))
        if (model.contains("/")) {
            body.put("model", JSONObject()
                .put("providerID", model.substringBefore("/"))
                .put("id", model.substringAfter("/")))
        }
        val response = JSONObject(call("/api/session", "POST", body))
        val data = response.optJSONObject("data") ?: response.optJSONObject("session") ?: response
        val id = data.optString("id").ifBlank { data.optString("sessionID") }
        check(id.matches(Regex("ses_[A-Za-z0-9]+"))) {
            "OpenCode вернул некорректный ID сессии: ${response.toString().take(500)}"
        }
        return id
    }

    suspend fun prompt(id: String, directory: String, text: String, model: String): String {
        require(text.isNotBlank()) { "Сообщение пустое" }

        // This server version wraps PromptInput in the "prompt" field.
        val body = JSONObject()
            .put("prompt", JSONObject().put("text", text))
            .put("delivery", "steer")
        val safeId = enc(id)
        call("/api/session/$safeId/prompt?location[directory]=${enc(directory)}", "POST", body)
        call("/api/experimental/session/$safeId/wait?location[directory]=${enc(directory)}", "POST")
        return call("/api/session/$safeId/message?limit=50&order=desc&location[directory]=${enc(directory)}")
    }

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
