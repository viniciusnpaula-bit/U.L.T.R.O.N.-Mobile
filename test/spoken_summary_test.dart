import 'package:flutter_test/flutter_test.dart';
import 'package:ultron_mobile/models/chat_message.dart';
import 'package:ultron_mobile/services/cognicao_service.dart';

void main() {
  const cognicao = CognicaoService();

  group('CognicaoService.buildSpokenSummary (Regra Anti-Fala Linear)', () {
    test('preserva resposta curta conversacional sem condensar', () {
      const reply = 'Operador, a bateria está em 84% e o Wi-Fi conectado.';
      final res = CognicaoService.buildSpokenSummary(reply);

      expect(res.wasCondensed, isFalse);
      expect(res.category, 'plain');
      expect(res.spokenSummary, reply);
      expect(res.visualContent, reply);
    });

    test('condensa lista com 3+ itens em resumo curto e ponteiro visual', () {
      const reply = '''Checklist de inspeção elétrica do painel principal:
- Verificar torque dos bornes do disjuntor geral
- Conferir aterramento TN-S no barramento PE
- Medir tensão entre fases R-S-T no secundário
- Testar atuação do IDR de 30 mA''';

      final res = CognicaoService.buildSpokenSummary(reply);

      expect(res.wasCondensed, isTrue);
      expect(res.category, 'list');
      expect(res.itemCount, 4);
      expect(res.spokenSummary.length, lessThanOrEqualTo(195));
      expect(res.spokenSummary, contains('Deixei os 4 itens organizados na tela.'));
      expect(res.spokenSummary, isNot(contains('torque dos bornes')));
      expect(res.visualContent, reply.trim());
    });

    test('condensa tabela Markdown sem ler separadores de pipe no TTS', () {
      const reply = '''Resumo comparativo de cabos:

| Circuito | Seção | Disjuntor |
| --- | --- | --- |
| TUG Cozinha | 2,5 mm² | 20 A |
| Chuveiro | 6,0 mm² | 40 A |''';

      final res = CognicaoService.buildSpokenSummary(reply);

      expect(res.wasCondensed, isTrue);
      expect(res.category, 'table');
      expect(res.spokenSummary, contains('Deixei a tabela organizada na tela.'));
      expect(res.spokenSummary, isNot(contains('|')));
      expect(res.spokenSummary.length, lessThanOrEqualTo(195));
    });

    test('classifica memorial /eletrica e /buscar com ponteiros dedicados', () {
      const eletricaReply = '''⚡ **Memorial de Cálculo (NBR 5410)**
Motor trifásico 5 CV em 380V configurado com partida direta.
• Corrente de projeto: 8,2 A
• Condutor recomendado: 2,5 mm²
• Disjuntor termomagnético: 16 A curva C''';

      final elSummary = CognicaoService.buildSpokenSummary(eletricaReply);
      expect(elSummary.wasCondensed, isTrue);
      expect(elSummary.category, 'eletrica');
      expect(elSummary.spokenSummary, contains('Deixei o memorial completo na tela.'));

      const searchReply = '''🔍 3 resultado(s) para "sensores":
• Sensor Indutivo PNP (Engenharia/Sensores.md)
  Usado no fim de curso da esteira 2.
• Lista de IOs CLP (Engenharia/CLPs.md)
  Entradas digitais X0 a X7 reservadas.''';

      final searchSummary = CognicaoService.buildSpokenSummary(searchReply);
      expect(searchSummary.wasCondensed, isTrue);
      expect(searchSummary.category, 'search');
      expect(searchSummary.spokenSummary, contains('Deixei os resultados organizados na tela.'));
    });

    test('mantém Guardrail Anti-Alucinação prioritário no auditResponse', () {
      final audit = cognicao.auditResponse(
        cleanReplyText:
            'Já liguei a lanterna e listei os itens:\n- Item 1\n- Item 2\n- Item 3',
        executedTools: const <String>[],
      );

      expect(audit.hallucinatedExecution, isTrue);
      expect(audit.speakText, contains('nenhuma ação'));
      expect(audit.text, contains('Guardrail Anti-Alucinação'));
    });

    test('auditResponse propaga hasCondensedSpeech em listas válidas', () {
      final audit = cognicao.auditResponse(
        cleanReplyText: 'Organizei seus passos:\n1. Abrir painel\n2. Medir tensão\n3. Registrar log',
        executedTools: const <String>[],
      );

      expect(audit.hallucinatedExecution, isFalse);
      expect(audit.hasCondensedSpeech, isTrue);
      expect(audit.spokenSummary, contains('Deixei os 3 itens organizados na tela.'));
      expect(audit.visualContent, contains('3. Registrar log'));
    });

    test('ChatMessage preserva retrocompatibilidade de toMap e fromMap', () {
      final msg = ChatMessage(
        id: 7,
        conversationId: 'default',
        role: ChatRole.assistant,
        content: 'Conteúdo completo',
        createdAt: DateTime(2026, 11, 29, 12, 0),
        spokenSummary: 'Resumo curto',
      );
      final map = msg.toMap();
      expect(map.containsKey('spoken_summary'), isFalse);

      final decoded = ChatMessage.fromMap({
        ...map,
        'spoken_summary': 'Resumo curto',
      });
      expect(decoded.spokenSummary, 'Resumo curto');
      expect(decoded.content, 'Conteúdo completo');
    });
  });
}
