import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../data/models.dart';
import '../../state/providers.dart';
import '../diagnostics/diagnostics_page.dart';

class SettingsPage extends ConsumerWidget {
  const SettingsPage({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final settings = ref.watch(settingsProvider);
    return Scaffold(
      appBar: AppBar(title: const Text('Ajustes')),
      body: settings.when(
        loading: () => const Center(child: CircularProgressIndicator()),
        error: (e, _) => Center(child: Text('Erro: $e')),
        data: (s) => _SettingsList(settings: s),
      ),
    );
  }
}

class _SettingsList extends ConsumerWidget {
  const _SettingsList({required this.settings});

  final AppSettings settings;

  Future<void> _save(WidgetRef ref, AppSettings s) => ref.read(settingsProvider.notifier).save(s);

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final s = settings;
    final bridge = ref.read(alarmBridgeProvider);
    return ListView(
      padding: const EdgeInsets.only(bottom: 32),
      children: [
        const _Header('Confiabilidade'),
        ListTile(
          leading: const Icon(Icons.health_and_safety_outlined),
          title: const Text('Diagnóstico do alarme'),
          subtitle: const Text('Verifica tudo o que pode impedir o alarme de tocar'),
          trailing: const Icon(Icons.chevron_right),
          onTap: () => Navigator.of(context).push(MaterialPageRoute(builder: (_) => const DiagnosticsPage())),
        ),
        ListTile(
          leading: const Icon(Icons.alarm_on),
          title: const Text('Testar alarme'),
          subtitle: const Text('Toca em 10 segundos'),
          onTap: () async {
            await bridge.testAlarm(delaySeconds: 10);
            if (context.mounted) {
              ScaffoldMessenger.of(context).showSnackBar(
                const SnackBar(content: Text('O alarme de teste vai tocar em 10 segundos.')),
              );
            }
          },
        ),
        const _Header('Alarme'),
        _ChoiceTile<int>(
          icon: Icons.notifications_active_outlined,
          title: 'Aviso antes do horário',
          value: s.preAlertMin,
          options: const {0: 'Desligado', 5: '5 minutos antes', 10: '10 minutos antes', 15: '15 minutos antes', 30: '30 minutos antes'},
          onChanged: (v) => _save(ref, s.copyWith(preAlertMin: v)),
        ),
        _ChoiceTile<int>(
          icon: Icons.repeat,
          title: 'Se não confirmar, tocar de novo depois de',
          subtitle: 'Contado a partir de quando o alarme para de tocar',
          value: s.reAlarmIntervalMin,
          options: const {3: '3 minutos', 5: '5 minutos', 10: '10 minutos', 15: '15 minutos', 20: '20 minutos', 30: '30 minutos'},
          onChanged: (v) => _save(ref, s.copyWith(reAlarmIntervalMin: v)),
        ),
        _ChoiceTile<int>(
          icon: Icons.format_list_numbered,
          title: 'Quantas vezes repetir',
          value: s.reAlarmMaxCount,
          options: const {0: 'Até confirmar no app', 3: '3 vezes', 6: '6 vezes', 12: '12 vezes'},
          onChanged: (v) => _save(ref, s.copyWith(reAlarmMaxCount: v)),
        ),
        _ChoiceTile<int>(
          icon: Icons.timer_outlined,
          title: 'Tempo tocando',
          value: s.ringDurationSec,
          options: const {60: '1 minuto', 120: '2 minutos', 180: '3 minutos', 300: '5 minutos', 600: '10 minutos'},
          onChanged: (v) => _save(ref, s.copyWith(ringDurationSec: v)),
        ),
        ListTile(
          leading: const Icon(Icons.volume_up_outlined),
          title: const Text('Volume mínimo do alarme'),
          subtitle: const Text('Se o volume de alarme do celular estiver mais baixo, o app aumenta'),
          trailing: Text('${s.forceVolumePct}%'),
        ),
        _VolumeSlider(value: s.forceVolumePct, onChanged: (v) => _save(ref, s.copyWith(forceVolumePct: v))),
        _ChoiceTile<int>(
          icon: Icons.trending_up,
          title: 'Aumentar o volume aos poucos',
          value: s.gradualSec,
          options: const {0: 'Não, já começa alto', 15: 'Em 15 segundos', 30: 'Em 30 segundos', 60: 'Em 1 minuto'},
          onChanged: (v) => _save(ref, s.copyWith(gradualSec: v)),
        ),
        SwitchListTile(
          secondary: const Icon(Icons.vibration),
          title: const Text('Vibrar'),
          value: s.vibrate,
          onChanged: (v) => _save(ref, s.copyWith(vibrate: v)),
        ),
        ListTile(
          leading: const Icon(Icons.music_note_outlined),
          title: const Text('Som do alarme'),
          subtitle: Text(s.alarmSoundName ?? 'Padrão do Mediquese'),
          onTap: () async {
            try {
              final name = await bridge.pickAlarmSound();
              if (name != null) await _save(ref, s.copyWith(alarmSoundName: name));
            } catch (e) {
              if (context.mounted) {
                ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text('Não foi possível usar este som: $e')));
              }
            }
          },
          trailing: s.alarmSoundName == null
              ? null
              : IconButton(
                  tooltip: 'Voltar ao som padrão',
                  icon: const Icon(Icons.restore),
                  onPressed: () async {
                    await bridge.resetAlarmSound();
                    await _save(ref, s.copyWith(clearSound: true));
                  },
                ),
        ),
        const _Header('Celular desligado'),
        _ChoiceTile<int>(
          icon: Icons.restore_outlined,
          title: 'Tocar alarmes perdidos ao ligar o celular',
          subtitle: 'Se o celular estava desligado no horário',
          value: s.missedRecoveryHours,
          options: const {2: 'Das últimas 2 horas', 6: 'Das últimas 6 horas', 12: 'Das últimas 12 horas', 24: 'Das últimas 24 horas'},
          onChanged: (v) => _save(ref, s.copyWith(missedRecoveryHours: v)),
        ),
        const _Header('Aparência'),
        _ChoiceTile<double>(
          icon: Icons.format_size,
          title: 'Tamanho do texto',
          value: s.textScale,
          options: {1.0: 'Normal', 1.2: 'Grande', 1.4: 'Muito grande'},
          onChanged: (v) => _save(ref, s.copyWith(textScale: v)),
        ),
      ],
    );
  }
}

