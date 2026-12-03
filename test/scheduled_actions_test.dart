import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:sqflite_common_ffi/sqflite_ffi.dart';
import 'package:ultron_mobile/core/security/auth_gate.dart';
import 'package:ultron_mobile/services/audit_log_service.dart';
import 'package:ultron_mobile/services/device_control_service.dart';
import 'package:ultron_mobile/services/workflow_scheduler_service.dart';
import 'package:ultron_mobile/ui/theme/ultron_theme.dart';
import 'package:ultron_mobile/ui/widgets/scheduled_actions_panel.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.viniciusnpaula.ultron_mobile/device');

  test('schedules natural action ("às 14 horas desligue o bluetooth") without immediate execution',
      () async {
    final calls = <MethodCall>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      calls.add(call);
      if (call.method == 'isAccessibilityAutomationEnabled') return true;
      if (call.method == 'canScheduleExactAlarms') return true;
      return true;
    });
    addTearDown(() {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, null);
    });

    sqfliteFfiInit();
    final wfDb = await databaseFactoryFfi.openDatabase(
      inMemoryDatabasePath,
      options: OpenDatabaseOptions(version: 1, singleInstance: false),
    );
    final scheduler = await WorkflowSchedulerService.open(
      database: wfDb,
      channel: channel,
    );
    addTearDown(scheduler.close);

    final auditDb = await databaseFactoryFfi.openDatabase(
      inMemoryDatabasePath,
      options: OpenDatabaseOptions(version: 1, singleInstance: false),
    );
    final audit = await AuditLogService.open(database: auditDb);
    addTearDown(audit.close);

    final gate = AuthGate();
    await gate.authenticatePin('1234', (_) async => true);

    final service = DeviceControlService(
      channel: channel,
      authGate: gate,
      workflowSchedulerProvider: () async => scheduler,
      auditLogProvider: () async => audit,
    );

    final btSched = await service
        .tryExecuteNaturalCommand('às 14 horas desligue o bluetooth');
    expect(btSched, isNotNull);
    expect(btSched!.handled, isTrue);
    expect(btSched.message, contains('Ação agendada'));
    expect(btSched.message, contains('Desligar Bluetooth'));
    expect(calls.any((c) => c.method == 'scheduleWorkflowAlarm'), isTrue);
    expect(calls.any((c) => c.method == 'setBluetooth'), isFalse);

    final flows = await scheduler.listFlows();
    expect(flows.length, 1);
    expect(flows.single.stepsPayload, '[ACTION:BLUETOOTH_OFF]');

    // Scheduled torch command must schedule, NOT toggle torch immediately!
    calls.clear();
    final torchSched =
        await service.tryExecuteNaturalCommand('às 14 horas desliga a lanterna');
    expect(torchSched?.handled, isTrue);
    expect(calls.any((c) => c.method == 'scheduleWorkflowAlarm'), isTrue);
    expect(calls.any((c) => c.method == 'setTorch'), isFalse);
  });

  test('reports Bluetooth toggle honestly for confirmed and needs_user_action responses',
      () async {
    var mockMode = 'confirmed';
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'setBluetooth') {
        if (mockMode == 'confirmed') {
          return {
            'status': 'confirmed',
            'confirmed': true,
            'currentEnabled': false,
            'method': 'accessibility',
            'detail': 'Bluetooth desligado automaticamente via Acessibilidade.',
          };
        }
        return {
          'status': 'needs_user_action',
          'confirmed': false,
          'currentEnabled': true,
          'method': 'settings_fallback',
          'detail':
              'O Android 13+ bloqueia apps de alterar o Bluetooth diretamente. Abri as configurações.',
        };
      }
      return true;
    });
    addTearDown(() {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, null);
    });

    final service = DeviceControlService(channel: channel);

    final okRes = await service.tryExecuteNaturalCommand('desligar bluetooth');
    expect(okRes?.handled, isTrue);
    expect(okRes!.message, startsWith('🦷'));

    mockMode = 'needs_user_action';
    final fallbackRes =
        await service.tryExecuteNaturalCommand('desligar bluetooth');
    expect(fallbackRes?.handled, isTrue);
    expect(fallbackRes!.message, startsWith('⚠️'));
    expect(fallbackRes.message, contains('Android 13+'));
  });

  testWidgets('ScheduledActionsPanel renders flows, toggles enabled, and opens create sheet',
      (tester) async {
    var enabledState = true;
    final sampleFlows = [
      WorkflowDefinition(
        id: 1,
        name: 'desligar_bluetooth_14h00',
        stepsPayload: '[ACTION:BLUETOOTH_OFF]',
        scheduleSpec: '14:00',
        nextRunMs: DateTime(2026, 11, 29, 14, 0).millisecondsSinceEpoch,
        enabled: true,
        lastStatus: 'IDLE',
      ),
    ];

    await tester.pumpWidget(
      MaterialApp(
        theme: UltronTheme.dark(),
        home: Scaffold(
          body: SingleChildScrollView(
            child: ScheduledActionsPanel(
              onLoadWorkflows: () async => [
                WorkflowDefinition(
                  id: sampleFlows.first.id,
                  name: sampleFlows.first.name,
                  stepsPayload: sampleFlows.first.stepsPayload,
                  scheduleSpec: sampleFlows.first.scheduleSpec,
                  nextRunMs: sampleFlows.first.nextRunMs,
                  enabled: enabledState,
                  lastStatus: sampleFlows.first.lastStatus,
                ),
              ],
              onCreateWorkflow: ({
                required String name,
                required String stepsPayload,
                required String scheduleSpec,
              }) async {},
              onToggleEnabled: (_, enabled) async {
                enabledState = enabled;
              },
              onDeleteWorkflow: (_) async {},
              onRunWorkflowNow: (_) async {},
              onCheckExactAlarms: () async => true,
              onCheckAccessibility: () async => false,
            ),
          ),
        ),
      ),
    );
    await tester.pumpAndSettle();

    expect(find.text('🦷 Desligar Bluetooth'), findsOneWidget);
    expect(find.text('Horário exato ativo'), findsOneWidget);
    expect(find.text('Ativar Acessibilidade (BT Android 13+)'), findsOneWidget);

    await tester.tap(find.byType(Switch));
    await tester.pumpAndSettle();
    expect(enabledState, isFalse);

    await tester.tap(find.text('Agendar'));
    await tester.pumpAndSettle();
    expect(find.text('Agendar nova ação'), findsOneWidget);
    expect(find.text('Salvar agendamento'), findsOneWidget);
  });
}
