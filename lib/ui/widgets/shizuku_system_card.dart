import 'package:flutter/material.dart';

import '../../services/shizuku_bridge_service.dart';
import '../theme/ultron_theme.dart';

/// Painel de Sistema via Shizuku no Modo Foco (com estado fail-closed seguro).
class ShizukuSystemCard extends StatefulWidget {
  const ShizukuSystemCard({
    super.key,
    required this.accentColor,
    required this.availability,
    required this.onRefreshStatus,
    required this.onRequestPermission,
    required this.onToggleWifi,
    required this.onToggleBluetooth,
    required this.onToggleRotationLock,
    required this.onMuteAppNotifications,
    required this.onForceStopPackage,
  });

  final Color accentColor;
  final ShizukuAvailability availability;
  final VoidCallback onRefreshStatus;
  final VoidCallback onRequestPermission;
  final ValueChanged<bool> onToggleWifi;
  final ValueChanged<bool> onToggleBluetooth;
  final ValueChanged<bool> onToggleRotationLock;
  final void Function(String packageOrApp, bool muted) onMuteAppNotifications;
  final ValueChanged<String> onForceStopPackage;

  @override
  State<ShizukuSystemCard> createState() => _ShizukuSystemCardState();
}

class _ShizukuSystemCardState extends State<ShizukuSystemCard> {
  final TextEditingController _pkgCtrl = TextEditingController(
    text: 'whatsapp',
  );
  bool _wifiDesired = true;
  bool _btDesired = true;
  bool _rotationLocked = false;
  bool _notificationsMuted = true;

