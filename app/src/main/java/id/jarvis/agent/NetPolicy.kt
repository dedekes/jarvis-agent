package id.jarvis.agent

import org.json.JSONObject
import java.net.URI

/**
 * Pure, unit-testable helpers: URL safety policy and SSE chunk parsing.
 */
object UrlPolicy {
    /**
     * API keys must only travel over HTTPS, except to loopback / private-LAN
     * endpoints (local 9Router, Ollama, Hermes gateway on the home network).
     */
    fun isAllowedApiBaseUrl(raw: String): Boolean {
        val uri = try {
            URI(raw.trim())
        } catch (_: Exception) {
            return false
        }
        val host = uri.host?.lowercase() ?: return false
        return when (uri.scheme?.lowercase()) {
            "https" -> true
            "http" -> isLocalOrPrivateHost(host)
            else -> false
        }
    }

    fun isLocalOrPrivateHost(host: String): Boolean {
        val h = host.lowercase().trim('[', ']')
        if (h == "localhost" || h == "::1" || h.endsWith(".local")) return true
        val parts = h.split(".")
        if (parts.size != 4) return false
        val octets = parts.map { it.toIntOrNull() ?: return false }
        if (octets.any { it !in 0..255 }) return false
        return when {
            octets[0] == 127 -> true // loopback
            octets[0] == 10 -> true // private
            octets[0] == 192 && octets[1] == 168 -> true // private
            octets[0] == 172 && octets[1] in 16..31 -> true // private
            octets[0] == 100 && octets[1] in 64..127 -> true // CGNAT (Tailscale)
            else -> false
        }
    }

    fun requireAllowedApiBaseUrl(raw: String, agentName: String): String {
        val base = raw.trim().trimEnd('/')
        require(base.isNotEmpty()) { "Base URL kosong untuk $agentName" }
        require(isAllowedApiBaseUrl(base)) {
            "Base URL harus HTTPS (HTTP hanya untuk localhost/LAN): $base"
        }
        return base
    }
}

object SseParser {
    /** Extracts the text delta from one SSE `data:` payload, or "" if none. */
    fun deltaFromData(data: String, isResponses: Boolean): String {
        val trimmed = data.trim()
        if (trimmed.isEmpty() || trimmed == "[DONE]") return ""
        return try {
            val obj = JSONObject(trimmed)
            if (isResponses) {
                when (obj.optString("type")) {
                    "response.output_text.delta" -> obj.optString("delta")
                    else -> ""
                }
            } else {
                val choices = obj.optJSONArray("choices") ?: return ""
                if (choices.length() == 0) return ""
                val first = choices.getJSONObject(0)
                val delta = first.optJSONObject("delta")
                val content = delta?.optString("content").orEmpty()
                if (content.isNotEmpty()) {
                    content
                } else {
                    // Some providers send the full message in the last chunk.
                    first.optJSONObject("message")?.optString("content").orEmpty()
                }
            }
        } catch (_: Exception) {
            ""
        }
    }

    /** True when the stream signalled completion. */
    fun isDone(data: String): Boolean = data.trim() == "[DONE]"

    /** Extracts a human-readable error message from a provider error body. */
    fun errorMessage(body: String, httpCode: Int): String {
        val fallback = "HTTP $httpCode"
        if (body.isBlank()) return fallback
        return try {
            val obj = JSONObject(body)
            val err = obj.optJSONObject("error")
            val msg = err?.optString("message").orEmpty()
                .ifBlank { obj.optString("message") }
                .ifBlank { obj.optString("detail") }
            if (msg.isBlank()) "$fallback: ${body.take(200)}" else "$fallback: ${msg.take(300)}"
        } catch (_: Exception) {
            "$fallback: ${body.take(200)}"
        }
    }
}
