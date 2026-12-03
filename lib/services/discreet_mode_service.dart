import 'dart:async';

import 'package:flutter/services.dart';

import 'user_preferences_service.dart';

/// Preferência do operador para o Modo Público / Discreto (Fase 1.2).
enum DiscreetModeSetting {
  auto('auto', 'Automático', 'Auto'),
  manualOn('manual_on', 'Discreto (Silencioso)', 'ON'),
  manualOff('manual_off', 'Sempre Falar', 'OFF');

  const DiscreetModeSetting(this.id, this.label, this.shortLabel);

  final String id;
  final String label;
  final String shortLabel;

  static DiscreetModeSetting fromId(String? raw) {
    final clean = (raw ?? '').trim().toLowerCase();
    for (final v in DiscreetModeSetting.values) {
      if (v.id == clean) return v;
    }
    return DiscreetModeSetting.auto;
  }

  DiscreetModeSetting next() => switch (this) {
        DiscreetModeSetting.auto => DiscreetModeSetting.manualOn,
        DiscreetModeSetting.manualOn => DiscreetModeSetting.manualOff,
        DiscreetModeSetting.manualOff => DiscreetModeSetting.auto,
      };
}

/// Estado avaliado em tempo real do Modo Público / Discreto.
class DiscreetModeState {
  const DiscreetModeState({
    required this.mode,
    required this.effectiveSilent,
    this.headsetConnected = false,
    this.currentWifiSsid = '',
    this.onTrustedWifi = false,
    this.trustedSsids = const [],
    this.ringerSilent = false,
    this.quietHoursEnabled = false,
    this.quietStartHour = 22,
    this.quietEndHour = 7,
    this.inQuietHours = false,
  });

  const DiscreetModeState.initial()
      : mode = DiscreetModeSetting.auto,
        effectiveSilent = false,
        headsetConnected = false,
        currentWifiSsid = '',
        onTrustedWifi = false,
        trustedSsids = const [],
        ringerSilent = false,
        quietHoursEnabled = false,
        quietStartHour = 22,
        quietEndHour = 7,
        inQuietHours = false;

  factory DiscreetModeState.fromMap(Map<Object?, Object?> map) {
    final rawSsids = map['trustedSsids'];
    final ssids = rawSsids is List
        ? rawSsids
            .map((e) => e?.toString().trim() ?? '')
            .where((e) => e.isNotEmpty)
            .toList(growable: false)
        : const <String>[];
    return DiscreetModeState(
      mode: DiscreetModeSetting.fromId(map['mode'] as String?),
      effectiveSilent: map['effectiveSilent'] == true,
      headsetConnected: map['headsetConnected'] == true,
      currentWifiSsid: (map['currentWifiSsid'] as String?) ?? '',
      onTrustedWifi: map['onTrustedWifi'] == true,
      trustedSsids: ssids,
      ringerSilent: map['ringerSilent'] == true,
      quietHoursEnabled: map['quietHoursEnabled'] == true,
      quietStartHour: (map['quietStartHour'] as num?)?.toInt() ?? 22,
      quietEndHour: (map['quietEndHour'] as num?)?.toInt() ?? 7,
      inQuietHours: map['inQuietHours'] == true,
    );
  }

  final DiscreetModeSetting mode;
  final bool effectiveSilent;
  final bool headsetConnected;
  final String currentWifiSsid;
  final bool onTrustedWifi;
  final List<String> trustedSsids;
  final bool ringerSilent;
  final bool quietHoursEnabled;
  final int quietStartHour;
  final int quietEndHour;
  final bool inQuietHours;

  String get statusChipLabel => switch (mode) {
        DiscreetModeSetting.manualOn => 'ON',
        DiscreetModeSetting.manualOff => 'OFF',
        DiscreetModeSetting.auto => effectiveSilent ? 'Auto·Mudo' : 'Auto·Voz',
      };

