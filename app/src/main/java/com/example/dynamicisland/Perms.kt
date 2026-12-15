package com.example.dynamicisland

import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import rikka.shizuku.Shizuku

/** check: true/false nếu đọc được trạng thái, null nếu ROM không cho kiểm tra (dùng cờ xác nhận). */
class PermItem(val id: String, val emoji: String, val title: String, val check: (Context) -> Boolean?, val open: (Context) -> Unit)

object Perms {
    private fun start(c: Context, vararg intents: Intent) {
        for (i in intents) {
            try { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return } catch (_: Exception) {}
        }
        try {
            c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {}
    }

    /** Quyền riêng của MIUI/HyperOS đọc qua AppOps (10008 = tự khởi chạy, 10020 = hiện trên màn hình khóa). */
    private fun miuiOp(c: Context, op: Int): Boolean? = try {
        val ao = c.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val m = AppOpsManager::class.java.getMethod("checkOpNoThrow", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, String::class.java)
        (m.invoke(ao, op, android.os.Process.myUid(), c.packageName) as Int) == AppOpsManager.MODE_ALLOWED
    } catch (_: Throwable) { null }

    private fun focusAllowed(c: Context): Boolean? = try {
        c.contentResolver.call(
            Uri.parse("content://miui.statusbar.notification.public"), "canShowFocus", null,
            Bundle().apply { putString("package", c.packageName) }
        )?.getBoolean("canShowFocus")
    } catch (_: Throwable) { null }

    private fun notifSettings(c: Context) =
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName)

