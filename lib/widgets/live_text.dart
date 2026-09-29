import 'dart:async';

import 'package:flutter/material.dart';

/// Texto que se atualiza a cada segundo (contadores de atraso e contagem regressiva).
class LiveText extends StatefulWidget {
  const LiveText({super.key, required this.builder, this.style});

  final String Function(DateTime now) builder;
  final TextStyle? style;

  @override
  State<LiveText> createState() => _LiveTextState();
}

class _LiveTextState extends State<LiveText> {
  Timer? _timer;

  @override
  void initState() {
    super.initState();
    _timer = Timer.periodic(const Duration(seconds: 1), (_) => setState(() {}));
  }

  @override
  void dispose() {
    _timer?.cancel();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => Text(widget.builder(DateTime.now()), style: widget.style);
}
