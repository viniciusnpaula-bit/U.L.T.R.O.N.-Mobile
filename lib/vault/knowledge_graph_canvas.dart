import 'package:flutter/material.dart';
import 'package:flutter/scheduler.dart';

import '../ai/profile_registry.dart';
import '../services/knowledge_graph_service.dart';

export '../ai/profile_registry.dart';
export '../services/knowledge_graph_service.dart';

/// Painter nativo do Grafo de Conhecimento `.md` com destaque de vizinhança 1–2 hops
/// na cor primária do núcleo ativo (`activeProfile.primaryHex`).
class KnowledgeGraphPainter extends CustomPainter {
  KnowledgeGraphPainter({
    required this.snapshot,
    required this.nodePositions,
    required this.activePrimaryColor,
    this.selectedNodeId,
    this.neighborhood,
    this.scale = 1.0,
    this.pan = Offset.zero,
    this.onlyHighlightNeighborhood = false,
  });

  final KnowledgeGraphSnapshot snapshot;
  final Map<String, Offset> nodePositions;
  final Color activePrimaryColor;
  final String? selectedNodeId;
  final KnowledgeNeighborhood? neighborhood;
  final double scale;
  final Offset pan;
  final bool onlyHighlightNeighborhood;

  Offset _project(Offset norm, Size size) {
    final center = Offset(size.width / 2, size.height / 2);
    return center +
        pan +
        Offset(
          norm.dx * size.width * 0.36 * scale,
          norm.dy * size.height * 0.36 * scale,
        );
  }

  @override
  void paint(Canvas canvas, Size size) {
    final positions = <String, Offset>{};
    for (final node in snapshot.nodes) {
      final norm = nodePositions[node.id] ?? Offset(node.x, node.y);
      positions[node.id] = _project(norm, size);
    }

    // 1. Arestas (inativas em aço discreto; conexões ativas 1-2 hops em activeProfile.primaryHex)
    for (final edge in snapshot.edges) {
      final from = positions[edge.fromId];
      final to = positions[edge.toId];
      if (from == null || to == null) continue;

      final touchesCenter = selectedNodeId != null &&
          (edge.fromId == selectedNodeId || edge.toId == selectedNodeId);
      final inNeighborhood =
          neighborhood != null && neighborhood!.isEdgeActive(edge);
      final isHighlighted = touchesCenter || inNeighborhood;

      if (onlyHighlightNeighborhood &&
          neighborhood != null &&
          !isHighlighted) {
        continue;
      }

      final alpha = touchesCenter
          ? 0.92
          : (inNeighborhood
              ? 0.56
              : (edge.kind == KnowledgeEdgeKind.wikilink ? 0.24 : 0.14));
      final strokeWidth = touchesCenter ? 1.8 : (inNeighborhood ? 1.25 : 0.8);
      final color = isHighlighted
          ? activePrimaryColor.withValues(alpha: alpha)
          : ObsidianPaletteTokens.borderSteel.withValues(alpha: alpha);

      canvas.drawLine(
        from,
        to,
        Paint()
          ..strokeWidth = strokeWidth
          ..color = color
          ..strokeCap = StrokeCap.round,
      );
    }

    // 2. Nós e rótulos
    for (final node in snapshot.nodes) {
      final pos = positions[node.id];
      if (pos == null) continue;

      final hop = neighborhood?.hopOf(node.id);
      if (onlyHighlightNeighborhood && neighborhood != null && hop == null) {
        continue;
      }

      final isSelected = node.id == selectedNodeId;
      final isOneHop = hop == 1;
      final isTwoHop = hop == 2;
      final radius = isSelected
          ? 9.5
          : (isOneHop ? 7.2 : (isTwoHop ? 5.8 : 5.0));

      if (isSelected || isOneHop) {
        canvas.drawCircle(
          pos,
          isSelected ? 17.5 : 12.0,
          Paint()
            ..color = activePrimaryColor.withValues(
              alpha: isSelected ? 0.24 : 0.12,
            ),
        );
      }

      final fillColor = isSelected
          ? activePrimaryColor
          : (isOneHop
              ? ObsidianPaletteTokens.surfaceSteel
              : const Color(0xFF131820));
      canvas.drawCircle(pos, radius, Paint()..color = fillColor);

      final borderColor = isSelected
          ? Colors.white
          : (isOneHop
              ? activePrimaryColor.withValues(alpha: 0.90)
              : (isTwoHop
                  ? activePrimaryColor.withValues(alpha: 0.45)
                  : ObsidianPaletteTokens.borderSteel.withValues(alpha: 0.30)));
      canvas.drawCircle(
        pos,
        radius,
        Paint()
          ..style = PaintingStyle.stroke
          ..strokeWidth = isSelected ? 1.8 : (isOneHop ? 1.35 : 0.95)
          ..color = borderColor,
      );

      final tp = TextPainter(
        text: TextSpan(
          text: node.title,
          style: TextStyle(
            color: isSelected || isOneHop
                ? const Color(0xFFF3F6FA)
                : const Color(0xFF9AA4B2),
            fontSize: isSelected ? 11.0 : 9.5,
            fontWeight: isSelected ? FontWeight.w700 : FontWeight.w500,
          ),
        ),
        maxLines: 1,
        ellipsis: '…',
        textDirection: TextDirection.ltr,
      )..layout(maxWidth: 112);

      tp.paint(
        canvas,
        Offset(pos.dx - tp.width / 2, pos.dy + radius + 3),
      );
    }
  }

