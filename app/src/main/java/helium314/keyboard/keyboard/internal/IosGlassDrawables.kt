// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard.internal

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.DrawableWrapper
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import androidx.annotation.ColorInt
import androidx.annotation.RequiresApi
import androidx.core.graphics.ColorUtils
import helium314.keyboard.keyboard.KeyboardTheme
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.common.Colors
import helium314.keyboard.latin.utils.adjustLuminosityAndKeepAlpha
import helium314.keyboard.latin.utils.isDarkColor
import java.util.function.Consumer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Programmatic minimalist Apple-grade "iOS 27 Liquid Glass" drawables and window blur helper.
 * Clean, flat, architectural frosted glass: zero 3D bevels, zero glossy bubbles, zero drop shadows,
 * whisper-thin hairlines, curved top glass sheet, and real Android 12+ cross-window GPU blur.
 */
object IosGlassFactory {
    const val WINDOW_BLUR_RADIUS_PX = 44
    const val KEY_CORNER_RADIUS_DP = 9f
    const val SHEET_TOP_CORNER_RADIUS_DP = 26f
    const val PREVIEW_CORNER_RADIUS_DP = 13f
    const val POPUP_PANEL_CORNER_RADIUS_DP = 13f
    const val FLOATING_KEYBOARD_CORNER_RADIUS_DP = 20f

    @Volatile
    @JvmStatic
    var isWindowBlurActive: Boolean = false
        internal set

    @JvmStatic
    fun isDarkGlassSurface(colors: Colors): Boolean = isDarkColor(colors.get(ColorType.MAIN_BACKGROUND))

    @JvmStatic
    fun createKeyDrawable(colors: Colors, colorType: ColorType, density: Float): Drawable {
        val isDark = isDarkGlassSurface(colors)
        val rawFill = when (colorType) {
            ColorType.FUNCTIONAL_KEY_BACKGROUND -> colors.get(ColorType.FUNCTIONAL_KEY_BACKGROUND)
            ColorType.SPACE_BAR_BACKGROUND -> colors.get(ColorType.SPACE_BAR_BACKGROUND)
            ColorType.ACTION_KEY_BACKGROUND, ColorType.ACTION_KEY_POPUP_KEYS_BACKGROUND -> colors.get(ColorType.ACTION_KEY_BACKGROUND)
            ColorType.POPUP_KEYS_BACKGROUND -> Color.TRANSPARENT
            ColorType.MORE_SUGGESTIONS_WORD_BACKGROUND -> colors.get(ColorType.KEY_BACKGROUND)
            ColorType.CLIPBOARD_SUGGESTION_BACKGROUND -> colors.get(ColorType.KEY_BACKGROUND)
            else -> colors.get(ColorType.KEY_BACKGROUND)
        }
        val opal = colors.themeStyle == KeyboardTheme.STYLE_OPAL
        val isPill = colorType == ColorType.CLIPBOARD_SUGGESTION_BACKGROUND
            || (opal && colorType == ColorType.SPACE_BAR_BACKGROUND)
        val isAccent = colorType == ColorType.ACTION_KEY_BACKGROUND
            || colorType == ColorType.ACTION_KEY_POPUP_KEYS_BACKGROUND
        val isFunctional = colorType == ColorType.FUNCTIONAL_KEY_BACKGROUND
        val isPopupItem = colorType == ColorType.POPUP_KEYS_BACKGROUND

        if (isPopupItem) {
            val accent = colors.get(ColorType.ACTION_KEY_BACKGROUND)
            val pressedPopup = if (isDark) {
                ColorUtils.setAlphaComponent(accent, 0xCC)
            } else {
                ColorUtils.setAlphaComponent(accent, 0xD8)
            }
            return IosGlassKeyDrawable(
                density = density,
                normalFill = Color.TRANSPARENT,
                pressedFill = pressedPopup,
                isDarkSurface = isDark,
                isPill = false,
                isAccent = true,
                isFunctional = false,
                transparentWhenIdle = true,
                cornerRadiusDp = KEY_CORNER_RADIUS_DP,
            )
        }

        val normalFill = if (opal) rawFill else adaptGlassFill(rawFill, isDark, isAccent, isFunctional)
        val pressedFill = if (opal && !isAccent) {
            // Keep the backdrop visible through a press, too.
            ColorUtils.blendARGB(normalFill, if (isDark) 0xB0101010.toInt() else 0xCCFFFFFF.toInt(), .48f)
        } else computePressedGlassFill(normalFill, isDark, isAccent, isFunctional)
        return IosGlassKeyDrawable(
            density = density,
            normalFill = normalFill,
            pressedFill = pressedFill,
            isDarkSurface = isDark,
            isPill = isPill || (opal && isAccent),
            opal = opal,
            isAccent = isAccent,
            isFunctional = isFunctional,
            cornerRadiusDp = when {
                !opal -> KEY_CORNER_RADIUS_DP
                isFunctional -> 14f
                else -> 11f
            },
        )
    }