class _Header extends StatelessWidget {
  const _Header(this.text);

  final String text;

  @override
  Widget build(BuildContext context) => Padding(
        padding: const EdgeInsets.fromLTRB(16, 24, 16, 4),
        child: Text(
          text,
          style: Theme.of(context).textTheme.titleSmall?.copyWith(color: Theme.of(context).colorScheme.primary),
        ),
      );
}

class _ChoiceTile<T> extends StatelessWidget {
  const _ChoiceTile({
    required this.icon,
    required this.title,
    required this.value,
    required this.options,
    required this.onChanged,
    this.subtitle,
  });

  final IconData icon;
  final String title;
  final String? subtitle;
  final T value;
  final Map<T, String> options;
  final ValueChanged<T> onChanged;

  @override
  Widget build(BuildContext context) {
    final current = options[value] ?? '$value';
    return ListTile(
      leading: Icon(icon),
      title: Text(title),
      subtitle: Text(subtitle == null ? current : '$current\n$subtitle'),
      onTap: () async {
        final picked = await showDialog<T>(
          context: context,
          builder: (ctx) => SimpleDialog(
            title: Text(title),
            children: [
              RadioGroup<T>(
                groupValue: value,
                onChanged: (v) => Navigator.pop(ctx, v),
                child: Column(
                  children: [
                    for (final o in options.entries) RadioListTile<T>(value: o.key, title: Text(o.value)),
                  ],
                ),
              ),
            ],
          ),
        );
        if (picked != null && picked != value) onChanged(picked);
      },
    );
  }
}

class _VolumeSlider extends StatefulWidget {
  const _VolumeSlider({required this.value, required this.onChanged});

  final int value;
  final ValueChanged<int> onChanged;

  @override
  State<_VolumeSlider> createState() => _VolumeSliderState();
}

class _VolumeSliderState extends State<_VolumeSlider> {
  late double _value = widget.value.toDouble();

  @override
  void didUpdateWidget(covariant _VolumeSlider oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.value != widget.value) _value = widget.value.toDouble();
  }

  @override
  Widget build(BuildContext context) => Padding(
        padding: const EdgeInsets.symmetric(horizontal: 8),
        child: Slider(
          value: _value,
          min: 30,
          max: 100,
          divisions: 7,
          label: '${_value.round()}%',
          onChanged: (v) => setState(() => _value = v),
          onChangeEnd: (v) => widget.onChanged(v.round()),
        ),
      );
}
