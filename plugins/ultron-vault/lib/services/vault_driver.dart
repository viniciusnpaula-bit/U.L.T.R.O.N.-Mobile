import 'package:flutter/services.dart';
import '../models/vault_models.dart';

class PinVerificationResult {
  const PinVerificationResult({
    required this.compartment,
    this.retryAfterMs = 0,
  });

  final VaultCompartment compartment;
  final int retryAfterMs;

  bool get isUnlocked => compartment != VaultCompartment.locked;
  bool get isLockedOut => retryAfterMs > 0 && !isUnlocked;
}

typedef VaultVoidCallback = void Function();
typedef LaunchConfigCallback = void Function(VaultLaunchConfig config);

/// Abstraction over the Android Kotlin SQLCipher + Keystore + SoundPool + Clipboard bridge.
abstract class VaultDriver {
  void setCallbacks({
    VaultVoidCallback? onVaultLocked,
    VaultVoidCallback? onClipboardWiped,
    LaunchConfigCallback? onLaunchConfigUpdated,
  });

  Future<VaultLaunchConfig> getLaunchConfig();
  Future<VaultBootState> getBootState();
  Future<VaultBootState> setupPins({
    required String primaryPin,
    String? duressPin,
    required bool biometricEnabled,
    required bool camouflageEnabled,
    String? camouflageCode,
  });

  Future<PinVerificationResult> verifyPin(String pin);
  Future<bool> canUseBiometric();
  Future<bool> authenticateBiometric();
  Future<void> updateSecuritySettings({
    bool? biometricEnabled,
    bool? camouflageEnabled,
    String? camouflageCode,
  });

  Future<int> lockAndWipe({bool exitToCore = false});
  Future<int> copySecure(String secret);
  Future<void> wipeClipboardNow();
  Future<bool> playSfx(VaultSfxEvent event);

  Future<List<DossierEntry>> listDossiers();
  Future<DossierEntry> upsertDossier(DossierEntry entry);
  Future<void> deleteDossier(String id);

  Future<List<CredentialEntry>> listCredentials();
  Future<CredentialEntry> upsertCredential(CredentialEntry entry);
  Future<void> deleteCredential(String id);

  Future<List<DocumentEntry>> listDocuments();
  Future<DocumentEntry?> pickAndImportMedia({String? spaceId});
  Future<Uint8List?> readDocumentBytes(String id, {int pageIndex = 0});
  Future<void> deleteDocument(String id);

  Future<List<CustomSpaceEntry>> listCustomSpaces();
  Future<CustomSpaceEntry> upsertCustomSpace(CustomSpaceEntry entry);
  Future<void> deleteCustomSpace(String id);
}

class MethodChannelVaultDriver implements VaultDriver {
  MethodChannelVaultDriver({MethodChannel? channel})
      : _channel = channel ?? const MethodChannel('com.viniciusnpaula.ultron_vault/native') {
    _channel.setMethodCallHandler(_handleIncomingCall);
  }

  final MethodChannel _channel;
  VaultVoidCallback? _onVaultLocked;
  VaultVoidCallback? _onClipboardWiped;
  LaunchConfigCallback? _onLaunchConfigUpdated;

  @override
  void setCallbacks({
    VaultVoidCallback? onVaultLocked,
    VaultVoidCallback? onClipboardWiped,
    LaunchConfigCallback? onLaunchConfigUpdated,
  }) {
    _onVaultLocked = onVaultLocked;
    _onClipboardWiped = onClipboardWiped;
    _onLaunchConfigUpdated = onLaunchConfigUpdated;
  }

  Future<dynamic> _handleIncomingCall(MethodCall call) async {
    switch (call.method) {
      case 'onVaultLocked':
        _onVaultLocked?.call();
        return null;
      case 'onClipboardWiped':
        _onClipboardWiped?.call();
        return null;
      case 'onLaunchConfigUpdated':
        final args = call.arguments;
        if (args is Map<Object?, Object?>) {
          _onLaunchConfigUpdated?.call(VaultLaunchConfig.fromMap(args));
        }
        return null;
      default:
        return null;
    }
  }

