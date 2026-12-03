import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:ultron_mobile/vault/knowledge_graph_canvas.dart';

void main() {
  group('KnowledgeGraphSnapshot', () {
    test('extrai títulos, #tags, [[wikilinks]] e ignora frontmatter YAML', () {
      final snap = KnowledgeGraphSnapshot.fromMarkdownFiles({
        'Memoria/Operador.md': '''---
title: Operador
updated: 2026-12-01
---
# Perfil do Operador
Gosta de #engenharia e #automacao.
Veja também [[Projeto Solar|Solar]] e [[Segundo_Cerebro#indice]].
''',
        'Memoria/Projeto Solar.md': '''# Projeto Solar
Cálculo de inversores sob #engenharia e #nbr5410.
''',
        'Memoria/Segundo_Cerebro.md': '''Índice principal conectado a [[Operador]].
''',
      });

      expect(snap.nodes.length, 3);

      final op = snap.findNodeByQuery('Operador');
      expect(op, isNotNull);
      expect(op!.title, 'Perfil do Operador');
      expect(op.tags, containsAll(['automacao', 'engenharia']));
      expect(op.wikilinks, containsAll(['Projeto Solar', 'Segundo_Cerebro']));

      // Wikilink edges (Operador -> Projeto Solar, Operador -> Segundo Cerebro)
      final wikiEdges =
          snap.edges.where((e) => e.kind == KnowledgeEdgeKind.wikilink).toList();
      expect(wikiEdges.length, greaterThanOrEqualTo(2));

      // Shared tag edge (#engenharia between Operador and Projeto Solar)
      final tagEdges =
          snap.edges.where((e) => e.kind == KnowledgeEdgeKind.sharedTag).toList();
      expect(tagEdges.any((e) => e.label == '#engenharia'), isTrue);
    });

    test('findNodeByQuery localiza por título parcial, nome de arquivo ou tag', () {
      final snap = KnowledgeGraphSnapshot.fromMarkdownFiles({
        'Diario/2026-12-01.md': '# Reunião NBR 5410\nRevisão de quadros #eletrica',
        'Inbox/Ideias.md': '# Ideias Rápidas\nTestar #shader',
      });

      expect(snap.findNodeByQuery('nbr 5410')?.relativePath, 'Diario/2026-12-01.md');
      expect(snap.findNodeByQuery('shader')?.title, 'Ideias Rápidas');
      expect(snap.findNodeByQuery('inexistente'), isNull);
    });

    test('calcula vizinhança 1-2 hops e simulação force-directed entra em sleep após ~1.5s',
        () {
      final snap = KnowledgeGraphSnapshot.fromMarkdownFiles({
        'A.md': '# Node A\nLiga em [[B]]',
        'B.md': '# Node B\nLiga em [[C]]',
        'C.md': '# Node C\nLiga em [[D]]',
        'D.md': '# Node D\nIsolado do A por 3 saltos.',
      });

      final a = snap.findNodeByQuery('Node A')!;
      final b = snap.findNodeByQuery('Node B')!;
      final c = snap.findNodeByQuery('Node C')!;
      final d = snap.findNodeByQuery('Node D')!;

      final n2 = snap.neighborhoodFor(a.id, maxHops: 2);
      expect(n2.hopOf(a.id), 0);
      expect(n2.hopOf(b.id), 1);
      expect(n2.hopOf(c.id), 2);
      expect(n2.hopOf(d.id), isNull);

      final sim = KnowledgeGraphForceSimulation(
        snapshot: snap,
        focusNodeId: a.id,
        maxHops: 2,
      );
      for (var i = 0; i < 600 && !sim.isSleeping; i++) {
        sim.step(const Duration(milliseconds: 16));
      }
      expect(sim.isSettled, isTrue);
      expect(sim.isSleeping, isTrue);

      sim.wake();
      expect(sim.isSleeping, isFalse);
    });

    testWidgets('KnowledgeGraphCanvas destaca conexões em activeProfile.primaryHex e entra em sleep após ~1.5s',
        (tester) async {
      final snap = KnowledgeGraphSnapshot.fromMarkdownFiles({
        'Centro.md': '# Centro\nConecta com [[Vizinho]]',
        'Vizinho.md': '# Vizinho\nConteúdo ligado.',
      });
      await tester.pumpWidget(
        MaterialApp(
          home: Scaffold(
            body: SizedBox(
              width: 320,
              height: 320,
              child: KnowledgeGraphCanvas(
                snapshot: snap,
                activeProfileId: 'jarvis',
                focusedNodeQuery: 'Centro',
              ),
            ),
          ),
        ),
      );
      final state = tester.state<KnowledgeGraphCanvasState>(
        find.byType(KnowledgeGraphCanvas),
      );
      expect(state.effectivePrimaryColor, const Color(0xFF3E8FBF));
      expect(state.activeNeighborhood?.nodeIds.length, 2);

      // Avança frames até estabilizar e ultrapassar 1.5s em repouso
      for (var i = 0; i < 240 && !state.isSimulationSleeping; i++) {
        await tester.pump(const Duration(milliseconds: 25));
      }
      expect(state.isSimulationSleeping, isTrue);
    });
  });
}
