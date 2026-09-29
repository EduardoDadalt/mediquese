import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../core/formatting.dart';
import '../../core/theme.dart';
import '../../data/models.dart';
import '../../state/providers.dart';

/// Horário em edição; mantém o id do horário existente para preservar doses pendentes.
class _TimeEntry {
  _TimeEntry(this.time, {this.id});

  final int? id;
  TimeOfDay time;

  String get text => '${time.hour.toString().padLeft(2, '0')}:${time.minute.toString().padLeft(2, '0')}';
}

class MedFormPage extends ConsumerStatefulWidget {
  const MedFormPage({super.key, this.medication});

  final Medication? medication;

  @override
  ConsumerState<MedFormPage> createState() => _MedFormPageState();
}

class _MedFormPageState extends ConsumerState<MedFormPage> {
  final _form = GlobalKey<FormState>();
  late final TextEditingController _name;
  late final TextEditingController _dose;
  late final TextEditingController _notes;
  late final TextEditingController _stock;
  late final TextEditingController _unitsPerDose;
  late final TextEditingController _threshold;

  late List<_TimeEntry> _times;
  late Set<int> _weekdays;
  DateTime? _endDate;
  late bool _active;
  late bool _trackStock;
  bool _saving = false;

  bool get _editing => widget.medication != null;

  @override
  void initState() {
    super.initState();
    final m = widget.medication;
    _name = TextEditingController(text: m?.name ?? '');
    _dose = TextEditingController(text: m?.doseText ?? '');
    _notes = TextEditingController(text: m?.notes ?? '');
    _stock = TextEditingController(text: m?.stockQty == null ? '' : formatQuantity(m!.stockQty!));
    _unitsPerDose = TextEditingController(text: formatQuantity(m?.unitsPerDose ?? 1));
    _threshold = TextEditingController(text: formatQuantity(m?.lowStockThreshold ?? 5));
    _times = [
      for (final s in (m?.schedules ?? const <Schedule>[]))
        _TimeEntry(TimeOfDay(hour: s.minutesOfDay ~/ 60, minute: s.minutesOfDay % 60), id: s.id),
    ]..sort(_compare);
    _weekdays = m != null && m.schedules.isNotEmpty ? {...m.schedules.first.weekdays} : {...Schedule.allWeekdays};
    _endDate = m != null && m.schedules.isNotEmpty ? m.schedules.first.endDate : null;
    _active = m?.active ?? true;
    _trackStock = m?.tracksStock ?? false;
  }

  @override
  void dispose() {
    for (final c in [_name, _dose, _notes, _stock, _unitsPerDose, _threshold]) {
      c.dispose();
    }
    super.dispose();
  }

  static int _compare(_TimeEntry a, _TimeEntry b) =>
      (a.time.hour * 60 + a.time.minute).compareTo(b.time.hour * 60 + b.time.minute);

  double? _num(TextEditingController c) => double.tryParse(c.text.trim().replaceAll(',', '.'));

  Future<void> _addTime() async {
    final picked = await showTimePicker(
      context: context,
      initialTime: const TimeOfDay(hour: 8, minute: 0),
      helpText: 'Horário do remédio',
      initialEntryMode: TimePickerEntryMode.input,
    );
    if (picked == null) return;
    setState(() {
      if (!_times.any((t) => t.time == picked)) _times.add(_TimeEntry(picked));
      _times.sort(_compare);
    });
  }

  Future<void> _editTime(_TimeEntry entry) async {
    final picked = await showTimePicker(
      context: context,
      initialTime: entry.time,
      helpText: 'Horário do remédio',
      initialEntryMode: TimePickerEntryMode.input,
    );
    if (picked == null) return;
    setState(() {
      entry.time = picked;
      _times.sort(_compare);
    });
  }

