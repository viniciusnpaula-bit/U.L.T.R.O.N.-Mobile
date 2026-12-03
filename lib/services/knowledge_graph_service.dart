import 'dart:collection';
import 'dart:io';
import 'dart:math' as math;

import 'package:path/path.dart' as p;

import 'obsidian_service.dart';

/// Nó de conhecimento extraído de um arquivo `.md` do cofre Obsidian.
class KnowledgeNode {
  const KnowledgeNode({
    required this.id,
    required this.title,
    required this.relativePath,
    required this.tags,
    required this.wikilinks,
    required this.snippet,
    required this.x,
    required this.y,
  });

  final String id;
  final String title;
  final String relativePath;
  final List<String> tags;
  final List<String> wikilinks;
  final String snippet;

  /// Posição normalizada inicial no espaço lógico `[-1..1]`.
  final double x;
  final double y;

  KnowledgeNode copyWith({double? x, double? y}) => KnowledgeNode(
        id: id,
        title: title,
        relativePath: relativePath,
        tags: tags,
        wikilinks: wikilinks,
        snippet: snippet,
        x: x ?? this.x,
        y: y ?? this.y,
      );
}

enum KnowledgeEdgeKind { wikilink, sharedTag }

/// Aresta ligando dois nós do grafo Obsidian (`[[wikilink]]` ou `#tag` compartilhada).
class KnowledgeEdge {
  const KnowledgeEdge({
    required this.fromId,
    required this.toId,
    required this.kind,
    this.label = '',
  });

  final String fromId;
  final String toId;
  final KnowledgeEdgeKind kind;
  final String label;
}

/// Subgrafo de vizinhança de 1 a 2 saltos (*hops*) em torno de um nó central.
class KnowledgeNeighborhood {
  const KnowledgeNeighborhood({
    required this.centerId,
    required this.maxHops,
    required this.hopDistances,
    required this.activeEdges,
  });

  final String centerId;
  final int maxHops;
  final Map<String, int> hopDistances;
  final List<KnowledgeEdge> activeEdges;

  Set<String> get nodeIds => hopDistances.keys.toSet();

  int? hopOf(String nodeId) => hopDistances[nodeId];

  bool containsNode(String nodeId) => hopDistances.containsKey(nodeId);

  bool isEdgeActive(KnowledgeEdge edge) =>
      hopDistances.containsKey(edge.fromId) &&
      hopDistances.containsKey(edge.toId);

  KnowledgeGraphSnapshot subSnapshot(KnowledgeGraphSnapshot source) {
    final ids = nodeIds;
    final subNodes = source.nodes
        .where((n) => ids.contains(n.id))
        .toList(growable: false);
    final subEdges = source.edges
        .where((e) => ids.contains(e.fromId) && ids.contains(e.toId))
        .toList(growable: false);
    return KnowledgeGraphSnapshot(nodes: subNodes, edges: subEdges);
  }
}

/// Posição 2D leve (independente de Flutter UI) para simulação física do grafo.
class GraphPoint2D {
  const GraphPoint2D(this.x, this.y);
  final double x;
  final double y;
}

/// Simulação física force-directed com auto-sleep ~1.5s após estabilização dos nós.
class KnowledgeGraphForceSimulation {
  KnowledgeGraphForceSimulation({
    required KnowledgeGraphSnapshot snapshot,
    this.sleepAfterSettled = const Duration(milliseconds: 1500),
    this.settleThreshold = 0.0018,
    String? focusNodeId,
    int maxHops = 2,
  })  : _snapshot = snapshot,
        _focusNodeId = focusNodeId,
        _maxHops = maxHops.clamp(1, 2) {
    _initFromSnapshot(snapshot);
  }

  final Duration sleepAfterSettled;
  final double settleThreshold;

  KnowledgeGraphSnapshot _snapshot;
  String? _focusNodeId;
  int _maxHops;

  final Map<String, double> _px = <String, double>{};
  final Map<String, double> _py = <String, double>{};
  final Map<String, double> _vx = <String, double>{};
  final Map<String, double> _vy = <String, double>{};

  bool _isSleeping = false;
  bool _isSettled = false;
  Duration _settledElapsed = Duration.zero;
  double _lastMaxDelta = 1.0;

  bool get isSleeping => _isSleeping;
  bool get isSettled => _isSettled;
  Duration get settledElapsed => _settledElapsed;
  double get lastMaxDelta => _lastMaxDelta;
  String? get focusNodeId => _focusNodeId;
  int get maxHops => _maxHops;

