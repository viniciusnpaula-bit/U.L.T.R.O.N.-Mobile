import 'dart:async';

import 'package:flutter/material.dart';

import '../../services/plugin_manager_service.dart';
import '../theme/ultron_theme.dart';

class PluginsSection extends StatefulWidget {
  const PluginsSection({
    super.key,
    required this.dynamicIslandEnabled,
    required this.onToggleDynamicIsland,
    required this.onConfigureDynamicIsland,
    this.pluginManager,
    this.checkRemoteOnInit = true,
  });

  final bool dynamicIslandEnabled;
  final VoidCallback onToggleDynamicIsland;
  final VoidCallback onConfigureDynamicIsland;
  final PluginManagerService? pluginManager;
  final bool checkRemoteOnInit;

  @override
  State<PluginsSection> createState() => _PluginsSectionState();
}

class _PluginsSectionState extends State<PluginsSection> {
  late final PluginManagerService _service =
      widget.pluginManager ?? PluginManagerService();

  bool _loading = true;
  bool _checkingRemote = false;
  String? _statusBanner;
  List<PluginCatalogEntry> _entries = const [];
  final Map<String, double?> _downloadProgress = {};
  final Set<String> _busyPluginIds = {};

  @override
  void initState() {
    super.initState();
    unawaited(_refreshCatalog(checkRemote: widget.checkRemoteOnInit));
  }

  Future<void> _refreshCatalog({required bool checkRemote}) async {
    if (!mounted) return;
    setState(() {
      _loading = _entries.isEmpty;
      _checkingRemote = checkRemote;
    });
    try {
      final items = await _service.inspectCatalog(checkRemote: checkRemote);
      if (!mounted) return;
      setState(() {
        _entries = items;
        _loading = false;
        _checkingRemote = false;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _loading = false;
        _checkingRemote = false;
        _statusBanner = 'Não foi possível verificar plugins agora: $e';
      });
    }
  }

