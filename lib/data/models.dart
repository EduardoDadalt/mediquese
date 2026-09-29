/// Modelos de dados do app.
library;

class Schedule {
  const Schedule({
    this.id,
    this.medId,
    required this.time,
    this.weekdays = allWeekdays,
    this.startDate,
    this.endDate,
  });

  /// Dias da semana ISO: 1 = segunda ... 7 = domingo.
  static const allWeekdays = {1, 2, 3, 4, 5, 6, 7};

  final int? id;
  final int? medId;

  /// Horário no formato "HH:mm".
  final String time;
  final Set<int> weekdays;
  final DateTime? startDate;
  final DateTime? endDate;

  bool get everyDay => weekdays.length == 7;

  int get minutesOfDay {
    final p = time.split(':');
    return int.parse(p[0]) * 60 + int.parse(p[1]);
  }

  Schedule copyWith({
    int? id,
    int? medId,
    String? time,
    Set<int>? weekdays,
    DateTime? startDate,
    DateTime? endDate,
    bool clearStart = false,
    bool clearEnd = false,
  }) =>
      Schedule(
        id: id ?? this.id,
        medId: medId ?? this.medId,
        time: time ?? this.time,
        weekdays: weekdays ?? this.weekdays,
        startDate: clearStart ? null : (startDate ?? this.startDate),
        endDate: clearEnd ? null : (endDate ?? this.endDate),
      );
}

class Medication {
  const Medication({
    this.id,
    required this.name,
    this.doseText = '',
    this.notes = '',
    this.active = true,
    this.stockQty,
    this.unitsPerDose = 1,
    this.lowStockThreshold = 5,
    this.schedules = const [],
  });

  final int? id;
  final String name;
  final String doseText;
  final String notes;
  final bool active;

  /// Quantidade em estoque; nulo quando o estoque não é controlado.
  final double? stockQty;
  final double unitsPerDose;
  final double lowStockThreshold;
  final List<Schedule> schedules;

  bool get tracksStock => stockQty != null;

  bool get stockLow => stockQty != null && stockQty! <= lowStockThreshold;

  /// Doses por semana considerando os dias de cada horário.
  int get dosesPerWeek => schedules.fold(0, (sum, s) => sum + s.weekdays.length);

  /// Estimativa de dias até o estoque acabar.
  double? get daysLeft {
    if (stockQty == null || dosesPerWeek == 0 || unitsPerDose <= 0) return null;
    final perDay = dosesPerWeek * unitsPerDose / 7;
    return stockQty! / perDay;
  }

  Medication copyWith({
    int? id,
    String? name,
    String? doseText,
    String? notes,
    bool? active,
    double? stockQty,
    bool clearStock = false,
    double? unitsPerDose,
    double? lowStockThreshold,
    List<Schedule>? schedules,
  }) =>
      Medication(
        id: id ?? this.id,
        name: name ?? this.name,
        doseText: doseText ?? this.doseText,
        notes: notes ?? this.notes,
        active: active ?? this.active,
        stockQty: clearStock ? null : (stockQty ?? this.stockQty),
        unitsPerDose: unitsPerDose ?? this.unitsPerDose,
        lowStockThreshold: lowStockThreshold ?? this.lowStockThreshold,
        schedules: schedules ?? this.schedules,
      );
}

enum DoseStatus { pending, taken, missed }

class DoseLogEntry {
  const DoseLogEntry({
    required this.key,
    required this.medId,
    required this.medName,
    required this.doseText,
    required this.scheduledAt,
    required this.status,
    this.firedAt,
    this.takenAt,
    this.nativeSynced = true,
  });

  final String key;
  final int medId;
  final String medName;
  final String doseText;
  final DateTime scheduledAt;
  final DoseStatus status;
  final DateTime? firedAt;
  final DateTime? takenAt;

  /// Falso enquanto o "tomei" ainda não foi confirmado no motor nativo.
  final bool nativeSynced;

  /// Atraso entre o horário e a confirmação (zero se tomou antes).
  Duration? get delay {
    final t = takenAt;
    if (t == null) return null;
    final d = t.difference(scheduledAt);
    return d.isNegative ? Duration.zero : d;
  }
}

class AppSettings {
  const AppSettings({
    this.preAlertMin = 5,
    this.ringDurationSec = 180,
    this.reAlarmIntervalMin = 3,
    this.reAlarmMaxCount = 0,
    this.missedRecoveryHours = 12,
    this.forceVolumePct = 80,
    this.gradualSec = 30,
    this.vibrate = true,
    this.textScale = 1.2,
    this.onboardingDone = false,
    this.alarmSoundName,
  });

