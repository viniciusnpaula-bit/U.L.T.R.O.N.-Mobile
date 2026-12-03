import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:ultron_mobile/ai/profile_registry.dart';
import 'package:ultron_mobile/ai/sfx_event.dart';
import 'package:ultron_mobile/models/assistant_persona.dart';
import 'package:ultron_mobile/models/execution_route_info.dart';
import 'package:ultron_mobile/services/audio_vad_buffer.dart';
import 'package:ultron_mobile/services/desktop_pairing_service.dart';
import 'package:ultron_mobile/services/discreet_mode_service.dart';
import 'package:ultron_mobile/services/gesture_config_service.dart';
import 'package:ultron_mobile/services/knowledge_graph_service.dart';
import 'package:ultron_mobile/services/shizuku_bridge_service.dart';
import 'package:ultron_mobile/services/speech_text.dart';
import 'package:ultron_mobile/services/synthesis_protocol_service.dart';
import 'package:ultron_mobile/services/user_preferences_service.dart';
import 'package:ultron_mobile/services/voice_service.dart';
import 'package:ultron_mobile/ui/sections/settings_section.dart';
import 'package:ultron_mobile/ui/widgets/focus_mode_workspace.dart';
import 'package:ultron_mobile/ui/widgets/synthesis_cinematics.dart';

class _InMemoryPrefs extends UserPreferencesService {
  final Map<String, String> store = <String, String>{};

  @override
  Future<void> set(String key, String value) async {
    store[key.trim()] = value;
  }

  @override
  Future<String?> get(String key) async => store[key.trim()];
}

