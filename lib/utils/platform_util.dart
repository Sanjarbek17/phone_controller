import 'package:flutter/services.dart';
import '../services/log_service.dart';

class PlatformUtil {
  static const _platform = MethodChannel('com.example.controller_phone/voice_control');

  static Future<bool> isAccessibilityServiceEnabled() async {
    try {
      final enabled = await _platform.invokeMethod<bool>('isAccessibilityServiceEnabled');
      return enabled ?? false;
    } catch (e) {
      logger.log("Error checking accessibility: $e");
      return false;
    }
  }

  static Future<void> openAccessibilitySettings() async {
    logger.log('Opening accessibility settings...');
    try {
      await _platform.invokeMethod('openAccessibilitySettings');
    } catch (e) {
      logger.log('Failed to open settings: $e');
    }
  }

  static Future<Map<String, int>?> getScreenSize() async {
    try {
      final size = await _platform.invokeMapMethod<String, int>('getScreenSize');
      return size;
    } catch (e) {
      logger.log("Error getting screen size: $e");
      return null;
    }
  }

  static Future<bool> requestScreenCapturePermission() async {
    try {
      final granted = await _platform.invokeMethod<bool>('requestScreenCapturePermission');
      return granted ?? false;
    } catch (e) {
      logger.log("Error requesting screen capture: $e");
      return false;
    }
  }

  /// Always shows the screen-capture prompt (unlike [requestScreenCapturePermission],
  /// which short-circuits on API 30+). Required for continuous H.264 streaming.
  static Future<bool> requestScreenCaptureForStreaming() async {
    try {
      final granted =
          await _platform.invokeMethod<bool>('requestScreenCaptureForStreaming');
      return granted ?? false;
    } catch (e) {
      logger.log("Error requesting streaming capture: $e");
      return false;
    }
  }

  /// Asks the native side to start the LAN screen-sharing foreground service.
  /// The service starts capture asynchronously — poll [getLocalHostStatus] for the result.
  static Future<bool> startLocalHost() async {
    try {
      final started = await _platform.invokeMethod<bool>('startLocalHost');
      return started ?? false;
    } catch (e) {
      logger.log("Error starting local host: $e");
      return false;
    }
  }

  /// Returns `{running, port, ip, error}` describing the local host, or null on channel error.
  static Future<Map<String, dynamic>?> getLocalHostStatus() async {
    try {
      return await _platform.invokeMapMethod<String, dynamic>('getLocalHostStatus');
    } catch (e) {
      logger.log("Error getting local host status: $e");
      return null;
    }
  }

  static Future<void> stopLocalHost() async {
    try {
      await _platform.invokeMethod('stopLocalHost');
    } catch (e) {
      logger.log("Error stopping local host: $e");
    }
  }

  static Future<String?> getLocalIpAddress() async {
    try {
      return await _platform.invokeMethod<String>('getLocalIpAddress');
    } catch (e) {
      logger.log("Error getting local IP: $e");
      return null;
    }
  }

  static Future<bool> installApk(String path) async {
    try {
      final success = await _platform.invokeMethod<bool>('installApk', {'path': path});
      return success ?? false;
    } catch (e) {
      logger.log("Error invoking installApk: $e");
      return false;
    }
  }
}