  final int preAlertMin;
  final int ringDurationSec;
  final int reAlarmIntervalMin;

  /// Repetições após o primeiro toque; 0 = sem limite.
  final int reAlarmMaxCount;
  final int missedRecoveryHours;
  final int forceVolumePct;
  final int gradualSec;
  final bool vibrate;
  final double textScale;
  final bool onboardingDone;

  /// Nome do som escolhido; nulo = som padrão do app.
  final String? alarmSoundName;

  /// Janela em que é possível confirmar uma dose antes do horário.
  Duration get earlyTakeWindow => Duration(minutes: preAlertMin < 5 ? 5 : preAlertMin);

  Map<String, dynamic> toAlarmJson() => {
        'preAlertMin': preAlertMin,
        'ringDurationSec': ringDurationSec,
        'reAlarmIntervalMin': reAlarmIntervalMin,
        'reAlarmMaxCount': reAlarmMaxCount,
        'missedRecoveryHours': missedRecoveryHours,
        'forceVolumePct': forceVolumePct,
        'gradualSec': gradualSec,
        'vibrate': vibrate,
      };

  Map<String, String> toStorage() => {
        'preAlertMin': '$preAlertMin',
        'ringDurationSec': '$ringDurationSec',
        'reAlarmIntervalMin': '$reAlarmIntervalMin',
        'reAlarmMaxCount': '$reAlarmMaxCount',
        'missedRecoveryHours': '$missedRecoveryHours',
        'forceVolumePct': '$forceVolumePct',
        'gradualSec': '$gradualSec',
        'vibrate': '$vibrate',
        'textScale': '$textScale',
        'onboardingDone': '$onboardingDone',
        'alarmSoundName': alarmSoundName ?? '',
      };

  factory AppSettings.fromStorage(Map<String, String> m) {
    const d = AppSettings();
    int i(String k, int def) => int.tryParse(m[k] ?? '') ?? def;
    bool b(String k, bool def) => m[k] == null ? def : m[k] == 'true';
    final sound = m['alarmSoundName'];
    return AppSettings(
      preAlertMin: i('preAlertMin', d.preAlertMin),
      ringDurationSec: i('ringDurationSec', d.ringDurationSec),
      reAlarmIntervalMin: i('reAlarmIntervalMin', d.reAlarmIntervalMin),
      reAlarmMaxCount: i('reAlarmMaxCount', d.reAlarmMaxCount),
      missedRecoveryHours: i('missedRecoveryHours', d.missedRecoveryHours),
      forceVolumePct: i('forceVolumePct', d.forceVolumePct),
      gradualSec: i('gradualSec', d.gradualSec),
      vibrate: b('vibrate', d.vibrate),
      textScale: double.tryParse(m['textScale'] ?? '') ?? d.textScale,
      onboardingDone: b('onboardingDone', d.onboardingDone),
      alarmSoundName: (sound == null || sound.isEmpty) ? null : sound,
    );
  }

  AppSettings copyWith({
    int? preAlertMin,
    int? ringDurationSec,
    int? reAlarmIntervalMin,
    int? reAlarmMaxCount,
    int? missedRecoveryHours,
    int? forceVolumePct,
    int? gradualSec,
    bool? vibrate,
    double? textScale,
    bool? onboardingDone,
    String? alarmSoundName,
    bool clearSound = false,
  }) =>
      AppSettings(
        preAlertMin: preAlertMin ?? this.preAlertMin,
        ringDurationSec: ringDurationSec ?? this.ringDurationSec,
        reAlarmIntervalMin: reAlarmIntervalMin ?? this.reAlarmIntervalMin,
        reAlarmMaxCount: reAlarmMaxCount ?? this.reAlarmMaxCount,
        missedRecoveryHours: missedRecoveryHours ?? this.missedRecoveryHours,
        forceVolumePct: forceVolumePct ?? this.forceVolumePct,
        gradualSec: gradualSec ?? this.gradualSec,
        vibrate: vibrate ?? this.vibrate,
        textScale: textScale ?? this.textScale,
        onboardingDone: onboardingDone ?? this.onboardingDone,
        alarmSoundName: clearSound ? null : (alarmSoundName ?? this.alarmSoundName),
      );
}

/// Desconta uma dose do estoque, sem ficar negativo.
double consumeStock(double stock, double unitsPerDose) {
  final left = stock - unitsPerDose;
  return left < 0 ? 0 : left;
}
