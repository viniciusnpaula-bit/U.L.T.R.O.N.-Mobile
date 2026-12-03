/// Shared accent-folding and phrase-normalization helpers for Brazilian
/// Portuguese voice matching, barge-in detection, corrections, and shortcuts.
class PtBrTextNormalizer {
  PtBrTextNormalizer._();

  static const Map<String, String> _diacriticMap = <String, String>{
    'á': 'a',
    'à': 'a',
    'â': 'a',
    'ã': 'a',
    'ä': 'a',
    'é': 'e',
    'è': 'e',
    'ê': 'e',
    'ë': 'e',
    'í': 'i',
    'ì': 'i',
    'î': 'i',
    'ï': 'i',
    'ó': 'o',
    'ò': 'o',
    'ô': 'o',
    'õ': 'o',
    'ö': 'o',
    'ú': 'u',
    'ù': 'u',
    'û': 'u',
    'ü': 'u',
    'ç': 'c',
    'ñ': 'n',
  };

  /// Returns a lowercase ASCII string with the exact same character length as
  /// [text], folding Portuguese diacritics 1:1 and replacing punctuation with
  /// spaces.
  static String foldSameLength(String text) {
    final lower = text.toLowerCase();
    final buffer = StringBuffer();
    for (var i = 0; i < lower.length; i++) {
      final ch = _diacriticMap[lower[i]] ?? lower[i];
      final code = ch.codeUnitAt(0);
      final isAlphaNum =
          (code >= 97 && code <= 122) || (code >= 48 && code <= 57);
      buffer.write(isAlphaNum ? ch : ' ');
    }
    return buffer.toString();
  }

  /// Normalizes [text] into collapsed lowercase ASCII words.
  static String normalizePhrase(String text) {
    return foldSameLength(text).replaceAll(RegExp(r'\s+'), ' ').trim();
  }
}

/// Deterministic parser for short spoken confirmation replies in PT-BR.
///
/// Returns `true` for clear approvals ("sim", "confirmo", "pode ligar"),
/// `false` for clear cancellations ("não", "cancela", "abortar"), or `null`
/// when the transcript is ambiguous or background noise.
class VoiceConfirmationParser {
  VoiceConfirmationParser._();

  static const Set<String> _negativePhrases = <String>{
    'nao',
    'n',
    'cancela',
    'cancelar',
    'cancelado',
    'negativo',
    'abortar',
    'aborta',
    'para',
    'pare',
    'parar',
    'deixa',
    'deixa quieto',
    'nao liga',
    'nao ligar',
    'nao ligue',
    'nao quero',
    'esquece',
    'esqueca',
    'nunca',
    'recusar',
    'rejeitar',
  };

  static const Set<String> _affirmativePhrases = <String>{
    'sim',
    's',
    'confirmo',
    'confirmar',
    'confirmado',
    'pode ligar',
    'pode',
    'pode ir',
    'pode fazer',
    'liga',
    'ligue',
    'ligar',
    'autorizo',
    'autorizar',
    'aprovo',
    'aprovar',
    'aprovado',
    'ok',
    'okei',
    'okay',
    'afirmativo',
    'positivo',
    'manda',
    'manda ver',
    'vai',
    'isso',
    'claro',
    'com certeza',
    'fechado',
  };

  static bool? parse(String transcript) {
    final normalized = PtBrTextNormalizer.normalizePhrase(transcript);
    if (normalized.isEmpty) return null;

    if (_negativePhrases.contains(normalized)) return false;
    final words = normalized.split(' ');
    if (words.first == 'nao' ||
        words.any((w) =>
            w == 'cancela' ||
            w == 'cancelar' ||
            w == 'abortar' ||
            w == 'negativo')) {
      return false;
    }

    if (_affirmativePhrases.contains(normalized)) return true;
    for (final phrase in _affirmativePhrases) {
      if (phrase.contains(' ') && normalized.contains(phrase)) {
        return true;
      }
    }
    if (words.first == 'sim' ||
        words.first == 'confirmo' ||
        words.first == 'aprovar' ||
        words.first == 'ok') {
      return true;
    }
    return null;
  }
}
