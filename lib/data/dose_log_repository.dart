import 'package:sqflite/sqflite.dart';

import 'database.dart';
import 'models.dart';

class DoseLogRepository {
  DoseLogRepository(this._database);

  final AppDatabase _database;

  Database get _db => _database.db;

  static DateTime? _ms(Object? v) => v == null ? null : DateTime.fromMillisecondsSinceEpoch(v as int);

  DoseLogEntry _entry(Map<String, Object?> r) => DoseLogEntry(
        key: r['key'] as String,
        medId: r['med_id'] as int,
        medName: r['med_name'] as String,
        doseText: r['dose_text'] as String,
        scheduledAt: _ms(r['scheduled_at'])!,
        status: DoseStatus.values.byName(r['status'] as String),
        firedAt: _ms(r['fired_at']),
        takenAt: _ms(r['taken_at']),
        nativeSynced: (r['native_synced'] as int) == 1,
      );

  Future<List<DoseLogEntry>> byKeys(Iterable<String> keys) async {
    final list = keys.toList();
    if (list.isEmpty) return [];
    final rows = await _db.query(
      'dose_log',
      where: 'key IN (${List.filled(list.length, '?').join(',')})',
      whereArgs: list,
    );
    return rows.map(_entry).toList();
  }

  Future<List<DoseLogEntry>> history({required DateTime from, required DateTime to, int? medId}) async {
    final where = StringBuffer('scheduled_at >= ? AND scheduled_at < ?');
    final args = <Object>[from.millisecondsSinceEpoch, to.millisecondsSinceEpoch];
    if (medId != null) {
      where.write(' AND med_id = ?');
      args.add(medId);
    }
    final rows = await _db.query('dose_log', where: where.toString(), whereArgs: args, orderBy: 'scheduled_at DESC');
    return rows.map(_entry).toList();
  }

  /// Registra que o alarme disparou, sem sobrescrever uma dose já tomada.
  Future<void> recordFired({
    required String key,
    required int medId,
    required String medName,
    required String doseText,
    required DateTime scheduledAt,
    required DateTime firedAt,
  }) async {
    await _db.insert(
      'dose_log',
      {
        'key': key,
        'med_id': medId,
        'med_name': medName,
        'dose_text': doseText,
        'scheduled_at': scheduledAt.millisecondsSinceEpoch,
        'status': DoseStatus.pending.name,
        'fired_at': firedAt.millisecondsSinceEpoch,
      },
      conflictAlgorithm: ConflictAlgorithm.ignore,
    );
  }

  /// Marca como perdida uma dose pendente (ou cria o registro se não existir).
  Future<void> recordMissed({
    required String key,
    required int medId,
    required String medName,
    required String doseText,
    required DateTime scheduledAt,
  }) async {
    await _db.insert(
      'dose_log',
      {
        'key': key,
        'med_id': medId,
        'med_name': medName,
        'dose_text': doseText,
        'scheduled_at': scheduledAt.millisecondsSinceEpoch,
        'status': DoseStatus.missed.name,
      },
      conflictAlgorithm: ConflictAlgorithm.ignore,
    );
    await _db.update(
      'dose_log',
      {'status': DoseStatus.missed.name},
      where: 'key = ? AND status = ?',
      whereArgs: [key, DoseStatus.pending.name],
    );
  }

  /// Registra a dose como tomada e desconta o estoque, na mesma transação.
  /// Retorna o estoque restante (nulo se o remédio não controla estoque).
  Future<double?> recordTaken({
    required String key,
    required int medId,
    required String medName,
    required String doseText,
    required DateTime scheduledAt,
    required DateTime takenAt,
  }) {
    return _db.transaction((txn) async {
      final existing = await txn.query('dose_log', where: 'key = ?', whereArgs: [key]);
      final alreadyTaken = existing.isNotEmpty && existing.first['status'] == DoseStatus.taken.name;
      await txn.insert(
        'dose_log',
        {
          'key': key,
          'med_id': medId,
          'med_name': medName,
          'dose_text': doseText,
          'scheduled_at': scheduledAt.millisecondsSinceEpoch,
          'status': DoseStatus.taken.name,
          'fired_at': existing.isEmpty ? null : existing.first['fired_at'],
          'taken_at': takenAt.millisecondsSinceEpoch,
          'native_synced': 0,
        },
        conflictAlgorithm: ConflictAlgorithm.replace,
      );
      if (alreadyTaken) return null;

      final med = await txn.query('medications', where: 'id = ?', whereArgs: [medId]);
      if (med.isEmpty) return null;
      final stock = (med.first['stock_qty'] as num?)?.toDouble();
      if (stock == null) return null;
      final left = consumeStock(stock, (med.first['units_per_dose'] as num).toDouble());
      await txn.update('medications', {'stock_qty': left}, where: 'id = ?', whereArgs: [medId]);
      return left;
    });
  }

  Future<List<String>> keysPendingNativeSync() async {
    final rows = await _db.query('dose_log', columns: ['key'], where: 'native_synced = 0');
    return rows.map((r) => r['key'] as String).toList();
  }

  Future<void> markNativeSynced(Iterable<String> keys) async {
    final list = keys.toList();
    if (list.isEmpty) return;
    await _db.update(
      'dose_log',
      {'native_synced': 1},
      where: 'key IN (${List.filled(list.length, '?').join(',')})',
      whereArgs: list,
    );
  }
}
