// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.tools

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import helium314.keyboard.keyboard.KeyboardTypeface
import helium314.keyboard.keyboard.KeyboardTheme
import helium314.keyboard.keyboard.internal.IosGlassAnimations
import helium314.keyboard.keyboard.internal.IosGlassFactory
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.common.Colors
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.settings.SettingsActivity
import helium314.keyboard.settings.SettingsDestination
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.roundToInt

enum class ToolPanelType {
    AI_ASSISTANT,
    TRANSLATE,
    PASS_HUB,
    MORE_TOOLS,
    MODE,
    HANDWRITING,
}

interface ToolsOverlayCallbacks {
    fun getCurrentFieldText(): Pair<String, Boolean> // text to process + whether it was an explicit selection
    fun replaceFieldText(newText: String, wasSelection: Boolean)
    fun commitText(text: String)
    fun sendBackspace()
    fun sendEnter()
    fun getCurrentLanguageTag(): String
    fun toggleOneHandedMode()
    fun setStandardMode()
    fun setFloatingMode()
    fun setSplitMode()
    fun showToast(message: String)
    fun onCloseOverlay()
}

/**
 * Unified Apple-grade Liquid Glass tool overlay rendered inside the keyboard frame.
 * Hosts ONLY the curated tools: AI Assistant, Translator, Pass Hub (Bitwarden/Samsung Pass/Google),
 * Handwriting (ML Kit), More Tools drawer, and Keyboard Mode switcher.
 */
