package id.jarvis.agent

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class FeaturesTest {

    private fun agent(key: String = "sk-rahasia") = AgentProfile(
        id = "a1", name = "Astra", providerType = "responses",
        baseUrl = "https://jarvisai.to/v1", model = "gpt-6-astra", apiKey = key,
        memory = "pengguna Dede", soul = "santai", colorHex = "#000000", glyph = "✦",
        enabledSkills = listOf("skill-a")
    )

    @Test
    fun exportImportRoundtripWithKeys() {
        val bundle = SettingsBundleCodec.encode(listOf(agent()), "a1", true, false, includeKeys = true)
        val envelope = SettingsCrypto.encrypt("password-kuat", bundle)
        assertFalse(envelope.contains("sk-rahasia"))
        val decoded = SettingsBundleCodec.decode(SettingsCrypto.decrypt("password-kuat", envelope))
        assertEquals(1, decoded.agents.size)
        assertEquals("sk-rahasia", decoded.agents[0].apiKey)
        assertEquals("pengguna Dede", decoded.agents[0].memory)
        assertEquals(listOf("skill-a"), decoded.agents[0].enabledSkills)
        assertTrue(decoded.includesKeys)
        assertTrue(decoded.tokenSaver)
    }

    @Test
    fun exportWithoutKeysNeverContainsKey() {
        val bundle = SettingsBundleCodec.encode(listOf(agent()), "a1", false, true, includeKeys = false)
        assertFalse(bundle.contains("sk-rahasia"))
        val decoded = SettingsBundleCodec.decode(
            SettingsCrypto.decrypt("password-kuat", SettingsCrypto.encrypt("password-kuat", bundle))
        )
        assertEquals("", decoded.agents[0].apiKey)
        assertFalse(decoded.includesKeys)
        assertTrue(decoded.roundRobin)
    }

    @Test
    fun wrongPasswordFailsCleanly() {
        val envelope = SettingsCrypto.encrypt("password-benar", "isi rahasia")
        try {
            SettingsCrypto.decrypt("password-salah", envelope)
            fail("harusnya throw")
        } catch (e: Exception) {
            assertTrue(e.message!!.contains("Password salah"))
        }
    }

    @Test
    fun tamperedOrForeignFileRejected() {
        try {
            SettingsCrypto.decrypt("password-kuat", """{"format":"lain","version":1}""")
            fail("harusnya throw")
        } catch (e: Exception) {
            assertTrue(e.message!!.contains("bukan ekspor"))
        }
        val envelope = JSONObject(SettingsCrypto.encrypt("password-kuat", "isi"))
        envelope.put("version", 99)
        try {
            SettingsCrypto.decrypt("password-kuat", envelope.toString())
            fail("harusnya throw")
        } catch (e: Exception) {
            assertTrue(e.message!!.contains("tidak didukung"))
        }
    }

    @Test
    fun usageChatCompletions() {
        val usage = UsageParser.fromJson(
            JSONObject("""{"usage":{"prompt_tokens":10,"completion_tokens":5,"total_tokens":15}}""")
        )
        assertEquals(TokenUsage(10, 5, 15), usage)
    }

    @Test
    fun usageResponsesAndStreamingFinalEvent() {
        val direct = UsageParser.fromJson(
            JSONObject("""{"usage":{"input_tokens":20,"output_tokens":7,"total_tokens":27}}""")
        )
        assertEquals(TokenUsage(20, 7, 27), direct)
        val streamed = UsageParser.fromSseData(
            """{"type":"response.completed","response":{"usage":{"input_tokens":3,"output_tokens":4,"total_tokens":7}}}"""
        )
        assertEquals(TokenUsage(3, 4, 7), streamed)
        val chatChunk = UsageParser.fromSseData(
            """{"choices":[],"usage":{"prompt_tokens":8,"completion_tokens":2,"total_tokens":10}}"""
        )
        assertEquals(TokenUsage(8, 2, 10), chatChunk)
    }

    @Test
    fun usageMissingReturnsNull() {
        assertNull(UsageParser.fromJson(JSONObject("""{"choices":[]}""")))
        assertNull(UsageParser.fromSseData("[DONE]"))
        assertNull(UsageParser.fromSseData("""{"choices":[{"delta":{"content":"hai"}}]}"""))
    }

    @Test
    fun skillBlockInjectsAndCaps() {
        val block = SkillPrompt.buildBlock(listOf(SkillText("satu", "Instruksi penting.")))
        assertTrue(block.contains("Skill: satu"))
        assertTrue(block.contains("Instruksi penting."))

        val big = "x".repeat(50_000)
        val capped = SkillPrompt.buildBlock(
            listOf(SkillText("besar", big), SkillText("kedua", big), SkillText("ketiga", big), SkillText("keempat", big))
        )
        assertTrue(capped.contains("dipotong"))
        // Total skill content stays within the cap (plus headers/notes).
        assertTrue(capped.length < SkillPrompt.MAX_TOTAL_CHARS + 2_000)
        assertEquals("", SkillPrompt.buildBlock(emptyList()))
    }

    @Test
    fun wizardVisibilityLogic() {
        assertTrue(WizardLogic.shouldShow(hasConfiguredApiAgent = false, dismissed = false))
        assertFalse(WizardLogic.shouldShow(hasConfiguredApiAgent = true, dismissed = false))
        assertFalse(WizardLogic.shouldShow(hasConfiguredApiAgent = false, dismissed = true))
        assertFalse(WizardLogic.shouldShow(hasConfiguredApiAgent = true, dismissed = true))
    }
}