  DiscreetModeState copyWith({
    DiscreetModeSetting? mode,
    bool? effectiveSilent,
    bool? headsetConnected,
    String? currentWifiSsid,
    bool? onTrustedWifi,
    List<String>? trustedSsids,
    bool? ringerSilent,
    bool? quietHoursEnabled,
    int? quietStartHour,
    int? quietEndHour,
    bool? inQuietHours,
  }) =>
      DiscreetModeState(
        mode: mode ?? this.mode,
        effectiveSilent: effectiveSilent ?? this.effectiveSilent,
        headsetConnected: headsetConnected ?? this.headsetConnected,
        currentWifiSsid: currentWifiSsid ?? this.currentWifiSsid,
        onTrustedWifi: onTrustedWifi ?? this.onTrustedWifi,
        trustedSsids: trustedSsids ?? this.trustedSsids,
        ringerSilent: ringerSilent ?? this.ringerSilent,
        quietHoursEnabled: quietHoursEnabled ?? this.quietHoursEnabled,
        quietStartHour: quietStartHour ?? this.quietStartHour,
        quietEndHour: quietEndHour ?? this.quietEndHour,
        inQuietHours: inQuietHours ?? this.inQuietHours,
      );
}

/// Serviço do Modo Público / Discreto Automático (Fase 1.2).
///
/// Sincroniza preferências e lê sinais reais de hardware (fone com fio/BT e
/// SSID do Wi-Fi de casa) do Android nativo, mantendo avaliação pura determinística
/// para testes unitários e fallback seguro fora do Android.
class DiscreetModeService {
  DiscreetModeService({MethodChannel? channel})
      : _channel = channel ??
            const MethodChannel('com.viniciusnpaula.ultron_mobile/device');

  static const String _prefQuietEnabled = 'discreet_quiet_enabled';
  static const String _prefQuietStart = 'discreet_quiet_start_hour';
  static const String _prefQuietEnd = 'discreet_quiet_end_hour';

  final MethodChannel _channel;
  DiscreetModeState _current = const DiscreetModeState.initial();

  DiscreetModeState get current => _current;

  /// Normaliza um SSID retornado pelo Android (remove aspas delimitadoras).
  static String normalizeSsid(String? raw) {
    var clean = (raw ?? '').trim();
    if (clean.length >= 2 && clean.startsWith('"') && clean.endsWith('"')) {
      clean = clean.substring(1, clean.length - 1).trim();
    }
    if (clean.toLowerCase() == '<unknown ssid>') return '';
    return clean;
  }

  /// Verifica se [now] está dentro da janela configurada `[startHour, endHour)` (ex.: 22h -> 07h).
  static bool isWithinQuietHours({
    required DateTime now,
    required int startHour,
    required int endHour,
  }) {
    final s = startHour.clamp(0, 23);
    final e = endHour.clamp(0, 23);
    if (s == e) return false;
    final h = now.hour;
    if (s < e) {
      return h >= s && h < e;
    }
    // Janela atravessando meia-noite (ex.: 22 -> 7)
    return h >= s || h < e;
  }

