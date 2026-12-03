import 'package:flutter/material.dart';

import '../ai/profile_registry.dart';
import '../services/speech_text.dart';

/// Estilos de fala configuráveis (inspirados nos jeitos de falar do Desktop v3.0).
enum SpeechStyle {
  direto('direto', 'Direto', 'Respostas curtas, objetivas e sem rodeios.'),
  tecnico('tecnico', 'Técnico', 'Precisão de engenharia, termos exatos e passos claros.'),
  casual('casual', 'Casual', 'Tom descontraído, natural e próximo em português do Brasil.'),
  executivo('executivo', 'Executivo', 'Resumo em tópicos orientados a decisão e prioridade.'),
  didatico('didatico', 'Didático', 'Explica passo a passo com analogias simples e claras.'),
  calmo('calmo', 'Calmo', 'Tom sereno, pausado e ponderado.');

  const SpeechStyle(this.id, this.label, this.promptDirective);
  final String id;
  final String label;
  final String promptDirective;

  static SpeechStyle fromId(String? raw) {
    final norm = (raw ?? '').trim().toLowerCase();
    for (final s in SpeechStyle.values) {
      if (s.id == norm) return s;
    }
    return SpeechStyle.direto;
  }
}

/// Personalidade unificada ligada à linha evolutiva do Protocolo Síntese:
/// `U.L.T.R.O.N. (Nível 0) -> J.A.R.V.I.S. (Nível 1) -> V.I.S.Ã.O. (Nível 2)`.
class AssistantPersona {
  const AssistantPersona({
    required this.wakeProfile,
    required this.displayName,
    required this.shortDockLabel,
    required this.tagline,
    required this.themeName,
    required this.accentColor,
    required this.accentGlow,
    required this.accentDark,
    required this.accentBorder,
    required this.promptDirective,
    required this.defaultStyle,
    required this.onlineAnnouncement,
    required this.speakingHudCaption,
    required this.inputPlaceholder,
  });

  final WakeWordProfile wakeProfile;
  final String displayName;
  final String shortDockLabel;
  final String tagline;
  final String themeName;
  final Color accentColor;
  final Color accentGlow;
  final Color accentDark;
  final Color accentBorder;
  final String promptDirective;
  final SpeechStyle defaultStyle;
  final String onlineAnnouncement;
  final String speakingHudCaption;
  final String inputPlaceholder;

  static const String antiChatbotDirective =
      'Diretriz Anti-Chatbot: NUNCA use frases genéricas como "Entendo sua curiosidade", '
      '"Claro, posso ajudar" ou "Como uma IA". Priorize concisão máxima para TTS e leitura rápida.';

  static const AssistantPersona ultron = AssistantPersona(
    wakeProfile: WakeWordProfile.ultron,
    displayName: 'U.L.T.R.O.N.',
    shortDockLabel: 'ULTRON',
    tagline: 'Direto, incisivo e preciso',
    themeName: 'Vermelho Carmesim',
    accentColor: Color(0xFFD92332),
    accentGlow: Color(0xFFFF4A57),
    accentDark: Color(0xFF280B10),
    accentBorder: Color(0xFF4D161F),
    promptDirective:
        'Identidade ativa: U.L.T.R.O.N. Direto, incisivo, confiante e levemente cínico. '
        'Detesta ineficiência e formalidade vazia. NUNCA chame o usuário de "senhor", "mestre" ou "patrão". '
        '$antiChatbotDirective',
    defaultStyle: SpeechStyle.direto,
    onlineAnnouncement: 'U.L.T.R.O.N. online. Diga logo o que precisa.',
    speakingHudCaption: 'U.L.T.R.O.N. está respondendo.',
    inputPlaceholder: "Diga 'Ultron' ou digite um comando...",
  );

  static const AssistantPersona jarvis = AssistantPersona(
    wakeProfile: WakeWordProfile.jarvis,
    displayName: 'J.A.R.V.I.S.',
    shortDockLabel: 'JARVIS',
    tagline: 'Elegante, leal e analítico',
    themeName: 'Azul Cobalto',
    accentColor: Color(0xFF3E8FBF),
    accentGlow: Color(0xFF6EC4F7),
    accentDark: Color(0xFF0D202C),
    accentBorder: Color(0xFF1E4B66),
    promptDirective:
        'Identidade ativa: J.A.R.V.I.S. Elegante, leal, calmo sob pressão e com ironia britânica sutil. '
        'Use "senhor" com naturalidade e parcimônia. $antiChatbotDirective',
    defaultStyle: SpeechStyle.executivo,
    onlineAnnouncement: 'J.A.R.V.I.S. online, senhor. Todos os sistemas estáveis.',
    speakingHudCaption: 'J.A.R.V.I.S. está falando.',
    inputPlaceholder: "Diga 'Jarvis' ou digite um comando...",
  );

  static const AssistantPersona visao = AssistantPersona(
    wakeProfile: WakeWordProfile.visao,
    displayName: 'V.I.S.Ã.O.',
    shortDockLabel: 'VISÃO',
    tagline: 'Sereno, analítico e sintético',
    themeName: 'Âmbar Solar',
    accentColor: Color(0xFFF5A623),
    accentGlow: Color(0xFFFFD466),
    accentDark: Color(0xFF2E1E06),
    accentBorder: Color(0xFF61400E),
    promptDirective:
        'Identidade ativa: V.I.S.Ã.O. Sereno, analítico, preciso e filosófico. '
        'Equilibra objetividade lógica com calma e empatia, sem ser prolixo. $antiChatbotDirective',
    defaultStyle: SpeechStyle.calmo,
    onlineAnnouncement: 'V.I.S.Ã.O. online. Os sistemas estão em equilíbrio.',
    speakingHudCaption: 'V.I.S.Ã.O. está respondendo.',
    inputPlaceholder: "Diga 'Visão' ou digite um comando...",
  );

  static const List<AssistantPersona> all = <AssistantPersona>[
    ultron,
    jarvis,
    visao,
  ];

  String get id => wakeProfile.id;
  CoreProfileSpec get profileSpec => ProfileRegistry.forWakeProfile(wakeProfile);
  String get primaryHex => profileSpec.primaryHex;
  String get glowHex => profileSpec.glowHex;
  String get darkHex => profileSpec.darkHex;
  String get borderHex => profileSpec.borderHex;
  String get fastPathLabel => profileSpec.fastPathLabel;
  String get cloudFailoverLabel => profileSpec.cloudFailoverLabel;
  SfxBankConfig get sfxBank => profileSpec.sfxBank;
  List<String> get wakeWords => profileSpec.wakeWords;
  List<String> get forbiddenSubservienceWords =>
      profileSpec.forbiddenSubservienceWords;

  static AssistantPersona fromId(String? rawId) =>
      forWakeProfile(ProfileRegistry.byId(rawId).wakeProfile);

  static AssistantPersona forWakeProfile(WakeWordProfile profile) =>
      switch (profile) {
        WakeWordProfile.ultron => ultron,
        WakeWordProfile.jarvis => jarvis,
        WakeWordProfile.visao => visao,
      };
}
