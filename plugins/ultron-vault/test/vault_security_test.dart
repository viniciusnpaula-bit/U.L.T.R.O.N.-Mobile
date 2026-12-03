import 'dart:io';
import 'dart:typed_data';
import 'package:flutter_test/flutter_test.dart';
import 'package:ultron_vault/models/vault_models.dart';
import 'package:ultron_vault/services/in_memory_vault_driver.dart';
import 'package:ultron_vault/services/vault_controller.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  group('Air-gapped Contract 4 & Contract 2 static invariants', () {
    test('manifests have zero network, wifi, or bluetooth permissions and disallow backup', () {
      final manifests = [
        File('android/app/src/main/AndroidManifest.xml'),
        File('android/app/src/debug/AndroidManifest.xml'),
        File('android/app/src/profile/AndroidManifest.xml'),
      ];

      for (final file in manifests) {
        expect(file.existsSync(), isTrue, reason: 'Missing ${file.path}');
        final xml = file.readAsStringSync();
        expect(xml.contains('android.permission.INTERNET'), isFalse);
        expect(xml.contains('ACCESS_NETWORK_STATE'), isFalse);
        expect(xml.contains('ACCESS_WIFI_STATE'), isFalse);
        expect(xml.contains('BLUETOOTH'), isFalse);
        expect(xml.contains('NEARBY_WIFI_DEVICES'), isFalse);
      }

      final mainXml = manifests.first.readAsStringSync();
      expect(mainXml, contains('android:allowBackup="false"'));
      expect(mainXml, contains('com.viniciusnpaula.ultron_vault.ACTION_OPEN_VAULT'));
      expect(mainXml, contains('com.viniciusnpaula.ultron_mobile'));
      expect(mainXml, contains('CamouflageCalculatorLauncherAlias'));
    });

    test('pubspec has zero network/speech dependencies and Kotlin uses FLAG_SECURE & SQLCipher', () {
      final pubspec = File('pubspec.yaml').readAsStringSync();
      expect(pubspec.contains('http:'), isFalse);
      expect(pubspec.contains('web_socket'), isFalse);
      expect(pubspec.contains('speech_to_text'), isFalse);

      final mainActivity = File(
        'android/app/src/main/kotlin/com/viniciusnpaula/ultron_vault/MainActivity.kt',
      ).readAsStringSync();
      expect(mainActivity, contains('FLAG_SECURE'));
      expect(mainActivity.contains('SpeechRecognizer'), isFalse);

      final dbManager = File(
        'android/app/src/main/kotlin/com/viniciusnpaula/ultron_vault/VaultDatabaseManager.kt',
      ).readAsStringSync();
      expect(dbManager, contains('net.zetetic.database.sqlcipher.SQLiteDatabase'));
      expect(dbManager, contains('PRAGMA cipher_memory_security = ON;'));
    });

    test('res/raw WAV assets conform to 24kHz 16-bit PCM Mono RIFF/WAV', () {
      const files = [
        'android/app/src/main/res/raw/sfx_vault_unlock.wav',
        'android/app/src/main/res/raw/sfx_vault_lock.wav',
        'android/app/src/main/res/raw/sfx_clipboard_secure_copy.wav',
      ];
      for (final path in files) {
        final f = File(path);
        expect(f.existsSync(), isTrue, reason: 'Missing $path');
        final bytes = f.readAsBytesSync();
        expect(bytes.length, greaterThan(44));
        final bd = ByteData.sublistView(bytes);
        expect(String.fromCharCodes(bytes.sublist(0, 4)), 'RIFF');
        expect(String.fromCharCodes(bytes.sublist(8, 12)), 'WAVE');
        expect(bd.getInt16(20, Endian.little), 1); // PCM
        expect(bd.getInt16(22, Endian.little), 1); // Mono
        expect(bd.getInt32(24, Endian.little), 24000); // 24 kHz
        expect(bd.getInt16(34, Endian.little), 16); // 16-bit
      }
    });
  });

  group('3-Core Canon Palette', () {
    test('resolves exact primaryHex accents and rejects unknown hex safely', () {
      expect(VaultThemeTokens.paletteForHex('#D92332').coreId, 'ultron');
      expect(VaultThemeTokens.paletteForHex('#3E8FBF').coreId, 'jarvis');
      expect(VaultThemeTokens.paletteForHex('#F5A623').coreId, 'visao');
      expect(VaultThemeTokens.paletteForHex('#123456').coreId, 'ultron');
    });
  });

  group('VaultController Security Controls', () {
    test('isolates Primary and Duress compartments completely', () async {
      final driver = InMemoryVaultDriver();
      final controller = VaultController(driver: driver);
      await controller.initialize();

      await controller.completeInitialSetup(
        primaryPin: '1234',
        duressPin: '9999',
        biometricEnabled: false,
        camouflageEnabled: false,
      );

      await controller.saveDossier(
        const DossierEntry(
          id: '',
          title: 'Segredo Real',
          body: 'Somente sessão primária',
          checklist: <ChecklistItem>[],
          attachmentIds: <String>[],
          updatedAtMs: 0,
        ),
      );
      await controller.saveCredential(
        const CredentialEntry(
          id: '',
          label: 'Chave Mestre',
          service: 'Servidor Local',
          username: 'admin',
          secret: 'ULTRA-SECRET-KEY',
          notes: '',
          updatedAtMs: 0,
        ),
      );
      expect(controller.dossiers.length, 1);
      expect(controller.credentials.length, 1);

      // Lock and unlock with Duress PIN.
      await controller.lockImmediately();
      expect(controller.isUnlocked, isFalse);

      final duressOk = await controller.submitPin('9999');
      expect(duressOk, isTrue);
      expect(controller.isDuressSession, isTrue);
      expect(controller.credentials, isEmpty);
      expect(controller.dossiers.any((d) => d.title == 'Segredo Real'), isFalse);
      expect(controller.dossiers.any((d) => d.title == 'Lista de Mercado'), isTrue);

      // Re-lock and unlock with Primary PIN restores real entries.
      await controller.lockImmediately();
      final primaryOk = await controller.submitPin('1234');
      expect(primaryOk, isTrue);
      expect(controller.isDuressSession, isFalse);
      expect(controller.dossiers.any((d) => d.title == 'Segredo Real'), isTrue);
      expect(controller.credentials.first.secret, 'ULTRA-SECRET-KEY');

      driver.disposeTimers();
      controller.dispose();
    });

    test('wipes RAM buffers and locks immediately on pause', () async {
      final driver = InMemoryVaultDriver();
      final controller = VaultController(driver: driver);
      await controller.initialize();

      await controller.completeInitialSetup(
        primaryPin: '4321',
        biometricEnabled: false,
        camouflageEnabled: false,
      );

      final doc = await controller.importPrivateDocument();
      expect(doc, isNotNull);
      final decrypted = await controller.readDecryptedDocumentBytes(doc!.id);
      expect(decrypted, isNotNull);
      expect(decrypted!.any((b) => b != 0), isTrue);

      await controller.lockImmediately();

      expect(controller.isUnlocked, isFalse);
      expect(controller.compartment, VaultCompartment.locked);
      expect(controller.dossiers, isEmpty);
      expect(controller.documents, isEmpty);
      expect(decrypted.every((b) => b == 0), isTrue);
      expect(driver.ramWipeCount, greaterThanOrEqualTo(1));
      expect(driver.playedSfx, contains(VaultSfxEvent.vaultLock));

      driver.disposeTimers();
      controller.dispose();
    });

    test('suppresses all SFX when discreetMode is true and wipes clipboard after delay', () async {
      final driver = InMemoryVaultDriver(
        launchConfig: const VaultLaunchConfig(
          launchedFromCore: true,
          intentTrusted: true,
          primaryHex: '#3E8FBF',
          sfxBank: 'jarvis_cobalt_chime',
          discreetMode: true,
        ),
        clipboardClearDelay: const Duration(milliseconds: 80),
      );
      final controller = VaultController(driver: driver);
      await controller.initialize();

      await controller.completeInitialSetup(
        primaryPin: '2580',
        biometricEnabled: false,
        camouflageEnabled: false,
      );

      const cred = CredentialEntry(
        id: 'c1',
        label: 'SSH',
        service: 'LAN',
        username: 'root',
        secret: 'S3CR3T!',
        notes: '',
        updatedAtMs: 1,
      );
      await controller.copyCredentialSecret(cred);
      expect(driver.clipboardText, 'S3CR3T!');
      expect(driver.clipboardMarkedSensitive, isTrue);
      expect(driver.playedSfx, isEmpty); // discreetMode suppressed all SFX

      await Future<void>.delayed(const Duration(milliseconds: 140));
      expect(driver.clipboardText, isNull);
      expect(driver.clipboardWipeCount, 1);

      driver.disposeTimers();
      controller.dispose();
    });
  });
}
