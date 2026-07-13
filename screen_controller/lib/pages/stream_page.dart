import 'dart:async';
import 'dart:convert';
import 'package:flutter/material.dart';

import '../native_bridge.dart';

/// Renders the live host screen and forwards touch input back to it.
///
/// The whole video area is a touch surface: a tap becomes a `tap` action and a drag becomes a
/// `swipe`, mapped to the host's pixel coordinates. There is no on-screen button bar — the host's
/// own system navigation (back/home/recents) is visible in the stream and can be tapped directly.
class StreamPage extends StatefulWidget {
  final String host;
  final int port;
  const StreamPage({super.key, required this.host, required this.port});

  @override
  State<StreamPage> createState() => _StreamPageState();
}

class _StreamPageState extends State<StreamPage> {
  StreamSubscription<Map<String, dynamic>>? _sub;
  int _hostWidth = 0;
  int _hostHeight = 0;
  bool _connected = false;

  // Pointer tracking (in local widget coordinates).
  Offset? _downPos;
  Offset? _lastPos;
  DateTime? _downTime;
  static const double _tapSlop = 12.0;

  @override
  void initState() {
    super.initState();
    _sub = NativeBridge.events.listen(_onEvent);
    NativeBridge.connect(widget.host, widget.port);
  }

  @override
  void dispose() {
    _sub?.cancel();
    NativeBridge.disconnect();
    super.dispose();
  }

  void _onEvent(Map<String, dynamic> event) {
    switch (event['type']) {
      case 'meta':
        try {
          final data = jsonDecode(event['data'] as String) as Map<String, dynamic>;
          setState(() {
            _hostWidth = (data['width'] as num?)?.toInt() ?? _hostWidth;
            _hostHeight = (data['height'] as num?)?.toInt() ?? _hostHeight;
          });
        } catch (_) {}
        break;
      case 'state':
        setState(() => _connected = event['connected'] == true);
        break;
    }
  }

  Offset _toHost(Offset local, Size box) {
    if (_hostWidth <= 0 || _hostHeight <= 0) return Offset.zero;
    final x = (local.dx / box.width * _hostWidth).clamp(0, _hostWidth - 1);
    final y = (local.dy / box.height * _hostHeight).clamp(0, _hostHeight - 1);
    return Offset(x.toDouble(), y.toDouble());
  }

  void _onPointerUp(Size box) {
    final down = _downPos;
    final up = _lastPos ?? _downPos;
    final t = _downTime;
    if (down == null || up == null) return;

    final moved = (up - down).distance;
    if (moved <= _tapSlop) {
      final p = _toHost(down, box);
      NativeBridge.sendInput({'action': 'tap', 'x': p.dx, 'y': p.dy});
    } else {
      final a = _toHost(down, box);
      final b = _toHost(up, box);
      final duration = t == null
          ? 200
          : DateTime.now().difference(t).inMilliseconds.clamp(50, 2000);
      NativeBridge.sendInput({
        'action': 'swipe',
        'x1': a.dx,
        'y1': a.dy,
        'x2': b.dx,
        'y2': b.dy,
        'duration': duration,
      });
    }
    _downPos = null;
    _lastPos = null;
    _downTime = null;
  }

  @override
  Widget build(BuildContext context) {
    final hasSize = _hostWidth > 0 && _hostHeight > 0;
    return Scaffold(
      backgroundColor: Colors.black,
      body: SafeArea(
        child: Center(
          child: hasSize
              ? AspectRatio(
                  aspectRatio: _hostWidth / _hostHeight,
                  child: LayoutBuilder(
                    builder: (context, constraints) {
                      final box =
                          Size(constraints.maxWidth, constraints.maxHeight);
                      return Listener(
                        behavior: HitTestBehavior.opaque,
                        onPointerDown: (e) {
                          _downPos = e.localPosition;
                          _lastPos = e.localPosition;
                          _downTime = DateTime.now();
                        },
                        onPointerMove: (e) => _lastPos = e.localPosition,
                        onPointerUp: (e) => _onPointerUp(box),
                        child: const IgnorePointer(
                          child: AndroidView(
                            viewType: 'screen_controller/stream_view',
                          ),
                        ),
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
      ),
    );
  }
}
