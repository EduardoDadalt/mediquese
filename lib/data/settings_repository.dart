import 'package:sqflite/sqflite.dart';

import 'database.dart';
import 'models.dart';

class SettingsRepository {
  SettingsRepository(this._database);

  final AppDatabase _database;

  Future<AppSettings> load() async {
    final rows = await _database.db.query('settings');
    return AppSettings.fromStorage({for (final r in rows) r['key'] as String: r['value'] as String});
  }

  Future<void> save(AppSettings settings) async {
    final batch = _database.db.batch();
    settings.toStorage().forEach((key, value) {
      batch.insert('settings', {'key': key, 'value': value}, conflictAlgorithm: ConflictAlgorithm.replace);
    });
    await batch.commit(noResult: true);
  }
}
