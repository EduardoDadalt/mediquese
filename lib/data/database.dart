import 'package:path/path.dart' as p;
import 'package:sqflite/sqflite.dart';

/// Banco local (sqflite) com remédios, horários, histórico de doses e configurações.
class AppDatabase {
  AppDatabase._(this.db);

  final Database db;

  static const _version = 1;

  static Future<AppDatabase> open() async {
    final dir = await getDatabasesPath();
    final db = await openDatabase(
      p.join(dir, 'mediquese.db'),
      version: _version,
      onConfigure: (db) => db.execute('PRAGMA foreign_keys = ON'),
      onCreate: (db, version) async {
        final batch = db.batch();
        batch.execute('''
          CREATE TABLE medications(
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            name TEXT NOT NULL,
            dose_text TEXT NOT NULL DEFAULT '',
            notes TEXT NOT NULL DEFAULT '',
            active INTEGER NOT NULL DEFAULT 1,
            stock_qty REAL,
            units_per_dose REAL NOT NULL DEFAULT 1,
            low_stock_threshold REAL NOT NULL DEFAULT 5,
            created_at INTEGER NOT NULL
          )''');
        batch.execute('''
          CREATE TABLE schedules(
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            med_id INTEGER NOT NULL REFERENCES medications(id) ON DELETE CASCADE,
            time TEXT NOT NULL,
            weekdays TEXT NOT NULL,
            start_date TEXT,
            end_date TEXT
          )''');
        batch.execute('''
          CREATE TABLE dose_log(
            key TEXT PRIMARY KEY,
            med_id INTEGER NOT NULL,
            med_name TEXT NOT NULL,
            dose_text TEXT NOT NULL DEFAULT '',
            scheduled_at INTEGER NOT NULL,
            status TEXT NOT NULL,
            fired_at INTEGER,
            taken_at INTEGER,
            native_synced INTEGER NOT NULL DEFAULT 1
          )''');
        batch.execute('CREATE INDEX idx_dose_log_scheduled ON dose_log(scheduled_at)');
        batch.execute('''
          CREATE TABLE settings(
            key TEXT PRIMARY KEY,
            value TEXT NOT NULL
          )''');
        await batch.commit(noResult: true);
      },
    );
    return AppDatabase._(db);
  }
}
