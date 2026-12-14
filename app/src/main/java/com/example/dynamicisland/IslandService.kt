package com.example.dynamicisland

import android.app.Notification
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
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
import android.view.Gravity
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
            (view?.layoutParams as? WindowManager.LayoutParams)?.let { it.y = dp(prefs.top); wm?.updateViewLayout(view, it) }
            refresh()
        }
    }

    fun setup() {
        if (view != null || !Settings.canDrawOverlays(this)) return
        val w = getSystemService(WindowManager::class.java)
        val v = IslandView(this, prefs)
        v.onToggle = { e -> userExpand = e; forceExpand = false; refresh() }
        v.onLongPress = { features.toggleTorch() }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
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
        v.hideIdle = game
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

    fun showTransient(i: Info) {
        transient = i
        forceExpand = true
        h.removeCallbacks(clearTransient)
        h.postDelayed(clearTransient, 4500)
        refresh()
    }

    private val clearTransient = Runnable {
        transient = null
        userExpand = false
        forceExpand = callSbn != null
        refresh()
    }

    fun demo() {
        showTransient(Info(emoji(this, "💬"), "Tin nhắn thử", "Xin chào từ Dynamic Island!"))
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

    private fun mediaInfo(): Info? {
        val c = controller ?: return null
        val s = c.playbackState ?: return null
        val md = c.metadata ?: return null
        val now = SystemClock.elapsedRealtime()
        val playing = s.state == PlaybackState.STATE_PLAYING
        if (playing) lastPlayingAt = now
        else if (s.state != PlaybackState.STATE_PAUSED || now - lastPlayingAt > 15000) return null
        val title = md.getString(MediaMetadata.METADATA_KEY_TITLE) ?: return null
        val artist = md.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: md.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST) ?: ""
        val art = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md.getBitmap(MediaMetadata.METADATA_KEY_ART)
        val dur = md.getLong(MediaMetadata.METADATA_KEY_DURATION)
        val pos = if (playing) s.position + ((now - s.lastPositionUpdateTime) * s.playbackSpeed).toLong() else s.position
        return Info(
            icon = art?.let { BitmapDrawable(resources, it) } ?: emoji(this, "🎵"),
            title = title, sub = artist,
            right = if (playing) "" else "⏸",
            wave = playing,
            progress = if (dur > 0) pos.toFloat() / dur else -1f,
            actions = listOf(
                Action("⏮") { controller?.transportControls?.skipToPrevious() },
                Action(if (playing) "⏸" else "▶") {
                    val t = controller?.transportControls
                    if (controller?.playbackState?.state == PlaybackState.STATE_PLAYING) t?.pause() else t?.play()
                },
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
        return Info(emoji(this, "⏱"), n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: "Hẹn giờ", "", t, onOpen = open(n))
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
            actions = actionsOf(n), onOpen = open(n), glow = if (chrono) GREEN else BLUE
        )
    }

    private fun navInfo(): Info? {
        val s = navSbn ?: return null
        val n = s.notification
        val t = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: return null
        val sub = listOf(n.extras.getCharSequence(Notification.EXTRA_TEXT), n.extras.getCharSequence(Notification.EXTRA_SUB_TEXT))
            .filterNotNull().joinToString(" · ")
        return Info(iconOf(s), t, sub, "🧭", onOpen = open(n), glow = BLUE)
    }

    // ---------- pin ----------
    private val battery = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (!prefs.on("battery")) return
            val s = this@IslandService
            val pct = i.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            if (lastPlugged == false && plugged)
                showTransient(Info(emoji(s, "⚡"), "Đang sạc", "Pin $pct%", "$pct%", pct / 100f, glow = GREEN))
            if (pct <= 20 && !plugged && !lowWarned) {
                lowWarned = true
                showTransient(Info(emoji(s, "🪫"), "Pin yếu", "Còn $pct%", "$pct%", pct / 100f, glow = RED))
            }
            if (pct > 25 || plugged) lowWarned = false
            if (pct >= 100 && plugged && !fullShown) {
                fullShown = true
                showTransient(Info(emoji(s, "🔋"), "Pin đầy", "Đã sạc 100%", "100%", 1f, glow = GREEN))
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
                showTransient(Info(emoji(this, "⏰"), title.ifEmpty { "Báo thức" }, text, onOpen = open(n)))
            n.flags and Notification.FLAG_ONGOING_EVENT != 0 -> return
            title.isEmpty() && text.isEmpty() -> return
            else -> {
                val pk = sbn.packageName
                val known = BRAND.containsKey(pk)
                if (prefs.on("notif") && prefs.on(if (known) "pk:$pk" else "pk:other"))
                    showTransient(Info(iconOf(sbn), title, text, glow = BRAND[pk] ?: 0, onOpen = open(n)))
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
