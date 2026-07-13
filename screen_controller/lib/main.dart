import 'package:flutter/material.dart';

import 'pages/home_page.dart';

void main() {
  runApp(const ScreenControllerApp());
}

class ScreenControllerApp extends StatelessWidget {
  const ScreenControllerApp({super.key});

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: 'Screen Controller',
      debugShowCheckedModeBanner: false,
      theme: ThemeData(
        brightness: Brightness.dark,
        primarySwatch: Colors.blue,
        useMaterial3: true,
      ),
      home: const HomePage(),
    );
  }
}
