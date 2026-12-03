import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:ultron_vault/main.dart';
import 'package:ultron_vault/models/vault_models.dart';
import 'package:ultron_vault/services/in_memory_vault_driver.dart';

void main() {
  testWidgets(
    'Setup, Camouflage Calculator unlock, 4 Compartments, and Instant Lock flow',
    (tester) async {
      tester.view.physicalSize = const Size(1080, 2400);
      tester.view.devicePixelRatio = 2.0;
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);

      final driver = InMemoryVaultDriver(
        launchConfig: const VaultLaunchConfig(
          launchedFromCore: true,
          intentTrusted: true,
          primaryHex: '#F5A623',
          sfxBank: 'visao_mind_harmonic',
          discreetMode: false,
        ),
      );

      await tester.pumpWidget(UltronVaultApp(driver: driver));
      await tester.pump(const Duration(milliseconds: 100));
      await tester.pump(const Duration(milliseconds: 100));

      // 1. Initial Setup flow with Primary PIN, Duress PIN, and Camouflage Mode.
      await tester.enterText(find.byKey(const Key('setup_primary_pin')), '1357');
      await tester.enterText(find.byKey(const Key('setup_duress_pin')), '2468');
      await tester.tap(find.byKey(const Key('setup_camouflage_switch')));
      await tester.pump(const Duration(milliseconds: 100));
      await tester.ensureVisible(find.byKey(const Key('setup_confirm_btn')));
      await tester.pump(const Duration(milliseconds: 100));
      await tester.tap(find.byKey(const Key('setup_confirm_btn')));
      await tester.pump(const Duration(milliseconds: 250));
      await tester.pumpAndSettle();

      // Now unlocked in Compartment 1: Dossiês.
      expect(find.text('Dossiês'), findsWidgets);

      // Add a Dossier with a checklist item.
      await tester.tap(find.byKey(const Key('add_dossier_fab')));
      await tester.pumpAndSettle();
      await tester.enterText(find.byKey(const Key('dossier_title_input')), 'Plano Alfa');
      await tester.enterText(find.byKey(const Key('dossier_body_input')), 'Notas offline.');
      await tester.enterText(find.byKey(const Key('dossier_check_input')), 'Verificar chaves');
      await tester.tap(find.byKey(const Key('dossier_add_check_btn')));
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(const Key('dossier_save_btn')));
      await tester.pumpAndSettle();

      expect(find.text('Plano Alfa'), findsOneWidget);
      expect(find.text('Verificar chaves'), findsOneWidget);

      // 2. Switch to Chaves e Credenciais compartment.
      await tester.tap(find.text('Chaves'));
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(const Key('add_credential_fab')));
      await tester.pumpAndSettle();
      await tester.enterText(find.byKey(const Key('cred_label_input')), 'Cofre Principal');
      await tester.enterText(find.byKey(const Key('cred_secret_input')), 'MY-SECRET-99');
      await tester.tap(find.byKey(const Key('cred_save_btn')));
      await tester.pumpAndSettle();

      expect(find.text('Cofre Principal'), findsOneWidget);
      // Secret is masked by default.
      expect(find.text('MY-SECRET-99'), findsNothing);
      expect(find.text('••••••••••••••••'), findsOneWidget);

      // 1-tap copy activates 30s countdown banner & copies sensitive secret.
      final copyBtn = find.text('Copiar').first;
      await tester.tap(copyBtn);
      await tester.pump();
      expect(driver.clipboardText, 'MY-SECRET-99');
      expect(driver.clipboardMarkedSensitive, isTrue);
      expect(find.byKey(const Key('clipboard_countdown_banner')), findsOneWidget);

      // Manual clear immediately wipes clipboard.
      await tester.tap(find.byKey(const Key('clear_clipboard_now_btn')));
      await tester.pump();
      expect(driver.clipboardText, isNull);

      // 3. Switch to Documentos e Mídia and import offline media.
      await tester.tap(find.text('Mídia'));
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(const Key('import_media_fab')));
      await tester.pumpAndSettle();
      expect(find.textContaining('documento_'), findsOneWidget);

      // 4. Switch to Espaços Customizáveis and create a geometric monogram space.
      await tester.tap(find.text('Espaços'));
      await tester.pumpAndSettle();
      await tester.tap(find.byKey(const Key('add_space_fab')));
      await tester.pumpAndSettle();
      await tester.enterText(find.byKey(const Key('space_name_input')), 'Operação Zero');
      await tester.enterText(find.byKey(const Key('space_code_input')), 'OPZ');
      await tester.tap(find.byKey(const Key('space_save_btn')));
      await tester.pumpAndSettle();
      expect(find.text('Operação Zero'), findsOneWidget);
      expect(find.text('OPZ'), findsOneWidget);

      // 5. Instant Lock via Lock Button -> exits & falls back to Camouflage Calculator.
      await tester.tap(find.byKey(const Key('lock_now_btn')));
      await tester.pump(const Duration(milliseconds: 300));
      await tester.pumpAndSettle();
      expect(driver.exitedToCore, isTrue);
      expect(find.text('Calculadora'), findsOneWidget);

      // Verify Camouflage Calculator computes normal arithmetic cleanly.
      await tester.tap(find.byKey(const Key('calc_btn_7')));
      await tester.tap(find.byKey(const Key('calc_btn_+')));
      await tester.tap(find.byKey(const Key('calc_btn_5')));
      await tester.tap(find.byKey(const Key('calc_btn_=')));
      await tester.pump();
      expect(find.text('12'), findsOneWidget);

      // Enter secret code 133700 + '=' to reveal real Vault Lock screen.
      for (final d in ['1', '3', '3', '7', '0', '0', '=']) {
        await tester.tap(find.byKey(Key('calc_btn_$d')));
      }
      await tester.pump(const Duration(milliseconds: 200));
      expect(find.text('COFRE TÁTICO'), findsOneWidget);

      // Unlock with Duress PIN 2468 -> opens clean decoy compartment without real secrets.
      for (final d in ['2', '4', '6', '8']) {
        await tester.tap(find.byKey(Key('pin_key_$d')));
      }
      await tester.pump();
      await tester.tap(find.byKey(const Key('pin_key_submit')));
      await tester.pumpAndSettle();
      expect(find.text('Lista de Mercado'), findsOneWidget);
      expect(find.text('Plano Alfa'), findsNothing);

      // Pull-down gesture on pull_to_lock_strip triggers Instant Lock.
      await tester.drag(
        find.byKey(const Key('pull_to_lock_strip')),
        const Offset(0, 90),
      );
      await tester.pump(const Duration(milliseconds: 300));
      await tester.pumpAndSettle();
      expect(find.text('Calculadora'), findsOneWidget);

      driver.disposeTimers();
    },
  );
}
