import 'dart:typed_data';
import 'package:flutter/material.dart';
import '../../models/vault_models.dart';
import '../../services/vault_controller.dart';
import '../widgets/obsidian_primitives.dart';

class VaultHomeScreen extends StatefulWidget {
  const VaultHomeScreen({super.key, required this.controller});

  final VaultController controller;

  @override
  State<VaultHomeScreen> createState() => _VaultHomeScreenState();
}

class _VaultHomeScreenState extends State<VaultHomeScreen> {
  int _tabIndex = 0;
  double _pullDownOffset = 0;
  bool _lockingAnimation = false;
  final Set<String> _revealedCredentialIds = <String>{};
  final Map<String, Uint8List> _thumbnailCache = <String, Uint8List>{};

  @override
  void dispose() {
    for (final bytes in _thumbnailCache.values) {
      bytes.fillRange(0, bytes.length, 0);
    }
    _thumbnailCache.clear();
    super.dispose();
  }

  Future<void> _triggerInstantLock({bool exitToCore = true}) async {
    if (_lockingAnimation) return;
    setState(() {
      _lockingAnimation = true;
      _revealedCredentialIds.clear();
      for (final bytes in _thumbnailCache.values) {
        bytes.fillRange(0, bytes.length, 0);
      }
      _thumbnailCache.clear();
    });
    await Future<void>.delayed(const Duration(milliseconds: 220));
    await widget.controller.lockImmediately(exitToCore: exitToCore);
  }

  Future<Uint8List?> _loadMediaBytes(String docId, {int pageIndex = 0}) async {
    final key = '$docId:$pageIndex';
    final cached = _thumbnailCache[key];
    if (cached != null) return cached;
    final loaded = await widget.controller.readDecryptedDocumentBytes(
      docId,
      pageIndex: pageIndex,
    );
    if (loaded != null && mounted) {
      _thumbnailCache[key] = loaded;
    }
    return loaded;
  }

  @override
  Widget build(BuildContext context) {
    final palette = widget.controller.palette;
    final activeFilter = widget.controller.activeSpaceFilterId;
    final filterSpace = activeFilter == null
        ? null
        : widget.controller.customSpaces
            .where((s) => s.id == activeFilter)
            .firstOrNull;

    return Scaffold(
      backgroundColor: VaultThemeTokens.bgPrimary,
      body: SafeArea(
        child: Stack(
          children: [
            Column(
              children: [
                TopStatusBarLine(
                  palette: palette,
                  discreetMode: widget.controller.launchConfig.discreetMode,
                  statusLabel: 'COFRE // ARMAZENAMENTO ISOLADO',
                ),
                _buildPullDownLockStrip(palette),
                _buildHeader(palette, filterSpace),
                if (widget.controller.clipboardSecondsRemaining > 0)
                  _buildClipboardBanner(palette),
                Expanded(
                  child: IndexedStack(
                    index: _tabIndex,
                    children: [
                      _buildDossiersTab(palette),
                      _buildCredentialsTab(palette),
                      _buildDocumentsTab(palette),
                      _buildSpacesTab(palette),
                    ],
                  ),
                ),
                _buildBottomNav(palette),
              ],
            ),
            if (_lockingAnimation) _buildMechanicalSealOverlay(palette),
          ],
        ),
      ),
    );
  }

  Widget _buildPullDownLockStrip(VaultCorePalette palette) {
    final progress = (_pullDownOffset / 72.0).clamp(0.0, 1.0);
    return GestureDetector(
      key: const Key('pull_to_lock_strip'),
      behavior: HitTestBehavior.opaque,
      onVerticalDragUpdate: (details) {
        if (details.delta.dy > 0) {
          setState(() {
            _pullDownOffset = (_pullDownOffset + details.delta.dy).clamp(0.0, 96.0);
          });
        }
      },
      onVerticalDragEnd: (_) {
        if (_pullDownOffset >= 64.0) {
          _triggerInstantLock();
        } else {
          setState(() => _pullDownOffset = 0);
        }
      },
      onVerticalDragCancel: () => setState(() => _pullDownOffset = 0),
      child: Container(
        width: double.infinity,
        padding: const EdgeInsets.symmetric(vertical: 6),
        color: VaultThemeTokens.bgSecondary,
        child: Column(
          children: [
            Container(
              width: 36 + (progress * 44),
              height: 3,
              decoration: BoxDecoration(
                color: progress > 0.75 ? palette.primary : VaultThemeTokens.borderSteelStrong,
                borderRadius: BorderRadius.circular(2),
              ),
            ),
            if (_pullDownOffset > 12)
              Padding(
                padding: const EdgeInsets.only(top: 4),
                child: Text(
                  progress >= 0.88 ? 'SOLTE PARA TRANCAR E LIMPAR RAM' : 'PUXE PARA TRANCAR',
                  style: TextStyle(
                    fontSize: 9,
                    letterSpacing: 1.4,
                    fontWeight: FontWeight.w700,
                    color: progress >= 0.88 ? palette.primary : VaultThemeTokens.textMuted,
                  ),
                ),
              ),
          ],
        ),
      ),
    );
  }

