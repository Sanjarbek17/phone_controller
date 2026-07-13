import 'dart:async';
import 'package:flutter/material.dart';

import '../native_bridge.dart';
import 'stream_page.dart';

class DiscoveredHost {
  final String name;
  final String host;
  final int port;
  const DiscoveredHost(this.name, this.host, this.port);

  String get key => '$host:$port';
}

class HomePage extends StatefulWidget {
  const HomePage({super.key});

  @override
  State<HomePage> createState() => _HomePageState();
}

class _HomePageState extends State<HomePage> {
  final Map<String, DiscoveredHost> _hosts = {};
  final TextEditingController _ipController = TextEditingController();
  final TextEditingController _portController =
      TextEditingController(text: '7845');
  StreamSubscription<Map<String, dynamic>>? _sub;

  @override
  void initState() {
    super.initState();
    _sub = NativeBridge.events.listen(_onEvent);
    NativeBridge.startDiscovery();
  }

  @override
  void dispose() {
    _sub?.cancel();
    NativeBridge.stopDiscovery();
    _ipController.dispose();
    _portController.dispose();
    super.dispose();
  }

  void _onEvent(Map<String, dynamic> event) {
    if (event['type'] == 'host') {
      final h = DiscoveredHost(
        (event['name'] as String?) ?? 'Unknown',
        (event['host'] as String?) ?? '',
        (event['port'] as num?)?.toInt() ?? 0,
      );
      if (h.host.isEmpty || h.port <= 0) return;
      setState(() => _hosts[h.key] = h);
    }
  }

  void _openStream(String host, int port) {
    Navigator.of(context).push(
      MaterialPageRoute(builder: (_) => StreamPage(host: host, port: port)),
    );
  }

  void _connectManual() {
    final ip = _ipController.text.trim();
    final port = int.tryParse(_portController.text.trim()) ?? 0;
    if (ip.isEmpty || port <= 0) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('Enter a valid IP and port')),
      );
      return;
    }
    _openStream(ip, port);
  }

  @override
  Widget build(BuildContext context) {
    final hosts = _hosts.values.toList();
    return Scaffold(
      backgroundColor: const Color(0xFF0F172A),
      appBar: AppBar(
        title: const Text('Screen Controller'),
        backgroundColor: const Color(0xFF1E293B),
        foregroundColor: Colors.white,
      ),
      body: ListView(
        padding: const EdgeInsets.all(16),
        children: [
          const _SectionTitle('DISCOVERED ON WI-FI'),
          const SizedBox(height: 8),
          if (hosts.isEmpty)
            const Padding(
              padding: EdgeInsets.symmetric(vertical: 24),
              child: Center(
                child: Text(
                  'Searching for host phones…',
                  style: TextStyle(color: Colors.white38),
                ),
              ),
            )
          else
            ...hosts.map(
              (h) => Card(
                color: Colors.white.withValues(alpha: 0.04),
                child: ListTile(
                  leading: const Icon(Icons.smartphone, color: Colors.blueAccent),
                  title: Text(h.name,
                      style: const TextStyle(color: Colors.white)),
                  subtitle: Text(h.key,
                      style: const TextStyle(color: Colors.white54)),
                  trailing:
                      const Icon(Icons.play_arrow, color: Colors.greenAccent),
                  onTap: () => _openStream(h.host, h.port),
                ),
              ),
            ),
          const SizedBox(height: 24),
          const _SectionTitle('CONNECT MANUALLY'),
          const SizedBox(height: 12),
          Row(
            children: [
              Expanded(
                flex: 3,
                child: TextField(
                  controller: _ipController,
                  style: const TextStyle(color: Colors.white),
                  keyboardType: TextInputType.number,
                  decoration: _dec('Host IP', '192.168.1.42'),
                ),
              ),
              const SizedBox(width: 12),
              Expanded(
                flex: 1,
                child: TextField(
                  controller: _portController,
                  style: const TextStyle(color: Colors.white),
                  keyboardType: TextInputType.number,
                  decoration: _dec('Port', '7845'),
                ),
              ),
            ],
          ),
          const SizedBox(height: 16),
          SizedBox(
            height: 52,
            child: ElevatedButton.icon(
              onPressed: _connectManual,
              style: ElevatedButton.styleFrom(
                backgroundColor: Colors.blueAccent,
                foregroundColor: Colors.white,
                shape: RoundedRectangleBorder(
                    borderRadius: BorderRadius.circular(26)),
              ),
              icon: const Icon(Icons.cast_connected),
              label: const Text('Connect'),
            ),
          ),
        ],
      ),
    );
  }

  InputDecoration _dec(String label, String hint) => InputDecoration(
        labelText: label,
        hintText: hint,
        labelStyle: const TextStyle(color: Colors.white54),
        hintStyle: const TextStyle(color: Colors.white24),
        enabledBorder: const OutlineInputBorder(
          borderSide: BorderSide(color: Colors.white24),
        ),
        focusedBorder: const OutlineInputBorder(
          borderSide: BorderSide(color: Colors.blueAccent),
        ),
      );
}

class _SectionTitle extends StatelessWidget {
  final String text;
  const _SectionTitle(this.text);

  @override
  Widget build(BuildContext context) {
    return Text(
      text,
      style: const TextStyle(
        fontSize: 11,
        fontWeight: FontWeight.bold,
        letterSpacing: 2,
        color: Colors.white38,
      ),
    );
  }
}
