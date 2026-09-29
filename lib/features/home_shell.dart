import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../core/theme.dart';
import '../state/providers.dart';
import 'history/history_page.dart';
import 'meds/meds_page.dart';
import 'settings/settings_page.dart';
import 'today/today_page.dart';

enum HomeTab { today, meds, history, settings }

class HomeTabNotifier extends Notifier<HomeTab> {
  @override
  HomeTab build() => HomeTab.today;

  void select(HomeTab tab) => state = tab;
}

final homeTabProvider = NotifierProvider<HomeTabNotifier, HomeTab>(HomeTabNotifier.new);

class HomeShell extends ConsumerWidget {
  const HomeShell({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final tab = ref.watch(homeTabProvider);
    final ringing = ref.watch(ringingProvider).value ?? false;
    return Scaffold(
      body: Column(
        children: [
          if (ringing) const _RingingBanner(),
          Expanded(
            child: IndexedStack(
              index: tab.index,
              children: const [TodayPage(), MedsPage(), HistoryPage(), SettingsPage()],
            ),
          ),
        ],
      ),
      bottomNavigationBar: NavigationBar(
        selectedIndex: tab.index,
        onDestinationSelected: (i) => ref.read(homeTabProvider.notifier).select(HomeTab.values[i]),
        destinations: const [
          NavigationDestination(icon: Icon(Icons.today_outlined), selectedIcon: Icon(Icons.today), label: 'Hoje'),
          NavigationDestination(icon: Icon(Icons.medication_outlined), selectedIcon: Icon(Icons.medication), label: 'Remédios'),
          NavigationDestination(icon: Icon(Icons.history), label: 'Histórico'),
          NavigationDestination(icon: Icon(Icons.settings_outlined), selectedIcon: Icon(Icons.settings), label: 'Ajustes'),
        ],
      ),
    );
  }
}

/// Faixa exibida enquanto o alarme toca com o app aberto.
class _RingingBanner extends ConsumerWidget {
  const _RingingBanner();

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    return Material(
      color: lateColor,
      child: SafeArea(
        bottom: false,
        child: Padding(
          padding: const EdgeInsets.fromLTRB(16, 8, 16, 12),
          child: Row(
            children: [
              const Icon(Icons.alarm, color: Colors.white, size: 32),
              const SizedBox(width: 12),
              const Expanded(
                child: Text(
                  'Alarme tocando',
                  style: TextStyle(color: Colors.white, fontSize: 20, fontWeight: FontWeight.bold),
                ),
              ),
              FilledButton(
                style: FilledButton.styleFrom(backgroundColor: Colors.white, foregroundColor: lateColor),
                onPressed: () async {
                  await ref.read(alarmBridgeProvider).silenceRinging();
                  ref.invalidate(ringingProvider);
                },
                child: const Text('Silenciar'),
              ),
            ],
          ),
        ),
      ),
    );
  }
}
