// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.tools

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.vision.digitalink.DigitalInkRecognition
import com.google.mlkit.vision.digitalink.DigitalInkRecognitionModel
import com.google.mlkit.vision.digitalink.DigitalInkRecognitionModelIdentifier
import com.google.mlkit.vision.digitalink.DigitalInkRecognizer
import com.google.mlkit.vision.digitalink.DigitalInkRecognizerOptions
import com.google.mlkit.vision.digitalink.Ink
import helium314.keyboard.keyboard.KeyboardTheme
import helium314.keyboard.keyboard.KeyboardTypeface
import helium314.keyboard.keyboard.internal.IosGlassAnimations
import helium314.keyboard.keyboard.internal.IosGlassFactory
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.common.Colors
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Real on-device Liquid Glass Handwriting canvas powered by Google ML Kit Digital Ink Recognition.
 * Supports German (de), Arabic (ar), and English (en) with automatic one-time language pack download.
 */
class HandwritingPanelView(
    context: Context,
    private val colors: Colors,
    initialLanguageTag: String,
    private val onCommitText: (String) -> Unit,
    private val onBackspace: () -> Unit,
    private val onEnter: () -> Unit,
    private val onClose: () -> Unit,
) : LinearLayout(context) {

    private data class InkLang(val tag: String, val label: String)

    private val supportedLangs = listOf(
        InkLang("de", "Deutsch"),
        InkLang("en", "English"),
        InkLang("ar", "العربية"),
    )

    private var currentLangIndex = supportedLangs.indexOfFirst {
        initialLanguageTag.lowercase().startsWith(it.tag)
    }.takeIf { it >= 0 } ?: 0

    private val density = resources.displayMetrics.density
    private val isOpal = colors.themeStyle == KeyboardTheme.STYLE_OPAL
    private val isDark = IosGlassFactory.isDarkGlassSurface(colors)
    private val textPrimary = colors.get(ColorType.KEY_TEXT)
    private val textSecondary = ColorUtils.setAlphaComponent(textPrimary, 0xA8)
    private val accentColor = colors.get(ColorType.ACTION_KEY_BACKGROUND)
    private val uiAccentFill = when {
        isOpal && isDark -> 0xE6FFFFFF.toInt()
        isOpal -> 0xE6141414.toInt()
        else -> ColorUtils.setAlphaComponent(accentColor, 0xE6)
    }
    private val uiAccentOnFill = if (isOpal && isDark) 0xFF101010.toInt() else Color.WHITE

    private val handler = Handler(Looper.getMainLooper())
    private val candidateRow: LinearLayout
    private val statusLabel: TextView
    private val langChip: TextView
    private val canvasView: HandwritingCanvasView

    private var recognizer: DigitalInkRecognizer? = null
    private var modelReady = false
    private var downloading = false
    private var latestCandidates: List<String> = emptyList()

    private val recognizeRunnable = Runnable { runRecognition() }

    init {
        orientation = VERTICAL
        val pad = (10f * density).roundToInt()
        setPadding(pad, (6f * density).roundToInt(), pad, (8f * density).roundToInt())

        // Top bar: Back | Language cycle | Live candidate chips
        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, (40f * density).roundToInt())
        }

        val closeBtn = makePillButton("⌨", isAccent = false) { onClose() }
        header.addView(closeBtn)

        langChip = makePillButton(supportedLangs[currentLangIndex].label, isAccent = true) {
            currentLangIndex = (currentLangIndex + 1) % supportedLangs.size
            langChip.text = supportedLangs[currentLangIndex].label
            clearCanvas()
            prepareRecognizerForCurrentLang()
        }.apply {
            (layoutParams as MarginLayoutParams).marginStart = (6f * density).roundToInt()
        }
        header.addView(langChip)

        val candidateScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
                marginStart = (6f * density).roundToInt()
            }
        }
        candidateRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT)
        }
        candidateScroll.addView(candidateRow)
        header.addView(candidateScroll)
        addView(header)

        // Writing pad card
        val canvasContainer = FrameLayout(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f).apply {
                topMargin = (6f * density).roundToInt()
                bottomMargin = (6f * density).roundToInt()
            }
            background = GradientDrawable().apply {
                cornerRadius = 14f * density
                setColor(if (isDark) 0x20FFFFFF else 0xA8FFFFFF.toInt())
                if (!isOpal) setStroke(max(1, (0.6f * density).roundToInt()), if (isDark) 0x1EFFFFFF else 0x18000000)
            }
        }

        canvasView = HandwritingCanvasView(
            context = context,
            strokeColor = textPrimary,
            guideColor = if (isDark) 0x1AFFFFFF else 0x18000000,
            onStrokeFinished = {
                handler.removeCallbacks(recognizeRunnable)
                handler.postDelayed(recognizeRunnable, 320L)
            }
        ).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        canvasContainer.addView(canvasView)

        statusLabel = TextView(context).apply {
            text = "Hier schreiben…"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(textSecondary)
            typeface = KeyboardTypeface.resolveForIosGlass("a", false)
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        canvasContainer.addView(statusLabel)
        addView(canvasContainer)

        // Bottom ergonomic action row: Clear | Space | Backspace | Enter
        val bottomBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, (38f * density).roundToInt())
        }

        val clearBtn = makePillButton("Löschen", isAccent = false) { clearCanvas() }.apply {
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
        }
        val spaceBtn = makePillButton("Leertaste", isAccent = false) {
            if (latestCandidates.isNotEmpty()) {
                commitCandidate(latestCandidates.first())
            } else {
                onCommitText(" ")
            }
        }.apply {
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1.8f).apply {
                marginStart = (6f * density).roundToInt()
            }
        }
        val backspaceBtn = makePillButton("⌫", isAccent = false) {
            if (canvasView.hasStrokes()) {
                clearCanvas()
            } else {
                onBackspace()
            }
        }.apply {
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 0.9f).apply {
                marginStart = (6f * density).roundToInt()
            }
        }
        val enterBtn = makePillButton("↵", isAccent = true) {
            if (latestCandidates.isNotEmpty()) {
                commitCandidate(latestCandidates.first(), addTrailingSpace = false)
            }
            onEnter()
        }.apply {
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 0.9f).apply {
                marginStart = (6f * density).roundToInt()
            }
        }

        bottomBar.addView(clearBtn)
        bottomBar.addView(spaceBtn)
        bottomBar.addView(backspaceBtn)
        bottomBar.addView(enterBtn)
        addView(bottomBar)

        prepareRecognizerForCurrentLang()
    }

    private fun makePillButton(label: String, isAccent: Boolean, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            text = label
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = KeyboardTypeface.resolveForIosGlass(label, true)
            setTextColor(if (isAccent) uiAccentOnFill else textPrimary)
            val hPad = (12f * density).roundToInt()
            setPadding(hPad, 0, hPad, 0)
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, (34f * density).roundToInt())
            background = GradientDrawable().apply {
                cornerRadius = 10f * density
                setColor(
                    when {
                        isAccent -> uiAccentFill
                        isDark -> 0x30FFFFFF
                        else -> 0xD8FFFFFF.toInt()
                    }
                )
                if (!isOpal) setStroke(max(1, (0.55f * density).roundToInt()), if (isDark) 0x1AFFFFFF else 0x14000000)
            }
            IosGlassAnimations.attachFluidTouchSpring(this)
            setOnClickListener { onClick() }
        }
    }

    private fun prepareRecognizerForCurrentLang() {
        recognizer?.close()
        recognizer = null
        modelReady = false
        val lang = supportedLangs[currentLangIndex]
        val modelId = runCatching { DigitalInkRecognitionModelIdentifier.fromLanguageTag(lang.tag) }.getOrNull()
        if (modelId == null) {
            statusLabel.visibility = View.VISIBLE
            statusLabel.text = "Sprache ${lang.label} nicht unterstützt"
            return
        }
        val model = DigitalInkRecognitionModel.builder(modelId).build()
        val manager = RemoteModelManager.getInstance()
        statusLabel.visibility = View.VISIBLE
        statusLabel.text = "Prüfe Sprachpaket ${lang.label}…"
        manager.isModelDownloaded(model)
            .addOnSuccessListener { downloaded ->
                if (!isAttachedToWindow) return@addOnSuccessListener
                if (downloaded) {
                    initRecognizer(model)
                } else {
                    downloadModel(manager, model, lang.label)
                }
            }
            .addOnFailureListener {
                if (!isAttachedToWindow) return@addOnFailureListener
                downloadModel(manager, model, lang.label)
            }
    }

    private fun downloadModel(
        manager: RemoteModelManager,
        model: DigitalInkRecognitionModel,
        langLabel: String,
    ) {
        if (downloading) return
        downloading = true
        statusLabel.visibility = View.VISIBLE
        statusLabel.text = "Lade Handschrift-Paket ($langLabel)…"
        manager.download(model, DownloadConditions.Builder().build())
            .addOnSuccessListener {
                downloading = false
                if (!isAttachedToWindow) return@addOnSuccessListener
                initRecognizer(model)
            }
            .addOnFailureListener { err ->
                downloading = false
                if (!isAttachedToWindow) return@addOnFailureListener
                statusLabel.visibility = View.VISIBLE
                statusLabel.text = "Download fehlgeschlagen (${err.localizedMessage ?: "Internet prüfen"})"
            }
    }

    private fun initRecognizer(model: DigitalInkRecognitionModel) {
        recognizer = DigitalInkRecognition.getClient(DigitalInkRecognizerOptions.builder(model).build())
        modelReady = true
        if (!canvasView.hasStrokes()) {
            statusLabel.visibility = View.VISIBLE
            statusLabel.text = "Hier schreiben (${supportedLangs[currentLangIndex].label})…"
        } else {
            runRecognition()
        }
    }

    private fun runRecognition() {
        val rec = recognizer ?: return
        if (!modelReady) return
        val ink = canvasView.buildInk() ?: return
        statusLabel.visibility = View.GONE
        rec.recognize(ink)
            .addOnSuccessListener { result ->
                if (!isAttachedToWindow) return@addOnSuccessListener
                val candidates = result.candidates.map { it.text.trim() }.filter { it.isNotEmpty() }.distinct().take(5)
                latestCandidates = candidates
                renderCandidates(candidates)
            }
            .addOnFailureListener {
                if (!isAttachedToWindow) return@addOnFailureListener
                renderCandidates(emptyList())
            }
    }

    private fun renderCandidates(candidates: List<String>) {
        candidateRow.removeAllViews()
        candidates.forEachIndexed { idx, word ->
            val chip = makePillButton(word, isAccent = idx == 0) {
                commitCandidate(word)
            }.apply {
                (layoutParams as MarginLayoutParams).marginEnd = (6f * density).roundToInt()
            }
            candidateRow.addView(chip)
        }
    }

    private fun commitCandidate(word: String, addTrailingSpace: Boolean = true) {
        onCommitText(if (addTrailingSpace) "$word " else word)
        clearCanvas()
    }

    private fun clearCanvas() {
        handler.removeCallbacks(recognizeRunnable)
        latestCandidates = emptyList()
        candidateRow.removeAllViews()
        canvasView.clear()
        if (modelReady) {
            statusLabel.visibility = View.VISIBLE
            statusLabel.text = "Hier schreiben (${supportedLangs[currentLangIndex].label})…"
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        handler.removeCallbacks(recognizeRunnable)
        recognizer?.close()
        recognizer = null
    }
}

