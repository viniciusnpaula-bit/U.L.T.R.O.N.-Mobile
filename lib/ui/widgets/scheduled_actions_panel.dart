import 'dart:async';

import 'package:flutter/material.dart';

import '../../services/workflow_scheduler_service.dart';
import '../theme/ultron_theme.dart';

class _ActionPreset {
  const _ActionPreset({
    required this.id,
    required this.label,
    required this.tag,
    required this.icon,
    required this.slug,
  });

  final String id;
  final String label;
  final String tag;
  final IconData icon;
  final String slug;
}

const _actionPresets = <_ActionPreset>[
  _ActionPreset(
    id: 'bt_off',
    label: 'Desligar Bluetooth',
    tag: '[ACTION:BLUETOOTH_OFF]',
    icon: Icons.bluetooth_disabled_rounded,
    slug: 'desligar_bluetooth',
  ),
  _ActionPreset(
    id: 'bt_on',
    label: 'Ligar Bluetooth',
    tag: '[ACTION:BLUETOOTH_ON]',
    icon: Icons.bluetooth_connected_rounded,
    slug: 'ligar_bluetooth',
  ),
  _ActionPreset(
    id: 'ringer_silent',
    label: 'Silenciar celular',
    tag: '[ACTION:RINGER_SILENT]',
    icon: Icons.notifications_off_outlined,
    slug: 'silenciar_celular',
  ),
  _ActionPreset(
    id: 'ringer_vibrate',
    label: 'Modo vibrar',
    tag: '[ACTION:RINGER_VIBRATE]',
    icon: Icons.vibration_rounded,
    slug: 'modo_vibrar',
  ),
  _ActionPreset(
    id: 'ringer_normal',
    label: 'Som normal',
    tag: '[ACTION:RINGER_NORMAL]',
    icon: Icons.notifications_active_outlined,
    slug: 'som_normal',
  ),
  _ActionPreset(
    id: 'volume_set',
    label: 'Ajustar volume',
    tag: '[ACTION:VOLUME_SET:30]',
    icon: Icons.volume_down_rounded,
    slug: 'ajustar_volume',
  ),
  _ActionPreset(
    id: 'torch_off',
    label: 'Desligar lanterna',
    tag: '[ACTION:TORCH_OFF]',
    icon: Icons.flashlight_off_outlined,
    slug: 'desligar_lanterna',
  ),
  _ActionPreset(
    id: 'torch_on',
    label: 'Ligar lanterna',
    tag: '[ACTION:TORCH_ON]',
    icon: Icons.flashlight_on_outlined,
    slug: 'ligar_lanterna',
  ),
  _ActionPreset(
    id: 'media_pause',
    label: 'Pausar mídia',
    tag: '[ACTION:MEDIA_PAUSE]',
    icon: Icons.pause_circle_outline_rounded,
    slug: 'pausar_midia',
  ),
  _ActionPreset(
    id: 'open_app',
    label: 'Abrir aplicativo',
    tag: '[ACTION:OPEN_APP:spotify]',
    icon: Icons.open_in_new_rounded,
    slug: 'abrir_app',
  ),
  _ActionPreset(
    id: 'custom',
    label: 'Personalizado',
    tag: '',
    icon: Icons.tune_rounded,
    slug: 'acao_personalizada',
  ),
];

/// Painel visual para criar, visualizar, pausar/reativar, executar e excluir
/// ações e fluxos agendados no U.L.T.R.O.N. Mobile.
class ScheduledActionsPanel extends StatefulWidget {
  const ScheduledActionsPanel({
    super.key,
    required this.onLoadWorkflows,
    required this.onCreateWorkflow,
    required this.onToggleEnabled,
    required this.onDeleteWorkflow,
    required this.onRunWorkflowNow,
    this.onCheckExactAlarms,
    this.onOpenExactAlarmSettings,
    this.onCheckAccessibility,
    this.onOpenAccessibilitySettings,
    this.refreshNonce = 0,
  });

  final Future<List<WorkflowDefinition>> Function() onLoadWorkflows;
  final Future<void> Function({
    required String name,
    required String stepsPayload,
    required String scheduleSpec,
  }) onCreateWorkflow;
  final Future<void> Function(int flowId, bool enabled) onToggleEnabled;
  final Future<void> Function(int flowId) onDeleteWorkflow;
  final Future<void> Function(int flowId) onRunWorkflowNow;
  final Future<bool> Function()? onCheckExactAlarms;
  final VoidCallback? onOpenExactAlarmSettings;
  final Future<bool> Function()? onCheckAccessibility;
  final VoidCallback? onOpenAccessibilitySettings;
  final int refreshNonce;

