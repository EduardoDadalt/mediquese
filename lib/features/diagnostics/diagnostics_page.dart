import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../core/formatting.dart';
import '../../core/theme.dart';
import '../../native/alarm_bridge.dart';
import '../../state/providers.dart';

/// Resolve um item do diagnóstico: pede a permissão ou abre a tela do sistema.
Future<void> fixDiagnostic(WidgetRef ref, DiagnosticItem item) async {
  final bridge = ref.read(alarmBridgeProvider);
  final target = item.fixTarget;
  if (target == null) return;
  if (target == 'notificationPermission') {
    final granted = await bridge.requestNotificationPermission();
    if (!granted) await bridge.openSettings('notifications');
  } else {
    await bridge.openSettings(target);
  }
  ref.invalidate(diagnosticsProvider);
}

class DiagnosticsPage extends ConsumerStatefulWidget {
  const DiagnosticsPage({super.key});

  @override
  ConsumerState<DiagnosticsPage> createState() => _DiagnosticsPageState();
}

class _DiagnosticsPageState extends ConsumerState<DiagnosticsPage> {
  late final AppLifecycleListener _lifecycle;

  @override
  void initState() {
    super.initState();
    // Ao voltar das configurações do sistema, verifica de novo.
    _lifecycle = AppLifecycleListener(onResume: () => ref.invalidate(diagnosticsProvider));
  }

  @override
  void dispose() {
    _lifecycle.dispose();
    super.dispose();
  }

  Future<void> _test(int seconds) async {
    await ref.read(alarmBridgeProvider).testAlarm(delaySeconds: seconds);
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        duration: const Duration(seconds: 8),
        content: Text(
          seconds >= 60
              ? 'Agora BLOQUEIE a tela e espere 1 minuto. O alarme deve tocar e aparecer sobre a tela bloqueada.'
              : 'O alarme de teste vai tocar em $seconds segundos.',
        ),
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final diag = ref.watch(diagnosticsProvider);
    return Scaffold(
      appBar: AppBar(title: const Text('Diagnóstico do alarme')),
      body: diag.when(
        loading: () => const Center(child: CircularProgressIndicator()),
        error: (e, _) => Center(child: Text('Erro: $e')),
        data: (d) => RefreshIndicator(
          onRefresh: () async => ref.invalidate(diagnosticsProvider),
          child: ListView(
            padding: const EdgeInsets.only(bottom: 32),
            children: [
              _Summary(diag: d),
              for (final item in d.items) DiagnosticItemCard(item: item),
              const SizedBox(height: 8),
              if (d.isSamsung) const _SamsungGuide() else const _GenericGuide(),
              Padding(
                padding: const EdgeInsets.fromLTRB(16, 24, 16, 8),
                child: Text('Testes', style: Theme.of(context).textTheme.titleLarge),
              ),
              Padding(
                padding: const EdgeInsets.symmetric(horizontal: 16),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    FilledButton.icon(
                      onPressed: () => _test(10),
                      icon: const Icon(Icons.alarm),
                      label: const Text('Testar alarme em 10 segundos'),
                    ),
                    const SizedBox(height: 12),
                    OutlinedButton.icon(
                      onPressed: () => _test(60),
                      icon: const Icon(Icons.lock_clock),
                      label: const Text('Testar com a tela bloqueada (1 minuto)'),
                    ),
                  ],
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}

class _Summary extends StatelessWidget {
  const _Summary({required this.diag});

  final Diagnostics diag;

  @override
  Widget build(BuildContext context) {
    final critical = diag.hasCritical;
    final color = critical ? lateColor : okColor;
    final next = diag.nextAlarmAt;
    return Card(
      color: tinted(context, color),
      shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(16), side: BorderSide(color: color, width: 2)),
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Icon(critical ? Icons.error : Icons.verified, color: color, size: 40),
                const SizedBox(width: 12),
                Expanded(
                  child: Text(
                    critical ? 'Há problemas que podem impedir o alarme' : 'Tudo certo: o alarme vai tocar',
                    style: Theme.of(context).textTheme.titleLarge?.copyWith(color: color, fontWeight: FontWeight.bold),
                  ),
                ),
              ],
            ),
            if (next != null) ...[
              const SizedBox(height: 8),
              Text('Próximo alarme agendado: ${formatDayTitle(next).toLowerCase()} às ${formatTime(next)}'),
            ],
            const SizedBox(height: 4),
            Text('${diag.manufacturer} · Android API ${diag.sdkInt}', style: Theme.of(context).textTheme.bodySmall),
          ],
        ),
      ),
    );
  }
}

