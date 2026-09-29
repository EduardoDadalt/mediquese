# Mediquese

App Android (Flutter) para lembrar de tomar remédios. Um **alarme de verdade** toca no horário
de cada remédio. A dose só é confirmada **dentro do app**; na tela do alarme só é possível
silenciar o som. Se a dose não for confirmada, o alarme toca de novo a cada X minutos.

## Arquitetura

- **Flutter (`lib/`)**: interface, banco sqflite (remédios, horários, histórico, estoque e
  configurações) e sincronização com o motor nativo (`lib/sync/alarm_sync.dart`).
- **Motor de alarme nativo (`android/app/src/main/kotlin/.../alarm/`)**: funciona sem o Flutter,
  inclusive antes do primeiro desbloqueio depois de reiniciar (direct boot).
  - `engine/AlarmPlanner.kt`: regras puras (doses vencidas, recuperação de alarmes perdidos,
    repetição). Testadas em JVM.
  - `engine/AlarmScheduler.kt`: dois alarmes no AlarmManager. O principal usa `setAlarmClock`
    (isento do Doze); o aviso prévio usa `setExactAndAllowWhileIdle`.
  - `service/AlarmService.kt`: serviço em primeiro plano (`systemExempted`) que toca no stream
    de alarme, com volume mínimo forçado, aumento gradual e vibração.
  - `ui/AlarmActivity.kt`: tela cheia sobre a tela bloqueada, sem botão "tomei".
  - `receiver/SystemEventReceiver.kt`: reagenda após reinicialização, atualização do app e
    mudança de hora ou fuso.
  - `watchdog/Watchdog.kt`: revalida os alarmes a cada hora (AlarmManager, sem WorkManager).

## Desenvolvimento

```bash
flutter pub get
flutter analyze
flutter test                                    # testes Dart
(cd android && ./gradlew :app:testDebugUnitTest) # testes do motor de alarme (JUnit)
flutter build apk --release
```

## Checklist antes de entregar o celular

1. Abra o app e conclua o assistente de permissões: todos os itens devem ficar verdes.
2. Em **Ajustes > Diagnóstico do alarme**, siga o guia da Samsung: bateria "Sem restrições" e
   o app em "Apps que nunca entram em suspensão".
3. Rode **"Testar com a tela bloqueada (1 minuto)"**: bloqueie a tela e confira se o alarme toca
   e aparece.
4. Reinicie o celular **sem desbloquear** e espere um alarme de teste tocar.
5. Nunca use "Forçar parada" no app: isso cancela os alarmes até ele ser aberto de novo.