class IosGlassToolsOverlay(
    context: Context,
    private val callbacks: ToolsOverlayCallbacks,
) : FrameLayout(context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var activeJob: Job? = null
    private var lastTargetHeightPx: Int = 0
    var currentPanel: ToolPanelType? = null
        private set

    private val density get() = resources.displayMetrics.density
    private val colors: Colors get() = Settings.getValues().mColors
    private val isOpal: Boolean get() = colors.themeStyle == KeyboardTheme.STYLE_OPAL
    private val isDark: Boolean get() = IosGlassFactory.isDarkGlassSurface(colors)
    private val textPrimary: Int get() = colors.get(ColorType.KEY_TEXT)
    private val textSecondary: Int get() = ColorUtils.setAlphaComponent(textPrimary, 0xA8)
    private val accentColor: Int get() = colors.get(ColorType.ACTION_KEY_BACKGROUND)
    // Opal Dark uses a low-opacity neutral accent on keycaps; use crisp high-contrast fills/foregrounds in tool panels.
    private val uiAccentFill: Int
        get() = when {
            isOpal && isDark -> 0xE6FFFFFF.toInt()
            isOpal -> 0xE6141414.toInt()
            else -> ColorUtils.setAlphaComponent(accentColor, 0xE6)
        }
    private val uiAccentOnFill: Int
        get() = if (isOpal && isDark) 0xFF101010.toInt() else Color.WHITE
    private val uiAccentForeground: Int
        get() = if (isOpal) textPrimary else accentColor

    fun showPanel(panel: ToolPanelType, targetHeightPx: Int) {
        activeJob?.cancel()
        currentPanel = panel
        val resolvedHeight = targetHeightPx.takeIf { it > 0 }
            ?: lastTargetHeightPx.takeIf { it > 0 }
            ?: layoutParams?.height?.takeIf { it > 0 }
            ?: (260f * density).roundToInt()
        lastTargetHeightPx = resolvedHeight
        removeAllViews()

        val lp = layoutParams ?: LayoutParams(LayoutParams.MATCH_PARENT, resolvedHeight)
        lp.width = LayoutParams.MATCH_PARENT
        lp.height = resolvedHeight
        layoutParams = lp

        val content: View = when (panel) {
            ToolPanelType.MORE_TOOLS -> buildMoreToolsPanel()
            ToolPanelType.MODE -> buildModePanel()
            ToolPanelType.AI_ASSISTANT -> buildAiAssistantPanel()
            ToolPanelType.TRANSLATE -> buildTranslatePanel()
            ToolPanelType.PASS_HUB -> buildPassHubPanel()
            ToolPanelType.HANDWRITING -> HandwritingPanelView(
                context = context,
                colors = colors,
                initialLanguageTag = callbacks.getCurrentLanguageTag(),
                onCommitText = { callbacks.commitText(it) },
                onBackspace = { callbacks.sendBackspace() },
                onEnter = { callbacks.sendEnter() },
                onClose = { callbacks.onCloseOverlay() },
            )
        }
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        visibility = View.VISIBLE
        IosGlassAnimations.animateLayoutTransition(this)
    }

    fun dismiss() {
        activeJob?.cancel()
        currentPanel = null
        removeAllViews()
        visibility = View.GONE
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        activeJob?.cancel()
        // Cancel in-flight children only — never cancel the scope itself because
        // KeyboardSwitcher reuses this overlay view across window detach/reattach cycles.
        scope.coroutineContext.cancelChildren()
    }

    // -------------------------------------------------------------------------
    // 1. MORE TOOLS DRAWER (matches Image 1: Handschrift | Einhändige Tastatur | Modus)
    // -------------------------------------------------------------------------
    private fun buildMoreToolsPanel(): View {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = (12f * density).roundToInt()
            setPadding(p, (8f * density).roundToInt(), p, p)
        }

        root.addView(buildHeader("Tools", R.drawable.ic_toolbar_more_tools, onBack = { callbacks.onCloseOverlay() }))

        val centerWrap = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        val sv = Settings.getValues()
        centerWrap.addView(
            buildCircleToolTile(
                iconRes = R.drawable.ic_toolbar_handwriting,
                label = "Handschrift",
                active = false,
            ) {
                showPanel(ToolPanelType.HANDWRITING, lastTargetHeightPx)
            }
        )
        centerWrap.addView(
            buildCircleToolTile(
                iconRes = R.drawable.sym_keyboard_start_onehanded_rounded,
                label = "Einhändige\nTastatur",
                active = sv.mOneHandedModeEnabled,
            ) {
                callbacks.onCloseOverlay()
                callbacks.toggleOneHandedMode()
            }
        )
        centerWrap.addView(
            buildCircleToolTile(
                iconRes = R.drawable.ic_toolbar_keyboard_mode,
                label = "Modus",
                active = sv.mIsFloatingKeyboard || sv.mIsSplitKeyboardEnabled,
            ) {
                showPanel(ToolPanelType.MODE, lastTargetHeightPx)
            }
        )

        root.addView(centerWrap)
        return root
    }

    // -------------------------------------------------------------------------
    // 2. MODE PANEL (matches Image 2: Standardtastatur | Schwebende Tastatur | Geteilt)
    // -------------------------------------------------------------------------
    private fun buildModePanel(): View {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = (12f * density).roundToInt()
            setPadding(p, (8f * density).roundToInt(), p, p)
        }

        root.addView(buildHeader("Modus", R.drawable.ic_toolbar_keyboard_mode, onBack = {
            showPanel(ToolPanelType.MORE_TOOLS, lastTargetHeightPx)
        }))

        val sv = Settings.getValues()
        val isFloating = sv.mIsFloatingKeyboard
        val isSplit = !isFloating && sv.mIsSplitKeyboardEnabled
        val isStandard = !isFloating && !isSplit

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        row.addView(
            buildModeCard(
                iconRes = R.drawable.ic_toolbar_standard_keyboard,
                label = "Standardtastatur",
                selected = isStandard,
            ) {
                callbacks.onCloseOverlay()
                callbacks.setStandardMode()
            }
        )
        row.addView(
            buildModeCard(
                iconRes = R.drawable.ic_toolbar_keyboard_mode,
                label = "Schwebende\nTastatur",
                selected = isFloating,
            ) {
                callbacks.onCloseOverlay()
                callbacks.setFloatingMode()
            }
        )
        row.addView(
            buildModeCard(
                iconRes = R.drawable.ic_ime_switcher,
                label = "Geteilte\nTastatur",
                selected = isSplit,
            ) {
                callbacks.onCloseOverlay()
                callbacks.setSplitMode()
            }
        )

        root.addView(row)
        return root
    }

    // -------------------------------------------------------------------------
    // 3. AI WRITING ASSISTANT PANEL (✨)
    // -------------------------------------------------------------------------
    private fun buildAiAssistantPanel(): View {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = (10f * density).roundToInt()
            setPadding(p, (6f * density).roundToInt(), p, (8f * density).roundToInt())
        }

        val hasKey = AiSettings.getApiKey(context).isNotEmpty()
        var (capturedText, wasSelection) = callbacks.getCurrentFieldText()
        var latestResult: String? = null
        var lastAction: AiAction = AiAction.PROOFREAD

        val header = buildHeader(
            title = "KI-Assistent",
            iconRes = R.drawable.ic_toolbar_ai_sparkles,
            trailingLabel = if (hasKey) "⚙" else "API-Key",
            onTrailingClick = { openAiSettings() },
            onBack = { callbacks.onCloseOverlay() }
        )
        root.addView(header)

        // Action chips row
        val chipScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (6f * density).roundToInt()
            }
        }
        val chipRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        chipScroll.addView(chipRow)
        root.addView(chipScroll)

        // Content card (preview / loading / result)
        val resultCard = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            ).apply {
                topMargin = (8f * density).roundToInt()
                bottomMargin = (8f * density).roundToInt()
            }
            background = createGlassCardDrawable(cornerRadiusDp = 14f)
            val cp = (12f * density).roundToInt()
            setPadding(cp, (10f * density).roundToInt(), cp, (10f * density).roundToInt())
        }

        val resultScroll = ScrollView(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }
        val resultTextView = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = KeyboardTypeface.resolveForIosGlass("a", false)
            setTextColor(textPrimary)
            setLineSpacing(2f * density, 1.05f)
            text = when {
                !hasKey -> "Tippe oben auf „API-Key“, um Google Gemini oder OpenAI/OpenRouter/Groq zu verbinden. Danach korrigiert und formuliert die KI deine Sätze direkt hier."
                capturedText.isBlank() -> "Schreibe zuerst einen Satz ins Textfeld (oder markiere Text) und wähle dann oben eine KI-Aktion."
                else -> "Aktueller Text:\n„$capturedText“\n\nWähle oben eine Aktion (z. B. Korrigieren oder Professionell)."
            }
        }
        resultScroll.addView(resultTextView)
        resultCard.addView(resultScroll)

        val spinner = ProgressBar(context).apply {
            visibility = View.GONE
            isIndeterminate = true
            layoutParams = LayoutParams((28f * density).roundToInt(), (28f * density).roundToInt(), Gravity.CENTER)
        }
        resultCard.addView(spinner)
        root.addView(resultCard)

        // Bottom actions row
        val bottomRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (38f * density).roundToInt()
            )
        }

        val replaceBtn = buildPillButton("Ersetzen", accent = true) {
            val res = latestResult ?: return@buildPillButton
            callbacks.replaceFieldText(res, wasSelection)
            callbacks.onCloseOverlay()
        }.apply {
            isEnabled = false
            alpha = 0.45f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1.3f)
        }
        val insertBtn = buildPillButton("Einfügen", accent = false) {
            val res = latestResult ?: return@buildPillButton
            callbacks.commitText(res)
            callbacks.onCloseOverlay()
        }.apply {
            isEnabled = false
            alpha = 0.45f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                marginStart = (6f * density).roundToInt()
            }
        }
        val copyBtn = buildPillButton("Kopieren", accent = false) {
            val res = latestResult ?: return@buildPillButton
            copyToClipboard(res)
            callbacks.showToast("Kopiert")
        }.apply {
            isEnabled = false
            alpha = 0.45f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                marginStart = (6f * density).roundToInt()
            }
        }

        if (!hasKey) {
            val setupBtn = buildPillButton("API-Key einrichten", accent = true) { openAiSettings() }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.MATCH_PARENT
                )
            }
            bottomRow.addView(setupBtn)
        } else {
            bottomRow.addView(replaceBtn)
            bottomRow.addView(insertBtn)
            bottomRow.addView(copyBtn)
        }
        root.addView(bottomRow)

        fun setResultButtonsEnabled(enabled: Boolean) {
            replaceBtn.isEnabled = enabled
            insertBtn.isEnabled = enabled
            copyBtn.isEnabled = enabled
            val a = if (enabled) 1f else 0.45f
            replaceBtn.alpha = a
            insertBtn.alpha = a
            copyBtn.alpha = a
        }

        val actionChips = mutableListOf<Pair<AiAction, TextView>>()
        fun highlightSelected(selected: AiAction) {
            actionChips.forEach { (act, tv) ->
                styleChip(tv, selected == act)
            }
        }

        fun triggerAction(action: AiAction) {
            lastAction = action
            highlightSelected(action)
            // Always re-read fresh text from field if user edited since opening
            val fresh = callbacks.getCurrentFieldText()
            if (fresh.first.isNotBlank()) {
                capturedText = fresh.first
                wasSelection = fresh.second
            }
            if (capturedText.isBlank()) {
                resultTextView.text = "Bitte schreibe zuerst einen Text ins Eingabefeld."
                return
            }
            if (AiSettings.getApiKey(context).isEmpty()) {
                resultTextView.text = "Kein API-Key hinterlegt. Tippe auf „API-Key einrichten“."
                return
            }
            activeJob?.cancel()
            spinner.visibility = View.VISIBLE
            resultTextView.text = ""
            setResultButtonsEnabled(false)
            activeJob = scope.launch {
                val res = AiService.runAction(context, capturedText, action)
                spinner.visibility = View.GONE
                res.fold(
                    onSuccess = { output ->
                        latestResult = output
                        resultTextView.setTextColor(textPrimary)
                        resultTextView.text = output
                        setResultButtonsEnabled(true)
                    },
                    onFailure = { err ->
                        latestResult = null
                        resultTextView.setTextColor(0xFFFF6B6B.toInt())
                        resultTextView.text = err.message ?: "Fehler bei der KI-Anfrage."
                        setResultButtonsEnabled(false)
                    }
                )
            }
        }

        AiAction.entries.forEach { action ->
            val chip = buildPillButton(action.labelDe, accent = false) {
                triggerAction(action)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    (34f * density).roundToInt()
                ).apply {
                    marginEnd = (6f * density).roundToInt()
                }
            }
            actionChips.add(action to chip)
            chipRow.addView(chip)
        }

        // If user already has text & API key, auto-run Proofread immediately for effortless 1-tap flow!
        if (hasKey && capturedText.isNotBlank()) {
            triggerAction(lastAction)
        }

        return root
    }

    // -------------------------------------------------------------------------
    // 4. TRANSLATOR PANEL (A ↔ 文)
    // -------------------------------------------------------------------------
    private fun buildTranslatePanel(): View {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = (10f * density).roundToInt()
            setPadding(p, (6f * density).roundToInt(), p, (8f * density).roundToInt())
        }

        var sourceCode = AiSettings.getTranslateSource(context)
        var targetCode = AiSettings.getTranslateTarget(context)
        var (capturedText, wasSelection) = callbacks.getCurrentFieldText()
        var translatedText: String? = null

        root.addView(
            buildHeader(
                title = "Übersetzer",
                iconRes = R.drawable.ic_toolbar_translate,
                trailingLabel = "⚙",
                onTrailingClick = { openAiSettings() },
                onBack = { callbacks.onCloseOverlay() }
            )
        )

        // Language selector bar: Source ⇄ Target + quick target chips
        val langBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (36f * density).roundToInt()
            ).apply {
                topMargin = (6f * density).roundToInt()
            }
        }

        lateinit var sourceBtn: TextView
        lateinit var targetBtn: TextView
        lateinit var runTranslate: () -> Unit

        sourceBtn = buildPillButton(AiService.findLanguageName(sourceCode), accent = false) {
            val list = AiService.sourceLanguages
            val idx = list.indexOfFirst { it.code == sourceCode }.coerceAtLeast(0)
            val next = list[(idx + 1) % list.size]
            sourceCode = next.code
            AiSettings.setTranslateSource(context, sourceCode)
            sourceBtn.text = next.displayDe
            if (capturedText.isNotBlank()) runTranslate()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
        }

        val swapBtn = buildPillButton("⇄", accent = false) {
            if (sourceCode != "auto") {
                val tmp = sourceCode
                sourceCode = targetCode
                targetCode = tmp
                AiSettings.setTranslateSource(context, sourceCode)
                AiSettings.setTranslateTarget(context, targetCode)
                sourceBtn.text = AiService.findLanguageName(sourceCode)
                targetBtn.text = AiService.findLanguageName(targetCode)
                if (capturedText.isNotBlank()) runTranslate()
            } else {
                // Swap to German/English/Arabic cycle cleanly
                targetCode = when (targetCode) {
                    "en" -> "de"
                    "de" -> "ar"
                    else -> "en"
                }
                AiSettings.setTranslateTarget(context, targetCode)
                targetBtn.text = AiService.findLanguageName(targetCode)
                if (capturedText.isNotBlank()) runTranslate()
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams((44f * density).roundToInt(), LinearLayout.LayoutParams.MATCH_PARENT).apply {
                marginStart = (6f * density).roundToInt()
                marginEnd = (6f * density).roundToInt()
            }
        }

        targetBtn = buildPillButton(AiService.findLanguageName(targetCode), accent = true) {
            val list = AiService.languages
            val idx = list.indexOfFirst { it.code == targetCode }.coerceAtLeast(0)
            val next = list[(idx + 1) % list.size]
            targetCode = next.code
            AiSettings.setTranslateTarget(context, targetCode)
            targetBtn.text = next.displayDe
            if (capturedText.isNotBlank()) runTranslate()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
        }

        langBar.addView(sourceBtn)
        langBar.addView(swapBtn)
        langBar.addView(targetBtn)
        root.addView(langBar)

        // Quick target language strip (DE | EN | AR | TR | FR | ES)
        val quickScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (6f * density).roundToInt()
            }
        }
        val quickRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val quickChips = mutableListOf<Pair<String, TextView>>()
        fun updateQuickChips() {
            quickChips.forEach { (code, tv) -> styleChip(tv, code == targetCode) }
        }
        AiService.languages.take(6).forEach { lang ->
            val chip = buildPillButton(lang.displayDe, accent = lang.code == targetCode) {
                targetCode = lang.code
                AiSettings.setTranslateTarget(context, targetCode)
                targetBtn.text = lang.displayDe
                updateQuickChips()
                if (capturedText.isNotBlank()) runTranslate()
            }.apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    (28f * density).roundToInt()
                ).apply {
                    marginEnd = (6f * density).roundToInt()
                }
            }
            quickChips.add(lang.code to chip)
            quickRow.addView(chip)
        }
        quickScroll.addView(quickRow)
        root.addView(quickScroll)

        // Result card
        val card = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            ).apply {
                topMargin = (6f * density).roundToInt()
                bottomMargin = (6f * density).roundToInt()
            }
            background = createGlassCardDrawable(cornerRadiusDp = 14f)
            val cp = (12f * density).roundToInt()
            setPadding(cp, (8f * density).roundToInt(), cp, (8f * density).roundToInt())
        }
        val resScroll = ScrollView(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }
        val resText = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = KeyboardTypeface.resolveForIosGlass("a", false)
            setTextColor(textPrimary)
            text = if (capturedText.isBlank()) {
                "Schreibe oder markiere einen Satz im Textfeld – er wird automatisch übersetzt."
            } else {
                "Übersetze…"
            }
        }
        resScroll.addView(resText)
        card.addView(resScroll)

        val spinner = ProgressBar(context).apply {
            visibility = View.GONE
            isIndeterminate = true
            layoutParams = LayoutParams((26f * density).roundToInt(), (26f * density).roundToInt(), Gravity.CENTER)
        }
        card.addView(spinner)
        root.addView(card)

        // Bottom controls
        val bottomRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (38f * density).roundToInt()
            )
        }
        val replaceBtn = buildPillButton("Ersetzen", accent = true) {
            val out = translatedText ?: return@buildPillButton
            callbacks.replaceFieldText(out, wasSelection)
            callbacks.onCloseOverlay()
        }.apply {
            isEnabled = false
            alpha = 0.45f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1.3f)
        }
        val insertBtn = buildPillButton("Einfügen", accent = false) {
            val out = translatedText ?: return@buildPillButton
            callbacks.commitText(out)
            callbacks.onCloseOverlay()
        }.apply {
            isEnabled = false
            alpha = 0.45f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                marginStart = (6f * density).roundToInt()
            }
        }
        val refreshBtn = buildPillButton("Übersetzen", accent = false) {
            runTranslate()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                marginStart = (6f * density).roundToInt()
            }
        }
        bottomRow.addView(replaceBtn)
        bottomRow.addView(insertBtn)
        bottomRow.addView(refreshBtn)
        root.addView(bottomRow)

        fun setApplyEnabled(enabled: Boolean) {
            replaceBtn.isEnabled = enabled
            insertBtn.isEnabled = enabled
            val a = if (enabled) 1f else 0.45f
            replaceBtn.alpha = a
            insertBtn.alpha = a
        }

        runTranslate = {
            val fresh = callbacks.getCurrentFieldText()
            if (fresh.first.isNotBlank()) {
                capturedText = fresh.first
                wasSelection = fresh.second
            }
            if (capturedText.isBlank()) {
                resText.setTextColor(textSecondary)
                resText.text = "Kein Text im Eingabefeld gefunden."
                setApplyEnabled(false)
            } else {
                activeJob?.cancel()
                spinner.visibility = View.VISIBLE
                resText.text = ""
                setApplyEnabled(false)
                activeJob = scope.launch {
                    val res = AiService.translate(context, capturedText, sourceCode, targetCode)
                    spinner.visibility = View.GONE
                    res.fold(
                        onSuccess = { tr ->
                            translatedText = tr.text
                            resText.setTextColor(textPrimary)
                            val badge = if (tr.poweredByAi) "" else "\n\n(Basis-Übersetzer · KI-Key in ⚙ für höchste Qualität)"
                            resText.text = tr.text + badge
                            setApplyEnabled(true)
                        },
                        onFailure = { err ->
                            translatedText = null
                            resText.setTextColor(0xFFFF6B6B.toInt())
                            resText.text = err.message ?: "Übersetzung fehlgeschlagen."
                            setApplyEnabled(false)
                        }
                    )
                }
            }
        }

        if (capturedText.isNotBlank()) {
            runTranslate()
        }

        return root
    }

    // -------------------------------------------------------------------------
    // 5. PASS HUB PANEL (Bitwarden + Samsung Pass + Google + more + Autofill switcher)
    // -------------------------------------------------------------------------
    private fun buildPassHubPanel(): View {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = (12f * density).roundToInt()
            setPadding(p, (8f * density).roundToInt(), p, (10f * density).roundToInt())
        }

        root.addView(
            buildHeader(
                title = "Pass · Passwortmanager",
                iconRes = R.drawable.ic_toolbar_pass,
                trailingLabel = "Autofill",
                onTrailingClick = {
                    callbacks.onCloseOverlay()
                    PasswordManagerHelper.openAutofillSettings(context)
                },
                onBack = { callbacks.onCloseOverlay() }
            )
        )

        val managers = PasswordManagerHelper.listManagers(context)
        val defaultMgr = AiSettings.getDefaultPassManager(context)

        val scroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            ).apply {
                topMargin = (8f * density).roundToInt()
            }
        }
        val listCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        // Display in clean 2-column grid of frosted glass cards
        managers.chunked(2).forEach { pair ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = (8f * density).roundToInt()
                }
            }
            pair.forEachIndexed { idx, mgr ->
                val isFav = mgr.id == defaultMgr
                val card = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_VERTICAL
                    val cp = (12f * density).roundToInt()
                    setPadding(cp, (10f * density).roundToInt(), cp, (10f * density).roundToInt())
                    background = createGlassCardDrawable(
                        cornerRadiusDp = 13f,
                        highlighted = mgr.isInstalled && isFav
                    )
                    alpha = if (mgr.isInstalled) 1f else 0.52f
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (idx == 1) marginStart = (8f * density).roundToInt()
                    }
                    IosGlassAnimations.attachFluidTouchSpring(this)
                    setOnClickListener {
                        if (!mgr.isInstalled) {
                            callbacks.showToast("${mgr.title} ist nicht installiert")
                            return@setOnClickListener
                        }
                        callbacks.onCloseOverlay()
                        if (!PasswordManagerHelper.launchManager(context, mgr.id)) {
                            callbacks.showToast("${mgr.title} konnte nicht geöffnet werden")
                        }
                    }
                    setOnLongClickListener {
                        AiSettings.setDefaultPassManager(context, mgr.id)
                        callbacks.showToast("${mgr.title} als Schnellstart gesetzt")
                        showPanel(ToolPanelType.PASS_HUB, lastTargetHeightPx)
                        true
                    }
                }
                val titleView = TextView(context).apply {
                    text = if (isFav) "${mgr.title} ★" else mgr.title
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    typeface = KeyboardTypeface.resolveForIosGlass(mgr.title, true)
                    setTextColor(if (mgr.isInstalled && isFav) uiAccentForeground else textPrimary)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                val subView = TextView(context).apply {
                    text = mgr.subtitle
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    typeface = KeyboardTypeface.resolveForIosGlass(mgr.subtitle, false)
                    setTextColor(textSecondary)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                card.addView(titleView)
                card.addView(subView)
                row.addView(card)
            }
            if (pair.size == 1) {
                row.addView(View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(0, 1, 1f).apply {
                        marginStart = (8f * density).roundToInt()
                    }
                })
            }
            listCol.addView(row)
        }

        val hint = TextView(context).apply {
            text = "Tipp: Gedrückt halten setzt deinen Favoriten für Schnellstart. Inline-Autofill oben funktioniert parallel mit Bitwarden, Samsung Pass & Google."
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(textSecondary)
            setPadding((4f * density).roundToInt(), (4f * density).roundToInt(), (4f * density).roundToInt(), 0)
        }
        listCol.addView(hint)
        scroll.addView(listCol)
        root.addView(scroll)
        return root
    }

    // -------------------------------------------------------------------------
    // Shared Liquid Glass UI building blocks
    // -------------------------------------------------------------------------
    private fun buildHeader(
        title: String,
        iconRes: Int,
        trailingLabel: String? = null,
        onTrailingClick: (() -> Unit)? = null,
        onBack: () -> Unit,
    ): LinearLayout {
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (36f * density).roundToInt()
            )
        }

        val backBtn = buildPillButton("←", accent = false) { onBack() }.apply {
            layoutParams = LinearLayout.LayoutParams((38f * density).roundToInt(), (32f * density).roundToInt())
        }
        bar.addView(backBtn)

        val iconView = ImageView(context).apply {
            setImageDrawable(ContextCompat.getDrawable(context, iconRes)?.mutate()?.apply {
                setTint(textPrimary)
            })
            layoutParams = LinearLayout.LayoutParams((18f * density).roundToInt(), (18f * density).roundToInt()).apply {
                marginStart = (10f * density).roundToInt()
            }
        }
        bar.addView(iconView)

        val titleView = TextView(context).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = KeyboardTypeface.resolveForIosGlass(title, true)
            setTextColor(textPrimary)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = (8f * density).roundToInt()
            }
        }
        bar.addView(titleView)

        if (trailingLabel != null && onTrailingClick != null) {
            val trailingBtn = buildPillButton(trailingLabel, accent = false) { onTrailingClick() }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    (30f * density).roundToInt()
                )
            }
            bar.addView(trailingBtn)
        }

        return bar
    }

    private fun buildCircleToolTile(
        iconRes: Int,
        label: String,
        active: Boolean,
        onClick: () -> Unit,
    ): LinearLayout {
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            IosGlassAnimations.attachFluidTouchSpring(this)
            setOnClickListener { onClick() }
        }

        val circleSize = (58f * density).roundToInt()
        val circle = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(circleSize, circleSize)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(
                    when {
                        active -> uiAccentFill
                        isDark -> 0x2EFFFFFF
                        else -> 0xD8FFFFFF.toInt()
                    }
                )
                if (!isOpal) setStroke(max(1, (0.6f * density).roundToInt()), if (isDark) 0x1EFFFFFF else 0x16000000)
            }
        }
        val iv = ImageView(context).apply {
            val iconSize = (26f * density).roundToInt()
            layoutParams = LayoutParams(iconSize, iconSize, Gravity.CENTER)
            setImageDrawable(ContextCompat.getDrawable(context, iconRes)?.mutate()?.apply {
                setTint(if (active) uiAccentOnFill else textPrimary)
            })
        }
        circle.addView(iv)
        col.addView(circle)

        val tv = TextView(context).apply {
            text = label
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = KeyboardTypeface.resolveForIosGlass(label, active)
            setTextColor(if (active) uiAccentForeground else textPrimary)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (8f * density).roundToInt()
            }
        }
        col.addView(tv)
        return col
    }

    private fun buildModeCard(
        iconRes: Int,
        label: String,
        selected: Boolean,
        onClick: () -> Unit,
    ): LinearLayout {
        val tint = if (selected) uiAccentForeground else textPrimary
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            val p = (12f * density).roundToInt()
            setPadding(p, (16f * density).roundToInt(), p, (16f * density).roundToInt())
            background = createGlassCardDrawable(cornerRadiusDp = 16f, highlighted = selected)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = (4f * density).roundToInt()
                marginEnd = (4f * density).roundToInt()
            }
            IosGlassAnimations.attachFluidTouchSpring(this)
            setOnClickListener { onClick() }
        }
        val iv = ImageView(context).apply {
            val sz = (30f * density).roundToInt()
            layoutParams = LinearLayout.LayoutParams(sz, sz)
            setImageDrawable(ContextCompat.getDrawable(context, iconRes)?.mutate()?.apply {
                setTint(tint)
            })
        }
        col.addView(iv)

        val tv = TextView(context).apply {
            text = label
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = KeyboardTypeface.resolveForIosGlass(label, selected)
            setTextColor(tint)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (10f * density).roundToInt()
            }
        }
        col.addView(tv)
        return col
    }

    private fun buildPillButton(label: String, accent: Boolean, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            text = label
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = KeyboardTypeface.resolveForIosGlass(label, true)
            val hPad = (12f * density).roundToInt()
            setPadding(hPad, 0, hPad, 0)
            styleChip(this, accent)
            IosGlassAnimations.attachFluidTouchSpring(this)
            setOnClickListener { onClick() }
        }
    }

    private fun styleChip(tv: TextView, accent: Boolean) {
        tv.setTextColor(if (accent) uiAccentOnFill else textPrimary)
        tv.background = GradientDrawable().apply {
            cornerRadius = 10f * density
            setColor(
                when {
                    accent -> uiAccentFill
                    isDark -> 0x2EFFFFFF
                    else -> 0xD8FFFFFF.toInt()
                }
            )
            if (!isOpal) setStroke(max(1, (0.55f * density).roundToInt()), if (isDark) 0x1AFFFFFF else 0x14000000)
        }
    }

    private fun createGlassCardDrawable(cornerRadiusDp: Float, highlighted: Boolean = false): GradientDrawable {
        return GradientDrawable().apply {
            cornerRadius = cornerRadiusDp * density
            setColor(
                when {
                    highlighted && isOpal && isDark -> 0x38FFFFFF
                    highlighted && isOpal -> 0xCCFFFFFF.toInt()
                    highlighted && isDark -> ColorUtils.setAlphaComponent(accentColor, 0x26)
                    highlighted -> ColorUtils.setAlphaComponent(accentColor, 0x1A)
                    isDark -> 0x20FFFFFF
                    else -> 0xB8FFFFFF.toInt()
                }
            )
            if (highlighted || !isOpal) setStroke(
                max(1, ((if (highlighted) 1.0f else 0.6f) * density).roundToInt()),
                when {
                    highlighted && isOpal && isDark -> 0x70FFFFFF
                    highlighted && isOpal -> 0x52000000
                    highlighted -> ColorUtils.setAlphaComponent(accentColor, 0x99)
                    isDark -> 0x1CFFFFFF
                    else -> 0x16000000
                }
            )
        }
    }

    private fun copyToClipboard(text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText("HeliBoard", text))
    }

    private fun openAiSettings() {
        callbacks.onCloseOverlay()
        SettingsDestination.navigateTo(SettingsDestination.AiTools)
        val intent = Intent(context, SettingsActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        runCatching { context.startActivity(intent) }
    }
}
