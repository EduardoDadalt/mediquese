import 'package:sqflite/sqflite.dart';

import 'database.dart';
import 'models.dart';

class MedicationRepository {
  MedicationRepository(this._database);

  final AppDatabase _database;

  Database get _db => _database.db;

  static String? _date(DateTime? d) =>
      d == null ? null : '${d.year.toString().padLeft(4, '0')}-${d.month.toString().padLeft(2, '0')}-${d.day.toString().padLeft(2, '0')}';

  static DateTime? _parseDate(Object? v) => v == null ? null : DateTime.tryParse(v as String);

  Schedule _schedule(Map<String, Object?> r) => Schedule(
        id: r['id'] as int,
        medId: r['med_id'] as int,
        time: r['time'] as String,
        weekdays: (r['weekdays'] as String).split(',').where((e) => e.isNotEmpty).map(int.parse).toSet(),
        startDate: _parseDate(r['start_date']),
        endDate: _parseDate(r['end_date']),
      );

  Medication _medication(Map<String, Object?> r, List<Schedule> schedules) => Medication(
        id: r['id'] as int,
        name: r['name'] as String,
        doseText: r['dose_text'] as String,
        notes: r['notes'] as String,
        active: (r['active'] as int) == 1,
        stockQty: (r['stock_qty'] as num?)?.toDouble(),
        unitsPerDose: (r['units_per_dose'] as num).toDouble(),
        lowStockThreshold: (r['low_stock_threshold'] as num).toDouble(),
        schedules: schedules,
      );

  Future<List<Medication>> listAll() async {
    final meds = await _db.query('medications', orderBy: 'name COLLATE NOCASE');
    final scheds = await _db.query('schedules', orderBy: 'time');
    final byMed = <int, List<Schedule>>{};
    for (final r in scheds) {
      final s = _schedule(r);
      byMed.putIfAbsent(s.medId!, () => []).add(s);
    }
    return [for (final m in meds) _medication(m, byMed[m['id'] as int] ?? const [])];
  }

  Future<Medication?> get(int id) async {
    final rows = await _db.query('medications', where: 'id = ?', whereArgs: [id]);
    if (rows.isEmpty) return null;
    final scheds = await _db.query('schedules', where: 'med_id = ?', whereArgs: [id], orderBy: 'time');
    return _medication(rows.first, scheds.map(_schedule).toList());
  }

  Map<String, Object?> _medRow(Medication m) => {
        'name': m.name.trim(),
        'dose_text': m.doseText.trim(),
        'notes': m.notes.trim(),
        'active': m.active ? 1 : 0,
        'stock_qty': m.stockQty,
        'units_per_dose': m.unitsPerDose,
        'low_stock_threshold': m.lowStockThreshold,
      };

  Map<String, Object?> _scheduleRow(int medId, Schedule s) => {
        'med_id': medId,
        'time': s.time,
        'weekdays': (s.weekdays.toList()..sort()).join(','),
        'start_date': _date(s.startDate),
        'end_date': _date(s.endDate),
      };

  /// Salva o remédio e seus horários. Horários existentes mantêm o id, para não
  /// perder o vínculo com doses pendentes no motor de alarme.
  Future<int> save(Medication m) {
    return _db.transaction((txn) async {
      final int medId;
      if (m.id == null) {
        medId = await txn.insert('medications', {
          ..._medRow(m),
          'created_at': DateTime.now().millisecondsSinceEpoch,
        });
      } else {
        medId = m.id!;
        await txn.update('medications', _medRow(m), where: 'id = ?', whereArgs: [medId]);
      }

      final existing = await txn.query('schedules', columns: ['id'], where: 'med_id = ?', whereArgs: [medId]);
      final keep = m.schedules.where((s) => s.id != null).map((s) => s.id).toSet();
      for (final r in existing) {
        if (!keep.contains(r['id'])) {
          await txn.delete('schedules', where: 'id = ?', whereArgs: [r['id']]);
        }
      }
      for (final s in m.schedules) {
        if (s.id == null) {
          await txn.insert('schedules', _scheduleRow(medId, s));
        } else {
          await txn.update('schedules', _scheduleRow(medId, s), where: 'id = ?', whereArgs: [s.id]);
        }
      }
      return medId;
    });
  }

  Future<void> delete(int id) => _db.delete('medications', where: 'id = ?', whereArgs: [id]);

  Future<void> setStock(int medId, double? qty) =>
      _db.update('medications', {'stock_qty': qty}, where: 'id = ?', whereArgs: [medId]);
}
