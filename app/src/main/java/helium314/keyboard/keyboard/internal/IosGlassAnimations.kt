// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard.internal

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import helium314.keyboard.keyboard.KeyboardTheme
import helium314.keyboard.latin.R
import helium314.keyboard.latin.settings.Settings

/**
 * Apple-grade Fluid Motion engine for iOS 27 Liquid Glass powered by true Jetpack SpringAnimation
 * physics (interruptible, velocity-preserving harmonic springs tuned for 120Hz displays):
 * - Instant zero-latency touch response
 * - Velocity-preserving spring physics on previews, popups, panels, sheets, and buttons
 * - Safe instant cancellation on window hide so IME insets never stall
 * - Automatically disabled if the user disables system animations
 */
object IosGlassAnimations {
    private val quickFade = DecelerateInterpolator(2.0f)

    // Store active SpringAnimations per View via an internal tag ID (we reuse an existing unique R.id)
    private class ViewSprings {
        var scaleX: SpringAnimation? = null
        var scaleY: SpringAnimation? = null
        var transX: SpringAnimation? = null
        var transY: SpringAnimation? = null
        var alpha: SpringAnimation? = null

        fun cancelAll() {
            scaleX?.cancel()
            scaleY?.cancel()
            transX?.cancel()
            transY?.cancel()
            alpha?.cancel()
        }
    }

    private fun getOrCreateSprings(view: View): ViewSprings {
        val existing = view.getTag(R.id.ios_glass_springs_tag) as? ViewSprings
        if (existing != null) return existing
        return ViewSprings().also { view.setTag(R.id.ios_glass_springs_tag, it) }
    }

    private fun runSpring(
        existing: SpringAnimation?,
        view: View,
        property: DynamicAnimation.ViewProperty,
        targetValue: Float,
        stiffness: Float,
        dampingRatio: Float,
        minVisibleChange: Float = 0.002f,
    ): SpringAnimation {
        val anim = existing ?: SpringAnimation(view, property).apply {
            minimumVisibleChange = minVisibleChange
        }
        val spring = anim.spring ?: SpringForce().also { anim.spring = it }
        spring.stiffness = stiffness
        spring.dampingRatio = dampingRatio
        spring.finalPosition = targetValue
        anim.animateToFinalPosition(targetValue)
        return anim
    }

    @JvmStatic
    fun isEnabled(): Boolean {
        val values = Settings.getValues() ?: return false
        return KeyboardTheme.isGlassStyle(values.mColors.themeStyle)
            && (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || ValueAnimator.areAnimatorsEnabled())
    }

    /**
     * Immediately cancels all running springs and ViewPropertyAnimators on a view without
     * triggering new layout frames (critical during hideWindow()).
     */
    @JvmStatic
    fun cancelAll(view: View?) {
        if (view == null) return
        view.animate().cancel()
        (view.getTag(R.id.ios_glass_springs_tag) as? ViewSprings)?.cancelAll()
    }

    /**
     * Velvety spring glide-in when the keyboard window opens.
     * Animates inner wrapperView (never shifting main_keyboard_frame away from DecorView top).
     */
    @JvmStatic
    fun animateSheetEntrance(view: View?) {
        if (view == null) return
        cancelAll(view)
        if (!isEnabled()) {
            view.alpha = 1f
            view.translationY = 0f
            return
        }
        val density = view.resources.displayMetrics.density
        val springs = getOrCreateSprings(view)
        view.translationY = 8f * density
        view.alpha = 0.84f
        springs.transY = runSpring(
            springs.transY, view, DynamicAnimation.TRANSLATION_Y,
            targetValue = 0f, stiffness = 620f, dampingRatio = 0.82f, minVisibleChange = 0.5f
        )
        view.animate()
            .alpha(1f)
            .setDuration(145L)
            .setInterpolator(quickFade)
            .start()
    }

    /**
     * Interruptible spring morph when switching modes (ABC <-> 123 <-> Emoji <-> Clipboard <-> Tools),
     * switching languages, or transitioning between folded and unfolded split layouts.
     */
    @JvmStatic
    fun animateLayoutTransition(view: View?) {
        if (view == null) return
        cancelAll(view)
        if (!isEnabled()) {
            view.alpha = 1f
            view.scaleX = 1f
            view.scaleY = 1f
            view.translationY = 0f
            return
        }
        val density = view.resources.displayMetrics.density
        val springs = getOrCreateSprings(view)
        view.alpha = 0.72f
        view.scaleX = 0.982f
        view.scaleY = 0.982f
        view.translationY = 4f * density

        springs.scaleX = runSpring(
            springs.scaleX, view, DynamicAnimation.SCALE_X,
            targetValue = 1f, stiffness = 720f, dampingRatio = 0.74f
        )
        springs.scaleY = runSpring(
            springs.scaleY, view, DynamicAnimation.SCALE_Y,
            targetValue = 1f, stiffness = 720f, dampingRatio = 0.74f
        )
        springs.transY = runSpring(
            springs.transY, view, DynamicAnimation.TRANSLATION_Y,
            targetValue = 0f, stiffness = 720f, dampingRatio = 0.78f, minVisibleChange = 0.5f
        )
        view.animate()
            .alpha(1f)
            .setDuration(130L)
            .setInterpolator(quickFade)
            .start()
    }

