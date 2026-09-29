import 'package:flutter/foundation.dart';

import '../core/formatting.dart';
import '../data/dose_log_repository.dart';
import '../data/medication_repository.dart';
import '../data/settings_repository.dart';
import '../native/alarm_bridge.dart';
import 'snapshot_builder.dart';

/// Mantém o banco do Flutter e o motor de alarme nativo em sincronia.
class AlarmSync {
  AlarmSync({
    required this.bridge,
    required this.medications,
    required this.doseLog,
    required this.settings,
  });

  final AlarmBridge bridge;
  final MedicationRepository medications;
  final DoseLogRepository doseLog;
  final SettingsRepository settings;

  ScheduleResult? lastResult;

  /// Envia o snapshot atual (remédios ativos + configurações) ao motor nativo.
  Future<ScheduleResult> syncSnapshot() async {
    final snapshot = buildSnapshot(
      version: DateTime.now().millisecondsSinceEpoch,
      settings: await settings.load(),
      medications: await medications.listAll(),
    );
    final r = await bridge.syncSnapshot(snapshot);
    lastResult = r;
    return r;
  }

  /// Copia os eventos do motor (disparos e perdas) para o histórico. Em duas fases:
  /// só confirma o recebimento depois de gravar, então nada se perde se o app morrer.
  Future<void> drainJournal() async {
    final events = await bridge.drainJournal();
    if (events.isEmpty) return;
    for (final e in events) {
      if (e.type == 'fired') {
        await doseLog.recordFired(
          key: e.key,
          medId: e.medId,
          medName: e.medName,
          doseText: e.dose,
          scheduledAt: e.scheduledAt,
          firedAt: e.at,
        );
      } else if (e.type == 'missed') {
        await doseLog.recordMissed(
          key: e.key,
          medId: e.medId,
          medName: e.medName,
          doseText: e.dose,
          scheduledAt: e.scheduledAt,
        );
      }
    }
    await bridge.ackJournal(events.map((e) => e.id).reduce((a, b) => a > b ? a : b));
  }

  /// Reenvia ao motor os "tomei" que ficaram sem confirmação nativa.
  Future<void> retryPendingTaken() async {
    final keys = await doseLog.keysPendingNativeSync();
    if (keys.isEmpty) return;
    await bridge.markTaken(keys);
    await doseLog.markNativeSynced(keys);
  }

  /// Sincronização completa: na abertura e ao voltar para o app.
  Future<void> fullSync() async {
    try {
      await retryPendingTaken();
    } catch (e) {
      debugPrint('retryPendingTaken falhou: $e');
    }
    await syncSnapshot();
    await drainJournal();
  }

  /// Registra a dose como tomada. É o ÚNICO caminho para confirmar uma dose.
  Future<void> takeDose(NativeOccurrence occ) async {
    final left = await doseLog.recordTaken(
      key: occ.key,
      medId: occ.medId,
      medName: occ.medName,
      doseText: occ.dose,
      scheduledAt: occ.scheduledAt,
      takenAt: DateTime.now(),
    );
    await bridge.markTaken([occ.key]);
    await doseLog.markNativeSynced([occ.key]);

    if (left != null) {
      final med = await medications.get(occ.medId);
      if (med != null && med.stockLow) {
        await bridge.notifyLowStock(medId: occ.medId, medName: med.name, left: formatQuantity(left));
      }
    }
    // O estoque mudou: a tela do alarme mostra o aviso de estoque baixo pelo snapshot.
    await syncSnapshot();
    await drainJournal();
  }
}
