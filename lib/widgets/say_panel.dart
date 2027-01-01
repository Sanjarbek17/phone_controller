import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../services/map_service.dart';

/// Opens a page from a plain sentence, and asks which one when two fit equally well.
class SayPanel extends StatefulWidget {
  const SayPanel({super.key});

  @override
  State<SayPanel> createState() => _SayPanelState();
}

class _SayPanelState extends State<SayPanel> {
  final _text = TextEditingController();
  List<PageChoice> _choices = const [];
  String? _message;
  bool _busy = false;

  @override
  void dispose() {
    _text.dispose();
    super.dispose();
  }

  Future<void> _say() async {
    final text = _text.text.trim();
    if (text.isEmpty) return;
    FocusScope.of(context).unfocus();
    await _run(() => mapService.say(text));
  }

  Future<void> _open(PageChoice choice) =>
      _run(() async => SayResult(await mapService.goTo(choice.app, choice.screen), const []));

  Future<void> _run(Future<SayResult> Function() action) async {
    if (_busy) return;
    setState(() { _busy = true; _message = null; _choices = const []; });
    SayResult result;
    try {
      result = await action();
    } on PlatformException catch (e) {
      result = SayResult(e.message, const []);
    }
    if (mounted) setState(() { _busy = false; _message = result.problem; _choices = result.choices; });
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
        children: [
          const Text(
            'WHAT DO YOU NEED?',
            style: TextStyle(
              fontSize: 11,
              fontWeight: FontWeight.bold,
              letterSpacing: 2,
              color: Colors.white38,
            ),
          ),
          const SizedBox(height: 16),
          TextField(
            controller: _text,
            textInputAction: TextInputAction.go,
            onSubmitted: (_) => _say(),
            decoration: InputDecoration(
              hintText: 'For example: the clock is wrong',
              border: const OutlineInputBorder(),
              suffixIcon: IconButton(
                tooltip: 'Open',
                icon: const Icon(Icons.arrow_forward),
                onPressed: _busy ? null : _say,
              ),
            ),
          ),
          if (_choices.isNotEmpty) ...[
            const SizedBox(height: 16),
            const Text('Which one do you mean?', style: TextStyle(fontSize: 12, color: Colors.white54)),
            const SizedBox(height: 8),
            for (final choice in _choices)
              SizedBox(
                width: double.infinity,
                child: FilledButton.tonal(
                  onPressed: () => _open(choice),
                  child: Text('${choice.screen} (${choice.name})'),
                ),
              ),
          ],
          if (_message != null) ...[
            const SizedBox(height: 12),
            Text(
              _message!,
              textAlign: TextAlign.center,
              style: const TextStyle(fontSize: 12, color: Colors.orangeAccent),
            ),
          ],
        ],
      ),
    );
  }
}
