import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../core/formatting.dart';
import '../../core/theme.dart';
import '../../data/models.dart';
import '../../state/providers.dart';
import 'med_form_page.dart';

class MedsPage extends ConsumerWidget {
  const MedsPage({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final meds = ref.watch(medicationsProvider);
    return Scaffold(
      appBar: AppBar(title: const Text('Meus remédios')),
      floatingActionButton: FloatingActionButton.extended(
        onPressed: () => Navigator.of(context).push(MaterialPageRoute(builder: (_) => const MedFormPage())),
        icon: const Icon(Icons.add),
        label: const Text('Adicionar remédio'),
      ),
      body: meds.when(
        loading: () => const Center(child: CircularProgressIndicator()),
        error: (e, _) => Center(child: Text('Erro: $e')),
        data: (list) => list.isEmpty
            ? const Center(
                child: Padding(
                  padding: EdgeInsets.all(32),
                  child: Text('Nenhum remédio cadastrado.\nToque em "Adicionar remédio".', textAlign: TextAlign.center),
                ),
              )
            : ListView(
                padding: const EdgeInsets.only(bottom: 96, top: 8),
                children: [for (final m in list) _MedCard(med: m)],
              ),
      ),
    );
  }
}

class _MedCard extends ConsumerWidget {
  const _MedCard({required this.med});

  final Medication med;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final theme = Theme.of(context);
    final times = [...med.schedules]..sort((a, b) => a.minutesOfDay.compareTo(b.minutesOfDay));
    final days = med.schedules.isEmpty ? '' : formatWeekdays(med.schedules.first.weekdays);
    return Card(
      child: InkWell(
        borderRadius: BorderRadius.circular(12),
        onTap: () => Navigator.of(context).push(MaterialPageRoute(builder: (_) => MedFormPage(medication: med))),
        child: Padding(
          padding: const EdgeInsets.all(16),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                children: [
                  Expanded(
                    child: Text(med.name, style: theme.textTheme.titleLarge?.copyWith(fontWeight: FontWeight.bold)),
                  ),
                  if (!med.active)
                    Chip(label: const Text('Pausado'), backgroundColor: theme.colorScheme.surfaceContainerHighest),
                ],
              ),
              if (med.doseText.isNotEmpty) Text(med.doseText, style: theme.textTheme.titleMedium),
              const SizedBox(height: 8),
              Wrap(
                spacing: 8,
                runSpacing: 4,
                children: [for (final s in times) Chip(avatar: const Icon(Icons.alarm, size: 18), label: Text(s.time))],
              ),
              if (days.isNotEmpty) Text(days, style: theme.textTheme.bodyMedium),
              if (med.tracksStock) ...[
                const SizedBox(height: 8),
                Row(
                  children: [
                    Icon(Icons.inventory_2_outlined, color: med.stockLow ? warnColor : null),
                    const SizedBox(width: 8),
                    Expanded(
                      child: Text(
                        'Estoque: ${formatQuantity(med.stockQty!)}'
                        '${med.daysLeft != null ? ' (dura cerca de ${med.daysLeft!.floor()} dias)' : ''}',
                        style: TextStyle(color: med.stockLow ? warnColor : null, fontWeight: med.stockLow ? FontWeight.bold : null),
                      ),
                    ),
                    TextButton(onPressed: () => _restock(context, ref), child: const Text('Repor')),
                  ],
                ),
              ],
            ],
          ),
        ),
      ),
    );
  }

  Future<void> _restock(BuildContext context, WidgetRef ref) async {
    final controller = TextEditingController();
    final added = await showDialog<double>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: Text('Repor ${med.name}'),
        content: TextField(
          controller: controller,
          autofocus: true,
          keyboardType: const TextInputType.numberWithOptions(decimal: true),
          inputFormatters: [FilteringTextInputFormatter.allow(RegExp(r'[0-9.,]'))],
          decoration: const InputDecoration(labelText: 'Quantidade que chegou'),
        ),
        actions: [
          TextButton(onPressed: () => Navigator.pop(ctx), child: const Text('Cancelar')),
          FilledButton(
            onPressed: () => Navigator.pop(ctx, double.tryParse(controller.text.replaceAll(',', '.'))),
            child: const Text('Adicionar'),
          ),
        ],
      ),
    );
    if (added == null || added <= 0) return;
    await ref.read(medicationRepositoryProvider).setStock(med.id!, (med.stockQty ?? 0) + added);
    await ref.read(alarmSyncProvider).syncSnapshot();
    ref.refreshAll();
  }
}
