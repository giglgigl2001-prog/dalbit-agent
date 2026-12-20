package kr.ericssam.dalbit

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Shared look: One UI–style dark surfaces, grouped lists, chips and pill buttons. */
object Ui {
    // Palette (checked for >= 4.5:1 text contrast on SURF)
    const val BG = 0xFF0D1015.toInt()
    const val SURF = 0xFF171B23.toInt()
    const val SURF2 = 0xFF222834.toInt()
    const val LINE = 0xFF2A3140.toInt()
    const val TEXT = 0xFFEEF1F6.toInt()
    const val TEXT2 = 0xFFA6B0C0.toInt()
    const val ACCENT = 0xFF3A66F0.toInt()      // fills (white text 4.7:1)
    const val ACCENT_TXT = 0xFF8FB0FF.toInt()  // accent text on dark
    const val OK = 0xFF3DD68C.toInt()
    const val WARN = 0xFFFFB547.toInt()
    const val WARN_INK = 0xFF2A1A00.toInt()
    const val DANGER = 0xFFFF6B6B.toInt()
    const val DANGER_FILL = 0xFFD9434A.toInt()

    fun dp(c: Context, v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.resources.displayMetrics).toInt()
    fun dp(c: Context, v: Int) = dp(c, v.toFloat())

    fun shape(color: Int, radiusPx: Float, stroke: Int = 0, strokePx: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = radiusPx
        if (stroke != 0) setStroke(strokePx, stroke)
    }

    fun withRipple(content: Drawable, radiusPx: Float) =
        RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), content, shape(0xFFFFFFFF.toInt(), radiusPx))

    fun alpha(color: Int, a: Int) = (color and 0x00FFFFFF) or (a shl 24)

    fun text(c: Context, s: CharSequence, sp: Float, color: Int = TEXT, bold: Boolean = false) = TextView(c).apply {
        text = s; textSize = sp; setTextColor(color)
        if (bold) typeface = Typeface.create(Typeface.DEFAULT, 600, false)
        setLineSpacing(0f, 1.15f)
    }

    fun icon(c: Context, res: Int, color: Int, sizeDp: Int = 22) = ImageView(c).apply {
        setImageResource(res); imageTintList = ColorStateList.valueOf(color)
        layoutParams = LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp))
    }

    /** Icon sitting in a softly tinted circle. */
    fun iconBadge(c: Context, res: Int, color: Int, box: Int = 38): View = FrameLayout(c).apply {
        background = shape(alpha(color, 0x29), dp(c, box / 2f).toFloat())
        addView(icon(c, res, color, 20), FrameLayout.LayoutParams(dp(c, 20), dp(c, 20), Gravity.CENTER))
        layoutParams = LinearLayout.LayoutParams(dp(c, box), dp(c, box))
    }

    fun chip(c: Context, label: String, color: Int) = TextView(c).apply {
        text = label; textSize = 12f; setTextColor(color)
        typeface = Typeface.create(Typeface.DEFAULT, 600, false)
        background = shape(alpha(color, 0x24), dp(c, 12).toFloat())
        setPadding(dp(c, 10), dp(c, 4), dp(c, 10), dp(c, 4))
    }

    enum class Kind { PRIMARY, SECONDARY, DANGER, WARN }

    fun button(c: Context, label: String, kind: Kind = Kind.PRIMARY, iconRes: Int = 0, onClick: () -> Unit) =
        LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            minimumHeight = dp(c, 52)
            setPadding(dp(c, 20), 0, dp(c, 20), 0)
            val (bg, fg) = when (kind) {
                Kind.PRIMARY -> ACCENT to 0xFFFFFFFF.toInt()
                Kind.SECONDARY -> SURF2 to TEXT
                Kind.DANGER -> DANGER_FILL to 0xFFFFFFFF.toInt()
                Kind.WARN -> WARN to WARN_INK
            }
            val r = dp(c, 26).toFloat()
            background = withRipple(shape(bg, r), r)
            if (iconRes != 0) {
                addView(icon(c, iconRes, fg, 20))
                addView(View(c), LinearLayout.LayoutParams(dp(c, 8), 1))
            }
            addView(text(c, label, 16f, fg, bold = true))
            isClickable = true
            contentDescription = label
            setOnClickListener { onClick() }
        }

    /** Section label + rounded group. Add rows with [Group.row]. */
    class Group(val c: Context, title: String?, parent: LinearLayout) {
        val box = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = shape(SURF, dp(c, 24).toFloat())
            clipToOutline = true
        }
        private var count = 0

        init {
            if (title != null) parent.addView(text(c, title, 13f, TEXT2, bold = true).apply {
                setPadding(dp(c, 20), dp(c, 28), dp(c, 20), dp(c, 10))
            })
            parent.addView(box, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        fun add(v: View) {
            if (count++ > 0) box.addView(View(c).apply { setBackgroundColor(LINE) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply { marginStart = dp(c, 72) })
            box.addView(v)
        }

        fun row(
            iconRes: Int, iconColor: Int, title: String, subtitle: String? = null,
            trailing: View? = null, onClick: (() -> Unit)? = null,
        ): Row {
            val titleView = text(c, title, 16f, TEXT)
            val subView = text(c, subtitle ?: "", 13f, TEXT2).apply {
                visibility = if (subtitle.isNullOrBlank()) View.GONE else View.VISIBLE
            }
            val trailBox = FrameLayout(c)
            trailing?.let { trailBox.addView(it) }
            val row = LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(c, 68)
                setPadding(dp(c, 18), dp(c, 12), dp(c, 16), dp(c, 12))
                addView(iconBadge(c, iconRes, iconColor))
                addView(LinearLayout(c).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(c, 16), 0, dp(c, 12), 0)
                    addView(titleView); addView(subView)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(trailBox)
                if (onClick != null) {
                    background = withRipple(shape(0, 0f), 0f)
                    isClickable = true
                    setOnClickListener { onClick() }
                }
            }
            add(row)
            return Row(row, titleView, subView, trailBox)
        }
    }

    class Row(val view: View, val title: TextView, val subtitle: TextView, val trailing: FrameLayout) {
        fun setTrailing(v: View?) { trailing.removeAllViews(); v?.let { trailing.addView(it) } }
        fun setSubtitle(s: String?) {
            subtitle.text = s ?: ""; subtitle.visibility = if (s.isNullOrBlank()) View.GONE else View.VISIBLE
        }
    }

    fun field(c: Context, hint: String) = android.widget.EditText(c).apply {
        this.hint = hint; textSize = 16f
        setTextColor(TEXT); setHintTextColor(TEXT2)
        background = shape(SURF2, dp(c, 16).toFloat())
        setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 14))
        isSingleLine = true; ellipsize = TextUtils.TruncateAt.END
    }
}
