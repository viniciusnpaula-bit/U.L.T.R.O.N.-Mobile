import 'package:flutter/material.dart';

import '../../services/knowledge_graph_service.dart';
import '../theme/ultron_theme.dart';

/// Card interativo do Grafo de Conhecimento (`.md` estilo Obsidian).
///
/// Suporta pinch-to-zoom, pan, arraste individual de nós, toque para inspeção
/// e foco programático por comando de voz (`focusedNodeQuery`).
class KnowledgeGraphCard extends StatefulWidget {
  const KnowledgeGraphCard({
    super.key,
    required this.snapshot,
    required this.accentColor,
    this.loading = false,
    this.focusedNodeQuery,
    this.onRefresh,
    this.onOpenVaultSettings,
  });

  final KnowledgeGraphSnapshot snapshot;
  final Color accentColor;
  final bool loading;
  final String? focusedNodeQuery;
  final VoidCallback? onRefresh;
  final VoidCallback? onOpenVaultSettings;

  @override
  State<KnowledgeGraphCard> createState() => _KnowledgeGraphCardState();
}

class _KnowledgeGraphCardState extends State<KnowledgeGraphCard> {
  final Map<String, Offset> _nodeOffsets = <String, Offset>{};
  String? _selectedNodeId;
  String? _draggedNodeId;
  double _scale = 1.0;
  double _baseScale = 1.0;
  Offset _pan = Offset.zero;
  Size _canvasSize = Size.zero;

  @override
  void initState() {
    super.initState();
    _syncOffsets();
    _applyFocusQuery(widget.focusedNodeQuery);
  }

  @override
  void didUpdateWidget(covariant KnowledgeGraphCard oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (!identical(oldWidget.snapshot, widget.snapshot)) {
      _syncOffsets();
    }
    if (widget.focusedNodeQuery != oldWidget.focusedNodeQuery) {
      _applyFocusQuery(widget.focusedNodeQuery);
    }
  }

  void _syncOffsets() {
    final nextIds = widget.snapshot.nodes.map((n) => n.id).toSet();
    _nodeOffsets.removeWhere((key, _) => !nextIds.contains(key));
    for (final node in widget.snapshot.nodes) {
      _nodeOffsets.putIfAbsent(node.id, () => Offset(node.x, node.y));
    }
    if (_selectedNodeId != null && !nextIds.contains(_selectedNodeId)) {
      _selectedNodeId = null;
    }
  }

  void _applyFocusQuery(String? query) {
    final clean = (query ?? '').trim();
    if (clean.isEmpty) return;
    final match = widget.snapshot.findNodeByQuery(clean);
    if (match == null) return;
    final normPos = _nodeOffsets[match.id] ?? Offset(match.x, match.y);
    setState(() {
      _selectedNodeId = match.id;
      _scale = 1.35;
      if (_canvasSize.width > 0 && _canvasSize.height > 0) {
        final halfW = _canvasSize.width * 0.36;
        final halfH = _canvasSize.height * 0.36;
        _pan = Offset(-normPos.dx * halfW, -normPos.dy * halfH);
      } else {
        _pan = Offset.zero;
      }
    });
  }

  Offset _toCanvasPoint(Offset normalized, Size size) {
    final center = Offset(size.width / 2, size.height / 2);
    final rx = size.width * 0.36 * _scale;
    final ry = size.height * 0.36 * _scale;
    return center +
        _pan +
        Offset(normalized.dx * rx, normalized.dy * ry);
  }

  String? _hitTestNode(Offset localPos, Size size) {
    for (final node in widget.snapshot.nodes.reversed) {
      final norm = _nodeOffsets[node.id] ?? Offset(node.x, node.y);
      final pt = _toCanvasPoint(norm, size);
      if ((pt - localPos).distance <= 24.0) {
        return node.id;
      }
    }
    return null;
  }

