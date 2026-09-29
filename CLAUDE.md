# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## O que é

App **somente Android** (Flutter + Kotlin) que toca um alarme no horário de cada remédio da
mãe do usuário. **Confiabilidade é o requisito nº 1**: um alarme que não toca pode causar um
problema de saúde. Regras de produto que não podem ser quebradas:

- A tela do alarme só silencia; a dose é confirmada **somente dentro do app** (botão "TOMEI").
- Se a dose não for confirmada, o alarme **repete** (padrão: 3 min contados a partir de quando
  o toque termina).
- Há notificação de aviso prévio (contagem regressiva) e de atraso (contador progressivo), com
  número grande e barra de progresso.

O código usa identificadores em inglês; comentários, UI e documentação em português (PT-BR).

## Comandos

```bash
flutter analyze
flutter test                                              # testes Dart
flutter test test/snapshot_builder_test.dart --plain-name "configurações sobrevivem"

# Testes JVM do motor de alarme. O gradlew precisa de JAVA_HOME (o java não está no PATH):
cd android && JAVA_HOME=/opt/android-studio/jbr ./gradlew :app:testDebugUnitTest
cd android && JAVA_HOME=/opt/android-studio/jbr ./gradlew :app:testDebugUnitTest \
  --tests "com.eduardodadalt.mediquese.alarm.engine.AlarmPlannerTest.reAlarm_stopsAfterMaxCount"
cd android && JAVA_HOME=/opt/android-studio/jbr ./gradlew :app:lintDebug

flutter build apk --debug
flutter build apk --release   # assina com android/key.properties + android/app/mediquese-release.jks
```

- O `adb` fica em `~/Android/Sdk/platform-tools/adb`, fora do PATH. Existe um AVD
  `Medium_Phone` (API 34) para testes de ponta a ponta.
- `key.properties` e o `.jks` não vão para o controle de versão e **não podem ser perdidos**:
  atualizar o app no celular dela exige a mesma chave; sem ela, só desinstalando, o que apaga
  os dados. Sem `key.properties`, o release sai sem assinatura (de propósito, nunca com a chave
  de debug).
- **Sempre teste o APK de release antes de entregar.** O R8 já quebrou o app só no release (o
  WorkManager foi removido e o processo fechava ao iniciar, inclusive no disparo do alarme). O
  `android/app/proguard-rules.pro` mantém todo o pacote `com.eduardodadalt.mediquese`.

## Arquitetura

O app tem duas metades:

- **Flutter (`lib/`)**: interface e dados principais em sqflite (remédios, horários, histórico,
  estoque, configurações). Estado com Riverpod 3.
- **Motor de alarme nativo (`android/app/src/main/kotlin/.../alarm/`)**: agenda e toca **sem
  depender do Flutter**, inclusive antes do primeiro desbloqueio após reiniciar (direct boot).

### Fluxo de dados

1. **Flutter → nativo.** A cada mudança no banco ou nas configurações, e ao abrir ou retomar o
   app, `lib/sync/alarm_sync.dart` monta um **snapshot JSON** (`lib/sync/snapshot_builder.dart`)
   e o envia pelo MethodChannel `com.eduardodadalt.mediquese/alarm` (`AlarmBridge.kt` ↔
   `lib/native/alarm_bridge.dart`).
   - O snapshot contém os horários ativos e as configurações.
   - O nativo o grava em `AlarmStore`: SharedPreferences em armazenamento *device-protected*,
     com escrita via `commit()`.
2. **O cálculo de ocorrências existe só em Kotlin** (`engine/OccurrenceCalculator.kt`).
   - A tela "Hoje" do Flutter consulta `listOccurrences` pelo canal.
   - Não reimplemente essa regra em Dart.
3. **Nativo → Flutter.** Disparos e doses perdidas vão para um **journal** no `AlarmStore`. O
   Flutter o lê com `drainJournal`/`ackJournal` (duas fases) e grava no histórico (`dose_log`).
   - "Tomei" grava primeiro no sqflite (desconta o estoque), depois chama `markTaken` no nativo.
   - Falhas ficam com `native_synced = 0` e são reenviadas no próximo `fullSync`.

### Motor de alarme (Kotlin)

- **`engine/AlarmPlanner.kt`**: regras puras, sem Android, testadas em JVM. Conceitos centrais:
  - **Chave da ocorrência:** `"$slotId|yyyy-MM-dd|HH:mm"`, em data e hora locais. `slotId` =
    `"s<id do horário>"`, e o Flutter preserva os ids dos horários ao editar um remédio.
  - **`active`:** doses que já dispararam e aguardam confirmação, com `nextRingAt`.
  - **`seen`:** chaves já tratadas, guardadas por 72 h. Evitam tocar duas vezes quando o
    relógio volta ou no fim do horário de verão.
  - **`lastEvaluatedAt`:** `claimDue` reivindica as ocorrências entre a última avaliação e
    agora, dentro da janela de recuperação. É assim que o app recupera um alarme perdido com o
    celular desligado. Na primeira execução nada do passado toca.
  - **Nova dose do mesmo remédio:** a dose anterior não confirmada é descartada e vira
    "perdida", para evitar dose dupla.
  - **Repetição:** no disparo, `selectRing` agenda uma reserva para "duração do toque +
    intervalo". Quando o toque termina, `onRingStopped` a antecipa para "agora + intervalo".