  GraphPoint2D positionOf(String nodeId) =>
      GraphPoint2D(_px[nodeId] ?? 0.0, _py[nodeId] ?? 0.0);

  void _initFromSnapshot(KnowledgeGraphSnapshot snapshot) {
    final ids = snapshot.nodes.map((n) => n.id).toSet();
    _px.removeWhere((k, _) => !ids.contains(k));
    _py.removeWhere((k, _) => !ids.contains(k));
    _vx.removeWhere((k, _) => !ids.contains(k));
    _vy.removeWhere((k, _) => !ids.contains(k));
    for (final n in snapshot.nodes) {
      _px.putIfAbsent(n.id, () => n.x);
      _py.putIfAbsent(n.id, () => n.y);
      _vx.putIfAbsent(n.id, () => 0.0);
      _vy.putIfAbsent(n.id, () => 0.0);
    }
    if (snapshot.nodes.length <= 1) {
      _isSettled = true;
    }
  }

  void updateSnapshot(KnowledgeGraphSnapshot next) {
    _snapshot = next;
    _initFromSnapshot(next);
    wake();
  }

  void setFocus(String? nodeId, {int maxHops = 2}) {
    final clamped = maxHops.clamp(1, 2);
    if (_focusNodeId == nodeId && _maxHops == clamped) return;
    _focusNodeId = nodeId;
    _maxHops = clamped;
    wake();
  }

  void setNodePosition(String nodeId, double x, double y) {
    _px[nodeId] = x.clamp(-1.8, 1.8);
    _py[nodeId] = y.clamp(-1.8, 1.8);
    _vx[nodeId] = 0.0;
    _vy[nodeId] = 0.0;
    wake();
  }

  void wake() {
    _isSleeping = false;
    _isSettled = false;
    _settledElapsed = Duration.zero;
    _lastMaxDelta = 1.0;
  }

  /// Avança um passo da simulação física; entra em sleep automático após ~1.5s estável.
  bool step(
    Duration dt, {
    Set<String> pinnedNodeIds = const <String>{},
  }) {
    if (_isSleeping) return false;
    final nodes = _snapshot.nodes;
    if (nodes.isEmpty) {
      _isSettled = true;
      _settledElapsed += dt;
      if (_settledElapsed >= sleepAfterSettled) {
        _isSleeping = true;
      }
      return false;
    }

    final dtSec = (dt.inMicroseconds / 1e6).clamp(0.004, 0.04);
    final fx = <String, double>{for (final n in nodes) n.id: 0.0};
    final fy = <String, double>{for (final n in nodes) n.id: 0.0};

    // 1. Repulsão entre pares de nós
    const repulsion = 0.065;
    for (var i = 0; i < nodes.length; i++) {
      final a = nodes[i].id;
      final ax = _px[a] ?? 0.0;
      final ay = _py[a] ?? 0.0;
      for (var j = i + 1; j < nodes.length; j++) {
        final b = nodes[j].id;
        var dx = ax - (_px[b] ?? 0.0);
        var dy = ay - (_py[b] ?? 0.0);
        var distSq = dx * dx + dy * dy;
        if (distSq < 0.0004) {
          dx = 0.015 * ((i % 3) - 1);
          dy = 0.015 * ((j % 3) - 1);
          distSq = dx * dx + dy * dy + 0.0004;
        }
        final dist = math.sqrt(distSq);
        final force = repulsion / distSq;
        final ux = dx / dist;
        final uy = dy / dist;
        fx[a] = fx[a]! + ux * force;
        fy[a] = fy[a]! + uy * force;
        fx[b] = fx[b]! - ux * force;
        fy[b] = fy[b]! - uy * force;
      }
    }

    // 2. Atração por arestas (com comprimento ideal menor para vizinhança 1-2 hops)
    final neighborhood = _focusNodeId != null
        ? _snapshot.neighborhoodFor(_focusNodeId!, maxHops: _maxHops)
        : null;
    for (final edge in _snapshot.edges) {
      final ax = _px[edge.fromId];
      final ay = _py[edge.fromId];
      final bx = _px[edge.toId];
      final by = _py[edge.toId];
      if (ax == null || ay == null || bx == null || by == null) continue;
      final dx = bx - ax;
      final dy = by - ay;
      final dist = math.max(0.001, math.sqrt(dx * dx + dy * dy));
      final inFocus = neighborhood != null && neighborhood.isEdgeActive(edge);
      final targetLen = edge.kind == KnowledgeEdgeKind.wikilink
          ? (inFocus ? 0.34 : 0.44)
          : (inFocus ? 0.46 : 0.58);
      final stiffness = edge.kind == KnowledgeEdgeKind.wikilink ? 2.4 : 1.1;
      final force = stiffness * (dist - targetLen);
      final ux = dx / dist;
      final uy = dy / dist;
      fx[edge.fromId] = fx[edge.fromId]! + ux * force;
      fy[edge.fromId] = fy[edge.fromId]! + uy * force;
      fx[edge.toId] = fx[edge.toId]! - ux * force;
      fy[edge.toId] = fy[edge.toId]! - uy * force;
    }

    // 3. Gravidade suave ao centro / atração radial para 1-2 hops quando focado
    for (final n in nodes) {
      final id = n.id;
      final x = _px[id] ?? 0.0;
      final y = _py[id] ?? 0.0;
      final centerPull = (neighborhood != null && id == neighborhood.centerId)
          ? 2.2
          : 0.45;
      fx[id] = fx[id]! - x * centerPull;
      fy[id] = fy[id]! - y * centerPull;
    }

    // 4. Integração com damping
    var maxDelta = 0.0;
    const damping = 0.78;
    for (final n in nodes) {
      final id = n.id;
      if (pinnedNodeIds.contains(id)) {
        _vx[id] = 0.0;
        _vy[id] = 0.0;
        continue;
      }
      final vx = ((_vx[id] ?? 0.0) + fx[id]! * dtSec) * damping;
      final vy = ((_vy[id] ?? 0.0) + fy[id]! * dtSec) * damping;
      final stepX = (vx * dtSec * 4.5).clamp(-0.08, 0.08);
      final stepY = (vy * dtSec * 4.5).clamp(-0.08, 0.08);
      _vx[id] = vx;
      _vy[id] = vy;
      _px[id] = ((_px[id] ?? 0.0) + stepX).clamp(-1.4, 1.4);
      _py[id] = ((_py[id] ?? 0.0) + stepY).clamp(-1.4, 1.4);
      final delta = math.sqrt(stepX * stepX + stepY * stepY);
      if (delta > maxDelta) maxDelta = delta;
    }

    _lastMaxDelta = maxDelta;
    if (maxDelta < settleThreshold) {
      _isSettled = true;
      _settledElapsed += dt;
      if (_settledElapsed >= sleepAfterSettled) {
        _isSleeping = true;
      }
    } else {
      _isSettled = false;
      _settledElapsed = Duration.zero;
    }
    return true;
  }
}

