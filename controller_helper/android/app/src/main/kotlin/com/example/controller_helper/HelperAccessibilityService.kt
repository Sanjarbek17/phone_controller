package com.example.controller_helper

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.util.Log
import android.content.Intent
import android.os.Handler
import android.os.Looper
import org.java_websocket.client.WebSocketClient
import org.java_websocket.handshake.ServerHandshake
import java.net.URI
import org.json.JSONObject
import android.os.PowerManager
import android.content.Context
import android.os.Build
import android.graphics.Path
import android.accessibilityservice.GestureDescription

class HelperAccessibilityService : AccessibilityService() {

    private var webSocketClient: WebSocketClient? = null
    private var guard: HandsfreeGuard? = null
    private val reconnectHandler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.d(TAG, "Helper Accessibility Service Connected")
        connectWebSocket()
        guard?.stop()
        guard = HandsfreeGuard(this).also { it.start() }
    }

    override fun onDestroy() {
        guard?.stop()
        reconnectHandler.removeCallbacksAndMessages(null)
        val client = webSocketClient
        webSocketClient = null // so its closing doesn't start a reconnect
        try {
            client?.close()
        } catch(e: Exception) {}
        super.onDestroy()
    }

    private fun connectWebSocket() {
        try {
            val uri = URI("ws://95.46.161.3:10555/ws")
            webSocketClient = object : WebSocketClient(uri) {
                override fun onOpen(handshakedata: ServerHandshake?) {
                    Log.i(TAG, "WebSocket Opened")
                    val metrics = resources.displayMetrics
                    val width = metrics.widthPixels
                    val height = metrics.heightPixels
                    val ident = JSONObject().apply {
                        put("type", "device_size")
                        put("width", width)
                        put("height", height)
                        put("version", "helper-1.0.0")
                        put("is_helper", true)
                    }
                    send(ident.toString())
                    Log.i(TAG, "Identity sent to server")
                }

                override fun onMessage(message: String?) {
                    Log.i(TAG, "WebSocket Message: $message")
                    if (message != null) {
                        try {
                            val action = JSONObject(message)
                            executeAction(action)
                        } catch (e: Exception) {
                            Log.e(TAG, "Error parsing message", e)
                        }
                    }
                }

                override fun onClose(code: Int, reason: String?, remote: Boolean) {
                    Log.i(TAG, "WebSocket Closed: $reason. Reconnecting...")
                    if (webSocketClient === this) reconnectLater()
                }

                override fun onError(ex: Exception?) {
                    Log.e(TAG, "WebSocket Error", ex)
                    if (webSocketClient === this) reconnectLater()
                }
            }
            webSocketClient?.connect()
        } catch (e: Exception) {
            Log.e(TAG, "Connect failed", e)
            reconnectLater()
        }
    }

    /** A failed connection reports both an error and a close, so a new call replaces the waiting one. */
    private fun reconnectLater() {
        reconnectHandler.removeCallbacksAndMessages(null)
        reconnectHandler.postDelayed({
            if (webSocketClient?.isOpen != true) {
                Log.i(TAG, "Attempting reconnect...")
                connectWebSocket()
            }
        }, 5000)
    }

    private fun executeAction(action: JSONObject) {
        val type = action.optString("action", "")
        Log.d(TAG, "executeAction: $type")
        val handler = Handler(Looper.getMainLooper())
        
        handler.post {
            try {
                when (type) {
                    "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
                    "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
                    "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
                    "wakeup" -> wakeUp()
                    "tap" -> {
                        val x = action.optDouble("x", 0.0).toFloat()
                        val y = action.optDouble("y", 0.0).toFloat()
                        performTap(x, y)
                    }
                    "swipe" -> {
                        val x1 = action.optDouble("x", 0.0).toFloat()
                        val y1 = action.optDouble("y", 0.0).toFloat()
                        val x2 = action.optDouble("x2", 0.0).toFloat()
                        val y2 = action.optDouble("y2", 0.0).toFloat()
                        val duration = action.optLong("duration", 300)
                        performSwipe(x1, y1, x2, y2, duration)
                    }
                    "click" -> {
                        val label = action.optString("label", "")
                        clickByLabel(label)
                    }
                    "open" -> {
                        val appName = action.optString("text", "")
                        launchApp(appName)
                    }
                    "write" -> {
                        val text = action.optString("text", "")
                        inputText(text)
                    }
                    "screenshot" -> {
                        takeScreenshotCompat()
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Execute action failed", e)
            }
        }
    }

    fun performTap(x: Float, y: Float) {
        Log.d(TAG, "performTap: dispatching gesture at ($x, $y)")
        val path = Path().also { it.moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 100)
        dispatchGesture(
            GestureDescription.Builder().addStroke(stroke).build(),
            null, null
        )
    }

    fun performSwipe(x1: Float, y1: Float, x2: Float, y2: Float, duration: Long) {
        Log.d(TAG, "performSwipe: dispatching swipe from ($x1, $y1) to ($x2, $y2) duration $duration")
        val path = Path().also {
            it.moveTo(x1, y1)
            it.lineTo(x2, y2)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, duration)
        dispatchGesture(
            GestureDescription.Builder().addStroke(stroke).build(),
            null, null
        )
    }

    fun clickByLabel(label: String): Boolean {
        val root = rootInActiveWindow ?: return false
        return try {
            findAndClick(root, label.lowercase().trim())
        } finally {
            root.recycle()
        }
    }

    private fun findAndClick(node: AccessibilityNodeInfo, label: String): Boolean {
        if (node.isVisibleToUser) {
            val text = node.text?.toString()?.lowercase() ?: ""
            val desc = node.contentDescription?.toString()?.lowercase() ?: ""
            if ((text.contains(label) || desc.contains(label)) && node.isEnabled) {
                if (node.isClickable) {
                    return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                }
            }
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findAndClick(child, label)
            child.recycle()
            if (found) return true
        }
        return false
    }

    fun launchApp(appName: String): Boolean {
        val pm = packageManager
        val query = appName.lowercase().trim()
        val match = pm.getInstalledApplications(android.content.pm.PackageManager.GET_META_DATA)
            .filter { pm.getApplicationLabel(it).toString().lowercase().contains(query) }
            .minByOrNull {
                val label = pm.getApplicationLabel(it).toString().lowercase()
                when {
                    label == query          -> 0
                    label.startsWith(query) -> 1
                    else                    -> 2
                }
            }
        if (match != null) {
            try {
                val intent = pm.getLaunchIntentForPackage(match.packageName)
                    ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (intent != null) {
                    startActivity(intent)
                    return true
                }
            } catch (e: Exception) {}
        }
        return false
    }

    fun inputText(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        return try {
            val focusedNode = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (focusedNode != null && focusedNode.isEditable) {
                val arguments = android.os.Bundle()
                arguments.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
                val success = focusedNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)
                focusedNode.recycle()
                success
            } else {
                focusedNode?.recycle()
                false
            }
        } finally {
            root.recycle()
        }
    }

    fun wakeUp(): Boolean {
        return try {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
            if (pm != null && !pm.isInteractive) {
                val wakeLock = pm.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                            PowerManager.ACQUIRE_CAUSES_WAKEUP,
                    "ControllerHelper:WakeUp"
                )
                wakeLock.acquire(3000)
                wakeLock.release()
                Log.d(TAG, "wakeUp: Screen turned on")
                true
            } else {
                Log.d(TAG, "wakeUp: Screen was already on")
                true
            }
        } catch (e: Exception) {
            Log.e(TAG, "wakeUp failed: ${e.message}")
            false
        }
    }

    fun sendScreenshot(base64Png: String) {
        val msg = JSONObject().apply {
            put("type", "screenshot")
            put("data", base64Png)
        }
        webSocketClient?.send(msg.toString())
    }

    fun takeScreenshotCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
            takeScreenshot(
                android.view.Display.DEFAULT_DISPLAY,
                executor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(result: ScreenshotResult) {
                        try {
                            val hardwareBuffer = result.hardwareBuffer
                            val colorSpace = result.colorSpace
                            val bitmap = android.graphics.Bitmap.wrapHardwareBuffer(hardwareBuffer, colorSpace)
                            hardwareBuffer.close()
                            if (bitmap != null) {
                                val softBitmap = bitmap.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
                                bitmap.recycle()
                                val stream = java.io.ByteArrayOutputStream()
                                softBitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, stream)
                                softBitmap.recycle()
                                val bytes = stream.toByteArray()
                                val b64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
                                sendScreenshot(b64)
                            }
                        } catch (e: Exception) {
                            Log.e(TAG, "Screenshot compress failed: ${e.message}")
                        }
                    }
                    override fun onFailure(errorCode: Int) {
                        Log.e(TAG, "Screenshot failed: $errorCode")
                    }
                }
            )
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return

        val packageName = event.packageName?.toString() ?: ""

        // 1. Handle package installer events (auto-clicker)
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            if (packageName.contains("packageinstaller", ignoreCase = true) ||
                packageName.contains("systemui", ignoreCase = true) ||
                packageName.equals("android", ignoreCase = true)) {
                val rootNode = rootInActiveWindow
                if (rootNode != null) {
                    try {
                        autoClickInstallOrOpen(rootNode)
                    } finally {
                        rootNode.recycle()
                    }
                }
            }
        }
    }

    private fun autoClickInstallOrOpen(node: AccessibilityNodeInfo) {
        val text = node.text?.toString()?.lowercase()?.trim() ?: ""
        val resourceId = node.viewIdResourceName ?: ""

        // 1. Play Protect: Click "More details" if visible to expand
        if (text.contains("more details") || text.contains("details")) {
            Log.d(TAG, "Play Protect warning: Clicking more details")
            node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }

        // 2. Play Protect: Click "Install anyway" / "Anyway"
        if (text.contains("install anyway") || text.contains("anyway")) {
            Log.d(TAG, "Play Protect warning: Clicking install anyway")
            node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            return
        }

        // 3. Package Installer & Permission dialog buttons (Install, Update, Open, Done, Start now, Allow)
        if (node.isClickable) {
            val isTargetButton = text == "install" || text == "update" || text == "open" || text == "done" || 
                    text == "start now" || text == "start" || text == "allow" ||
                    text.contains("install") || text.contains("update") || text.contains("open") || text.contains("start now") ||
                    resourceId.endsWith("ok_button") || resourceId.endsWith("button1") || resourceId.endsWith("launch_button")

            if (isTargetButton) {
                Log.d(TAG, "Auto-clicking installer button: text=$text, id=$resourceId")
                node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                return
            }
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            autoClickInstallOrOpen(child)
            child.recycle()
        }
    }

    override fun onInterrupt() {
        Log.d(TAG, "Helper Accessibility Service Interrupted")
    }

    companion object {
        private const val TAG = "HelperAccessibility"
    }
}
