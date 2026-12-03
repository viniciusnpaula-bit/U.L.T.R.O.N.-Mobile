import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../../models/assistant_persona.dart';
import '../../services/audio_capture_service.dart';
import '../../services/audio_vad_buffer.dart';
import '../../services/speech_text.dart';
import '../../services/voice_service.dart';
import '../theme/ultron_theme.dart';

Future<void> showVoiceSelectorSheet(
  BuildContext context, {
  required VoiceService voiceService,
  AudioInputRouterService? audioInputService,
  AudioCaptureSource? captureSource,
  List<WakeWordProfile> unlockedProfiles = const <WakeWordProfile>[
    WakeWordProfile.ultron,
  ],
  VoidCallback? onChanged,
}) {
  return showModalBottomSheet<void>(
    context: context,
    backgroundColor: const Color(0xFF111114),
    isScrollControlled: true,
    shape: const RoundedRectangleBorder(
      borderRadius: BorderRadius.vertical(top: Radius.circular(18)),
    ),
    builder: (ctx) => Padding(
      padding: EdgeInsets.only(bottom: MediaQuery.of(ctx).viewInsets.bottom),
      child: DraggableScrollableSheet(
        initialChildSize: 0.78,
        minChildSize: 0.45,
        maxChildSize: 0.94,
        expand: false,
        builder: (_, scrollController) => VoiceSelectorSheet(
          voiceService: voiceService,
          audioInputService: audioInputService,
          captureSource: captureSource,
          unlockedProfiles: unlockedProfiles,
          onChanged: onChanged,
          scrollController: scrollController,
        ),
      ),
    ),
  );
}

class VoiceSelectorSheet extends StatefulWidget {
  const VoiceSelectorSheet({
    super.key,
    required this.voiceService,
    this.audioInputService,
    this.captureSource,
    this.unlockedProfiles = const <WakeWordProfile>[
      WakeWordProfile.ultron,
    ],
    this.onChanged,
    this.scrollController,
  });

  final VoiceService voiceService;
  final AudioInputRouterService? audioInputService;
  final AudioCaptureSource? captureSource;
  final List<WakeWordProfile> unlockedProfiles;
  final VoidCallback? onChanged;
  final ScrollController? scrollController;

  @override
  State<VoiceSelectorSheet> createState() => _VoiceSelectorSheetState();
}

class _VoiceSelectorSheetState extends State<VoiceSelectorSheet> {
  static const _rose = Color(0xFF9A9AA3);
  static const _border = Color(0xFF222228);

  final _fishKeyCtrl = TextEditingController();
  final _fishRefUltronCtrl = TextEditingController();
  final _fishRefJarvisCtrl = TextEditingController();
  final _fishRefVisaoCtrl = TextEditingController();

  List<TtsVoiceOption> _voices = const [];
  bool _loading = true;
  String? _status;

  bool _fishExpanded = false;
  bool _fishEnabled = false;
  bool _fishObscureKey = true;
  bool _fishSaving = false;
  String _fishLanguage = FishAudioConfig.defaultLanguage;
  String _fishModel = FishAudioConfig.defaultModel;
  String? _fishFeedback;
  bool _fishFeedbackIsError = false;

  late final AudioInputRouterService _audioInput =
      widget.audioInputService ?? MethodChannelAudioInputRouterService();
  late final AudioCaptureSource _captureSource =
      widget.captureSource ?? MethodChannelAudioCaptureSource();
  List<AudioInputDevice> _inputDevices = <AudioInputDevice>[
    AudioInputDevice.auto(),
  ];
  bool _loadingMics = false;
  bool _hasBtPerm = true;
  bool _testingMic = false;
  double _micTestDbfs = -60.0;
  String? _micTestRouted;
  String? _micTestError;
  StreamSubscription<Uint8List>? _micTestSub;
  Timer? _micTestTimer;

  @override
  void initState() {
    super.initState();
    _syncFishFieldsFromService();
    _loadVoices();
    unawaited(_loadInputDevices(initial: true));
  }

  @override
  void dispose() {
    unawaited(_stopMicTest(updateUi: false));
    _fishKeyCtrl.dispose();
    _fishRefUltronCtrl.dispose();
    _fishRefJarvisCtrl.dispose();
    _fishRefVisaoCtrl.dispose();
    super.dispose();
  }

  void _syncFishFieldsFromService() {
    final cfg = widget.voiceService.fishConfig;
    _fishEnabled = cfg.enabled;
    _fishKeyCtrl.text = cfg.apiKey;
    _fishRefUltronCtrl.text = cfg.referenceIdFor(WakeWordProfile.ultron.id);
    _fishRefJarvisCtrl.text =
        (cfg.personaReferenceIds[WakeWordProfile.jarvis.id] ?? '').trim();
    _fishRefVisaoCtrl.text =
        (cfg.personaReferenceIds[WakeWordProfile.visao.id] ?? '').trim();
    _fishLanguage = cfg.language;
    _fishModel = cfg.model;
    if (widget.voiceService.isFishAudioActive || cfg.isConfigured) {
      _fishExpanded = true;
    }
  }