/// Snapshot determinístico do grafo de conhecimento local.
class KnowledgeGraphSnapshot {
  const KnowledgeGraphSnapshot({
    required this.nodes,
    required this.edges,
  });

  const KnowledgeGraphSnapshot.empty()
      : nodes = const [],
        edges = const [];

  final List<KnowledgeNode> nodes;
  final List<KnowledgeEdge> edges;

  bool get isEmpty => nodes.isEmpty;

  /// Retorna a vizinhança BFS de 1 a [maxHops] (padrão 2) ao redor de [centerId].
  KnowledgeNeighborhood neighborhoodFor(String centerId, {int maxHops = 2}) {
    final limit = maxHops.clamp(1, 2);
    final nodeExists = nodes.any((n) => n.id == centerId);
    if (!nodeExists) {
      return KnowledgeNeighborhood(
        centerId: centerId,
        maxHops: limit,
        hopDistances: const <String, int>{},
        activeEdges: const <KnowledgeEdge>[],
      );
    }

    final adjacency = <String, List<String>>{};
    for (final e in edges) {
      adjacency.putIfAbsent(e.fromId, () => <String>[]).add(e.toId);
      adjacency.putIfAbsent(e.toId, () => <String>[]).add(e.fromId);
    }

    final distances = <String, int>{centerId: 0};
    final queue = Queue<String>()..add(centerId);
    while (queue.isNotEmpty) {
      final current = queue.removeFirst();
      final dist = distances[current]!;
      if (dist >= limit) continue;
      for (final neighbor in adjacency[current] ?? const <String>[]) {
        if (!distances.containsKey(neighbor)) {
          distances[neighbor] = dist + 1;
          queue.add(neighbor);
        }
      }
    }

    final activeEdges = edges
        .where(
          (e) =>
              distances.containsKey(e.fromId) && distances.containsKey(e.toId),
        )
        .toList(growable: false);

    return KnowledgeNeighborhood(
      centerId: centerId,
      maxHops: limit,
      hopDistances: Map<String, int>.unmodifiable(distances),
      activeEdges: activeEdges,
    );
  }

