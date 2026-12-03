import 'package:flutter/material.dart';

import '../../services/desktop_pairing_service.dart';
import '../../services/device_control_service.dart';
import '../theme/ultron_theme.dart';

/// Card de Telemetria Híbrida (Celular Local vs PC Desktop remoto).
class HybridTelemetryCard extends StatefulWidget {
  const HybridTelemetryCard({
    super.key,
    required this.accentColor,
    required this.deviceStatus,
    required this.desktopStatus,
    required this.pcLanConfigured,
    this.pcTelemetrySummary,
    this.loadingPhone = false,
    this.loadingPc = false,
    required this.onRefreshPhone,
    required this.onRefreshPc,
    required this.onOpenPairing,
  });

  final Color accentColor;
  final DeviceStatus? deviceStatus;
  final DesktopConnectionStatus desktopStatus;
  final bool pcLanConfigured;
  final String? pcTelemetrySummary;
  final bool loadingPhone;
  final bool loadingPc;
  final VoidCallback onRefreshPhone;
  final VoidCallback onRefreshPc;
  final VoidCallback onOpenPairing;

  @override
  State<HybridTelemetryCard> createState() => _HybridTelemetryCardState();
}

class _HybridTelemetryCardState extends State<HybridTelemetryCard> {
  bool _showPc = false;

  @override
  Widget build(BuildContext context) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        // Alternador segmentado Celular Local / PC Desktop
        Container(
          padding: const EdgeInsets.all(3),
          decoration: BoxDecoration(
            color: const Color(0xFF090B10),
            borderRadius: BorderRadius.circular(12),
            border: Border.all(color: UltronColors.border),
          ),
          child: Row(
            children: [
              Expanded(
                child: _SegmentButton(
                  key: const Key('telemetry_tab_phone'),
                  label: 'Celular Local',
                  icon: Icons.smartphone_rounded,
                  selected: !_showPc,
                  accentColor: widget.accentColor,
                  onTap: () => setState(() => _showPc = false),
                ),
              ),
              Expanded(
                child: _SegmentButton(
                  key: const Key('telemetry_tab_pc'),
                  label: 'PC Desktop',
                  icon: Icons.desktop_windows_rounded,
                  selected: _showPc,
                  accentColor: widget.accentColor,
                  onTap: () => setState(() => _showPc = true),
                ),
              ),
            ],
          ),
        ),
        const SizedBox(height: 10),
        Expanded(
          child: SingleChildScrollView(
            child: _showPc ? _buildPcTelemetry() : _buildPhoneTelemetry(),
          ),
        ),
      ],
    );
  }

  Widget _buildPhoneTelemetry() {
    final s = widget.deviceStatus;
    if (s == null) {
      return Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          const Text(
            'Aguardando leitura de sensores locais do aparelho...',
            style: TextStyle(color: UltronColors.textSecondary, fontSize: 12.5),
          ),
          const SizedBox(height: 10),
          OutlinedButton.icon(
            onPressed: widget.loadingPhone ? null : widget.onRefreshPhone,
            icon: const Icon(Icons.refresh_rounded, size: 16),
            label: const Text('Ler Telemetria Local'),
          ),
        ],
      );
    }

    final ramFrac = s.ramTotalMb > 0
        ? (s.ramUsedMb / s.ramTotalMb).clamp(0.0, 1.0)
        : 0.0;
    final batLabel = s.batteryLevel >= 0 ? '${s.batteryLevel}%' : 'N/D';
    final tempLabel = s.batteryTempC > 0
        ? '${s.batteryTempC.toStringAsFixed(1)} °C'
        : '-- °C';
    final netLabel = s.wifiConnected
        ? 'Wi-Fi'
        : s.cellularConnected
            ? 'Dados Móveis'
            : 'Offline';

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Wrap(
          spacing: 8,
          runSpacing: 8,
          children: [
            _MetricTile(
              label: 'BATERIA',
              value: s.isCharging ? '$batLabel ⚡' : batLabel,
              accent: widget.accentColor,
            ),
            _MetricTile(
              label: 'TEMP',
              value: tempLabel,
              accent: s.batteryTempC >= 40
                  ? const Color(0xFFF59E0B)
                  : UltronColors.textPrimary,
            ),
            _MetricTile(
              label: 'REDE',
              value: netLabel,
              accent: s.wifiConnected || s.cellularConnected
                  ? const Color(0xFF10B981)
                  : UltronColors.textMuted,
            ),
            _MetricTile(
              label: 'BLUETOOTH',
              value: s.bluetoothEnabled ? 'Ativo' : 'Desligado',
              accent: UltronColors.textPrimary,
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
              Row(
                children: [
                  Expanded(
                    child: Text(
                      'MEMÓRIA RAM (${s.deviceModel})',
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: UltronTheme.mono.copyWith(
                        fontSize: 10,
                        color: UltronColors.textMuted,
                      ),
                    ),
                  ),
                  const SizedBox(width: 8),
                  Text(
                    '${s.ramUsedMb} / ${s.ramTotalMb} MB',
                    style: UltronTheme.mono.copyWith(
                      fontSize: 10.5,
                      fontFeatures: const [FontFeature.tabularFigures()],
                      color: UltronColors.textPrimary,
                    ),
                  ),
                ],
              ),
              const SizedBox(height: 6),
              ClipRRect(
                borderRadius: BorderRadius.circular(99),
                child: LinearProgressIndicator(
                  value: ramFrac,
                  minHeight: 6,
                  backgroundColor: const Color(0xFF171C26),
                  color: widget.accentColor,
                ),
              ),
              const SizedBox(height: 6),
              Text(
                'Volume ${s.volumePercent}% · Modo ${s.ringerMode} · ${s.androidVersion}',
                style: const TextStyle(
                  color: UltronColors.textSecondary,
                  fontSize: 11.5,
                ),
              ),
            ],
          ),
        ),
        const SizedBox(height: 10),
        Align(
          alignment: Alignment.centerRight,
          child: TextButton.icon(
            onPressed: widget.loadingPhone ? null : widget.onRefreshPhone,
            icon: const Icon(Icons.refresh_rounded, size: 16),
            label: Text(widget.loadingPhone ? 'Atualizando...' : 'Atualizar'),
          ),
        ),
      ],
    );
  }

  Widget _buildPcTelemetry() {
    final online = widget.desktopStatus.isOnline;
    final statusColor = online
        ? const Color(0xFF10B981)
        : widget.pcLanConfigured
            ? const Color(0xFFF59E0B)
            : UltronColors.textMuted;

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Container(
          padding: const EdgeInsets.all(12),
          decoration: BoxDecoration(
            color: const Color(0xFF0A0D13),
            borderRadius: BorderRadius.circular(12),
            border: Border.all(color: statusColor.withValues(alpha: 0.45)),
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                children: [
                  Container(
                    width: 8,
                    height: 8,
                    decoration: BoxDecoration(
                      color: statusColor,
                      shape: BoxShape.circle,
                    ),
                  ),
                  const SizedBox(width: 8),
                  Expanded(
                    child: Text(
                      online
                          ? 'PC DESKTOP ONLINE (LAN / TAILSCALE)'
                          : widget.pcLanConfigured
                              ? 'PC CONFIGURADO · INACESSÍVEL'
                              : 'PC NÃO PAREADO',
                      style: UltronTheme.mono.copyWith(
                        fontSize: 10.5,
                        fontWeight: FontWeight.w700,
                        color: statusColor,
                      ),
                    ),
                  ),
                ],
              ),
              const SizedBox(height: 6),
              Text(
                widget.desktopStatus.detail,
                style: const TextStyle(
                  color: UltronColors.textSecondary,
                  fontSize: 12.5,
                ),
              ),
              if ((widget.pcTelemetrySummary ?? '').trim().isNotEmpty) ...[
                const SizedBox(height: 8),
                Text(
                  widget.pcTelemetrySummary!,
                  style: UltronTheme.mono.copyWith(
                    fontSize: 11,
                    color: UltronColors.textPrimary,
                  ),
                ),
              ],
            ],
          ),
        ),
        const SizedBox(height: 10),
        Row(
          children: [
            Expanded(
              child: OutlinedButton.icon(
                onPressed: widget.loadingPc ? null : widget.onRefreshPc,
                icon: const Icon(Icons.sync_rounded, size: 16),
                label: Text(
                  widget.loadingPc ? 'Consultando...' : 'Atualizar PC',
                ),
              ),
            ),
            const SizedBox(width: 8),
            Expanded(
              child: OutlinedButton.icon(
                onPressed: widget.onOpenPairing,
                icon: const Icon(Icons.qr_code_rounded, size: 16),
                label: const Text('Parear PC'),
              ),
            ),
          ],
        ),
      ],
    );
  }
}

