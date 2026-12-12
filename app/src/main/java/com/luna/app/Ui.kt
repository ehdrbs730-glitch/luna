package com.luna.app

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

object C {
    val BG = Color.parseColor("#13203A")
    val CARD = Color.parseColor("#1C2C4D")
    val TEXT = Color.parseColor("#F2F5F9")
    val ACCENT = Color.parseColor("#4FB3E8")
    val GOLD = Color.parseColor("#F2B544")
    val DIM = Color.parseColor("#9FB0C8")
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

fun Context.vbox(): LinearLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

fun LinearLayout.label(text: String, size: Float = 16f, color: Int = C.TEXT, bold: Boolean = false): TextView {
    val t = TextView(context)
    t.text = text
    t.textSize = size
    t.setTextColor(color)
    if (bold) t.setTypeface(null, Typeface.BOLD)
    t.setPadding(0, context.dp(6), 0, context.dp(6))
    addView(t)
    return t
}

fun LinearLayout.btn(text: String, primary: Boolean = false, onClick: () -> Unit): Button {
    val b = Button(context)
    b.text = text
    b.isAllCaps = false
    b.textSize = 16f
    b.setTextColor(if (primary) C.BG else C.TEXT)
    val bg = GradientDrawable()
    bg.cornerRadius = context.dp(14).toFloat()
    bg.setColor(if (primary) C.ACCENT else C.CARD)
    b.background = bg
    b.setPadding(context.dp(16), context.dp(12), context.dp(16), context.dp(12))
    b.setOnClickListener { onClick() }
    val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
    lp.topMargin = context.dp(8)
    addView(b, lp)
    return b
}

fun LinearLayout.card(build: LinearLayout.() -> Unit): LinearLayout {
    val c = context.vbox()
    val bg = GradientDrawable()
    bg.cornerRadius = context.dp(16).toFloat()
    bg.setColor(C.CARD)
    c.background = bg
    c.setPadding(context.dp(16), context.dp(12), context.dp(16), context.dp(12))
    c.build()
    val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
    lp.topMargin = context.dp(12)
    addView(c, lp)
    return c
}

fun Activity.screen(build: LinearLayout.() -> Unit): ScrollView {
    val sv = ScrollView(this)
    sv.setBackgroundColor(C.BG)
    sv.fitsSystemWindows = true
    val box = vbox()
    box.setPadding(dp(20), dp(24), dp(20), dp(40))
    box.build()
    sv.addView(box)
    setContentView(sv)
    return sv
}
