import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../core/formatting.dart';
import '../../core/theme.dart';
import '../../data/models.dart';
import '../../state/providers.dart';

class HistoryPage extends ConsumerStatefulWidget {
  const HistoryPage({super.key});

  @override
  ConsumerState<HistoryPage> createState() => _HistoryPageState();
}

class _HistoryPageState extends ConsumerState<HistoryPage> {
  int? _medId;
  int _days = 30;

  @override
  Widget build(BuildContext context) {
    final filter = HistoryFilter(medId: _medId, days: _days);
    final history = ref.watch(historyProvider(filter));
    final meds = ref.watch(medicationsProvider).value ?? const <Medication>[];

    return Scaffold(
      appBar: AppBar(title: const Text('Histórico')),
      body: Column(
        children: [
          Padding(
            padding: const EdgeInsets.fromLTRB(16, 8, 16, 0),
            child: DropdownButtonFormField<int?>(
              initialValue: _medId,
              isExpanded: true,
              decoration: const InputDecoration(labelText: 'Remédio'),
              items: [
                const DropdownMenuItem(value: null, child: Text('Todos')),
                for (final m in meds) DropdownMenuItem(value: m.id, child: Text(m.name)),
              ],
              onChanged: (v) => setState(() => _medId = v),
            ),
          ),
          Padding(
            padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 8),
            child: SegmentedButton<int>(
              segments: const [
                ButtonSegment(value: 7, label: Text('7 dias')),
                ButtonSegment(value: 30, label: Text('30 dias')),
                ButtonSegment(value: 90, label: Text('90 dias')),
              ],
              selected: {_days},
              onSelectionChanged: (s) => setState(() => _days = s.first),
            ),
          ),
          Expanded(
            child: history.when(
              loading: () => const Center(child: CircularProgressIndicator()),
              error: (e, _) => Center(child: Text('Erro: $e')),
              data: (entries) => entries.isEmpty
                  ? const Center(child: Text('Nenhuma dose registrada no período.'))
                  : _HistoryList(entries: entries),
            ),
          ),
        ],
      ),
    );
  }
}

class _HistoryList extends StatelessWidget {
  const _HistoryList({required this.entries});

  final List<DoseLogEntry> entries;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final now = DateTime.now();
    final past = entries.where((e) => e.scheduledAt.isBefore(now)).toList();
    final taken = past.where((e) => e.status == DoseStatus.taken).length;
    final rate = past.isEmpty ? null : (taken * 100 / past.length).round();

    final byDay = <DateTime, List<DoseLogEntry>>{};
    for (final e in entries) {
      final d = DateTime(e.scheduledAt.year, e.scheduledAt.month, e.scheduledAt.day);
      byDay.putIfAbsent(d, () => []).add(e);
    }

    return ListView(
      padding: const EdgeInsets.only(bottom: 24),
      children: [
        if (rate != null)
          Card(
            child: ListTile(
              leading: Icon(Icons.insights, color: rate >= 90 ? okColor : warnColor, size: 36),
              title: Text('$rate% das doses confirmadas'),
              subtitle: Text('$taken de ${past.length} no período'),
            ),
          ),
        for (final day in byDay.entries) ...[
          Padding(
            padding: const EdgeInsets.fromLTRB(16, 16, 16, 4),
            child: Text(formatDayTitle(day.key), style: theme.textTheme.titleMedium?.copyWith(fontWeight: FontWeight.bold)),
          ),
          for (final e in day.value) _HistoryTile(entry: e),
        ],
      ],
    );
  }
}

class _HistoryTile extends StatelessWidget {
  const _HistoryTile({required this.entry});

  final DoseLogEntry entry;

  @override
  Widget build(BuildContext context) {
    final (IconData icon, Color color, String text) = switch (entry.status) {
      DoseStatus.taken => (
          Icons.check_circle,
          okColor,
          () {
            final delay = entry.delay ?? Duration.zero;
            final when = 'Tomado às ${formatTime(entry.takenAt!)}';
            return delay.inMinutes < 1 ? '$when (no horário)' : '$when (${formatDurationShort(delay)} de atraso)';
          }(),
        ),
      DoseStatus.missed => (Icons.cancel, lateColor, 'Não confirmado'),
      DoseStatus.pending => (Icons.hourglass_bottom, warnColor, 'Aguardando confirmação'),
    };
    return ListTile(
      leading: Icon(icon, color: color, size: 32),
      title: Text('${formatTime(entry.scheduledAt)}  ${entry.medName}'),
      subtitle: Text([if (entry.doseText.isNotEmpty) entry.doseText, text].join('\n')),
    );
  }
}
