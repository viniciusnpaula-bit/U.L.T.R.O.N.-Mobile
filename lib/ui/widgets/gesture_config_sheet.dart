import 'package:flutter/material.dart';

import '../../services/gesture_config_service.dart';
import '../theme/ultron_theme.dart';
import 'focus_directional_gestures.dart';

/// Bottom sheet para personalizar os gestos do Modo Foco, 4 direções e atalho secreto do Cofre.
class GestureConfigSheet extends StatelessWidget {
  const GestureConfigSheet({
    super.key,
    required this.config,
    required this.accentColor,
    required this.onUpdateSlot,
    required this.onReset,
    this.directionalConfig = const FocusDirectionalGestureConfig(),
    this.onUpdateDirection,
    this.onUpdateVaultTrigger,
    this.onOpenVault,
  });

  final GestureConfig config;
  final Color accentColor;
  final Future<void> Function(GestureSlot slot, GestureAction action)
      onUpdateSlot;
  final Future<void> Function() onReset;
  final FocusDirectionalGestureConfig directionalConfig;
  final Future<void> Function(
    FocusSwipeDirection direction,
    FocusDirectionalAction action,
  )? onUpdateDirection;
  final Future<void> Function(VaultSecretTriggerMode mode)?
      onUpdateVaultTrigger;
  final VoidCallback? onOpenVault;

  @override
  Widget build(BuildContext context) {
    return SafeArea(
      child: Padding(
        padding: const EdgeInsets.fromLTRB(16, 12, 16, 20),
        child: SingleChildScrollView(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                children: [
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(
                          'GESTOS DO MODO FOCO',
                          style: UltronTheme.mono.copyWith(
                            fontSize: 11,
                            letterSpacing: 1.0,
                            color: accentColor,
                            fontWeight: FontWeight.w700,
                          ),
                        ),
                        const SizedBox(height: 2),
                        const Text(
                          'Personalize ações rápidas, 4 direções e acesso ao Cofre',
                          style: TextStyle(
                            color: UltronColors.textSecondary,
                            fontSize: 12.5,
                          ),
                        ),
                      ],
                    ),
                  ),
                  TextButton(
                    onPressed: () async {
                      await onReset();
                      if (context.mounted) Navigator.of(context).pop();
                    },
                    child: const Text('Restaurar'),
                  ),
                ],
              ),
              const SizedBox(height: 12),
              for (final slot in GestureSlot.values) ...[
                _GesturePickerCard<GestureAction>(
                  title: slot.label,
                  description: slot.description,
                  selectedValue: config.actionFor(slot),
                  options: GestureAction.values,
                  labelOf: (a) => a.label,
                  accentColor: accentColor,
                  onSelected: (action) async {
                    await onUpdateSlot(slot, action);
                    if (context.mounted) Navigator.of(context).pop();
                  },
                ),
                const SizedBox(height: 10),
              ],
              if (onUpdateDirection != null) ...[
                const SizedBox(height: 6),
                Text(
                  'GESTOS EM 4 DIREÇÕES',
                  style: UltronTheme.mono.copyWith(
                    fontSize: 10.5,
                    letterSpacing: 1.0,
                    color: accentColor,
                    fontWeight: FontWeight.w700,
                  ),
                ),
                const SizedBox(height: 8),
                for (final dir in FocusSwipeDirection.values) ...[
                  _GesturePickerCard<FocusDirectionalAction>(
                    title: dir.label,
                    description: dir.description,
                    selectedValue: directionalConfig.actionFor(dir),
                    options: FocusDirectionalAction.values,
                    labelOf: (a) => a.label,
                    accentColor: accentColor,
                    onSelected: (action) async {
                      await onUpdateDirection!(dir, action);
                      if (context.mounted) Navigator.of(context).pop();
                    },
                  ),
                  const SizedBox(height: 8),
                ],
              ],
              if (onUpdateVaultTrigger != null || onOpenVault != null) ...[
                const SizedBox(height: 6),
                Container(
                  padding: const EdgeInsets.all(12),
                  decoration: BoxDecoration(
                    color: UltronColors.surfaceElevated,
                    borderRadius: BorderRadius.circular(14),
                    border: Border.all(color: UltronColors.border),
                  ),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        'ACESSO SECRETO AO COFRE',
                        style: UltronTheme.mono.copyWith(
                          fontSize: 10.5,
                          letterSpacing: 0.9,
                          color: accentColor,
                          fontWeight: FontWeight.w700,
                        ),
                      ),
                      const SizedBox(height: 6),
                      if (onUpdateVaultTrigger != null)
                        DropdownButtonFormField<VaultSecretTriggerMode>(
                          key: const Key('vault_secret_trigger_dropdown'),
                          initialValue: directionalConfig.vaultTriggerMode,
                          isExpanded: true,
                          dropdownColor: UltronColors.surface,
                          decoration: _pickerInputDecoration(accentColor),
                          items: VaultSecretTriggerMode.values
                              .map(
                                (m) => DropdownMenuItem<VaultSecretTriggerMode>(
                                  value: m,
                                  child: Text(
                                    m.label,
                                    overflow: TextOverflow.ellipsis,
                                    style: const TextStyle(
                                      color: UltronColors.textPrimary,
                                      fontSize: 12.5,
                                    ),
                                  ),
                                ),
                              )
                              .toList(growable: false),
                          onChanged: (next) async {
                            if (next != null) {
                              await onUpdateVaultTrigger!(next);
                            }
                          },
                        ),
                      if (onOpenVault != null) ...[
                        const SizedBox(height: 10),
                        SizedBox(
                          width: double.infinity,
                          child: OutlinedButton.icon(
                            key: const Key('gesture_sheet_open_vault_btn'),
                            onPressed: () {
                              Navigator.of(context).pop();
                              onOpenVault!();
                            },
                            icon: Icon(
                              Icons.lock_outline_rounded,
                              size: 16,
                              color: accentColor,
                            ),
                            label: const Text('Abrir Cofre Secreto'),
                          ),
                        ),
                      ],
                    ],
                  ),
                ),
              ],
            ],
          ),
        ),
      ),
    );
  }
}