  Future<void> _loadVoices() async {
    setState(() => _loading = true);
    try {
      await widget.voiceService.initialize();
      final list = await widget.voiceService.listPortugueseVoices();
      if (!mounted) return;
      setState(() {
        _syncFishFieldsFromService();
        _voices = list;
        _loading = false;
        _status = null;
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _loading = false;
        _status = 'Não foi possível consultar as vozes do Android: $e';
      });
    }
  }

  Future<void> _loadInputDevices({bool initial = false}) async {
    if (!initial && mounted) setState(() => _loadingMics = true);
    try {
      final devices = await _audioInput
          .listInputDevices()
          .timeout(const Duration(milliseconds: 800));
      final btPerm = await _audioInput
          .hasBluetoothPermission()
          .timeout(const Duration(milliseconds: 800));
      if (!mounted) return;
      setState(() {
        _inputDevices = devices.isNotEmpty ? devices : [AudioInputDevice.auto()];
        _hasBtPerm = btPerm;
        _loadingMics = false;
      });
    } catch (_) {
      if (!mounted) return;
      setState(() {
        _inputDevices = [AudioInputDevice.auto()];
        _loadingMics = false;
      });
    }
  }

  Future<void> _selectInputDevice(AudioInputDevice device) async {
    HapticFeedback.selectionClick();
    if (_testingMic) {
      await _stopMicTest();
    }
    try {
      if (device.isBluetooth && !_hasBtPerm) {
        final granted = await _audioInput.requestBluetoothPermission();
        if (!mounted) return;
        setState(() => _hasBtPerm = granted);
      }
      await _audioInput.setPreferredInputDevice(device);
      await _loadInputDevices();
      widget.onChanged?.call();
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(
            'Microfone ativo: ${device.name}',
            style: const TextStyle(fontSize: 11),
          ),
          duration: const Duration(seconds: 2),
        ),
      );
    } catch (e) {
      if (!mounted) return;
      setState(() => _micTestError = 'Falha ao selecionar microfone: $e');
    }
  }

  Future<void> _toggleMicTest() async {
    if (_testingMic) {
      await _stopMicTest();
      return;
    }
    HapticFeedback.selectionClick();
    setState(() {
      _testingMic = true;
      _micTestDbfs = -60.0;
      _micTestRouted = null;
      _micTestError = null;
    });
    try {
      var hasPerm = await _captureSource.hasPermission();
      if (!hasPerm) {
        hasPerm = await _captureSource.requestPermission();
      }
      if (!hasPerm) {
        if (!mounted) return;
        setState(() {
          _testingMic = false;
          _micTestError = 'Permissão de microfone negada.';
        });
        return;
      }
      _micTestSub = _captureSource.frames.listen((frame) {
        if (!mounted || !_testingMic) return;
        final rms = PcmEnergy.dcRemovedRmsInt16(frame);
        final db = PcmEnergy.dbfsFromRms(rms);
        setState(() => _micTestDbfs = db);
      });
      final report = await _captureSource.start(sampleRate: 16000);
      if (!mounted) {
        await _captureSource.stop();
        return;
      }
      setState(() {
        _micTestRouted = report.routedDeviceName;
      });
      _micTestTimer?.cancel();
      _micTestTimer = Timer(const Duration(seconds: 4), () {
        unawaited(_stopMicTest());
      });
    } catch (e) {
      await _stopMicTest(updateUi: false);
      if (!mounted) return;
      setState(() {
        _testingMic = false;
        _micTestError = 'Falha no teste de captação: $e';
      });
    }
  }

  Future<void> _stopMicTest({bool updateUi = true}) async {
    _micTestTimer?.cancel();
    _micTestTimer = null;
    final sub = _micTestSub;
    _micTestSub = null;
    try {
      await _captureSource.stop();
    } catch (_) {}
    if (sub != null) {
      unawaited(sub.cancel().catchError((_) {}));
    }
    if (updateUi && mounted) {
      setState(() => _testingMic = false);
    } else {
      _testingMic = false;
    }
  }

  Future<void> _selectProfile(VoiceProfile profile) async {
    HapticFeedback.selectionClick();
    await widget.voiceService.setProfile(profile);
    widget.onChanged?.call();
    if (!mounted) return;
    setState(() {});
    unawaited(widget.voiceService.preview().catchError((_) {}));
  }

  Future<void> _selectWakeWord(WakeWordProfile wakeProfile) async {
    HapticFeedback.selectionClick();
    await widget.voiceService.setWakeWordProfile(wakeProfile);
    UltronTheme.setPersona(AssistantPersona.forWakeProfile(wakeProfile));
    widget.onChanged?.call();
    if (!mounted) return;
    setState(() {});
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text(
          'Personalidade alterada para "${wakeProfile.label}" (tema, núcleo e voz atualizados).',
          style: const TextStyle(fontSize: 11),
        ),
        duration: const Duration(seconds: 2),
      ),
    );
  }

  Future<void> _selectVoice(TtsVoiceOption option) async {
    HapticFeedback.selectionClick();
    if (widget.voiceService.isFishAudioActive) {
      final disabledCfg =
          widget.voiceService.fishConfig.copyWith(enabled: false);
      await widget.voiceService.setFishConfig(disabledCfg);
      _fishEnabled = false;
    }
    await widget.voiceService.setPreferredVoice(option);
    widget.onChanged?.call();
    if (!mounted) return;
    setState(() {});
    unawaited(widget.voiceService.preview().catchError((_) {}));
  }

  Map<String, String> _collectPersonaRefIds() => <String, String>{
        WakeWordProfile.ultron.id: _fishRefUltronCtrl.text.trim(),
        WakeWordProfile.jarvis.id: _fishRefJarvisCtrl.text.trim(),
        WakeWordProfile.visao.id: _fishRefVisaoCtrl.text.trim(),
      };

  Future<void> _saveAndTestFish({bool? forceEnabled}) async {
    final apiKey = _fishKeyCtrl.text.trim();
    final personaRefs = _collectPersonaRefIds();
    final activeProfileId = widget.voiceService.wakeWordProfile.id;
    final ultronId = personaRefs[WakeWordProfile.ultron.id] ?? '';
    final activeRefId = (personaRefs[activeProfileId] ?? '').isNotEmpty
        ? personaRefs[activeProfileId]!
        : ultronId;
    final nextEnabled = forceEnabled ?? true;

    if (nextEnabled && (apiKey.isEmpty || activeRefId.isEmpty)) {
      setState(() {
        _fishFeedback =
            'Informe a API Key e o Reference ID da voz de ${widget.voiceService.wakeWordProfile.label} (ou o padrão U.L.T.R.O.N.) no Fish Studio.';
        _fishFeedbackIsError = true;
      });
      return;
    }

    HapticFeedback.selectionClick();
    setState(() {
      _fishSaving = true;
      _fishFeedback = null;
    });

    try {
      final next = FishAudioConfig(
        enabled: nextEnabled,
        apiKey: apiKey,
        referenceId: ultronId.isNotEmpty ? ultronId : activeRefId,
        personaReferenceIds: personaRefs,
        language: _fishLanguage,
        model: _fishModel,
      );
      await widget.voiceService.setFishConfig(next);
      _fishEnabled = nextEnabled;
      widget.onChanged?.call();

      if (nextEnabled) {
        await widget.voiceService.preview();
        final err = widget.voiceService.lastFishError;
        if (!mounted) return;
        setState(() {
          _fishSaving = false;
          if (err != null && err.isNotEmpty) {
            _fishFeedback = 'Salvo, mas a API falhou e usou voz offline: $err';
            _fishFeedbackIsError = true;
          } else {
            _fishFeedback =
                'Fish Audio ativo para ${widget.voiceService.wakeWordProfile.label} ($_fishLanguage • $_fishModel).';
            _fishFeedbackIsError = false;
          }
        });
      } else {
        if (!mounted) return;
        setState(() {
          _fishSaving = false;
          _fishFeedback = 'Fish Audio desativado; usando voz do aparelho.';
          _fishFeedbackIsError = false;
        });
      }
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _fishSaving = false;
        _fishFeedback = 'Erro ao salvar Fish Audio: $e';
        _fishFeedbackIsError = true;
      });
    }
  }

  Widget _fishPersonaRefField({
    required Key? fieldKey,
    required TextEditingController controller,
    required WakeWordProfile profile,
    required Color accent,
    required bool isCurrentPersona,
  }) {
    return Padding(
      padding: const EdgeInsets.only(bottom: 7),
      child: TextField(
        key: fieldKey,
        controller: controller,
        style: const TextStyle(color: Color(0xFFEEEEEE), fontSize: 11.5),
        decoration: InputDecoration(
          labelText: isCurrentPersona
              ? 'ID Fish Studio — ${profile.label} (ATIVO)'
              : 'ID Fish Studio — ${profile.label}',
          hintText: 'Ex.: 933563129e564b19a115bedd57b7406a',
          labelStyle: TextStyle(
            color: isCurrentPersona ? accent : _rose,
            fontSize: 10.5,
            fontWeight: isCurrentPersona ? FontWeight.bold : FontWeight.normal,
          ),
          hintStyle: const TextStyle(
            color: Color(0xFF686872),
            fontSize: 10.5,
          ),
          isDense: true,
          filled: true,
          fillColor: const Color(0xFF111114),
          enabledBorder: OutlineInputBorder(
            borderRadius: BorderRadius.circular(8),
            borderSide: BorderSide(
              color: isCurrentPersona ? accent.withValues(alpha: 0.6) : _border,
            ),
          ),
          focusedBorder: OutlineInputBorder(
            borderRadius: BorderRadius.circular(8),
            borderSide: BorderSide(color: accent, width: 1.4),
          ),
          border: OutlineInputBorder(
            borderRadius: BorderRadius.circular(8),
            borderSide: const BorderSide(color: _border),
          ),
        ),
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final accent = UltronTheme.accentOf(context);
    final onAccent = UltronTheme.onAccentFor(accent);
    final activeVoice = widget.voiceService.activeVoiceLabel;
    final currentProfile = widget.voiceService.profile;
    final currentWakeWord = widget.voiceService.wakeWordProfile;
    final fishActive = widget.voiceService.isFishAudioActive;

    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 12, 16, 16),
      child: ListView(
        controller: widget.scrollController,
        children: [
          Row(
            children: [
              const Icon(
                Icons.record_voice_over_outlined,
                color: Color(0xFFEEEEEE),
                size: 18,
              ),
              const SizedBox(width: 8),
              Expanded(
                child: Text(
                  'Voz de ${AssistantPersona.forWakeProfile(widget.voiceService.wakeWordProfile).displayName}',
                  style: const TextStyle(
                    color: Color(0xFFEEEEEE),
                    fontSize: 15,
                    fontWeight: FontWeight.w600,
                  ),
                ),
              ),
              IconButton(
                tooltip: 'Recarregar vozes',
                onPressed: _loadVoices,
                icon: const Icon(Icons.refresh, color: _rose, size: 18),
              ),
            ],
          ),
          Container(
            padding: const EdgeInsets.all(10),
            decoration: BoxDecoration(
              color: const Color(0xFF18181D),
              borderRadius: BorderRadius.circular(10),
              border: Border.all(color: _border),
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  'Voz ativa: $activeVoice',
                  style: const TextStyle(
                    color: Color(0xFFEEEEEE),
                    fontSize: 11,
                    fontWeight: FontWeight.w600,
                  ),
                ),
                const SizedBox(height: 2),
                Text(
                  fishActive
                      ? 'Reference ID (${currentWakeWord.label}): ${widget.voiceService.fishConfig.shortReferenceIdFor(currentWakeWord.id)} (fallback: ${widget.voiceService.activeVoiceName ?? "Android"})'
                      : 'Timbre: ${currentProfile.label} (Tom ${currentProfile.pitch} • Velocidade ${currentProfile.rate})',
                  style: const TextStyle(color: _rose, fontSize: 10),
                ),
                const SizedBox(height: 2),
                Text(
                  'Wake-Word ativa: "${currentWakeWord.label}"',
                  style: const TextStyle(color: Color(0xFF9A9AA3), fontSize: 10),
                ),
              ],
            ),
          ),
          const SizedBox(height: 12),
          _buildMicrophoneSelectorSection(accent, onAccent),
          if (widget.unlockedProfiles.length > 1) ...[
            const SizedBox(height: 12),
            const Text(
              'PALAVRA DE ATIVAÇÃO (WAKE-WORD KWS)',
              style: TextStyle(
                color: _rose,
                fontSize: 10,
                fontWeight: FontWeight.bold,
                letterSpacing: 0.9,
              ),
            ),
            const SizedBox(height: 6),
            Row(
              children: [
                for (final wp in widget.unlockedProfiles)
                  Expanded(
                    child: Padding(
                      padding: const EdgeInsets.only(right: 6),
                      child: OutlinedButton(
                        key: ValueKey('wake_word_profile_${wp.id}'),
                        onPressed: () => _selectWakeWord(wp),
                        style: OutlinedButton.styleFrom(
                          backgroundColor: currentWakeWord == wp
                              ? accent
                              : const Color(0xFF18181D),
                          foregroundColor:
                              currentWakeWord == wp ? onAccent : _rose,
                          side: BorderSide(
                            color: currentWakeWord == wp ? accent : _border,
                          ),
                          visualDensity: VisualDensity.compact,
                          padding: const EdgeInsets.symmetric(horizontal: 4),
                        ),
                        child: Text(
                          wp.label.toUpperCase(),
                          style: const TextStyle(
                            fontSize: 9.5,
                            fontWeight: FontWeight.bold,
                          ),
                        ),
                      ),
                    ),
                  ),
              ],
            ),
          ],
          const SizedBox(height: 12),
          const Text(
            '1. TIMBRE E RITMO',
            style: TextStyle(
              color: _rose,
              fontSize: 10,
              fontWeight: FontWeight.bold,
              letterSpacing: 0.9,
            ),
          ),
          const SizedBox(height: 6),
          Row(
            children: [
              for (final prof in VoiceProfile.values)
                Expanded(
                  child: Padding(
                    padding: const EdgeInsets.only(right: 6),
                    child: OutlinedButton(
                      onPressed: () => _selectProfile(prof),
                      style: OutlinedButton.styleFrom(
                        backgroundColor: currentProfile == prof
                            ? accent
                            : const Color(0xFF18181D),
                        foregroundColor:
                            currentProfile == prof ? onAccent : _rose,
                        side: BorderSide(
                          color: currentProfile == prof ? accent : _border,
                        ),
                        visualDensity: VisualDensity.compact,
                      ),
                      child: Text(
                        prof.label,
                        style: const TextStyle(
                          fontSize: 10,
                          fontWeight: FontWeight.bold,
                        ),
                      ),
                    ),
                  ),
                ),
            ],
          ),
          const SizedBox(height: 10),
          Row(
            children: [
              Expanded(
                child: FilledButton.icon(
                  onPressed: () => unawaited(
                      widget.voiceService.preview().catchError((_) {})),
                  style: FilledButton.styleFrom(
                    backgroundColor: accent,
                    foregroundColor: onAccent,
                  ),
                  icon: const Icon(Icons.play_arrow, size: 16),
                  label: const Text(
                    'TESTAR VOZ',
                    style: TextStyle(fontSize: 11, fontWeight: FontWeight.bold),
                  ),
                ),
              ),
              const SizedBox(width: 8),
              OutlinedButton.icon(
                onPressed: () =>
                    unawaited(widget.voiceService.stop().catchError((_) {})),
                icon: const Icon(Icons.stop, size: 16, color: _rose),
                label: const Text(
                  'CALAR',
                  style: TextStyle(fontSize: 11, color: _rose),
                ),
              ),
            ],
          ),
          const SizedBox(height: 14),
          _buildFishAudioCard(fishActive),
          const SizedBox(height: 14),
          Text(
            '3. VOZES PORTUGUÊS INSTALADAS (${_voices.length})',
            style: const TextStyle(
              color: _rose,
              fontSize: 10,
              fontWeight: FontWeight.bold,
              letterSpacing: 0.9,
            ),
          ),
          const SizedBox(height: 6),
          if (_loading)
            const Padding(
              padding: EdgeInsets.all(16),
              child: Center(child: CircularProgressIndicator()),
            )
          else if (_status != null)
            Text(
              _status!,
              style: const TextStyle(color: _rose, fontSize: 11),
            )
          else if (_voices.isEmpty)
            const Padding(
              padding: EdgeInsets.symmetric(vertical: 12),
              child: Text(
                'Nenhuma voz pt-BR foi retornada pelo motor TTS do Android. Verifique Configurações do Android → Conversão de texto em voz (Google TTS).',
                style: TextStyle(color: Color(0xFF9A9AA3), fontSize: 11),
              ),
            )
          else ...[
            for (final voice in _voices)
              _buildLocalVoiceTile(voice, fishActive),
            if (_voices.length <= 1)
              const Padding(
                padding: EdgeInsets.only(top: 6),
                child: Text(
                  'Dica: este aparelho só possui 1 voz PT instalada. Para trocar entre mais vozes masculinas/femininas, baixe pacotes em Configurações do Android → Idioma/TTS → Vozes.',
                  style: TextStyle(color: Color(0xFF9A9AA3), fontSize: 10),
                ),
              ),
          ],
        ],
      ),
    );
  }

  Widget _buildFishAudioCard(bool fishActive) {
    final accent = UltronTheme.accentOf(context);
    final onAccent = UltronTheme.onAccentFor(accent);
    final activeWake = widget.voiceService.wakeWordProfile;
    final langCodes =
        FishAudioConfig.supportedLanguages.map((e) => e.code).toList();
    final safeLang = langCodes.contains(_fishLanguage) ? _fishLanguage : 'pt';
    final models = List<String>.from(FishAudioConfig.supportedModels);
    if (!models.contains(_fishModel)) {
      models.insert(0, _fishModel);
    }

    return Material(
      color: const Color(0xFF111114),
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(12),
        side: BorderSide(color: fishActive ? accent : _border),
      ),
      clipBehavior: Clip.antiAlias,
      child: Column(
        children: [
          InkWell(
            key: const ValueKey('fish_audio_header'),
            borderRadius: BorderRadius.circular(12),
            onTap: () => setState(() => _fishExpanded = !_fishExpanded),
            child: Padding(
              padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 10),
              child: Row(
                children: [
                  Icon(
                    Icons.graphic_eq,
                    size: 16,
                    color: fishActive ? accent : _rose,
                  ),
                  const SizedBox(width: 8),
                  const Expanded(
                    child: Text(
                      '2. FISH STUDIO / FISH AUDIO (API)',
                      style: TextStyle(
                        color: _rose,
                        fontSize: 10,
                        fontWeight: FontWeight.bold,
                        letterSpacing: 0.9,
                      ),
                    ),
                  ),
                  Container(
                    padding: const EdgeInsets.symmetric(
                      horizontal: 6,
                      vertical: 2,
                    ),
                    decoration: BoxDecoration(
                      color: fishActive ? accent : const Color(0xFF18181D),
                      borderRadius: BorderRadius.circular(6),
                    ),
                    child: Text(
                      fishActive ? 'ATIVO' : 'API',
                      style: TextStyle(
                        color: fishActive ? onAccent : _rose,
                        fontSize: 9,
                        fontWeight: FontWeight.bold,
                      ),
                    ),
                  ),
                  const SizedBox(width: 6),
                  Icon(
                    _fishExpanded ? Icons.expand_less : Icons.expand_more,
                    size: 18,
                    color: _rose,
                  ),
                ],
              ),
            ),
          ),
          if (_fishExpanded)
            Padding(
              padding: const EdgeInsets.fromLTRB(12, 0, 12, 12),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  const Divider(color: _border, height: 12),
                  SwitchListTile.adaptive(
                    key: const ValueKey('fish_enabled_switch'),
                    dense: true,
                    contentPadding: EdgeInsets.zero,
                    activeThumbColor: accent,
                    title: const Text(
                      'Usar voz do Fish Studio (API)',
                      style: TextStyle(
                        color: Color(0xFFEEEEEE),
                        fontSize: 11,
                        fontWeight: FontWeight.w600,
                      ),
                    ),
                    subtitle: const Text(
                      'Cada personalidade guarda seu próprio Reference ID',
                      style: TextStyle(color: Color(0xFF9A9AA3), fontSize: 10),
                    ),
                    value: _fishEnabled,
                    onChanged: (v) async {
                      setState(() => _fishEnabled = v);
                      if (!v) {
                        await _saveAndTestFish(forceEnabled: false);
                      }
                    },
                  ),
                  const SizedBox(height: 6),
                  TextField(
                    key: const ValueKey('fish_api_key_field'),
                    controller: _fishKeyCtrl,
                    obscureText: _fishObscureKey,
                    style:
                        const TextStyle(color: Color(0xFFEEEEEE), fontSize: 12),
                    decoration: InputDecoration(
                      labelText: 'Fish API Key',
                      hintText: 'Bearer token do Fish Audio',
                      labelStyle: const TextStyle(color: _rose, fontSize: 11),
                      hintStyle: const TextStyle(
                        color: Color(0xFF686872),
                        fontSize: 11,
                      ),
                      isDense: true,
                      filled: true,
                      fillColor: const Color(0xFF111114),
                      border: OutlineInputBorder(
                        borderRadius: BorderRadius.circular(8),
                        borderSide: const BorderSide(color: _border),
                      ),
                      suffixIcon: IconButton(
                        tooltip: _fishObscureKey ? 'Mostrar' : 'Ocultar',
                        icon: Icon(
                          _fishObscureKey
                              ? Icons.visibility
                              : Icons.visibility_off,
                          size: 16,
                          color: _rose,
                        ),
                        onPressed: () => setState(
                          () => _fishObscureKey = !_fishObscureKey,
                        ),
                      ),
                    ),
                  ),
                  const SizedBox(height: 8),
                  _fishPersonaRefField(
                    fieldKey: const ValueKey('fish_reference_id_field'),
                    controller: _fishRefUltronCtrl,
                    profile: WakeWordProfile.ultron,
                    accent: accent,
                    isCurrentPersona: activeWake == WakeWordProfile.ultron,
                  ),
                  if (widget.unlockedProfiles.contains(WakeWordProfile.jarvis))
                    _fishPersonaRefField(
                      fieldKey: const ValueKey('fish_reference_id_jarvis'),
                      controller: _fishRefJarvisCtrl,
                      profile: WakeWordProfile.jarvis,
                      accent: accent,
                      isCurrentPersona: activeWake == WakeWordProfile.jarvis,
                    ),
                  if (widget.unlockedProfiles.contains(WakeWordProfile.visao))
                    _fishPersonaRefField(
                      fieldKey: const ValueKey('fish_reference_id_visao'),
                      controller: _fishRefVisaoCtrl,
                      profile: WakeWordProfile.visao,
                      accent: accent,
                      isCurrentPersona: activeWake == WakeWordProfile.visao,
                    ),
                  const SizedBox(height: 8),
                  Row(
                    children: [
                      Expanded(
                        child: DropdownButtonFormField<String>(
                          key: const ValueKey('fish_language_dropdown'),
                          value: safeLang,
                          dropdownColor: const Color(0xFF111114),
                          style: const TextStyle(
                            color: Color(0xFFEEEEEE),
                            fontSize: 11,
                          ),
                          decoration: InputDecoration(
                            labelText: 'Idioma',
                            labelStyle: const TextStyle(
                              color: _rose,
                              fontSize: 10,
                            ),
                            isDense: true,
                            filled: true,
                            fillColor: const Color(0xFF111114),
                            border: OutlineInputBorder(
                              borderRadius: BorderRadius.circular(8),
                            ),
                          ),
                          items: [
                            for (final lang
                                in FishAudioConfig.supportedLanguages)
                              DropdownMenuItem(
                                value: lang.code,
                                child: Text(lang.label),
                              ),
                          ],
                          onChanged: (val) {
                            if (val != null) {
                              setState(() => _fishLanguage = val);
                            }
                          },
                        ),
                      ),
                      const SizedBox(width: 8),
                      Expanded(
                        child: DropdownButtonFormField<String>(
                          key: const ValueKey('fish_model_dropdown'),
                          value: _fishModel,
                          dropdownColor: const Color(0xFF111114),
                          style: const TextStyle(
                            color: Color(0xFFEEEEEE),
                            fontSize: 11,
                          ),
                          decoration: InputDecoration(
                            labelText: 'Modelo',
                            labelStyle: const TextStyle(
                              color: _rose,
                              fontSize: 10,
                            ),
                            isDense: true,
                            filled: true,
                            fillColor: const Color(0xFF111114),
                            border: OutlineInputBorder(
                              borderRadius: BorderRadius.circular(8),
                            ),
                          ),
                          items: [
                            for (final m in models)
                              DropdownMenuItem(
                                value: m,
                                child: Text(m),
                              ),
                          ],
                          onChanged: (val) {
                            if (val != null) {
                              setState(() => _fishModel = val);
                            }
                          },
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 8),
                  const Text(
                    'No Fish Studio (fish.audio), abra a voz desejada (ex.: Ultron), copie o Reference ID da URL/modelo e gere sua API Key nas configurações da conta.',
                    style: TextStyle(color: Color(0xFF9A9AA3), fontSize: 10),
                  ),
                  if (_fishFeedback != null) ...[
                    const SizedBox(height: 8),
                    Container(
                      padding: const EdgeInsets.all(8),
                      decoration: BoxDecoration(
                        color: _fishFeedbackIsError
                            ? const Color(0xFF18181D)
                            : const Color(0xFF122817),
                        borderRadius: BorderRadius.circular(8),
                        border: Border.all(
                          color: _fishFeedbackIsError
                              ? const Color(0xFFF10D28)
                              : const Color(0xFF22C55E),
                        ),
                      ),
                      child: Text(
                        _fishFeedback!,
                        style: TextStyle(
                          color: _fishFeedbackIsError
                              ? _rose
                              : const Color(0xFF22C55E),
                          fontSize: 10,
                        ),
                      ),
                    ),
                  ],
                  const SizedBox(height: 10),
                  Row(
                    children: [
                      Expanded(
                        child: FilledButton.icon(
                          key: const ValueKey('fish_save_test_button'),
                          onPressed: _fishSaving
                              ? null
                              : () => _saveAndTestFish(forceEnabled: true),
                          style: FilledButton.styleFrom(
                            backgroundColor: accent,
                            foregroundColor: onAccent,
                          ),
                          icon: _fishSaving
                              ? const SizedBox(
                                  width: 14,
                                  height: 14,
                                  child: CircularProgressIndicator(
                                    strokeWidth: 2,
                                    color: Colors.white,
                                  ),
                                )
                              : const Icon(Icons.save, size: 15),
                          label: Text(
                            _fishSaving
                                ? 'TESTANDO...'
                                : 'SALVAR E TESTAR FISH',
                            style: const TextStyle(
                              fontSize: 10.5,
                              fontWeight: FontWeight.bold,
                            ),
                          ),
                        ),
                      ),
                      if (fishActive) ...[
                        const SizedBox(width: 8),
                        OutlinedButton(
                          onPressed: _fishSaving
                              ? null
                              : () => _saveAndTestFish(forceEnabled: false),
                          child: const Text(
                            'DESATIVAR',
                            style: TextStyle(fontSize: 10, color: _rose),
                          ),
                        ),
                      ],
                    ],
                  ),
                ],
              ),
            ),
        ],
      ),
    );
  }

  Widget _buildMicrophoneSelectorSection(Color accent, Color onAccent) {
    final selectedMic = _inputDevices.firstWhere(
      (d) => d.isSelected,
      orElse: () => _inputDevices.first,
    );
    final levelNorm = ((_micTestDbfs + 60.0) / 60.0).clamp(0.0, 1.0);

    return Container(
      key: const Key('mic_selector_section'),
      padding: const EdgeInsets.all(10),
      decoration: BoxDecoration(
        color: const Color(0xFF18181D),
        borderRadius: BorderRadius.circular(10),
        border: Border.all(color: _border),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Icon(Icons.mic_outlined, color: accent, size: 15),
              const SizedBox(width: 6),
              const Expanded(
                child: Text(
                  'MICROFONE DE ENTRADA',
                  style: TextStyle(
                    color: _rose,
                    fontSize: 10,
                    fontWeight: FontWeight.bold,
                    letterSpacing: 0.9,
                  ),
                ),
              ),
              TextButton.icon(
                key: const Key('mic_test_button'),
                onPressed: _toggleMicTest,
                style: TextButton.styleFrom(
                  visualDensity: VisualDensity.compact,
                  padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 2),
                  minimumSize: Size.zero,
                  tapTargetSize: MaterialTapTargetSize.shrinkWrap,
                ),
                icon: Icon(
                  _testingMic ? Icons.stop_rounded : Icons.graphic_eq_rounded,
                  size: 14,
                  color: _testingMic ? accent : _rose,
                ),
                label: Text(
                  _testingMic ? 'Parar' : 'Testar',
                  style: TextStyle(
                    fontSize: 10.5,
                    fontWeight: FontWeight.w600,
                    color: _testingMic ? accent : const Color(0xFFEEEEEE),
                  ),
                ),
              ),
              IconButton(
                key: const Key('mic_refresh_button'),
                tooltip: 'Atualizar microfones conectados',
                visualDensity: VisualDensity.compact,
                padding: EdgeInsets.zero,
                constraints: const BoxConstraints(minWidth: 26, minHeight: 26),
                onPressed: _loadingMics ? null : _loadInputDevices,
                icon: const Icon(Icons.refresh, color: _rose, size: 15),
              ),
            ],
          ),
          const SizedBox(height: 2),
          Text(
            'Ativo: ${selectedMic.name}',
            style: const TextStyle(
              color: Color(0xFFEEEEEE),
              fontSize: 11,
              fontWeight: FontWeight.w600,
            ),
          ),
          const SizedBox(height: 2),
          const Text(
            'De fone? Escolha "Microfone do Celular" ou o microfone do seu fone.',
            style: TextStyle(color: Color(0xFF9A9AA3), fontSize: 10),
          ),
          if (!_hasBtPerm) ...[
            const SizedBox(height: 6),
            OutlinedButton.icon(
              onPressed: () async {
                final granted = await _audioInput.requestBluetoothPermission();
                if (!mounted) return;
                setState(() => _hasBtPerm = granted);
                if (granted) {
                  await _loadInputDevices();
                }
              },
              icon: Icon(Icons.bluetooth, size: 14, color: accent),
              label: const Text(
                'Permitir áudio Bluetooth (Android 12+)',
                style: TextStyle(fontSize: 10.5),
              ),
            ),
          ],
          const SizedBox(height: 8),
          if (_loadingMics)
            const Padding(
              padding: EdgeInsets.symmetric(vertical: 4),
              child: Text(
                'Atualizando lista de microfones...',
                style: TextStyle(color: Color(0xFF9A9AA3), fontSize: 10.5),
              ),
            )
          else
            Wrap(
              spacing: 6,
              runSpacing: 6,
              children: _inputDevices.map((dev) {
                final icon = dev.isAuto
                    ? Icons.auto_awesome_outlined
                    : dev.isBluetooth
                        ? Icons.bluetooth_audio_rounded
                        : dev.isWiredOrUsb
                            ? Icons.headset_mic_outlined
                            : Icons.smartphone_rounded;
                return ChoiceChip(
                  key: ValueKey('mic_option_${dev.id}_${dev.category}'),
                  avatar: Icon(
                    icon,
                    size: 14,
                    color: dev.isSelected ? onAccent : _rose,
                  ),
                  label: Text(dev.name),
                  selected: dev.isSelected,
                  onSelected: (_) => _selectInputDevice(dev),
                  selectedColor: accent,
                  backgroundColor: const Color(0xFF111114),
                  side: BorderSide(color: dev.isSelected ? accent : _border),
                  labelStyle: TextStyle(
                    color: dev.isSelected ? onAccent : const Color(0xFFEEEEEE),
                    fontSize: 10.5,
                    fontWeight: dev.isSelected ? FontWeight.w700 : FontWeight.w500,
                  ),
                  visualDensity: VisualDensity.compact,
                  materialTapTargetSize: MaterialTapTargetSize.shrinkWrap,
                );
              }).toList(),
            ),
          if (_testingMic || _micTestRouted != null || _micTestError != null) ...[
            const SizedBox(height: 8),
            if (_testingMic) ...[
              ClipRRect(
                borderRadius: BorderRadius.circular(4),
                child: LinearProgressIndicator(
                  value: levelNorm,
                  minHeight: 5,
                  backgroundColor: const Color(0xFF111114),
                  color: levelNorm > 0.35 ? const Color(0xFF22C55E) : accent,
                ),
              ),
              const SizedBox(height: 4),
              Text(
                'Nível: ${_micTestDbfs.toStringAsFixed(1)} dBFS'
                '${_micTestRouted != null && _micTestRouted!.isNotEmpty ? ' · Rota: $_micTestRouted' : ''}',
                style: const TextStyle(color: Color(0xFF9A9AA3), fontSize: 10),
              ),
            ],
            if (!_testingMic &&
                _micTestRouted != null &&
                _micTestRouted!.isNotEmpty)
              Text(
                'Última rota confirmada: $_micTestRouted',
                style: const TextStyle(color: Color(0xFF22C55E), fontSize: 10),
              ),
            if (_micTestError != null)
              Text(
                _micTestError!,
                style: const TextStyle(color: Color(0xFFF10D28), fontSize: 10),
              ),
          ],
        ],
      ),
    );
  }

  Widget _buildLocalVoiceTile(TtsVoiceOption voice, bool fishActive) {
    final accent = UltronTheme.accentOf(context);
    final isSelected =
        !fishActive && voice.name == widget.voiceService.activeVoiceName;
    final isFallback =
        fishActive && voice.name == widget.voiceService.activeVoiceName;

    return Card(
      color: isSelected ? const Color(0xFF18181D) : const Color(0xFF111114),
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(10),
        side: BorderSide(color: isSelected ? accent : _border),
      ),
      child: ListTile(
        dense: true,
        title: Text(
          voice.name,
          style: const TextStyle(
            color: Color(0xFFEEEEEE),
            fontSize: 11,
            fontWeight: FontWeight.w600,
          ),
        ),
        subtitle: Text(
          '${voice.locale} • ${voice.offline ? 'Offline' : 'Rede'}'
          '${voice.quality.isEmpty ? '' : ' • ${voice.quality}'}'
          '${isFallback ? ' • Fallback' : ''}',
          style: const TextStyle(
            color: Color(0xFF9A9AA3),
            fontSize: 10,
          ),
        ),
        trailing: Icon(
          isSelected ? Icons.check_circle : Icons.play_circle_outline,
          color: isSelected ? accent : _rose,
          size: 20,
        ),
        onTap: () => _selectVoice(voice),
      ),
    );
  }
}
