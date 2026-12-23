package id.jarvis.agent

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object AgentClient {
    data class StreamCallbacks(
        val onDelta: (String) -> Unit,
        val onConnection: (HttpURLConnection) -> Unit = {},
        val isCancelled: () -> Boolean = { false }
    )

    fun callAgent(
        agent: AgentProfile,
        history: List<ChatTurn>,
        callbacks: StreamCallbacks
    ): String {
        val base = agent.baseUrl.trim().trimEnd('/')
        if (base.isEmpty()) throw Exception("Base URL kosong untuk ${agent.name}")
        if (agent.apiKey.isBlank()) throw Exception("API key belum diatur untuk ${agent.name}")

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
        }

        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20000
            readTimeout = 90000
            doOutput = true
            setRequestProperty("Authorization", "Bearer ${agent.apiKey}")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "text/event-stream, application/json")
        }
        callbacks.onConnection(conn)

        conn.outputStream.use {
            it.write(payload.toString().toByteArray(Charsets.UTF_8))
        }

        val code = conn.responseCode
        if (code !in 200..299) {
            val err = conn.errorStream?.bufferedReader()?.readText()?.take(400).orEmpty()
            throw Exception("HTTP $code: $err")
        }

        val contentType = conn.contentType.orEmpty().lowercase()
        val answer = StringBuilder()

        if (contentType.contains("application/json") && !contentType.contains("event-stream")) {
            val raw = conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
            val text = parseNonStreaming(raw, isResponses)
            if (text.isNotEmpty()) {
                answer.append(text)
                callbacks.onDelta(answer.toString())
            }
        } else {
            conn.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    if (callbacks.isCancelled()) break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data.isEmpty() || data == "[DONE]") break
                    try {
                        val obj = JSONObject(data)
                        val chunk = if (isResponses) {
                            if (obj.optString("type") == "response.output_text.delta") obj.optString("delta") else ""
                        } else {
                            val choices = obj.optJSONArray("choices")
                            if (choices != null && choices.length() > 0) {
                                choices.getJSONObject(0).optJSONObject("delta")?.optString("content").orEmpty()
                            } else ""
                        }
                        if (chunk.isNotEmpty()) {
                            answer.append(chunk)
                            callbacks.onDelta(answer.toString())
                        }
                    } catch (_: Exception) {}
                }
            }
        }

        return answer.toString().ifBlank {
            if (callbacks.isCancelled()) "(Dihentikan)" else "Tidak ada teks terbaca dari provider."
        }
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
}
