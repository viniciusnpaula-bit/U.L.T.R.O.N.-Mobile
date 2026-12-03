import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:ultron_mobile/services/device_control_service.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  test('DeviceControlService gerencia Modo Banco e comandos naturais',
      () async {
    const channel = MethodChannel('com.viniciusnpaula.ultron_mobile/bank_safe');
    final calls = <MethodCall>[];
    var active = false;
    var companionEnabled = true;

    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      calls.add(call);
      if (call.method == 'setBankSafeMode') {
        active = (call.arguments as Map)['enabled'] == true;
      }
      if (call.method == 'disableCoreAccessibility') {
        return true;
      }
      return {
        'active': active,
        'coreAccessibilityEnabled': false,
        'companionAccessibilityEnabled': companionEnabled,
        'floatingOrbActive': !active,
        'dynamicIslandActive': !active,
      };
    });

    final service = DeviceControlService(channel: channel);

    final st0 = await service.getBankSafeStatus();
    expect(st0['active'], isFalse);
    expect(st0['companionAccessibilityEnabled'], isTrue);

    expect(await service.disableCoreAccessibility(), isTrue);

    final activateRes =
        await service.tryExecuteNaturalCommand('ativar modo banco');
    expect(activateRes, isNotNull);
    expect(activateRes!.handled, isTrue);
    expect(activateRes.message, contains('Modo Banco ativado'));
    expect(activateRes.message, contains('ULTRON Dynamic islands'));
    expect(active, isTrue);

    companionEnabled = false;
    final deactivateRes =
        await service.tryExecuteNaturalCommand('sair do modo banco');
    expect(deactivateRes, isNotNull);
    expect(deactivateRes!.handled, isTrue);
    expect(deactivateRes.message, contains('Modo Banco desativado'));
    expect(active, isFalse);

    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });
}
