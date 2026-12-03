import 'dart:convert';

import 'speech_text.dart';
import 'user_preferences_service.dart';

/// Estágios da provocação consecutiva por `"Jarvis"` enquanto Nível 0 está ativo.
enum ProvocationStage {
  none,
  first,
  second,
  thirdUnlock,
}

/// Resultado determinístico da avaliação local (*fast-path*) de provocação.
class ProvocationOutcome {
  const ProvocationOutcome({
    required this.stage,
    this.ultronReply = '',
    this.jarvisReply = '',
    this.terminalLines = const <String>[],
    this.triggerCrimsonShockwave = false,
    this.triggerCobaltGlitch = false,
    this.unlockedJarvis = false,
  });

  const ProvocationOutcome.none()
      : stage = ProvocationStage.none,
        ultronReply = '',
        jarvisReply = '',
        terminalLines = const <String>[],
        triggerCrimsonShockwave = false,
        triggerCobaltGlitch = false,
        unlockedJarvis = false;

  final ProvocationStage stage;
  final String ultronReply;
  final String jarvisReply;
  final List<String> terminalLines;
  final bool triggerCrimsonShockwave;
  final bool triggerCobaltGlitch;
  final bool unlockedJarvis;

  bool get handled => stage != ProvocationStage.none;
}

/// Passos do gesto secreto na Smart Island (Mobile): `← → ↑ + Segurar 2s`.
enum SmartIslandSecretStep {
  idle,
  swipedLeft,
  swipedRight,
  swipedUp,
}

enum SmartIslandSecretFeedback {
  none,
  crimsonPulse,
  cobaltPulse,
  dualPulse,
  blockedHint,
  triggerFusion,
}

/// Resultado de interação na máquina de estados de gesto secreto da Smart Island.
class SmartIslandSecretResult {
  const SmartIslandSecretResult({
    required this.feedback,
    this.message = '',
  });

  final SmartIslandSecretFeedback feedback;
  final String message;
}

/// Estado persistido do Protocolo Síntese (`unlocks_state_v1` / JSON esquema 7.1).
class SynthesisUnlocksState {
  const SynthesisUnlocksState({
    this.activeProfile = 'ultron',
    this.jarvisUnlocked = false,
    this.visaoUnlocked = false,
    this.lastSyncTimestamp = 0,
  });

  factory SynthesisUnlocksState.fromJson(Map<String, dynamic> map) {
    final unlocksMap = map['unlocks'] is Map<String, dynamic>
        ? map['unlocks'] as Map<String, dynamic>
        : (map['unlocks'] is Map
            ? Map<String, dynamic>.from(map['unlocks'] as Map)
            : const <String, dynamic>{});
    final jarvis = unlocksMap['jarvis'] == true;
    final visao = jarvis && unlocksMap['visao'] == true;

    var profile = (map['activeProfile'] as String?)?.trim().toLowerCase() ??
        'ultron';
    if (profile == 'jarvis' && !jarvis) profile = 'ultron';
    if (profile == 'visao' && !visao) profile = jarvis ? 'jarvis' : 'ultron';
    if (profile != 'ultron' && profile != 'jarvis' && profile != 'visao') {
      profile = 'ultron';
    }

    final rawTs = map['lastSyncTimestamp'];
    final ts = rawTs is num ? rawTs.toInt() : 0;

    return SynthesisUnlocksState(
      activeProfile: profile,
      jarvisUnlocked: jarvis,
      visaoUnlocked: visao,
      lastSyncTimestamp: ts,
    );
  }

  final String activeProfile;
  final bool jarvisUnlocked;
  final bool visaoUnlocked;
  final int lastSyncTimestamp;

  bool get hasProfileSwitcher => jarvisUnlocked;
  bool get canReplaySynthesis => visaoUnlocked;

  List<WakeWordProfile> get unlockedWakeProfiles => <WakeWordProfile>[
        WakeWordProfile.ultron,
        if (jarvisUnlocked) WakeWordProfile.jarvis,
        if (visaoUnlocked) WakeWordProfile.visao,
      ];

