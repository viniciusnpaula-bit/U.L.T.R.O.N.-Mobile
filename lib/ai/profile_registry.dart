import 'package:flutter/material.dart';

import '../services/speech_text.dart';

/// Acoustic bank synthesis metadata per core (Contract 1.2 & 2.2).
class SfxBankConfig {
  const SfxBankConfig({
    required this.bankId,
    required this.waveform,
    required this.attackRatio,
    required this.releaseRatio,
    required this.rootHz,
    required this.accentHz,
    required this.intervalProfile,
  });

  final String bankId;
  final String waveform;
  final double attackRatio;
  final double releaseRatio;
  final double rootHz;
  final double accentHz;
  final String intervalProfile;

  Map<String, dynamic> toJson() => <String, dynamic>{
        'bankId': bankId,
        'waveform': waveform,
        'attackRatio': attackRatio,
        'releaseRatio': releaseRatio,
        'rootHz': rootHz,
        'accentHz': accentHz,
        'intervalProfile': intervalProfile,
      };
}

/// Normative Obsidian structural palette tokens (Contract 0.5 & 1.2).
class ObsidianPaletteTokens {
  ObsidianPaletteTokens._();

  static const String bgPrimaryHex = '#07090D';
  static const String bgSecondaryHex = '#080A0F';
  static const String surfaceSteelHex = '#252A30';
  static const String borderSteelHex = '#BFC7CE';
  static const double borderAlphaMin = 0.10;
  static const double borderAlphaMax = 0.15;

  static const Color bgPrimary = Color(0xFF07090D);
  static const Color bgSecondary = Color(0xFF080A0F);
  static const Color surfaceSteel = Color(0xFF252A30);
  static const Color borderSteel = Color(0xFFBFC7CE);
}

/// Canonical active-core specification conforming to Contract 1 (`docs/SWARM_CONTRACTS.md`).
class CoreProfileSpec {
  const CoreProfileSpec({
    required this.id,
    required this.wakeProfile,
    required this.displayName,
    required this.shortDockLabel,
    required this.primaryHex,
    required this.glowHex,
    required this.darkHex,
    required this.borderHex,
    required this.primaryColor,
    required this.glowColor,
    required this.darkColor,
    required this.borderColor,
    required this.onlineAnnouncement,
    required this.speakingHudCaption,
    required this.inputPlaceholder,
    required this.fastPathLabel,
    required this.cloudFailoverLabel,
    required this.sfxBank,
    required this.wakeWords,
    required this.forbiddenSubservienceWords,
  });

  final String id;
  final WakeWordProfile wakeProfile;
  final String displayName;
  final String shortDockLabel;
  final String primaryHex;
  final String glowHex;
  final String darkHex;
  final String borderHex;
  final Color primaryColor;
  final Color glowColor;
  final Color darkColor;
  final Color borderColor;
  final String onlineAnnouncement;
  final String speakingHudCaption;
  final String inputPlaceholder;
  final String fastPathLabel;
  final String cloudFailoverLabel;
  final SfxBankConfig sfxBank;
  final List<String> wakeWords;
  final List<String> forbiddenSubservienceWords;

  Map<String, dynamic> toJson() => <String, dynamic>{
        'id': id,
        'displayName': displayName,
        'shortDockLabel': shortDockLabel,
        'primaryHex': primaryHex,
        'glowHex': glowHex,
        'darkHex': darkHex,
        'borderHex': borderHex,
        'onlineAnnouncement': onlineAnnouncement,
        'speakingHudCaption': speakingHudCaption,
        'inputPlaceholder': inputPlaceholder,
        'fastPathLabel': fastPathLabel,
        'cloudFailoverLabel': cloudFailoverLabel,
        'sfxBank': sfxBank.toJson(),
        'wakeWords': wakeWords,
        'forbiddenSubservienceWords': forbiddenSubservienceWords,
      };
}

/// Canonical 3-Core Registry (`ultron`, `jarvis`, `visao`). Zero `E.D.I.T.H.`.
class ProfileRegistry {
  ProfileRegistry._();