    @JvmStatic
    fun createSurfaceDrawable(colors: Colors, density: Float, blurActive: Boolean = false, isFloating: Boolean = false): IosGlassSurfaceDrawable {
        val baseBg = colors.get(ColorType.MAIN_BACKGROUND)
        val isDark = isDarkColor(baseBg)
        return IosGlassSurfaceDrawable(
            density = density,
            baseBackgroundColor = baseBg,
            opal = colors.themeStyle == KeyboardTheme.STYLE_OPAL,
            isDarkSurface = isDark,
            initialBlurActive = blurActive,
            isFloating = isFloating,
        )
    }

    @JvmStatic
    fun createPreviewDrawable(colors: Colors, density: Float): IosGlassPreviewDrawable {
        val isDark = isDarkGlassSurface(colors)
        val bg = colors.get(ColorType.MAIN_BACKGROUND)
        val fillColor = if (isDark) {
            blendTowards(ColorUtils.setAlphaComponent(bg, 0xF0), 0xF0363940.toInt(), 0.78f)
        } else {
            0xF6FFFFFF.toInt()
        }
        return IosGlassPreviewDrawable(
            density = density,
            fillColor = fillColor,
            opal = colors.themeStyle == KeyboardTheme.STYLE_OPAL,
            isDarkSurface = isDark,
        )
    }

    @JvmStatic
    fun createPopupPanelDrawable(colors: Colors, density: Float): IosGlassPopupPanelDrawable {
        val isDark = isDarkGlassSurface(colors)
        val bg = colors.get(ColorType.MAIN_BACKGROUND)
        val fillColor = if (isDark) {
            blendTowards(ColorUtils.setAlphaComponent(bg, 0xF2), 0xF224262C.toInt(), 0.70f)
        } else {
            blendTowards(ColorUtils.setAlphaComponent(bg, 0xF4), 0xF4F7F9FB.toInt(), 0.74f)
        }
        return IosGlassPopupPanelDrawable(
            density = density,
            fillColor = fillColor,
            opal = colors.themeStyle == KeyboardTheme.STYLE_OPAL,
            isDarkSurface = isDark,
        )
    }

    @JvmStatic
    fun createChipDrawable(
        colors: Colors,
        density: Float,
        style: IosGlassChipDrawable.Style,
        horizontalInsetDp: Float = 3f,
        verticalInsetDp: Float = 5f,
    ): IosGlassChipDrawable {
        val isDark = isDarkGlassSurface(colors)
        return IosGlassChipDrawable(
            density = density,
            isDarkSurface = isDark,
            accentColor = colors.get(ColorType.ACTION_KEY_BACKGROUND),
            opal = colors.themeStyle == KeyboardTheme.STYLE_OPAL,
            style = style,
            horizontalInsetDp = horizontalInsetDp,
            verticalInsetDp = verticalInsetDp,
        )
    }

    @ColorInt
    fun computeSurfaceColor(@ColorInt baseBg: Int, blurActive: Boolean, opal: Boolean): Int {
        if (opal) {
            // Never expose sharp text underneath when system blur is unavailable.
            val opacity = when {
                !blurActive -> 255
                isDarkColor(baseBg) -> 138
                else -> 102
            }
            return ColorUtils.setAlphaComponent(baseBg, opacity)
        }
        val alpha = if (blurActive) {
            val rawAlpha = Color.alpha(baseBg)
            if (rawAlpha in 0x90..0xCE) rawAlpha else 0xB8
        } else {
            0xF0
        }
        return ColorUtils.setAlphaComponent(baseBg, alpha)
    }

    @ColorInt
    private fun adaptGlassFill(@ColorInt color: Int, isDark: Boolean, isAccent: Boolean, isFunctional: Boolean): Int {
        val alpha = Color.alpha(color)
        if (alpha < 0xF2) return color
        val targetAlpha = when {
            isAccent -> 0xE6
            isDark && isFunctional -> 0xC4
            isDark -> 0xD2
            isFunctional -> 0xC4
            else -> 0xEB
        }
        return ColorUtils.setAlphaComponent(color, targetAlpha)
    }

    @ColorInt
    fun computePressedGlassFill(@ColorInt normalFill: Int, isDark: Boolean, isAccent: Boolean, isFunctional: Boolean): Int {
        val alpha = Color.alpha(normalFill)
        return when {
            isAccent -> {
                val shifted = adjustLuminosityAndKeepAlpha(normalFill, if (isDark) 0.08f else -0.07f)
                ColorUtils.setAlphaComponent(shifted, min(255, alpha + 18))
            }
            isDark -> {
                if (alpha < 0x80) {
                    val targetAlpha = if (isFunctional) min(255, alpha + 0x1C) else min(255, alpha + 0x22)
                    ColorUtils.setAlphaComponent(normalFill, targetAlpha)
                } else {
                    val brighter = adjustLuminosityAndKeepAlpha(normalFill, 0.09f)
                    ColorUtils.setAlphaComponent(brighter, min(255, alpha + 0x14))
                }
            }
            else -> {
                if (isFunctional) {
                    val deeper = adjustLuminosityAndKeepAlpha(normalFill, -0.06f)
                    ColorUtils.setAlphaComponent(deeper, min(255, alpha + 0x1E))
                } else {
                    blendTowards(normalFill, 0xE8D4DBE5.toInt(), 0.56f)
                }
            }
        }
    }

