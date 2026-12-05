package sk.ps5preklad

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

/** Malá sada moderných ovládacích prvkov (tmavý vzhľad, zaoblené karty). */
class Kit(private val ctx: Context) {
    companion object {
        const val BG = 0xFF080C14.toInt()
        const val CARD = 0xFF111827.toInt()
        const val CARD2 = 0xFF1A2335.toInt()
        const val LINE = 0xFF222D42.toInt()
        const val TEXT = 0xFFF1F5FB.toInt()
        const val SUB = 0xFF8A97AE.toInt()
        const val ACCENT = 0xFF4F7CFF.toInt()
        const val ACCENT2 = 0xFF22D3EE.toInt()
        const val PURPLE = 0xFF8B5CF6.toInt()
        const val GREEN = 0xFF22C55E.toInt()
        const val RED = 0xFFF0475B.toInt()
        const val AMBER = 0xFFF5A524.toInt()
    }

    fun dp(v: Int) = (v * ctx.resources.displayMetrics.density).toInt()
    fun dpf(v: Float) = v * ctx.resources.displayMetrics.density

    fun rounded(color: Int, radius: Int, stroke: Int? = null): GradientDrawable = GradientDrawable().apply {
        setColor(color); cornerRadius = dpf(radius.toFloat())
        if (stroke != null) setStroke(dp(1), stroke)
    }

