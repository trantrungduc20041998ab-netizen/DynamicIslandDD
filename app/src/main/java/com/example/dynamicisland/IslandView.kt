package com.example.dynamicisland

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.os.SystemClock
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

data class Action(val label: String, val run: () -> Unit)

data class Info(
    val icon: Drawable?,
    val title: String,
    val sub: String = "",
    val right: String = "",
    val progress: Float = -1f,
    val actions: List<Action> = emptyList(),
    val onOpen: (() -> Unit)? = null,
    val glow: Int = 0,
    val wave: Boolean = false
)

fun emoji(ctx: Context, e: String): Drawable {
    val s = 96
    val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 70f; textAlign = Paint.Align.CENTER }
    Canvas(b).drawText(e, s / 2f, s / 2f + 25f, paint)
    return BitmapDrawable(ctx.resources, b)
}

class IslandView(ctx: Context, private val p: Prefs) : FrameLayout(ctx) {
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private val bg = GradientDrawable()
    private val card = LinearLayout(ctx)
    private val row = LinearLayout(ctx)
    private val icon = ImageView(ctx)
    private val texts = LinearLayout(ctx)
    private val title = TextView(ctx)
    private val sub = TextView(ctx)
    private val spacer = View(ctx)
    private val right = TextView(ctx)
    private val bar = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal)
    private val buttons = LinearLayout(ctx)
    private var info: Info? = null
    private var labels = listOf<String>()
    private var anim: ValueAnimator? = null

    var expanded = false
        private set
    var onToggle: ((Boolean) -> Unit)? = null
    var onLongPress: (() -> Unit)? = null
    var hideIdle = false
    private val eq = EqView(ctx)
    private var glowAnim: ValueAnimator? = null
    private var curGlow = 0

    init {
        card.orientation = LinearLayout.VERTICAL
        card.background = bg
        row.gravity = Gravity.CENTER_VERTICAL
        texts.orientation = LinearLayout.VERTICAL
        title.apply { setTextColor(Color.WHITE); textSize = 15f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        sub.apply { setTextColor(0xB3FFFFFF.toInt()); textSize = 12f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        right.apply { setTextColor(Color.WHITE); textSize = 13f }
        icon.scaleType = ImageView.ScaleType.CENTER_CROP
        icon.clipToOutline = true
        icon.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, v.width * 0.25f) }
        }
        bar.progressTintList = ColorStateList.valueOf(Color.WHITE)
        bar.progressBackgroundTintList = ColorStateList.valueOf(0x55FFFFFF)
        bar.max = 1000
        buttons.gravity = Gravity.CENTER

        texts.addView(title); texts.addView(sub)
        row.addView(icon)
        row.addView(texts, LinearLayout.LayoutParams(0, WRAP, 1f))
        row.addView(spacer, LinearLayout.LayoutParams(0, 1, 1f))
        row.addView(eq, LinearLayout.LayoutParams(dp(18), dp(14)).apply { marginEnd = dp(6) })
        row.addView(right)
        card.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))
        card.addView(bar, LinearLayout.LayoutParams(MATCH, dp(4)).apply { topMargin = dp(10) })
        card.addView(buttons, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(6) })
        card.setOnClickListener { tap() }
        card.setOnLongClickListener { if (!expanded) onLongPress?.invoke(); true }
        addView(card, LayoutParams(dp(p.width), dp(p.height), Gravity.CENTER_HORIZONTAL))
        applyStyle()
        render(null, false, animate = false)
    }

    fun applyStyle() { bg.setColor((p.color and 0xFFFFFF) or ((p.alpha * 255 / 100) shl 24)) }

    private fun tap() {
        val i = info ?: return
        if (!expanded) onToggle?.invoke(true) else { i.onOpen?.invoke(); onToggle?.invoke(false) }
    }

    override fun onDetachedFromWindow() { glowAnim?.cancel(); super.onDetachedFromWindow() }

    private fun setGlow(c: Int) {
        val color = if (p.glow) c else 0
        if (color == curGlow) return
        curGlow = color
        glowAnim?.cancel(); glowAnim = null
        if (color == 0) { bg.setStroke(0, 0); return }
        glowAnim = ValueAnimator.ofInt(70, 255).apply {
            duration = 900; repeatMode = ValueAnimator.REVERSE; repeatCount = ValueAnimator.INFINITE
            addUpdateListener { bg.setStroke(dp(2), (color and 0xFFFFFF) or ((it.animatedValue as Int) shl 24)) }
            start()
        }
    }

    fun render(i: Info?, expand: Boolean, animate: Boolean = true) {
        info = i
        val full = i != null && expand
        expanded = full
        row.visibility = if (i == null) View.GONE else View.VISIBLE
        if (i != null) {
            icon.setImageDrawable(i.icon)
            title.text = i.title
            sub.text = i.sub
            sub.visibility = if (i.sub.isEmpty()) View.GONE else View.VISIBLE
            right.text = i.right
            right.visibility = if (i.right.isEmpty()) View.GONE else View.VISIBLE
            eq.visibility = if (i.wave) View.VISIBLE else View.GONE
            setGlow(i.glow)
            bar.visibility = if (full && i.progress >= 0f) View.VISIBLE else View.GONE
            bar.progress = (i.progress.coerceIn(0f, 1f) * 1000).toInt()
            val newLabels = if (full) i.actions.map { it.label } else emptyList()
            if (newLabels != labels) {
                labels = newLabels
                buttons.removeAllViews()
                newLabels.forEachIndexed { idx, l ->
                    buttons.addView(TextView(context).apply {
                        text = l
                        textSize = if (l.length <= 2) 22f else 15f
                        setTextColor(Color.WHITE)
                        setPadding(dp(18), dp(4), dp(18), dp(4))
                        setOnClickListener { info?.actions?.getOrNull(idx)?.run?.invoke() }
                    })
                }
            }
            buttons.visibility = if (full && i.actions.isNotEmpty()) View.VISIBLE else View.GONE
        } else {
            labels = emptyList(); buttons.removeAllViews(); setGlow(0)
            bar.visibility = View.GONE; buttons.visibility = View.GONE
        }
        texts.visibility = if (full) View.VISIBLE else View.GONE
        spacer.visibility = if (full) View.GONE else View.VISIBLE
        val isz = dp(if (full) 44 else 20)
        icon.layoutParams = LinearLayout.LayoutParams(isz, isz).apply { marginEnd = if (full) dp(12) else 0 }
        if (full) card.setPadding(dp(16), dp(12), dp(16), dp(14)) else card.setPadding(dp(12), 0, dp(12), 0)

        val sw = resources.displayMetrics.widthPixels
        val tw = when {
            i == null -> dp(p.width)
            !full -> dp(p.width + 80)
            else -> minOf(sw - dp(24), dp(380))
        }
        val th = if (full) {
            card.measure(
                View.MeasureSpec.makeMeasureSpec(tw, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            card.measuredHeight
        } else dp(p.height)
        val tr = if (full) minOf(dp(p.corner).toFloat(), th / 2f) else th / 2f

        card.visibility = if (i == null && (!p.idle || hideIdle)) View.INVISIBLE else View.VISIBLE
        val lp = card.layoutParams as LayoutParams
        val w0 = lp.width; val h0 = lp.height; val r0 = bg.cornerRadius
        if (w0 == tw && h0 == th && r0 == tr) return
        anim?.cancel()
        if (!animate) {
            lp.width = tw; lp.height = th; bg.cornerRadius = tr; card.layoutParams = lp
            return
        }
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 500
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: Animator) { row.setRenderEffect(null); row.alpha = 1f }
            })
            interpolator = TimeInterpolator { t -> (1.0 - Math.exp(-6.0 * t) * Math.cos(12.0 * t)).toFloat() }  // spring
            addUpdateListener { a ->
                val f = a.animatedValue as Float
                lp.width = (w0 + (tw - w0) * f).toInt()
                lp.height = (h0 + (th - h0) * f).toInt()
                bg.cornerRadius = (r0 + (tr - r0) * f.coerceIn(0f, 1f)).coerceAtLeast(0f)
                row.alpha = if (i == null) 1f else f.coerceIn(0f, 1f)
                val br = (1f - f.coerceIn(0f, 1f)) * 14f
                row.setRenderEffect(if (i != null && br > 0.5f) RenderEffect.createBlurEffect(br, br, Shader.TileMode.CLAMP) else null)
                card.layoutParams = lp
            }
            start()
        }
    }
}

/** Sóng nhạc chuyển động. */
class EqView(ctx: Context) : View(ctx) {
    private val pt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    override fun onDraw(cv: Canvas) {
        val t = SystemClock.uptimeMillis() / 140.0
        val n = 4
        val bw = width / (n * 2f - 1)
        for (k in 0 until n) {
            val hh = height * (0.3f + 0.7f * (0.5f + 0.5f * Math.sin(t + k * 1.7)).toFloat())
            cv.drawRoundRect(k * 2 * bw, height - hh, k * 2 * bw + bw, height.toFloat(), bw / 2, bw / 2, pt)
        }
        postInvalidateOnAnimation()
    }
}
