package id.jarvis.agent

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AgentClientTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun agent(baseUrl: String) = AgentProfile(
        id = "test", name = "Test", providerType = "chat_completions",
        baseUrl = baseUrl, model = "test-model", apiKey = "sk-test",
        memory = "", soul = "", colorHex = "#000000", glyph = "●"
    )

    @Test
    fun streamsChatCompletions() {
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    "data: {\"choices\":[{\"delta\":{\"content\":\"ha\"}}]}\n\n" +
                        "data: {\"choices\":[{\"delta\":{\"content\":\"lo\"}}]}\n\n" +
                        "data: [DONE]\n\n"
                )
        )
        val base = server.url("/v1").toString().trimEnd('/')
        val deltas = mutableListOf<String>()
        val out = AgentClient.callAgent(
            agent(base),
            listOf(ChatTurn("user", "hai")),
            AgentClient.StreamCallbacks(onDelta = { deltas.add(it) })
        )
        assertEquals("halo", out)
        assertEquals(listOf("ha", "halo"), deltas)
        val recorded = server.takeRequest()
        assertEquals("Bearer sk-test", recorded.getHeader("Authorization"))
    }

    @Test
    fun httpErrorSurfacesProviderMessage() {
        server.enqueue(
            MockResponse().setResponseCode(401)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"error":{"message":"invalid api key"}}""")
        )
        val base = server.url("/v1").toString().trimEnd('/')
        try {
            AgentClient.callAgent(
                agent(base),
                listOf(ChatTurn("user", "hai")),
                AgentClient.StreamCallbacks(onDelta = {})
            )
            throw AssertionError("harusnya throw")
        } catch (e: Exception) {
            assertTrue(e.message!!.contains("401"))
            assertTrue(e.message!!.contains("invalid api key"))
        }
    }

    @Test
    fun plainHttpPublicUrlRejected() {
        try {
            AgentClient.callAgent(
                agent("http://api.example.com/v1"),
                listOf(ChatTurn("user", "hai")),
                AgentClient.StreamCallbacks(onDelta = {})
            )
            throw AssertionError("harusnya throw")
        } catch (e: Exception) {
            assertTrue(e.message!!.contains("HTTPS"))
        }
    }
}
