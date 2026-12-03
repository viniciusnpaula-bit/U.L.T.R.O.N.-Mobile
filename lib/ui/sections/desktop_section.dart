import 'package:flutter/material.dart';

import '../../services/desktop_pairing_service.dart';
import '../../services/obsidian_service.dart';
import '../../services/signal_ledger_service.dart';
import '../../services/skill_bridge_service.dart';
import '../theme/ultron_theme.dart';
import '../widgets/signal_ledger_panel.dart';
import '../widgets/skill_bridge_panel.dart';

/// Seção Desktop: ponte bidirecional LAN / Tailscale, Skills (Celular ⇄ PC), Mini-Apps e Kill Switch HMAC.
class DesktopSection extends StatefulWidget {
  const DesktopSection({
    super.key,
    required this.pcLanConfigured,
    required this.listenerRunning,
    required this.onOpenPairingScreen,
    required this.onRunSlashCommand,
    this.connectionStatus,
    this.checkingConnection = false,
    this.onVerifyConnection,
    this.signalLedger,
    this.onOpenSignalLedger,
    this.skillBridge,
    this.mobileSkills = const <MobileSkill>[],
    this.onRunPcSkill,
    this.onRefreshPcSkills,
    this.onSyncMobileSkillsToPc,
    this.onExecuteMobileSkill,
  });

  final bool pcLanConfigured;
  final bool listenerRunning;
  final VoidCallback onOpenPairingScreen;
  final Future<void> Function(String slashCommand) onRunSlashCommand;
  final DesktopConnectionStatus? connectionStatus;
  final bool checkingConnection;
  final Future<void> Function()? onVerifyConnection;
  final SignalLedgerService? signalLedger;
  final VoidCallback? onOpenSignalLedger;
  final SkillBridgeService? skillBridge;
  final List<MobileSkill> mobileSkills;
  final Future<void> Function(String skillId)? onRunPcSkill;
  final Future<void> Function()? onRefreshPcSkills;
  final Future<void> Function()? onSyncMobileSkillsToPc;
  final Future<void> Function(MobileSkill skill)? onExecuteMobileSkill;

  @override
  State<DesktopSection> createState() => _DesktopSectionState();
}

class _DesktopSectionState extends State<DesktopSection> {
  final TextEditingController _miniAppController = TextEditingController();
  final TextEditingController _taskController = TextEditingController();

  @override
  void dispose() {
    _miniAppController.dispose();
    _taskController.dispose();
    super.dispose();
  }

  void _launchMiniApp() {
    final spec = _miniAppController.text.trim();
    if (spec.isEmpty) return;
    _miniAppController.clear();
    widget.onRunSlashCommand('/pc miniapp $spec');
  }

  void _delegatePcTask() {
    final query = _taskController.text.trim();
    if (query.isEmpty) return;
    _taskController.clear();
    widget.onRunSlashCommand('/pc tarefa $query');
  }