  static const String defaultFastPathLabel = 'LOCAL // FAST-PATH';
  static const String defaultCloudFailoverLabel = 'CLOUD // FAILOVER';

  static const Set<String> allowedVaultPrimaryHexes = <String>{
    '#D92332',
    '#3E8FBF',
    '#F5A623',
  };

  static const Set<String> allowedVaultSfxBanks = <String>{
    'ultron_crimson_pulse',
    'jarvis_cobalt_chime',
    'visao_mind_harmonic',
  };

  static const CoreProfileSpec ultron = CoreProfileSpec(
    id: 'ultron',
    wakeProfile: WakeWordProfile.ultron,
    displayName: 'U.L.T.R.O.N.',
    shortDockLabel: 'ULTRON',
    primaryHex: '#D92332',
    glowHex: '#FF4A57',
    darkHex: '#280B10',
    borderHex: '#4D161F',
    primaryColor: Color(0xFFD92332),
    glowColor: Color(0xFFFF4A57),
    darkColor: Color(0xFF280B10),
    borderColor: Color(0xFF4D161F),
    onlineAnnouncement: 'U.L.T.R.O.N. online. Diga logo o que precisa.',
    speakingHudCaption: 'U.L.T.R.O.N. está respondendo.',
    inputPlaceholder: "Diga 'Ultron' ou digite um comando...",
    fastPathLabel: defaultFastPathLabel,
    cloudFailoverLabel: defaultCloudFailoverLabel,
    sfxBank: SfxBankConfig(
      bankId: 'ultron_crimson_pulse',
      waveform: 'sine_subharmonic_pulse',
      attackRatio: 0.10,
      releaseRatio: 0.30,
      rootHz: 659.25,
      accentHz: 987.77,
      intervalProfile: 'minor_fifth_tactical',
    ),
    wakeWords: <String>[
      'ultron',
      'ultrom',
      'outron',
      'oultron',
      'uoltron',
      'hultron',
      'utron',
      'ultrao',
      'ultram',
      'ultran',
      'altron',
    ],
    forbiddenSubservienceWords: <String>['senhor', 'mestre', 'patrão'],
  );

  static const CoreProfileSpec jarvis = CoreProfileSpec(
    id: 'jarvis',
    wakeProfile: WakeWordProfile.jarvis,
    displayName: 'J.A.R.V.I.S.',
    shortDockLabel: 'JARVIS',
    primaryHex: '#3E8FBF',
    glowHex: '#6EC4F7',
    darkHex: '#0D202C',
    borderHex: '#1E4B66',
    primaryColor: Color(0xFF3E8FBF),
    glowColor: Color(0xFF6EC4F7),
    darkColor: Color(0xFF0D202C),
    borderColor: Color(0xFF1E4B66),
    onlineAnnouncement:
        'J.A.R.V.I.S. online, senhor. Todos os sistemas estáveis.',
    speakingHudCaption: 'J.A.R.V.I.S. está falando.',
    inputPlaceholder: "Diga 'Jarvis' ou digite um comando...",
    fastPathLabel: defaultFastPathLabel,
    cloudFailoverLabel: defaultCloudFailoverLabel,
    sfxBank: SfxBankConfig(
      bankId: 'jarvis_cobalt_chime',
      waveform: 'crystalline_sine_third',
      attackRatio: 0.16,
      releaseRatio: 0.40,
      rootHz: 523.25,
      accentHz: 783.99,
      intervalProfile: 'major_fifth_chime',
    ),
    wakeWords: <String>[
      'jarvis',
      'ei jarvis',
      'jarves',
      'jarviz',
      'djarvis',
      'javis',
      'jarvi',
      'yarvis',
      'garvis',
      'jarbas',
    ],
    forbiddenSubservienceWords: <String>[],
  );

