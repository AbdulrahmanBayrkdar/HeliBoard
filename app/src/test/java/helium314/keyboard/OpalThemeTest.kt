// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.CompletionInfo
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.edit
import androidx.core.graphics.ColorUtils
import helium314.keyboard.keyboard.KeyboardElement
import helium314.keyboard.keyboard.KeyboardLayoutSet
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.KeyboardTheme
import helium314.keyboard.keyboard.internal.IosGlassFactory
import helium314.keyboard.keyboard.internal.IosGlassKeyDrawable
import helium314.keyboard.keyboard.internal.IosGlassSurfaceDrawable
import helium314.keyboard.keyboard.internal.IosGlassWindowBlurController
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.RichInputMethodSubtype
import helium314.keyboard.latin.checkVersionUpgrade
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.suggestions.SuggestedWords
import helium314.keyboard.latin.suggestions.SuggestionStripView
import helium314.keyboard.latin.utils.SubtypeSettings
import helium314.keyboard.latin.utils.prefs
import helium314.keyboard.settings.SettingsActivity
import java.io.File
import java.util.Locale
import java.util.function.Consumer
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.mockito.ArgumentCaptor
import org.mockito.Mockito
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [ShadowInputMethodService::class, ShadowLooper::class])
class OpalThemeTest {
    private val context = Robolectric.setupService(LatinIME::class.java)
    private val prefs = context.prefs()

    @AfterTest fun reset() {
        SettingsActivity.forceNight = null
        prefs.edit {
            remove(Settings.PREF_THEME_STYLE)
            remove(Settings.PREF_THEME_COLORS)
            remove(Settings.PREF_THEME_COLORS_NIGHT)
        }
    }

    @Test fun upgradeKeepsCustomColorsAndAllowsSwitchingBack() {
        prefs.edit {
            putInt(Settings.PREF_VERSION_CODE, 4301)
            putString(Settings.PREF_THEME_STYLE, KeyboardTheme.STYLE_IOS_GLASS)
            putString(Settings.PREF_THEME_COLORS, KeyboardTheme.THEME_IOS_GLASS_LIGHT)
            putString(Settings.PREF_THEME_COLORS_NIGHT, KeyboardTheme.THEME_FOREST)
        }
        checkVersionUpgrade(context)
        assertEquals(KeyboardTheme.THEME_ID_OPAL, KeyboardTheme.getKeyboardTheme(context).themeId)
        assertEquals(KeyboardTheme.THEME_FOREST, prefs.getString(Settings.PREF_THEME_COLORS_NIGHT, null))
        assertEquals(KeyboardTheme.THEME_OPAL_LIGHT, KeyboardTheme.defaultPalette(prefs, false))
        prefs.edit { putString(Settings.PREF_THEME_STYLE, KeyboardTheme.STYLE_IOS_GLASS) }
        checkVersionUpgrade(context)
        assertEquals(KeyboardTheme.THEME_ID_IOS_GLASS, KeyboardTheme.getKeyboardTheme(context).themeId)
        assertEquals(KeyboardTheme.THEME_IOS_GLASS_LIGHT, KeyboardTheme.defaultPalette(prefs, false))
    }

    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    @Test fun germanKeyboardDay() = renderGermanKeyboard(false)

    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    @Test fun germanKeyboardNight() = renderGermanKeyboard(true)