  @override
  Widget build(BuildContext context) {
    final status = widget.connectionStatus;
    final paired = status?.isPaired ?? widget.pcLanConfigured;
    final online = status?.isOnline ?? false;
    final statusColor = online
        ? UltronColors.positive
        : paired
            ? UltronColors.warning
            : UltronColors.textMuted;
    final statusTitle = online
        ? 'PC conectado e online'
        : paired
            ? 'PC pareado, mas offline'
            : 'Nenhum PC conectado';
    final statusSubtitle = status?.detail ??
        (paired
            ? 'Pareado na rede local — toque em Verificar ou teste em Gerenciar.'
            : 'Use QR Code ou link ultron://pair na mesma rede LAN ou Tailscale.');

    return ListView(
      padding: const EdgeInsets.fromLTRB(16, 8, 16, 24),
      children: [
        const UltronSectionLabel('Estado da ponte LAN / Tailscale'),
        UltronSurfaceCard(
          highlighted: online,
          child: Row(
            children: [
              Container(
                width: 10,
                height: 10,
                decoration: BoxDecoration(
                  shape: BoxShape.circle,
                  color: statusColor,
                ),
              ),
              const SizedBox(width: 12),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      statusTitle,
                      style: const TextStyle(
                        color: UltronColors.textPrimary,
                        fontSize: 14,
                        fontWeight: FontWeight.w600,
                      ),
                    ),
                    const SizedBox(height: 2),
                    Text(
                      statusSubtitle,
                      style: const TextStyle(
                        color: UltronColors.textSecondary,
                        fontSize: 12,
                      ),
                    ),
                  ],
                ),
              ),
              if (paired && widget.onVerifyConnection != null) ...[
                IconButton(
                  tooltip: 'Testar conexão com o PC agora',
                  onPressed: widget.checkingConnection
                      ? null
                      : () => widget.onVerifyConnection!(),
                  icon: widget.checkingConnection
                      ? const SizedBox(
                          width: 16,
                          height: 16,
                          child: CircularProgressIndicator(strokeWidth: 2),
                        )
                      : const Icon(Icons.refresh_rounded, size: 19),
                ),
              ],
              FilledButton(
                onPressed: widget.onOpenPairingScreen,
                child: Text(paired ? 'Gerenciar' : 'Parear QR'),
              ),
            ],
          ),
        ),
        const SizedBox(height: 16),
        if (widget.skillBridge != null &&
            widget.onRunPcSkill != null &&
            widget.onRefreshPcSkills != null &&
            widget.onSyncMobileSkillsToPc != null &&
            widget.onExecuteMobileSkill != null) ...[
          const UltronSectionLabel('Central de Skills (Celular ⇄ PC)'),
          SkillBridgePanel(
            skillBridge: widget.skillBridge!,
            mobileSkills: widget.mobileSkills,
            onRunPcSkill: widget.onRunPcSkill!,
            onRefreshPcSkills: widget.onRefreshPcSkills!,
            onSyncMobileSkillsToPc: widget.onSyncMobileSkillsToPc!,
            onExecuteMobileSkill: widget.onExecuteMobileSkill!,
          ),
          const SizedBox(height: 16),
        ],
        const UltronSectionLabel('Controle remoto'),
        UltronActionTile(
          icon: Icons.monitor_heart_outlined,
          title: 'Verificar status do PC',
          subtitle: 'Testa latência e conectividade da ponte (/pc status)',
          onTap: () => widget.onRunSlashCommand('/pc status'),
        ),
        const SizedBox(height: 8),
        UltronActionTile(
          icon: Icons.thermostat_outlined,
          title: 'Temperatura de CPU e GPU',
          subtitle: 'Lê sensores térmicos do PC via HMAC (/pc temp)',
          onTap: () => widget.onRunSlashCommand('/pc temp'),
        ),
        const SizedBox(height: 8),
        UltronActionTile(
          icon: Icons.pending_actions_outlined,
          title: 'Tarefas e subagentes no PC',
          subtitle: 'Consulta fila de pesquisas delegadas (/pc tarefas)',
          onTap: () => widget.onRunSlashCommand('/pc tarefas'),
        ),
        const SizedBox(height: 8),
        UltronActionTile(
          icon: Icons.terminal_outlined,
          title: 'Listar skills do PC (/pc skills)',
          subtitle: 'Consulta skills disponíveis no U.L.T.R.O.N. Desktop',
          onTap: () => widget.onRunSlashCommand('/pc skills'),
        ),
        const SizedBox(height: 16),
        if (widget.signalLedger != null && widget.onOpenSignalLedger != null) ...[
          const UltronSectionLabel('Quadro Sinal vs. Ruído'),
          SignalLedgerSummaryCard(
            ledger: widget.signalLedger!,
            onOpenBoard: widget.onOpenSignalLedger!,
          ),
          const SizedBox(height: 16),
        ],
        const UltronSectionLabel('Delegar pesquisa profunda ao PC'),
        UltronSurfaceCard(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              const Text(
                'Executar pesquisa pesada nos subagentes do Desktop',
                style: TextStyle(
                  color: UltronColors.textPrimary,
                  fontSize: 13.5,
                  fontWeight: FontWeight.w500,
                ),
              ),
              const SizedBox(height: 4),
              const Text(
                'Envia PC_DELEGATE_TASK assinado com HMAC para poupar bateria no celular.',
                style: TextStyle(
                  color: UltronColors.textSecondary,
                  fontSize: 12,
                  height: 1.35,
                ),
              ),
              const SizedBox(height: 10),
              TextField(
                controller: _taskController,
                onSubmitted: (_) => _delegatePcTask(),
                style: const TextStyle(
                  color: UltronColors.textPrimary,
                  fontSize: 13,
                ),
                decoration: const InputDecoration(
                  hintText: 'Ex: comparativo de inversores de frequência 5 cv',
                ),
              ),
              const SizedBox(height: 10),
              OutlinedButton.icon(
                onPressed: _delegatePcTask,
                icon: const Icon(Icons.send_rounded, size: 16),
                label: const Text('Delegar tarefa ao PC'),
              ),
            ],
          ),
        ),
        const SizedBox(height: 16),
        const UltronSectionLabel('Mini-App local (sandbox)'),
        UltronSurfaceCard(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              const Text(
                'Solicitar criação de Mini-App no Desktop',
                style: TextStyle(
                  color: UltronColors.textPrimary,
                  fontSize: 13.5,
                  fontWeight: FontWeight.w500,
                ),
              ),
              const SizedBox(height: 4),
              const Text(
                'Ação classificada como crítica no ActionGate. Sempre pede confirmação explícita antes de enviar ao PC.',
                style: TextStyle(
                  color: UltronColors.textSecondary,
                  fontSize: 12,
                  height: 1.35,
                ),
              ),
              const SizedBox(height: 10),
              TextField(
                controller: _miniAppController,
                onSubmitted: (_) => _launchMiniApp(),
                style: const TextStyle(
                  color: UltronColors.textPrimary,
                  fontSize: 13,
                ),
                decoration: const InputDecoration(
                  hintText: 'Ex: calculadora de queda de tensão NBR 5410',
                ),
              ),
              const SizedBox(height: 10),
              OutlinedButton.icon(
                onPressed: _launchMiniApp,
                icon: const Icon(Icons.widgets_outlined, size: 16),
                label: const Text('Criar Mini-App via ponte'),
              ),
            ],
          ),
        ),
        const SizedBox(height: 16),
        const UltronSectionLabel('Segurança remota'),
        UltronActionTile(
          icon: Icons.power_settings_new_rounded,
          title: 'Disparar Kill Switch LAN',
          subtitle: 'Bloqueia o PC remotamente via pacote assinado HMAC-SHA256',
          accentColor: UltronColors.crimson,
          onTap: () => widget.onRunSlashCommand('/killswitch'),
        ),
      ],
    );
  }
}
