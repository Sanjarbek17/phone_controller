import 'dart:convert';
import 'package:flutter/services.dart';

/// Thin wrapper over the native method/event channels exposed by `MainActivity`.
class NativeBridge {
  static const MethodChannel _method = MethodChannel(
    'screen_controller/native',
  );
  static const EventChannel _events = EventChannel('screen_controller/events');

  static Stream<Map<String, dynamic>>? _stream;

  /// Broadcast stream of native events: `{type: host|state|meta|video, ...}`.
  static Stream<Map<String, dynamic>> get events {
    _stream ??= _events.receiveBroadcastStream().map(
      (e) => Map<String, dynamic>.from(e as Map),
    );
    return _stream!;
  }

  /// Creates the native video texture and returns its Flutter texture id.
  static Future<int> createTexture() async {
    final id = await _method.invokeMethod<int>('createTexture');
    return id ?? -1;
  }

  static Future<void> disposeTexture() =>
      _method.invokeMethod('disposeTexture');

  static Future<void> startDiscovery() =>
      _method.invokeMethod('startDiscovery');

  static Future<void> stopDiscovery() => _method.invokeMethod('stopDiscovery');

  static Future<void> connect(String host, int port) =>
      _method.invokeMethod('connect', {'host': host, 'port': port});

  static Future<void> disconnect() => _method.invokeMethod('disconnect');

  static Future<void> sendInput(Map<String, dynamic> action) =>
      _method.invokeMethod('sendInput', {'json': jsonEncode(action)});
}
