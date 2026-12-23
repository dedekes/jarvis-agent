package id.jarvis.agent

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.net.http.SslError
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.text.method.LinkMovementMethod
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import io.noties.markwon.Markwon
import io.noties.markwon.ext.strikethrough.StrikethroughPlugin
import io.noties.markwon.ext.tables.TablePlugin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import okhttp3.Call
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.zip.ZipInputStream

private enum class Tab { CHAT, ROUTER, AGENTS, BROWSER, SKILLS, CONTROL }

class MainActivity : Activity() {
    private val worker = Executors.newFixedThreadPool(4)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val markwon: Markwon by lazy {
        Markwon.builder(this)
            .usePlugin(TablePlugin.create(this))
            .usePlugin(StrikethroughPlugin.create())
            .build()
    }
    private val prefs by lazy { getSharedPreferences("jarvis", MODE_PRIVATE) }

    private val agents = mutableListOf<AgentProfile>()
    private var activeAgentId: String = ""
    private val turns = mutableListOf<ChatTurn>()

    private lateinit var content: FrameLayout
    private lateinit var headerOrb: FrameLayout
    private lateinit var headerOrbGlyph: TextView
    private lateinit var headerTitle: TextView
    private lateinit var headerBadge: TextView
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
    @Volatile private var lastStreamUiMs = 0L
    private val healthCheckRunning = java.util.concurrent.atomic.AtomicBoolean(false)
    private val activeCalls = CopyOnWriteArrayList<Call>()
    private var activeWebView: WebView? = null
    private var selectedWebAgentId: String = ""
    private val healthMap = ConcurrentHashMap<String, AgentClient.HealthResult>()
    private var pendingExportPassword: String = ""
    private var pendingExportIncludeKeys: Boolean = false
    private var pendingImportText: String = ""

    private companion object {
        const val REQ_EXPORT_DOC = 4101
        const val REQ_IMPORT_DOC = 4102
        const val KEY_WIZARD_DISMISSED = "wizard_dismissed"
    }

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

        agents.clear()
        agents.addAll(AgentStore.loadAgents(prefs))
        activeAgentId = AgentStore.getActiveId(prefs, agents)
        selectedWebAgentId = agents.firstOrNull { it.isWeb }?.id.orEmpty()
        loadActiveHistory()