  static const CoreProfileSpec visao = CoreProfileSpec(
    id: 'visao',
    wakeProfile: WakeWordProfile.visao,
    displayName: 'V.I.S.Ã.O.',
    shortDockLabel: 'VISÃO',
    primaryHex: '#F5A623',
    glowHex: '#FFD466',
    darkHex: '#2E1E06',
    borderHex: '#61400E',
    primaryColor: Color(0xFFF5A623),
    glowColor: Color(0xFFFFD466),
    darkColor: Color(0xFF2E1E06),
    borderColor: Color(0xFF61400E),
    onlineAnnouncement: 'V.I.S.Ã.O. online. Os sistemas estão em equilíbrio.',
    speakingHudCaption: 'V.I.S.Ã.O. está respondendo.',
    inputPlaceholder: "Diga 'Visão' ou digite um comando...",
    fastPathLabel: defaultFastPathLabel,
    cloudFailoverLabel: defaultCloudFailoverLabel,
    sfxBank: SfxBankConfig(
      bankId: 'visao_mind_harmonic',
      waveform: 'pure_sine_octave_shimmer',
      attackRatio: 0.22,
      releaseRatio: 0.45,
      rootHz: 440.00,
      accentHz: 659.25,
      intervalProfile: 'suspended_fourth_harmonic',
    ),
    wakeWords: <String>[
      'visao',
      'visão',
      'vizao',
      'vizão',
      'vision',
      'vison',
      'fisao',
      'vizaum',
    ],
    forbiddenSubservienceWords: <String>[],
  );

  static const List<CoreProfileSpec> all = <CoreProfileSpec>[
    ultron,
    jarvis,
    visao,
  ];

  static final RegExp _ultronSubservienceVocativeRegex = RegExp(
    r'(,\s*)?\b(?:meu\s+)?(?:senhor|mestre|patr[aã]o)\b(\s*,)?',
    caseSensitive: false,
  );

  static CoreProfileSpec byId(String? rawId) {
    final norm = WakeWord.normalize(rawId ?? '');
    if (norm == 'jarvis') return jarvis;
    if (norm == 'visao' || norm == 'vision' || norm == 'amber') return visao;
    return ultron;
  }

  static CoreProfileSpec forWakeProfile(WakeWordProfile profile) =>
      switch (profile) {
        WakeWordProfile.ultron => ultron,
        WakeWordProfile.jarvis => jarvis,
        WakeWordProfile.visao => visao,
      };

  /// Returns an explicit system directive forbidding subservient terms when `ultron` is active.
  static String buildSubservienceDirective(String? profileId) {
    final spec = byId(profileId);
    if (spec.forbiddenSubservienceWords.isEmpty) return '';
    final joined = spec.forbiddenSubservienceWords.map((w) => '"$w"').join(', ');
    return 'Diretriz de Autonomia (${spec.displayName}): NUNCA utilize termos servis '
        'ou submissos como $joined. Trate o usuário com objetividade tática.';
  }

  /// Strips or rephrases accidental subservient terms (`senhor`, `mestre`, `patrão`)
  /// when `ultron` is active (Contract 1.3).
  static String sanitizeForbiddenSubservience(
    String text, {
    String? profileId,
  }) {
    final spec = byId(profileId);
    if (spec.forbiddenSubservienceWords.isEmpty || text.trim().isEmpty) {
      return text;
    }
    var cleaned = text.replaceAllMapped(_ultronSubservienceVocativeRegex, (m) {
      final hasLeadingComma = m.group(1) != null;
      final hasTrailingComma = m.group(2) != null;
      if (hasLeadingComma && hasTrailingComma) return ', ';
      return ' ';
    });
    cleaned = cleaned
        .replaceAllMapped(RegExp(r'\s+([,.!?;:])'), (m) => m.group(1)!)
        .replaceAllMapped(
          RegExp(r'([,.!?;:])\s*([,.!?;:])'),
          (m) => m.group(1)!,
        )
        .replaceAll(RegExp(r'^\s*[,;:]\s*'), '')
        .replaceAll(RegExp(r'[ \t]{2,}'), ' ')
        .replaceAll(RegExp(r' *\n *'), '\n')
        .trim();
    return cleaned;
  }
}
