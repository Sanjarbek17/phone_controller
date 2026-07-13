import 'dart:async';

import 'package:flutter/material.dart';

import '../services/log_service.dart';
import '../utils/platform_util.dart';

/// Lets this phone share its screen over the local network so another phone
/// (the `screen_controller` viewer app) can watch and control it.
class LocalHostPanel extends StatefulWidget {
  const LocalHostPanel({super.key});

  @override
  State<LocalHostPanel> createState() => _LocalHostPanelState();
}

class _LocalHostPanelState extends State<LocalHostPanel> {
  bool _running = false;
  bool _busy = false;
  String? _ip;
  int? _port;

  @override
  void initState() {
    super.initState();
    // Restore the sharing state if the host is already running (e.g. app reopened).
    _refreshStatus();
  }

  Future<void> _refreshStatus() async {
    final status = await PlatformUtil.getLocalHostStatus();
    if (!mounted || status == null) return;
    if (status['running'] == true) {
      _applyRunning(status);
    }
  }

  Future<void> _start() async {
    if (_busy) return;
    setState(() => _busy = true);
    try {
      final granted = await PlatformUtil.requestScreenCaptureForStreaming();
      if (!granted) {
        _snack('Screen capture permission denied');
        return;
      }

      final started = await PlatformUtil.startLocalHost();
      if (!started) {
        _snack('Could not start screen share service');
        return;
      }

      // The foreground service brings up capture asynchronously; poll for the outcome.
      for (var i = 0; i < 40; i++) {
        await Future.delayed(const Duration(milliseconds: 250));
        final status = await PlatformUtil.getLocalHostStatus();
        if (status == null) continue;
        final error = status['error'] as String?;
        if (error != null && error.isNotEmpty) {
          _snack('Failed to start: $error');
          return;
        }
        if (status['running'] == true) {
          _applyRunning(status);
          return;
        }
      }
      // Fell through — do a final authoritative check before giving up.
      final finalStatus = await PlatformUtil.getLocalHostStatus();
      if (finalStatus?['running'] == true) {
        _applyRunning(finalStatus!);
      } else if ((finalStatus?['error'] as String?)?.isNotEmpty ?? false) {
        _snack('Failed to start: ${finalStatus!['error']}');
      } else {
        _snack('Still starting — check the controller app');
      }
    } catch (e) {
      logger.log('Local host start error: $e');
      _snack('Error: $e');
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  void _applyRunning(Map<String, dynamic> status) {
    setState(() {
      _running = true;
      _ip = status['ip'] as String?;
      _port = (status['port'] as num?)?.toInt();
    });
    logger.log('Local host started at $_ip:$_port');
  }

  Future<void> _stop() async {
    if (_busy) return;
    setState(() => _busy = true);
    await PlatformUtil.stopLocalHost();
    if (mounted) {
      setState(() {
        _running = false;
        _ip = null;
        _port = null;
        _busy = false;
      });
    }
  }

  void _snack(String msg) {
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(msg)));
  }

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(vertical: 24, horizontal: 16),
      decoration: BoxDecoration(
        color: Colors.white.withValues(alpha: 0.03),
        borderRadius: BorderRadius.circular(28),
        border: Border.all(color: Colors.white.withValues(alpha: 0.05)),
      ),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          Row(
            mainAxisAlignment: MainAxisAlignment.center,
            children: [
              Icon(
                _running ? Icons.cast_connected : Icons.cast,
                size: 16,
                color: _running ? Colors.greenAccent : Colors.white38,
              ),
              const SizedBox(width: 8),
              const Text(
                'LOCAL SCREEN SHARE',
                style: TextStyle(
                  fontSize: 11,
                  fontWeight: FontWeight.bold,
                  letterSpacing: 2,
                  color: Colors.white38,
                ),
              ),
            ],
          ),
          const SizedBox(height: 16),
          if (_running && _ip != null && _port != null) ...[
            SelectableText(
              '$_ip:$_port',
              style: const TextStyle(
                fontSize: 20,
                fontWeight: FontWeight.w700,
                color: Colors.greenAccent,
                letterSpacing: 1,
              ),
            ),
            const SizedBox(height: 4),
            const Text(
              'Discoverable on Wi-Fi. Connect from the controller app.',
              textAlign: TextAlign.center,
              style: TextStyle(fontSize: 12, color: Colors.white54),
            ),
            const SizedBox(height: 16),
          ] else ...[
            const Text(
              'Share this screen so another phone on the same\nWi-Fi can watch and control it.',
              textAlign: TextAlign.center,
              style: TextStyle(fontSize: 12, color: Colors.white54),
            ),
            const SizedBox(height: 16),
          ],
          SizedBox(
            width: double.infinity,
            height: 52,
            child: ElevatedButton.icon(
              onPressed: _busy ? null : (_running ? _stop : _start),
              style: ElevatedButton.styleFrom(
                backgroundColor:
                    _running ? Colors.red.withValues(alpha: 0.8) : Colors.blueAccent,
                foregroundColor: Colors.white,
                shape: RoundedRectangleBorder(
                  borderRadius: BorderRadius.circular(26),
                ),
              ),
              icon: _busy
                  ? const SizedBox(
                      width: 18,
                      height: 18,
                      child: CircularProgressIndicator(
                          strokeWidth: 2, color: Colors.white),
                    )
                  : Icon(_running ? Icons.stop : Icons.play_arrow),
              label: Text(_running ? 'Stop Sharing' : 'Start Sharing'),
            ),
          ),
        ],
      ),
    );
  }
}
