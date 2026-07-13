import 'dart:async';
import 'dart:convert';
import 'package:flutter/material.dart';

import '../native_bridge.dart';

/// Renders the live host screen and forwards touch input back to it.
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

  // Swipe tracking (in host pixels).
  Offset? _panStartHost;
  Offset? _panLastHost;
  DateTime? _panStartTime;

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

  void _onTapUp(TapUpDetails d, Size box) {
    final p = _toHost(d.localPosition, box);
    NativeBridge.sendInput({'action': 'tap', 'x': p.dx, 'y': p.dy});
  }

  void _onPanStart(DragStartDetails d, Size box) {
    _panStartHost = _toHost(d.localPosition, box);
    _panLastHost = _panStartHost;
    _panStartTime = DateTime.now();
  }

  void _onPanUpdate(DragUpdateDetails d, Size box) {
    _panLastHost = _toHost(d.localPosition, box);
  }

  void _onPanEnd(DragEndDetails d) {
    final start = _panStartHost;
    final end = _panLastHost;
    final t = _panStartTime;
    if (start == null || end == null) return;
    final duration = t == null
        ? 250
        : DateTime.now().difference(t).inMilliseconds.clamp(50, 2000);
    NativeBridge.sendInput({
      'action': 'swipe',
      'x1': start.dx,
      'y1': start.dy,
      'x2': end.dx,
      'y2': end.dy,
      'duration': duration,
    });
    _panStartHost = null;
    _panLastHost = null;
    _panStartTime = null;
  }

  @override
  Widget build(BuildContext context) {
    final hasSize = _hostWidth > 0 && _hostHeight > 0;
    return Scaffold(
      backgroundColor: Colors.black,
      body: SafeArea(
        child: Column(
          children: [
            Expanded(
              child: Center(
                child: hasSize
                    ? AspectRatio(
                        aspectRatio: _hostWidth / _hostHeight,
                        child: LayoutBuilder(
                          builder: (context, constraints) {
                            final box = Size(
                                constraints.maxWidth, constraints.maxHeight);
                            return Stack(
                              fit: StackFit.expand,
                              children: [
                                const AndroidView(
                                  viewType: 'screen_controller/stream_view',
                                ),
                                GestureDetector(
                                  behavior: HitTestBehavior.opaque,
                                  onTapUp: (d) => _onTapUp(d, box),
                                  onPanStart: (d) => _onPanStart(d, box),
                                  onPanUpdate: (d) => _onPanUpdate(d, box),
                                  onPanEnd: _onPanEnd,
                                ),
                              ],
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
            _ControlBar(
              onBack: () => NativeBridge.sendInput({'action': 'back'}),
              onHome: () => NativeBridge.sendInput({'action': 'home'}),
              onRecents: () => NativeBridge.sendInput({'action': 'recents'}),
              onDisconnect: () => Navigator.of(context).pop(),
            ),
          ],
        ),
      ),
    );
  }
}

class _ControlBar extends StatelessWidget {
  final VoidCallback onBack;
  final VoidCallback onHome;
  final VoidCallback onRecents;
  final VoidCallback onDisconnect;

  const _ControlBar({
    required this.onBack,
    required this.onHome,
    required this.onRecents,
    required this.onDisconnect,
  });

  @override
  Widget build(BuildContext context) {
    return Container(
      color: const Color(0xFF1E293B),
      padding: const EdgeInsets.symmetric(vertical: 8),
      child: Row(
        mainAxisAlignment: MainAxisAlignment.spaceEvenly,
        children: [
          _btn(Icons.arrow_back, 'Back', onBack),
          _btn(Icons.home_outlined, 'Home', onHome),
          _btn(Icons.layers_outlined, 'Recents', onRecents),
          _btn(Icons.close, 'Disconnect', onDisconnect, color: Colors.redAccent),
        ],
      ),
    );
  }

  Widget _btn(IconData icon, String label, VoidCallback onTap,
      {Color color = Colors.white70}) {
    return TextButton(
      onPressed: onTap,
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          Icon(icon, color: color, size: 22),
          const SizedBox(height: 2),
          Text(label, style: TextStyle(color: color, fontSize: 11)),
        ],
      ),
    );
  }
}