  Future<bool> _showPlayProtectDialog(PluginCatalogEntry entry) async {
    final result = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: UltronColors.surfaceElevated,
        title: const Text(
          'Instalação de Plugin U.L.T.R.O.N.',
          style: TextStyle(fontSize: 16, fontWeight: FontWeight.w600),
        ),
        content: Text(
          'O módulo ${entry.manifest.name} é um APK oficial complementar do '
          'U.L.T.R.O.N. hospedado no GitHub Releases.\n\n'
          '• Verificação SHA-256 obrigatória antes de abrir o instalador.\n'
          '• Como é instalado fora da Play Store (sideloading), o Android ou o '
          'Google Play Protect pode pedir confirmação ("Instalar apps desconhecidos" '
          'ou "Verificar app").\n'
          '• Após instalar, a assinatura digital é validada com o U.L.T.R.O.N. Core.',
          style: const TextStyle(
            fontSize: 13,
            color: UltronColors.textSecondary,
            height: 1.4,
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(ctx).pop(false),
            child: const Text('Cancelar'),
          ),
          FilledButton(
            onPressed: () => Navigator.of(ctx).pop(true),
            child: const Text('Baixar e Instalar'),
          ),
        ],
      ),
    );
    return result == true;
  }

  Future<void> _downloadAndInstall(PluginCatalogEntry entry) async {
    final release = entry.latestRelease;
    if (release == null) {
      _showFeedback(
        'Nenhuma release publicada no GitHub para ${entry.manifest.name} ainda.',
      );
      return;
    }
    final confirmed = await _showPlayProtectDialog(entry);
    if (!confirmed || !mounted) return;

    final id = entry.manifest.id;
    setState(() {
      _busyPluginIds.add(id);
      _downloadProgress[id] = 0.0;
      _statusBanner = null;
    });
    try {
      final apkFile = await _service.downloadPluginApk(
        release,
        onProgress: (p) {
          if (!mounted) return;
          setState(() => _downloadProgress[id] = p);
        },
      );
      await _service.installApkFile(apkFile);
      _showFeedback(
        'APK validado via SHA-256. Conclua a instalação no Android para ativar ${entry.manifest.name}.',
      );
      await _refreshCatalog(checkRemote: false);
    } catch (e) {
      _showFeedback('Falha na instalação de ${entry.manifest.name}: $e');
    } finally {
      if (mounted) {
        setState(() {
          _busyPluginIds.remove(id);
          _downloadProgress.remove(id);
        });
      }
    }
  }

  Future<void> _openPlugin(PluginCatalogEntry entry) async {
    final ok = await _service.launchPlugin(entry.manifest.packageName);
    if (!ok) {
      _showFeedback(
        'Não foi possível abrir ${entry.manifest.name} (${entry.manifest.packageName}). Verifique se o módulo está instalado.',
      );
    }
  }

  void _showFeedback(String msg) {
    if (!mounted) return;
    setState(() => _statusBanner = msg);
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(content: Text(msg, style: const TextStyle(fontSize: 12))),
    );
  }

  @override
  Widget build(BuildContext context) {
    final accent = UltronTheme.accentOf(context);
    return RefreshIndicator(
      onRefresh: () => _refreshCatalog(checkRemote: true),
      child: ListView(
        padding: const EdgeInsets.fromLTRB(16, 8, 16, 28),
        children: [
          Row(
            children: [
              const Expanded(child: UltronSectionLabel('Plugins Modulares')),
              IconButton(
                tooltip: 'Verificar catálogo e atualizações',
                onPressed: _checkingRemote
                    ? null
                    : () => unawaited(_refreshCatalog(checkRemote: true)),
                icon: _checkingRemote
                    ? SizedBox(
                        width: 16,
                        height: 16,
                        child: CircularProgressIndicator(
                          strokeWidth: 2,
                          color: accent,
                        ),
                      )
                    : const Icon(Icons.refresh_rounded, size: 19),
              ),
            ],
          ),
          if (_statusBanner != null) ...[
            UltronSurfaceCard(
              child: Text(
                _statusBanner!,
                style: const TextStyle(
                  fontSize: 12,
                  color: UltronColors.textSecondary,
                ),
              ),
            ),
            const SizedBox(height: 12),
          ],
          if (_loading)
            const Padding(
              padding: EdgeInsets.symmetric(vertical: 28),
              child: Center(child: CircularProgressIndicator(strokeWidth: 2)),
            )
          else
            for (final entry in _entries) ...[
              _buildPluginCard(context, entry, accent),
              const SizedBox(height: 12),
            ],
          const SizedBox(height: 8),
          const UltronSectionLabel('Ilha Dinâmica Integrada (Core)'),
          UltronSurfaceCard(
            child: Material(
              type: MaterialType.transparency,
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  SwitchListTile.adaptive(
                    contentPadding: EdgeInsets.zero,
                    value: widget.dynamicIslandEnabled,
                    onChanged: (_) => widget.onToggleDynamicIsland(),
                    title: const Text(
                      'Ilha Dinâmica Nativa (Fallback Core)',
                      style:
                          TextStyle(fontSize: 14, fontWeight: FontWeight.w500),
                    ),
                    subtitle: Text(
                      widget.dynamicIslandEnabled
                          ? 'Ativa com opção de parar escuta ao tocar/arrastar e pausar sentinela.'
                          : 'Fica disponível automaticamente mesmo sem instalar APKs extras.',
                      style: const TextStyle(
                        fontSize: 12,
                        color: UltronColors.textSecondary,
                      ),
                    ),
                  ),
                  const Divider(height: 1),
                  UltronActionTile(
                    icon: Icons.tune_rounded,
                    title: 'Configurar posição da Ilha integrada',
                    subtitle:
                        'Ajuste no recorte da câmera ou laterais e proteção em vídeos',
                    onTap: widget.onConfigureDynamicIsland,
                  ),
                ],
              ),
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildPluginCard(
    BuildContext context,
    PluginCatalogEntry entry,
    Color accent,
  ) {
    final m = entry.manifest;
    final status = entry.status;
    final busy = _busyPluginIds.contains(m.id);
    final progress = _downloadProgress[m.id];

    final (badgeText, badgeColor) = switch (status) {
      PluginAvailabilityStatus.installedUpToDate => (
          'Instalado ${entry.installed.versionName ?? ""}'.trim(),
          UltronColors.positive,
        ),
      PluginAvailabilityStatus.updateAvailable => (
          'Atualização v${entry.latestRelease?.version ?? ""}',
          UltronColors.warning,
        ),
      PluginAvailabilityStatus.notInstalled => (
          'Disponível v${entry.latestRelease?.version ?? ""}',
          accent,
        ),
      PluginAvailabilityStatus.notPublishedYet => (
          'Em desenvolvimento',
          UltronColors.textMuted,
        ),
    };

    return UltronSurfaceCard(
      highlighted: entry.installed.installed,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Container(
                width: 40,
                height: 40,
                decoration: BoxDecoration(
                  color: accent.withValues(alpha: 0.14),
                  borderRadius: BorderRadius.circular(11),
                ),
                child: Icon(
                  Icons.extension_rounded,
                  color: accent,
                  size: 20,
                ),
              ),
              const SizedBox(width: 12),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      m.name,
                      style: const TextStyle(
                        fontSize: 15,
                        fontWeight: FontWeight.w600,
                        color: UltronColors.textPrimary,
                      ),
                    ),
                    const SizedBox(height: 2),
                    Text(
                      m.subtitle,
                      style: const TextStyle(
                        fontSize: 12,
                        color: UltronColors.textSecondary,
                      ),
                    ),
                  ],
                ),
              ),
              const SizedBox(width: 8),
              Container(
                padding:
                    const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
                decoration: BoxDecoration(
                  color: badgeColor.withValues(alpha: 0.14),
                  borderRadius: BorderRadius.circular(999),
                  border: Border.all(
                    color: badgeColor.withValues(alpha: 0.45),
                  ),
                ),
                child: Text(
                  badgeText,
                  style: TextStyle(
                    fontSize: 10.5,
                    fontWeight: FontWeight.w600,
                    color: badgeColor,
                  ),
                ),
              ),
            ],
          ),
          const SizedBox(height: 10),
          Text(
            m.description,
            style: const TextStyle(
              fontSize: 12.5,
              color: UltronColors.textSecondary,
              height: 1.4,
            ),
          ),
          const SizedBox(height: 8),
          Text(
            m.packageName,
            style: UltronTheme.mono.copyWith(
              fontSize: 11,
              color: UltronColors.textMuted,
            ),
          ),
          if (entry.installed.installed) ...[
            const SizedBox(height: 6),
            Text(
              entry.installed.sameSignatureAsCore
                  ? 'Assinatura verificada em paridade com o U.L.T.R.O.N. Core'
                  : 'Assinatura distinta do Core (verifique build/chave antes de integrar AIDL)',
              style: TextStyle(
                fontSize: 11.5,
                color: entry.installed.sameSignatureAsCore
                    ? UltronColors.positive
                    : UltronColors.warning,
              ),
            ),
          ],
          if (m.features.isNotEmpty) ...[
            const SizedBox(height: 10),
            for (final feat in m.features)
              Padding(
                padding: const EdgeInsets.only(bottom: 4),
                child: Row(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Icon(
                      Icons.check_circle_outline_rounded,
                      size: 14,
                      color: accent,
                    ),
                    const SizedBox(width: 6),
                    Expanded(
                      child: Text(
                        feat,
                        style: const TextStyle(
                          fontSize: 12,
                          color: UltronColors.textSecondary,
                        ),
                      ),
                    ),
                  ],
                ),
              ),
          ],
          if (m.permissionsNote.isNotEmpty) ...[
            const SizedBox(height: 6),
            Text(
              m.permissionsNote,
              style: const TextStyle(
                fontSize: 11.5,
                color: UltronColors.textMuted,
              ),
            ),
          ],
          if (busy) ...[
            const SizedBox(height: 12),
            LinearProgressIndicator(value: progress),
            const SizedBox(height: 4),
            Text(
              progress == null
                  ? 'Baixando APK e validando SHA-256…'
                  : 'Baixando ${(progress * 100).round()}% + verificando SHA-256…',
              style: const TextStyle(
                fontSize: 11.5,
                color: UltronColors.textSecondary,
              ),
            ),
          ],
          const SizedBox(height: 12),
          Wrap(
            spacing: 8,
            runSpacing: 8,
            children: [
              if (entry.installed.installed)
                FilledButton.icon(
                  onPressed: busy ? null : () => unawaited(_openPlugin(entry)),
                  icon: const Icon(Icons.auto_awesome_rounded, size: 17),
                  label: const Text('Configurar Ilha'),
                ),
              if (status == PluginAvailabilityStatus.notInstalled ||
                  status == PluginAvailabilityStatus.updateAvailable)
                FilledButton.icon(
                  onPressed:
                      busy ? null : () => unawaited(_downloadAndInstall(entry)),
                  icon: const Icon(Icons.download_rounded, size: 17),
                  label: Text(
                    status == PluginAvailabilityStatus.updateAvailable
                        ? 'Atualizar Plugin'
                        : 'Baixar e Instalar',
                  ),
                ),
              if (status == PluginAvailabilityStatus.notPublishedYet)
                OutlinedButton.icon(
                  onPressed: null,
                  icon: const Icon(Icons.schedule_rounded, size: 17),
                  label: const Text('Aguardando 1ª Release'),
                ),
            ],
          ),
        ],
      ),
    );
  }
}
