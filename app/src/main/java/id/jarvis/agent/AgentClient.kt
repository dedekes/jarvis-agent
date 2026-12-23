package id.jarvis.agent

import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * HTTP transport on OkHttp (Apache-2.0): connection pooling, HTTP/2,
 * clean call cancellation when the user stops generation.
 * The Authorization header is never logged anywhere.
 */
object AgentClient {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        // Streaming responses can pause between tokens; the read timeout is
        // per-read, so a generous value avoids killing slow generations.
        .readTimeout(120, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val healthClient: OkHttpClient = client.newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    data class StreamCallbacks(
        val onDelta: (String) -> Unit,
        val onCall: (Call) -> Unit = {},
        val isCancelled: () -> Boolean = { false }
    )

    data class CallResult(val text: String, val usage: TokenUsage?)

    fun callAgent(
        agent: AgentProfile,
        history: List<ChatTurn>,
        callbacks: StreamCallbacks,
        skills: List<SkillText> = emptyList()
    ): String = callAgentWithUsage(agent, history, callbacks, skills).text

    fun callAgentWithUsage(
        agent: AgentProfile,
        history: List<ChatTurn>,
        callbacks: StreamCallbacks,
        skills: List<SkillText> = emptyList()
    ): CallResult {
        val base = UrlPolicy.requireAllowedApiBaseUrl(agent.baseUrl, agent.name)
        if (agent.apiKey.isBlank() && !UrlPolicy.isLocalOrPrivateHost(hostOf(base))) {
            throw Exception("API key belum diatur untuk ${agent.name}")
        }
        if (agent.model.isBlank()) throw Exception("Model belum diatur untuk ${agent.name}")

        val systemPrompt = buildString {
            if (agent.soul.isNotBlank()) {
                append(agent.soul.trim())
            } else {
                append("You are ${agent.name}, a concise, helpful, and honest personal AI agent.")
            }
            if (agent.memory.isNotBlank()) {
                append("\n\nUser memory:\n")
                append(agent.memory.trim())
            }
            append(SkillPrompt.buildBlock(skills))
        }

        val isResponses = agent.providerType == "responses"
        val endpoint = if (isResponses) "$base/responses" else "$base/chat/completions"

        val messages = JSONArray()
        messages.put(JSONObject().put("role", "system").put("content", systemPrompt))
        history.takeLast(24).forEach {
            val role = if (it.role == "user" || it.role == "assistant") it.role else "user"
            messages.put(JSONObject().put("role", role).put("content", it.text))
        }

        val payload = if (isResponses) {
            JSONObject()
                .put("model", agent.model)
                .put("input", messages)
                .put("stream", true)
        } else {
            JSONObject()
                .put("model", agent.model)
                .put("messages", messages)
                .put("stream", true)
                .put("stream_options", JSONObject().put("include_usage", true))
        }

        val request = Request.Builder()
            .url(endpoint)
            .post(payload.toString().toRequestBody(jsonMedia))
            .header("Accept", "text/event-stream, application/json")
            .header("User-Agent", "JARVIS-Android")
            .apply {
                if (agent.apiKey.isNotBlank()) {
                    header("Authorization", "Bearer ${agent.apiKey}")
                }
            }
            .build()

        val call = client.newCall(request)
        callbacks.onCall(call)

        call.execute().use { response ->
            val body = response.body ?: throw Exception("Respons kosong dari provider")
            if (!response.isSuccessful) {
                val errText = try {
                    body.string().take(2_000)
                } catch (_: Exception) {
                    ""
                }
                throw Exception(SseParser.errorMessage(errText, response.code))
            }

            val contentType = body.contentType()?.toString()?.lowercase().orEmpty()
            val answer = StringBuilder()
            var usage: TokenUsage? = null

            if (contentType.contains("application/json") && !contentType.contains("event-stream")) {
                val rawBody = body.string()
                usage = try { UsageParser.fromJson(JSONObject(rawBody)) } catch (_: Exception) { null }
                val text = parseNonStreaming(rawBody, isResponses)
                if (text.isNotEmpty()) {
                    answer.append(text)
                    callbacks.onDelta(answer.toString())
                }
            } else {
                val source = body.source()
                while (true) {
                    if (callbacks.isCancelled()) break
                    val line = source.readUtf8Line() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (SseParser.isDone(data)) break
                    UsageParser.fromSseData(data)?.let { usage = it }
                    val chunk = SseParser.deltaFromData(data, isResponses)
                    if (chunk.isNotEmpty()) {
                        answer.append(chunk)
                        callbacks.onDelta(answer.toString())
                    }
                }
            }

            val finalText = answer.toString().ifBlank {
                if (callbacks.isCancelled()) "(Dihentikan)" else "Tidak ada teks terbaca dari provider."
            }
            return CallResult(finalText, usage)
        }
    }

    private fun hostOf(url: String): String = try {
        java.net.URI(url).host.orEmpty()
    } catch (_: Exception) {
        ""
    }

    private fun parseNonStreaming(raw: String, isResponses: Boolean): String {
        return try {
            val obj = JSONObject(raw)
            if (isResponses) {
                val outText = obj.optString("output_text")
                if (outText.isNotBlank()) return outText
                val out = obj.optJSONArray("output") ?: return ""
                val sb = StringBuilder()
                for (i in 0 until out.length()) {
                    val content = out.getJSONObject(i).optJSONArray("content") ?: continue
                    for (j in 0 until content.length()) {
                        val part = content.getJSONObject(j)
                        if (part.has("text")) sb.append(part.optString("text"))
                    }
                }
                sb.toString()
            } else {
                val choices = obj.optJSONArray("choices") ?: return ""
                if (choices.length() == 0) return ""
                choices.getJSONObject(0).optJSONObject("message")?.optString("content").orEmpty()
            }
        } catch (_: Exception) {
            ""
        }
    }

    data class HealthResult(
        val ok: Boolean,
        val statusLabel: String,
        val latencyMs: Long,
        val code: Int,
        val detail: String
    )

    fun pingAgent(agent: AgentProfile): HealthResult {
        if (agent.isWeb) {
            val urlStr = agent.webUrl.trim()
            if (urlStr.isBlank()) return HealthResult(false, "NO URL", 0L, 0, "Web URL kosong")
            if (!urlStr.startsWith("https://") && !urlStr.startsWith("http://")) {
                return HealthResult(false, "BAD URL", 0L, 0, "Web URL harus http(s)")
            }
            return ping(urlStr, apiKey = "", webMode = true)
        }

        val base = agent.baseUrl.trim().trimEnd('/')
        if (base.isBlank()) return HealthResult(false, "NO URL", 0L, 0, "Base URL kosong")
        if (!UrlPolicy.isAllowedApiBaseUrl(base)) {
            return HealthResult(false, "UNSAFE URL", 0L, 0, "HTTP hanya untuk localhost/LAN")
        }
        if (agent.apiKey.isBlank() && !UrlPolicy.isLocalOrPrivateHost(hostOf(base))) {
            return HealthResult(false, "NO KEY", 0L, 0, "API key belum diisi")
        }
        return ping("$base/models", apiKey = agent.apiKey, webMode = false)
    }

    private fun ping(url: String, apiKey: String, webMode: Boolean): HealthResult {
        val t0 = System.currentTimeMillis()
        return try {
            val request = Request.Builder()
                .url(url)
                .get()
                .header("Accept", "application/json")
                .header("User-Agent", "JARVIS-Android")
                .apply {
                    if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey")
                }
                .build()
            healthClient.newCall(request).execute().use { response ->
                val code = response.code
                val ms = System.currentTimeMillis() - t0
                when {
                    code in 200..299 -> HealthResult(true, "ONLINE", ms, code, "HTTP $code · ${ms}ms")
                    webMode && code in 300..399 -> HealthResult(true, "ONLINE", ms, code, "HTTP $code · ${ms}ms")
                    code == 401 || code == 403 -> HealthResult(false, "AUTH ERR", ms, code, "HTTP $code · Cek API key")
                    code == 429 -> HealthResult(false, "429 LIMIT", ms, code, "HTTP 429 · Rate limited")
                    !webMode && code == 404 -> HealthResult(true, "REACHABLE", ms, code, "Host aktif (no /models)")
                    else -> HealthResult(false, "HTTP $code", ms, code, "HTTP $code · ${ms}ms")
                }
            }
        } catch (e: Exception) {
            val ms = System.currentTimeMillis() - t0
            HealthResult(false, "OFFLINE", ms, 0, (e.message ?: "Connection failed").take(80))
        }
    }
}
