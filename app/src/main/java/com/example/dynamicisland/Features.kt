package com.example.dynamicisland

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.content.*
import android.content.pm.ApplicationInfo
import android.database.ContentObserver
import android.graphics.drawable.BitmapDrawable
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.location.LocationManager
import android.net.Uri
import android.os.*
import android.provider.MediaStore
import android.util.Size
import org.json.JSONObject
import java.net.URL
import java.util.Calendar
import kotlin.math.roundToInt

val GREEN = 0xFF30D158.toInt()
val BLUE = 0xFF0A84FF.toInt()
val RED = 0xFFFF453A.toInt()
val PURPLE = 0xFFBF5AF2.toInt()
val YELLOW = 0xFFFFD60A.toInt()
val ORANGE = 0xFFFF9F0A.toInt()
val BRAND = mapOf(
    "com.facebook.orca" to BLUE, "com.zing.zalo" to BLUE, "com.facebook.katana" to BLUE,
    "com.instagram.android" to 0xFFE1306C.toInt(), "com.google.android.gm" to RED,
    "com.android.mms" to GREEN, "com.google.android.apps.messaging" to BLUE,
    "org.telegram.messenger" to 0xFF2AABEE.toInt(), "com.whatsapp" to GREEN, "com.viber.voip" to PURPLE
)
val MSG_APPS = setOf(
    "com.zing.zalo", "com.facebook.orca", "com.android.mms", "com.google.android.apps.messaging",
    "org.telegram.messenger", "com.whatsapp", "com.viber.voip"
)

/** Các island phụ: thời tiết, clipboard, ảnh chụp màn hình, game, bluetooth, đèn pin. */
class Features(private val s: IslandService, private val p: Prefs) {
    @Volatile var game = false
    private val h = Handler(Looper.getMainLooper())
    private val cm = s.getSystemService(CameraManager::class.java)
    private val clipM = s.getSystemService(ClipboardManager::class.java)
    private var torchOn = false
    private var lastWx = Long.MIN_VALUE / 2
    private var lastRain = Long.MIN_VALUE / 2
    private var lastShot = 0L
    private var fgPkg: String? = null
    private var shotObs: ContentObserver? = null