    private fun renderGermanKeyboard(night: Boolean) {
        SettingsActivity.forceNight = night
        Settings.getInstance().loadSettings(context, Locale.GERMANY, Settings.getValues().mInputAttributes)
        val switcher = KeyboardSwitcher.getInstance()
        val root = switcher.onCreateInputView(context, false)
        switcher.reloadMainKeyboard()
        switcher.setBackgroundGatheringIndicator(false, false, false)
        val keyboardView = checkNotNull(switcher.mainKeyboardView)
        val id = checkNotNull(switcher.keyboard).mId
        val german = SubtypeSettings.getResourceSubtypesForLocale(Locale.GERMANY).first()
        val layout = KeyboardLayoutSet.Builder(keyboardView.context, null, Settings.getValues())
            .setKeyboardGeometry(id.width, id.height)
            .setSubtype(RichInputMethodSubtype.get(german))
            .build()
        keyboardView.setKeyboard(layout.getKeyboard(KeyboardElement.ALPHABET))
        val strip = root.findViewById<SuggestionStripView>(R.id.suggestion_strip_view)
        root.findViewById<View>(R.id.strip_container).visibility = View.VISIBLE
        strip.visibility = View.VISIBLE
        strip.setToolbarVisibility(false, false)
        val frame = root.findViewById<View>(R.id.main_keyboard_frame)
        val colors = Settings.getValues().mColors
        colors.setBackground(frame, ColorType.MAIN_BACKGROUND)
        val width = checkNotNull(switcher.keyboard).mId.width
        fun layoutFrame() {
            frame.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            frame.layout(0, 0, width, frame.measuredHeight)
        }
        // Suggestions are ellipsized against the measured width of the strip.
        layoutFrame()
        strip.setSuggestions(SuggestedWords.getFromApplicationSpecifiedCompletions(arrayOf(
            CompletionInfo(0L, 0, "da"), CompletionInfo(1L, 1, "zurück"), CompletionInfo(2L, 2, "fertig")
        )), false)
        layoutFrame()
        val labels = arrayListOf<View>()
        strip.findViewsWithText(labels, "zurück", View.FIND_VIEWS_WITH_TEXT)
        assertTrue(labels.isNotEmpty())
        val tv = labels.first() as TextView
        assertTrue(tv.width > 0 && tv.baseline in 1 until tv.height)
        assertTrue(frame.height > strip.height)
        val suggestions = root.findViewById<ViewGroup>(R.id.suggestions_strip)
        val bitmap = Bitmap.createBitmap(width, frame.height, Bitmap.Config.ARGB_8888)
        // Detached single-line TextViews center their text during pre-draw.
        frame.viewTreeObserver.dispatchOnPreDraw()
        strip.viewTreeObserver.dispatchOnPreDraw()
        for (i in 0 until suggestions.childCount) {
            suggestions.getChildAt(i).viewTreeObserver.dispatchOnPreDraw()
        }
        val canvas = Canvas(bitmap)
        val sheet = frame.background as IosGlassSurfaceDrawable
        val mode = if (night) "dark" else "light"
        fun save(name: String) {
            val file = File("build/reports/opal", "opal-$mode-$name.png")
            checkNotNull(file.parentFile).mkdirs()
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        sheet.blurActive = false
        frame.draw(canvas)
        save("fallback")
        // Robolectric has no compositor. Supply two already diffuse backdrops to the same frame.
        sheet.blurActive = true
        fun renderBackdrop(name: String, vararg stops: Int): Int {
            val paint = Paint().apply {
                shader = LinearGradient(0f, frame.height.toFloat(), width.toFloat(), 0f,
                    stops, null, Shader.TileMode.CLAMP)
            }
            canvas.drawPaint(paint)
            frame.draw(canvas)
            save(name)
            return bitmap.getPixel(width / 2, frame.height / 2)
        }
        val warm = renderBackdrop("warm", 0xFFE59B73.toInt(), 0xFFFAAC74.toInt(), 0xFFED6976.toInt(), 0xFF994363.toInt())
        val cool = renderBackdrop("cool", 0xFF174E80.toInt(), 0xFF2FBEB6.toInt(), 0xFF53A9D1.toInt(), 0xFF5058AC.toInt())
        assertNotEquals(warm, cool)
        if (night) {
            // Simulate the low-light case where opaque function keys used to look black.
            val dusk = intArrayOf(0xFFAC4B33.toInt(), 0xFF503B68.toInt(), 0xFF171632.toInt(), 0xFF0F1022.toInt())
            val backdrop = Paint().apply {
                shader = LinearGradient(0f, 0f, width * .35f, frame.height.toFloat(),
                    dusk, null, Shader.TileMode.CLAMP)
            }
            canvas.drawPaint(backdrop)
            frame.draw(canvas)
            save("dusk")
        }
        assertTrue(frame.clipToOutline)
        assertTrue(suggestions.width > width / 2, "suggestions ${suggestions.width}, strip ${strip.width}, keyboard $width")
        val capsule = checkNotNull(suggestions.background)
        val clipboard = View(context)
        colors.setBackground(clipboard, ColorType.CLIPBOARD_SUGGESTION_BACKGROUND)
        strip.setExternalSuggestionView(clipboard, false)
        assertTrue(clipboard.background == null && suggestions.background === capsule)
        strip.setToolbarVisibility(true, false)
        assertEquals(View.GONE, suggestions.visibility)
        assertEquals(View.VISIBLE, root.findViewById<View>(R.id.toolbar_container).visibility)
    }

    @Test fun opalTintContinuesBelowDifferentPanelHeights() {
        val window = Mockito.mock(Window::class.java)
        val wm = Mockito.mock(WindowManager::class.java)
        val attrs = WindowManager.LayoutParams().apply { height = ViewGroup.LayoutParams.WRAP_CONTENT }
        val decor = FrameLayout(context)
        Mockito.`when`(window.windowManager).thenReturn(wm)
        Mockito.`when`(window.attributes).thenReturn(attrs)
        Mockito.`when`(window.decorView).thenReturn(decor)
        Mockito.`when`(wm.isCrossWindowBlurEnabled).thenReturn(true)
        val sheet = IosGlassFactory.createSurfaceDrawable(KeyboardTheme.getColorsForCurrentTheme(context), 1f)
        val frame = View(context).apply {
            id = R.id.main_keyboard_frame
            background = sheet
        }
        decor.addView(frame, 300, 180)
        val controller = IosGlassWindowBlurController()
        try {
            controller.apply(window, frame, enableGlass = true, floating = false, tintNavigation = true)
            for ((height, gap) in listOf(180 to 42, 240 to 42, 210 to 28, 180 to 0)) {
                frame.layoutParams = FrameLayout.LayoutParams(300, height)
                repeat(2) {
                    decor.measure(View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(height + gap, View.MeasureSpec.EXACTLY))
                    decor.layout(0, 0, 300, height + gap)
                }
                val bitmap = Bitmap.createBitmap(300, height + gap, Bitmap.Config.ARGB_8888)
                decor.draw(Canvas(bitmap))
                val center = bitmap.getPixel(150, 100)
                assertTrue(Color.alpha(center) in 1..160)
                for (y in 0 until bitmap.height) assertEquals(center, bitmap.getPixel(150, y), "row $y, panel=$height, gap=$gap, tint=${decor.getChildAt(0).top}..${decor.getChildAt(0).bottom}")
            }
        } finally {
            controller.clear()
        }
        assertEquals(1, decor.childCount)
    }

    @Test fun systemBlurFollowsWindowStateAndIgnoresDetachedCallbacks() {
        val window = Mockito.mock(Window::class.java)
        val wm = Mockito.mock(WindowManager::class.java)
        val attributes = WindowManager.LayoutParams().apply { height = ViewGroup.LayoutParams.WRAP_CONTENT }
        val pending = ArrayDeque<Runnable>()
        val decor = object : View(context) {
            override fun post(action: Runnable): Boolean = pending.add(action)
        }
        Mockito.`when`(window.windowManager).thenReturn(wm)
        Mockito.`when`(window.attributes).thenReturn(attributes)
        Mockito.`when`(window.decorView).thenReturn(decor)
        Mockito.`when`(wm.isCrossWindowBlurEnabled).thenReturn(true)
        val sheet = IosGlassFactory.createSurfaceDrawable(KeyboardTheme.getColorsForCurrentTheme(context), 1f)
        val frame = View(context).apply {
            id = R.id.main_keyboard_frame
            background = sheet
        }
        val controller = IosGlassWindowBlurController()
        try {
            controller.apply(window, frame, enableGlass = true, floating = false)
            assertTrue(sheet.blurActive)
            val listener = ArgumentCaptor.captor<Consumer<Boolean>>()
            Mockito.verify(wm).addCrossWindowBlurEnabledListener(listener.capture())
            listener.value.accept(false)
            pending.removeFirst().run()
            assertTrue(!sheet.blurActive)
            Mockito.verify(window).setBackgroundBlurRadius(0)
            listener.value.accept(true)
            pending.removeFirst().run()
            assertTrue(sheet.blurActive)
            listener.value.accept(true)
            attributes.height = ViewGroup.LayoutParams.MATCH_PARENT
            controller.apply(window, frame, enableGlass = true, floating = false)
            Mockito.verify(wm).removeCrossWindowBlurEnabledListener(listener.value)
            pending.removeFirst().run()
            assertTrue(!sheet.blurActive && !IosGlassFactory.isWindowBlurActive)
        } finally {
            controller.clear()
        }
    }

    @Test fun systemBlurLetsTheBackdropThroughAndKeepsKeysReadable() {
        for (night in listOf(false, true)) {
            SettingsActivity.forceNight = night
            val colors = KeyboardTheme.getColorsForCurrentTheme(context)
            val sheet = IosGlassFactory.createSurfaceDrawable(colors, 1f, blurActive = true)
            val bitmap = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            sheet.setBounds(0, 0, 100, 100)
            fun render(background: Int, key: IosGlassKeyDrawable? = null): Int {
                bitmap.eraseColor(background)
                sheet.draw(canvas)
                key?.draw(canvas)
                return bitmap.getPixel(50, 50)
            }
            val glass = render(Color.TRANSPARENT)
            assertTrue(Color.alpha(glass) in 1..160)
            assertEquals(Color.red(glass), Color.blue(glass))
            for ((type, number) in listOf(ColorType.KEY_BACKGROUND to false,
                ColorType.KEY_BACKGROUND to true, ColorType.FUNCTIONAL_KEY_BACKGROUND to false)) {
                val key = IosGlassFactory.createKeyDrawable(colors, type, 1f) as IosGlassKeyDrawable
                key.setBounds(30, 25, 70, 75)
                key.numberRow = number
                val warm = render(Color.RED, key)
                val cool = render(Color.BLUE, key)
                // Keep a visible share of the host app's color even under the key material.
                assertTrue(Color.red(warm) - Color.blue(warm) >= 70)
                assertTrue(Color.blue(cool) - Color.red(cool) >= 70)
                for (backdrop in listOf(Color.BLACK, Color.WHITE)) {
                    val fill = render(backdrop, key)
                    for (label in listOf(ColorType.KEY_TEXT, ColorType.KEY_HINT_TEXT)) {
                        val contrast = ColorUtils.calculateContrast(colors.get(label), fill)
                        assertTrue(contrast >= 4.5, "$type $label night=$night number=$number contrast=$contrast")
                    }
                }
            }
            sheet.isFloating = true
            assertEquals(render(Color.RED), render(Color.BLUE))
            sheet.isFloating = false
            sheet.blurActive = false
            assertEquals(render(Color.RED), render(Color.BLUE))
        }
    }

    @Test fun dayAndNightRenderWithFlatKeysAndUniformTouchFeedback() {
        for (night in listOf(false, true)) {
            SettingsActivity.forceNight = night
            val colors = KeyboardTheme.getColorsForCurrentTheme(context)
            assertEquals(KeyboardTheme.STYLE_OPAL, colors.themeStyle)
            val sheet = IosGlassFactory.createSurfaceDrawable(colors, 1f)
            val bitmap = Bitmap.createBitmap(400, 280, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            sheet.setBounds(0, 0, bitmap.width, bitmap.height)
            sheet.draw(canvas)
            assertEquals(0, Color.alpha(bitmap.getPixel(0, 0)))
            val fallback = bitmap.getPixel(30, 40)
            assertEquals(255, Color.alpha(fallback))
            assertEquals(fallback, bitmap.getPixel(370, 40))
            assertEquals(Color.red(fallback), Color.blue(fallback))
            val key = IosGlassFactory.createKeyDrawable(colors, ColorType.KEY_BACKGROUND, 1f) as IosGlassKeyDrawable
            key.setBounds(0, 0, 40, 50)
            canvas.translate(180f, 90f)
            key.draw(canvas)
            fun checkFlatKey(): Int {
                val center = bitmap.getPixel(200, 115)
                for (y in 90 until 140) assertEquals(center, bitmap.getPixel(200, y))
                for (x in 180 until 220) assertEquals(center, bitmap.getPixel(x, 115))
                assertTrue(ColorUtils.calculateContrast(colors.get(ColorType.KEY_TEXT), center) > 4.5)
                return center
            }
            val idle = checkFlatKey()
            fun redraw(): Int {
                bitmap.eraseColor(fallback)
                key.draw(canvas)
                return checkFlatKey()
            }
            key.fluidPressFraction = 1f
            assertNotEquals(idle, redraw())
            key.numberRow = true
            key.fluidPressFraction = 0f
            assertEquals(fallback, redraw())
            key.fluidPressFraction = 1f
            assertNotEquals(fallback, redraw())
        }
    }
}
