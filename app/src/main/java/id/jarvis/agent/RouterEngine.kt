package id.jarvis.agent

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import okhttp3.Call
import java.util.UUID

data class RouterCombo(
    val id: String,
    val name: String,
    val agentIds: List<String>,
    val roundRobin: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("agentIds", JSONArray(agentIds))
        .put("roundRobin", roundRobin)

    companion object {
        fun fromJson(obj: JSONObject): RouterCombo {
            val ids = mutableListOf<String>()
            val arr = obj.optJSONArray("agentIds")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i)
                    if (v.isNotBlank()) ids.add(v)
                }
            }
            return RouterCombo(
                id = obj.optString("id").ifBlank { "combo-" + UUID.randomUUID().toString().take(6) },
                name = obj.optString("name", "Auto Combo"),
                agentIds = ids,
                roundRobin = obj.optBoolean("roundRobin", false)
            )
        }
    }
}

data class AgentStats(
    val agentId: String,
    val requests: Int = 0,
    val successes: Int = 0,
    val errors: Int = 0,
    val estTokens: Long = 0L,
    /** Tokens actually reported by the provider (usage field). 0 = none reported yet. */
    val realTokens: Long = 0L,
    val lastLatencyMs: Long = 0L,
    val lastStatus: String = "—",
    val cooldownUntilMs: Long = 0L
) {
    fun isCoolingDown(now: Long = System.currentTimeMillis()): Boolean = cooldownUntilMs > now

    fun toJson(): JSONObject = JSONObject()
        .put("requests", requests)
        .put("successes", successes)
        .put("errors", errors)
        .put("estTokens", estTokens)
        .put("realTokens", realTokens)
        .put("lastLatencyMs", lastLatencyMs)
        .put("lastStatus", lastStatus)
        .put("cooldownUntilMs", cooldownUntilMs)

    companion object {
        fun fromJson(agentId: String, obj: JSONObject?): AgentStats {
            if (obj == null) return AgentStats(agentId)
            return AgentStats(
                agentId = agentId,
                requests = obj.optInt("requests", 0),
                successes = obj.optInt("successes", 0),
                errors = obj.optInt("errors", 0),
                estTokens = obj.optLong("estTokens", 0L),
                realTokens = obj.optLong("realTokens", 0L),
                lastLatencyMs = obj.optLong("lastLatencyMs", 0L),
                lastStatus = obj.optString("lastStatus", "—"),
                cooldownUntilMs = obj.optLong("cooldownUntilMs", 0L)
            )
        }
    }
}

data class FreeProviderTemplate(
    val id: String,
    val name: String,
    val tier: Int, // 1=Primary/Sub, 2=Cheap/Fast, 3=Free/Local
    val providerType: String,
    val baseUrl: String,
    val model: String,
    val colorHex: String,
    val glyph: String,
    val note: String
)

object RouterStore {
    private const val KEY_COMBOS = "router_combos_v1"
    private const val KEY_STATS = "router_stats_v1"
    private const val KEY_TOKEN_SAVER = "router_token_saver"
    private const val KEY_ROUND_ROBIN = "router_round_robin"
    private const val KEY_RR_INDEX = "router_rr_index_"

    // Pre-cataloged ecosystem providers (users supply their own free/official API key; zero leaked keys)
    val freeCatalog: List<FreeProviderTemplate> = listOf(
        FreeProviderTemplate(
            "cat-9router", "9Router Proxy (Local/VPS)", 3, "chat_completions",
            "http://192.168.1.100:20128/v1", "auto", "#10B981", "9",
            "Connect your running decolua/9router server (default port 20128)."
        ),
        FreeProviderTemplate(
            "cat-openrouter-free", "OpenRouter Free Router", 3, "chat_completions",
            "https://openrouter.ai/api/v1", "openrouter/free", "#8B5CF6", "◈",
            "Auto-routes to available free models on OpenRouter."
        ),
        FreeProviderTemplate(
            "cat-groq", "Groq Free Tier", 3, "chat_completions",
            "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile", "#F97316", "⚡",
            "Ultra-fast inference with generous free rate limit."
        ),
        FreeProviderTemplate(
            "cat-gemini", "Google AI Studio (Gemini)", 3, "chat_completions",
            "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-2.5-flash", "#3B82F6", "✦",
            "OpenAI-compatible Gemini endpoint with free tier key."
        ),
        FreeProviderTemplate(
            "cat-cerebras", "Cerebras Free Tier", 3, "chat_completions",
            "https://api.cerebras.ai/v1", "llama-3.3-70b", "#06B6D4", "◎",
            "High-speed inference with free developer tier."
        ),
        FreeProviderTemplate(
            "cat-nvidia", "NVIDIA NIM Free", 3, "chat_completions",
            "https://integrate.api.nvidia.com/v1", "meta/llama-3.3-70b-instruct", "#22C55E", "◆",
            "Free credits for Llama, Qwen, DeepSeek & more."
        ),
        FreeProviderTemplate(
            "cat-mistral", "Mistral Free Tier", 3, "chat_completions",
            "https://api.mistral.ai/v1", "mistral-small-latest", "#F59E0B", "▲",
            "Experiment free tier via Mistral API console."
        ),
        FreeProviderTemplate(
            "cat-ghmodels", "GitHub Models Free", 3, "chat_completions",
            "https://models.inference.ai.azure.com", "gpt-4o-mini", "#94A3B8", "⌘",
            "Free prototyping quota using a GitHub token."
        ),
        FreeProviderTemplate(
            "cat-hf", "Hugging Face Router", 3, "chat_completions",
            "https://router.huggingface.co/v1", "Qwen/Qwen2.5-72B-Instruct", "#FACC15", "●",
            "Unified router across open-weight models."
        ),
        FreeProviderTemplate(
            "cat-deepseek", "DeepSeek API (Cheap)", 2, "chat_completions",
            "https://api.deepseek.com/v1", "deepseek-chat", "#4F8CFF", "◇",
            "Low-cost fast fallback tier."
        ),
        FreeProviderTemplate(
            "cat-siliconflow", "SiliconFlow (Cheap/Free)", 2, "chat_completions",
            "https://api.siliconflow.cn/v1", "Qwen/Qwen2.5-72B-Instruct", "#A855F7", "❖",
            "Wide catalog of open-weight models."
        ),
        FreeProviderTemplate(
            "cat-ollama", "Ollama Local", 3, "chat_completions",
            "http://127.0.0.1:11434/v1", "qwen2.5-coder:7b", "#64748B", "○",
            "Offline local models running on LAN/PC/Termux."
        )
    )

