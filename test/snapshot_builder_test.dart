import 'package:flutter_test/flutter_test.dart';
import 'package:mediquese/data/models.dart';
import 'package:mediquese/sync/snapshot_builder.dart';

void main() {
  const settings = AppSettings(preAlertMin: 10, reAlarmIntervalMin: 15);

  Medication med({int id = 1, bool active = true, double? stock, List<Schedule>? schedules}) => Medication(
        id: id,
        name: 'Losartana',
        doseText: '1 comprimido',
        active: active,
        stockQty: stock,
        lowStockThreshold: 5,
        schedules: schedules ??
            [
              Schedule(id: 10, medId: id, time: '08:00', weekdays: {3, 1}, endDate: DateTime(2026, 12, 31)),
              Schedule(id: 11, medId: id, time: '20:00'),
            ],
      );

  test('gera um slot por horário com id estável e dados do remédio', () {
    final snap = buildSnapshot(version: 7, settings: settings, medications: [med(stock: 3)]);
    expect(snap['version'], 7);
    expect((snap['settings'] as Map)['preAlertMin'], 10);
    expect((snap['settings'] as Map)['reAlarmIntervalMin'], 15);

    final slots = snap['slots'] as List;
    expect(slots, hasLength(2));
    final first = slots.first as Map;
    expect(first['id'], 's10');
    expect(first['medId'], 1);
    expect(first['time'], '08:00');
    expect(first['weekdays'], [1, 3]);
    expect(first['start'], isNull);
    expect(first['end'], '2026-12-31');
    expect(first['stockLeft'], 3);
    expect(first['stockLow'], isTrue);
  });

  test('remédios pausados e horários sem dias não geram alarmes', () {
    final snap = buildSnapshot(version: 1, settings: settings, medications: [
      med(active: false),
      med(id: 2, schedules: [const Schedule(id: 20, medId: 2, time: '09:00', weekdays: {})]),
    ]);
    expect(snap['slots'], isEmpty);
  });

  test('estoque não fica negativo e dias restantes consideram os dias da semana', () {
    expect(consumeStock(1, 2), 0);
    expect(consumeStock(10, 1), 9);
    final m = med(stock: 14, schedules: [const Schedule(id: 1, time: '08:00'), const Schedule(id: 2, time: '20:00')]);
    expect(m.daysLeft, closeTo(7, 0.001));
    expect(m.stockLow, isFalse);
  });

  test('configurações sobrevivem ao armazenamento', () {
    const s = AppSettings(preAlertMin: 15, reAlarmMaxCount: 3, vibrate: false, textScale: 1.4, alarmSoundName: 'Sino');
    final back = AppSettings.fromStorage(s.toStorage());
    expect(back.preAlertMin, 15);
    expect(back.reAlarmMaxCount, 3);
    expect(back.vibrate, isFalse);
    expect(back.textScale, 1.4);
    expect(back.alarmSoundName, 'Sino');
    expect(AppSettings.fromStorage({}).preAlertMin, 5);
  });

  test('janela para tomar antes do horário é de pelo menos 5 minutos', () {
    expect(const AppSettings(preAlertMin: 0).earlyTakeWindow, const Duration(minutes: 5));
    expect(const AppSettings(preAlertMin: 15).earlyTakeWindow, const Duration(minutes: 15));
  });
}
