import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../../models/assistant_persona.dart';
import '../../services/ai_provider_service.dart';
import '../../services/audio_vad_buffer.dart';
import '../../services/device_control_service.dart';
import '../../services/speech_text.dart';
import '../../services/spotify_service.dart';
import '../../services/synthesis_protocol_service.dart';
import '../theme/ultron_theme.dart';

class AiSettingsScreen extends StatefulWidget {
  const AiSettingsScreen({super.key, AiProviderStore? store}) : _store = store;

  final AiProviderStore? _store;

  @override
  State<AiSettingsScreen> createState() => _AiSettingsScreenState();
}

class _AiSettingsScreenState extends State<AiSettingsScreen> {
  static const _rose = Color(0xFF9A9AA3);
  static const _emerald = Color(0xFF9A9AA3);
  static const _border = Color(0xFF222228);

  Color get _accent => UltronTheme.accentOf(context);
  Color get _onAccent => UltronTheme.onAccentFor(_accent);

  late final AiProviderStore _store = widget._store ?? AiProviderStore();
  final _deviceService = DeviceControlService();
  final _formKey = GlobalKey<FormState>();
  final _name = TextEditingController();
  final _url = TextEditingController(text: 'https://api.groq.com/openai/v1');
  final _model = TextEditingController(text: 'openai/gpt-oss-120b');
  final _key = TextEditingController();
  final _sttUrl = TextEditingController(text: SttConfig.defaultEndpointUrl);
  final _sttModel = TextEditingController(text: SttConfig.defaultModel);
  final _sttKey = TextEditingController();
  final _spotifyClientId = TextEditingController();
  final _spotifyService = SpotifyService();

  List<AiProviderConfig> _providers = const [];
  List<String> _fetchedModels = const [];
  FreeProviderPreset _selectedPreset = FreeProviderPreset.catalog[1];
  bool _loading = true;
  bool _fetchingModels = false;
  bool _spotifyConnected = false;
  WakeWordProfile _wakeWordProfile = WakeWord.activeProfile;
  List<WakeWordProfile> _unlockedProfiles = const <WakeWordProfile>[
    WakeWordProfile.ultron,
  ];
  bool _floatingOrbRunning = false;
  String? _testingProviderId;

  @override
  void initState() {
    super.initState();
    _reload();
  }

  @override
  void dispose() {
    _name.dispose();
    _url.dispose();
    _model.dispose();
    _key.dispose();
    _sttUrl.dispose();
    _sttModel.dispose();
    _sttKey.dispose();
    _spotifyClientId.dispose();
    super.dispose();
  }

  Future<void> _reload() async {
    final list = await _store.load();
    final stt = await _store.loadSttConfig();
    final spClientId = await _spotifyService.loadClientId();
    final spConnected = await _spotifyService.isConnected();
    final wakeProf = await _deviceService.getWakeWordProfile();
    final synthesisState = await SynthesisProtocolService().load();
    final orbRunning = await _deviceService.isFloatingOrbRunning();
    if (!mounted) return;
    setState(() {
      _providers = list;
      if (stt != null) {
        _sttUrl.text = stt.endpointUrl;
        _sttModel.text = stt.model;
      }
      _spotifyClientId.text = spClientId;
      _spotifyConnected = spConnected;
      _unlockedProfiles = synthesisState.unlockedWakeProfiles;
      _wakeWordProfile = synthesisState.isProfileUnlocked(wakeProf)
          ? wakeProf
          : WakeWordProfile.ultron;
      _floatingOrbRunning = orbRunning;
      _loading = false;
    });
  }