  /// Resolve deterministicamente se o TTS deve ser silenciado no ambiente atual.
  ///
  /// - [DiscreetModeSetting.manualOn]: sempre `true` (silencioso).
  /// - [DiscreetModeSetting.manualOff]: sempre `false` (fala liberada).
  /// - [DiscreetModeSetting.auto]: `true` se toque estiver em silêncio/vibra,
  ///   ou se estiver em horário silencioso sem fone conectado, ou se NÃO houver
  ///   fone conectado e o aparelho NÃO estiver em um Wi-Fi confiável.
  static bool resolveEffectiveSilent({
    required DiscreetModeSetting mode,
    required bool headsetConnected,
    required String? currentWifiSsid,
    required List<String> trustedSsids,
    bool ringerSilent = false,
    bool quietHoursEnabled = false,
    int quietStartHour = 22,
    int quietEndHour = 7,
    DateTime? now,
  }) {
    switch (mode) {
      case DiscreetModeSetting.manualOn:
        return true;
      case DiscreetModeSetting.manualOff:
        return false;
      case DiscreetModeSetting.auto:
        if (ringerSilent) return true;
        final inQuiet = quietHoursEnabled &&
            isWithinQuietHours(
              now: now ?? DateTime.now(),
              startHour: quietStartHour,
              endHour: quietEndHour,
            );
        if (inQuiet && !headsetConnected) return true;
        if (headsetConnected) return false;
        final activeSsid = normalizeSsid(currentWifiSsid).toLowerCase();
        if (activeSsid.isNotEmpty) {
          for (final item in trustedSsids) {
            final norm = normalizeSsid(item).toLowerCase();
            if (norm.isNotEmpty && norm == activeSsid) {
              return false;
            }
          }
        }
        return true;
    }
  }

  Future<DiscreetModeState> refresh({DateTime? now}) async {
    try {
      final raw = await _channel.invokeMethod<Map<Object?, Object?>>(
        'getDiscreetModeStatus',
      );
      if (raw != null) {
        final nativeState = DiscreetModeState.fromMap(raw);
        final inQuiet = _current.quietHoursEnabled &&
            isWithinQuietHours(
              now: now ?? DateTime.now(),
              startHour: _current.quietStartHour,
              endHour: _current.quietEndHour,
            );
        final combinedSilent = resolveEffectiveSilent(
          mode: nativeState.mode,
          headsetConnected: nativeState.headsetConnected,
          currentWifiSsid: nativeState.currentWifiSsid,
          trustedSsids: nativeState.trustedSsids,
          ringerSilent: nativeState.ringerSilent,
          quietHoursEnabled: _current.quietHoursEnabled,
          quietStartHour: _current.quietStartHour,
          quietEndHour: _current.quietEndHour,
          now: now,
        );
        _current = nativeState.copyWith(
          quietHoursEnabled: _current.quietHoursEnabled,
          quietStartHour: _current.quietStartHour,
          quietEndHour: _current.quietEndHour,
          inQuietHours: inQuiet,
          effectiveSilent: combinedSilent,
        );
      }
    } catch (_) {
      // Sem bridge nativo (ex.: testes unitários/widget): nunca assumir "rua sem fone" no modo Auto.
      if (_current.mode != DiscreetModeSetting.auto ||
          _current.quietHoursEnabled ||
          _current.ringerSilent) {
        _current = _recomputeFallback(
          _current.mode,
          _current.trustedSsids,
          now: now,
        );
      }
    }
    return _current;
  }

  Future<DiscreetModeState> loadLocalQuietHours(
    UserPreferencesService prefs, {
    DateTime? now,
  }) async {
    try {
      final enabledRaw = await prefs.get(_prefQuietEnabled);
      final startRaw = await prefs.get(_prefQuietStart);
      final endRaw = await prefs.get(_prefQuietEnd);
      final enabled = enabledRaw == 'true';
      final start = (int.tryParse(startRaw ?? '') ?? 22).clamp(0, 23);
      final end = (int.tryParse(endRaw ?? '') ?? 7).clamp(0, 23);
      final inQuiet = enabled &&
          isWithinQuietHours(
            now: now ?? DateTime.now(),
            startHour: start,
            endHour: end,
          );
      _current = _current.copyWith(
        quietHoursEnabled: enabled,
        quietStartHour: start,
        quietEndHour: end,
        inQuietHours: inQuiet,
      );
      if (enabled) {
        _current = _recomputeFallback(
          _current.mode,
          _current.trustedSsids,
          now: now,
        );
      }
    } catch (_) {}
    return _current;
  }

