import 'dart:async';
import 'package:flutter/foundation.dart';

import '../models/vault_models.dart';
import 'vault_driver.dart';

class VaultController extends ChangeNotifier {
  VaultController({required VaultDriver driver}) : _driver = driver {
    _driver.setCallbacks(
      onVaultLocked: _handleNativeLockEvent,
      onClipboardWiped: _handleNativeClipboardWiped,
      onLaunchConfigUpdated: (cfg) {
        _launchConfig = cfg;
        notifyListeners();
      },
    );
  }

  final VaultDriver _driver;

  VaultLaunchConfig _launchConfig = VaultLaunchConfig.defaults();
  VaultBootState _bootState = VaultBootState.initial();
  VaultSessionPhase _phase = VaultSessionPhase.loading;
  VaultCompartment _compartment = VaultCompartment.locked;
  bool _canUseBiometric = false;
  bool _busy = false;
  String? _statusMessage;
  int _lockoutSecondsRemaining = 0;

  List<DossierEntry> _dossiers = const <DossierEntry>[];
  List<CredentialEntry> _credentials = const <CredentialEntry>[];
  List<DocumentEntry> _documents = const <DocumentEntry>[];
  List<CustomSpaceEntry> _customSpaces = const <CustomSpaceEntry>[];
  String? _activeSpaceFilterId;

  // Tracked decrypted RAM buffers (wiped deterministically on lock/pause).
  final List<Uint8List> _decryptedBuffers = <Uint8List>[];

  // Clipboard 30s countdown state.
  String? _copiedCredentialId;
  int _clipboardSecondsRemaining = 0;
  Timer? _clipboardTicker;
  Timer? _lockoutTicker;

  VaultLaunchConfig get launchConfig => _launchConfig;
  VaultCorePalette get palette => _launchConfig.palette;
  VaultBootState get bootState => _bootState;
  VaultSessionPhase get phase => _phase;
  VaultCompartment get compartment => _compartment;
  bool get isDuressSession => _compartment == VaultCompartment.duress;
  bool get isUnlocked => _phase == VaultSessionPhase.unlocked;
  bool get canUseBiometric => _canUseBiometric;
  bool get busy => _busy;
  String? get statusMessage => _statusMessage;
  int get lockoutSecondsRemaining => _lockoutSecondsRemaining;
  String? get copiedCredentialId => _copiedCredentialId;
  int get clipboardSecondsRemaining => _clipboardSecondsRemaining;
  String? get activeSpaceFilterId => _activeSpaceFilterId;

  List<DossierEntry> get dossiers => _activeSpaceFilterId == null
      ? _dossiers
      : _dossiers.where((e) => e.spaceId == _activeSpaceFilterId).toList();

  List<CredentialEntry> get credentials => _activeSpaceFilterId == null
      ? _credentials
      : _credentials.where((e) => e.spaceId == _activeSpaceFilterId).toList();

  List<DocumentEntry> get documents => _activeSpaceFilterId == null
      ? _documents
      : _documents.where((e) => e.spaceId == _activeSpaceFilterId).toList();

  List<CustomSpaceEntry> get customSpaces => _customSpaces;

  Future<void> initialize() async {
    _phase = VaultSessionPhase.loading;
    notifyListeners();
    _launchConfig = await _driver.getLaunchConfig();
    _bootState = await _driver.getBootState();
    _canUseBiometric = await _driver.canUseBiometric();
    _compartment = VaultCompartment.locked;

    if (!_bootState.pinConfigured) {
      _phase = VaultSessionPhase.setup;
    } else if (_bootState.camouflageEnabled) {
      _phase = VaultSessionPhase.camouflage;
    } else {
      _phase = VaultSessionPhase.locked;
    }
    notifyListeners();
  }

  void revealVaultFromCamouflage() {
    if (_phase != VaultSessionPhase.camouflage) return;
    _phase = _bootState.pinConfigured ? VaultSessionPhase.locked : VaultSessionPhase.setup;
    _statusMessage = null;
    notifyListeners();
  }

  Future<void> completeInitialSetup({
    required String primaryPin,
    String? duressPin,
    required bool biometricEnabled,
    required bool camouflageEnabled,
    String? camouflageCode,
  }) async {
    _busy = true;
    _statusMessage = null;
    notifyListeners();
    try {
      _bootState = await _driver.setupPins(
        primaryPin: primaryPin,
        duressPin: duressPin,
        biometricEnabled: biometricEnabled,
        camouflageEnabled: camouflageEnabled,
        camouflageCode: camouflageCode,
      );
      _compartment = VaultCompartment.primary;
      _phase = VaultSessionPhase.unlocked;
      await _loadCompartmentData();
    } catch (e) {
      _statusMessage = e.toString();
      rethrow;
    } finally {
      _busy = false;
      notifyListeners();
    }
  }

