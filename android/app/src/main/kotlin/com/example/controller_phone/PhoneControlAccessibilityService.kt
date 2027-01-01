package com.example.controller_phone

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import android.media.projection.MediaProjection
import android.media.ImageReader
import android.media.Image
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper

/// Single responsibility: interact with the Android Accessibility framework.
/// Provides: global actions, gesture taps, screen content reading, click-by-label.
class PhoneControlAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.d(TAG, "Service Connected")
        instance = this
        commands.stop()
        commands = CommandServer(this).also { it.start() }
    }

    override fun onDestroy() {
        commands.stop()
        if (instance === this) instance = null
        super.onDestroy()
    }

    private var commands = CommandServer(this)

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val recorder = recorder ?: return
        if (event == null) return
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) {
            val app = event.packageName?.toString() ?: return
            val label = (event.text + event.contentDescription)
                .firstNotNullOfOrNull { it?.toString()?.trim()?.ifEmpty { null } }
            val press = Press(label, if (label == null) event.source?.viewIdResourceName else null)
            mapHandler.post { recorder.onPress(app, press) }
        }
        // Read the screen once it has been quiet for a moment.
        mapHandler.removeCallbacks(settled)
        mapHandler.postDelayed(settled, SETTLE_MS)
    }

    override fun onInterrupt() { /* required */ }

    // ── App maps ──────────────────────────────────────────────────────────────

    private val mapHandler by lazy { Handler(HandlerThread("AppMaps").apply { start() }.looper) }
    private val maps by lazy { MapStore(java.io.File(filesDir, "maps")) }
    @Volatile private var recorder: MapRecorder? = null

    private val settled = Runnable {
        val screen = readScreen() ?: return@Runnable
        if (screen.app != packageName) recorder?.onSettled(screen)
    }

    /** From now on, every page opened by a press is added to that app's map. */
    fun startMapRecording() {
        recorder = MapRecorder { app, step ->
            Log.d(TAG, "map $app: \"${step.from}\" -> \"${step.to}\"")
            maps.add(app, step)
        }
        mapHandler.post(settled)
    }

    fun stopMapRecording() {
        recorder = null
    }

    /** `{recording, maps:[{app, name, screens, steps}]}` */
    fun getMaps(): String {
        val list = JSONArray()
        for (map in maps.all()) {
            list.put(
                JSONObject(map.toJson())
                    .put("name", appName(map.app))
                    .put("screens", JSONArray(map.screens))
            )
        }
        return JSONObject().put("recording", recorder != null).put("maps", list).toString()
    }

    /** Opens [screen] of [app] by following its map. Blocks, so never call it on the main thread. */
    @Synchronized
    fun goToScreen(app: String, screen: String): String {
        val error = try {
            val map = maps.load(app)
                ?: throw MapRunner.Failed("There is no map for ${appName(app)} yet. Ask the developer to add one.")
            MapRunner(phone).goTo(map, screen)
            null
        } catch (e: Exception) {
            Log.w(TAG, "goToScreen($app, $screen): ${e.message}")
            e.message ?: e.javaClass.simpleName
        }
        return JSONObject().put("ok", error == null).put("error", error ?: JSONObject.NULL).toString()
    }

    fun describeMap(app: String, about: Map<String, String>): String =
        JSONObject().put("unknown", JSONArray(maps.describe(app, about))).toString()

    // ── Plain sentences ───────────────────────────────────────────────────────

    private val finder by lazy { PageFinder(assets) }

    /** `{pages}`: how well each page fits [text], best first. Opens nothing. */
    fun findPages(text: String, pages: List<Page>? = null): String {
        val ranked = finder.rank(text, pages ?: mappedPages()).map { toJson(it.page).put("fit", it.fit) }
        return JSONObject().put("pages", JSONArray(ranked)).toString()
    }

    /**
     * Opens the page that [text] asks for. Answers `{opened}` when sure, `{choices}` when two pages
     * fit about equally, or `{error}`. Blocks, so never call it on the main thread.
     */
    fun say(text: String): String {
        val answer = JSONObject().put("opened", JSONObject.NULL).put("choices", JSONArray()).put("error", JSONObject.NULL)
        try {
            val pages = mappedPages()
            val found = PageFinder.decide(finder.rank(text, pages))
            when (found.size) {
                0 -> answer.put("error", if (pages.isEmpty()) "There are no app maps yet." else "I don't know a page for that.")
                1 -> {
                    val went = JSONObject(goToScreen(found[0].app, found[0].title))
                    if (went.getBoolean("ok")) answer.put("opened", toJson(found[0])) else answer.put("error", went.getString("error"))
                }
                else -> answer.put("choices", JSONArray(found.map(::toJson)))
            }
        } catch (e: Exception) {
            Log.e(TAG, "say failed", e)
            answer.put("error", e.message ?: e.javaClass.simpleName)
        }
        return answer.toString()
    }

    private fun mappedPages(): List<Page> =
        maps.all().flatMap { map -> map.screens.map { Page(map.app, it, map.about[it].orEmpty()) } }

    private fun toJson(page: Page) =
        JSONObject().put("app", page.app).put("name", appName(page.app)).put("screen", page.title)

    private fun appName(app: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(app, 0)).toString()
    } catch (e: android.content.pm.PackageManager.NameNotFoundException) {
        app
    }

    private val phone = object : Phone {
        override fun screen() = readScreen()
        override fun press(node: ScreenNode) = act(node, AccessibilityNodeInfo.ACTION_CLICK)
        override fun scrollForward(node: ScreenNode) = act(node, AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        override fun sleep(ms: Long) = Thread.sleep(ms)

        override fun openFresh(app: String): Boolean {
            val intent = packageManager.getLaunchIntentForPackage(app) ?: return false
            startActivity(
                intent.addFlags(
                    android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                        android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK
                )
            )
            return true
        }

        private fun act(node: ScreenNode, action: Int) =
            (node.source as AccessibilityNodeInfo).performAction(action)
    }

    // ── Global actions ────────────────────────────────────────────────────────

    fun performBack()    = performGlobalAction(GLOBAL_ACTION_BACK)
    fun performHome()    = performGlobalAction(GLOBAL_ACTION_HOME)
    fun performRecents() = performGlobalAction(GLOBAL_ACTION_RECENTS)

    @androidx.annotation.RequiresApi(android.os.Build.VERSION_CODES.R)
    @android.annotation.SuppressLint("NewApi")
    fun takeScreenshot(callback: (ByteArray?) -> Unit) {
        val executor = Executors.newSingleThreadExecutor()
        val handler = Handler(Looper.getMainLooper())
        takeScreenshot(
            Display.DEFAULT_DISPLAY,
            executor,
            object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                    try {
                        val hardwareBuffer = result.hardwareBuffer
                        val colorSpace = result.colorSpace
                        val bitmap = Bitmap.wrapHardwareBuffer(hardwareBuffer, colorSpace)
                        hardwareBuffer.close()
                        if (bitmap != null) {
                            val softBitmap = bitmap.copy(Bitmap.Config.ARGB_8888, false)
                            bitmap.recycle()
                            val stream = ByteArrayOutputStream()
                            softBitmap.compress(Bitmap.CompressFormat.PNG, 90, stream)
                            softBitmap.recycle()
                            callback(stream.toByteArray())
                        } else {
                            Log.e(TAG, "Failed to wrap hardware buffer into bitmap")
                            callback(null)
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "Screenshot compress failed: ${e.message}")
                        handler.post {
                            android.widget.Toast.makeText(applicationContext, "Screenshot Compress Error", android.widget.Toast.LENGTH_SHORT).show()
                        }
                        callback(null)
                    }
                }
                override fun onFailure(errorCode: Int) {
                    Log.e(TAG, "Screenshot failed with error: $errorCode")
                    handler.post {
                        android.widget.Toast.makeText(applicationContext, "Native Screenshot Failed: $errorCode", android.widget.Toast.LENGTH_SHORT).show()
                    }
                    callback(null)
                }
            }
        )
    }

    fun takeScreenshotCompat(callback: (ByteArray?) -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            takeScreenshot { bytes ->
                if (bytes != null) {
                    callback(bytes)
                } else {
                    Log.w(TAG, "Native accessibility screenshot failed. Falling back to MediaProjection.")
                    val projection = mediaProjection
                    if (projection != null) {
                        takeScreenshotMediaProjection(projection, callback)
                    } else {
                        Log.e(TAG, "MediaProjection was null during native fallback.")
                        Handler(Looper.getMainLooper()).post {
                            android.widget.Toast.makeText(applicationContext, "Fallback Failed: MediaProjection Null", android.widget.Toast.LENGTH_SHORT).show()
                        }
                        callback(null)
                    }
                }
            }
        } else {
            val projection = mediaProjection
            if (projection != null) {
                takeScreenshotMediaProjection(projection, callback)
            } else {
                Log.e(TAG, "takeScreenshot requires API 30+ or MediaProjection")
                Handler(Looper.getMainLooper()).post {
                    android.widget.Toast.makeText(applicationContext, "Screenshot requires MediaProjection", android.widget.Toast.LENGTH_SHORT).show()
                }
                callback(null)
            }
        }
    }

    private fun takeScreenshotMediaProjection(
        projection: MediaProjection,
        callback: (ByteArray?) -> Unit
    ) {
        try {
            val wm = getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
            val display = wm.defaultDisplay
            val metrics = android.util.DisplayMetrics()
            display.getRealMetrics(metrics)
            val width = metrics.widthPixels
            val height = metrics.heightPixels
            val dpi = metrics.densityDpi

            val imageReader = ImageReader.newInstance(
                width, height,
                PixelFormat.RGBA_8888, 2
            )

            val flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC

            val virtualDisplay = projection.createVirtualDisplay(
                "ScreenCapture",
                width, height, dpi,
                flags,
                imageReader.surface, null, null
            )

            imageReader.setOnImageAvailableListener(object : ImageReader.OnImageAvailableListener {
                private var captured = false

                override fun onImageAvailable(reader: ImageReader) {
                    if (captured) return
                    captured = true

                    var image: Image? = null
                    var bitmap: Bitmap? = null
                    val bos = ByteArrayOutputStream()

                    try {
                        image = reader.acquireLatestImage()
                        if (image != null) {
                            val planes = image.planes
                            val buffer = planes[0].buffer
                            val pixelStride = planes[0].pixelStride
                            val rowStride = planes[0].rowStride
                            val rowPadding = rowStride - pixelStride * width

                            bitmap = Bitmap.createBitmap(
                                width + rowPadding / pixelStride,
                                height,
                                Bitmap.Config.ARGB_8888
                            )
                            bitmap.copyPixelsFromBuffer(buffer)

                            val croppedBitmap = Bitmap.createBitmap(bitmap, 0, 0, width, height)
                            croppedBitmap.compress(Bitmap.CompressFormat.PNG, 90, bos)
                            croppedBitmap.recycle()

                            callback(bos.toByteArray())
                        } else {
                            callback(null)
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "MediaProjection screenshot error: ${e.message}")
                        Handler(Looper.getMainLooper()).post {
                            android.widget.Toast.makeText(applicationContext, "MediaProjection Error: ${e.message}", android.widget.Toast.LENGTH_SHORT).show()
                        }
                        callback(null)
                    } finally {
                        image?.close()
                        bitmap?.recycle()
                        virtualDisplay?.release()
                        imageReader.close()
                    }
                }
            }, Handler(Looper.getMainLooper()))

        } catch (e: Exception) {
            Log.e(TAG, "MediaProjection setup failed: ${e.message}")
            Handler(Looper.getMainLooper()).post {
                android.widget.Toast.makeText(applicationContext, "MediaProjection Setup Error: ${e.message}", android.widget.Toast.LENGTH_SHORT).show()
            }
            callback(null)
        }
    }

    fun performTap(x: Float, y: Float) {
        Log.d(TAG, "performTap: dispatching gesture at ($x, $y)")
        val path = Path().also { it.moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 100)
        
        val handler = Handler(Looper.getMainLooper())
        val success = dispatchGesture(
            GestureDescription.Builder().addStroke(stroke).build(),
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    Log.d(TAG, "performTap: gesture completed at ($x, $y)")
                }
                override fun onCancelled(gestureDescription: GestureDescription?) {
                    Log.e(TAG, "performTap: gesture cancelled at ($x, $y)")
                }
            },
            handler
        )
        Log.d(TAG, "performTap: dispatchGesture returned $success")
    }

    fun performSwipe(x1: Float, y1: Float, x2: Float, y2: Float, duration: Long) {
        Log.d(TAG, "performSwipe: dispatching swipe from ($x1, $y1) to ($x2, $y2) duration $duration")
        val path = Path().also {
            it.moveTo(x1, y1)
            it.lineTo(x2, y2)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, duration)
        val handler = Handler(Looper.getMainLooper())
        val success = dispatchGesture(
            GestureDescription.Builder().addStroke(stroke).build(),
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    Log.d(TAG, "performSwipe: swipe completed from ($x1, $y1) to ($x2, $y2)")
                }
                override fun onCancelled(gestureDescription: GestureDescription?) {
                    Log.e(TAG, "performSwipe: swipe cancelled")
                }
            },
            handler
        )
        Log.d(TAG, "performSwipe: dispatchGesture returned $success")
    }

    // ── Continuous multi-touch relay (LAN viewer) ──────────────────────────────
    //
    // The LAN viewer streams raw per-pointer down/move/up events. We replay them as live,
    // continued, simultaneous accessibility strokes so a press registers immediately (not only
    // on release) and multiple fingers work (pinch-zoom, two-finger scroll).
    //
    // All pointer state is confined to [touchHandler]'s thread; only one gesture is dispatched at
    // a time — a stroke can only be continued (StrokeDescription.continueStroke) after the prior
    // segment completes. While any pointer is down we keep re-dispatching short segments to hold
    // the touch alive; movement between segments becomes a drag.

    private class TouchPointer(var lastX: Float, var lastY: Float) {
        var targetX: Float = lastX
        var targetY: Float = lastY
        var stroke: GestureDescription.StrokeDescription? = null
        var liftPending: Boolean = false
    }

    private val touchThread = HandlerThread("TouchRelay").apply { start() }
    private val touchHandler = Handler(touchThread.looper)
    private val touchPointers = LinkedHashMap<Int, TouchPointer>()
    private var touchInFlight = false

    /** Called (off the main thread) by [LocalStreamServer] for each viewer touch event. */
    fun dispatchTouch(id: Int, phase: String, x: Float, y: Float) {
        touchHandler.post {
            when (phase) {
                "down" -> touchPointers[id] = TouchPointer(x, y)
                "move" -> touchPointers[id]?.let { it.targetX = x; it.targetY = y }
                "up" -> {
                    val p = touchPointers[id]
                    if (p != null) {
                        p.targetX = x
                        p.targetY = y
                        p.liftPending = true
                    }
                }
            }
            dispatchTouchSegment()
        }
    }

    /** Lifts all currently-held fingers (e.g. the viewer disconnected mid-gesture). */
    fun cancelAllTouches() {
        touchHandler.post {
            if (touchPointers.isEmpty()) return@post
            for (p in touchPointers.values) p.liftPending = true
            dispatchTouchSegment()
        }
    }

    /** Runs on [touchHandler]'s thread. Builds one gesture covering every active pointer. */
    private fun dispatchTouchSegment() {
        if (touchInFlight || touchPointers.isEmpty()) return

        val builder = GestureDescription.Builder()
        val lifted = ArrayList<Int>()
        var strokes = 0

        for ((id, p) in touchPointers) {
            val willContinue = !p.liftPending
            val path = Path().apply {
                moveTo(p.lastX, p.lastY)
                lineTo(p.targetX, p.targetY)
            }
            val stroke = p.stroke?.continueStroke(path, 0, TOUCH_TICK_MS, willContinue)
                ?: GestureDescription.StrokeDescription(path, 0, TOUCH_TICK_MS, willContinue)
            p.stroke = stroke
            p.lastX = p.targetX
            p.lastY = p.targetY
            builder.addStroke(stroke)
            strokes++
            if (p.liftPending) lifted.add(id)
        }
        if (strokes == 0) return

        touchInFlight = true
        try {
            dispatchGesture(
                builder.build(),
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) = onTouchSegmentDone(lifted)
                    override fun onCancelled(gestureDescription: GestureDescription?) = onTouchSegmentDone(lifted)
                },
                touchHandler,
            )
        } catch (e: Exception) {
            Log.e(TAG, "dispatchTouchSegment failed: ${e.message}")
            touchInFlight = false
            for (id in lifted) touchPointers.remove(id)
        }
    }

    private fun onTouchSegmentDone(lifted: List<Int>) {
        for (id in lifted) touchPointers.remove(id)
        touchInFlight = false
        // Keep re-dispatching while any finger is still down (holds the touch alive; movement
        // between segments becomes a live drag).
        if (touchPointers.isNotEmpty()) dispatchTouchSegment()
    }

    /// Closes the app that is currently visible to the user.
    fun closeCurrentApp() {
        // Snapshot the foreground app package while we still have focus
        val targetPkg  = rootInActiveWindow?.packageName?.toString()
        val ownPkg     = packageName  // "com.example.controller_phone"

        performGlobalAction(GLOBAL_ACTION_RECENTS)

        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            val root = rootInActiveWindow
            if (root != null) {
                // In recents, the node packages usually belong to the launcher!
                // So dismissTaskByPackage might fail unless the launcher exposes it perfectly.
                val dismissed = dismissTaskByPackage(root, targetPkg, ownPkg)
                root.recycle()
                if (!dismissed) swipeCardAway()
            } else {
                swipeCardAway()
            }
        }, 800)
    }

    private fun dismissTaskByPackage(
        node: AccessibilityNodeInfo,
        targetPkg: String?,
        ownPkg: String,
    ): Boolean {
        val nodePkg = node.packageName?.toString() ?: ""

        // Never touch our own process
        if (nodePkg == ownPkg) {
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                val found = dismissTaskByPackage(child, targetPkg, ownPkg)
                child.recycle()
                if (found) return true
            }
            return false
        }

        val supportsDismiss = node.isVisibleToUser &&
                node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_DISMISS }

        if (supportsDismiss) {
            // Note: nodePkg is likely the launcher, so checking targetPkg here often fails.
            // But we keep it as a safe guard if the launcher happens to use realistic packages.
            val isTarget = targetPkg == null || nodePkg == targetPkg
            if (isTarget) {
                Log.d(TAG, "Dismissing task card: pkg=$nodePkg")
                return node.performAction(AccessibilityNodeInfo.ACTION_DISMISS)
            }
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = dismissTaskByPackage(child, targetPkg, ownPkg)
            child.recycle()
            if (found) return true
        }
        return false
    }

    /// Gesture fallback: 
    /// 1. Swipe LEFT (to drag the latest app card from the right side into the center)
    /// 2. Wait for settling animation.
    /// 3. Swipe UP to dismiss it.
    private fun swipeCardAway() {
        val m = resources.displayMetrics
        
        // 1. Swipe Left (Right-to-Left drag)
        val swipeLeftPath = Path().also {
            it.moveTo(m.widthPixels * 0.9f, m.heightPixels * 0.5f)    // Start right
            it.lineTo(m.widthPixels * 0.1f, m.heightPixels * 0.5f)    // Drag left
        }
        val swipeLeft = GestureDescription.StrokeDescription(swipeLeftPath, 0, 350)
        
        dispatchGesture(
            GestureDescription.Builder().addStroke(swipeLeft).build(),
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    // Wait for the scrolling carousel to stop sliding
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                        // 2. Swipe Up
                        val swipeUpPath = Path().also {
                            it.moveTo(m.widthPixels * 0.5f, m.heightPixels * 0.6f)
                            it.lineTo(m.widthPixels * 0.5f, m.heightPixels * 0.05f)
                        }
                        val swipeUp = GestureDescription.StrokeDescription(swipeUpPath, 0, 300)
                        
                        dispatchGesture(
                            GestureDescription.Builder().addStroke(swipeUp).build(),
                            null, null
                        )
                    }, 400)
                }
            },
            null
        )
    }

    // ── Screen reading ────────────────────────────────────────────────────────

    /**
     * What is on screen now, as JSON: `{package, title, elements:[{type, label, detail, id,
     * pressable, enabled, selected, checked, bounds}]}`, or `{error}` when it can't be read.
     */
    fun getScreenContent(): String {
        val screen = readScreen()
            ?: return JSONObject().put("error", "screen not accessible").toString()
        val elements = JSONArray()
        for (e in ScreenReader.elements(screen.root)) {
            elements.put(
                JSONObject()
                    .put("type", e.type)
                    .put("label", e.label)
                    .put("detail", e.detail)
                    .put("id", e.id ?: JSONObject.NULL)
                    .put("pressable", e.pressable)
                    .put("enabled", e.enabled)
                    .put("selected", e.selected)
                    .put("checked", e.checked ?: JSONObject.NULL)
                    .put("bounds", JSONArray(listOf(e.bounds.left, e.bounds.top, e.bounds.right, e.bounds.bottom)))
            )
        }
        return JSONObject()
            .put("package", screen.app)
            .put("title", screen.title)
            .put("elements", elements)
            .toString()
    }

    private fun readScreen(): Screen? {
        val root = rootInActiveWindow ?: return null
        return Screen(root.packageName?.toString() ?: "", root.window?.title?.toString() ?: "", copyOf(root), root.windowId)
    }

    /** Copies the live tree; each copy keeps its node in [ScreenNode.source] so it can be pressed. */
    private fun copyOf(node: AccessibilityNodeInfo): ScreenNode {
        val r = Rect().also { node.getBoundsInScreen(it) }
        return ScreenNode(
            text = node.text?.toString(),
            description = node.contentDescription?.toString(),
            id = node.viewIdResourceName,
            visible = node.isVisibleToUser,
            enabled = node.isEnabled,
            clickable = node.isClickable,
            editable = node.isEditable,
            scrollable = node.isScrollable,
            selected = node.isSelected,
            checked = if (node.isCheckable) node.isChecked else null,
            bounds = Box(r.left, r.top, r.right, r.bottom),
            source = node,
            children = (0 until node.childCount).mapNotNull { node.getChild(it) }.map { copyOf(it) },
        )
    }

    fun wakeUp(): Boolean {
        return try {
            val pm = getSystemService(android.content.Context.POWER_SERVICE) as? android.os.PowerManager
            if (pm != null && !pm.isInteractive) {
                val wakeLock = pm.newWakeLock(
                    android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                            android.os.PowerManager.ACQUIRE_CAUSES_WAKEUP,
                    "ControllerPhone:WakeUp"
                )
                wakeLock.acquire(3000)
                wakeLock.release()
                Log.d("VoiceControlService", "wakeUp: Screen turned on")
                true
            } else {
                Log.d("VoiceControlService", "wakeUp: Screen was already on")
                true
            }
        } catch (e: Exception) {
            Log.e("VoiceControlService", "wakeUp failed: ${e.message}")
            false
        }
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

    // ── Click by label ────────────────────────────────────────────────────────

    /** Presses the element showing [label] (see [ScreenReader.findPressTarget]). */
    fun clickByLabel(label: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val target = ScreenReader.findPressTarget(copyOf(root), label)?.source as? AccessibilityNodeInfo
        return target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) ?: false
    }

    companion object {
        private const val TAG = "VoiceControlService"

        /** The screen counts as settled after this long without changes (ms). */
        private const val SETTLE_MS = 600L

        /** Length of each continuous-touch gesture segment (ms). */
        private const val TOUCH_TICK_MS = 40L

        @JvmField
        var instance: PhoneControlAccessibilityService? = null
        
        @JvmField
        var mediaProjection: MediaProjection? = null
    }
}
