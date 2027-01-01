package com.example.voice_control_plugin

import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.MethodChannel.MethodCallHandler
import io.flutter.plugin.common.MethodChannel.Result
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.text.TextUtils
import android.media.ToneGenerator
import android.media.AudioManager
import java.lang.reflect.Method
import android.view.KeyEvent
import android.app.Instrumentation
import android.util.Base64
import io.flutter.embedding.engine.plugins.activity.ActivityAware
import io.flutter.embedding.engine.plugins.activity.ActivityPluginBinding
import android.app.Activity
import android.os.Build

class VoiceControlPlugin: FlutterPlugin, MethodCallHandler, ActivityAware {
  private lateinit var channel : MethodChannel
  private var context: Context? = null
  private var activity: Activity? = null
  private var pendingPermissionResult: Result? = null
  private var pendingStreamingCapture = false
  private var capturedResultCode = 0
  private var capturedResultData: Intent? = null
  private val SCREEN_CAPTURE_REQUEST_CODE = 4321
  private val toneGen by lazy { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80) }

  override fun onAttachedToEngine(flutterPluginBinding: FlutterPlugin.FlutterPluginBinding) {
    context = flutterPluginBinding.applicationContext
    channel = MethodChannel(flutterPluginBinding.binaryMessenger, "com.example.controller_phone/voice_control")
    channel.setMethodCallHandler(this)
  }

  /** Returns the device's LAN IPv4 (preferring wlan), or null if none is available. */
  private fun getLocalIpAddress(): String? {
      return try {
          val interfaces = java.util.Collections.list(java.net.NetworkInterface.getNetworkInterfaces())
          var fallback: String? = null
          for (nif in interfaces) {
              if (!nif.isUp || nif.isLoopback) continue
              for (addr in java.util.Collections.list(nif.inetAddresses)) {
                  if (addr.isLoopbackAddress || addr !is java.net.Inet4Address) continue
                  val ip = addr.hostAddress ?: continue
                  if (nif.name.startsWith("wlan")) return ip
                  if (fallback == null) fallback = ip
              }
          }
          fallback
      } catch (e: Exception) {
          android.util.Log.e("VoiceControlPlugin", "getLocalIpAddress failed: ${e.message}")
          null
      }
  }

  private fun getServiceInstance(): Any? {
      return try {
          val outerClass = Class.forName("com.example.controller_phone.PhoneControlAccessibilityService")
          try {
              // Try direct public static @JvmField first
              val field = outerClass.getField("instance")
              field.get(null)
          } catch (e: Exception) {
              // Fallback to companion object
              val companionField = outerClass.getDeclaredField("Companion")
              companionField.isAccessible = true
              val companion = companionField.get(null)
              val getter = companion.javaClass.getDeclaredMethod("getInstance")
              getter.isAccessible = true
              getter.invoke(companion)
          }
      } catch (e: Exception) {
          android.util.Log.e("VoiceControlPlugin", "getServiceInstance failed", e)
          activity?.let { act ->
              act.runOnUiThread {
                  android.widget.Toast.makeText(act, "Service Init Error: ${e.javaClass.simpleName} - ${e.message}", android.widget.Toast.LENGTH_LONG).show()
              }
          }
          null
      }
  }

  override fun onMethodCall(call: MethodCall, result: Result) {
    if (call.method == "isAccessibilityServiceEnabled") {
      val ctx = context ?: return result.error("NO_CONTEXT", null, null)
      val expected = "${ctx.packageName}/com.example.controller_phone.PhoneControlAccessibilityService"
      val enabled = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
      val splitter = TextUtils.SimpleStringSplitter(':').also { it.setString(enabled) }
      result.success(splitter.any { it.equals(expected, ignoreCase = true) })
      return
    }

    if (call.method == "getScreenSize") {
      val ctx = context ?: return result.error("NO_CONTEXT", "Context is null", null)
      val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
      val display = wm.defaultDisplay
      val metrics = android.util.DisplayMetrics()
      display.getRealMetrics(metrics)
      val sizeMap = mapOf(
          "width" to metrics.widthPixels,
          "height" to metrics.heightPixels
      )
      result.success(sizeMap)
      return
    }

    if (call.method == "launchApp") {
      val appName = call.argument<String>("name") ?: ""
      val ctx = context ?: return result.success(false)
      val pm = ctx.packageManager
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
                  ctx.startActivity(intent)
                  result.success(true)
                  return
              }
          } catch (e: Exception) {}
      }
      result.success(false)
      return
    }

    if (call.method == "openAccessibilitySettings") {
        try {
            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context?.startActivity(intent)
            result.success(true)
        } catch (e: Exception) {
            result.error("INTENT_ERROR", e.message, null)
        }
        return
    }

    if (call.method == "requestScreenCapturePermission") {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            result.success(true)
            return
        }
        val act = activity
        if (act == null) {
            result.error("NO_ACTIVITY", "Activity is null", null)
            return
        }
        val manager = act.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as android.media.projection.MediaProjectionManager
        act.startActivityForResult(manager.createScreenCaptureIntent(), SCREEN_CAPTURE_REQUEST_CODE)
        pendingPermissionResult = result
        return
    }

    // Like requestScreenCapturePermission, but ALWAYS launches the capture prompt (even on API 30+):
    // continuous H.264 streaming needs a real MediaProjection, not the single-shot accessibility path.
    // We defer getMediaProjection() to the foreground service (Android 14 ordering requirement), so
    // here we only capture and remember the consent token (resultCode + data).
    if (call.method == "requestScreenCaptureForStreaming") {
        val act = activity
        if (act == null) {
            result.error("NO_ACTIVITY", "Activity is null", null)
            return
        }
        pendingStreamingCapture = true
        val manager = act.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as android.media.projection.MediaProjectionManager
        act.startActivityForResult(manager.createScreenCaptureIntent(), SCREEN_CAPTURE_REQUEST_CODE)
        pendingPermissionResult = result
        return
    }

    if (call.method == "startLocalHost") {
        val ctx = context ?: return result.error("NO_CONTEXT", "Context is null", null)
        val data = capturedResultData
        if (capturedResultCode == 0 || data == null) {
            result.error("NO_PROJECTION_TOKEN", "Screen capture was not granted", null)
            return
        }
        try {
            // Clear any stale error from a previous attempt so polling reflects this run only.
            try {
                val cls = Class.forName("com.example.controller_phone.LocalHostManager")
                val instance = cls.getField("INSTANCE").get(null)
                cls.getMethod("setError", String::class.java).invoke(instance, null as String?)
            } catch (_: Exception) {}

            val intent = Intent().apply {
                setClassName(ctx.packageName, "com.example.controller_phone.ScreenShareService")
                putExtra("result_code", capturedResultCode)
                putExtra("result_data", data)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(intent)
            } else {
                ctx.startService(intent)
            }
            // The service starts capture asynchronously; Dart polls getLocalHostStatus.
            result.success(true)
        } catch (e: Exception) {
            result.error("HOST_START_ERROR", "${e.javaClass.simpleName}: ${e.message}", null)
        }
        return
    }

    if (call.method == "getLocalHostStatus") {
        try {
            val cls = Class.forName("com.example.controller_phone.LocalHostManager")
            val running = cls.getMethod("isRunning").invoke(null) as Boolean
            val port = cls.getMethod("getPort").invoke(null) as Int
            val error = cls.getMethod("getLastError").invoke(null) as String?
            result.success(mapOf(
                "running" to running,
                "port" to port,
                "ip" to getLocalIpAddress(),
                "error" to error,
            ))
        } catch (e: Exception) {
            // Report the reflection failure in-band so the UI can display it instead of timing out.
            result.success(mapOf(
                "running" to false,
                "port" to -1,
                "ip" to getLocalIpAddress(),
                "error" to "status read failed: ${e.javaClass.simpleName}: ${e.message}",
            ))
        }
        return
    }

    if (call.method == "stopLocalHost") {
        val ctx = context
        try {
            if (ctx != null) {
                val intent = Intent().apply {
                    setClassName(ctx.packageName, "com.example.controller_phone.ScreenShareService")
                    action = "com.example.controller_phone.STOP_SCREEN_SHARE"
                }
                ctx.startService(intent)
            }
            // Also stop directly in case the service was never started.
            val cls = Class.forName("com.example.controller_phone.LocalHostManager")
            val instance = cls.getField("INSTANCE").get(null)
            cls.getMethod("stop").invoke(instance)
            result.success(true)
        } catch (e: Exception) {
            result.error("HOST_STOP_ERROR", e.message, null)
        }
        return
    }

    if (call.method == "getLocalIpAddress") {
        result.success(getLocalIpAddress())
        return
    }

    if (call.method == "playActivationSound") {
        toneGen.startTone(ToneGenerator.TONE_PROP_BEEP, 80)
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ 
            toneGen.startTone(ToneGenerator.TONE_PROP_BEEP, 80) 
        }, 120)
        result.success(true)
        return
    }

    if (call.method == "installApk") {
        val apkPath = call.argument<String>("path") ?: ""
        if (apkPath.isEmpty()) {
            result.error("INVALID_PATH", "Path is empty", null)
            return
        }
        val file = java.io.File(apkPath)
        if (!file.exists()) {
            result.error("FILE_NOT_FOUND", "APK file not found at $apkPath", null)
            return
        }
        val ctx = context ?: return result.error("NO_CONTEXT", "Context is null", null)
        val service = getServiceInstance()
        val startCtx = (service as? Context) ?: ctx
        try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION
                val uri = androidx.core.content.FileProvider.getUriForFile(
                    startCtx,
                    "${startCtx.packageName}.fileprovider",
                    file
                )
                setDataAndType(uri, "application/vnd.android.package-archive")
            }
            startCtx.startActivity(intent)
            result.success(true)
        } catch (e: Exception) {
            result.error("INSTALL_ERROR", e.message, null)
        }
        return
    }

    val service = getServiceInstance()

    try {
        when (call.method) {
            "performBack" -> {
                if (service == null) {
                    result.success(false)
                    return
                }
                service.javaClass.getMethod("performBack").invoke(service)
                result.success(true)
            }
            "performHome" -> {
                if (service != null) {
                    android.widget.Toast.makeText(context, "Accessibility Home Triggered", android.widget.Toast.LENGTH_SHORT).show()
                    service.javaClass.getMethod("performHome").invoke(service)
                    result.success("Accessibility Home Triggered")
                } else {
                    android.widget.Toast.makeText(context, "Intent Home Triggered", android.widget.Toast.LENGTH_SHORT).show()
                    try {
                        val intent = Intent(Intent.ACTION_MAIN).apply {
                            addCategory(Intent.CATEGORY_HOME)
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK
                        }
                        context?.startActivity(intent)
                        result.success("Intent Home Triggered")
                    } catch (e: Exception) {
                        result.success("Intent Error: ${e.message}")
                    }
                }
            }
            "performRecents" -> {
                if (service != null) {
                    service.javaClass.getMethod("performRecents").invoke(service)
                    result.success(true)
                } else {
                    // Fallback: simulate the App Switch key press on a background thread
                    try {
                        Thread {
                            val inst = Instrumentation()
                            inst.sendKeyDownUpSync(KeyEvent.KEYCODE_APP_SWITCH)
                        }.start()
                        result.success(true)
                    } catch (e: Exception) {
                        result.success(false)
                    }
                }
            }
            "performTap" -> {
                if (service == null) {
                    activity?.let { act ->
                        act.runOnUiThread {
                            android.widget.Toast.makeText(act, "Tap Failed: Service Disconnected", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                    return result.success(false)
                }
                activity?.let { act ->
                    act.runOnUiThread {
                        android.widget.Toast.makeText(act, "Accessibility Tap Triggered", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
                val x = (call.argument<Any>("x") as? Number)?.toFloat() ?: 0f
                val y = (call.argument<Any>("y") as? Number)?.toFloat() ?: 0f
                service.javaClass.getMethod("performTap", Float::class.java, Float::class.java).invoke(service, x, y)
                result.success(true)
            }
            "performSwipe" -> {
                if (service == null) {
                    activity?.let { act ->
                        act.runOnUiThread {
                            android.widget.Toast.makeText(act, "Swipe Failed: Service Disconnected", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                    return result.success(false)
                }
                activity?.let { act ->
                    act.runOnUiThread {
                        android.widget.Toast.makeText(act, "Accessibility Swipe Triggered", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
                val x1 = (call.argument<Any>("x1") as? Number)?.toFloat() ?: 0f
                val y1 = (call.argument<Any>("y1") as? Number)?.toFloat() ?: 0f
                val x2 = (call.argument<Any>("x2") as? Number)?.toFloat() ?: 0f
                val y2 = (call.argument<Any>("y2") as? Number)?.toFloat() ?: 0f
                val duration = (call.argument<Any>("duration") as? Number)?.toLong() ?: 300L
                service.javaClass.getMethod("performSwipe", Float::class.java, Float::class.java, Float::class.java, Float::class.java, Long::class.java)
                    .invoke(service, x1, y1, x2, y2, duration)
                result.success(true)
            }
            "getScreenContent" -> {
                if (service == null) return result.success("{\"error\":\"accessibility service not connected\"}")
                val content = service.javaClass.getMethod("getScreenContent").invoke(service) as? String ?: "{\"error\":\"accessibility service not connected\"}"
                result.success(content)
            }
            "takeScreenshot" -> {
                if (service == null) return result.success("ERROR_SERVICE_NULL")
                try {
                    // Invoke takeScreenshotCompat(callback) via reflection
                    val method = service.javaClass.getMethod("takeScreenshotCompat", Function1::class.java)
                    method.invoke(service, { bytes: ByteArray? ->
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            if (bytes != null) {
                                val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                                result.success(b64)
                            } else {
                                result.success("ERROR_CALLBACK_BYTES_NULL")
                            }
                        }
                    })
                } catch (e: Exception) {
                    result.success("ERROR_REFLECTION: ${e.javaClass.simpleName} - ${e.message}")
                }
            }
            "closeCurrentApp" -> {
                if (service == null) return result.success(false)
                service.javaClass.getMethod("closeCurrentApp").invoke(service)
                result.success(true)
            }
            "wakeUp" -> {
                if (service == null) return result.success(false)
                val success = service.javaClass.getMethod("wakeUp").invoke(service) as? Boolean ?: false
                result.success(success)
            }
            "writeText" -> {
                if (service == null) return result.success(false)
                val text = call.argument<String>("text") ?: ""
                val typed = service.javaClass.getMethod("inputText", String::class.java).invoke(service, text) as? Boolean ?: false
                result.success(typed)
            }
            "clickByLabel" -> {
                if (service == null) return result.success(false)
                val label = call.argument<String>("label") ?: ""
                val clicked = service.javaClass.getMethod("clickByLabel", String::class.java).invoke(service, label) as? Boolean ?: false
                result.success(clicked)
            }
            "getMaps", "startMapRecording", "stopMapRecording" -> {
                if (service == null) return result.error("NO_SERVICE", "Accessibility is off", null)
                if (call.method != "getMaps") service.javaClass.getMethod(call.method).invoke(service)
                result.success(service.javaClass.getMethod("getMaps").invoke(service))
            }
            "goToScreen", "say" -> {
                if (service == null) return result.error("NO_SERVICE", "Accessibility is off", null)
                val names = if (call.method == "say") listOf("text") else listOf("app", "screen")
                val values = names.map { call.argument<String>(it) ?: "" }.toTypedArray()
                // Following a map takes seconds, so keep it off the main thread.
                Thread {
                    val answer = try {
                        service.javaClass.getMethod(call.method, *Array(values.size) { String::class.java })
                            .invoke(service, *values) as String
                    } catch (e: Exception) {
                        android.util.Log.e("VoiceControlPlugin", "${call.method} failed", e)
                        null
                    }
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        if (answer != null) result.success(answer) else result.error("GOTO_FAILED", "Could not follow the map", null)
                    }
                }.start()
            }
            else -> result.notImplemented()
        }
    } catch (e: Exception) {
        result.error("REFLECTION_ERROR", e.message, null)
    }
  }

  override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) {
    channel.setMethodCallHandler(null)
    context = null
  }

  override fun onAttachedToActivity(binding: ActivityPluginBinding) {
      activity = binding.activity
      binding.addActivityResultListener { requestCode, resultCode, data ->
          if (requestCode == SCREEN_CAPTURE_REQUEST_CODE) {
              val pending = pendingPermissionResult
              pendingPermissionResult = null
              val forStreaming = pendingStreamingCapture
              pendingStreamingCapture = false

              // Streaming path: just remember the consent token. getMediaProjection() is deferred to
              // ScreenShareService so it runs while the mediaProjection foreground service is active
              // (required on Android 14+). Consuming the token here would invalidate it.
              if (forStreaming) {
                  if (resultCode == Activity.RESULT_OK && data != null) {
                      capturedResultCode = resultCode
                      capturedResultData = data
                      pending?.success(true)
                  } else {
                      capturedResultCode = 0
                      capturedResultData = null
                      pending?.success(false)
                  }
                  return@addActivityResultListener true
              }

              if (resultCode == Activity.RESULT_OK && data != null) {
                  val act = activity
                  if (act != null) {
                      try {
                          val manager = act.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as android.media.projection.MediaProjectionManager
                          val projection = manager.getMediaProjection(resultCode, data)
                          val serviceClass = Class.forName("com.example.controller_phone.PhoneControlAccessibilityService")
                          val field = serviceClass.getField("mediaProjection")
                          field.set(null, projection)
                          
                          android.util.Log.d("VoiceControlPlugin", "MediaProjection stored in service.")
                          pending?.success(true)
                      } catch (e: Exception) {
                          android.util.Log.e("VoiceControlPlugin", "Failed to store MediaProjection: ${e.message}")
                          pending?.success(false)
                      }
                  } else {
                      pending?.success(false)
                  }
              } else {
                  pending?.success(false)
              }
              true
          } else {
              false
          }
      }
  }

  override fun onDetachedFromActivityForConfigChanges() {
      activity = null
  }

  override fun onReattachedToActivityForConfigChanges(binding: ActivityPluginBinding) {
      activity = binding.activity
  }

  override fun onDetachedFromActivity() {
      activity = null
  }
}
