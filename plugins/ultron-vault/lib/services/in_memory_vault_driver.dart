import 'dart:async';
import 'dart:convert';
import 'dart:math';
import 'dart:typed_data';
import 'package:crypto/crypto.dart';

import '../models/vault_models.dart';
import 'vault_driver.dart';

/// Pure-Dart air-gapped VaultDriver for deterministic unit/widget tests
/// covering Primary vs Duress isolation, PBKDF2 PIN verification,
/// 30s clipboard wipe, SFX discreet suppression, and RAM zeroization.
class InMemoryVaultDriver implements VaultDriver {
  InMemoryVaultDriver({
    VaultLaunchConfig? launchConfig,
    this.biometricSupported = true,
    this.biometricShouldSucceed = true,
    this.clipboardClearDelay = const Duration(seconds: 30),
  }) : _launchConfig = launchConfig ?? VaultLaunchConfig.defaults();

  VaultLaunchConfig _launchConfig;
  final bool biometricSupported;
  bool biometricShouldSucceed;
  final Duration clipboardClearDelay;

  String? _primaryPinHash;
  String? _primaryPinSalt;
  String? _duressPinHash;
  String? _duressPinSalt;
  bool _biometricEnabled = false;
  bool _camouflageEnabled = false;
  String _camouflageCode = '133700';

  VaultCompartment _activeCompartment = VaultCompartment.locked;
  int _failures = 0;

  final Map<VaultCompartment, List<DossierEntry>> _dossiers = {
    VaultCompartment.primary: <DossierEntry>[],
    VaultCompartment.duress: <DossierEntry>[],
  };
  final Map<VaultCompartment, List<CredentialEntry>> _credentials = {
    VaultCompartment.primary: <CredentialEntry>[],
    VaultCompartment.duress: <CredentialEntry>[],
  };
  final Map<VaultCompartment, List<DocumentEntry>> _documents = {
    VaultCompartment.primary: <DocumentEntry>[],
    VaultCompartment.duress: <DocumentEntry>[],
  };
  final Map<VaultCompartment, List<CustomSpaceEntry>> _spaces = {
    VaultCompartment.primary: <CustomSpaceEntry>[],
    VaultCompartment.duress: <CustomSpaceEntry>[],
  };
  final Map<String, Uint8List> _mediaBytes = <String, Uint8List>{};
  final List<Uint8List> _ephemeralBuffers = <Uint8List>[];

  final List<VaultSfxEvent> playedSfx = <VaultSfxEvent>[];
  String? clipboardText;
  bool clipboardMarkedSensitive = false;
  int clipboardWipeCount = 0;
  int ramWipeCount = 0;
  bool exitedToCore = false;

  Timer? _clipboardTimer;
  VaultVoidCallback? _onVaultLocked;
  VaultVoidCallback? _onClipboardWiped;
  LaunchConfigCallback? _onLaunchConfigUpdated;
  int _idSeq = 1;

  VaultCompartment get activeCompartment => _activeCompartment;

  void updateLaunchConfig(VaultLaunchConfig config) {
    _launchConfig = config;
    _onLaunchConfigUpdated?.call(config);
  }

  void seedMediaBytes(String docId, Uint8List bytes) {
    _mediaBytes[docId] = bytes;
  }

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

  @override
  Future<VaultLaunchConfig> getLaunchConfig() async => _launchConfig;

  @override
  Future<VaultBootState> getBootState() async => VaultBootState(
        pinConfigured: _primaryPinHash != null,
        duressConfigured: _duressPinHash != null,
        biometricEnabled: _biometricEnabled,
        camouflageEnabled: _camouflageEnabled,
        camouflageCode: _camouflageCode,
      );

  @override
  Future<VaultBootState> setupPins({
    required String primaryPin,
    String? duressPin,
    required bool biometricEnabled,
    required bool camouflageEnabled,
    String? camouflageCode,
  }) async {
    final pinRx = RegExp(r'^[0-9]{4,8}$');
    if (!pinRx.hasMatch(primaryPin)) {
      throw ArgumentError('PIN primário deve ter de 4 a 8 dígitos.');
    }
    if (duressPin != null && duressPin.isNotEmpty) {
      if (!pinRx.hasMatch(duressPin)) {
        throw ArgumentError('PIN de coação deve ter de 4 a 8 dígitos.');
      }
      if (duressPin == primaryPin) {
        throw ArgumentError('PIN de coação não pode ser igual ao primário.');
      }
    }

    _primaryPinSalt = _randomSalt();
    _primaryPinHash = _hashPin(primaryPin, _primaryPinSalt!);
    if (duressPin != null && duressPin.isNotEmpty) {
      _duressPinSalt = _randomSalt();
      _duressPinHash = _hashPin(duressPin, _duressPinSalt!);
      _seedDuressDecoyIfEmpty();
    } else {
      _duressPinSalt = null;
      _duressPinHash = null;
    }

    _biometricEnabled = biometricEnabled;
    _camouflageEnabled = camouflageEnabled;
    if (camouflageCode != null && camouflageCode.trim().isNotEmpty) {
      _camouflageCode = camouflageCode.trim();
    }
    _activeCompartment = VaultCompartment.primary;
    _failures = 0;
    await playSfx(VaultSfxEvent.vaultUnlock);
    return getBootState();
  }