  @override
  Widget build(BuildContext context) {
    final selectedNode = _selectedNodeId == null
        ? null
        : widget.snapshot.nodes.cast<KnowledgeNode?>().firstWhere(
              (n) => n?.id == _selectedNodeId,
              orElse: () => null,
            );

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Row(
          children: [
            Expanded(
              child: Text(
                '${widget.snapshot.nodes.length} nós · ${widget.snapshot.edges.length} conexões',
                style: UltronTheme.mono.copyWith(
                  fontSize: 10.5,
                  color: UltronColors.textMuted,
                ),
              ),
            ),
            IconButton(
              tooltip: 'Centralizar grafo',
              visualDensity: VisualDensity.compact,
              onPressed: () => setState(() {
                _scale = 1.0;
                _pan = Offset.zero;
              }),
              icon: const Icon(
                Icons.center_focus_strong_rounded,
                size: 18,
                color: UltronColors.textSecondary,
              ),
            ),
            if (widget.onRefresh != null)
              IconButton(
                tooltip: 'Reindexar notas .md',
                visualDensity: VisualDensity.compact,
                onPressed: widget.loading ? null : widget.onRefresh,
                icon: Icon(
                  Icons.refresh_rounded,
                  size: 18,
                  color: widget.loading
                      ? UltronColors.textMuted
                      : UltronColors.textSecondary,
                ),
              ),
          ],
        ),
        const SizedBox(height: 6),
        Expanded(
          child: Container(
            decoration: BoxDecoration(
              color: const Color(0xFF07090D),
              borderRadius: BorderRadius.circular(14),
              border: Border.all(color: UltronColors.border),
            ),
            clipBehavior: Clip.antiAlias,
            child: widget.loading && widget.snapshot.isEmpty
                ? const Center(child: CircularProgressIndicator())
                : widget.snapshot.isEmpty
                    ? _buildEmptyState()
                    : LayoutBuilder(
                        builder: (context, constraints) {
                          _canvasSize = constraints.biggest;
                          return GestureDetector(
                            key: const Key('knowledge_graph_canvas'),
                            behavior: HitTestBehavior.opaque,
                            onTapUp: (details) {
                              final hit = _hitTestNode(
                                details.localPosition,
                                _canvasSize,
                              );
                              setState(() => _selectedNodeId = hit);
                            },
                            onScaleStart: (details) {
                              _baseScale = _scale;
                              _draggedNodeId = details.pointerCount == 1
                                  ? _hitTestNode(
                                      details.localFocalPoint,
                                      _canvasSize,
                                    )
                                  : null;
                            },
                            onScaleUpdate: (details) {
                              setState(() {
                                if (_draggedNodeId != null &&
                                    details.pointerCount == 1) {
                                  final prev =
                                      _nodeOffsets[_draggedNodeId!] ?? Offset.zero;
                                  final rx = (_canvasSize.width * 0.36 * _scale)
                                      .clamp(40.0, 2000.0);
                                  final ry = (_canvasSize.height * 0.36 * _scale)
                                      .clamp(40.0, 2000.0);
                                  _nodeOffsets[_draggedNodeId!] = Offset(
                                    (prev.dx + details.focalPointDelta.dx / rx)
                                        .clamp(-1.8, 1.8),
                                    (prev.dy + details.focalPointDelta.dy / ry)
                                        .clamp(-1.8, 1.8),
                                  );
                                } else {
                                  _scale = (_baseScale * details.scale)
                                      .clamp(0.55, 2.8);
                                  _pan += details.focalPointDelta;
                                }
                              });
                            },
                            onScaleEnd: (_) => _draggedNodeId = null,
                            child: CustomPaint(
                              painter: _KnowledgeGraphPainter(
                                snapshot: widget.snapshot,
                                nodeOffsets: _nodeOffsets,
                                selectedNodeId: _selectedNodeId,
                                accentColor: widget.accentColor,
                                scale: _scale,
                                pan: _pan,
                              ),
                              child: const SizedBox.expand(),
                            ),
                          );
                        },
                      ),
          ),
        ),
        if (selectedNode != null) ...[
          const SizedBox(height: 8),
          Container(
            key: const Key('knowledge_graph_inspector'),
            padding: const EdgeInsets.all(10),
            decoration: BoxDecoration(
              color: const Color(0xFF0C1016),
              borderRadius: BorderRadius.circular(12),
              border: Border.all(
                color: widget.accentColor.withValues(alpha: 0.45),
              ),
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    Expanded(
                      child: Text(
                        selectedNode.title,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: const TextStyle(
                          color: UltronColors.textPrimary,
                          fontSize: 13,
                          fontWeight: FontWeight.w700,
                        ),
                      ),
                    ),
                    Text(
                      selectedNode.relativePath,
                      style: UltronTheme.mono.copyWith(
                        fontSize: 9.5,
                        color: UltronColors.textMuted,
                      ),
                    ),
                  ],
                ),
                if (selectedNode.tags.isNotEmpty) ...[
                  const SizedBox(height: 4),
                  Wrap(
                    spacing: 4,
                    runSpacing: 4,
                    children: selectedNode.tags
                        .take(5)
                        .map(
                          (t) => Container(
                            padding: const EdgeInsets.symmetric(
                              horizontal: 6,
                              vertical: 2,
                            ),
                            decoration: BoxDecoration(
                              color: widget.accentColor.withValues(alpha: 0.14),
                              borderRadius: BorderRadius.circular(6),
                            ),
                            child: Text(
                              '#$t',
                              style: UltronTheme.mono.copyWith(
                                fontSize: 9.5,
                                color: widget.accentColor,
                              ),
                            ),
                          ),
                        )
                        .toList(growable: false),
                  ),
                ],
                if (selectedNode.snippet.isNotEmpty) ...[
                  const SizedBox(height: 4),
                  Text(
                    selectedNode.snippet,
                    maxLines: 2,
                    overflow: TextOverflow.ellipsis,
                    style: const TextStyle(
                      color: UltronColors.textSecondary,
                      fontSize: 11.5,
                    ),
                  ),
                ],
              ],
            ),
          ),
        ],
      ],
    );
  }

  Widget _buildEmptyState() => Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          mainAxisAlignment: MainAxisAlignment.center,
          children: [
            const Icon(
              Icons.hub_outlined,
              size: 30,
              color: UltronColors.textMuted,
            ),
            const SizedBox(height: 8),
            const Text(
              'Nenhuma nota .md encontrada no cofre ativo.',
              textAlign: TextAlign.center,
              style: TextStyle(
                color: UltronColors.textSecondary,
                fontSize: 12.5,
              ),
            ),
            const SizedBox(height: 10),
            if (widget.onOpenVaultSettings != null)
              OutlinedButton.icon(
                onPressed: widget.onOpenVaultSettings,
                icon: const Icon(Icons.folder_open_rounded, size: 16),
                label: const Text('Configurar Cofre / Pasta SAF'),
              ),
          ],
        ),
      );
}

