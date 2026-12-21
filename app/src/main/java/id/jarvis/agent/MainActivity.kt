package id.jarvis.agent

import android.app.Activity
import android.os.Bundle
import android.graphics.Color
import android.view.Gravity
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

private data class Turn(val role: String, val text: String)

class MainActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val turns = mutableListOf<Turn>()
    private val prefs by lazy { getSharedPreferences("jarvis", MODE_PRIVATE) }
    private lateinit var transcript: LinearLayout
    private lateinit var input: EditText
    private lateinit var status: TextView
    private var connection: HttpURLConnection? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        restoreHistory()
        showChat()
    }

    private fun showChat() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(14, 10, 14, 10)
            setBackgroundColor(Color.rgb(13, 17, 23))
        }
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val title = TextView(this).apply {
            text = "JARVIS"
            textSize = 22f
            setTextColor(Color.rgb(125, 210, 255))
        }
        val settings = Button(this).apply {
            text = "⚙"
            setOnClickListener { settings() }
        }
        val mem = Button(this).apply {
            text = "Memory"
            setOnClickListener { editText("memory", "Memory konteks") }
        }
        val skills = Button(this).apply {
            text = "Skills"
            setOnClickListener { editText("skills", "Catatan skill lokal") }
        }
        bar.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(mem)
        bar.addView(skills)
        bar.addView(settings)

        status = TextView(this).apply {
            text = "Chat pribadi · API Jarvis"
            setTextColor(Color.LTGRAY)
            textSize = 12f
        }
        val scroll = ScrollView(this)
        transcript = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 12, 0, 12)
        }
        scroll.addView(transcript)
        input = EditText(this).apply {
            hint = "Tanya JARVIS…"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            maxLines = 4
        }
        val send = Button(this).apply {
            text = "Kirim"
            setOnClickListener { send() }
        }
        val row = LinearLayout(this).apply {
            addView(input, LinearLayout.LayoutParams(0, -2, 1f))
            addView(send)
        }
        root.addView(bar)
        root.addView(status)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(row)
        setContentView(root)

        if (turns.isEmpty()) bubble("assistant", "Hai, ngabs. Mau riset apa hari ini?")
    }

    private fun bubble(role: String, text: String) {
        val tv = TextView(this).apply {
            this.text = text
            textSize = 15f
            setTextColor(Color.WHITE)
            setPadding(14, 11, 14, 11)
            setBackgroundColor(
                if (role == "user") Color.rgb(33, 85, 125)
                else Color.rgb(31, 39, 49)
            )
        }
        val row = LinearLayout(this).apply {
            gravity = if (role == "user") Gravity.END else Gravity.START
            setPadding(if (role == "user") 45 else 0, 5, if (role == "user") 0 else 45, 5)
            addView(tv)
        }
        transcript.addView(row)
    }

    private fun send() {
        val prompt = input.text.toString().trim()
        if (prompt.isEmpty()) return

        val token = prefs.getString("key", "").orEmpty()
        if (token.isBlank()) {
            settings()
            return
        }
        val model = prefs.getString("model", "gpt-6-astra").orEmpty()
        val base = prefs.getString("base", "https://jarvisai.to/v1")
            .orEmpty().trimEnd('/')

        input.setText("")
        turns.add(Turn("user", prompt))
        bubble("user", prompt)
        status.text = "JARVIS sedang berpikir…"

        val response = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 15f
            setPadding(14, 11, 14, 11)
            setBackgroundColor(Color.rgb(31, 39, 49))
        }
        transcript.addView(response)

        worker.execute {
            try {
                val arr = JSONArray()
                val memory = prefs.getString("memory", "").orEmpty()
                val skills = prefs.getString("skills", "").orEmpty()
                arr.put(
                    JSONObject()
                        .put("role", "system")
                        .put(
                            "content",
                            "You are JARVIS, a concise and honest Indonesian research assistant.\n" +
                                "User memory:\n" + memory +
                                "\nSkill notes approved by user:\n" + skills
                        )
                )
                turns.takeLast(24).forEach {
                    arr.put(JSONObject().put("role", it.role).put("content", it.text))
                }
                val body = JSONObject()
                    .put("model", model)
                    .put("input", arr)
                    .put("stream", true)

                val conn = (URL(base + "/responses").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 20000
                    readTimeout = 90000
                    doOutput = true
                    setRequestProperty("Authorization", "Bearer " + token)
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Accept", "text/event-stream")
                }
                connection = conn
                conn.outputStream.use {
                    it.write(body.toString().toByteArray(Charsets.UTF_8))
                }
                if (conn.responseCode !in 200..299) {
                    throw Exception(
                        "HTTP " + conn.responseCode + ": " +
                            (conn.errorStream?.bufferedReader()?.readText()?.take(500) ?: "")
                    )
                }

                val answer = StringBuilder()
                conn.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    lines.forEach { line ->
                        if (line.startsWith("data:")) {
                            val data = line.removePrefix("data:").trim()
                            if (data != "[DONE]") {
                                try {
                                    val obj = JSONObject(data)
                                    if (obj.optString("type") == "response.output_text.delta") {
                                        answer.append(obj.optString("delta"))
                                    }
                                    runOnUiThread { response.text = answer.toString() }
                                } catch (_: Exception) {
                                }
                            }
                        }
                    }
                }

                val final = answer.toString().ifBlank {
                    "Tidak ada teks terbaca. Periksa format streaming provider."
                }
                turns.add(Turn("assistant", final))
                saveHistory()
                runOnUiThread {
                    response.text = final
                    status.text = "Chat pribadi · API Jarvis"
                }
            } catch (e: Exception) {
                runOnUiThread {
                    response.text = "Gagal: " + (e.message ?: "koneksi bermasalah")
                    status.text = "Koneksi gagal"
                }
            } finally {
                connection = null
            }
        }
    }

    private fun settings() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 4, 20, 4)
        }
        fun field(h: String, k: String, default: String = "") =
            EditText(this).apply {
                hint = h
                setSingleLine()
                setText(prefs.getString(k, default))
            }

        val base = field("Base URL", "base", "https://jarvisai.to/v1")
        val model = field("Model", "model", "gpt-6-astra")
        val key = field("API key", "key").apply { inputType = 129 }
        box.addView(base)
        box.addView(model)
        box.addView(key)

        android.app.AlertDialog.Builder(this)
            .setTitle("Pengaturan API")
            .setView(box)
            .setPositiveButton("Simpan") { _, _ ->
                prefs.edit()
                    .putString("base", base.text.toString().trim())
                    .putString("model", model.text.toString().trim())
                    .putString("key", key.text.toString().trim())
                    .apply()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun editText(key: String, title: String) {
        val edit = EditText(this).apply {
            minLines = 8
            gravity = Gravity.TOP
            setText(prefs.getString(key, ""))
        }
        android.app.AlertDialog.Builder(this)
            .setTitle(title)
            .setView(edit)
            .setPositiveButton("Simpan") { _, _ ->
                prefs.edit().putString(key, edit.text.toString()).apply()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun restoreHistory() {
        try {
            val arr = JSONArray(prefs.getString("history", "[]"))
            for (i in 0 until arr.length()) {
                val item = arr.getJSONObject(i)
                turns.add(Turn(item.getString("role"), item.getString("text")))
            }
        } catch (_: Exception) {
        }
    }

    private fun saveHistory() {
        val arr = JSONArray()
        turns.forEach {
            arr.put(JSONObject().put("role", it.role).put("text", it.text))
        }
        prefs.edit().putString("history", arr.toString()).apply()
    }

    override fun onDestroy() {
        connection?.disconnect()
        worker.shutdownNow()
        super.onDestroy()
    }
}