private class HandwritingCanvasView(
    context: Context,
    strokeColor: Int,
    guideColor: Int,
    private val onStrokeFinished: () -> Unit,
) : View(context) {
    private val density = resources.displayMetrics.density
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = strokeColor
        style = Paint.Style.STROKE
        strokeWidth = 3.2f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = guideColor
        style = Paint.Style.STROKE
        strokeWidth = max(1f, 0.8f * density)
    }

    private val completedPaths = mutableListOf<Path>()
    private var currentPath: Path? = null
    private var inkBuilder = Ink.builder()
    private var currentStrokeBuilder: Ink.Stroke.Builder? = null
    private var lastX = 0f
    private var lastY = 0f
    private var hasAnyStroke = false
    private val guideRect = RectF()

    fun hasStrokes(): Boolean = hasAnyStroke

    fun buildInk(): Ink? = if (hasAnyStroke) inkBuilder.build() else null

    fun clear() {
        completedPaths.clear()
        currentPath = null
        currentStrokeBuilder = null
        inkBuilder = Ink.builder()
        hasAnyStroke = false
        invalidate()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y
        val t = event.eventTime
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val p = Path().apply { moveTo(x, y) }
                currentPath = p
                currentStrokeBuilder = Ink.Stroke.builder().apply {
                    addPoint(Ink.Point.create(x, y, t))
                }
                lastX = x
                lastY = y
                hasAnyStroke = true
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val p = currentPath ?: return true
                val sb = currentStrokeBuilder ?: return true
                val midX = (lastX + x) * 0.5f
                val midY = (lastY + y) * 0.5f
                p.quadTo(lastX, lastY, midX, midY)
                sb.addPoint(Ink.Point.create(x, y, t))
                lastX = x
                lastY = y
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                currentPath?.let { p ->
                    p.lineTo(x, y)
                    completedPaths.add(p)
                }
                currentStrokeBuilder?.let { sb ->
                    sb.addPoint(Ink.Point.create(x, y, t))
                    inkBuilder.addStroke(sb.build())
                }
                currentPath = null
                currentStrokeBuilder = null
                invalidate()
                onStrokeFinished()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        // Subtle writing baseline at 68% height
        val baselineY = h * 0.68f
        val inset = 14f * density
        canvas.drawLine(inset, baselineY, w - inset, baselineY, guidePaint)
        for (p in completedPaths) {
            canvas.drawPath(p, strokePaint)
        }
        currentPath?.let { canvas.drawPath(it, strokePaint) }
    }
}
