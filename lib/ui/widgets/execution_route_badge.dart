import 'package:flutter/material.dart';

import '../../models/execution_route_info.dart';
import '../theme/ultron_theme.dart';

/// Micro-indicador discreto de rota de execução (`LOCAL // FAST-PATH` ou `CLOUD // [PROVIDER]`).
class ExecutionRouteBadge extends StatelessWidget {
  const ExecutionRouteBadge({
    super.key,
    required this.route,
    required this.personaAccent,
  });

  final ExecutionRouteInfo route;
  final Color personaAccent;

  @override
  Widget build(BuildContext context) {
    final color = route.isLocalFastPath
        ? const Color(0xFF10B981) // Esmeralda fast-path local
        : personaAccent;
    final label = route.latencyMs > 0
        ? '${route.badgeLabel} · ${route.latencyMs}ms'
        : route.badgeLabel;

    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
      decoration: BoxDecoration(
        color: color.withValues(alpha: 0.12),
        borderRadius: BorderRadius.circular(999),
        border: Border.all(color: color.withValues(alpha: 0.35), width: 0.9),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          Container(
            width: 5,
            height: 5,
            decoration: BoxDecoration(
              color: color,
              shape: BoxShape.circle,
            ),
          ),
          const SizedBox(width: 5),
          Flexible(
            child: Text(
              label,
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: UltronTheme.mono.copyWith(
                fontSize: 10,
                fontWeight: FontWeight.w600,
                letterSpacing: 1.6,
                fontFeatures: const [FontFeature.tabularFigures()],
                color: color,
              ),
            ),
          ),
        ],
      ),
    );
  }
}
