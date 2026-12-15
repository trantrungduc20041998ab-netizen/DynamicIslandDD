package com.example.dynamicisland

import android.app.Notification
import android.app.RemoteInput
import android.os.Bundle
import androidx.core.app.NotificationCompat
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.Gravity
import android.view.Surface
import android.view.View
import android.view.WindowManager

class IslandService : NotificationListenerService() {
    companion object { @Volatile var instance: IslandService? = null }

    private val prefs by lazy { Prefs(this) }
    private val h = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var view: IslandView? = null

    private var callSbn: StatusBarNotification? = null
    private var navSbn: StatusBarNotification? = null
    private var fullShown = false
    private var replying = false
    private var msgCount = 0
    private var transientKey = ""
    val features by lazy { Features(this, prefs) }
    private var transient: Info? = null
    private var timerSbn: StatusBarNotification? = null
    private var controller: MediaController? = null
    private var sessions: List<MediaController> = emptyList()
    private var msm: MediaSessionManager? = null
    private var lastPlayingAt = 0L
    private var userExpand = false
    private var forceExpand = false
    private var lastPlugged: Boolean? = null
    private var lowWarned = false
    private val cn by lazy { ComponentName(this, IslandService::class.java) }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    // ---------- vòng đời ----------
    override fun onListenerConnected() { instance = this; h.post { setup() } }
    override fun onListenerDisconnected() {
        teardown()
        try { requestRebind(cn) } catch (_: Exception) {}
    }
    override fun onDestroy() { teardown(); instance = null; super.onDestroy() }

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        h.post {
            view?.applyStyle()
            applyPlacement()
            refresh()
        }
    }

    // ---------- vị trí theo hướng màn hình ----------
    private val dl = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
        override fun onDisplayChanged(id: Int) {
            if (id == Display.DEFAULT_DISPLAY) h.postDelayed({ applyPlacement() }, 150)
        }
    }

    /** Dọc/ngang: khi xoay ngang, đảo đi theo camera (cạnh trái hoặc phải), giữ phía trên hoặc ẩn. */
    fun applyPlacement() {
        val v = view ?: return
        val lp = v.layoutParams as? WindowManager.LayoutParams ?: return
        val rot = try { getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).rotation } catch (_: Exception) { Surface.ROTATION_0 }
        val land = rot == Surface.ROTATION_90 || rot == Surface.ROTATION_270
        val mode = prefs.landscape
        v.visibility = if (land && mode == 2) View.GONE else View.VISIBLE
        val follow = land && mode == 0
        v.vertical = follow
        lp.x = 0; lp.y = 0
        when {
            follow && rot == Surface.ROTATION_90 -> { lp.gravity = Gravity.LEFT or Gravity.CENTER_VERTICAL; lp.x = dp(prefs.top) }
            follow -> { lp.gravity = Gravity.RIGHT or Gravity.CENTER_VERTICAL; lp.x = dp(prefs.top) }
            rot == Surface.ROTATION_180 -> { lp.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; lp.y = dp(prefs.top) }
            else -> { lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; lp.y = dp(prefs.top) }
        }
        try { wm?.updateViewLayout(v, lp) } catch (_: Exception) {}
        refresh()
    }

    /** Gọi khi bật/tắt Dịch vụ hỗ trợ: dựng lại cửa sổ đảo với loại cửa sổ phù hợp. */
    fun rehost() {
        teardown()
        h.post { setup() }
    }

    fun setup() {
        if (view != null || (!Settings.canDrawOverlays(this) && IslandAccess.instance == null)) return
        val acc = IslandAccess.instance
        // Có Dịch vụ hỗ trợ: vẽ bằng cửa sổ accessibility để đảo hiện được cả trên màn hình khóa
        val w = (acc ?: this).getSystemService(WindowManager::class.java)
        val v = IslandView(this, prefs)
        v.onToggle = { e -> userExpand = e; forceExpand = false; refresh() }
        v.onLongPress = { features.toggleTorch() }
        v.onReplyMode = { on ->
            replying = on
            setFocusable(on)
            if (!on) { h.removeCallbacks(clearTransient); h.postDelayed(clearTransient, 1500) }
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            if (acc != null) WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY else WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(prefs.top)
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        w.addView(v, lp)
        wm = w; view = v
        try { getSystemService(DisplayManager::class.java).registerDisplayListener(dl, h) } catch (_: Exception) {}
        applyPlacement()
        prefs.sp.registerOnSharedPreferenceChangeListener(prefListener)
        registerReceiver(battery, IntentFilter(Intent.ACTION_BATTERY_CHANGED), Context.RECEIVER_NOT_EXPORTED)
        try {
            val m = getSystemService(MediaSessionManager::class.java)
            msm = m
            m.addOnActiveSessionsChangedListener(sessionsListener, cn)
            pick(m.getActiveSessions(cn))
        } catch (_: SecurityException) {}
        h.post(tick)
        features.start()
        refresh()
    }

    private fun teardown() {
        try { getSystemService(DisplayManager::class.java).unregisterDisplayListener(dl) } catch (_: Exception) {}
        features.stop()
        h.removeCallbacksAndMessages(null)
        try { prefs.sp.unregisterOnSharedPreferenceChangeListener(prefListener) } catch (_: Exception) {}
        try { unregisterReceiver(battery) } catch (_: Exception) {}
        try { msm?.removeOnActiveSessionsChangedListener(sessionsListener) } catch (_: Exception) {}
        controller?.unregisterCallback(mcb); controller = null
        view?.let { try { wm?.removeView(it) } catch (_: Exception) {} }
        view = null
    }

    // ---------- hiển thị ----------
    fun refresh() {
        val v = view ?: return
        val game = features.game
        val info = pickInfo()
        if (info == null) { userExpand = false; forceExpand = false }
        v.hideIdle = game && prefs.hideInGame
        v.render(info, info != null && ((forceExpand && (!game || callSbn != null)) || userExpand))
    }

    // Smart Island: chọn nội dung theo ngữ cảnh và công tắc người dùng
    private fun pickInfo(): Info? {
        (if (prefs.on("call")) callInfo() else null)?.let { return it }
        transient?.let { return it }
        if (features.game) return timerInfo()   // đang chơi game: chỉ giữ hẹn giờ
        return (if (prefs.on("nav")) navInfo() else null)
            ?: (if (prefs.on("timer")) timerInfo() else null)
            ?: (if (prefs.on("music")) mediaInfo() else null)
    }

    fun showTransient(i: Info, ms: Long = 4500) {
        transient = i
        forceExpand = true
        h.removeCallbacks(clearTransient)
        h.postDelayed(clearTransient, ms)
        refresh()
    }

    private val clearTransient = Runnable {
        if (replying) return@Runnable
        transient = null
        msgCount = 0; transientKey = ""
        userExpand = false
        forceExpand = callSbn != null
        refresh()
    }

    fun demo() {
        showTransient(Info(emoji(this, "💬"), "Tin nhắn thử", "Xin chào từ Dynamic Island!", tag = "THỬ NGHIỆM"))
    }

    private val tick = object : Runnable {
        override fun run() {
            val playing = controller?.playbackState?.state == PlaybackState.STATE_PLAYING
            if (!playing) sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }?.let { switchTo(it) }
            if (timerSbn != null || callSbn != null || navSbn != null || playing) refresh()
            h.postDelayed(this, 1000)
        }
    }

    // ---------- nhạc ----------
    private val mcb = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) { refresh() }
        override fun onMetadataChanged(metadata: MediaMetadata?) { refresh() }
    }
    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { pick(it) }

    private fun pick(list: List<MediaController>?) {
        sessions = list ?: emptyList()
        switchTo(sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: sessions.firstOrNull())
    }

    private fun switchTo(c: MediaController?) {
        if (c === controller) return
        controller?.unregisterCallback(mcb)
        controller = c
        c?.registerCallback(mcb)
        refresh()
    }

    private var artKey = ""
    private var artColor = 0

    private fun bitmapOf(d: Drawable): Bitmap {
        val b = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, 48, 48); d.draw(Canvas(b))
        return b
    }

    /** Màu chủ đạo của ảnh bìa (ưu tiên vùng rực, sáng) để nhuộm đảo. */
    private fun accentOf(bm: Bitmap?, key: String): Int {
        artKey = key
        artColor = 0
        if (bm == null) return 0
        try {
            val sm = Bitmap.createScaledBitmap(bm, 24, 24, true)
            val hsv = FloatArray(3)
            var r = 0f; var g = 0f; var b = 0f; var ws = 0f
            for (x in 0 until 24) for (y in 0 until 24) {
                val px = sm.getPixel(x, y)
                Color.colorToHSV(px, hsv)
                val w = hsv[1] * hsv[1] * hsv[2] + 0.01f
                r += Color.red(px) * w; g += Color.green(px) * w; b += Color.blue(px) * w; ws += w
            }
            Color.colorToHSV(Color.rgb((r / ws).toInt(), (g / ws).toInt(), (b / ws).toInt()), hsv)
            if (hsv[1] < 0.12f) artColor = 0xFFDDDDDD.toInt()
            else { hsv[1] = maxOf(hsv[1], 0.55f); hsv[2] = maxOf(hsv[2], 0.9f); artColor = Color.HSVToColor(hsv) }
        } catch (_: Exception) {}
        return artColor
    }

    private fun togglePlay() {
        val t = controller?.transportControls ?: return
        if (controller?.playbackState?.state == PlaybackState.STATE_PLAYING) t.pause() else t.play()
    }

    private fun mediaInfo(): Info? {
        val c = controller ?: return null
        val s = c.playbackState ?: return null
        val md = c.metadata ?: return null
        val now = SystemClock.elapsedRealtime()
        val playing = s.state == PlaybackState.STATE_PLAYING
        if (playing) lastPlayingAt = now
        else if (s.state != PlaybackState.STATE_PAUSED || now - lastPlayingAt > 30000) return null
        val title = md.getString(MediaMetadata.METADATA_KEY_TITLE) ?: return null
        val artist = md.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: md.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST) ?: ""
        val pk = c.packageName
        // YouTube / YouTube Music thường không có ảnh bìa: dùng ảnh hiển thị, không có thì dùng icon ứng dụng
        val art = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        val appIcon = if (art == null) try { packageManager.getApplicationIcon(pk) } catch (_: Exception) { null } else null
        val key = "$pk|$title|$artist"
        val accent = if (key == artKey) artColor else accentOf(art ?: appIcon?.let { bitmapOf(it) }, key)
        val dur = md.getLong(MediaMetadata.METADATA_KEY_DURATION)
        val pos = if (playing) s.position + ((now - s.lastPositionUpdateTime) * s.playbackSpeed).toLong() else s.position
        val cur = pos.coerceIn(0L, if (dur > 0) dur else maxOf(pos, 0L))
        return Info(
            icon = art?.let { BitmapDrawable(resources, it) } ?: appIcon ?: emoji(this, "🎵"),
            title = title, sub = artist,
            tag = appLabel(pk).ifEmpty { "ĐANG PHÁT" },
            right = if (playing) "" else "⏸",
            wave = playing, spin = playing, fx = true,
            glow = if (accent != 0) accent else PURPLE,
            progress = if (dur > 0) cur.toFloat() / dur else -1f,
            timeL = if (dur > 0) fmt(cur / 1000) else "",
            timeR = if (dur > 0) "-" + fmt((dur - cur).coerceAtLeast(0L) / 1000) else "",
            onSeek = { f -> if (dur > 0) controller?.transportControls?.seekTo((dur * f).toLong()) },
            onSwipe = { d ->
                val t = controller?.transportControls
                if (d > 0) t?.skipToNext() else t?.skipToPrevious()
            },
            onHold = { togglePlay() },
            actions = listOf(
                Action("⏮") { controller?.transportControls?.skipToPrevious() },
                Action(if (playing) "⏸" else "▶") { togglePlay() },
                Action("⏭") { controller?.transportControls?.skipToNext() }
            )
        )
    }

    // ---------- hẹn giờ ----------
    private fun timerInfo(): Info? {
        val s = timerSbn ?: return null
        val n = s.notification
        val down = n.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN)
        val diff = if (down) n.`when` - System.currentTimeMillis() else System.currentTimeMillis() - n.`when`
        val sec = (diff.coerceAtLeast(0) / 1000)
        val t = if (sec >= 3600) "%d:%02d:%02d".format(sec / 3600, sec % 3600 / 60, sec % 60) else "%02d:%02d".format(sec / 60, sec % 60)
        return Info(emoji(this, "⏱"), n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: "Hẹn giờ", "", t, onOpen = open(n), tag = "HẸN GIỜ", glow = ORANGE)
    }

    // ---------- cuộc gọi & chỉ đường ----------
    private fun fmt(sec: Long) =
        if (sec >= 3600) "%d:%02d:%02d".format(sec / 3600, sec % 3600 / 60, sec % 60)
        else "%02d:%02d".format(sec / 60, sec % 60)

    private fun callInfo(): Info? {
        val s = callSbn ?: return null
        val n = s.notification
        val chrono = n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)
        val title = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val text = n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
        return Info(
            iconOf(s), title,
            if (chrono) "Đang gọi" else text.ifEmpty { "Cuộc gọi đến" },
            if (chrono) fmt(((System.currentTimeMillis() - n.`when`) / 1000).coerceAtLeast(0)) else "📞",
            actions = actionsOf(n), onOpen = open(n), glow = if (chrono) GREEN else BLUE, tag = if (chrono) "ĐANG GỌI" else "CUỘC GỌI ĐẾN"
        )
    }

    private fun navInfo(): Info? {
        val s = navSbn ?: return null
        val n = s.notification
        val t = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: return null
        val sub = listOf(n.extras.getCharSequence(Notification.EXTRA_TEXT), n.extras.getCharSequence(Notification.EXTRA_SUB_TEXT))
            .filterNotNull().joinToString(" · ")
        return Info(iconOf(s), t, sub, "🧭", onOpen = open(n), glow = BLUE, tag = "CHỈ ĐƯỜNG")
    }

    // ---------- pin ----------
    private val battery = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (!prefs.on("battery")) return
            val s = this@IslandService
            val pct = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            if (lastPlugged == false && plugged)
                showTransient(Info(emoji(s, "⚡"), "Đang sạc", "Pin $pct%", "$pct%", pct / 100f, glow = GREEN, tag = "PIN"))
            if (pct <= 20 && !plugged && !lowWarned) {
                lowWarned = true
                showTransient(Info(emoji(s, "🪫"), "Pin yếu", "Còn $pct%", "$pct%", pct / 100f, glow = RED, tag = "PIN"))
            }
            if (pct > 25 || plugged) lowWarned = false
            if (pct >= 100 && plugged && !fullShown) {
                fullShown = true
                showTransient(Info(emoji(s, "🔋"), "Pin đầy", "Đã sạc 100%", "100%", 1f, glow = GREEN, tag = "PIN"))
            }
            if (pct < 98) fullShown = false
            lastPlugged = plugged
        }
    }

    // ---------- thông báo / cuộc gọi ----------
    private fun open(n: Notification): (() -> Unit)? {
        val pi = n.contentIntent ?: return null
        return { try { pi.send() } catch (_: Exception) {} }
    }

    private fun actionsOf(n: Notification): List<Action> =
        (n.actions ?: emptyArray()).take(2).map { a ->
            Action(a.title.toString()) { try { a.actionIntent.send() } catch (_: Exception) {} }
        }

    /** Cho phép/không cho phép cửa sổ đảo nhận bàn phím (chỉ bật khi đang soạn trả lời). */
    private fun setFocusable(on: Boolean) {
        val v = view ?: return
        val lp = v.layoutParams as? WindowManager.LayoutParams ?: return
        lp.flags = if (on) lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        else lp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        wm?.updateViewLayout(v, lp)
    }

    private fun sendReply(a: Notification.Action, msg: String): Boolean = try {
        val ris = a.remoteInputs
        val ri = ris.first { it.allowFreeFormInput }
        val i = Intent()
        RemoteInput.addResultsToIntent(ris, i, Bundle().apply { putCharSequence(ri.resultKey, msg) })
        a.actionIntent.send(this, 0, i)
        true
    } catch (_: Exception) { false }

    /** Tin nhắn: lấy người gửi/nhóm và nội dung mới nhất, gắn nút Trả lời nếu app cho phép. */
    private fun messageInfo(sbn: StatusBarNotification, title: String, text: String): Info {
        val n = sbn.notification
        val pk = sbn.packageName
        var who = title
        var body = text
        try {
            val ms = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)
            val last = ms?.messages?.lastOrNull()
            if (ms != null && last != null) {
                body = last.text?.toString() ?: body
                val sender = last.person?.name?.toString()
                val conv = ms.conversationTitle?.toString()
                if (conv != null) { who = conv; if (sender != null) body = "$sender: $body" }
                else if (sender != null) who = sender
            }
        } catch (_: Exception) {}
        val act = (n.actions ?: emptyArray()).firstOrNull { a -> a.remoteInputs?.any { it.allowFreeFormInput } == true }
        val key = "$pk|$who"
        msgCount = if (transient != null && key == transientKey) msgCount + 1 else 1
        transientKey = key
        val reply = act?.let { a ->
            Reply("Trả lời $who") { msg ->
                val ok = sendReply(a, msg)
                if (ok) h.post { showTransient(Info(emoji(this, "✓"), "Đã gửi", "Tới $who", glow = GREEN, tag = "TRẢ LỜI"), 2500) }
                ok
            }
        }
        val actions = ArrayList<Action>()
        if (reply != null) actions.add(Action("Trả lời") { view?.startReply() })
        actions.add(Action("Mở") { open(n)?.invoke() })
        return Info(iconOf(sbn), who, body, if (msgCount > 1) "+${msgCount - 1}" else "",
            actions = actions, onOpen = open(n), glow = BRAND[pk] ?: BLUE, tag = appLabel(pk), reply = reply, fx = true)
    }

    private fun appLabel(pk: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pk, 0)).toString().uppercase()
    } catch (_: Exception) { "" }

    private fun iconOf(sbn: StatusBarNotification): Drawable? = try {
        sbn.notification.getLargeIcon()?.loadDrawable(this) ?: packageManager.getApplicationIcon(sbn.packageName)
    } catch (_: Exception) { null }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val n = sbn.notification
        val ex = n.extras
        val cat = n.category
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
        when {
            cat == Notification.CATEGORY_CALL -> {
                callSbn = sbn
                if (!ex.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)) forceExpand = true
                refresh()
            }
            cat == Notification.CATEGORY_NAVIGATION ||
                (sbn.packageName == "com.google.android.apps.maps" && n.flags and Notification.FLAG_ONGOING_EVENT != 0) -> {
                navSbn = sbn; refresh()
            }
            cat == Notification.CATEGORY_TRANSPORT || cat == Notification.CATEGORY_PROGRESS ||
                cat == Notification.CATEGORY_SERVICE || cat == Notification.CATEGORY_SYSTEM ||
                n.flags and Notification.FLAG_GROUP_SUMMARY != 0 -> return
            ex.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER) -> { timerSbn = sbn; refresh() }
            cat == Notification.CATEGORY_ALARM ->
                showTransient(Info(emoji(this, "⏰"), title.ifEmpty { "Báo thức" }, text, onOpen = open(n), tag = "BÁO THỨC"))
            n.flags and Notification.FLAG_ONGOING_EVENT != 0 -> return
            title.isEmpty() && text.isEmpty() -> return
            else -> {
                val pk = sbn.packageName
                val known = BRAND.containsKey(pk)
                if (prefs.on("notif") && prefs.on(if (known) "pk:$pk" else "pk:other"))
                    {
                    val hasReply = (n.actions ?: emptyArray()).any { a -> a.remoteInputs?.any { it.allowFreeFormInput } == true }
                    if (pk in MSG_APPS || cat == Notification.CATEGORY_MESSAGE || hasReply) {
                        val mi = messageInfo(sbn, title, text)
                        showTransient(mi, if (mi.reply != null) 10000 else 5000)
                    } else showTransient(Info(iconOf(sbn), title, text, glow = BRAND[pk] ?: 0, tag = appLabel(pk), onOpen = open(n)))
                }
            }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.key == callSbn?.key) { callSbn = null; forceExpand = transient != null }
        if (sbn.key == navSbn?.key) navSbn = null
        if (sbn.key == timerSbn?.key) timerSbn = null
        refresh()
    }
}
