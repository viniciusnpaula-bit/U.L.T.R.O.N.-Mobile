import 'dart:async';
import 'dart:typed_data';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:flutter_tts/flutter_tts.dart';
import 'package:ultron_mobile/core/security/auth_gate.dart';
import 'package:ultron_mobile/services/audio_capture_service.dart';
import 'package:ultron_mobile/services/device_control_service.dart';
import 'package:ultron_mobile/services/stt_service.dart';
import 'package:ultron_mobile/services/voice_pipeline_controller.dart';
import 'package:ultron_mobile/services/voice_service.dart';

class _StubTts extends FlutterTts {
  Completer<void>? speakGate;
  Completer<void> speakStarted = Completer<void>();
  bool _inSpeak = false;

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
    _inSpeak = true;
    if (!speakStarted.isCompleted) speakStarted.complete();
    try {
      final gate = speakGate;
      if (gate != null) await gate.future;
    } finally {
      _inSpeak = false;
    }
    return 1;
  }

  @override
  Future<dynamic> stop() async {
    final gate = speakGate;
    if (_inSpeak && gate != null && !gate.isCompleted) {
      gate.complete();
    }
    return 1;
  }
}

class _StubCapture implements AudioCaptureSource {
  final _ctrl = StreamController<Uint8List>.broadcast();

  @override
  Stream<Uint8List> get frames => _ctrl.stream;

  @override
  Future<bool> hasPermission() async => true;

  @override
  Future<bool> requestPermission() async => true;

  @override
  Future<AudioEffectsReport> start({int sampleRate = 16000}) async =>
      AudioEffectsReport(
        aecEnabled: true,
        nsEnabled: true,
        agcEnabled: true,
        sampleRate: sampleRate,
      );

  @override
  Future<void> stop() async {}

  void emitPcm() {
    final pcm = Uint8List(640);
    final data = ByteData.sublistView(pcm);
    for (var i = 0; i < 320; i++) {
      data.setInt16(i * 2, i.isEven ? 600 : -600, Endian.little);
    }
    _ctrl.add(pcm);
  }

  Future<void> close() => _ctrl.close();
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  test('DeviceControlService envia cadeia aiProviders e todos os 5 sound cues',
      () async {
    const channel = MethodChannel('com.viniciusnpaula.ultron_mobile/test_cues');
    final calls = <MethodCall>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      calls.add(call);
      return true;
    });

    final service = DeviceControlService(channel: channel);
    await service.syncBackgroundVoiceConfig(
      sttUrl: 'https://api.groq.com/openai/v1/audio/transcriptions',
      sttKey: 'gsk_test',
      sttModel: 'whisper-large-v3-turbo',
      sttLanguage: 'pt',
      aiBaseUrl: 'https://api.groq.com/openai/v1',
      aiKey: 'gsk_test',
      aiModel: 'openai/gpt-oss-120b',
      fishEnabled: false,
      fishKey: '',
      fishRefId: '',
      fishLanguage: 'pt',
      fishModel: 's2.1-pro',
      whisperMode: false,
      aiProviders: const [
        {
          'name': 'Groq Cloud',
          'baseUrl': 'https://api.groq.com/openai/v1',
          'apiKey': 'gsk_test',
          'model': 'openai/gpt-oss-120b',
        },
        {
          'name': 'Pollinations AI',
          'baseUrl': 'https://text.pollinations.ai/openai',
          'apiKey': '',
          'model': 'openai',
        },
      ],
    );

    expect(calls.last.method, 'syncBackgroundVoiceConfig');
    final syncArgs = calls.last.arguments as Map;
    expect((syncArgs['aiProviders'] as List).length, 2);

    for (final cue in const [
      'wake_detected',
      'speech_end',
      'tts_start',
      'tts_end',
      'action_done',
    ]) {
      final ok = await service.playSoundCue(cue);
      expect(ok, isTrue);
      expect(calls.last.method, 'playSoundCue');
      expect((calls.last.arguments as Map)['cue'], cue);
    }

    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  test('VoiceService emite tts_start antes de falar e tts_end somente ao concluir sem interrupção',
      () async {
    const channel = MethodChannel('com.viniciusnpaula.ultron_mobile/voice_cues');
    final cues = <String>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'playSoundCue') {
        cues.add((call.arguments as Map)['cue'] as String);
      }
      return true;
    });

    final tts = _StubTts();
    final voice = VoiceService(tts: tts, deviceChannel: channel);

    // 1. Término natural -> tts_start + tts_end
    await voice.speak('Olá operador.');
    expect(cues, ['tts_start', 'tts_end']);

    // 2. Interrupção por stop() -> tts_start sem tts_end
    cues.clear();
    tts.speakStarted = Completer<void>();
    tts.speakGate = Completer<void>();
    final pending = voice.speak('Resposta longa interrompida.');
    await tts.speakStarted.future;
    await voice.stop();
    await pending;
    expect(cues, ['tts_start']);

    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  test('VoicePipelineController dispara onSpeechEndDetected ao concluir captura PTT',
      () async {
    final gate = AuthGate();
    await gate.authenticatePin('1234', (_) async => true);
    final capture = _StubCapture();
    final tts = _StubTts();
    var speechEndCount = 0;

    final pipeline = VoicePipelineController(
      gate: gate,
      capture: capture,
      stt: GroqWhisperSttService(
        config: const SttConfig(endpointUrl: 'http://127.0.0.1:1', apiKey: 'k'),
      ),
      voiceService: VoiceService(tts: tts),
      onSpeechEndDetected: () => speechEndCount += 1,
    );

    expect(await pipeline.startPushToTalk(), isTrue);
    capture.emitPcm();
    await Future<void>.delayed(const Duration(milliseconds: 10));
    await pipeline.stopPushToTalk();

    expect(speechEndCount, 1);

    pipeline.dispose();
    await capture.close();
  });
}