class _SegmentButton extends StatelessWidget {
  const _SegmentButton({
    super.key,
    required this.label,
    required this.icon,
    required this.selected,
    required this.accentColor,
    required this.onTap,
  });

  final String label;
  final IconData icon;
  final bool selected;
  final Color accentColor;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    return Material(
      color: selected ? accentColor.withValues(alpha: 0.18) : Colors.transparent,
      borderRadius: BorderRadius.circular(9),
      child: InkWell(
        borderRadius: BorderRadius.circular(9),
        onTap: onTap,
        child: Container(
          height: 36,
          padding: const EdgeInsets.symmetric(horizontal: 6),
          child: Row(
            mainAxisAlignment: MainAxisAlignment.center,
            children: [
              Icon(
                icon,
                size: 15,
                color: selected ? accentColor : UltronColors.textMuted,
              ),
              const SizedBox(width: 5),
              Flexible(
                child: Text(
                  label,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: TextStyle(
                    fontSize: 12,
                    fontWeight: selected ? FontWeight.w700 : FontWeight.w500,
                    color: selected
                        ? UltronColors.textPrimary
                        : UltronColors.textSecondary,
                  ),
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}

class _MetricTile extends StatelessWidget {
  const _MetricTile({
    required this.label,
    required this.value,
    required this.accent,
  });

  final String label;
  final String value;
  final Color accent;

  @override
  Widget build(BuildContext context) {
    return Container(
      constraints: const BoxConstraints(minWidth: 132),
      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 8),
      decoration: BoxDecoration(
        color: const Color(0xFF0A0D13),
        borderRadius: BorderRadius.circular(10),
        border: Border.all(color: UltronColors.border),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            label.toUpperCase(),
            style: UltronTheme.mono.copyWith(
              fontSize: 10,
              letterSpacing: 2.2,
              color: UltronColors.textMuted,
            ),
          ),
          const SizedBox(height: 3),
          Text(
            value,
            style: UltronTheme.mono.copyWith(
              fontSize: 13,
              fontWeight: FontWeight.w700,
              fontFeatures: const [FontFeature.tabularFigures()],
              color: accent,
            ),
          ),
        ],
      ),
    );
  }
}
