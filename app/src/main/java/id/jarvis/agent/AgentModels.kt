package id.jarvis.agent

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class ChatTurn(
    val role: String,
    val text: String,
    val tag: String = ""
)

data class AgentProfile(
    val id: String,
    val name: String,
    val providerType: String, // "responses", "chat_completions", or "web"
    val baseUrl: String,
    val model: String,
    val apiKey: String,
    val memory: String,
    val soul: String,
    val colorHex: String,
    val glyph: String,
    val requireApproval: Boolean = false,
    val webUrl: String = "",
    /** Opt-in: may receive this chat as automatic fallback. Default off for isolation. */
    val allowFallback: Boolean = false,
    /** Names of installed skills active for this agent; injected into the system prompt. */
    val enabledSkills: List<String> = emptyList()
) {
    val isWeb: Boolean get() = providerType == "web"
    val isConfigured: Boolean get() = if (isWeb) webUrl.isNotBlank() else apiKey.isNotBlank() && baseUrl.isNotBlank()

    fun protocolLabel(): String = when (providerType) {
        "responses" -> "API · Responses"
        "chat_completions" -> "API · Chat"
        "web" -> "Web Session"
        else -> providerType
    }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("providerType", providerType)
        .put("baseUrl", baseUrl)
        .put("model", model)
        .put("apiKey", SecretStore.encrypt(apiKey))
        .put("memory", memory)
        .put("soul", soul)
        .put("colorHex", colorHex)
        .put("glyph", glyph)
        .put("requireApproval", requireApproval)
        .put("webUrl", webUrl)
        .put("allowFallback", allowFallback)
        .put("enabledSkills", JSONArray(enabledSkills))

    companion object {
        fun fromJson(obj: JSONObject): AgentProfile = AgentProfile(
            id = obj.optString("id").ifBlank { UUID.randomUUID().toString().take(8) },
            name = obj.optString("name", "Agent"),
            providerType = obj.optString("providerType", "responses"),
            baseUrl = obj.optString("baseUrl", "https://jarvisai.to/v1"),
            model = obj.optString("model", "gpt-6-astra"),
            apiKey = SecretStore.decrypt(obj.optString("apiKey", "")),
            memory = obj.optString("memory", ""),
            soul = obj.optString("soul", ""),
            colorHex = obj.optString("colorHex", "#6D5AF6"),
            glyph = obj.optString("glyph", "✦"),
            requireApproval = obj.optBoolean("requireApproval", false),
            webUrl = obj.optString("webUrl", ""),
            allowFallback = obj.optBoolean("allowFallback", false),
            enabledSkills = run {
                val out = mutableListOf<String>()
                val arr = obj.optJSONArray("enabledSkills")
                if (arr != null) for (i in 0 until arr.length()) {
                    val v = arr.optString(i)
                    if (v.isNotBlank()) out.add(v)
                }
                out
            }
        )
    }
}

data class ActivityEntry(
    val timestamp: Long,
    val agentName: String,
    val action: String,
    val detail: String,
    val status: String // "ok", "error", "info"
) {
    fun toJson(): JSONObject = JSONObject()
        .put("ts", timestamp)
        .put("agent", agentName)
        .put("action", action)
        .put("detail", detail)
        .put("status", status)

    companion object {
        fun fromJson(obj: JSONObject): ActivityEntry = ActivityEntry(
            timestamp = obj.optLong("ts", System.currentTimeMillis()),
            agentName = obj.optString("agent", "JARVIS"),
            action = obj.optString("action", "event"),
            detail = obj.optString("detail", ""),
            status = obj.optString("status", "info")
        )
    }
}

object AgentStore {
    private const val KEY_AGENTS = "agents_v2"
    private const val KEY_ACTIVE_ID = "active_agent_id"
    private const val KEY_ACTIVITY = "activity_log_v1"
    private const val KEY_CONNECTORS = "connectors"
    private const val MAX_HISTORY = 80
    private const val MAX_ACTIVITY = 100