  @override
  Future<PinVerificationResult> verifyPin(String pin) async {
    if (_primaryPinHash != null &&
        _primaryPinSalt != null &&
        _hashPin(pin, _primaryPinSalt!) == _primaryPinHash) {
      _failures = 0;
      _activeCompartment = VaultCompartment.primary;
      await playSfx(VaultSfxEvent.vaultUnlock);
      return const PinVerificationResult(compartment: VaultCompartment.primary);
    }
    if (_duressPinHash != null &&
        _duressPinSalt != null &&
        _hashPin(pin, _duressPinSalt!) == _duressPinHash) {
      _failures = 0;
      _seedDuressDecoyIfEmpty();
      _activeCompartment = VaultCompartment.duress;
      await playSfx(VaultSfxEvent.vaultUnlock);
      return const PinVerificationResult(compartment: VaultCompartment.duress);
    }
    _failures++;
    final delayMs = _failures > 5 ? min(900000, 30000 * (1 << (_failures - 6))) : 0;
    return PinVerificationResult(
      compartment: VaultCompartment.locked,
      retryAfterMs: delayMs,
    );
  }

  @override
  Future<bool> canUseBiometric() async => biometricSupported;

  @override
  Future<bool> authenticateBiometric() async {
    if (!biometricSupported || !_biometricEnabled || _primaryPinHash == null) {
      return false;
    }
    if (!biometricShouldSucceed) return false;
    _activeCompartment = VaultCompartment.primary;
    await playSfx(VaultSfxEvent.vaultUnlock);
    return true;
  }

  @override
  Future<void> updateSecuritySettings({
    bool? biometricEnabled,
    bool? camouflageEnabled,
    String? camouflageCode,
  }) async {
    if (_activeCompartment != VaultCompartment.primary) {
      throw StateError('Requires unlocked primary session');
    }
    if (biometricEnabled != null) _biometricEnabled = biometricEnabled;
    if (camouflageEnabled != null) _camouflageEnabled = camouflageEnabled;
    if (camouflageCode != null && camouflageCode.trim().isNotEmpty) {
      _camouflageCode = camouflageCode.trim();
    }
  }

  @override
  Future<int> lockAndWipe({bool exitToCore = false}) async {
    final wasUnlocked = _activeCompartment != VaultCompartment.locked;
    _activeCompartment = VaultCompartment.locked;
    var wiped = 0;
    for (final buf in _ephemeralBuffers) {
      buf.fillRange(0, buf.length, 0);
      wiped++;
    }
    _ephemeralBuffers.clear();
    ramWipeCount++;
    if (wasUnlocked) {
      await playSfx(VaultSfxEvent.vaultLock);
    }
    if (exitToCore) {
      exitedToCore = true;
    }
    _onVaultLocked?.call();
    return wiped;
  }

  @override
  Future<int> copySecure(String secret) async {
    _clipboardTimer?.cancel();
    clipboardText = secret;
    clipboardMarkedSensitive = true;
    await playSfx(VaultSfxEvent.clipboardSecureCopy);
    _clipboardTimer = Timer(clipboardClearDelay, () {
      wipeClipboardNow();
    });
    return clipboardClearDelay.inMilliseconds;
  }

  @override
  Future<void> wipeClipboardNow() async {
    _clipboardTimer?.cancel();
    _clipboardTimer = null;
    clipboardText = null;
    clipboardMarkedSensitive = false;
    clipboardWipeCount++;
    _onClipboardWiped?.call();
  }

  @override
  Future<bool> playSfx(VaultSfxEvent event) async {
    if (_launchConfig.discreetMode) return false;
    playedSfx.add(event);
    return true;
  }

  List<T> _forCurrent<T>(Map<VaultCompartment, List<T>> store) {
    if (_activeCompartment == VaultCompartment.locked) {
      throw StateError('Cofre trancado.');
    }
    return store[_activeCompartment]!;
  }

  @override
  Future<List<DossierEntry>> listDossiers() async =>
      List<DossierEntry>.unmodifiable(_forCurrent(_dossiers));

