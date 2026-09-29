import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../data/database.dart';
import '../data/dose_log_repository.dart';
import '../data/medication_repository.dart';
import '../data/models.dart';
import '../data/settings_repository.dart';
import '../native/alarm_bridge.dart';
import '../sync/alarm_sync.dart';

/// Sobrescrito em main() com o banco já aberto.
final databaseProvider = Provider<AppDatabase>((ref) => throw UnimplementedError('databaseProvider'));

final alarmBridgeProvider = Provider<AlarmBridge>((ref) => AlarmBridge());

final medicationRepositoryProvider = Provider((ref) => MedicationRepository(ref.watch(databaseProvider)));

final doseLogRepositoryProvider = Provider((ref) => DoseLogRepository(ref.watch(databaseProvider)));

final settingsRepositoryProvider = Provider((ref) => SettingsRepository(ref.watch(databaseProvider)));

final alarmSyncProvider = Provider(
  (ref) => AlarmSync(
    bridge: ref.watch(alarmBridgeProvider),
    medications: ref.watch(medicationRepositoryProvider),
    doseLog: ref.watch(doseLogRepositoryProvider),
    settings: ref.watch(settingsRepositoryProvider),
  ),
);

class SettingsNotifier extends AsyncNotifier<AppSettings> {
  @override
  Future<AppSettings> build() => ref.read(settingsRepositoryProvider).load();

  Future<void> save(AppSettings settings) async {
    await ref.read(settingsRepositoryProvider).save(settings);
    state = AsyncData(settings);
    await ref.read(alarmSyncProvider).syncSnapshot();
    ref.invalidate(todayProvider);
    ref.invalidate(diagnosticsProvider);
  }
}

final settingsProvider = AsyncNotifierProvider<SettingsNotifier, AppSettings>(SettingsNotifier.new);

final medicationsProvider = FutureProvider<List<Medication>>(
  (ref) => ref.watch(medicationRepositoryProvider).listAll(),
);

final ringingProvider = FutureProvider<bool>((ref) => ref.watch(alarmBridgeProvider).isRinging());

final diagnosticsProvider = FutureProvider<Diagnostics>(
  (ref) => ref.watch(alarmBridgeProvider).getDiagnostics(),
);

enum TodayStatus { taken, late, upcoming, missed, notRecorded }

class TodayItem {
  const TodayItem({required this.occurrence, this.log});

  final NativeOccurrence occurrence;
  final DoseLogEntry? log;

  TodayStatus get status {
    if (log?.status == DoseStatus.taken) return TodayStatus.taken;
    if (occurrence.state == NativeOccurrenceState.active) return TodayStatus.late;
    if (occurrence.state == NativeOccurrenceState.upcoming) return TodayStatus.upcoming;
    if (log?.status == DoseStatus.missed) return TodayStatus.missed;
    return TodayStatus.notRecorded;
  }
}

class TodayData {
  const TodayData({
    required this.late,
    required this.today,
    required this.lowStock,
    required this.settings,
    this.nextAlarmAt,
  });

  /// Doses que já tocaram e aguardam confirmação (inclusive de ontem).
  final List<TodayItem> late;
  final List<TodayItem> today;
  final List<Medication> lowStock;
  final AppSettings settings;
  final DateTime? nextAlarmAt;
}

final todayProvider = FutureProvider<TodayData>((ref) async {
  final bridge = ref.watch(alarmBridgeProvider);
  final logs = ref.watch(doseLogRepositoryProvider);
  final meds = await ref.watch(medicationsProvider.future);
  final settings = await ref.watch(settingsProvider.future);

  final now = DateTime.now();
  final start = DateTime(now.year, now.month, now.day);
  final end = start.add(const Duration(days: 1)).subtract(const Duration(milliseconds: 1));

  final active = await bridge.getActiveOccurrences();
  final occurrences = await bridge.listOccurrences(start, end);
  final keys = {...active.map((o) => o.key), ...occurrences.map((o) => o.key)};
  final byKey = {for (final l in await logs.byKeys(keys)) l.key: l};
  final diag = await bridge.getDiagnostics();

  return TodayData(
    late: [for (final o in active) TodayItem(occurrence: o, log: byKey[o.key])]
      ..sort((a, b) => a.occurrence.scheduledAt.compareTo(b.occurrence.scheduledAt)),
    today: [for (final o in occurrences) TodayItem(occurrence: o, log: byKey[o.key])],
    lowStock: meds.where((m) => m.active && m.stockLow).toList(),
    settings: settings,
    nextAlarmAt: diag.nextAlarmAt,
  );
});

class HistoryFilter {
  const HistoryFilter({this.medId, this.days = 30});

  final int? medId;
  final int days;

  @override
  bool operator ==(Object other) => other is HistoryFilter && other.medId == medId && other.days == days;

  @override
  int get hashCode => Object.hash(medId, days);
}

final historyProvider = FutureProvider.family<List<DoseLogEntry>, HistoryFilter>((ref, filter) {
  final now = DateTime.now();
  final to = DateTime(now.year, now.month, now.day).add(const Duration(days: 1));
  return ref.watch(doseLogRepositoryProvider).history(
        from: to.subtract(Duration(days: filter.days)),
        to: to,
        medId: filter.medId,
      );
});

/// Recarrega tudo que depende do motor nativo ou do banco.
extension RefreshAll on WidgetRef {
  void refreshAll() {
    invalidate(medicationsProvider);
    invalidate(todayProvider);
    invalidate(diagnosticsProvider);
    invalidate(historyProvider);
    invalidate(ringingProvider);
  }
}
