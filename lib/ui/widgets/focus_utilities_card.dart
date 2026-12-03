import 'package:flutter/material.dart';

import '../../services/device_control_service.dart';
import '../theme/ultron_theme.dart';

/// Card ergonômico para uma mão reunindo Mídia, Agenda/Notas e Mapas no Modo Foco.
class FocusUtilitiesCard extends StatefulWidget {
  const FocusUtilitiesCard({
    super.key,
    required this.accentColor,
    required this.upcomingEvents,
    required this.onMediaAction,
    required this.onAdjustVolume,
    required this.onSaveQuickNote,
    required this.onRefreshCalendar,
    required this.onNavigateMaps,
  });

  final Color accentColor;
  final List<CalendarEvent> upcomingEvents;
  final ValueChanged<String> onMediaAction;
  final ValueChanged<String> onAdjustVolume;
  final ValueChanged<String> onSaveQuickNote;
  final VoidCallback onRefreshCalendar;
  final ValueChanged<String> onNavigateMaps;

  @override
  State<FocusUtilitiesCard> createState() => _FocusUtilitiesCardState();
}

class _FocusUtilitiesCardState extends State<FocusUtilitiesCard> {
  final TextEditingController _noteCtrl = TextEditingController();
  final TextEditingController _mapsCtrl = TextEditingController();