  Future<DiscreetModeState> configureQuietHours({
    required bool enabled,
    required int startHour,
    required int endHour,
    UserPreferencesService? prefs,
    DateTime? now,
  }) async {
    final s = startHour.clamp(0, 23);
    final e = endHour.clamp(0, 23);
    if (prefs != null) {
      try {
        await prefs.set(_prefQuietEnabled, enabled ? 'true' : 'false');
        await prefs.set(_prefQuietStart, '$s');
        await prefs.set(_prefQuietEnd, '$e');
      } catch (_) {}
    }
    final inQuiet = enabled &&
        isWithinQuietHours(
          now: now ?? DateTime.now(),
          startHour: s,
          endHour: e,
        );
    _current = _current.copyWith(
      quietHoursEnabled: enabled,
      quietStartHour: s,
      quietEndHour: e,
      inQuietHours: inQuiet,
    );
    _current = _recomputeFallback(
      _current.mode,
      _current.trustedSsids,
      now: now,
    );
    return _current;
  }

  Future<DiscreetModeState> setMode(DiscreetModeSetting nextMode) async {
    try {
      final raw = await _channel.invokeMethod<Map<Object?, Object?>>(
        'setDiscreetMode',
        {'mode': nextMode.id},
      );
      if (raw != null) {
        _current = DiscreetModeState.fromMap(raw);
        return _current;
      }
    } catch (_) {}
    _current = _recomputeFallback(nextMode, _current.trustedSsids);
    return _current;
  }

  Future<DiscreetModeState> cycleMode() => setMode(_current.mode.next());

  Future<DiscreetModeState> setTrustedSsids(List<String> ssids) async {
    final cleaned = <String>[];
    final seen = <String>{};
    for (final s in ssids) {
      final norm = normalizeSsid(s);
      if (norm.isNotEmpty && seen.add(norm.toLowerCase())) {
        cleaned.add(norm);
      }
    }
    try {
      final raw = await _channel.invokeMethod<Map<Object?, Object?>>(
        'setTrustedHomeSsids',
        {'ssids': cleaned},
      );
      if (raw != null) {
        _current = DiscreetModeState.fromMap(raw);
        return _current;
      }
    } catch (_) {}
    _current = _recomputeFallback(_current.mode, cleaned);
    return _current;
  }

  Future<void> triggerHaptic(String outcome) async {
    try {
      await _channel.invokeMethod<bool>(
        'triggerDeterministicHaptic',
        {'outcome': outcome},
      );
    } catch (_) {}
  }

  Future<void> postSilentSummary({
    required String title,
    required String body,
  }) async {
    final clean = body.trim();
    if (clean.isEmpty) return;
    try {
      await _channel.invokeMethod<bool>('postSilentDiscreetSummary', {
        'title': title,
        'body': clean,
      });
    } catch (_) {}
  }

  DiscreetModeState _recomputeFallback(
    DiscreetModeSetting mode,
    List<String> ssids, {
    DateTime? now,
  }) {
    final activeSsid = normalizeSsid(_current.currentWifiSsid).toLowerCase();
    final onTrusted = activeSsid.isNotEmpty &&
        ssids.any((s) => normalizeSsid(s).toLowerCase() == activeSsid);
    final inQuiet = _current.quietHoursEnabled &&
        isWithinQuietHours(
          now: now ?? DateTime.now(),
          startHour: _current.quietStartHour,
          endHour: _current.quietEndHour,
        );
    final silent = resolveEffectiveSilent(
      mode: mode,
      headsetConnected: _current.headsetConnected,
      currentWifiSsid: _current.currentWifiSsid,
      trustedSsids: ssids,
      ringerSilent: _current.ringerSilent,
      quietHoursEnabled: _current.quietHoursEnabled,
      quietStartHour: _current.quietStartHour,
      quietEndHour: _current.quietEndHour,
      now: now,
    );
    return _current.copyWith(
      mode: mode,
      trustedSsids: ssids,
      onTrustedWifi: onTrusted,
      inQuietHours: inQuiet,
      effectiveSilent: silent,
    );
  }
}
