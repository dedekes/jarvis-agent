package id.jarvis.agent

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.zip.ZipInputStream

private data class Turn(val role: String, val text: String)

class MainActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val turns = mutableListOf<Turn>()
    private val prefs by lazy { getSharedPreferences("jarvis", MODE_PRIVATE) }
    private lateinit var content: FrameLayout
    private lateinit var nav: LinearLayout
    private var transcript: LinearLayout? = null
    private var input: EditText? = null
    private var status: TextView? = null
    private var connection: HttpURLConnection? = null
    private val bg = Color.rgb(10, 13, 18)
    private val panel = Color.rgb(18, 23, 31)
    private val panel2 = Color.rgb(25, 31, 41)
    private val text = Color.rgb(236, 241, 247)
    private val muted = Color.rgb(145, 157, 172)
    private val cyan = Color.rgb(100, 210, 255)
    private val green = Color.rgb(93, 220, 164)

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        restoreHistory()
        buildShell()
        showChat()
    }

    private fun buildShell() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bg) }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(18, 18, 16, 12) }
        val brand = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        brand.addView(label("JARVIS", 20f, cyan, true))
        brand.addView(label("personal intelligence workspace", 11f, muted, false))
        top.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(actionButton("⚙") { settings() }, LinearLayout.LayoutParams(46, 42))
        root.addView(top)
        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        nav = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(8, 8, 8, 14); setBackgroundColor(Color.rgb(14, 18, 24)) }
        nav.addView(navButton("⌂", "Chat") { showChat() })
        nav.addView(navButton("◎", "Browser") { showBrowser() })
        nav.addView(navButton("✦", "Skills") { showSkills() })
        nav.addView(navButton("⌘", "Connectors") { showConnectors() })
        root.addView(nav)
        setContentView(root)
    }

    private fun label(value: String, size: Float, color: Int, bold: Boolean): TextView = TextView(this).apply {
        text = value; textSize = size; setTextColor(color)
        if (bold) setTypeface(Typeface.DEFAULT, Typeface.BOLD)
    }

    private fun actionButton(value: String, action: () -> Unit): TextView = label(value, 18f, text, false).apply {
        gravity = Gravity.CENTER; setBackgroundColor(panel2); setOnClickListener { action() }
    }

    private fun navButton(icon: String, title: String, action: () -> Unit): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(2, 7, 2, 4); setOnClickListener { action() }
        addView(label(icon, 20f, cyan, false)); addView(label(title, 10f, muted, false))
        layoutParams = LinearLayout.LayoutParams(0, 58, 1f)
    }

    private fun baseScroll() = ScrollView(this).apply { setFillViewport(true); setPadding(16, 2, 16, 8) }

    private fun sectionTitle(title: String, subtitle: String): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(2, 10, 2, 12)
        addView(label(title, 24f, text, true)); addView(label(subtitle, 12f, muted, false))
    }

    private fun card() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(16, 14, 16, 14); setBackgroundColor(panel) }

    private fun inputField(hint: String, value: String = "") = EditText(this).apply {
        this.hint = hint; setText(value); setTextColor(this@MainActivity.text); setHintTextColor(muted); setPadding(14, 10, 14, 10); setBackgroundColor(panel2); textSize = 14f
    }

    private fun primaryButton(title: String, action: () -> Unit) = Button(this).apply {
        text = title; setTextColor(Color.BLACK); setBackgroundColor(green); setOnClickListener { action() }
    }

    private fun showChat() {
        val scroll = baseScroll()
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(sectionTitle("Good to see you.", "Ask JARVIS, browse the web, or activate a skill."))
        val chatStatus = label("Ready · private chat", 12f, muted, false)
        status = chatStatus
        body.addView(chatStatus)
        transcript = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 14, 0, 12) }
        body.addView(transcript); scroll.addView(body)
        val composer = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM; setPadding(16, 8, 16, 12); setBackgroundColor(Color.rgb(14, 18, 24)) }
        val chatInput = inputField("Message JARVIS").apply { maxLines = 4 }
        input = chatInput
        composer.addView(chatInput, LinearLayout.LayoutParams(0, -2, 1f))
        composer.addView(primaryButton("Send") { send() }, LinearLayout.LayoutParams(86, 54))
        val screen = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        screen.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f)); screen.addView(composer)
        content.removeAllViews(); content.addView(screen); redrawTranscript()
    }

    private fun redrawTranscript() {
        val area = transcript ?: return
        area.removeAllViews()
        if (turns.isEmpty()) bubble("assistant", "Halo. Saya JARVIS. Mau riset apa hari ini?")
        turns.takeLast(40).forEach { bubble(it.role, it.text) }
    }

    private fun bubble(role: String, message: String) {
        val area = transcript ?: return
        val row = LinearLayout(this).apply { gravity = if (role == "user") Gravity.END else Gravity.START; setPadding(if (role == "user") 34 else 0, 5, if (role == "user") 0 else 34, 5) }
        row.addView(label(message, 15f, text, false).apply { setPadding(14, 12, 14, 12); setBackgroundColor(if (role == "user") Color.rgb(34, 86, 116) else panel2) })
        area.addView(row)
    }

    private fun send() {
        val prompt = input?.text?.toString()?.trim().orEmpty(); if (prompt.isEmpty()) return
        val token = prefs.getString("key", "").orEmpty(); if (token.isBlank()) { settings(); return }
        val model = prefs.getString("model", "gpt-6-astra").orEmpty(); val base = prefs.getString("base", "https://jarvisai.to/v1").orEmpty().trimEnd('/')
        input?.setText(""); turns.add(Turn("user", prompt)); redrawTranscript(); status?.text = "JARVIS sedang berpikir…"
        val response = label("", 15f, text, false).apply { setPadding(14, 12, 14, 12); setBackgroundColor(panel2) }; transcript?.addView(response)
        worker.execute {
            try {
                val arr = JSONArray(); val memory = prefs.getString("memory", "").orEmpty(); val skills = prefs.getString("skills", "").orEmpty()
                arr.put(JSONObject().put("role", "system").put("content", "You are JARVIS, a concise and honest Indonesian research assistant.\nUser memory:\n$memory\nInstalled skill notes:\n$skills"))
                turns.takeLast(24).forEach { arr.put(JSONObject().put("role", it.role).put("content", it.text)) }
                val body = JSONObject().put("model", model).put("input", arr).put("stream", true)
                val conn = (URL(base + "/responses").openConnection() as HttpURLConnection).apply { requestMethod = "POST"; connectTimeout = 20000; readTimeout = 90000; doOutput = true; setRequestProperty("Authorization", "Bearer $token"); setRequestProperty("Content-Type", "application/json"); setRequestProperty("Accept", "text/event-stream") }
                connection = conn; conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                if (conn.responseCode !in 200..299) throw Exception("HTTP ${conn.responseCode}: ${conn.errorStream?.bufferedReader()?.readText()?.take(500) ?: ""}")
                val answer = StringBuilder()
                conn.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines -> lines.forEach { line -> if (line.startsWith("data:")) try { val obj = JSONObject(line.removePrefix("data:").trim()); if (obj.optString("type") == "response.output_text.delta") answer.append(obj.optString("delta")); runOnUiThread { response.text = answer.toString() } } catch (_: Exception) {} } }
                val final = answer.toString().ifBlank { "Tidak ada teks terbaca dari provider." }; turns.add(Turn("assistant", final)); saveHistory()
                runOnUiThread { response.text = final; status?.text = "Ready · private chat" }
            } catch (e: Exception) { runOnUiThread { response.text = "Gagal: ${e.message ?: "koneksi bermasalah"}"; status?.text = "Connection error" } } finally { connection = null }
        }
    }

    private fun showBrowser() {
        val screen = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(16, 2, 16, 8) }
        screen.addView(sectionTitle("Browser", "Research without leaving your workspace."))
        val address = inputField("https://example.com", prefs.getString("last_url", "https://www.google.com").orEmpty())
        val web = WebView(this).apply { settings.javaScriptEnabled = true; settings.domStorageEnabled = true; settings.cacheMode = WebSettings.LOAD_DEFAULT; webViewClient = WebViewClient(); webChromeClient = WebChromeClient() }
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bar.addView(address, LinearLayout.LayoutParams(0, 54, 1f)); bar.addView(primaryButton("Go") { loadBrowser(address.text.toString(), web) }, LinearLayout.LayoutParams(70, 54))
        screen.addView(bar); screen.addView(web, LinearLayout.LayoutParams(-1, 0, 1f)); content.removeAllViews(); content.addView(screen); loadBrowser(address.text.toString(), web)
    }

    private fun loadBrowser(raw: String, web: WebView) { var url = raw.trim(); if (!url.startsWith("http://") && !url.startsWith("https://")) url = "https://www.google.com/search?q=" + android.net.Uri.encode(url); prefs.edit().putString("last_url", url).apply(); web.loadUrl(url) }

    private fun showSkills() {
        val scroll = baseScroll(); val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(sectionTitle("Skills", "Download public skill packages from GitHub and keep them on-device."))
        val box = card(); box.addView(label("GitHub repository, ZIP, or raw skill URL", 12f, muted, false)); val url = inputField("https://github.com/owner/repo"); box.addView(url); box.addView(primaryButton("Download & install") { downloadSkill(url.text.toString()) }); body.addView(box)
        body.addView(label("Installed on this device", 16f, text, true).apply { setPadding(2, 22, 2, 8) }); val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }; val dir = File(filesDir, "skills")
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.forEach { file -> val item = card(); item.addView(label("✦  ${file.name}", 15f, green, true)); item.addView(label(file.absolutePath, 11f, muted, false)); list.addView(item) }
        if (list.childCount == 0) list.addView(label("Belum ada skill terpasang.", 13f, muted, false)); body.addView(list); scroll.addView(body); content.removeAllViews(); content.addView(scroll)
    }

    private fun downloadSkill(raw: String) {
        var url = raw.trim(); if (url.isBlank()) return
        if (url.matches(Regex("https://github\\.com/[^/]+/[^/]+/?"))) url = url.trimEnd('/') + "/archive/refs/heads/main.zip"
        val finalUrl = url; Toast.makeText(this, "Mengunduh skill…", Toast.LENGTH_SHORT).show()
        worker.execute {
            try {
                val conn = URL(finalUrl).openConnection() as HttpURLConnection; conn.connectTimeout = 20000; conn.readTimeout = 60000; conn.setRequestProperty("User-Agent", "JARVIS-Android"); if (conn.responseCode !in 200..299) throw Exception("HTTP ${conn.responseCode}")
                val folder = File(filesDir, "skills").apply { mkdirs() }; val safe = finalUrl.substringAfter("github.com/").substringBefore("/archive").replace("/", "-").ifBlank { "skill-${System.currentTimeMillis()}" }
                if (finalUrl.endsWith(".zip")) {
                    val zipFile = File(cacheDir, "$safe.zip"); conn.inputStream.use { input -> FileOutputStream(zipFile).use { input.copyTo(it) } }; val installDir = File(folder, safe).apply { mkdirs() }
                    ZipInputStream(zipFile.inputStream()).use { zip -> var entry = zip.nextEntry; while (entry != null) { val clean = entry.name.replace("..", "").trimStart('/'); val out = File(installDir, clean); if (entry.isDirectory) out.mkdirs() else { out.parentFile?.mkdirs(); FileOutputStream(out).use { zip.copyTo(it) } }; entry = zip.nextEntry } }; zipFile.delete()
                } else conn.inputStream.use { input -> FileOutputStream(File(folder, "$safe.skill")).use { input.copyTo(it) } }
                runOnUiThread { Toast.makeText(this, "Skill terpasang", Toast.LENGTH_LONG).show(); showSkills() }
            } catch (e: Exception) { runOnUiThread { Toast.makeText(this, "Gagal: ${e.message}", Toast.LENGTH_LONG).show() } }
        }
    }

    private fun showConnectors() {
        val scroll = baseScroll(); val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }; body.addView(sectionTitle("Connectors", "Simpan endpoint API dan konektor lokal untuk dipakai JARVIS.")); body.addView(primaryButton("+ Add connector") { addConnectorDialog() })
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 14, 0, 0) }; val arr = connectors()
        for (i in 0 until arr.length()) { val obj = arr.getJSONObject(i); val item = card(); item.addView(label("⌘  ${obj.optString("name")}", 16f, cyan, true)); item.addView(label(obj.optString("base"), 12f, muted, false)); item.addView(label(if (obj.optString("token").isBlank()) "No token saved" else "Token stored on this device", 11f, if (obj.optString("token").isBlank()) Color.rgb(255, 180, 100) else green, false)); item.addView(Button(this).apply { text = "Remove"; setOnClickListener { removeConnector(i); showConnectors() } }); list.addView(item) }
        if (arr.length() == 0) list.addView(label("Belum ada connector. Tambahkan endpoint API yang Anda percaya.", 13f, muted, false)); body.addView(list); scroll.addView(body); content.removeAllViews(); content.addView(scroll)
    }

    private fun addConnectorDialog() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(8, 4, 8, 4) }; val name = inputField("Name", "My connector"); val base = inputField("Base URL", "https://"); val token = inputField("Token (optional)").apply { inputType = 129 }; box.addView(name); box.addView(base); box.addView(token)
        AlertDialog.Builder(this).setTitle("Add connector").setView(box).setPositiveButton("Install") { _, _ -> val arr = connectors(); arr.put(JSONObject().put("name", name.text.toString().trim()).put("base", base.text.toString().trim()).put("token", token.text.toString().trim())); prefs.edit().putString("connectors", arr.toString()).apply(); showConnectors() }.setNegativeButton("Cancel", null).show()
    }

    private fun connectors() = try { JSONArray(prefs.getString("connectors", "[]")) } catch (_: Exception) { JSONArray() }
    private fun removeConnector(index: Int) { val old = connectors(); val next = JSONArray(); for (i in 0 until old.length()) if (i != index) next.put(old.get(i)); prefs.edit().putString("connectors", next.toString()).apply() }

    private fun settings() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(8, 4, 8, 4) }; val base = inputField("Base URL", prefs.getString("base", "https://jarvisai.to/v1").orEmpty()); val model = inputField("Model", prefs.getString("model", "gpt-6-astra").orEmpty()); val key = inputField("API key", prefs.getString("key", "").orEmpty()).apply { inputType = 129 }; box.addView(base); box.addView(model); box.addView(key)
        AlertDialog.Builder(this).setTitle("JARVIS API").setView(box).setPositiveButton("Save") { _, _ -> prefs.edit().putString("base", base.text.toString().trim()).putString("model", model.text.toString().trim()).putString("key", key.text.toString().trim()).apply() }.setNegativeButton("Cancel", null).show()
    }

    private fun restoreHistory() { try { val arr = JSONArray(prefs.getString("history", "[]")); for (i in 0 until arr.length()) { val x = arr.getJSONObject(i); turns.add(Turn(x.getString("role"), x.getString("text"))) } } catch (_: Exception) {} }
    private fun saveHistory() { val arr = JSONArray(); turns.forEach { arr.put(JSONObject().put("role", it.role).put("text", it.text)) }; prefs.edit().putString("history", arr.toString()).apply() }
    override fun onDestroy() { connection?.disconnect(); worker.shutdownNow(); super.onDestroy() }
}