    val all = listOf(
        PermItem("notif", "🔔", "Thông báo ứng dụng", { c -> NotificationManagerCompat.from(c).areNotificationsEnabled() }) { c ->
            start(c, notifSettings(c))
        },
        PermItem("listener", "🛎️", "Truy cập thông báo (Listener)",
            { c -> NotificationManagerCompat.getEnabledListenerPackages(c).contains(c.packageName) }) { c ->
            start(c,
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
                    Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, ComponentName(c, IslandService::class.java).flattenToString()),
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        },
        PermItem("overlay", "🪟", "Thông báo nổi (Hiển thị trên ứng dụng khác)", { c -> Settings.canDrawOverlays(c) }) { c ->
            start(c, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${c.packageName}")))
        },
        PermItem("focus", "✨", "Thông báo tiêu điểm (Focus)", { c -> focusAllowed(c) }) { c -> start(c, notifSettings(c)) },
        PermItem("autostart", "🚀", "Tự khởi chạy (Autostart)", { c -> miuiOp(c, 10008) }) { c ->
            start(c, Intent().setClassName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"))
        },
        PermItem("battery", "🔋", "Không hạn chế pin",
            { c -> c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName) }) { c ->
            start(c, Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${c.packageName}")))
        },
        PermItem("lock", "🔒", "Hiển thị trên màn hình khóa", { c -> miuiOp(c, 10020) }) { c ->
            start(c,
                Intent("miui.intent.action.APP_PERM_EDITOR")
                    .setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity")
                    .putExtra("extra_pkgname", c.packageName),
                Intent("miui.intent.action.APP_PERM_EDITOR").putExtra("extra_pkgname", c.packageName))
        },
        PermItem("access", "🌙", "Hiện trên màn hình khóa (Dịch vụ hỗ trợ)", { c ->
            (Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: "").contains("${c.packageName}/")
        }) { c -> start(c, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
        PermItem("ota", "⬇️", "Cài đặt bản cập nhật OTA", { c -> c.packageManager.canRequestPackageInstalls() }) { c ->
            start(c, Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}")))
        }
    )

    fun granted(c: Context, p: Prefs, it: PermItem): Boolean =
        it.check(c) ?: p.sp.getBoolean("ack:${it.id}", false)

    fun press(c: Context, p: Prefs, it: PermItem) {
        it.open(c)
        if (it.check(c) == null) p.sp.edit().putBoolean("ack:${it.id}", true).apply()
    }

    // ---------- Shizuku ----------
    fun shizukuUp() = try { Shizuku.pingBinder() } catch (_: Throwable) { false }
    fun shizukuAllowed() = try { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED } catch (_: Throwable) { false }

    private fun sh(cmd: String): Int {
        val m = Shizuku::class.java.getDeclaredMethod("newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java)
        m.isAccessible = true
        return (m.invoke(null, arrayOf("sh", "-c", cmd), null, null) as Process).waitFor()
    }

    private fun run(c: Context, cmds: List<String>, label: String) {
        Thread {
            var ok = 0
            for (cmd in cmds) try { if (sh(cmd) == 0) ok++ } catch (_: Throwable) {}
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(c, "$label: $ok/${cmds.size} lệnh thành công", Toast.LENGTH_LONG).show()
                IslandService.instance?.setup()
            }
        }.start()
    }

    fun grantAll(c: Context) {
        val k = c.packageName
        run(c, listOf(
            "pm grant $k android.permission.POST_NOTIFICATIONS",
            "pm grant $k android.permission.ACCESS_COARSE_LOCATION",
            "pm grant $k android.permission.READ_MEDIA_IMAGES",
            "pm grant $k android.permission.BLUETOOTH_CONNECT",
            "appops set $k SYSTEM_ALERT_WINDOW allow",
            "appops set $k GET_USAGE_STATS allow",
            "appops set $k REQUEST_INSTALL_PACKAGES allow",
            "appops set $k 10008 allow",
            "appops set $k 10020 allow",
            "dumpsys deviceidle whitelist +$k",
            "cur=\$(settings get secure enabled_accessibility_services); echo \"\$cur\" | grep -q IslandAccess || { if [ -z \"\$cur\" ] || [ \"\$cur\" = null ]; then n=$k/$k.IslandAccess; else n=$k/$k.IslandAccess:\$cur; fi; settings put secure enabled_accessibility_services \"\$n\"; }; settings put secure accessibility_enabled 1",
            "cmd notification allow_listener $k/$k.IslandService"
        ), "Cấp quyền")
    }

    fun revokeAll(c: Context, p: Prefs) {
        p.sp.edit().apply { all.forEach { remove("ack:${it.id}") } }.apply()
        val k = c.packageName
        if (shizukuUp() && shizukuAllowed()) run(c, listOf(
            "cmd notification disallow_listener $k/$k.IslandService",
            "appops set $k SYSTEM_ALERT_WINDOW default",
            "appops set $k 10008 default",
            "appops set $k 10020 default",
            "dumpsys deviceidle whitelist -$k"
        ), "Thu hồi")
        else start(c, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$k")))
    }
}

@Composable
fun PermissionsPanel(tick: Int) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var bump by remember { mutableIntStateOf(0) }
    DisposableEffect(Unit) {
        val l = Shizuku.OnRequestPermissionResultListener { _, _ -> bump++ }
        try { Shizuku.addRequestPermissionResultListener(l) } catch (_: Throwable) {}
        onDispose { try { Shizuku.removeRequestPermissionResultListener(l) } catch (_: Throwable) {} }
    }
    val states = remember(tick, bump) { Perms.all.map { Perms.granted(ctx, prefs, it) } }

    Surface(shape = RoundedCornerShape(24.dp), color = Color(0xFF111827)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Quyền hệ thống (${states.count { it }}/${states.size})", style = MaterialTheme.typography.titleLarge)
            Text("Bật Shizuku 1 lần để tự động hóa hoặc cấp thủ công từng quyền bên dưới",
                style = MaterialTheme.typography.bodySmall, color = Color.Gray)
            Perms.all.forEachIndexed { idx, item ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(44.dp).clip(CircleShape)
                            .background(if (states[idx]) Color(0xFF14532D) else Color(0xFF5B3A12)),
                        contentAlignment = Alignment.Center
                    ) { Text(item.emoji) }
                    Text(item.title, Modifier.weight(1f).padding(horizontal = 12.dp))
                    if (states[idx]) Text("✓ Đã cấp", color = Color(0xFF4ADE80))
                    else OutlinedButton(onClick = { Perms.press(ctx, prefs, item); bump++ }) { Text("Cấp quyền") }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = {
                    when {
                        !Perms.shizukuUp() -> {
                            Toast.makeText(ctx, "Shizuku chưa chạy. Hãy mở Shizuku và khởi động trước.", Toast.LENGTH_LONG).show()
                            ctx.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")?.let { ctx.startActivity(it) }
                        }
                        !Perms.shizukuAllowed() -> try { Shizuku.requestPermission(1001) } catch (_: Throwable) {}
                        else -> { Perms.grantAll(ctx); bump++ }
                    }
                }, Modifier.weight(1f)) { Text("⚡ Cấp quyền Shizuku") }
                OutlinedButton(onClick = { Perms.revokeAll(ctx, prefs); bump++ }, Modifier.weight(1f)) { Text("↺ Thu hồi & Đặt lại") }
            }
        }
    }
}