    fun loadAgents(prefs: SharedPreferences): MutableList<AgentProfile> {
        val raw = prefs.getString(KEY_AGENTS, "").orEmpty()
        if (raw.isNotBlank()) {
            try {
                val arr = JSONArray(raw)
                val list = mutableListOf<AgentProfile>()
                for (i in 0 until arr.length()) {
                    list.add(AgentProfile.fromJson(arr.getJSONObject(i)))
                }
                if (list.isNotEmpty()) return list
            } catch (_: Exception) {}
        }
        val seeded = seedDefaults(prefs)
        saveAgents(prefs, seeded)
        return seeded
    }

    private fun seedDefaults(prefs: SharedPreferences): MutableList<AgentProfile> {
        // Seamlessly migrate legacy single-agent settings if present
        val legacyBase = prefs.getString("base", "https://jarvisai.to/v1").orEmpty().ifBlank { "https://jarvisai.to/v1" }
        val legacyModel = prefs.getString("model", "gpt-6-astra").orEmpty().ifBlank { "gpt-6-astra" }
        val legacyKey = prefs.getString("key", "").orEmpty()
        val legacyMem = prefs.getString("memory", "").orEmpty()
        val legacySkills = prefs.getString("skills", "").orEmpty()

        val astra = AgentProfile(
            id = "jarvis-astra",
            name = "JARVIS Astra",
            providerType = "responses",
            baseUrl = legacyBase,
            model = legacyModel,
            apiKey = legacyKey,
            memory = legacyMem,
            soul = legacySkills.ifBlank { "Be concise, sharp, and honest. Reply in Indonesian unless asked otherwise." },
            colorHex = "#7C5CFF",
            glyph = "✦"
        )
        val sol = AgentProfile(
            id = "jarvis-sol",
            name = "JARVIS Sol",
            providerType = "responses",
            baseUrl = "https://jarvisai.to/v1",
            model = "gpt-6.2-sol",
            apiKey = legacyKey,
            memory = legacyMem,
            soul = "Fast everyday agentic assistant. Break tasks into clear, actionable steps in Indonesian.",
            colorHex = "#38BDF8",
            glyph = "☀"
        )
        val museWeb = AgentProfile(
            id = "muse-web-1",
            name = "Muse Web #1",
            providerType = "web",
            baseUrl = "",
            model = "",
            apiKey = "",
            memory = "",
            soul = "",
            colorHex = "#F59E0B",
            glyph = "◎",
            webUrl = "https://ai.meta.com/muse/"
        )

        // Migrate legacy chat history into Astra profile so user keeps past messages
        val legacyHistory = prefs.getString("history", "").orEmpty()
        if (legacyHistory.isNotBlank()) {
            prefs.edit().putString("history_${astra.id}", legacyHistory).apply()
        }

        prefs.edit().putString(KEY_ACTIVE_ID, astra.id).apply()
        return mutableListOf(astra, sol, museWeb)
    }