    @ColorInt
    private fun blendTowards(@ColorInt a: Int, @ColorInt b: Int, ratio: Float): Int {
        val inv = 1f - ratio
        val alpha = (Color.alpha(a) * inv + Color.alpha(b) * ratio).roundToInt().coerceIn(0, 255)
        val red = (Color.red(a) * inv + Color.red(b) * ratio).roundToInt().coerceIn(0, 255)
        val green = (Color.green(a) * inv + Color.green(b) * ratio).roundToInt().coerceIn(0, 255)
        val blue = (Color.blue(a) * inv + Color.blue(b) * ratio).roundToInt().coerceIn(0, 255)
        return Color.argb(alpha, red, green, blue)
    }
}

/**
 * Minimalist flat Liquid Glass keycap drawable:
 * - Clean uniform translucent glass fill (no 3D glossy bubble, no drop shadow)
 * - Cohesive sleek rounded corners (9dp)
 * - Whisper-thin flat hairline border (0.55dp) for crisp edge definition without 3D emboss
 * - Clean instant pressed-state opacity/tint shift
 */
class IosGlassKeyDrawable(
    private val density: Float,
    @ColorInt private val normalFill: Int,
    @ColorInt private val pressedFill: Int,
    private val isDarkSurface: Boolean,
    private val isPill: Boolean,
    private val isAccent: Boolean,
    private val isFunctional: Boolean,
    private val transparentWhenIdle: Boolean = false,
    private val cornerRadiusDp: Float = IosGlassFactory.KEY_CORNER_RADIUS_DP,
    private val opal: Boolean = false,
) : Drawable() {

    private var isPressed = false
    private var isEmpty = false
    private var drawableAlpha = 255
    /** Optional 0f..1f fluid press interpolation driven by KeyboardView; negative uses boolean isPressed. */
    var fluidPressFraction: Float = -1f
    private var lightX = .5f
    private var lightY = .28f
    private var numberRow = false

    fun setOpalKey(x: Float, y: Float, number: Boolean) {
        lightX = x.coerceIn(.08f, .92f)
        lightY = y.coerceIn(.08f, .92f)
        numberRow = number
    }

    private val strokeWidth = max(1f, 0.55f * density)

    private val keyRect = RectF()
    private val strokeRect = RectF()

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val shimmerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val shimmerMatrix = Matrix()
    private val shimmerShader = RadialGradient(
        0f, 0f, 1f,
        intArrayOf(
            when {
                isAccent -> 0x42FFFFFF
                isDarkSurface -> 0x36FFFFFF
                else -> 0x52FFFFFF
            },
            0x00FFFFFF
        ),
        floatArrayOf(0f, 1f),
        Shader.TileMode.CLAMP
    )
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = this@IosGlassKeyDrawable.strokeWidth
    }

    override fun isStateful(): Boolean = true

    override fun onStateChange(state: IntArray): Boolean {
        var pressed = false
        var empty = false
        for (s in state) {
            if (s == android.R.attr.state_pressed) pressed = true
            else if (s == android.R.attr.state_empty) empty = true
        }
        if (pressed != isPressed || empty != isEmpty) {
            isPressed = pressed
            isEmpty = empty
            invalidateSelf()
            return true
        }
        return false
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        if (w <= 0f || h <= 0f) return

        val pressT = if (fluidPressFraction >= 0f) fluidPressFraction.coerceIn(0f, 1f) else if (isPressed) 1f else 0f

        if (isEmpty) {
            if (pressT <= 0.01f) return
            drawEmptyPressedPill(canvas, b, pressT)
            return
        }

        if (transparentWhenIdle && pressT <= 0.01f) return

        keyRect.set(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat())
        val maxRadius = min(w, h) * 0.5f
        val radius = if (isPill) maxRadius else min(cornerRadiusDp * density, maxRadius)

        // 1. Clean flat translucent glass fill (smoothly blended during fluid release)
        val blendedFill = when {
            pressT <= 0f -> normalFill
            pressT >= 1f -> pressedFill
            else -> ColorUtils.blendARGB(normalFill, pressedFill, pressT)
        }
        fillPaint.color = applyDrawableAlpha(blendedFill)
        if (numberRow) fillPaint.alpha = (fillPaint.alpha * (.54f + .46f * pressT)).roundToInt()
        canvas.drawRoundRect(keyRect, radius, radius, fillPaint)

        // 1b. Subtle Liquid-Glass specular luminance bloom active ONLY while pressed/releasing
        //     (idle keys stay 100% flat & minimalist; tapped keys glow smoothly like real glass)
        if (pressT > 0.015f) {
            val glowStrength = pressT * pressT
            val shimmerRadius = max(w, h) * 0.85f
            shimmerMatrix.reset()
            shimmerMatrix.setScale(shimmerRadius, shimmerRadius)
            shimmerMatrix.postTranslate(keyRect.left + w * lightX, keyRect.top + h * lightY)
            shimmerShader.setLocalMatrix(shimmerMatrix)
            shimmerPaint.shader = shimmerShader
            shimmerPaint.alpha = (drawableAlpha * glowStrength).roundToInt().coerceIn(0, 255)
            canvas.drawRoundRect(keyRect, radius, radius, shimmerPaint)
        }

        if (opal) return
        // 2. Whisper-thin minimalist flat glass hairline (gently brightens during glass pulse)
        val halfStroke = strokeWidth * 0.5f
        strokeRect.set(
            keyRect.left + halfStroke,
            keyRect.top + halfStroke,
            keyRect.right - halfStroke,
            keyRect.bottom - halfStroke
        )
        val strokeRadius = max(0f, radius - halfStroke)
        val idleRimColor = when {
            isAccent -> 0x24FFFFFF
            isDarkSurface && isFunctional -> 0x0EFFFFFF
            isDarkSurface -> 0x14FFFFFF
            isFunctional -> 0x10000000
            else -> 0x12000000
        }
        val pressedRimColor = when {
            isAccent -> 0x38FFFFFF
            isDarkSurface && isFunctional -> 0x28FFFFFF
            isDarkSurface -> 0x34FFFFFF
            isFunctional -> 0x22000000
            else -> 0x20000000
        }
        val rimColor = when {
            pressT <= 0f -> idleRimColor
            pressT >= 1f -> pressedRimColor
            else -> ColorUtils.blendARGB(idleRimColor, pressedRimColor, pressT)
        }
        rimPaint.color = applyDrawableAlpha(rimColor)
        canvas.drawRoundRect(strokeRect, strokeRadius, strokeRadius, rimPaint)
    }

    private fun drawEmptyPressedPill(canvas: Canvas, b: Rect, pressT: Float) {
        val inset = 2f * density
        keyRect.set(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset)
        if (keyRect.width() <= 0f || keyRect.height() <= 0f) return
        val radius = min(cornerRadiusDp * density, min(keyRect.width(), keyRect.height()) * 0.5f)
        val base = if (isDarkSurface) 0x28FFFFFF else 0x72FFFFFF
        val scaledAlpha = (Color.alpha(base) * pressT).roundToInt().coerceIn(0, 255)
        fillPaint.color = applyDrawableAlpha(ColorUtils.setAlphaComponent(base, scaledAlpha))
        canvas.drawRoundRect(keyRect, radius, radius, fillPaint)
    }

    @ColorInt
    private fun applyDrawableAlpha(@ColorInt color: Int): Int {
        if (drawableAlpha >= 255) return color
        val a = (Color.alpha(color) * drawableAlpha) / 255
        return ColorUtils.setAlphaComponent(color, a)
    }

    override fun getPadding(padding: Rect): Boolean {
        padding.set(0, 0, 0, 0)
        return false
    }

    override fun setAlpha(alpha: Int) {
        if (drawableAlpha != alpha) {
            drawableAlpha = alpha
            invalidateSelf()
        }
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        // Deliberately ignore legacy PorterDuff color filters from non-glass codepaths
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * Unified curved-top frosted Liquid Glass sheet drawable for `main_keyboard_frame`.
 * Clean flat translucent surface with 26dp rounded top-left & top-right corners (20dp floating)
 * and a single crisp 0.65dp minimalist hairline border along the top curve.
 */
class IosGlassSurfaceDrawable(
    private val density: Float,
    @ColorInt val baseBackgroundColor: Int,
    val opal: Boolean = false,
    private val isDarkSurface: Boolean,
    initialBlurActive: Boolean = false,
    isFloating: Boolean = false,
) : Drawable() {

    internal val surfaceColor: Int get() = IosGlassFactory.computeSurfaceColor(baseBackgroundColor, blurActive && !isFloating, opal)

    var blurActive: Boolean = initialBlurActive
        set(value) {
            if (field != value) {
                field = value
                invalidateSelf()
            }
        }

    var isFloating: Boolean = isFloating
        set(value) {
            if (field != value) {
                field = value
                cachedPathBounds.setEmpty()
                invalidateSelf()
            }
        }

    private val hairlinePx = max(1f, 0.65f * density)
    private val topRadiusPx: Float
        get() = (if (isFloating) IosGlassFactory.FLOATING_KEYBOARD_CORNER_RADIUS_DP else IosGlassFactory.SHEET_TOP_CORNER_RADIUS_DP) * density
    private val bottomRadiusPx: Float
        get() = if (isFloating) IosGlassFactory.FLOATING_KEYBOARD_CORNER_RADIUS_DP * density else 0f

    private val rect = RectF()
    private val strokeRect = RectF()
    private val fillPath = Path()
    private val rimPath = Path()
    private val cachedPathBounds = Rect()

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = hairlinePx
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return

        ensurePaths(b)

        // 1. Clean uniform frosted translucent fill
        fillPaint.color = surfaceColor
        canvas.drawPath(fillPath, fillPaint)

        if (opal) return
        rimPaint.color = if (isDarkSurface) 0x20FFFFFF else 0x16000000
        canvas.drawPath(rimPath, rimPaint)
    }

    private fun ensurePaths(b: Rect) {
        if (cachedPathBounds == b) return
        cachedPathBounds.set(b)

        val topR = min(topRadiusPx, min(b.width(), b.height()) * 0.5f)
        val botR = min(bottomRadiusPx, min(b.width(), b.height()) * 0.5f)
        val radii = floatArrayOf(topR, topR, topR, topR, botR, botR, botR, botR)

        rect.set(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat())
        fillPath.reset()
        fillPath.addRoundRect(rect, radii, Path.Direction.CW)
        if (opal) return

        val half = hairlinePx * 0.5f
        val strokeTopR = max(0f, topR - half)
        val strokeBotR = max(0f, botR - half)
        rimPath.reset()
        if (isFloating) {
            val strokeRadii = floatArrayOf(
                strokeTopR, strokeTopR, strokeTopR, strokeTopR,
                strokeBotR, strokeBotR, strokeBotR, strokeBotR
            )
            strokeRect.set(
                rect.left + half,
                rect.top + half,
                rect.right - half,
                rect.bottom - half
            )
            rimPath.addRoundRect(strokeRect, strokeRadii, Path.Direction.CW)
        } else {
            // Docked mode: trace ONLY the curved top edge (no vertical border lines down left/right edges)
            val leftX = rect.left + half
            val topY = rect.top + half
            val rightX = rect.right - half
            val arcD = strokeTopR * 2f
            rimPath.moveTo(leftX, topY + strokeTopR)
            if (strokeTopR > 0f) {
                strokeRect.set(leftX, topY, leftX + arcD, topY + arcD)
                rimPath.arcTo(strokeRect, 180f, 90f, false)
            }
            rimPath.lineTo(rightX - strokeTopR, topY)
            if (strokeTopR > 0f) {
                strokeRect.set(rightX - arcD, topY, rightX, topY + arcD)
                rimPath.arcTo(strokeRect, 270f, 90f, false)
            }
        }
    }

    override fun getOutline(outline: Outline) {
        val b = bounds
        if (b.isEmpty) {
            outline.setEmpty()
            return
        }
        val topR = min(topRadiusPx, min(b.width(), b.height()) * 0.5f)
        if (isFloating) {
            outline.setRoundRect(b, topR)
        } else {
            outline.setRoundRect(b.left, b.top, b.right, b.bottom + topR.roundToInt(), topR)
        }
    }

    override fun setAlpha(alpha: Int) {
        fillPaint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        // Deliberately ignored
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * Clean, flat minimalist frosted glass pill for key press previews & popup text.
 */
class IosGlassPreviewDrawable(
    private val opal: Boolean,
    private val density: Float,
    @ColorInt private val fillColor: Int,
    private val isDarkSurface: Boolean,
) : Drawable() {

    private val strokeWidth = max(1f, 0.6f * density)
    private val cornerRadius = IosGlassFactory.PREVIEW_CORNER_RADIUS_DP * density
    private val padH = (8f * density).roundToInt()
    private val padV = (4f * density).roundToInt()

    private val rect = RectF()
    private val strokeRect = RectF()

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = fillColor
    }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = this@IosGlassPreviewDrawable.strokeWidth
        color = if (isDarkSurface) 0x24FFFFFF else 0x1A000000
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return

        rect.set(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat())
        val radius = min(cornerRadius, min(rect.width(), rect.height()) * 0.5f)
        canvas.drawRoundRect(rect, radius, radius, fillPaint)

        if (opal) return
        val halfStroke = strokeWidth * 0.5f
        strokeRect.set(rect.left + halfStroke, rect.top + halfStroke, rect.right - halfStroke, rect.bottom - halfStroke)
        canvas.drawRoundRect(strokeRect, max(0f, radius - halfStroke), max(0f, radius - halfStroke), rimPaint)
    }

    override fun getIntrinsicWidth(): Int = (48f * density).roundToInt()

    override fun getIntrinsicHeight(): Int = (44f * density).roundToInt()

    override fun getPadding(padding: Rect): Boolean {
        padding.set(padH, padV, padH, padV)
        return true
    }

    override fun setAlpha(alpha: Int) {
        fillPaint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        // Deliberately ignored
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * Clean flat frosted glass container for long-press PopupKeysKeyboardView & MoreSuggestionsView.
 */
class IosGlassPopupPanelDrawable(
    private val opal: Boolean,
    private val density: Float,
    @ColorInt private val fillColor: Int,
    private val isDarkSurface: Boolean,
) : Drawable() {

    private val strokeWidth = max(1f, 0.6f * density)
    private val cornerRadius = IosGlassFactory.POPUP_PANEL_CORNER_RADIUS_DP * density
    private val pad = (6f * density).roundToInt()

    private val rect = RectF()
    private val strokeRect = RectF()

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = fillColor
    }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = this@IosGlassPopupPanelDrawable.strokeWidth
        color = if (isDarkSurface) 0x22FFFFFF else 0x1A000000
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return

        rect.set(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat())
        val radius = min(cornerRadius, min(rect.width(), rect.height()) * 0.5f)
        canvas.drawRoundRect(rect, radius, radius, fillPaint)

        if (opal) return
        val halfStroke = strokeWidth * 0.5f
        strokeRect.set(rect.left + halfStroke, rect.top + halfStroke, rect.right - halfStroke, rect.bottom - halfStroke)
        canvas.drawRoundRect(strokeRect, max(0f, radius - halfStroke), max(0f, radius - halfStroke), rimPaint)
    }

    override fun getPadding(padding: Rect): Boolean {
        padding.set(pad, pad, pad, pad)
        return true
    }

    override fun setAlpha(alpha: Int) {
        fillPaint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        // Deliberately ignored
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * Clean minimal pill hover/pressed/active background for SuggestionStripView chips,
 * toolbar icons, and expand button — keeps full view touch targets while giving airy visual padding.
 */
class IosGlassChipDrawable(
    private val density: Float,
    private val isDarkSurface: Boolean,
    @ColorInt private val accentColor: Int,
    private val style: Style,
    private val opal: Boolean,
    horizontalInsetDp: Float = 3f,
    verticalInsetDp: Float = 5f,
) : Drawable() {

    enum class Style {
        TRANSPARENT_IDLE,
        FROSTED_PILL,
        ACCENT_PILL,
    }

    private var isPressed = false
    private val insetH = horizontalInsetDp * density
    private val insetV = verticalInsetDp * density
    private val strokeWidth = max(1f, 0.55f * density)

    private val pillRect = RectF()
    private val strokeRect = RectF()
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = this@IosGlassChipDrawable.strokeWidth
    }

    override fun isStateful(): Boolean = true

    override fun onStateChange(state: IntArray): Boolean {
        val pressed = state.contains(android.R.attr.state_pressed)
        if (pressed != isPressed) {
            isPressed = pressed
            invalidateSelf()
            return true
        }
        return false
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val left = b.left + insetH
        val top = b.top + insetV
        val right = b.right - insetH
        val bottom = b.bottom - insetV
        if (right <= left || bottom <= top) return

        val fillColor: Int
        val rimColor: Int
        when (style) {
            Style.TRANSPARENT_IDLE -> {
                if (!isPressed) return
                fillColor = if (isDarkSurface) 0x22FFFFFF else 0x70FFFFFF
                rimColor = if (isDarkSurface) 0x16FFFFFF else 0x12000000
            }
            Style.FROSTED_PILL -> {
                fillColor = if (opal && isDarkSurface) {
                    if (isPressed) 0x98202020.toInt() else 0x72303030
                } else if (isDarkSurface) {
                    if (isPressed) 0x32FFFFFF else 0x1AFFFFFF
                } else {
                    if (isPressed) 0xBCFFFFFF.toInt() else 0x80FFFFFF.toInt()
                }
                rimColor = if (isDarkSurface) 0x18FFFFFF else 0x12000000
            }
            Style.ACCENT_PILL -> {
                val fillAlpha = if (isDarkSurface) {
                    if (isPressed) 0x4E else 0x34
                } else {
                    if (isPressed) 0x38 else 0x22
                }
                val rimAlpha = if (isDarkSurface) 0x58 else 0x40
                fillColor = ColorUtils.setAlphaComponent(accentColor, fillAlpha)
                rimColor = ColorUtils.setAlphaComponent(accentColor, rimAlpha)
            }
        }

        pillRect.set(left, top, right, bottom)
        val radius = min(pillRect.width(), pillRect.height()) * 0.5f
        fillPaint.color = fillColor
        canvas.drawRoundRect(pillRect, radius, radius, fillPaint)
        if (opal) return

        val half = strokeWidth * 0.5f
        strokeRect.set(pillRect.left + half, pillRect.top + half, pillRect.right - half, pillRect.bottom - half)
        rimPaint.color = rimColor
        canvas.drawRoundRect(strokeRect, max(0f, radius - half), max(0f, radius - half), rimPaint)
    }

    override fun getPadding(padding: Rect): Boolean {
        padding.set(0, 0, 0, 0)
        return false
    }

    override fun setAlpha(alpha: Int) {
        fillPaint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        // Deliberately ignored
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * GradientDrawable-backed window background used alongside Android 12+ Window#setBackgroundBlurRadius
 * so AOSP DecorView / BackgroundBlurDrawable mimics the exact keyboard bounds and 26dp top-rounded corners
 * without introducing DecorView content padding or blurring the host app above.
 */
class IosGlassWindowBackgroundDrawable : GradientDrawable() {
    private val glassRect = Rect()
    private var topCornerRadiusPx = 0f
    private var bottomCornerRadiusPx = 0f
    private val clipPath = Path()
    private val rectF = RectF()
    private val backingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x01FFFFFF
    }

    init {
        shape = RECTANGLE
        setColor(0x01FFFFFF)
    }

    fun updateGlassRegion(
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        topCornerRadiusPx: Float,
        bottomCornerRadiusPx: Float,
    ): Boolean {
        val changed = glassRect.left != left || glassRect.top != top
            || glassRect.right != right || glassRect.bottom != bottom
            || this.topCornerRadiusPx != topCornerRadiusPx
            || this.bottomCornerRadiusPx != bottomCornerRadiusPx
        if (changed) {
            glassRect.set(left, top, right, bottom)
            this.topCornerRadiusPx = topCornerRadiusPx
            this.bottomCornerRadiusPx = bottomCornerRadiusPx
            // Set single uniform cornerRadius so AOSP DecorView.getCornerRadius() always reads topCornerRadiusPx
            cornerRadius = topCornerRadiusPx
            val radii = floatArrayOf(
                topCornerRadiusPx, topCornerRadiusPx,
                topCornerRadiusPx, topCornerRadiusPx,
                bottomCornerRadiusPx, bottomCornerRadiusPx,
                bottomCornerRadiusPx, bottomCornerRadiusPx
            )
            rectF.set(glassRect)
            clipPath.reset()
            if (!glassRect.isEmpty) {
                clipPath.addRoundRect(rectF, radii, Path.Direction.CW)
            }
            invalidateSelf()
        }
        return changed
    }

    override fun draw(canvas: Canvas) {
        if (glassRect.isEmpty) return
        canvas.drawPath(clipPath, backingPaint)
    }

    override fun getOutline(outline: Outline) {
        if (glassRect.isEmpty) {
            outline.setEmpty()
            return
        }
        val topR = min(topCornerRadiusPx, min(glassRect.width(), glassRect.height()) * 0.5f)
        if (bottomCornerRadiusPx > 0f) {
            outline.setRoundRect(glassRect, topR)
        } else {
            outline.setRoundRect(
                glassRect.left,
                glassRect.top,
                glassRect.right,
                glassRect.bottom + topR.roundToInt(),
                topR
            )
        }
    }

    override fun getPadding(padding: Rect): Boolean {
        padding.set(0, 0, 0, 0)
        return false
    }
}

/**
 * Coordinates Android 12+ IME window background blur for both glass styles
 * and falls back gracefully to a more opaque surface whenever cross-window blur
 * is unsupported or dynamically disabled by the OS (e.g. Battery Saver).
 */
class IosGlassWindowBlurController {
    private var attachedWindow: Window? = null
    private var trackedRoot: View? = null
    private var trackedFrame: View? = null
    private var isFloating = false
    private var isBlurActive = false

    private var navigationTint: View? = null
    val drawsNavigationTint: Boolean get() = navigationTint != null
    private val windowBackgroundDrawable = IosGlassWindowBackgroundDrawable()
    private val frameLocation = IntArray(2)
    private val decorLocation = IntArray(2)

    private val layoutListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        syncBlurBounds()
    }

    private var blurStateListener: Consumer<Boolean>? = null

    fun apply(window: Window?, rootView: View?, enableGlass: Boolean, floating: Boolean, tintNavigation: Boolean = false) {
        val frame = rootView?.findViewById<View>(R.id.main_keyboard_frame)
        // Android blurs the window, not a child view. Never request it on a full-screen window.
        if (window == null || !enableGlass || floating || frame == null ||
            window.attributes.height != ViewGroup.LayoutParams.WRAP_CONTENT ||
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            clear()
            isFloating = floating
            updateSurfaceBlurFlag(frame, false)
            return
        }

        if (attachedWindow !== window) {
            clear()
            attachedWindow = window
        }
        isFloating = false
        if (trackedRoot !== rootView) {
            trackedRoot?.removeOnLayoutChangeListener(layoutListener)
            trackedRoot = rootView
            rootView.addOnLayoutChangeListener(layoutListener)
        }
        if (trackedFrame !== frame) {
            updateSurfaceBlurFlag(trackedFrame, false)
            trackedFrame?.removeOnLayoutChangeListener(layoutListener)
            trackedFrame = frame
            frame.addOnLayoutChangeListener(layoutListener)
        }
        val decor = window.decorView
        if (tintNavigation && decor is FrameLayout) {
            if (navigationTint == null) {
                val tint = View(decor.context)
                tint.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                decor.addView(tint, 0, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, Gravity.BOTTOM))
                navigationTint = tint
                decor.addOnLayoutChangeListener(layoutListener)
            }
        } else removeNavigationTint()
        applyApi31(window)
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun applyApi31(window: Window) {
        val wm = window.windowManager
        if (blurStateListener == null) {
            val listener = object : Consumer<Boolean> {
                override fun accept(enabled: Boolean) {
                    window.decorView.post {
                        // A queued callback can outlive a style change or a new IME window.
                        if (blurStateListener === this && attachedWindow === window && enabled != isBlurActive) {
                            updateWindowBlurStateApi31(window, enabled)
                        }
                    }
                }
            }
            blurStateListener = listener
            runCatching { wm.addCrossWindowBlurEnabledListener(listener) }
                .onFailure { blurStateListener = null }
        }
        val enabled = blurStateListener != null && runCatching { wm.isCrossWindowBlurEnabled }.getOrDefault(false)
        updateWindowBlurStateApi31(window, enabled)
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun updateWindowBlurStateApi31(window: Window, enabled: Boolean) {
        val frame = trackedFrame ?: return
        val wrapped = window.attributes.height == ViewGroup.LayoutParams.WRAP_CONTENT
        isBlurActive = enabled && wrapped && runCatching {
            val radius = if ((frame.background as? IosGlassSurfaceDrawable)?.opal == true) {
                (20f * frame.resources.displayMetrics.density).roundToInt().coerceIn(20, 80)
            } else IosGlassFactory.WINDOW_BLUR_RADIUS_PX
            window.setFormat(PixelFormat.TRANSLUCENT)
            window.setBackgroundDrawable(windowBackgroundDrawable)
            window.setBackgroundBlurRadius(radius)
        }.isSuccess
        if (!isBlurActive) disableBlur(window)
        IosGlassFactory.isWindowBlurActive = isBlurActive
        syncBlurBounds()
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun disableBlur(window: Window) {
        runCatching { window.setBackgroundBlurRadius(0) }
        runCatching { window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT)) }
    }

    private fun removeNavigationTint() {
        val tint = navigationTint ?: return
        val decor = tint.parent as? ViewGroup
        decor?.removeOnLayoutChangeListener(layoutListener)
        decor?.removeView(tint)
        navigationTint = null
    }

    fun syncBlurBounds() {
        val window = attachedWindow ?: return
        val frame = trackedFrame ?: return
        updateSurfaceBlurFlag(frame, isBlurActive)
        if (!isBlurActive && navigationTint == null) return

        val decor = window.decorView
        if (decor.width <= 0 || decor.height <= 0 || frame.width <= 0 || frame.height <= 0) return

        decor.getLocationInWindow(decorLocation)
        frame.getLocationInWindow(frameLocation)

        // The system navigation buttons live outside main_keyboard_frame. Extend its tint
        // only over the uncovered strip so the translucent layers never stack.
        navigationTint?.let { tint ->
            val sheet = frame.background as? IosGlassSurfaceDrawable
            val color = if (sheet?.opal == true) sheet.surfaceColor else Color.TRANSPARENT
            if ((tint.background as? ColorDrawable)?.color != color) tint.setBackgroundColor(color)
            val frameBottom = frameLocation[1] - decorLocation[1] + frame.height
            val gap = (decor.height - decor.paddingBottom - frameBottom).coerceIn(0, decor.height)
            // The panel may change height during decor layout. Commit the bounds in this
            // pass as a nested requestLayout can be deferred or dropped by the IME window.
            tint.layoutParams.height = gap
            val bottom = decor.height - decor.paddingBottom
            tint.layout(decor.paddingLeft, bottom - gap, decor.width - decor.paddingRight, bottom)
        }
        if (!isBlurActive) return

        val density = frame.resources.displayMetrics.density
        val left = if (isFloating) (frameLocation[0] - decorLocation[0]).coerceIn(0, decor.width) else 0
        val top = (frameLocation[1] - decorLocation[1]).coerceIn(0, decor.height)
        val right = if (isFloating) (left + frame.width).coerceIn(left, decor.width) else decor.width
        val bottom = if (isFloating) {
            (top + frame.height).coerceIn(top, decor.height)
        } else {
            decor.height
        }
        val topCornerRadius = (if (isFloating) IosGlassFactory.FLOATING_KEYBOARD_CORNER_RADIUS_DP
            else IosGlassFactory.SHEET_TOP_CORNER_RADIUS_DP) * density
        val bottomCornerRadius = if (isFloating) IosGlassFactory.FLOATING_KEYBOARD_CORNER_RADIUS_DP * density else 0f

        windowBackgroundDrawable.updateGlassRegion(left, top, right, bottom, topCornerRadius, bottomCornerRadius)

        var bg: Drawable? = decor.background
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            while (bg is DrawableWrapper) {
                bg = bg.drawable
            }
        }
        if (bg is LayerDrawable && bg.numberOfLayers >= 2 &&
            bg.getDrawable(bg.numberOfLayers - 1) === windowBackgroundDrawable
        ) {
            val layerBounds = bg.bounds
            val baseLeft = if (!layerBounds.isEmpty) layerBounds.left else 0
            val baseTop = if (!layerBounds.isEmpty) layerBounds.top else 0
            val baseRight = if (!layerBounds.isEmpty) layerBounds.right else decor.width
            val baseBottom = if (!layerBounds.isEmpty) layerBounds.bottom else decor.height
            val insetLeft = (left - baseLeft).coerceAtLeast(0)
            val insetTop = (top - baseTop).coerceAtLeast(0)
            val insetRight = (baseRight - right).coerceAtLeast(0)
            val insetBottom = (baseBottom - bottom).coerceAtLeast(0)
            bg.setLayerInset(0, insetLeft, insetTop, insetRight, insetBottom)
            bg.invalidateSelf()
        }
    }

    fun clear() {
        removeNavigationTint()
        val window = attachedWindow
        attachedWindow = null
        detachListener(window)
        isBlurActive = false
        IosGlassFactory.isWindowBlurActive = false
        updateSurfaceBlurFlag(trackedFrame, false)
        trackedRoot?.removeOnLayoutChangeListener(layoutListener)
        trackedRoot = null
        trackedFrame?.removeOnLayoutChangeListener(layoutListener)
        trackedFrame = null
        if (window != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) disableBlur(window)
    }

    private fun detachListener(window: Window?) {
        val listener = blurStateListener ?: return
        blurStateListener = null
        if (window != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { window.windowManager.removeCrossWindowBlurEnabledListener(listener) }
        }
    }

    private fun updateSurfaceBlurFlag(frame: View?, active: Boolean) {
        val bg = frame?.background
        if (bg is IosGlassSurfaceDrawable) {
            bg.blurActive = active
            bg.isFloating = isFloating
        }
    }
}