  @override
  Future<VaultLaunchConfig> getLaunchConfig() async {
    final res = await _channel.invokeMapMethod<Object?, Object?>('getLaunchConfig');
    return res != null ? VaultLaunchConfig.fromMap(res) : VaultLaunchConfig.defaults();
  }

  @override
  Future<VaultBootState> getBootState() async {
    final res = await _channel.invokeMapMethod<Object?, Object?>('getBootState');
    return res != null ? VaultBootState.fromMap(res) : VaultBootState.initial();
  }

  @override
  Future<VaultBootState> setupPins({
    required String primaryPin,
    String? duressPin,
    required bool biometricEnabled,
    required bool camouflageEnabled,
    String? camouflageCode,
  }) async {
    final res = await _channel.invokeMapMethod<Object?, Object?>('setupPins', <String, Object?>{
      'primaryPin': primaryPin,
      'duressPin': duressPin,
      'biometricEnabled': biometricEnabled,
      'camouflageEnabled': camouflageEnabled,
      'camouflageCode': camouflageCode,
    });
    return res != null ? VaultBootState.fromMap(res) : VaultBootState.initial();
  }

  @override
  Future<PinVerificationResult> verifyPin(String pin) async {
    final res = await _channel.invokeMapMethod<Object?, Object?>('verifyPin', <String, Object?>{
      'pin': pin,
    });
    final status = res?['status'] as String? ?? 'DENIED';
    final retryAfterMs = (res?['retryAfterMs'] as num?)?.toInt() ?? 0;
    switch (status) {
      case 'PRIMARY':
        return const PinVerificationResult(compartment: VaultCompartment.primary);
      case 'DURESS':
        return const PinVerificationResult(compartment: VaultCompartment.duress);
      default:
        return PinVerificationResult(
          compartment: VaultCompartment.locked,
          retryAfterMs: retryAfterMs,
        );
    }
  }

  @override
  Future<bool> canUseBiometric() async {
    final ok = await _channel.invokeMethod<bool>('canUseBiometric');
    return ok == true;
  }

  @override
  Future<bool> authenticateBiometric() async {
    final res = await _channel.invokeMapMethod<Object?, Object?>('authenticateBiometric');
    return res?['authenticated'] == true;
  }

  @override
  Future<void> updateSecuritySettings({
    bool? biometricEnabled,
    bool? camouflageEnabled,
    String? camouflageCode,
  }) async {
    await _channel.invokeMethod<void>('updateSecuritySettings', <String, Object?>{
      if (biometricEnabled != null) 'biometricEnabled': biometricEnabled,
      if (camouflageEnabled != null) 'camouflageEnabled': camouflageEnabled,
      if (camouflageCode != null) 'camouflageCode': camouflageCode,
    });
  }

  @override
  Future<int> lockAndWipe({bool exitToCore = false}) async {
    final wiped = await _channel.invokeMethod<int>('lockAndWipe', <String, Object?>{
      'exitToCore': exitToCore,
    });
    return wiped ?? 0;
  }

  @override
  Future<int> copySecure(String secret) async {
    final delay = await _channel.invokeMethod<int>('copySecure', <String, Object?>{
      'secret': secret,
    });
    return delay ?? 30000;
  }

  @override
  Future<void> wipeClipboardNow() async {
    await _channel.invokeMethod<void>('wipeClipboardNow');
  }

  @override
  Future<bool> playSfx(VaultSfxEvent event) async {
    final ok = await _channel.invokeMethod<bool>('playSfx', <String, Object?>{
      'event': event.id,
    });
    return ok == true;
  }