    fun isTokenSaverEnabled(prefs: SharedPreferences): Boolean =
        prefs.getBoolean(KEY_TOKEN_SAVER, true)

    fun setTokenSaverEnabled(prefs: SharedPreferences, enabled: Boolean) {
        prefs.edit().putBoolean(KEY_TOKEN_SAVER, enabled).apply()
    }

    fun isRoundRobinEnabled(prefs: SharedPreferences): Boolean =
        prefs.getBoolean(KEY_ROUND_ROBIN, false)

    fun setRoundRobinEnabled(prefs: SharedPreferences, enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ROUND_ROBIN, enabled).apply()
    }

    fun loadCombos(prefs: SharedPreferences, agents: List<AgentProfile>): MutableList<RouterCombo> {
        val raw = prefs.getString(KEY_COMBOS, "").orEmpty()
        if (raw.isNotBlank()) {
            try {
                val arr = JSONArray(raw)
                val list = mutableListOf<RouterCombo>()
                for (i in 0 until arr.length()) {
                    list.add(RouterCombo.fromJson(arr.getJSONObject(i)))
                }
                if (list.isNotEmpty()) return list
            } catch (_: Exception) {}
        }
        val apiIds = agents.filter { !it.isWeb }.map { it.id }
        val seeded = mutableListOf(
            RouterCombo(
                id = "combo-auto-smart",
                name = "Smart Fallback (Astra → Sol → Free)",
                agentIds = apiIds,
                roundRobin = false
            )
        )
        saveCombos(prefs, seeded)
        return seeded
    }

    fun saveCombos(prefs: SharedPreferences, combos: List<RouterCombo>) {
        val arr = JSONArray()
        combos.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_COMBOS, arr.toString()).apply()
    }

    fun loadAllStats(prefs: SharedPreferences): Map<String, AgentStats> {
        val raw = prefs.getString(KEY_STATS, "{}").orEmpty()
        val map = mutableMapOf<String, AgentStats>()
        try {
            val obj = JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                map[k] = AgentStats.fromJson(k, obj.optJSONObject(k))
            }
        } catch (_: Exception) {}
        return map
    }

    fun recordResult(
        prefs: SharedPreferences,
        agentId: String,
        success: Boolean,
        latencyMs: Long,
        estTokens: Long,
        statusLabel: String,
        rateLimited: Boolean = false,
        realTokens: Long = 0L
    ) {
        val raw = prefs.getString(KEY_STATS, "{}").orEmpty()
        val root = try { JSONObject(raw) } catch (_: Exception) { JSONObject() }
        val old = AgentStats.fromJson(agentId, root.optJSONObject(agentId))
        val cooldown = if (rateLimited) System.currentTimeMillis() + 60_000L else if (success) 0L else old.cooldownUntilMs
        val updated = old.copy(
            requests = old.requests + 1,
            successes = old.successes + if (success) 1 else 0,
            errors = old.errors + if (success) 0 else 1,
            estTokens = old.estTokens + estTokens.coerceAtLeast(0L),
            realTokens = old.realTokens + realTokens.coerceAtLeast(0L),
            lastLatencyMs = latencyMs,
            lastStatus = statusLabel.take(24),
            cooldownUntilMs = cooldown
        )
        root.put(agentId, updated.toJson())
        prefs.edit().putString(KEY_STATS, root.toString()).apply()
    }

    fun resetStats(prefs: SharedPreferences) {
        prefs.edit().remove(KEY_STATS).apply()
    }

    fun nextRoundRobinOrder(prefs: SharedPreferences, key: String, candidates: List<AgentProfile>): List<AgentProfile> {
        if (candidates.size <= 1) return candidates
        val idx = prefs.getInt(KEY_RR_INDEX + key, 0) % candidates.size
        prefs.edit().putInt(KEY_RR_INDEX + key, (idx + 1) % candidates.size).apply()
        return candidates.drop(idx) + candidates.take(idx)
    }

    /**
     * Compact history (inspired by 9Router's RTK Token Saver) to cut ~20-40% tokens
     * while preserving recent turns verbatim.
     */
    fun compactHistory(history: List<ChatTurn>, enabled: Boolean): List<ChatTurn> {
        if (!enabled || history.size <= 4) return history.takeLast(24)
        val recent = history.takeLast(6)
        val older = history.dropLast(6).takeLast(12).map { turn ->
            val collapsed = turn.text
                .replace(Regex("\\s+"), " ")
                .trim()
                .let { if (it.length > 260) it.take(260) + "…" else it }
            turn.copy(text = collapsed)
        }
        return older + recent
    }

    fun estimateTokens(text: String): Long = (text.length / 4L).coerceAtLeast(1L)

    data class RouteResult(
        val text: String,
        val usedAgent: AgentProfile,
        val attempts: Int,
        val fellBack: Boolean
    )

    fun executeWithFallback(
        prefs: SharedPreferences,
        candidates: List<AgentProfile>,
        history: List<ChatTurn>,
        roundRobin: Boolean,
        comboKey: String,
        tokenSaver: Boolean,
        onStatus: (String) -> Unit,
        onDelta: (AgentProfile, String) -> Unit,
        onConnection: (Call) -> Unit,
        isCancelled: () -> Boolean,
        skillsFor: (AgentProfile) -> List<SkillText> = { emptyList() }
    ): RouteResult {
        val now = System.currentTimeMillis()
        val stats = loadAllStats(prefs)
        val configured = candidates.filter { !it.isWeb && it.isConfigured }
        if (configured.isEmpty()) {
            throw Exception("Belum ada agent API yang dikonfigurasi (tambahkan API key di tab Agents/Router).")
        }

        val ready = configured.filter { stats[it.id]?.isCoolingDown(now) != true }
        val baseOrder = if (ready.isNotEmpty()) ready else configured
        val ordered = if (roundRobin) nextRoundRobinOrder(prefs, comboKey, baseOrder) else baseOrder

        val preparedHistory = compactHistory(history, tokenSaver)
        val promptChars = preparedHistory.sumOf { it.text.length }.toLong()
        var lastError: Exception? = null

        ordered.forEachIndexed { idx, agent ->
            if (isCancelled()) throw Exception("Dihentikan")
            val t0 = System.currentTimeMillis()
            if (idx == 0) {
                onStatus("Routing → ${agent.name} (${agent.model})")
            } else {
                onStatus("Fallback #$idx → ${agent.name} (${agent.model})")
            }
            try {
                val result = AgentClient.callAgentWithUsage(
                    agent,
                    preparedHistory,
                    AgentClient.StreamCallbacks(
                        onDelta = { partial -> onDelta(agent, partial) },
                        onCall = onConnection,
                        isCancelled = isCancelled
                    ),
                    skillsFor(agent)
                )
                val out = result.text
                val latency = System.currentTimeMillis() - t0
                val real = result.usage?.totalTokens ?: 0L
                val est = if (real > 0L) 0L else (promptChars + out.length) / 4L
                recordResult(prefs, agent.id, true, latency, est, "200 OK", realTokens = real)
                AgentStore.logActivity(
                    prefs, agent.name,
                    if (idx > 0) "router.fallback" else "router.ok",
                    "${agent.model} · ${latency}ms · " + if (real > 0L) "${real}tok" else "~${est}tok", "ok"
                )
                return RouteResult(out, agent, idx + 1, idx > 0)
            } catch (e: Exception) {
                if (isCancelled()) throw Exception("Dihentikan")
                val latency = System.currentTimeMillis() - t0
                val msg = e.message.orEmpty()
                val is429 = msg.contains("429") || msg.contains("rate", ignoreCase = true) || msg.contains("quota", ignoreCase = true)
                recordResult(prefs, agent.id, false, latency, promptChars / 4L, if (is429) "429 Limit" else "Error", rateLimited = is429)
                AgentStore.logActivity(
                    prefs, agent.name,
                    if (is429) "router.429" else "router.error",
                    "${agent.model}: ${msg.take(90)}", "error"
                )
                lastError = e
            }
        }
        throw lastError ?: Exception("Semua route di fallback chain gagal.")
    }

    fun toAgentProfile(tpl: FreeProviderTemplate): AgentProfile = AgentProfile(
        id = "free-" + tpl.id.removePrefix("cat-") + "-" + UUID.randomUUID().toString().take(4),
        name = tpl.name,
        providerType = tpl.providerType,
        baseUrl = tpl.baseUrl,
        model = tpl.model,
        apiKey = "",
        memory = "",
        soul = "Helpful, concise personal AI agent. Respond in Indonesian unless asked otherwise.",
        colorHex = tpl.colorHex,
        glyph = tpl.glyph
    )
}