    fun gradient(c1: Int, c2: Int, radius: Int): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(c1, c2)).apply { cornerRadius = dpf(radius.toFloat()) }

    fun ripple(bg: Drawable, radius: Int): Drawable =
        RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), bg, rounded(Color.WHITE, radius))

    fun lp(w: Int = ViewGroup.LayoutParams.MATCH_PARENT, h: Int = ViewGroup.LayoutParams.WRAP_CONTENT, top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(w, h).apply { topMargin = dp(top); bottomMargin = dp(bottom) }

    fun weight(top: Int = 0, start: Int = 0, end: Int = 0) =
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { topMargin = dp(top); marginStart = dp(start); marginEnd = dp(end) }

    fun card(parent: LinearLayout): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(CARD, 22, LINE)
        setPadding(dp(18), dp(16), dp(18), dp(18))
        parent.addView(this, lp(bottom = 14))
    }

    fun text(t: String, size: Float = 15f, color: Int = TEXT, bold: Boolean = false): TextView = TextView(ctx).apply {
        text = t; textSize = size; setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setLineSpacing(0f, 1.15f)
    }

    fun cardTitle(parent: LinearLayout, icon: String, t: String): TextView =
        text("$icon  $t", 18f, TEXT, true).also { parent.addView(it, lp(bottom = 6)) }

    fun note(parent: LinearLayout, t: String): TextView =
        text(t, 13f, SUB).also { parent.addView(it, lp(top = 2, bottom = 8)) }

    fun label(parent: LinearLayout, t: String): TextView =
        text(t.uppercase(), 11.5f, SUB, true).apply { letterSpacing = 0.08f }.also { parent.addView(it, lp(top = 12, bottom = 6)) }

    fun primaryButton(t: String, onClick: () -> Unit): TextView = TextView(ctx).apply {
        text = t; textSize = 17f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        background = ripple(gradient(ACCENT, ACCENT2, 18), 18)
        setPadding(dp(16), dp(17), dp(16), dp(17))
        isClickable = true
        setOnClickListener { onClick() }
    }

    fun secondaryButton(t: String, onClick: () -> Unit): TextView = TextView(ctx).apply {
        text = t; textSize = 14.5f; setTextColor(TEXT); gravity = Gravity.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        background = ripple(rounded(CARD2, 14, LINE), 14)
        setPadding(dp(12), dp(13), dp(12), dp(13))
        isClickable = true
        setOnClickListener { onClick() }
    }

    fun pill(t: String, color: Int): TextView = TextView(ctx).apply {
        text = t; textSize = 12.5f; setTextColor(color)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        background = rounded((color and 0x00FFFFFF) or 0x22000000, 50)
        setPadding(dp(11), dp(5), dp(11), dp(5))
    }

    fun setPill(v: TextView, t: String, color: Int) {
        v.text = t; v.setTextColor(color)
        v.background = rounded((color and 0x00FFFFFF) or 0x22000000, 50)
    }

    /** Prepínač s niekoľkými voľbami (segmentované tlačidlo). */
    fun segmented(parent: LinearLayout, options: List<String>, selected: Int, onChange: (Int) -> Unit) {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rounded(CARD2, 14, LINE)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        val items = mutableListOf<TextView>()
        fun paint(sel: Int) {
            items.forEachIndexed { i, tv ->
                if (i == sel) {
                    tv.background = gradient(ACCENT, ACCENT2, 11); tv.setTextColor(Color.WHITE)
                } else {
                    tv.background = null; tv.setTextColor(SUB)
                }
            }
        }
        options.forEachIndexed { i, o ->
            val tv = TextView(ctx).apply {
                text = o; textSize = 13.5f; gravity = Gravity.CENTER
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(dp(6), dp(10), dp(6), dp(10))
                setOnClickListener { paint(i); onChange(i) }
            }
            items.add(tv)
            row.addView(tv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        paint(selected)
        parent.addView(row, lp(bottom = 4))
    }

    /** Posuvník s popisom. Vráti funkciu na nastavenie hodnoty z programu. */
    fun slider(parent: LinearLayout, label: String, min: Int, max: Int, value: Int, suffix: String, onChange: (Int) -> Unit): (Int) -> Unit {
        val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        head.addView(text(label, 14.5f, TEXT), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val v = text("$value$suffix", 14.5f, ACCENT2, true)
        head.addView(v)
        parent.addView(head, lp(top = 10))
        val bar = SeekBar(ctx).apply {
            this.max = max - min
            progress = (value - min).coerceIn(0, max - min)
            progressTintList = ColorStateList.valueOf(ACCENT)
            thumbTintList = ColorStateList.valueOf(ACCENT2)
            progressBackgroundTintList = ColorStateList.valueOf(LINE)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    v.text = "${p + min}$suffix"
                    if (fromUser) onChange(p + min)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        parent.addView(bar, lp(top = 2))
        return { nv -> bar.progress = (nv - min).coerceIn(0, max - min) }
    }

    fun input(hint: String, value: String, type: Int = InputType.TYPE_CLASS_TEXT): EditText = EditText(ctx).apply {
        this.hint = hint; setText(value); setSingleLine(); inputType = type
        textSize = 15f; setTextColor(TEXT); setHintTextColor(0xFF5B677C.toInt())
        background = rounded(CARD2, 14, LINE)
        setPadding(dp(14), dp(13), dp(14), dp(13))
    }

    /** Malá dlaždica stavu (ikona, názov, stav). Vráti dlaždicu a TextView so stavom. */
    fun statTile(icon: String, label: String): Pair<LinearLayout, TextView> {
        val tile = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            background = rounded(CARD2, 18, LINE)
            setPadding(dp(8), dp(12), dp(8), dp(12))
        }
        tile.addView(text(icon, 22f).apply { gravity = Gravity.CENTER })
        tile.addView(text(label, 12.5f, SUB, true).apply { gravity = Gravity.CENTER }, lp(top = 4))
        val state = text("–", 13f, SUB, true).apply { gravity = Gravity.CENTER }
        tile.addView(state, lp(top = 2))
        return tile to state
    }

    /** Spodná lišta so záložkami. */
    fun navBar(items: List<Pair<String, String>>, onSelect: (Int) -> Unit): Pair<LinearLayout, (Int) -> Unit> {
        val bar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            background = GradientDrawable().apply { setColor(CARD); setStroke(dp(1), LINE) }
            setPadding(dp(10), dp(8), dp(10), dp(10))
        }
        val views = mutableListOf<Pair<LinearLayout, List<TextView>>>()
        fun select(i: Int) {
            views.forEachIndexed { k, (box, tvs) ->
                val on = k == i
                box.background = if (on) rounded((ACCENT and 0x00FFFFFF) or 0x2A000000, 16) else null
                tvs[0].alpha = if (on) 1f else 0.55f
                tvs[1].setTextColor(if (on) TEXT else SUB)
            }
        }
        items.forEachIndexed { i, (icon, label) ->
            val box = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                setPadding(dp(4), dp(7), dp(4), dp(7))
                isClickable = true
                setOnClickListener { select(i); onSelect(i) }
            }
            val ic = text(icon, 20f).apply { gravity = Gravity.CENTER }
            val lb = text(label, 12f, SUB, true).apply { gravity = Gravity.CENTER }
            box.addView(ic); box.addView(lb)
            views.add(box to listOf(ic, lb))
            bar.addView(box, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(4); marginEnd = dp(4)
            })
        }
        return bar to ::select
    }

    fun dot(color: Int): View = View(ctx).apply {
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
    }

    fun stepBadge(n: String): TextView = TextView(ctx).apply {
        text = n; textSize = 13f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(ACCENT) }
    }
}
