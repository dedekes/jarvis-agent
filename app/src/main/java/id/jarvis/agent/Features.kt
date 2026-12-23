package id.jarvis.agent

import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Real token usage reported by a provider. Never fabricated: null means unknown. */
data class TokenUsage(
    val promptTokens: Long,
    val completionTokens: Long,
    val totalTokens: Long
)

object UsageParser {
    /**
     * Reads usage from a provider JSON object, covering:
     * - Chat Completions: usage.prompt_tokens / completion_tokens / total_tokens
     * - Responses API: usage.input_tokens / output_tokens / total_tokens
     * - Responses streaming final event: response.usage.*
     * Returns null when the provider sent no usable usage.
     */
    fun fromJson(obj: JSONObject): TokenUsage? {
        val usage = obj.optJSONObject("usage")
            ?: obj.optJSONObject("response")?.optJSONObject("usage")
            ?: return null
        val prompt = firstLong(usage, "prompt_tokens", "input_tokens")
        val completion = firstLong(usage, "completion_tokens", "output_tokens")
        var total = firstLong(usage, "total_tokens")
        if (total <= 0L && (prompt > 0L || completion > 0L)) total = prompt + completion
        if (total <= 0L) return null
        return TokenUsage(prompt.coerceAtLeast(0L), completion.coerceAtLeast(0L), total)
    }

    fun fromSseData(data: String): TokenUsage? {
        val trimmed = data.trim()
        if (trimmed.isEmpty() || trimmed == "[DONE]") return null
        return try {
            fromJson(JSONObject(trimmed))
        } catch (_: Exception) {
            null
        }
    }

    private fun firstLong(obj: JSONObject, vararg keys: String): Long {
        for (k in keys) {
            if (obj.has(k) && !obj.isNull(k)) {
                val v = obj.optLong(k, 0L)
                if (v > 0L) return v
            }
        }
        return 0L
    }
}

data class SkillText(val name: String, val content: String)

object SkillPrompt {
    const val MAX_PER_SKILL_CHARS = 8_000
    const val MAX_TOTAL_CHARS = 24_000

    /**
     * Builds the system-prompt block for active skills with hard size caps so a
     * huge SKILL.md cannot explode token usage. Truncation is announced inline.
     */
    fun buildBlock(
        skills: List<SkillText>,
        maxPerSkill: Int = MAX_PER_SKILL_CHARS,
        maxTotal: Int = MAX_TOTAL_CHARS
    ): String {
        if (skills.isEmpty()) return ""
        val sb = StringBuilder()
        sb.append("\n\nActive skills (follow these instructions when relevant):")
        var used = 0
        for (skill in skills) {
            if (used >= maxTotal) {
                sb.append("\n\n[Skill '${skill.name}' dilewati: batas total skill tercapai]")
                continue
            }
            var content = skill.content.trim()
            var truncated = false
            if (content.length > maxPerSkill) {
                content = content.take(maxPerSkill)
                truncated = true
            }
            val remaining = maxTotal - used
            if (content.length > remaining) {
                content = content.take(remaining)
                truncated = true
            }
            used += content.length
            sb.append("\n\n--- Skill: ").append(skill.name).append(" ---\n")
            sb.append(content)
            if (truncated) sb.append("\n[...isi skill dipotong demi batas token...]")
        }
        return sb.toString()
    }
}

object WizardLogic {
    /** Show the beginner wizard only while no API agent is configured and not dismissed. */
    fun shouldShow(hasConfiguredApiAgent: Boolean, dismissed: Boolean): Boolean =
        !hasConfiguredApiAgent && !dismissed
}

/**
 * Password-encrypted settings export/import.
 * AES-256-GCM with PBKDF2-HMAC-SHA256 (210k iterations, random salt + IV).
 * Pure JCA, no extra library. Wrong password or tampering fails cleanly
 * (GCM authentication) before anything is applied.
 */
object SettingsCrypto {
    const val FORMAT = "jarvis-agent-settings"
    const val VERSION = 1
    private const val ITERATIONS = 210_000
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val KEY_BITS = 256

