import '../data/models.dart';

String _date(DateTime d) =>
    '${d.year.toString().padLeft(4, '0')}-${d.month.toString().padLeft(2, '0')}-${d.day.toString().padLeft(2, '0')}';

/// Id do horário no motor nativo. Precisa ser estável entre edições do remédio.
String slotIdFor(Schedule s) => 's${s.id}';

/// Monta o snapshot enviado ao motor de alarme nativo. Só remédios ativos geram alarmes.
Map<String, dynamic> buildSnapshot({
  required int version,
  required AppSettings settings,
  required List<Medication> medications,
}) {
  final slots = <Map<String, dynamic>>[];
  for (final m in medications) {
    if (!m.active || m.id == null) continue;
    for (final s in m.schedules) {
      if (s.id == null || s.weekdays.isEmpty) continue;
      slots.add({
        'id': slotIdFor(s),
        'medId': m.id,
        'medName': m.name,
        'dose': m.doseText,
        'time': s.time,
        'weekdays': (s.weekdays.toList()..sort()),
        'start': s.startDate == null ? null : _date(s.startDate!),
        'end': s.endDate == null ? null : _date(s.endDate!),
        'stockLeft': m.stockQty,
        'stockLow': m.stockLow,
      });
    }
  }
  return {
    'version': version,
    'settings': settings.toAlarmJson(),
    'slots': slots,
  };
}
