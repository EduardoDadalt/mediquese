import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../core/formatting.dart';
import '../../core/theme.dart';
import '../../native/alarm_bridge.dart';
import '../../state/providers.dart';
import '../diagnostics/diagnostics_page.dart';
import '../../widgets/live_text.dart';
import '../home_shell.dart';

class TodayPage extends ConsumerWidget {
  const TodayPage({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final data = ref.watch(todayProvider);
    return Scaffold(
      appBar: AppBar(title: const Text('Remédios de hoje')),
      body: RefreshIndicator(
        onRefresh: () async {
          await ref.read(alarmSyncProvider).fullSync();
          ref.refreshAll();
        },
        child: data.when(
          loading: () => const Center(child: CircularProgressIndicator()),
          error: (e, _) => ListView(children: [Padding(padding: const EdgeInsets.all(24), child: Text('Erro: $e'))]),
          data: (d) => _TodayList(data: d),
        ),
      ),
    );
  }
}

class _TodayList extends ConsumerWidget {
  const _TodayList({required this.data});

  final TodayData data;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final theme = Theme.of(context);
    final diag = ref.watch(diagnosticsProvider);
    final lateKeys = data.late.map((i) => i.occurrence.key).toSet();
    final others = data.today.where((i) => !lateKeys.contains(i.occurrence.key)).toList();

    return ListView(
      padding: const EdgeInsets.only(bottom: 32),
      children: [
        if (diag.hasValue && diag.value!.hasCritical)
          Card(
            color: lateColor,
            child: ListTile(
              leading: const Icon(Icons.warning_amber_rounded, color: Colors.white, size: 36),
              title: const Text('O alarme pode NÃO tocar', style: TextStyle(color: Colors.white, fontWeight: FontWeight.bold)),
              subtitle: const Text('Toque aqui para corrigir.', style: TextStyle(color: Colors.white)),
              onTap: () => Navigator.of(context).push(MaterialPageRoute(builder: (_) => const DiagnosticsPage())),
            ),
          ),
        for (final m in data.lowStock)
          Card(
            color: tinted(context, warnColor),
            child: ListTile(
              leading: const Icon(Icons.inventory_2_outlined, color: warnColor),
              title: Text('${m.name} está acabando'),
              subtitle: Text('Restam ${formatQuantity(m.stockQty ?? 0)}'),
            ),
          ),
        if (data.late.isNotEmpty) ...[
          _SectionTitle('Precisa tomar agora', color: lateColor),
          for (final item in data.late) _LateDoseCard(item: item),
        ],
        _SectionTitle(formatDayTitle(DateTime.now())),
        if (data.today.isEmpty)
          Padding(
            padding: const EdgeInsets.all(24),
            child: Column(
              children: [
                Text('Nenhum remédio para hoje.', style: theme.textTheme.titleMedium),
                const SizedBox(height: 16),
                FilledButton.icon(
                  onPressed: () => ref.read(homeTabProvider.notifier).select(HomeTab.meds),
                  icon: const Icon(Icons.add),
                  label: const Text('Cadastrar remédio'),
                ),
              ],
            ),
          ),
        for (final item in others) _DoseTile(item: item, settingsWindow: data.settings.earlyTakeWindow),
        if (data.nextAlarmAt != null)
          Padding(
            padding: const EdgeInsets.fromLTRB(16, 24, 16, 0),
            child: Row(
              children: [
                const Icon(Icons.alarm),
                const SizedBox(width: 8),
                Expanded(
                  child: Text(
                    'Próximo alarme: ${formatDayTitle(data.nextAlarmAt!).toLowerCase()} às ${formatTime(data.nextAlarmAt!)}',
                    style: theme.textTheme.bodyLarge,
                  ),
                ),
              ],
            ),
          ),
      ],
    );
  }
}

class _SectionTitle extends StatelessWidget {
  const _SectionTitle(this.text, {this.color});

  final String text;
  final Color? color;

  @override
  Widget build(BuildContext context) => Padding(
        padding: const EdgeInsets.fromLTRB(16, 20, 16, 8),
        child: Text(
          text,
          style: Theme.of(context).textTheme.titleLarge?.copyWith(fontWeight: FontWeight.bold, color: color),
        ),
      );
}

