package dev.kilib1k.opencodemobile

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class OpenCodeApi {
    private val http = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(180, TimeUnit.SECONDS).build()
    private val json = "application/json; charset=utf-8".toMediaType()
    private val base = "http://127.0.0.1:4096"
    private suspend fun call(path: String, method: String = "GET", body: JSONObject? = null): String = withContext(Dispatchers.IO) {
        val b = Request.Builder().url(base + path)
        if (body != null) b.method(method, body.toString().toRequestBody(json))
        else if (method != "GET") b.method(method, ByteArray(0).toRequestBody(null))
        http.newCall(b.build()).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) error("OpenCode API ${r.code}: $text")
            text
        }
    }
    suspend fun health(): Boolean = runCatching { call("/api/info"); true }.getOrDefault(false)
    suspend fun newSession(directory: String): String =
        JSONObject(call("/api/session", "POST", JSONObject().put("directory", directory))).optString("id")

    suspend fun prompt(id: String, directory: String, text: String, model: String): String {
        val body = JSONObject().put("parts", JSONArray().put(JSONObject().put("type", "text").put("text", text)))
        if (model.contains("/")) body.put("model", JSONObject().put("providerID", model.substringBefore("/")).put("id", model.substringAfter("/")))
        call("/api/session/$id/prompt", "POST", body)
        call("/api/experimental/session/$id/wait", "POST")
        return call("/api/session/$id/message?limit=30&order=desc")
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
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
}
