import 'dart:convert';
import 'package:flutter/services.dart';

class AppMapInfo {
  final String app;
  final String name;
  final List<String> screens;
  const AppMapInfo(this.app, this.name, this.screens);
}

class MapsState {
  final bool recording;
  final List<AppMapInfo> maps;
  const MapsState(this.recording, this.maps);
}

class PageChoice {
  final String app;
  final String name;
  final String screen;
  const PageChoice(this.app, this.name, this.screen);
}

/// What came of a sentence: a problem, pages to choose from, or neither when the page was opened.
class SayResult {
  final String? problem;
  final List<PageChoice> choices;
  const SayResult(this.problem, this.choices);
}

/// Single responsibility: record app maps and follow them, via the Accessibility Service.
/// Every call throws a [PlatformException] when that service is off.
class MapService {
  static const _platform = MethodChannel('com.example.controller_phone/voice_control');

  Future<MapsState> load() => _state('getMaps');
  Future<MapsState> startRecording() => _state('startMapRecording');
  Future<MapsState> stopRecording() => _state('stopMapRecording');

  Future<MapsState> _state(String method) async {
    final json = jsonDecode((await _platform.invokeMethod<String>(method))!) as Map<String, dynamic>;
    return MapsState(json['recording'] as bool, [
      for (final m in json['maps'] as List)
        AppMapInfo(m['app'] as String, m['name'] as String, List<String>.from(m['screens'] as List)),
    ]);
  }

  /// Opens [screen] of [app]. Returns null when it got there, otherwise why it stopped.
  Future<String?> goTo(String app, String screen) async {
    final answer = await _platform.invokeMethod<String>('goToScreen', {'app': app, 'screen': screen});
    return (jsonDecode(answer!) as Map<String, dynamic>)['error'] as String?;
  }

  /// Opens the page that [text] asks for, in plain words.
  Future<SayResult> say(String text) async {
    final json = jsonDecode((await _platform.invokeMethod<String>('say', {'text': text}))!) as Map<String, dynamic>;
    return SayResult(json['error'] as String?, [
      for (final c in json['choices'] as List)
        PageChoice(c['app'] as String, c['name'] as String, c['screen'] as String),
    ]);
  }
}

final mapService = MapService();
