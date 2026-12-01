package com.cepheus.qscreator.ui

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsAnimation
import android.widget.Button
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toolbar

/**
 * Lightweight styling & WindowInsets helper using pure Android platform APIs
 * (zero AppCompat / Material Components dependencies).
 */
object UiThemeHelper {

    data class Palette(
        val isDark: Boolean,
        val accent: Int,
        val textPrimary: Int,
        val textSecondary: Int,
        val cardFill: Int,
        val cardFillElevated: Int,
        val border: Int,
        val accentTintBg: Int
    )

    fun palette(context: Context): Palette {
        val night = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val accent = resolveAttrColor(context, android.R.attr.colorAccent, Color.parseColor("#1A73E8"))
        val textPrimary = resolveAttrColor(
            context,
            android.R.attr.textColorPrimary,
            if (night) Color.WHITE else Color.BLACK
        )
        val textSecondary = resolveAttrColor(
            context,
            android.R.attr.textColorSecondary,
            if (night) Color.LTGRAY else Color.DKGRAY
        )
        val cardFill = if (night) Color.parseColor("#1E2025") else Color.parseColor("#F5F7FA")
        val cardFillElevated = if (night) Color.parseColor("#262A31") else Color.parseColor("#E9EEF6")
        val border = if (night) Color.parseColor("#3A3F47") else Color.parseColor("#D0D7E2")
        val accentTintBg = Color.argb(36, Color.red(accent), Color.green(accent), Color.blue(accent))
        return Palette(night, accent, textPrimary, textSecondary, cardFill, cardFillElevated, border, accentTintBg)
    }

    fun dp(context: Context, value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).toInt()

    fun roundedBox(
        context: Context,
        fillColor: Int,
        strokeColor: Int = Color.TRANSPARENT,
        strokeDp: Int = 1,
        radiusDp: Int = 12
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(context, radiusDp).toFloat()
        setColor(fillColor)
        if (strokeColor != Color.TRANSPARENT) {
            setStroke(dp(context, strokeDp), strokeColor)
        }
    }

    fun styleButton(button: Button, p: Palette, filled: Boolean) {
        if (filled) {
            button.background = roundedBox(button.context, p.accentTintBg, p.accent, strokeDp = 1, radiusDp = 20)
            button.setTextColor(p.accent)
        } else {
            button.background = roundedBox(button.context, Color.TRANSPARENT, p.border, strokeDp = 1, radiusDp = 20)
            button.setTextColor(p.textPrimary)
        }
    }

    fun tintToolbar(toolbar: Toolbar, p: Palette) {
        toolbar.navigationIcon?.setTint(p.textPrimary)
        toolbar.overflowIcon?.setTint(p.textPrimary)
        val menu = toolbar.menu
        for (i in 0 until menu.size()) {
            menu.getItem(i).icon?.setTint(p.textPrimary)
        }
    }

    fun applyEdgeToEdgeInsets(activity: Activity, topBar: View, scrollTarget: View) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            activity.window.setDecorFitsSystemWindows(false)
        }

        val container = (scrollTarget.parent as? View) ?: activity.findViewById(android.R.id.content)
        val baseTop = topBar.paddingTop
        val baseBottom = scrollTarget.paddingBottom
        val baseLeft = scrollTarget.paddingLeft
        val baseRight = scrollTarget.paddingRight
        var lastImeBottom = 0

        fun applyInsetsValues(insets: WindowInsets) {
            val topInset: Int
            val navBottom: Int
            val imeBottom: Int
            val leftInset: Int
            val rightInset: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val sys = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                )
                val ime = insets.getInsets(WindowInsets.Type.ime())
                topInset = sys.top
                navBottom = sys.bottom
                imeBottom = ime.bottom
                leftInset = sys.left
                rightInset = sys.right
            } else {
                @Suppress("DEPRECATION")
                topInset = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                navBottom = insets.systemWindowInsetBottom
                imeBottom = 0
                @Suppress("DEPRECATION")
                leftInset = insets.systemWindowInsetLeft
                @Suppress("DEPRECATION")
                rightInset = insets.systemWindowInsetRight
            }

            topBar.setPadding(leftInset, baseTop + topInset, rightInset, topBar.paddingBottom)
            // Shrink the container by imeBottom so the ScrollView viewport ends above the keyboard
            // instead of hiding content behind it, while smoothly clearing the nav bar when closed.
            container.setPadding(
                container.paddingLeft,
                container.paddingTop,
                container.paddingRight,
                imeBottom
            )
            val scrollNavPadding = maxOf(0, navBottom - imeBottom)
            scrollTarget.setPadding(
                baseLeft + leftInset,
                scrollTarget.paddingTop,
                baseRight + rightInset,
                baseBottom + scrollNavPadding
            )

            if (imeBottom > lastImeBottom && scrollTarget is ScrollView) {
                scrollTarget.post { scrollFocusedIntoView(activity, scrollTarget) }
            }
            lastImeBottom = imeBottom
        }

        container.setOnApplyWindowInsetsListener { _, insets ->
            applyInsetsValues(insets)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowInsets.CONSUMED
            } else {
                @Suppress("DEPRECATION")
                insets.consumeSystemWindowInsets()
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            container.setWindowInsetsAnimationCallback(
                object : WindowInsetsAnimation.Callback(DISPATCH_MODE_STOP) {
                    override fun onProgress(
                        insets: WindowInsets,
                        runningAnimations: MutableList<WindowInsetsAnimation>
                    ): WindowInsets {
                        applyInsetsValues(insets)
                        return insets
                    }

                    override fun onEnd(animation: WindowInsetsAnimation) {
                        if (lastImeBottom > 0 && scrollTarget is ScrollView) {
                            scrollTarget.post { scrollFocusedIntoView(activity, scrollTarget) }
                        }
                    }
                }
            )
        }

        container.requestApplyInsets()
    }

    private fun scrollFocusedIntoView(activity: Activity, scrollView: ScrollView) {
        val focused = activity.currentFocus ?: return
        var parent: View? = focused
        var insideScroll = false
        while (parent != null) {
            if (parent === scrollView) {
                insideScroll = true
                break
            }
            parent = parent.parent as? View
        }
        if (!insideScroll) return

        val margin = dp(focused.context, 24)
        val rect = if (focused is TextView && focused.layout != null) {
            val sel = focused.selectionEnd.coerceAtLeast(0)
            val line = focused.layout.getLineForOffset(sel)
            val lineTop = focused.layout.getLineTop(line) + focused.totalPaddingTop - focused.scrollY
            val lineBottom = focused.layout.getLineBottom(line) + focused.totalPaddingTop - focused.scrollY
            Rect(0, (lineTop - margin).coerceAtLeast(0), focused.width, lineBottom + margin)
        } else {
            Rect(0, 0, focused.width, focused.height + margin)
        }
        focused.requestRectangleOnScreen(rect, false)
    }

    private fun resolveAttrColor(context: Context, attr: Int, fallback: Int): Int {
        val tv = TypedValue()
        return if (context.theme.resolveAttribute(attr, tv, true)) {
            if (tv.resourceId != 0) context.getColor(tv.resourceId) else tv.data
        } else {
            fallback
        }
    }
}