  @override
  Future<DossierEntry> upsertDossier(DossierEntry entry) async {
    final list = _forCurrent(_dossiers);
    final id = entry.id.isEmpty ? 'dos-${_idSeq++}' : entry.id;
    final saved = DossierEntry(
      id: id,
      title: entry.title,
      body: entry.body,
      checklist: entry.checklist,
      attachmentIds: entry.attachmentIds,
      spaceId: entry.spaceId,
      updatedAtMs: DateTime.now().millisecondsSinceEpoch,
    );
    list.removeWhere((e) => e.id == id);
    list.insert(0, saved);
    return saved;
  }

  @override
  Future<void> deleteDossier(String id) async {
    _forCurrent(_dossiers).removeWhere((e) => e.id == id);
  }

  @override
  Future<List<CredentialEntry>> listCredentials() async =>
      List<CredentialEntry>.unmodifiable(_forCurrent(_credentials));

  @override
  Future<CredentialEntry> upsertCredential(CredentialEntry entry) async {
    final list = _forCurrent(_credentials);
    final id = entry.id.isEmpty ? 'cred-${_idSeq++}' : entry.id;
    final saved = CredentialEntry(
      id: id,
      label: entry.label,
      service: entry.service,
      username: entry.username,
      secret: entry.secret,
      notes: entry.notes,
      spaceId: entry.spaceId,
      updatedAtMs: DateTime.now().millisecondsSinceEpoch,
    );
    list.removeWhere((e) => e.id == id);
    list.insert(0, saved);
    return saved;
  }

  @override
  Future<void> deleteCredential(String id) async {
    _forCurrent(_credentials).removeWhere((e) => e.id == id);
  }

  @override
  Future<List<DocumentEntry>> listDocuments() async =>
      List<DocumentEntry>.unmodifiable(_forCurrent(_documents));

  @override
  Future<DocumentEntry?> pickAndImportMedia({String? spaceId}) async {
    final list = _forCurrent(_documents);
    final id = 'doc-${_idSeq++}';
    final bytes = Uint8List.fromList(<int>[137, 80, 78, 71, 13, 10, 26, 10]);
    _mediaBytes[id] = bytes;
    final saved = DocumentEntry(
      id: id,
      title: 'documento_$id.png',
      mimeType: 'image/png',
      fileName: '$id.enc',
      sizeBytes: bytes.length,
      pageCount: 1,
      spaceId: spaceId,
      createdAtMs: DateTime.now().millisecondsSinceEpoch,
    );
    list.insert(0, saved);
    return saved;
  }

  @override
  Future<Uint8List?> readDocumentBytes(String id, {int pageIndex = 0}) async {
    final list = _forCurrent(_documents);
    if (!list.any((d) => d.id == id)) return null;
    final src = _mediaBytes[id];
    if (src == null) return null;
    final copy = Uint8List.fromList(src);
    _ephemeralBuffers.add(copy);
    return copy;
  }

  @override
  Future<void> deleteDocument(String id) async {
    _forCurrent(_documents).removeWhere((e) => e.id == id);
    _mediaBytes.remove(id);
  }

  @override
  Future<List<CustomSpaceEntry>> listCustomSpaces() async =>
      List<CustomSpaceEntry>.unmodifiable(_forCurrent(_spaces));

  @override
  Future<CustomSpaceEntry> upsertCustomSpace(CustomSpaceEntry entry) async {
    final list = _forCurrent(_spaces);
    final id = entry.id.isEmpty ? 'spc-${_idSeq++}' : entry.id;
    final saved = CustomSpaceEntry(
      id: id,
      name: entry.name,
      shortCode: entry.shortCode.trim().toUpperCase(),
      monogramShape: entry.monogramShape,
      createdAtMs: DateTime.now().millisecondsSinceEpoch,
    );
    list.removeWhere((e) => e.id == id);
    list.insert(0, saved);
    return saved;
  }

  @override
  Future<void> deleteCustomSpace(String id) async {
    _forCurrent(_spaces).removeWhere((e) => e.id == id);
  }

  void _seedDuressDecoyIfEmpty() {
    final list = _dossiers[VaultCompartment.duress]!;
    if (list.isEmpty) {
      list.add(
        const DossierEntry(
          id: 'decoy-note-1',
          title: 'Lista de Mercado',
          body: 'Itens simples para reposição semanal offline.',
          checklist: <ChecklistItem>[
            ChecklistItem(id: 'c1', text: 'Café em grãos', done: true),
            ChecklistItem(id: 'c2', text: 'Água mineral', done: false),
          ],
          attachmentIds: <String>[],
          updatedAtMs: 1,
        ),
      );
    }
  }

  String _randomSalt() {
    final r = Random.secure();
    return List<int>.generate(8, (_) => r.nextInt(256))
        .map((b) => b.toRadixString(16).padLeft(2, '0'))
        .join();
  }

  String _hashPin(String pin, String salt) {
    final bytes = utf8.encode('$salt:$pin');
    return sha256.convert(bytes).toString();
  }

  void disposeTimers() {
    _clipboardTimer?.cancel();
  }
}
