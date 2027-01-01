import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../services/map_service.dart';

/// Records app maps while the phone is being used, and opens any screen already mapped.
class MapPanel extends StatefulWidget {
  const MapPanel({super.key});

  @override
  State<MapPanel> createState() => _MapPanelState();
}

class _MapPanelState extends State<MapPanel> with WidgetsBindingObserver {
  MapsState _state = const MapsState(false, []);
  String? _message;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _run(mapService.load);
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  // New screens are recorded while other apps are open, so refresh on return.
  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) _run(mapService.load);
  }

  Future<void> _run(Future<MapsState> Function() action) async {
    try {
      final state = await action();
      if (mounted) setState(() { _state = state; _message = null; });
    } on PlatformException catch (e) {
      if (mounted) setState(() => _message = e.message);
    }
  }

  Future<void> _goTo(AppMapInfo map, String screen) async {
    String? problem;
    try {
      problem = await mapService.goTo(map.app, screen);
    } on PlatformException catch (e) {
      problem = e.message;
    }
    if (mounted) setState(() => _message = problem);
  }

  @override
  Widget build(BuildContext context) {
    final recording = _state.recording;
    return Container(
      padding: const EdgeInsets.symmetric(vertical: 24, horizontal: 16),
      decoration: BoxDecoration(
        color: Colors.white.withValues(alpha: 0.03),
        borderRadius: BorderRadius.circular(28),
        border: Border.all(color: Colors.white.withValues(alpha: 0.05)),
      ),
      child: Column(
        children: [
          const Text(
            'APP MAPS',
            style: TextStyle(
              fontSize: 11,
              fontWeight: FontWeight.bold,
              letterSpacing: 2,
              color: Colors.white38,
            ),
          ),
          const SizedBox(height: 16),
          Text(
            recording
                ? 'Recording. Open an app and visit its pages, then come back and stop.'
                : 'Record the pages of an app, then open any of them from here.',
            textAlign: TextAlign.center,
            style: const TextStyle(fontSize: 12, color: Colors.white54),
          ),
          if (_message != null) ...[
            const SizedBox(height: 8),
            Text(
              _message!,
              textAlign: TextAlign.center,
              style: const TextStyle(fontSize: 12, color: Colors.orangeAccent),
            ),
          ],
          const SizedBox(height: 16),
          SizedBox(
            width: double.infinity,
            height: 52,
            child: ElevatedButton.icon(
              onPressed: () => _run(recording ? mapService.stopRecording : mapService.startRecording),
              style: ElevatedButton.styleFrom(
                backgroundColor: recording ? Colors.red.withValues(alpha: 0.8) : Colors.blueAccent,
                foregroundColor: Colors.white,
              ),
              icon: Icon(recording ? Icons.stop : Icons.fiber_manual_record),
              label: Text(recording ? 'Stop Recording' : 'Record App Map'),
            ),
          ),
          for (final map in _state.maps)
            ExpansionTile(
              title: Text('${map.name} (${map.screens.length} screens)'),
              childrenPadding: const EdgeInsets.only(bottom: 12),
              children: [
                Wrap(
                  spacing: 8,
                  children: [
                    for (final screen in map.screens)
                      ActionChip(label: Text(screen), onPressed: () => _goTo(map, screen)),
                  ],
                ),
              ],
            ),
        ],
      ),
    );
  }
}
