import 'dart:async';
import 'dart:convert';

import 'package:flutter/services.dart';

/// Estado de uma ocorrência segundo o motor nativo.
enum NativeOccurrenceState { active, handled, upcoming, past }

class NativeOccurrence {
  const NativeOccurrence({
    required this.key,
    required this.slotId,
    required this.medId,
    required this.medName,
    required this.dose,
    required this.scheduledAt,
    required this.state,
    this.nextRingAt,
  });

  final String key;
  final String slotId;
  final int medId;
  final String medName;
  final String dose;
  final DateTime scheduledAt;
  final NativeOccurrenceState state;
  final DateTime? nextRingAt;

  factory NativeOccurrence.fromMap(Map<Object?, Object?> m, {NativeOccurrenceState? state}) => NativeOccurrence(
        key: m['key'] as String,
        slotId: m['slotId'] as String,
        medId: (m['medId'] as num).toInt(),
        medName: m['medName'] as String,
        dose: (m['dose'] as String?) ?? '',
        scheduledAt: DateTime.fromMillisecondsSinceEpoch((m['scheduledAt'] as num).toInt()),
        state: state ?? NativeOccurrenceState.values.byName(m['state'] as String),
        nextRingAt: m['nextRingAt'] == null ? null : DateTime.fromMillisecondsSinceEpoch((m['nextRingAt'] as num).toInt()),
      );
}

class ScheduleResult {
  const ScheduleResult({this.nextAlarmAt, this.nextPreAlertAt, this.exactFallback = false});

  final DateTime? nextAlarmAt;
  final DateTime? nextPreAlertAt;
  final bool exactFallback;

  static DateTime? _ms(Object? v) => v == null ? null : DateTime.fromMillisecondsSinceEpoch((v as num).toInt());

  factory ScheduleResult.fromMap(Map<Object?, Object?>? m) => ScheduleResult(
        nextAlarmAt: _ms(m?['nextAlarmAt']),
        nextPreAlertAt: _ms(m?['nextPreAlertAt']),
        exactFallback: m?['exactFallback'] == true,
      );
}

class JournalEvent {
  const JournalEvent({
    required this.id,
    required this.type,
    required this.key,
    required this.medId,
    required this.medName,
    required this.dose,
    required this.scheduledAt,
    required this.at,
  });

  final int id;

  /// "fired" ou "missed".
  final String type;
  final String key;
  final int medId;
  final String medName;
  final String dose;
  final DateTime scheduledAt;
  final DateTime at;

  factory JournalEvent.fromMap(Map<Object?, Object?> m) => JournalEvent(
        id: (m['id'] as num).toInt(),
        type: m['type'] as String,
        key: m['key'] as String,
        medId: (m['medId'] as num).toInt(),
        medName: m['medName'] as String,
        dose: (m['dose'] as String?) ?? '',
        scheduledAt: DateTime.fromMillisecondsSinceEpoch((m['scheduledAt'] as num).toInt()),
        at: DateTime.fromMillisecondsSinceEpoch((m['at'] as num).toInt()),
      );
}

enum CheckLevel { ok, warning, critical }

class DiagnosticItem {
  const DiagnosticItem({
    required this.id,
    required this.title,
    required this.description,
    required this.level,
    this.fixTarget,
    this.fixLabel = 'Corrigir',
  });

  final String id;
  final String title;
  final String description;
  final CheckLevel level;

  /// Destino para [AlarmBridge.openSettings]; "notificationPermission" pede a permissão.
  final String? fixTarget;
  final String fixLabel;
}

class Diagnostics {
  Diagnostics(this.raw);

  final Map<Object?, Object?> raw;

  bool _b(String k, {bool def = false}) => raw[k] is bool ? raw[k] as bool : def;

  String get manufacturer => (raw['manufacturer'] as String?) ?? '';
  bool get isSamsung => manufacturer.toLowerCase().contains('samsung');
  int get sdkInt => (raw['sdkInt'] as num?)?.toInt() ?? 0;
  DateTime? get nextAlarmAt => ScheduleResult._ms(raw['nextAlarmAt']);

