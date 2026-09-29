import 'package:flutter/material.dart';

const seedColor = Color(0xFF00796B);
const lateColor = Color(0xFFC62828);
const okColor = Color(0xFF2E7D32);
const warnColor = Color(0xFFEF6C00);

/// Tema com alvos de toque grandes e alto contraste, pensado para idosos.
ThemeData buildTheme(Brightness brightness) {
  final scheme = ColorScheme.fromSeed(seedColor: seedColor, brightness: brightness);
  const buttonSize = Size(64, 56);
  const buttonText = TextStyle(fontSize: 18, fontWeight: FontWeight.w600);
  return ThemeData(
    colorScheme: scheme,
    useMaterial3: true,
    visualDensity: VisualDensity.standard,
    materialTapTargetSize: MaterialTapTargetSize.padded,
    appBarTheme: const AppBarTheme(centerTitle: false, titleTextStyle: null),
    filledButtonTheme: FilledButtonThemeData(
      style: FilledButton.styleFrom(minimumSize: buttonSize, textStyle: buttonText),
    ),
    outlinedButtonTheme: OutlinedButtonThemeData(
      style: OutlinedButton.styleFrom(minimumSize: buttonSize, textStyle: buttonText),
    ),
    textButtonTheme: TextButtonThemeData(
      style: TextButton.styleFrom(minimumSize: const Size(48, 48), textStyle: buttonText),
    ),
    listTileTheme: const ListTileThemeData(minVerticalPadding: 12),
    inputDecorationTheme: const InputDecorationTheme(border: OutlineInputBorder()),
    cardTheme: const CardThemeData(margin: EdgeInsets.symmetric(horizontal: 16, vertical: 6)),
  );
}

/// Fundo claro e opaco derivado de uma cor de destaque (evita o cinza da sombra do Card).
Color tinted(BuildContext context, Color color, [double alpha = 0.14]) =>
    Color.alphaBlend(color.withValues(alpha: alpha), Theme.of(context).colorScheme.surface);