  @override
  bool shouldRepaint(covariant KnowledgeGraphPainter oldDelegate) =>
      oldDelegate.snapshot != snapshot ||
      oldDelegate.selectedNodeId != selectedNodeId ||
      oldDelegate.activePrimaryColor != activePrimaryColor ||
      oldDelegate.scale != scale ||
      oldDelegate.pan != pan ||
      oldDelegate.onlyHighlightNeighborhood != onlyHighlightNeighborhood ||
      oldDelegate.neighborhood?.centerId != neighborhood?.centerId ||
      oldDelegate.nodePositions != nodePositions;
}

/// Canvas interativo 1–2 hops para o Grafo de Conhecimento `.md`, com simulação
/// force-directed que entra em repouso automático ~1.5s após estabilizar.
class KnowledgeGraphCanvas extends StatefulWidget {
  const KnowledgeGraphCanvas({
    super.key,
    required this.snapshot,
    this.activeProfileId = 'ultron',
    this.activePrimaryColor,
    this.focusedNodeQuery,
    this.maxHops = 2,
    this.sleepAfterSettled = const Duration(milliseconds: 1500),
    this.onNodeSelected,
    this.onSleepStateChanged,
  });

  final KnowledgeGraphSnapshot snapshot;
  final String activeProfileId;
  final Color? activePrimaryColor;
  final String? focusedNodeQuery;
  final int maxHops;
  final Duration sleepAfterSettled;
  final ValueChanged<KnowledgeNode?>? onNodeSelected;
  final ValueChanged<bool>? onSleepStateChanged;

  @override
  State<KnowledgeGraphCanvas> createState() => KnowledgeGraphCanvasState();
}

