import 'dart:convert';

import 'package:flutter/services.dart';

import '../../models/assistant_persona.dart';
import '../../services/speech_text.dart';
import '../../services/user_preferences_service.dart';

/// Direções de swipe configuráveis no Modo Foco.
enum FocusSwipeDirection {
  left('left', 'Deslizar para esquerda', 'Swipe horizontal à esquerda sobre o núcleo.'),
  right('right', 'Deslizar para direita', 'Swipe horizontal à direita sobre o núcleo.'),
  up('up', 'Deslizar para cima', 'Swipe vertical rápido (<180ms) para cima.'),
  down('down', 'Deslizar para baixo', 'Swipe vertical rápido (<180ms) para baixo.');

  const FocusSwipeDirection(this.id, this.label, this.description);

  final String id;
  final String label;
  final String description;
}

/// Ações disponíveis para os gestos direcionais do Modo Foco.
enum FocusDirectionalAction {
  none('none', 'Nenhuma ação'),
  toggleVoice('toggle_voice', 'Ouvir / Pausar microfone'),
  openPersonaRadial('open_persona_radial', 'Abrir seletor radial de núcleos'),
  focusCommandInput('focus_command_input', 'Abrir campo de comando'),
  dismissCard('dismiss_card', 'Recolher card ativo'),
  toggleDiscreetMode('toggle_discreet_mode', 'Alternar Modo Discreto'),
  openTelemetryCard('open_telemetry_card', 'Abrir Telemetria Híbrida'),
  openKnowledgeGraph('open_knowledge_graph', 'Abrir Grafo Obsidian'),
  openShizukuPanel('open_shizuku_panel', 'Abrir Painel Shizuku'),
  openMediaUtilities('open_media_utilities', 'Abrir Mídia, Agenda & Mapas'),
  stopSpeaking('stop_speaking', 'Interromper fala atual (TTS)'),
  openVault('open_vault', 'Abrir Cofre Secreto (Plugin)');

  const FocusDirectionalAction(this.id, this.label);

  final String id;
  final String label;

  static FocusDirectionalAction fromId(
    String? raw, {
    FocusDirectionalAction fallback = FocusDirectionalAction.none,
  }) {
    final clean = (raw ?? '').trim().toLowerCase();
    for (final a in FocusDirectionalAction.values) {
      if (a.id == clean) return a;
    }
    return fallback;
  }
}

/// Modo de ativação secreta do Plugin Cofre (`ultron-vault`).
enum VaultSecretTriggerMode {
  doubleTapOrb('double_tap_orb', 'Toque duplo no Núcleo + botão discreto'),
  tripleTapIsland('triple_tap_island', 'Toque triplo na Smart Island + botão discreto'),
  swipeDownTwice('button_only', 'Somente botão secreto no Modo Foco');

  const VaultSecretTriggerMode(this.id, this.label);

  final String id;
  final String label;

  static VaultSecretTriggerMode fromId(String? raw) {
    final clean = (raw ?? '').trim().toLowerCase();
    for (final m in VaultSecretTriggerMode.values) {
      if (m.id == clean) return m;
    }
    return VaultSecretTriggerMode.doubleTapOrb;
  }
}

/// Configuração persistente dos gestos em 4 direções e atalho secreto do Cofre.
class FocusDirectionalGestureConfig {
  const FocusDirectionalGestureConfig({
    this.left = FocusDirectionalAction.openTelemetryCard,
    this.right = FocusDirectionalAction.openKnowledgeGraph,
    this.up = FocusDirectionalAction.focusCommandInput,
    this.down = FocusDirectionalAction.dismissCard,
    this.vaultTriggerMode = VaultSecretTriggerMode.doubleTapOrb,
  });

  final FocusDirectionalAction left;
  final FocusDirectionalAction right;
  final FocusDirectionalAction up;
  final FocusDirectionalAction down;
  final VaultSecretTriggerMode vaultTriggerMode;

  FocusDirectionalAction actionFor(FocusSwipeDirection dir) => switch (dir) {
        FocusSwipeDirection.left => left,
        FocusSwipeDirection.right => right,
        FocusSwipeDirection.up => up,
        FocusSwipeDirection.down => down,
      };

  FocusDirectionalGestureConfig copyWithDirection(
    FocusSwipeDirection dir,
    FocusDirectionalAction action,
  ) =>
      switch (dir) {
        FocusSwipeDirection.left => FocusDirectionalGestureConfig(
            left: action,
            right: right,
            up: up,
            down: down,
            vaultTriggerMode: vaultTriggerMode,
          ),
        FocusSwipeDirection.right => FocusDirectionalGestureConfig(
            left: left,
            right: action,
            up: up,
            down: down,
            vaultTriggerMode: vaultTriggerMode,
          ),
        FocusSwipeDirection.up => FocusDirectionalGestureConfig(
            left: left,
            right: right,
            up: action,
            down: down,
            vaultTriggerMode: vaultTriggerMode,
          ),
        FocusSwipeDirection.down => FocusDirectionalGestureConfig(
            left: left,
            right: right,
            up: up,
            down: action,
            vaultTriggerMode: vaultTriggerMode,
          ),
      };

