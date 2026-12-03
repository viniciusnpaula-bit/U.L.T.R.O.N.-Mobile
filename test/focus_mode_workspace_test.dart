import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:ultron_mobile/models/assistant_persona.dart';
import 'package:ultron_mobile/models/execution_route_info.dart';
import 'package:ultron_mobile/services/desktop_pairing_service.dart';
import 'package:ultron_mobile/services/device_control_service.dart';
import 'package:ultron_mobile/services/discreet_mode_service.dart';
import 'package:ultron_mobile/services/gesture_config_service.dart';
import 'package:ultron_mobile/services/knowledge_graph_service.dart';
import 'package:ultron_mobile/services/shizuku_bridge_service.dart';
import 'package:ultron_mobile/ui/widgets/fluid_grid_backdrop.dart';
import 'package:ultron_mobile/ui/widgets/focus_directional_gestures.dart';
import 'package:ultron_mobile/ui/widgets/focus_mode_workspace.dart';
import 'package:ultron_mobile/ui/widgets/hybrid_telemetry_card.dart';
import 'package:ultron_mobile/ui/widgets/shizuku_system_card.dart';

void main() {
  testWidgets(
      'FocusModeWorkspace renders cleanly at 360x800, supports dock/swipe barge-in, pull-down, radial selector, keyboard physics and route badge',
      (tester) async {
    tester.view.physicalSize = const Size(360, 800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(() {
      tester.view.resetPhysicalSize();
      tester.view.resetDevicePixelRatio();
    });

    final cmdCtrl = TextEditingController();
    addTearDown(cmdCtrl.dispose);

    int? activeCardIndex;
    AssistantPersona persona = AssistantPersona.ultron;
    ExecutionRouteInfo route = const ExecutionRouteInfo(
      isLocalFastPath: true,
      providerLabel: 'LOCAL',
      latencyMs: 18,
    );
    var micToggled = 0;

    final graphSnap = KnowledgeGraphSnapshot.fromMarkdownFiles({
      'Memoria/Eletrica.md': '# Norma NBR 5410\nDimensionamento #eletrica [[Solar]]',
      'Memoria/Solar.md': '# Inversores\nSistema #fotovoltaico',
    });

    List<AssistantPersona> unlockedPersonas = const [
      AssistantPersona.ultron,
      AssistantPersona.jarvis,
    ];

    Widget buildApp({double viewInsetsBottom = 0}) {
      return MaterialApp(
        theme: ThemeData.dark(useMaterial3: true),
        home: MediaQuery(
          data: MediaQueryData(
            size: const Size(360, 800),
            viewInsets: EdgeInsets.only(bottom: viewInsetsBottom),
          ),
          child: StatefulBuilder(
            builder: (context, setState) {
              return FocusModeWorkspace(
                activePersona: persona,
                unlockedPersonas: unlockedPersonas,
                coreShaderProgram: null,
                fluidGridProgram: null,
                audioLevel: 0.2,
                sending: false,
                listeningVoice: false,
                isSpeaking: false,
                discreetState: const DiscreetModeState.initial(),
                gestureConfig: const GestureConfig(),
                executionRoute: route,
                shockTrigger: 0,
                activeCardIndex: activeCardIndex,
                responses: const [
                  FocusResponseEntry(
                    senderLabel: 'U.L.T.R.O.N.',
                    visualContent: 'Resposta completa para leitura confortável.',
                    spokenSummary: 'Resumo curto em voz.',
                    timestamp: '10:00',
                  ),
                ],
                commandController: cmdCtrl,
                onClearPendingImage: () {},
                onPickImage: () {},
                onSubmitCommand: () {},
                onToggleMic: () => micToggled++,
                onOpenDrawer: () {},
                onExitFocusMode: () {},
                onOpenCard: (idx) => setState(() => activeCardIndex = idx),
                onDismissCard: () => setState(() => activeCardIndex = null),
                onSelectPersona: (p) => setState(() => persona = p),
                onOpenGestureConfig: () {},
                onToggleDiscreetMode: () {},
                onStopSpeaking: () {},
                deviceStatus: const DeviceStatus(
                  batteryLevel: 84,
                  isCharging: true,
                  batteryTempC: 31.4,
                  torchOn: false,
                  volumePercent: 60,
                  ringerMode: 'NORMAL',
                  ramUsedMb: 4100,
                  ramTotalMb: 8192,
                  ramFreeMb: 4092,
                  deviceModel: 'Galaxy A34',
                  androidVersion: 'Android 15',
                  wifiConnected: true,
                  cellularConnected: true,
                  bluetoothEnabled: true,
                ),
                desktopStatus: const DesktopConnectionStatus(
                  state: DesktopConnectionState.offline,
                  detail: 'PC offline no momento.',
                ),
                pcLanConfigured: false,
                onRefreshPhoneTelemetry: () {},
                onRefreshPcTelemetry: () {},
                onOpenDesktopPairing: () {},
                knowledgeGraph: graphSnap,
                focusedNodeQuery: 'NBR 5410',
                onRefreshGraph: () {},
                onOpenVaultSettings: () {},
                shizukuAvailability: const ShizukuAvailability(
                  kind: ShizukuStateKind.stopped,
                  available: false,
                  detail: 'Serviço Shizuku parado.',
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
              );
            },
          ),
        ),
      );
    }

    await tester.pumpWidget(buildApp());
    await tester.pump(const Duration(milliseconds: 50));

    expect(tester.takeException(), isNull);
    expect(find.byKey(const Key('focus_mode_workspace')), findsOneWidget);
    expect(find.byKey(const Key('focus_fluid_grid')), findsOneWidget);
    expect(find.byKey(const Key('focus_bottom_dock')), findsOneWidget);
    expect(find.textContaining('LOCAL // FAST-PATH'), findsOneWidget);

    // 1. Short tap on CoreOrb triggers default toggleVoice gesture
    await tester.tap(find.byKey(const Key('focus_core_orb_hit')));
    await tester.pump(const Duration(milliseconds: 40));
    expect(micToggled, 1);

    // 2. Long press on CoreOrb opens unlocked persona radial selector & selects JARVIS
    await tester.longPress(find.byKey(const Key('focus_core_orb_hit')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 120));
    expect(find.byKey(const Key('radial_persona_jarvis')), findsOneWidget);
    expect(find.byKey(const Key('radial_persona_ultron')), findsOneWidget);
    expect(find.byKey(const Key('radial_persona_visao')), findsNothing);
    await tester.tap(find.byKey(const Key('radial_persona_jarvis')));
    await tester.pump(const Duration(milliseconds: 50));
    expect(persona, AssistantPersona.jarvis);

    // 3. Dock button opens Telemetry card -> merges core into Smart Island
    await tester.tap(find.byKey(const Key('dock_btn_telemetry')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 500));
    expect(find.byType(HybridTelemetryCard), findsOneWidget);
    expect(find.text('84% ⚡'), findsOneWidget);

    // Switch Local Phone <-> PC Desktop tab
    await tester.tap(find.byKey(const Key('telemetry_tab_pc')));
    await tester.pump(const Duration(milliseconds: 40));
    expect(find.text('PC NÃO PAREADO'), findsOneWidget);

    // 4. Swipe horizontally in PageView to Knowledge Graph card
    await tester.drag(
      find.byKey(const Key('focus_central_pageview')),
      const Offset(-340, 0),
    );
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 450));
    expect(find.byKey(const Key('knowledge_graph_canvas')), findsOneWidget);
    expect(find.byKey(const Key('knowledge_graph_inspector')), findsOneWidget);

    // 5. Swipe to Shizuku panel and confirm fail-closed disabled state
    await tester.drag(
      find.byKey(const Key('focus_central_pageview')),
      const Offset(-340, 0),
    );
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 450));
    expect(find.byType(ShizukuSystemCard), findsOneWidget);
    expect(find.byKey(const Key('shizuku_request_perm_btn')), findsOneWidget);

    // 6. Pull-down gesture dismisses Central Stage card back to rest state
    await tester.drag(
      find.byKey(const Key('focus_card_pull_handle')),
      const Offset(0, 140),
    );
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 480));
    expect(find.byKey(const Key('focus_central_stage')), findsNothing);

    // 7. Keyboard open moves CoreOrb cleanly without overflow
    route = const ExecutionRouteInfo(
      isLocalFastPath: false,
      providerLabel: 'Groq Llama 70B',
      latencyMs: 410,
      didFailover: true,
    );
    await tester.pumpWidget(buildApp(viewInsetsBottom: 280));
    await tester.pump(const Duration(milliseconds: 500));
    expect(tester.takeException(), isNull);
    expect(find.textContaining('CLOUD // GROQ LLAMA 70B'), findsOneWidget);
  });

  testWidgets('FluidGridBackdrop freezes Ticker when paused and resumes cleanly',
      (tester) async {
    final states = <bool>[];
    await tester.pumpWidget(
      MaterialApp(
        home: FluidGridBackdrop(
          program: null,
          accentColor: const Color(0xFFF10D28),
          onTickerStateChanged: states.add,
        ),
      ),
    );
    expect(states.last, isTrue);

    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.paused);
    await tester.pump();
    expect(states.last, isFalse);

    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
    await tester.pump();
    expect(states.last, isTrue);
    expect(tester.takeException(), isNull);
  });

  testWidgets(
      'FocusModeWorkspace separates 180ms-held vertical volume drag from quick pull-down, supports 4-dir gestures & Contract 4 Vault trigger',
      (tester) async {
    tester.view.physicalSize = const Size(360, 800);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(() {
      tester.view.resetPhysicalSize();
      tester.view.resetDevicePixelRatio();
    });

    final cmdCtrl = TextEditingController();
    addTearDown(cmdCtrl.dispose);

    final volumeCalls = <String>[];
    int? openedCard;
    var vaultTapped = 0;

    await tester.pumpWidget(
      MaterialApp(
        theme: ThemeData.dark(useMaterial3: true),
        home: StatefulBuilder(
          builder: (context, setState) => FocusModeWorkspace(
            activePersona: AssistantPersona.jarvis,
            coreShaderProgram: null,
            fluidGridProgram: null,
            audioLevel: 0.0,
            sending: false,
            listeningVoice: false,
            isSpeaking: false,
            discreetState: const DiscreetModeState.initial(),
            gestureConfig: const GestureConfig(),
            directionalGestureConfig: const FocusDirectionalGestureConfig(
              left: FocusDirectionalAction.openTelemetryCard,
              right: FocusDirectionalAction.openKnowledgeGraph,
              up: FocusDirectionalAction.focusCommandInput,
              down: FocusDirectionalAction.dismissCard,
            ),
            executionRoute: const ExecutionRouteInfo.idle(),
            shockTrigger: 0,
            activeCardIndex: openedCard,
            responses: const [],
            commandController: cmdCtrl,
            onClearPendingImage: () {},
            onPickImage: () {},
            onSubmitCommand: () {},
            onToggleMic: () {},
            onOpenDrawer: () {},
            onExitFocusMode: () {},
            onOpenCard: (i) => setState(() => openedCard = i),
            onDismissCard: () => setState(() => openedCard = null),
            onSelectPersona: (_) {},
            onOpenGestureConfig: () {},
            onToggleDiscreetMode: () {},
            onStopSpeaking: () {},
            deviceStatus: null,
            desktopStatus: const DesktopConnectionStatus(
              state: DesktopConnectionState.offline,
              detail: 'offline',
            ),
            pcLanConfigured: false,
            onRefreshPhoneTelemetry: () {},
            onRefreshPcTelemetry: () {},
            onOpenDesktopPairing: () {},
            knowledgeGraph: const KnowledgeGraphSnapshot.empty(),
            onRefreshGraph: () {},
            onOpenVaultSettings: () {},
            shizukuAvailability: const ShizukuAvailability.unavailable(),
            onRefreshShizuku: () {},
            onRequestShizukuPermission: () {},
            onShizukuToggleWifi: (_) {},
            onShizukuToggleBluetooth: (_) {},
            onShizukuToggleRotationLock: (_) {},
            onShizukuMuteApp: (_, __) {},
            onShizukuForceStop: (_) {},
            upcomingEvents: const [],
            onMediaAction: (_) {},
            onAdjustVolume: volumeCalls.add,
            onSaveQuickNote: (_) {},
            onRefreshCalendar: () {},
            onNavigateMaps: (_) {},
            onOpenVault: () => vaultTapped++,
          ),
        ),
      ),
    );
    await tester.pump(const Duration(milliseconds: 30));

    // 1. Hold >= 180ms on CoreOrb then drag upward -> adjusts volume 'up'
    final orbCenter = tester.getCenter(find.byKey(const Key('focus_core_orb_hit')));
    final gesture = await tester.startGesture(orbCenter);
    await tester.pump(const Duration(milliseconds: 210));
    await gesture.moveBy(const Offset(0, -40));
    await tester.pump(const Duration(milliseconds: 20));
    await gesture.up();
    await tester.pump(const Duration(milliseconds: 30));
    expect(volumeCalls, contains('up'));

    // 2. Quick horizontal swipe left (<180ms) opens Telemetry card (4-dir gesture)
    await tester.fling(
      find.byKey(const Key('focus_core_orb_hit')),
      const Offset(-180, 0),
      900,
    );
    await tester.pump(const Duration(milliseconds: 400));
    expect(openedCard, 1);

    // 3. Discrete Vault secret button fires onOpenVault
    await tester.tap(find.byKey(const Key('focus_vault_secret_btn')));
    await tester.pump();
    expect(vaultTapped, 1);

    // 4. VaultLauncherBridge sends ONLY Contract 4 extras
    const ch = MethodChannel('com.viniciusnpaula.ultron_mobile/vault_bridge_test');
    final recorded = <MethodCall>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(ch, (call) async {
      recorded.add(call);
      return true;
    });
    final launched = await VaultLauncherBridge.openVault(
      activePersona: AssistantPersona.visao,
      discreetMode: true,
      channelOverride: ch,
    );
    expect(launched, isTrue);
    expect(recorded.single.method, 'openVaultPlugin');
    expect(recorded.single.arguments, {
      'primaryHex': '#F5A623',
      'sfxBank': 'visao_mind_harmonic',
      'discreetMode': true,
    });
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(ch, null);
  });
}
