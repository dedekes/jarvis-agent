package id.jarvis.agent

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.zip.ZipInputStream

private data class Turn(val role: String, val text: String)

private enum class Tab { CHAT, BROWSER, SKILLS, CONNECTORS }

class MainActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val turns = mutableListOf<Turn>()
    private val prefs by lazy { getSharedPreferences("jarvis", MODE_PRIVATE) }

    private lateinit var content: FrameLayout
    private lateinit var navRow: LinearLayout
    private lateinit var statusDot: View
    private lateinit var statusPillText: TextView

    private val navItems = mutableMapOf<Tab, Triple<LinearLayout, TextView, TextView>>()
    private var activeTab: Tab = Tab.CHAT

    private var chatScroll: ScrollView? = null
    private var transcript: LinearLayout? = null
    private var inputFieldRef: EditText? = null
    private var sendBtnRef: TextView? = null
    private var isStreaming = false
    @Volatile private var cancelRequested = false
    @Volatile private var activeConnection: HttpURLConnection? = null
    private var activeWebView: WebView? = null

    // Muse-inspired dark obsidian + electric blue/violet palette
    private val cBg = Color.parseColor("#0B0E14")
    private val cNavBg = Color.parseColor("#10141D")
    private val cSurface = Color.parseColor("#141925")
    private val cSurface2 = Color.parseColor("#1C2333")
    private val cBorder = Color.parseColor("#263147")
    private val cText = Color.parseColor("#F1F5F9")
    private val cSubtext = Color.parseColor("#CBD5E1")
    private val cMuted = Color.parseColor("#8B9BB4")
    private val cBlue = Color.parseColor("#4F8CFF")
    private val cViolet = Color.parseColor("#8B5CF6")
    private val cCyan = Color.parseColor("#56CCF2")
    private val cGreen = Color.parseColor("#34D399")
    private val cAmber = Color.parseColor("#FBBF24")
    private val cDanger = Color.parseColor("#F87171")
    private val cUserBubbleStart = Color.parseColor("#3B6EF6")
    private val cUserBubbleEnd = Color.parseColor("#6D5AF6")
    private val cActiveTabBg = Color.parseColor("#1E2942")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        window.statusBarColor = cBg
        @Suppress("DEPRECATION")
        window.navigationBarColor = cNavBg

        restoreHistory()
        buildShell()
        selectTab(Tab.CHAT)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    private fun dpf(value: Float): Float = value * resources.displayMetrics.density

    private fun rounded(
        fill: Int,
        radiusDp: Float = 16f,
        strokeColor: Int = Color.TRANSPARENT,
        strokeDp: Float = 0f
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(fill)
        cornerRadius = dpf(radiusDp)
        if (strokeDp > 0f && strokeColor != Color.TRANSPARENT) {
            setStroke(dpf(strokeDp).toInt().coerceAtLeast(1), strokeColor)
        }
    }

    private fun gradient(
        startColor: Int,
        endColor: Int,
        radiusDp: Float = 16f,
        orientation: GradientDrawable.Orientation = GradientDrawable.Orientation.TL_BR
    ): GradientDrawable = GradientDrawable(orientation, intArrayOf(startColor, endColor)).apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dpf(radiusDp)
    }

    private fun ripple(bg: GradientDrawable, rippleColor: Int = Color.parseColor("#33FFFFFF")): RippleDrawable =
        RippleDrawable(ColorStateList.valueOf(rippleColor), bg, null)

    private fun label(
        value: String,
        sizeSp: Float,
        color: Int,
        bold: Boolean = false,
        maxLines: Int = Int.MAX_VALUE
    ): TextView = TextView(this).apply {
        text = value
        textSize = sizeSp
        setTextColor(color)
        setLineSpacing(0f, 1.22f)
        if (bold) setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        if (maxLines < Int.MAX_VALUE) {
            this.maxLines = maxLines
            ellipsize = TextUtils.TruncateAt.END
        }
    }

    private fun buildOrb(sizeDp: Int, textSizeSp: Float = 15f, pulse: Boolean = false): FrameLayout {
        val orb = FrameLayout(this).apply {
            background = gradient(cBlue, cViolet, radiusDp = sizeDp / 2f)
            elevation = dpf(if (pulse) 10f else 3f)
        }
        val glyph = label("✦", textSizeSp, Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER
        }
        orb.addView(glyph, FrameLayout.LayoutParams(-1, -1))
        if (pulse) {
            ObjectAnimator.ofFloat(orb, View.ALPHA, 1f, 0.78f, 1f).apply {
                duration = 2800L
                repeatCount = ValueAnimator.INFINITE
                interpolator = AccelerateDecelerateInterpolator()
                start()
            }
        }
        return orb
    }

    private fun pillButton(
        title: String,
        bgColor: Int = cSurface2,
        textColor: Int = cText,
        borderColor: Int = cBorder,
        onClick: () -> Unit
    ): TextView = label(title, 13f, textColor, bold = true).apply {
        gravity = Gravity.CENTER
        setPadding(dp(16), dp(10), dp(16), dp(10))
        background = ripple(rounded(bgColor, 999f, borderColor, if (borderColor == Color.TRANSPARENT) 0f else 1f))
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    private fun primaryButton(title: String, onClick: () -> Unit): TextView =
        label(title, 14f, Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(12), dp(18), dp(12))
            background = ripple(gradient(cUserBubbleStart, cUserBubbleEnd, 14f))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    private fun iconButton(icon: String, onClick: () -> Unit): TextView =
        label(icon, 16f, cSubtext, bold = false).apply {
            gravity = Gravity.CENTER
            background = ripple(rounded(cSurface2, 12f, cBorder, 1f))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    private fun styledInput(
        hint: String,
        value: String = "",
        multiline: Boolean = false,
        secret: Boolean = false
    ): EditText = EditText(this).apply {
        this.hint = hint
        setText(value)
        setTextColor(cText)
        setHintTextColor(cMuted)
        textSize = 14f
        background = rounded(cSurface2, 14f, cBorder, 1f)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        if (secret) {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        } else if (multiline) {
            minLines = 3
            maxLines = 6
            gravity = Gravity.TOP or Gravity.START
        } else {
            maxLines = 1
            isSingleLine = true
        }
    }

    private fun card(padDp: Int = 16, bg: Int = cSurface): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(padDp), dp(padDp), dp(padDp), dp(padDp))
        background = rounded(bg, 18f, cBorder, 1f)
    }

    private fun baseScroll(): ScrollView = ScrollView(this).apply {
        isFillViewport = true
        clipToPadding = false
        setPadding(dp(16), dp(4), dp(16), dp(16))
        isVerticalScrollBarEnabled = false
    }

    private fun divider(): View = View(this).apply {
        setBackgroundColor(Color.parseColor("#1D2638"))
    }

    private fun space(heightDp: Int): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(-1, dp(heightDp))
    }

    private fun sectionHeader(title: String, subtitle: String): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(2), dp(8), dp(2), dp(14))
        addView(label(title, 22f, cText, bold = true))
        addView(space(4))
        addView(label(subtitle, 13f, cMuted, bold = false))
    }

    private fun buildShell() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(cBg)
        }

        // Top app bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(10))
            setBackgroundColor(cBg)
        }

        val orb = buildOrb(36, 15f, pulse = false)
        topBar.addView(orb, LinearLayout.LayoutParams(dp(36), dp(36)).apply {
            rightMargin = dp(11)
        })

        val brandCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(label("JARVIS", 17f, cText, bold = true))
        val badge = label("AGENT", 9f, cCyan, bold = true).apply {
            setPadding(dp(6), dp(2), dp(6), dp(2))
            background = rounded(Color.parseColor("#17283D"), 6f)
        }
        titleRow.addView(badge, LinearLayout.LayoutParams(-2, -2).apply {
            leftMargin = dp(7)
        })
        brandCol.addView(titleRow)

        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        statusDot = View(this).apply {
            background = rounded(cGreen, 99f)
        }
        statusRow.addView(statusDot, LinearLayout.LayoutParams(dp(7), dp(7)).apply {
            rightMargin = dp(6)
        })
        statusPillText = label("Ready · Private", 11f, cMuted, bold = false, maxLines = 1)
        statusRow.addView(statusPillText)
        brandCol.addView(statusRow)

        topBar.addView(brandCol, LinearLayout.LayoutParams(0, -2, 1f))

        topBar.addView(iconButton("✦") { openMemoryDialog() }, LinearLayout.LayoutParams(dp(38), dp(38)).apply {
            rightMargin = dp(8)
        })
        topBar.addView(iconButton("⚙") { openSettingsDialog() }, LinearLayout.LayoutParams(dp(38), dp(38)))

        root.addView(topBar)
        root.addView(divider(), LinearLayout.LayoutParams(-1, dp(1)))

        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))

        // Bottom floating-style navigation dock
        val navContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(cNavBg)
            setPadding(dp(10), dp(8), dp(10), dp(10))
        }
        val topBorder = View(this).apply { setBackgroundColor(Color.parseColor("#1D2638")) }
        val navWrapper = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        navWrapper.addView(topBorder, LinearLayout.LayoutParams(-1, dp(1)))

        navRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        navRow.addView(createNavItem(Tab.CHAT, "●", "Chat"))
        navRow.addView(createNavItem(Tab.BROWSER, "◎", "Browser"))
        navRow.addView(createNavItem(Tab.SKILLS, "✦", "Skills"))
        navRow.addView(createNavItem(Tab.CONNECTORS, "⌘", "Connect"))
        navContainer.addView(navRow)
        navWrapper.addView(navContainer)
        root.addView(navWrapper)

        setContentView(root)
        updateStatusIdle()
    }

    private fun createNavItem(tab: Tab, icon: String, title: String): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(8), dp(6), dp(8))
            isClickable = true
            isFocusable = true
            setOnClickListener { selectTab(tab) }
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply {
                leftMargin = dp(3)
                rightMargin = dp(3)
            }
        }
        val iconTv = label(icon, 16f, cMuted, bold = false).apply { gravity = Gravity.CENTER }
        val titleTv = label(title, 11f, cMuted, bold = true).apply { gravity = Gravity.CENTER }
        box.addView(iconTv)
        box.addView(titleTv)
        navItems[tab] = Triple(box, iconTv, titleTv)
        return box
    }

    private fun selectTab(tab: Tab) {
        activeTab = tab
        navItems.forEach { (t, triple) ->
            val (box, iconTv, titleTv) = triple
            val active = (t == tab)
            box.background = ripple(rounded(if (active) cActiveTabBg else Color.TRANSPARENT, 14f))
            iconTv.setTextColor(if (active) cCyan else cMuted)
            titleTv.setTextColor(if (active) cText else cMuted)
        }
        if (tab != Tab.BROWSER) {
            activeWebView?.stopLoading()
        }
        when (tab) {
            Tab.CHAT -> showChat()
            Tab.BROWSER -> showBrowser()
            Tab.SKILLS -> showSkills()
            Tab.CONNECTORS -> showConnectors()
        }
    }

    private fun setStatus(text: String, color: Int) {
        statusDot.background = rounded(color, 99f)
        statusPillText.text = text
    }

    private fun updateStatusIdle() {
        val hasKey = prefs.getString("key", "").orEmpty().isNotBlank()
        val model = prefs.getString("model", "gpt-6-astra").orEmpty().ifBlank { "gpt-6-astra" }
        if (hasKey) {
            setStatus("Ready · $model", cGreen)
        } else {
            setStatus("Setup API key to start", cAmber)
        }
    }

    // ─── CHAT SPACE ──────────────────────────────────────────────────────────────

    private fun showChat() {
        val screen = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val scroll = baseScroll()
        chatScroll = scroll
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        transcript = list
        body.addView(list)
        scroll.addView(body)
        screen.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        // Composer dock
        val composerWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(10))
            setBackgroundColor(cBg)
        }

        val composerPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            setPadding(dp(14), dp(8), dp(8), dp(8))
            background = rounded(cSurface, 26f, cBorder, 1f)
        }

        val chatInput = EditText(this).apply {
            hint = "Ask JARVIS anything…"
            setTextColor(cText)
            setHintTextColor(cMuted)
            textSize = 15f
            background = null
            maxLines = 5
            setPadding(dp(4), dp(8), dp(8), dp(8))
        }
        inputFieldRef = chatInput
        composerPill.addView(chatInput, LinearLayout.LayoutParams(0, -2, 1f))

        val sendBtn = label("↑", 19f, Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER
            background = ripple(gradient(cUserBubbleStart, cUserBubbleEnd, 99f))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                if (isStreaming) stopStreaming() else sendPrompt(chatInput.text.toString())
            }
        }
        sendBtnRef = sendBtn
        composerPill.addView(sendBtn, LinearLayout.LayoutParams(dp(40), dp(40)))
        composerWrap.addView(composerPill)

        val helperRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(6), dp(6), 0)
        }
        helperRow.addView(label("Private & stored on this device", 11f, cMuted, false), LinearLayout.LayoutParams(0, -2, 1f))
        if (turns.isNotEmpty()) {
            val clearBtn = label("Clear chat", 11f, cMuted, bold = true).apply {
                setPadding(dp(8), dp(2), dp(4), dp(2))
                setOnClickListener { confirmClearChat() }
            }
            helperRow.addView(clearBtn)
        }
        composerWrap.addView(helperRow)

        screen.addView(composerWrap)
        swapContent(screen)
        redrawTranscript()
    }

    private fun redrawTranscript() {
        val area = transcript ?: return
        area.removeAllViews()
        if (turns.isEmpty()) {
            area.addView(buildEmptyChatHero())
            return
        }
        turns.takeLast(50).forEach { addBubble(it.role, it.text) }
        scrollToBottom()
    }

    private fun buildEmptyChatHero(): LinearLayout {
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(8), dp(28), dp(8), dp(16))
        }

        val orb = buildOrb(64, 26f, pulse = true)
        hero.addView(orb, LinearLayout.LayoutParams(dp(64), dp(64)))
        hero.addView(space(18))

        val title = label("Good to see you.", 26f, cText, bold = true).apply {
            gravity = Gravity.CENTER
        }
        hero.addView(title)
        hero.addView(space(6))

        val subtitle = label(
            "Ask JARVIS to research, plan, draft, or explore the web with your personal memory & skills.",
            14f,
            cMuted
        ).apply {
            gravity = Gravity.CENTER
            setPadding(dp(14), 0, dp(14), 0)
        }
        hero.addView(subtitle)
        hero.addView(space(22))

        val hasKey = prefs.getString("key", "").orEmpty().isNotBlank()
        if (!hasKey) {
            val setupCard = card(14, Color.parseColor("#181E2E")).apply {
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(18) }
            }
            setupCard.addView(label("Connect your AI provider", 14f, cText, bold = true))
            setupCard.addView(space(3))
            setupCard.addView(label("Add your API base URL, model, and key to start chatting.", 12f, cMuted))
            setupCard.addView(space(10))
            setupCard.addView(primaryButton("Configure API key") { openSettingsDialog() })
            hero.addView(setupCard)
        }

        val suggestionsTitle = label("TRY ASKING", 11f, cMuted, bold = true).apply {
            setPadding(dp(4), 0, dp(4), dp(8))
        }
        val sugWrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sugWrap.addView(suggestionsTitle)

        val prompts = listOf(
            "✦  Rangkum tren AI terbaru minggu ini" to "Rangkum tren AI terbaru minggu ini secara singkat dan jelas.",
            "◎  Bantu susun rencana riset proyek" to "Bantu saya menyusun rencana riset proyek langkah demi langkah.",
            "⌘  Tulis email profesional singkat" to "Buatkan template email profesional singkat untuk follow-up proyek.",
            "●  Jelaskan konsep yang rumit dengan mudah" to "Jelaskan cara kerja AI agent modern dengan bahasa sederhana."
        )
        prompts.forEach { (display, actual) ->
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(13), dp(14), dp(13))
                background = ripple(rounded(cSurface, 16f, cBorder, 1f))
                isClickable = true
                isFocusable = true
                setOnClickListener { sendPrompt(actual) }
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9) }
            }
            chip.addView(label(display, 13f, cSubtext, bold = false), LinearLayout.LayoutParams(0, -2, 1f))
            chip.addView(label("→", 14f, cMuted, bold = true))
            sugWrap.addView(chip)
        }
        hero.addView(sugWrap, LinearLayout.LayoutParams(-1, -2))
        return hero
    }

    private fun addBubble(role: String, message: String): TextView {
        val area = transcript ?: return TextView(this)
        val isUser = role == "user"

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = if (isUser) Gravity.END else Gravity.START
            setPadding(
                if (isUser) dp(44) else 0,
                dp(5),
                if (isUser) 0 else dp(28),
                dp(5)
            )
        }

        if (!isUser) {
            val miniOrb = buildOrb(26, 11f, pulse = false)
            row.addView(miniOrb, LinearLayout.LayoutParams(dp(26), dp(26)).apply {
                rightMargin = dp(8)
                topMargin = dp(2)
            })
        }

        val bubbleTv = label(message, 15f, if (isUser) Color.WHITE else cText).apply {
            setPadding(dp(15), dp(11), dp(15), dp(11))
            setTextIsSelectable(true)
            background = if (isUser) {
                gradient(cUserBubbleStart, cUserBubbleEnd, 20f)
            } else {
                rounded(cSurface, 20f, cBorder, 1f)
            }
        }
        row.addView(bubbleTv, LinearLayout.LayoutParams(-2, -2))
        area.addView(row)
        return bubbleTv
    }

    private fun scrollToBottom() {
        chatScroll?.post { chatScroll?.fullScroll(View.FOCUS_DOWN) }
    }

    private fun setStreamingUi(streaming: Boolean) {
        isStreaming = streaming
        sendBtnRef?.text = if (streaming) "■" else "↑"
        sendBtnRef?.background = ripple(
            if (streaming) rounded(cDanger, 99f) else gradient(cUserBubbleStart, cUserBubbleEnd, 99f)
        )
    }

    private fun stopStreaming() {
        cancelRequested = true
        worker.execute {
            try { activeConnection?.disconnect() } catch (_: Exception) {}
        }
        setStreamingUi(false)
        setStatus("Stopped", cAmber)
    }

    private fun sendPrompt(raw: String) {
        val prompt = raw.trim()
        if (prompt.isEmpty()) return
        val token = prefs.getString("key", "").orEmpty()
        if (token.isBlank()) {
            openSettingsDialog()
            return
        }
        val model = prefs.getString("model", "gpt-6-astra").orEmpty().ifBlank { "gpt-6-astra" }
        val base = prefs.getString("base", "https://jarvisai.to/v1").orEmpty().ifBlank { "https://jarvisai.to/v1" }.trimEnd('/')

        inputFieldRef?.setText("")
        turns.add(Turn("user", prompt))
        saveHistory()
        redrawTranscript()

        cancelRequested = false
        setStreamingUi(true)
        setStatus("Thinking…", cViolet)
        val responseTv = addBubble("assistant", "…")
        scrollToBottom()

        worker.execute {
            try {
                val arr = JSONArray()
                val memory = prefs.getString("memory", "").orEmpty()
                val skills = prefs.getString("skills", "").orEmpty()
                val systemPrompt = buildString {
                    append("You are JARVIS, a concise, helpful, and honest Indonesian personal AI agent.")
                    if (memory.isNotBlank()) append("\n\nUser memory:\n$memory")
                    if (skills.isNotBlank()) append("\n\nActive skill notes:\n$skills")
                }
                arr.put(JSONObject().put("role", "system").put("content", systemPrompt))
                turns.takeLast(24).forEach {
                    arr.put(JSONObject().put("role", it.role).put("content", it.text))
                }
                val body = JSONObject()
                    .put("model", model)
                    .put("input", arr)
                    .put("stream", true)

                val conn = (URL("$base/responses").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 20000
                    readTimeout = 90000
                    doOutput = true
                    setRequestProperty("Authorization", "Bearer $token")
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Accept", "text/event-stream")
                }
                activeConnection = conn
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

                if (conn.responseCode !in 200..299) {
                    val err = conn.errorStream?.bufferedReader()?.readText()?.take(400).orEmpty()
                    throw Exception("HTTP ${conn.responseCode}: $err")
                }

                val answer = StringBuilder()
                conn.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    for (line in lines) {
                        if (cancelRequested) break
                        if (!line.startsWith("data:")) continue
                        val payload = line.removePrefix("data:").trim()
                        if (payload == "[DONE]") break
                        try {
                            val obj = JSONObject(payload)
                            if (obj.optString("type") == "response.output_text.delta") {
                                answer.append(obj.optString("delta"))
                                val snapshot = answer.toString()
                                runOnUiThread {
                                    responseTv.text = snapshot
                                    scrollToBottom()
                                }
                            }
                        } catch (_: Exception) {}
                    }
                }

                val finalText = answer.toString().ifBlank {
                    if (cancelRequested) "(Dihentikan)" else "Tidak ada teks terbaca dari provider."
                }
                turns.add(Turn("assistant", finalText))
                saveHistory()
                runOnUiThread {
                    responseTv.text = finalText
                    setStreamingUi(false)
                    updateStatusIdle()
                    scrollToBottom()
                }
            } catch (e: Exception) {
                val msg = if (cancelRequested) "(Dihentikan)" else "Gagal: ${e.message ?: "koneksi bermasalah"}"
                runOnUiThread {
                    responseTv.text = msg
                    setStreamingUi(false)
                    if (cancelRequested) updateStatusIdle() else setStatus("Connection error", cDanger)
                }
            } finally {
                activeConnection = null
            }
        }
    }

    private fun confirmClearChat() {
        AlertDialog.Builder(this)
            .setTitle("Clear conversation?")
            .setMessage("This removes local chat history from this device.")
            .setPositiveButton("Clear") { _, _ ->
                turns.clear()
                saveHistory()
                redrawTranscript()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ─── BROWSER SPACE ───────────────────────────────────────────────────────────

    private fun showBrowser() {
        val screen = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(8))
        }

        val lastUrl = prefs.getString("last_url", "https://www.google.com").orEmpty().ifBlank { "https://www.google.com" }
        val address = styledInput("Search or enter URL…", lastUrl)

        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = ColorStateList.valueOf(cBlue)
            progressBackgroundTintList = ColorStateList.valueOf(cSurface2)
            visibility = View.GONE
        }

        val web = WebView(this).apply {
            setBackgroundColor(cSurface)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    if (!url.isNullOrBlank()) {
                        address.setText(url)
                        prefs.edit().putString("last_url", url).apply()
                    }
                    progress.visibility = View.GONE
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    if (newProgress in 1..99) {
                        progress.visibility = View.VISIBLE
                        progress.progress = newProgress
                    } else {
                        progress.visibility = View.GONE
                    }
                }
            }
        }
        activeWebView = web

        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        toolbar.addView(iconButton("‹") { if (web.canGoBack()) web.goBack() }, LinearLayout.LayoutParams(dp(38), dp(42)).apply { rightMargin = dp(6) })
        toolbar.addView(iconButton("›") { if (web.canGoForward()) web.goForward() }, LinearLayout.LayoutParams(dp(38), dp(42)).apply { rightMargin = dp(6) })
        toolbar.addView(address, LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(6) })
        toolbar.addView(primaryButton("Go") { loadBrowserUrl(address.text.toString(), web) }, LinearLayout.LayoutParams(-2, dp(42)))

        screen.addView(toolbar)
        screen.addView(space(6))
        screen.addView(progress, LinearLayout.LayoutParams(-1, dp(3)))
        screen.addView(space(4))

        val webWrap = FrameLayout(this).apply {
            background = rounded(cSurface, 16f, cBorder, 1f)
            clipToOutline = true
        }
        webWrap.addView(web, FrameLayout.LayoutParams(-1, -1))
        screen.addView(webWrap, LinearLayout.LayoutParams(-1, 0, 1f))

        swapContent(screen)
        loadBrowserUrl(lastUrl, web)
    }

    private fun loadBrowserUrl(raw: String, web: WebView) {
        var url = raw.trim()
        if (url.isEmpty()) return
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            url = if (url.contains(".") && !url.contains(" ")) {
                "https://$url"
            } else {
                "https://www.google.com/search?q=" + Uri.encode(url)
            }
        }
        prefs.edit().putString("last_url", url).apply()
        web.loadUrl(url)
    }

    // ─── SKILLS SPACE ────────────────────────────────────────────────────────────

    private fun showSkills() {
        val scroll = baseScroll()
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        body.addView(sectionHeader("Skills", "Extend JARVIS with reusable workflows and local skill notes."))

        // Quick skill notes card
        val notesCard = card()
        val notesHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        notesHeader.addView(label("Active skill instructions", 15f, cText, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
        notesHeader.addView(pillButton("Edit") { openMemoryDialog() })
        notesCard.addView(notesHeader)
        notesCard.addView(space(6))
        val savedNotes = prefs.getString("skills", "").orEmpty()
        notesCard.addView(
            label(
                if (savedNotes.isBlank()) "No active instructions yet. Tap Edit to guide how JARVIS behaves."
                else savedNotes.take(220),
                13f,
                cMuted
            )
        )
        body.addView(notesCard)
        body.addView(space(14))

        // Install from GitHub card
        val installCard = card()
        installCard.addView(label("Install from GitHub", 15f, cText, bold = true))
        installCard.addView(space(4))
        installCard.addView(label("Paste a public repository URL, ZIP archive, or raw .skill link.", 12f, cMuted))
        installCard.addView(space(10))
        val urlInput = styledInput("https://github.com/owner/repo")
        installCard.addView(urlInput)
        installCard.addView(space(10))
        installCard.addView(primaryButton("Download & install") { downloadSkill(urlInput.text.toString()) })
        body.addView(installCard)
        body.addView(space(18))

        body.addView(label("INSTALLED ON THIS DEVICE", 11f, cMuted, bold = true).apply {
            setPadding(dp(4), 0, dp(4), dp(8))
        })

        val dir = File(filesDir, "skills")
        val files = dir.listFiles()?.sortedByDescending { it.lastModified() }.orEmpty()
        if (files.isEmpty()) {
            val emptyCard = card(18)
            emptyCard.addView(label("No skills installed yet.", 14f, cSubtext, bold = true))
            emptyCard.addView(space(3))
            emptyCard.addView(label("Downloaded skill packages will appear here and stay offline on your device.", 12f, cMuted))
            body.addView(emptyCard)
        } else {
            files.forEach { file ->
                val item = card(14).apply {
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
                }
                val top = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val badge = buildOrb(34, 13f, pulse = false)
                top.addView(badge, LinearLayout.LayoutParams(dp(34), dp(34)).apply { rightMargin = dp(12) })

                val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                info.addView(label(file.name, 14f, cText, bold = true, maxLines = 1))
                info.addView(label(if (file.isDirectory) "Package folder · local" else "Skill file · local", 11f, cMuted))
                top.addView(info, LinearLayout.LayoutParams(0, -2, 1f))

                top.addView(
                    pillButton("Remove", bgColor = Color.parseColor("#2A1A21"), textColor = cDanger, borderColor = Color.parseColor("#472630")) {
                        file.deleteRecursively()
                        Toast.makeText(this, "Removed ${file.name}", Toast.LENGTH_SHORT).show()
                        showSkills()
                    }
                )
                item.addView(top)
                body.addView(item)
            }
        }

        scroll.addView(body)
        swapContent(scroll)
    }

    private fun downloadSkill(raw: String) {
        var url = raw.trim()
        if (url.isBlank()) return
        if (url.matches(Regex("https://github\\.com/[^/]+/[^/]+/?"))) {
            url = url.trimEnd('/') + "/archive/refs/heads/main.zip"
        }
        val finalUrl = url
        Toast.makeText(this, "Downloading skill…", Toast.LENGTH_SHORT).show()
        worker.execute {
            try {
                val conn = URL(finalUrl).openConnection() as HttpURLConnection
                conn.connectTimeout = 20000
                conn.readTimeout = 60000
                conn.setRequestProperty("User-Agent", "JARVIS-Android")
                if (conn.responseCode !in 200..299) throw Exception("HTTP ${conn.responseCode}")
                val folder = File(filesDir, "skills").apply { mkdirs() }
                val safe = finalUrl
                    .substringAfter("github.com/")
                    .substringBefore("/archive")
                    .replace(Regex("[^A-Za-z0-9._-]"), "-")
                    .ifBlank { "skill-${System.currentTimeMillis()}" }

                if (finalUrl.endsWith(".zip")) {
                    val zipFile = File(cacheDir, "$safe.zip")
                    conn.inputStream.use { input -> FileOutputStream(zipFile).use { input.copyTo(it) } }
                    val installDir = File(folder, safe).apply { mkdirs() }
                    ZipInputStream(zipFile.inputStream()).use { zip ->
                        var entry = zip.nextEntry
                        while (entry != null) {
                            val clean = entry.name.replace("..", "").trimStart('/')
                            val out = File(installDir, clean)
                            if (entry.isDirectory) out.mkdirs() else {
                                out.parentFile?.mkdirs()
                                FileOutputStream(out).use { zip.copyTo(it) }
                            }
                            entry = zip.nextEntry
                        }
                    }
                    zipFile.delete()
                } else {
                    conn.inputStream.use { input -> FileOutputStream(File(folder, "$safe.skill")).use { input.copyTo(it) } }
                }
                runOnUiThread {
                    Toast.makeText(this, "Skill installed", Toast.LENGTH_LONG).show()
                    if (activeTab == Tab.SKILLS) showSkills()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    // ─── CONNECTORS SPACE ────────────────────────────────────────────────────────

    private fun showConnectors() {
        val scroll = baseScroll()
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        body.addView(sectionHeader("Connectors", "Manage API endpoints and local integrations you trust."))

        // Trust banner (Muse-style privacy & control indicator)
        val trustCard = card(14, Color.parseColor("#111D2E")).apply {
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) }
        }
        trustCard.addView(label("●  You're in control", 13f, cGreen, bold = true))
        trustCard.addView(space(3))
        trustCard.addView(label("All connector tokens are stored locally on this device and can be revoked anytime.", 12f, cSubtext))
        body.addView(trustCard)

        body.addView(primaryButton("+ Add connector") { addConnectorDialog() })
        body.addView(space(16))

        val arr = connectors()
        if (arr.length() == 0) {
            val emptyCard = card(18)
            emptyCard.addView(label("No connectors added", 14f, cSubtext, bold = true))
            emptyCard.addView(space(3))
            emptyCard.addView(label("Add custom API endpoints to expand what JARVIS can access.", 12f, cMuted))
            body.addView(emptyCard)
        } else {
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val hasToken = obj.optString("token").isNotBlank()
                val item = card(15).apply {
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
                }
                val top = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                info.addView(label(obj.optString("name", "Connector"), 15f, cText, bold = true))
                info.addView(label(obj.optString("base"), 12f, cMuted, maxLines = 1))
                info.addView(space(4))
                info.addView(
                    label(
                        if (hasToken) "●  Token stored locally" else "●  No token saved",
                        11f,
                        if (hasToken) cGreen else cAmber,
                        bold = true
                    )
                )
                top.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
                top.addView(
                    pillButton("Revoke", bgColor = Color.parseColor("#2A1A21"), textColor = cDanger, borderColor = Color.parseColor("#472630")) {
                        removeConnector(i)
                        showConnectors()
                    }
                )
                item.addView(top)
                body.addView(item)
            }
        }

        scroll.addView(body)
        swapContent(scroll)
    }

    private fun addConnectorDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        val name = styledInput("Name", "My connector")
        val base = styledInput("Base URL", "https://")
        val token = styledInput("Token (optional)", secret = true)
        box.addView(label("Name", 12f, cMuted, bold = true))
        box.addView(name)
        box.addView(space(10))
        box.addView(label("Base URL", 12f, cMuted, bold = true))
        box.addView(base)
        box.addView(space(10))
        box.addView(label("Access token (optional)", 12f, cMuted, bold = true))
        box.addView(token)

        AlertDialog.Builder(this)
            .setTitle("Add connector")
            .setView(box)
            .setPositiveButton("Add") { _, _ ->
                val arr = connectors()
                arr.put(
                    JSONObject()
                        .put("name", name.text.toString().trim().ifBlank { "Connector" })
                        .put("base", base.text.toString().trim())
                        .put("token", token.text.toString().trim())
                )
                prefs.edit().putString("connectors", arr.toString()).apply()
                showConnectors()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun connectors(): JSONArray = try {
        JSONArray(prefs.getString("connectors", "[]").orEmpty())
    } catch (_: Exception) {
        JSONArray()
    }

    private fun removeConnector(index: Int) {
        val old = connectors()
        val next = JSONArray()
        for (i in 0 until old.length()) {
            if (i != index) next.put(old.get(i))
        }
        prefs.edit().putString("connectors", next.toString()).apply()
    }

    // ─── DIALOGS ─────────────────────────────────────────────────────────────────

    private fun openMemoryDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        val memory = styledInput("What should JARVIS remember about you?", prefs.getString("memory", "").orEmpty(), multiline = true)
        val skills = styledInput("How should JARVIS behave or respond?", prefs.getString("skills", "").orEmpty(), multiline = true)

        box.addView(label("Memory (facts & context)", 12f, cMuted, bold = true))
        box.addView(space(4))
        box.addView(memory)
        box.addView(space(12))
        box.addView(label("Soul / skill instructions", 12f, cMuted, bold = true))
        box.addView(space(4))
        box.addView(skills)

        AlertDialog.Builder(this)
            .setTitle("Memory & Persona")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                prefs.edit()
                    .putString("memory", memory.text.toString().trim())
                    .putString("skills", skills.text.toString().trim())
                    .apply()
                Toast.makeText(this, "Memory updated", Toast.LENGTH_SHORT).show()
                if (activeTab == Tab.SKILLS) showSkills()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun openSettingsDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        val base = styledInput("https://jarvisai.to/v1", prefs.getString("base", "https://jarvisai.to/v1").orEmpty())
        val model = styledInput("gpt-6-astra", prefs.getString("model", "gpt-6-astra").orEmpty())
        val key = styledInput("sk-...", prefs.getString("key", "").orEmpty(), secret = true)

        box.addView(label("Base URL", 12f, cMuted, bold = true))
        box.addView(space(4))
        box.addView(base)
        box.addView(space(10))
        box.addView(label("Model", 12f, cMuted, bold = true))
        box.addView(space(4))
        box.addView(model)
        box.addView(space(10))
        box.addView(label("API key (stored locally)", 12f, cMuted, bold = true))
        box.addView(space(4))
        box.addView(key)

        AlertDialog.Builder(this)
            .setTitle("JARVIS API Settings")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                prefs.edit()
                    .putString("base", base.text.toString().trim())
                    .putString("model", model.text.toString().trim())
                    .putString("key", key.text.toString().trim())
                    .apply()
                updateStatusIdle()
                if (activeTab == Tab.CHAT && turns.isEmpty()) redrawTranscript()
            }
            .setNeutralButton("Memory") { _, _ -> openMemoryDialog() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ─── HELPERS ─────────────────────────────────────────────────────────────────

    private fun swapContent(view: View) {
        view.alpha = 0f
        content.removeAllViews()
        content.addView(view, FrameLayout.LayoutParams(-1, -1))
        view.animate().alpha(1f).setDuration(180L).start()
    }

    private fun restoreHistory() {
        try {
            val arr = JSONArray(prefs.getString("history", "[]").orEmpty())
            for (i in 0 until arr.length()) {
                val item = arr.getJSONObject(i)
                turns.add(Turn(item.getString("role"), item.getString("text")))
            }
        } catch (_: Exception) {}
    }

    private fun saveHistory() {
        val arr = JSONArray()
        turns.takeLast(80).forEach {
            arr.put(JSONObject().put("role", it.role).put("text", it.text))
        }
        prefs.edit().putString("history", arr.toString()).apply()
    }

    override fun onDestroy() {
        cancelRequested = true
        try { activeConnection?.disconnect() } catch (_: Exception) {}
        activeWebView?.destroy()
        worker.shutdownNow()
        super.onDestroy()
    }
}
