import '../ai/profile_registry.dart';

/// Metadados de roteamento de execução por turno para exibição no HUD do Modo Foco.
class ExecutionRouteInfo {
  const ExecutionRouteInfo({
    required this.isLocalFastPath,
    required this.providerLabel,
    required this.latencyMs,
    this.didFailover = false,
  });

  const ExecutionRouteInfo.idle()
      : isLocalFastPath = true,
        providerLabel = 'STANDBY',
        latencyMs = 0,
        didFailover = false;

  static const String fastPathLabel = ProfileRegistry.defaultFastPathLabel;
  static const String cloudFailoverLabel = ProfileRegistry.defaultCloudFailoverLabel;

  final bool isLocalFastPath;
  final String providerLabel;
  final int latencyMs;
  final bool didFailover;

  String get badgeLabel {
    if (isLocalFastPath) {
      return fastPathLabel;
    }
    final cleanProvider =
        providerLabel.trim().isEmpty ? 'AUTO' : providerLabel.trim().toUpperCase();
    return didFailover
        ? 'CLOUD // $cleanProvider · FAILOVER'
        : 'CLOUD // $cleanProvider';
  }
}
