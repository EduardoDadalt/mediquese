import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_localizations/flutter_localizations.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'core/theme.dart';
import 'features/home_shell.dart';
import 'features/onboarding/onboarding_page.dart';
import 'state/providers.dart';

class MediqueseApp extends ConsumerStatefulWidget {
  const MediqueseApp({super.key});

  @override
  ConsumerState<MediqueseApp> createState() => _MediqueseAppState();
}

class _MediqueseAppState extends ConsumerState<MediqueseApp> {
  late final AppLifecycleListener _lifecycle;
  StreamSubscription<String>? _events;
  Timer? _debounce;

  @override
  void initState() {
    super.initState();
    _lifecycle = AppLifecycleListener(onResume: _onResume);
    _events = ref.read(alarmBridgeProvider).events.listen(_onNativeEvent);
    WidgetsBinding.instance.addPostFrameCallback((_) => _onResume());
  }

  @override
  void dispose() {
    _lifecycle.dispose();
    _events?.cancel();
    _debounce?.cancel();
    super.dispose();
  }

  Future<void> _onResume() async {
    try {
      await ref.read(alarmSyncProvider).fullSync();
    } catch (e) {
      debugPrint('Falha ao sincronizar com o alarme: $e');
    }
    if (await ref.read(alarmBridgeProvider).consumeLaunchFromAlarm()) {
      ref.read(homeTabProvider.notifier).select(HomeTab.today);
    }
    if (mounted) ref.refreshAll();
  }

  void _onNativeEvent(String event) {
    if (event == 'launchFromAlarm') {
      ref.read(homeTabProvider.notifier).select(HomeTab.today);
      ref.read(alarmBridgeProvider).consumeLaunchFromAlarm();
    }
    // Agrupa rajadas de eventos (ex.: disparo + journal) em uma atualização só.
    _debounce?.cancel();
    _debounce = Timer(const Duration(milliseconds: 300), () async {
      try {
        await ref.read(alarmSyncProvider).drainJournal();
      } catch (e) {
        debugPrint('Falha ao ler o journal: $e');
      }
      if (mounted) ref.refreshAll();
    });
  }

  @override
  Widget build(BuildContext context) {
    final settings = ref.watch(settingsProvider);
    return MaterialApp(
      title: 'Mediquese',
      debugShowCheckedModeBanner: false,
      theme: buildTheme(Brightness.light),
      darkTheme: buildTheme(Brightness.dark),
      locale: const Locale('pt', 'BR'),
      supportedLocales: const [Locale('pt', 'BR')],
      localizationsDelegates: GlobalMaterialLocalizations.delegates,
      builder: (context, child) {
        final scale = settings.when(data: (s) => s.textScale, loading: () => 1.2, error: (_, _) => 1.2);
        return MediaQuery(
          data: MediaQuery.of(context).copyWith(
            textScaler: TextScaler.linear(scale),
            alwaysUse24HourFormat: true,
          ),
          child: child!,
        );
      },
      home: settings.when(
        data: (s) => s.onboardingDone ? const HomeShell() : const OnboardingPage(),
        loading: () => const Scaffold(body: Center(child: CircularProgressIndicator())),
        error: (e, _) => Scaffold(body: Center(child: Text('Erro ao abrir: $e'))),
      ),
    );
  }
}
