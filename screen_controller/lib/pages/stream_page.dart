import 'dart:async';
import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../native_bridge.dart';

/// Renders the live host screen and forwards touch input back to it.
///
/// The whole video area is a touch surface. Every pointer (finger) is streamed to the host as raw
/// `touch` down/move/up events keyed by pointer id, so a press registers instantly (not only on
/// release) and multiple fingers work (pinch-zoom, two-finger scroll). Coordinates are mapped to
/// the host's pixels via META. There is no on-screen button bar — the host's own system navigation
/// (back/home/recents) is visible in the stream and can be tapped directly.
class StreamPage extends StatefulWidget {
  final String host;
  final int port;

  /// Encode-quality request sent to the host once connected.
  final int maxDim; // longer-side resolution cap, in host pixels
  final int bitrate; // bits per second

  const StreamPage({
    super.key,
    required this.host,
    required this.port,
    required this.maxDim,
    required this.bitrate,
  });

  @override
  State<StreamPage> createState() => _StreamPageState();
}

class _StreamPageState extends State<StreamPage> {
  StreamSubscription<Map<String, dynamic>>? _sub;
  int _hostWidth = 0;
  int _hostHeight = 0;
  bool _connected = false;
  int? _textureId;

  /// Why this phone can't show the video, or null while decoding works.
  String? _videoError;

  // Last host-pixel position sent per active pointer, to coalesce redundant move events.
  final Map<int, Offset> _lastSent = {};

  @override
  void initState() {
    super.initState();
    // Hide this phone's own nav/status bars so the stream fills the screen.
    SystemChrome.setEnabledSystemUIMode(SystemUiMode.immersiveSticky);
    _sub = NativeBridge.events.listen(_onEvent);
    _start();
  }

  Future<void> _start() async {
    // Create the native video texture first, then connect so the decoder has a surface.
    final id = await NativeBridge.createTexture();
    if (!mounted) return;
    setState(() => _textureId = id);
    await NativeBridge.connect(widget.host, widget.port);
  }

  @override
  void dispose() {
    SystemChrome.setEnabledSystemUIMode(SystemUiMode.edgeToEdge);
    _sub?.cancel();
    NativeBridge.disconnect();
    NativeBridge.disposeTexture();
    super.dispose();
  }

  void _onEvent(Map<String, dynamic> event) {
    switch (event['type']) {
      case 'meta':
        try {
          final data =
              jsonDecode(event['data'] as String) as Map<String, dynamic>;
          setState(() {
            _hostWidth = (data['width'] as num?)?.toInt() ?? _hostWidth;
            _hostHeight = (data['height'] as num?)?.toInt() ?? _hostHeight;
          });
        } catch (_) {}
        break;
      case 'video':
        setState(() => _videoError = event['error'] as String?);
        break;
      case 'state':
        final connected = event['connected'] == true;
        setState(() => _connected = connected);
        if (connected) {
          // Ask the host to (re)encode at the chosen quality now that the socket is up.
          NativeBridge.sendInput({
            'action': 'quality',
            'maxDim': widget.maxDim,
            'bitrate': widget.bitrate,
          });
        }
        break;
    }
  }

  Offset _toHost(Offset local, Size box) {
    if (_hostWidth <= 0 || _hostHeight <= 0) return Offset.zero;
    final x = (local.dx / box.width * _hostWidth).clamp(0, _hostWidth - 1);
    final y = (local.dy / box.height * _hostHeight).clamp(0, _hostHeight - 1);
    return Offset(x.toDouble(), y.toDouble());
  }

  void _sendTouch(int id, String phase, Offset host) {
    NativeBridge.sendInput({
      'action': 'touch',
      'phase': phase,
      'id': id,
      'x': host.dx,
      'y': host.dy,
    });
  }

  void _onPointerDown(PointerDownEvent e, Size box) {
    if (_hostWidth <= 0 || _hostHeight <= 0) return;
    final host = _toHost(e.localPosition, box);
    _lastSent[e.pointer] = host;
    _sendTouch(e.pointer, 'down', host);
  }

  void _onPointerMove(PointerMoveEvent e, Size box) {
    if (!_lastSent.containsKey(e.pointer)) return;
    final host = _toHost(e.localPosition, box);
    // Coalesce: only send when the mapped host position actually changed.
    if ((host - _lastSent[e.pointer]!).distanceSquared < 1.0) return;
    _lastSent[e.pointer] = host;
    _sendTouch(e.pointer, 'move', host);
  }

  void _onPointerEnd(int pointer, Offset local, Size box) {
    if (_lastSent.remove(pointer) == null) return;
    _sendTouch(pointer, 'up', _toHost(local, box));
  }

  @override
  Widget build(BuildContext context) {
    final hasSize =
        _hostWidth > 0 &&
        _hostHeight > 0 &&
        _textureId != null &&
        _textureId! >= 0;
    return Scaffold(
      backgroundColor: Colors.black,
      body: Center(
        child: _videoError != null
            ? Padding(
                padding: const EdgeInsets.all(24),
                child: Text(
                  "This phone can't play the video.\n$_videoError",
                  textAlign: TextAlign.center,
                  style: const TextStyle(color: Colors.white70),
                ),
              )
            : hasSize
            ? AspectRatio(
                aspectRatio: _hostWidth / _hostHeight,
                child: LayoutBuilder(
                  builder: (context, constraints) {
                    final box = Size(
                      constraints.maxWidth,
                      constraints.maxHeight,
                    );
                    return Listener(
                      behavior: HitTestBehavior.opaque,
                      onPointerDown: (e) => _onPointerDown(e, box),
                      onPointerMove: (e) => _onPointerMove(e, box),
                      onPointerUp: (e) =>
                          _onPointerEnd(e.pointer, e.localPosition, box),
                      onPointerCancel: (e) =>
                          _onPointerEnd(e.pointer, e.localPosition, box),
                      child: Texture(textureId: _textureId!),
                    );
                  },
                ),
              )
            : Column(
                mainAxisSize: MainAxisSize.min,
                children: [
                  const CircularProgressIndicator(),
                  const SizedBox(height: 16),
                  Text(
                    _connected
                        ? 'Waiting for video…'
                        : 'Connecting to ${widget.host}:${widget.port}…',
                    style: const TextStyle(color: Colors.white54),
                  ),
                ],
              ),
      ),
    );
  }
}
