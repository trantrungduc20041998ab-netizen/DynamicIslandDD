package com.example.dynamicisland

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat

class MainActivity : ComponentActivity() {
    private var resumed by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) { Screen(resumed) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumed++
        IslandService.instance?.setup()
    }
}

@Composable
fun Setting(label: String, value: Int, range: IntRange, onChange: (Int) -> Unit) {
    Column {
        Text("$label: $value")
        Slider(
            value = value.toFloat(),
            onValueChange = { onChange(it.toInt()) },
            valueRange = range.first.toFloat()..range.last.toFloat()
        )
    }
}

@Composable
fun Screen(tick: Int) {
    val ctx = LocalContext.current
    val p = remember { Prefs(ctx) }
    var w by remember { mutableIntStateOf(p.width) }
    var hgt by remember { mutableIntStateOf(p.height) }
    var corner by remember { mutableIntStateOf(p.corner) }
    var top by remember { mutableIntStateOf(p.top) }
    var idle by remember { mutableStateOf(p.idle) }
    val overlayOk = remember(tick) { Settings.canDrawOverlays(ctx) }
    val listenerOk = remember(tick) { NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName) }

    fun go(i: Intent) { try { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {} }
    val pkg = Uri.parse("package:${ctx.packageName}")

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Dynamic Island", style = MaterialTheme.typography.headlineMedium)
        PermissionsPanel(tick)
        HorizontalDivider()
        var scale by remember { mutableIntStateOf(p.scale) }
        Setting("Kích thước hiển thị khi mở rộng (%)", scale, 50..120) { scale = it; p.scale = it }
        Setting("Chiều rộng (dp)", w, 60..220) { w = it; p.width = it }
        Setting("Chiều cao (dp)", hgt, 20..60) { hgt = it; p.height = it }
        Setting("Độ bo góc khi mở (dp)", corner, 10..60) { corner = it; p.corner = it }
        Setting("Cách mép trên (dp)", top, 0..40) { top = it; p.top = it }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Luôn hiện viên thuốc", Modifier.weight(1f))
            Switch(checked = idle, onCheckedChange = { idle = it; p.idle = it })
        }
        Text("Màu")
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(0xFF000000, 0xFF1C1C1E, 0xFF0A2540, 0xFF3B0A45, 0xFF0B3D2E, 0xFF5A0F1B, 0xFF2D2D2D).forEach { c ->
                Box(
                    Modifier.size(44.dp).clip(CircleShape).background(Color(c))
                        .border(1.dp, Color.Gray, CircleShape)
                        .clickable { p.color = c.toInt() }
                )
            }
        }
        var alpha by remember { mutableIntStateOf(p.alpha) }
        var glass by remember { mutableStateOf(p.glass) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Liquid Glass (kính trong)", Modifier.weight(1f))
            Switch(checked = glass, onCheckedChange = { glass = it; p.glass = it })
        }
        var glow by remember { mutableStateOf(p.glow) }
        Setting("Độ trong suốt (%)", alpha, 30..100) { alpha = it; p.alpha = it }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Hiệu ứng phát sáng", Modifier.weight(1f))
            Switch(checked = glow, onCheckedChange = { glow = it; p.glow = it })
        }
        HorizontalDivider()
        Text("Khi xoay ngang màn hình", style = MaterialTheme.typography.titleMedium)
        var land by remember { mutableIntStateOf(p.landscape) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0 to "Theo camera", 1 to "Giữ phía trên", 2 to "Ẩn").forEach { (m, l) ->
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                        .background(if (land == m) Color(0x553B82F6) else Color(0x22FFFFFF))
                        .clickable { land = m; p.landscape = m }.padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) { Text(l, style = MaterialTheme.typography.bodySmall) }
            }
        }
        var hideGame by remember { mutableStateOf(p.hideInGame) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Ẩn đảo khi chơi game", Modifier.weight(1f))
            Switch(checked = hideGame, onCheckedChange = { hideGame = it; p.hideInGame = it })
        }
        Text("Muốn đảo hiện cả trên màn hình khóa: bật \"Dịch vụ hỗ trợ\" trong bảng Quyền hệ thống ở trên.", style = MaterialTheme.typography.bodySmall)
        HorizontalDivider()
        Text("Icon đáng yêu bên trái đảo", style = MaterialTheme.typography.titleMedium)
        Text("Hiện khi đảo đang rảnh (cần bật \"Luôn hiện viên thuốc\")", style = MaterialTheme.typography.bodySmall)
        var mascot by remember { mutableStateOf(p.mascot) }
        var mAnim by remember { mutableIntStateOf(p.mascotAnim) }
        listOf("🐱", "🐶", "🐰", "🐻", "🐼", "🦊", "🐥", "🐹", "🐧", "🦄", "🌸", "⭐", "💖", "🍓").chunked(7).forEach { items ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items.forEach { e ->
                    Box(
                        Modifier.size(42.dp).clip(CircleShape)
                            .background(if (mascot == e) Color(0x553B82F6) else Color(0x22FFFFFF))
                            .clickable { mascot = e; p.mascot = e },
                        contentAlignment = Alignment.Center
                    ) { Text(e, style = MaterialTheme.typography.titleLarge) }
                }
            }
        }
        OutlinedButton(onClick = { mascot = ""; p.mascot = "" }) { Text("Tắt icon") }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0 to "Đứng yên", 1 to "Thở", 2 to "Lắc", 3 to "Nhún").forEach { (m, l) ->
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                        .background(if (mAnim == m) Color(0x553B82F6) else Color(0x22FFFFFF))
                        .clickable { mAnim = m; p.mascotAnim = m }.padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) { Text(l, style = MaterialTheme.typography.bodySmall) }
            }
        }
        HorizontalDivider()
        Text("Smart Island: chọn nội dung hiển thị", style = MaterialTheme.typography.titleMedium)
        listOf(
            "music" to "Nhạc", "call" to "Cuộc gọi", "battery" to "Pin & sạc", "nav" to "Chỉ đường",
            "timer" to "Hẹn giờ / báo thức", "notif" to "Thông báo", "weather" to "Thời tiết",
            "clip" to "Clipboard", "shot" to "Chụp màn hình", "game" to "Game Mode",
            "bt" to "Bluetooth", "flash" to "Đèn pin (giữ vào đảo)"
        ).forEach { (k, l) -> ToggleRow(p, k, l) }
        Text("Ứng dụng được hiện thông báo")
        listOf(
            "com.facebook.orca" to "Messenger", "com.zing.zalo" to "Zalo", "com.facebook.katana" to "Facebook",
            "com.instagram.android" to "Instagram", "com.google.android.gm" to "Gmail",
            "com.android.mms" to "Tin nhắn (SMS)", "com.google.android.apps.messaging" to "Google Tin nhắn",
            "org.telegram.messenger" to "Telegram", "com.whatsapp" to "WhatsApp", "other" to "Ứng dụng khác"
        ).forEach { (k, l) -> ToggleRow(p, "pk:$k", l) }
        HorizontalDivider()
        val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
        OutlinedButton(onClick = {
            perms.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.BLUETOOTH_CONNECT))
        }) { Text("Cấp quyền: vị trí, ảnh, Bluetooth") }
        OutlinedButton(onClick = { go(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }) { Text("Quyền truy cập sử dụng (Game Mode)") }
        Button(onClick = { IslandService.instance?.demo() }) { Text("Thử hiệu ứng") }
    }
}

@Composable
fun ToggleRow(p: Prefs, key: String, label: String) {
    var checked by remember { mutableStateOf(p.on(key)) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = { checked = it; p.setOn(key, it) })
    }
}
