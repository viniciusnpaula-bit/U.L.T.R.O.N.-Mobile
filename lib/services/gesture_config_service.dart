import 'dart:convert';

import 'user_preferences_service.dart';

/// Slots táteis configuráveis no Modo Foco / Minimalista.
enum GestureSlot {
  coreShortTap(
    'core_short_tap',
    'Toque curto no Núcleo',
    'Ativação rápida por toque único sobre o CoreOrb.',
  ),
  coreLongPress(
    'core_long_press',
    'Toque longo no Núcleo',
    'Manter o dedo pressionado sobre o CoreOrb.',
  ),
  coreVerticalDrag(
    'core_vertical_drag',
    'Arraste vertical no Núcleo',
    'Deslizar para cima ou para baixo a partir do CoreOrb.',
  ),
  cardPullDown(
    'card_pull_down',
    'Puxar card para baixo',
    'Arraste na alça superior do card do Palco Central.',
  );

  const GestureSlot(this.id, this.label, this.description);

  final String id;
  final String label;
  final String description;
}

/// Ações mapeáveis aos gestos do Modo Foco.
enum GestureAction {
  toggleVoice('toggle_voice', 'Ouvir / Pausar microfone'),
  openPersonaRadial('open_persona_radial', 'Abrir seletor radial de personas'),
  focusCommandInput('focus_command_input', 'Abrir campo de comando e teclado'),
  dismissCard('dismiss_card', 'Fechar card e retornar ao repouso'),
  toggleDiscreetMode('toggle_discreet_mode', 'Alternar Modo Discreto'),
  openTelemetryCard('open_telemetry_card', 'Abrir Telemetria Híbrida'),
  openKnowledgeGraph('open_knowledge_graph', 'Abrir Grafo de Conhecimento'),
  openShizukuPanel('open_shizuku_panel', 'Abrir Painel Shizuku'),
  stopSpeaking('stop_speaking', 'Interromper fala atual (TTS)'),
  toggleFocusMode('toggle_focus_mode', 'Sair / Entrar no Modo Foco');

  const GestureAction(this.id, this.label);

  final String id;
  final String label;

  static GestureAction? tryFromId(String? raw) {
    final clean = (raw ?? '').trim().toLowerCase();
    for (final a in GestureAction.values) {
      if (a.id == clean) return a;
    }
    return null;
  }
}

/// Configuração imutável dos 4 gestos configuráveis do Modo Foco.
class GestureConfig {
  const GestureConfig({
    this.coreShortTap = GestureAction.toggleVoice,
    this.coreLongPress = GestureAction.openPersonaRadial,
    this.coreVerticalDrag = GestureAction.focusCommandInput,
    this.cardPullDown = GestureAction.dismissCard,
  });

  final GestureAction coreShortTap;
  final GestureAction coreLongPress;
  final GestureAction coreVerticalDrag;
  final GestureAction cardPullDown;

  GestureAction actionFor(GestureSlot slot) => switch (slot) {
        GestureSlot.coreShortTap => coreShortTap,
        GestureSlot.coreLongPress => coreLongPress,
        GestureSlot.coreVerticalDrag => coreVerticalDrag,
        GestureSlot.cardPullDown => cardPullDown,
      };

  GestureConfig copyWithSlot(GestureSlot slot, GestureAction action) =>
      switch (slot) {
        GestureSlot.coreShortTap => GestureConfig(
            coreShortTap: action,
            coreLongPress: coreLongPress,
            coreVerticalDrag: coreVerticalDrag,
            cardPullDown: cardPullDown,
          ),
        GestureSlot.coreLongPress => GestureConfig(
            coreShortTap: coreShortTap,
            coreLongPress: action,
            coreVerticalDrag: coreVerticalDrag,
            cardPullDown: cardPullDown,
          ),
        GestureSlot.coreVerticalDrag => GestureConfig(
            coreShortTap: coreShortTap,
            coreLongPress: coreLongPress,
            coreVerticalDrag: action,
            cardPullDown: cardPullDown,
          ),
        GestureSlot.cardPullDown => GestureConfig(
            coreShortTap: coreShortTap,
            coreLongPress: coreLongPress,
            coreVerticalDrag: coreVerticalDrag,
            cardPullDown: action,
          ),
      };

  Map<String, String> toJson() => {
        GestureSlot.coreShortTap.id: coreShortTap.id,
        GestureSlot.coreLongPress.id: coreLongPress.id,
        GestureSlot.coreVerticalDrag.id: coreVerticalDrag.id,
        GestureSlot.cardPullDown.id: cardPullDown.id,
      };

  factory GestureConfig.fromJson(Map<String, dynamic> map) => GestureConfig(
        coreShortTap:
            GestureAction.tryFromId(map[GestureSlot.coreShortTap.id] as String?) ??
                GestureAction.toggleVoice,
        coreLongPress:
            GestureAction.tryFromId(map[GestureSlot.coreLongPress.id] as String?) ??
                GestureAction.openPersonaRadial,
        coreVerticalDrag: GestureAction.tryFromId(
              map[GestureSlot.coreVerticalDrag.id] as String?,
            ) ??
            GestureAction.focusCommandInput,
        cardPullDown:
            GestureAction.tryFromId(map[GestureSlot.cardPullDown.id] as String?) ??
                GestureAction.dismissCard,
      );

  @override
  bool operator ==(Object other) =>
      other is GestureConfig &&
      other.coreShortTap == coreShortTap &&
      other.coreLongPress == coreLongPress &&
      other.coreVerticalDrag == coreVerticalDrag &&
      other.cardPullDown == cardPullDown;

  @override
  int get hashCode =>
      Object.hash(coreShortTap, coreLongPress, coreVerticalDrag, cardPullDown);
}

/// Serviço persistente de mapeamento de gestos do Modo Foco via [UserPreferencesService].
class GestureConfigService {
  GestureConfigService({UserPreferencesService? prefs})
      : _prefs = prefs ?? UserPreferencesService();

  static const String storageKey = 'focus_gesture_config_v1';

  final UserPreferencesService _prefs;
  GestureConfig _current = const GestureConfig();

  GestureConfig get current => _current;

  Future<GestureConfig> load() async {
    try {
      final raw = await _prefs.get(storageKey);
      if (raw != null && raw.trim().isNotEmpty) {
        final decoded = jsonDecode(raw);
        if (decoded is Map<String, dynamic>) {
          _current = GestureConfig.fromJson(decoded);
          return _current;
        }
      }
    } catch (_) {}
    _current = const GestureConfig();
    return _current;
  }

  Future<GestureConfig> save(GestureConfig config) async {
    _current = config;
    try {
      await _prefs.set(storageKey, jsonEncode(config.toJson()));
    } catch (_) {}
    return _current;
  }

  Future<GestureConfig> updateSlot(
    GestureSlot slot,
    GestureAction action,
  ) =>
      save(_current.copyWithSlot(slot, action));

  Future<GestureConfig> resetDefaults() => save(const GestureConfig());
}
