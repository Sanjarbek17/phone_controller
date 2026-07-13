import 'package:flutter_test/flutter_test.dart';

import 'package:screen_controller/main.dart';

void main() {
  testWidgets('App builds', (WidgetTester tester) async {
    await tester.pumpWidget(const ScreenControllerApp());
    expect(find.text('Screen Controller'), findsWidgets);
  });
}
