import 'package:flutter_test/flutter_test.dart';
import 'package:sqflite_common_ffi/sqflite_ffi.dart';
import 'package:ultron_mobile/services/conversation_history.dart';
import 'package:ultron_mobile/services/gesture_config_service.dart';
import 'package:ultron_mobile/services/user_preferences_service.dart';

Future<ConversationHistory> _openInMemoryHistory() async {
  final db = await databaseFactoryFfi.openDatabase(
    inMemoryDatabasePath,
    options: OpenDatabaseOptions(
      version: 1,
      singleInstance: false,
      onCreate: (db, _) async {
        for (final statement in ConversationHistory.schema) {
          await db.execute(statement);
        }
      },
    ),
  );
  return ConversationHistory.forDatabase(db);
}

void main() {
  sqfliteFfiInit();

  group('GestureConfigService', () {
    late ConversationHistory history;
    late UserPreferencesService prefs;
    late GestureConfigService service;

    setUp(() async {
      history = await _openInMemoryHistory();
      prefs = UserPreferencesService(history: history);
      service = GestureConfigService(prefs: prefs);
    });

    test('carrega padrões quando nada foi persistido', () async {
      final cfg = await service.load();
      expect(cfg.coreShortTap, GestureAction.toggleVoice);
      expect(cfg.coreLongPress, GestureAction.openPersonaRadial);
      expect(cfg.coreVerticalDrag, GestureAction.focusCommandInput);
      expect(cfg.cardPullDown, GestureAction.dismissCard);
    });

    test('persiste e recarrega alterações por slot', () async {
      await service.updateSlot(
        GestureSlot.coreShortTap,
        GestureAction.openTelemetryCard,
      );
      await service.updateSlot(
        GestureSlot.cardPullDown,
        GestureAction.toggleDiscreetMode,
      );

      final freshService = GestureConfigService(prefs: prefs);
      final reloaded = await freshService.load();
      expect(reloaded.coreShortTap, GestureAction.openTelemetryCard);
      expect(reloaded.coreLongPress, GestureAction.openPersonaRadial);
      expect(reloaded.cardPullDown, GestureAction.toggleDiscreetMode);
    });

    test('faz fallback seguro para JSON corrompido e restaura padrões', () async {
      await prefs.set(GestureConfigService.storageKey, '{corrupted_json');

      final cfg = await service.load();
      expect(cfg, const GestureConfig());

      await service.updateSlot(
        GestureSlot.coreVerticalDrag,
        GestureAction.openShizukuPanel,
      );
      expect(
        service.current.coreVerticalDrag,
        GestureAction.openShizukuPanel,
      );

      final reset = await service.resetDefaults();
      expect(reset, const GestureConfig());
    });
  });
}