InputDecoration _pickerInputDecoration(Color accentColor) => InputDecoration(
      isDense: true,
      contentPadding: const EdgeInsets.symmetric(horizontal: 12, vertical: 10),
      filled: true,
      fillColor: UltronColors.bg,
      enabledBorder: OutlineInputBorder(
        borderRadius: BorderRadius.circular(10),
        borderSide: BorderSide(color: accentColor.withValues(alpha: 0.4)),
      ),
      focusedBorder: OutlineInputBorder(
        borderRadius: BorderRadius.circular(10),
        borderSide: BorderSide(color: accentColor),
      ),
    );

class _GesturePickerCard<T> extends StatelessWidget {
  const _GesturePickerCard({
    required this.title,
    required this.description,
    required this.selectedValue,
    required this.options,
    required this.labelOf,
    required this.accentColor,
    required this.onSelected,
  });

  final String title;
  final String description;
  final T selectedValue;
  final List<T> options;
  final String Function(T) labelOf;
  final Color accentColor;
  final ValueChanged<T> onSelected;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.all(12),
      decoration: BoxDecoration(
        color: UltronColors.surfaceElevated,
        borderRadius: BorderRadius.circular(14),
        border: Border.all(color: UltronColors.border),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            title,
            style: const TextStyle(
              color: UltronColors.textPrimary,
              fontSize: 13.5,
              fontWeight: FontWeight.w600,
            ),
          ),
          const SizedBox(height: 2),
          Text(
            description,
            style: const TextStyle(
              color: UltronColors.textMuted,
              fontSize: 11.5,
            ),
          ),
          const SizedBox(height: 8),
          DropdownButtonFormField<T>(
            initialValue: selectedValue,
            isExpanded: true,
            dropdownColor: UltronColors.surface,
            decoration: _pickerInputDecoration(accentColor),
            items: options
                .map(
                  (a) => DropdownMenuItem<T>(
                    value: a,
                    child: Text(
                      labelOf(a),
                      overflow: TextOverflow.ellipsis,
                      style: const TextStyle(
                        color: UltronColors.textPrimary,
                        fontSize: 12.5,
                      ),
                    ),
                  ),
                )
                .toList(growable: false),
            onChanged: (next) {
              if (next != null) onSelected(next);
            },
          ),
        ],
      ),
    );
  }
}
