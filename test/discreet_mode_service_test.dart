import 'package:flutter_test/flutter_test.dart';
import 'package:flutter_tts/flutter_tts.dart';
import 'package:ultron_mobile/services/discreet_mode_service.dart';
import 'package:ultron_mobile/services/voice_service.dart';

class _StubTts extends FlutterTts {
  final List<String> spoken = <String>[];

  @override
  Future<dynamic> setLanguage(String language) async => 1;

  @override
  Future<dynamic> setPitch(double pitch) async => 1;

  @override
  Future<dynamic> setSpeechRate(double rate) async => 1;

  @override
  Future<dynamic> setVolume(double volume) async => 1;

  @override
  Future<dynamic> awaitSpeakCompletion(bool awaitCompletion) async => 1;

  @override
  Future<dynamic> get getVoices async => const [];

  @override
  Future<dynamic> speak(String text, {bool focus = false}) async {
    spoken.add(text);
    return 1;
  }

  @override
  Future<dynamic> stop() async => 1;
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  group('DiscreetModeService (Fase 1.2)', () {
    test('resolveEffectiveSilent respeita modos manuais', () {
      expect(
        DiscreetModeService.resolveEffectiveSilent(
          mode: DiscreetModeSetting.manualOn,
          headsetConnected: true,
          currentWifiSsid: 'Casa_5G',
          trustedSsids: const ['Casa_5G'],
        ),
        isTrue,
      );

      expect(
        DiscreetModeService.resolveEffectiveSilent(
          mode: DiscreetModeSetting.manualOff,
          headsetConnected: false,
          currentWifiSsid: 'Cafe_Publico',
          trustedSsids: const ['Casa_5G'],
        ),
        isFalse,
      );
    });

    test('no modo auto, silencia apenas sem fone e fora de Wi-Fi confiável', () {
      // Rua sem fone -> silencioso
      expect(
        DiscreetModeService.resolveEffectiveSilent(
          mode: DiscreetModeSetting.auto,
          headsetConnected: false,
          currentWifiSsid: '<unknown ssid>',
          trustedSsids: const ['Casa_5G'],
        ),
        isTrue,
      );

      // Rua com fone -> voz ativa no fone
      expect(
        DiscreetModeService.resolveEffectiveSilent(
          mode: DiscreetModeSetting.auto,
          headsetConnected: true,
          currentWifiSsid: '',
          trustedSsids: const ['Casa_5G'],
        ),
        isFalse,
      );

      // Em casa (SSID com aspas e caixa diferente) sem fone -> voz ativa
      expect(
        DiscreetModeService.resolveEffectiveSilent(
          mode: DiscreetModeSetting.auto,
          headsetConnected: false,
          currentWifiSsid: '"casa_5g"',
          trustedSsids: const ['Casa_5G'],
        ),
        isFalse,
      );
    });

    test('ciclo de alternância de modo percorre auto -> manualOn -> manualOff -> auto', () {
      expect(DiscreetModeSetting.auto.next(), DiscreetModeSetting.manualOn);
      expect(DiscreetModeSetting.manualOn.next(), DiscreetModeSetting.manualOff);
      expect(DiscreetModeSetting.manualOff.next(), DiscreetModeSetting.auto);
    });

    test('respeita janela de horário silencioso (atravessando meia-noite e diurna) e ringerSilent', () {
      // Janela noturna 22h -> 07h
      expect(
        DiscreetModeService.isWithinQuietHours(
          now: DateTime(2026, 12, 1, 23, 15),
          startHour: 22,
          endHour: 7,
        ),
        isTrue,
      );
      expect(
        DiscreetModeService.isWithinQuietHours(
          now: DateTime(2026, 12, 2, 6, 45),
          startHour: 22,
          endHour: 7,
        ),
        isTrue,
      );
      expect(
        DiscreetModeService.isWithinQuietHours(
          now: DateTime(2026, 12, 2, 14, 0),
          startHour: 22,
          endHour: 7,
        ),
        isFalse,
      );

      // Em casa (Wi-Fi confiável) durante quiet hours sem fone -> silenciado
      expect(
        DiscreetModeService.resolveEffectiveSilent(
          mode: DiscreetModeSetting.auto,
          headsetConnected: false,
          currentWifiSsid: 'Casa_5G',
          trustedSsids: const ['Casa_5G'],
          quietHoursEnabled: true,
          quietStartHour: 22,
          quietEndHour: 7,
          now: DateTime(2026, 12, 1, 23, 30),
        ),
        isTrue,
      );

      // Fone conectado durante quiet hours -> permite fala privada no fone
      expect(
        DiscreetModeService.resolveEffectiveSilent(
          mode: DiscreetModeSetting.auto,
          headsetConnected: true,
          currentWifiSsid: 'Casa_5G',
          trustedSsids: const ['Casa_5G'],
          quietHoursEnabled: true,
          quietStartHour: 22,
          quietEndHour: 7,
          now: DateTime(2026, 12, 1, 23, 30),
        ),
        isFalse,
      );

      // Ringer em silêncio no modo Auto -> silencia mesmo em Wi-Fi confiável
      expect(
        DiscreetModeService.resolveEffectiveSilent(
          mode: DiscreetModeSetting.auto,
          headsetConnected: true,
          currentWifiSsid: 'Casa_5G',
          trustedSsids: const ['Casa_5G'],
          ringerSilent: true,
        ),
        isTrue,
      );

      // Modo manualOff prevalece inclusive sobre horário silencioso
      expect(
        DiscreetModeService.resolveEffectiveSilent(
          mode: DiscreetModeSetting.manualOff,
          headsetConnected: false,
          currentWifiSsid: '',
          trustedSsids: const [],
          quietHoursEnabled: true,
          ringerSilent: true,
          now: DateTime(2026, 12, 1, 23, 30),
        ),
        isFalse,
      );
    });
  });

  group('VoiceService + Discreet Mode', () {
    test('suprime TTS quando callback discreto está ativo e permite Ler tudo via bypassDiscreetMode', () async {
      final tts = _StubTts();
      final voice = VoiceService(tts: tts);
      final suppressedTexts = <String>[];

      voice.isDiscreetSilentCallback = () async => true;
      voice.onDiscreetSuppressed = (clean) async => suppressedTexts.add(clean);

      await voice.speak('Resumo sigiloso na rua.');
      expect(tts.spoken, isEmpty);
      expect(suppressedTexts, ['Resumo sigiloso na rua.']);

      await voice.speak('Leitura manual completa.', bypassDiscreetMode: true);
      expect(tts.spoken, ['Leitura manual completa.']);
    });
  });
}
