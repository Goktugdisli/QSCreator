package io.antigravity.qscreator.ui

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.View
import android.view.WindowInsets
import android.widget.Button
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
        val baseBottom = scrollTarget.paddingBottom
        val root = activity.window.decorView
        root.setOnApplyWindowInsetsListener { _, insets ->
            val topInset: Int
            val bottomInset: Int
            val leftInset: Int
            val rightInset: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val sys = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                )
                val ime = insets.getInsets(WindowInsets.Type.ime())
                topInset = sys.top
                bottomInset = maxOf(sys.bottom, ime.bottom)
                leftInset = sys.left
                rightInset = sys.right
            } else {
                @Suppress("DEPRECATION")
                topInset = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                bottomInset = insets.systemWindowInsetBottom
                @Suppress("DEPRECATION")
                leftInset = insets.systemWindowInsetLeft
                @Suppress("DEPRECATION")
                rightInset = insets.systemWindowInsetRight
            }
            topBar.setPadding(leftInset, topInset, rightInset, topBar.paddingBottom)
            scrollTarget.setPadding(leftInset, scrollTarget.paddingTop, rightInset, baseBottom + bottomInset)
            insets
        }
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