  FocusDirectionalGestureConfig copyWithVaultTrigger(
    VaultSecretTriggerMode mode,
  ) =>
      FocusDirectionalGestureConfig(
        left: left,
        right: right,
        up: up,
        down: down,
        vaultTriggerMode: mode,
      );

  Map<String, String> toJson() => {
        'left': left.id,
        'right': right.id,
        'up': up.id,
        'down': down.id,
        'vaultTriggerMode': vaultTriggerMode.id,
      };

  factory FocusDirectionalGestureConfig.fromJson(Map<String, dynamic> map) =>
      FocusDirectionalGestureConfig(
        left: FocusDirectionalAction.fromId(
          map['left'] as String?,
          fallback: FocusDirectionalAction.openTelemetryCard,
        ),
        right: FocusDirectionalAction.fromId(
          map['right'] as String?,
          fallback: FocusDirectionalAction.openKnowledgeGraph,
        ),
        up: FocusDirectionalAction.fromId(
          map['up'] as String?,
          fallback: FocusDirectionalAction.focusCommandInput,
        ),
        down: FocusDirectionalAction.fromId(
          map['down'] as String?,
          fallback: FocusDirectionalAction.dismissCard,
        ),
        vaultTriggerMode: VaultSecretTriggerMode.fromId(
          map['vaultTriggerMode'] as String?,
        ),
      );
}

class FocusDirectionalGestureStore {
  FocusDirectionalGestureStore({UserPreferencesService? prefs})
      : _prefs = prefs ?? UserPreferencesService();

  static const String storageKey = 'focus_directional_gestures_v1';

  final UserPreferencesService _prefs;
  FocusDirectionalGestureConfig _current =
      const FocusDirectionalGestureConfig();

  FocusDirectionalGestureConfig get current => _current;

  Future<FocusDirectionalGestureConfig> load() async {
    try {
      final raw = await _prefs.get(storageKey);
      if (raw != null && raw.trim().isNotEmpty) {
        final decoded = jsonDecode(raw);
        if (decoded is Map<String, dynamic>) {
          _current = FocusDirectionalGestureConfig.fromJson(decoded);
          return _current;
        }
      }
    } catch (_) {}
    _current = const FocusDirectionalGestureConfig();
    return _current;
  }

  Future<FocusDirectionalGestureConfig> save(
    FocusDirectionalGestureConfig config,
  ) async {
    _current = config;
    try {
      await _prefs.set(storageKey, jsonEncode(config.toJson()));
    } catch (_) {}
    return _current;
  }
}

/// Ponte unidirecional Contrato 4 (`Core -> Plugin Cofre`) + canal SoundPool SFX.
abstract final class VaultLauncherBridge {
  static const MethodChannel _deviceChannel =
      MethodChannel('com.viniciusnpaula.ultron_mobile/device');
  static const MethodChannel _sfxChannel =
      MethodChannel('com.viniciusnpaula.ultron_mobile/sfx');

  static String primaryHexFor(AssistantPersona persona) =>
      switch (persona.wakeProfile) {
        WakeWordProfile.jarvis => '#3E8FBF',
        WakeWordProfile.visao => '#F5A623',
        WakeWordProfile.ultron => '#D92332',
      };

  static String sfxBankFor(AssistantPersona persona) =>
      switch (persona.wakeProfile) {
        WakeWordProfile.jarvis => 'jarvis_cobalt_chime',
        WakeWordProfile.visao => 'visao_mind_harmonic',
        WakeWordProfile.ultron => 'ultron_crimson_pulse',
      };

  /// Lança `com.viniciusnpaula.ultron_vault.ACTION_OPEN_VAULT` enviando
  /// ESTRITAMENTE os 3 extras permitidos (`primaryHex`, `sfxBank`, `discreetMode`).
  static Future<bool> openVault({
    required AssistantPersona activePersona,
    required bool discreetMode,
    MethodChannel? channelOverride,
  }) async {
    final ch = channelOverride ?? _deviceChannel;
    try {
      final ok = await ch.invokeMethod<bool>('openVaultPlugin', {
        'primaryHex': primaryHexFor(activePersona),
        'sfxBank': sfxBankFor(activePersona),
        'discreetMode': discreetMode,
      });
      return ok ?? false;
    } catch (_) {
      return false;
    }
  }

  /// Dispara SFX via SoundPool nativo respeitando `sfxBank` e Modo Discreto/DND.
  static Future<bool> playSfx({
    required String event,
    required AssistantPersona activePersona,
    MethodChannel? channelOverride,
  }) async {
    final ch = channelOverride ?? _sfxChannel;
    try {
      final ok = await ch.invokeMethod<bool>('playSfx', {
        'event': event,
        'sfxBank': sfxBankFor(activePersona),
      });
      return ok ?? false;
    } catch (_) {
      return false;
    }
  }
}