  @override
  State<ScheduledActionsPanel> createState() => _ScheduledActionsPanelState();
}

class _ScheduledActionsPanelState extends State<ScheduledActionsPanel> {
  List<WorkflowDefinition> _flows = const [];
  bool _loading = true;
  bool _exactAlarmsOk = true;
  bool _accessibilityOk = false;

  @override
  void initState() {
    super.initState();
    unawaited(_reload());
  }

  @override
  void didUpdateWidget(covariant ScheduledActionsPanel oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.refreshNonce != widget.refreshNonce) {
      unawaited(_reload());
    }
  }

  Future<void> _reload() async {
    try {
      final list = await widget.onLoadWorkflows();
      final exact = widget.onCheckExactAlarms != null
          ? await widget.onCheckExactAlarms!()
          : true;
      final a11y = widget.onCheckAccessibility != null
          ? await widget.onCheckAccessibility!()
          : false;
      if (!mounted) return;
      setState(() {
        _flows = list;
        _exactAlarmsOk = exact;
        _accessibilityOk = a11y;
        _loading = false;
      });
    } catch (_) {
      if (!mounted) return;
      setState(() => _loading = false);
    }
  }

  Future<void> _openCreateSheet() async {
    final now = DateTime.now();
    var selectedPreset = _actionPresets.first;
    var selectedTime = TimeOfDay(
      hour: (now.hour + 1) % 24,
      minute: 0,
    );
    var daily = false;
    var volumePercent = 30;
    final appController = TextEditingController(text: 'spotify');
    final customTagController = TextEditingController(
      text: '[ACTION:BLUETOOTH_OFF]',
    );
    final nameController = TextEditingController();

    try {
      final saved = await showModalBottomSheet<bool>(
        context: context,
        isScrollControlled: true,
        backgroundColor: UltronColors.surface,
        shape: const RoundedRectangleBorder(
          borderRadius: BorderRadius.vertical(top: Radius.circular(20)),
          side: BorderSide(color: UltronColors.border),
        ),
        builder: (sheetCtx) {
          return StatefulBuilder(
            builder: (ctx, setSheetState) {
              final accent = UltronTheme.accentOf(ctx);
              final hh = selectedTime.hour.toString().padLeft(2, '0');
              final mm = selectedTime.minute.toString().padLeft(2, '0');

              return Padding(
                padding: EdgeInsets.fromLTRB(
                  16,
                  16,
                  16,
                  MediaQuery.of(ctx).viewInsets.bottom + 20,
                ),
                child: SingleChildScrollView(
                  child: Column(
                    mainAxisSize: MainAxisSize.min,
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Row(
                        children: [
                          Icon(Icons.schedule_rounded, color: accent, size: 20),
                          const SizedBox(width: 8),
                          const Expanded(
                            child: Text(
                              'Agendar nova ação',
                              style: TextStyle(
                                color: UltronColors.textPrimary,
                                fontSize: 16,
                                fontWeight: FontWeight.w700,
                              ),
                            ),
                          ),
                          IconButton(
                            onPressed: () => Navigator.of(ctx).pop(false),
                            icon: const Icon(
                              Icons.close_rounded,
                              color: UltronColors.textSecondary,
                            ),
                          ),
                        ],
                      ),
                      const SizedBox(height: 10),
                      const Text(
                        'Ação',
                        style: TextStyle(
                          color: UltronColors.textSecondary,
                          fontSize: 12,
                          fontWeight: FontWeight.w600,
                        ),
                      ),
                      const SizedBox(height: 8),
                      Wrap(
                        spacing: 8,
                        runSpacing: 8,
                        children: _actionPresets.map((preset) {
                          final selected = selectedPreset.id == preset.id;
                          return ChoiceChip(
                            selected: selected,
                            onSelected: (_) => setSheetState(
                              () => selectedPreset = preset,
                            ),
                            avatar: Icon(
                              preset.icon,
                              size: 15,
                              color: selected
                                  ? UltronTheme.onAccentFor(accent)
                                  : UltronColors.textSecondary,
                            ),
                            label: Text(preset.label),
                            selectedColor: accent,
                            backgroundColor: UltronColors.surfaceElevated,
                            labelStyle: TextStyle(
                              fontSize: 12,
                              color: selected
                                  ? UltronTheme.onAccentFor(accent)
                                  : UltronColors.textPrimary,
                              fontWeight: selected
                                  ? FontWeight.w600
                                  : FontWeight.w400,
                            ),
                            side: BorderSide(
                              color: selected ? accent : UltronColors.border,
                            ),
                          );
                        }).toList(growable: false),
                      ),
                      if (selectedPreset.id == 'volume_set') ...[
                        const SizedBox(height: 12),
                        Row(
                          children: [
                            const Text(
                              'Volume:',
                              style: TextStyle(
                                color: UltronColors.textSecondary,
                                fontSize: 12.5,
                              ),
                            ),
                            const SizedBox(width: 8),
                            Text(
                              '$volumePercent%',
                              style: UltronTheme.mono.copyWith(
                                color: accent,
                                fontSize: 13,
                                fontWeight: FontWeight.w600,
                              ),
                            ),
                          ],
                        ),
                        Slider(
                          value: volumePercent.toDouble(),
                          min: 0,
                          max: 100,
                          divisions: 20,
                          activeColor: accent,
                          onChanged: (v) => setSheetState(
                            () => volumePercent = v.round(),
                          ),
                        ),
                      ],
                      if (selectedPreset.id == 'open_app') ...[
                        const SizedBox(height: 12),
                        TextField(
                          controller: appController,
                          style: const TextStyle(
                            color: UltronColors.textPrimary,
                            fontSize: 13,
                          ),
                          decoration: const InputDecoration(
                            labelText: 'Nome do aplicativo',
                            hintText: 'Ex: spotify, whatsapp, youtube',
                          ),
                        ),
                      ],
                      if (selectedPreset.id == 'custom') ...[
                        const SizedBox(height: 12),
                        TextField(
                          controller: customTagController,
                          style: UltronTheme.mono.copyWith(
                            color: UltronColors.textPrimary,
                            fontSize: 12.5,
                          ),
                          decoration: const InputDecoration(
                            labelText: 'Passos ([ACTION:...])',
                            hintText: '[ACTION:BLUETOOTH_OFF] [ACTION:RINGER_SILENT]',
                          ),
                        ),
                      ],
                      const SizedBox(height: 12),
                      InkWell(
                        onTap: () async {
                          final picked = await showTimePicker(
                            context: ctx,
                            initialTime: selectedTime,
                          );
                          if (picked != null) {
                            setSheetState(() => selectedTime = picked);
                          }
                        },
                        borderRadius: BorderRadius.circular(12),
                        child: Container(
                          padding: const EdgeInsets.symmetric(
                            horizontal: 14,
                            vertical: 12,
                          ),
                          decoration: BoxDecoration(
                            color: UltronColors.surfaceElevated,
                            borderRadius: BorderRadius.circular(12),
                            border: Border.all(color: UltronColors.border),
                          ),
                          child: Row(
                            children: [
                              Icon(
                                Icons.access_time_rounded,
                                color: accent,
                                size: 18,
                              ),
                              const SizedBox(width: 10),
                              const Expanded(
                                child: Text(
                                  'Horário de execução',
                                  style: TextStyle(
                                    color: UltronColors.textPrimary,
                                    fontSize: 13.5,
                                  ),
                                ),
                              ),
                              Text(
                                '$hh:$mm',
                                style: UltronTheme.mono.copyWith(
                                  color: accent,
                                  fontSize: 15,
                                  fontWeight: FontWeight.w700,
                                ),
                              ),
                            ],
                          ),
                        ),
                      ),
                      const SizedBox(height: 6),
                      SwitchListTile(
                        contentPadding: EdgeInsets.zero,
                        dense: true,
                        value: daily,
                        activeThumbColor: accent,
                        onChanged: (v) => setSheetState(() => daily = v),
                        title: const Text(
                          'Repetir todos os dias',
                          style: TextStyle(
                            color: UltronColors.textPrimary,
                            fontSize: 13.5,
                          ),
                        ),
                        subtitle: const Text(
                          'Reagenda automaticamente para o mesmo horário todo dia',
                          style: TextStyle(
                            color: UltronColors.textSecondary,
                            fontSize: 11.5,
                          ),
                        ),
                      ),
                      const SizedBox(height: 8),
                      TextField(
                        controller: nameController,
                        style: const TextStyle(
                          color: UltronColors.textPrimary,
                          fontSize: 13,
                        ),
                        decoration: InputDecoration(
                          labelText: 'Nome (opcional)',
                          hintText: '${selectedPreset.slug}_${hh}h$mm',
                        ),
                      ),
                      const SizedBox(height: 16),
                      SizedBox(
                        width: double.infinity,
                        child: FilledButton.icon(
                          onPressed: () => Navigator.of(ctx).pop(true),
                          icon: const Icon(Icons.check_rounded, size: 18),
                          label: const Text('Salvar agendamento'),
                        ),
                      ),
                    ],
                  ),
                ),
              );
            },
          );
        },
      );

      if (saved != true || !mounted) return;

      final hh = selectedTime.hour.toString().padLeft(2, '0');
      final mm = selectedTime.minute.toString().padLeft(2, '0');
      final scheduleSpec = daily ? 'diario $hh:$mm' : '$hh:$mm';
      final stepsPayload = switch (selectedPreset.id) {
        'volume_set' => '[ACTION:VOLUME_SET:$volumePercent]',
        'open_app' =>
          '[ACTION:OPEN_APP:${appController.text.trim().isEmpty ? 'spotify' : appController.text.trim()}]',
        'custom' => customTagController.text.trim(),
        _ => selectedPreset.tag,
      };
      if (stepsPayload.isEmpty) return;

      final rawName = nameController.text.trim();
      final flowName =
          rawName.isNotEmpty ? rawName : '${selectedPreset.slug}_${hh}h$mm';

      await widget.onCreateWorkflow(
        name: flowName,
        stepsPayload: stepsPayload,
        scheduleSpec: scheduleSpec,
      );
      await _reload();
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(
            'Ação "$flowName" agendada para ${daily ? 'todos os dias às ' : ''}$hh:$mm.',
          ),
        ),
      );
    } finally {
      appController.dispose();
      customTagController.dispose();
      nameController.dispose();
    }
  }

  @override
  Widget build(BuildContext context) {
    final accent = UltronTheme.accentOf(context);
    return UltronSurfaceCard(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              const Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      'Ações e rotinas agendadas',
                      style: TextStyle(
                        color: UltronColors.textPrimary,
                        fontSize: 14,
                        fontWeight: FontWeight.w600,
                      ),
                    ),
                    SizedBox(height: 3),
                    Text(
                      'Execução em 2º plano via AlarmManager, com sobrevivência a reinício.',
                      style: TextStyle(
                        color: UltronColors.textSecondary,
                        fontSize: 12,
                        height: 1.35,
                      ),
                    ),
                  ],
                ),
              ),
              const SizedBox(width: 8),
              FilledButton.icon(
                onPressed: _openCreateSheet,
                icon: const Icon(Icons.add_rounded, size: 17),
                label: const Text('Agendar'),
              ),
            ],
          ),
          const SizedBox(height: 10),
          // Faixa compacta de permissões do sistema
          Wrap(
            spacing: 8,
            runSpacing: 8,
            children: [
              _PermissionStatusChip(
                label: _exactAlarmsOk
                    ? 'Horário exato ativo'
                    : 'Liberar horário exato',
                ok: _exactAlarmsOk,
                icon: Icons.alarm_on_rounded,
                onTap: _exactAlarmsOk
                    ? null
                    : () {
                        widget.onOpenExactAlarmSettings?.call();
                      },
              ),
              _PermissionStatusChip(
                label: _accessibilityOk
                    ? 'Acessibilidade Bluetooth ativa'
                    : 'Ativar Acessibilidade (BT Android 13+)',
                ok: _accessibilityOk,
                icon: Icons.accessibility_new_rounded,
                onTap: widget.onOpenAccessibilitySettings == null
                    ? null
                    : () => widget.onOpenAccessibilitySettings?.call(),
              ),
            ],
          ),
          const Divider(height: 22, color: UltronColors.borderSubtle),
          if (_loading)
            const Padding(
              padding: EdgeInsets.symmetric(vertical: 16),
              child: Center(
                child: SizedBox(
                  width: 20,
                  height: 20,
                  child: CircularProgressIndicator(strokeWidth: 2),
                ),
              ),
            )
          else if (_flows.isEmpty)
            Container(
              width: double.infinity,
              padding: const EdgeInsets.all(12),
              decoration: BoxDecoration(
                color: UltronColors.surfaceElevated,
                borderRadius: BorderRadius.circular(12),
                border: Border.all(color: UltronColors.borderSubtle),
              ),
              child: const Text(
                'Nenhuma ação agendada ainda.\nToque em "+ Agendar" ou diga no chat/voz: "às 14 horas desligue o bluetooth".',
                style: TextStyle(
                  color: UltronColors.textSecondary,
                  fontSize: 12,
                  height: 1.4,
                ),
              ),
            )
          else
            Column(
              children: _flows.map((flow) {
                final summary = WorkflowSchedulerService.describeStepsPayload(
                  flow.stepsPayload,
                );
                return Container(
                  margin: const EdgeInsets.only(bottom: 8),
                  padding: const EdgeInsets.all(11),
                  decoration: BoxDecoration(
                    color: UltronColors.surfaceElevated,
                    borderRadius: BorderRadius.circular(12),
                    border: Border.all(
                      color: flow.enabled
                          ? UltronColors.border
                          : UltronColors.borderSubtle,
                    ),
                  ),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Row(
                        children: [
                          Expanded(
                            child: Text(
                              summary,
                              style: TextStyle(
                                color: flow.enabled
                                    ? UltronColors.textPrimary
                                    : UltronColors.textMuted,
                                fontSize: 13.5,
                                fontWeight: FontWeight.w600,
                              ),
                            ),
                          ),
                          Switch(
                            value: flow.enabled,
                            activeThumbColor: accent,
                            onChanged: (v) async {
                              await widget.onToggleEnabled(flow.id, v);
                              await _reload();
                            },
                          ),
                        ],
                      ),
                      const SizedBox(height: 2),
                      Text(
                        '#${flow.id} ${flow.name} · ${flow.formattedNextRun} · ${flow.lastStatus}',
                        style: UltronTheme.mono.copyWith(
                          color: UltronColors.textSecondary,
                          fontSize: 11,
                        ),
                      ),
                      const SizedBox(height: 6),
                      Row(
                        mainAxisAlignment: MainAxisAlignment.end,
                        children: [
                          TextButton.icon(
                            onPressed: () async {
                              await widget.onRunWorkflowNow(flow.id);
                              await _reload();
                            },
                            icon: const Icon(Icons.play_arrow_rounded, size: 16),
                            label: const Text(
                              'Executar agora',
                              style: TextStyle(fontSize: 12),
                            ),
                          ),
                          const SizedBox(width: 4),
                          TextButton.icon(
                            onPressed: () async {
                              await widget.onDeleteWorkflow(flow.id);
                              await _reload();
                            },
                            icon: const Icon(
                              Icons.delete_outline_rounded,
                              size: 16,
                              color: UltronColors.crimson,
                            ),
                            label: const Text(
                              'Excluir',
                              style: TextStyle(
                                fontSize: 12,
                                color: UltronColors.crimson,
                              ),
                            ),
                          ),
                        ],
                      ),
                    ],
                  ),
                );
              }).toList(growable: false),
            ),
        ],
      ),
    );
  }
}

class _PermissionStatusChip extends StatelessWidget {
  const _PermissionStatusChip({
    required this.label,
    required this.ok,
    required this.icon,
    this.onTap,
  });

  final String label;
  final bool ok;
  final IconData icon;
  final VoidCallback? onTap;

  @override
  Widget build(BuildContext context) {
    final color = ok ? UltronColors.positive : UltronColors.warning;
    return InkWell(
      onTap: onTap,
      borderRadius: BorderRadius.circular(20),
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
        decoration: BoxDecoration(
          color: color.withValues(alpha: 0.12),
          borderRadius: BorderRadius.circular(20),
          border: Border.all(color: color.withValues(alpha: 0.45)),
        ),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            Icon(icon, size: 14, color: color),
            const SizedBox(width: 6),
            Text(
              label,
              style: TextStyle(
                color: color,
                fontSize: 11.5,
                fontWeight: FontWeight.w600,
              ),
            ),
          ],
        ),
      ),
    );
  }
}