  /// Busca um nó por título, id ou `#tag` (suporta comando de voz `"focar no nó X"`).
  KnowledgeNode? findNodeByQuery(String query) {
    final clean = _normalizeKey(query);
    if (clean.isEmpty) return null;

    // 1. Match exato por título ou id normalizado
    for (final node in nodes) {
      if (_normalizeKey(node.title) == clean || node.id == clean) {
        return node;
      }
    }
    // 2. Substring no título ou path
    for (final node in nodes) {
      if (_normalizeKey(node.title).contains(clean) ||
          _normalizeKey(node.relativePath).contains(clean)) {
        return node;
      }
    }
    // 3. Match em #tags
    for (final node in nodes) {
      if (node.tags.any((t) => _normalizeKey(t).contains(clean))) {
        return node;
      }
    }
    return null;
  }

  /// Constrói o grafo completo a partir de um mapa `{relativePath: markdownContent}`.
  factory KnowledgeGraphSnapshot.fromMarkdownFiles(
    Map<String, String> filesByPath, {
    int maxNodes = 120,
  }) {
    if (filesByPath.isEmpty) return const KnowledgeGraphSnapshot.empty();

    final sortedPaths = filesByPath.keys.toList()..sort();
    final limitedPaths = sortedPaths.take(maxNodes).toList(growable: false);

    final rawNodes = <_ParsedNote>[];
    for (final relPath in limitedPaths) {
      final content = filesByPath[relPath] ?? '';
      final parsed = _parseMarkdown(relPath, content);
      rawNodes.add(parsed);
    }

    // Índices auxiliares para resolver [[wikilinks]] por título ou basename.
    final lookup = <String, String>{};
    for (final n in rawNodes) {
      lookup[_normalizeKey(n.title)] = n.id;
      lookup[_normalizeKey(p.basenameWithoutExtension(n.relativePath))] = n.id;
      lookup[_normalizeKey(n.relativePath)] = n.id;
    }

    final edges = <KnowledgeEdge>[];
    final seenEdgeKeys = <String>{};

    // 1. Arestas diretas por [[wikilink]]
    for (final source in rawNodes) {
      for (final rawLink in source.wikilinks) {
        final targetId = lookup[_normalizeKey(rawLink)];
        if (targetId == null || targetId == source.id) continue;
        final pairKey = _pairKey(source.id, targetId, 'w');
        if (seenEdgeKeys.add(pairKey)) {
          edges.add(
            KnowledgeEdge(
              fromId: source.id,
              toId: targetId,
              kind: KnowledgeEdgeKind.wikilink,
              label: rawLink,
            ),
          );
        }
      }
    }

    // 2. Arestas por #tag compartilhada (agrupamento leve por tag)
    final byTag = <String, List<String>>{};
    for (final n in rawNodes) {
      for (final tag in n.tags) {
        byTag.putIfAbsent(tag.toLowerCase(), () => <String>[]).add(n.id);
      }
    }
    for (final entry in byTag.entries) {
      final ids = entry.value;
      if (ids.length < 2) continue;
      // Liga em estrela ao primeiro nó para evitar cliques O(n²) em vaults grandes
      final hub = ids.first;
      for (var i = 1; i < ids.length; i++) {
        final other = ids[i];
        if (hub == other) continue;
        final pairKey = _pairKey(hub, other, 't:${entry.key}');
        if (seenEdgeKeys.add(pairKey)) {
          edges.add(
            KnowledgeEdge(
              fromId: hub,
              toId: other,
              kind: KnowledgeEdgeKind.sharedTag,
              label: '#${entry.key}',
            ),
          );
        }
      }
    }

    // 3. Layout radial determinístico ponderado por grau (nós centrais mais próximos do centro)
    final degree = <String, int>{for (final n in rawNodes) n.id: 0};
    for (final e in edges) {
      degree[e.fromId] = (degree[e.fromId] ?? 0) + 1;
      degree[e.toId] = (degree[e.toId] ?? 0) + 1;
    }

    final ordered = [...rawNodes]
      ..sort((a, b) => (degree[b.id] ?? 0).compareTo(degree[a.id] ?? 0));

    final nodes = <KnowledgeNode>[];
    final count = ordered.length;
    for (var i = 0; i < count; i++) {
      final item = ordered[i];
      double x = 0.0;
      double y = 0.0;
      if (count > 1 && i > 0) {
        final ringFrac = i / math.max(1, count - 1);
        final radius = 0.28 + 0.58 * math.sqrt(ringFrac);
        final angle = i * 2.399963229728653; // Ângulo áureo
        x = math.cos(angle) * radius;
        y = math.sin(angle) * radius;
      }
      nodes.add(
        KnowledgeNode(
          id: item.id,
          title: item.title,
          relativePath: item.relativePath,
          tags: item.tags,
          wikilinks: item.wikilinks,
          snippet: item.snippet,
          x: x,
          y: y,
        ),
      );
    }

    return KnowledgeGraphSnapshot(nodes: nodes, edges: edges);
  }

