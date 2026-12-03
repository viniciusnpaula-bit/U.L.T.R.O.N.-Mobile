/// Deterministic offline unit and Ohm's law converter for Mobile Local Fast-Path.
class LocalConversionResult {
  const LocalConversionResult({
    required this.spoken,
    required this.display,
  });

  final String spoken;
  final String display;
}

class LocalUnitConverter {
  LocalUnitConverter._();

  static final RegExp _wattsVoltsRegex = RegExp(
    r'(\d+(?:[.,]\d+)?)\s*(?:w|watts?)\s+(?:em|a|com|na\s+tens[aã]o\s+de)\s+(\d+(?:[.,]\d+)?)\s*(?:v|volts?)\b',
    caseSensitive: false,
  );

  static final RegExp _ampsVoltsRegex = RegExp(
    r'(\d+(?:[.,]\d+)?)\s*(?:a|amp[eé]res?)\s+(?:em|a|com|na\s+tens[aã]o\s+de)\s+(\d+(?:[.,]\d+)?)\s*(?:v|volts?)\b',
    caseSensitive: false,
  );

  static const String _unitGroup =
      r'(cv|hp|kw|w|watts?|quilowatts?|km|metros?|m|cm|mm|pol(?:egadas?)?|kg|g|gramas?|lb|libras?|celsius|fahrenheit|kelvin|°c|ºc|°f|ºf)';

  static final RegExp _directRegex = RegExp(
    '(\\d+(?:[.,]\\d+)?)\\s*$_unitGroup\\s+(?:em|para|pra|equivale\\s+a|s[aã]o)\\s+$_unitGroup\\b',
    caseSensitive: false,
  );

  static final RegExp _reverseRegex = RegExp(
    'quant(?:o|os|as)\\s+$_unitGroup\\s+(?:tem|t[eê]m|s[aã]o|h[aá]\\s+em|em)\\s+(\\d+(?:[.,]\\d+)?)\\s*$_unitGroup\\b',
    caseSensitive: false,
  );

  static double? _parseNum(String raw) =>
      double.tryParse(raw.trim().replaceAll(',', '.'));

  static String _fmt(double value) {
    if ((value - value.roundToDouble()).abs() < 1e-6) {
      return value.round().toString();
    }
    final decimals = value.abs() < 10.0 ? 2 : 1;
    var s = value.toStringAsFixed(decimals);
    s = s.replaceFirst(RegExp(r'\.?0+$'), '');
    return s.replaceAll('.', ',');
  }

  static LocalConversionResult? tryConvert(String rawInput) {
    final text = rawInput.trim().toLowerCase();
    if (text.isEmpty) return null;

    final wv = _wattsVoltsRegex.firstMatch(text);
    if (wv != null) {
      final watts = _parseNum(wv.group(1)!);
      final volts = _parseNum(wv.group(2)!);
      if (watts != null && volts != null && volts > 0) {
        final amps = watts / volts;
        final ampsStr = _fmt(amps);
        return LocalConversionResult(
          spoken:
              '${_fmt(watts)} watts em ${_fmt(volts)} volts dão $ampsStr amperes.',
          display:
              '⚡ ${_fmt(watts)} W ÷ ${_fmt(volts)} V = **$ampsStr A**',
        );
      }
    }

    final av = _ampsVoltsRegex.firstMatch(text);
    if (av != null) {
      final amps = _parseNum(av.group(1)!);
      final volts = _parseNum(av.group(2)!);
      if (amps != null && volts != null) {
        final watts = amps * volts;
        final kw = watts / 1000.0;
        final spoken = watts >= 1000.0
            ? '${_fmt(amps)} amperes em ${_fmt(volts)} volts dão ${_fmt(watts)} watts, ou ${_fmt(kw)} quilowatts.'
            : '${_fmt(amps)} amperes em ${_fmt(volts)} volts dão ${_fmt(watts)} watts.';
        return LocalConversionResult(
          spoken: spoken,
          display:
              '⚡ ${_fmt(amps)} A × ${_fmt(volts)} V = **${_fmt(watts)} W** (${_fmt(kw)} kW)',
        );
      }
    }

    double? value;
    String? fromRaw;
    String? toRaw;
    final direct = _directRegex.firstMatch(text);
    if (direct != null) {
      value = _parseNum(direct.group(1)!);
      fromRaw = direct.group(2);
      toRaw = direct.group(3);
    } else {
      final rev = _reverseRegex.firstMatch(text);
      if (rev != null) {
        toRaw = rev.group(1);
        value = _parseNum(rev.group(2)!);
        fromRaw = rev.group(3);
      }
    }

    if (value == null || fromRaw == null || toRaw == null) return null;
    final from = _normalizeUnit(fromRaw);
    final to = _normalizeUnit(toRaw);
    if (from == null || to == null || from == to) return null;

    final converted = _convertUnits(value, from, to);
    if (converted == null) return null;

    final valStr = _fmt(value);
    final resStr = _fmt(converted);
    return LocalConversionResult(
      spoken:
          '$valStr ${_unitSpoken(from)} equivalem a $resStr ${_unitSpoken(to)}.',
      display:
          '📐 $valStr ${_unitSymbol(from)} = **$resStr ${_unitSymbol(to)}**',
    );
  }