    fun encrypt(password: String, plaintext: String): String {
        require(password.length >= 6) { "Password minimal 6 karakter" }
        val random = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, deriveKey(password, salt, ITERATIONS), GCMParameterSpec(128, iv))
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val enc = Base64.getEncoder()
        return JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("kdf", "PBKDF2WithHmacSHA256")
            .put("iterations", ITERATIONS)
            .put("salt", enc.encodeToString(salt))
            .put("iv", enc.encodeToString(iv))
            .put("ciphertext", enc.encodeToString(ciphertext))
            .toString(2)
    }

    fun decrypt(password: String, envelopeJson: String): String {
        val obj = try {
            JSONObject(envelopeJson)
        } catch (_: Exception) {
            throw Exception("File bukan ekspor JARVIS yang valid")
        }
        if (obj.optString("format") != FORMAT) {
            throw Exception("File bukan ekspor JARVIS yang valid")
        }
        val version = obj.optInt("version", -1)
        if (version != VERSION) {
            throw Exception("Versi file ekspor tidak didukung: $version")
        }
        val iterations = obj.optInt("iterations", 0)
        if (iterations !in 10_000..2_000_000) {
            throw Exception("Parameter enkripsi file tidak wajar")
        }
        val dec = Base64.getDecoder()
        val salt: ByteArray
        val iv: ByteArray
        val ciphertext: ByteArray
        try {
            salt = dec.decode(obj.getString("salt"))
            iv = dec.decode(obj.getString("iv"))
            ciphertext = dec.decode(obj.getString("ciphertext"))
        } catch (_: Exception) {
            throw Exception("File ekspor rusak")
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, deriveKey(password, salt, iterations), GCMParameterSpec(128, iv))
        return try {
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (_: Exception) {
            throw Exception("Password salah atau file rusak")
        }
    }

    private fun deriveKey(password: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, KEY_BITS)
        val keyBytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(spec).encoded
        return SecretKeySpec(keyBytes, "AES")
    }
}

data class SettingsBundle(
    val agents: List<AgentProfile>,
    val activeAgentId: String,
    val tokenSaver: Boolean,
    val roundRobin: Boolean,
    val includesKeys: Boolean
)

/**
 * Plaintext bundle inside the encrypted envelope. API keys are included only
 * when the user explicitly opts in; by default they never leave the device.
 */
object SettingsBundleCodec {
    fun encode(
        agents: List<AgentProfile>,
        activeAgentId: String,
        tokenSaver: Boolean,
        roundRobin: Boolean,
        includeKeys: Boolean
    ): String {
        val arr = JSONArray()
        agents.forEach { a ->
            val obj = JSONObject()
                .put("id", a.id)
                .put("name", a.name)
                .put("providerType", a.providerType)
                .put("baseUrl", a.baseUrl)
                .put("model", a.model)
                .put("memory", a.memory)
                .put("soul", a.soul)
                .put("colorHex", a.colorHex)
                .put("glyph", a.glyph)
                .put("requireApproval", a.requireApproval)
                .put("webUrl", a.webUrl)
                .put("allowFallback", a.allowFallback)
                .put("enabledSkills", JSONArray(a.enabledSkills))
            if (includeKeys) obj.put("apiKey", a.apiKey)
            arr.put(obj)
        }
        return JSONObject()
            .put("bundleVersion", 1)
            .put("includesKeys", includeKeys)
            .put("activeAgentId", activeAgentId)
            .put("router", JSONObject().put("tokenSaver", tokenSaver).put("roundRobin", roundRobin))
            .put("agents", arr)
            .toString()
    }

    fun decode(plaintext: String): SettingsBundle {
        val obj = try {
            JSONObject(plaintext)
        } catch (_: Exception) {
            throw Exception("Isi file ekspor tidak valid")
        }
        if (obj.optInt("bundleVersion", -1) != 1) {
            throw Exception("Versi isi ekspor tidak didukung")
        }
        val arr = obj.optJSONArray("agents") ?: throw Exception("File ekspor tidak berisi agent")
        if (arr.length() == 0) throw Exception("File ekspor tidak berisi agent")
        val agents = mutableListOf<AgentProfile>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val skills = mutableListOf<String>()
            val skillArr = o.optJSONArray("enabledSkills")
            if (skillArr != null) {
                for (j in 0 until skillArr.length()) {
                    val s = skillArr.optString(j)
                    if (s.isNotBlank()) skills.add(s)
                }
            }
            agents.add(
                AgentProfile(
                    id = o.optString("id").ifBlank { "agent-import-$i" },
                    name = o.optString("name", "Agent"),
                    providerType = o.optString("providerType", "chat_completions"),
                    baseUrl = o.optString("baseUrl", ""),
                    model = o.optString("model", ""),
                    apiKey = o.optString("apiKey", ""),
                    memory = o.optString("memory", ""),
                    soul = o.optString("soul", ""),
                    colorHex = o.optString("colorHex", "#6D5AF6"),
                    glyph = o.optString("glyph", "✦"),
                    requireApproval = o.optBoolean("requireApproval", false),
                    webUrl = o.optString("webUrl", ""),
                    allowFallback = o.optBoolean("allowFallback", false),
                    enabledSkills = skills
                )
            )
        }
        val router = obj.optJSONObject("router")
        return SettingsBundle(
            agents = agents,
            activeAgentId = obj.optString("activeAgentId", ""),
            tokenSaver = router?.optBoolean("tokenSaver", true) ?: true,
            roundRobin = router?.optBoolean("roundRobin", false) ?: false,
            includesKeys = obj.optBoolean("includesKeys", false)
        )
    }
}
