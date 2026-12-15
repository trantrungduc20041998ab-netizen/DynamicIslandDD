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
import android.graphics.LinearGradient
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.os.SystemClock
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView

private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

data class Action(val label: String, val run: () -> Unit)

class Reply(val hint: String, val send: (String) -> Boolean)

data class Info(
    val icon: Drawable?,
    val title: String,
    val sub: String = "",
    val right: String = "",
    val progress: Float = -1f,
    val actions: List<Action> = emptyList(),
    val onOpen: (() -> Unit)? = null,
    val glow: Int = 0,
    val wave: Boolean = false,
    val tag: String = "",
    val reply: Reply? = null,
    val fx: Boolean = false,
    val timeL: String = "",
    val timeR: String = "",
    val spin: Boolean = false,
    val onSeek: ((Float) -> Unit)? = null,
    val onSwipe: ((Int) -> Unit)? = null,
    val onHold: (() -> Unit)? = null
)

fun emoji(ctx: Context, e: String, tile: Boolean = true): Drawable {
    val s = 128
    val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
    val cv = Canvas(b)
    if (tile) cv.drawCircle(s / 2f, s / 2f, s / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x2EFFFFFF })
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = s * (if (tile) 0.56f else 0.8f); textAlign = Paint.Align.CENTER }
    val fm = paint.fontMetrics
    cv.drawText(e, s / 2f, s / 2f - (fm.ascent + fm.descent) / 2f, paint)
    return BitmapDrawable(ctx.resources, b)
}

