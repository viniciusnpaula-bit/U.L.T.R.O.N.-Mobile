import 'package:flutter/services.dart';

enum ShizukuStateKind {
  notInstalled('not_installed', 'Shizuku não instalado'),
  stopped('stopped', 'Serviço Shizuku parado'),
  needsPermission('needs_permission', 'Autorização pendente'),
  ready('ready', 'Pronto (Privilégios ativos)'),
  unavailable('unavailable', 'Indisponível neste ambiente');

  const ShizukuStateKind(this.id, this.label);
  final String id;
  final String label;

  static ShizukuStateKind fromId(String? raw) {
    final clean = (raw ?? '').trim().toLowerCase();
    for (final v in ShizukuStateKind.values) {
      if (v.id == clean) return v;
    }
    return ShizukuStateKind.unavailable;
  }
}

class ShizukuAvailability {
  const ShizukuAvailability({
    required this.kind,
    required this.available,
    required this.detail,
  });

  const ShizukuAvailability.unavailable([
    this.detail = 'Bridge Shizuku indisponível fora do Android.',
  ])  : kind = ShizukuStateKind.unavailable,
        available = false;

  factory ShizukuAvailability.fromMap(Map<Object?, Object?> map) {
    final kind = ShizukuStateKind.fromId(map['status'] as String?);
    return ShizukuAvailability(
      kind: kind,
      available: map['available'] == true && kind == ShizukuStateKind.ready,
      detail: (map['detail'] as String?) ?? kind.label,
    );
  }

  final ShizukuStateKind kind;
  final bool available;
  final String detail;
}

class ShizukuActionResult {
  const ShizukuActionResult({
    required this.success,
    required this.message,
  });

  final bool success;
  final String message;
}

class ShizukuVoiceCommand {
  const ShizukuVoiceCommand({
    required this.kind,
    this.packageOrApp = '',
    this.enabled = false,
  });

  /// 'mute_notifications' | 'wifi' | 'bluetooth' | 'rotation_lock' | 'force_stop'
  final String kind;
  final String packageOrApp;
  final bool enabled;
}

/// Cliente Flutter fail-closed para ações privilegiadas Android via Shizuku.
class ShizukuBridgeService {
  ShizukuBridgeService({MethodChannel? channel})
      : _channel = channel ??
            const MethodChannel('com.viniciusnpaula.ultron_mobile/device');

  final MethodChannel _channel;

  static const Map<String, String> knownAppPackages = {
    'whatsapp': 'com.whatsapp',
    'instagram': 'com.instagram.android',
    'telegram': 'org.telegram.messenger',
    'chrome': 'com.android.chrome',
    'youtube': 'com.google.android.youtube',
    'spotify': 'com.spotify.music',
    'discord': 'com.discord',
  };

  static String? resolvePackageName(String raw) {
    final clean = raw.trim().toLowerCase();
    if (clean.isEmpty) return null;
    if (knownAppPackages.containsKey(clean)) {
      return knownAppPackages[clean];
    }
    if (RegExp(r'^[a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z0-9_]+)+$').hasMatch(clean)) {
      return clean;
    }
    for (final entry in knownAppPackages.entries) {
      if (clean.contains(entry.key)) return entry.value;
    }
    return null;
  }

