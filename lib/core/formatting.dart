import 'package:intl/intl.dart';

final _time = DateFormat('HH:mm', 'pt_BR');
final _dayMonth = DateFormat("EEEE, d 'de' MMMM", 'pt_BR');
final _shortDate = DateFormat('dd/MM/yyyy', 'pt_BR');

String formatTime(DateTime d) => _time.format(d);

String formatShortDate(DateTime d) => _shortDate.format(d);

String formatDayTitle(DateTime d) {
  final now = DateTime.now();
  final today = DateTime(now.year, now.month, now.day);
  final day = DateTime(d.year, d.month, d.day);
  final diff = today.difference(day).inDays;
  if (diff == 0) return 'Hoje';
  if (diff == 1) return 'Ontem';
  final s = _dayMonth.format(d);
  return s[0].toUpperCase() + s.substring(1);
}

/// "1 h 05 min", "12 min", "45 s".
String formatDurationShort(Duration d) {
  final neg = d.isNegative;
  final a = d.abs();
  final h = a.inHours;
  final m = a.inMinutes.remainder(60);
  final String s;
  if (h > 0) {
    s = '$h h ${m.toString().padLeft(2, '0')} min';
  } else if (a.inMinutes > 0) {
    s = '$m min';
  } else {
    s = '${a.inSeconds} s';
  }
  return neg ? '-$s' : s;
}

/// "0:12:33" para contadores ao vivo.
String formatClock(Duration d) {
  final a = d.abs();
  final h = a.inHours;
  final m = a.inMinutes.remainder(60).toString().padLeft(2, '0');
  final s = a.inSeconds.remainder(60).toString().padLeft(2, '0');
  return '$h:$m:$s';
}

String formatQuantity(double v) {
  if (v == v.roundToDouble()) return v.toInt().toString();
  return v.toStringAsFixed(1).replaceAll('.', ',');
}

const weekdayShort = {1: 'Seg', 2: 'Ter', 3: 'Qua', 4: 'Qui', 5: 'Sex', 6: 'Sáb', 7: 'Dom'};

String formatWeekdays(Set<int> days) {
  if (days.length == 7) return 'Todos os dias';
  if (days.isEmpty) return 'Nenhum dia';
  final sorted = days.toList()..sort();
  if (sorted.length == 5 && sorted.first == 1 && sorted.last == 5) return 'Segunda a sexta';
  return sorted.map((d) => weekdayShort[d]).join(', ');
}