void main() {
  group('Protocolo Síntese — Núcleos e Paletas', () {
    test('remove E.D.I.T.H. completamente e alinha paletas e diretivas', () {
      expect(WakeWordProfile.values.length, 3);
      expect(
        WakeWordProfile.values.map((e) => e.id),
        containsAllInOrder(['ultron', 'jarvis', 'visao']),
      );
      expect(AssistantPersona.all.length, 3);

      expect(AssistantPersona.ultron.accentColor, const Color(0xFFD92332));
      expect(AssistantPersona.ultron.accentGlow, const Color(0xFFFF4A57));
      expect(AssistantPersona.jarvis.accentColor, const Color(0xFF3E8FBF));
      expect(AssistantPersona.jarvis.accentGlow, const Color(0xFF6EC4F7));
      expect(AssistantPersona.jarvis.accentDark, const Color(0xFF0D202C));
      expect(AssistantPersona.jarvis.accentBorder, const Color(0xFF1E4B66));
      expect(AssistantPersona.visao.accentColor, const Color(0xFFF5A623));
      expect(AssistantPersona.visao.accentGlow, const Color(0xFFFFD466));

      for (final persona in AssistantPersona.all) {
        expect(persona.promptDirective, contains('Diretriz Anti-Chatbot'));
        expect(persona.promptDirective.toLowerCase(), isNot(contains('edith')));
      }

      // Tabela obrigatória de inicialização e status dinâmico
      expect(
        AssistantPersona.ultron.onlineAnnouncement,
        'U.L.T.R.O.N. online. Diga logo o que precisa.',
      );
      expect(
        AssistantPersona.ultron.speakingHudCaption,
        'U.L.T.R.O.N. está respondendo.',
      );
      expect(
        AssistantPersona.ultron.inputPlaceholder,
        "Diga 'Ultron' ou digite um comando...",
      );

      expect(
        AssistantPersona.jarvis.onlineAnnouncement,
        'J.A.R.V.I.S. online, senhor. Todos os sistemas estáveis.',
      );
      expect(
        AssistantPersona.jarvis.speakingHudCaption,
        'J.A.R.V.I.S. está falando.',
      );
      expect(
        AssistantPersona.jarvis.inputPlaceholder,
        "Diga 'Jarvis' ou digite um comando...",
      );

      expect(
        AssistantPersona.visao.onlineAnnouncement,
        'V.I.S.Ã.O. online. Os sistemas estão em equilíbrio.',
      );
      expect(
        AssistantPersona.visao.speakingHudCaption,
        'V.I.S.Ã.O. está respondendo.',
      );
      expect(
        AssistantPersona.visao.inputPlaceholder,
        "Diga 'Visão' ou digite um comando...",
      );
    });

    test('ProfileRegistry & SfxEvent conformam 100% aos Contratos 1 e 2', () {
      expect(ProfileRegistry.all.length, 3);
      expect(ProfileRegistry.ultron.primaryHex, '#D92332');
      expect(ProfileRegistry.jarvis.primaryHex, '#3E8FBF');
      expect(ProfileRegistry.visao.primaryHex, '#F5A623');
      expect(ProfileRegistry.byId('vision').id, 'visao');
      expect(ProfileRegistry.byId('amber').id, 'visao');
      expect(ProfileRegistry.byId('edith').id, 'ultron');

      expect(
        ProfileRegistry.ultron.forbiddenSubservienceWords,
        containsAll(<String>['senhor', 'mestre', 'patrão']),
      );
      expect(
        ProfileRegistry.sanitizeForbiddenSubservience(
          'Entendido, senhor. Farei isso agora, meu mestre.',
          profileId: 'ultron',
        ),
        'Entendido. Farei isso agora.',
      );
      expect(
        ProfileRegistry.sanitizeForbiddenSubservience(
          'Sim, patrão, verificado.',
          profileId: 'ultron',
        ),
        'Sim, verificado.',
      );
      expect(
        ProfileRegistry.sanitizeForbiddenSubservience(
          'À sua disposição, senhor.',
          profileId: 'jarvis',
        ),
        'À sua disposição, senhor.',
      );

      expect(SfxEvent.values.length, 13);
      expect(
        SfxEvent.clipboardSecureCopy.androidRawFilename,
        'sfx_clipboard_secure_copy.wav',
      );
      expect(SfxEvent.fromId('jarvis_takeover'), SfxEvent.jarvisTakeover);
      expect(SfxEvent.fromId('visionFusion'), SfxEvent.visionFusion);
    });

    test('persistência unlocks_state_v1 e merge OR Desktop <-> Mobile', () async {
      final prefs = _InMemoryPrefs();
      final service = SynthesisProtocolService(prefs: prefs);

      final initial = await service.load();
      expect(initial.activeProfile, 'ultron');
      expect(initial.jarvisUnlocked, isFalse);
      expect(initial.visaoUnlocked, isFalse);
      expect(initial.unlockedWakeProfiles, [WakeWordProfile.ultron]);

      await service.saveState(
        const SynthesisUnlocksState(
          activeProfile: 'jarvis',
          jarvisUnlocked: true,
          visaoUnlocked: false,
          lastSyncTimestamp: 2000,
        ),
      );

      final rawJson = jsonDecode(prefs.store[SynthesisProtocolService.storageKey]!)
          as Map<String, dynamic>;
      expect(rawJson['activeProfile'], 'jarvis');
      expect((rawJson['unlocks'] as Map)['jarvis'], isTrue);
      expect((rawJson['unlocks'] as Map)['visao'], isFalse);
      expect(rawJson['lastSyncTimestamp'], 2000);

      // Reload confirms persistence
      final reloadedService = SynthesisProtocolService(prefs: prefs);
      final reloaded = await reloadedService.load();
      expect(reloaded.jarvisUnlocked, isTrue);
      expect(reloaded.visaoUnlocked, isFalse);

      // Remote trying to downgrade jarvis -> OR merge preserves unlock
      final afterDowngradeAttempt = await reloadedService.mergeRemoteSync({
        'activeProfile': 'ultron',
        'unlocks': {'jarvis': false, 'visao': false},
        'lastSyncTimestamp': 3000,
      });
      expect(afterDowngradeAttempt.jarvisUnlocked, isTrue);
      expect(afterDowngradeAttempt.activeProfile, 'ultron');

      // Remote unlocking Visão merges upward and activates Visão when newer
      final afterRemoteVisao = await reloadedService.mergeRemoteSync({
        'activeProfile': 'visao',
        'unlocks': {'jarvis': true, 'visao': true},
        'lastSyncTimestamp': 4000,
      });
      expect(afterRemoteVisao.jarvisUnlocked, isTrue);
      expect(afterRemoteVisao.visaoUnlocked, isTrue);
      expect(afterRemoteVisao.activeProfile, 'visao');
      expect(afterRemoteVisao.canReplaySynthesis, isTrue);
    });
  });

  group('Mecânica 1 — Provocação 3x ("Jarvis")', () {
    test('reseta após 2 comandos normais e desbloqueia na 3a tentativa consecutiva',
        () async {
      final prefs = _InMemoryPrefs();
      final service = SynthesisProtocolService(prefs: prefs);
      await service.load();

      // 1a provocação
      final p1 = await service.evaluateInputForProvocation('Jarvis');
      expect(p1.stage, ProvocationStage.first);
      expect(p1.triggerCrimsonShockwave, isTrue);
      expect(p1.ultronReply, SynthesisProtocolService.provoke1Reply);

      // 1 comando normal NÃO reseta
      final normal1 = await service.evaluateInputForProvocation('que horas são?');
      expect(normal1.handled, isFalse);
      expect(service.provokeCount, 1);

      // 2o comando normal RESETA para 0
      final normal2 = await service.evaluateInputForProvocation('abrir agenda');
      expect(normal2.handled, isFalse);
      expect(service.provokeCount, 0);

      // Recomeça do 1
      final p1Again = await service.evaluateInputForProvocation('Jarvis?');
      expect(p1Again.stage, ProvocationStage.first);

      // 2a provocação -> glitch cobalto 165ms
      final p2 = await service.evaluateInputForProvocation('Ei Jarvis, responde');
      expect(p2.stage, ProvocationStage.second);
      expect(p2.triggerCobaltGlitch, isTrue);
      expect(p2.ultronReply, SynthesisProtocolService.provoke2Reply);

      // 3a provocação -> reboot NEXUS_BACKUP e desbloqueio permanente
      final p3 = await service.evaluateInputForProvocation('Jarvis assuma');
      expect(p3.stage, ProvocationStage.thirdUnlock);
      expect(p3.unlockedJarvis, isTrue);
      expect(p3.terminalLines, isNotEmpty);
      expect(p3.jarvisReply, SynthesisProtocolService.provoke3JarvisReply);
      expect(service.state.jarvisUnlocked, isTrue);
      expect(service.state.activeProfile, 'jarvis');

      // Após desbloqueado, não intercepta mais como provocação
      final after = await service.evaluateInputForProvocation('Jarvis');
      expect(after.handled, isFalse);
    });
  });

  group('Mecânica 2 — Gesto Secreto Smart Island (← → ↑ + Segurar 2s)', () {
    test('bloqueia antes de Jarvis e dispara fusão após Jarvis desbloqueado',
        () async {
      final prefs = _InMemoryPrefs();
      final service = SynthesisProtocolService(prefs: prefs);
      await service.load();

      // Gesto fora de ordem não avança
      expect(
        service.registerSmartIslandSwipe(dx: 35, dy: 0).feedback,
        SmartIslandSecretFeedback.none,
      );

      // Sequência correta no Nível 0 (sem Jarvis)
      expect(
        service.registerSmartIslandSwipe(dx: -32, dy: 0).feedback,
        SmartIslandSecretFeedback.crimsonPulse,
      );
      expect(
        service.registerSmartIslandSwipe(dx: 32, dy: 0).feedback,
        SmartIslandSecretFeedback.cobaltPulse,
      );
      expect(
        service.registerSmartIslandSwipe(dx: 0, dy: -22).feedback,
        SmartIslandSecretFeedback.dualPulse,
      );
      expect(service.isReadyForFinalSecretHold, isTrue);

      final blocked = service.completeSmartIslandHold();
      expect(blocked.feedback, SmartIslandSecretFeedback.blockedHint);
      expect(blocked.message, SynthesisProtocolService.blockedFusionHintText);
      expect(service.state.visaoUnlocked, isFalse);

      // Desbloqueia Jarvis e repete sequência
      await service.saveState(
        const SynthesisUnlocksState(
          activeProfile: 'jarvis',
          jarvisUnlocked: true,
        ),
      );
      service.registerSmartIslandSwipe(dx: -30, dy: 0);
      service.registerSmartIslandSwipe(dx: 30, dy: 0);
      service.registerSmartIslandSwipe(dx: 0, dy: -20);

      final fusion = service.completeSmartIslandHold();
      expect(fusion.feedback, SmartIslandSecretFeedback.triggerFusion);

      await service.markVisaoUnlocked();
      expect(service.state.visaoUnlocked, isTrue);
      expect(service.state.activeProfile, 'visao');
      expect(service.state.canReplaySynthesis, isTrue);

      // Reset retorna ao Nível 0 (apenas U.L.T.R.O.N.)
      await service.reset();
      expect(service.state.activeProfile, 'ultron');
      expect(service.state.jarvisUnlocked, isFalse);
      expect(service.state.visaoUnlocked, isFalse);
      expect(service.provokeCount, 0);
      expect(service.secretStep, SmartIslandSecretStep.idle);
    });
  });

  group('Zero-Spoiler UI — Clean Install vs Visão Desbloqueado', () {
    testWidgets(
      'Nível 0 esconde seletor de personalidade em SettingsSection e bloqueia radial no Modo Foco',
      (tester) async {
        tester.view.physicalSize = const Size(360, 800);
        tester.view.devicePixelRatio = 1.0;
        addTearDown(() {
          tester.view.resetPhysicalSize();
          tester.view.resetDevicePixelRatio();
        });

        await tester.pumpWidget(
          MaterialApp(
            theme: ThemeData.dark(useMaterial3: true),
            home: Scaffold(
              body: SettingsSection(
                isAudioOn: true,
                nightFocusMode: false,
                dynamicIslandEnabled: false,
                focusModeEnabled: true,
                onToggleFocusMode: () {},
                quietHoursEnabled: false,
                quietStartHour: 22,
                quietEndHour: 7,
                onToggleQuietHours: () {},
                onCycleQuietHours: () {},
                selectedMicLabel: 'Microfone do celular',
                selectedVoiceProfile: VoiceProfile.grave,
                activePersona: AssistantPersona.ultron,
                unlockedPersonas: const [AssistantPersona.ultron],
                speechStyle: SpeechStyle.direto,
                vadProfile: VadProfile.quiet,
                vadHangoverMs: 1200,
                vadNoiseFloorDb: -50,
                vadStartThresholdDb: -38,
                installedVersion: '1.7.4',
                hasUpdate: false,
                onToggleAudio: () {},
                onToggleNightFocus: () {},
                onToggleDynamicIsland: () {},
                onConfigureDynamicIsland: () {},
                onSelectPersona: (_) {},
                onSelectSpeechStyle: (_) {},
                onSelectVadProfile: (_) {},
                onSelectVadHangoverMs: (_) {},
                onOpenVoiceSelector: () {},
                onOpenWakeDiagnostics: () {},
                onOpenAiSettings: () {},
                onOpenUpdates: () {},
                onOpenHelp: () {},
              ),
            ),
          ),
        );
        await tester.pumpAndSettle();

        expect(find.text('Personalidade e tema visual'), findsNothing);
        expect(find.textContaining('JARVIS'), findsNothing);
        expect(find.textContaining('VISÃO'), findsNothing);
        expect(find.byKey(const Key('settings_replay_synthesis_btn')), findsNothing);
        expect(find.byKey(const Key('settings_reset_synthesis_btn')), findsNothing);

        final cmdCtrl = TextEditingController();
        addTearDown(cmdCtrl.dispose);
        await tester.pumpWidget(
          MaterialApp(
            theme: ThemeData.dark(useMaterial3: true),
            home: FocusModeWorkspace(
              activePersona: AssistantPersona.ultron,
              unlockedPersonas: const [AssistantPersona.ultron],
              coreShaderProgram: null,
              fluidGridProgram: null,
              audioLevel: 0.1,
              sending: false,
              listeningVoice: false,
              isSpeaking: false,
              discreetState: const DiscreetModeState.initial(),
              gestureConfig: const GestureConfig(),
              executionRoute: const ExecutionRouteInfo(
                isLocalFastPath: true,
                providerLabel: 'LOCAL',
                latencyMs: 10,
              ),
              shockTrigger: 0,
              activeCardIndex: null,
              responses: const [],
              commandController: cmdCtrl,
              onClearPendingImage: () {},
              onPickImage: () {},
              onSubmitCommand: () {},
              onToggleMic: () {},
              onOpenDrawer: () {},
              onExitFocusMode: () {},
              onOpenCard: (_) {},
              onDismissCard: () {},
              onSelectPersona: (_) {},
              onOpenGestureConfig: () {},
              onToggleDiscreetMode: () {},
              onStopSpeaking: () {},
              deviceStatus: null,
              desktopStatus: const DesktopConnectionStatus(
                state: DesktopConnectionState.offline,
                detail: 'Offline',
              ),
              pcLanConfigured: false,
              onRefreshPhoneTelemetry: () {},
              onRefreshPcTelemetry: () {},
              onOpenDesktopPairing: () {},
              knowledgeGraph: KnowledgeGraphSnapshot.fromMarkdownFiles(const {}),
              onRefreshGraph: () {},
              onOpenVaultSettings: () {},
              shizukuAvailability: const ShizukuAvailability(
                kind: ShizukuStateKind.stopped,
                available: false,
                detail: 'Parado',
              ),
              onRefreshShizuku: () {},
              onRequestShizukuPermission: () {},
              onShizukuToggleWifi: (_) {},
              onShizukuToggleBluetooth: (_) {},
              onShizukuToggleRotationLock: (_) {},
              onShizukuMuteApp: (_, __) {},
              onShizukuForceStop: (_) {},
              upcomingEvents: const [],
              onMediaAction: (_) {},
              onAdjustVolume: (_) {},
              onSaveQuickNote: (_) {},
              onRefreshCalendar: () {},
              onNavigateMaps: (_) {},
            ),
          ),
        );
        await tester.pump(const Duration(milliseconds: 50));

        await tester.longPress(find.byKey(const Key('focus_core_orb_hit')));
        await tester.pump(const Duration(milliseconds: 120));
        expect(find.byKey(const Key('radial_persona_jarvis')), findsNothing);
        expect(find.byKey(const Key('radial_persona_visao')), findsNothing);
        expect(find.textContaining('JARVIS'), findsNothing);
        expect(find.textContaining('VISÃO'), findsNothing);
      },
    );

    testWidgets(
      'Nível 2 exibe seletor completo, Rever Síntese e botão de Reset em SettingsSection',
      (tester) async {
        var replayed = 0;
        var resetCount = 0;
        await tester.pumpWidget(
          MaterialApp(
            theme: ThemeData.dark(useMaterial3: true),
            home: Scaffold(
              body: SettingsSection(
                isAudioOn: true,
                nightFocusMode: false,
                dynamicIslandEnabled: false,
                focusModeEnabled: true,
                onToggleFocusMode: () {},
                quietHoursEnabled: false,
                quietStartHour: 22,
                quietEndHour: 7,
                onToggleQuietHours: () {},
                onCycleQuietHours: () {},
                selectedMicLabel: 'Microfone do celular',
                selectedVoiceProfile: VoiceProfile.grave,
                activePersona: AssistantPersona.visao,
                unlockedPersonas: AssistantPersona.all,
                onReplaySynthesis: () => replayed++,
                onResetSynthesis: () => resetCount++,
                speechStyle: SpeechStyle.direto,
                vadProfile: VadProfile.quiet,
                vadHangoverMs: 1200,
                vadNoiseFloorDb: -50,
                vadStartThresholdDb: -38,
                installedVersion: '1.7.4',
                hasUpdate: false,
                onToggleAudio: () {},
                onToggleNightFocus: () {},
                onToggleDynamicIsland: () {},
                onConfigureDynamicIsland: () {},
                onSelectPersona: (_) {},
                onSelectSpeechStyle: (_) {},
                onSelectVadProfile: (_) {},
                onSelectVadHangoverMs: (_) {},
                onOpenVoiceSelector: () {},
                onOpenWakeDiagnostics: () {},
                onOpenAiSettings: () {},
                onOpenUpdates: () {},
                onOpenHelp: () {},
              ),
            ),
          ),
        );
        await tester.pumpAndSettle();

        expect(find.text('Personalidade e tema visual'), findsOneWidget);
        expect(find.text('J.A.R.V.I.S.'), findsOneWidget);
        expect(find.text('V.I.S.Ã.O.'), findsOneWidget);

        final replayBtn = find.byKey(const Key('settings_replay_synthesis_btn'));
        expect(replayBtn, findsOneWidget);
        await tester.tap(replayBtn);
        expect(replayed, 1);

        final resetBtn = find.byKey(const Key('settings_reset_synthesis_btn'));
        expect(resetBtn, findsOneWidget);
        await tester.tap(resetBtn);
        expect(resetCount, 1);
      },
    );

    testWidgets(
      'FocusModeWorkspace usa legenda dinâmica, placeholder do perfil ativo e seletor discreto apenas após Nível 1',
      (tester) async {
        tester.view.physicalSize = const Size(360, 800);
        tester.view.devicePixelRatio = 1.0;
        addTearDown(() {
          tester.view.resetPhysicalSize();
          tester.view.resetDevicePixelRatio();
        });

        final cmdCtrl = TextEditingController();
        addTearDown(cmdCtrl.dispose);

        AssistantPersona? picked;
        Widget buildFocus({
          required AssistantPersona active,
          required List<AssistantPersona> unlocked,
          required bool isSpeaking,
        }) =>
            MaterialApp(
              theme: ThemeData.dark(useMaterial3: true),
              home: FocusModeWorkspace(
                activePersona: active,
                unlockedPersonas: unlocked,
                coreShaderProgram: null,
                fluidGridProgram: null,
                audioLevel: 0.25,
                sending: false,
                listeningVoice: false,
                isSpeaking: isSpeaking,
                discreetState: const DiscreetModeState.initial(),
                gestureConfig: const GestureConfig(),
                executionRoute: const ExecutionRouteInfo(
                  isLocalFastPath: true,
                  providerLabel: 'LOCAL',
                  latencyMs: 12,
                ),
                shockTrigger: 0,
                activeCardIndex: null,
                responses: const [],
                commandController: cmdCtrl,
                onClearPendingImage: () {},
                onPickImage: () {},
                onSubmitCommand: () {},
                onToggleMic: () {},
                onOpenDrawer: () {},
                onExitFocusMode: () {},
                onOpenCard: (_) {},
                onDismissCard: () {},
                onSelectPersona: (p) => picked = p,
                onOpenGestureConfig: () {},
                onToggleDiscreetMode: () {},
                onStopSpeaking: () {},
                deviceStatus: null,
                desktopStatus: const DesktopConnectionStatus(
                  state: DesktopConnectionState.offline,
                  detail: 'Offline',
                ),
                pcLanConfigured: false,
                onRefreshPhoneTelemetry: () {},
                onRefreshPcTelemetry: () {},
                onOpenDesktopPairing: () {},
                knowledgeGraph: KnowledgeGraphSnapshot.fromMarkdownFiles(const {}),
                onRefreshGraph: () {},
                onOpenVaultSettings: () {},
                shizukuAvailability: const ShizukuAvailability(
                  kind: ShizukuStateKind.stopped,
                  available: false,
                  detail: 'Parado',
                ),
                onRefreshShizuku: () {},
                onRequestShizukuPermission: () {},
                onShizukuToggleWifi: (_) {},
                onShizukuToggleBluetooth: (_) {},
                onShizukuToggleRotationLock: (_) {},
                onShizukuMuteApp: (_, __) {},
                onShizukuForceStop: (_) {},
                upcomingEvents: const [],
                onMediaAction: (_) {},
                onAdjustVolume: (_) {},
                onSaveQuickNote: (_) {},
                onRefreshCalendar: () {},
                onNavigateMaps: (_) {},
              ),
            );

        // Nível 0 (apenas U.L.T.R.O.N.): sem seletor discreto no dock
        await tester.pumpWidget(
          buildFocus(
            active: AssistantPersona.ultron,
            unlocked: const [AssistantPersona.ultron],
            isSpeaking: true,
          ),
        );
        await tester.pump(const Duration(milliseconds: 50));
        expect(find.text('U.L.T.R.O.N. ESTÁ RESPONDENDO.'), findsOneWidget);
        expect(
          find.text(AssistantPersona.ultron.inputPlaceholder),
          findsOneWidget,
        );
        expect(find.byKey(const Key('focus_dock_persona_ultron')), findsNothing);
        expect(find.byKey(const Key('focus_dock_persona_jarvis')), findsNothing);

        // Nível 1 com J.A.R.V.I.S. falando e seletor discreto ULTRON | JARVIS
        await tester.pumpWidget(
          buildFocus(
            active: AssistantPersona.jarvis,
            unlocked: const [AssistantPersona.ultron, AssistantPersona.jarvis],
            isSpeaking: true,
          ),
        );
        await tester.pump(const Duration(milliseconds: 50));
        expect(find.text('J.A.R.V.I.S. ESTÁ FALANDO.'), findsOneWidget);
        expect(
          find.text(AssistantPersona.jarvis.inputPlaceholder),
          findsOneWidget,
        );
        expect(find.byKey(const Key('focus_dock_persona_ultron')), findsOneWidget);
        expect(find.byKey(const Key('focus_dock_persona_jarvis')), findsOneWidget);
        expect(find.byKey(const Key('focus_dock_persona_visao')), findsNothing);

        await tester.tap(find.byKey(const Key('focus_dock_persona_ultron')));
        expect(picked, AssistantPersona.ultron);
      },
    );

    testWidgets(
      'Cinemáticas reais JarvisRebootOverlay (5.2s) e VisionFusionOverlay (8.0s) completam sem exceções',
      (tester) async {
        tester.view.physicalSize = const Size(360, 800);
        tester.view.devicePixelRatio = 1.0;
        addTearDown(() {
          tester.view.resetPhysicalSize();
          tester.view.resetDevicePixelRatio();
        });

        var jarvisDone = 0;
        await tester.pumpWidget(
          MaterialApp(
            home: JarvisRebootOverlay(onComplete: () => jarvisDone++),
          ),
        );
        await tester.pump(const Duration(milliseconds: 700)); // Fase 1
        expect(find.text('[NEXUS_BACKUP] Interceptando barramento...'), findsOneWidget);
        await tester.pump(const Duration(milliseconds: 1400)); // Fase 2 (2.1s)
        await tester.pump(const Duration(milliseconds: 1200)); // Fase 3 (3.3s)
        await tester.pump(const Duration(milliseconds: 1000)); // Fase 4 (4.3s)
        expect(find.text('[PROTOCOLO_JARVIS] Sistemas online.'), findsOneWidget);
        await tester.pump(const Duration(milliseconds: 1100)); // Completa 5.2s
        expect(jarvisDone, 1);
        expect(tester.takeException(), isNull);

        var fusionDone = 0;
        await tester.pumpWidget(
          MaterialApp(
            home: VisionFusionOverlay(onComplete: () => fusionDone++),
          ),
        );
        await tester.pump(const Duration(milliseconds: 900)); // Ato 1
        await tester.pump(const Duration(milliseconds: 2200)); // Ato 2 (3.1s)
        await tester.pump(const Duration(milliseconds: 1800)); // Ato 3 (4.9s)
        await tester.pump(const Duration(milliseconds: 1200)); // Ato 4 (6.1s)
        expect(
          find.textContaining('Eu sou a síntese. Eu sou o Visão.'),
          findsOneWidget,
        );
        await tester.pump(const Duration(milliseconds: 2200)); // Completa 8.0s
        expect(fusionDone, 1);
        expect(tester.takeException(), isNull);
      },
    );
  });
}
