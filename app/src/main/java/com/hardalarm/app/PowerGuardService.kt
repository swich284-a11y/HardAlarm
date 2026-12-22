package com.hardalarm.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Best-effort guard against switching the phone off while an alarm is ringing.
 *
 * Android does not allow a normal app to block the hardware power menu reliably.
 * This AccessibilityService (which the user enables once in system settings) does two things
 * while [AlarmRingService.isServiceRunning] is true:
 *  1. consumes the POWER key events, so a long press / single press does not open the
 *     power menu (on devices that route it through the accessibility input filter);
 *  2. watches system windows for the global actions / power menu and immediately sends
 *     GLOBAL_ACTION_BACK, closing it if it did appear.
 *
 * The alarm also survives and restarts after a reboot (see BootReceiver), so even if the
 * user manages to power off, the alarm rings again right after boot.
 */
class PowerGuardService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        try {
            val info = serviceInfo ?: AccessibilityServiceInfo()
            info.eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                AccessibilityEvent.TYPE_WINDOWS_CHANGED
            info.feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            info.flags = info.flags or
                AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS or
                AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            info.notificationTimeout = 80
            info.description = getString(R.string.power_guard_description)
            serviceInfo = info
        } catch (_: Exception) {
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || !AlarmRingService.isServiceRunning) return
        val type = event.eventType
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            type != AccessibilityEvent.TYPE_WINDOWS_CHANGED
        ) return
        if (isPowerUi(event)) {
            try {
                performGlobalAction(GLOBAL_ACTION_BACK)
            } catch (_: Exception) {
            }
        }
    }

    override fun onKeyEvent(event: KeyEvent?): Boolean {
        if (event == null) return false
        if (event.keyCode == KeyEvent.KEYCODE_POWER || event.keyCode == KeyEvent.KEYCODE_ENDCALL) {
            if (AlarmRingService.isServiceRunning) {
                // Swallow the power key while the alarm is active.
                return true
            }
        }
        return super.onKeyEvent(event)
    }

    override fun onInterrupt() {}

    private fun isPowerUi(event: AccessibilityEvent): Boolean {
        val pkg = event.packageName?.toString().orEmpty().lowercase()
        val cls = event.className?.toString().orEmpty().lowercase()
        val text = event.text.joinToString(" ").lowercase()
        val hay = "$pkg $cls $text"
        if (hay.contains("globalaction") || hay.contains("powermenu") ||
            hay.contains("shutdown") || hay.contains("reboot")
        ) return true

        val systemPackages = setOf(
            "android",
            "com.android.systemui",
            "com.samsung.android.app.powerui",
            "com.miui.securitycenter",
            "com.coloros.powermanager",
            "com.oplus.poweroff"
        )
        if (!systemPackages.contains(pkg)) return false
        if (hay.contains("отключ") || hay.contains("перезагруз") ||
            hay.contains("выключ") || hay.contains("power off") || hay.contains("power menu")
        ) return true

        // Look at the visible system windows' text as well (some OEM menus send no text).
        try {
            for (w in windows) {
                val root: AccessibilityNodeInfo = w.root ?: continue
                val windowText = collectText(root, 0).lowercase()
                if (windowText.contains("отключить питание") ||
                    windowText.contains("отключение питания") ||
                    windowText.contains("перезагрузка") ||
                    windowText.contains("power off") ||
                    windowText.contains("restart")
                ) return true
            }
        } catch (_: Exception) {
        }
        return false
    }

    private fun collectText(node: AccessibilityNodeInfo?, depth: Int): String {
        if (node == null || depth > 12) return ""
        val sb = StringBuilder()
        val own = node.text?.toString()
        if (!own.isNullOrBlank()) sb.append(own).append(' ')
        try {
            for (i in 0 until node.childCount) {
                sb.append(collectText(node.getChild(i), depth + 1))
            }
        } catch (_: Exception) {
        }
        return sb.toString()
    }

    companion object {
        fun isEnabled(context: Context): Boolean {
            val raw = try {
                Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                )
            } catch (_: Exception) {
                null
            } ?: return false
            val full = ComponentName(context, PowerGuardService::class.java).flattenToString()
            val short = ComponentName(context, PowerGuardService::class.java).flattenToShortString()
            return raw.split(':').any {
                it.equals(full, ignoreCase = true) || it.equals(short, ignoreCase = true)
            }
        }

        fun settingsIntent(context: Context): Intent =
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
    }
}
