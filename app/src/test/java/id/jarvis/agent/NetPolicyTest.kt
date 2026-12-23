package id.jarvis.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetPolicyTest {
    @Test
    fun httpsAlwaysAllowed() {
        assertTrue(UrlPolicy.isAllowedApiBaseUrl("https://jarvisai.to/v1"))
        assertTrue(UrlPolicy.isAllowedApiBaseUrl("https://api.groq.com/openai/v1"))
    }

    @Test
    fun httpOnlyForLocalOrPrivate() {
        assertTrue(UrlPolicy.isAllowedApiBaseUrl("http://127.0.0.1:11434/v1"))
        assertTrue(UrlPolicy.isAllowedApiBaseUrl("http://localhost:20128"))
        assertTrue(UrlPolicy.isAllowedApiBaseUrl("http://192.168.1.100:20128/v1"))
        assertTrue(UrlPolicy.isAllowedApiBaseUrl("http://10.0.0.5:8080/v1"))
        assertTrue(UrlPolicy.isAllowedApiBaseUrl("http://172.16.0.9/v1"))
        assertFalse(UrlPolicy.isAllowedApiBaseUrl("http://api.example.com/v1"))
        assertFalse(UrlPolicy.isAllowedApiBaseUrl("http://8.8.8.8/v1"))
        assertFalse(UrlPolicy.isAllowedApiBaseUrl("ftp://example.com"))
        assertFalse(UrlPolicy.isAllowedApiBaseUrl("bukan url"))
        assertFalse(UrlPolicy.isAllowedApiBaseUrl(""))
    }

    @Test
    fun sseChatDelta() {
        val data = """{"choices":[{"delta":{"content":"halo"}}]}"""
        assertEquals("halo", SseParser.deltaFromData(data, isResponses = false))
        assertEquals("", SseParser.deltaFromData("[DONE]", isResponses = false))
        assertTrue(SseParser.isDone("[DONE]"))
        assertEquals("", SseParser.deltaFromData("not json", isResponses = false))
    }

    @Test
    fun sseResponsesDelta() {
        val data = """{"type":"response.output_text.delta","delta":"hai"}"""
        assertEquals("hai", SseParser.deltaFromData(data, isResponses = true))
        val other = """{"type":"response.created","delta":"hai"}"""
        assertEquals("", SseParser.deltaFromData(other, isResponses = true))
    }

    @Test
    fun errorMessageExtracted() {
        val body = """{"error":{"message":"invalid api key"}}"""
        assertEquals("HTTP 401: invalid api key", SseParser.errorMessage(body, 401))
        assertEquals("HTTP 500", SseParser.errorMessage("", 500))
    }

    @Test
    fun compactHistoryKeepsRecentVerbatim() {
        val history = (1..20).map { ChatTurn("user", "pesan nomor $it " + "x".repeat(400)) }
        val compacted = RouterStore.compactHistory(history, enabled = true)
        assertEquals(18, compacted.size)
        // Last 6 turns untouched.
        assertEquals(history.last().text, compacted.last().text)
        // Older turns truncated.
        assertTrue(compacted.first().text.length <= 261)
        // Disabled = plain takeLast(24).
        assertEquals(20, RouterStore.compactHistory(history, enabled = false).size)
    }

    @Test
    fun estimateTokens() {
        assertEquals(1L, RouterStore.estimateTokens(""))
        assertEquals(25L, RouterStore.estimateTokens("x".repeat(100)))
    }
}