    // ---- 14. Flashlight ----
    private val flashId: String? by lazy {
        try { cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true } }
        catch (_: Exception) { null }
    }
    private val torchCb = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(id: String, enabled: Boolean) { if (id == flashId) torchOn = enabled }
    }
    fun toggleTorch() {
        if (!p.on("flash")) return
        val id = flashId ?: return
        val target = !torchOn
        try { cm.setTorchMode(id, target) } catch (_: Exception) { return }
        s.showTransient(Info(emoji(s, "🔦"), if (target) "Đèn pin bật" else "Đèn pin tắt", "Giữ đảo để đổi nhanh",
            actions = listOf(Action(if (target) "Tắt" else "Bật") { toggleTorch() }), glow = YELLOW, tag = "ĐÈN PIN"))
    }

    // ---- 13. Bluetooth ----
    @Suppress("DEPRECATION")
    private fun dev(i: Intent): BluetoothDevice? =
        if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        else i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
    private val btR = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (!p.on("bt")) return
            val d = dev(i)
            val name = try { d?.name } catch (_: SecurityException) { null } ?: "Thiết bị Bluetooth"
            val major = try { d?.bluetoothClass?.majorDeviceClass } catch (_: SecurityException) { null }
            val ok = i.action == BluetoothDevice.ACTION_ACL_CONNECTED
            val em = if (major == BluetoothClass.Device.Major.AUDIO_VIDEO) "🎧" else "🔵"
            s.showTransient(Info(emoji(s, em), name, if (ok) "Đã kết nối" else "Đã ngắt kết nối", glow = BLUE, tag = "BLUETOOTH"))
        }
    }

    // ---- 10. Clipboard ----
    private val clipL = ClipboardManager.OnPrimaryClipChangedListener {
        if (p.on("clip")) {
            val t = try { clipM.primaryClip?.getItemAt(0)?.coerceToText(s)?.toString() } catch (_: Exception) { null }
            s.showTransient(Info(emoji(s, "📋"), "Đã sao chép", (t ?: "").take(80), glow = YELLOW, tag = "CLIPBOARD"))
        }
    }

    // ---- 11. Screenshot ----
    private fun watchShots() {
        val obs = object : ContentObserver(h) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                if (!p.on("shot")) return
                val now = SystemClock.elapsedRealtime()
                if (now - lastShot < 2000) return
                try {
                    val base = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    s.contentResolver.query(
                        base,
                        arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME,
                            MediaStore.Images.Media.RELATIVE_PATH, MediaStore.Images.Media.DATE_ADDED),
                        null, null, "${MediaStore.Images.Media.DATE_ADDED} DESC"
                    )?.use { c ->
                        if (!c.moveToFirst()) return
                        val label = (c.getString(1) ?: "") + (c.getString(2) ?: "")
                        val fresh = System.currentTimeMillis() / 1000 - c.getLong(3) < 10
                        if (!label.contains("screenshot", true) || !fresh) return
                        lastShot = now
                        val u = ContentUris.withAppendedId(base, c.getLong(0))
                        val th = try { s.contentResolver.loadThumbnail(u, Size(96, 96), null) } catch (_: Exception) { null }
                        s.showTransient(Info(
                            th?.let { BitmapDrawable(s.resources, it) } ?: emoji(s, "📸"),
                            "Đã chụp màn hình", "Chạm để mở", glow = GREEN, tag = "ẢNH CHỤP",
                            onOpen = {
                                s.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(u, "image/*")
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
                            }))
                    }
                } catch (_: Exception) {}
            }
        }
        shotObs = obs
        s.contentResolver.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, obs)
    }

    // ---- 12. Game mode ----
    private fun foreground(): String? {
        val um = s.getSystemService(UsageStatsManager::class.java)
        val now = System.currentTimeMillis()
        val ev = um.queryEvents(now - 10000, now)
        val e = UsageEvents.Event()
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e)
            if (e.eventType == UsageEvents.Event.ACTIVITY_RESUMED) fgPkg = e.packageName
        }
        return fgPkg
    }
    @Suppress("DEPRECATION")
    private fun isGame(pk: String) = try {
        val ai = s.packageManager.getApplicationInfo(pk, 0)
        ai.category == ApplicationInfo.CATEGORY_GAME || (ai.flags and ApplicationInfo.FLAG_IS_GAME) != 0
    } catch (_: Exception) { false }
    private val gameTick = object : Runnable {
        override fun run() {
            try {
                val g = p.on("game") && (foreground()?.let { isGame(it) } ?: false)
                if (g != game) {
                    game = g
                    if (g) s.showTransient(Info(emoji(s, "🎮"), "Game Mode", "Chỉ hiện cuộc gọi & hẹn giờ", glow = PURPLE, tag = "GAME MODE"))
                    else s.refresh()
                }
            } catch (_: Exception) {}
            h.postDelayed(this, 3000)
        }
    }

    // ---- 9. Weather (Open-Meteo, không cần API key) ----
    private fun desc(code: Int): Pair<String, String> = when (code) {
        0 -> "☀️" to "Trời quang"
        in 1..3 -> "⛅" to "Có mây"
        45, 48 -> "🌫️" to "Sương mù"
        in 51..67 -> "🌦️" to "Mưa nhẹ"
        in 80..82 -> "🌧️" to "Mưa rào"
        in 95..99 -> "⛈️" to "Dông"
        else -> "🌡️" to ""
    }
    private fun fetch(show: Boolean) {
        Thread {
            try {
                val lm = s.getSystemService(LocationManager::class.java)
                val loc = lm.getProviders(true)
                    .mapNotNull { try { lm.getLastKnownLocation(it) } catch (_: SecurityException) { null } }
                    .maxByOrNull { it.time } ?: return@Thread
                val js = JSONObject(URL(
                    "https://api.open-meteo.com/v1/forecast?latitude=${loc.latitude}&longitude=${loc.longitude}" +
                        "&current=temperature_2m,weather_code&hourly=precipitation_probability&forecast_days=1&timezone=auto"
                ).readText())
                val cur = js.getJSONObject("current")
                val t = cur.getDouble("temperature_2m").roundToInt()
                val (em, txt) = desc(cur.getInt("weather_code"))
                val hp = js.getJSONObject("hourly").getJSONArray("precipitation_probability")
                val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
                val rain = (hour..minOf(hour + 2, hp.length() - 1)).maxOf { hp.optInt(it) }
                h.post {
                    val now = SystemClock.elapsedRealtime()
                    if (rain >= 60 && now - lastRain > 3 * 3600_000L) {
                        lastRain = now
                        s.showTransient(Info(emoji(s, "🌧️"), "Sắp có mưa", "Khả năng mưa $rain% · $t°C", glow = BLUE, tag = "THỜI TIẾT"))
                    } else if (show) s.showTransient(Info(emoji(s, em), "$t°C", txt, glow = BLUE, tag = "THỜI TIẾT"))
                }
            } catch (_: Exception) {}
        }.start()
    }
    private val unlockR = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val now = SystemClock.elapsedRealtime()
            if (p.on("weather") && now - lastWx > 30 * 60_000L) { lastWx = now; fetch(true) }
        }
    }
    private val rainTick = object : Runnable {
        override fun run() { if (p.on("weather")) fetch(false); h.postDelayed(this, 30 * 60_000L) }
    }

    fun start() {
        try { cm.registerTorchCallback(torchCb, h) } catch (_: Exception) {}
        s.registerReceiver(btR, IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED); addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }, Context.RECEIVER_EXPORTED)
        s.registerReceiver(unlockR, IntentFilter(Intent.ACTION_USER_PRESENT), Context.RECEIVER_EXPORTED)
        clipM.addPrimaryClipChangedListener(clipL)
        watchShots()
        h.post(gameTick)
        h.postDelayed(rainTick, 60_000L)
    }

    fun stop() {
        h.removeCallbacksAndMessages(null)
        try { cm.unregisterTorchCallback(torchCb) } catch (_: Exception) {}
        try { s.unregisterReceiver(btR) } catch (_: Exception) {}
        try { s.unregisterReceiver(unlockR) } catch (_: Exception) {}
        try { clipM.removePrimaryClipChangedListener(clipL) } catch (_: Exception) {}
        shotObs?.let { try { s.contentResolver.unregisterContentObserver(it) } catch (_: Exception) {} }
        shotObs = null
        game = false
    }
}