- **`engine/AlarmScheduler.kt`**: agendador de "próximo evento". Tudo passa por um único
  `lock`, e cada operação recalcula a partir do snapshot. Request codes fixos no AlarmManager:

  | Request code | Método | Para quê |
  |---|---|---|
  | `MAIN` | `setAlarmClock` | Próxima dose, repetição ou teste |
  | `PRE` | `setExactAndAllowWhileIdle` | Aviso prévio |
  | `TICK` | `setExact(RTC)`, não desperta | Atualiza a barra de progresso a cada 20 s, só com a tela ligada |
  | `WATCHDOG` | `setInexactRepeating`, de hora em hora | Chama `rescheduleAll` |

- **`receiver/AlarmReceiver`**: pega um wake lock, chama `onMainFired`, que agenda a repetição
  **antes** de tocar, e inicia o `AlarmService`. Se o serviço não puder iniciar, posta uma
  notificação de reserva com som insistente. Em caso de erro inesperado, **toca mesmo assim**.
- **`service/AlarmService`**: serviço em primeiro plano do tipo `systemExempted`.
  - Toca no stream de alarme (`AlarmSoundPlayer`), com volume mínimo forçado, aumento gradual,
    toque baixo durante ligação e uma cadeia de reserva para o som.
  - Vários disparos durante um toque são mesclados na mesma sessão.
- **`receiver/SystemEventReceiver`**: único receiver exportado. Trata `LOCKED_BOOT_COMPLETED`,
  `BOOT_COMPLETED`, `MY_PACKAGE_REPLACED`, `TIME_SET` e `TIMEZONE_CHANGED` com `rescheduleAll`.
- **`ui/AlarmActivity`**: tela nativa sobre a tela bloqueada. **Não tem botão "tomei"** — isso é
  intencional.
- **`notify/Notifications.kt`**: todas as notificações do app são nativas.
  - Canais versionados (`*_v1`): para mudar a importância, crie um canal novo.
  - Aviso prévio e atraso usam `RemoteViews` próprios (`res/layout/notification_timer_*.xml`),
    com `Chronometer` e `ProgressBar`.
- **`diag/Diagnostics.kt`**: status das permissões e atalhos de configuração (inclusive da
  Samsung), exibidos em Ajustes → Diagnóstico e no onboarding.

### Ícone

- **Fontes:** `branding/icon.svg` (colorido) e `branding/icon-monochrome.svg` (ícones temáticos),
  numa grade 108×108 com o conteúdo dentro do círculo seguro de raio 33.
- **Versões Android:** `res/drawable/ic_launcher_{background,foreground,monochrome}.xml` e
  `res/mipmap-anydpi-v26/ic_launcher.xml`. Alterou o SVG? Atualize esses VectorDrawables à mão
  com os mesmos caminhos.
- **Notificações:** `res/drawable/ic_stat_alarm.xml` é a silhueta monocromática, recortada sem a
  margem do ícone adaptativo e com traços mais grossos para 24dp. Mantenha em sincronia com o
  monocromático.
- **Monocromático:** o sistema pinta tudo que não é transparente. Faça os furos com contornos
  em sentido oposto (regra nonzero), nunca com preto.
- **PNGs dos `mipmap-*dpi` e `branding/icon-512.png`:** gerados a partir do SVG com
  `rsvg-convert`.

### Restrições que valem para qualquer mudança no motor

- Tudo que roda no disparo ou no boot precisa ser `directBootAware` e só pode ler armazenamento
  device-protected. **Nada de sqflite, Flutter, WorkManager ou `androidx.startup` no caminho do
  alarme.** O som escolhido pelo usuário é copiado para o armazenamento device-protected, porque
  o ringtone do sistema não é legível antes do desbloqueio.
- Não use `flutter_local_notifications`, `alarm` nem `android_alarm_manager_plus`.
- Mudou regra de agendamento? Adicione um teste em `AlarmPlannerTest` ou `OccurrenceCalculatorTest`.
- `minSdk 26`, `targetSdk 36`. O celular-alvo é um **Samsung** (One UI).

### Testes de ponta a ponta no emulador

- **Direct boot:** `adb shell locksettings set-pin 1234`, reinicie e confirme
  `dumpsys user` = `RUNNING_LOCKED`.
- **Agendamentos:** `adb shell dumpsys alarm | grep -A2 FIRE_MAIN`.
- **Som:** `dumpsys audio | grep "state:started.*USAGE_ALARM"` confirma que o alarme está tocando.
- **Processo morto:** `adb shell am kill com.eduardodadalt.mediquese` com o app em segundo plano.
- **Depois:** limpe o PIN com `adb shell locksettings clear --old 1234`.