  Future<bool> submitPin(String pin) async {
    if (_lockoutSecondsRemaining > 0) return false;
    _busy = true;
    _statusMessage = null;
    notifyListeners();
    try {
      final result = await _driver.verifyPin(pin);
      if (result.isUnlocked) {
        _compartment = result.compartment;
        _phase = VaultSessionPhase.unlocked;
        await _loadCompartmentData();
        return true;
      }
      if (result.retryAfterMs > 0) {
        _startLockoutCountdown((result.retryAfterMs / 1000).ceil());
        _statusMessage = 'Aguarde ${_lockoutSecondsRemaining}s antes de tentar novamente.';
      } else {
        _statusMessage = 'PIN inválido.';
      }
      return false;
    } finally {
      _busy = false;
      notifyListeners();
    }
  }

  Future<bool> submitBiometric() async {
    if (!_bootState.biometricEnabled || !_canUseBiometric) return false;
    _busy = true;
    _statusMessage = null;
    notifyListeners();
    try {
      final ok = await _driver.authenticateBiometric();
      if (ok) {
        _compartment = VaultCompartment.primary;
        _phase = VaultSessionPhase.unlocked;
        await _loadCompartmentData();
        return true;
      }
      _statusMessage = 'Biometria não confirmada.';
      return false;
    } finally {
      _busy = false;
      notifyListeners();
    }
  }

  Future<void> updateSecuritySettings({
    bool? biometricEnabled,
    bool? camouflageEnabled,
    String? camouflageCode,
  }) async {
    if (isDuressSession) return;
    await _driver.updateSecuritySettings(
      biometricEnabled: biometricEnabled,
      camouflageEnabled: camouflageEnabled,
      camouflageCode: camouflageCode,
    );
    _bootState = await _driver.getBootState();
    notifyListeners();
  }

  /// Immediate RAM zeroization + SQLCipher lock + optional return to Core/Smart Island.
  Future<void> lockImmediately({bool exitToCore = false}) async {
    _wipeDartRamBuffers();
    _clipboardTicker?.cancel();
    _clipboardTicker = null;
    _copiedCredentialId = null;
    _clipboardSecondsRemaining = 0;
    _activeSpaceFilterId = null;
    _compartment = VaultCompartment.locked;
    _statusMessage = null;
    _phase = _bootState.pinConfigured
        ? (_bootState.camouflageEnabled ? VaultSessionPhase.camouflage : VaultSessionPhase.locked)
        : VaultSessionPhase.setup;
    notifyListeners();
    await _driver.lockAndWipe(exitToCore: exitToCore);
  }

  void _handleNativeLockEvent() {
    if (_phase == VaultSessionPhase.unlocked) {
      _wipeDartRamBuffers();
      _compartment = VaultCompartment.locked;
      _activeSpaceFilterId = null;
      _phase = _bootState.pinConfigured
          ? (_bootState.camouflageEnabled ? VaultSessionPhase.camouflage : VaultSessionPhase.locked)
          : VaultSessionPhase.setup;
      notifyListeners();
    }
  }

  void _handleNativeClipboardWiped() {
    _clipboardTicker?.cancel();
    _clipboardTicker = null;
    _copiedCredentialId = null;
    _clipboardSecondsRemaining = 0;
    notifyListeners();
  }

  void _wipeDartRamBuffers() {
    for (final buffer in _decryptedBuffers) {
      buffer.fillRange(0, buffer.length, 0);
    }
    _decryptedBuffers.clear();
    _dossiers = const <DossierEntry>[];
    _credentials = const <CredentialEntry>[];
    _documents = const <DocumentEntry>[];
    _customSpaces = const <CustomSpaceEntry>[];
  }

  void registerDecryptedBuffer(Uint8List buffer) {
    _decryptedBuffers.add(buffer);
  }

  Future<void> _loadCompartmentData() async {
    final results = await Future.wait<Object>(<Future<Object>>[
      _driver.listDossiers(),
      _driver.listCredentials(),
      _driver.listDocuments(),
      _driver.listCustomSpaces(),
    ]);
    _dossiers = results[0] as List<DossierEntry>;
    _credentials = results[1] as List<CredentialEntry>;
    _documents = results[2] as List<DocumentEntry>;
    _customSpaces = results[3] as List<CustomSpaceEntry>;
  }