  Future<void> _pickEndDate() async {
    final now = DateTime.now();
    final picked = await showDatePicker(
      context: context,
      firstDate: DateTime(now.year, now.month, now.day),
      lastDate: DateTime(now.year + 5),
      initialDate: _endDate ?? now.add(const Duration(days: 7)),
      helpText: 'Tomar até (último dia)',
    );
    if (picked != null) setState(() => _endDate = picked);
  }

  Future<void> _save() async {
    if (!_form.currentState!.validate()) return;
    if (_times.isEmpty) {
      _snack('Adicione pelo menos um horário.');
      return;
    }
    if (_weekdays.isEmpty) {
      _snack('Escolha pelo menos um dia da semana.');
      return;
    }
    setState(() => _saving = true);
    final original = widget.medication;
    final seen = <String>{};
    final schedules = <Schedule>[
      for (final t in _times)
        if (seen.add(t.text))
          Schedule(
            id: t.id,
            medId: original?.id,
            time: t.text,
            weekdays: _weekdays,
            startDate: original?.schedules.firstOrNull?.startDate,
            endDate: _endDate,
          ),
    ];
    final med = Medication(
      id: original?.id,
      name: _name.text.trim(),
      doseText: _dose.text.trim(),
      notes: _notes.text.trim(),
      active: _active,
      stockQty: _trackStock ? (_num(_stock) ?? 0) : null,
      unitsPerDose: _num(_unitsPerDose) ?? 1,
      lowStockThreshold: _num(_threshold) ?? 5,
      schedules: schedules,
    );
    try {
      await ref.read(medicationRepositoryProvider).save(med);
      await ref.read(alarmSyncProvider).syncSnapshot();
      ref.refreshAll();
      if (mounted) Navigator.of(context).pop();
    } catch (e) {
      setState(() => _saving = false);
      _snack('Erro ao salvar: $e');
    }
  }