        buildShell()
        selectTab(Tab.CHAT)
    }

    private fun currentAgent(): AgentProfile {
        agents.firstOrNull { it.id == activeAgentId }?.let { return it }
        agents.firstOrNull()?.let { return it }
        val seeded = AgentStore.newPreset("astra6")
        agents.add(seeded)
        activeAgentId = seeded.id
        return seeded
    }

    /** Renders assistant markdown natively (Markwon); user text stays plain. */
    private fun renderAssistant(tv: TextView, markdown: String) {
        try {
            markwon.setMarkdown(tv, markdown)
            tv.movementMethod = LinkMovementMethod.getInstance()
        } catch (_: Exception) {
            tv.text = markdown
        }
    }

    private fun loadActiveHistory() {
        turns.clear()
        turns.addAll(AgentStore.loadHistory(prefs, currentAgent().id))
    }

    private fun saveActiveHistory() {
        AgentStore.saveHistory(prefs, currentAgent().id, turns)
    }

    private fun parseHex(hex: String, fallback: Int = cViolet): Int = try {
        Color.parseColor(hex)
    } catch (_: Exception) {
        fallback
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

    private fun buildOrb(
        sizeDp: Int,
        glyphChar: String = "✦",
        color1: Int = cBlue,
        color2: Int = cViolet,
        textSizeSp: Float = 15f,
        pulse: Boolean = false
    ): Pair<FrameLayout, TextView> {
        val orb = FrameLayout(this).apply {
            background = gradient(color1, color2, radiusDp = sizeDp / 2f)
            elevation = dpf(if (pulse) 10f else 3f)
        }
        val glyph = label(glyphChar, textSizeSp, Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER
        }
        orb.addView(glyph, FrameLayout.LayoutParams(-1, -1))
        if (pulse) {
            val animator = ObjectAnimator.ofFloat(orb, View.ALPHA, 1f, 0.78f, 1f).apply {
                duration = 2800L
                repeatCount = ValueAnimator.INFINITE
                interpolator = AccelerateDecelerateInterpolator()
            }
            orb.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) { animator.start() }
                override fun onViewDetachedFromWindow(v: View) { animator.cancel() }
            })
        }
        return orb to glyph
    }

    private fun pillButton(
        title: String,
        bgColor: Int = cSurface2,
        textColor: Int = cText,
        borderColor: Int = cBorder,
        onClick: () -> Unit
    ): TextView = label(title, 12.5f, textColor, bold = true).apply {
        gravity = Gravity.CENTER
        setPadding(dp(13), dp(8), dp(13), dp(8))
        background = ripple(rounded(bgColor, 999f, borderColor, if (borderColor == Color.TRANSPARENT) 0f else 1f))
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    private fun primaryButton(title: String, onClick: () -> Unit): TextView =
        label(title, 13.5f, Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(11), dp(16), dp(11))
            background = ripple(gradient(cUserBubbleStart, cUserBubbleEnd, 14f))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    private fun iconButton(icon: String, onClick: () -> Unit): TextView =
        label(icon, 16f, cSubtext, bold = false).apply {
            gravity = Gravity.CENTER
            contentDescription = icon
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
        setPadding(dp(14), dp(11), dp(14), dp(11))
        if (secret) {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        } else if (multiline) {
            minLines = 3
            maxLines = 6
            gravity = Gravity.TOP or Gravity.START
        } else {
            maxLines = 1
            isSingleLine = true
        }
    }

    private fun card(padDp: Int = 15, bg: Int = cSurface): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(padDp), dp(padDp), dp(padDp), dp(padDp))
        background = rounded(bg, 18f, cBorder, 1f)
    }

    private fun baseScroll(): ScrollView = ScrollView(this).apply {
        isFillViewport = true
        clipToPadding = false
        setPadding(dp(14), dp(4), dp(14), dp(16))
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
        setPadding(dp(2), dp(8), dp(2), dp(12))
        addView(label(title, 22f, cText, bold = true))
        addView(space(3))
        addView(label(subtitle, 13f, cMuted, bold = false))
    }

    // ─── SHELL & NAVIGATION ──────────────────────────────────────────────────────

    private fun buildShell() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(cBg)
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(11), dp(14), dp(10))
            setBackgroundColor(cBg)
        }

        // Clickable active agent switcher cluster
        val switcher = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(3), dp(8), dp(3))
            background = ripple(rounded(Color.TRANSPARENT, 14f))
            isClickable = true
            isFocusable = true
            setOnClickListener { openAgentSwitcher() }
        }

        val (orb, glyph) = buildOrb(36, "✦", cBlue, cViolet, 15f, pulse = false)
        headerOrb = orb
        headerOrbGlyph = glyph
        switcher.addView(orb, LinearLayout.LayoutParams(dp(36), dp(36)).apply { rightMargin = dp(10) })

        val brandCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headerTitle = label("JARVIS", 16f, cText, bold = true, maxLines = 1)
        titleRow.addView(headerTitle)
        headerBadge = label("▾", 12f, cMuted, bold = true).apply {
            setPadding(dp(5), 0, 0, 0)
        }
        titleRow.addView(headerBadge)
        brandCol.addView(titleRow)

        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        statusDot = View(this).apply { background = rounded(cGreen, 99f) }
        statusRow.addView(statusDot, LinearLayout.LayoutParams(dp(7), dp(7)).apply { rightMargin = dp(6) })
        statusPillText = label("Ready", 11f, cMuted, bold = false, maxLines = 1)
        statusRow.addView(statusPillText)
        brandCol.addView(statusRow)

        switcher.addView(brandCol)
        topBar.addView(switcher, LinearLayout.LayoutParams(0, -2, 1f))

        topBar.addView(iconButton("⇄") { openCompareDialog() }, LinearLayout.LayoutParams(dp(36), dp(36)).apply { rightMargin = dp(7) })
        topBar.addView(iconButton("✦") { openMemoryDialog(currentAgent()) }, LinearLayout.LayoutParams(dp(36), dp(36)).apply { rightMargin = dp(7) })
        topBar.addView(iconButton("⚙") { openAgentEditor(currentAgent(), isNew = false) }, LinearLayout.LayoutParams(dp(36), dp(36)))

        root.addView(topBar)
        root.addView(divider(), LinearLayout.LayoutParams(-1, dp(1)))

        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))

        // Bottom 5-tab navigation dock
        val navWrapper = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        navWrapper.addView(View(this).apply { setBackgroundColor(Color.parseColor("#1D2638")) }, LinearLayout.LayoutParams(-1, dp(1)))

        val navRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundColor(cNavBg)
            setPadding(dp(6), dp(7), dp(6), dp(9))
        }
        navRow.addView(createNavItem(Tab.CHAT, "●", "Chat"))
        navRow.addView(createNavItem(Tab.ROUTER, "9", "Router"))
        navRow.addView(createNavItem(Tab.AGENTS, "◈", "Agents"))
        navRow.addView(createNavItem(Tab.BROWSER, "◎", "Browser"))
        navRow.addView(createNavItem(Tab.CONTROL, "⌘", "Control"))
        navWrapper.addView(navRow)
        root.addView(navWrapper)

        root.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars())
            v.setPadding(0, bars.top, 0, bars.bottom)
            insets
        }
        setContentView(root)
        refreshHeader()
    }

    private fun createNavItem(tab: Tab, icon: String, title: String): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(4), dp(7), dp(4), dp(7))
            isClickable = true
            isFocusable = true
            setOnClickListener { selectTab(tab) }
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply {
                leftMargin = dp(2)
                rightMargin = dp(2)
            }
        }
        val iconTv = label(icon, 15f, cMuted, bold = false).apply { gravity = Gravity.CENTER }
        val titleTv = label(title, 10.5f, cMuted, bold = true).apply { gravity = Gravity.CENTER }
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
            box.background = ripple(rounded(if (active) cActiveTabBg else Color.TRANSPARENT, 13f))
            iconTv.setTextColor(if (active) cCyan else cMuted)
            titleTv.setTextColor(if (active) cText else cMuted)
        }
        if (tab != Tab.BROWSER) {
            activeWebView?.stopLoading()
        }
        refreshHeader()
        when (tab) {
            Tab.CHAT -> showChat()
            Tab.ROUTER -> showRouter()
            Tab.AGENTS -> showAgents()
            Tab.BROWSER -> showBrowser()
            Tab.SKILLS -> showSkills()
            Tab.CONTROL -> showControl()
        }
    }

    private fun refreshHeader() {
        val a = currentAgent()
        val accent = parseHex(a.colorHex, cViolet)
        headerOrb.background = gradient(accent, cBlue, radiusDp = 18f)
        headerOrbGlyph.text = a.glyph.ifBlank { "✦" }
        headerTitle.text = a.name
        when {
            a.isWeb -> setStatus("Web Space · isolated profile", cAmber)
            a.isConfigured -> setStatus("${a.model} · Ready", cGreen)
            else -> setStatus("Add API key for ${a.name}", cAmber)
        }
    }

    private fun setStatus(text: String, color: Int) {
        statusDot.background = rounded(color, 99f)
        statusPillText.text = text
    }

    private fun switchToAgent(agent: AgentProfile, openTargetTab: Boolean = true) {
        if (isStreaming) stopStreaming()
        activeAgentId = agent.id
        AgentStore.setActiveId(prefs, agent.id)
        loadActiveHistory()
        if (agent.isWeb) selectedWebAgentId = agent.id
        AgentStore.logActivity(prefs, agent.name, "agent.switch", "${agent.protocolLabel()} · ${agent.model.ifBlank { agent.webUrl }}", "info")
        refreshHeader()
        if (openTargetTab) {
            selectTab(if (agent.isWeb) Tab.BROWSER else Tab.CHAT)
        } else if (activeTab == Tab.CHAT) {
            redrawTranscript()
        } else if (activeTab == Tab.AGENTS) {
            showAgents()
        }
    }

    private fun openAgentSwitcher() {
        val labels = agents.map { a ->
            val mark = if (a.id == activeAgentId) "● " else "○ "
            val detail = if (a.isWeb) "Web" else a.model.ifBlank { a.protocolLabel() }
            "$mark${a.glyph} ${a.name}  ($detail)"
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Switch AI Agent")
            .setItems(labels) { _, which ->
                switchToAgent(agents[which], openTargetTab = true)
            }
            .setNeutralButton("+ Add Agent") { _, _ -> openAddPresetDialog() }
            .setNegativeButton("Close", null)
            .show()
    }

    // ─── CHAT SPACE ──────────────────────────────────────────────────────────────

    private fun showChat() {
        val screen = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        buildWizardCard()?.let { screen.addView(it) }

        val scroll = baseScroll()
        chatScroll = scroll
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(6))
        }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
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
            val a = currentAgent()
            hint = if (a.isWeb) "Switch to API agent to chat…" else "Ask ${a.name}…"
            setTextColor(cText)
            setHintTextColor(cMuted)
            textSize = 15f
            background = null
            maxLines = 5
            imeOptions = EditorInfo.IME_ACTION_SEND
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    if (!isStreaming) requestSendPrompt(text.toString())
                    true
                } else {
                    false
                }
            }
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
                if (isStreaming) stopStreaming() else requestSendPrompt(chatInput.text.toString())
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
        val a = currentAgent()
        val isolationText = if (a.requireApproval) "Isolated · Approval ON" else "Isolated profile · ${a.protocolLabel()}"
        helperRow.addView(label(isolationText, 11f, cMuted, false), LinearLayout.LayoutParams(0, -2, 1f))
        if (turns.isNotEmpty()) {
            helperRow.addView(label("Clear chat", 11f, cMuted, bold = true).apply {
                setPadding(dp(8), dp(2), dp(4), dp(2))
                setOnClickListener { confirmClearChat() }
            })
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
        turns.takeLast(60).forEach { addBubble(it.role, it.text, it.tag) }
        scrollToBottom()
    }

    private fun buildEmptyChatHero(): LinearLayout {
        val a = currentAgent()
        val accent = parseHex(a.colorHex, cViolet)
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(8), dp(22), dp(8), dp(14))
        }

        val (orb, _) = buildOrb(62, a.glyph.ifBlank { "✦" }, accent, cBlue, 25f, pulse = true)
        hero.addView(orb, LinearLayout.LayoutParams(dp(62), dp(62)))
        hero.addView(space(14))

        hero.addView(label(a.name, 24f, cText, bold = true).apply { gravity = Gravity.CENTER })
        hero.addView(space(4))

        val sub = if (a.isWeb) {
            "This is a web-session agent. Open it in the Browser tab, or switch to an API agent."
        } else {
            "Isolated memory, soul, and chat history on this device. Switch or compare agents anytime."
        }
        hero.addView(label(sub, 13.5f, cMuted).apply {
            gravity = Gravity.CENTER
            setPadding(dp(14), 0, dp(14), 0)
        })
        hero.addView(space(18))

        if (a.isWeb) {
            hero.addView(primaryButton("Open ${a.name} in Browser") {
                selectedWebAgentId = a.id
                selectTab(Tab.BROWSER)
            })
            return hero
        }

        if (!a.isConfigured) {
            val setupCard = card(14, Color.parseColor("#181E2E")).apply {
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) }
            }
            setupCard.addView(label("Connect ${a.name}", 14f, cText, bold = true))
            setupCard.addView(space(3))
            setupCard.addView(label("Add an API key for ${a.model} (${a.baseUrl}).", 12f, cMuted))
            setupCard.addView(space(10))
            setupCard.addView(primaryButton("Configure API key") { openAgentEditor(a, isNew = false) })
            hero.addView(setupCard)
        }

        // Quick action row: Compare Astra vs Sol + Switch Agents
        val quickRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) }
        }
        quickRow.addView(pillButton("⇄ Compare agents", bgColor = cSurface, borderColor = cBorder) { openCompareDialog() }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) })
        quickRow.addView(pillButton("◈ Manage agents", bgColor = cSurface, borderColor = cBorder) { selectTab(Tab.AGENTS) }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(6) })
        hero.addView(quickRow)

        val prompts = listOf(
            "✦  Rangkum tren AI agent terbaru" to "Rangkum tren AI agent terbaru secara singkat dan praktis.",
            "☀  Susun rencana kerja hari ini" to "Bantu saya menyusun prioritas rencana kerja hari ini dalam 5 langkah.",
            "⌘  Rancang arsitektur multi-agent" to "Rancang arsitektur multi-agent sederhana untuk riset dan coding.",
            "◎  Tulis pesan follow-up profesional" to "Buatkan template pesan follow-up proyek yang singkat dan sopan."
        )
        prompts.forEach { (display, actual) ->
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = ripple(rounded(cSurface, 16f, cBorder, 1f))
                isClickable = true
                isFocusable = true
                setOnClickListener { requestSendPrompt(actual) }
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
            }
            chip.addView(label(display, 13f, cSubtext), LinearLayout.LayoutParams(0, -2, 1f))
            chip.addView(label("→", 14f, cMuted, bold = true))
            hero.addView(chip)
        }
        return hero
    }

    private fun addBubble(role: String, message: String, tag: String = ""): TextView {
        val area = transcript ?: return TextView(this)
        val isUser = role == "user"
        val a = currentAgent()
        val accent = parseHex(a.colorHex, cViolet)

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = if (isUser) Gravity.END else Gravity.START
            setPadding(
                if (isUser) dp(42) else 0,
                dp(5),
                if (isUser) 0 else dp(24),
                dp(5)
            )
        }

        if (!isUser) {
            val (miniOrb, _) = buildOrb(26, a.glyph.ifBlank { "✦" }, accent, cBlue, 11f, pulse = false)
            row.addView(miniOrb, LinearLayout.LayoutParams(dp(26), dp(26)).apply {
                rightMargin = dp(8)
                topMargin = dp(2)
            })
        }

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (!isUser && tag.isNotBlank()) {
            col.addView(label(tag, 10.5f, cCyan, bold = true).apply { setPadding(dp(4), 0, 0, dp(2)) })
        }

        val bubbleTv = label(if (isUser) message else "", 14.5f, if (isUser) Color.WHITE else cText).apply {
            setPadding(dp(14), dp(11), dp(14), dp(11))
            setTextIsSelectable(true)
            background = if (isUser) {
                gradient(cUserBubbleStart, cUserBubbleEnd, 20f)
            } else {
                rounded(cSurface, 20f, cBorder, 1f)
            }
        }
        if (!isUser) renderAssistant(bubbleTv, message)
        col.addView(bubbleTv, LinearLayout.LayoutParams(-2, -2))
        row.addView(col, LinearLayout.LayoutParams(-2, -2))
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
        val copy = activeCalls.toList()
        activeCalls.clear()
        copy.forEach { try { it.cancel() } catch (_: Exception) {} }
        setStreamingUi(false)
        setStatus("Stopped", cAmber)
    }

    private fun requestSendPrompt(raw: String) {
        val prompt = raw.trim()
        if (prompt.isEmpty()) return
        if (isStreaming) {
            Toast.makeText(this, "Tunggu jawaban selesai, atau tekan ■ untuk berhenti.", Toast.LENGTH_SHORT).show()
            return
        }
        val agent = currentAgent()
        if (agent.isWeb) {
            selectedWebAgentId = agent.id
            selectTab(Tab.BROWSER)
            return
        }
        if (!agent.isConfigured) {
            openAgentEditor(agent, isNew = false)
            return
        }
        val fallbackNames = agents.filter { !it.isWeb && it.id != agent.id && it.isConfigured && it.allowFallback }
            .joinToString(", ") { it.name }
        if (agent.requireApproval) {
            AlertDialog.Builder(this)
                .setTitle("Approve action · ${agent.name}")
                .setMessage(
                    "Send this prompt to ${agent.model} at ${agent.baseUrl}?" +
                        (if (fallbackNames.isNotBlank()) "\nFallback aktif (opt-in): $fallbackNames" else "\nTanpa fallback ke provider lain.") +
                        "\n\n\"${prompt.take(180)}\""
                )
                .setPositiveButton("Approve & Send") { _, _ -> executeSend(agent, prompt) }
                .setNegativeButton("Cancel", null)
                .show()
        } else {
            executeSend(agent, prompt)
        }
    }

    private fun executeSend(agent: AgentProfile, prompt: String) {
        inputFieldRef?.setText("")
        turns.add(ChatTurn("user", prompt))
        saveActiveHistory()
        redrawTranscript()

        cancelRequested = false
        setStreamingUi(true)
        setStatus("Routing · ${agent.model}", cViolet)
        AgentStore.logActivity(prefs, agent.name, "chat.sent", agent.model, "info")

        val responseTv = addBubble("assistant", "…", "${agent.name} · ${agent.model}")
        scrollToBottom()
        val historySnapshot = turns.toList()

        // Active agent first, then other configured API agents as automatic fallback
        val chain = listOf(agent) + agents.filter { !it.isWeb && it.id != agent.id && it.isConfigured && it.allowFallback }
        val useRr = RouterStore.isRoundRobinEnabled(prefs)
        val useSaver = RouterStore.isTokenSaverEnabled(prefs)

        val originAgentId = agent.id
        ioScope.launch {
            var usedCall: Call? = null
            try {
                val res = RouterStore.executeWithFallback(
                    prefs = prefs,
                    candidates = chain,
                    history = historySnapshot,
                    roundRobin = useRr && chain.size > 1,
                    comboKey = "chat-default",
                    tokenSaver = useSaver,
                    onStatus = { status ->
                        runOnUiThread { setStatus(status, cViolet) }
                    },
                    onDelta = { used, partial ->
                        val nowMs = System.currentTimeMillis()
                        if (nowMs - lastStreamUiMs >= 80L) {
                            lastStreamUiMs = nowMs
                            runOnUiThread {
                                if (used.id != agent.id) {
                                    setStatus("Fallback · ${used.name}", cAmber)
                                }
                                responseTv.text = partial
                                scrollToBottom()
                            }
                        }
                    },
                    onConnection = { call ->
                        usedCall = call
                        activeCalls.add(call)
                    },
                    isCancelled = { cancelRequested },
                    skillsFor = { a -> loadActiveSkills(a) }
                )
                val tag = if (res.fellBack) {
                    "Fallback #${res.attempts - 1} · ${res.usedAgent.name} · ${res.usedAgent.model}"
                } else {
                    "${res.usedAgent.name} · ${res.usedAgent.model}"
                }
                appendAssistantTurn(originAgentId, ChatTurn("assistant", res.text, tag))
                runOnUiThread {
                    renderAssistant(responseTv, res.text)
                    setStreamingUi(false)
                    refreshHeader()
                    scrollToBottom()
                }
            } catch (e: Exception) {
                val msg = if (cancelRequested) "(Dihentikan)" else "Gagal: ${e.message ?: "koneksi bermasalah"}"
                runOnUiThread {
                    responseTv.text = msg
                    setStreamingUi(false)
                    if (cancelRequested) refreshHeader() else setStatus("Route error", cDanger)
                }
            } finally {
                usedCall?.let { activeCalls.remove(it) }
            }
        }
    }

    /** Appends to the originating agent's history even if the user switched agents mid-stream. */
    private fun appendAssistantTurn(originAgentId: String, turn: ChatTurn) {
        runOnUiThread {
            if (activeAgentId == originAgentId) {
                turns.add(turn)
                saveActiveHistory()
            } else {
                val history = AgentStore.loadHistory(prefs, originAgentId)
                history.add(turn)
                AgentStore.saveHistory(prefs, originAgentId, history)
            }
        }
    }

    // ─── PARALLEL COMPARE MODE (e.g. JARVIS Astra vs Sol) ────────────────────────

    private fun openCompareDialog() {
        val apiAgents = agents.filter { !it.isWeb }
        if (apiAgents.size < 2) {
            Toast.makeText(this, "Add at least 2 API agents to compare.", Toast.LENGTH_SHORT).show()
            selectTab(Tab.AGENTS)
            return
        }

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        box.addView(label("Select agents to run in parallel:", 12f, cMuted, bold = true))
        box.addView(space(6))
        val checks = apiAgents.mapIndexed { idx, a ->
            CheckBox(this).apply {
                text = "${a.glyph} ${a.name} (${a.model})${if (!a.isConfigured) " — needs key" else ""}"
                setTextColor(cText)
                isChecked = a.isConfigured && apiAgents.filter { it.isConfigured }.indexOf(a) < 2
            }.also { box.addView(it) }
        }
        box.addView(space(10))
        val promptInput = styledInput("Prompt to send to selected agents…", multiline = true)
        box.addView(promptInput)

        AlertDialog.Builder(this)
            .setTitle("⇄ Parallel Multi-Agent Compare")
            .setView(box)
            .setPositiveButton("Run All") { _, _ ->
                val selected = apiAgents.filterIndexed { idx, _ -> checks[idx].isChecked }
                val prompt = promptInput.text.toString().trim()
                if (selected.isEmpty() || prompt.isEmpty()) {
                    Toast.makeText(this, "Pick agents and enter a prompt.", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val missing = selected.filter { !it.isConfigured }
                if (missing.isNotEmpty()) {
                    Toast.makeText(this, "API key missing for: ${missing.joinToString { it.name }}", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                if (activeTab != Tab.CHAT) selectTab(Tab.CHAT)
                if (selected.any { it.requireApproval }) {
                    AlertDialog.Builder(this)
                        .setTitle("Approve compare")
                        .setMessage("Kirim prompt ini ke: ${selected.joinToString(", ") { it.name }}?\n\n\"${prompt.take(180)}\"")
                        .setPositiveButton("Approve & Run") { _, _ -> runParallelCompare(selected, prompt) }
                        .setNegativeButton("Cancel", null)
                        .show()
                } else {
                    runParallelCompare(selected, prompt)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun runParallelCompare(selected: List<AgentProfile>, prompt: String) {
        if (isStreaming) {
            Toast.makeText(this, "Tunggu jawaban selesai, atau tekan ■ untuk berhenti.", Toast.LENGTH_SHORT).show()
            return
        }
        val originAgentId = currentAgent().id
        turns.add(ChatTurn("user", prompt, "Compare (${selected.size} agents)"))
        saveActiveHistory()
        redrawTranscript()

        cancelRequested = false
        setStreamingUi(true)
        setStatus("Running ${selected.size} agents…", cViolet)
        AgentStore.logActivity(prefs, "Compare", "compare.run", selected.joinToString(", ") { "${it.name} (${it.model})" }, "info")

        val remaining = java.util.concurrent.atomic.AtomicInteger(selected.size)

        selected.forEach { target ->
            val tv = addBubble("assistant", "Running ${target.name}…", "${target.glyph} ${target.name} · ${target.model}")
            val singleHistory = listOf(ChatTurn("user", prompt))
            ioScope.launch {
                var usedCall: Call? = null
                try {
                    val t0 = System.currentTimeMillis()
                    val callResult = AgentClient.callAgentWithUsage(
                        target,
                        singleHistory,
                        AgentClient.StreamCallbacks(
                            onDelta = { partial ->
                                runOnUiThread {
                                    tv.text = partial
                                    scrollToBottom()
                                }
                            },
                            onCall = { call ->
                                usedCall = call
                                activeCalls.add(call)
                            },
                            isCancelled = { cancelRequested }
                        ),
                        loadActiveSkills(target)
                    )
                    val result = callResult.text
                    val realTok = callResult.usage?.totalTokens ?: 0L
                    RouterStore.recordResult(
                        prefs, target.id, true, System.currentTimeMillis() - t0,
                        if (realTok > 0L) 0L else RouterStore.estimateTokens(prompt + result),
                        "200 OK", realTokens = realTok
                    )
                    appendAssistantTurn(originAgentId, ChatTurn("assistant", result, "${target.glyph} ${target.name} · ${target.model}"))
                    AgentStore.logActivity(prefs, target.name, "compare.done", "${target.model} finished", "ok")
                    runOnUiThread { renderAssistant(tv, result) }
                } catch (e: Exception) {
                    val msg = "Gagal (${target.name}): ${e.message ?: "error"}"
                    AgentStore.logActivity(prefs, target.name, "compare.error", msg.take(120), "error")
                    runOnUiThread { tv.text = msg }
                } finally {
                    usedCall?.let { activeCalls.remove(it) }
                    if (remaining.decrementAndGet() == 0) {
                        runOnUiThread {
                            setStreamingUi(false)
                            refreshHeader()
                            scrollToBottom()
                        }
                    }
                }
            }
        }
    }

    private fun confirmClearChat() {
        val a = currentAgent()
        AlertDialog.Builder(this)
            .setTitle("Clear ${a.name} chat?")
            .setMessage("Only ${a.name}'s local conversation history will be deleted. Other agents are unaffected.")
            .setPositiveButton("Clear") { _, _ ->
                turns.clear()
                saveActiveHistory()
                redrawTranscript()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ─── AGENTS HUB (MULTI-AGENT ISOLATED PROFILES) ──────────────────────────────

    private fun showAgents() {
        val scroll = baseScroll()
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        body.addView(sectionHeader("Agents", "Connect multiple AI accounts with isolated keys, memory, soul & chat history."))

        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) }
        }
        actionRow.addView(primaryButton("+ Add Agent") { openAddPresetDialog() }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) })
        actionRow.addView(pillButton("⇄ Compare", bgColor = cSurface, borderColor = cBorder) { openCompareDialog() }, LinearLayout.LayoutParams(-2, -1).apply { leftMargin = dp(6) })
        body.addView(actionRow)

        agents.forEach { a ->
            val isActive = a.id == activeAgentId
            val accent = parseHex(a.colorHex, cViolet)
            val item = card(14, if (isActive) Color.parseColor("#172033") else cSurface).apply {
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(11) }
            }

            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val (orb, _) = buildOrb(38, a.glyph.ifBlank { "✦" }, accent, cBlue, 16f, pulse = false)
            top.addView(orb, LinearLayout.LayoutParams(dp(38), dp(38)).apply { rightMargin = dp(11) })

            val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val nameRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            nameRow.addView(label(a.name, 15f, cText, bold = true, maxLines = 1))
            if (isActive) {
                nameRow.addView(label("ACTIVE", 9f, cGreen, bold = true).apply {
                    setPadding(dp(6), dp(2), dp(6), dp(2))
                    background = rounded(Color.parseColor("#103028"), 6f)
                    layoutParams = LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(7) }
                })
            }
            info.addView(nameRow)
            val meta = if (a.isWeb) "${a.protocolLabel()} · ${a.webUrl}" else "${a.protocolLabel()} · ${a.model}"
            info.addView(label(meta, 11.5f, cMuted, maxLines = 1))
            val statusTxt = when {
                a.isWeb -> "● Web session profile"
                a.isConfigured -> "● Key saved locally (isolated)"
                else -> "● Missing API key"
            }
            val statusCol = if (a.isWeb) cAmber else if (a.isConfigured) cGreen else cDanger
            info.addView(label(statusTxt, 11f, statusCol, bold = true))
            top.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
            item.addView(top)

            item.addView(space(10))
            val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            btns.addView(pillButton(if (isActive) "Open" else "Use") { switchToAgent(a, openTargetTab = true) }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(5) })
            btns.addView(pillButton("Edit") { openAgentEditor(a, isNew = false) }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(5) })
            btns.addView(pillButton("Clone") {
                val copy = a.copy(
                    id = "agent-" + UUID.randomUUID().toString().take(8),
                    name = "${a.name} #2",
                    apiKey = ""
                )
                agents.add(copy)
                AgentStore.saveAgents(prefs, agents)
                AgentStore.logActivity(prefs, copy.name, "agent.clone", "Cloned from ${a.name} (blank key)", "info")
                showAgents()
                openAgentEditor(copy, isNew = false)
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(5) })
            if (agents.size > 1) {
                btns.addView(pillButton("Del", bgColor = Color.parseColor("#2A1A21"), textColor = cDanger, borderColor = Color.parseColor("#472630")) {
                    confirmDeleteAgent(a)
                })
            }
            item.addView(btns)
            body.addView(item)
        }

        // Info note on multi-account isolation
        val isoCard = card(14, Color.parseColor("#111D2E"))
        isoCard.addView(label("●  Zero-collision isolation", 13f, cCyan, bold = true))
        isoCard.addView(space(3))
        isoCard.addView(
            label(
                "API agents (JARVIS GPT-6 Astra, GPT-6.2 Sol, Hermes, OpenClaw) each keep separate API keys, base URLs, memory, soul, and chat history — zero collisions.",
                12f,
                cSubtext
            )
        )
        body.addView(isoCard)

        scroll.addView(body)
        swapContent(scroll)
    }

    private fun openAddPresetDialog() {
        val options = arrayOf(
            "✦  JARVIS · GPT-6.3 Astra (Responses API)",
            "✦  JARVIS · GPT-6 Astra (Responses API)",
            "☀  JARVIS · GPT-6.2 Sol (Responses API)",
            "⌘  Hermes / OpenClaw Gateway (Chat API)",
            "◎  Muse / Web Agent Account (WebView)",
            "●  Blank Custom Agent"
        )
        val kinds = arrayOf("astra63", "astra6", "sol62", "hermes", "muse_web", "custom")
        AlertDialog.Builder(this)
            .setTitle("Add AI Agent Preset")
            .setItems(options) { _, which ->
                val created = AgentStore.newPreset(kinds[which])
                openAgentEditor(created, isNew = true)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun openAgentEditor(agent: AgentProfile, isNew: Boolean) {
        val scroll = ScrollView(this)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(8))
        }
        scroll.addView(box)

        val nameInput = styledInput("Agent name", agent.name)
        val protoGroup = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
        val rResp = RadioButton(this).apply { text = "Responses"; setTextColor(cText); id = View.generateViewId() }
        val rChat = RadioButton(this).apply { text = "Chat"; setTextColor(cText); id = View.generateViewId() }
        val rWeb = RadioButton(this).apply { text = "Web"; setTextColor(cText); id = View.generateViewId() }
        protoGroup.addView(rResp); protoGroup.addView(rChat); protoGroup.addView(rWeb)
        when (agent.providerType) {
            "chat_completions" -> protoGroup.check(rChat.id)
            "web" -> protoGroup.check(rWeb.id)
            else -> protoGroup.check(rResp.id)
        }

        val baseInput = styledInput("https://jarvisai.to/v1", agent.baseUrl)
        val modelInput = styledInput("gpt-6-astra / gpt-6.2-sol", agent.model)
        val keyInput = styledInput("sk-... (isolated per agent)", agent.apiKey, secret = true)
        val webInput = styledInput("https://ai.meta.com/muse/", agent.webUrl.ifBlank { "https://ai.meta.com/muse/" })
        val approvalCheck = CheckBox(this).apply {
            text = "Require confirmation before sending (safe mode)"
            setTextColor(cSubtext)
            isChecked = agent.requireApproval
        }
        val fallbackCheck = CheckBox(this).apply {
            text = "Izinkan agent ini jadi fallback otomatis (chat bisa terkirim ke provider ini)"
            setTextColor(cSubtext)
            isChecked = agent.allowFallback
        }
        var memoryDraft = agent.memory
        var soulDraft = agent.soul

        box.addView(label("Name", 12f, cMuted, bold = true)); box.addView(nameInput); box.addView(space(10))
        box.addView(label("Protocol", 12f, cMuted, bold = true)); box.addView(protoGroup); box.addView(space(10))
        box.addView(label("Base URL (for API agents)", 12f, cMuted, bold = true)); box.addView(baseInput); box.addView(space(8))
        box.addView(label("Model ID (for API agents)", 12f, cMuted, bold = true)); box.addView(modelInput); box.addView(space(8))
        box.addView(label("API key (stored locally per profile)", 12f, cMuted, bold = true)); box.addView(keyInput); box.addView(space(8))
        box.addView(label("Web URL (for Web agents like Muse)", 12f, cMuted, bold = true)); box.addView(webInput); box.addView(space(10))
        box.addView(approvalCheck)
        box.addView(fallbackCheck)

        AlertDialog.Builder(this)
            .setTitle(if (isNew) "New Agent Profile" else "Edit · ${agent.name}")
            .setView(scroll)
            .setPositiveButton("Save") { _, _ ->
                val proto = when (protoGroup.checkedRadioButtonId) {
                    rChat.id -> "chat_completions"
                    rWeb.id -> "web"
                    else -> "responses"
                }
                val baseTrimmed = baseInput.text.toString().trim()
                if (proto != "web" && baseTrimmed.isNotBlank() && !UrlPolicy.isAllowedApiBaseUrl(baseTrimmed)) {
                    Toast.makeText(
                        this,
                        "Base URL harus HTTPS (HTTP hanya localhost/LAN) supaya API key aman.",
                        Toast.LENGTH_LONG
                    ).show()
                    return@setPositiveButton
                }
                val updated = agent.copy(
                    name = nameInput.text.toString().trim().ifBlank { agent.name },
                    providerType = proto,
                    baseUrl = baseInput.text.toString().trim(),
                    model = modelInput.text.toString().trim(),
                    apiKey = keyInput.text.toString().trim(),
                    webUrl = webInput.text.toString().trim(),
                    requireApproval = approvalCheck.isChecked,
                    allowFallback = fallbackCheck.isChecked,
                    memory = memoryDraft,
                    soul = soulDraft
                )
                if (isNew) {
                    agents.add(updated)
                    AgentStore.logActivity(prefs, updated.name, "agent.create", "${updated.protocolLabel()} · ${updated.model.ifBlank { updated.webUrl }}", "ok")
                } else {
                    val idx = agents.indexOfFirst { it.id == agent.id }
                    if (idx >= 0) agents[idx] = updated
                    AgentStore.logActivity(prefs, updated.name, "agent.update", updated.protocolLabel(), "info")
                }
                AgentStore.saveAgents(prefs, agents)
                refreshHeader()
                if (activeTab == Tab.AGENTS) showAgents()
                else if (activeTab == Tab.CHAT) showChat()
            }
            .setNeutralButton("Memory") { _, _ ->
                openMemoryDialog(agent.copy(memory = memoryDraft, soul = soulDraft)) { mem, soul ->
                    memoryDraft = mem
                    soulDraft = soul
                    Toast.makeText(this, "Memory & soul ikut tersimpan saat Save.", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmDeleteAgent(agent: AgentProfile) {
        AlertDialog.Builder(this)
            .setTitle("Remove ${agent.name}?")
            .setMessage("This deletes the agent profile and its isolated local chat history.")
            .setPositiveButton("Remove") { _, _ ->
                agents.removeAll { it.id == agent.id }
                AgentStore.deleteHistory(prefs, agent.id)
                AgentStore.saveAgents(prefs, agents)
                if (agents.isEmpty()) agents.add(AgentStore.newPreset("astra6"))
                if (activeAgentId == agent.id) {
                    activeAgentId = agents.first().id
                    AgentStore.setActiveId(prefs, activeAgentId)
                    loadActiveHistory()
                }
                AgentStore.logActivity(prefs, agent.name, "agent.delete", "Profile removed", "info")
                refreshHeader()
                showAgents()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ─── BROWSER SPACE (WEB AGENTS) ──────────────────────────────────────────────

    private fun showBrowser() {
        activeWebView?.apply {
            stopLoading()
            loadUrl("about:blank")
            destroy()
        }
        activeWebView = null
        val screen = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }

        val webAgents = agents.filter { it.isWeb }
        val activeWeb = webAgents.firstOrNull { it.id == selectedWebAgentId } ?: webAgents.firstOrNull()
        val defaultUrl = activeWeb?.webUrl?.ifBlank { "https://ai.meta.com/muse/" }
            ?: prefs.getString("last_url", "https://www.google.com").orEmpty().ifBlank { "https://www.google.com" }

        // Web profile switcher strip
        if (webAgents.isNotEmpty()) {
            val strip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) }
            }
            val profileLabel = label("Web profile: ${activeWeb?.name ?: "Browser"}", 11.5f, cAmber, bold = true, maxLines = 1)
            strip.addView(profileLabel, LinearLayout.LayoutParams(0, -2, 1f))
            if (webAgents.size > 1) {
                strip.addView(pillButton("Switch") {
                    val names = webAgents.map { "${it.glyph} ${it.name}" }.toTypedArray()
                    AlertDialog.Builder(this)
                        .setTitle("Select Web Agent Profile")
                        .setItems(names) { _, which ->
                            selectedWebAgentId = webAgents[which].id
                            showBrowser()
                        }.show()
                }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(6) })
            }
            strip.addView(pillButton("Clear cookies", bgColor = Color.parseColor("#2A1A21"), textColor = cDanger, borderColor = Color.parseColor("#472630")) {
                clearWebSession(activeWeb?.name ?: "Browser")
            })
            screen.addView(strip)
        }

        val address = styledInput("Search or enter URL…", defaultUrl)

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
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.setSupportMultipleWindows(false)
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.safeBrowsingEnabled = true
            setDownloadListener { _, _, _, _, _ ->
                Toast.makeText(this@MainActivity, "Download dari WebView diblokir demi keamanan.", Toast.LENGTH_SHORT).show()
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: android.webkit.WebResourceRequest?): Boolean {
                    val scheme = request?.url?.scheme?.lowercase()
                    // Only web pages may load; block file:, javascript:, intent:, data: etc.
                    return scheme != "http" && scheme != "https"
                }

                override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                    handler?.cancel()
                    Toast.makeText(this@MainActivity, "Sertifikat SSL tidak valid, halaman diblokir.", Toast.LENGTH_LONG).show()
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    if (!url.isNullOrBlank()) {
                        address.setText(url)
                        // Never persist query/fragment: they can carry login tokens.
                        val safeUrl = url.substringBefore('?').substringBefore('#')
                        prefs.edit().putString("last_url", safeUrl).apply()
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
        toolbar.addView(iconButton("‹") { if (web.canGoBack()) web.goBack() }, LinearLayout.LayoutParams(dp(36), dp(40)).apply { rightMargin = dp(5) })
        toolbar.addView(iconButton("›") { if (web.canGoForward()) web.goForward() }, LinearLayout.LayoutParams(dp(36), dp(40)).apply { rightMargin = dp(5) })
        toolbar.addView(address, LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(5) })
        toolbar.addView(primaryButton("Go") { loadBrowserUrl(address.text.toString(), web) }, LinearLayout.LayoutParams(-2, dp(40)))

        screen.addView(toolbar)
        screen.addView(space(5))
        screen.addView(progress, LinearLayout.LayoutParams(-1, dp(3)))
        screen.addView(space(4))

        val webWrap = FrameLayout(this).apply {
            background = rounded(cSurface, 16f, cBorder, 1f)
            clipToOutline = true
        }
        webWrap.addView(web, FrameLayout.LayoutParams(-1, -1))
        screen.addView(webWrap, LinearLayout.LayoutParams(-1, 0, 1f))

        screen.addView(
            label(
                "Note: Android WebView shares one cookie jar per app process. Tap 'Clear cookies' before switching web accounts, or use Android Work Profile for simultaneous logins.",
                10.5f,
                cMuted
            ).apply { setPadding(dp(4), dp(6), dp(4), 0) }
        )

        swapContent(screen)
        loadBrowserUrl(defaultUrl, web)
    }

    private fun clearWebSession(profileName: String) {
        activeWebView?.stopLoading()
        CookieManager.getInstance().removeAllCookies {
            CookieManager.getInstance().flush()
            WebStorage.getInstance().deleteAllData()
            runOnUiThread {
                activeWebView?.apply {
                    clearCache(true)
                    clearHistory()
                    clearFormData()
                    reload()
                }
                AgentStore.logActivity(prefs, profileName, "session.cleared", "Cookies & WebStorage cleared", "info")
                Toast.makeText(this, "Web session cleared. Safe to sign in to another account.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun loadBrowserUrl(raw: String, web: WebView) {
        var url = raw.trim()
        if (url.isEmpty()) return
        val lower = url.lowercase()
        if (lower.startsWith("javascript:") || lower.startsWith("file:") ||
            lower.startsWith("data:") || lower.startsWith("intent:") || lower.startsWith("content:")
        ) {
            Toast.makeText(this, "Skema URL itu diblokir demi keamanan.", Toast.LENGTH_SHORT).show()
            return
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            url = if (url.contains(".") && !url.contains(" ")) "https://$url"
            else "https://www.google.com/search?q=" + Uri.encode(url)
        }
        prefs.edit().putString("last_url", url).apply()
        web.loadUrl(url)
    }

    // ─── SKILLS SPACE ────────────────────────────────────────────────────────────

    private fun showSkills() {
        val scroll = baseScroll()
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val a = currentAgent()

        body.addView(sectionHeader("Skills", "Skill aktif untuk ${a.name} benar-benar disisipkan ke system prompt saat chat, compare, dan fallback (dibatasi ${SkillPrompt.MAX_TOTAL_CHARS / 1000} ribu karakter total)."))

        val soulCard = card()
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(label("${a.glyph} ${a.name} · Soul & Memory", 14.5f, cText, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(pillButton("Edit") { openMemoryDialog(a) })
        soulCard.addView(head)
        soulCard.addView(space(6))
        val preview = a.soul.ifBlank { "No soul instructions set for ${a.name} yet." }
        soulCard.addView(label(preview.take(220), 12.5f, cMuted))
        body.addView(soulCard)
        body.addView(space(14))

        val installCard = card()
        installCard.addView(label("Install from GitHub (OpenClaw / Hermes compatible)", 14.5f, cText, bold = true))
        installCard.addView(space(3))
        installCard.addView(label("Paste a public repo URL, ZIP archive, or raw SKILL.md / .skill URL.", 12f, cMuted))
        installCard.addView(space(10))
        val urlInput = styledInput("https://github.com/owner/repo")
        installCard.addView(urlInput)
        installCard.addView(space(10))
        installCard.addView(primaryButton("Download & install") { downloadSkill(urlInput.text.toString()) })
        body.addView(installCard)
        body.addView(space(16))

        body.addView(label("INSTALLED ON THIS DEVICE", 11f, cMuted, bold = true).apply { setPadding(dp(4), 0, dp(4), dp(8)) })

        val dir = File(filesDir, "skills")
        val files = dir.listFiles()?.sortedByDescending { it.lastModified() }.orEmpty()
        if (files.isEmpty()) {
            val emptyCard = card(16)
            emptyCard.addView(label("No skills installed yet.", 14f, cSubtext, bold = true))
            emptyCard.addView(space(3))
            emptyCard.addView(label("Downloaded skill packages stay offline on your device.", 12f, cMuted))
            body.addView(emptyCard)
        } else {
            files.forEach { file ->
                val item = card(13).apply {
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9) }
                }
                val top = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val (orb, _) = buildOrb(32, "✦", cBlue, cViolet, 12f, pulse = false)
                top.addView(orb, LinearLayout.LayoutParams(dp(32), dp(32)).apply { rightMargin = dp(10) })
                val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                info.addView(label(file.name, 14f, cText, bold = true, maxLines = 1))
                val skillContent = readSkillContent(file)
                val activeForAgent = file.name in a.enabledSkills
                info.addView(
                    label(
                        (if (file.isDirectory) "Package folder" else "Skill file") +
                            " · ${skillContent.length} karakter" +
                            if (skillContent.isBlank()) " · SKILL.md tidak ditemukan" else "",
                        11f, cMuted
                    )
                )
                if (activeForAgent) {
                    info.addView(label("● AKTIF untuk ${a.name}", 11f, cGreen, bold = true))
                }
                top.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
                top.addView(pillButton("Remove", bgColor = Color.parseColor("#2A1A21"), textColor = cDanger, borderColor = Color.parseColor("#472630")) {
                    file.deleteRecursively()
                    agents.replaceAll { ag -> ag.copy(enabledSkills = ag.enabledSkills - file.name) }
                    AgentStore.saveAgents(prefs, agents)
                    AgentStore.logActivity(prefs, "Skills", "skill.remove", file.name, "info")
                    showSkills()
                })
                item.addView(top)
                val toggle = CheckBox(this).apply {
                    text = "Aktifkan untuk ${a.name} (masuk system prompt)"
                    setTextColor(cSubtext)
                    isChecked = activeForAgent
                    isEnabled = skillContent.isNotBlank()
                    setOnCheckedChangeListener { _, checked ->
                        val idx = agents.indexOfFirst { it.id == a.id }
                        if (idx >= 0) {
                            val cur = agents[idx]
                            agents[idx] = cur.copy(
                                enabledSkills = if (checked) (cur.enabledSkills + file.name).distinct()
                                else cur.enabledSkills - file.name
                            )
                            AgentStore.saveAgents(prefs, agents)
                            AgentStore.logActivity(
                                prefs, a.name,
                                if (checked) "skill.enable" else "skill.disable", file.name, "info"
                            )
                            showSkills()
                        }
                    }
                }
                item.addView(toggle)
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
        if (!url.startsWith("https://")) {
            Toast.makeText(this, "Skill hanya boleh diunduh lewat HTTPS.", Toast.LENGTH_LONG).show()
            return
        }
        val finalUrl = url
        Toast.makeText(this, "Downloading skill…", Toast.LENGTH_SHORT).show()
        ioScope.launch {
            try {
                val conn = URL(finalUrl).openConnection() as HttpURLConnection
                conn.connectTimeout = 20000
                conn.readTimeout = 60000
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", "JARVIS-Android")
                if (conn.responseCode !in 200..299) throw Exception("HTTP ${conn.responseCode}")
                // Redirects must stay on HTTPS.
                if (!conn.url.toString().startsWith("https://")) {
                    throw Exception("Redirect ke non-HTTPS diblokir")
                }
                val folder = File(filesDir, "skills").apply { mkdirs() }
                val safe = finalUrl
                    .substringAfter("github.com/")
                    .substringBefore("/archive")
                    .replace(Regex("[^A-Za-z0-9._-]"), "-")
                    .trim('-', '.')
                    .ifBlank { "skill-${System.currentTimeMillis()}" }

                val maxBytes = 20L * 1024 * 1024
                fun copyCapped(input: java.io.InputStream, out: java.io.OutputStream): Long {
                    val buffer = ByteArray(8192)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > maxBytes) throw Exception("Skill terlalu besar (>20MB), dibatalkan")
                        out.write(buffer, 0, read)
                    }
                    return total
                }

                if (finalUrl.endsWith(".zip")) {
                    val zipFile = File(cacheDir, "$safe.zip")
                    conn.inputStream.use { input -> FileOutputStream(zipFile).use { copyCapped(input, it) } }
                    val installDir = File(folder, safe)
                    if (installDir.exists()) installDir.deleteRecursively()
                    installDir.mkdirs()
                    val installRoot = installDir.canonicalPath
                    var entries = 0
                    var extractedBytes = 0L
                    ZipInputStream(zipFile.inputStream()).use { zip ->
                        var entry = zip.nextEntry
                        while (entry != null) {
                            entries++
                            if (entries > 2_000) throw Exception("ZIP berisi terlalu banyak file")
                            // Zip-Slip guard: every entry must stay inside installDir.
                            val out = File(installDir, entry.name)
                            if (!out.canonicalPath.startsWith(installRoot + File.separator) &&
                                out.canonicalPath != installRoot
                            ) {
                                throw Exception("Entri ZIP berbahaya diblokir: ${entry.name}")
                            }
                            if (entry.isDirectory) {
                                out.mkdirs()
                            } else {
                                out.parentFile?.mkdirs()
                                FileOutputStream(out).use { extractedBytes += copyCapped(zip, it) }
                                if (extractedBytes > maxBytes) throw Exception("Hasil ekstrak >20MB, dibatalkan")
                            }
                            zip.closeEntry()
                            entry = zip.nextEntry
                        }
                    }
                    zipFile.delete()
                } else {
                    conn.inputStream.use { input ->
                        FileOutputStream(File(folder, "$safe.skill")).use { copyCapped(input, it) }
                    }
                }
                AgentStore.logActivity(prefs, "Skills", "skill.install", safe, "ok")
                runOnUiThread {
                    Toast.makeText(this@MainActivity, "Skill installed", Toast.LENGTH_LONG).show()
                    if (activeTab == Tab.SKILLS) showSkills()
                }
            } catch (e: Exception) {
                AgentStore.logActivity(prefs, "Skills", "skill.error", e.message.orEmpty().take(120), "error")
                runOnUiThread {
                    Toast.makeText(this@MainActivity, "Failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    // ─── CONTROL SPACE (ACTIVITY LOG, CONNECTORS & OPEN-SOURCE ECOSYSTEM) ────────

    private fun showControl() {
        val scroll = baseScroll()
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        body.addView(sectionHeader("Control", "Activity log & connector tersimpan (belum terhubung ke pemanggilan API)."))

        // Open-source ecosystem guide card
        val ossCard = card(14, Color.parseColor("#111D2E")).apply {
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) }
        }
        ossCard.addView(label("⌘  Open-Source Agents Ready", 14f, cCyan, bold = true))
        ossCard.addView(space(4))
        ossCard.addView(
            label(
                "Connect self-hosted OpenClaw, Hermes Agent, or Nanobot gateways via the 'Chat' protocol preset in the Agents tab. No vendor lock-in, keys stay local.",
                12f,
                cSubtext
            )
        )
        ossCard.addView(space(8))
        val ossBtns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        ossBtns.addView(pillButton("+ Hermes / OpenClaw", bgColor = cSurface2) {
            openAgentEditor(AgentStore.newPreset("hermes"), isNew = true)
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) })
        ossBtns.addView(pillButton("✦ Skills Library", bgColor = cSurface2) {
            selectTab(Tab.SKILLS)
        }, LinearLayout.LayoutParams(-2, -2))
        ossCard.addView(ossBtns)
        body.addView(ossCard)

        // Encrypted settings export/import + beginner wizard
        val backupCard = card(14).apply {
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) }
        }
        backupCard.addView(label("Ekspor / Impor Pengaturan", 14.5f, cText, bold = true))
        backupCard.addView(space(3))
        backupCard.addView(
            label(
                "Agent, memory, soul, skill aktif, dan pengaturan router disimpan ke file terenkripsi password (AES-GCM). API key hanya ikut kalau kamu mencentang opsinya saat ekspor.",
                12f, cMuted
            )
        )
        backupCard.addView(space(10))
        val backupBtns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        backupBtns.addView(primaryButton("Ekspor…") { openExportDialog() },
            LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) })
        backupBtns.addView(pillButton("Impor…", bgColor = cSurface2) { startImportPick() },
            LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(6) })
        backupCard.addView(backupBtns)
        backupCard.addView(space(8))
        backupCard.addView(pillButton("Tampilkan lagi panduan pemula", bgColor = cSurface2) {
            prefs.edit().putBoolean(KEY_WIZARD_DISMISSED, false).apply()
            selectTab(Tab.CHAT)
        })
        body.addView(backupCard)

        // Connectors section
        val connHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(2), dp(2), dp(8))
        }
        connHeader.addView(label("CONNECTORS", 11f, cMuted, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
        connHeader.addView(pillButton("+ Add") { addConnectorDialog() })
        body.addView(connHeader)

        val arr = AgentStore.loadConnectors(prefs)
        if (arr.length() == 0) {
            body.addView(card(13).apply {
                addView(label("No extra connectors saved yet.", 13f, cMuted))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) }
            })
        } else {
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val hasToken = obj.optString("token").isNotBlank()
                val item = card(13).apply {
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9) }
                }
                val top = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                info.addView(label(obj.optString("name", "Connector"), 14f, cText, bold = true))
                info.addView(label(obj.optString("base"), 11.5f, cMuted, maxLines = 1))
                info.addView(label(if (hasToken) "● Token stored locally" else "● No token", 10.5f, if (hasToken) cGreen else cAmber, bold = true))
                top.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
                top.addView(pillButton("Revoke", bgColor = Color.parseColor("#2A1A21"), textColor = cDanger, borderColor = Color.parseColor("#472630")) {
                    removeConnector(i, obj.optString("name", "Connector"))
                    showControl()
                })
                item.addView(top)
                body.addView(item)
            }
            body.addView(space(6))
        }

        // Activity Log section (Muse-style audit log, zero secrets)
        val logHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(8), dp(2), dp(8))
        }
        logHeader.addView(label("ACTIVITY LOG (NO SECRETS)", 11f, cMuted, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
        val entries = AgentStore.loadActivity(prefs)
        if (entries.isNotEmpty()) {
            logHeader.addView(pillButton("Clear log") {
                AgentStore.clearActivity(prefs)
                showControl()
            })
        }
        body.addView(logHeader)

        if (entries.isEmpty()) {
            body.addView(card(13).apply {
                addView(label("No activity logged yet. Agent runs, switches, and installs will appear here.", 12.5f, cMuted))
            })
        } else {
            val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
            entries.take(30).forEach { entry ->
                val color = when (entry.status) {
                    "ok" -> cGreen
                    "error" -> cDanger
                    else -> cCyan
                }
                val item = card(12).apply {
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) }
                }
                val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                top.addView(label("● ${entry.agentName} · ${entry.action}", 12f, color, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
                top.addView(label(fmt.format(Date(entry.timestamp)), 10.5f, cMuted))
                item.addView(top)
                if (entry.detail.isNotBlank()) {
                    item.addView(space(2))
                    item.addView(label(entry.detail, 11.5f, cSubtext, maxLines = 2))
                }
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
        box.addView(label("Name", 12f, cMuted, bold = true)); box.addView(name); box.addView(space(8))
        box.addView(label("Base URL", 12f, cMuted, bold = true)); box.addView(base); box.addView(space(8))
        box.addView(label("Access token (optional)", 12f, cMuted, bold = true)); box.addView(token)

        AlertDialog.Builder(this)
            .setTitle("Add connector")
            .setView(box)
            .setPositiveButton("Add") { _, _ ->
                val arr = AgentStore.loadConnectors(prefs)
                val cName = name.text.toString().trim().ifBlank { "Connector" }
                arr.put(JSONObject().put("name", cName).put("base", base.text.toString().trim()).put("token", token.text.toString().trim()))
                AgentStore.saveConnectors(prefs, arr)
                AgentStore.logActivity(prefs, "Connectors", "connector.add", cName, "ok")
                showControl()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun removeConnector(index: Int, name: String) {
        val old = AgentStore.loadConnectors(prefs)
        val next = org.json.JSONArray()
        for (i in 0 until old.length()) {
            if (i != index) next.put(old.get(i))
        }
        AgentStore.saveConnectors(prefs, next)
        AgentStore.logActivity(prefs, "Connectors", "connector.revoke", name, "info")
    }

    // ─── MEMORY & SOUL DIALOG (PER-AGENT ISOLATED) ───────────────────────────────

    private fun openMemoryDialog(agent: AgentProfile, onSaveDraft: ((String, String) -> Unit)? = null) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        val memoryInput = styledInput("Facts & context for ${agent.name} only…", agent.memory, multiline = true)
        val soulInput = styledInput("How should ${agent.name} behave?", agent.soul, multiline = true)

        box.addView(label("Memory (isolated to ${agent.name})", 12f, cMuted, bold = true))
        box.addView(space(4))
        box.addView(memoryInput)
        box.addView(space(12))
        box.addView(label("Soul / system instructions", 12f, cMuted, bold = true))
        box.addView(space(4))
        box.addView(soulInput)

        AlertDialog.Builder(this)
            .setTitle("${agent.glyph} ${agent.name} · Memory & Soul")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                if (onSaveDraft != null) {
                    onSaveDraft(memoryInput.text.toString().trim(), soulInput.text.toString().trim())
                    return@setPositiveButton
                }
                val updated = agent.copy(
                    memory = memoryInput.text.toString().trim(),
                    soul = soulInput.text.toString().trim()
                )
                val idx = agents.indexOfFirst { it.id == agent.id }
                if (idx >= 0) agents[idx] = updated
                AgentStore.saveAgents(prefs, agents)
                AgentStore.logActivity(prefs, updated.name, "memory.update", "Updated isolated memory & soul", "ok")
                Toast.makeText(this, "Saved for ${updated.name}", Toast.LENGTH_SHORT).show()
                if (activeTab == Tab.SKILLS) showSkills()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ─── 9ROUTER HUB (FALLBACK, TOKEN SAVER, FREE AI CATALOG & HEALTH CHECK) ─────

    private fun showRouter() {
        val scroll = baseScroll()
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        body.addView(sectionHeader("9Router", "Auto-fallback, token saver, free AI catalog, and live health checks."))

        // Quick action bar: Check All + Install All Free AI
        val topActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
        }
        topActions.addView(
            primaryButton("● Check All") { checkAllAgentsHealth() },
            LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) }
        )
        topActions.addView(
            pillButton("+ Install Free AI", bgColor = Color.parseColor("#112926"), textColor = cGreen, borderColor = Color.parseColor("#1D4B43")) {
                installAllFreeProviders()
            },
            LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(6) }
        )
        body.addView(topActions)

        // Router mode switches (Token Saver + Round-Robin)
        val modeCard = card(14).apply {
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
        }
        modeCard.addView(label("Routing Engine", 14.5f, cText, bold = true))
        modeCard.addView(space(6))
        val cbSaver = CheckBox(this).apply {
            text = "Token Saver (RTK-style compact older context)"
            setTextColor(cSubtext)
            isChecked = RouterStore.isTokenSaverEnabled(prefs)
            setOnCheckedChangeListener { _, checked ->
                RouterStore.setTokenSaverEnabled(prefs, checked)
                AgentStore.logActivity(prefs, "9Router", "router.saver", if (checked) "ON" else "OFF", "info")
            }
        }
        val cbRr = CheckBox(this).apply {
            text = "Round-Robin multi-account rotation"
            setTextColor(cSubtext)
            isChecked = RouterStore.isRoundRobinEnabled(prefs)
            setOnCheckedChangeListener { _, checked ->
                RouterStore.setRoundRobinEnabled(prefs, checked)
                AgentStore.logActivity(prefs, "9Router", "router.rr", if (checked) "ON" else "OFF", "info")
            }
        }
        modeCard.addView(cbSaver)
        modeCard.addView(cbRr)
        modeCard.addView(space(6))
        val dashBtn = pillButton("Open 9Router Dashboard (port 20128)", bgColor = cSurface2) {
            selectedWebAgentId = agents.firstOrNull { it.isWeb }?.id.orEmpty()
            prefs.edit().putString("last_url", "http://localhost:20128").apply()
            selectTab(Tab.BROWSER)
        }
        modeCard.addView(dashBtn)
        body.addView(modeCard)

        // Live Health & Quota Status per Agent
        val statsMap = RouterStore.loadAllStats(prefs)
        val now = System.currentTimeMillis()
        val statusHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(4), dp(2), dp(8))
        }
        statusHeader.addView(label("AGENT HEALTH & QUOTA", 11f, cMuted, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
        statusHeader.addView(pillButton("Reset stats") {
            RouterStore.resetStats(prefs)
            showRouter()
        })
        body.addView(statusHeader)

        agents.forEach { a ->
            val st = statsMap[a.id] ?: AgentStats(a.id)
            val hp = healthMap[a.id]
            val badgeText = when {
                hp != null -> "${hp.statusLabel} · ${hp.latencyMs}ms"
                st.isCoolingDown(now) -> "429 COOLDOWN"
                a.isWeb -> "WEB"
                a.isConfigured -> "READY"
                else -> "NO KEY"
            }
            val badgeColor = when {
                hp?.ok == true -> cGreen
                hp != null && hp.statusLabel == "NO KEY" -> cMuted
                hp != null -> cDanger
                st.isCoolingDown(now) -> cAmber
                a.isConfigured && !a.isWeb -> cCyan
                a.isWeb -> cAmber
                else -> cMuted
            }

            val item = card(13).apply {
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9) }
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            info.addView(label("${a.glyph} ${a.name}", 14f, cText, bold = true, maxLines = 1))
            val tokLabel = when {
                st.realTokens > 0L && st.estTokens > 0L -> "${st.realTokens} tok asli + ~${st.estTokens} tok perkiraan"
                st.realTokens > 0L -> "${st.realTokens} tok asli"
                else -> "~${st.estTokens} tok perkiraan"
            }
            val sub = if (a.isWeb) a.webUrl else "${a.model} · ${st.successes} ok / ${st.errors} err · $tokLabel"
            info.addView(label(sub, 11f, cMuted, maxLines = 1))
            info.addView(label("● $badgeText${if (hp != null && hp.detail.isNotBlank()) " — ${hp.detail}" else ""}", 11f, badgeColor, bold = true, maxLines = 1))
            row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(pillButton("Test") { checkSingleAgentHealth(a) })
            item.addView(row)
            body.addView(item)
        }

        // Free AI Ecosystem Catalog (12 providers)
        body.addView(space(10))
        body.addView(label("FREE & CHEAP AI CATALOG (${RouterStore.freeCatalog.size})", 11f, cMuted, bold = true).apply {
            setPadding(dp(2), 0, dp(2), dp(8))
        })
        RouterStore.freeCatalog.forEach { tpl ->
            val already = agents.any { it.baseUrl.equals(tpl.baseUrl, ignoreCase = true) && it.model == tpl.model }
            val item = card(12).apply {
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val tierTag = when (tpl.tier) { 1 -> "T1"; 2 -> "T2 Cheap"; else -> "T3 Free" }
            info.addView(label("${tpl.glyph} ${tpl.name}  [$tierTag]", 13.5f, cText, bold = true, maxLines = 1))
            info.addView(label("${tpl.model} · ${tpl.note}", 11f, cMuted, maxLines = 2))
            row.addView(info, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) })
            if (already) {
                row.addView(label("Added", 11.5f, cGreen, bold = true))
            } else {
                row.addView(pillButton("+ Add") {
                    val created = RouterStore.toAgentProfile(tpl)
                    agents.add(created)
                    AgentStore.saveAgents(prefs, agents)
                    AgentStore.logActivity(prefs, created.name, "catalog.add", tpl.model, "ok")
                    openAgentEditor(created, isNew = false)
                })
            }
            item.addView(row)
            body.addView(item)
        }

        scroll.addView(body)
        swapContent(scroll)
    }

    private fun installAllFreeProviders() {
        var added = 0
        RouterStore.freeCatalog.forEach { tpl ->
            val exists = agents.any { it.baseUrl.equals(tpl.baseUrl, ignoreCase = true) && it.model == tpl.model }
            if (!exists) {
                agents.add(RouterStore.toAgentProfile(tpl))
                added++
            }
        }
        if (added > 0) {
            AgentStore.saveAgents(prefs, agents)
            AgentStore.logActivity(prefs, "9Router", "catalog.bulk", "Installed $added free/cheap provider presets", "ok")
            Toast.makeText(this, "Installed $added AI providers! Add your API keys on the ones you use.", Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(this, "All catalog providers are already installed.", Toast.LENGTH_SHORT).show()
        }
        showRouter()
    }

    private fun checkSingleAgentHealth(agent: AgentProfile) {
        setStatus("Checking ${agent.name}…", cViolet)
        worker.execute {
            val res = AgentClient.pingAgent(agent)
            healthMap[agent.id] = res
            AgentStore.logActivity(
                prefs, agent.name, "health.check",
                "${res.statusLabel} (${res.detail})",
                if (res.ok) "ok" else if (res.statusLabel == "NO KEY") "info" else "error"
            )
            runOnUiThread {
                Toast.makeText(this, "${agent.name}: ${res.statusLabel} (${res.detail})", Toast.LENGTH_SHORT).show()
                refreshHeader()
                if (activeTab == Tab.ROUTER) showRouter()
            }
        }
    }

    private fun checkAllAgentsHealth() {
        if (!healthCheckRunning.compareAndSet(false, true)) {
            Toast.makeText(this, "Health check masih berjalan…", Toast.LENGTH_SHORT).show()
            return
        }
        setStatus("Checking ${agents.size} agents…", cViolet)
        val remaining = java.util.concurrent.atomic.AtomicInteger(agents.size)
        val online = java.util.concurrent.atomic.AtomicInteger(0)
        agents.toList().forEach { agent ->
            worker.execute {
                val res = AgentClient.pingAgent(agent)
                healthMap[agent.id] = res
                if (res.ok) online.incrementAndGet()
                if (remaining.decrementAndGet() == 0) {
                    healthCheckRunning.set(false)
                    val okCount = online.get()
                    AgentStore.logActivity(prefs, "9Router", "health.all", "$okCount / ${agents.size} online", if (okCount > 0) "ok" else "info")
                    runOnUiThread {
                        Toast.makeText(this, "Health check done: $okCount / ${agents.size} online", Toast.LENGTH_LONG).show()
                        refreshHeader()
                        if (activeTab == Tab.ROUTER) showRouter()
                    }
                }
            }
        }
    }


    // ─── BEGINNER WIZARD ─────────────────────────────────────────────────────────

    private fun buildWizardCard(): LinearLayout? {
        val hasConfigured = agents.any { !it.isWeb && it.isConfigured }
        val dismissed = prefs.getBoolean(KEY_WIZARD_DISMISSED, false)
        if (!WizardLogic.shouldShow(hasConfigured, dismissed)) return null
        val hasFreePreset = agents.any { a ->
            RouterStore.freeCatalog.any { it.baseUrl.equals(a.baseUrl, ignoreCase = true) && it.model == a.model }
        }
        val card = card(15, Color.parseColor("#141E33")).apply {
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                leftMargin = dp(12); rightMargin = dp(12); topMargin = dp(8); bottomMargin = dp(4)
            }
        }
        card.addView(label("Baru di sini? Tiga langkah beres", 16f, cText, bold = true))
        card.addView(space(3))
        card.addView(
            label(
                "Belum ada agent API yang siap. Ikuti urutannya, santai aja.",
                12.5f, cMuted
            )
        )
        card.addView(space(12))
        card.addView(label("1 · Pasang preset AI gratis", 13.5f, cText, bold = true))
        card.addView(label("12 provider gratis/murah langsung terpasang. Key tetap punya kamu sendiri.", 12f, cMuted))
        card.addView(space(6))
        card.addView(primaryButton(if (hasFreePreset) "Preset sudah terpasang ✓" else "Pasang preset gratis") {
            installAllFreeProviders()
            selectTab(Tab.CHAT)
        })
        card.addView(space(12))
        card.addView(label("2 · Tempel API key kamu", 13.5f, cText, bold = true))
        card.addView(label("Ambil key gratis dari provider pilihanmu (mis. Groq atau Google AI Studio), lalu tempel di editor agent. Key terenkripsi di HP ini.", 12f, cMuted))
        card.addView(space(6))
        card.addView(pillButton("Isi API key sekarang", bgColor = cSurface2) {
            val target = agents.firstOrNull { !it.isWeb && !it.isConfigured } ?: currentAgent()
            openAgentEditor(target, isNew = false)
        })
        card.addView(space(12))
        card.addView(label("3 · Tes koneksi", 13.5f, cText, bold = true))
        card.addView(label("Check All memastikan agent online. Habis itu langsung chat di bawah.", 12f, cMuted))
        card.addView(space(6))
        val row3 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row3.addView(pillButton("● Check All", bgColor = cSurface2) {
            selectTab(Tab.ROUTER)
            checkAllAgentsHealth()
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) })
        row3.addView(pillButton("Lewati panduan", bgColor = cSurface2, textColor = cMuted) {
            prefs.edit().putBoolean(KEY_WIZARD_DISMISSED, true).apply()
            showChat()
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(6) })
        card.addView(row3)
        return card
    }

    // ─── SKILLS IN PROMPT ────────────────────────────────────────────────────────

    /** Reads SKILL.md content from an installed skill file/folder; "" if none found. */
    private fun readSkillContent(file: File): String {
        return try {
            when {
                file.isFile -> file.readText().take(SkillPrompt.MAX_PER_SKILL_CHARS * 2)
                file.isDirectory -> {
                    val direct = File(file, "SKILL.md")
                    val found = when {
                        direct.isFile -> direct
                        else -> file.walkTopDown().maxDepth(3)
                            .firstOrNull { it.isFile && it.name.equals("SKILL.md", ignoreCase = true) }
                    }
                    found?.readText()?.take(SkillPrompt.MAX_PER_SKILL_CHARS * 2).orEmpty()
                }
                else -> ""
            }
        } catch (_: Exception) {
            ""
        }
    }

    private fun loadActiveSkills(agent: AgentProfile): List<SkillText> {
        if (agent.enabledSkills.isEmpty()) return emptyList()
        val dir = File(filesDir, "skills")
        return agent.enabledSkills.mapNotNull { name ->
            val f = File(dir, name)
            if (!f.exists()) return@mapNotNull null
            val content = readSkillContent(f)
            if (content.isBlank()) null else SkillText(name, content)
        }
    }

    // ─── ENCRYPTED SETTINGS EXPORT / IMPORT ─────────────────────────────────────

    private fun openExportDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        val pass1 = styledInput("Password file ekspor (min. 6 karakter)", secret = true)
        val pass2 = styledInput("Ulangi password", secret = true)
        val includeKeys = CheckBox(this).apply {
            text = "Sertakan API key di dalam file (terenkripsi password ini)"
            setTextColor(cSubtext)
            isChecked = false
        }
        box.addView(label("File berisi agent, memory, soul, skill aktif, dan pengaturan router.", 12f, cMuted))
        box.addView(space(8))
        box.addView(pass1); box.addView(space(8)); box.addView(pass2); box.addView(space(6))
        box.addView(includeKeys)
        box.addView(space(4))
        box.addView(label("Tanpa centang, API key tidak ikut dan harus diisi ulang setelah impor.", 11.5f, cAmber))
        AlertDialog.Builder(this)
            .setTitle("Ekspor pengaturan")
            .setView(box)
            .setPositiveButton("Pilih lokasi file…") { _, _ ->
                val p1 = pass1.text.toString()
                if (p1.length < 6) {
                    Toast.makeText(this, "Password minimal 6 karakter.", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                if (p1 != pass2.text.toString()) {
                    Toast.makeText(this, "Password tidak sama.", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                pendingExportPassword = p1
                pendingExportIncludeKeys = includeKeys.isChecked
                val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/json"
                    putExtra(Intent.EXTRA_TITLE, "jarvis-settings.json")
                }
                startActivityForResult(intent, REQ_EXPORT_DOC)
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun startImportPick() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        startActivityForResult(intent, REQ_IMPORT_DOC)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        when (requestCode) {
            REQ_EXPORT_DOC -> writeExportFile(uri)
            REQ_IMPORT_DOC -> readImportFile(uri)
        }
    }

    private fun writeExportFile(uri: Uri) {
        val password = pendingExportPassword
        val includeKeys = pendingExportIncludeKeys
        pendingExportPassword = ""
        ioScope.launch {
            try {
                val bundle = SettingsBundleCodec.encode(
                    agents = agents.toList(),
                    activeAgentId = activeAgentId,
                    tokenSaver = RouterStore.isTokenSaverEnabled(prefs),
                    roundRobin = RouterStore.isRoundRobinEnabled(prefs),
                    includeKeys = includeKeys
                )
                val envelope = SettingsCrypto.encrypt(password, bundle)
                contentResolver.openOutputStream(uri)?.use { it.write(envelope.toByteArray(Charsets.UTF_8)) }
                    ?: throw Exception("Tidak bisa membuka file tujuan")
                AgentStore.logActivity(
                    prefs, "Settings", "settings.export",
                    "${agents.size} agent · key ${if (includeKeys) "ikut" else "tidak ikut"}", "ok"
                )
                runOnUiThread {
                    Toast.makeText(this@MainActivity, "Ekspor beres. Simpan passwordnya baik-baik.", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this@MainActivity, "Ekspor gagal: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun readImportFile(uri: Uri) {
        ioScope.launch {
            try {
                val bytes = contentResolver.openInputStream(uri)?.use { input ->
                    val buf = java.io.ByteArrayOutputStream()
                    val chunk = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val read = input.read(chunk)
                        if (read < 0) break
                        total += read
                        if (total > 5 * 1024 * 1024) throw Exception("File terlalu besar (>5MB)")
                        buf.write(chunk, 0, read)
                    }
                    buf.toByteArray()
                } ?: throw Exception("Tidak bisa membaca file")
                pendingImportText = String(bytes, Charsets.UTF_8)
                runOnUiThread { openImportPasswordDialog() }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this@MainActivity, "Impor gagal: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun openImportPasswordDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        val pass = styledInput("Password file ekspor", secret = true)
        box.addView(pass)
        AlertDialog.Builder(this)
            .setTitle("Impor pengaturan")
            .setView(box)
            .setPositiveButton("Buka file") { _, _ ->
                val password = pass.text.toString()
                ioScope.launch {
                    try {
                        val plaintext = SettingsCrypto.decrypt(password, pendingImportText)
                        val bundle = SettingsBundleCodec.decode(plaintext)
                        runOnUiThread { confirmImport(bundle) }
                    } catch (e: Exception) {
                        // Clean failure: existing data untouched.
                        runOnUiThread {
                            Toast.makeText(this@MainActivity, "Impor gagal: ${e.message}", Toast.LENGTH_LONG).show()
                        }
                    } finally {
                        pendingImportText = ""
                    }
                }
            }
            .setNegativeButton("Batal") { _, _ -> pendingImportText = "" }
            .show()
    }

    private fun confirmImport(bundle: SettingsBundle) {
        AlertDialog.Builder(this)
            .setTitle("Ganti pengaturan sekarang?")
            .setMessage(
                "File berisi ${bundle.agents.size} agent" +
                    (if (bundle.includesKeys) " termasuk API key." else " tanpa API key (isi ulang setelah impor).") +
                    "\n\nAgent yang sekarang ada akan diganti. Riwayat chat per agent tidak ikut berubah."
            )
            .setPositiveButton("Impor & ganti") { _, _ ->
                agents.clear()
                agents.addAll(bundle.agents)
                activeAgentId = bundle.agents.firstOrNull { it.id == bundle.activeAgentId }?.id
                    ?: bundle.agents.first().id
                AgentStore.saveAgents(prefs, agents)
                AgentStore.setActiveId(prefs, activeAgentId)
                RouterStore.setTokenSaverEnabled(prefs, bundle.tokenSaver)
                RouterStore.setRoundRobinEnabled(prefs, bundle.roundRobin)
                selectedWebAgentId = agents.firstOrNull { it.isWeb }?.id.orEmpty()
                loadActiveHistory()
                AgentStore.logActivity(
                    prefs, "Settings", "settings.import",
                    "${bundle.agents.size} agent · key ${if (bundle.includesKeys) "ikut" else "tidak ikut"}", "ok"
                )
                refreshHeader()
                Toast.makeText(this, "Impor beres.", Toast.LENGTH_LONG).show()
                selectTab(Tab.AGENTS)
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    // ─── HELPERS ─────────────────────────────────────────────────────────────────

    private fun swapContent(view: View) {
        view.alpha = 0f
        content.removeAllViews()
        content.addView(view, FrameLayout.LayoutParams(-1, -1))
        view.animate().alpha(1f).setDuration(160L).start()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val web = activeWebView
        if (activeTab == Tab.BROWSER && web != null && web.canGoBack()) {
            web.goBack()
        } else if (activeTab != Tab.CHAT) {
            selectTab(Tab.CHAT)
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    override fun onDestroy() {
        cancelRequested = true
        activeCalls.forEach { try { it.cancel() } catch (_: Exception) {} }
        activeCalls.clear()
        ioScope.cancel()
        activeWebView?.apply {
            stopLoading()
            loadUrl("about:blank")
            destroy()
        }
        activeWebView = null
        worker.shutdownNow()
        super.onDestroy()
    }
}