  void setSpaceFilter(String? spaceId) {
    _activeSpaceFilterId = spaceId;
    notifyListeners();
  }

  // ---- Compartment 1: Dossiês ----

  Future<void> saveDossier(DossierEntry entry) async {
    await _driver.upsertDossier(entry);
    _dossiers = await _driver.listDossiers();
    notifyListeners();
  }

  Future<void> toggleChecklistItem(DossierEntry entry, String itemId) async {
    final updated = entry.checklist
        .map((item) => item.id == itemId ? item.copyWith(done: !item.done) : item)
        .toList();
    await saveDossier(
      DossierEntry(
        id: entry.id,
        title: entry.title,
        body: entry.body,
        checklist: updated,
        attachmentIds: entry.attachmentIds,
        spaceId: entry.spaceId,
        updatedAtMs: entry.updatedAtMs,
      ),
    );
  }

  Future<void> deleteDossier(String id) async {
    await _driver.deleteDossier(id);
    _dossiers = await _driver.listDossiers();
    notifyListeners();
  }

  // ---- Compartment 2: Chaves e Credenciais ----

  Future<void> saveCredential(CredentialEntry entry) async {
    await _driver.upsertCredential(entry);
    _credentials = await _driver.listCredentials();
    notifyListeners();
  }

  Future<void> deleteCredential(String id) async {
    await _driver.deleteCredential(id);
    _credentials = await _driver.listCredentials();
    notifyListeners();
  }

  Future<void> copyCredentialSecret(CredentialEntry entry) async {
    final delayMs = await _driver.copySecure(entry.secret);
    _clipboardTicker?.cancel();
    _copiedCredentialId = entry.id;
    _clipboardSecondsRemaining = (delayMs / 1000).ceil().clamp(1, 60);
    notifyListeners();
    _clipboardTicker = Timer.periodic(const Duration(seconds: 1), (timer) {
      if (_clipboardSecondsRemaining <= 1) {
        timer.cancel();
        _clipboardSecondsRemaining = 0;
        _copiedCredentialId = null;
      } else {
        _clipboardSecondsRemaining--;
      }
      notifyListeners();
    });
  }

  Future<void> clearClipboardNow() async {
    await _driver.wipeClipboardNow();
    _handleNativeClipboardWiped();
  }

  // ---- Compartment 3: Documentos e Mídia ----

  Future<DocumentEntry?> importPrivateDocument({String? spaceId}) async {
    final imported = await _driver.pickAndImportMedia(
      spaceId: spaceId ?? _activeSpaceFilterId,
    );
    if (imported != null) {
      _documents = await _driver.listDocuments();
      notifyListeners();
    }
    return imported;
  }

  Future<Uint8List?> readDecryptedDocumentBytes(String id, {int pageIndex = 0}) async {
    final bytes = await _driver.readDocumentBytes(id, pageIndex: pageIndex);
    if (bytes != null) {
      registerDecryptedBuffer(bytes);
    }
    return bytes;
  }

  Future<void> deleteDocument(String id) async {
    await _driver.deleteDocument(id);
    _documents = await _driver.listDocuments();
    notifyListeners();
  }

  // ---- Compartment 4: Espaços Customizáveis ----

  Future<void> saveCustomSpace(CustomSpaceEntry entry) async {
    await _driver.upsertCustomSpace(entry);
    _customSpaces = await _driver.listCustomSpaces();
    notifyListeners();
  }

  Future<void> deleteCustomSpace(String id) async {
    await _driver.deleteCustomSpace(id);
    if (_activeSpaceFilterId == id) {
      _activeSpaceFilterId = null;
    }
    _customSpaces = await _driver.listCustomSpaces();
    notifyListeners();
  }

  void _startLockoutCountdown(int seconds) {
    _lockoutTicker?.cancel();
    _lockoutSecondsRemaining = seconds;
    _lockoutTicker = Timer.periodic(const Duration(seconds: 1), (timer) {
      if (_lockoutSecondsRemaining <= 1) {
        timer.cancel();
        _lockoutSecondsRemaining = 0;
        _statusMessage = null;
      } else {
        _lockoutSecondsRemaining--;
      }
      notifyListeners();
    });
  }

  @override
  void dispose() {
    _wipeDartRamBuffers();
    _clipboardTicker?.cancel();
    _lockoutTicker?.cancel();
    super.dispose();
  }
}