  Future<void> _selectWakeWordProfile(WakeWordProfile profile) async {
    HapticFeedback.selectionClick();
    await _deviceService.setWakeWordProfile(profile);
    final persona = AssistantPersona.forWakeProfile(profile);
    UltronTheme.setPersona(persona);
    unawaited(_deviceService
        .setDynamicIslandAccent(persona.accentColor.toARGB32()));
    if (!mounted) return;
    setState(() => _wakeWordProfile = profile);
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text(
          'Wake-word alterada para "${profile.label}" (sherpa-onnx KWS atualizado sem reiniciar serviço).',
          style: const TextStyle(fontSize: 11),
        ),
        duration: const Duration(seconds: 2),
      ),
    );
  }

  Future<void> _toggleFloatingOrb(bool enable) async {
    HapticFeedback.selectionClick();
    if (enable) {
      final canDraw = await _deviceService.canDrawOverlays();
      if (!canDraw) {
        await _deviceService.requestOverlayPermission();
        if (!mounted) return;
        ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(
            content: Text(
              'Ative a permissão "Aparecer sobre outros apps" para iniciar o Orbe Flutuante.',
              style: TextStyle(fontSize: 11),
            ),
          ),
        );
        return;
      }
    }
    final active = await _deviceService.setFloatingOrb(enable);
    if (!mounted) return;
    setState(() => _floatingOrbRunning = active);
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text(
          active
              ? '🔴 Orbe Flutuante Android ativado (arrastável sobre outros apps).'
              : 'Orbe Flutuante Android desativado.',
          style: const TextStyle(fontSize: 11),
        ),
        duration: const Duration(seconds: 2),
      ),
    );
  }

  Future<void> _connectSpotifyOAuth() async {
    final clientId = _spotifyClientId.text.trim();
    if (clientId.isEmpty) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(
          content: Text(
            'Cole o Client ID do Spotify Developer Dashboard antes de conectar.',
            style: TextStyle(fontSize: 11),
          ),
        ),
      );
      return;
    }
    try {
      final authUri = await _spotifyService.buildAuthorizationUri(
        clientIdOverride: clientId,
      );
      await _deviceService.openUrl(authUri.toString());
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(
          content: Text(
            'Abrindo login OAuth 2.0 PKCE do Spotify no navegador...',
            style: TextStyle(fontSize: 11),
          ),
        ),
      );
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(
            'Falha ao iniciar OAuth Spotify: $e',
            style: const TextStyle(fontSize: 11),
          ),
        ),
      );
    }
  }

  Future<void> _disconnectSpotify() async {
    await _spotifyService.disconnect();
    final connected = await _spotifyService.isConnected();
    if (!mounted) return;
    setState(() => _spotifyConnected = connected);
    ScaffoldMessenger.of(context).showSnackBar(
      const SnackBar(
        content: Text(
          'Spotify desconectado e tokens removidos do cofre seguro.',
          style: TextStyle(fontSize: 11),
        ),
      ),
    );
  }

  Future<void> _saveStt() async {
    final endpoint = _sttUrl.text.trim();
    final modelName = _sttModel.text.trim();
    final parsed = Uri.tryParse(endpoint);
    if (parsed == null ||
        parsed.scheme != 'https' ||
        parsed.host.isEmpty ||
        modelName.isEmpty) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(
          content: Text('Informe endpoint HTTPS e modelo válidos para STT.'),
        ),
      );
      return;
    }
    final existing = await _store.loadSttConfig();
    final dedicatedKey =
        _sttKey.text.trim().isNotEmpty ? _sttKey.text.trim() : (existing?.apiKey ?? '');
    await _store.saveSttConfig(
      SttConfig(endpointUrl: endpoint, model: modelName, apiKey: dedicatedKey),
    );
    _sttKey.clear();
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(
      const SnackBar(content: Text('Configuração STT salva com segurança.')),
    );
  }

  Future<void> _persist(List<AiProviderConfig> next) async {
    final normalized = [
      for (var i = 0; i < next.length; i++) next[i].copyWith(priority: i),
    ];
    await _store.save(normalized);
    if (!mounted) return;
    setState(() => _providers = normalized);
  }

  void _applyFreePreset(FreeProviderPreset preset) {
    HapticFeedback.selectionClick();
    setState(() {
      _selectedPreset = preset;
      _name.text = preset.name;
      _url.text = preset.baseUrl;
      _model.text = preset.defaultModel;
      if (!preset.requiresKey) {
        _key.text = 'free';
      } else if (_key.text.trim() == 'free') {
        _key.clear();
      }
      _fetchedModels = preset.recommendedModels;
    });
  }

  Future<void> _activateZeroKeyFreeNow() async {
    HapticFeedback.mediumImpact();
    final zeroKeyPreset = FreeProviderPreset.catalog.first;
    final existingIdx = _providers.indexWhere(
      (p) => p.baseUrl.toLowerCase().contains('pollinations.ai'),
    );
    List<AiProviderConfig> updated;
    if (existingIdx >= 0) {
      final copy = [..._providers];
      copy[existingIdx] = copy[existingIdx].copyWith(
        enabled: true,
        apiKey: 'free',
      );
      updated = copy;
    } else {
      final added = AiProviderConfig(
        id: 'pollinations_${DateTime.now().microsecondsSinceEpoch}',
        name: zeroKeyPreset.name,
        baseUrl: zeroKeyPreset.baseUrl,
        model: zeroKeyPreset.defaultModel,
        apiKey: 'free',
        enabled: true,
        priority: _providers.length,
      );
      updated = [..._providers, added];
    }
    await _persist(updated);
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(
      const SnackBar(
        content: Text(
          'IA Grátis Sem Chave (Pollinations AI) ativada na fila de failover!',
          style: TextStyle(fontSize: 11),
        ),
        duration: Duration(seconds: 2),
      ),
    );
  }

  Future<void> _openKeyPage(FreeProviderPreset preset) async {
    HapticFeedback.lightImpact();
    try {
      await _deviceService.openUrl(preset.getKeyUrl);
    } catch (_) {
      await Clipboard.setData(ClipboardData(text: preset.getKeyUrl));
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(
            'Link copiado: ${preset.getKeyUrl}',
            style: const TextStyle(fontSize: 11),
          ),
        ),
      );
    }
  }

  Future<void> _fetchModelsFromApi() async {
    final baseUrl = _url.text.trim();
    final apiKey = _key.text.trim();
    final isPollinations = baseUrl.toLowerCase().contains('pollinations.ai');
    if (baseUrl.isEmpty || (!isPollinations && apiKey.isEmpty)) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(
          content: Text(
            'Preencha a URL Base e a Chave da API primeiro para buscar os modelos ao vivo.',
            style: TextStyle(fontSize: 11),
          ),
        ),
      );
      return;
    }
    setState(() => _fetchingModels = true);
    try {
      final temp = AiProviderConfig(
        id: 'temp',
        name: _name.text.trim().isEmpty ? 'Temp' : _name.text.trim(),
        baseUrl: baseUrl,
        model: _model.text.trim(),
        apiKey: apiKey.isEmpty ? 'free' : apiKey,
      );
      final models = await temp.fetchAvailableModels();
      if (!mounted) return;
      setState(() {
        _fetchedModels = models;
        if (models.isNotEmpty && !models.contains(_model.text.trim())) {
          _model.text = models.first;
        }
      });
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(
            '${models.length} modelos ativos carregados do provedor!',
            style: const TextStyle(fontSize: 11),
          ),
          duration: const Duration(seconds: 2),
        ),
      );
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(
            'Erro ao listar modelos: $e',
            style: const TextStyle(fontSize: 11),
          ),
        ),
      );
    } finally {
      if (mounted) setState(() => _fetchingModels = false);
    }
  }

  Future<void> _testProvider(AiProviderConfig provider) async {
    setState(() => _testingProviderId = provider.id);
    try {
      final res = await provider.testConnection();
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text('Conectado ($res)', style: const TextStyle(fontSize: 11)),
          duration: const Duration(seconds: 3),
        ),
      );
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text('❌ Falha: $e', style: const TextStyle(fontSize: 11)),
          duration: const Duration(seconds: 4),
        ),
      );
    } finally {
      if (mounted) setState(() => _testingProviderId = null);
    }
  }

  Future<void> _add() async {
    if (!_formKey.currentState!.validate()) return;
    HapticFeedback.mediumImpact();
    final isKeyless = _url.text.trim().toLowerCase().contains('pollinations.ai');
    final added = AiProviderConfig(
      id: DateTime.now().microsecondsSinceEpoch.toString(),
      name: _name.text.trim(),
      baseUrl: _url.text.trim(),
      model: _model.text.trim(),
      apiKey: isKeyless && _key.text.trim().isEmpty
          ? 'free'
          : _key.text.trim(),
      priority: _providers.length,
    );
    _name.clear();
    _key.clear();
    await _persist([..._providers, added]);
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text(
          'Provedor "${added.name}" salvo na fila de failover!',
          style: const TextStyle(fontSize: 11),
        ),
        duration: const Duration(seconds: 2),
      ),
    );
  }

  InputDecoration _hudInputDecoration(
    String label, {
    String? hint,
    Widget? suffixIcon,
  }) =>
      InputDecoration(
        labelText: label,
        hintText: hint,
        suffixIcon: suffixIcon,
        isDense: true,
        filled: true,
        fillColor: const Color(0xFF18181D),
        labelStyle: const TextStyle(color: Color(0xFF9A9AA3), fontSize: 11),
        hintStyle: const TextStyle(color: Color(0xFF686872), fontSize: 11),
        enabledBorder: OutlineInputBorder(
          borderRadius: BorderRadius.circular(10),
          borderSide: const BorderSide(color: _border),
        ),
        focusedBorder: OutlineInputBorder(
          borderRadius: BorderRadius.circular(10),
          borderSide: BorderSide(color: _accent),
        ),
        errorBorder: OutlineInputBorder(
          borderRadius: BorderRadius.circular(10),
          borderSide: const BorderSide(color: Color(0xFF9A9AA3)),
        ),
        focusedErrorBorder: OutlineInputBorder(
          borderRadius: BorderRadius.circular(10),
          borderSide: const BorderSide(color: Color(0xFF9A9AA3)),
        ),
      );

  @override
  Widget build(BuildContext context) {
    final activeModels = _fetchedModels.isNotEmpty
        ? _fetchedModels
        : _selectedPreset.recommendedModels;

    return Scaffold(
      backgroundColor: const Color(0xFF080808),
      appBar: AppBar(
        backgroundColor: const Color(0xFF080808),
        foregroundColor: const Color(0xFFEEEEEE),
        elevation: 0,
        title: const Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(
              'Provedores de IA e áudio',
              style: TextStyle(
                color: Color(0xFFEEEEEE),
                fontSize: 15,
                fontWeight: FontWeight.w600,
              ),
            ),
            Text(
              'Failover multi-provedor, STT e diagnóstico acústico',
              style: TextStyle(
                color: Color(0xFF9A9AA3),
                fontSize: 11,
              ),
            ),
          ],
        ),
      ),
      body: _loading
          ? Center(child: CircularProgressIndicator(color: _accent))
          : ListView(
              padding: const EdgeInsets.all(14),
              children: [
                // 1. Instant Zero-Key Hero Banner
                Container(
                  padding: const EdgeInsets.all(14),
                  decoration: BoxDecoration(
                    color: const Color(0xFF111114),
                    borderRadius: BorderRadius.circular(14),
                    border: Border.all(color: const Color(0xFF222228)),
                  ),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Row(
                        children: [
                          Container(
                            padding: const EdgeInsets.symmetric(
                              horizontal: 7,
                              vertical: 3,
                            ),
                            decoration: BoxDecoration(
                              color: _emerald.withValues(alpha: 0.18),
                              borderRadius: BorderRadius.circular(6),
                              border: Border.all(
                                color: _emerald.withValues(alpha: 0.6),
                              ),
                            ),
                            child: const Text(
                              'DE GRAÇA SEMPRE',
                              style: TextStyle(
                                color: _emerald,
                                fontSize: 9,
                                fontWeight: FontWeight.bold,
                                letterSpacing: 0.8,
                              ),
                            ),
                          ),
                          const SizedBox(width: 8),
                          const Expanded(
                            child: Text(
                              'IA Instantânea Sem Cadastro ou Free Tiers',
                              style: TextStyle(
                                color: _rose,
                                fontSize: 11,
                                fontWeight: FontWeight.bold,
                              ),
                            ),
                          ),
                        ],
                      ),
                      const SizedBox(height: 6),
                      const Text(
                        'O U.L.T.R.O.N. Mobile já vem com o Pollinations AI (Zero-Key) pré-configurado para responder de graça sem precisar de chave. Para velocidade máxima (2000+ tok/s), adicione chaves gratuitas da Groq, Gemini, OpenRouter (:free) ou Cerebras abaixo!',
                        style: TextStyle(
                          color: Color(0xFFEEEEEE),
                          fontSize: 10,
                          height: 1.35,
                        ),
                      ),
                      const SizedBox(height: 10),
                      SizedBox(
                        width: double.infinity,
                        child: FilledButton.icon(
                          style: FilledButton.styleFrom(
                            backgroundColor: const Color(0xFF18181D),
                            foregroundColor: _rose,
                            side: const BorderSide(color: _border),
                            padding: const EdgeInsets.symmetric(vertical: 9),
                            shape: RoundedRectangleBorder(
                              borderRadius: BorderRadius.circular(10),
                            ),
                          ),
                          onPressed: _activateZeroKeyFreeNow,
                          icon: Icon(Icons.bolt, size: 16, color: _accent),
                          label: const Text(
                            'ATIVAR IA GRÁTIS SEM CHAVE AGORA (POLLINATIONS)',
                            style: TextStyle(
                              fontSize: 10,
                              fontWeight: FontWeight.bold,
                              letterSpacing: 0.6,
                            ),
                          ),
                        ),
                      ),
                    ],
                  ),
                ),
                const SizedBox(height: 14),

                // 2. Interactive Catalog of 9 Free Providers
                Row(
                  mainAxisAlignment: MainAxisAlignment.spaceBetween,
                  children: [
                    Text(
                      'CATÁLOGO DE PROVEDORES 100% GRATUITOS (9 OPÇÕES)',
                      style: TextStyle(
                        color: _accent,
                        fontSize: 10,
                        fontWeight: FontWeight.bold,
                        letterSpacing: 1.0,
                      ),
                    ),
                    const Text(
                      'Deslize ↔',
                      style: TextStyle(color: Color(0xFF686872), fontSize: 9),
                    ),
                  ],
                ),
                const SizedBox(height: 8),
                SizedBox(
                  height: 156,
                  child: ListView.separated(
                    scrollDirection: Axis.horizontal,
                    itemCount: FreeProviderPreset.catalog.length,
                    separatorBuilder: (_, __) => const SizedBox(width: 10),
                    itemBuilder: (context, index) {
                      final preset = FreeProviderPreset.catalog[index];
                      final isSelected = _selectedPreset.id == preset.id;
                      return GestureDetector(
                        onTap: () => _applyFreePreset(preset),
                        child: Container(
                          width: 245,
                          padding: const EdgeInsets.all(11),
                          decoration: BoxDecoration(
                            color: isSelected
                                ? const Color(0xFF18181D)
                                : const Color(0xFF080808),
                            borderRadius: BorderRadius.circular(13),
                            border: Border.all(
                              color: isSelected ? _accent : _border,
                              width: isSelected ? 1.4 : 1.0,
                            ),
                          ),
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Row(
                                mainAxisAlignment:
                                    MainAxisAlignment.spaceBetween,
                                children: [
                                  Container(
                                    padding: const EdgeInsets.symmetric(
                                      horizontal: 6,
                                      vertical: 2,
                                    ),
                                    decoration: BoxDecoration(
                                      color: preset.requiresKey
                                          ? const Color(0xFF18181D)
                                          : _emerald.withValues(alpha: 0.18),
                                      borderRadius: BorderRadius.circular(5),
                                      border: Border.all(
                                        color: preset.requiresKey
                                            ? _accent.withValues(alpha: 0.45)
                                            : _emerald,
                                      ),
                                    ),
                                    child: Text(
                                      preset.badge,
                                      style: TextStyle(
                                        color: preset.requiresKey
                                            ? _rose
                                            : _emerald,
                                        fontSize: 8,
                                        fontWeight: FontWeight.bold,
                                      ),
                                    ),
                                  ),
                                  if (isSelected)
                                    Icon(
                                      Icons.check_circle,
                                      size: 14,
                                      color: _accent,
                                    ),
                                ],
                              ),
                              const SizedBox(height: 6),
                              Text(
                                preset.name,
                                style: const TextStyle(
                                  color: Color(0xFFEEEEEE),
                                  fontSize: 12,
                                  fontWeight: FontWeight.bold,
                                ),
                                maxLines: 1,
                                overflow: TextOverflow.ellipsis,
                              ),
                              const SizedBox(height: 3),
                              Expanded(
                                child: Text(
                                  preset.description,
                                  style: const TextStyle(
                                    color: Color(0xFF9A9AA3),
                                    fontSize: 9.5,
                                    height: 1.25,
                                  ),
                                  maxLines: 3,
                                  overflow: TextOverflow.ellipsis,
                                ),
                              ),
                              const SizedBox(height: 6),
                              Row(
                                children: [
                                  Expanded(
                                    child: InkWell(
                                      onTap: () => _applyFreePreset(preset),
                                      borderRadius: BorderRadius.circular(6),
                                      child: Container(
                                        padding: const EdgeInsets.symmetric(
                                          vertical: 5,
                                        ),
                                        alignment: Alignment.center,
                                          decoration: BoxDecoration(
                                            color: const Color(0xFF18181D),
                                            borderRadius:
                                                BorderRadius.circular(6),
                                            border: Border.all(
                                              color: _accent.withValues(
                                                alpha: 0.5,
                                              ),
                                            ),
                                          ),
                                        child: const Text(
                                          'USAR PRESET',
                                          style: TextStyle(
                                            color: _rose,
                                            fontSize: 9,
                                            fontWeight: FontWeight.bold,
                                          ),
                                        ),
                                      ),
                                    ),
                                  ),
                                  if (preset.requiresKey) ...[
                                    const SizedBox(width: 6),
                                    InkWell(
                                      onTap: () => _openKeyPage(preset),
                                      borderRadius: BorderRadius.circular(6),
                                      child: Container(
                                        padding: const EdgeInsets.symmetric(
                                          horizontal: 8,
                                          vertical: 5,
                                        ),
                                        decoration: BoxDecoration(
                                          color: const Color(0xFF18181D),
                                          borderRadius:
                                              BorderRadius.circular(6),
                                          border: Border.all(color: _border),
                                        ),
                                        child: const Row(
                                          children: [
                                            Icon(
                                              Icons.key,
                                              size: 10,
                                              color: _emerald,
                                            ),
                                            SizedBox(width: 3),
                                            Text(
                                              'CHAVE GRÁTIS',
                                              style: TextStyle(
                                                color: _emerald,
                                                fontSize: 8.5,
                                                fontWeight: FontWeight.bold,
                                              ),
                                            ),
                                          ],
                                        ),
                                      ),
                                    ),
                                  ],
                                ],
                              ),
                            ],
                          ),
                        ),
                      );
                    },
                  ),
                ),
                const SizedBox(height: 14),

                // 3. Active Providers Queue (Failover Order)
                Row(
                  mainAxisAlignment: MainAxisAlignment.spaceBetween,
                  children: [
                    Text(
                      'FILA DE FAILOVER ATIVA (${_providers.length})',
                      style: TextStyle(
                        color: _accent,
                        fontSize: 10,
                        fontWeight: FontWeight.bold,
                        letterSpacing: 1.0,
                      ),
                    ),
                    const Text(
                      'Ordem de prioridade ↓',
                      style: TextStyle(color: Color(0xFF686872), fontSize: 9),
                    ),
                  ],
                ),
                const SizedBox(height: 6),
                for (var i = 0; i < _providers.length; i++)
                  Container(
                    key: ValueKey(_providers[i].id),
                    margin: const EdgeInsets.only(bottom: 8),
                    padding: const EdgeInsets.all(11),
                    decoration: BoxDecoration(
                      color: const Color(0xFF080808),
                      borderRadius: BorderRadius.circular(12),
                      border: Border.all(
                        color: _providers[i].enabled
                            ? _accent.withValues(alpha: 0.45)
                            : _border,
                      ),
                    ),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Row(
                          children: [
                            Container(
                              padding: const EdgeInsets.symmetric(
                                horizontal: 6,
                                vertical: 2,
                              ),
                              decoration: BoxDecoration(
                                color: const Color(0xFF18181D),
                                borderRadius: BorderRadius.circular(4),
                              ),
                              child: Text(
                                i == 0 ? '#1 PRIMÁRIO' : '#${i + 1} BACKUP',
                                style: TextStyle(
                                  color: _accent,
                                  fontSize: 8.5,
                                  fontWeight: FontWeight.bold,
                                ),
                              ),
                            ),
                            const SizedBox(width: 6),
                            Container(
                              padding: const EdgeInsets.symmetric(
                                horizontal: 6,
                                vertical: 2,
                              ),
                              decoration: BoxDecoration(
                                color: _providers[i].isKeylessProvider
                                    ? _emerald.withValues(alpha: 0.15)
                                    : const Color(0xFF18181D),
                                borderRadius: BorderRadius.circular(4),
                              ),
                              child: Text(
                                _providers[i].isKeylessProvider
                                    ? 'SEM CHAVE (GRÁTIS)'
                                    : 'CHAVE AES-GCM',
                                style: TextStyle(
                                  color: _providers[i].isKeylessProvider
                                      ? _emerald
                                      : const Color(0xFF9A9AA3),
                                  fontSize: 8,
                                  fontWeight: FontWeight.bold,
                                ),
                              ),
                            ),
                            const SizedBox(width: 8),
                            Expanded(
                              child: Text(
                                _providers[i].name,
                                style: const TextStyle(
                                  color: Color(0xFFEEEEEE),
                                  fontSize: 12,
                                  fontWeight: FontWeight.bold,
                                ),
                                overflow: TextOverflow.ellipsis,
                              ),
                            ),
                            Switch(
                              value: _providers[i].enabled,
                              activeThumbColor: _accent,
                              onChanged: (v) {
                                final copy = [..._providers];
                                copy[i] = copy[i].copyWith(enabled: v);
                                _persist(copy);
                              },
                            ),
                          ],
                        ),
                        const SizedBox(height: 4),
                        Row(
                          children: [
                            const Icon(
                              Icons.memory,
                              size: 12,
                              color: _rose,
                            ),
                            const SizedBox(width: 4),
                            Expanded(
                              child: Text(
                                '${_providers[i].model}  •  ${_providers[i].baseUrl}',
                                style: const TextStyle(
                                  color: Color(0xFF9A9AA3),
                                  fontSize: 10,
                                ),
                                overflow: TextOverflow.ellipsis,
                              ),
                            ),
                          ],
                        ),
                        const SizedBox(height: 6),
                        Row(
                          mainAxisAlignment: MainAxisAlignment.end,
                          children: [
                            InkWell(
                              onTap: _testingProviderId == _providers[i].id
                                  ? null
                                  : () => _testProvider(_providers[i]),
                              borderRadius: BorderRadius.circular(6),
                              child: Container(
                                padding: const EdgeInsets.symmetric(
                                  horizontal: 8,
                                  vertical: 4,
                                ),
                                decoration: BoxDecoration(
                                  color: const Color(0xFF18181D),
                                  borderRadius: BorderRadius.circular(6),
                                  border: Border.all(color: _border),
                                ),
                                child: Row(
                                  mainAxisSize: MainAxisSize.min,
                                  children: [
                                    if (_testingProviderId == _providers[i].id)
                                      SizedBox(
                                        width: 10,
                                        height: 10,
                                        child: CircularProgressIndicator(
                                          strokeWidth: 2,
                                          color: _accent,
                                        ),
                                      )
                                    else
                                      Icon(
                                        Icons.bolt,
                                        size: 12,
                                        color: _accent,
                                      ),
                                    const SizedBox(width: 4),
                                    const Text(
                                      'TESTAR CONEXÃO',
                                      style: TextStyle(
                                        color: _rose,
                                        fontSize: 9,
                                        fontWeight: FontWeight.bold,
                                      ),
                                    ),
                                  ],
                                ),
                              ),
                            ),
                            const Spacer(),
                            IconButton(
                              visualDensity: VisualDensity.compact,
                              icon: const Icon(
                                Icons.arrow_upward,
                                size: 15,
                                color: Color(0xFF9A9AA3),
                              ),
                              onPressed: i == 0
                                  ? null
                                  : () {
                                      final copy = [..._providers];
                                      final item = copy.removeAt(i);
                                      copy.insert(i - 1, item);
                                      _persist(copy);
                                    },
                            ),
                            IconButton(
                              visualDensity: VisualDensity.compact,
                              icon: const Icon(
                                Icons.arrow_downward,
                                size: 15,
                                color: Color(0xFF9A9AA3),
                              ),
                              onPressed: i == _providers.length - 1
                                  ? null
                                  : () {
                                      final copy = [..._providers];
                                      final item = copy.removeAt(i);
                                      copy.insert(i + 1, item);
                                      _persist(copy);
                                    },
                            ),
                            IconButton(
                              visualDensity: VisualDensity.compact,
                              icon: const Icon(
                                Icons.delete_outline,
                                size: 16,
                                color: Color(0xFF9A9AA3),
                              ),
                              onPressed: () {
                                final copy = [..._providers]..removeAt(i);
                                _persist(copy);
                              },
                            ),
                          ],
                        ),
                      ],
                    ),
                  ),
                const SizedBox(height: 8),

                // 4. Add / Configure Provider Form
                Container(
                  padding: const EdgeInsets.all(14),
                  decoration: BoxDecoration(
                    color: const Color(0xFF080808),
                    borderRadius: BorderRadius.circular(14),
                    border: Border.all(color: _border),
                  ),
                  child: Form(
                    key: _formKey,
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.stretch,
                      children: [
                        Row(
                          mainAxisAlignment: MainAxisAlignment.spaceBetween,
                          children: [
                            Text(
                              'CONFIGURAR / ADICIONAR PROVEDOR',
                              style: TextStyle(
                                color: _accent,
                                fontSize: 11,
                                fontWeight: FontWeight.bold,
                                letterSpacing: 1.1,
                              ),
                            ),
                            if (_selectedPreset.requiresKey)
                              InkWell(
                                onTap: () => _openKeyPage(_selectedPreset),
                                child: const Text(
                                  'Criar chave grátis ↗',
                                  style: TextStyle(
                                    color: _emerald,
                                    fontSize: 10,
                                    fontWeight: FontWeight.bold,
                                  ),
                                ),
                              ),
                          ],
                        ),
                        const SizedBox(height: 12),
                        TextFormField(
                          controller: _name,
                          style: const TextStyle(
                            color: Color(0xFFEEEEEE),
                            fontSize: 12,
                          ),
                          decoration: _hudInputDecoration(
                            'Nome do Provedor',
                            hint: 'Ex: Groq Cloud, OpenRouter Free, Gemini...',
                          ),
                          validator: (v) => (v == null || v.trim().isEmpty)
                              ? 'Obrigatório'
                              : null,
                        ),
                        const SizedBox(height: 10),
                        TextFormField(
                          controller: _url,
                          style: const TextStyle(
                            color: Color(0xFFEEEEEE),
                            fontSize: 12,
                          ),
                          decoration: _hudInputDecoration(
                            'URL Base (HTTPS)',
                            hint: 'https://api.groq.com/openai/v1',
                          ),
                          validator: (v) {
                            final uri = Uri.tryParse(v?.trim() ?? '');
                            if (uri == null ||
                                uri.scheme != 'https' ||
                                uri.host.isEmpty) {
                              return 'Use uma URL https:// válida';
                            }
                            return null;
                          },
                        ),
                        const SizedBox(height: 10),
                        TextFormField(
                          controller: _key,
                          obscureText: true,
                          style: const TextStyle(
                            color: Color(0xFFEEEEEE),
                            fontSize: 12,
                          ),
                          decoration: _hudInputDecoration(
                            'Chave da API (ou "free" para Pollinations Sem Chave)',
                            hint: 'gsk_... / AIza... / sk-or-... / free',
                          ),
                          validator: (v) {
                            final isKeyless = _url.text
                                .trim()
                                .toLowerCase()
                                .contains('pollinations.ai');
                            if (!isKeyless && (v == null || v.trim().isEmpty)) {
                              return 'Informe a chave gratuita (ou escolha Pollinations Zero-Key)';
                            }
                            return null;
                          },
                        ),
                        const SizedBox(height: 10),
                        TextFormField(
                          controller: _model,
                          style: const TextStyle(
                            color: Color(0xFFEEEEEE),
                            fontSize: 12,
                          ),
                          decoration: _hudInputDecoration(
                            'Modelo Ativo',
                            hint: 'openai/gpt-oss-120b',
                            suffixIcon: IconButton(
                              tooltip: 'Buscar modelos ativos da API',
                              onPressed:
                                  _fetchingModels ? null : _fetchModelsFromApi,
                              icon: _fetchingModels
                                  ? SizedBox(
                                      width: 14,
                                      height: 14,
                                      child: CircularProgressIndicator(
                                        strokeWidth: 2,
                                        color: _accent,
                                      ),
                                    )
                                  : Icon(
                                      Icons.sync,
                                      size: 16,
                                      color: _accent,
                                    ),
                            ),
                          ),
                          validator: (v) => (v == null || v.trim().isEmpty)
                              ? 'Obrigatório'
                              : null,
                        ),
                        if (activeModels.isNotEmpty) ...[
                          const SizedBox(height: 10),
                          const Text(
                            'MODELOS GRATUITOS RECOMENDADOS (TOQUE PARA SELECIONAR):',
                            style: TextStyle(
                              color: Color(0xFF9A9AA3),
                              fontSize: 9,
                              fontWeight: FontWeight.bold,
                            ),
                          ),
                          const SizedBox(height: 6),
                          Wrap(
                            spacing: 6,
                            runSpacing: 6,
                            children: activeModels
                                .take(10)
                                .map(
                                  (m) => GestureDetector(
                                    onTap: () {
                                      HapticFeedback.selectionClick();
                                      setState(() => _model.text = m);
                                    },
                                    child: Container(
                                      padding: const EdgeInsets.symmetric(
                                        horizontal: 8,
                                        vertical: 4,
                                      ),
                                      decoration: BoxDecoration(
                                        color: _model.text.trim() == m
                                            ? _accent
                                            : const Color(0xFF18181D),
                                        borderRadius: BorderRadius.circular(6),
                                        border: Border.all(
                                          color: _model.text.trim() == m
                                              ? _accent
                                              : _border,
                                        ),
                                      ),
                                      child: Text(
                                        m,
                                        style: TextStyle(
                                          color: _model.text.trim() == m
                                              ? _onAccent
                                              : _rose,
                                          fontSize: 9.5,
                                          fontWeight: FontWeight.bold,
                                        ),
                                      ),
                                    ),
                                  ),
                                )
                                .toList(),
                          ),
                        ],
                        const SizedBox(height: 14),
                        FilledButton.icon(
                          style: FilledButton.styleFrom(
                            backgroundColor: _accent,
                            foregroundColor: _onAccent,
                            padding: const EdgeInsets.symmetric(vertical: 12),
                            shape: RoundedRectangleBorder(
                              borderRadius: BorderRadius.circular(10),
                            ),
                          ),
                          onPressed: _add,
                          icon: const Icon(Icons.add_circle_outline, size: 16),
                          label: const Text(
                            'SALVAR PROVEDOR GRATUITO NA FILA',
                            style: TextStyle(
                              fontSize: 11,
                              fontWeight: FontWeight.bold,
                              letterSpacing: 0.8,
                            ),
                          ),
                        ),
                      ],
                    ),
                  ),
                ),
                const SizedBox(height: 16),
                Card(
                  color: const Color(0xFF111114),
                  child: Padding(
                    padding: const EdgeInsets.all(14),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.stretch,
                      children: [
                        Text(
                          'ORBE FLUTUANTE',
                          style: TextStyle(
                            color: _accent,
                            fontSize: 11,
                            fontWeight: FontWeight.bold,
                            letterSpacing: 1.0,
                          ),
                        ),
                        if (_unlockedProfiles.length > 1) ...[
                          const SizedBox(height: 6),
                          const Text(
                            'Palavra de ativação do motor offline sherpa-onnx KWS:',
                            style: TextStyle(
                              color: Color(0xFF9A9AA3),
                              fontSize: 10,
                            ),
                          ),
                          const SizedBox(height: 8),
                          Row(
                            children: [
                              for (final wp in _unlockedProfiles)
                                Expanded(
                                  child: Padding(
                                    padding: const EdgeInsets.only(right: 6),
                                    child: OutlinedButton(
                                      key: ValueKey('ai_settings_wake_${wp.id}'),
                                      onPressed: () =>
                                          _selectWakeWordProfile(wp),
                                      style: OutlinedButton.styleFrom(
                                        backgroundColor: _wakeWordProfile == wp
                                            ? _accent
                                            : const Color(0xFF18181D),
                                        foregroundColor: _wakeWordProfile == wp
                                            ? _onAccent
                                            : _rose,
                                        side: BorderSide(
                                          color: _wakeWordProfile == wp
                                              ? _accent
                                              : _border,
                                        ),
                                        visualDensity: VisualDensity.compact,
                                        padding: const EdgeInsets.symmetric(
                                          horizontal: 4,
                                        ),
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
                        const SizedBox(height: 6),
                        SwitchListTile.adaptive(
                          key: const ValueKey('floating_orb_switch'),
                          dense: true,
                          contentPadding: EdgeInsets.zero,
                          activeThumbColor: _accent,
                          title: const Text(
                            'Orbe Flutuante Android (SYSTEM_ALERT_WINDOW)',
                            style: TextStyle(
                              color: Color(0xFFEEEEEE),
                              fontSize: 11,
                              fontWeight: FontWeight.w600,
                            ),
                          ),
                          subtitle: const Text(
                            'Bolha arrastável (ocioso, ouvindo, processando, falando) integrada ao AuthGate',
                            style: TextStyle(
                              color: Color(0xFF9A9AA3),
                              fontSize: 10,
                            ),
                          ),
                          value: _floatingOrbRunning,
                          onChanged: _toggleFloatingOrb,
                        ),
                      ],
                    ),
                  ),
                ),
                const SizedBox(height: 16),
                Card(
                  color: const Color(0xFF111114),
                  child: Padding(
                    padding: const EdgeInsets.all(14),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.stretch,
                      children: [
                        Text(
                          'TRANSCRIÇÃO DE VOZ (STT WHISPER)',
                          style: TextStyle(
                            color: _accent,
                            fontSize: 11,
                            fontWeight: FontWeight.bold,
                            letterSpacing: 1.0,
                          ),
                        ),
                        const SizedBox(height: 10),
                        TextField(
                          controller: _sttUrl,
                          keyboardType: TextInputType.url,
                          decoration: const InputDecoration(
                            labelText: 'Endpoint STT',
                          ),
                        ),
                        const SizedBox(height: 8),
                        TextField(
                          controller: _sttModel,
                          decoration: const InputDecoration(
                            labelText: 'Modelo STT',
                          ),
                        ),
                        const SizedBox(height: 8),
                        TextField(
                          controller: _sttKey,
                          obscureText: true,
                          decoration: const InputDecoration(
                            labelText:
                                'Chave API STT (opcional; reutiliza Groq cadastrado)',
                          ),
                        ),
                        const SizedBox(height: 10),
                        OutlinedButton(
                          onPressed: _saveStt,
                          child: const Text('SALVAR STT'),
                        ),
                      ],
                    ),
                  ),
                ),
                const SizedBox(height: 16),
                _buildAcousticDiagnosticsCard(),
                const SizedBox(height: 16),
                Card(
                  color: const Color(0xFF111114),
                  child: Padding(
                    padding: const EdgeInsets.all(14),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.stretch,
                      children: [
                        Row(
                          mainAxisAlignment: MainAxisAlignment.spaceBetween,
                          children: [
                            Text(
                              'SPOTIFY WEB API (OAUTH 2.0 PKCE)',
                              style: TextStyle(
                                color: _accent,
                                fontSize: 11,
                                fontWeight: FontWeight.bold,
                                letterSpacing: 1.0,
                              ),
                            ),
                            Container(
                              padding: const EdgeInsets.symmetric(
                                horizontal: 7,
                                vertical: 2,
                              ),
                              decoration: BoxDecoration(
                                color: _spotifyConnected
                                    ? const Color(0xFF10381F)
                                    : const Color(0xFF18181D),
                                borderRadius: BorderRadius.circular(6),
                              ),
                              child: Text(
                                _spotifyConnected ? 'CONECTADO' : 'NÃO CONECTADO',
                                style: TextStyle(
                                  color: _spotifyConnected
                                      ? const Color(0xFF22C55E)
                                      : _rose,
                                  fontSize: 9,
                                  fontWeight: FontWeight.bold,
                                ),
                              ),
                            ),
                          ],
                        ),
                        const SizedBox(height: 6),
                        const Text(
                          'Configure seu próprio Client ID do Spotify Developer Dashboard (sem client_secret no APK).',
                          style: TextStyle(
                            color: Color(0xFF9A9AA3),
                            fontSize: 10,
                          ),
                        ),
                        const SizedBox(height: 8),
                        InkWell(
                          onTap: () async {
                            await Clipboard.setData(
                              const ClipboardData(
                                text: SpotifyService.redirectUri,
                              ),
                            );
                            if (!context.mounted) return;
                            ScaffoldMessenger.of(context).showSnackBar(
                              const SnackBar(
                                content: Text(
                                  'Redirect URI copiada: ${SpotifyService.redirectUri}',
                                  style: TextStyle(fontSize: 11),
                                ),
                              ),
                            );
                          },
                          child: Container(
                            padding: const EdgeInsets.symmetric(
                              horizontal: 10,
                              vertical: 8,
                            ),
                            decoration: BoxDecoration(
                              color: const Color(0xFF18181D),
                              borderRadius: BorderRadius.circular(8),
                              border: Border.all(color: _border),
                            ),
                            child: const Row(
                              children: [
                                Icon(Icons.copy, size: 13, color: _rose),
                                SizedBox(width: 8),
                                Expanded(
                                  child: Text(
                                    'Redirect URI: ${SpotifyService.redirectUri} (toque p/ copiar)',
                                    style: TextStyle(
                                      color: Color(0xFFEEEEEE),
                                      fontSize: 10.5,
                                    ),
                                  ),
                                ),
                              ],
                            ),
                          ),
                        ),
                        const SizedBox(height: 10),
                        TextField(
                          controller: _spotifyClientId,
                          style: const TextStyle(
                            color: Color(0xFFEEEEEE),
                            fontSize: 12,
                          ),
                          decoration: _hudInputDecoration(
                            'Spotify Client ID',
                            hint: 'Ex: 4a1b2c3d4e5f6a7b8c9d0e1f2a3b4c5d',
                          ),
                          onSubmitted: (v) =>
                              _spotifyService.saveClientId(v.trim()),
                        ),
                        const SizedBox(height: 10),
                        Row(
                          children: [
                            Expanded(
                              child: FilledButton.icon(
                                style: FilledButton.styleFrom(
                                  backgroundColor: _accent,
                                  foregroundColor: _onAccent,
                                ),
                                onPressed: _connectSpotifyOAuth,
                                icon: const Icon(Icons.music_note, size: 16),
                                label: const Text(
                                  'CONECTAR SPOTIFY',
                                  style: TextStyle(
                                    fontSize: 10.5,
                                    fontWeight: FontWeight.bold,
                                  ),
                                ),
                              ),
                            ),
                            const SizedBox(width: 8),
                            OutlinedButton(
                              onPressed: _disconnectSpotify,
                              child: const Text(
                                'DESCONECTAR',
                                style: TextStyle(fontSize: 10.5),
                              ),
                            ),
                          ],
                        ),
                      ],
                    ),
                  ),
                ),
              ],
            ),
    );
  }

  Widget _buildAcousticDiagnosticsCard() {
    final snap = AcousticDiagnosticsTracker.instance.snapshot();
    final dbNorm = ((snap.ambientNoiseDb + 60.0) / 60.0).clamp(0.0, 1.0);
    final fpPct = (snap.falsePositiveRate * 100).toStringAsFixed(1);
    return Card(
      key: const Key('acoustic_diagnostics_card'),
      color: const Color(0xFF111114),
      child: Padding(
        padding: const EdgeInsets.all(14),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Text(
              'DIAGNÓSTICO ACÚSTICO EM CAMPO (AUDIORECORD / SHERPA-ONNX)',
              style: TextStyle(
                color: _accent,
                fontSize: 11,
                fontWeight: FontWeight.bold,
                letterSpacing: 0.9,
              ),
            ),
            const SizedBox(height: 6),
            const Text(
              'Motor 100% nativo não-Google (AudioRecord + VAD pré-roll 600ms + Groq Whisper / sherpa-onnx KWS).',
              style: TextStyle(color: Color(0xFF9A9AA3), fontSize: 10),
            ),
            const SizedBox(height: 10),
            Row(
              mainAxisAlignment: MainAxisAlignment.spaceBetween,
              children: [
                const Text(
                  'Ruído ambiente (dBFS)',
                  style: TextStyle(color: Colors.white70, fontSize: 11),
                ),
                Text(
                  '${snap.ambientNoiseDb.toStringAsFixed(1)} dB',
                  style: const TextStyle(
                    color: _rose,
                    fontSize: 11,
                    fontFamily: 'monospace',
                    fontWeight: FontWeight.bold,
                  ),
                ),
              ],
            ),
            const SizedBox(height: 4),
            ClipRRect(
              borderRadius: BorderRadius.circular(4),
              child: LinearProgressIndicator(
                value: dbNorm,
                minHeight: 6,
                backgroundColor: const Color(0xFF18181D),
                valueColor: AlwaysStoppedAnimation<Color>(
                  dbNorm > 0.75
                      ? UltronColors.crimson
                      : const Color(0xFF22C55E),
                ),
              ),
            ),
            const SizedBox(height: 10),
            Wrap(
              spacing: 8,
              runSpacing: 6,
              children: [
                _diagMetricPill('PRÉ-ROLL VAD', '${snap.preRollMs} ms'),
                _diagMetricPill(
                  'LATÊNCIA WHISPER',
                  snap.sttSampleCount > 0 ? '${snap.avgSttLatencyMs} ms' : '-- ms',
                ),
                _diagMetricPill(
                  'KWS PT-BR FP',
                  '${snap.kwsFalsePositives}/${snap.kwsTriggers} ($fpPct%)',
                ),
              ],
            ),
            const SizedBox(height: 10),
            Row(
              children: [
                Expanded(
                  child: OutlinedButton(
                    onPressed: () {
                      AcousticDiagnosticsTracker.instance
                          .recordKwsTrigger(falsePositive: true);
                      setState(() {});
                    },
                    child: const Text(
                      'MARCAR FALSO POSITIVO',
                      style: TextStyle(fontSize: 10),
                    ),
                  ),
                ),
                const SizedBox(width: 8),
                OutlinedButton(
                  onPressed: () {
                    AcousticDiagnosticsTracker.instance.reset();
                    setState(() {});
                  },
                  child: const Text('ZERAR', style: TextStyle(fontSize: 10)),
                ),
              ],
            ),
          ],
        ),
      ),
    );
  }

  Widget _diagMetricPill(String label, String value) => Container(
        padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
        decoration: BoxDecoration(
          color: const Color(0xFF111114),
          borderRadius: BorderRadius.circular(6),
          border: Border.all(color: const Color(0xFF222228)),
        ),
        child: Text(
          '$label: $value',
          style: const TextStyle(
            color: Color(0xFFEEEEEE),
            fontSize: 10,
            fontFamily: 'monospace',
          ),
        ),
      );
}
