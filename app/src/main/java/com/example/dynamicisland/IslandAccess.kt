package com.example.dynamicisland

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent

/** Chỉ dùng làm "chủ" cửa sổ đảo để hiện được trên màn hình khóa. Không đọc nội dung màn hình. */
class IslandAccess : AccessibilityService() {
    companion object { @Volatile var instance: IslandAccess? = null }

    override fun onServiceConnected() {
        instance = this
        IslandService.instance?.rehost()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        IslandService.instance?.rehost()
        return super.onUnbind(intent)
    }
}
