import 'dart:math' as math;

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../../models/assistant_persona.dart';
import '../theme/ultron_theme.dart';

/// Seletor radial discreto exibido SOMENTE após Nível 1 (`J.A.R.V.I.S.`) desbloqueado.
/// Suporta 2 ou 3 núcleos conforme o progresso do Protocolo Síntese (Zero-Spoiler).
class PersonaRadialOverlay extends StatelessWidget {
  const PersonaRadialOverlay({
    super.key,
    required this.activePersona,
    required this.unlockedPersonas,
    required this.onSelect,
    required this.onDismiss,
    this.onReplaySynthesis,
  });

  final AssistantPersona activePersona;
  final List<AssistantPersona> unlockedPersonas;
  final ValueChanged<AssistantPersona> onSelect;
  final VoidCallback onDismiss;
  final VoidCallback? onReplaySynthesis;

  @override
  Widget build(BuildContext context) {
    final personas = unlockedPersonas.isEmpty
        ? const <AssistantPersona>[AssistantPersona.ultron]
        : unlockedPersonas;

    final angles = switch (personas.length) {
      1 => const <double>[-math.pi / 2],
      2 => const <double>[math.pi, 0.0],
      _ => const <double>[
          -math.pi * 0.75,
          -math.pi * 0.25,
          math.pi * 0.5,
        ],
    };

    return GestureDetector(
      key: const Key('persona_radial_backdrop'),
      onTap: onDismiss,
      behavior: HitTestBehavior.opaque,
      child: Container(
        color: const Color(0xCC06070A),
        child: Center(
          child: GestureDetector(
            onTap: () {},
            child: SizedBox(
              width: 288,
              height: 288,
              child: Stack(
                alignment: Alignment.center,
                children: [
                  Container(
                    width: 210,
                    height: 210,
                    decoration: BoxDecoration(
                      shape: BoxShape.circle,
                      border: Border.all(
                        color: activePersona.accentColor.withValues(alpha: 0.35),
                        width: 1.2,
                      ),
                      color: const Color(0xFF0C0E14).withValues(alpha: 0.85),
                    ),
                  ),
                  Column(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Material(
                        color: const Color(0xFF141821),
                        shape: const CircleBorder(),
                        child: InkWell(
                          key: const Key('persona_radial_close'),
                          customBorder: const CircleBorder(),
                          onTap: onDismiss,
                          child: SizedBox(
                            width: 56,
                            height: 56,
                            child: Column(
                              mainAxisAlignment: MainAxisAlignment.center,
                              children: [
                                const Icon(
                                  Icons.close_rounded,
                                  size: 18,
                                  color: UltronColors.textPrimary,
                                ),
                                Text(
                                  'FECHAR',
                                  style: UltronTheme.mono.copyWith(
                                    fontSize: 8,
                                    color: UltronColors.textMuted,
                                  ),
                                ),
                              ],
                            ),
                          ),
                        ),
                      ),
                      if (onReplaySynthesis != null) ...[
                        const SizedBox(height: 6),
                        TextButton.icon(
                          key: const Key('radial_replay_synthesis_btn'),
                          onPressed: () {
                            onDismiss();
                            onReplaySynthesis!();
                          },
                          icon: const Icon(
                            Icons.auto_awesome_rounded,
                            size: 13,
                            color: Color(0xFFF5A623),
                          ),
                          label: Text(
                            'Rever Síntese',
                            style: UltronTheme.mono.copyWith(
                              fontSize: 9.5,
                              color: const Color(0xFFF5A623),
                            ),
                          ),
                        ),
                      ],
                    ],
                  ),
                  for (var i = 0; i < personas.length && i < angles.length; i++)
                    _buildQuadrantNode(personas[i], angles[i]),
                ],
              ),
            ),
          ),
        ),
      ),
    );
  }

  Widget _buildQuadrantNode(AssistantPersona persona, double angle) {
    const radius = 98.0;
    final dx = math.cos(angle) * radius;
    final dy = math.sin(angle) * radius;
    final isSelected = persona.wakeProfile == activePersona.wakeProfile;

    return Transform.translate(
      offset: Offset(dx, dy),
      child: Material(
        color: isSelected ? persona.accentDark : const Color(0xFF11151E),
        borderRadius: BorderRadius.circular(20),
        child: InkWell(
          key: Key('radial_persona_${persona.wakeProfile.id}'),
          borderRadius: BorderRadius.circular(20),
          onTap: () {
            HapticFeedback.selectionClick();
            onSelect(persona);
          },
          child: Container(
            constraints: const BoxConstraints(minWidth: 104, minHeight: 54),
            padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 10),
            decoration: BoxDecoration(
              borderRadius: BorderRadius.circular(20),
              border: Border.all(
                color: isSelected
                    ? persona.accentColor
                    : persona.accentColor.withValues(alpha: 0.42),
                width: isSelected ? 1.5 : 1.0,
              ),
            ),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                Row(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    Container(
                      width: 8,
                      height: 8,
                      decoration: BoxDecoration(
                        color: persona.accentColor,
                        shape: BoxShape.circle,
                      ),
                    ),
                    const SizedBox(width: 6),
                    Text(
                      persona.displayName,
                      style: UltronTheme.mono.copyWith(
                        fontSize: 11,
                        fontWeight: FontWeight.w700,
                        color: UltronColors.textPrimary,
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: 2),
                Text(
                  persona.themeName,
                  style: TextStyle(
                    fontSize: 10,
                    color: isSelected
                        ? persona.accentColor
                        : UltronColors.textMuted,
                  ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}
