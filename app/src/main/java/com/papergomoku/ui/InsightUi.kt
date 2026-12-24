package com.papergomoku.ui

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.app.Activity
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.papergomoku.R

/** 独立分析/教练/复盘/管理页共用的深色科技风 UI 构建器（纯代码布局）。 */
object InsightUi {
    fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    fun Context.col(res: Int): Int = ContextCompat.getColor(this, res)

    fun Context.screenRoot(): LinearLayout {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(col(R.color.paper_bg))
        root.setPadding(dp(14), dp(12), dp(14), dp(20))
        return root
    }

    fun Context.card(bgRes: Int = R.color.card_bg, borderRes: Int = R.color.card_border): LinearLayout {
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        card.setPadding(dp(12), dp(10), dp(12), dp(10))
        val drawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(14).toFloat()
            setColor(col(bgRes))
            setStroke(dp(1), col(borderRes))
        }
        card.background = drawable
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.topMargin = dp(9)
        card.layoutParams = lp
        return card
    }

    fun Context.header(title: String, subtitle: String? = null): LinearLayout {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        val tvTitle = TextView(this).apply {
            text = title
            setTextColor(col(R.color.ink))
            textSize = 20f
            setTypeface(typeface, Typeface.BOLD)
        }
        box.addView(tvTitle)
        if (!subtitle.isNullOrBlank()) {
            val tvSub = TextView(this).apply {
                text = subtitle
                setTextColor(col(R.color.ink_soft))
                textSize = 12f
                setLineSpacing(dp(2).toFloat(), 1f)
                setPadding(0, dp(4), 0, 0)
            }
            box.addView(tvSub)
        }
        return box
    }

    fun Context.sectionTitle(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(col(R.color.accent_dark))
        textSize = 14f
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(4), 0, dp(2))
    }

    fun Context.label(text: String, colorRes: Int = R.color.ink, sizeSp: Float = 13f, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            setTextColor(col(colorRes))
            textSize = sizeSp
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setLineSpacing(dp(2).toFloat(), 1f)
        }

    fun Context.button(text: String, primary: Boolean = false, danger: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            gravity = android.view.Gravity.CENTER
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            isClickable = true
            isFocusable = true
            setPadding(dp(10), dp(7), dp(10), dp(7))
            minHeight = dp(36)
            setTextColor(col(if (primary) R.color.on_accent else if (danger) R.color.error else R.color.ink))
            setBackgroundResource(if (primary) R.drawable.bg_primary_button else R.drawable.bg_secondary_button)
        }

    fun LinearLayout.addFull(view: View, topMarginDp: Int = 0) {
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.topMargin = topMarginDp
        addView(view, lp)
    }

    fun LinearLayout.addRow(vararg views: View, topMarginDp: Int = 4, weights: FloatArray? = null) {
        val row = LinearLayout(context)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = android.view.Gravity.CENTER_VERTICAL
        views.forEachIndexed { index, v ->
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weights?.getOrNull(index) ?: 1f)
            if (index > 0) lp.marginStart = context.dp(6)
            row.addView(v, lp)
        }
        addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = context.dp(topMarginDp)
        })
    }

    fun Context.scroll(root: View): ScrollView = ScrollView(this).apply {
        setBackgroundColor(col(R.color.paper_bg))
        isFillViewport = true
        addView(root)
    }

    /** Android 15 强制 edge-to-edge：新页面统一把状态栏/导航栏/刘海安全区加到滚动容器 padding。 */
    fun Activity.applySystemInsets(scroll: View) {
        val baseLeft = scroll.paddingLeft
        val baseTop = scroll.paddingTop
        val baseRight = scroll.paddingRight
        val baseBottom = scroll.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.updatePadding(
                left = baseLeft + bars.left,
                top = baseTop + bars.top,
                right = baseRight + bars.right,
                bottom = baseBottom + bars.bottom
            )
            insets
        }
    }
}