class KnowledgeGraphCanvasState extends State<KnowledgeGraphCanvas>
    with SingleTickerProviderStateMixin, WidgetsBindingObserver {
  late final KnowledgeGraphForceSimulation _simulation;
  late final Ticker _ticker;
  Duration _lastTickElapsed = Duration.zero;
  String? _selectedNodeId;
  String? _draggedNodeId;
  double _scale = 1.0;
  double _baseScale = 1.0;
  Offset _pan = Offset.zero;
  Size _canvasSize = Size.zero;
  bool _wasSleeping = false;
  bool _isResumed = true;

  bool get isSimulationSleeping => _simulation.isSleeping;
  String? get selectedNodeId => _selectedNodeId;
  KnowledgeNeighborhood? get activeNeighborhood => _selectedNodeId == null
      ? null
      : widget.snapshot.neighborhoodFor(
          _selectedNodeId!,
          maxHops: widget.maxHops,
        );

  Color get effectivePrimaryColor =>
      widget.activePrimaryColor ??
      ProfileRegistry.byId(widget.activeProfileId).primaryColor;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _simulation = KnowledgeGraphForceSimulation(
      snapshot: widget.snapshot,
      sleepAfterSettled: widget.sleepAfterSettled,
      maxHops: widget.maxHops,
    );
    _applyFocusQuery(widget.focusedNodeQuery, notify: false);
    _ticker = createTicker(_onTick);
    _startSimulationIfNeeded();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    _isResumed = state == AppLifecycleState.resumed;
    if (!_isResumed) {
      if (_ticker.isActive) _ticker.stop();
    } else if (!_simulation.isSleeping) {
      _startSimulationIfNeeded();
    }
  }

  @override
  void didUpdateWidget(covariant KnowledgeGraphCanvas oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (!identical(oldWidget.snapshot, widget.snapshot)) {
      _simulation.updateSnapshot(widget.snapshot);
      if (_selectedNodeId != null &&
          !widget.snapshot.nodes.any((n) => n.id == _selectedNodeId)) {
        _selectedNodeId = null;
      }
      _startSimulationIfNeeded();
    }
    if (widget.focusedNodeQuery != oldWidget.focusedNodeQuery) {
      _applyFocusQuery(widget.focusedNodeQuery, notify: false);
      _startSimulationIfNeeded();
    }
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _ticker.dispose();
    super.dispose();
  }

  void _startSimulationIfNeeded() {
    if (!_isResumed) return;
    _wasSleeping = _simulation.isSleeping;
    if (!_simulation.isSleeping && !_ticker.isActive) {
      _lastTickElapsed = Duration.zero;
      _ticker.start();
    }
  }

  void _onTick(Duration elapsed) {
    final dt = _lastTickElapsed == Duration.zero
        ? const Duration(milliseconds: 16)
        : (elapsed - _lastTickElapsed);
    _lastTickElapsed = elapsed;
    final pinned = _draggedNodeId != null
        ? <String>{_draggedNodeId!}
        : const <String>{};
    _simulation.step(dt, pinnedNodeIds: pinned);

    if (_simulation.isSleeping) {
      _ticker.stop();
      if (!_wasSleeping) {
        _wasSleeping = true;
        widget.onSleepStateChanged?.call(true);
      }
    }
    if (mounted) {
      setState(() {});
    }
  }

  void wakeSimulation() {
    _simulation.wake();
    if (_wasSleeping) {
      _wasSleeping = false;
      widget.onSleepStateChanged?.call(false);
    }
    _startSimulationIfNeeded();
  }

  void _applyFocusQuery(String? query, {bool notify = true}) {
    final clean = (query ?? '').trim();
    if (clean.isEmpty) return;
    final match = widget.snapshot.findNodeByQuery(clean);
    if (match == null) return;
    _selectedNodeId = match.id;
    _simulation.setFocus(match.id, maxHops: widget.maxHops);
    final pt = _simulation.positionOf(match.id);
    _scale = 1.3;
    if (_canvasSize.width > 0 && _canvasSize.height > 0) {
      final halfW = _canvasSize.width * 0.36;
      final halfH = _canvasSize.height * 0.36;
      _pan = Offset(-pt.x * halfW, -pt.y * halfH);
    } else {
      _pan = Offset.zero;
    }
    if (notify) {
      widget.onNodeSelected?.call(match);
    }
  }

  Offset _toCanvasPoint(Offset normalized, Size size) {
    final center = Offset(size.width / 2, size.height / 2);
    return center +
        _pan +
        Offset(
          normalized.dx * size.width * 0.36 * _scale,
          normalized.dy * size.height * 0.36 * _scale,
        );
  }

  String? _hitTestNode(Offset localPos, Size size) {
    for (final node in widget.snapshot.nodes.reversed) {
      final gp = _simulation.positionOf(node.id);
      final pt = _toCanvasPoint(Offset(gp.x, gp.y), size);
      if ((pt - localPos).distance <= 24.0) {
        return node.id;
      }
    }
    return null;
  }

  @override
  Widget build(BuildContext context) {
    final positions = <String, Offset>{
      for (final n in widget.snapshot.nodes)
        n.id: Offset(
          _simulation.positionOf(n.id).x,
          _simulation.positionOf(n.id).y,
        ),
    };
    return LayoutBuilder(
      builder: (context, constraints) {
        _canvasSize = constraints.biggest;
        return GestureDetector(
          key: const Key('knowledge_graph_canvas'),
          behavior: HitTestBehavior.opaque,
          onTapUp: (details) {
            final hit = _hitTestNode(details.localPosition, _canvasSize);
            setState(() {
              _selectedNodeId = hit;
              _simulation.setFocus(hit, maxHops: widget.maxHops);
            });
            wakeSimulation();
            final node = hit == null
                ? null
                : widget.snapshot.nodes.cast<KnowledgeNode?>().firstWhere(
                      (n) => n?.id == hit,
                      orElse: () => null,
                    );
            widget.onNodeSelected?.call(node);
          },
          onScaleStart: (details) {
            _baseScale = _scale;
            _draggedNodeId = details.pointerCount == 1
                ? _hitTestNode(details.localFocalPoint, _canvasSize)
                : null;
            wakeSimulation();
          },
          onScaleUpdate: (details) {
            setState(() {
              if (_draggedNodeId != null && details.pointerCount == 1) {
                final prev = _simulation.positionOf(_draggedNodeId!);
                final rx = (_canvasSize.width * 0.36 * _scale).clamp(40.0, 2000.0);
                final ry =
                    (_canvasSize.height * 0.36 * _scale).clamp(40.0, 2000.0);
                _simulation.setNodePosition(
                  _draggedNodeId!,
                  prev.x + details.focalPointDelta.dx / rx,
                  prev.y + details.focalPointDelta.dy / ry,
                );
              } else {
                _scale = (_baseScale * details.scale).clamp(0.55, 2.8);
                _pan += details.focalPointDelta;
              }
            });
          },
          onScaleEnd: (_) => _draggedNodeId = null,
          child: CustomPaint(
            painter: KnowledgeGraphPainter(
              snapshot: widget.snapshot,
              nodePositions: positions,
              selectedNodeId: _selectedNodeId,
              neighborhood: activeNeighborhood,
              activePrimaryColor: effectivePrimaryColor,
              scale: _scale,
              pan: _pan,
            ),
            child: const SizedBox.expand(),
          ),
        );
      },
    );
  }
}