    /**
     * Crisp underdamped spring pop-in for key press preview pills.
     */
    @JvmStatic
    fun animatePreviewShow(view: View) {
        cancelAll(view)
        if (!isEnabled()) {
            view.alpha = 1f
            view.scaleX = 1f
            view.scaleY = 1f
            view.translationY = 0f
            return
        }
        val density = view.resources.displayMetrics.density
        val springs = getOrCreateSprings(view)
        view.alpha = 0.38f
        view.scaleX = 0.84f
        view.scaleY = 0.80f
        view.translationY = 6f * density

        springs.scaleX = runSpring(
            springs.scaleX, view, DynamicAnimation.SCALE_X,
            targetValue = 1f, stiffness = 1050f, dampingRatio = 0.62f
        )
        springs.scaleY = runSpring(
            springs.scaleY, view, DynamicAnimation.SCALE_Y,
            targetValue = 1f, stiffness = 1050f, dampingRatio = 0.62f
        )
        springs.transY = runSpring(
            springs.transY, view, DynamicAnimation.TRANSLATION_Y,
            targetValue = 0f, stiffness = 980f, dampingRatio = 0.68f, minVisibleChange = 0.5f
        )
        view.animate()
            .alpha(1f)
            .setDuration(75L)
            .setInterpolator(quickFade)
            .start()
    }

    /**
     * Smooth liquid settle-out for key press preview pills before returning them to the pool.
     */
    @JvmStatic
    fun animatePreviewDismiss(view: View, onEnd: Runnable) {
        cancelAll(view)
        if (!isEnabled()) {
            onEnd.run()
            return
        }
        val density = view.resources.displayMetrics.density
        view.animate()
            .alpha(0f)
            .scaleX(0.89f)
            .scaleY(0.86f)
            .translationY(3.5f * density)
            .setDuration(75L)
            .setInterpolator(quickFade)
            .withEndAction {
                view.alpha = 1f
                view.scaleX = 1f
                view.scaleY = 1f
                view.translationY = 0f
                onEnd.run()
            }
            .start()
    }

    /**
     * Elastic frosted-glass spring bloom when long-press popup keys panel opens.
     */
    @JvmStatic
    fun animatePopupPanelShow(view: View?) {
        if (view == null) return
        cancelAll(view)
        if (!isEnabled()) return
        val density = view.resources.displayMetrics.density
        val springs = getOrCreateSprings(view)
        view.pivotX = view.measuredWidth * 0.5f
        view.pivotY = view.measuredHeight.toFloat()
        view.alpha = 0f
        view.scaleX = 0.88f
        view.scaleY = 0.84f
        view.translationY = 6f * density

        springs.scaleX = runSpring(
            springs.scaleX, view, DynamicAnimation.SCALE_X,
            targetValue = 1f, stiffness = 820f, dampingRatio = 0.66f
        )
        springs.scaleY = runSpring(
            springs.scaleY, view, DynamicAnimation.SCALE_Y,
            targetValue = 1f, stiffness = 820f, dampingRatio = 0.66f
        )
        springs.transY = runSpring(
            springs.transY, view, DynamicAnimation.TRANSLATION_Y,
            targetValue = 0f, stiffness = 820f, dampingRatio = 0.72f, minVisibleChange = 0.5f
        )
        view.animate()
            .alpha(1f)
            .setDuration(105L)
            .setInterpolator(quickFade)
            .start()
    }

    /**
     * Smooth spring reveal when toggling the top toolbar or suggestion strip.
     */
    @JvmStatic
    fun animateStripReveal(view: View?, fromStart: Boolean = true) {
        if (view == null) return
        cancelAll(view)
        if (!isEnabled()) {
            view.alpha = 1f
            view.translationX = 0f
            return
        }
        val density = view.resources.displayMetrics.density
        val springs = getOrCreateSprings(view)
        view.alpha = 0f
        view.translationX = (if (fromStart) -7f else 7f) * density
        springs.transX = runSpring(
            springs.transX, view, DynamicAnimation.TRANSLATION_X,
            targetValue = 0f, stiffness = 780f, dampingRatio = 0.76f, minVisibleChange = 0.5f
        )
        view.animate()
            .alpha(1f)
            .setDuration(125L)
            .setInterpolator(quickFade)
            .start()
    }

    /**
     * Spring flip for the toolbar expand chevron.
     */
    @JvmStatic
    fun animateChevronScaleX(view: View, targetScaleX: Float) {
        if (!isEnabled()) {
            cancelAll(view)
            view.scaleX = targetScaleX
            return
        }
        val springs = getOrCreateSprings(view)
        springs.scaleX = runSpring(
            springs.scaleX, view, DynamicAnimation.SCALE_X,
            targetValue = targetScaleX, stiffness = 760f, dampingRatio = 0.72f
        )
    }

    /**
     * Interruptible spring press (0.89x tactile depress -> elastic spring rebound to 1.0x)
     * for toolbar icons, tool tiles, and action pills. Never consumes touch events.
     */
    @JvmStatic
    @SuppressLint("ClickableViewAccessibility")
    fun attachFluidTouchSpring(view: View) {
        view.setOnTouchListener { v, event ->
            if (!isEnabled()) return@setOnTouchListener false
            val springs = getOrCreateSprings(v)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    springs.scaleX = runSpring(
                        springs.scaleX, v, DynamicAnimation.SCALE_X,
                        targetValue = 0.89f, stiffness = 1350f, dampingRatio = 0.82f
                    )
                    springs.scaleY = runSpring(
                        springs.scaleY, v, DynamicAnimation.SCALE_Y,
                        targetValue = 0.89f, stiffness = 1350f, dampingRatio = 0.82f
                    )
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    springs.scaleX = runSpring(
                        springs.scaleX, v, DynamicAnimation.SCALE_X,
                        targetValue = 1f, stiffness = 680f, dampingRatio = 0.56f
                    )
                    springs.scaleY = runSpring(
                        springs.scaleY, v, DynamicAnimation.SCALE_Y,
                        targetValue = 1f, stiffness = 680f, dampingRatio = 0.56f
                    )
                }
            }
            false
        }
    }
}