  @override
  void dispose() {
    _noteCtrl.dispose();
    _mapsCtrl.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return SingleChildScrollView(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          // 1. Mídia com alvos >= 44dp
          Container(
            padding: const EdgeInsets.all(10),
            decoration: BoxDecoration(
              color: const Color(0xFF0A0D13),
              borderRadius: BorderRadius.circular(12),
              border: Border.all(color: UltronColors.border),
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  'MÍDIA & ÁUDIO',
                  style: UltronTheme.mono.copyWith(
                    fontSize: 10,
                    color: widget.accentColor,
                    fontWeight: FontWeight.w700,
                  ),
                ),
                const SizedBox(height: 8),
                Row(
                  mainAxisAlignment: MainAxisAlignment.spaceBetween,
                  children: [
                    _TouchActionButton(
                      icon: Icons.skip_previous_rounded,
                      label: 'Ant',
                      onTap: () => widget.onMediaAction('previous'),
                    ),
                    _TouchActionButton(
                      icon: Icons.play_arrow_rounded,
                      label: 'Play',
                      highlighted: true,
                      accentColor: widget.accentColor,
                      onTap: () => widget.onMediaAction('play_pause'),
                    ),
                    _TouchActionButton(
                      icon: Icons.skip_next_rounded,
                      label: 'Próx',
                      onTap: () => widget.onMediaAction('next'),
                    ),
                    _TouchActionButton(
                      icon: Icons.volume_down_rounded,
                      label: 'Vol -',
                      onTap: () => widget.onAdjustVolume('down'),
                    ),
                    _TouchActionButton(
                      icon: Icons.volume_up_rounded,
                      label: 'Vol +',
                      onTap: () => widget.onAdjustVolume('up'),
                    ),
                  ],
                ),
              ],
            ),
          ),
          const SizedBox(height: 10),
          // 2. Agenda & Notas Rápidas
          Container(
            padding: const EdgeInsets.all(10),
            decoration: BoxDecoration(
              color: const Color(0xFF0A0D13),
              borderRadius: BorderRadius.circular(12),
              border: Border.all(color: UltronColors.border),
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    Expanded(
                      child: Text(
                        'AGENDA & NOTA RÁPIDA',
                        style: UltronTheme.mono.copyWith(
                          fontSize: 10,
                          color: widget.accentColor,
                          fontWeight: FontWeight.w700,
                        ),
                      ),
                    ),
                    IconButton(
                      visualDensity: VisualDensity.compact,
                      tooltip: 'Atualizar agenda',
                      onPressed: widget.onRefreshCalendar,
                      icon: const Icon(
                        Icons.event_available_rounded,
                        size: 16,
                        color: UltronColors.textSecondary,
                      ),
                    ),
                  ],
                ),
                if (widget.upcomingEvents.isEmpty)
                  const Text(
                    'Sem compromissos próximos carregados.',
                    style: TextStyle(
                      color: UltronColors.textMuted,
                      fontSize: 11.5,
                    ),
                  )
                else
                  for (final ev in widget.upcomingEvents.take(3))
                    Padding(
                      padding: const EdgeInsets.only(bottom: 4),
                      child: Text(
                        ev.formatLine(),
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: const TextStyle(
                          color: UltronColors.textPrimary,
                          fontSize: 12,
                        ),
                      ),
                    ),
                const SizedBox(height: 8),
                Row(
                  children: [
                    Expanded(
                      child: TextField(
                        controller: _noteCtrl,
                        style: const TextStyle(
                          color: UltronColors.textPrimary,
                          fontSize: 12.5,
                        ),
                        decoration: const InputDecoration(
                          isDense: true,
                          hintText: 'Anotar direto no Obsidian...',
                          hintStyle: TextStyle(color: UltronColors.textMuted),
                          contentPadding: EdgeInsets.symmetric(
                            horizontal: 10,
                            vertical: 10,
                          ),
                          filled: true,
                          fillColor: Color(0xFF07080B),
                          border: OutlineInputBorder(),
                        ),
                      ),
                    ),
                    const SizedBox(width: 6),
                    SizedBox(
                      height: 44,
                      child: ElevatedButton(
                        style: ElevatedButton.styleFrom(
                          backgroundColor: widget.accentColor,
                          foregroundColor: UltronTheme.onAccentFor(
                            widget.accentColor,
                          ),
                          padding: const EdgeInsets.symmetric(horizontal: 12),
                        ),
                        onPressed: () {
                          final text = _noteCtrl.text.trim();
                          if (text.isEmpty) return;
                          widget.onSaveQuickNote(text);
                          _noteCtrl.clear();
                        },
                        child: const Text('Salvar'),
                      ),
                    ),
                  ],
                ),
              ],
            ),
          ),
          const SizedBox(height: 10),
          // 3. Mapas (1 toque / destino rápido)
          Container(
            padding: const EdgeInsets.all(10),
            decoration: BoxDecoration(
              color: const Color(0xFF0A0D13),
              borderRadius: BorderRadius.circular(12),
              border: Border.all(color: UltronColors.border),
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  'MAPAS & ROTA',
                  style: UltronTheme.mono.copyWith(
                    fontSize: 10,
                    color: widget.accentColor,
                    fontWeight: FontWeight.w700,
                  ),
                ),
                const SizedBox(height: 6),
                Row(
                  children: [
                    Expanded(
                      child: TextField(
                        controller: _mapsCtrl,
                        style: const TextStyle(
                          color: UltronColors.textPrimary,
                          fontSize: 12.5,
                        ),
                        decoration: const InputDecoration(
                          isDense: true,
                          hintText: 'Destino (ex.: Trabalho, Casa)',
                          hintStyle: TextStyle(color: UltronColors.textMuted),
                          contentPadding: EdgeInsets.symmetric(
                            horizontal: 10,
                            vertical: 10,
                          ),
                          filled: true,
                          fillColor: Color(0xFF07080B),
                          border: OutlineInputBorder(),
                        ),
                      ),
                    ),
                    const SizedBox(width: 6),
                    SizedBox(
                      height: 44,
                      child: OutlinedButton.icon(
                        onPressed: () =>
                            widget.onNavigateMaps(_mapsCtrl.text.trim()),
                        icon: const Icon(Icons.directions_rounded, size: 17),
                        label: const Text('Ir'),
                      ),
                    ),
                  ],
                ),
              ],
            ),
          ),
        ],
      ),
    );
  }
}

class _TouchActionButton extends StatelessWidget {
  const _TouchActionButton({
    required this.icon,
    required this.label,
    required this.onTap,
    this.highlighted = false,
    this.accentColor = UltronColors.crimson,
  });

  final IconData icon;
  final String label;
  final VoidCallback onTap;
  final bool highlighted;
  final Color accentColor;

  @override
  Widget build(BuildContext context) {
    return Material(
      color: highlighted
          ? accentColor.withValues(alpha: 0.2)
          : const Color(0xFF121620),
      borderRadius: BorderRadius.circular(10),
      child: InkWell(
        borderRadius: BorderRadius.circular(10),
        onTap: onTap,
        child: SizedBox(
          width: 48,
          height: 48,
          child: Column(
            mainAxisAlignment: MainAxisAlignment.center,
            children: [
              Icon(
                icon,
                size: 20,
                color: highlighted ? accentColor : UltronColors.textPrimary,
              ),
              Text(
                label,
                style: const TextStyle(
                  fontSize: 9.5,
                  color: UltronColors.textSecondary,
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}