  /// Faz parsing determinístico de comandos de voz para ações do Painel Shizuku.
  static ShizukuVoiceCommand? parseVoiceSystemCommand(String rawInput) {
    final lower = rawInput.trim().toLowerCase();
    if (lower.isEmpty) return null;

    if (RegExp(r'\b(travar|bloquear)\s+(a\s+)?rota[cç][aã]o\b').hasMatch(lower)) {
      return const ShizukuVoiceCommand(kind: 'rotation_lock', enabled: true);
    }
    if (RegExp(r'\b(destravar|liberar|desbloquear)\s+(a\s+)?rota[cç][aã]o\b')
        .hasMatch(lower)) {
      return const ShizukuVoiceCommand(kind: 'rotation_lock', enabled: false);
    }

    final muteMatch = RegExp(
      r'\b(silenciar|mutar|reativar|desmutar)\s+notifica[cç][oõ]es\s+(?:do|da|de)\s+([a-z0-9._-]+)',
    ).firstMatch(lower);
    if (muteMatch != null) {
      final verb = muteMatch.group(1) ?? '';
      final target = muteMatch.group(2) ?? '';
      final muted = verb == 'silenciar' || verb == 'mutar';
      return ShizukuVoiceCommand(
        kind: 'mute_notifications',
        packageOrApp: target,
        enabled: muted,
      );
    }

    final killMatch = RegExp(
      r'\b(?:encerrar|matar|fechar)\s+(?:processo\s+(?:do|da)\s+)?([a-z0-9._-]+)(?:\s+em\s+segundo\s+plano)?\b',
    ).firstMatch(lower);
    if (killMatch != null &&
        (lower.contains('segundo plano') ||
            lower.contains('processo') ||
            lower.contains('shizuku'))) {
      return ShizukuVoiceCommand(
        kind: 'force_stop',
        packageOrApp: killMatch.group(1) ?? '',
      );
    }

    if (lower.contains('shizuku') && lower.contains('wi-fi')) {
      return ShizukuVoiceCommand(
        kind: 'wifi',
        enabled: lower.contains('ligar') || lower.contains('ativar'),
      );
    }
    if (lower.contains('shizuku') && lower.contains('bluetooth')) {
      return ShizukuVoiceCommand(
        kind: 'bluetooth',
        enabled: lower.contains('ligar') || lower.contains('ativar'),
      );
    }

    return null;
  }

  Future<ShizukuAvailability> inspectStatus() async {
    try {
      final raw =
          await _channel.invokeMethod<Map<Object?, Object?>>('getShizukuStatus');
      if (raw != null) return ShizukuAvailability.fromMap(raw);
    } catch (_) {}
    return const ShizukuAvailability.unavailable();
  }

  Future<bool> requestPermission() async {
    try {
      return await _channel.invokeMethod<bool>('requestShizukuPermission') ==
          true;
    } catch (_) {
      return false;
    }
  }

  Future<ShizukuActionResult> setAppNotificationsMuted({
    required String packageOrApp,
    required bool muted,
  }) async {
    final pkg = resolvePackageName(packageOrApp);
    if (pkg == null) {
      return const ShizukuActionResult(
        success: false,
        message: 'Pacote ou app inválido para notificações.',
      );
    }
    return _invokeAction('shizukuSetAppNotificationsMuted', {
      'packageName': pkg,
      'muted': muted,
    });
  }

  Future<ShizukuActionResult> setWifiEnabled(bool enabled) =>
      _invokeAction('shizukuSetWifiEnabled', {'enabled': enabled});

  Future<ShizukuActionResult> setBluetoothEnabled(bool enabled) =>
      _invokeAction('shizukuSetBluetoothEnabled', {'enabled': enabled});

  Future<ShizukuActionResult> setRotationLocked(bool locked) =>
      _invokeAction('shizukuSetRotationLocked', {'locked': locked});

  Future<ShizukuActionResult> forceStopPackage(String packageOrApp) async {
    final pkg = resolvePackageName(packageOrApp);
    if (pkg == null) {
      return const ShizukuActionResult(
        success: false,
        message: 'Informe um app ou pacote válido (ex.: whatsapp).',
      );
    }
    return _invokeAction('shizukuForceStopPackage', {'packageName': pkg});
  }

  Future<ShizukuActionResult> _invokeAction(
    String method,
    Map<String, Object?> args,
  ) async {
    try {
      final raw =
          await _channel.invokeMethod<Map<Object?, Object?>>(method, args);
      if (raw != null) {
        return ShizukuActionResult(
          success: raw['success'] == true,
          message: (raw['message'] as String?) ?? 'Operação concluída.',
        );
      }
    } catch (e) {
      return ShizukuActionResult(
        success: false,
        message: 'Falha ao acionar Shizuku: $e',
      );
    }
    return const ShizukuActionResult(
      success: false,
      message: 'Shizuku indisponível no dispositivo atual.',
    );
  }
}
