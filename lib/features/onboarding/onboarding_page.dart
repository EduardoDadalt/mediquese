import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../native/alarm_bridge.dart';
import '../../state/providers.dart';
import '../diagnostics/diagnostics_page.dart';

const _onboardingItems = {'notifications', 'alarmChannel', 'exactAlarm', 'fullScreen', 'battery', 'backgroundRestricted'};

/// Primeira abertura: guia as permissões críticas antes de liberar o app.
class OnboardingPage extends ConsumerStatefulWidget {
  const OnboardingPage({super.key});

  @override
  ConsumerState<OnboardingPage> createState() => _OnboardingPageState();
}

class _OnboardingPageState extends ConsumerState<OnboardingPage> {
  late final AppLifecycleListener _lifecycle;

  @override
  void initState() {
    super.initState();
    _lifecycle = AppLifecycleListener(onResume: () => ref.invalidate(diagnosticsProvider));
  }

  @override
  void dispose() {
    _lifecycle.dispose();
    super.dispose();
  }

  Future<void> _finish() async {
    final settings = await ref.read(settingsProvider.future);
    await ref.read(settingsProvider.notifier).save(settings.copyWith(onboardingDone: true));
  }

  Future<void> _skip() async {
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('Continuar sem corrigir?'),
        content: const Text(
          'Com esses itens pendentes o alarme pode atrasar ou não tocar. '
          'O app vai mostrar um aviso vermelho até que sejam corrigidos.',
        ),
        actions: [
          TextButton(onPressed: () => Navigator.pop(ctx, false), child: const Text('Voltar')),
          TextButton(onPressed: () => Navigator.pop(ctx, true), child: const Text('Continuar mesmo assim')),
        ],
      ),
    );
    if (ok == true) await _finish();
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final diag = ref.watch(diagnosticsProvider);
    return Scaffold(
      body: SafeArea(
        child: diag.when(
          loading: () => const Center(child: CircularProgressIndicator()),
          error: (e, _) => Center(child: Text('Erro: $e')),
          data: (d) {
            final shown = d.items.where((i) => _onboardingItems.contains(i.id)).toList();
            final critical = shown.where((i) => i.level == CheckLevel.critical).toList();
            return ListView(
              padding: const EdgeInsets.all(20),
              children: [
                Icon(Icons.medication, size: 72, color: theme.colorScheme.primary),
                const SizedBox(height: 12),
                Text('Bem-vinda ao Mediquese', textAlign: TextAlign.center, style: theme.textTheme.headlineMedium),
                const SizedBox(height: 12),
                Text(
                  'O app toca um alarme no horário de cada remédio. Para ele tocar sempre, '
                  'mesmo com o celular bloqueado ou no silencioso, precisamos de algumas permissões.',
                  textAlign: TextAlign.center,
                  style: theme.textTheme.bodyLarge,
                ),
                const SizedBox(height: 24),
                for (final item in shown) DiagnosticItemCard(item: item),
                const SizedBox(height: 24),
                FilledButton(
                  onPressed: critical.isEmpty ? _finish : null,
                  child: Text(critical.isEmpty ? 'Começar' : 'Resolva os itens acima para começar'),
                ),
                if (critical.isNotEmpty) ...[
                  const SizedBox(height: 8),
                  TextButton(onPressed: _skip, child: const Text('Continuar mesmo assim (não recomendado)')),
                ],
              ],
            );
          },
        ),
      ),
    );
  }
}