  @override
  void dispose() {
    _pkgCtrl.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final ready = widget.availability.available;
    final statusColor = ready
        ? const Color(0xFF10B981)
        : const Color(0xFFF59E0B);

    return SingleChildScrollView(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Container(
            padding: const EdgeInsets.all(10),
            decoration: BoxDecoration(
              color: const Color(0xFF0A0D13),
              borderRadius: BorderRadius.circular(12),
              border: Border.all(color: statusColor.withValues(alpha: 0.45)),
            ),
            child: Row(
              children: [
                Icon(
                  ready
                      ? Icons.verified_user_rounded
                      : Icons.admin_panel_settings_outlined,
                  size: 18,
                  color: statusColor,
                ),
                const SizedBox(width: 8),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        widget.availability.kind.label.toUpperCase(),
                        style: UltronTheme.mono.copyWith(
                          fontSize: 10,
                          fontWeight: FontWeight.w700,
                          color: statusColor,
                        ),
                      ),
                      const SizedBox(height: 2),
                      Text(
                        widget.availability.detail,
                        style: const TextStyle(
                          color: UltronColors.textSecondary,
                          fontSize: 11.5,
                        ),
                      ),
                    ],
                  ),
                ),
                IconButton(
                  tooltip: 'Verificar Shizuku',
                  onPressed: widget.onRefreshStatus,
                  icon: const Icon(
                    Icons.refresh_rounded,
                    size: 18,
                    color: UltronColors.textSecondary,
                  ),
                ),
              ],
            ),
          ),
          if (!ready) ...[
            const SizedBox(height: 8),
            SizedBox(
              height: 44,
              child: OutlinedButton.icon(
                key: const Key('shizuku_request_perm_btn'),
                onPressed: widget.onRequestPermission,
                icon: const Icon(Icons.security_rounded, size: 17),
                label: const Text('Autorizar / Verificar Shizuku'),
              ),
            ),
          ],
          const SizedBox(height: 10),
          Wrap(
            spacing: 8,
            runSpacing: 8,
            children: [
              _ShizukuActionChip(
                key: const Key('shizuku_wifi_btn'),
                icon: Icons.wifi_rounded,
                label: _wifiDesired ? 'Wi-Fi: Ligar' : 'Wi-Fi: Desligar',
                enabled: ready,
                accentColor: widget.accentColor,
                onTap: () {
                  final target = _wifiDesired;
                  setState(() => _wifiDesired = !target);
                  widget.onToggleWifi(target);
                },
              ),
              _ShizukuActionChip(
                key: const Key('shizuku_bt_btn'),
                icon: Icons.bluetooth_rounded,
                label: _btDesired ? 'BT: Ligar' : 'BT: Desligar',
                enabled: ready,
                accentColor: widget.accentColor,
                onTap: () {
                  final target = _btDesired;
                  setState(() => _btDesired = !target);
                  widget.onToggleBluetooth(target);
                },
              ),
              _ShizukuActionChip(
                key: const Key('shizuku_rotation_btn'),
                icon: _rotationLocked
                    ? Icons.screen_lock_rotation_rounded
                    : Icons.screen_rotation_rounded,
                label: _rotationLocked ? 'Destravar Rotação' : 'Travar Rotação',
                enabled: ready,
                accentColor: widget.accentColor,
                onTap: () {
                  final next = !_rotationLocked;
                  setState(() => _rotationLocked = next);
                  widget.onToggleRotationLock(next);
                },
              ),
            ],
          ),
          const SizedBox(height: 12),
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
                  'APP ALVO (NOTIFICAÇÕES / PROCESSO)',
                  style: UltronTheme.mono.copyWith(
                    fontSize: 9.5,
                    color: UltronColors.textMuted,
                  ),
                ),
                const SizedBox(height: 6),
                TextField(
                  controller: _pkgCtrl,
                  style: const TextStyle(
                    color: UltronColors.textPrimary,
                    fontSize: 12.5,
                  ),
                  decoration: const InputDecoration(
                    isDense: true,
                    hintText: 'whatsapp, instagram ou com.pacote.app',
                    hintStyle: TextStyle(color: UltronColors.textMuted),
                    filled: true,
                    fillColor: Color(0xFF07080B),
                    border: OutlineInputBorder(),
                    contentPadding: EdgeInsets.symmetric(
                      horizontal: 10,
                      vertical: 10,
                    ),
                  ),
                ),
                const SizedBox(height: 8),
                Row(
                  children: [
                    Expanded(
                      child: SizedBox(
                        height: 44,
                        child: OutlinedButton.icon(
                          onPressed: ready
                              ? () {
                                  final next = _notificationsMuted;
                                  setState(
                                    () => _notificationsMuted = !next,
                                  );
                                  widget.onMuteAppNotifications(
                                    _pkgCtrl.text.trim(),
                                    next,
                                  );
                                }
                              : null,
                          icon: Icon(
                            _notificationsMuted
                                ? Icons.notifications_off_outlined
                                : Icons.notifications_active_outlined,
                            size: 16,
                          ),
                          label: Text(
                            _notificationsMuted ? 'Mutar App' : 'Reativar App',
                          ),
                        ),
                      ),
                    ),
                    const SizedBox(width: 8),
                    Expanded(
                      child: SizedBox(
                        height: 44,
                        child: OutlinedButton.icon(
                          onPressed: ready
                              ? () => widget.onForceStopPackage(
                                    _pkgCtrl.text.trim(),
                                  )
                              : null,
                          icon: const Icon(Icons.stop_circle_outlined, size: 16),
                          label: const Text('Encerrar 2ºP'),
                        ),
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

class _ShizukuActionChip extends StatelessWidget {
  const _ShizukuActionChip({
    super.key,
    required this.icon,
    required this.label,
    required this.enabled,
    required this.accentColor,
    required this.onTap,
  });

  final IconData icon;
  final String label;
  final bool enabled;
  final Color accentColor;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    return Material(
      color: enabled ? const Color(0xFF121620) : const Color(0xFF0B0D12),
      borderRadius: BorderRadius.circular(12),
      child: InkWell(
        borderRadius: BorderRadius.circular(12),
        onTap: enabled ? onTap : null,
        child: Container(
          constraints: const BoxConstraints(minHeight: 44),
          padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 10),
          decoration: BoxDecoration(
            borderRadius: BorderRadius.circular(12),
            border: Border.all(
              color: enabled
                  ? accentColor.withValues(alpha: 0.4)
                  : UltronColors.border,
            ),
          ),
          child: Row(
            mainAxisSize: MainAxisSize.min,
            children: [
              Icon(
                icon,
                size: 16,
                color: enabled ? accentColor : UltronColors.textMuted,
              ),
              const SizedBox(width: 6),
              Text(
                label,
                style: TextStyle(
                  fontSize: 12,
                  color: enabled
                      ? UltronColors.textPrimary
                      : UltronColors.textMuted,
                  fontWeight: FontWeight.w600,
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}