  List<DiagnosticItem> get items {
    final volume = (raw['alarmVolume'] as num?)?.toInt() ?? 0;
    final volumeMax = (raw['alarmVolumeMax'] as num?)?.toInt() ?? 1;
    final bucket = (raw['standbyBucket'] as num?)?.toInt();
    final dnd = raw['dndAllowsAlarms'];
    final hibernationExempt = raw['hibernationExempt'];
    final notif = _b('notificationsEnabled');
    return [
      DiagnosticItem(
        id: 'notifications',
        title: 'Notificações',
        description: notif
            ? 'Permitidas.'
            : 'Bloqueadas. Sem elas a tela do alarme não aparece e não há avisos.',
        level: notif ? CheckLevel.ok : CheckLevel.critical,
        fixTarget: 'notificationPermission',
        fixLabel: 'Permitir',
      ),
      DiagnosticItem(
        id: 'alarmChannel',
        title: 'Canal "Alarme do remédio"',
        description: _b('alarmChannelEnabled') ? 'Ativado.' : 'Desativado nas configurações de notificação.',
        level: _b('alarmChannelEnabled') ? CheckLevel.ok : CheckLevel.critical,
        fixTarget: 'channel:alarm_v1',
      ),
      DiagnosticItem(
        id: 'lateChannel',
        title: 'Canal "Remédio atrasado"',
        description: _b('lateChannelEnabled') ? 'Ativado.' : 'Desativado: o contador de atraso não aparece.',
        level: _b('lateChannelEnabled') ? CheckLevel.ok : CheckLevel.warning,
        fixTarget: 'channel:late_v1',
      ),
      DiagnosticItem(
        id: 'preChannel',
        title: 'Canal "Aviso antes do remédio"',
        description: _b('preChannelEnabled') ? 'Ativado.' : 'Desativado: a contagem regressiva não aparece.',
        level: _b('preChannelEnabled') ? CheckLevel.ok : CheckLevel.warning,
        fixTarget: 'channel:prealert_v1',
      ),
      DiagnosticItem(
        id: 'exactAlarm',
        title: 'Alarmes no horário exato',
        description: _b('exactAlarm') && !_b('exactFallback')
            ? 'Permitido.'
            : 'Não permitido: o alarme pode atrasar vários minutos.',
        level: _b('exactAlarm') && !_b('exactFallback') ? CheckLevel.ok : CheckLevel.critical,
        fixTarget: 'exactAlarm',
      ),
      DiagnosticItem(
        id: 'fullScreen',
        title: 'Alarme em tela cheia',
        description: _b('fullScreenIntent', def: true)
            ? 'Permitido.'
            : 'Bloqueado: o alarme não aparece sobre a tela bloqueada.',
        level: _b('fullScreenIntent', def: true) ? CheckLevel.ok : CheckLevel.critical,
        fixTarget: 'fullScreen',
      ),
      DiagnosticItem(
        id: 'battery',
        title: 'Otimização de bateria',
        description: _b('batteryOptIgnored')
            ? 'Desativada para o app (sem restrições).'
            : 'Ativa: o sistema pode atrasar ou bloquear o alarme.',
        level: _b('batteryOptIgnored') ? CheckLevel.ok : CheckLevel.critical,
        fixTarget: 'batteryOpt',
      ),
      DiagnosticItem(
        id: 'backgroundRestricted',
        title: 'Uso em segundo plano',
        description: _b('backgroundRestricted')
            ? 'RESTRITO: o alarme pode não tocar. Em Bateria, escolha "Sem restrições".'
            : 'Liberado.',
        level: _b('backgroundRestricted') ? CheckLevel.critical : CheckLevel.ok,
        fixTarget: 'appDetails',
      ),
      if (bucket != null && bucket >= 45)
        const DiagnosticItem(
          id: 'standby',
          title: 'App em modo restrito pelo sistema',
          description: 'O Android classificou o app como pouco usado. Abra o app com frequência e libere a bateria.',
          level: CheckLevel.warning,
          fixTarget: 'appDetails',
        ),
      if (hibernationExempt == false)
        const DiagnosticItem(
          id: 'hibernation',
          title: 'Pausar app se não for usado',
          description: 'Ativado: se ficar meses sem abrir, o app pode ser pausado. Desative em "Detalhes do app".',
          level: CheckLevel.warning,
          fixTarget: 'appDetails',
        ),
      DiagnosticItem(
        id: 'dnd',
        title: 'Não perturbe',
        description: dnd == false
            ? 'O modo Não Perturbe atual está bloqueando alarmes.'
            : dnd == null
                ? 'Não foi possível verificar.'
                : 'Alarmes permitidos.',
        level: dnd == false ? CheckLevel.critical : CheckLevel.ok,
        fixTarget: 'dnd',
      ),
      DiagnosticItem(
        id: 'volume',
        title: 'Volume do alarme',
        description: volume == 0
            ? 'Está no zero. O app aumenta sozinho quando o alarme toca, mas é melhor deixar alto.'
            : 'Em $volume de $volumeMax.',
        level: volume == 0 ? CheckLevel.warning : CheckLevel.ok,
        fixTarget: 'sound',
      ),
    ];
  }