  Widget _buildHeader(VaultCorePalette palette, CustomSpaceEntry? filterSpace) {
    final titles = [
      'Dossiês',
      'Chaves & Credenciais',
      'Documentos & Mídia',
      'Espaços Customizáveis',
    ];
    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 10, 16, 8),
      child: Row(
        children: [
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  titles[_tabIndex],
                  style: const TextStyle(
                    fontSize: 20,
                    fontWeight: FontWeight.w700,
                    color: VaultThemeTokens.textPrimary,
                  ),
                ),
                if (filterSpace != null)
                  Padding(
                    padding: const EdgeInsets.only(top: 4),
                    child: GestureDetector(
                      onTap: () => widget.controller.setSpaceFilter(null),
                      child: Container(
                        padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
                        decoration: BoxDecoration(
                          color: palette.dark,
                          border: Border.all(color: palette.border, width: 1),
                          borderRadius: BorderRadius.circular(6),
                        ),
                        child: Text(
                          'Espaço: ${filterSpace.shortCode} · ${filterSpace.name} ×',
                          style: TextStyle(
                            fontSize: 11,
                            color: palette.primary,
                            fontWeight: FontWeight.w600,
                          ),
                        ),
                      ),
                    ),
                  ),
              ],
            ),
          ),
          if (!widget.controller.isDuressSession)
            IconButton(
              key: const Key('vault_settings_btn'),
              tooltip: 'Segurança e Camuflagem',
              onPressed: () => _openSecuritySheet(palette),
              icon: const Icon(Icons.tune_rounded, color: VaultThemeTokens.textMuted),
            ),
          const SizedBox(width: 4),
          FilledButton.icon(
            key: const Key('lock_now_btn'),
            style: FilledButton.styleFrom(
              backgroundColor: palette.dark,
              foregroundColor: palette.primary,
              side: BorderSide(color: palette.border, width: 1),
              padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
            ),
            onPressed: () => _triggerInstantLock(exitToCore: true),
            icon: const Icon(Icons.lock_rounded, size: 16),
            label: const Text(
              'Trancar',
              style: TextStyle(fontSize: 12, fontWeight: FontWeight.w700),
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildClipboardBanner(VaultCorePalette palette) {
    return Container(
      key: const Key('clipboard_countdown_banner'),
      margin: const EdgeInsets.fromLTRB(16, 0, 16, 8),
      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
      decoration: BoxDecoration(
        color: palette.dark,
        borderRadius: BorderRadius.circular(8),
        border: Border.all(color: palette.border, width: 1),
      ),
      child: Row(
        children: [
          Icon(Icons.timer_outlined, size: 16, color: palette.primary),
          const SizedBox(width: 8),
          Expanded(
            child: Text(
              'Área de transferência protegida será limpa em ${widget.controller.clipboardSecondsRemaining}s',
              style: const TextStyle(fontSize: 12, color: VaultThemeTokens.textPrimary),
            ),
          ),
          TextButton(
            key: const Key('clear_clipboard_now_btn'),
            onPressed: widget.controller.clearClipboardNow,
            child: Text(
              'Limpar',
              style: TextStyle(color: palette.primary, fontWeight: FontWeight.w700, fontSize: 12),
            ),
          ),
        ],
      ),
    );
  }

  // ---- Compartment 1: Dossiês ----

  Widget _buildDossiersTab(VaultCorePalette palette) {
    final items = widget.controller.dossiers;
    return Scaffold(
      backgroundColor: Colors.transparent,
      floatingActionButton: FloatingActionButton.extended(
        key: const Key('add_dossier_fab'),
        backgroundColor: palette.primary,
        foregroundColor: Colors.white,
        onPressed: () => _openDossierEditor(palette),
        icon: const Icon(Icons.note_add_outlined),
        label: const Text('Novo Dossiê'),
      ),
      body: items.isEmpty
          ? _emptyState(
              icon: Icons.article_outlined,
              title: 'Nenhum dossiê registrado',
              subtitle: 'Notas editoriais, checklists táticos e anexos locais cifrados.',
            )
          : ListView.separated(
              padding: const EdgeInsets.fromLTRB(16, 4, 16, 92),
              itemCount: items.length,
              separatorBuilder: (_, __) => const SizedBox(height: 10),
              itemBuilder: (context, index) {
                final item = items[index];
                return ObsidianCard(
                  onTap: () => _openDossierEditor(palette, existing: item),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Row(
                        children: [
                          Expanded(
                            child: Text(
                              item.title,
                              style: const TextStyle(
                                fontSize: 16,
                                fontWeight: FontWeight.w700,
                                color: VaultThemeTokens.textPrimary,
                              ),
                            ),
                          ),
                          IconButton(
                            icon: const Icon(Icons.delete_outline,
                                size: 18, color: VaultThemeTokens.textMuted),
                            onPressed: () => widget.controller.deleteDossier(item.id),
                          ),
                        ],
                      ),
                      if (item.body.isNotEmpty) ...[
                        const SizedBox(height: 4),
                        Text(
                          item.body,
                          style: const TextStyle(
                            fontSize: 13,
                            height: 1.4,
                            color: VaultThemeTokens.textMuted,
                          ),
                          maxLines: 4,
                          overflow: TextOverflow.ellipsis,
                        ),
                      ],
                      if (item.checklist.isNotEmpty) ...[
                        const SizedBox(height: 10),
                        ...item.checklist.map(
                          (check) => InkWell(
                            onTap: () =>
                                widget.controller.toggleChecklistItem(item, check.id),
                            child: Padding(
                              padding: const EdgeInsets.symmetric(vertical: 4),
                              child: Row(
                                children: [
                                  Icon(
                                    check.done
                                        ? Icons.check_box_rounded
                                        : Icons.check_box_outline_blank_rounded,
                                    size: 18,
                                    color: check.done
                                        ? palette.primary
                                        : VaultThemeTokens.textMuted,
                                  ),
                                  const SizedBox(width: 8),
                                  Expanded(
                                    child: Text(
                                      check.text,
                                      style: TextStyle(
                                        fontSize: 13,
                                        color: check.done
                                            ? VaultThemeTokens.textMuted
                                            : VaultThemeTokens.textPrimary,
                                        decoration: check.done
                                            ? TextDecoration.lineThrough
                                            : TextDecoration.none,
                                      ),
                                    ),
                                  ),
                                ],
                              ),
                            ),
                          ),
                        ),
                      ],
                      if (item.attachmentIds.isNotEmpty) ...[
                        const SizedBox(height: 10),
                        SizedBox(
                          height: 64,
                          child: ListView.separated(
                            scrollDirection: Axis.horizontal,
                            itemCount: item.attachmentIds.length,
                            separatorBuilder: (_, __) => const SizedBox(width: 8),
                            itemBuilder: (_, idx) {
                              final docId = item.attachmentIds[idx];
                              return FutureBuilder<Uint8List?>(
                                future: _loadMediaBytes(docId),
                                builder: (context, snap) {
                                  if (!snap.hasData || snap.data == null) {
                                    return Container(
                                      width: 64,
                                      height: 64,
                                      decoration: BoxDecoration(
                                        color: VaultThemeTokens.bgSecondary,
                                        borderRadius: BorderRadius.circular(6),
                                        border: Border.all(
                                            color: VaultThemeTokens.borderSteel),
                                      ),
                                      child: const Icon(Icons.image_outlined,
                                          size: 20, color: VaultThemeTokens.textMuted),
                                    );
                                  }
                                  return ClipRRect(
                                    borderRadius: BorderRadius.circular(6),
                                    child: Image.memory(
                                      snap.data!,
                                      width: 64,
                                      height: 64,
                                      fit: BoxFit.cover,
                                      errorBuilder: (_, __, ___) => const SizedBox(
                                        width: 64,
                                        height: 64,
                                        child: Icon(Icons.broken_image_outlined,
                                            color: VaultThemeTokens.textMuted),
                                      ),
                                    ),
                                  );
                                },
                              );
                            },
                          ),
                        ),
                      ],
                    ],
                  ),
                );
              },
            ),
    );
  }

  // ---- Compartment 2: Chaves e Credenciais ----

  Widget _buildCredentialsTab(VaultCorePalette palette) {
    final items = widget.controller.credentials;
    return Scaffold(
      backgroundColor: Colors.transparent,
      floatingActionButton: FloatingActionButton.extended(
        key: const Key('add_credential_fab'),
        backgroundColor: palette.primary,
        foregroundColor: Colors.white,
        onPressed: () => _openCredentialEditor(palette),
        icon: const Icon(Icons.vpn_key_outlined),
        label: const Text('Nova Chave'),
      ),
      body: items.isEmpty
          ? _emptyState(
              icon: Icons.key_off_outlined,
              title: 'Nenhuma credencial salva',
              subtitle: 'Campos mascarados com cópia sensível e auto-limpeza em 30s.',
            )
          : ListView.separated(
              padding: const EdgeInsets.fromLTRB(16, 4, 16, 92),
              itemCount: items.length,
              separatorBuilder: (_, __) => const SizedBox(height: 10),
              itemBuilder: (context, index) {
                final item = items[index];
                final revealed = _revealedCredentialIds.contains(item.id);
                final isCopied = widget.controller.copiedCredentialId == item.id &&
                    widget.controller.clipboardSecondsRemaining > 0;

                return ObsidianCard(
                  onTap: () => _openCredentialEditor(palette, existing: item),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Row(
                        children: [
                          Expanded(
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                Text(
                                  item.label,
                                  style: const TextStyle(
                                    fontSize: 15,
                                    fontWeight: FontWeight.w700,
                                    color: VaultThemeTokens.textPrimary,
                                  ),
                                ),
                                if (item.service.isNotEmpty || item.username.isNotEmpty)
                                  Text(
                                    [item.service, item.username]
                                        .where((s) => s.isNotEmpty)
                                        .join(' · '),
                                    style: const TextStyle(
                                      fontSize: 12,
                                      color: VaultThemeTokens.textMuted,
                                    ),
                                  ),
                              ],
                            ),
                          ),
                          IconButton(
                            icon: const Icon(Icons.delete_outline,
                                size: 18, color: VaultThemeTokens.textMuted),
                            onPressed: () => widget.controller.deleteCredential(item.id),
                          ),
                        ],
                      ),
                      const SizedBox(height: 10),
                      Container(
                        padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 8),
                        decoration: BoxDecoration(
                          color: VaultThemeTokens.bgSecondary,
                          borderRadius: BorderRadius.circular(8),
                          border: Border.all(color: VaultThemeTokens.borderSteel, width: 1),
                        ),
                        child: Row(
                          children: [
                            Expanded(
                              child: Text(
                                revealed ? item.secret : '••••••••••••••••',
                                key: Key('credential_secret_${item.id}'),
                                style: const TextStyle(
                                  fontFamily: 'monospace',
                                  fontSize: 13,
                                  color: VaultThemeTokens.textPrimary,
                                ),
                              ),
                            ),
                            IconButton(
                              key: Key('credential_peek_${item.id}'),
                              tooltip: revealed ? 'Ocultar' : 'Revelar',
                              onPressed: () {
                                setState(() {
                                  if (revealed) {
                                    _revealedCredentialIds.remove(item.id);
                                  } else {
                                    _revealedCredentialIds.add(item.id);
                                  }
                                });
                              },
                              icon: Icon(
                                revealed
                                    ? Icons.visibility_off_outlined
                                    : Icons.visibility_outlined,
                                size: 18,
                                color: VaultThemeTokens.textMuted,
                              ),
                            ),
                            FilledButton.tonal(
                              key: Key('credential_copy_${item.id}'),
                              style: FilledButton.styleFrom(
                                backgroundColor: palette.dark,
                                foregroundColor: palette.primary,
                                padding: const EdgeInsets.symmetric(
                                    horizontal: 12, vertical: 6),
                              ),
                              onPressed: () =>
                                  widget.controller.copyCredentialSecret(item),
                              child: Text(
                                isCopied
                                    ? '${widget.controller.clipboardSecondsRemaining}s'
                                    : 'Copiar',
                                style: const TextStyle(
                                    fontSize: 12, fontWeight: FontWeight.w700),
                              ),
                            ),
                          ],
                        ),
                      ),
                    ],
                  ),
                );
              },
            ),
    );
  }

  // ---- Compartment 3: Documentos e Mídia ----

  Widget _buildDocumentsTab(VaultCorePalette palette) {
    final items = widget.controller.documents;
    return Scaffold(
      backgroundColor: Colors.transparent,
      floatingActionButton: FloatingActionButton.extended(
        key: const Key('import_media_fab'),
        backgroundColor: palette.primary,
        foregroundColor: Colors.white,
        onPressed: () => widget.controller.importPrivateDocument(),
        icon: const Icon(Icons.add_photo_alternate_outlined),
        label: const Text('Importar Foto / PDF'),
      ),
      body: items.isEmpty
          ? _emptyState(
              icon: Icons.folder_off_outlined,
              title: 'Nenhum documento cifrado',
              subtitle:
                  'Fotos e PDFs são salvos apenas no cofre privado e nunca na galeria pública.',
            )
          : GridView.builder(
              padding: const EdgeInsets.fromLTRB(16, 4, 16, 92),
              gridDelegate: const SliverGridDelegateWithFixedCrossAxisCount(
                crossAxisCount: 2,
                mainAxisSpacing: 10,
                crossAxisSpacing: 10,
                childAspectRatio: 0.92,
              ),
              itemCount: items.length,
              itemBuilder: (context, index) {
                final doc = items[index];
                return ObsidianCard(
                  padding: const EdgeInsets.all(10),
                  onTap: () => _openMediaViewer(palette, doc),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Expanded(
                        child: Container(
                          width: double.infinity,
                          decoration: BoxDecoration(
                            color: VaultThemeTokens.bgSecondary,
                            borderRadius: BorderRadius.circular(8),
                            border: Border.all(color: VaultThemeTokens.borderSteel),
                          ),
                          child: FutureBuilder<Uint8List?>(
                            future: _loadMediaBytes(doc.id, pageIndex: 0),
                            builder: (context, snap) {
                              if (!snap.hasData || snap.data == null) {
                                return Icon(
                                  doc.isPdf
                                      ? Icons.picture_as_pdf_outlined
                                      : Icons.image_outlined,
                                  color: palette.primary,
                                  size: 32,
                                );
                              }
                              return ClipRRect(
                                borderRadius: BorderRadius.circular(7),
                                child: Image.memory(
                                  snap.data!,
                                  fit: BoxFit.cover,
                                  errorBuilder: (_, __, ___) => Icon(
                                    doc.isPdf
                                        ? Icons.picture_as_pdf_outlined
                                        : Icons.image_outlined,
                                    color: palette.primary,
                                    size: 32,
                                  ),
                                ),
                              );
                            },
                          ),
                        ),
                      ),
                      const SizedBox(height: 8),
                      Row(
                        children: [
                          Expanded(
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                Text(
                                  doc.title,
                                  maxLines: 1,
                                  overflow: TextOverflow.ellipsis,
                                  style: const TextStyle(
                                    fontSize: 12,
                                    fontWeight: FontWeight.w600,
                                    color: VaultThemeTokens.textPrimary,
                                  ),
                                ),
                                Text(
                                  doc.isPdf
                                      ? 'PDF · ${doc.pageCount} pág.'
                                      : '${(doc.sizeBytes / 1024).ceil()} KB',
                                  style: const TextStyle(
                                    fontSize: 10,
                                    color: VaultThemeTokens.textMuted,
                                  ),
                                ),
                              ],
                            ),
                          ),
                          IconButton(
                            padding: EdgeInsets.zero,
                            constraints: const BoxConstraints(minWidth: 28, minHeight: 28),
                            icon: const Icon(Icons.delete_outline,
                                size: 16, color: VaultThemeTokens.textMuted),
                            onPressed: () => widget.controller.deleteDocument(doc.id),
                          ),
                        ],
                      ),
                    ],
                  ),
                );
              },
            ),
    );
  }

  // ---- Compartment 4: Espaços Customizáveis ----

  Widget _buildSpacesTab(VaultCorePalette palette) {
    final spaces = widget.controller.customSpaces;
    return Scaffold(
      backgroundColor: Colors.transparent,
      floatingActionButton: FloatingActionButton.extended(
        key: const Key('add_space_fab'),
        backgroundColor: palette.primary,
        foregroundColor: Colors.white,
        onPressed: () => _openSpaceEditor(palette),
        icon: const Icon(Icons.hexagon_outlined),
        label: const Text('Novo Espaço'),
      ),
      body: spaces.isEmpty
          ? _emptyState(
              icon: Icons.hexagon_outlined,
              title: 'Nenhum espaço customizado',
              subtitle:
                  'Organize coleções com monogramas geométricos ou códigos curtos.',
            )
          : ListView.separated(
              padding: const EdgeInsets.fromLTRB(16, 4, 16, 92),
              itemCount: spaces.length,
              separatorBuilder: (_, __) => const SizedBox(height: 10),
              itemBuilder: (context, index) {
                final space = spaces[index];
                final selected = widget.controller.activeSpaceFilterId == space.id;
                return ObsidianCard(
                  borderColor: selected ? palette.primary : null,
                  onTap: () {
                    widget.controller.setSpaceFilter(selected ? null : space.id);
                    setState(() => _tabIndex = 0);
                  },
                  child: Row(
                    children: [
                      MonogramGlyph(
                        shape: space.monogramShape,
                        shortCode: space.shortCode,
                        accentColor: palette.primary,
                      ),
                      const SizedBox(width: 14),
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(
                              space.name,
                              style: const TextStyle(
                                fontSize: 15,
                                fontWeight: FontWeight.w700,
                                color: VaultThemeTokens.textPrimary,
                              ),
                            ),
                            Text(
                              '${space.shortCode} · ${space.monogramShape.label}',
                              style: const TextStyle(
                                fontSize: 12,
                                color: VaultThemeTokens.textMuted,
                              ),
                            ),
                          ],
                        ),
                      ),
                      IconButton(
                        icon: const Icon(Icons.delete_outline,
                            size: 18, color: VaultThemeTokens.textMuted),
                        onPressed: () => widget.controller.deleteCustomSpace(space.id),
                      ),
                    ],
                  ),
                );
              },
            ),
    );
  }

  Widget _buildBottomNav(VaultCorePalette palette) {
    return Container(
      decoration: const BoxDecoration(
        color: VaultThemeTokens.bgSecondary,
        border: Border(
          top: BorderSide(color: VaultThemeTokens.borderSteel, width: 1),
        ),
      ),
      child: NavigationBar(
        backgroundColor: VaultThemeTokens.bgSecondary,
        indicatorColor: palette.dark,
        selectedIndex: _tabIndex,
        onDestinationSelected: (idx) => setState(() => _tabIndex = idx),
        labelBehavior: NavigationDestinationLabelBehavior.alwaysShow,
        destinations: [
          NavigationDestination(
            icon: const Icon(Icons.article_outlined, color: VaultThemeTokens.textMuted),
            selectedIcon: Icon(Icons.article, color: palette.primary),
            label: 'Dossiês',
          ),
          NavigationDestination(
            icon: const Icon(Icons.vpn_key_outlined, color: VaultThemeTokens.textMuted),
            selectedIcon: Icon(Icons.vpn_key, color: palette.primary),
            label: 'Chaves',
          ),
          NavigationDestination(
            icon: const Icon(Icons.folder_outlined, color: VaultThemeTokens.textMuted),
            selectedIcon: Icon(Icons.folder, color: palette.primary),
            label: 'Mídia',
          ),
          NavigationDestination(
            icon: const Icon(Icons.hexagon_outlined, color: VaultThemeTokens.textMuted),
            selectedIcon: Icon(Icons.hexagon, color: palette.primary),
            label: 'Espaços',
          ),
        ],
      ),
    );
  }

  Widget _buildMechanicalSealOverlay(VaultCorePalette palette) {
    return Positioned.fill(
      child: Container(
        color: VaultThemeTokens.bgPrimary.withValues(alpha: 0.96),
        child: Center(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              KineticUnlockRing(
                palette: palette,
                digitCount: 8,
                isLocking: true,
                size: 140,
                centerIcon: Icons.lock_rounded,
              ),
              const SizedBox(height: 16),
              Text(
                'SELANDO COFRE · LIMPANDO RAM',
                style: TextStyle(
                  fontSize: 12,
                  letterSpacing: 1.8,
                  fontWeight: FontWeight.w700,
                  color: palette.primary,
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }

  Widget _emptyState({
    required IconData icon,
    required String title,
    required String subtitle,
  }) {
    return Center(
      child: Padding(
        padding: const EdgeInsets.all(32),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            Icon(icon, size: 42, color: VaultThemeTokens.textMuted),
            const SizedBox(height: 12),
            Text(
              title,
              textAlign: TextAlign.center,
              style: const TextStyle(
                fontSize: 16,
                fontWeight: FontWeight.w600,
                color: VaultThemeTokens.textPrimary,
              ),
            ),
            const SizedBox(height: 6),
            Text(
              subtitle,
              textAlign: TextAlign.center,
              style: const TextStyle(fontSize: 13, color: VaultThemeTokens.textMuted),
            ),
          ],
        ),
      ),
    );
  }

  // ---- Modals & Editors ----

  Future<void> _openDossierEditor(
    VaultCorePalette palette, {
    DossierEntry? existing,
  }) async {
    final titleCtrl = TextEditingController(text: existing?.title ?? '');
    final bodyCtrl = TextEditingController(text: existing?.body ?? '');
    final checkCtrl = TextEditingController();
    final checklist = List<ChecklistItem>.from(existing?.checklist ?? const []);
    final attachments = List<String>.from(existing?.attachmentIds ?? const []);
    String? spaceId = existing?.spaceId ?? widget.controller.activeSpaceFilterId;

    await showModalBottomSheet<void>(
      context: context,
      isScrollControlled: true,
      backgroundColor: VaultThemeTokens.bgSecondary,
      builder: (ctx) => StatefulBuilder(
        builder: (ctx, setSheetState) => Padding(
          padding: EdgeInsets.fromLTRB(
            18,
            18,
            18,
            MediaQuery.of(ctx).viewInsets.bottom + 20,
          ),
          child: SingleChildScrollView(
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  existing == null ? 'Novo Dossiê' : 'Editar Dossiê',
                  style: const TextStyle(
                    fontSize: 18,
                    fontWeight: FontWeight.w700,
                    color: VaultThemeTokens.textPrimary,
                  ),
                ),
                const SizedBox(height: 12),
                TextField(
                  key: const Key('dossier_title_input'),
                  controller: titleCtrl,
                  style: const TextStyle(color: VaultThemeTokens.textPrimary),
                  decoration: const InputDecoration(
                    labelText: 'Título',
                    border: OutlineInputBorder(),
                  ),
                ),
                const SizedBox(height: 10),
                TextField(
                  key: const Key('dossier_body_input'),
                  controller: bodyCtrl,
                  maxLines: 4,
                  style: const TextStyle(color: VaultThemeTokens.textPrimary),
                  decoration: const InputDecoration(
                    labelText: 'Conteúdo editorial',
                    border: OutlineInputBorder(),
                  ),
                ),
                const SizedBox(height: 10),
                Row(
                  children: [
                    Expanded(
                      child: TextField(
                        key: const Key('dossier_check_input'),
                        controller: checkCtrl,
                        style: const TextStyle(color: VaultThemeTokens.textPrimary),
                        decoration: const InputDecoration(
                          labelText: 'Adicionar item de checklist',
                          border: OutlineInputBorder(),
                        ),
                      ),
                    ),
                    const SizedBox(width: 8),
                    IconButton.filled(
                      key: const Key('dossier_add_check_btn'),
                      style: IconButton.styleFrom(backgroundColor: palette.primary),
                      onPressed: () {
                        final txt = checkCtrl.text.trim();
                        if (txt.isEmpty) return;
                        setSheetState(() {
                          checklist.add(
                            ChecklistItem(
                              id: 'chk-${DateTime.now().microsecondsSinceEpoch}',
                              text: txt,
                              done: false,
                            ),
                          );
                          checkCtrl.clear();
                        });
                      },
                      icon: const Icon(Icons.add, color: Colors.white),
                    ),
                  ],
                ),
                for (final chk in checklist)
                  CheckboxListTile(
                    contentPadding: EdgeInsets.zero,
                    activeColor: palette.primary,
                    value: chk.done,
                    title: Text(
                      chk.text,
                      style: const TextStyle(
                          color: VaultThemeTokens.textPrimary, fontSize: 13),
                    ),
                    onChanged: (v) {
                      setSheetState(() {
                        final idx = checklist.indexWhere((c) => c.id == chk.id);
                        if (idx != -1) {
                          checklist[idx] = chk.copyWith(done: v == true);
                        }
                      });
                    },
                  ),
                const SizedBox(height: 8),
                OutlinedButton.icon(
                  onPressed: () async {
                    final doc = await widget.controller.importPrivateDocument(spaceId: spaceId);
                    if (doc != null && !doc.isPdf) {
                      setSheetState(() => attachments.add(doc.id));
                    }
                  },
                  icon: Icon(Icons.attach_file, color: palette.primary),
                  label: Text(
                    'Anexar imagem offline (${attachments.length})',
                    style: const TextStyle(color: VaultThemeTokens.textPrimary),
                  ),
                ),
                const SizedBox(height: 14),
                SizedBox(
                  width: double.infinity,
                  height: 46,
                  child: FilledButton(
                    key: const Key('dossier_save_btn'),
                    style: FilledButton.styleFrom(backgroundColor: palette.primary),
                    onPressed: () async {
                      final title = titleCtrl.text.trim();
                      if (title.isEmpty) return;
                      await widget.controller.saveDossier(
                        DossierEntry(
                          id: existing?.id ?? '',
                          title: title,
                          body: bodyCtrl.text.trim(),
                          checklist: checklist,
                          attachmentIds: attachments,
                          spaceId: spaceId,
                          updatedAtMs: DateTime.now().millisecondsSinceEpoch,
                        ),
                      );
                      if (ctx.mounted) Navigator.pop(ctx);
                    },
                    child: const Text('Salvar Dossiê'),
                  ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }

  Future<void> _openCredentialEditor(
    VaultCorePalette palette, {
    CredentialEntry? existing,
  }) async {
    final labelCtrl = TextEditingController(text: existing?.label ?? '');
    final serviceCtrl = TextEditingController(text: existing?.service ?? '');
    final userCtrl = TextEditingController(text: existing?.username ?? '');
    final secretCtrl = TextEditingController(text: existing?.secret ?? '');
    final notesCtrl = TextEditingController(text: existing?.notes ?? '');
    final spaceId = existing?.spaceId ?? widget.controller.activeSpaceFilterId;

    await showModalBottomSheet<void>(
      context: context,
      isScrollControlled: true,
      backgroundColor: VaultThemeTokens.bgSecondary,
      builder: (ctx) => Padding(
        padding: EdgeInsets.fromLTRB(
          18,
          18,
          18,
          MediaQuery.of(ctx).viewInsets.bottom + 20,
        ),
        child: SingleChildScrollView(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                existing == null ? 'Nova Chave / Credencial' : 'Editar Credencial',
                style: const TextStyle(
                  fontSize: 18,
                  fontWeight: FontWeight.w700,
                  color: VaultThemeTokens.textPrimary,
                ),
              ),
              const SizedBox(height: 12),
              TextField(
                key: const Key('cred_label_input'),
                controller: labelCtrl,
                style: const TextStyle(color: VaultThemeTokens.textPrimary),
                decoration: const InputDecoration(
                  labelText: 'Rótulo',
                  border: OutlineInputBorder(),
                ),
              ),
              const SizedBox(height: 10),
              TextField(
                key: const Key('cred_service_input'),
                controller: serviceCtrl,
                style: const TextStyle(color: VaultThemeTokens.textPrimary),
                decoration: const InputDecoration(
                  labelText: 'Serviço / Sistema',
                  border: OutlineInputBorder(),
                ),
              ),
              const SizedBox(height: 10),
              TextField(
                key: const Key('cred_user_input'),
                controller: userCtrl,
                style: const TextStyle(color: VaultThemeTokens.textPrimary),
                decoration: const InputDecoration(
                  labelText: 'Usuário / Identificador',
                  border: OutlineInputBorder(),
                ),
              ),
              const SizedBox(height: 10),
              TextField(
                key: const Key('cred_secret_input'),
                controller: secretCtrl,
                obscureText: true,
                style: const TextStyle(color: VaultThemeTokens.textPrimary),
                decoration: const InputDecoration(
                  labelText: 'Segredo / Chave / Senha',
                  border: OutlineInputBorder(),
                ),
              ),
              const SizedBox(height: 10),
              TextField(
                controller: notesCtrl,
                maxLines: 2,
                style: const TextStyle(color: VaultThemeTokens.textPrimary),
                decoration: const InputDecoration(
                  labelText: 'Notas offline',
                  border: OutlineInputBorder(),
                ),
              ),
              const SizedBox(height: 14),
              SizedBox(
                width: double.infinity,
                height: 46,
                child: FilledButton(
                  key: const Key('cred_save_btn'),
                  style: FilledButton.styleFrom(backgroundColor: palette.primary),
                  onPressed: () async {
                    final label = labelCtrl.text.trim();
                    final secret = secretCtrl.text;
                    if (label.isEmpty || secret.isEmpty) return;
                    await widget.controller.saveCredential(
                      CredentialEntry(
                        id: existing?.id ?? '',
                        label: label,
                        service: serviceCtrl.text.trim(),
                        username: userCtrl.text.trim(),
                        secret: secret,
                        notes: notesCtrl.text.trim(),
                        spaceId: spaceId,
                        updatedAtMs: DateTime.now().millisecondsSinceEpoch,
                      ),
                    );
                    if (ctx.mounted) Navigator.pop(ctx);
                  },
                  child: const Text('Salvar Credencial'),
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }

  Future<void> _openSpaceEditor(VaultCorePalette palette) async {
    final nameCtrl = TextEditingController();
    final codeCtrl = TextEditingController();
    var selectedShape = MonogramShape.hexagon;

    await showModalBottomSheet<void>(
      context: context,
      isScrollControlled: true,
      backgroundColor: VaultThemeTokens.bgSecondary,
      builder: (ctx) => StatefulBuilder(
        builder: (ctx, setSheetState) => Padding(
          padding: EdgeInsets.fromLTRB(
            18,
            18,
            18,
            MediaQuery.of(ctx).viewInsets.bottom + 20,
          ),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              const Text(
                'Novo Espaço Customizável',
                style: TextStyle(
                  fontSize: 18,
                  fontWeight: FontWeight.w700,
                  color: VaultThemeTokens.textPrimary,
                ),
              ),
              const SizedBox(height: 12),
              TextField(
                key: const Key('space_name_input'),
                controller: nameCtrl,
                style: const TextStyle(color: VaultThemeTokens.textPrimary),
                decoration: const InputDecoration(
                  labelText: 'Nome da coleção',
                  border: OutlineInputBorder(),
                ),
              ),
              const SizedBox(height: 10),
              TextField(
                key: const Key('space_code_input'),
                controller: codeCtrl,
                maxLength: 4,
                style: const TextStyle(color: VaultThemeTokens.textPrimary),
                decoration: const InputDecoration(
                  labelText: 'Código curto (ex: OP7, K9)',
                  counterText: '',
                  border: OutlineInputBorder(),
                ),
              ),
              const SizedBox(height: 10),
              Wrap(
                spacing: 8,
                runSpacing: 8,
                children: MonogramShape.values.map((shape) {
                  final active = shape == selectedShape;
                  return ChoiceChip(
                    selected: active,
                    selectedColor: palette.dark,
                    label: Text(shape.label),
                    onSelected: (_) => setSheetState(() => selectedShape = shape),
                  );
                }).toList(),
              ),
              const SizedBox(height: 14),
              SizedBox(
                width: double.infinity,
                height: 46,
                child: FilledButton(
                  key: const Key('space_save_btn'),
                  style: FilledButton.styleFrom(backgroundColor: palette.primary),
                  onPressed: () async {
                    final name = nameCtrl.text.trim();
                    final code = codeCtrl.text.trim();
                    if (name.isEmpty || code.isEmpty) return;
                    await widget.controller.saveCustomSpace(
                      CustomSpaceEntry(
                        id: '',
                        name: name,
                        shortCode: code.toUpperCase(),
                        monogramShape: selectedShape,
                        createdAtMs: DateTime.now().millisecondsSinceEpoch,
                      ),
                    );
                    if (ctx.mounted) Navigator.pop(ctx);
                  },
                  child: const Text('Criar Espaço'),
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }

  Future<void> _openSecuritySheet(VaultCorePalette palette) async {
    var bio = widget.controller.bootState.biometricEnabled;
    var camo = widget.controller.bootState.camouflageEnabled;
    final codeCtrl = TextEditingController(
      text: widget.controller.bootState.camouflageCode,
    );

    await showModalBottomSheet<void>(
      context: context,
      isScrollControlled: true,
      backgroundColor: VaultThemeTokens.bgSecondary,
      builder: (ctx) => StatefulBuilder(
        builder: (ctx, setSheetState) => Padding(
          padding: EdgeInsets.fromLTRB(
            18,
            18,
            18,
            MediaQuery.of(ctx).viewInsets.bottom + 20,
          ),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              const Text(
                'Controles de Acesso Secreto',
                style: TextStyle(
                  fontSize: 18,
                  fontWeight: FontWeight.w700,
                  color: VaultThemeTokens.textPrimary,
                ),
              ),
              const SizedBox(height: 10),
              if (widget.controller.canUseBiometric)
                SwitchListTile(
                  contentPadding: EdgeInsets.zero,
                  title: const Text('Biometria local',
                      style: TextStyle(color: VaultThemeTokens.textPrimary)),
                  activeColor: palette.primary,
                  value: bio,
                  onChanged: (v) => setSheetState(() => bio = v),
                ),
              SwitchListTile(
                contentPadding: EdgeInsets.zero,
                title: const Text('Modo Camuflagem (Calculadora)',
                    style: TextStyle(color: VaultThemeTokens.textPrimary)),
                activeColor: palette.primary,
                value: camo,
                onChanged: (v) => setSheetState(() => camo = v),
              ),
              if (camo) ...[
                const SizedBox(height: 8),
                TextField(
                  controller: codeCtrl,
                  keyboardType: TextInputType.number,
                  style: const TextStyle(color: VaultThemeTokens.textPrimary),
                  decoration: const InputDecoration(
                    labelText: 'Código secreto na calculadora (+ "=")',
                    border: OutlineInputBorder(),
                  ),
                ),
              ],
              const SizedBox(height: 14),
              SizedBox(
                width: double.infinity,
                height: 46,
                child: FilledButton(
                  style: FilledButton.styleFrom(backgroundColor: palette.primary),
                  onPressed: () async {
                    await widget.controller.updateSecuritySettings(
                      biometricEnabled: bio,
                      camouflageEnabled: camo,
                      camouflageCode: codeCtrl.text.trim(),
                    );
                    if (ctx.mounted) Navigator.pop(ctx);
                  },
                  child: const Text('Aplicar Configurações'),
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }

  Future<void> _openMediaViewer(VaultCorePalette palette, DocumentEntry doc) async {
    await Navigator.of(context).push(
      MaterialPageRoute<void>(
        builder: (_) => _EmbeddedMediaViewerScreen(
          controller: widget.controller,
          palette: palette,
          document: doc,
        ),
      ),
    );
  }
}

class _EmbeddedMediaViewerScreen extends StatefulWidget {
  const _EmbeddedMediaViewerScreen({
    required this.controller,
    required this.palette,
    required this.document,
  });

  final VaultController controller;
  final VaultCorePalette palette;
  final DocumentEntry document;

  @override
  State<_EmbeddedMediaViewerScreen> createState() =>
      _EmbeddedMediaViewerScreenState();
}

class _EmbeddedMediaViewerScreenState extends State<_EmbeddedMediaViewerScreen> {
  int _pageIndex = 0;
  Uint8List? _bytes;
  bool _loading = true;

  @override
  void initState() {
    super.initState();
    _loadPage(0);
  }

  @override
  void dispose() {
    _wipeCurrentBytes();
    super.dispose();
  }

  void _wipeCurrentBytes() {
    final b = _bytes;
    if (b != null) {
      b.fillRange(0, b.length, 0);
    }
    _bytes = null;
  }

  Future<void> _loadPage(int page) async {
    setState(() => _loading = true);
    _wipeCurrentBytes();
    final data = await widget.controller.readDecryptedDocumentBytes(
      widget.document.id,
      pageIndex: page,
    );
    if (!mounted) return;
    setState(() {
      _pageIndex = page;
      _bytes = data;
      _loading = false;
    });
  }

  @override
  Widget build(BuildContext context) {
    final doc = widget.document;
    return Scaffold(
      backgroundColor: VaultThemeTokens.bgPrimary,
      appBar: AppBar(
        backgroundColor: VaultThemeTokens.bgSecondary,
        foregroundColor: VaultThemeTokens.textPrimary,
        title: Text(doc.title, style: const TextStyle(fontSize: 15)),
      ),
      body: Column(
        children: [
          TopStatusBarLine(
            palette: widget.palette,
            discreetMode: widget.controller.launchConfig.discreetMode,
            statusLabel: doc.isPdf
                ? 'VISUALIZADOR PDF OFFLINE // PÁGINA ${_pageIndex + 1} DE ${doc.pageCount}'
                : 'VISUALIZADOR PRIVADO OFFLINE',
          ),
          Expanded(
            child: _loading
                ? Center(
                    child: CircularProgressIndicator(color: widget.palette.primary),
                  )
                : _bytes == null
                    ? const Center(
                        child: Text(
                          'Não foi possível decifrar o documento.',
                          style: TextStyle(color: VaultThemeTokens.textMuted),
                        ),
                      )
                    : InteractiveViewer(
                        minScale: 0.8,
                        maxScale: 4.0,
                        child: Center(
                          child: Image.memory(
                            _bytes!,
                            fit: BoxFit.contain,
                          ),
                        ),
                      ),
          ),
          if (doc.isPdf && doc.pageCount > 1)
            Container(
              padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 10),
              color: VaultThemeTokens.bgSecondary,
              child: Row(
                mainAxisAlignment: MainAxisAlignment.spaceBetween,
                children: [
                  OutlinedButton(
                    onPressed: _pageIndex > 0 ? () => _loadPage(_pageIndex - 1) : null,
                    child: const Text('Anterior'),
                  ),
                  Text(
                    '${_pageIndex + 1} / ${doc.pageCount}',
                    style: const TextStyle(color: VaultThemeTokens.textPrimary),
                  ),
                  OutlinedButton(
                    onPressed: _pageIndex + 1 < doc.pageCount
                        ? () => _loadPage(_pageIndex + 1)
                        : null,
                    child: const Text('Próxima'),
                  ),
                ],
              ),
            ),
        ],
      ),
    );
  }
}