  static String? _normalizeUnit(String raw) => switch (raw.trim().toLowerCase()) {
        'cv' => 'cv',
        'hp' => 'hp',
        'kw' || 'quilowatt' || 'quilowatts' => 'kw',
        'w' || 'watt' || 'watts' => 'w',
        'km' => 'km',
        'm' || 'metro' || 'metros' => 'm',
        'cm' => 'cm',
        'mm' => 'mm',
        'pol' || 'polegada' || 'polegadas' => 'pol',
        'kg' => 'kg',
        'g' || 'grama' || 'gramas' => 'g',
        'lb' || 'libra' || 'libras' => 'lb',
        'celsius' || '°c' || 'ºc' => 'c',
        'fahrenheit' || '°f' || 'ºf' => 'f',
        'kelvin' => 'k',
        _ => null,
      };

  static String _unitSpoken(String unit) => switch (unit) {
        'cv' => 'cavalos-vapor',
        'hp' => 'H P',
        'kw' => 'quilowatts',
        'w' => 'watts',
        'km' => 'quilômetros',
        'm' => 'metros',
        'cm' => 'centímetros',
        'mm' => 'milímetros',
        'pol' => 'polegadas',
        'kg' => 'quilos',
        'g' => 'gramas',
        'lb' => 'libras',
        'c' => 'graus Celsius',
        'f' => 'graus Fahrenheit',
        'k' => 'kelvin',
        _ => unit,
      };

  static String _unitSymbol(String unit) => switch (unit) {
        'cv' => 'CV',
        'hp' => 'HP',
        'kw' => 'kW',
        'w' => 'W',
        'c' => '°C',
        'f' => '°F',
        'k' => 'K',
        _ => unit,
      };

  static double? _convertUnits(double value, String from, String to) {
    const powerWatts = <String, double>{
      'w': 1.0,
      'kw': 1000.0,
      'cv': 735.5,
      'hp': 745.7,
    };
    if (powerWatts.containsKey(from) && powerWatts.containsKey(to)) {
      return value * powerWatts[from]! / powerWatts[to]!;
    }
    const lengthMeters = <String, double>{
      'mm': 0.001,
      'cm': 0.01,
      'm': 1.0,
      'km': 1000.0,
      'pol': 0.0254,
    };
    if (lengthMeters.containsKey(from) && lengthMeters.containsKey(to)) {
      return value * lengthMeters[from]! / lengthMeters[to]!;
    }
    const massGrams = <String, double>{
      'g': 1.0,
      'kg': 1000.0,
      'lb': 453.59237,
    };
    if (massGrams.containsKey(from) && massGrams.containsKey(to)) {
      return value * massGrams[from]! / massGrams[to]!;
    }
    if (const <String>{'c', 'f', 'k'}.contains(from) &&
        const <String>{'c', 'f', 'k'}.contains(to)) {
      final celsius = switch (from) {
        'c' => value,
        'f' => (value - 32.0) * 5.0 / 9.0,
        'k' => value - 273.15,
        _ => value,
      };
      return switch (to) {
        'c' => celsius,
        'f' => celsius * 9.0 / 5.0 + 32.0,
        'k' => celsius + 273.15,
        _ => celsius,
      };
    }
    return null;
  }
}