  Future<void> _delete() async {
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('Excluir remédio?'),
        content: Text('Os alarmes de ${widget.medication!.name} serão removidos. O histórico continua salvo.'),
        actions: [
          TextButton(onPressed: () => Navigator.pop(ctx, false), child: const Text('Cancelar')),
          FilledButton(
            style: FilledButton.styleFrom(backgroundColor: lateColor),
            onPressed: () => Navigator.pop(ctx, true),
            child: const Text('Excluir'),
          ),
        ],
      ),
    );
    if (ok != true) return;
    await ref.read(medicationRepositoryProvider).delete(widget.medication!.id!);
    await ref.read(alarmSyncProvider).syncSnapshot();
    ref.refreshAll();
    if (mounted) Navigator.of(context).pop();
  }

  void _snack(String text) => ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(text)));

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    return Scaffold(
      appBar: AppBar(
        title: Text(_editing ? 'Editar remédio' : 'Novo remédio'),
        actions: [
          if (_editing) IconButton(tooltip: 'Excluir', onPressed: _delete, icon: const Icon(Icons.delete_outline)),
        ],
      ),
      body: Form(
        key: _form,
        child: ListView(
          padding: const EdgeInsets.fromLTRB(16, 16, 16, 120),
          children: [
            TextFormField(
              controller: _name,
              textCapitalization: TextCapitalization.sentences,
              decoration: const InputDecoration(labelText: 'Nome do remédio', hintText: 'Ex.: Losartana'),
              validator: (v) => (v == null || v.trim().isEmpty) ? 'Informe o nome' : null,
            ),
            const SizedBox(height: 16),
            TextFormField(
              controller: _dose,
              decoration: const InputDecoration(labelText: 'Quanto tomar', hintText: 'Ex.: 1 comprimido de 50 mg'),
            ),
            const SizedBox(height: 24),
            Text('Horários', style: theme.textTheme.titleLarge),
            const SizedBox(height: 8),
            for (final t in _times)
              Card(
                margin: const EdgeInsets.symmetric(vertical: 4),
                child: ListTile(
                  leading: const Icon(Icons.alarm, size: 32),
                  title: Text(t.text, style: theme.textTheme.headlineSmall),
                  onTap: () => _editTime(t),
                  trailing: IconButton(
                    tooltip: 'Remover horário',
                    icon: const Icon(Icons.close),
                    onPressed: () => setState(() => _times.remove(t)),
                  ),
                ),
              ),
            OutlinedButton.icon(onPressed: _addTime, icon: const Icon(Icons.add_alarm), label: const Text('Adicionar horário')),
            const SizedBox(height: 24),
            Text('Dias da semana', style: theme.textTheme.titleLarge),
            const SizedBox(height: 8),
            Wrap(
              spacing: 8,
              runSpacing: 8,
              children: [
                FilterChip(
                  label: const Text('Todos'),
                  selected: _weekdays.length == 7,
                  onSelected: (_) => setState(() => _weekdays = {...Schedule.allWeekdays}),
                ),
                for (final d in weekdayShort.entries)
                  FilterChip(
                    label: Text(d.value),
                    selected: _weekdays.contains(d.key),
                    onSelected: (sel) => setState(() {
                      _weekdays = {..._weekdays};
                      sel ? _weekdays.add(d.key) : _weekdays.remove(d.key);
                    }),
                  ),
              ],
            ),
            const SizedBox(height: 16),
            ListTile(
              contentPadding: EdgeInsets.zero,
              leading: const Icon(Icons.event),
              title: const Text('Tomar até'),
              subtitle: Text(_endDate == null ? 'Uso contínuo (sem data para acabar)' : formatShortDate(_endDate!)),
              onTap: _pickEndDate,
              trailing: _endDate == null
                  ? null
                  : IconButton(
                      tooltip: 'Uso contínuo',
                      icon: const Icon(Icons.close),
                      onPressed: () => setState(() => _endDate = null),
                    ),
            ),
            const Divider(height: 32),
            SwitchListTile(
              contentPadding: EdgeInsets.zero,
              title: const Text('Controlar estoque'),
              subtitle: const Text('Desconta a cada dose e avisa quando estiver acabando'),
              value: _trackStock,
              onChanged: (v) => setState(() => _trackStock = v),
            ),
            if (_trackStock) ...[
              const SizedBox(height: 8),
              _numberField(_stock, 'Quantidade em casa (comprimidos, doses...)'),
              const SizedBox(height: 12),
              _numberField(_unitsPerDose, 'Quanto sai a cada dose'),
              const SizedBox(height: 12),
              _numberField(_threshold, 'Avisar quando restar'),
            ],
            const Divider(height: 32),
            TextFormField(
              controller: _notes,
              maxLines: 3,
              textCapitalization: TextCapitalization.sentences,
              decoration: const InputDecoration(labelText: 'Observações', hintText: 'Ex.: tomar em jejum'),
            ),
            const SizedBox(height: 8),
            SwitchListTile(
              contentPadding: EdgeInsets.zero,
              title: const Text('Alarmes ativos'),
              subtitle: const Text('Desligue para pausar este remédio sem apagar'),
              value: _active,
              onChanged: (v) => setState(() => _active = v),
            ),
          ],
        ),
      ),
      bottomNavigationBar: SafeArea(
        child: Padding(
          padding: const EdgeInsets.all(16),
          child: FilledButton.icon(
            onPressed: _saving ? null : _save,
            icon: const Icon(Icons.save),
            label: Text(_saving ? 'Salvando...' : 'Salvar'),
          ),
        ),
      ),
    );
  }

  Widget _numberField(TextEditingController c, String label) => TextFormField(
        controller: c,
        keyboardType: const TextInputType.numberWithOptions(decimal: true),
        inputFormatters: [FilteringTextInputFormatter.allow(RegExp(r'[0-9.,]'))],
        decoration: InputDecoration(labelText: label),
        validator: (v) => _trackStock && double.tryParse((v ?? '').replaceAll(',', '.')) == null ? 'Informe um número' : null,
      );
}