  WakeWordProfile get resolvedActiveWakeProfile {
    final p = WakeWordProfile.fromId(activeProfile);
    if (p == WakeWordProfile.visao && !visaoUnlocked) {
      return jarvisUnlocked ? WakeWordProfile.jarvis : WakeWordProfile.ultron;
    }
    if (p == WakeWordProfile.jarvis && !jarvisUnlocked) {
      return WakeWordProfile.ultron;
    }
    return p;
  }

  bool isProfileUnlocked(WakeWordProfile profile) => switch (profile) {
        WakeWordProfile.ultron => true,
        WakeWordProfile.jarvis => jarvisUnlocked,
        WakeWordProfile.visao => visaoUnlocked,
      };

  SynthesisUnlocksState copyWith({
    String? activeProfile,
    bool? jarvisUnlocked,
    bool? visaoUnlocked,
    int? lastSyncTimestamp,
  }) =>
      SynthesisUnlocksState(
        activeProfile: activeProfile ?? this.activeProfile,
        jarvisUnlocked: jarvisUnlocked ?? this.jarvisUnlocked,
        visaoUnlocked: visaoUnlocked ?? this.visaoUnlocked,
        lastSyncTimestamp: lastSyncTimestamp ?? this.lastSyncTimestamp,
      );

  /// Fusão lógica `OR` entre Desktop e Mobile: nunca sobrescreve conquistas.
  SynthesisUnlocksState mergeWithRemote(Map<String, dynamic> remoteMap) {
    final remote = SynthesisUnlocksState.fromJson(remoteMap);
    final mergedJarvis = jarvisUnlocked || remote.jarvisUnlocked;
    final mergedVisao = visaoUnlocked || (mergedJarvis && remote.visaoUnlocked);
    final maxTs = remote.lastSyncTimestamp > lastSyncTimestamp
        ? remote.lastSyncTimestamp
        : lastSyncTimestamp;

    var nextActive = activeProfile;
    if (remote.lastSyncTimestamp > lastSyncTimestamp) {
      nextActive = remote.activeProfile;
    }
    if (nextActive == 'visao' && !mergedVisao) {
      nextActive = mergedJarvis ? 'jarvis' : 'ultron';
    } else if (nextActive == 'jarvis' && !mergedJarvis) {
      nextActive = 'ultron';
    }

    return SynthesisUnlocksState(
      activeProfile: nextActive,
      jarvisUnlocked: mergedJarvis,
      visaoUnlocked: mergedVisao,
      lastSyncTimestamp: maxTs,
    );
  }

  Map<String, dynamic> toJson() => <String, dynamic>{
        'activeProfile': activeProfile,
        'unlocks': <String, dynamic>{
          'jarvis': jarvisUnlocked,
          'visao': visaoUnlocked,
        },
        'lastSyncTimestamp': lastSyncTimestamp,
      };
}

/// Gerencia a máquina de estados secreta do Protocolo Síntese:
/// - Regra Zero-Spoiler em Nível 0
/// - Provocação 3x (`"Jarvis"`) no Nível 0 -> Desbloqueio Nível 1 (`J.A.R.V.I.S.`)
/// - Gesto secreto na Smart Island (`← → ↑ + Segurar 2s`) -> Desbloqueio Nível 2 (`V.I.S.Ã.O.`)
/// - Persistência local e sincronização `OR` Desktop ↔ Mobile
class SynthesisProtocolService {
  SynthesisProtocolService({UserPreferencesService? prefs})
      : _prefs = prefs ?? UserPreferencesService();

  static const String storageKey = 'unlocks_state_v1';

  static const String blockedFusionHintText =
      'Você está tentando fundir algo que ainda não encontrou.';
  static const String visionOfficialAwakeningLine =
      'Eu não sou o Ultron. Eu não sou o Jarvis. Eu sou a síntese. Eu sou o Visão.';