/// Confirma a dose. É o único lugar do app onde uma dose é marcada como tomada.
Future<void> confirmTake(BuildContext context, WidgetRef ref, NativeOccurrence occ) async {
  final ok = await showDialog<bool>(
    context: context,
    builder: (ctx) => AlertDialog(
      title: const Text('Confirmar que tomou?'),
      content: Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(occ.medName, style: Theme.of(ctx).textTheme.headlineSmall?.copyWith(fontWeight: FontWeight.bold)),
          if (occ.dose.isNotEmpty) Text(occ.dose, style: Theme.of(ctx).textTheme.titleMedium),
          const SizedBox(height: 8),
          Text('Horário: ${formatTime(occ.scheduledAt)}'),
        ],
      ),
      actions: [
        OutlinedButton(onPressed: () => Navigator.pop(ctx, false), child: const Text('Ainda não')),
        FilledButton(
          style: FilledButton.styleFrom(backgroundColor: okColor),
          onPressed: () => Navigator.pop(ctx, true),
          child: const Text('Sim, tomei'),
        ),
      ],
    ),
  );
  if (ok != true || !context.mounted) return;
  try {
    await ref.read(alarmSyncProvider).takeDose(occ);
    if (context.mounted) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('Registrado: ${occ.medName} às ${formatTime(DateTime.now())}')),
      );
    }
  } catch (e) {
    if (context.mounted) {
      ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text('Erro ao registrar: $e')));
    }
  }
  ref.refreshAll();
}

class _LateDoseCard extends ConsumerWidget {
  const _LateDoseCard({required this.item});

  final TodayItem item;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final occ = item.occurrence;
    final theme = Theme.of(context);
    return Card(
      color: tinted(context, lateColor),
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(16),
        side: const BorderSide(color: lateColor, width: 2),
      ),
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Text(occ.medName, style: theme.textTheme.headlineSmall?.copyWith(fontWeight: FontWeight.bold)),
            if (occ.dose.isNotEmpty) Text(occ.dose, style: theme.textTheme.titleMedium),
            const SizedBox(height: 8),
            Text('Era às ${formatTime(occ.scheduledAt)}', style: theme.textTheme.bodyLarge),
            LiveText(
              builder: (now) => 'Atrasado há ${formatClock(now.difference(occ.scheduledAt))}',
              style: theme.textTheme.titleLarge?.copyWith(color: lateColor, fontWeight: FontWeight.bold),
            ),
            if (occ.nextRingAt != null)
              Text('O alarme toca de novo às ${formatTime(occ.nextRingAt!)}', style: theme.textTheme.bodyMedium),
            const SizedBox(height: 12),
            FilledButton.icon(
              style: FilledButton.styleFrom(backgroundColor: okColor, minimumSize: const Size.fromHeight(64)),
              onPressed: () => confirmTake(context, ref, occ),
              icon: const Icon(Icons.check_circle, size: 32),
              label: const Text('TOMEI', style: TextStyle(fontSize: 24, fontWeight: FontWeight.bold)),
            ),
          ],
        ),
      ),
    );
  }
}

class _DoseTile extends ConsumerWidget {
  const _DoseTile({required this.item, required this.settingsWindow});

  final TodayItem item;
  final Duration settingsWindow;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final occ = item.occurrence;
    final theme = Theme.of(context);
    final status = item.status;
    final now = DateTime.now();
    final canTakeEarly = status == TodayStatus.upcoming && occ.scheduledAt.difference(now) <= settingsWindow;
    final canTake = canTakeEarly || status == TodayStatus.notRecorded || status == TodayStatus.missed;

    final (IconData icon, Color color, Widget subtitle) = switch (status) {
      TodayStatus.taken => (
          Icons.check_circle,
          okColor,
          Text('Tomado às ${formatTime(item.log!.takenAt!)}'),
        ),
      TodayStatus.upcoming => (
          Icons.schedule,
          theme.colorScheme.primary,
          LiveText(builder: (n) => 'Daqui a ${formatDurationShort(occ.scheduledAt.difference(n))}'),
        ),
      TodayStatus.missed => (Icons.cancel, lateColor, const Text('Não confirmado')),
      TodayStatus.late => (Icons.warning, lateColor, const Text('Atrasado')),
      TodayStatus.notRecorded => (Icons.help_outline, theme.colorScheme.outline, const Text('Sem registro')),
    };

    return Card(
      child: ListTile(
        leading: Icon(icon, color: color, size: 36),
        title: Text(
          '${formatTime(occ.scheduledAt)}  ${occ.medName}',
          style: theme.textTheme.titleMedium?.copyWith(fontWeight: FontWeight.w600),
        ),
        subtitle: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [if (occ.dose.isNotEmpty) Text(occ.dose), subtitle],
        ),
        trailing: canTake
            ? FilledButton(
                style: FilledButton.styleFrom(backgroundColor: okColor, minimumSize: const Size(88, 48)),
                onPressed: () => confirmTake(context, ref, occ),
                child: const Text('Tomei'),
              )
            : null,
      ),
    );
  }
}