  static final RegExp _tagRegex = RegExp(
    r'(?:^|\s)#([A-Za-z0-9_\-À-ÿ/]+)',
    multiLine: true,
  );
  static final RegExp _wikiRegex = RegExp(r'\[\[([^\]|#]+)(?:#[^\]|]+)?(?:\|[^\]]+)?\]\]');

  static _ParsedNote _parseMarkdown(String relPath, String rawContent) {
    final cleaned = _stripFrontmatter(rawContent);
    final lines = cleaned.split('\n');

    var title = p.basenameWithoutExtension(relPath).replaceAll('_', ' ').trim();
    for (final line in lines) {
      final trimmed = line.trim();
      if (trimmed.startsWith('# ')) {
        final heading = trimmed.substring(2).trim();
        if (heading.isNotEmpty) {
          title = heading;
          break;
        }
      }
    }

    final tags = <String>{};
    for (final m in _tagRegex.allMatches(cleaned)) {
      final tag = (m.group(1) ?? '').trim();
      if (tag.isNotEmpty) tags.add(tag);
    }

    final links = <String>{};
    for (final m in _wikiRegex.allMatches(cleaned)) {
      final target = (m.group(1) ?? '').trim();
      if (target.isNotEmpty) links.add(target);
    }

    final bodyLines = lines
        .map((l) => l.trim())
        .where((l) => l.isNotEmpty && !l.startsWith('#'))
        .take(3)
        .join(' ');
    final snippet = bodyLines.length > 160
        ? '${bodyLines.substring(0, 157)}...'
        : bodyLines;

    return _ParsedNote(
      id: _normalizeKey(relPath),
      title: title,
      relativePath: relPath,
      tags: tags.toList(growable: false)..sort(),
      wikilinks: links.toList(growable: false)..sort(),
      snippet: snippet,
    );
  }

  static String _stripFrontmatter(String content) {
    final trimmed = content.trimLeft();
    if (!trimmed.startsWith('---')) return content;
    final end = trimmed.indexOf('\n---', 3);
    if (end < 0) return content;
    return trimmed.substring(end + 4);
  }

  static String _pairKey(String a, String b, String prefix) =>
      a.compareTo(b) <= 0 ? '$prefix:$a|$b' : '$prefix:$b|$a';

  static String _normalizeKey(String input) => input
      .trim()
      .toLowerCase()
      .replaceAll(RegExp(r'\.md$'), '')
      .replaceAll('_', ' ')
      .replaceAll(RegExp(r'\s+'), ' ');
}

class _ParsedNote {
  const _ParsedNote({
    required this.id,
    required this.title,
    required this.relativePath,
    required this.tags,
    required this.wikilinks,
    required this.snippet,
  });

  final String id;
  final String title;
  final String relativePath;
  final List<String> tags;
  final List<String> wikilinks;
  final String snippet;
}

/// Serviço que lê arquivos `.md` do cofre local Obsidian/SAF para montar o grafo.
class KnowledgeGraphService {
  const KnowledgeGraphService();

  Future<KnowledgeGraphSnapshot> loadFromVault({
    ObsidianService? obsidian,
    int maxNotes = 120,
  }) async {
    try {
      final vault = obsidian ?? await ObsidianService.openDefaultVault();
      final notes = await vault.listNotes();
      final filesByPath = <String, String>{};
      for (final note in notes.take(maxNotes)) {
        try {
          final file = File(p.join(vault.root.path, note.relativePath));
          if (await file.exists()) {
            filesByPath[note.relativePath] = await file.readAsString();
          }
        } catch (_) {}
      }
      return KnowledgeGraphSnapshot.fromMarkdownFiles(
        filesByPath,
        maxNodes: maxNotes,
      );
    } catch (_) {
      return const KnowledgeGraphSnapshot.empty();
    }
  }
}
