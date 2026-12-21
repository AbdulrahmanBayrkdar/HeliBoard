// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard

import android.view.View
import android.widget.FrameLayout
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import helium314.keyboard.keyboard.KeyboardSwitcher
import helium314.keyboard.keyboard.MainKeyboardView
import helium314.keyboard.latin.InputView
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-xhdpi", shadows = [ShadowInputMethodService::class, ShadowLooper::class])
class InputViewInsetTest {
    @Test fun bottomNavBarInsetAppliesImmediatelyEvenBeforeDecorPlacement() {
        val ime = Robolectric.setupService(LatinIME::class.java)
        val inputView = KeyboardSwitcher.getInstance().onCreateInputView(ime, false) as InputView
        // Intentionally test BEFORE decor is laid out / positioned on screen (decorHeight == 0, loc == [0, 0])
        val decor = FrameLayout(ime)
        decor.addView(inputView, FrameLayout.LayoutParams(824, 600))

        val keyboardView = inputView.findViewById<MainKeyboardView>(R.id.keyboard_view)
        val toolsPanel = inputView.findViewById<View>(R.id.tools_panel_container)
        val navHeight = 96

        val visibleInsets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navHeight))
            .setInsetsIgnoringVisibility(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navHeight))
            .build()
        ViewCompat.dispatchApplyWindowInsets(inputView, visibleInsets)
        assertEquals(navHeight, keyboardView.paddingBottom)
        assertEquals(navHeight, toolsPanel.paddingBottom)

        // Simulate transient hidden navigationBars during an app/IME transition:
        // visible inset drops to 0 while ignoring-visibility inset stays navHeight.
        val transientHiddenInsets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.NONE)
            .setInsetsIgnoringVisibility(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navHeight))
            .build()
        ViewCompat.dispatchApplyWindowInsets(inputView, transientHiddenInsets)
        assertEquals(navHeight, keyboardView.paddingBottom)
        assertEquals(navHeight, toolsPanel.paddingBottom)

        // When DecorView already consumed the nav bar inset (dispatched insets are 0),
        // panels receive 0 bottom padding (no double padding).
        decor.setPadding(0, 0, 0, navHeight)
        val consumedInsets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.NONE)
            .setInsetsIgnoringVisibility(WindowInsetsCompat.Type.navigationBars(), Insets.NONE)
            .build()
        ViewCompat.dispatchApplyWindowInsets(inputView, consumedInsets)
        assertEquals(0, keyboardView.paddingBottom)
        assertEquals(0, toolsPanel.paddingBottom)

        // Layout decor at an arbitrary offset (not matching screenBottom) and verify
        // dispatched insets are still trusted without being zeroed out by screen coordinates.
        decor.setPadding(0, 0, 0, 0)
        decor.measure(
            View.MeasureSpec.makeMeasureSpec(824, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY)
        )
        decor.layout(0, 0, 824, 600)
        ViewCompat.dispatchApplyWindowInsets(inputView, visibleInsets)
        assertEquals(navHeight, keyboardView.paddingBottom)
        assertEquals(navHeight, toolsPanel.paddingBottom)
    }
}
