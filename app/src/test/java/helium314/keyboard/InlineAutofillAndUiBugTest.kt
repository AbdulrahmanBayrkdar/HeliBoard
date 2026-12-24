// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard

import android.os.Build
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.core.graphics.ColorUtils
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.KeyboardTheme
import helium314.keyboard.latin.InputAttributes
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.suggestions.SuggestionStripView
import helium314.keyboard.latin.tools.ToolPanelType
import helium314.keyboard.latin.utils.InlineAutofillUtils
import helium314.keyboard.settings.SettingsActivity
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], qualifiers = "w412dp-h915dp-xhdpi", shadows = [ShadowInputMethodService::class, ShadowLooper::class])
class InlineAutofillAndUiBugTest {
    private val ime = Robolectric.setupService(LatinIME::class.java)

    @AfterTest fun reset() {
        SettingsActivity.forceNight = null
    }

    @Test fun inlineAutofillAutoHidesToolbarInPasswordFieldAndHidesPinnedKeys() {
        val passwordEditorInfo = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val attrs = InputAttributes(passwordEditorInfo, false, ime.packageName)
        Settings.getInstance().loadSettings(ime, Locale.GERMANY, attrs)
        assertFalse(Settings.getValues().mSuggestionsEnabled)
        assertFalse(Settings.getValues().mAutoHideToolbar)

        val root = KeyboardSwitcher.getInstance().onCreateInputView(ime, false)
        val strip = root.findViewById<SuggestionStripView>(R.id.suggestion_strip_view)
        val toolbarContainer = root.findViewById<View>(R.id.toolbar_container)
        val suggestionsStrip = root.findViewById<ViewGroup>(R.id.suggestions_strip)
        val pinnedKeys = root.findViewById<ViewGroup>(R.id.pinned_keys)

        // Password fields auto-open the toolbar when empty.
        strip.setToolbarVisibility(true, false)
        assertEquals(View.VISIBLE, toolbarContainer.visibility)
        assertEquals(View.GONE, suggestionsStrip.visibility)

        // When Bitwarden sends inline autofill chips, the toolbar must collapse immediately
        // and pinned shortcuts must yield width so chips are visible without tapping the arrow.
        val fakeChip = View(ime)
        strip.setExternalSuggestionView(fakeChip, true)
        assertTrue(strip.isShowingInlineAutofill)
        assertEquals(View.GONE, toolbarContainer.visibility)
        assertEquals(View.VISIBLE, suggestionsStrip.visibility)
        assertEquals(View.GONE, pinnedKeys.visibility)

        // Clearing external suggestions resets state cleanly.
        strip.clearExternalSuggestions()
        assertFalse(strip.isShowingInlineAutofill)
    }

    @Test fun suggestionStripVisibilityChangeDoesNotCollideWithExpandedToolbar() {
        val root = KeyboardSwitcher.getInstance().onCreateInputView(ime, false)
        val strip = root.findViewById<SuggestionStripView>(R.id.suggestion_strip_view)
        val toolbarContainer = root.findViewById<View>(R.id.toolbar_container)
        val suggestionsStrip = root.findViewById<ViewGroup>(R.id.suggestions_strip)

        strip.setToolbarVisibility(true, false)
        assertEquals(View.VISIBLE, toolbarContainer.visibility)
        assertEquals(View.GONE, suggestionsStrip.visibility)

        // Hide and re-show SuggestionStripView (e.g. closing Emoji or reopening IME).
        strip.visibility = View.GONE
        strip.visibility = View.VISIBLE
        assertEquals(View.VISIBLE, toolbarContainer.visibility)
        assertEquals(View.GONE, suggestionsStrip.visibility)
    }

    @Test fun inlineAutofillChipHeightFitsInsideGlassStripAndColorsHaveHighContrast() {
        for (night in listOf(false, true)) {
            SettingsActivity.forceNight = night
            Settings.getInstance().loadSettings(ime, Locale.GERMANY, Settings.getValues().mInputAttributes)
            val colors = KeyboardTheme.getColorsForCurrentTheme(ime)
            val request = InlineAutofillUtils.createInlineSuggestionRequest(ime)
            val stripHeight = ime.resources.getDimensionPixelSize(R.dimen.config_suggestions_strip_height)
            val specHeight = request.inlinePresentationSpecs.first().maxSize.height
            assertTrue(specHeight in 1 until stripHeight, "Expected chip height ($specHeight) < stripHeight ($stripHeight)")

            val chipBg = ColorUtils.compositeColors(
                colors.get(ColorType.AUTOFILL_BACKGROUND_CHIP),
                colors.get(ColorType.MAIN_BACKGROUND)
            )
            val chipContrast = ColorUtils.calculateContrast(colors.get(ColorType.KEY_TEXT), chipBg)
            assertTrue(chipContrast >= 4.5, "Autofill chip contrast too low in night=$night: $chipContrast")

            val emojiSelected = colors.get(ColorType.EMOJI_CATEGORY_SELECTED)
            val emojiUnselected = colors.get(ColorType.EMOJI_CATEGORY)
            assertTrue(
                android.graphics.Color.alpha(emojiSelected) > android.graphics.Color.alpha(emojiUnselected),
                "Selected emoji tab should be more opaque than unselected tab in Opal (night=$night)"
            )
        }
    }

    @Test fun toolsPanelLaysOutFullWidthEvenInOneHandedMode() {
        val switcher = KeyboardSwitcher.getInstance()
        val root = switcher.onCreateInputView(ime, false)
        switcher.reloadMainKeyboard()
        val wrapper = checkNotNull(switcher.wrapperView)
        wrapper.oneHandedModeEnabled = true

        switcher.showToolsPanel(ToolPanelType.MORE_TOOLS)
        val toolsContainer = root.findViewById<View>(R.id.tools_panel_container)
        val stopOneHandedBtn = root.findViewById<View>(R.id.btn_stop_one_handed_mode)
        assertEquals(View.GONE, stopOneHandedBtn.visibility)
        assertEquals(View.VISIBLE, toolsContainer.visibility)

        wrapper.measure(
            View.MeasureSpec.makeMeasureSpec(824, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        wrapper.layout(0, 0, 824, wrapper.measuredHeight)
        assertEquals(824, toolsContainer.width)
        assertTrue(toolsContainer.height > 0)

        switcher.dismissToolsPanel(restoreKeyboard = true)
        assertEquals(View.VISIBLE, stopOneHandedBtn.visibility)
    }
}
