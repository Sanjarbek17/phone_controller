package com.example.controller_helper

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.KeyguardManager
import android.content.Intent
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Keeps Handsfree's accessibility running. If it is off, or on but not really running, for two
 * checks in a row, this goes through the phone's own settings pages and switches it on again.
 * Two checks, because after an update it normally comes back by itself within seconds.
 */
class HandsfreeGuard(private val service: AccessibilityService) {
    private val thread = HandlerThread("HandsfreeGuard").apply { start() }
    private val handler = Handler(thread.looper)
    private var missed = 0

    private val check = object : Runnable {
        override fun run() {
            var next = CHECK_MS
            try {
                if (!isInstalled() || isRunning()) {
                    missed = 0
                } else if (isScreenUsable() && ++missed >= 2) {
                    missed = 0
                    if (!repair()) next = RETRY_MS
                }
            } catch (e: Exception) {
                Log.e(TAG, "check failed", e)
                next = RETRY_MS
            }
            handler.postDelayed(this, next)
        }
    }

    fun start() { handler.postDelayed(check, CHECK_MS) }

    fun stop() { thread.quit() }

    private fun isInstalled() = service.packageManager.getLaunchIntentForPackage(APP) != null

    /** Android lists only services that are really running here, not just switched on. */
    private fun isRunning(): Boolean =
        service.getSystemService(AccessibilityManager::class.java)
            .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any { it.resolveInfo?.serviceInfo?.packageName == APP }

    private fun isScreenUsable(): Boolean =
        service.getSystemService(PowerManager::class.java).isInteractive &&
            !service.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    private fun repair(): Boolean {
        Log.i(TAG, "Handsfree accessibility is not running, repairing")
        service.startActivity(
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
        val done = openPage() && switchOn() && waitFor { isRunning().takeIf { it } } != null
        Log.i(TAG, if (done) "repaired" else "repair failed")
        service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
        return done
    }

    private fun openPage(): Boolean {
        val end = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < end) {
            Thread.sleep(700)
            val page = settingsPage() ?: continue
            if (useSwitch(page) != null) return true
            val row = find(page) { it.text?.toString()?.trim() == LABEL }
            if (row != null) press(row)
            else find(page) { it.isScrollable }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        }
        return false
    }

    /** On but not running needs off first; Android only starts the service when it is switched on. */
    private fun switchOn(): Boolean {
        for (wanted in if (isOn() == true) listOf(false, true) else listOf(true)) {
            val switch = settingsPage()?.let(::useSwitch) ?: return false
            press(switch)
            waitFor {
                if (isOn() != wanted) settingsPage()?.let(::confirmButton)?.let(::press)
                (isOn() == wanted).takeIf { it }
            } ?: return false
        }
        return true
    }

    private fun isOn(): Boolean? = settingsPage()?.let(::useSwitch)?.isChecked

    /** The switch, but only on Handsfree's own page. */
    private fun useSwitch(page: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        find(page) { it.text?.toString()?.trim() == LABEL } ?: return null
        return find(page) { it.isCheckable && it.className?.toString()?.endsWith("Switch") == true }
    }

    private fun confirmButton(page: AccessibilityNodeInfo) =
        find(page) { it.isClickable && it.viewIdResourceName in CONFIRM_IDS }

    private fun settingsPage(): AccessibilityNodeInfo? =
        service.rootInActiveWindow?.takeIf { it.packageName?.toString() == "com.android.settings" }

    private fun press(node: AccessibilityNodeInfo): Boolean {
        var target: AccessibilityNodeInfo? = node
        while (target != null && !target.isClickable) target = target.parent
        return target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) ?: false
    }

    private fun find(node: AccessibilityNodeInfo, match: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (match(node)) return node
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { find(it, match) }?.let { return it }
        }
        return null
    }

    private fun <T> waitFor(ready: () -> T?): T? {
        val end = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < end) {
            Thread.sleep(500)
            ready()?.let { return it }
        }
        return null
    }

    companion object {
        private const val TAG = "HandsfreeGuard"
        private const val APP = "com.example.handsfree"
        private const val LABEL = "Handsfree"
        private const val CHECK_MS = 30_000L
        private const val RETRY_MS = 5 * 60_000L
        // Android 10 uses a plain dialog; Android 11+ has its own button.
        private val CONFIRM_IDS = setOf(
            "android:id/button1",
            "com.android.settings:id/permission_enable_allow_button",
            "com.android.settings:id/permission_disable_stop_button",
        )
    }
}