  List<DiagnosticItem> get problems => items.where((i) => i.level != CheckLevel.ok).toList();

  bool get hasCritical => items.any((i) => i.level == CheckLevel.critical);
}

/// Wrapper tipado do canal com o motor de alarme nativo (Kotlin).
class AlarmBridge {
  static const _channel = MethodChannel('com.eduardodadalt.mediquese/alarm');
  static const _events = EventChannel('com.eduardodadalt.mediquese/alarm/events');

  Stream<String>? _eventStream;

  Stream<String> get events => _eventStream ??= _events.receiveBroadcastStream().map((e) => e as String);

  Future<ScheduleResult> syncSnapshot(Map<String, dynamic> snapshot) async {
    final r = await _channel.invokeMapMethod<Object?, Object?>('syncSnapshot', {
      'version': snapshot['version'],
      'json': jsonEncode(snapshot),
    });
    return ScheduleResult.fromMap(r);
  }

  Future<ScheduleResult> rescheduleAll() async =>
      ScheduleResult.fromMap(await _channel.invokeMapMethod<Object?, Object?>('rescheduleAll'));

  Future<List<NativeOccurrence>> listOccurrences(DateTime from, DateTime to) async {
    final list = await _channel.invokeListMethod<Map<Object?, Object?>>('listOccurrences', {
      'from': from.millisecondsSinceEpoch,
      'to': to.millisecondsSinceEpoch,
    });
    return (list ?? []).map((m) => NativeOccurrence.fromMap(m)).toList();
  }

  Future<List<NativeOccurrence>> getActiveOccurrences() async {
    final list = await _channel.invokeListMethod<Map<Object?, Object?>>('getActiveOccurrences');
    return (list ?? []).map((m) => NativeOccurrence.fromMap(m, state: NativeOccurrenceState.active)).toList();
  }

  Future<ScheduleResult> markTaken(List<String> keys) async => ScheduleResult.fromMap(
        await _channel.invokeMapMethod<Object?, Object?>('markTaken', {'keys': keys}),
      );

  Future<void> silenceRinging() => _channel.invokeMethod('silenceRinging');

  Future<bool> isRinging() async => (await _channel.invokeMethod<bool>('isRinging')) ?? false;

  Future<List<JournalEvent>> drainJournal() async {
    final list = await _channel.invokeListMethod<Map<Object?, Object?>>('drainJournal');
    return (list ?? []).map(JournalEvent.fromMap).toList();
  }

  Future<void> ackJournal(int upToId) => _channel.invokeMethod('ackJournal', {'upToId': upToId});

  Future<Diagnostics> getDiagnostics() async =>
      Diagnostics(await _channel.invokeMapMethod<Object?, Object?>('getDiagnostics') ?? {});

  Future<bool> openSettings(String target) async =>
      (await _channel.invokeMethod<bool>('openSettings', {'target': target})) ?? false;

  Future<bool> requestNotificationPermission() async =>
      (await _channel.invokeMethod<bool>('requestNotificationPermission')) ?? false;

  /// Retorna o nome do som escolhido, ou nulo se cancelado.
  Future<String?> pickAlarmSound() async {
    final r = await _channel.invokeMapMethod<Object?, Object?>('pickAlarmSound');
    return r?['name'] as String?;
  }

  Future<void> resetAlarmSound() => _channel.invokeMethod('resetAlarmSound');

  Future<ScheduleResult> testAlarm({int delaySeconds = 10}) async => ScheduleResult.fromMap(
        await _channel.invokeMapMethod<Object?, Object?>('testAlarm', {'delaySeconds': delaySeconds}),
      );

  Future<bool> consumeLaunchFromAlarm() async {
    final r = await _channel.invokeMapMethod<Object?, Object?>('getLaunchAction');
    return r?['fromAlarm'] == true;
  }

  Future<void> notifyLowStock({required int medId, required String medName, required String left}) =>
      _channel.invokeMethod('notifyLowStock', {'medId': medId, 'medName': medName, 'left': left});
}