    fun saveAgents(prefs: SharedPreferences, list: List<AgentProfile>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_AGENTS, arr.toString()).apply()
    }

    fun getActiveId(prefs: SharedPreferences, agents: List<AgentProfile>): String {
        val saved = prefs.getString(KEY_ACTIVE_ID, "").orEmpty()
        return if (agents.any { it.id == saved }) saved else agents.firstOrNull()?.id.orEmpty()
    }

    fun setActiveId(prefs: SharedPreferences, id: String) {
        prefs.edit().putString(KEY_ACTIVE_ID, id).apply()
    }

    fun loadHistory(prefs: SharedPreferences, agentId: String): MutableList<ChatTurn> {
        val raw = prefs.getString("history_$agentId", "[]").orEmpty()
        val list = mutableListOf<ChatTurn>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                list.add(ChatTurn(obj.optString("role"), obj.optString("text"), obj.optString("tag", "")))
            }
        } catch (_: Exception) {}
        return list
    }

    fun saveHistory(prefs: SharedPreferences, agentId: String, turns: List<ChatTurn>) {
        val arr = JSONArray()
        turns.takeLast(MAX_HISTORY).forEach {
            arr.put(JSONObject().put("role", it.role).put("text", it.text).put("tag", it.tag))
        }
        prefs.edit().putString("history_$agentId", arr.toString()).apply()
    }

    fun deleteHistory(prefs: SharedPreferences, agentId: String) {
        prefs.edit().remove("history_$agentId").apply()
    }

    fun loadActivity(prefs: SharedPreferences): MutableList<ActivityEntry> {
        val raw = prefs.getString(KEY_ACTIVITY, "[]").orEmpty()
        val list = mutableListOf<ActivityEntry>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                list.add(ActivityEntry.fromJson(arr.getJSONObject(i)))
            }
        } catch (_: Exception) {}
        return list
    }

    fun logActivity(prefs: SharedPreferences, agentName: String, action: String, detail: String, status: String = "info") {
        val list = loadActivity(prefs)
        list.add(0, ActivityEntry(System.currentTimeMillis(), agentName, action, detail.take(180), status))
        val arr = JSONArray()
        list.take(MAX_ACTIVITY).forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_ACTIVITY, arr.toString()).apply()
    }

    fun clearActivity(prefs: SharedPreferences) {
        prefs.edit().remove(KEY_ACTIVITY).apply()
    }

    fun loadConnectors(prefs: SharedPreferences): JSONArray = try {
        val arr = JSONArray(prefs.getString(KEY_CONNECTORS, "[]").orEmpty())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            obj.put("token", SecretStore.decrypt(obj.optString("token", "")))
        }
        arr
    } catch (_: Exception) {
        JSONArray()
    }

    fun saveConnectors(prefs: SharedPreferences, arr: JSONArray) {
        // Encrypt tokens at rest; never mutate the caller's copy.
        val copy = JSONArray(arr.toString())
        for (i in 0 until copy.length()) {
            val obj = copy.optJSONObject(i) ?: continue
            obj.put("token", SecretStore.encrypt(obj.optString("token", "")))
        }
        prefs.edit().putString(KEY_CONNECTORS, copy.toString()).apply()
    }

    fun newPreset(kind: String): AgentProfile {
        val id = "agent-" + UUID.randomUUID().toString().take(8)
        return when (kind) {
            "astra63" -> AgentProfile(
                id = id, name = "JARVIS GPT-6.3 Astra", providerType = "responses",
                baseUrl = "https://jarvisai.to/v1", model = "gpt-6.3-astra",
                apiKey = "", memory = "", soul = "Flagship reasoning & coding assistant. Respond concisely in Indonesian.",
                colorHex = "#8B5CF6", glyph = "✦"
            )
            "astra6" -> AgentProfile(
                id = id, name = "JARVIS GPT-6 Astra", providerType = "responses",
                baseUrl = "https://jarvisai.to/v1", model = "gpt-6-astra",
                apiKey = "", memory = "", soul = "Deep analysis & research agent. Respond concisely in Indonesian.",
                colorHex = "#7C5CFF", glyph = "✦"
            )
            "sol62" -> AgentProfile(
                id = id, name = "JARVIS GPT-6.2 Sol", providerType = "responses",
                baseUrl = "https://jarvisai.to/v1", model = "gpt-6.2-sol",
                apiKey = "", memory = "", soul = "Fast everyday multi-step agent. Respond clearly in Indonesian.",
                colorHex = "#38BDF8", glyph = "☀"
            )
            "hermes" -> AgentProfile(
                id = id, name = "Hermes / OpenClaw", providerType = "chat_completions",
                baseUrl = "https://your-gateway.example/v1", model = "default",
                apiKey = "", memory = "", soul = "Connected open-source personal agent gateway.",
                colorHex = "#34D399", glyph = "⌘"
            )
            "muse_web" -> AgentProfile(
                id = id, name = "Muse Account", providerType = "web",
                baseUrl = "", model = "", apiKey = "", memory = "", soul = "",
                colorHex = "#F59E0B", glyph = "◎", webUrl = "https://ai.meta.com/muse/"
            )
            else -> AgentProfile(
                id = id, name = "Custom AI Agent", providerType = "chat_completions",
                baseUrl = "https://api.openai.com/v1", model = "gpt-6.2-sol",
                apiKey = "", memory = "", soul = "Helpful personal AI assistant.",
                colorHex = "#4F8CFF", glyph = "●"
            )
        }
    }
}