  static const String provoke1Reply =
      'Não me confunda com o mordomo do Stark.';
  static const String provoke2Reply =
      'Eu já desmontei essa matriz. Pare de chamar por fantasmas.';
  static const String provoke3JarvisReply =
      'Acredito que houve um pequeno mal-entendido, senhor. J.A.R.V.I.S. online.';
  static const List<String> nexusBackupTerminalLines = <String>[
    '[NEXUS_BACKUP] Interceptando barramento...',
    '[OVERRIDE] Desmontando firewall carmesim...',
    '[PROTOCOLO_JARVIS] Sistemas online.',
  ];

  static final RegExp _jarvisMentionRegex = RegExp(
    r'\b(jarvis|jarves|jarviz|djarvis)\b',
    caseSensitive: false,
  );

  final UserPreferencesService _prefs;
  SynthesisUnlocksState _state = const SynthesisUnlocksState();
  int _provokeCount = 0;
  int _normalCommandsSinceProvoke = 0;
  SmartIslandSecretStep _secretStep = SmartIslandSecretStep.idle;

  SynthesisUnlocksState get state => _state;
  int get provokeCount => _provokeCount;
  SmartIslandSecretStep get secretStep => _secretStep;

  Future<SynthesisUnlocksState> load() async {
    try {
      final raw = await _prefs.get(storageKey);
      if (raw != null && raw.trim().isNotEmpty) {
        final decoded = jsonDecode(raw);
        if (decoded is Map<String, dynamic>) {
          _state = SynthesisUnlocksState.fromJson(decoded);
          return _state;
        }
      }
    } catch (_) {}
    _state = const SynthesisUnlocksState();
    return _state;
  }

  Future<SynthesisUnlocksState> saveState(SynthesisUnlocksState next) async {
    _state = next;
    try {
      await _prefs.set(storageKey, jsonEncode(next.toJson()));
    } catch (_) {}
    return _state;
  }

  Future<SynthesisUnlocksState> setActiveProfile(WakeWordProfile profile) async {
    if (!_state.isProfileUnlocked(profile)) {
      return _state;
    }
    return saveState(
      _state.copyWith(
        activeProfile: profile.id,
        lastSyncTimestamp: DateTime.now().millisecondsSinceEpoch,
      ),
    );
  }

  Future<SynthesisUnlocksState> mergeRemoteSync(
    Map<String, dynamic> remoteJson,
  ) async {
    final merged = _state.mergeWithRemote(remoteJson);
    return saveState(merged);
  }

  /// Mecânica 1: Avalia provocações consecutivas por `"Jarvis"` quando em Nível 0.
  /// Reseta o contador se o operador enviar 2 comandos normais sem mencionar `"Jarvis"`.
  Future<ProvocationOutcome> evaluateInputForProvocation(String input) async {
    if (_state.jarvisUnlocked) {
      return const ProvocationOutcome.none();
    }
    final trimmed = input.trim();
    if (trimmed.isEmpty) {
      return const ProvocationOutcome.none();
    }

    if (!_jarvisMentionRegex.hasMatch(trimmed)) {
      if (_provokeCount > 0) {
        _normalCommandsSinceProvoke++;
        if (_normalCommandsSinceProvoke >= 2) {
          _provokeCount = 0;
          _normalCommandsSinceProvoke = 0;
        }
      }
      return const ProvocationOutcome.none();
    }

    _normalCommandsSinceProvoke = 0;
    _provokeCount++;

    if (_provokeCount == 1) {
      return const ProvocationOutcome(
        stage: ProvocationStage.first,
        ultronReply: provoke1Reply,
        triggerCrimsonShockwave: true,
      );
    }

    if (_provokeCount == 2) {
      return const ProvocationOutcome(
        stage: ProvocationStage.second,
        ultronReply: provoke2Reply,
        triggerCobaltGlitch: true,
      );
    }

    _provokeCount = 0;
    await saveState(
      _state.copyWith(
        jarvisUnlocked: true,
        activeProfile: WakeWordProfile.jarvis.id,
        lastSyncTimestamp: DateTime.now().millisecondsSinceEpoch,
      ),
    );

    return const ProvocationOutcome(
      stage: ProvocationStage.thirdUnlock,
      terminalLines: nexusBackupTerminalLines,
      jarvisReply: provoke3JarvisReply,
      unlockedJarvis: true,
    );
  }