class _KnowledgeGraphPainter extends CustomPainter {
  _KnowledgeGraphPainter({
    required this.snapshot,
    required this.nodeOffsets,
    required this.selectedNodeId,
    required this.accentColor,
    required this.scale,
    required this.pan,
  });

  final KnowledgeGraphSnapshot snapshot;
  final Map<String, Offset> nodeOffsets;
  final String? selectedNodeId;
  final Color accentColor;
  final double scale;
  final Offset pan;

  Offset _project(Offset norm, Size size) {
    final center = Offset(size.width / 2, size.height / 2);
    return center +
        pan +
        Offset(norm.dx * size.width * 0.36 * scale, norm.dy * size.height * 0.36 * scale);
  }

  @override
  void paint(Canvas canvas, Size size) {
    final positions = <String, Offset>{};
    for (final node in snapshot.nodes) {
      final norm = nodeOffsets[node.id] ?? Offset(node.x, node.y);
      positions[node.id] = _project(norm, size);
    }

    // Arestas
    for (final edge in snapshot.edges) {
      final from = positions[edge.fromId];
      final to = positions[edge.toId];
      if (from == null || to == null) continue;
      final touchesSelected = selectedNodeId != null &&
          (edge.fromId == selectedNodeId || edge.toId == selectedNodeId);
      final paint = Paint()
        ..strokeWidth = touchesSelected ? 1.5 : 0.85
        ..color = edge.kind == KnowledgeEdgeKind.wikilink
            ? (touchesSelected
                ? accentColor.withValues(alpha: 0.85)
                : const Color(0xFF475569).withValues(alpha: 0.55))
            : (touchesSelected
                ? const Color(0xFF10B981).withValues(alpha: 0.7)
                : const Color(0xFF283244).withValues(alpha: 0.5));
      canvas.drawLine(from, to, paint);
    }

    // Nós e rótulos
    for (final node in snapshot.nodes) {
      final pos = positions[node.id];
      if (pos == null) continue;
      final isSelected = node.id == selectedNodeId;
      final radius = isSelected ? 9.5 : 6.0;

      if (isSelected) {
        canvas.drawCircle(
          pos,
          17,
          Paint()..color = accentColor.withValues(alpha: 0.22),
        );
      }

      canvas.drawCircle(
        pos,
        radius,
        Paint()
          ..color = isSelected ? accentColor : const Color(0xFF1B2332),
      );
      canvas.drawCircle(
        pos,
        radius,
        Paint()
          ..style = PaintingStyle.stroke
          ..strokeWidth = isSelected ? 1.8 : 1.1
          ..color = isSelected
              ? Colors.white
              : accentColor.withValues(alpha: 0.65),
      );

      final tp = TextPainter(
        text: TextSpan(
          text: node.title,
          style: TextStyle(
            color: isSelected
                ? UltronColors.textPrimary
                : UltronColors.textSecondary,
            fontSize: isSelected ? 11 : 9.5,
            fontWeight: isSelected ? FontWeight.w700 : FontWeight.w500,
          ),
        ),
        maxLines: 1,
        ellipsis: '…',
        textDirection: TextDirection.ltr,
      )..layout(maxWidth: 110);

      tp.paint(
        canvas,
        Offset(pos.dx - tp.width / 2, pos.dy + radius + 3),
      );
    }
  }

  @override
  bool shouldRepaint(covariant _KnowledgeGraphPainter oldDelegate) =>
      oldDelegate.snapshot != snapshot ||
      oldDelegate.selectedNodeId != selectedNodeId ||
      oldDelegate.accentColor != accentColor ||
      oldDelegate.scale != scale ||
      oldDelegate.pan != pan;
}