/// Item do diagnóstico. O botão de correção fica abaixo do texto para caber com letra grande.
class DiagnosticItemCard extends ConsumerWidget {
  const DiagnosticItemCard({super.key, required this.item});

  final DiagnosticItem item;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final theme = Theme.of(context);
    final (IconData icon, Color color) = switch (item.level) {
      CheckLevel.ok => (Icons.check_circle, okColor),
      CheckLevel.warning => (Icons.warning_amber, warnColor),
      CheckLevel.critical => (Icons.error, lateColor),
    };
    final showFix = item.level != CheckLevel.ok && item.fixTarget != null;
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Row(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Icon(icon, color: color, size: 32),
                const SizedBox(width: 16),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(item.title, style: theme.textTheme.titleMedium),
                      const SizedBox(height: 4),
                      Text(item.description, style: theme.textTheme.bodyMedium),
                    ],
                  ),
                ),
              ],
            ),
            if (showFix) ...[
              const SizedBox(height: 12),
              FilledButton(onPressed: () => fixDiagnostic(ref, item), child: Text(item.fixLabel)),
            ],
          ],
        ),
      ),
    );
  }
}

class _GuideCard extends ConsumerWidget {
  const _GuideCard({required this.title, required this.steps, required this.buttons});

  final String title;
  final List<String> steps;
  final List<(String, String)> buttons;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final theme = Theme.of(context);
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Text(title, style: theme.textTheme.titleLarge),
            const SizedBox(height: 8),
            for (final (i, step) in steps.indexed)
              Padding(
                padding: const EdgeInsets.symmetric(vertical: 4),
                child: Text('${i + 1}. $step', style: theme.textTheme.bodyLarge),
              ),
            const SizedBox(height: 8),
            for (final (label, target) in buttons)
              Padding(
                padding: const EdgeInsets.only(top: 8),
                child: OutlinedButton(
                  onPressed: () => ref.read(alarmBridgeProvider).openSettings(target),
                  child: Text(label),
                ),
              ),
          ],
        ),
      ),
    );
  }
}

class _SamsungGuide extends StatelessWidget {
  const _SamsungGuide();

  @override
  Widget build(BuildContext context) => const _GuideCard(
        title: 'Ajustes do celular Samsung',
        steps: [
          'Em "Detalhes do app" > Bateria, escolha "Sem restrições".',
          'Em Configurações > Bateria > "Limites de uso em segundo plano", confira que o Mediquese NÃO está em '
              '"Apps em suspensão" nem em "Apps em suspensão profunda". Adicione-o em "Apps que nunca entram em suspensão".',
          'Em Configurações > Assistência do aparelho > "Otimização automática": se a reinicialização automática estiver '
              'ligada, o app volta a funcionar sozinho, mas teste o alarme depois da primeira reinicialização.',
          'Se usar os modos "Dormir" ou "Não perturbe", deixe os alarmes permitidos.',
          'Deixe o volume de "Alarme" alto em Configurações > Sons e vibração > Volume.',
        ],
        buttons: [
          ('Abrir detalhes do app (Bateria)', 'appDetails'),
          ('Abrir configurações de bateria da Samsung', 'samsungBattery'),
          ('Abrir Não perturbe', 'dnd'),
        ],
      );
}

class _GenericGuide extends StatelessWidget {
  const _GenericGuide();

  @override
  Widget build(BuildContext context) => const _GuideCard(
        title: 'Ajustes recomendados',
        steps: [
          'Em "Detalhes do app" > Bateria, escolha "Sem restrições" (ou "Não otimizar").',
          'Se o celular tiver "Início automático" ou "Apps protegidos", ative para o Mediquese.',
          'Não use "Forçar parada" no app: isso cancela os alarmes até ele ser aberto de novo.',
          'Deixe os alarmes permitidos no modo Não perturbe e o volume de alarme alto.',
        ],
        buttons: [
          ('Abrir detalhes do app', 'appDetails'),
          ('Abrir Não perturbe', 'dnd'),
        ],
      );
}