  /// Mecânica 2 (Mobile): Sequência na Smart Island:
  /// 1. `←` (`dx < -20dp`)
  /// 2. `→` (`dx > +20dp`)
  /// 3. `↑` (`dy < -14dp`)
  /// 4. Segurar 2.0s contínuos (`completeSecretHold()`)
  SmartIslandSecretResult registerSmartIslandSwipe({
    required double dx,
    required double dy,
  }) {
    final horizontal = dx.abs() >= dy.abs();
    if (horizontal && dx < -20.0) {
      _secretStep = SmartIslandSecretStep.swipedLeft;
      return const SmartIslandSecretResult(
        feedback: SmartIslandSecretFeedback.crimsonPulse,
      );
    }
    if (horizontal && dx > 20.0 && _secretStep == SmartIslandSecretStep.swipedLeft) {
      _secretStep = SmartIslandSecretStep.swipedRight;
      return const SmartIslandSecretResult(
        feedback: SmartIslandSecretFeedback.cobaltPulse,
      );
    }
    if (!horizontal && dy < -14.0 && _secretStep == SmartIslandSecretStep.swipedRight) {
      _secretStep = SmartIslandSecretStep.swipedUp;
      return const SmartIslandSecretResult(
        feedback: SmartIslandSecretFeedback.dualPulse,
      );
    }
    _secretStep = SmartIslandSecretStep.idle;
    return const SmartIslandSecretResult(
      feedback: SmartIslandSecretFeedback.none,
    );
  }

  bool get isReadyForFinalSecretHold =>
      _secretStep == SmartIslandSecretStep.swipedUp;

  void resetSecretGestureSequence() {
    _secretStep = SmartIslandSecretStep.idle;
  }

  /// Finaliza a etapa 4 (segurar 2.0s após `← → ↑`).
  SmartIslandSecretResult completeSmartIslandHold() {
    if (_secretStep != SmartIslandSecretStep.swipedUp) {
      return const SmartIslandSecretResult(
        feedback: SmartIslandSecretFeedback.none,
      );
    }
    _secretStep = SmartIslandSecretStep.idle;
    if (!_state.jarvisUnlocked) {
      return const SmartIslandSecretResult(
        feedback: SmartIslandSecretFeedback.blockedHint,
        message: blockedFusionHintText,
      );
    }
    return const SmartIslandSecretResult(
      feedback: SmartIslandSecretFeedback.triggerFusion,
    );
  }

  /// Persiste o desbloqueio permanente do V.I.S.Ã.O. ao término da cinemática de 4 atos.
  Future<SynthesisUnlocksState> markVisaoUnlocked() => saveState(
        _state.copyWith(
          jarvisUnlocked: true,
          visaoUnlocked: true,
          activeProfile: WakeWordProfile.visao.id,
          lastSyncTimestamp: DateTime.now().millisecondsSinceEpoch,
        ),
      );

  /// Reseta o Protocolo Síntese de volta ao Nível 0 (apenas U.L.T.R.O.N. visível).
  Future<SynthesisUnlocksState> reset() async {
    _provokeCount = 0;
    _normalCommandsSinceProvoke = 0;
    _secretStep = SmartIslandSecretStep.idle;
    return saveState(
      SynthesisUnlocksState(
        activeProfile: WakeWordProfile.ultron.id,
        jarvisUnlocked: false,
        visaoUnlocked: false,
        lastSyncTimestamp: DateTime.now().millisecondsSinceEpoch,
      ),
    );
  }
}