  @override
  Future<List<DossierEntry>> listDossiers() async {
    final raw = await _channel.invokeListMethod<Map<Object?, Object?>>('listDossiers');
    return (raw ?? const <Map<Object?, Object?>>[]).map(DossierEntry.fromMap).toList();
  }

  @override
  Future<DossierEntry> upsertDossier(DossierEntry entry) async {
    final res = await _channel.invokeMapMethod<Object?, Object?>('upsertDossier', <String, Object?>{
      'id': entry.id.isEmpty ? null : entry.id,
      'title': entry.title,
      'body': entry.body,
      'checklistJson': entry.checklistJson,
      'attachmentIdsJson': entry.attachmentIdsJson,
      'spaceId': entry.spaceId,
    });
    return res != null ? DossierEntry.fromMap(res) : entry;
  }

  @override
  Future<void> deleteDossier(String id) async {
    await _channel.invokeMethod<void>('deleteDossier', <String, Object?>{'id': id});
  }

  @override
  Future<List<CredentialEntry>> listCredentials() async {
    final raw = await _channel.invokeListMethod<Map<Object?, Object?>>('listCredentials');
    return (raw ?? const <Map<Object?, Object?>>[]).map(CredentialEntry.fromMap).toList();
  }

  @override
  Future<CredentialEntry> upsertCredential(CredentialEntry entry) async {
    final res = await _channel.invokeMapMethod<Object?, Object?>('upsertCredential', <String, Object?>{
      'id': entry.id.isEmpty ? null : entry.id,
      'label': entry.label,
      'service': entry.service,
      'username': entry.username,
      'secret': entry.secret,
      'notes': entry.notes,
      'spaceId': entry.spaceId,
    });
    return res != null ? CredentialEntry.fromMap(res) : entry;
  }

  @override
  Future<void> deleteCredential(String id) async {
    await _channel.invokeMethod<void>('deleteCredential', <String, Object?>{'id': id});
  }

  @override
  Future<List<DocumentEntry>> listDocuments() async {
    final raw = await _channel.invokeListMethod<Map<Object?, Object?>>('listDocuments');
    return (raw ?? const <Map<Object?, Object?>>[]).map(DocumentEntry.fromMap).toList();
  }

  @override
  Future<DocumentEntry?> pickAndImportMedia({String? spaceId}) async {
    final res = await _channel.invokeMapMethod<Object?, Object?>(
      'pickAndImportMedia',
      <String, Object?>{'spaceId': spaceId},
    );
    return res != null ? DocumentEntry.fromMap(res) : null;
  }

  @override
  Future<Uint8List?> readDocumentBytes(String id, {int pageIndex = 0}) async {
    return _channel.invokeMethod<Uint8List>('readDocumentBytes', <String, Object?>{
      'id': id,
      'pageIndex': pageIndex,
    });
  }

  @override
  Future<void> deleteDocument(String id) async {
    await _channel.invokeMethod<void>('deleteDocument', <String, Object?>{'id': id});
  }

  @override
  Future<List<CustomSpaceEntry>> listCustomSpaces() async {
    final raw = await _channel.invokeListMethod<Map<Object?, Object?>>('listCustomSpaces');
    return (raw ?? const <Map<Object?, Object?>>[]).map(CustomSpaceEntry.fromMap).toList();
  }

  @override
  Future<CustomSpaceEntry> upsertCustomSpace(CustomSpaceEntry entry) async {
    final res = await _channel.invokeMapMethod<Object?, Object?>('upsertCustomSpace', <String, Object?>{
      'id': entry.id.isEmpty ? null : entry.id,
      'name': entry.name,
      'shortCode': entry.shortCode,
      'monogramShape': entry.monogramShape.id,
    });
    return res != null ? CustomSpaceEntry.fromMap(res) : entry;
  }

  @override
  Future<void> deleteCustomSpace(String id) async {
    await _channel.invokeMethod<void>('deleteCustomSpace', <String, Object?>{'id': id});
  }
}