class IslandView(ctx: Context, private val p: Prefs) : FrameLayout(ctx) {
    private fun dpRaw(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun dp(v: Int) = (v * resources.displayMetrics.density * p.scale / 100f).toInt()

    private val bg = GlassDrawable(ctx.resources.displayMetrics.density)
    private val mask = GradientDrawable().apply { setColor(Color.WHITE) }
    private val card = LinearLayout(ctx)
    private val row = LinearLayout(ctx)
    private val icon = ImageView(ctx)
    private val texts = LinearLayout(ctx)
    private val title = TextView(ctx)
    private val sub = TextView(ctx)
    private val spacer = View(ctx)
    private val right = TextView(ctx)
    private val bar = SeekBar(ctx)
    private val buttons = LinearLayout(ctx)
    private val tagV = TextView(ctx)
    private val dot = View(ctx)
    private var lastKey = ""
    private var iconR = 0.5f
    private val replyBox = LinearLayout(ctx)
    private val quick = LinearLayout(ctx)
    private val input = EditText(ctx)
    private var replying = false
    private var typing: ValueAnimator? = null
    private var mascotAnim: ValueAnimator? = null
    private var mascotMode = -1
    private var seeking = false
    private var spinAnim: ValueAnimator? = null
    private var settle: ValueAnimator? = null
    private val timeRow = LinearLayout(ctx)
    private val tL = TextView(ctx)
    private val tR = TextView(ctx)
    var onReplyMode: ((Boolean) -> Unit)? = null
    private var info: Info? = null
    private var labels = listOf<String>()
    private var anim: ValueAnimator? = null

    var expanded = false
        private set
    var onToggle: ((Boolean) -> Unit)? = null
    var onLongPress: (() -> Unit)? = null
    var hideIdle = false
    var vertical = false
    private val eq = EqView(ctx)
    private var glowAnim: ValueAnimator? = null
    private var curGlow = 0

    init {
        card.orientation = LinearLayout.VERTICAL
        card.background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), bg, mask)
        row.gravity = Gravity.CENTER_VERTICAL
        texts.orientation = LinearLayout.VERTICAL
        title.apply { setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD; textSize = 15f; maxLines = 1; isSingleLine = true; ellipsize = TextUtils.TruncateAt.MARQUEE; marqueeRepeatLimit = -1; isSelected = true }
        sub.apply { setTextColor(0xB3FFFFFF.toInt()); textSize = 12f; maxLines = 1; isSingleLine = true; ellipsize = TextUtils.TruncateAt.MARQUEE; marqueeRepeatLimit = -1; isSelected = true }
        right.apply { setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD; fontFeatureSettings = "tnum"; textSize = 13f }
        icon.scaleType = ImageView.ScaleType.CENTER_CROP
        icon.clipToOutline = true
        icon.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, v.width * iconR) }
        }
        bar.progressTintList = ColorStateList.valueOf(Color.WHITE)
        bar.progressBackgroundTintList = ColorStateList.valueOf(0x55FFFFFF)
        bar.max = 1000
        bar.thumb = GradientDrawable().apply { shape = GradientDrawable.OVAL; setSize(dp(11), dp(11)); setColor(Color.WHITE) }
        bar.splitTrack = false
        bar.setPadding(dp(6), 0, dp(6), 0)
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {}
            override fun onStartTrackingTouch(s: SeekBar) { seeking = true }
            override fun onStopTrackingTouch(s: SeekBar) { seeking = false; info?.onSeek?.invoke(s.progress / 1000f) }
        })
        buttons.gravity = Gravity.CENTER

        tagV.apply { typeface = Typeface.DEFAULT_BOLD; letterSpacing = 0.08f; maxLines = 1 }
        texts.addView(tagV); texts.addView(title); texts.addView(sub)
        row.addView(icon)
        row.addView(texts, LinearLayout.LayoutParams(0, WRAP, 1f))
        row.addView(spacer, LinearLayout.LayoutParams(0, 1, 1f))
        row.addView(eq, LinearLayout.LayoutParams(dp(18), dp(14)).apply { marginEnd = dp(6) })
        row.addView(right)
        row.addView(dot, LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginStart = dp(6) })
        dot.background = GradientDrawable().apply { shape = GradientDrawable.OVAL }
        card.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))
        card.addView(bar, LinearLayout.LayoutParams(MATCH, dp(20)).apply { topMargin = dp(8) })
        tL.apply { setTextColor(0x99FFFFFF.toInt()); fontFeatureSettings = "tnum"; textSize = 10f }
        tR.apply { setTextColor(0x99FFFFFF.toInt()); fontFeatureSettings = "tnum"; textSize = 10f; gravity = Gravity.RIGHT }
        timeRow.addView(tL, LinearLayout.LayoutParams(0, WRAP, 1f))
        timeRow.addView(tR, LinearLayout.LayoutParams(0, WRAP, 1f))
        timeRow.setPadding(dp(6), 0, dp(6), 0)
        timeRow.visibility = View.GONE
        card.addView(timeRow, LinearLayout.LayoutParams(MATCH, WRAP))
        card.addView(buttons, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(6) })

        // khung trả lời nhanh
        replyBox.orientation = LinearLayout.VERTICAL
        quick.gravity = Gravity.CENTER_VERTICAL
        val inRow = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
        input.apply {
            setTextColor(Color.WHITE); setHintTextColor(0x88FFFFFF.toInt())
            textSize = 14f * p.scale / 100f
            maxLines = 1
            imeOptions = EditorInfo.IME_ACTION_SEND
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            background = GradientDrawable().apply {
                cornerRadius = dp(40).toFloat(); setColor(0x26FFFFFF); setStroke(maxOf(1, dpRaw(1)), 0x40FFFFFF)
            }
            setPadding(dp(14), dp(7), dp(14), dp(7))
            setOnEditorActionListener { _, a, _ -> if (a == EditorInfo.IME_ACTION_SEND) { sendText(text.toString().trim()); true } else false }
        }
        inRow.addView(chip("✕", 0x30FFFFFF, glyph = true) { endReply() }, LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(6) })
        inRow.addView(input, LinearLayout.LayoutParams(0, WRAP, 1f))
        inRow.addView(chip("➤", Color.WHITE, Color.BLACK, glyph = true) { sendText(input.text.toString().trim()) },
            LinearLayout.LayoutParams(dp(40), dp(34)).apply { marginStart = dp(6) })
        replyBox.addView(quick, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) })
        replyBox.addView(inRow, LinearLayout.LayoutParams(MATCH, WRAP))
        replyBox.visibility = View.GONE
        card.addView(replyBox, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
        card.setOnClickListener { tap() }
        card.setOnLongClickListener {
            card.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            if (!expanded) { val hold = info?.onHold; if (hold != null) hold() else onLongPress?.invoke() }; true
        }
        val gd = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                val swipe = info?.onSwipe ?: return false
                if (Math.abs(vx) > 900 && Math.abs(vx) > 2 * Math.abs(vy)) {
                    card.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                    swipe(if (vx < 0) 1 else -1)
                    card.animate().translationX(if (vx < 0) -dp(14).toFloat() else dp(14).toFloat()).setDuration(90)
                        .withEndAction {
                            card.animate().translationX(0f).setDuration(350).setInterpolator(OvershootInterpolator(3f)).start()
                        }.start()
                    return true
                }
                return false
            }
        })
        card.setOnTouchListener { v, e ->
            gd.onTouchEvent(e)
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    bg.glint(e.x, e.y)
                    v.animate().scaleX(0.94f).scaleY(0.94f).setDuration(110).start()
                }
                android.view.MotionEvent.ACTION_MOVE -> bg.glint(e.x, e.y)
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL ->
                    { bg.fadeGlint(); v.animate().scaleX(1f).scaleY(1f).setDuration(420).setInterpolator(OvershootInterpolator(3.5f)).start() }
            }
            false
        }
        addView(card, LayoutParams(dpRaw(p.width), dpRaw(p.height), Gravity.CENTER_HORIZONTAL))
        applyStyle()
        render(null, false, animate = false)
    }

    fun applyStyle() {
        val k = p.scale / 100f
        title.textSize = 15f * k; sub.textSize = 12f * k; right.textSize = 13f * k; tagV.textSize = 10f * k; tL.textSize = 10f * k; tR.textSize = 10f * k
        paint(info, expanded)
        labels = emptyList()
    }

    private fun tap() {
        val i = info ?: return
        if (replying) return
        card.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        if (!expanded) onToggle?.invoke(true) else { i.onOpen?.invoke(); onToggle?.invoke(false) }
    }

    private fun chip(l: String, col: Int, textCol: Int = Color.WHITE, glyph: Boolean = false, click: () -> Unit) =
        TextView(context).apply {
            text = l; gravity = Gravity.CENTER
            textSize = (if (glyph) 18f else 13f) * p.scale / 100f
            setTextColor(textCol)
            background = GradientDrawable().apply { cornerRadius = dp(40).toFloat(); setColor(col); setStroke(maxOf(1, dpRaw(1)), 0x40FFFFFF) }
            if (!glyph) setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener { performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); click() }
        }

    /** Mở khung trả lời nhanh ngay trên đảo. */
    fun startReply() {
        val r = info?.reply ?: return
        replying = true
        input.hint = r.hint
        input.setText("")
        quick.removeAllViews()
        listOf("👍", "Ok", "Cảm ơn", "Tí nhắn lại").forEach { s ->
            quick.addView(chip(s, 0x30FFFFFF) { sendText(s) }, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(6) })
        }
        onReplyMode?.invoke(true)
        render(info, true)
        input.postDelayed({
            input.requestFocus()
            context.getSystemService(InputMethodManager::class.java)?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
        }, 200)
    }

    fun endReply() {
        if (!replying) return
        replying = false
        hideKb()
        input.setText("")
        onReplyMode?.invoke(false)
        render(info, expanded)
    }

    private fun hideKb() {
        context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(input.windowToken, 0)
    }

    private fun sendText(t: String) {
        if (t.isEmpty()) return
        if (info?.reply?.send?.invoke(t) == true) endReply() else input.hint = "Gửi thất bại, thử lại"
    }

    /** Hiệu ứng tin nhắn đến: chữ hiện dần và avatar bật nảy. */
    private fun fx(i: Info) {
        val s = i.sub
        typing?.cancel()
        if (s.isNotEmpty()) {
            typing = ValueAnimator.ofInt(0, s.length).apply {
                duration = (s.length * 22L).coerceIn(250L, 800L)
                addUpdateListener { sub.text = s.substring(0, it.animatedValue as Int) }
                start()
            }
        }
        icon.scaleX = 0f; icon.scaleY = 0f
        icon.animate().scaleX(1f).scaleY(1f).setDuration(450).setInterpolator(OvershootInterpolator(3f)).start()
    }

    /** Ảnh bìa quay như đĩa than khi đang phát nhạc, dừng êm khi tạm dừng. */
    private fun spin(on: Boolean) {
        if (on) {
            if (spinAnim?.isRunning == true) return
            settle?.cancel()
            val from = icon.rotation % 360f
            spinAnim = ValueAnimator.ofFloat(from, from + 360f).apply {
                duration = 9000
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener { icon.rotation = it.animatedValue as Float }
                start()
            }
        } else if (spinAnim != null) {
            spinAnim?.cancel(); spinAnim = null
            val from = icon.rotation % 360f
            settle = ValueAnimator.ofFloat(from, 360f).apply {
                duration = ((360f - from) / 360f * 600f).toLong().coerceAtLeast(120L)
                addUpdateListener { icon.rotation = it.animatedValue as Float }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(a: Animator) { icon.rotation = 0f }
                })
                start()
            }
        }
    }

    /** Hoạt ảnh nhẹ cho icon đáng yêu khi đảo đang rảnh. */
    private fun mascotFx(on: Boolean) {
        val mode = p.mascotAnim
        if (!on || mode == 0) {
            if (mascotAnim != null) {
                mascotAnim?.cancel(); mascotAnim = null; mascotMode = -1
                icon.scaleX = 1f; icon.scaleY = 1f; icon.rotation = 0f; icon.translationY = 0f
            }
            return
        }
        if (mascotAnim?.isRunning == true && mascotMode == mode) return
        mascotAnim?.cancel()
        mascotMode = mode
        mascotAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2200
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener {
                val f = it.animatedValue as Float
                icon.scaleX = 1f; icon.scaleY = 1f; icon.rotation = 0f; icon.translationY = 0f
                when (mode) {
                    1 -> { val s = 1f + 0.10f * Math.sin(f * 2 * Math.PI).toFloat(); icon.scaleX = s; icon.scaleY = s }
                    2 -> if (f < 0.3f) icon.rotation = 14f * Math.sin(f / 0.3f * 4 * Math.PI).toFloat()
                    3 -> icon.translationY = -dpRaw(2) * Math.abs(Math.sin(f * 2 * Math.PI)).toFloat()
                }
            }
            start()
        }
    }

    private fun setR(r: Float) { bg.cornerRadius = r; mask.cornerRadius = r }

    private fun mix(a: Int, b: Int, t: Float): Int {
        fun ch(x: Int, s: Int) = (x shr s) and 0xFF
        fun m(s: Int) = (ch(a, s) + (ch(b, s) - ch(a, s)) * t).toInt()
        return (ch(a, 24) shl 24) or (m(16) shl 16) or (m(8) shl 8) or m(0)
    }

    /** Nền: đặc khi thu nhỏ, chuyển sắc nhẹ theo màu chủ đề khi mở rộng. */
    private fun paint(i: Info?, full: Boolean) {
        bg.glass = p.glass
        val k = if (!p.glass) 1f else if (full) 0.62f else 0.88f
        val base = (p.color and 0xFFFFFF) or (((p.alpha * 255 / 100) * k).toInt() shl 24)
        if (full && i != null && i.glow != 0 && p.glow) {
            bg.orientation = GradientDrawable.Orientation.TOP_BOTTOM
            bg.colors = intArrayOf(mix(base, i.glow, 0.30f), base)
        } else bg.setColor(base)
    }

    private fun pulse() {
        card.scaleX = 0.93f; card.scaleY = 0.93f
        card.animate().scaleX(1f).scaleY(1f).setDuration(450).setInterpolator(OvershootInterpolator(3f)).start()
        card.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    override fun onDetachedFromWindow() { glowAnim?.cancel(); mascotAnim?.cancel(); spinAnim?.cancel(); settle?.cancel(); super.onDetachedFromWindow() }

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
        if (replying && i?.reply == null) { replying = false; hideKb(); onReplyMode?.invoke(false) }
        mascotFx(i == null && p.mascot.isNotEmpty())
        spin(i?.spin == true)
        val full = i != null && expand
        expanded = full
        paint(i, full)
        val key = (i?.title ?: "") + (if (i?.fx == true) i.sub else "")
        if (i != null && animate && key != lastKey) { pulse(); if (i.fx) fx(i) }
        lastKey = key
        row.visibility = if (i == null && (p.mascot.isEmpty() || vertical)) View.GONE else View.VISIBLE
        if (i != null) {
            icon.setImageDrawable(i.icon)
            title.text = i.title
            sub.text = i.sub
            sub.visibility = if (i.sub.isEmpty()) View.GONE else View.VISIBLE
            right.text = i.right
            right.visibility = if (i.right.isEmpty()) View.GONE else View.VISIBLE
            eq.visibility = if (i.wave) View.VISIBLE else View.GONE
            setGlow(i.glow)
            tagV.text = i.tag
            tagV.visibility = if (full && i.tag.isNotEmpty()) View.VISIBLE else View.GONE
            tagV.setTextColor(if (i.glow != 0) (i.glow and 0xFFFFFF) or 0xE6000000.toInt() else 0x99FFFFFF.toInt())
            val accent = if (i.glow != 0) i.glow else Color.WHITE
            bar.progressTintList = ColorStateList.valueOf(accent)
            (dot.background as GradientDrawable).setColor(accent); eq.tint = accent
            dot.visibility = if (!full && i.right.isEmpty() && !i.wave) View.VISIBLE else View.GONE
            bar.visibility = if (full && i.progress >= 0f) View.VISIBLE else View.GONE
            if (!seeking) bar.progress = (i.progress.coerceIn(0f, 1f) * 1000).toInt()
            bar.isEnabled = i.onSeek != null
            bar.thumb?.alpha = if (i.onSeek != null) 255 else 0
            tL.text = i.timeL; tR.text = i.timeR
            timeRow.visibility = if (full && i.timeL.isNotEmpty()) View.VISIBLE else View.GONE
            val newLabels = if (full) i.actions.map { it.label } else emptyList()
            if (newLabels != labels) {
                labels = newLabels
                buttons.removeAllViews()
                newLabels.forEachIndexed { idx, l ->
                    val glyph = l.length <= 2
                    val low = l.lowercase()
                    val main = l == "⏸" || l == "▶"
                    val col = when {
                        main -> Color.WHITE
                        listOf("từ chối", "decline", "reject", "dismiss", "bỏ qua").any { low.contains(it) } -> 0xFFFF453A.toInt()
                        listOf("trả lời", "answer", "accept", "nghe").any { low.contains(it) } -> 0xFF30D158.toInt()
                        else -> 0x30FFFFFF
                    }
                    buttons.addView(TextView(context).apply {
                        text = l
                        gravity = Gravity.CENTER
                        textSize = (if (glyph) 20f else 14f) * p.scale / 100f
                        setTypeface(typeface, if (glyph) Typeface.NORMAL else Typeface.BOLD)
                        setTextColor(if (main) Color.BLACK else Color.WHITE)
                        background = GradientDrawable().apply { cornerRadius = dp(40).toFloat(); setColor(col); setStroke(maxOf(1, dpRaw(1)), 0x40FFFFFF) }
                        if (!glyph) setPadding(dp(16), dp(6), dp(16), dp(6))
                        setOnClickListener {
                            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            info?.actions?.getOrNull(idx)?.run?.invoke()
                        }
                    }, LinearLayout.LayoutParams(if (glyph) dp(46) else WRAP, if (glyph) dp(36) else WRAP)
                        .apply { marginStart = dp(5); marginEnd = dp(5) })
                }
            }
            buttons.visibility = if (full && !replying && i.actions.isNotEmpty()) View.VISIBLE else View.GONE
            replyBox.visibility = if (full && replying && i.reply != null) View.VISIBLE else View.GONE
        } else {
            labels = emptyList(); buttons.removeAllViews(); setGlow(0); replyBox.visibility = View.GONE
            if (p.mascot.isNotEmpty()) {
                icon.setImageDrawable(emoji(context, p.mascot, false))
                right.visibility = View.GONE; eq.visibility = View.GONE; dot.visibility = View.GONE
            }
            bar.visibility = View.GONE; buttons.visibility = View.GONE; timeRow.visibility = View.GONE
        }
        texts.visibility = if (full) View.VISIBLE else View.GONE
        spacer.visibility = if (full) View.GONE else View.VISIBLE
        val isz = if (full) dp(44) else (dpRaw(p.height) * 0.64f).toInt()
        iconR = if (full && info?.spin != true) 0.3f else 0.5f
        icon.invalidateOutline()
        icon.layoutParams = LinearLayout.LayoutParams(isz, isz).apply { marginEnd = if (full) dp(12) else 0 }
        eq.layoutParams = LinearLayout.LayoutParams(if (full) dp(20) else (isz * 0.9f).toInt(), if (full) dp(16) else (isz * 0.7f).toInt())
            .apply { marginEnd = dp(6) }
        if (full) card.setPadding(dp(16), dp(12), dp(16), dp(14)) else card.setPadding(dp(12), 0, dp(12), 0)

        val sw = resources.displayMetrics.widthPixels
        val tw = when {
            i == null -> if (vertical) dpRaw(p.height) else dpRaw(p.width)
            !full -> dpRaw(p.width) + dp(70)
            else -> minOf(sw - dp(24), dp(380))
        }
        val th = if (full) {
            card.measure(
                View.MeasureSpec.makeMeasureSpec(tw, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            card.measuredHeight
        } else if (i == null && vertical) dpRaw(p.width) else dpRaw(p.height)
        val tr = if (full) minOf(dp(p.corner).toFloat(), th / 2f) else th / 2f

        card.visibility = if (i == null && (!p.idle || hideIdle)) View.INVISIBLE else View.VISIBLE
        val lp = card.layoutParams as LayoutParams
        val w0 = lp.width; val h0 = lp.height; val r0 = bg.cornerRadius
        if (w0 == tw && h0 == th && r0 == tr) return
        anim?.cancel()
        if (!animate) {
            lp.width = tw; lp.height = th; setR(tr); card.layoutParams = lp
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
                setR((r0 + (tr - r0) * f.coerceIn(0f, 1f)).coerceAtLeast(0f))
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
    var tint = Color.WHITE
    override fun onDraw(cv: Canvas) {
        pt.color = tint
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

/** Nền "Liquid Glass": kính trong, viền sáng chéo, vệt phản chiếu phía trên và điểm sáng theo ngón tay. */
class GlassDrawable(private val d: Float) : GradientDrawable() {
    var glass = true
    private var gx = 0f
    private var gy = 0f
    private var ga = 0f
    private var fade: ValueAnimator? = null
    private val sheen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val glintP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rf = RectF()

    fun glint(x: Float, y: Float) { fade?.cancel(); gx = x; gy = y; ga = 1f; invalidateSelf() }

    fun fadeGlint() {
        fade?.cancel()
        fade = ValueAnimator.ofFloat(ga, 0f).apply {
            duration = 600
            addUpdateListener { ga = it.animatedValue as Float; invalidateSelf() }
            start()
        }
    }

    override fun draw(c: Canvas) {
        super.draw(c)
        if (!glass) return
        val b = bounds
        if (b.width() < 4 || b.height() < 4) return
        rf.set(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat())
        val rad = cornerRadius.coerceAtMost(minOf(rf.width(), rf.height()) / 2f)

        // 1. vệt sáng phản chiếu từ trên xuống
        sheen.shader = LinearGradient(0f, rf.top, 0f, rf.bottom,
            intArrayOf(0x40FFFFFF, 0x10FFFFFF, 0x00FFFFFF, 0x18FFFFFF), floatArrayOf(0f, 0.3f, 0.65f, 1f), Shader.TileMode.CLAMP)
        c.drawRoundRect(rf, rad, rad, sheen)

        // 2. viền sáng chéo (sáng ở góc trên trái và dưới phải)
        val sw = d * 1.2f
        val ins = sw / 2f
        rim.strokeWidth = sw
        rim.shader = LinearGradient(rf.left, rf.top, rf.right, rf.bottom,
            intArrayOf(0xD9FFFFFF.toInt(), 0x14FFFFFF, 0x14FFFFFF, 0x99FFFFFF.toInt()), floatArrayOf(0f, 0.4f, 0.62f, 1f), Shader.TileMode.CLAMP)
        val r1 = (rad - ins).coerceAtLeast(0f)
        c.drawRoundRect(rf.left + ins, rf.top + ins, rf.right - ins, rf.bottom - ins, r1, r1, rim)

        // 3. đường sáng mảnh bên trong, tạo độ dày cho kính
        val ins2 = d * 2.4f
        rim.strokeWidth = d * 0.8f
        rim.shader = LinearGradient(0f, rf.top, 0f, rf.bottom,
            intArrayOf(0x55FFFFFF, 0x00FFFFFF, 0x00FFFFFF, 0x22FFFFFF), floatArrayOf(0f, 0.45f, 0.7f, 1f), Shader.TileMode.CLAMP)
        val r2 = (rad - ins2).coerceAtLeast(0f)
        if (rf.width() > ins2 * 3 && rf.height() > ins2 * 3)
            c.drawRoundRect(rf.left + ins2, rf.top + ins2, rf.right - ins2, rf.bottom - ins2, r2, r2, rim)

        // 4. điểm sáng chạy theo ngón tay
        if (ga > 0.01f) {
            val r = maxOf(rf.width(), rf.height()) * 0.55f
            glintP.shader = RadialGradient(rf.left + gx, rf.top + gy, r,
                intArrayOf(((0x55 * ga).toInt() shl 24) or 0xFFFFFF, 0x00FFFFFF), null, Shader.TileMode.CLAMP)
            c.drawRoundRect(rf, rad, rad, glintP)
        }
    }
}
