package com.example.dynamicisland

import android.content.Context
import android.graphics.Color

class Prefs(c: Context) {
    val sp = c.getSharedPreferences("island", Context.MODE_PRIVATE)
    private fun put(k: String, v: Int) = sp.edit().putInt(k, v).apply()

    var color: Int
        get() = sp.getInt("color", Color.BLACK)
        set(v) = put("color", v)
    var width: Int          // dp, độ rộng viên thuốc
        get() = sp.getInt("w", 96)
        set(v) = put("w", v)
    var height: Int         // dp
        get() = sp.getInt("h", 28)
        set(v) = put("h", v)
    var corner: Int         // dp, độ bo góc khi mở rộng
        get() = sp.getInt("corner", 28)
        set(v) = put("corner", v)
    var top: Int            // dp, cách mép trên
        get() = sp.getInt("top", 6)
        set(v) = put("top", v)
    var alpha: Int          // % độ đục
        get() = sp.getInt("alpha", 100)
        set(v) = put("alpha", v)
    var glow: Boolean
        get() = sp.getBoolean("glow", true)
        set(v) { sp.edit().putBoolean("glow", v).apply() }
    fun on(m: String): Boolean = !(sp.getStringSet("off", emptySet()) ?: emptySet()).contains(m)
    fun setOn(m: String, v: Boolean) {
        val s = (sp.getStringSet("off", emptySet()) ?: emptySet()).toMutableSet()
        if (v) s.remove(m) else s.add(m)
        sp.edit().putStringSet("off", s).apply()
    }
    var scale: Int          // % kích thước nội dung khi mở rộng
        get() = sp.getInt("scale", 80)
        set(v) = put("scale", v)
    var glass: Boolean      // giao diện Liquid Glass
        get() = sp.getBoolean("glass", true)
        set(v) { sp.edit().putBoolean("glass", v).apply() }
    var mascot: String      // emoji đáng yêu bên trái đảo ("" = tắt)
        get() = sp.getString("mascot", "") ?: ""
        set(v) { sp.edit().putString("mascot", v).apply() }
    var mascotAnim: Int     // 0 đứng yên, 1 thở, 2 lắc, 3 nhún
        get() = sp.getInt("mascotAnim", 1)
        set(v) = put("mascotAnim", v)
    var landscape: Int      // 0 theo camera, 1 giữ phía trên, 2 ẩn
        get() = sp.getInt("landscape", 0)
        set(v) = put("landscape", v)
    var hideInGame: Boolean
        get() = sp.getBoolean("hideInGame", false)
        set(v) { sp.edit().putBoolean("hideInGame", v).apply() }
    var idle: Boolean       // luôn hiện viên thuốc khi rảnh
        get() = sp.getBoolean("idle", true)
        set(v) { sp.edit().putBoolean("idle", v).apply() }
}
