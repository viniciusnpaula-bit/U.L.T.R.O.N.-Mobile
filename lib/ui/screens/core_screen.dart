import 'dart:async';
import 'dart:convert';
import 'dart:typed_data';
import 'dart:ui';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../../core/security/action_gate.dart';
import '../../core/security/auth_gate.dart';
import '../../core/security/pin_vault.dart';
import '../../models/assistant_persona.dart';
import '../../models/chat_message.dart';
import '../../models/execution_route_info.dart';
import '../../models/tactical_mode.dart';
import '../../services/ai_provider_service.dart';
import '../../services/android_actions_service.dart';
import '../../services/app_update_service.dart';
import '../../services/audio_capture_service.dart';
import '../../services/audio_vad_buffer.dart';
import '../../services/audit_log_service.dart';
import '../../services/briefing_service.dart';
import '../../services/cognicao_service.dart';
import '../../services/conversation_history.dart';
import '../../services/deep_research_service.dart';
import '../../services/desktop_command_listener.dart';
import '../../services/desktop_pairing_service.dart';
import '../../services/device_control_service.dart';
import '../../services/discreet_mode_service.dart';
import '../../services/gemini_live_service.dart';
import '../../services/gesture_config_service.dart';
import '../../services/knowledge_graph_service.dart';
import '../../services/nfc_auth_service.dart';
import '../../services/obsidian_service.dart';
import '../../services/reminder_service.dart';
import '../../services/shizuku_bridge_service.dart';
import '../../services/signal_ledger_service.dart';
import '../../services/skill_bridge_service.dart';
import '../../services/slash_command_parser.dart';
import '../../services/smart_notification_triage_service.dart';
import '../../services/speech_text.dart';
import '../../services/stt_service.dart';
import '../../services/synthesis_protocol_service.dart';
import '../../services/text_normalization.dart';
import '../../services/user_preferences_service.dart';
import '../../services/voice_corrections_service.dart';
import '../../services/voice_pipeline_controller.dart';
import '../../services/voice_service.dart';
import '../../services/voice_shortcuts_service.dart';
import '../../services/workflow_scheduler_service.dart';
import '../models/ultron_section.dart';
import '../sections/automation_section.dart';
import '../sections/desktop_section.dart';
import '../sections/engineering_section.dart';
import '../sections/files_section.dart';
import '../sections/memory_section.dart';
import '../sections/plugins_section.dart';
import '../sections/settings_section.dart';
import '../theme/ultron_theme.dart';
import '../widgets/action_confirmation_dialog.dart';
import '../widgets/core_orb.dart' show CoreOrb, CoreStage, CoreStarfieldBackdrop;
import '../widgets/focus_directional_gestures.dart';
import '../widgets/focus_mode_workspace.dart';
import '../widgets/gesture_config_sheet.dart';
import '../widgets/signal_ledger_panel.dart';
import '../widgets/skill_bridge_panel.dart';
import '../widgets/synthesis_cinematics.dart';
import '../widgets/telemetry_breakdown_sheet.dart';
import '../widgets/ultron_navigation_drawer.dart';
import '../widgets/voice_selector_sheet.dart';
import 'ai_settings_screen.dart';
import 'conversation_history_screen.dart';
import 'desktop_pairing_screen.dart';
import 'memory_settings_screen.dart';
import 'update_screen.dart';

export '../widgets/core_orb.dart' show CoreStage;

enum _ActivePanel { main, device, security, help, providers }

class _FeedEntry {
  const _FeedEntry({
    required this.isUser,
    required this.senderLabel,
    required this.text,
    required this.timestamp,
    this.spokenSummary,
  });

  final bool isUser;
  final String senderLabel;
  final String text;
  final String timestamp;
  final String? spokenSummary;
}

class CoreScreen extends StatefulWidget {
  const CoreScreen({
    super.key,
    required this.gate,
    required this.vault,
    this.voiceService,
    this.captureSource,
    this.sttService,
    this.shaderProgram,
    this.fluidGridProgram,
    this.initialFocusMode = false,
    this.announceOnline = false,
    this.onlineAnnouncement,
  });

  final AuthGate gate;
  final PinVault vault;
  final VoiceService? voiceService;
  final AudioCaptureSource? captureSource;
  final GroqWhisperSttService? sttService;
  final FragmentProgram? shaderProgram;
  final FragmentProgram? fluidGridProgram;
  final bool initialFocusMode;
  final bool announceOnline;
  final String? onlineAnnouncement;

  @override
  State<CoreScreen> createState() => _CoreScreenState();
}

class _CoreScreenState extends State<CoreScreen> with WidgetsBindingObserver {
  static const _crimson = UltronColors.crimson;
  static const _rose = UltronColors.textSecondary;

  Color get _accent => activePersona.accentColor;
  Color get _accentDark => activePersona.accentDark;
  Color get _accentBorder => activePersona.accentBorder;
  Color get _onAccent => UltronTheme.onAccentFor(_accent);
  static const _border = UltronColors.border;

  final GlobalKey<ScaffoldState> _scaffoldKey = GlobalKey<ScaffoldState>();
  final commandController = TextEditingController();
  final quickNoteController = TextEditingController();
  final duressPinController = TextEditingController();
  final pcKillSwitchUrlController = TextEditingController();
  final pcLanSecretController = TextEditingController();
  final messageTargetController = TextEditingController();
  final messageBodyController = TextEditingController();
  final scrollController = ScrollController();
  late final VoiceService voiceService = widget.voiceService ?? VoiceService();
  final updateService = AppUpdateService();
  final providerStore = AiProviderStore();
  late final DeviceControlService deviceService = DeviceControlService(
    authGate: widget.gate,
    desktopPairingProvider: () => desktopPairing,
    onRequestElevation: _elevateSessionTo,
    onProgressSpeak: (text) async {
      try {
        await voiceService.speak(text);
      } catch (_) {}
    },
  );
  late final briefingService = BriefingService(deviceService: deviceService);
  final cognicaoService = const CognicaoService();
  final actionGate = const ActionGate();
  late final AudioCaptureSource _audioCaptureSource =
      widget.captureSource ?? MethodChannelAudioCaptureSource();
  final AudioInputRouterService _audioInputService =
      MethodChannelAudioInputRouterService();
  late final VoicePipelineController voicePipeline;
  late final GeminiLiveService geminiLiveService;
  late final DeepResearchService deepResearchService;
  late final SignalLedgerService signalLedgerService;
  late final SkillBridgeService skillBridgeService;
  late final AndroidActionsService androidActions;
  final desktopPairing = DesktopPairingService();
  late final DesktopCommandListener desktopCommandListener;
  late AppLifecycleState _lifecycleState;

  bool get _isForegroundActive =>
      _lifecycleState == AppLifecycleState.resumed &&
      widget.gate.isAuthenticated;

  CoreStage stage = CoreStage.center;
  _ActivePanel panel = _ActivePanel.main;
  UltronSection activeSection = UltronSection.home;
  bool showHelp = false;
  bool sending = false;
  bool listeningVoice = false;
  bool hasUpdate = false;
  bool isAudioOn = true;
  bool torchOn = false;
  bool nightFocusMode = false;
  bool criticalBatteryAlerted = false;
  bool notificationSentinelEnabled = false;
  bool ecoVadSentinelRunning = false;
  bool dynamicIslandEnabled = false;
  bool _audioDuckingActive = false;
  double speechRms = 0.0;
  String selectedMicLabel = 'Automático (Padrão do Android)';
  VoiceProfile selectedVoiceProfile = VoiceProfile.grave;
  SpeechStyle selectedSpeechStyle = SpeechStyle.direto;
  VadProfile vadProfile = VadProfile.balanced;
  int vadHangoverMs = 850;
  final UserPreferencesService _userPrefs = UserPreferencesService();
  final DiscreetModeService discreetModeService = DiscreetModeService();
  DiscreetModeState discreetState = const DiscreetModeState.initial();
  NotificationTriageConfig triageConfig = const NotificationTriageConfig();
  String _lastResponsePreview = '';

  late bool focusModeEnabled = widget.initialFocusMode;
  int? _focusCardIndex;
  int _shaderShockCounter = 0;
  ExecutionRouteInfo _lastExecutionRoute = const ExecutionRouteInfo.idle();
  late final GestureConfigService _gestureConfigService =
      GestureConfigService(prefs: _userPrefs);
  GestureConfig _gestureConfig = const GestureConfig();
  late final FocusDirectionalGestureStore _directionalGestureStore =
      FocusDirectionalGestureStore(prefs: _userPrefs);
  FocusDirectionalGestureConfig _directionalGestureConfig =
      const FocusDirectionalGestureConfig();
  final KnowledgeGraphService _knowledgeGraphService =
      const KnowledgeGraphService();
  KnowledgeGraphSnapshot _knowledgeGraph = const KnowledgeGraphSnapshot.empty();
  bool _loadingGraph = false;
  String? _focusedNodeQuery;
  final ShizukuBridgeService _shizukuService = ShizukuBridgeService();
  ShizukuAvailability _shizukuAvailability =
      const ShizukuAvailability.unavailable();
  String? _pcTelemetrySummary;
  bool _loadingPhoneTelemetry = false;
  bool _loadingPcTelemetry = false;
  List<CalendarEvent> _focusUpcomingEvents = const [];
  final FocusNode _focusCommandFocusNode = FocusNode();
  late final SynthesisProtocolService _synthesisService =
      SynthesisProtocolService(prefs: _userPrefs);
  SynthesisUnlocksState _unlocksState = const SynthesisUnlocksState();
  bool _showCobaltGlitch = false;
  bool _showJarvisReboot = false;
  bool _showVisionFusionFallback = false;

  AssistantPersona get activePersona =>
      AssistantPersona.forWakeProfile(voiceService.wakeWordProfile);
  DeviceStatus? deviceStatus;
  String activeProviderUsed = 'Failover Pronto';
  SessionTelemetry sessionTelemetry = SessionTelemetry.initial();
  TacticalMode activeTacticalMode = TacticalMode.geral;
  bool pcLanConfigured = false;
  DesktopConnectionStatus desktopConnectionStatus = const DesktopConnectionStatus(
    state: DesktopConnectionState.unpaired,
    detail: 'Nenhum PC conectado no momento.',
  );
  bool _checkingDesktopOnEntry = false;
  bool _pcDisconnectedBannerDismissed = false;
  bool _wasAuthenticated = false;
  final Map<String, Completer<bool>> _pendingIslandConfirmations =
      <String, Completer<bool>>{};
  DateTime? _lastIslandRmsSentAt;
  DateTime? _lastPcDisconnectedToastAt;
  String installedVersion = 'v1.7.1';
  int authFailures = 0;
  bool? hasPinConfigured;
  bool hasDuressPinConfigured = false;
  NfcHardwareStatus nfcStatus = const NfcHardwareStatus(
    available: false,
    enabled: false,
  );
  List<NfcTagEntry> nfcTags = const [];
  int _workflowsRefreshNonce = 0;
  String? _lastShownPipelineError;
  Future<void>? _pendingBgSync;
  List<MobileSkill> mobileSkills = const [];
  List<CapturedNotification> recentMessages = const [];
  VisionAttachment? pendingVisionImage;
  VisionAttachment? lastSessionVisionImage;
  String? lastSessionVisionSummary;

  static List<_FeedEntry> _buildDefaultFeed(AssistantPersona persona) =>
      <_FeedEntry>[
        _FeedEntry(
          isUser: false,
          senderLabel: persona.displayName,
          text: persona.onlineAnnouncement,
          timestamp: 'ONLINE',
        ),
      ];

  late List<_FeedEntry> feed = _buildDefaultFeed(activePersona);

  @override
  void initState() {
    super.initState();
    _lifecycleState =
        WidgetsBinding.instance.lifecycleState ?? AppLifecycleState.resumed;
    WidgetsBinding.instance.addObserver(this);
    androidActions = AndroidActionsService(gate: widget.gate);
    voicePipeline = VoicePipelineController(
      gate: widget.gate,
      capture: _audioCaptureSource,
      stt: widget.sttService ?? GroqWhisperSttService(),
      voiceService: voiceService,
      vadSegmenter: VadSegmenter.adaptive(
        sampleRate: 16000,
        profile: vadProfile,
        silenceHangover: Duration(milliseconds: vadHangoverMs),
      ),
      corrections: VoiceCorrectionsService(),
      shortcuts: VoiceShortcutsService(),
      onConfirmShortcut: _confirmShortcut,
      onExecuteShortcut: _executeShortcut,
      onTranscript: _handleVoiceTranscript,
      onWakeWordConfirmed: () async {
        HapticFeedback.selectionClick();
        await deviceService.playWakeConfirmationSound();
      },
      onSpeechEndDetected: () => unawaited(
        deviceService.playSoundCue('speech_end'),
      ),
      onRmsChanged: (rms) {
        if (!mounted) return;
        setState(() => speechRms = rms);
        _forwardIslandRms(rms);
      },
    )..addListener(_onVoicePipelineChanged);
    voicePipeline.handleLifecycleState(_lifecycleState);
    deepResearchService = DeepResearchService(
      webInfo: deviceService.getWebInfoService(),
      aiFailover: AiFailover(store: providerStore),
      obsidianProvider: () => ObsidianService.openDefaultVault(),
    )..addListener(_onAuxServiceChanged);
    signalLedgerService = SignalLedgerService(
      deepResearch: deepResearchService,
    )..addListener(_onAuxServiceChanged);
    skillBridgeService = SkillBridgeService(deviceService: deviceService);
    geminiLiveService = GeminiLiveService(
      authGate: widget.gate,
      capture: _audioCaptureSource,
      actionGate: actionGate,
      onConfirmTool: _confirmActionSimulation,
      onExecuteActionTag: _executeGeminiLiveActionTag,
      onTranscript: _handleGeminiLiveTranscript,
      onRmsChanged: (rms) {
        if (!mounted) return;
        setState(() => speechRms = rms);
      },
    )..addListener(_onAuxServiceChanged);
    unawaited(voiceService.initialize().catchError((_) {}));
    unawaited(
      ReminderService.instance()
          .then((s) => s.reschedulePendingAlarms())
          .catchError((_) => 0),
    );
    if (widget.announceOnline && _isForegroundActive) {
      final onlinePhrase =
          widget.onlineAnnouncement ?? activePersona.onlineAnnouncement;
      unawaited(
        voiceService.speak(onlinePhrase).catchError((_) {}),
      );
    }
    deviceService.setNativeEventHandlers(
      onFlip: () {
        if (!mounted) return;
        voiceService.stop();
        HapticFeedback.lightImpact();
        ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(
            content: Text(
              'Flip-to-Shush ativado: voz do núcleo silenciada.',
              style: TextStyle(fontSize: 11),
            ),
            duration: Duration(seconds: 2),
          ),
        );
      },
      onWakeWord: _handleWakeWord,
      onSpeechPartial: (partial) {
        if (!mounted || !listeningVoice) return;
        setState(() {
          commandController.text = partial;
          commandController.selection = TextSelection.fromPosition(
            TextPosition(offset: partial.length),
          );
        });
      },
      onSpeechRms: (rms) {
        if (!mounted) return;
        setState(() => speechRms = rms);
      },
      onBackgroundTurn: () => unawaited(_syncPendingBackgroundTurns()),
      onPairingUriReceived: (uri) =>
          unawaited(_handleIncomingPairingUri(uri)),
      onWorkflowTriggered: (_) => unawaited(_consumePendingWorkflows()),
      onWorkflowExecutedNatively: (_, summary) {
        if (!mounted) return;
        setState(() => _workflowsRefreshNonce++);
        _appendFeed(_FeedEntry(
          isUser: false,
          senderLabel: 'Workflow Scheduler',
          text: summary,
          timestamp: _formatTime(DateTime.now()),
        ));
      },
      onSpotifyCallbackReceived: (uri) =>
          unawaited(_handleIncomingSpotifyCallbackUri(uri)),
      onFloatingOrbTapped: (requiresUnlock) =>
          unawaited(_handleFloatingOrbTap(requiresUnlock)),
      onStopSpeakingRequested: () => unawaited(voiceService.stop()),
      onUrgentNotificationDetected: () =>
          unawaited(_consumePendingUrgentNotifications()),
      onTriageConfigChanged: () => unawaited(_loadTriageConfig()),
      onIslandQuickAction: (action) {
        if (!mounted) return;
        if (action == 'undo') {
          unawaited(_runCommand(UltronCommand.undo));
        } else if (action == 'cancel' || action == 'cancel_listen') {
          unawaited(voiceService.stop());
          unawaited(voicePipeline.stopAll());
          setState(() => sending = false);
        } else if (action == 'pause_sentinel') {
          setState(() => ecoVadSentinelRunning = false);
        } else if (action == 'resume_sentinel') {
          setState(() => ecoVadSentinelRunning = true);
        } else if (action == 'quick_note') {
          unawaited(_setFocusMode(true, openCardIndex: 4));
        } else if (action == 'open_telemetry') {
          unawaited(_setFocusMode(true, openCardIndex: 1));
        } else if (action == 'open_shizuku') {
          unawaited(_setFocusMode(true, openCardIndex: 3));
        } else if (action == 'open_vault') {
          unawaited(_launchVaultPlugin());
        }
      },
      onIslandConfirmationResult: (confirmId, approved) {
        final c = _pendingIslandConfirmations.remove(confirmId);
        if (c != null && !c.isCompleted) {
          c.complete(approved);
        }
      },
    );
    voiceService.onSpeakingChanged = _onVoiceSpeakingChanged;
    voiceService.isDiscreetSilentCallback = () async {
      final state = await discreetModeService.refresh();
      if (mounted &&
          (state.effectiveSilent != discreetState.effectiveSilent ||
              state.mode != discreetState.mode ||
              state.currentWifiSsid != discreetState.currentWifiSsid ||
              state.headsetConnected != discreetState.headsetConnected)) {
        setState(() => discreetState = state);
      }
      return state.effectiveSilent;
    };
    voiceService.onDiscreetSuppressed = (cleanText) async {
      await discreetModeService.triggerHaptic('confirmed');
      if (cleanText.isNotEmpty) {
        await discreetModeService.postSilentSummary(
          title: '${activePersona.displayName} (Modo Discreto)',
          body: cleanText,
        );
      }
    };
    unawaited(_refreshDiscreetModeState());
    desktopCommandListener = DesktopCommandListener(
      pairingService: desktopPairing,
      deviceService: deviceService,
      authGate: widget.gate,
      actionGate: actionGate,
      confirmAction: (sim) {
        if (!mounted || !_isForegroundActive) return Future.value(false);
        return _confirmActionSimulation(sim);
      },
      onStatusChanged: _handleDesktopListenerOutcome,
      onUnlocksSyncReceived: _applyRemoteUnlocksSync,
      onCommandHandled: (res) {
        if (!mounted) return;
        final now = DateTime.now();
        final timeStr =
            '${now.hour.toString().padLeft(2, '0')}:${now.minute.toString().padLeft(2, '0')}';
        _appendFeed(_FeedEntry(
          isUser: false,
          senderLabel: 'Desktop → Celular (${res.command})',
          text: res.message,
          timestamp: timeStr,
        ));
      },
    );
    _wasAuthenticated = widget.gate.isAuthenticated;
    widget.gate.addListener(_onAuthGateChanged);
    _syncDesktopListenerState();
    _syncFloatingOrbAuthState();
    _loadInitialState();
    _checkUpdate();
    // v1.2.1: wake word captada com o app fechado/bloqueado fica pendente no nativo.
    WidgetsBinding.instance.addPostFrameCallback((_) {
      _consumePendingWakeWord();
      unawaited(_consumePendingFloatingOrbTap());
      unawaited(_consumePendingTileAction());
      unawaited(_consumePendingPairingUri());
      unawaited(_consumePendingNfcUnlock());
      unawaited(_consumePendingWorkflows());
      unawaited(deviceService.reschedulePendingWorkflowAlarms());
      unawaited(_consumePendingSpotifyCallbackUri());
      unawaited(_loadTriageConfig());
      unawaited(_consumePendingUrgentNotifications());
    });
  }

  void _onVoiceSpeakingChanged(bool speaking) {
    if (!mounted) return;
    if (_lifecycleState != AppLifecycleState.resumed) {
      if (speaking) {
        unawaited(
          deviceService.setBackgroundResponseState(
            active: true,
            phase: 'speaking',
            preview: _lastResponsePreview,
          ),
        );
      } else if (!sending) {
        unawaited(deviceService.setBackgroundResponseState(active: false));
      }
    }
  }

  Future<void> _loadTriageConfig() async {
    try {
      final raw = await deviceService.getSmartNotificationTriageConfig();
      if (raw != null && mounted) {
        setState(() => triageConfig = NotificationTriageConfig.fromMap(raw));
      }
    } catch (_) {}
  }

  Future<void> _updateTriageConfig(NotificationTriageConfig next) async {
    HapticFeedback.selectionClick();
    setState(() => triageConfig = next);
    await deviceService.configureSmartNotificationTriage(next.toChannelMap());
  }

  Future<void> _refreshDiscreetModeState() async {
    await discreetModeService.loadLocalQuietHours(_userPrefs);
    final next = await discreetModeService.refresh();
    if (!mounted) return;
    setState(() => discreetState = next);
  }

  Future<void> _cycleDiscreetMode() async {
    await discreetModeService.triggerHaptic('confirmed');
    final next = await discreetModeService.cycleMode();
    if (!mounted) return;
    setState(() => discreetState = next);
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text(
          'Modo Discreto: ${next.mode.label}'
          '${next.effectiveSilent ? " (TTS silenciado)" : " (voz ativa)"}',
          style: const TextStyle(fontSize: 12),
        ),
        duration: const Duration(seconds: 2),
      ),
    );
  }

  Future<void> _showDiscreetModeSheet() async {
    await _refreshDiscreetModeState();
    if (!mounted) return;
    final ssidController = TextEditingController();
    await showModalBottomSheet<void>(
      context: context,
      backgroundColor: UltronColors.surface,
      isScrollControlled: true,
      shape: const RoundedRectangleBorder(
        borderRadius: BorderRadius.vertical(top: Radius.circular(18)),
      ),
      builder: (ctx) => StatefulBuilder(
        builder: (ctx, setSheetState) {
          final currentSsid = discreetState.currentWifiSsid;
          final canAddCurrent = currentSsid.isNotEmpty &&
              !discreetState.trustedSsids.any(
                (s) => s.toLowerCase() == currentSsid.toLowerCase(),
              );
          return Padding(
            padding: EdgeInsets.fromLTRB(
              18,
              16,
              18,
              MediaQuery.viewInsetsOf(ctx).bottom + 20,
            ),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                const Text(
                  'Modo Público / Discreto',
                  style: TextStyle(
                    color: UltronColors.textPrimary,
                    fontSize: 16,
                    fontWeight: FontWeight.w700,
                  ),
                ),
                const SizedBox(height: 4),
                Text(
                  discreetState.effectiveSilent
                      ? 'Silencioso agora (háptico + resumo na notificação).'
                      : 'Voz ativa (${discreetState.headsetConnected ? "fone conectado" : discreetState.onTrustedWifi ? "Wi-Fi confiável" : "manual"}).',
                  style: const TextStyle(
                    color: UltronColors.textSecondary,
                    fontSize: 12,
                  ),
                ),
                const SizedBox(height: 12),
                Wrap(
                  spacing: 8,
                  runSpacing: 8,
                  children: DiscreetModeSetting.values.map((opt) {
                    final selected = discreetState.mode == opt;
                    return ChoiceChip(
                      label: Text(opt.label),
                      selected: selected,
                      onSelected: (_) async {
                        await discreetModeService.triggerHaptic('confirmed');
                        final updated = await discreetModeService.setMode(opt);
                        if (mounted) setState(() => discreetState = updated);
                        setSheetState(() {});
                      },
                    );
                  }).toList(),
                ),
                const SizedBox(height: 14),
                const Text(
                  'Redes Wi-Fi confiáveis (Auto permite voz em casa)',
                  style: TextStyle(
                    color: UltronColors.textSecondary,
                    fontSize: 12,
                    fontWeight: FontWeight.w600,
                  ),
                ),
                const SizedBox(height: 6),
                if (canAddCurrent)
                  Padding(
                    padding: const EdgeInsets.only(bottom: 8),
                    child: OutlinedButton.icon(
                      onPressed: () async {
                        final updated = await discreetModeService.setTrustedSsids(
                          [...discreetState.trustedSsids, currentSsid],
                        );
                        if (mounted) setState(() => discreetState = updated);
                        setSheetState(() {});
                      },
                      icon: const Icon(Icons.wifi_rounded, size: 16),
                      label: Text('Adicionar rede atual ($currentSsid)'),
                    ),
                  ),
                if (discreetState.trustedSsids.isNotEmpty)
                  Wrap(
                    spacing: 6,
                    runSpacing: 6,
                    children: discreetState.trustedSsids.map((ssid) {
                      return Chip(
                        label: Text(ssid, style: const TextStyle(fontSize: 11)),
                        onDeleted: () async {
                          final nextList = discreetState.trustedSsids
                              .where((s) => s != ssid)
                              .toList();
                          final updated = await discreetModeService
                              .setTrustedSsids(nextList);
                          if (mounted) setState(() => discreetState = updated);
                          setSheetState(() {});
                        },
                      );
                    }).toList(),
                  ),
                const SizedBox(height: 8),
                Row(
                  children: [
                    Expanded(
                      child: TextField(
                        controller: ssidController,
                        style: const TextStyle(
                          color: UltronColors.textPrimary,
                          fontSize: 13,
                        ),
                        decoration: const InputDecoration(
                          isDense: true,
                          hintText: 'Nome do Wi-Fi (SSID)...',
                        ),
                      ),
                    ),
                    const SizedBox(width: 8),
                    ElevatedButton(
                      onPressed: () async {
                        final raw = ssidController.text.trim();
                        if (raw.isEmpty) return;
                        ssidController.clear();
                        final updated = await discreetModeService.setTrustedSsids(
                          [...discreetState.trustedSsids, raw],
                        );
                        if (mounted) setState(() => discreetState = updated);
                        setSheetState(() {});
                      },
                      child: const Text('Salvar'),
                    ),
                  ],
                ),
              ],
            ),
          );
        },
      ),
    );
    ssidController.dispose();
  }

  Future<void> _consumePendingUrgentNotifications() async {
    try {
      final rawEvents = await deviceService.consumePendingUrgentNotifications();
      if (rawEvents.isEmpty) return;
      ObsidianService? obsidian;
      var savedAny = false;
      for (final raw in rawEvents) {
        final event = UrgentNotificationEvent.fromMap(raw);
        if (event.saveToObsidian) {
          try {
            obsidian ??= await ObsidianService.openDefaultVault();
            await SmartNotificationTriageService.appendUrgentEventToObsidian(
              event,
              obsidian: obsidian,
            );
            savedAny = true;
          } catch (_) {}
        }
        if (mounted) {
          final pct = (event.score * 100).round();
          _appendFeed(
            _FeedEntry(
              isUser: false,
              senderLabel: 'Triagem Urgente (${event.appLabel})',
              text:
                  '${event.sender} [$pct%${event.reasons.isEmpty ? '' : ' · ${event.reasons}'}]: ${event.text}'
                  '${event.saveToObsidian ? '\nSalvo em Inbox/Urgencias.' : ''}',
              timestamp: _formatTime(event.timestamp.toLocal()),
            ),
          );
        }
      }
      if (savedAny) {
        deviceService.invalidateVaultSearchCache();
      }
      unawaited(_loadTriageConfig());
    } catch (_) {}
  }

  void _syncFloatingOrbAuthState() {
    unawaited(
      deviceService.syncFloatingOrbAuthState(
        locked: !widget.gate.isAuthenticated,
        accessLevel: widget.gate.level.name,
      ),
    );
  }

  Future<void> _consumePendingFloatingOrbTap() async {
    try {
      final pending = await deviceService.consumePendingFloatingOrbTap();
      if (pending != null && pending.triggered) {
        await _handleFloatingOrbTap(pending.requiresUnlock);
      }
    } catch (_) {}
  }

  Future<void> _handleFloatingOrbTap(bool requiresUnlock) async {
    if (!mounted) return;
    if (requiresUnlock || !widget.gate.isAuthenticated) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(
          content: Text(
            'Sessão bloqueada no AuthGate. Desbloqueie ou eleve a sessão para executar comandos pelo Orbe Flutuante.',
            style: TextStyle(fontSize: 11),
          ),
          duration: Duration(seconds: 3),
        ),
      );
      if (widget.gate.isAuthenticated &&
          !widget.gate.satisfies(AccessLevel.elevated)) {
        final elevated = await _elevateSessionTo(
          AccessLevel.elevated,
          'O Orbe Flutuante solicitou elevação de sessão para ações sensíveis.',
        );
        if (!elevated || !mounted) return;
      } else if (!widget.gate.isAuthenticated) {
        return;
      }
    }
    if (sending) return;
    if (voiceService.isSpeaking) {
      await voiceService.stop();
      return;
    }
    await _startVoiceInput();
  }

  Future<void> _consumePendingSpotifyCallbackUri() async {
    try {
      final uri = await deviceService.consumePendingSpotifyCallbackUri();
      if (uri != null && uri.isNotEmpty) {
        await _handleIncomingSpotifyCallbackUri(uri);
      }
    } catch (_) {}
  }

  Future<void> _handleIncomingSpotifyCallbackUri(String rawUri) async {
    if (!mounted) return;
    try {
      await deviceService
          .getSpotifyService()
          .handleAuthorizationCallbackUri(rawUri);
      if (!mounted) return;
      final now = DateTime.now();
      _appendFeed(_FeedEntry(
        isUser: false,
        senderLabel: 'Spotify OAuth 2.0 PKCE',
        text:
            'Conta Spotify conectada com sucesso via OAuth 2.0 PKCE! Use `/spotify estado` ou `"tocar <música> no spotify"`.',
        timestamp: _formatTime(now),
      ));
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(
          content: Text('Spotify conectado com sucesso via PKCE!'),
        ),
      );
    } catch (e) {
      if (!mounted) return;
      _appendFeed(_FeedEntry(
        isUser: false,
        senderLabel: 'Spotify OAuth 2.0 PKCE',
        text: 'Falha no callback OAuth do Spotify: $e',
        timestamp: _formatTime(DateTime.now()),
      ));
    }
  }

  Future<void> _consumePendingWorkflows() async {
    try {
      final ids = await deviceService.consumePendingWorkflowIds();
      for (final id in ids) {
        signalLedgerService.trackWorkflowStarted(
          flowId: id,
          flowName: 'Fluxo #$id',
        );
        final res = await deviceService.runWorkflow(
          '$id',
          isBackgroundTrigger: true,
        );
        signalLedgerService.recordWorkflowResult(res);
        if (!mounted) return;
        _appendFeed(_FeedEntry(
          isUser: false,
          senderLabel: 'Workflow Scheduler',
          text: res.message,
          timestamp: _formatTime(DateTime.now()),
        ));
      }
    } catch (_) {}
  }

  Future<void> _consumePendingNfcUnlock() async {
    try {
      final uid = await NfcAuthService.instance.consumePendingUnlockUid();
      if (uid == null || uid.isEmpty || !mounted) return;
      final ok = await widget.gate.authenticateNfc(
        uid,
        widget.vault.verifyNfcTag,
      );
      if (ok && mounted) {
        setState(() {});
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(
            content: Text('Sessão elevada por NFC (${widget.gate.levelBadge})!'),
          ),
        );
      }
    } catch (_) {}
  }

  Future<void> _consumePendingPairingUri() async {
    try {
      final uri = await deviceService.consumePendingPairingUri();
      if (uri != null && uri.isNotEmpty) {
        await _handleIncomingPairingUri(uri);
      }
    } catch (_) {}
  }

  Future<void> _handleIncomingPairingUri(String rawUri) async {
    if (!mounted) return;
    try {
      final parsed = DesktopPairingService.parsePairingUri(rawUri);
      final allowed = await showActionConfirmationDialog(
        context,
        ActionConfirmationRequest(
          title: 'Parear com U.L.T.R.O.N. Desktop?',
          description:
              'URL LAN: ${parsed.config.baseUrl}\nDispositivo: ${parsed.config.deviceId}\n'
              '${parsed.syncKillSwitch ? 'Também sincronizará o Kill Switch LAN.' : ''}',
          actionLabel: 'Parear agora',
          danger: false,
        ),
      );
      if (!allowed || !mounted) return;
      final config = await desktopPairing.pairFromUri(
        rawUri,
        onConfigureKillSwitch: (baseUrl, secret,
            {bool allowNonPrivateHost = false}) async {
          await deviceService.savePcKillSwitchUrl(
            baseUrl,
            allowNonPrivateHost: allowNonPrivateHost,
          );
          await deviceService.savePcLanSecret(secret);
        },
      );
      if (!mounted) return;
      desktopCommandListener.wakeUp();
      final now = DateTime.now();
      final timeStr =
          '${now.hour.toString().padLeft(2, '0')}:${now.minute.toString().padLeft(2, '0')}';
      _appendFeed(_FeedEntry(
        isUser: false,
        senderLabel: 'Bridge Desktop LAN',
        text: 'Desktop pareado com sucesso!\n'
            '• URL: ${config.baseUrl}\n'
            '• Dispositivo: ${config.deviceId}\n'
            'Use `/pc status` para testar a conexão.',
        timestamp: timeStr,
      ));
    } catch (e) {
      if (!mounted) return;
      final now = DateTime.now();
      final timeStr =
          '${now.hour.toString().padLeft(2, '0')}:${now.minute.toString().padLeft(2, '0')}';
      _appendFeed(_FeedEntry(
        isUser: false,
        senderLabel: 'Bridge Desktop LAN',
        text: 'Link de pareamento inválido: $e',
        timestamp: timeStr,
      ));
    }
  }

  Future<bool> _consumePendingTileAction() async {
    try {
      final action = await androidActions.consumeTileActionIfAuthenticated();
      if (!mounted || !_isForegroundActive) return false;
      if (action == TileLaunchAction.listenVoice) {
        await voiceService.stop();
        await voicePipeline.startPushToTalk();
        return true;
      }
      return false;
    } catch (_) {
      return false;
    }
  }

  void _forwardIslandRms(double rms) {
    if (!dynamicIslandEnabled) return;
    final now = DateTime.now();
    if (_lastIslandRmsSentAt != null &&
        now.difference(_lastIslandRmsSentAt!) <
            const Duration(milliseconds: 80)) {
      return;
    }
    _lastIslandRmsSentAt = now;
    unawaited(deviceService.updateDynamicIslandRms(rms));
  }

  void _syncIslandConnectionMeta() {
    if (!dynamicIslandEnabled) return;
    final pcStr = desktopConnectionStatus.isOnline
        ? 'PC: Online (${desktopConnectionStatus.latencyMs ?? 0}ms)'
        : desktopConnectionStatus.isPaired
            ? 'PC: Pareado (offline)'
            : 'PC: Desconectado';
    unawaited(
      deviceService.updateDynamicIslandMeta(
        aiProvider: activeProviderUsed,
        pcStatus: pcStr,
      ),
    );
  }

  void _onVoicePipelineChanged() {
    if (!mounted) return;
    final capturing =
        voicePipeline.isSingleTurnActive || voicePipeline.isPushToTalkActive;
    final err = voicePipeline.lastError;
    if (err != null && err != _lastShownPipelineError) {
      _lastShownPipelineError = err;
      final friendly = err == 'sem_chave_stt'
          ? 'Configure uma chave STT (Groq gratuito ou Whisper compatível) em Config IA para transcrever o microfone do celular.'
          : err;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(friendly, style: const TextStyle(fontSize: 11)),
          duration: const Duration(seconds: 3),
        ),
      );
    } else if (err == null) {
      _lastShownPipelineError = null;
    }
    setState(() {
      listeningVoice = capturing;
      if (!capturing) {
        speechRms = 0.0;
      }
    });
    final shouldDuck = voicePipeline.isSingleTurnActive ||
        voicePipeline.isPushToTalkActive ||
        (voicePipeline.isContinuousEnabled &&
            voicePipeline.isContinuityWindowActive);
    if (shouldDuck != _audioDuckingActive) {
      _audioDuckingActive = shouldDuck;
      unawaited(deviceService.setAudioDucking(shouldDuck));
    }
    final orbState = capturing
        ? 'ouvindo'
        : (voicePipeline.isTranscribing || sending)
            ? 'processando'
            : voiceService.isSpeaking
                ? 'falando'
                : 'ocioso';
    unawaited(deviceService.updateFloatingOrbState(orbState));
    final islandMode = switch (orbState) {
      'ouvindo' => 'listening',
      'processando' => 'processing',
      'falando' => 'speaking',
      _ => 'idle',
    };
    final islandTitle = switch (orbState) {
      'ouvindo' => '${activePersona.displayName} · Ouvindo...',
      'processando' => '${activePersona.displayName} · Processando...',
      'falando' => activePersona.speakingHudCaption,
      _ => activePersona.displayName,
    };
    unawaited(
      deviceService.updateDynamicIslandState(
        mode: islandMode,
        title: islandTitle,
      ),
    );
  }

  Future<void> _handleVoiceTranscript(String transcript) async {
    if (!mounted || sending) return;
    commandController.text = transcript;
    await saveCommand();
  }

  Future<bool> _confirmShortcut(VoiceShortcut shortcut) async {
    if (!mounted) return false;
    return showActionConfirmationDialog(
      context,
      ActionConfirmationRequest(
        title: 'Confirmar atalho de voz',
        description:
            'Executar "${shortcut.triggerPhrase}" (${shortcut.actionType})?',
        actionLabel: 'Confirmar',
      ),
    );
  }

  Future<void> _executeShortcut(VoiceShortcut shortcut) async {
    if (!mounted) return;
    switch (shortcut.actionType) {
      case 'open_security':
        await _runCommand(UltronCommand.security);
        break;
      case 'open_history':
        await _runCommand(UltronCommand.history);
        break;
      case 'open_memory':
        await _runCommand(UltronCommand.memory);
        break;
      case 'open_settings':
        await _runCommand(UltronCommand.settings);
        break;
      case 'lock_app':
        widget.gate.lock();
        break;
      default:
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text('Atalho acionado: ${shortcut.triggerPhrase}')),
        );
    }
  }

  /// Processa uma ativação por "Ultron" (ao vivo ou pendente do segundo plano).
  Future<void> _handleWakeWord(String phrase) async {
    if (!mounted || sending || listeningVoice || !_isForegroundActive) {
      return;
    }
    if (voiceService.isSpeaking) {
      await voiceService.stop();
    }
    HapticFeedback.heavyImpact();
    final inlineCmd = WakeWord.extractCommand(phrase);
    if (inlineCmd.length >= 2) {
      commandController.text = inlineCmd;
      await saveCommand();
      return;
    }
    if (!mounted) return;
    final detectedProfile =
        WakeWord.detectProfile(phrase) ?? voiceService.wakeWordProfile;
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text(
          '"${detectedProfile.label}" detectado! Escutando seu comando…',
          style: const TextStyle(fontSize: 11),
        ),
        duration: const Duration(seconds: 2),
      ),
    );
    await deviceService.playWakeConfirmationSound();
    if (!mounted) return;
    await _startVoiceInput();
  }

  Future<void> _consumePendingWakeWord() async {
    final pending = await deviceService.consumePendingWakeWord();
    if (pending != null) _handleWakeWord(pending);
  }

  Future<void> _showWakeWordDiagnostics() async {
    final diag = await deviceService.getWakeWordDiagnostics();
    if (!mounted) return;
    await showDialog<void>(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: const Color(0xFF111114),
        title: const Text(
          'DIAGNÓSTICO DA PALAVRA DE ATIVAÇÃO',
          style: TextStyle(fontSize: 12, fontWeight: FontWeight.bold),
        ),
        content: SingleChildScrollView(
          child: Text(
            diag.toReport(),
            style: const TextStyle(fontSize: 11, height: 1.5),
          ),
        ),
        actions: [
          if (!diag.overlayPermission)
            TextButton(
              onPressed: () async {
                await deviceService.requestOverlayPermission();
              },
              child: const Text('SOBREPOR APPS'),
            ),
          TextButton(
            onPressed: () async {
              await deviceService.requestIgnoreBatteryOptimizations();
            },
            child: const Text('ISENTAR BATERIA'),
          ),
          TextButton(
            onPressed: () async {
              await deviceService.setBootAutostart(!diag.bootAutostart);
              if (ctx.mounted) Navigator.of(ctx).pop();
            },
            child: Text(diag.bootAutostart ? 'DESLIGAR BOOT' : 'LIGAR NO BOOT'),
          ),
          TextButton(
            onPressed: () => Navigator.of(ctx).pop(),
            child: const Text('FECHAR'),
          ),
        ],
      ),
    );
  }

  Future<void> _syncPendingBackgroundTurns({bool persistOnly = false}) {
    final prev = _pendingBgSync;
    final current = () async {
      if (prev != null) {
        try {
          await prev;
        } catch (_) {}
      }
      await _performBackgroundTurnSync(persistOnly: persistOnly);
    }();
    _pendingBgSync = current;
    return current;
  }

  Future<void> _performBackgroundTurnSync({required bool persistOnly}) async {
    try {
      final turns = await deviceService.consumePendingBackgroundTurns();
      if (turns.isEmpty) return;

      final entries = <_FeedEntry>[];
      for (final turn in turns) {
        await ConversationHistory.instance.save(
          ChatMessage(
            id: null,
            conversationId: 'default',
            role: ChatRole.user,
            content: turn.userText,
            createdAt: turn.userTimestamp,
          ),
        );
        await ConversationHistory.instance.save(
          ChatMessage(
            id: null,
            conversationId: 'default',
            role: ChatRole.assistant,
            content: turn.assistantText,
            createdAt: turn.replyTimestamp,
          ),
        );
        entries.add(
          _FeedEntry(
            isUser: true,
            senderLabel: 'OPERADOR',
            text: turn.userText,
            timestamp: _formatTime(turn.userTimestamp.toLocal()),
          ),
        );
        entries.add(
          _FeedEntry(
            isUser: false,
            senderLabel: turn.senderLabel,
            text: turn.assistantText,
            timestamp: _formatTime(turn.replyTimestamp.toLocal()),
          ),
        );
      }

      if (!persistOnly && mounted && entries.isNotEmpty) {
        setState(() {
          feed = [...feed, ...entries];
        });
        _scrollToBottom();
        unawaited(_refreshDeviceStatus());
      }
    } catch (_) {}
  }

  Future<void> _loadInitialState() async {
    try {
      await _syncPendingBackgroundTurns(persistOnly: true);
      final saved = await ConversationHistory.instance.messages(
        conversationId: 'default',
        limit: 20,
      );
      final providers = await providerStore.load();
      final enabledProviders = providers.where((p) => p.enabled).toList()
        ..sort((a, b) => a.priority.compareTo(b.priority));
      final failures = await widget.vault.failureCount();
      final pinSet = await widget.vault.hasPin;
      final duressSet = await widget.vault.hasDuressPin;
      final storedNfcTags = await widget.vault.listNfcTags();
      final hwNfc = await NfcAuthService.instance.getStatus();
      final killUrl = await deviceService.loadPcKillSwitchUrl();
      final lanSecret = await deviceService.loadPcLanSecret();
      final desktopCfg = await desktopPairing.loadPairing();
      var loadedVadProfile = vadProfile;
      var loadedVadHangover = vadHangoverMs;
      var loadedSpeechStyle = selectedSpeechStyle;
      var loadedFocusMode = focusModeEnabled;
      var loadedGestureConfig = _gestureConfig;
      var loadedDirectionalConfig = _directionalGestureConfig;
      var loadedUnlocks = _unlocksState;
      try {
        final savedProfile = await _userPrefs.get('vad_profile');
        final savedHangover = await _userPrefs.get('vad_hangover_ms');
        final savedStyle = await _userPrefs.get('speech_style');
        final savedFocus = await _userPrefs.get('focus_mode_enabled');
        loadedGestureConfig = await _gestureConfigService.load();
        loadedDirectionalConfig = await _directionalGestureStore.load();
        loadedUnlocks = await _synthesisService.load();
        await discreetModeService.loadLocalQuietHours(_userPrefs);
        if (!widget.initialFocusMode && savedFocus == 'true') {
          loadedFocusMode = true;
        }
        if (savedProfile != null) {
          loadedVadProfile = VadProfile.fromId(savedProfile);
        }
        final parsedHangover = int.tryParse(savedHangover ?? '');
        if (parsedHangover != null &&
            parsedHangover >= 400 &&
            parsedHangover <= 2000) {
          loadedVadHangover = parsedHangover;
        }
        if (savedStyle != null) {
          loadedSpeechStyle = SpeechStyle.fromId(savedStyle);
        }
      } catch (_) {}
      unawaited(_refreshKnowledgeGraph());
      unawaited(_refreshShizukuStatus());
      unawaited(_refreshFocusCalendar());
      List<MobileSkill> loadedSkills = const [];
      try {
        final obsidian = await ObsidianService.openDefaultVault();
        loadedSkills = await obsidian.listSkills();
      } catch (_) {}
      unawaited(skillBridgeService.load());
      DeviceStatus? hwStatus;
      bool notifEnabled = false;
      bool islandRunning = false;
      List<CapturedNotification> loadedMsgs = const [];
      var loadedMicName = selectedMicLabel;
      try {
        final micSel = await _audioInputService.getPreferredInputDevice();
        loadedMicName = micSel.name;
      } catch (_) {}
      try {
        hwStatus = await deviceService.getStatus();
        notifEnabled = await deviceService.isNotificationListenerEnabled();
        islandRunning = await deviceService.isDynamicIslandRunning();
        if (notifEnabled) {
          loadedMsgs = await deviceService.getRecentMessages(limit: 12);
        }
      } catch (_) {}
      if (voiceService.wakeWordProfile !=
          loadedUnlocks.resolvedActiveWakeProfile) {
        await voiceService.setWakeWordProfile(
          loadedUnlocks.resolvedActiveWakeProfile,
        );
      }
      final resolvedPersona = AssistantPersona.forWakeProfile(
        loadedUnlocks.resolvedActiveWakeProfile,
      );
      unawaited(
        deviceService.setDynamicIslandAccent(
          resolvedPersona.accentColor.toARGB32(),
        ),
      );
      UltronTheme.setPersona(resolvedPersona);
      if (!mounted) return;
      setState(() {
        authFailures = failures;
        hasPinConfigured = pinSet;
        hasDuressPinConfigured = duressSet;
        nfcTags = storedNfcTags;
        nfcStatus = hwNfc;
        notificationSentinelEnabled = notifEnabled;
        dynamicIslandEnabled = islandRunning;
        selectedMicLabel = loadedMicName;
        selectedVoiceProfile = voiceService.profile;
        selectedSpeechStyle = loadedSpeechStyle;
        focusModeEnabled = loadedFocusMode;
        _gestureConfig = loadedGestureConfig;
        _directionalGestureConfig = loadedDirectionalConfig;
        _unlocksState = loadedUnlocks;
        discreetState = discreetModeService.current;
        vadProfile = loadedVadProfile;
        vadHangoverMs = loadedVadHangover;
        voicePipeline.updateVadConfig(
          loadedVadProfile,
          silenceHangover: Duration(milliseconds: loadedVadHangover),
        );
        recentMessages = loadedMsgs;
        if (killUrl.isNotEmpty && pcKillSwitchUrlController.text.isEmpty) {
          pcKillSwitchUrlController.text = killUrl;
        }
        if (lanSecret.isNotEmpty && pcLanSecretController.text.isEmpty) {
          pcLanSecretController.text = lanSecret;
        }
        pcLanConfigured = desktopCfg != null;
        desktopConnectionStatus = desktopCfg == null
            ? const DesktopConnectionStatus(
                state: DesktopConnectionState.unpaired,
                detail: 'Nenhum PC conectado no momento.',
              )
            : DesktopConnectionStatus(
                state: DesktopConnectionState.offline,
                config: desktopCfg,
                detail: 'Verificando conexão real com ${desktopCfg.baseUrl}...',
              );
        mobileSkills = loadedSkills;
        if (hwStatus != null) {
          deviceStatus = hwStatus;
          torchOn = hwStatus.torchOn;
        }
        activeProviderUsed = enabledProviders.isNotEmpty
            ? '${enabledProviders.first.name} (${enabledProviders.first.model})'
            : 'Failover Pronto';
        sessionTelemetry = sessionTelemetry.withActiveProvider(
          enabledProviders.isNotEmpty
              ? enabledProviders.first.name
              : 'Failover Pronto',
        );
        feed = saved.isNotEmpty
            ? saved
                .map(
                  (m) => _FeedEntry(
                    isUser: m.role == ChatRole.user,
                    senderLabel: m.role == ChatRole.user
                        ? 'OPERADOR'
                        : resolvedPersona.displayName,
                    text: m.content,
                    timestamp: _formatTime(m.createdAt.toLocal()),
                  ),
                )
                .toList()
            : _buildDefaultFeed(resolvedPersona);
      });
      _applyContextSensors(hwStatus);
      _scrollToBottom();
      unawaited(_syncBackgroundVoiceConfig(enabledProviders: enabledProviders));
      if (widget.gate.isAuthenticated) {
        unawaited(_verifyDesktopConnectionOnEntry(showToastIfDisconnected: true));
      }
    } catch (_) {}
  }

  Future<void> _syncBackgroundVoiceConfig({
    List<AiProviderConfig>? enabledProviders,
  }) async {
    try {
      await voiceService.initialize();
      final allLoaded = enabledProviders ?? await providerStore.load();
      final providers = allLoaded
          .where((p) => p.enabled && p.hasUsableCredentials)
          .toList()
        ..sort((a, b) => a.priority.compareTo(b.priority));
      final sttCfg = await providerStore.resolveSttConfig();
      final primaryAi = providers.isNotEmpty
          ? providers.first
          : const AiProviderConfig(
              id: 'pollinations_free',
              name: 'Pollinations',
              baseUrl: 'https://text.pollinations.ai/openai',
              model: 'openai',
              apiKey: '',
              enabled: true,
              priority: 0,
            );
      final aiProvidersPayload = providers
          .map((p) => <String, String>{
                'name': p.name,
                'baseUrl': p.baseUrl,
                'apiKey': p.apiKey,
                'model': p.model,
              })
          .toList(growable: false);
      final fish = voiceService.fishConfig;
      final recentPairs = <Map<String, String>>[];
      for (var i = 0; i + 1 < feed.length; i++) {
        if (feed[i].isUser && !feed[i + 1].isUser) {
          recentPairs.add(<String, String>{
            'userText': feed[i].text,
            'assistantText': feed[i + 1].text,
          });
        }
      }
      final trimmedPairs = recentPairs.length > 6
          ? recentPairs.sublist(recentPairs.length - 6)
          : recentPairs;
      await deviceService.syncBackgroundVoiceConfig(
        sttUrl: sttCfg.endpointUrl,
        sttKey: sttCfg.apiKey,
        sttModel: sttCfg.model,
        sttLanguage: sttCfg.language,
        aiBaseUrl: primaryAi.baseUrl,
        aiKey: primaryAi.apiKey,
        aiModel: primaryAi.model,
        fishEnabled: voiceService.isFishAudioActive,
        fishKey: fish.apiKey,
        fishRefId: voiceService.activeFishReferenceId,
        fishLanguage: fish.language,
        fishModel: fish.model,
        whisperMode: nightFocusMode,
        wakeWordProfile: voiceService.wakeWordProfile.id,
        recentHistory: trimmedPairs.isEmpty ? null : trimmedPairs,
        aiProviders: aiProvidersPayload,
      );
    } catch (_) {}
  }

  void _applyContextSensors(DeviceStatus? hwStatus) {
    if (hwStatus == null || !mounted) return;
    // 1. Critical Battery Vigilance (< 15% and not charging -> auto pause 60 FPS GPU core)
    if (hwStatus.batteryLevel > 0 &&
        hwStatus.batteryLevel <= 15 &&
        !hwStatus.isCharging &&
        !criticalBatteryAlerted) {
      setState(() {
        criticalBatteryAlerted = true;
        stage = CoreStage.hidden;
      });
      _appendFeed(
        _FeedEntry(
          isUser: false,
          senderLabel: 'Vigilância Energética',
          text:
              'Bateria crítica (${hwStatus.batteryLevel}%). Renderizador 60 FPS descarregado da GPU automaticamente para economia profunda.',
          timestamp: _formatTime(DateTime.now()),
        ),
      );
    }

    // 2. Night Focus Mode (Charging + between 22:00 and 06:00)
    final hour = DateTime.now().hour;
    final isNightWindow = hour >= 22 || hour < 6;
    if (hwStatus.isCharging && isNightWindow && !nightFocusMode) {
      setState(() => nightFocusMode = true);
      voiceService.setWhisperMode(true);
    }
  }

  Future<void> _updateVadProfile(VadProfile next) async {
    HapticFeedback.selectionClick();
    final nextHangover = next.defaultHangover.inMilliseconds;
    setState(() {
      vadProfile = next;
      vadHangoverMs = nextHangover;
    });
    voicePipeline.updateVadConfig(
      next,
      silenceHangover: Duration(milliseconds: nextHangover),
    );
    try {
      await _userPrefs.set('vad_profile', next.id);
      await _userPrefs.set('vad_hangover_ms', '$nextHangover');
    } catch (_) {}
  }

  Future<void> _updateVadHangoverMs(int ms) async {
    HapticFeedback.selectionClick();
    setState(() => vadHangoverMs = ms);
    voicePipeline.updateVadConfig(
      vadProfile,
      silenceHangover: Duration(milliseconds: ms),
    );
    try {
      await _userPrefs.set('vad_hangover_ms', '$ms');
    } catch (_) {}
  }

  void _onAuxServiceChanged() {
    if (mounted) setState(() {});
  }

  Future<void> _selectPersonaProfile(WakeWordProfile profile) async {
    if (!_unlocksState.isProfileUnlocked(profile)) return;
    HapticFeedback.selectionClick();
    await voiceService.setWakeWordProfile(profile);
    final updatedUnlocks = await _synthesisService.setActiveProfile(profile);
    final persona = AssistantPersona.forWakeProfile(profile);
    UltronTheme.setPersona(persona);
    if (!mounted) return;
    setState(() {
      _unlocksState = updatedUnlocks;
      selectedSpeechStyle = persona.defaultStyle;
      _shaderShockCounter++;
    });
    try {
      await _userPrefs.set('speech_style', persona.defaultStyle.id);
    } catch (_) {}
    unawaited(_syncBackgroundVoiceConfig());
    unawaited(
      VaultLauncherBridge.playSfx(
        event: 'modeSwitch',
        activePersona: persona,
      ),
    );
    unawaited(
      deviceService.setDynamicIslandAccent(persona.accentColor.toARGB32()),
    );
    unawaited(deviceService.syncUnlocksToDesktop(updatedUnlocks.toJson()));
    unawaited(_syncFocusIslandContinuity());
    if (!discreetState.effectiveSilent && isAudioOn) {
      unawaited(voiceService.speak(persona.onlineAnnouncement).catchError((_) {}));
    }
  }

  Future<void> _applyRemoteUnlocksSync(Map<String, dynamic> remoteMap) async {
    final merged = await _synthesisService.mergeRemoteSync(remoteMap);
    final targetProfile = merged.resolvedActiveWakeProfile;
    await voiceService.setWakeWordProfile(targetProfile);
    final persona = AssistantPersona.forWakeProfile(targetProfile);
    UltronTheme.setPersona(persona);
    if (!mounted) return;
    setState(() => _unlocksState = merged);
    unawaited(deviceService.setDynamicIslandAccent(persona.accentColor.toARGB32()));
    unawaited(_syncFocusIslandContinuity());
  }

  Future<void> _completeJarvisUnlock() async {
    final nextState = _synthesisService.state;
    await voiceService.setWakeWordProfile(WakeWordProfile.jarvis);
    final persona = AssistantPersona.jarvis;
    UltronTheme.setPersona(persona);
    if (!mounted) return;
    setState(() {
      _showJarvisReboot = false;
      _unlocksState = nextState;
      selectedSpeechStyle = persona.defaultStyle;
      _shaderShockCounter++;
    });
    unawaited(_syncBackgroundVoiceConfig());
    unawaited(deviceService.setDynamicIslandAccent(persona.accentColor.toARGB32()));
    unawaited(deviceService.syncUnlocksToDesktop(nextState.toJson()));
    unawaited(_syncFocusIslandContinuity());
    _appendFeed(
      _FeedEntry(
        isUser: false,
        senderLabel: persona.displayName,
        text: SynthesisProtocolService.provoke3JarvisReply,
        timestamp: _formatTime(DateTime.now()),
      ),
    );
    if (!discreetState.effectiveSilent && isAudioOn) {
      await voiceService.speak(SynthesisProtocolService.provoke3JarvisReply);
    }
  }

  Future<void> _handleSmartIslandHoldComplete() async {
    final res = _synthesisService.completeSmartIslandHold();
    if (res.feedback == SmartIslandSecretFeedback.blockedHint) {
      if (mounted) {
        setState(() => _shaderShockCounter++);
      }
      _appendFeed(
        _FeedEntry(
          isUser: false,
          senderLabel: activePersona.displayName,
          text: res.message,
          timestamp: _formatTime(DateTime.now()),
        ),
      );
      if (!discreetState.effectiveSilent && isAudioOn) {
        await voiceService.speak(res.message);
      }
      return;
    }
    if (res.feedback == SmartIslandSecretFeedback.triggerFusion) {
      await _runVisionFusionSequence();
    }
  }

  Future<void> _runVisionFusionSequence() async {
    if (!mounted) return;
    unawaited(
      VaultLauncherBridge.playSfx(
        event: 'visionFusion',
        activePersona: AssistantPersona.visao,
      ),
    );
    final playedNatively = await deviceService.playVisionFusionCinematic();
    if (!mounted) return;
    if (playedNatively) {
      await _finalizeVisionAwakening();
    } else {
      setState(() => _showVisionFusionFallback = true);
    }
  }

  Future<void> _finalizeVisionAwakening() async {
    final updated = await _synthesisService.markVisaoUnlocked();
    await voiceService.setWakeWordProfile(WakeWordProfile.visao);
    final persona = AssistantPersona.visao;
    UltronTheme.setPersona(persona);
    if (!mounted) return;
    setState(() {
      _showVisionFusionFallback = false;
      _unlocksState = updated;
      selectedSpeechStyle = persona.defaultStyle;
      _shaderShockCounter++;
    });
    unawaited(_syncBackgroundVoiceConfig());
    unawaited(deviceService.setDynamicIslandAccent(persona.accentColor.toARGB32()));
    unawaited(deviceService.syncUnlocksToDesktop(updated.toJson()));
    unawaited(_syncFocusIslandContinuity());
    _appendFeed(
      _FeedEntry(
        isUser: false,
        senderLabel: persona.displayName,
        text: SynthesisProtocolService.visionOfficialAwakeningLine,
        timestamp: _formatTime(DateTime.now()),
      ),
    );
    if (!discreetState.effectiveSilent && isAudioOn) {
      await voiceService.speak(
        SynthesisProtocolService.visionOfficialAwakeningLine,
      );
    }
  }

  Future<void> _confirmAndResetSynthesis() async {
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: UltronColors.surface,
        title: const Text(
          'Resetar Protocolo Síntese?',
          style: TextStyle(color: UltronColors.textPrimary),
        ),
        content: const Text(
          'O aplicativo voltará ao Nível 0 (apenas U.L.T.R.O.N. visível), bloqueando novamente J.A.R.V.I.S. e V.I.S.Ã.O. para que você possa refazer os desbloqueios e cinemáticas.',
          style: TextStyle(color: UltronColors.textSecondary, fontSize: 13),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(ctx).pop(false),
            child: const Text('Cancelar'),
          ),
          FilledButton(
            style: FilledButton.styleFrom(
              backgroundColor: UltronColors.crimson,
              foregroundColor: UltronColors.textPrimary,
            ),
            onPressed: () => Navigator.of(ctx).pop(true),
            child: const Text('Resetar'),
          ),
        ],
      ),
    );
    if (confirmed != true) return;

    final resetState = await _synthesisService.reset();
    await voiceService.setWakeWordProfile(WakeWordProfile.ultron);
    UltronTheme.setPersona(AssistantPersona.ultron);
    if (!mounted) return;
    setState(() {
      _unlocksState = resetState;
      selectedSpeechStyle = AssistantPersona.ultron.defaultStyle;
      _shaderShockCounter++;
    });
    try {
      await _userPrefs.set('speech_style', AssistantPersona.ultron.defaultStyle.id);
    } catch (_) {}
    if (!mounted) return;
    unawaited(_syncBackgroundVoiceConfig());
    unawaited(
      deviceService.setDynamicIslandAccent(
        AssistantPersona.ultron.accentColor.toARGB32(),
      ),
    );
    unawaited(_syncFocusIslandContinuity());
    ScaffoldMessenger.of(context).showSnackBar(
      const SnackBar(
        content: Text(
          'Protocolo Síntese resetado para o Nível 0 (U.L.T.R.O.N.).',
          style: TextStyle(fontSize: 11),
        ),
        duration: Duration(seconds: 3),
      ),
    );
  }

  Future<bool> _toggleDynamicIsland({bool? forceValue}) async {
    HapticFeedback.selectionClick();
    final target = forceValue ?? !dynamicIslandEnabled;
    if (target) {
      final canOverlay = await deviceService.canDrawOverlays();
      if (!canOverlay) {
        await deviceService.requestOverlayPermission();
        if (mounted) {
          ScaffoldMessenger.of(context).showSnackBar(
            const SnackBar(
              content: Text(
                'Conceda "Aparecer sobre outros apps" para ativar a Ilha Dinâmica.',
                style: TextStyle(fontSize: 12),
              ),
              duration: Duration(seconds: 4),
            ),
          );
        }
        return false;
      }
      await deviceService.setDynamicIslandAccent(
        activePersona.accentColor.toARGB32(),
      );
      final started = await deviceService.setDynamicIsland(true);
      if (mounted) {
        setState(() => dynamicIslandEnabled = started);
      }
      return started;
    } else {
      await deviceService.setDynamicIsland(false);
      if (mounted) {
        setState(() => dynamicIslandEnabled = false);
      }
      return false;
    }
  }

  Future<bool> _configureDynamicIsland() async {
    HapticFeedback.selectionClick();
    final canOverlay = await deviceService.canDrawOverlays();
    if (!canOverlay) {
      await deviceService.requestOverlayPermission();
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(
            content: Text(
              'Conceda "Aparecer sobre outros apps" para configurar a posição da Ilha Dinâmica.',
              style: TextStyle(fontSize: 12),
            ),
            duration: Duration(seconds: 4),
          ),
        );
      }
      return false;
    }
    await deviceService.setDynamicIslandAccent(
      activePersona.accentColor.toARGB32(),
    );
    final opened = await deviceService.openDynamicIslandConfigurator();
    if (opened && mounted) {
      setState(() => dynamicIslandEnabled = true);
    }
    return opened;
  }

  Future<void> _selectSpeechStyle(SpeechStyle style) async {
    HapticFeedback.selectionClick();
    setState(() => selectedSpeechStyle = style);
    try {
      await _userPrefs.set('speech_style', style.id);
    } catch (_) {}
  }

  Future<String> _executeGeminiLiveActionTag(String actionTag) async {
    final res = await deviceService.executeAiActions(
      actionTag,
      confirmAction: _confirmActionSimulation,
      actor: 'GEMINI_LIVE',
    );
    await _refreshDeviceStatus();
    if (res.executedLogs.isNotEmpty) {
      return res.executedLogs.join(' | ');
    }
    return res.cleanText;
  }

  void _handleGeminiLiveTranscript(String role, String text) {
    if (!mounted || text.trim().isEmpty) return;
    final now = DateTime.now();
    _appendFeed(
      _FeedEntry(
        isUser: role == 'user',
        senderLabel: role == 'user' ? 'OPERADOR (Live)' : 'Gemini Live',
        text: text.trim(),
        timestamp: _formatTime(now),
      ),
    );
    unawaited(
      ConversationHistory.instance.save(
        ChatMessage(
          id: null,
          conversationId: activeTacticalMode.conversationId,
          role: role == 'user' ? ChatRole.user : ChatRole.assistant,
          content: text.trim(),
          createdAt: now,
        ),
      ),
    );
  }

  Future<void> _toggleGeminiLive() async {
    HapticFeedback.mediumImpact();
    if (geminiLiveService.isActive) {
      await geminiLiveService.disconnect();
      return;
    }
    if (voicePipeline.isCapturing) {
      await voicePipeline.stopAll();
    }
    await voiceService.stop();

    final providers = await providerStore.load();
    AiProviderConfig? gemini;
    for (final p in providers) {
      final isGemini = p.id.toLowerCase().contains('gemini') ||
          p.baseUrl.toLowerCase().contains('generativelanguage.googleapis.com');
      if (isGemini && p.apiKey.trim().isNotEmpty && p.apiKey.trim().toLowerCase() != 'free') {
        gemini = p;
        break;
      }
    }
    if (gemini == null) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(
          content: Text(
            'Adicione uma chave do Google Gemini Studio em Provedores de IA para ativar o Gemini Live.',
            style: TextStyle(fontSize: 11),
          ),
          duration: Duration(seconds: 4),
        ),
      );
      return;
    }

    final systemPrompt = await deviceService.buildContextualSystemPrompt(
      mode: activeTacticalMode,
      persona: activePersona,
      speechStyle: selectedSpeechStyle,
    );
    final ok = await geminiLiveService.connect(
      apiKey: gemini.apiKey,
      systemInstruction: systemPrompt,
    );
    if (!mounted) return;
    if (!ok && geminiLiveService.lastError != null) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(
            geminiLiveService.lastError!,
            style: const TextStyle(fontSize: 11),
          ),
          duration: const Duration(seconds: 4),
        ),
      );
    }
  }

  Future<void> _runResearchCommand(String rawArg, String timeStr) async {
    final trimmed = rawArg.trim();
    final lower = trimmed.toLowerCase();
    if (trimmed.isEmpty) {
      _appendFeed(_FeedEntry(
        isUser: false,
        senderLabel: 'Pesquisa Profunda',
        text: 'Uso:\n'
            '• /pesquisa <tema>: inicia pesquisa profunda local assíncrona com relatório no Obsidian\n'
            '• /pesquisa pc <tema>: delega pesquisa pesada ao U.L.T.R.O.N. Desktop via LAN\n'
            '• /pesquisa status: lista pesquisas ativas e concluídas\n'
            '• /pesquisa cancelar <id|todas>: cancela pesquisa em andamento',
        timestamp: timeStr,
      ));
      return;
    }
    if (lower == 'status' || lower == 'listar') {
      _appendFeed(_FeedEntry(
        isUser: false,
        senderLabel: 'Pesquisa Profunda',
        text: deepResearchService.formatTasksSummary(),
        timestamp: timeStr,
      ));
      return;
    }
    if (lower.startsWith('cancelar ')) {
      final target = trimmed.substring('cancelar '.length).trim();
      if (target.toLowerCase() == 'todas' || target.toLowerCase() == 'all') {
        final count = deepResearchService.cancelAll();
        _appendFeed(_FeedEntry(
          isUser: false,
          senderLabel: 'Pesquisa Profunda',
          text: count == 0
              ? 'Nenhuma pesquisa ativa para cancelar.'
              : '$count pesquisa(s) cancelada(s).',
          timestamp: timeStr,
        ));
      } else {
        final cancelled = deepResearchService.cancel(target);
        _appendFeed(_FeedEntry(
          isUser: false,
          senderLabel: 'Pesquisa Profunda',
          text: cancelled
              ? 'Pesquisa $target cancelada.'
              : 'Pesquisa "$target" não encontrada ou já finalizada.',
          timestamp: timeStr,
        ));
      }
      return;
    }
    if (lower.startsWith('pc ')) {
      final pcTopic = trimmed.substring(3).trim();
      if (pcTopic.isNotEmpty) {
        await _runCommand(UltronCommand.pc, 'tarefa $pcTopic');
      }
      return;
    }

    final task = deepResearchService.startResearch(
      trimmed,
      onCompleted: (done) {
        if (!mounted) return;
        final nowStr = _formatTime(DateTime.now());
        if (done.status == DeepResearchStatus.completed) {
          final noteSuffix = done.savedNotePath == null
              ? ''
              : '\n\nRelatório salvo no Obsidian em ${done.savedNotePath}.';
          _appendFeed(_FeedEntry(
            isUser: false,
            senderLabel: 'Pesquisa Profunda [${done.id}]',
            text: '${done.reportMarkdown}$noteSuffix',
            timestamp: nowStr,
          ));
          deviceService.invalidateVaultSearchCache();
          if (_lifecycleState != AppLifecycleState.resumed) {
            unawaited(
              deviceService.notifyBackgroundResponseReady(
                title: 'Pesquisa concluída: ${done.topic}',
                body: done.savedNotePath != null
                    ? 'Relatório salvo em ${done.savedNotePath} (${done.sources.length} fontes).'
                    : 'Pesquisa concluída com ${done.sources.length} fontes.',
              ),
            );
          } else if (isAudioOn && widget.gate.isAuthenticated) {
            unawaited(
              voiceService.speak(
                'Pesquisa sobre ${done.topic} concluída com ${done.sources.length} fontes.',
                emotionOverride: VoiceEmotion.comemorando,
              ),
            );
          }
        } else if (done.status == DeepResearchStatus.failed) {
          _appendFeed(_FeedEntry(
            isUser: false,
            senderLabel: 'Pesquisa Profunda [${done.id}]',
            text: 'Falha na pesquisa "${done.topic}": ${done.error}',
            timestamp: nowStr,
          ));
        }
      },
    );

    _appendFeed(_FeedEntry(
      isUser: false,
      senderLabel: 'Pesquisa Profunda [${task.id}]',
      text:
          'Pesquisa iniciada em segundo plano sobre "${task.topic}" (${task.subQueries.length} subconsultas).\n'
          'Use `/pesquisa status` para acompanhar ou `/pesquisa cancelar ${task.id}` para interromper.',
      timestamp: timeStr,
    ));
  }

  Future<void> _toggleNightFocusMode() async {
    HapticFeedback.selectionClick();
    final next = !nightFocusMode;
    setState(() => nightFocusMode = next);
    await voiceService.setWhisperMode(next);
    unawaited(_syncBackgroundVoiceConfig());
  }

  Future<void> _refreshDeviceStatus() async {
    try {
      final hwStatus = await deviceService.getStatus();
      final notifEnabled = await deviceService.isNotificationListenerEnabled();
      final vadRunning = await deviceService.isAudioSentinelRunning();
      final msgs = notifEnabled
          ? await deviceService.getRecentMessages(limit: 12)
          : const <CapturedNotification>[];
      if (!mounted) return;
      setState(() {
        deviceStatus = hwStatus;
        torchOn = hwStatus.torchOn;
        notificationSentinelEnabled = notifEnabled;
        ecoVadSentinelRunning = vadRunning;
        recentMessages = msgs;
      });
      _applyContextSensors(hwStatus);
    } catch (_) {}
  }

  Future<void> _readRecentMessagesAloud() async {
    HapticFeedback.mediumImpact();
    await _refreshDeviceStatus();
    if (!notificationSentinelEnabled) {
      await deviceService.openNotificationListenerSettings();
      return;
    }
    if (recentMessages.isEmpty) {
      await voiceService.speak('Você não tem novas mensagens no momento.');
      return;
    }
    final spoken = recentMessages
        .take(4)
        .map((m) => '${m.appLabel} de ${m.sender}: ${m.text}')
        .join('. ');
    await voiceService.speak(
      'Você tem ${recentMessages.length} mensagens recentes. $spoken',
    );
  }

  Future<void> _summarizeMessagesWithAi() async {
    await _refreshDeviceStatus();
    if (!mounted) return;
    if (recentMessages.isEmpty) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(
          content: Text(
            'Nenhuma mensagem recente para resumir.',
            style: TextStyle(fontSize: 11),
          ),
        ),
      );
      return;
    }
    final dump = recentMessages
        .take(10)
        .map((m) =>
            '[${m.timeFormatted}] ${m.appLabel} - ${m.sender}: ${m.text}')
        .join('\n');
    commandController.text =
        'Faça um Resumo Tático inteligente das minhas mensagens recentes (separe o que é urgente de ruído e sugira respostas rápidas):\n$dump';
    _setPanel(_ActivePanel.main);
    await saveCommand();
  }

  Future<void> _promptReplyToMessage(CapturedNotification msg) async {
    final replyCtrl = TextEditingController();
    final sent = await showDialog<String>(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: const Color(0xFF18181D),
        title: Text(
          'Responder ${msg.sender} (${msg.appLabel})',
          style: TextStyle(
            color: _accent,
            fontSize: 13,
            fontWeight: FontWeight.bold,
          ),
        ),
        content: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(
              '"${msg.text}"',
              style: const TextStyle(color: Color(0xFF9A9AA3), fontSize: 11),
              maxLines: 3,
              overflow: TextOverflow.ellipsis,
            ),
            const SizedBox(height: 10),
            TextField(
              controller: replyCtrl,
              autofocus: true,
              style: const TextStyle(color: Colors.white, fontSize: 12),
              decoration: const InputDecoration(
                hintText: 'Digite sua resposta em 2º plano…',
                hintStyle: TextStyle(color: Color(0xFF686872), fontSize: 11),
              ),
            ),
          ],
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(ctx).pop(),
            child: const Text('CANCELAR', style: TextStyle(color: _rose)),
          ),
          FilledButton(
            style: FilledButton.styleFrom(
              backgroundColor: _accent,
              foregroundColor: _onAccent,
            ),
            onPressed: () => Navigator.of(ctx).pop(replyCtrl.text.trim()),
            child: const Text('ENVIAR AGORA'),
          ),
        ],
      ),
    );
    if (sent == null || sent.isEmpty) return;
    try {
      final status = await deviceService.replyNotification(
        target: msg.sender,
        text: sent,
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(status, style: const TextStyle(fontSize: 11)),
        ),
      );
      await voiceService.speak('Resposta enviada.');
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text('Erro ao responder: $e',
              style: const TextStyle(fontSize: 11)),
        ),
      );
    }
  }

  Future<void> _sendQuickMessage({required bool viaSms}) async {
    final target = messageTargetController.text.trim();
    final body = messageBodyController.text.trim();
    if (body.isEmpty) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(
          content: Text(
            'Digite o texto da mensagem primeiro.',
            style: TextStyle(fontSize: 11),
          ),
        ),
      );
      return;
    }
    final actionCode = viaSms ? 'SMS' : 'WHATSAPP';
    final sim = actionGate.simulate(
      '$actionCode:${target.isEmpty ? 'contato' : target}:$body',
    );
    final approved = await _confirmActionSimulation(sim);
    if (!approved) {
      await deviceService.recordAudit(
        actor: 'OPERATOR',
        action: actionCode,
        target: sim.targetResource,
        status: 'DENIED',
        detail: 'Cancelado pelo Operador no Action Gate (painel Celular)',
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(
          content: Text(
            'Envio cancelado pelo Operador.',
            style: TextStyle(fontSize: 11),
          ),
        ),
      );
      return;
    }
    HapticFeedback.mediumImpact();
    try {
      final res = viaSms
          ? await deviceService.sendSms(target: target, text: body)
          : await deviceService.sendWhatsApp(target: target, text: body);
      await deviceService.recordAudit(
        actor: 'OPERATOR',
        action: actionCode,
        target: sim.targetResource,
        status: 'EXECUTED',
        detail: res,
      );
      messageBodyController.clear();
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(res, style: const TextStyle(fontSize: 11)),
        ),
      );
    } catch (e) {
      await deviceService.recordAudit(
        actor: 'OPERATOR',
        action: actionCode,
        target: sim.targetResource,
        status: 'FAILED',
        detail: '$e',
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content:
              Text('Falha no envio: $e', style: const TextStyle(fontSize: 11)),
        ),
      );
    }
  }

  Future<void> _toggleTorchQuick() async {
    HapticFeedback.mediumImpact();
    try {
      final state = await deviceService.toggleTorch();
      if (!mounted) return;
      setState(() => torchOn = state);
      await _refreshDeviceStatus();
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text('Falha na lanterna: $e',
              style: const TextStyle(fontSize: 11)),
          duration: const Duration(seconds: 2),
        ),
      );
    }
  }

  Future<void> _checkUpdate() async {
    try {
      final installed = await updateService.currentVersion();
      if (mounted) setState(() => installedVersion = 'v$installed');
      final latest = await updateService.check();
      if (latest == null || !mounted) return;
      setState(
        () => hasUpdate = AppUpdateService.isNewer(latest.version, installed),
      );
    } catch (_) {}
  }

  static String _formatTime(DateTime dt) =>
      '${dt.hour.toString().padLeft(2, '0')}:${dt.minute.toString().padLeft(2, '0')}';

  void _scrollToBottom() {
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (scrollController.hasClients) {
        scrollController.animateTo(
          scrollController.position.maxScrollExtent,
          duration: const Duration(milliseconds: 220),
          curve: Curves.easeOut,
        );
      }
    });
  }

  void _handleDesktopListenerOutcome(DesktopPollOutcome outcome) {
    if (!mounted) return;
    if (outcome == DesktopPollOutcome.noContent ||
        outcome == DesktopPollOutcome.commandHandled) {
      if (desktopConnectionStatus.state != DesktopConnectionState.online) {
        unawaited(
          _verifyDesktopConnectionOnEntry(showToastIfDisconnected: false),
        );
      }
    } else if (outcome == DesktopPollOutcome.unpaired) {
      const next = DesktopConnectionStatus(
        state: DesktopConnectionState.unpaired,
        detail: 'Nenhum PC conectado no momento.',
      );
      deviceService.updateKnownDesktopStatus(next);
      setState(() {
        pcLanConfigured = false;
        desktopConnectionStatus = next;
      });
    } else if (outcome == DesktopPollOutcome.transientError &&
        desktopConnectionStatus.isOnline) {
      unawaited(
        _verifyDesktopConnectionOnEntry(showToastIfDisconnected: false),
      );
    }
  }

  Future<void> _verifyDesktopConnectionOnEntry({
    bool showToastIfDisconnected = false,
    bool forceCheck = false,
  }) async {
    if (!mounted || !widget.gate.isAuthenticated) return;
    if (_checkingDesktopOnEntry && !forceCheck) return;
    _checkingDesktopOnEntry = true;
    try {
      DesktopConnectionStatus status;
      try {
        status = await desktopPairing.checkConnection(
          timeout: const Duration(seconds: 3),
        );
      } catch (_) {
        status = const DesktopConnectionStatus(
          state: DesktopConnectionState.unpaired,
          detail: 'Nenhum PC conectado no momento.',
        );
      }
      deviceService.updateKnownDesktopStatus(status);
      if (!mounted) return;
      setState(() {
        pcLanConfigured = status.isPaired;
        desktopConnectionStatus = status;
        if (status.isOnline) {
          _pcDisconnectedBannerDismissed = false;
        }
      });
      _syncIslandConnectionMeta();

      if (showToastIfDisconnected &&
          !status.isOnline &&
          _isForegroundActive) {
        final now = DateTime.now();
        final recentlyShown = _lastPcDisconnectedToastAt != null &&
            now.difference(_lastPcDisconnectedToastAt!) <
                const Duration(seconds: 4);
        if (!recentlyShown) {
          _lastPcDisconnectedToastAt = now;
          final warningMsg = !status.isPaired
              ? 'Nenhum PC conectado. Pareie via QR Code em Desktop.'
              : status.state == DesktopConnectionState.authError
                  ? 'Pareamento com o PC recusado. Re-escaneie o QR Code.'
                  : 'PC desconectado (${status.config?.baseUrl ?? 'LAN'} não respondeu).';
          try {
            ScaffoldMessenger.of(context).showSnackBar(
              SnackBar(
                content: Text(
                  '⚠️ $warningMsg',
                  style: const TextStyle(fontSize: 11.5),
                ),
                duration: const Duration(seconds: 3),
                action: SnackBarAction(
                  label: 'PAREAR QR',
                  onPressed: () => unawaited(_runCommand(UltronCommand.desktop)),
                ),
              ),
            );
          } catch (_) {}
        }
      }
    } finally {
      _checkingDesktopOnEntry = false;
    }
  }

  Widget _buildPcDisconnectedBanner() {
    final status = desktopConnectionStatus;
    final title = !status.isPaired
        ? 'Nenhum PC conectado'
        : status.state == DesktopConnectionState.authError
            ? 'PC desconectado (assinatura inválida)'
            : 'PC offline ou fora da rede';
    final sub = !status.isPaired
        ? 'Escaneie o QR Code do Desktop para enviar comandos ao PC.'
        : '${status.config?.baseUrl ?? 'LAN'} não respondeu — verifique o PC ou re-escaneie o QR.';

    return Container(
      key: const Key('pc_disconnected_banner'),
      margin: const EdgeInsets.fromLTRB(12, 4, 12, 4),
      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 7),
      decoration: BoxDecoration(
        color: const Color(0xFF1F160A),
        borderRadius: BorderRadius.circular(10),
        border: Border.all(
          color: const Color(0xFFF59E0B).withValues(alpha: 0.55),
        ),
      ),
      child: Row(
        children: [
          const Icon(
            Icons.desktop_access_disabled_rounded,
            color: Color(0xFFFBBF24),
            size: 17,
          ),
          const SizedBox(width: 8),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              mainAxisSize: MainAxisSize.min,
              children: [
                Text(
                  title,
                  style: const TextStyle(
                    color: Color(0xFFFDE68A),
                    fontSize: 11.5,
                    fontWeight: FontWeight.w700,
                  ),
                ),
                Text(
                  sub,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: const TextStyle(
                    color: Color(0xFFD6D3D1),
                    fontSize: 10.5,
                  ),
                ),
              ],
            ),
          ),
          TextButton(
            style: TextButton.styleFrom(
              padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
              minimumSize: Size.zero,
              tapTargetSize: MaterialTapTargetSize.shrinkWrap,
            ),
            onPressed: () => unawaited(_runCommand(UltronCommand.desktop)),
            child: const Text(
              'PAREAR',
              style: TextStyle(
                color: Color(0xFFFBBF24),
                fontSize: 11,
                fontWeight: FontWeight.w700,
              ),
            ),
          ),
          IconButton(
            padding: EdgeInsets.zero,
            constraints: const BoxConstraints(minWidth: 26, minHeight: 26),
            tooltip: 'Ocultar aviso nesta sessão',
            onPressed: () =>
                setState(() => _pcDisconnectedBannerDismissed = true),
            icon: const Icon(
              Icons.close,
              size: 15,
              color: Color(0xFFA8A29E),
            ),
          ),
        ],
      ),
    );
  }

  void _onAuthGateChanged() {
    _syncDesktopListenerState();
    _syncFloatingOrbAuthState();
    final nowAuth = widget.gate.isAuthenticated;
    final becameAuthenticated = !_wasAuthenticated && nowAuth;
    _wasAuthenticated = nowAuth;
    if (becameAuthenticated) {
      unawaited(_verifyDesktopConnectionOnEntry(showToastIfDisconnected: true));
    }
    if (mounted) {
      setState(() {});
    }
  }

  void _syncDesktopListenerState() {
    if (widget.gate.hasBiometricAccess) {
      desktopCommandListener.start();
    } else {
      desktopCommandListener.stop();
    }
  }

  Future<bool> _elevateSessionTo(
    AccessLevel requiredLevel,
    String reason,
  ) async {
    if (widget.gate.satisfies(requiredLevel)) return true;
    if (!mounted) return false;
    final hasNfcTags = await widget.vault.hasNfcKey;
    final hwNfc = await NfcAuthService.instance.getStatus();
    if (!mounted) return false;

    final allowNfc = requiredLevel == AccessLevel.elevated &&
        hasNfcTags &&
        hwNfc.available &&
        hwNfc.enabled;

    final upgraded = await showDialog<bool>(
      context: context,
      barrierDismissible: true,
      builder: (ctx) {
        var readingStarted = false;
        var errorMsg = '';
        var checking = false;
        StreamSubscription<String>? sub;

        return StatefulBuilder(
          builder: (ctx, setDialogState) {
            if (allowNfc && !readingStarted) {
              readingStarted = true;
              NfcAuthService.instance.startReader();
              sub = NfcAuthService.instance.tagStream.listen((uidHex) async {
                if (checking) return;
                setDialogState(() {
                  checking = true;
                  errorMsg = '';
                });
                final ok = await widget.gate.authenticateNfc(
                  uidHex,
                  widget.vault.verifyNfcTag,
                );
                if (ok && ctx.mounted) {
                  Navigator.of(ctx).pop(true);
                } else if (ctx.mounted) {
                  setDialogState(() {
                    checking = false;
                    errorMsg = 'Chave NFC não reconhecida.';
                  });
                }
              });
            }

            final targetLabel = requiredLevel == AccessLevel.sovereign
                ? 'NÍVEL 3 • BIOMETRIA'
                : 'NÍVEL 2 • NFC OU BIOMETRIA';

            return AlertDialog(
              backgroundColor: const Color(0xFF111114),
              shape: RoundedRectangleBorder(
                borderRadius: BorderRadius.circular(14),
                side: const BorderSide(color: _border),
              ),
              title: const Text(
                'Elevar Nível de Acesso',
                style: TextStyle(color: Colors.white, fontSize: 15),
              ),
              content: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    'Sessão atual: ${widget.gate.levelBadge}\nExigido: $targetLabel',
                    style: const TextStyle(
                      color: _rose,
                      fontSize: 12,
                      fontWeight: FontWeight.w600,
                    ),
                  ),
                  if (reason.trim().isNotEmpty) ...[
                    const SizedBox(height: 8),
                    Text(
                      reason,
                      style: const TextStyle(
                        color: Colors.white70,
                        fontSize: 12,
                      ),
                    ),
                  ],
                  if (allowNfc) ...[
                    const SizedBox(height: 12),
                    Container(
                      padding: const EdgeInsets.all(10),
                      decoration: BoxDecoration(
                        color: const Color(0xFF18181D),
                        borderRadius: BorderRadius.circular(8),
                        border: Border.all(color: _border),
                      ),
                      child: const Row(
                        children: [
                          Icon(Icons.nfc, color: _rose, size: 18),
                          SizedBox(width: 8),
                          Expanded(
                            child: Text(
                              'Encoste sua chave NFC nas costas do celular para liberar Nível 2.',
                              style: TextStyle(color: Colors.white, fontSize: 11),
                            ),
                          ),
                        ],
                      ),
                    ),
                  ],
                  if (errorMsg.isNotEmpty) ...[
                    const SizedBox(height: 8),
                    Text(
                      errorMsg,
                      style: const TextStyle(color: _crimson, fontSize: 11),
                    ),
                  ],
                ],
              ),
              actions: [
                TextButton(
                  onPressed: () {
                    sub?.cancel();
                    if (readingStarted) {
                      NfcAuthService.instance.stopReader();
                    }
                    Navigator.of(ctx).pop(false);
                  },
                  child: const Text('Cancelar'),
                ),
                FilledButton.icon(
                  onPressed: checking
                      ? null
                      : () async {
                          setDialogState(() {
                            checking = true;
                            errorMsg = '';
                          });
                          final ok =
                              await widget.gate.authenticateBiometric();
                          if (ok && ctx.mounted) {
                            sub?.cancel();
                            if (readingStarted) {
                              await NfcAuthService.instance.stopReader();
                            }
                            if (ctx.mounted) Navigator.of(ctx).pop(true);
                          } else if (ctx.mounted) {
                            setDialogState(() {
                              checking = false;
                              errorMsg = 'Biometria recusada ou indisponível.';
                            });
                          }
                        },
                  style: FilledButton.styleFrom(
                    backgroundColor: _accent,
                    foregroundColor: _onAccent,
                  ),
                  icon: const Icon(Icons.fingerprint, size: 16),
                  label: const Text('Liberar c/ Biometria'),
                ),
              ],
            );
          },
        );
      },
    ).whenComplete(() {
      if (allowNfc) {
        unawaited(NfcAuthService.instance.stopReader());
      }
    });

    if (mounted) {
      setState(() {});
    }
    return upgraded == true && widget.gate.satisfies(requiredLevel);
  }

  Future<void> _openNfcEnrollmentWizard() async {
    final bioOk = await _elevateSessionTo(
      AccessLevel.sovereign,
      'Cadastrar uma chave física NFC exige Biometria do Dono (Nível 3).',
    );
    if (!bioOk || !mounted) return;

    final st = await NfcAuthService.instance.getStatus();
    if (!mounted) return;
    setState(() => nfcStatus = st);
    if (!st.available) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(
          content: Text('Este aparelho não possui hardware NFC disponível.'),
        ),
      );
      return;
    }
    if (!st.enabled) {
      await showDialog<void>(
        context: context,
        builder: (ctx) => AlertDialog(
          backgroundColor: const Color(0xFF111114),
          title: const Text('Ative o NFC no Android'),
          content: const Text(
            'O NFC do celular está desligado. Toque em "Abrir Ajustes NFC", ative a chave NFC e depois volte para cadastrar sua tag.',
            style: TextStyle(fontSize: 12),
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.of(ctx).pop(),
              child: const Text('Fechar'),
            ),
            FilledButton(
              onPressed: () async {
                Navigator.of(ctx).pop();
                await NfcAuthService.instance.openNfcSettings();
              },
              child: const Text('Abrir Ajustes NFC'),
            ),
          ],
        ),
      );
      return;
    }

    final labelCtrl = TextEditingController(text: 'Chave NFC');
    StreamSubscription<String>? sub;
    StreamSubscription<NfcWriteResult>? writeSub;
    var capturedUid = '';
    var writeShortcut = true;
    String? ndefStatus;
    var readerOn = false;

    final saved = await showDialog<bool>(
      context: context,
      barrierDismissible: false,
      builder: (ctx) {
        return StatefulBuilder(
          builder: (ctx, setDialogState) {
            if (!readerOn) {
              readerOn = true;
              NfcAuthService.instance.startReader(
                writeUnlockNdef: writeShortcut,
              );
              writeSub =
                  NfcAuthService.instance.writeResultStream.listen((res) {
                if (!ctx.mounted) return;
                setDialogState(() {
                  ndefStatus = res.written
                      ? 'Atalho ultron://unlock gravado na tag!'
                      : 'Tag cadastrada (sem gravação NDEF: ${res.error ?? 'somente leitura'}).';
                });
              });
              sub = NfcAuthService.instance.tagStream.listen((uidHex) {
                if (ctx.mounted && capturedUid.isEmpty) {
                  HapticFeedback.mediumImpact();
                  setDialogState(() => capturedUid = uidHex);
                }
              });
            }
            return AlertDialog(
              backgroundColor: const Color(0xFF111114),
              shape: RoundedRectangleBorder(
                borderRadius: BorderRadius.circular(14),
                side: const BorderSide(color: _border),
              ),
              title: const Text(
                'Cadastrar Chave NFC (Nível 2)',
                style: TextStyle(fontSize: 15),
              ),
              content: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  TextField(
                    controller: labelCtrl,
                    style: const TextStyle(color: Colors.white, fontSize: 12),
                    decoration: const InputDecoration(
                      labelText: 'Apelido da tag (ex: Chaveiro, Cartão)',
                      isDense: true,
                    ),
                  ),
                  const SizedBox(height: 6),
                  SwitchListTile(
                    contentPadding: EdgeInsets.zero,
                    dense: true,
                    value: writeShortcut,
                    onChanged: capturedUid.isNotEmpty
                        ? null
                        : (v) {
                            setDialogState(() => writeShortcut = v);
                            unawaited(
                              NfcAuthService.instance.stopReader().then(
                                    (_) => NfcAuthService.instance.startReader(
                                      writeUnlockNdef: v,
                                    ),
                                  ),
                            );
                          },
                    title: const Text(
                      'Gravar abertura direta (ultron://unlock)',
                      style: TextStyle(fontSize: 11.5),
                    ),
                    subtitle: const Text(
                      'Abre e desbloqueia o app direto ao encostar.',
                      style: TextStyle(fontSize: 10, color: Colors.white60),
                    ),
                  ),
                  const SizedBox(height: 8),
                  Container(
                    padding: const EdgeInsets.all(12),
                    decoration: BoxDecoration(
                      color: const Color(0xFF18181D),
                      borderRadius: BorderRadius.circular(10),
                      border: Border.all(
                        color: capturedUid.isEmpty
                            ? Colors.white24
                            : const Color(0xFF22C55E),
                      ),
                    ),
                    child: Row(
                      children: [
                        Icon(
                          capturedUid.isEmpty ? Icons.nfc : Icons.check_circle,
                          color: capturedUid.isEmpty
                              ? _rose
                              : const Color(0xFF22C55E),
                        ),
                        const SizedBox(width: 8),
                        Expanded(
                          child: Text(
                            capturedUid.isEmpty
                                ? 'Encoste sua tag, cartão ou adesivo NFC atrás do celular agora...'
                                : 'Tag lida! Final ****${capturedUid.length >= 4 ? capturedUid.substring(capturedUid.length - 4) : capturedUid}.${ndefStatus == null ? '' : '\n$ndefStatus'}',
                            style: const TextStyle(fontSize: 11.5),
                          ),
                        ),
                      ],
                    ),
                  ),
                ],
              ),
              actions: [
                TextButton(
                  onPressed: () => Navigator.of(ctx).pop(false),
                  child: const Text('Cancelar'),
                ),
                FilledButton(
                  onPressed: capturedUid.isEmpty
                      ? null
                      : () async {
                          await widget.vault.addNfcTag(
                            capturedUid,
                            label: labelCtrl.text,
                          );
                          if (ctx.mounted) Navigator.of(ctx).pop(true);
                        },
                  style: FilledButton.styleFrom(
                    backgroundColor: _accent,
                    foregroundColor: _onAccent,
                  ),
                  child: const Text('Salvar Chave NFC'),
                ),
              ],
            );
          },
        );
      },
    ).whenComplete(() async {
      await writeSub?.cancel();
      await sub?.cancel();
      if (readerOn) {
        await NfcAuthService.instance.stopReader();
      }
      labelCtrl.dispose();
    });

    if (saved == true && mounted) {
      final list = await widget.vault.listNfcTags();
      if (!mounted) return;
      setState(() => nfcTags = list);
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(
          content: Text('Chave NFC cadastrada com hash criptográfico!'),
        ),
      );
    }
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    _lifecycleState = state;
    // Pausa apenas o microfone de primeiro plano; mantém respostas longas e fala (TTS) ativas!
    voicePipeline.handleLifecycleState(state, stopTtsOnBackground: false);
    if (state != AppLifecycleState.resumed) {
      if (widget.gate.isAuthenticated && (sending || voiceService.isSpeaking)) {
        unawaited(
          deviceService.setBackgroundResponseState(
            active: true,
            phase: sending ? 'thinking' : 'speaking',
            preview: _lastResponsePreview,
          ),
        );
      }
      if (widget.gate.isAuthenticated &&
          (sending || listeningVoice || voiceService.isSpeaking || focusModeEnabled)) {
        unawaited(_syncFocusIslandContinuity());
      }
    } else {
      unawaited(deviceService.setBackgroundResponseState(active: false));
      unawaited(_refreshDiscreetModeState());
      unawaited(_syncPendingBackgroundTurns());
      unawaited(_consumePendingUrgentNotifications());
      _consumePendingWakeWord();
      unawaited(_consumePendingFloatingOrbTap());
      unawaited(_consumePendingTileAction());
      unawaited(_consumePendingNfcUnlock());
      unawaited(_consumePendingWorkflows());
      unawaited(deviceService.reschedulePendingWorkflowAlarms());
      unawaited(_consumePendingSpotifyCallbackUri());
      desktopCommandListener.wakeUp();
      if (widget.gate.isAuthenticated) {
        _pcDisconnectedBannerDismissed = false;
        unawaited(_verifyDesktopConnectionOnEntry(showToastIfDisconnected: true));
      }
    }
  }

  @override
  void dispose() {
    if (focusModeEnabled) {
      unawaited(_setNativeHeadsUpSuppressed(false));
    }
    widget.gate.removeListener(_onAuthGateChanged);
    desktopCommandListener.stop();
    WidgetsBinding.instance.removeObserver(this);
    voicePipeline.removeListener(_onVoicePipelineChanged);
    voicePipeline.dispose();
    geminiLiveService.removeListener(_onAuxServiceChanged);
    geminiLiveService.dispose();
    deepResearchService.removeListener(_onAuxServiceChanged);
    deepResearchService.dispose();
    signalLedgerService.removeListener(_onAuxServiceChanged);
    signalLedgerService.dispose();
    skillBridgeService.dispose();
    deviceService.setNativeEventHandlers(
      onFlip: null,
      onWakeWord: null,
      onBackgroundTurn: null,
      onPairingUriReceived: null,
      onStopSpeakingRequested: null,
      onUrgentNotificationDetected: null,
      onTriageConfigChanged: null,
    );
    if (voiceService.onSpeakingChanged == _onVoiceSpeakingChanged) {
      voiceService.onSpeakingChanged = null;
    }
    unawaited(deviceService.setBackgroundResponseState(active: false));
    if (_audioDuckingActive) {
      _audioDuckingActive = false;
      unawaited(deviceService.setAudioDucking(false));
    }
    voiceService.stop();
    _focusCommandFocusNode.dispose();
    commandController.dispose();
    quickNoteController.dispose();
    duressPinController.dispose();
    pcKillSwitchUrlController.dispose();
    pcLanSecretController.dispose();
    messageTargetController.dispose();
    messageBodyController.dispose();
    scrollController.dispose();
    super.dispose();
  }

  void _setStage(CoreStage next) {
    HapticFeedback.selectionClick();
    setState(() {
      stage = next;
      panel = _ActivePanel.main;
      activeSection = UltronSection.home;
      showHelp = false;
    });
  }

  void _setPanel(_ActivePanel next) {
    HapticFeedback.selectionClick();
    setState(() {
      panel = next;
      showHelp = next == _ActivePanel.help;
      activeSection = switch (next) {
        _ActivePanel.main => UltronSection.home,
        _ActivePanel.device => UltronSection.device,
        _ActivePanel.security => UltronSection.security,
        _ActivePanel.providers => UltronSection.intelligence,
        _ActivePanel.help => UltronSection.settings,
      };
    });
  }

  void _selectSection(UltronSection next, {bool closeDrawer = true}) {
    HapticFeedback.selectionClick();
    if (closeDrawer && (_scaffoldKey.currentState?.isDrawerOpen ?? false)) {
      Navigator.of(context).pop();
    }
    if (next == UltronSection.device) {
      unawaited(_refreshDeviceStatus());
    }
    setState(() {
      activeSection = next;
      showHelp = false;
      panel = switch (next) {
        UltronSection.home => _ActivePanel.main,
        UltronSection.device => _ActivePanel.device,
        UltronSection.intelligence => _ActivePanel.providers,
        UltronSection.security => _ActivePanel.security,
        _ => _ActivePanel.main,
      };
    });
  }

  Future<void> _executeSlashFromSection(String rawCommand) async {
    _selectSection(UltronSection.home, closeDrawer: false);
    commandController.text = rawCommand;
    await saveCommand();
  }

  void _toggleAudio() {
    HapticFeedback.selectionClick();
    setState(() {
      isAudioOn = !isAudioOn;
      voiceService.enabled = isAudioOn;
    });
    if (!isAudioOn) {
      voiceService.stop();
    }
  }

  Future<void> _openSettings() async {
    HapticFeedback.selectionClick();
    await Navigator.of(context).push(
      MaterialPageRoute(builder: (_) => const AiSettingsScreen()),
    );
    await _loadInitialState();
  }

  Future<void> _openHistory() async {
    HapticFeedback.selectionClick();
    await Navigator.of(context).push(
      MaterialPageRoute(builder: (_) => const ConversationHistoryScreen()),
    );
    await _loadInitialState();
  }

  void _lockSession() {
    HapticFeedback.heavyImpact();
    voiceService.speak('Sessão bloqueada.');
    widget.gate.lock();
  }

  Future<void> _setFocusMode(bool enabled, {int? openCardIndex}) async {
    if (!mounted) return;
    setState(() {
      focusModeEnabled = enabled;
      if (openCardIndex != null) {
        _focusCardIndex = openCardIndex;
      } else if (!enabled) {
        _focusCardIndex = null;
      }
      _shaderShockCounter++;
    });
    try {
      await _userPrefs.set('focus_mode_enabled', enabled ? 'true' : 'false');
    } catch (_) {}
    unawaited(
      VaultLauncherBridge.playSfx(
        event: 'modeSwitch',
        activePersona: activePersona,
      ),
    );
    unawaited(_setNativeHeadsUpSuppressed(enabled));
    unawaited(_syncFocusIslandContinuity());
  }

  Future<void> _setNativeHeadsUpSuppressed(bool suppressed) async {
    try {
      await const MethodChannel('com.viniciusnpaula.ultron_mobile/device')
          .invokeMethod<dynamic>('setHeadsUpSuppressed', {
        'suppressed': suppressed,
      });
    } catch (_) {}
  }

  Future<void> _launchVaultPlugin() async {
    final launched = await VaultLauncherBridge.openVault(
      activePersona: activePersona,
      discreetMode: discreetState.effectiveSilent,
    );
    if (!mounted) return;
    if (!launched) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(
          content: Text(
            'Plugin Cofre (ultron-vault) não instalado ou assinatura incompatível.',
          ),
        ),
      );
    }
  }

  Future<void> _syncFocusIslandContinuity() async {
    final activeState = sending
        ? 'thinking'
        : listeningVoice
            ? 'listening'
            : voiceService.isSpeaking
                ? 'speaking'
                : 'idle';
    final label = _lastResponsePreview.isNotEmpty
        ? _lastResponsePreview
        : discreetState.effectiveSilent
            ? 'Modo Discreto ativo'
            : '${activePersona.displayName} ativo';
    await deviceService.syncFocusIsland(
      profileId: activePersona.wakeProfile.id,
      accentColor: activePersona.accentColor.toARGB32(),
      state: activeState,
      activeLabel: label,
    );
  }

  Future<void> _openGestureConfigSheet() async {
    await showModalBottomSheet<void>(
      context: context,
      backgroundColor: UltronColors.surface,
      isScrollControlled: true,
      shape: const RoundedRectangleBorder(
        borderRadius: BorderRadius.vertical(top: Radius.circular(18)),
      ),
      builder: (_) => GestureConfigSheet(
        config: _gestureConfig,
        accentColor: _accent,
        directionalConfig: _directionalGestureConfig,
        onUpdateSlot: (slot, action) async {
          final updated = await _gestureConfigService.updateSlot(slot, action);
          if (!mounted) return;
          setState(() => _gestureConfig = updated);
        },
        onUpdateDirection: (dir, action) async {
          final updated = await _directionalGestureStore.save(
            _directionalGestureConfig.copyWithDirection(dir, action),
          );
          if (!mounted) return;
          setState(() => _directionalGestureConfig = updated);
        },
        onUpdateVaultTrigger: (mode) async {
          final updated = await _directionalGestureStore.save(
            _directionalGestureConfig.copyWithVaultTrigger(mode),
          );
          if (!mounted) return;
          setState(() => _directionalGestureConfig = updated);
        },
        onOpenVault: () => unawaited(_launchVaultPlugin()),
        onReset: () async {
          final updated = await _gestureConfigService.resetDefaults();
          final updatedDir = await _directionalGestureStore.save(
            const FocusDirectionalGestureConfig(),
          );
          if (!mounted) return;
          setState(() {
            _gestureConfig = updated;
            _directionalGestureConfig = updatedDir;
          });
        },
      ),
    );
  }

  Future<void> _toggleQuietHours() async {
    final next = await discreetModeService.configureQuietHours(
      enabled: !discreetState.quietHoursEnabled,
      startHour: discreetState.quietStartHour,
      endHour: discreetState.quietEndHour,
      prefs: _userPrefs,
    );
    if (!mounted) return;
    setState(() => discreetState = next);
  }

  Future<void> _cycleQuietHoursPreset() async {
    final nextWindow = switch ((
      discreetState.quietStartHour,
      discreetState.quietEndHour,
    )) {
      (22, 7) => (23, 6),
      (23, 6) => (13, 15),
      _ => (22, 7),
    };
    final next = await discreetModeService.configureQuietHours(
      enabled: discreetState.quietHoursEnabled,
      startHour: nextWindow.$1,
      endHour: nextWindow.$2,
      prefs: _userPrefs,
    );
    if (!mounted) return;
    setState(() => discreetState = next);
  }

  Future<void> _refreshKnowledgeGraph() async {
    if (_loadingGraph) return;
    if (mounted) setState(() => _loadingGraph = true);
    try {
      final snap = await _knowledgeGraphService.loadFromVault();
      if (!mounted) return;
      setState(() => _knowledgeGraph = snap);
    } finally {
      if (mounted) setState(() => _loadingGraph = false);
    }
  }

  Future<void> _refreshShizukuStatus() async {
    final status = await _shizukuService.inspectStatus();
    if (!mounted) return;
    setState(() => _shizukuAvailability = status);
  }

  Future<void> _refreshFocusCalendar() async {
    try {
      final events = await deviceService.getCalendarEvents(daysAhead: 2);
      if (!mounted) return;
      setState(() => _focusUpcomingEvents = events);
    } catch (_) {}
  }

  Future<void> _refreshPhoneTelemetryForFocus() async {
    if (_loadingPhoneTelemetry) return;
    if (mounted) setState(() => _loadingPhoneTelemetry = true);
    try {
      await _refreshDeviceStatus();
    } finally {
      if (mounted) setState(() => _loadingPhoneTelemetry = false);
    }
  }

  Future<void> _refreshPcTelemetryForFocus() async {
    if (_loadingPcTelemetry) return;
    if (mounted) setState(() => _loadingPcTelemetry = true);
    try {
      await _verifyDesktopConnectionOnEntry(
        showToastIfDisconnected: false,
        forceCheck: true,
      );
      final res = await deviceService.sendDesktopBridgeCommand(
        command: 'PING',
        actor: 'focus_telemetry',
        skipLocalConfirm: true,
      );
      if (!mounted) return;
      setState(() {
        _pcTelemetrySummary = res.sent
            ? ((res.responseBody ?? '').trim().isNotEmpty
                ? res.responseBody!.trim()
                : 'Heartbeat PC OK (HTTP ${res.statusCode ?? 200})')
            : (res.error ?? 'PC Desktop sem resposta no momento.');
      });
    } catch (e) {
      if (mounted) setState(() => _pcTelemetrySummary = 'Erro: $e');
    } finally {
      if (mounted) setState(() => _loadingPcTelemetry = false);
    }
  }

  Future<ShizukuActionResult> _executeShizukuVoiceCommand(
    ShizukuVoiceCommand cmd,
  ) async {
    final result = switch (cmd.kind) {
      'rotation_lock' => await _shizukuService.setRotationLocked(cmd.enabled),
      'wifi' => await _shizukuService.setWifiEnabled(cmd.enabled),
      'bluetooth' => await _shizukuService.setBluetoothEnabled(cmd.enabled),
      'mute_notifications' => await _shizukuService.setAppNotificationsMuted(
          packageOrApp: cmd.packageOrApp,
          muted: cmd.enabled,
        ),
      'force_stop' => await _shizukuService.forceStopPackage(cmd.packageOrApp),
      _ => const ShizukuActionResult(
          success: false,
          message: 'Ação Shizuku não reconhecida.',
        ),
    };
    await _refreshShizukuStatus();
    return result;
  }

  Future<void> _navigateFocusMaps(String destination) async {
    final clean = destination.trim();
    if (clean.isEmpty) {
      await deviceService.tryExecuteNaturalCommand('abrir maps');
      return;
    }
    final encoded = Uri.encodeComponent(clean);
    await deviceService.openUrl(
      'https://www.google.com/maps/search/?api=1&query=$encoded',
    );
  }

  void _appendFeed(_FeedEntry entry) {
    var resolved = entry;
    if (!entry.isUser &&
        entry.spokenSummary == null &&
        entry.timestamp != 'ONLINE') {
      final summary = CognicaoService.buildSpokenSummary(entry.text);
      if (summary.wasCondensed) {
        resolved = _FeedEntry(
          isUser: entry.isUser,
          senderLabel: entry.senderLabel,
          text: entry.text,
          timestamp: entry.timestamp,
          spokenSummary: summary.spokenSummary,
        );
      }
    }
    setState(() {
      feed = [...feed, resolved];
      if (!entry.isUser && entry.timestamp != 'ONLINE' && focusModeEnabled) {
        _shaderShockCounter++;
        if (discreetState.effectiveSilent) {
          _focusCardIndex = 0;
        }
      }
    });
    _scrollToBottom();
  }

  Future<void> _saveQuickObsidianNote(String noteText) async {
    final trimmed = noteText.trim();
    if (trimmed.isEmpty) return;
    HapticFeedback.mediumImpact();
    try {
      final obsidian = await ObsidianService.openDefaultVault();
      final now = DateTime.now();
      final ts = _formatTime(now);
      final file = await obsidian.appendDailyNote(now, '[$ts] $trimmed');
      deviceService.invalidateVaultSearchCache();
      quickNoteController.clear();
      if (!mounted) return;
      final fileName = file.path.split(RegExp(r'[/\\]')).last;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(
            'Anotado em Diario/$fileName: "$trimmed"',
            style: const TextStyle(fontSize: 11),
          ),
          duration: const Duration(seconds: 2),
        ),
      );
      _appendFeed(
        _FeedEntry(
          isUser: false,
          senderLabel: 'Obsidian Vault',
          text: 'Quick Capture salvo em Diario/$fileName: "$trimmed"',
          timestamp: ts,
        ),
      );
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text('Erro ao salvar no Vault: $e',
              style: const TextStyle(fontSize: 11)),
        ),
      );
    }
  }

  Future<void> _saveObsidianInbox(String noteText) async {
    final trimmed = noteText.trim();
    if (trimmed.isEmpty) return;
    HapticFeedback.mediumImpact();
    try {
      final obsidian = await ObsidianService.openDefaultVault();
      final now = DateTime.now();
      final ts = _formatTime(now);
      final file = await obsidian.captureToInbox(trimmed);
      deviceService.invalidateVaultSearchCache();
      quickNoteController.clear();
      if (!mounted) return;
      final fileName = file.path.split(RegExp(r'[/\\]')).last;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(
            'Ideia salva em Inbox/$fileName: "$trimmed"',
            style: const TextStyle(fontSize: 11),
          ),
          duration: const Duration(seconds: 2),
        ),
      );
      _appendFeed(
        _FeedEntry(
          isUser: false,
          senderLabel: 'Segundo Cérebro',
          text: 'Ideia capturada em Inbox/$fileName: "$trimmed"',
          timestamp: ts,
        ),
      );
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text('Erro ao salvar no Inbox: $e',
              style: const TextStyle(fontSize: 11)),
        ),
      );
    }
  }

  Future<void> _executeSkillCard(MobileSkill skill) async {
    HapticFeedback.mediumImpact();
    final res = await deviceService.tryExecuteNaturalCommand(
      'executar skill ${skill.slug}',
    );
    if (!mounted) return;
    if (res != null) {
      _appendFeed(
        _FeedEntry(
          isUser: false,
          senderLabel: 'Skill Engine (.md)',
          text: res.message,
          timestamp: _formatTime(DateTime.now()),
        ),
      );
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(res.message, style: const TextStyle(fontSize: 11)),
          duration: const Duration(seconds: 2),
        ),
      );
      if (res.speakText != null) {
        await voiceService.speak(res.speakText!);
      }
      unawaited(deviceService.playSoundCue('action_done'));
    }
    await _refreshDeviceStatus();
  }

  Future<void> _startVoiceInput() async {
    if (sending) return;
    if (voicePipeline.isSingleTurnActive) {
      HapticFeedback.selectionClick();
      await voicePipeline.stopSingleTurnListening();
      return;
    }
    if (voicePipeline.isPushToTalkActive) {
      HapticFeedback.selectionClick();
      await voicePipeline.stopPushToTalk();
      return;
    }
    HapticFeedback.mediumImpact();
    final wasSpeaking = voiceService.isSpeaking;
    await voiceService.stop();
    if (wasSpeaking) {
      // Aguarda dissipar eco do alto-falante somente se o TTS estava falando.
      await Future<void>.delayed(const Duration(milliseconds: 220));
    }
    if (!mounted || sending || voicePipeline.isCapturing) return;

    final sttCfg = widget.sttService == null
        ? await providerStore.resolveSttConfig()
        : null;
    if (!mounted) return;
    if (sttCfg != null && sttCfg.apiKey.trim().isEmpty) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(
          content: Text(
            'Microfone nativo pronto, mas falta chave STT (Groq gratuito ou Whisper em Config IA). Google Voz desativado.',
            style: TextStyle(fontSize: 11),
          ),
          duration: Duration(seconds: 4),
        ),
      );
      return;
    }

    final ok = await voicePipeline.startSingleTurnListening();
    if (!mounted) return;
    if (!ok && voicePipeline.lastError != null) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(
            'Microfone nativo indisponível: ${voicePipeline.lastError}',
            style: const TextStyle(fontSize: 11),
          ),
          duration: const Duration(seconds: 3),
        ),
      );
    }
  }

  Future<void> saveCommand() async {
    if (sending) return;
    final attachedVision = pendingVisionImage;
    var text = commandController.text.trim();
    if (text.isEmpty && attachedVision == null) return;
    if (text.isEmpty && attachedVision != null) {
      text =
          'Analise esta imagem em detalhes (texto/OCR, objetos, códigos QR e contexto tático).';
    }

    SystemSound.play(SystemSoundType.click);
    HapticFeedback.lightImpact();
    commandController.clear();
    if (attachedVision != null && mounted) {
      setState(() => pendingVisionImage = null);
    }
    final now = DateTime.now();
    final timeStr = _formatTime(now);

    // 1. Slash commands
    final command =
        attachedVision == null ? SlashCommandParser.parse(text) : null;
    if (command != null) {
      _appendFeed(
        _FeedEntry(
          isUser: true,
          senderLabel: 'OPERADOR',
          text: text,
          timestamp: timeStr,
        ),
      );
      await _runCommand(command.command, command.argument);
      return;
    }
    if (attachedVision == null && text.startsWith('/')) {
      _appendFeed(
        _FeedEntry(
          isUser: true,
          senderLabel: 'OPERADOR',
          text: text,
          timestamp: timeStr,
        ),
      );
      _appendFeed(
        _FeedEntry(
          isUser: false,
          senderLabel: 'Local Gateway',
          text:
              'Comando desconhecido: "$text". Digite /help para consultar todos os comandos disponíveis.',
          timestamp: timeStr,
        ),
      );
      return;
    }

    // 1.5 Protocolo Síntese — Fast-Path local de provocação 3x ("Jarvis")
    if (attachedVision == null) {
      final provSw = Stopwatch()..start();
      final provoke = await _synthesisService.evaluateInputForProvocation(text);
      if (provoke.handled) {
        provSw.stop();
        _appendFeed(
          _FeedEntry(
            isUser: true,
            senderLabel: 'OPERADOR',
            text: text,
            timestamp: timeStr,
          ),
        );
        if (mounted) {
          setState(() {
            _lastExecutionRoute = ExecutionRouteInfo(
              isLocalFastPath: true,
              providerLabel: 'LOCAL',
              latencyMs: provSw.elapsedMilliseconds.clamp(1, 149),
            );
            if (provoke.triggerCrimsonShockwave) {
              _shaderShockCounter++;
            }
            if (provoke.triggerCobaltGlitch) {
              _showCobaltGlitch = true;
            }
            if (provoke.stage == ProvocationStage.thirdUnlock) {
              _showJarvisReboot = true;
              unawaited(
                VaultLauncherBridge.playSfx(
                  event: 'jarvisTakeover',
                  activePersona: AssistantPersona.jarvis,
                ),
              );
            }
          });
        }
        if (provoke.ultronReply.isNotEmpty) {
          _appendFeed(
            _FeedEntry(
              isUser: false,
              senderLabel: activePersona.displayName,
              text: provoke.ultronReply,
              timestamp: timeStr,
            ),
          );
          if (!discreetState.effectiveSilent && isAudioOn) {
            unawaited(voiceService.speak(provoke.ultronReply).catchError((_) {}));
          }
        }
        return;
      }
    }

    // 2. Natural language stage transitions & Focus Mode fast-path
    final localSw = Stopwatch()..start();
    final lower = text.toLowerCase();
    if (attachedVision == null &&
        RegExp(r'\b(sair\s+do\s+modo\s+foco|desativar\s+modo\s+foco|modo\s+cl[aá]ssico)\b')
            .hasMatch(lower)) {
      _appendFeed(
        _FeedEntry(
          isUser: true,
          senderLabel: 'OPERADOR',
          text: text,
          timestamp: timeStr,
        ),
      );
      localSw.stop();
      setState(() {
        _lastExecutionRoute = ExecutionRouteInfo(
          isLocalFastPath: true,
          providerLabel: 'LOCAL',
          latencyMs: localSw.elapsedMilliseconds.clamp(1, 149),
        );
      });
      await _setFocusMode(false);
      _appendFeed(
        _FeedEntry(
          isUser: false,
          senderLabel: 'Interface Engine',
          text: 'Modo Clássico restaurado.',
          timestamp: timeStr,
        ),
      );
      return;
    }

    if (attachedVision == null &&
        RegExp(r'\b(ativar\s+modo\s+foco|abrir\s+modo\s+foco|modo\s+foco)\b')
            .hasMatch(lower)) {
      _appendFeed(
        _FeedEntry(
          isUser: true,
          senderLabel: 'OPERADOR',
          text: text,
          timestamp: timeStr,
        ),
      );
      localSw.stop();
      setState(() {
        _lastExecutionRoute = ExecutionRouteInfo(
          isLocalFastPath: true,
          providerLabel: 'LOCAL',
          latencyMs: localSw.elapsedMilliseconds.clamp(1, 149),
        );
      });
      await _setFocusMode(true);
      return;
    }

    final graphFocusMatch = attachedVision == null
        ? RegExp(
            r'focar\s+(?:no\s+)?n[oó]\s+(.+)$',
            caseSensitive: false,
          ).firstMatch(text.trim())
        : null;
    if (graphFocusMatch != null) {
      final query = (graphFocusMatch.group(1) ?? '').trim();
      _appendFeed(
        _FeedEntry(
          isUser: true,
          senderLabel: 'OPERADOR',
          text: text,
          timestamp: timeStr,
        ),
      );
      if (_knowledgeGraph.isEmpty) {
        await _refreshKnowledgeGraph();
      }
      localSw.stop();
      setState(() {
        _focusedNodeQuery = query;
        _lastExecutionRoute = ExecutionRouteInfo(
          isLocalFastPath: true,
          providerLabel: 'LOCAL',
          latencyMs: localSw.elapsedMilliseconds.clamp(1, 149),
        );
      });
      await _setFocusMode(true, openCardIndex: 2);
      _appendFeed(
        _FeedEntry(
          isUser: false,
          senderLabel: 'Grafo Obsidian',
          text: 'Focando no nó "$query" no Grafo de Conhecimento.',
          timestamp: timeStr,
        ),
      );
      return;
    }

    final shizukuVoice = attachedVision == null
        ? ShizukuBridgeService.parseVoiceSystemCommand(text)
        : null;
    if (shizukuVoice != null) {
      _appendFeed(
        _FeedEntry(
          isUser: true,
          senderLabel: 'OPERADOR',
          text: text,
          timestamp: timeStr,
        ),
      );
      final shizukuRes = await _executeShizukuVoiceCommand(shizukuVoice);
      localSw.stop();
      if (mounted) {
        setState(() {
          _lastExecutionRoute = ExecutionRouteInfo(
            isLocalFastPath: true,
            providerLabel: 'SHIZUKU',
            latencyMs: localSw.elapsedMilliseconds.clamp(1, 149),
          );
        });
      }
      _appendFeed(
        _FeedEntry(
          isUser: false,
          senderLabel: 'Shizuku Bridge',
          text: shizukuRes.message,
          timestamp: timeStr,
        ),
      );
      if (!discreetState.effectiveSilent && isAudioOn) {
        await voiceService.speak(shizukuRes.message);
      }
      return;
    }

    if (lower.contains('palco') ||
        lower.contains('documento') ||
        lower.contains('mostrar relatório')) {
      _appendFeed(
        _FeedEntry(
          isUser: true,
          senderLabel: 'OPERADOR',
          text: text,
          timestamp: timeStr,
        ),
      );
      _setStage(CoreStage.corner);
      _appendFeed(
        _FeedEntry(
          isUser: false,
          senderLabel: 'Interface Engine',
          text:
              'Modo Palco ativado. O núcleo foi realocado para o canto inferior.',
          timestamp: timeStr,
        ),
      );
      await voiceService.speak('Palco ativado.');
      return;
    }

    if (lower.contains('tela cheia') || lower.contains('expandir')) {
      _appendFeed(
        _FeedEntry(
          isUser: true,
          senderLabel: 'OPERADOR',
          text: text,
          timestamp: timeStr,
        ),
      );
      _setStage(CoreStage.hidden);
      _appendFeed(
        _FeedEntry(
          isUser: false,
          senderLabel: 'Interface Engine',
          text:
              'Exibição em tela cheia ativada. Núcleo desativado para economia de GPU.',
          timestamp: timeStr,
        ),
      );
      return;
    }

    // 2b. Unified Morning Briefing natural trigger ("bom dia", "briefing matinal", "resumo do dia")
    if (attachedVision == null &&
        RegExp(
          r'^(?:(?:ei|oi|ol[aá]|ok)\s+(?:ultron|jarvis|vis[aã]o)[,\s]+)?(?:bom\s+dia(?:\s+(?:ultron|jarvis|vis[aã]o))?|briefing(?:\s+matinal|\s+do\s+dia)?|resumo\s+(?:matinal|do\s+dia)|meu\s+briefing)[!?.]*$',
          caseSensitive: false,
        ).hasMatch(text.trim())) {
      _appendFeed(
        _FeedEntry(
          isUser: true,
          senderLabel: 'OPERADOR',
          text: text,
          timestamp: timeStr,
        ),
      );
      await _runMorningBriefing();
      return;
    }

    // 3. Direct Android Hardware & OS Commands (instant, works offline)
    final deviceAction = attachedVision == null
        ? await deviceService.tryExecuteNaturalCommand(
            text,
            confirmAction: _confirmActionSimulation,
          )
        : null;
    if (deviceAction != null && deviceAction.handled) {
      localSw.stop();
      if (mounted) {
        setState(() {
          _lastExecutionRoute = ExecutionRouteInfo(
            isLocalFastPath: true,
            providerLabel: 'LOCAL',
            latencyMs: localSw.elapsedMilliseconds.clamp(1, 149),
          );
        });
      }
      _appendFeed(
        _FeedEntry(
          isUser: true,
          senderLabel: 'OPERADOR',
          text: text,
          timestamp: timeStr,
        ),
      );
      _appendFeed(
        _FeedEntry(
          isUser: false,
          senderLabel: 'Hardware Bridge',
          text: deviceAction.message,
          timestamp: timeStr,
        ),
      );
      await _refreshDeviceStatus();
      unawaited(deviceService.playSoundCue('action_done'));
      if (deviceAction.speakText != null && !discreetState.effectiveSilent) {
        await voiceService.speak(deviceAction.speakText!);
      }
      return;
    }

    // 4. AI Conversation + Failover + AI Hardware Actions
    final userFeedText = attachedVision == null
        ? text
        : '📷 [Imagem ${attachedVision.width}x${attachedVision.height} · ${attachedVision.sizeKbLabel}]\n$text';
    _appendFeed(
      _FeedEntry(
        isUser: true,
        senderLabel: 'OPERADOR',
        text: userFeedText,
        timestamp: timeStr,
      ),
    );

    final preAnalysis = cognicaoService.analyzePrompt(text);
    final activeConvId = activeTacticalMode.conversationId;
    final previousMessages = await ConversationHistory.instance.messages(
      conversationId: activeConvId,
      limit: (preAnalysis.recommendedMaxHistory + 12).clamp(12, 32),
    );
    final compactedHistory = ConversationHistory.compactHistory(
      previousMessages,
      keepRecent: preAnalysis.recommendedMaxHistory.clamp(4, 12),
    );
    final aiHistory = compactedHistory.recentMessages
        .where(
          (message) =>
              message.role == ChatRole.user ||
              message.role == ChatRole.assistant,
        )
        .map(
          (message) => <String, String>{
            'role': message.role.name,
            'content': message.content,
          },
        )
        .toList();

    final userTurn = ChatMessage(
      id: null,
      conversationId: activeConvId,
      role: ChatRole.user,
      content: text,
      createdAt: now,
    );
    await ConversationHistory.instance.save(userTurn);
    final durableFacts = ConversationHistory.extractLongTermFacts([userTurn]);
    if (durableFacts.isNotEmpty) {
      unawaited(deviceService.persistLongTermSessionFacts(durableFacts));
    }
    if (!mounted) return;
    setState(() => sending = true);

    final totalSw = Stopwatch()..start();
    try {
      final ragSw = Stopwatch()..start();
      var recallContext = '';
      try {
        recallContext = await ConversationHistory.instance.buildRecallContext(
          text,
          conversationId: activeConvId,
          maxDays: 365,
          limit: 6,
          includeCrossSession: true,
        );
      } catch (_) {}
      final baseSystemPrompt = await deviceService.buildContextualSystemPrompt(
        userQuery: text,
        mode: activeTacticalMode,
        persona: activePersona,
        speechStyle: selectedSpeechStyle,
        lexicalRecallContext: recallContext,
        compactedHistoryDigest: compactedHistory.summaryDigest,
        nightFocusMode: nightFocusMode,
      );
      final reusingSessionVision = attachedVision == null &&
          lastSessionVisionImage != null &&
          cognicaoService.looksLikeVisualFollowUp(text);
      final effectiveVision =
          attachedVision ?? (reusingSessionVision ? lastSessionVisionImage : null);
      final visualMemorySection = reusingSessionVision &&
              (lastSessionVisionSummary?.trim().isNotEmpty ?? false)
          ? '\n\n${cognicaoService.wrapUntrustedVisualData(lastSessionVisionSummary!, sourceLabel: 'SESSAO_VISUAL_ANTERIOR')}'
          : '';
      final contextualSystemPrompt =
          '$baseSystemPrompt$visualMemorySection\n\n=== DIRETRIZ COGNITIVA DO TURNO ===\n${preAnalysis.directivePrompt}';
      ragSw.stop();
      final ragMs = ragSw.elapsedMilliseconds;

      final llmSw = Stopwatch()..start();
      final reply = await AiFailover(store: providerStore).ask(
        text,
        history: aiHistory,
        systemPrompt: contextualSystemPrompt,
        imageBase64: effectiveVision?.base64,
      );
      llmSw.stop();
      final llmMs = llmSw.elapsedMilliseconds;

      final actSw = Stopwatch()..start();
      final actionExec = await deviceService.executeAiActions(
        reply.text,
        confirmAction: _confirmActionSimulation,
      );
      await _refreshDeviceStatus();
      actSw.stop();
      final actMs = actSw.elapsedMilliseconds;

      final postAudit = cognicaoService.auditResponse(
        cleanReplyText: actionExec.cleanText,
        executedTools: actionExec.executedLogs,
        isUrgent: preAnalysis.isUrgent,
      );
      if (actionExec.executedLogs.isNotEmpty && !postAudit.hallucinatedExecution) {
        unawaited(deviceService.playSoundCue('action_done'));
      }
      final displayReply = actionExec.executedLogs.isEmpty
          ? postAudit.text
          : '${postAudit.text}\n\n[Hardware: ${actionExec.executedLogs.join(' • ')}]';
      final replyNow = DateTime.now();
      await ConversationHistory.instance.save(
        ChatMessage(
          id: null,
          conversationId: activeConvId,
          role: ChatRole.assistant,
          content: displayReply,
          createdAt: replyNow,
          spokenSummary: postAudit.hasCondensedSpeech
              ? postAudit.spokenSummary
              : null,
        ),
      );
      if (!mounted) return;
      setState(() {
        activeProviderUsed = reply.provider;
        _lastExecutionRoute = ExecutionRouteInfo(
          isLocalFastPath: false,
          providerLabel: reply.provider,
          latencyMs: llmMs,
          didFailover: reply.failedAttempts > 0,
        );
        sessionTelemetry = sessionTelemetry.recordReply(reply);
        if (attachedVision != null) {
          lastSessionVisionImage = attachedVision;
          lastSessionVisionSummary = postAudit.text;
        }
      });
      _appendFeed(
        _FeedEntry(
          isUser: false,
          senderLabel: reply.provider,
          text: displayReply,
          timestamp: _formatTime(replyNow),
          spokenSummary: postAudit.hasCondensedSpeech
              ? postAudit.spokenSummary
              : null,
        ),
      );
      _lastResponsePreview = postAudit.speakText.length > 140
          ? '${postAudit.speakText.substring(0, 140)}...'
          : postAudit.speakText;
      if (dynamicIslandEnabled) {
        final hasActionable = actionExec.executedLogs.isNotEmpty ||
            RegExp(r'https?://|```').hasMatch(displayReply);
        unawaited(
          deviceService.updateDynamicIslandMeta(
            lastReply: displayReply,
            aiProvider: reply.provider,
          ),
        );
        if (hasActionable) {
          unawaited(
            deviceService.updateDynamicIslandState(
              mode: 'speaking',
              title: reply.provider,
              detail: _lastResponsePreview,
              actionable: true,
            ),
          );
        }
      }
      unawaited(_syncBackgroundVoiceConfig());
      var ttsMs = 0;
      final isBackground = _lifecycleState != AppLifecycleState.resumed;
      if (widget.gate.isAuthenticated) {
        if (isBackground && !isAudioOn) {
          unawaited(
            deviceService.notifyBackgroundResponseReady(
              title: '${activePersona.displayName} (${reply.provider})',
              body: displayReply,
            ),
          );
          unawaited(deviceService.setBackgroundResponseState(active: false));
        } else {
          if (isBackground) {
            unawaited(
              deviceService.setBackgroundResponseState(
                active: true,
                phase: 'speaking',
                preview: _lastResponsePreview,
              ),
            );
          }
      final ttsSw = Stopwatch()..start();
      if (discreetState.effectiveSilent) {
        // Modo Discreto ativo: suprime 100% do TTS e entrega resposta silenciosa.
        if (focusModeEnabled && mounted) {
          setState(() {
            _focusCardIndex = 0;
            _shaderShockCounter++;
          });
        }
      } else {
        await voiceService.speak(
          postAudit.speakText,
          emotionOverride: postAudit.detectedEmotion,
        );
      }
      ttsSw.stop();
      ttsMs = ttsSw.elapsedMilliseconds;
          if (_lifecycleState != AppLifecycleState.resumed) {
            unawaited(deviceService.setBackgroundResponseState(active: false));
          }
        }
      }
      totalSw.stop();
      debugPrint(
        '[ULTRON][LATENCY] RAG=${ragMs}ms LLM=${llmMs}ms'
        '(provider=${reply.provider},fails=${reply.failedAttempts}) '
        'ACT=${actMs}ms TTS=${ttsMs}ms TOTAL=${totalSw.elapsedMilliseconds}ms',
      );
    } catch (error) {
      totalSw.stop();
      debugPrint(
        '[ULTRON][LATENCY] ERROR after ${totalSw.elapsedMilliseconds}ms: $error',
      );
      if (!mounted) return;
      _appendFeed(
        _FeedEntry(
          isUser: false,
          senderLabel: 'Failover Alert',
          text: 'Mensagem salva localmente, mas a IA falhou: $error',
          timestamp: _formatTime(DateTime.now()),
        ),
      );
    } finally {
      if (mounted) setState(() => sending = false);
      if (!voiceService.isSpeaking) {
        unawaited(deviceService.setBackgroundResponseState(active: false));
      }
    }
  }

  Future<void> _runMorningBriefing({String? cityOverride}) async {
    if (!mounted) return;
    setState(() => sending = true);
    try {
      final briefing = await briefingService.generateBriefing(
        cityOverride: cityOverride,
      );
      if (!mounted) return;
      _appendFeed(
        _FeedEntry(
          isUser: false,
          senderLabel: 'Briefing Executivo (P4)',
          text: briefing.formattedReport,
          timestamp: _formatTime(DateTime.now()),
        ),
      );
      if (widget.gate.isAuthenticated) {
        if (_lifecycleState != AppLifecycleState.resumed) {
          unawaited(
            deviceService.setBackgroundResponseState(
              active: true,
              phase: 'speaking',
              preview: 'Briefing diário em andamento',
            ),
          );
        }
        await voiceService.speak(briefing.speakText);
        if (_lifecycleState != AppLifecycleState.resumed) {
          unawaited(deviceService.setBackgroundResponseState(active: false));
        }
      }
    } catch (e) {
      if (!mounted) return;
      _appendFeed(
        _FeedEntry(
          isUser: false,
          senderLabel: 'Briefing Executivo (P4)',
          text: 'Falha ao consolidar briefing: $e',
          timestamp: _formatTime(DateTime.now()),
        ),
      );
    } finally {
      if (mounted) setState(() => sending = false);
      if (!voiceService.isSpeaking) {
        unawaited(deviceService.setBackgroundResponseState(active: false));
      }
    }
  }

  bool _isCallGateAction(String actionCode) =>
      actionCode == 'CALL_PHONE' ||
      actionCode == 'WHATSAPP_CALL' ||
      actionCode == 'DIAL';

  String _buildCallSpokenPrompt(ActionSimulation sim) {
    final rawTarget = sim.targetResource.replaceAll(':video', '').trim();
    if (sim.actionCode == 'DIAL') {
      return 'Confirmar abrir discador para $rawTarget?';
    }
    if (sim.actionCode == 'WHATSAPP_CALL') {
      final isVideo = sim.targetResource.contains(':video');
      return isVideo
          ? 'Confirmar chamada de vídeo no WhatsApp para $rawTarget?'
          : 'Confirmar ligação no WhatsApp para $rawTarget?';
    }
    return 'Confirmar ligação para $rawTarget?';
  }

  Future<void> _runCallVoiceConfirmation({
    required ActionSimulation sim,
    required bool Function() isDialogOpen,
    required void Function(bool approved) resolveDialog,
  }) async {
    final prompt = _buildCallSpokenPrompt(sim);
    try {
      await voiceService
          .speak(prompt)
          .timeout(const Duration(seconds: 7), onTimeout: () {});
    } catch (_) {}
    if (!isDialogOpen() || voicePipeline.isCapturing) return;

    // Confirmação opcional por voz via microfone nativo + STT não-Google.
    try {
      final sttCfg = widget.sttService == null
          ? await providerStore.resolveSttConfig()
          : null;
      if (sttCfg != null && sttCfg.apiKey.trim().isEmpty) return;
      final hasPerm =
          await _audioCaptureSource.hasPermission().catchError((_) => false);
      if (!hasPerm || !isDialogOpen()) return;

      final vad = VadSegmenter.adaptive(
        sampleRate: 16000,
        profile: vadProfile,
        silenceHangover: const Duration(milliseconds: 550),
      );
      final pcmCompleter = Completer<Uint8List?>();
      final fallbackBuffer = BytesBuilder(copy: false);
      StreamSubscription<Uint8List>? sub;
      Timer? timeoutTimer;

      void finishCapture([Uint8List? segment]) {
        if (!pcmCompleter.isCompleted) {
          pcmCompleter.complete(segment);
        }
      }

      sub = _audioCaptureSource.frames.listen((frame) async {
        if (!isDialogOpen()) {
          finishCapture(null);
          return;
        }
        fallbackBuffer.add(frame);
        await for (final seg in vad.processFrame(frame)) {
          finishCapture(seg);
          break;
        }
      }, onError: (_) => finishCapture(null));

      timeoutTimer = Timer(const Duration(seconds: 5), () {
        finishCapture(
          vad.isInSpeech && fallbackBuffer.length > 3200
              ? fallbackBuffer.takeBytes()
              : null,
        );
      });

      Uint8List? pcm;
      try {
        await _audioCaptureSource.start(sampleRate: 16000);
        if (!isDialogOpen()) {
          finishCapture(null);
        }
        pcm = await pcmCompleter.future;
      } finally {
        timeoutTimer.cancel();
        await sub.cancel();
        try {
          await _audioCaptureSource.stop();
        } catch (_) {}
      }

      if (pcm == null || pcm.isEmpty || !isDialogOpen()) return;
      final sttClient = widget.sttService ?? GroqWhisperSttService();
      final sttRes = await sttClient.transcribe(
        pcm,
        sampleRate: 16000,
        prompt: 'sim, confirmar, pode ligar, não, cancelar',
      );
      if (!isDialogOpen() || !sttRes.hasText) return;
      final decision = VoiceConfirmationParser.parse(sttRes.text!);
      if (decision != null && isDialogOpen()) {
        resolveDialog(decision);
      }
    } catch (_) {}
  }

  Future<bool> _confirmActionSimulation(ActionSimulation sim) async {
    if (!mounted) return false;
    final ledgerId = signalLedgerService.registerPendingApproval(
      simulation: sim,
      source: sim.actionCode.startsWith('PC_')
          ? SignalSourceKind.remoteCommand
          : SignalSourceKind.actionGate,
    );
    final isCallAction = _isCallGateAction(sim.actionCode);
    var dialogOpen = true;
    BuildContext? dialogCtx;
    final bool approved;
    if (!_isForegroundActive && dynamicIslandEnabled) {
      final confirmId = 'isl_${DateTime.now().microsecondsSinceEpoch}';
      final completer = Completer<bool>();
      _pendingIslandConfirmations[confirmId] = completer;
      unawaited(
        deviceService.requestDynamicIslandConfirmation(
          confirmId: confirmId,
          title: sim.actionCode,
          detail: '${sim.description} (${sim.targetResource})',
          critical: sim.riskLevel == RiskLevel.critical,
          requiresBiometric: sim.riskLevel == RiskLevel.critical,
        ),
      );
      approved = await completer.future.timeout(
        const Duration(seconds: 25),
        onTimeout: () {
          _pendingIslandConfirmations.remove(confirmId);
          unawaited(deviceService.dismissDynamicIslandConfirmation(confirmId));
          return false;
        },
      );
    } else {
      if (isCallAction && isAudioOn && _isForegroundActive) {
        unawaited(
          _runCallVoiceConfirmation(
            sim: sim,
            isDialogOpen: () => dialogOpen && mounted,
            resolveDialog: (choice) {
              final ctx = dialogCtx;
              if (dialogOpen && ctx != null && ctx.mounted) {
                dialogOpen = false;
                Navigator.of(ctx).pop(choice);
              }
            },
          ),
        );
      }
      try {
        approved = await _confirmActionGate(
          title: 'ACTION GATE: ${sim.actionCode}',
          message:
              '${sim.description}\n\nImpacto: ${sim.estimatedImpact}\nAlvo: ${sim.targetResource}',
          confirmText: 'APROVAR',
          onDialogBuilt: (ctx) => dialogCtx = ctx,
        );
      } finally {
        dialogOpen = false;
        dialogCtx = null;
        if (isCallAction && isAudioOn) {
          unawaited(voiceService.stop().catchError((_) {}));
        }
      }
    }
    if (!approved && dynamicIslandEnabled) {
      unawaited(
        deviceService.showDynamicIslandBlocked(
          title: 'Negado',
          detail: sim.actionCode,
        ),
      );
    }
    await signalLedgerService.resolveApproval(
      ledgerId,
      approved: approved,
      outcomeSummary: approved
          ? 'Aprovado no ActionGate (${sim.actionCode})'
          : 'Recusado no ActionGate (${sim.actionCode})',
    );
    return approved;
  }

  Future<void> _captureVisionImage(String source) async {
    try {
      final attachment = await deviceService.captureVisionImage(source: source);
      if (!mounted) return;
      if (attachment == null) {
        ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(
            content: Text(
              'Captura de imagem cancelada.',
              style: TextStyle(fontSize: 11),
            ),
          ),
        );
        return;
      }
      setState(() => pendingVisionImage = attachment);
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(
            '📷 Imagem anexada (${attachment.width}x${attachment.height} · ${attachment.sizeKbLabel}). Digite sua pergunta ou toque em enviar.',
            style: const TextStyle(fontSize: 11),
          ),
        ),
      );
    } catch (e) {
      if (!mounted) return;
      _appendFeed(_FeedEntry(
        isUser: false,
        senderLabel: 'Visão Multimodal',
        text: 'Falha ao capturar imagem: $e',
        timestamp: _formatTime(DateTime.now()),
      ));
    }
  }

  Future<void> _openVisionPicker() async {
    if (!mounted) return;
    await showModalBottomSheet<void>(
      context: context,
      backgroundColor: const Color(0xFF111114),
      shape: const RoundedRectangleBorder(
        borderRadius: BorderRadius.vertical(top: Radius.circular(16)),
      ),
      builder: (ctx) => SafeArea(
        child: Padding(
          padding: const EdgeInsets.symmetric(vertical: 12, horizontal: 16),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              Text(
                'VISÃO MULTIMODAL (CÂMERA / GALERIA)',
                style: TextStyle(
                  color: _accent,
                  fontSize: 11,
                  fontWeight: FontWeight.bold,
                  letterSpacing: 1.0,
                ),
              ),
              const SizedBox(height: 8),
              ListTile(
                leading: const Icon(Icons.photo_camera, color: _rose),
                title: const Text(
                  'Capturar com a Câmera',
                  style: TextStyle(color: Colors.white, fontSize: 13),
                ),
                subtitle: const Text(
                  'OCR, QR Code, placas ou diagnóstico visual',
                  style: TextStyle(color: Color(0xFF9A9AA3), fontSize: 11),
                ),
                onTap: () {
                  Navigator.of(ctx).pop();
                  unawaited(_captureVisionImage('camera'));
                },
              ),
              ListTile(
                leading: const Icon(Icons.photo_library, color: _rose),
                title: const Text(
                  'Escolher da Galeria',
                  style: TextStyle(color: Colors.white, fontSize: 13),
                ),
                subtitle: const Text(
                  'Prints de tela ou fotos salvas',
                  style: TextStyle(color: Color(0xFF9A9AA3), fontSize: 11),
                ),
                onTap: () {
                  Navigator.of(ctx).pop();
                  unawaited(_captureVisionImage('gallery'));
                },
              ),
            ],
          ),
        ),
      ),
    );
  }

  Future<bool> _confirmActionGate({
    required String title,
    required String message,
    required String confirmText,
    void Function(BuildContext ctx)? onDialogBuilt,
  }) async {
    final result = await showDialog<bool>(
      context: context,
      builder: (ctx) {
        onDialogBuilt?.call(ctx);
        return AlertDialog(
        backgroundColor: const Color(0xFF18181D),
        title: Text(
          title,
          style: TextStyle(
            color: _accent,
            fontSize: 13,
            fontWeight: FontWeight.bold,
          ),
        ),
        content: Text(
          message,
          style: const TextStyle(color: Color(0xFFEEEEEE), fontSize: 11),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(ctx).pop(false),
            child: const Text('CANCELAR', style: TextStyle(color: _rose)),
          ),
          FilledButton(
            style: FilledButton.styleFrom(
              backgroundColor: _accent,
              foregroundColor: _onAccent,
            ),
            onPressed: () => Navigator.of(ctx).pop(true),
            child: Text(confirmText),
          ),
        ],
      );
      },
    );
    return result ?? false;
  }

  Future<void> _openVoiceSelector() async {
    await showVoiceSelectorSheet(
      context,
      voiceService: voiceService,
      audioInputService: _audioInputService,
      captureSource: _audioCaptureSource,
      unlockedProfiles: _unlocksState.unlockedWakeProfiles,
      onChanged: () {
        UltronTheme.setPersona(activePersona);
        if (mounted) {
          setState(() => selectedVoiceProfile = voiceService.profile);
        }
        unawaited(() async {
          try {
            final micSel = await _audioInputService.getPreferredInputDevice();
            if (mounted) {
              setState(() => selectedMicLabel = micSel.name);
            }
          } catch (_) {}
        }());
        unawaited(deviceService
            .setDynamicIslandAccent(activePersona.accentColor.toARGB32()));
        unawaited(_syncBackgroundVoiceConfig());
      },
    );
  }

  Future<bool> _setOfflineSentinelEnabled(bool next) async {
    if (next && voicePipeline.isContinuousEnabled) {
      await voicePipeline.stopContinuousListening();
    }
    if (next) {
      unawaited(_syncBackgroundVoiceConfig());
    }
    final requested = await deviceService.setAudioSentinel(next);
    var real = false;
    if (next) {
      final attempts = requested ? 16 : 12;
      final step = Duration(milliseconds: requested ? 250 : 500);
      for (var i = 0; i < attempts && !real; i++) {
        real = await deviceService.isAudioSentinelRunning();
        if (real) break;
        await Future<void>.delayed(step);
      }
      if (real) {
        real = await deviceService.isAudioSentinelRunning();
      }
    }
    if (!mounted) return real;
    setState(() => ecoVadSentinelRunning = real);
    if (next && !real) {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(
          content: Text(
            'Sentinela não confirmou captura do microfone. Conceda permissão e veja o diagnóstico em CELULAR.',
            style: TextStyle(fontSize: 11),
          ),
        ),
      );
    } else if (next && real) {
      final canOverlay = await deviceService.canDrawOverlays();
      if (!mounted) return real;
      if (!canOverlay) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(
            content: const Text(
              'Sentinela ativa. Ative "Aparecer sobre outros apps" para abrir WhatsApp/apps em 2º plano.',
              style: TextStyle(fontSize: 11),
            ),
            duration: const Duration(seconds: 6),
            action: SnackBarAction(
              label: 'ATIVAR',
              onPressed: () =>
                  unawaited(deviceService.requestOverlayPermission()),
            ),
          ),
        );
      } else {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(
            content: Text(
              'Palavra de ativação "${voiceService.wakeWordProfile.label}" ativa (1º e 2º plano).',
              style: const TextStyle(fontSize: 11),
            ),
            duration: const Duration(seconds: 2),
          ),
        );
      }
    }
    return real;
  }

  Future<void> _toggleContinuousListening() async {
    HapticFeedback.selectionClick();
    if (ecoVadSentinelRunning) {
      await _setOfflineSentinelEnabled(false);
      return;
    }
    if (voicePipeline.isContinuousEnabled) {
      await voicePipeline.stopContinuousListening();
      return;
    }
    await _setOfflineSentinelEnabled(true);
  }

  Future<void> _togglePushToTalk() async {
    HapticFeedback.lightImpact();
    if (voicePipeline.isPushToTalkActive) {
      await voicePipeline.stopPushToTalk();
      return;
    }
    final ok = await voicePipeline.startPushToTalk();
    if (!mounted || ok || voicePipeline.lastError == null) return;
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(content: Text(voicePipeline.lastError!)),
    );
  }

  Future<void> _runCommand(
    UltronCommand command, [
    String argument = '',
  ]) async {
    final now = DateTime.now();
    final timeStr = _formatTime(now);
    switch (command) {
      case UltronCommand.help:
        _setPanel(_ActivePanel.help);
        break;
      case UltronCommand.security:
        final arg = argument.trim().toLowerCase();
        if (arg == 'lock' || arg == 'travar' || arg == 'bloquear') {
          _lockSession();
          return;
        }
        final failures = await widget.vault.failureCount();
        final pinSet = await widget.vault.hasPin;
        final duressSet = await widget.vault.hasDuressPin;
        final storedNfc = await widget.vault.listNfcTags();
        final hwNfc = await NfcAuthService.instance.getStatus();
        if (!mounted) return;
        setState(() {
          authFailures = failures;
          hasPinConfigured = pinSet;
          hasDuressPinConfigured = duressSet;
          nfcTags = storedNfc;
          nfcStatus = hwNfc;
        });
        _setPanel(_ActivePanel.security);
        break;
      case UltronCommand.history:
        await _openHistory();
        break;
      case UltronCommand.memory:
        await Navigator.of(context).push(
          MaterialPageRoute(
            builder: (_) => MemorySettingsScreen(voiceService: voiceService),
          ),
        );
        if (mounted) {
          setState(() => selectedVoiceProfile = voiceService.profile);
        }
        unawaited(_syncBackgroundVoiceConfig());
        break;
      case UltronCommand.desktop:
        final desktopAllowed = await _elevateSessionTo(
          AccessLevel.sovereign,
          'Acesso à aba Desktop e pareamento PC exige Biometria (Nível 3).',
        );
        if (!desktopAllowed || !mounted) return;
        await Navigator.of(context).push(
          MaterialPageRoute(
            builder: (_) => DesktopPairingScreen(
              pairingService: desktopPairing,
              actionsService: androidActions,
              deviceService: deviceService,
              onPairingChanged: () {
                desktopCommandListener.wakeUp();
                unawaited(
                  _verifyDesktopConnectionOnEntry(
                    showToastIfDisconnected: false,
                    forceCheck: true,
                  ),
                );
              },
            ),
          ),
        );
        desktopCommandListener.wakeUp();
        unawaited(
          _verifyDesktopConnectionOnEntry(
            showToastIfDisconnected: false,
            forceCheck: true,
          ),
        );
        break;
      case UltronCommand.settings:
        await _openSettings();
        break;
      case UltronCommand.device:
        await _refreshDeviceStatus();
        _setPanel(_ActivePanel.device);
        break;
      case UltronCommand.torch:
        final arg = argument.trim().toLowerCase();
        bool state;
        if (arg == 'on' || arg == 'ligar' || arg == '1') {
          state = await deviceService.setTorch(true);
        } else if (arg == 'off' || arg == 'desligar' || arg == '0') {
          state = await deviceService.setTorch(false);
        } else {
          state = await deviceService.toggleTorch();
        }
        if (mounted) setState(() => torchOn = state);
        _appendFeed(_FeedEntry(
          isUser: false,
          senderLabel: 'Hardware Bridge',
          text: '🔦 Lanterna: ${state ? 'LIGADA' : 'DESLIGADA'}.',
          timestamp: timeStr,
        ));
        break;
      case UltronCommand.skills:
        final res = await deviceService.tryExecuteNaturalCommand(
          argument.isEmpty ? 'listar skills' : 'executar skill $argument',
          confirmAction: _confirmActionSimulation,
        );
        if (res != null) {
          _appendFeed(_FeedEntry(
            isUser: false,
            senderLabel: 'Skill Engine (.md)',
            text: res.message,
            timestamp: timeStr,
          ));
          if (res.speakText != null) {
            await voiceService.speak(res.speakText!);
          }
        } else {
          _appendFeed(_FeedEntry(
            isUser: false,
            senderLabel: 'Skill Engine (.md)',
            text:
                'Skill "$argument" não encontrada em Skills/. Use /skills para listar as disponíveis.',
            timestamp: timeStr,
          ));
        }
        break;
      case UltronCommand.note:
        if (argument.isEmpty) {
          _appendFeed(_FeedEntry(
            isUser: false,
            senderLabel: 'Obsidian Vault',
            text: 'Uso: /note <texto da nota> (ex.: /note revisar telemetria)',
            timestamp: timeStr,
          ));
        } else {
          await _saveQuickObsidianNote(argument);
        }
        break;
      case UltronCommand.vault:
        final obs = await ObsidianService.openDefaultVault();
        final trimmedArg = argument.trim();
        final lowerArg = trimmedArg.toLowerCase();
        if (trimmedArg.isEmpty) {
          final opened = await deviceService.openObsidianVault();
          _appendFeed(_FeedEntry(
            isUser: false,
            senderLabel: 'Segundo Cérebro',
            text: opened
                ? 'Cofre Obsidian aberto no app oficial!\nLocal: ${obs.vaultPath}'
                : 'Cofre Segundo Cérebro: ${obs.vaultPath}\nUse /note <texto> para o Diário ou "ideia: <texto>" para o Inbox.',
            timestamp: timeStr,
          ));
        } else if (lowerArg == 'status') {
          final status = await deviceService.getObsidianStatus();
          _appendFeed(_FeedEntry(
            isUser: false,
            senderLabel: 'Segundo Cérebro',
            text: status.formatSummary(),
            timestamp: timeStr,
          ));
        } else if (lowerArg == 'notas' || lowerArg.startsWith('notas ')) {
          final folder = trimmedArg.length > 5
              ? trimmedArg.substring(5).trim()
              : '';
          final res = await deviceService.tryExecuteNaturalCommand(
            folder.isEmpty ? 'listar notas' : 'listar notas $folder',
            confirmAction: _confirmActionSimulation,
          );
          if (res != null) {
            _appendFeed(_FeedEntry(
              isUser: false,
              senderLabel: 'Segundo Cérebro',
              text: res.message,
              timestamp: timeStr,
            ));
          }
        } else if (lowerArg.startsWith('ler ')) {
          final noteTarget = trimmedArg.substring(4).trim();
          final res = await deviceService.tryExecuteNaturalCommand(
            'ler nota $noteTarget',
            confirmAction: _confirmActionSimulation,
          );
          if (res != null) {
            _appendFeed(_FeedEntry(
              isUser: false,
              senderLabel: 'Segundo Cérebro',
              text: res.message,
              timestamp: timeStr,
            ));
          }
        } else if (lowerArg.startsWith('anexar ')) {
          final spec = trimmedArg.substring(7).trim();
          final res = await deviceService.tryExecuteNaturalCommand(
            'anexar na nota $spec',
            confirmAction: _confirmActionSimulation,
          );
          if (res != null) {
            _appendFeed(_FeedEntry(
              isUser: false,
              senderLabel: 'Segundo Cérebro',
              text: res.message,
              timestamp: timeStr,
            ));
          }
        } else if (lowerArg == 'tarefas' || lowerArg.startsWith('tarefas ')) {
          final sub = trimmedArg.length > 7
              ? trimmedArg.substring(7).trim()
              : '';
          final phrase = sub.isEmpty
              ? 'listar tarefas do obsidian'
              : (sub.toLowerCase().startsWith('marcar ') ||
                      sub.toLowerCase().startsWith('desmarcar '))
                  ? '${sub.split(' ').first} tarefa ${sub.split(' ').skip(1).join(' ')}'
                  : 'alternar tarefa $sub';
          final res = await deviceService.tryExecuteNaturalCommand(
            phrase,
            confirmAction: _confirmActionSimulation,
          );
          if (res != null) {
            _appendFeed(_FeedEntry(
              isUser: false,
              senderLabel: 'Segundo Cérebro',
              text: res.message,
              timestamp: timeStr,
            ));
          }
        } else if (lowerArg.startsWith('verificar ') ||
            lowerArg.startsWith('aprovar ') ||
            lowerArg.startsWith('renovar ')) {
          final noteTarget = trimmedArg.split(RegExp(r'\s+')).skip(1).join(' ').trim();
          final res = await deviceService.tryExecuteNaturalCommand(
            'verificar nota $noteTarget',
            confirmAction: _confirmActionSimulation,
          );
          if (res != null) {
            _appendFeed(_FeedEntry(
              isUser: false,
              senderLabel: 'Segundo Cérebro (OKF)',
              text: res.message,
              timestamp: timeStr,
            ));
          }
        } else if (lowerArg == 'vencidas' ||
            lowerArg == 'obsoletas' ||
            lowerArg == 'revisar') {
          final res = await deviceService.tryExecuteNaturalCommand(
            'notas vencidas',
            confirmAction: _confirmActionSimulation,
          );
          if (res != null) {
            _appendFeed(_FeedEntry(
              isUser: false,
              senderLabel: 'Segundo Cérebro (OKF)',
              text: res.message,
              timestamp: timeStr,
            ));
          }
        } else {
          await _saveObsidianInbox(argument);
        }
        break;
      case UltronCommand.models:
        _appendFeed(_FeedEntry(
          isUser: false,
          senderLabel: 'Central de IA',
          text: 'Consultando modelos ativos no provedor...',
          timestamp: timeStr,
        ));
        try {
          final providers =
              (await providerStore.load()).where((p) => p.enabled).toList();
          if (providers.isEmpty) {
            _appendFeed(_FeedEntry(
              isUser: false,
              senderLabel: 'Central de IA',
              text: 'Nenhum provedor ativo configurado.',
              timestamp: timeStr,
            ));
          } else {
            final activeP = providers.first;
            final models = await activeP.fetchAvailableModels();
            final modelsList = models.take(15).map((m) => '• $m').join('\n');
            _appendFeed(_FeedEntry(
              isUser: false,
              senderLabel: 'Auto-Discovery (/models)',
              text:
                  'Modelos disponíveis em ${activeP.name} (${activeP.baseUrl}):\n$modelsList',
              timestamp: timeStr,
            ));
          }
        } catch (e) {
          _appendFeed(_FeedEntry(
            isUser: false,
            senderLabel: 'Central de IA',
            text: 'Falha ao consultar modelos: $e',
            timestamp: timeStr,
          ));
        }
        break;
      case UltronCommand.messages:
        final res =
            await deviceService.tryExecuteNaturalCommand('ler mensagens');
        await _refreshDeviceStatus();
        if (res != null) {
          _appendFeed(_FeedEntry(
            isUser: false,
            senderLabel: 'Sentinela de Mensagens',
            text: res.message,
            timestamp: timeStr,
          ));
          if (res.speakText != null) {
            await voiceService.speak(res.speakText!);
          }
        }
        break;
      case UltronCommand.reply:
        if (argument.isEmpty) {
          _appendFeed(_FeedEntry(
            isUser: false,
            senderLabel: 'Sentinela de Mensagens',
            text:
                'Uso: /reply <texto da resposta> ou "responder para Nome: <texto>"',
            timestamp: timeStr,
          ));
        } else {
          final res = await deviceService.tryExecuteNaturalCommand(
            'responder: $argument',
            confirmAction: _confirmActionSimulation,
          );
          if (res != null) {
            _appendFeed(_FeedEntry(
              isUser: false,
              senderLabel: 'Sentinela de Mensagens',
              text: res.message,
              timestamp: timeStr,
            ));
            if (res.speakText != null) {
              await voiceService.speak(res.speakText!);
            }
          }
        }
        break;
      case UltronCommand.killswitch:
        final ksElevated = await _elevateSessionTo(
          AccessLevel.sovereign,
          'Kill Switch remoto no PC exige Biometria (Nível 3) + confirmação.',
        );
        if (!ksElevated || !mounted) return;
        final sim = actionGate.simulate('KILL_SWITCH');
        final confirmed = await _confirmActionGate(
          title: '🚨 ${sim.description.toUpperCase()}',
          message:
              'Atenção Operador: ${sim.estimatedImpact} Alvo: ${sim.targetResource}. Confirmar execução tática?',
          confirmText: 'DISPARAR KILL SWITCH',
        );
        if (!confirmed) {
          await deviceService.recordAudit(
            actor: 'OPERATOR',
            action: 'KILL_SWITCH',
            target: sim.targetResource,
            status: 'DENIED',
            detail: 'Operador cancelou /killswitch no Action Gate',
          );
          _appendFeed(_FeedEntry(
            isUser: false,
            senderLabel: 'Action Gate',
            text: 'Operação de Kill Switch cancelada pelo Operador.',
            timestamp: timeStr,
          ));
          return;
        }
        final msg =
            await deviceService.triggerPcKillSwitch(reason: 'slash_killswitch');
        _appendFeed(_FeedEntry(
          isUser: false,
          senderLabel: 'Kill Switch',
          text: msg,
          timestamp: timeStr,
        ));
        _lockSession();
        break;
      case UltronCommand.voice:
        await _startVoiceInput();
        break;
      case UltronCommand.clear:
        final clearElevated = await _elevateSessionTo(
          AccessLevel.sovereign,
          'Expurgo irreversível do histórico exige Biometria (Nível 3) + confirmação.',
        );
        if (!clearElevated || !mounted) return;
        final sim = actionGate.simulate('CLEAR_HISTORY');
        final confirmed = await _confirmActionGate(
          title: 'EXPURGAR HISTÓRICO LOCAL',
          message:
              'Deseja limpar as mensagens da sessão atual? ${sim.estimatedImpact}',
          confirmText: 'EXPURGAR',
        );
        if (confirmed) {
          await ConversationHistory.instance.clear();
          await deviceService.recordAudit(
            actor: 'OPERATOR',
            action: 'CLEAR_HISTORY',
            target: 'SQLCipher',
            status: 'EXECUTED',
            detail: 'Histórico local expurgado via /clear',
          );
          if (!mounted) return;
          setState(() => feed = _buildDefaultFeed(activePersona));
          _appendFeed(_FeedEntry(
            isUser: false,
            senderLabel: 'Memória Local',
            text:
                'Histórico da sessão expurgado (RAM + Banco Criptografado SQLCipher).',
            timestamp: timeStr,
          ));
        } else {
          await deviceService.recordAudit(
            actor: 'OPERATOR',
            action: 'CLEAR_HISTORY',
            target: 'SQLCipher',
            status: 'DENIED',
            detail: 'Operador cancelou /clear no Action Gate',
          );
        }
        break;
      case UltronCommand.search:
        if (argument.isEmpty) {
          _appendFeed(_FeedEntry(
            isUser: false,
            senderLabel: 'RAG Obsidian (FTS5)',
            text: 'Uso: /buscar <termo ou tópico> (ex.: /buscar sensores)',
            timestamp: timeStr,
          ));
        } else {
          final hits = await deviceService.searchObsidianVault(
            argument,
            limit: 5,
          );
          if (hits.isEmpty) {
            _appendFeed(_FeedEntry(
              isUser: false,
              senderLabel: 'RAG Obsidian (FTS5)',
              text: '🔍 Nenhuma nota encontrada para "$argument".',
              timestamp: timeStr,
            ));
          } else {
            final summary = hits
                .map((h) => '• ${h.title} (${h.path})\n  ${h.snippet}')
                .join('\n\n');
            _appendFeed(_FeedEntry(
              isUser: false,
              senderLabel: 'RAG Obsidian (FTS5)',
              text:
                  '🔍 ${hits.length} resultado(s) para "$argument":\n\n$summary',
              timestamp: timeStr,
            ));
          }
        }
        break;
      case UltronCommand.vision:
        final argLower = argument.trim().toLowerCase();
        final source = argLower == 'galeria' ||
                argLower == 'gallery' ||
                argLower.startsWith('galeria ') ||
                argLower.startsWith('gallery ')
            ? 'gallery'
            : 'camera';
        if (argument.isEmpty ||
            argLower == 'camera' ||
            argLower == 'galeria' ||
            argLower == 'gallery') {
          await _captureVisionImage(source);
        } else {
          final prompt = source == 'gallery'
              ? argument.trim().replaceFirst(
                    RegExp(r'^(?:galeria|gallery)\s*', caseSensitive: false),
                    '',
                  )
              : argument.trim();
          await _captureVisionImage(source);
          if (pendingVisionImage != null && prompt.isNotEmpty) {
            commandController.text = prompt;
            await saveCommand();
          }
        }
        break;
      case UltronCommand.pc:
        final trimmedArg = argument.trim();
        if (trimmedArg.isEmpty) {
          _appendFeed(_FeedEntry(
            isUser: false,
            senderLabel: 'Bridge Desktop LAN',
            text: 'Uso de /pc (Requer Biometria • Nível 3):\n'
                '• /pc status: ping HMAC assinado no Desktop\n'
                '• /pc abrir <app>: solicita abertura de app no PC\n'
                '• /pc midia <play_pause|next|previous|mute>: controle de mídia\n'
                '• /pc copiar <texto> | /pc colar: área de transferência LAN\n'
                '• /pc skill <nome>: executa skill no Desktop\n'
                '• /pc termico: proteção térmica e telemetria CPU/GPU/RAM\n'
                '• /pc energia <high_performance|balanced|power_saver>: plano de energia\n'
                '• /pc volume_app [listar|<app> <0-100>]: mixer de volume por app\n'
                '• /pc travados: encerrar aplicativos travados\n'
                '• /pc backup: executar backup incremental\n'
                '• /pc limpar_disco: limpeza de temporários e cache\n'
                '• /pc ejetar_usb: ejetar unidade USB ociosa\n'
                '• /pc tool <nome_ferramenta>|[ALTO/CRITICO]|{json}: despachante genérico v3.0.0\n'
                '• Use /desktop para parear ou testar o endpoint LAN.',
            timestamp: timeStr,
          ));
          break;
        }
        final parsedPc = DesktopPairingService.parsePcCommandInput(trimmedArg);
        if (parsedPc == null) {
          _appendFeed(_FeedEntry(
            isUser: false,
            senderLabel: 'Bridge Desktop LAN',
            text: 'Subcomando /pc não reconhecido: "$trimmedArg".\n'
                'Use: /pc status | abrir | midia | copiar | colar | skill | termico | energia | volume_app | travados | backup | limpar_disco | ejetar_usb | tool',
            timestamp: timeStr,
          ));
          break;
        }
        final pcCmd = parsedPc.command;
        final pcArgs = parsedPc.args;
        if (pcCmd == 'PC_LIST_SKILLS') {
          final skills = await skillBridgeService.refreshPcSkills(
            confirmAction: _confirmActionSimulation,
          );
          final body = skills.isEmpty
              ? (skillBridgeService.lastStatusMessage ??
                  'Nenhuma skill retornada pelo Desktop.')
              : skills
                  .map(
                    (s) => s.description.isEmpty
                        ? '• ${s.id} (${s.title})'
                        : '• ${s.id} — ${s.description}',
                  )
                  .join('\n');
          _appendFeed(_FeedEntry(
            isUser: false,
            senderLabel: 'Skills do Desktop PC',
            text: body,
            timestamp: timeStr,
          ));
          break;
        }
        if (pcCmd == 'PC_SYNC_MOBILE_SKILLS') {
          final syncRes = await skillBridgeService.syncMobileSkillsToPc(
            mobileSkills,
            confirmAction: _confirmActionSimulation,
          );
          _appendFeed(_FeedEntry(
            isUser: false,
            senderLabel: 'Bridge de Skills (Celular ⇄ PC)',
            text: syncRes.sent
                ? '✅ ${mobileSkills.length} skill(s) local(is) sincronizada(s) com o Desktop.'
                : '⚠️ ${syncRes.error ?? 'Não foi possível sincronizar com o Desktop.'}',
            timestamp: timeStr,
          ));
          break;
        }
        if (pcCmd == 'PC_RUN_SKILL') {
          final skillQuery = '${pcArgs['skill'] ?? ''}'.trim();
          final res = await skillBridgeService.runPcSkill(
            skillQuery,
            argsText: pcArgs['args']?.toString(),
            confirmAction: _confirmActionSimulation,
          );
          if (res.sent) {
            signalLedgerService.recordCompletedDelivery(
              id: 'pc_skill:${DateTime.now().millisecondsSinceEpoch}',
              title: 'Skill PC: $skillQuery',
              subtitle: (res.responseBody ?? '').trim().isNotEmpty
                  ? res.responseBody!.trim()
                  : 'Executada no Desktop LAN',
              source: SignalSourceKind.desktopTask,
            );
          }
          final statusMsg = res.deniedByUser
              ? 'Skill /pc ($skillQuery) cancelada ou requer Biometria (Nível 3).'
              : res.sent
                  ? '⚡ Skill "$skillQuery" executada no PC (HTTP ${res.statusCode ?? 200})'
                      '${(res.responseBody ?? '').trim().isNotEmpty ? '\n${res.responseBody}' : ''}'
                  : 'Falha ao executar skill "$skillQuery" no PC: ${res.error ?? 'HTTP ${res.statusCode}'}';
          _appendFeed(_FeedEntry(
            isUser: false,
            senderLabel: 'Bridge de Skills (PC)',
            text: statusMsg,
            timestamp: timeStr,
          ));
          break;
        }
        String? delegatedLedgerId;
        if (pcCmd == 'PC_DELEGATE_TASK') {
          delegatedLedgerId = signalLedgerService.recordDesktopTaskDelegated(
            topic: '${pcArgs['query'] ?? pcArgs['objective'] ?? trimmedArg}',
          );
        }
        try {
          final res = await deviceService.sendDesktopBridgeCommand(
            command: pcCmd,
            args: pcArgs,
            confirmAction: _confirmActionSimulation,
            actor: 'OPERATOR',
          );
          if (delegatedLedgerId != null && (!res.sent || res.deniedByUser)) {
            signalLedgerService.completeDesktopTask(
              delegatedLedgerId,
              failed: true,
              resultSummary: res.deniedByUser
                  ? 'Delegação cancelada ou aguardando Biometria (Nível 3).'
                  : 'Falha no envio ao PC (${res.error ?? res.statusCode ?? '-'}).',
            );
          }
          final statusMsg = res.deniedByUser
              ? 'Comando /pc ($pcCmd) cancelado ou requer Biometria (Nível 3).'
              : res.sent
                  ? 'PC ($pcCmd) -> HTTP ${res.statusCode ?? 200}'
                      '${res.verifiedSignature ? ' [HMAC resposta verificado]' : ''}'
                      '${(res.responseBody ?? '').trim().isNotEmpty ? '\n${res.responseBody}' : ''}'
                  : 'Falha no /pc ($pcCmd): ${res.error ?? 'HTTP ${res.statusCode}'}';
          _appendFeed(_FeedEntry(
            isUser: false,
            senderLabel: 'Bridge Desktop LAN',
            text: statusMsg,
            timestamp: timeStr,
          ));
        } catch (e) {
          await deviceService.recordAudit(
            actor: 'OPERATOR',
            action: pcCmd,
            target: 'Desktop LAN',
            status: 'FAILED',
            detail: '$e',
          );
          _appendFeed(_FeedEntry(
            isUser: false,
            senderLabel: 'Bridge Desktop LAN',
            text: 'Falha no comando /pc ($pcCmd): $e',
            timestamp: timeStr,
          ));
        }
        break;
      case UltronCommand.lock:
        _lockSession();
        break;
      case UltronCommand.status:
        await _refreshDeviceStatus();
        final stat = deviceStatus;
        if (stat != null) {
          _appendFeed(_FeedEntry(
            isUser: false,
            senderLabel: 'Telemetria do Dispositivo',
            text: stat.formatSummary(),
            timestamp: timeStr,
          ));
        }
        break;
      case UltronCommand.calendar:
        final argLower = argument.trim().toLowerCase();
        if (argLower.isEmpty ||
            argLower == 'hoje' ||
            argLower == 'amanha' ||
            argLower == 'amanhã' ||
            argLower == 'semana') {
          final queryPhrase = argLower.isEmpty
              ? 'agenda de hoje'
              : argLower == 'semana'
                  ? 'agenda da semana'
                  : 'agenda de $argLower';
          final res = await deviceService.tryExecuteNaturalCommand(
            queryPhrase,
            confirmAction: _confirmActionSimulation,
          );
          if (res != null) {
            _appendFeed(_FeedEntry(
              isUser: false,
              senderLabel: 'Agenda Android (CalendarContract)',
              text: res.message,
              timestamp: timeStr,
            ));
            if (res.speakText != null && _isForegroundActive) {
              await voiceService.speak(res.speakText!);
            }
          }
        } else if (argLower.startsWith('cancelar ') ||
            argLower.startsWith('remover ')) {
          final target = argument
              .trim()
              .replaceFirst(
                RegExp(r'^(?:cancelar|remover)\s+', caseSensitive: false),
                '',
              )
              .trim();
          final res = await deviceService.tryExecuteNaturalCommand(
            'cancelar evento $target',
            confirmAction: _confirmActionSimulation,
          );
          if (res != null) {
            _appendFeed(_FeedEntry(
              isUser: false,
              senderLabel: 'Agenda Android (CalendarContract)',
              text: res.message,
              timestamp: timeStr,
            ));
            if (res.speakText != null && _isForegroundActive) {
              await voiceService.speak(res.speakText!);
            }
          }
        } else {
          final createSpec = argument.trim().replaceFirst(
                RegExp(r'^criar\s+', caseSensitive: false),
                '',
              );
          final res = await deviceService.tryExecuteNaturalCommand(
            'agendar $createSpec',
            confirmAction: _confirmActionSimulation,
          );
          if (res != null) {
            _appendFeed(_FeedEntry(
              isUser: false,
              senderLabel: 'Agenda Android (CalendarContract)',
              text: res.message,
              timestamp: timeStr,
            ));
            if (res.speakText != null && _isForegroundActive) {
              await voiceService.speak(res.speakText!);
            }
          }
        }
        break;
      case UltronCommand.briefing:
        final argTrim = argument.trim();
        final cityMatch = RegExp(
          r'^(?:cidade|local|city)\s+(.+)$',
          caseSensitive: false,
        ).firstMatch(argTrim);
        if (cityMatch != null) {
          final city = cityMatch.group(1)!.trim();
          await briefingService.savePreferredCity(city);
          _appendFeed(_FeedEntry(
            isUser: false,
            senderLabel: 'Briefing Executivo (P4)',
            text: '🌤️ Cidade padrão do Briefing salva: $city.',
            timestamp: timeStr,
          ));
        } else {
          await _runMorningBriefing(
            cityOverride: argTrim.isEmpty ? null : argTrim,
          );
        }
        break;
      case UltronCommand.audit:
        try {
          final audit = await AuditLogService.instance();
          final report = await audit.formatReport(limit: 18);
          _appendFeed(_FeedEntry(
            isUser: false,
            senderLabel: 'Auditoria SHA-256 (P5)',
            text: report,
            timestamp: timeStr,
          ));
        } catch (e) {
          _appendFeed(_FeedEntry(
            isUser: false,
            senderLabel: 'Auditoria SHA-256 (P5)',
            text: 'Falha ao carregar trilha de auditoria: $e',
            timestamp: timeStr,
          ));
        }
        break;
      case UltronCommand.undo:
        final undoRes = await deviceService.undoLastObsidianMutation();
        _appendFeed(_FeedEntry(
          isUser: false,
          senderLabel: 'Segundo Cérebro (UNDO)',
          text: undoRes.message,
          timestamp: timeStr,
        ));
        if (undoRes.undone) {
          unawaited(deviceService.playSoundCue('action_done'));
        }
        if (_isForegroundActive) {
          await voiceService.speak(
            undoRes.undone
                ? 'Última alteração no cofre desfeita.'
                : 'Não há alterações recentes para desfazer.',
          );
        }
        break;
      case UltronCommand.reminder:
        final argTrim = argument.trim();
        final argLower = argTrim.toLowerCase();
        final String naturalPhrase;
        if (argTrim.isEmpty ||
            argLower == 'listar' ||
            argLower == 'list' ||
            argLower == 'pendentes') {
          naturalPhrase = 'listar lembretes';
        } else if (argLower.startsWith('cancelar ') ||
            argLower.startsWith('remover ')) {
          final target = argTrim.replaceFirst(
            RegExp(r'^(?:cancelar|remover)\s+', caseSensitive: false),
            '',
          );
          naturalPhrase = 'cancelar lembrete $target';
        } else {
          naturalPhrase = 'criar lembrete $argTrim';
        }
        final remRes = await deviceService.tryExecuteNaturalCommand(
          naturalPhrase,
          confirmAction: _confirmActionSimulation,
        );
        if (remRes != null) {
          _appendFeed(_FeedEntry(
            isUser: false,
            senderLabel: 'Lembretes (AlarmManager)',
            text: remRes.message,
            timestamp: timeStr,
          ));
          if (remRes.speakText != null && _isForegroundActive) {
            await voiceService.speak(remRes.speakText!);
          }
        }
        break;
      case UltronCommand.weather:
        final city = argument.trim();
        final wRes = await deviceService.tryExecuteNaturalCommand(
          city.isEmpty ? 'clima' : 'clima em $city',
          confirmAction: _confirmActionSimulation,
        );
        if (wRes != null) {
          _appendFeed(_FeedEntry(
            isUser: false,
            senderLabel: 'Meteorologia (wttr.in)',
            text: wRes.message,
            timestamp: timeStr,
          ));
          if (wRes.speakText != null && _isForegroundActive) {
            await voiceService.speak(wRes.speakText!);
          }
        }
        break;
      case UltronCommand.news:
        final topic = argument.trim();
        final nRes = await deviceService.tryExecuteNaturalCommand(
          topic.isEmpty ? 'notícias' : 'notícias sobre $topic',
          confirmAction: _confirmActionSimulation,
        );
        if (nRes != null) {
          _appendFeed(_FeedEntry(
            isUser: false,
            senderLabel: 'Notícias RSS',
            text: nRes.message,
            timestamp: timeStr,
          ));
          if (nRes.speakText != null && _isForegroundActive) {
            await voiceService.speak(nRes.speakText!);
          }
        }
        break;
      case UltronCommand.websearch:
        final q = argument.trim();
        if (q.isEmpty) {
          _appendFeed(_FeedEntry(
            isUser: false,
            senderLabel: 'WebInfoService',
            text: 'Uso: /pesquisar_web <consulta> (ex.: /pesquisar_web computação quântica)',
            timestamp: timeStr,
          ));
        } else {
          final wsRes = await deviceService.tryExecuteNaturalCommand(
            'pesquisar_web $q',
            confirmAction: _confirmActionSimulation,
          );
          if (wsRes != null) {
            _appendFeed(_FeedEntry(
              isUser: false,
              senderLabel: 'WebInfoService',
              text: wsRes.message,
              timestamp: timeStr,
            ));
            if (wsRes.speakText != null && _isForegroundActive) {
              await voiceService.speak(wsRes.speakText!);
            }
          }
        }
        break;
      case UltronCommand.flow:
        final argTrim = argument.trim();
        final argLower = argTrim.toLowerCase();
        String flowPhrase;
        if (argTrim.isEmpty || argLower == 'listar' || argLower == 'list') {
          flowPhrase = 'listar fluxos';
        } else if (WorkflowSchedulerService.parseNaturalScheduledAction(argTrim) !=
            null) {
          flowPhrase = argTrim;
        } else if (argLower.startsWith('criar ')) {
          flowPhrase = 'criar fluxo ${argTrim.substring(6).trim()}';
        } else if (argLower.startsWith('rodar ') ||
            argLower.startsWith('executar ')) {
          final rest = argTrim.replaceFirst(
            RegExp(r'^(?:rodar|executar)\s+', caseSensitive: false),
            '',
          );
          flowPhrase = 'executar fluxo $rest';
        } else if (argLower.startsWith('agendar ')) {
          flowPhrase = 'agendar fluxo ${argTrim.substring(8).trim()}';
        } else if (argLower.startsWith('excluir ') ||
            argLower.startsWith('remover ')) {
          final rest = argTrim.replaceFirst(
            RegExp(r'^(?:excluir|remover)\s+', caseSensitive: false),
            '',
          );
          flowPhrase = 'excluir fluxo $rest';
        } else {
          flowPhrase = 'executar fluxo $argTrim';
        }
        final fRes = await deviceService.tryExecuteNaturalCommand(
          flowPhrase,
          confirmAction: _confirmActionSimulation,
        );
        if (fRes != null) {
          _appendFeed(_FeedEntry(
            isUser: false,
            senderLabel: 'Workflow Scheduler',
            text: fRes.message,
            timestamp: timeStr,
          ));
          if (fRes.speakText != null && _isForegroundActive) {
            await voiceService.speak(fRes.speakText!);
          }
        }
        break;
      case UltronCommand.spotify:
        final argTrim = argument.trim();
        final argLower = argTrim.toLowerCase();
        String spPhrase;
        if (argTrim.isEmpty ||
            argLower == 'estado' ||
            argLower == 'status' ||
            argLower == 'state') {
          spPhrase = 'spotify estado';
        } else if (argLower == 'playlists' || argLower == 'listar playlists') {
          spPhrase = 'spotify playlists';
        } else if (argLower.startsWith('buscar ') ||
            argLower.startsWith('search ')) {
          final q = argTrim.replaceFirst(
            RegExp(r'^(?:buscar|search)\s+', caseSensitive: false),
            '',
          );
          spPhrase = 'spotify buscar $q';
        } else if (argLower.startsWith('tocar ') ||
            argLower.startsWith('play ')) {
          final q = argTrim.replaceFirst(
            RegExp(r'^(?:tocar|play)\s+', caseSensitive: false),
            '',
          );
          spPhrase = 'spotify tocar $q';
        } else if (argLower.startsWith('adicionar ')) {
          final spec = argTrim.substring('adicionar '.length).trim();
          spPhrase = 'spotify adicionar playlist $spec';
        } else {
          spPhrase = 'spotify tocar $argTrim';
        }
        final spRes = await deviceService.tryExecuteNaturalCommand(
          spPhrase,
          confirmAction: _confirmActionSimulation,
        );
        if (spRes != null) {
          _appendFeed(_FeedEntry(
            isUser: false,
            senderLabel: 'Spotify Web API',
            text: spRes.message,
            timestamp: timeStr,
          ));
          if (spRes.speakText != null && _isForegroundActive) {
            await voiceService.speak(spRes.speakText!);
          }
        }
        break;
      case UltronCommand.files:
        final fileRes = await deviceService.executeFileUtilityCommand(
          argument,
          confirmAction: _confirmActionSimulation,
        );
        _appendFeed(_FeedEntry(
          isUser: false,
          senderLabel: 'Utilitários de Arquivos (SAF)',
          text: fileRes.message,
          timestamp: timeStr,
        ));
        if (fileRes.speakText != null && _isForegroundActive) {
          await voiceService.speak(fileRes.speakText!);
        }
        break;
      case UltronCommand.mode:
        final arg = argument.trim();
        if (arg.isEmpty || arg.toLowerCase() == 'listar' || arg.toLowerCase() == 'list') {
          final list = TacticalMode.presets
              .map(
                (m) =>
                    '• **${m.id}** (${m.label})${m.id == activeTacticalMode.id ? ' ← ATIVO' : ''}'
                    '${m.vaultPathPrefix != null ? ' · Cofre `${m.vaultPathPrefix}/`' : ' · Cofre global'}',
              )
              .join('\n');
          _appendFeed(_FeedEntry(
            isUser: false,
            senderLabel: 'Modos Táticos',
            text: '🎯 **Modos Táticos Isolados:**\n$list\n\nUse `/modo <nome>` ou toque no badge `MODO` na barra de telemetria.',
            timestamp: timeStr,
          ));
        } else {
          final parsed = TacticalMode.parse(arg);
          if (parsed == null) {
            _appendFeed(_FeedEntry(
              isUser: false,
              senderLabel: 'Modos Táticos',
              text:
                  'Modo "$arg" não reconhecido. Opções: `geral`, `engenharia`, `estudos`, `treino`, `dev`, `musica`.',
              timestamp: timeStr,
            ));
          } else {
            await _switchTacticalMode(parsed);
          }
        }
        break;
      case UltronCommand.eletrica:
        final elRes = await deviceService.executeEletricaCommand(
          argument,
          confirmAction: _confirmActionSimulation,
        );
        _appendFeed(_FeedEntry(
          isUser: false,
          senderLabel: 'Projetista Elétrico (NBR 5410)',
          text: elRes.message,
          timestamp: timeStr,
        ));
        if (argument.trim().isNotEmpty) {
          unawaited(deviceService.playSoundCue('action_done'));
        }
        if (elRes.speakText != null && _isForegroundActive) {
          await voiceService.speak(elRes.speakText!);
        }
        break;
      case UltronCommand.research:
        await _runResearchCommand(argument, timeStr);
        break;
      case UltronCommand.opengym:
        final gymRes = await deviceService.executeOpenGymCommand(argument);
        _appendFeed(_FeedEntry(
          isUser: false,
          senderLabel: 'openGym (Modo Treino)',
          text: gymRes.message,
          timestamp: timeStr,
        ));
        if (gymRes.speakText != null && _isForegroundActive) {
          await voiceService.speak(gymRes.speakText!);
        }
        break;
      case UltronCommand.island:
        final argLower = argument.trim().toLowerCase();
        String msg;
        if (argLower == 'configurar' ||
            argLower == 'config' ||
            argLower == 'mover' ||
            argLower == 'posicao' ||
            argLower == 'posição') {
          final opened = await _configureDynamicIsland();
          msg = opened
              ? 'Modo de configuração da Ilha Dinâmica aberto. Arraste para o topo, laterais (em pé) ou qualquer ponto da tela e toque em Salvar posição.'
              : 'Permissão "Aparecer sobre outros apps" necessária para abrir o configurador da Ilha Dinâmica.';
        } else if (argLower == 'reset' || argLower == 'centralizar') {
          await deviceService.resetDynamicIslandConfig();
          msg = 'Posição da Ilha Dinâmica restaurada para o topo (câmera frontal).';
        } else if (argLower == 'status') {
          final cfg = await deviceService.getDynamicIslandConfig();
          final running = (cfg['enabled'] as bool?) ??
              await deviceService.isDynamicIslandRunning();
          final zone = (cfg['zoneLabel'] as String?) ?? 'Topo (Câmera)';
          final hideOnVideo = (cfg['hideOnVideo'] as bool?) ?? true;
          if (mounted) setState(() => dynamicIslandEnabled = running);
          msg = running
              ? 'Ilha Dinâmica ativa em: $zone. Ocultar em vídeos/tela cheia: ${hideOnVideo ? "Ativado" : "Desativado"}. Use `/ilha configurar` ou `/ilha video off|on`.'
              : 'Ilha Dinâmica está desativada. Use `/ilha on` ou `/ilha configurar`.';
        } else if (argLower == 'video off' ||
            argLower == 'video_off' ||
            argLower == 'mostrar_em_videos') {
          await deviceService.setDynamicIslandHideOnVideo(false);
          msg =
              'Ilha Dinâmica configurada para permanecer visível mesmo durante vídeos/tela cheia.';
        } else if (argLower == 'video on' ||
            argLower == 'video_on' ||
            argLower == 'ocultar_em_videos') {
          await deviceService.setDynamicIslandHideOnVideo(true);
          msg =
              'Proteção de vídeos ativada: a Ilha Dinâmica será ocultada automaticamente em vídeos, YouTube, Reels/TikTok, tela cheia e modo paisagem.';
        } else if (argLower == 'off' ||
            argLower == 'desligar' ||
            argLower == 'desativar') {
          await _toggleDynamicIsland(forceValue: false);
          msg = 'Ilha Dinâmica desativada.';
        } else if (argLower == 'on' ||
            argLower == 'ligar' ||
            argLower == 'ativar') {
          final ok = await _toggleDynamicIsland(forceValue: true);
          msg = ok
              ? 'Ilha Dinâmica (Expressive Cutout) ativada.'
              : 'Permissão "Aparecer sobre outros apps" pendente. Após conceder, execute `/ilha on` novamente.';
        } else {
          final ok = await _toggleDynamicIsland();
          msg = ok
              ? 'Ilha Dinâmica (Expressive Cutout) ativada.'
              : 'Ilha Dinâmica desativada (ou aguardando permissão de sobreposição).';
        }
        _appendFeed(_FeedEntry(
          isUser: false,
          senderLabel: 'Ilha Dinâmica',
          text: msg,
          timestamp: timeStr,
        ));
        break;
      case UltronCommand.plugins:
        _selectSection(UltronSection.plugins, closeDrawer: false);
        break;
      case UltronCommand.dj:
        final djRes = await deviceService.executeDjCommand(
          argument,
          mode: activeTacticalMode,
          nightFocusMode: nightFocusMode,
          confirmAction: _confirmActionSimulation,
        );
        _appendFeed(_FeedEntry(
          isUser: false,
          senderLabel: 'Curadoria Musical / DJ',
          text: djRes.message,
          timestamp: timeStr,
        ));
        if (djRes.speakText != null && _isForegroundActive) {
          await voiceService.speak(djRes.speakText!);
        }
        break;
      case UltronCommand.call:
        final callArg = argument.trim();
        if (callArg.isEmpty || callArg.toLowerCase() == 'whatsapp') {
          const promptMsg =
              '📞 Informe o contato ou número para ligar. Ex.: `/ligar Maria`, `/ligar 11999998888`, `/ligar_whatsapp João` ou `/ligar Ana pelo whatsapp em vídeo`.';
          _appendFeed(_FeedEntry(
            isUser: false,
            senderLabel: 'Telefone & WhatsApp',
            text: promptMsg,
            timestamp: timeStr,
          ));
          if (isAudioOn && _isForegroundActive) {
            await voiceService.speak('Informe o contato ou número para ligar.');
          }
          break;
        }
        final naturalCallText = callArg.toLowerCase().startsWith('whatsapp ')
            ? 'ligar pelo whatsapp para ${callArg.substring(9).trim()}'
            : 'ligar para $callArg';
        final callRes = await deviceService.tryExecuteNaturalCommand(
          naturalCallText,
          confirmAction: _confirmActionSimulation,
        );
        final replyText = callRes?.message ??
            '⚠️ Não consegui interpretar o alvo da ligação "$callArg".';
        _appendFeed(_FeedEntry(
          isUser: false,
          senderLabel: 'Telefone & WhatsApp',
          text: replyText,
          timestamp: timeStr,
        ));
        unawaited(
          ConversationHistory.instance.save(
            ChatMessage(
              id: null,
              conversationId: activeTacticalMode.conversationId,
              role: ChatRole.assistant,
              content: replyText,
              createdAt: now,
            ),
          ),
        );
        if (callRes?.speakText != null &&
            isAudioOn &&
            _isForegroundActive) {
          await voiceService.speak(callRes!.speakText!);
        }
        break;
    }
  }

  Future<void> _switchTacticalMode(TacticalMode mode) async {
    List<ChatMessage> saved = const [];
    try {
      saved = await ConversationHistory.instance.messages(
        conversationId: mode.conversationId,
        limit: 40,
      );
    } catch (_) {}
    if (!mounted) return;
    final scopeMsg = mode.vaultPathPrefix != null
        ? 'Memória filtrada em `${mode.vaultPathPrefix}/` e histórico isolado.'
        : 'Acesso global ao cofre Obsidian e todas as ferramentas.';
    final entry = _FeedEntry(
      isUser: false,
      senderLabel: 'Modo ${mode.label}',
      text: '🎯 Modo Tático **${mode.label}** ativado. $scopeMsg',
      timestamp: _formatTime(DateTime.now()),
    );
    setState(() {
      activeTacticalMode = mode;
      feed = saved.isNotEmpty
          ? [
              ...saved.map(
                (m) => _FeedEntry(
                  isUser: m.role == ChatRole.user,
                  senderLabel:
                      m.role == ChatRole.user ? 'OPERADOR' : activePersona.displayName,
                  text: m.content,
                  timestamp: _formatTime(m.createdAt.toLocal()),
                ),
              ),
              entry,
            ]
          : [entry];
    });
    _scrollToBottom();
  }

  Future<void> _showTacticalModePicker() async {
    final chosen = await showModalBottomSheet<TacticalMode>(
      context: context,
      backgroundColor: const Color(0xFF111114),
      shape: const RoundedRectangleBorder(
        borderRadius: BorderRadius.vertical(top: Radius.circular(14)),
      ),
      builder: (ctx) => SafeArea(
        child: Padding(
          padding: const EdgeInsets.all(14),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                'SELECIONAR MODO TÁTICO (HELPER ISOLADO)',
                style: TextStyle(
                  color: _accent,
                  fontSize: 11,
                  fontWeight: FontWeight.bold,
                  letterSpacing: 1.0,
                ),
              ),
              const SizedBox(height: 8),
              ...TacticalMode.presets.map((m) {
                final selected = m.id == activeTacticalMode.id;
                return ListTile(
                  dense: true,
                  contentPadding: const EdgeInsets.symmetric(horizontal: 6),
                  leading: Icon(
                    selected ? Icons.radio_button_checked : Icons.radio_button_off,
                    color: selected ? _accent : const Color(0xFF9A9AA3),
                    size: 18,
                  ),
                  title: Text(
                    m.label,
                    style: const TextStyle(
                      color: Colors.white,
                      fontSize: 13,
                      fontWeight: FontWeight.w600,
                    ),
                  ),
                  subtitle: Text(
                    '${m.description}${m.vaultPathPrefix != null ? ' (${m.vaultPathPrefix}/)' : ''}',
                    style: const TextStyle(
                      color: Color(0xFF9A9AA3),
                      fontSize: 10,
                    ),
                  ),
                  onTap: () => Navigator.of(ctx).pop(m),
                );
              }),
            ],
          ),
        ),
      ),
    );
    if (chosen != null && chosen.id != activeTacticalMode.id) {
      await _switchTacticalMode(chosen);
    }
  }

  Widget _buildCamouflageScreen() => Scaffold(
        backgroundColor: const Color(0xFF111114),
        appBar: AppBar(
          backgroundColor: const Color(0xFF18181D),
          title: const Text(
            'Bloco de Notas Pessoal',
            style: TextStyle(fontSize: 15, color: Colors.white70),
          ),
          actions: [
            IconButton(
              tooltip: 'Sair',
              onPressed: () => widget.gate.lock(),
              icon: const Icon(Icons.lock_outline, color: Colors.white54),
            ),
          ],
        ),
        body: ListView(
          padding: const EdgeInsets.all(16),
          children: const [
            Card(
              color: Color(0xFF18181D),
              child: ListTile(
                title: Text(
                  'Lista de Compras da Semana',
                  style: TextStyle(
                    color: Colors.white,
                    fontWeight: FontWeight.bold,
                    fontSize: 13,
                  ),
                ),
                subtitle: Text(
                  '• Café em grãos\n• Pão integral\n• Pilhas AA\n• Detergente neutro',
                  style: TextStyle(color: Colors.white70, fontSize: 12),
                ),
              ),
            ),
            SizedBox(height: 8),
            Card(
              color: Color(0xFF18181D),
              child: ListTile(
                title: Text(
                  'Leituras Recomendadas',
                  style: TextStyle(
                    color: Colors.white,
                    fontWeight: FontWeight.bold,
                    fontSize: 13,
                  ),
                ),
                subtitle: Text(
                  '• Arquitetura Limpa: Cap. 4\n• Revisar anotações da faculdade',
                  style: TextStyle(color: Colors.white70, fontSize: 12),
                ),
              ),
            ),
          ],
        ),
      );

  double _currentOrbEnergy() {
    if (nightFocusMode) return 0.12;
    if (geminiLiveService.state == GeminiLiveState.speaking ||
        voiceService.isSpeaking) {
      return 0.92;
    }
    if (geminiLiveService.isActive ||
        listeningVoice ||
        voicePipeline.isCapturing) {
      return (0.52 + speechRms * 0.6).clamp(0.38, 1.15);
    }
    if (sending || voicePipeline.isTranscribing) return 0.62;
    return 0.22;
  }

  String _currentAssistantStatus() {
    if (geminiLiveService.isActive) {
      return 'Gemini Live · ${geminiLiveService.state.label}';
    }
    if (voicePipeline.lastError != null && voicePipeline.lastError!.isNotEmpty) {
      return 'Atenção no áudio';
    }
    if (voicePipeline.isPushToTalkActive) return 'Gravando voz...';
    if (listeningVoice || voicePipeline.isCapturing) return 'Escutando...';
    if (voicePipeline.isTranscribing) return 'Transcrevendo...';
    if (sending) return 'Processando...';
    if (voiceService.isSpeaking) return 'Respondendo...';
    if (nightFocusMode) return 'Foco noturno';
    return 'Pronto';
  }

  String _currentVoiceTelemetryLabel() {
    if (listeningVoice || voicePipeline.isCapturing) return 'Ouvindo';
    if (voicePipeline.isTranscribing) return 'Transcrevendo';
    if (voiceService.isSpeaking) return 'Falando';
    if (!isAudioOn) return 'Mudo';
    if (voicePipeline.isContinuousEnabled || ecoVadSentinelRunning) {
      return 'Sentinela';
    }
    return 'Pronta';
  }

  Future<void> _openSignalLedgerSheet() async {
    HapticFeedback.selectionClick();
    await showSignalLedgerSheet(
      context,
      ledger: signalLedgerService,
      onOpenObsidianNote: (path) => _executeSlashFromSection('/vault ler $path'),
    );
  }

  Future<void> _openSkillBridgeSheet() async {
    HapticFeedback.selectionClick();
    await showSkillBridgeSheet(
      context,
      skillBridge: skillBridgeService,
      mobileSkills: mobileSkills,
      onRunPcSkill: _runPcSkillFromUi,
      onRefreshPcSkills: _refreshPcSkillsFromUi,
      onSyncMobileSkillsToPc: _syncMobileSkillsToPcFromUi,
      onExecuteMobileSkill: _executeSkillCard,
    );
  }

  Future<void> _runPcSkillFromUi(String skillId) async {
    HapticFeedback.mediumImpact();
    final res = await skillBridgeService.runPcSkill(
      skillId,
      confirmAction: _confirmActionSimulation,
    );
    if (!mounted) return;
    if (res.sent) {
      signalLedgerService.recordCompletedDelivery(
        id: 'pc_skill:${DateTime.now().millisecondsSinceEpoch}',
        title: 'Skill PC: $skillId',
        subtitle: (res.responseBody ?? '').trim().isNotEmpty
            ? res.responseBody!.trim()
            : 'Executada no Desktop LAN',
        source: SignalSourceKind.desktopTask,
      );
    }
    final msg = res.deniedByUser
        ? 'Execução cancelada ou requer Biometria (Nível 3).'
        : res.sent
            ? '⚡ Skill "$skillId" ativada no PC!'
            : 'Falha ao ativar "$skillId": ${res.error ?? 'HTTP ${res.statusCode ?? '-'}'}';
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text(msg, style: const TextStyle(fontSize: 11)),
        duration: const Duration(seconds: 3),
      ),
    );
  }

  Future<void> _refreshPcSkillsFromUi() async {
    HapticFeedback.selectionClick();
    await skillBridgeService.refreshPcSkills(
      confirmAction: _confirmActionSimulation,
    );
    if (!mounted) return;
    final msg = skillBridgeService.lastStatusMessage;
    if (msg != null && msg.isNotEmpty) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(msg, style: const TextStyle(fontSize: 11)),
          duration: const Duration(seconds: 2),
        ),
      );
    }
  }

  Future<void> _syncMobileSkillsToPcFromUi() async {
    HapticFeedback.mediumImpact();
    final res = await skillBridgeService.syncMobileSkillsToPc(
      mobileSkills,
      confirmAction: _confirmActionSimulation,
    );
    if (!mounted) return;
    final msg = res.sent
        ? '✅ ${mobileSkills.length} skill(s) do celular enviadas ao PC.'
        : '⚠️ ${res.error ?? 'Falha ao sincronizar com o PC.'}';
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text(msg, style: const TextStyle(fontSize: 11)),
        duration: const Duration(seconds: 3),
      ),
    );
  }

  Future<void> _showTelemetryBreakdownSheet() async {
    HapticFeedback.selectionClick();
    await showTelemetryBreakdownSheet(
      context,
      telemetry: sessionTelemetry,
    );
  }

  Future<void> _showNotificationsSheet() async {
    HapticFeedback.selectionClick();
    unawaited(_refreshDeviceStatus());
    await showModalBottomSheet<void>(
      context: context,
      backgroundColor: UltronColors.surface,
      shape: const RoundedRectangleBorder(
        borderRadius: BorderRadius.vertical(top: Radius.circular(20)),
        side: BorderSide(color: UltronColors.border),
      ),
      builder: (ctx) => SafeArea(
        child: Padding(
          padding: const EdgeInsets.fromLTRB(18, 16, 18, 20),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Row(
                mainAxisAlignment: MainAxisAlignment.spaceBetween,
                children: [
                  const Text(
                    'Notificações e avisos',
                    style: TextStyle(
                      color: UltronColors.textPrimary,
                      fontSize: 16,
                      fontWeight: FontWeight.w600,
                    ),
                  ),
                  IconButton(
                    onPressed: () => Navigator.of(ctx).pop(),
                    icon: const Icon(
                      Icons.close_rounded,
                      size: 20,
                      color: UltronColors.textSecondary,
                    ),
                  ),
                ],
              ),
              const SizedBox(height: 8),
              if (hasUpdate) ...[
                UltronActionTile(
                  icon: Icons.system_update_outlined,
                  title: 'Atualização disponível',
                  subtitle: 'Versão instalada: $installedVersion',
                  accentColor: _accent,
                  onTap: () {
                    Navigator.of(ctx).pop();
                    Navigator.of(context).push(
                      MaterialPageRoute(builder: (_) => const UpdateScreen()),
                    );
                  },
                ),
                const SizedBox(height: 10),
              ],
              if (!notificationSentinelEnabled)
                UltronActionTile(
                  icon: Icons.notifications_off_outlined,
                  title: 'Leitor de notificações desativado',
                  subtitle: 'Ative nas permissões do Android para resumir mensagens',
                  onTap: () {
                    Navigator.of(ctx).pop();
                    unawaited(deviceService.openNotificationListenerSettings());
                  },
                )
              else if (recentMessages.isEmpty)
                const Padding(
                  padding: EdgeInsets.symmetric(vertical: 16),
                  child: Text(
                    'Nenhuma notificação recente capturada.',
                    textAlign: TextAlign.center,
                    style: TextStyle(
                      color: UltronColors.textSecondary,
                      fontSize: 13,
                    ),
                  ),
                )
              else ...[
                ConstrainedBox(
                  constraints: const BoxConstraints(maxHeight: 240),
                  child: ListView.separated(
                    shrinkWrap: true,
                    itemCount: recentMessages.take(6).length,
                    separatorBuilder: (_, __) => const SizedBox(height: 8),
                    itemBuilder: (_, index) {
                      final msg = recentMessages[index];
                      return UltronActionTile(
                        icon: Icons.chat_bubble_outline_rounded,
                        title: '${msg.sender} (${msg.appLabel})',
                        subtitle: msg.text,
                        onTap: () {
                          Navigator.of(ctx).pop();
                          unawaited(_promptReplyToMessage(msg));
                        },
                      );
                    },
                  ),
                ),
                const SizedBox(height: 12),
                Row(
                  children: [
                    Expanded(
                      child: OutlinedButton.icon(
                        onPressed: () {
                          Navigator.of(ctx).pop();
                          unawaited(_readRecentMessagesAloud());
                        },
                        icon: const Icon(Icons.volume_up_outlined, size: 16),
                        label: const Text('Ler em voz alta'),
                      ),
                    ),
                    const SizedBox(width: 8),
                    Expanded(
                      child: FilledButton.icon(
                        onPressed: () {
                          Navigator.of(ctx).pop();
                          unawaited(_summarizeMessagesWithAi());
                        },
                        icon: const Icon(Icons.auto_awesome_outlined, size: 16),
                        label: const Text('Resumir'),
                      ),
                    ),
                  ],
                ),
              ],
            ],
          ),
        ),
      ),
    );
  }

  Widget _buildNavigationContent({required bool isDrawer}) =>
      UltronNavigationContent(
        selected: activeSection,
        onSelect: (section) => _selectSection(section, closeDrawer: isDrawer),
        versionLabel: installedVersion,
        accessBadge: widget.gate.levelBadge,
        hasBiometricAccess: widget.gate.hasBiometricAccess,
        hasUpdate: hasUpdate,
        onLock: () {
          if (isDrawer && (_scaffoldKey.currentState?.isDrawerOpen ?? false)) {
            Navigator.of(context).pop();
          }
          _lockSession();
        },
      );

  Widget _buildTopBar({required bool isWide}) {
    final continuousActive =
        voicePipeline.isContinuousEnabled || ecoVadSentinelRunning;
    final hasNotifBadge = hasUpdate || recentMessages.isNotEmpty;

    return Padding(
      padding: const EdgeInsets.fromLTRB(8, 4, 8, 4),
      child: SizedBox(
        height: 44,
        child: Row(
          children: [
            if (!isWide)
              IconButton(
                key: const Key('ultron_menu_button'),
                tooltip: 'Abrir menu',
                onPressed: () => _scaffoldKey.currentState?.openDrawer(),
                icon: const Icon(
                  Icons.menu_rounded,
                  size: 22,
                  color: UltronColors.textPrimary,
                ),
              )
            else
              const SizedBox(width: 10),
            Expanded(
              child: activeSection == UltronSection.home
                  ? GestureDetector(
                      onTap: _showTacticalModePicker,
                      child: FittedBox(
                        fit: BoxFit.scaleDown,
                        alignment: Alignment.centerLeft,
                        child: Row(
                          mainAxisSize: MainAxisSize.min,
                          children: [
                            Text(
                              activePersona.displayName,
                              style: const TextStyle(
                                color: UltronColors.textPrimary,
                                fontSize: 15,
                                fontWeight: FontWeight.w600,
                                letterSpacing: 1.0,
                              ),
                            ),
                            if (!activeTacticalMode.isGeneral) ...[
                              const SizedBox(width: 8),
                              Container(
                                padding: const EdgeInsets.symmetric(
                                  horizontal: 7,
                                  vertical: 2,
                                ),
                                decoration: BoxDecoration(
                                  color: _accentDark,
                                  borderRadius: BorderRadius.circular(6),
                                  border: Border.all(
                                    color: _accentBorder,
                                  ),
                                ),
                                child: Text(
                                  activeTacticalMode.shortLabel,
                                  style: const TextStyle(
                                    color: UltronColors.textPrimary,
                                    fontSize: 10.5,
                                    fontWeight: FontWeight.w600,
                                  ),
                                ),
                              ),
                            ],
                          ],
                        ),
                      ),
                    )
                  : Text(
                      showHelp ? 'Guia de comandos' : activeSection.label,
                      style: const TextStyle(
                        color: UltronColors.textPrimary,
                        fontSize: 16,
                        fontWeight: FontWeight.w600,
                      ),
                    ),
            ),
            if (activeSection == UltronSection.home) ...[
              IconButton(
                key: const Key('focus_mode_toggle_btn'),
                tooltip: 'Ativar Modo Foco (Minimalista + Shader)',
                onPressed: () => unawaited(_setFocusMode(true)),
                constraints: const BoxConstraints(minWidth: 34, minHeight: 34),
                padding: EdgeInsets.zero,
                icon: Icon(
                  Icons.auto_awesome_outlined,
                  size: 19,
                  color: _accent,
                ),
              ),
              IconButton(
                key: const Key('signal_ledger_top_button'),
                tooltip: 'Quadro Sinal vs. Ruído',
                onPressed: _openSignalLedgerSheet,
                constraints: const BoxConstraints(minWidth: 34, minHeight: 34),
                padding: EdgeInsets.zero,
                icon: Badge(
                  isLabelVisible: (signalLedgerService.activeCount +
                          signalLedgerService.pendingApprovalCount) >
                      0,
                  backgroundColor: signalLedgerService.pendingApprovalCount > 0
                      ? UltronColors.warning
                      : _accent,
                  smallSize: 7,
                  child: const Icon(
                    Icons.radar_rounded,
                    size: 20,
                    color: UltronColors.textSecondary,
                  ),
                ),
              ),
              IconButton(
                tooltip: 'Notificações e avisos',
                onPressed: _showNotificationsSheet,
                constraints: const BoxConstraints(minWidth: 34, minHeight: 34),
                padding: EdgeInsets.zero,
                icon: Badge(
                  isLabelVisible: hasNotifBadge,
                  backgroundColor: _accent,
                  smallSize: 7,
                  child: const Icon(
                    Icons.notifications_none_rounded,
                    size: 20,
                    color: UltronColors.textSecondary,
                  ),
                ),
              ),
              const SizedBox(width: 2),
              Tooltip(
                message: continuousActive
                    ? 'Desativar escuta contínua ("${activePersona.displayName}")'
                    : 'Ativar escuta contínua ("${activePersona.displayName}")',
                child: Material(
                  color: continuousActive
                      ? _accentDark
                      : UltronColors.surface,
                  shape: RoundedRectangleBorder(
                    borderRadius: BorderRadius.circular(18),
                    side: BorderSide(
                      color: continuousActive
                          ? _accentBorder
                          : UltronColors.border,
                    ),
                  ),
                  clipBehavior: Clip.antiAlias,
                  child: InkWell(
                    onTap: sending ? null : _toggleContinuousListening,
                    child: Padding(
                      padding: const EdgeInsets.symmetric(
                        horizontal: 10,
                        vertical: 7,
                      ),
                      child: Row(
                        mainAxisSize: MainAxisSize.min,
                        children: [
                          Icon(
                            continuousActive
                                ? Icons.hearing
                                : Icons.hearing_disabled,
                            size: 16,
                            color: continuousActive
                                ? UltronColors.textPrimary
                                : UltronColors.textSecondary,
                          ),
                          const SizedBox(width: 5),
                          Container(
                            width: 6,
                            height: 6,
                            decoration: BoxDecoration(
                              shape: BoxShape.circle,
                              color: (continuousActive || listeningVoice)
                                  ? UltronColors.positive
                                  : UltronColors.textMuted,
                            ),
                          ),
                        ],
                      ),
                    ),
                  ),
                ),
              ),
            ] else if (activeSection == UltronSection.device) ...[
              IconButton(
                tooltip: 'Atualizar telemetria',
                onPressed: _refreshDeviceStatus,
                icon: const Icon(
                  Icons.refresh_rounded,
                  size: 20,
                  color: UltronColors.textSecondary,
                ),
              ),
            ] else if (activeSection == UltronSection.intelligence) ...[
              IconButton(
                tooltip: 'Configurações avançadas de IA',
                onPressed: _openSettings,
                icon: const Icon(
                  Icons.tune_rounded,
                  size: 20,
                  color: UltronColors.textSecondary,
                ),
              ),
            ] else if (showHelp) ...[
              TextButton(
                onPressed: () => setState(() => showHelp = false),
                child: const Text('Fechar'),
              ),
            ] else ...[
              IconButton(
                tooltip: 'Voltar para Início',
                onPressed: () => _selectSection(
                  UltronSection.home,
                  closeDrawer: false,
                ),
                icon: const Icon(
                  Icons.chat_bubble_outline_rounded,
                  size: 19,
                  color: UltronColors.textSecondary,
                ),
              ),
            ],
          ],
        ),
      ),
    );
  }

  Widget _buildActiveSectionBody() {
    if (showHelp) {
      return Padding(
        padding: const EdgeInsets.symmetric(horizontal: 14),
        child: _buildHelpPanel(),
      );
    }
    return switch (activeSection) {
      UltronSection.home => _buildMainPanel(),
      UltronSection.device => Padding(
          padding: const EdgeInsets.symmetric(horizontal: 14),
          child: _buildDevicePanel(),
        ),
      UltronSection.intelligence => Padding(
          padding: const EdgeInsets.symmetric(horizontal: 14),
          child: _buildProvidersPanel(),
        ),
      UltronSection.memory => MemorySection(
          quickNoteController: quickNoteController,
          mobileSkills: mobileSkills,
          onSaveDailyNote: _saveQuickObsidianNote,
          onSaveInbox: _saveObsidianInbox,
          onExecuteSkill: _executeSkillCard,
          onRunSlashCommand: _executeSlashFromSection,
          onOpenHistory: _openHistory,
          onOpenMemorySettings: () => _runCommand(UltronCommand.memory),
          onOpenSkillBridge: _openSkillBridgeSheet,
        ),
      UltronSection.engineering => EngineeringSection(
          onRunSlashCommand: _executeSlashFromSection,
        ),
      UltronSection.files => FilesSection(
          onRunSlashCommand: _executeSlashFromSection,
          pcLanConfigured: desktopConnectionStatus.isOnline,
        ),
      UltronSection.automation => AutomationSection(
          triageConfig: triageConfig,
          notificationPermissionGranted: notificationSentinelEnabled,
          onUpdateTriageConfig: (cfg) => unawaited(_updateTriageConfig(cfg)),
          onOpenNotificationAccessSettings: () =>
              unawaited(deviceService.openNotificationListenerSettings()),
          onRunSlashCommand: _executeSlashFromSection,
          signalLedger: signalLedgerService,
          onOpenSignalLedger: _openSignalLedgerSheet,
          workflowsRefreshNonce: _workflowsRefreshNonce,
          onLoadWorkflows: deviceService.listWorkflows,
          onCreateWorkflow: ({
            required String name,
            required String stepsPayload,
            required String scheduleSpec,
          }) async {
            await deviceService.createWorkflow(
              name: name,
              stepsPayload: stepsPayload,
              scheduleSpec: scheduleSpec,
            );
            if (mounted) {
              setState(() => _workflowsRefreshNonce++);
            }
          },
          onToggleWorkflowEnabled: (flowId, enabled) async {
            await deviceService.setWorkflowEnabled('$flowId', enabled);
            if (mounted) {
              setState(() => _workflowsRefreshNonce++);
            }
          },
          onDeleteWorkflow: (flowId) async {
            await deviceService.deleteWorkflow('$flowId');
            if (mounted) {
              setState(() => _workflowsRefreshNonce++);
            }
          },
          onRunWorkflowNow: (flowId) async {
            final res = await deviceService.runWorkflow(
              '$flowId',
              confirmAction: _confirmActionSimulation,
              isBackgroundTrigger: false,
            );
            signalLedgerService.recordWorkflowResult(res);
            if (!mounted) return;
            setState(() => _workflowsRefreshNonce++);
            _appendFeed(_FeedEntry(
              isUser: false,
              senderLabel: 'Workflow Scheduler',
              text: res.message,
              timestamp: _formatTime(DateTime.now()),
            ));
          },
          onCheckExactAlarms: deviceService.canScheduleExactAlarms,
          onOpenExactAlarmSettings: () =>
              unawaited(deviceService.openExactAlarmSettings()),
          onCheckAccessibility: deviceService.isAccessibilityAutomationEnabled,
          onOpenAccessibilitySettings: () =>
              unawaited(deviceService.openAccessibilitySettings()),
        ),
      UltronSection.desktop => DesktopSection(
          pcLanConfigured: pcLanConfigured,
          listenerRunning: desktopCommandListener.isRunning,
          connectionStatus: desktopConnectionStatus,
          checkingConnection: _checkingDesktopOnEntry,
          onVerifyConnection: () => _verifyDesktopConnectionOnEntry(
            showToastIfDisconnected: true,
            forceCheck: true,
          ),
          onOpenPairingScreen: () => _runCommand(UltronCommand.desktop),
          onRunSlashCommand: _executeSlashFromSection,
          signalLedger: signalLedgerService,
          onOpenSignalLedger: _openSignalLedgerSheet,
          skillBridge: skillBridgeService,
          mobileSkills: mobileSkills,
          onRunPcSkill: _runPcSkillFromUi,
          onRefreshPcSkills: _refreshPcSkillsFromUi,
          onSyncMobileSkillsToPc: _syncMobileSkillsToPcFromUi,
          onExecuteMobileSkill: _executeSkillCard,
        ),
      UltronSection.plugins => PluginsSection(
          dynamicIslandEnabled: dynamicIslandEnabled,
          onToggleDynamicIsland: () => unawaited(_toggleDynamicIsland()),
          onConfigureDynamicIsland: () => unawaited(_configureDynamicIsland()),
        ),
      UltronSection.security => Padding(
          padding: const EdgeInsets.symmetric(horizontal: 14),
          child: _buildSecurityPanel(),
        ),
      UltronSection.settings => SettingsSection(
          isAudioOn: isAudioOn,
          nightFocusMode: nightFocusMode,
          dynamicIslandEnabled: dynamicIslandEnabled,
          focusModeEnabled: focusModeEnabled,
          onToggleFocusMode: () => unawaited(_setFocusMode(!focusModeEnabled)),
          onOpenGestureConfig: _openGestureConfigSheet,
          quietHoursEnabled: discreetState.quietHoursEnabled,
          quietStartHour: discreetState.quietStartHour,
          quietEndHour: discreetState.quietEndHour,
          onToggleQuietHours: () => unawaited(_toggleQuietHours()),
          onCycleQuietHours: () => unawaited(_cycleQuietHoursPreset()),
          selectedMicLabel: selectedMicLabel,
          selectedVoiceProfile: selectedVoiceProfile,
          activePersona: activePersona,
          unlockedPersonas: _unlocksState.unlockedWakeProfiles
              .map(AssistantPersona.forWakeProfile)
              .toList(growable: false),
          onReplaySynthesis: _unlocksState.canReplaySynthesis
              ? () => unawaited(_runVisionFusionSequence())
              : null,
          onResetSynthesis: _unlocksState.hasProfileSwitcher
              ? () => unawaited(_confirmAndResetSynthesis())
              : null,
          speechStyle: selectedSpeechStyle,
          vadProfile: vadProfile,
          vadHangoverMs: vadHangoverMs,
          vadNoiseFloorDb: voicePipeline.vadSegmenter.noiseFloorDb,
          vadStartThresholdDb:
              voicePipeline.vadSegmenter.effectiveStartThresholdDb,
          installedVersion: installedVersion,
          hasUpdate: hasUpdate,
          onToggleAudio: _toggleAudio,
          onToggleNightFocus: _toggleNightFocusMode,
          onToggleDynamicIsland: () => unawaited(_toggleDynamicIsland()),
          onConfigureDynamicIsland: () => unawaited(_configureDynamicIsland()),
          onSelectPersona: (p) => unawaited(_selectPersonaProfile(p)),
          onSelectSpeechStyle: (s) => unawaited(_selectSpeechStyle(s)),
          onSelectVadProfile: (p) => unawaited(_updateVadProfile(p)),
          onSelectVadHangoverMs: (ms) => unawaited(_updateVadHangoverMs(ms)),
          onOpenVoiceSelector: _openVoiceSelector,
          onOpenWakeDiagnostics: _showWakeWordDiagnostics,
          onOpenAiSettings: _openSettings,
          onOpenUpdates: () => Navigator.of(context).push(
            MaterialPageRoute(builder: (_) => const UpdateScreen()),
          ),
          onOpenHelp: () => setState(() => showHelp = true),
        ),
    };
  }

  Widget _buildFocusModeBody({required bool isWide}) {
    final pendingBytes = tryDecodeAttachmentPreview(pendingVisionImage?.base64);
    final pendingLabel = pendingVisionImage == null
        ? null
        : '${pendingVisionImage!.width}x${pendingVisionImage!.height} · ${pendingVisionImage!.sizeKbLabel}';
    return FocusModeWorkspace(
      activePersona: activePersona,
      unlockedPersonas: _unlocksState.unlockedWakeProfiles
          .map(AssistantPersona.forWakeProfile)
          .toList(growable: false),
      onSmartIslandSwipe: (dx, dy) {
        final res = _synthesisService.registerSmartIslandSwipe(dx: dx, dy: dy);
        if (mounted) setState(() {});
        return res;
      },
      isReadyForSecretHold: _synthesisService.isReadyForFinalSecretHold,
      onSmartIslandHoldComplete: () =>
          unawaited(_handleSmartIslandHoldComplete()),
      onReplaySynthesis: _unlocksState.canReplaySynthesis
          ? () => unawaited(_runVisionFusionSequence())
          : null,
      coreShaderProgram: widget.shaderProgram,
      fluidGridProgram: widget.fluidGridProgram,
      audioLevel: listeningVoice
          ? speechRms.clamp(0.0, 1.0)
          : (sending ? 0.35 : 0.0),
      sending: sending,
      listeningVoice: listeningVoice || voicePipeline.isPushToTalkActive,
      isSpeaking: voiceService.isSpeaking,
      discreetState: discreetState,
      gestureConfig: _gestureConfig,
      directionalGestureConfig: _directionalGestureConfig,
      onOpenVault: () => unawaited(_launchVaultPlugin()),
      executionRoute: _lastExecutionRoute,
      shockTrigger: _shaderShockCounter,
      activeCardIndex: _focusCardIndex,
      responses: feed
          .map(
            (e) => FocusResponseEntry(
              senderLabel: e.senderLabel,
              visualContent: e.text,
              timestamp: e.timestamp,
              spokenSummary: e.spokenSummary,
              isUser: e.isUser,
            ),
          )
          .toList(growable: false),
      commandController: commandController,
      commandFocusNode: _focusCommandFocusNode,
      pendingImageBytes: pendingBytes,
      pendingImageLabel: pendingLabel,
      onClearPendingImage: () => setState(() => pendingVisionImage = null),
      onPickImage: () => unawaited(_captureVisionImage('gallery')),
      onSubmitCommand: () {
        if (!sending) unawaited(saveCommand());
      },
      onToggleMic: () {
        if (!sending) unawaited(_startVoiceInput());
      },
      onOpenDrawer:
          isWide ? null : () => _scaffoldKey.currentState?.openDrawer(),
      onExitFocusMode: () => unawaited(_setFocusMode(false)),
      onOpenCard: (index) {
        final wasClosed = _focusCardIndex == null;
        setState(() => _focusCardIndex = index);
        if (wasClosed) {
          unawaited(
            VaultLauncherBridge.playSfx(
              event: 'cardOpen',
              activePersona: activePersona,
            ),
          );
        }
        if (index == 1 && deviceStatus == null) {
          unawaited(_refreshPhoneTelemetryForFocus());
        } else if (index == 2 && _knowledgeGraph.isEmpty) {
          unawaited(_refreshKnowledgeGraph());
        } else if (index == 3) {
          unawaited(_refreshShizukuStatus());
        } else if (index == 4 && _focusUpcomingEvents.isEmpty) {
          unawaited(_refreshFocusCalendar());
        }
      },
      onDismissCard: () {
        if (_focusCardIndex != null) {
          unawaited(
            VaultLauncherBridge.playSfx(
              event: 'cardDismiss',
              activePersona: activePersona,
            ),
          );
        }
        setState(() => _focusCardIndex = null);
      },
      onSelectPersona: (p) => unawaited(_selectPersonaProfile(p.wakeProfile)),
      onOpenGestureConfig: () => unawaited(_openGestureConfigSheet()),
      onToggleDiscreetMode: () => unawaited(_cycleDiscreetMode()),
      onStopSpeaking: () => unawaited(voiceService.stop()),
      deviceStatus: deviceStatus,
      desktopStatus: desktopConnectionStatus,
      pcLanConfigured: pcLanConfigured,
      pcTelemetrySummary: _pcTelemetrySummary,
      loadingPhoneTelemetry: _loadingPhoneTelemetry,
      loadingPcTelemetry: _loadingPcTelemetry,
      onRefreshPhoneTelemetry: () => unawaited(_refreshPhoneTelemetryForFocus()),
      onRefreshPcTelemetry: () => unawaited(_refreshPcTelemetryForFocus()),
      onOpenDesktopPairing: () => unawaited(_runCommand(UltronCommand.desktop)),
      knowledgeGraph: _knowledgeGraph,
      loadingGraph: _loadingGraph,
      focusedNodeQuery: _focusedNodeQuery,
      onRefreshGraph: () => unawaited(_refreshKnowledgeGraph()),
      onOpenVaultSettings: () => unawaited(_runCommand(UltronCommand.memory)),
      shizukuAvailability: _shizukuAvailability,
      onRefreshShizuku: () => unawaited(_refreshShizukuStatus()),
      onRequestShizukuPermission: () =>
          unawaited(_shizukuService.requestPermission()),
      onShizukuToggleWifi: (en) => unawaited(
        _executeShizukuVoiceCommand(
          ShizukuVoiceCommand(kind: 'wifi', enabled: en),
        ),
      ),
      onShizukuToggleBluetooth: (en) => unawaited(
        _executeShizukuVoiceCommand(
          ShizukuVoiceCommand(kind: 'bluetooth', enabled: en),
        ),
      ),
      onShizukuToggleRotationLock: (locked) => unawaited(
        _executeShizukuVoiceCommand(
          ShizukuVoiceCommand(kind: 'rotation_lock', enabled: locked),
        ),
      ),
      onShizukuMuteApp: (pkg, muted) => unawaited(
        _executeShizukuVoiceCommand(
          ShizukuVoiceCommand(
            kind: 'mute_notifications',
            packageOrApp: pkg,
            enabled: muted,
          ),
        ),
      ),
      onShizukuForceStop: (pkg) => unawaited(
        _executeShizukuVoiceCommand(
          ShizukuVoiceCommand(kind: 'force_stop', packageOrApp: pkg),
        ),
      ),
      upcomingEvents: _focusUpcomingEvents,
      onMediaAction: (act) => unawaited(deviceService.controlMedia(act)),
      onAdjustVolume: (dir) => unawaited(deviceService.adjustVolume(dir)),
      onSaveQuickNote: (note) => unawaited(_saveQuickObsidianNote(note)),
      onRefreshCalendar: () => unawaited(_refreshFocusCalendar()),
      onNavigateMaps: (dest) => unawaited(_navigateFocusMaps(dest)),
    );
  }

  @override
  Widget build(BuildContext context) {
    if (widget.gate.isDuressMode) {
      return _buildCamouflageScreen();
    }
    final isWide = MediaQuery.sizeOf(context).width >= 840;
    final renderFocus =
        focusModeEnabled && activeSection == UltronSection.home && !showHelp;

    final mainBody = renderFocus
        ? _buildFocusModeBody(isWide: isWide)
        : SafeArea(
            child: Column(
              children: [
                _buildTopBar(isWide: isWide),
                if (widget.gate.isAuthenticated &&
                    !_pcDisconnectedBannerDismissed &&
                    desktopConnectionStatus.state !=
                        DesktopConnectionState.online &&
                    activeSection != UltronSection.desktop)
                  _buildPcDisconnectedBanner(),
                Expanded(child: _buildActiveSectionBody()),
              ],
            ),
          );

    final rootBody = isWide
        ? Row(
            children: [
              SizedBox(
                width: 260,
                child: _buildNavigationContent(isDrawer: false),
              ),
              const VerticalDivider(
                width: 1,
                thickness: 1,
                color: UltronColors.borderSubtle,
              ),
              Expanded(child: mainBody),
            ],
          )
        : mainBody;

    return Scaffold(
      key: _scaffoldKey,
      backgroundColor: UltronColors.bg,
      resizeToAvoidBottomInset: !renderFocus,
      drawer: isWide
          ? null
          : Drawer(
              width: 276,
              backgroundColor: UltronColors.surface,
              shape: const RoundedRectangleBorder(
                borderRadius: BorderRadius.zero,
              ),
              child: _buildNavigationContent(isDrawer: true),
            ),
      body: Stack(
        children: [
          Positioned.fill(child: rootBody),
          if (_showCobaltGlitch)
            Positioned.fill(
              child: CobaltGlitchOverlay(
                onFinished: () {
                  if (mounted) setState(() => _showCobaltGlitch = false);
                },
              ),
            ),
          if (_showJarvisReboot)
            Positioned.fill(
              child: JarvisRebootOverlay(
                onComplete: () => unawaited(_completeJarvisUnlock()),
              ),
            ),
          if (_showVisionFusionFallback)
            Positioned.fill(
              child: VisionFusionOverlay(
                onComplete: () => unawaited(_finalizeVisionAwakening()),
              ),
            ),
        ],
      ),
    );
  }

  Widget _buildTelemetryBar() {
    final t = sessionTelemetry;
    final latStr = t.lastLatencyMs > 0 ? '${t.lastLatencyMs}ms' : '--';
    final voiceLabel = _currentVoiceTelemetryLabel();
    final providerShort = t.lastProvider.length > 16
        ? '${t.lastProvider.substring(0, 15)}…'
        : t.lastProvider;

    return Tooltip(
      message: 'Ver consumo e telemetria por provedor',
      child: Material(
        color: Colors.transparent,
        borderRadius: BorderRadius.circular(10),
        clipBehavior: Clip.antiAlias,
        child: InkWell(
          key: const Key('cockpit_telemetry_bar_tap'),
          onTap: _showTelemetryBreakdownSheet,
          child: Container(
            key: const Key('cockpit_telemetry_bar'),
            padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
            child: Center(
              child: SingleChildScrollView(
                scrollDirection: Axis.horizontal,
                child: Row(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    GestureDetector(
                      key: const Key('cockpit_mode_chip'),
                      onTap: _showTacticalModePicker,
                      child: _telemetryDatum(
                        label: 'Modo',
                        value: activeTacticalMode.shortLabel,
                        valueColor: activeTacticalMode.isGeneral
                            ? UltronColors.textSecondary
                            : _accent,
                      ),
                    ),
                    _telemetryDot(),
                    _telemetryDatum(
                      label: 'Brain',
                      value: providerShort,
                      valueColor: t.lastUsedFailover
                          ? UltronColors.warning
                          : UltronColors.textSecondary,
                    ),
                    _telemetryDot(),
                    _telemetryDatum(
                      label: 'Latência',
                      value: latStr,
                      valueColor: t.lastLatencyMs > 4000
                          ? UltronColors.warning
                          : UltronColors.textSecondary,
                    ),
                    _telemetryDot(),
                    _telemetryDatum(
                      label: 'Voz',
                      value: voiceLabel,
                      valueColor: (listeningVoice ||
                              voicePipeline.isContinuousEnabled ||
                              ecoVadSentinelRunning)
                          ? UltronColors.positive
                          : UltronColors.textSecondary,
                    ),
                    _telemetryDot(),
                    GestureDetector(
                      key: const Key('cockpit_discreet_chip'),
                      onTap: _cycleDiscreetMode,
                      onLongPress: _showDiscreetModeSheet,
                      child: _telemetryDatum(
                        label: 'Discreto',
                        value: discreetState.statusChipLabel,
                        valueColor: discreetState.effectiveSilent
                            ? UltronColors.warning
                            : UltronColors.textSecondary,
                      ),
                    ),
                    const SizedBox(width: 6),
                    const Icon(
                      Icons.analytics_outlined,
                      size: 13,
                      color: UltronColors.textMuted,
                    ),
                  ],
                ),
              ),
            ),
          ),
        ),
      ),
    );
  }

  Widget _telemetryDot() => const Padding(
        padding: EdgeInsets.symmetric(horizontal: 7),
        child: Text(
          '·',
          style: TextStyle(
            color: UltronColors.textMuted,
            fontSize: 11,
          ),
        ),
      );

  Widget _telemetryDatum({
    required String label,
    required String value,
    required Color valueColor,
  }) =>
      Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          Text(
            '$label: ',
            style: UltronTheme.mono.copyWith(
              color: UltronColors.textMuted,
              fontSize: 10.5,
            ),
          ),
          Text(
            value,
            style: UltronTheme.mono.copyWith(
              color: valueColor,
              fontSize: 10.5,
              fontWeight: FontWeight.w500,
            ),
          ),
        ],
      );

  Widget _buildMainPanel() => Padding(
        padding: const EdgeInsets.symmetric(horizontal: 14),
        child: Column(
          children: [
            // Área central dinâmica: Início limpo / Conversa / Palco / Tela Cheia
            Expanded(
              child: switch (stage) {
                CoreStage.center => _buildNormalStage(),
                CoreStage.corner => _buildPalcoStage(),
                CoreStage.hidden => _buildFullscreenStage(),
              },
            ),

            // Campo único de interação (texto, voz e imagem anexada)
            Container(
              padding: const EdgeInsets.fromLTRB(14, 6, 8, 6),
              decoration: BoxDecoration(
                color: UltronColors.surface,
                borderRadius: BorderRadius.circular(24),
                border: Border.all(
                  color: (listeningVoice || voicePipeline.isPushToTalkActive)
                      ? _accent
                      : UltronColors.border,
                ),
              ),
              child: Column(
                mainAxisSize: MainAxisSize.min,
                children: [
                  if (pendingVisionImage != null)
                    Container(
                      margin: const EdgeInsets.only(top: 4, bottom: 8),
                      padding: const EdgeInsets.symmetric(
                        horizontal: 8,
                        vertical: 6,
                      ),
                      decoration: BoxDecoration(
                        color: UltronColors.surfaceElevated,
                        borderRadius: BorderRadius.circular(12),
                        border: Border.all(color: _accentBorder),
                      ),
                      child: Row(
                        children: [
                          ClipRRect(
                            borderRadius: BorderRadius.circular(8),
                            child: Image.memory(
                              base64Decode(pendingVisionImage!.base64),
                              width: 40,
                              height: 40,
                              fit: BoxFit.cover,
                            ),
                          ),
                          const SizedBox(width: 10),
                          Expanded(
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                const Text(
                                  'Imagem anexada',
                                  style: TextStyle(
                                    color: UltronColors.textPrimary,
                                    fontSize: 12,
                                    fontWeight: FontWeight.w600,
                                  ),
                                ),
                                Text(
                                  '${pendingVisionImage!.width}x${pendingVisionImage!.height} · ${pendingVisionImage!.sizeKbLabel}',
                                  style: UltronTheme.mono.copyWith(
                                    color: UltronColors.textSecondary,
                                    fontSize: 10.5,
                                  ),
                                ),
                              ],
                            ),
                          ),
                          IconButton(
                            tooltip: 'Remover imagem anexada',
                            padding: EdgeInsets.zero,
                            constraints: const BoxConstraints(
                              minWidth: 32,
                              minHeight: 32,
                            ),
                            onPressed: () =>
                                setState(() => pendingVisionImage = null),
                            icon: const Icon(
                              Icons.close_rounded,
                              size: 18,
                              color: UltronColors.textSecondary,
                            ),
                          ),
                        ],
                      ),
                    ),
                  Row(
                    children: [
                      Expanded(
                        child: TextField(
                          controller: commandController,
                          enabled: !sending,
                          textInputAction: TextInputAction.send,
                          onSubmitted: (_) => saveCommand(),
                          style: const TextStyle(
                            color: UltronColors.textPrimary,
                            fontSize: 14,
                          ),
                          decoration: InputDecoration(
                            isDense: true,
                            filled: false,
                            border: InputBorder.none,
                            enabledBorder: InputBorder.none,
                            focusedBorder: InputBorder.none,
                            contentPadding:
                                const EdgeInsets.symmetric(vertical: 10),
                            hintText: voicePipeline.isPushToTalkActive
                                ? 'Gravando Push-to-Talk...'
                                : listeningVoice
                                    ? 'Ouvindo... toque no microfone para concluir'
                                    : sending
                                        ? 'Processando resposta...'
                                        : pendingVisionImage != null
                                            ? 'Pergunte sobre a imagem anexada...'
                                            : activePersona.inputPlaceholder,
                            hintStyle: TextStyle(
                              color: (listeningVoice ||
                                      voicePipeline.isPushToTalkActive)
                                  ? _accent
                                  : UltronColors.textMuted,
                              fontSize: 13.5,
                            ),
                          ),
                        ),
                      ),
                      const SizedBox(width: 4),
                      GestureDetector(
                        onLongPressStart: sending
                            ? null
                            : (_) async {
                                HapticFeedback.mediumImpact();
                                await voicePipeline.startPushToTalk();
                              },
                        onLongPressEnd: (_) async {
                          await voicePipeline.stopPushToTalk();
                        },
                        onLongPressCancel: () async {
                          await voicePipeline.stopPushToTalk();
                        },
                        child: IconButton(
                          tooltip: 'Falar por voz (segure para Push-to-Talk)',
                          onPressed: sending
                              ? null
                              : () => voicePipeline.isPushToTalkActive
                                  ? _togglePushToTalk()
                                  : _startVoiceInput(),
                          style: IconButton.styleFrom(
                            backgroundColor: (listeningVoice ||
                                    voicePipeline.isPushToTalkActive)
                                ? activePersona.accentDark
                                : Colors.transparent,
                            minimumSize: const Size(38, 38),
                            padding: EdgeInsets.zero,
                          ),
                          icon: Icon(
                            (listeningVoice || voicePipeline.isPushToTalkActive)
                                ? Icons.graphic_eq_rounded
                                : Icons.mic_none_rounded,
                            size: 20,
                            color: (listeningVoice ||
                                    voicePipeline.isPushToTalkActive)
                                ? activePersona.accentColor
                                : UltronColors.textSecondary,
                          ),
                        ),
                      ),
                      const SizedBox(width: 4),
                      Material(
                        color: sending
                            ? UltronColors.surfaceElevated
                            : activePersona.accentColor,
                        shape: const CircleBorder(),
                        clipBehavior: Clip.antiAlias,
                        child: InkWell(
                          onTap: sending ? null : saveCommand,
                          child: SizedBox(
                            width: 36,
                            height: 36,
                            child: Center(
                              child: sending
                                  ? SizedBox(
                                      width: 16,
                                      height: 16,
                                      child: CircularProgressIndicator(
                                        strokeWidth: 2,
                                        color: activePersona.accentColor,
                                      ),
                                    )
                                  : Icon(
                                      Icons.arrow_upward_rounded,
                                      size: 18,
                                      color: UltronTheme.onAccentFor(
                                        activePersona.accentColor,
                                      ),
                                    ),
                            ),
                          ),
                        ),
                      ),
                    ],
                  ),
                ],
              ),
            ),

            const SizedBox(height: 10),

            // Apenas 3 atalhos rápidos essenciais
            Row(
              children: [
                Expanded(
                  child: _HomeQuickAction(
                    icon: listeningVoice
                        ? Icons.graphic_eq_rounded
                        : Icons.mic_none_rounded,
                    label: listeningVoice ? 'Concluir' : 'Voz',
                    active: listeningVoice,
                    onTap: _startVoiceInput,
                    onLongPress: _openVoiceSelector,
                  ),
                ),
                const SizedBox(width: 8),
                Expanded(
                  child: _HomeQuickAction(
                    icon: Icons.center_focus_weak_rounded,
                    label: 'Visão',
                    active: pendingVisionImage != null,
                    onTap: _openVisionPicker,
                  ),
                ),
                const SizedBox(width: 8),
                Expanded(
                  child: _HomeQuickAction(
                    icon: Icons.devices_outlined,
                    label: 'Dispositivos',
                    active: false,
                    onTap: () => _selectSection(
                      UltronSection.device,
                      closeDrawer: false,
                    ),
                  ),
                ),
              ],
            ),

            const SizedBox(height: 4),

            // Telemetria compacta inferior (dados reais dos serviços)
            _buildTelemetryBar(),
          ],
        ),
      );

  Widget _buildNormalStage() {
    final hasConversation = feed.length > 1 || sending;
    final statusText = _currentAssistantStatus();
    final orbEnergy = _currentOrbEnergy();
    final keyboardOpen = MediaQuery.viewInsetsOf(context).bottom > 120;

    if (!hasConversation) {
      final idleSize = keyboardOpen ? 120.0 : 220.0;
      return Stack(
        fit: StackFit.expand,
        children: [
          Positioned.fill(
            child: IgnorePointer(
              child: CoreStarfieldBackdrop(
                active: stage != CoreStage.hidden,
                energy: orbEnergy,
                accentColor: activePersona.accentColor,
                starCount: keyboardOpen ? 46 : 82,
                nebulaIntensity: nightFocusMode ? 0.55 : 1.0,
                centerAlignment: const Alignment(0, -0.14),
              ),
            ),
          ),
          Center(
            child: SingleChildScrollView(
              padding: const EdgeInsets.symmetric(vertical: 12),
              child: Column(
                mainAxisSize: MainAxisSize.min,
                children: [
                  GestureDetector(
                    onTap: _startVoiceInput,
                    onLongPress: () => _setStage(CoreStage.corner),
                    child: AnimatedContainer(
                      duration: const Duration(milliseconds: 220),
                      curve: Curves.easeOutCubic,
                      width: idleSize,
                      height: idleSize,
                      child: CoreOrb(
                        stage: stage,
                        shaderProgram: widget.shaderProgram,
                        energy: orbEnergy,
                        accentColor: activePersona.accentColor,
                        coreProfile: activePersona.wakeProfile,
                      ),
                    ),
                  ),
                  const SizedBox(height: 14),
                  Text(
                    statusText,
                    style: TextStyle(
                      color: (listeningVoice || sending)
                          ? activePersona.accentColor
                          : UltronColors.textPrimary,
                      fontSize: 16,
                      fontWeight: FontWeight.w500,
                    ),
                  ),
                  const SizedBox(height: 6),
                  Text(
                    nightFocusMode
                        ? 'Modo sussurro ativo. Toque no núcleo para falar.'
                        : 'Toque no núcleo para falar ou envie um comando abaixo.',
                    textAlign: TextAlign.center,
                    style: const TextStyle(
                      color: UltronColors.textSecondary,
                      fontSize: 13,
                    ),
                  ),
                ],
              ),
            ),
          ),
        ],
      );
    }

    final chatOrbSize = keyboardOpen ? 84.0 : 176.0;

    return Column(
      children: [
        // Núcleo geodésico 3D sempre visível na tela do chat
        Padding(
          padding: const EdgeInsets.only(top: 2, bottom: 8),
          child: Stack(
            alignment: Alignment.center,
            children: [
              Positioned.fill(
                child: IgnorePointer(
                  child: CoreStarfieldBackdrop(
                    active: stage != CoreStage.hidden,
                    energy: orbEnergy,
                    accentColor: activePersona.accentColor,
                    starCount: keyboardOpen ? 28 : 48,
                    nebulaIntensity: nightFocusMode ? 0.45 : 0.85,
                  ),
                ),
              ),
              Column(
                mainAxisSize: MainAxisSize.min,
                children: [
                  GestureDetector(
                    onTap: _startVoiceInput,
                    onLongPress: () => _setStage(CoreStage.corner),
                    child: AnimatedContainer(
                      duration: const Duration(milliseconds: 220),
                      curve: Curves.easeOutCubic,
                      width: chatOrbSize,
                      height: chatOrbSize,
                      child: CoreOrb(
                        stage: stage,
                        shaderProgram: widget.shaderProgram,
                        energy: orbEnergy,
                        accentColor: activePersona.accentColor,
                        coreProfile: activePersona.wakeProfile,
                      ),
                    ),
                  ),
                  if (!keyboardOpen) ...[
                    const SizedBox(height: 2),
                    Text(
                      statusText,
                      style: TextStyle(
                        color: (listeningVoice || sending)
                            ? activePersona.accentColor
                            : UltronColors.textSecondary,
                        fontSize: 12,
                        fontWeight: FontWeight.w500,
                      ),
                    ),
                  ],
                ],
              ),
              Positioned(
                top: 0,
                right: 0,
                child: Row(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    if (voiceService.isSpeaking)
                      IconButton(
                        tooltip: 'Silenciar resposta',
                        visualDensity: VisualDensity.compact,
                        onPressed: () {
                          HapticFeedback.selectionClick();
                          voiceService.stop();
                        },
                        icon: Icon(
                          Icons.stop_circle_outlined,
                          size: 19,
                          color: _accent,
                        ),
                      ),
                    IconButton(
                      tooltip: 'Nova conversa limpa',
                      visualDensity: VisualDensity.compact,
                      onPressed: () {
                        HapticFeedback.selectionClick();
                        setState(() => feed = _buildDefaultFeed(activePersona));
                      },
                      icon: const Icon(
                        Icons.refresh_rounded,
                        size: 18,
                        color: UltronColors.textMuted,
                      ),
                    ),
                  ],
                ),
              ),
            ],
          ),
        ),

        // Feed limpo de mensagens
        Expanded(
          child: ListView.builder(
            controller: scrollController,
            padding: const EdgeInsets.only(bottom: 12),
            itemCount: feed.length + (sending ? 1 : 0),
            itemBuilder: (context, index) {
              if (index == feed.length) {
                return Padding(
                  padding:
                      const EdgeInsets.symmetric(vertical: 10, horizontal: 4),
                  child: Row(
                    children: [
                      SizedBox(
                        width: 14,
                        height: 14,
                        child: CircularProgressIndicator(
                          strokeWidth: 2,
                          color: _accent,
                        ),
                      ),
                      const SizedBox(width: 10),
                      const Text(
                        'Processando resposta...',
                        style: TextStyle(
                          color: UltronColors.textSecondary,
                          fontSize: 13,
                        ),
                      ),
                    ],
                  ),
                );
              }
              final msg = feed[index];
              // Oculta o placeholder inicial assim que a conversa real começa
              if (index == 0 &&
                  !msg.isUser &&
                  msg.timestamp == 'ONLINE' &&
                  feed.length > 1) {
                return const SizedBox.shrink();
              }
              return Align(
                alignment:
                    msg.isUser ? Alignment.centerRight : Alignment.centerLeft,
                child: GestureDetector(
                  onLongPress: () {
                    HapticFeedback.selectionClick();
                    Clipboard.setData(ClipboardData(text: msg.text));
                    ScaffoldMessenger.of(context).showSnackBar(
                      const SnackBar(
                        content: Text(
                          'Mensagem copiada para a área de transferência.',
                        ),
                        duration: Duration(seconds: 2),
                      ),
                    );
                  },
                  child: Container(
                    constraints: BoxConstraints(
                      maxWidth: MediaQuery.sizeOf(context).width * 0.85,
                    ),
                    margin: const EdgeInsets.only(bottom: 10),
                    padding: const EdgeInsets.symmetric(
                      horizontal: 14,
                      vertical: 11,
                    ),
                    decoration: BoxDecoration(
                      color: msg.isUser
                          ? UltronColors.surfaceElevated
                          : UltronColors.surface,
                      borderRadius: BorderRadius.circular(16),
                      border: Border.all(
                        color: msg.isUser
                            ? UltronColors.border
                            : UltronColors.borderSubtle,
                      ),
                    ),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Row(
                          mainAxisSize: MainAxisSize.min,
                          children: [
                            Text(
                              msg.isUser ? 'Você' : msg.senderLabel,
                              style: TextStyle(
                                color: msg.isUser
                                    ? UltronColors.textSecondary
                                    : UltronColors.textPrimary,
                                fontSize: 11,
                                fontWeight: FontWeight.w600,
                              ),
                            ),
                            const SizedBox(width: 8),
                            Text(
                              msg.timestamp,
                              style: UltronTheme.mono.copyWith(
                                color: UltronColors.textMuted,
                                fontSize: 10,
                              ),
                            ),
                          ],
                        ),
                        const SizedBox(height: 5),
                        Text(
                          msg.text,
                          style: const TextStyle(
                            color: UltronColors.textPrimary,
                            fontSize: 14,
                            height: 1.45,
                          ),
                        ),
                        if (!msg.isUser &&
                            msg.spokenSummary != null &&
                            msg.spokenSummary!.isNotEmpty) ...[
                          const SizedBox(height: 8),
                          Align(
                            alignment: Alignment.centerRight,
                            child: InkWell(
                              key: ValueKey('read_all_btn_$index'),
                              borderRadius: BorderRadius.circular(8),
                              onTap: () {
                                HapticFeedback.selectionClick();
                                if (voiceService.isSpeaking) {
                                  unawaited(voiceService.stop());
                                } else {
                                  unawaited(
                                    voiceService.speak(
                                      msg.text,
                                      maxSpokenChars: 2800,
                                      bypassDiscreetMode: true,
                                    ),
                                  );
                                }
                              },
                              child: Padding(
                                padding: const EdgeInsets.symmetric(
                                  horizontal: 6,
                                  vertical: 3,
                                ),
                                child: Row(
                                  mainAxisSize: MainAxisSize.min,
                                  children: [
                                    Icon(
                                      Icons.volume_up_outlined,
                                      size: 14,
                                      color: _accent,
                                    ),
                                    const SizedBox(width: 4),
                                    Text(
                                      'Ler tudo',
                                      style: TextStyle(
                                        color: _accent,
                                        fontSize: 11.5,
                                        fontWeight: FontWeight.w600,
                                      ),
                                    ),
                                  ],
                                ),
                              ),
                            ),
                          ),
                        ],
                      ],
                    ),
                  ),
                ),
              );
            },
          ),
        ),
      ],
    );
  }

  Widget _buildPalcoStage() => Column(
        children: [
          Expanded(
            child: Container(
              padding: const EdgeInsets.all(12),
              decoration: BoxDecoration(
                color: const Color(0xFF080808),
                borderRadius: BorderRadius.circular(16),
                border: Border.all(color: _border),
              ),
              child: ListView(
                children: [
                  Container(
                    padding: const EdgeInsets.only(bottom: 8),
                    decoration: const BoxDecoration(
                      border: Border(bottom: BorderSide(color: _border)),
                    ),
                    child: Row(
                      mainAxisAlignment: MainAxisAlignment.spaceBetween,
                      children: [
                        Row(
                          children: [
                            Icon(
                              Icons.description_outlined,
                              size: 13,
                              color: _accent,
                            ),
                            const SizedBox(width: 6),
                            Text(
                              'PALCO ATIVO',
                              style: TextStyle(
                                color: _accent,
                                fontSize: 10,
                                fontWeight: FontWeight.bold,
                              ),
                            ),
                          ],
                        ),
                        Row(
                          children: [
                            InkWell(
                              onTap: () => _setStage(CoreStage.hidden),
                              child: const Padding(
                                padding: EdgeInsets.all(4),
                                child: Icon(
                                  Icons.open_in_full,
                                  size: 14,
                                  color: Color(0xFF9A9AA3),
                                ),
                              ),
                            ),
                            const SizedBox(width: 4),
                            InkWell(
                              onTap: () => _setStage(CoreStage.center),
                              child: const Padding(
                                padding: EdgeInsets.all(4),
                                child: Icon(
                                  Icons.close,
                                  size: 15,
                                  color: Color(0xFF9A9AA3),
                                ),
                              ),
                            ),
                          ],
                        ),
                      ],
                    ),
                  ),
                  const SizedBox(height: 10),
                  const Text(
                    'Relatório de Telemetria e Comandos',
                    style: TextStyle(
                      color: Color(0xFFEEEEEE),
                      fontSize: 12,
                      fontWeight: FontWeight.bold,
                    ),
                  ),
                  const SizedBox(height: 4),
                  const Text(
                    'O Palco isola documentos e saídas sem abrir novas janelas. Toque nos comandos rápidos abaixo para executar localmente:',
                    style: TextStyle(
                      color: Color(0xFF9A9AA3),
                      fontSize: 11,
                      height: 1.4,
                    ),
                  ),
                  const SizedBox(height: 10),
                  GridView.count(
                    crossAxisCount: 2,
                    shrinkWrap: true,
                    physics: const NeverScrollableScrollPhysics(),
                    mainAxisSpacing: 8,
                    crossAxisSpacing: 8,
                    childAspectRatio: 2.3,
                    children: [
                      _QuickCommandCard(
                        command: '/help',
                        description: 'Ajuda de comandos',
                        onTap: () => _runCommand(UltronCommand.help),
                      ),
                      _QuickCommandCard(
                        command: '/security',
                        description: 'Status AuthGate',
                        onTap: () => _runCommand(UltronCommand.security),
                      ),
                      _QuickCommandCard(
                        command: '/history',
                        description: 'Ver mensagens',
                        onTap: () => _runCommand(UltronCommand.history),
                      ),
                      _QuickCommandCard(
                        command: '/settings',
                        description: 'Provedores e Release',
                        onTap: () => _runCommand(UltronCommand.settings),
                      ),
                    ],
                  ),
                  if (feed.isNotEmpty) ...[
                    const SizedBox(height: 12),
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
                            'ÚLTIMA SAÍDA (${feed.last.senderLabel}):',
                            style: const TextStyle(
                              color: _rose,
                              fontSize: 9,
                              fontWeight: FontWeight.bold,
                            ),
                          ),
                          const SizedBox(height: 4),
                          Text(
                            feed.last.text,
                            style: const TextStyle(
                              color: Color(0xFFEEEEEE),
                              fontSize: 11,
                              height: 1.4,
                            ),
                          ),
                        ],
                      ),
                    ),
                  ],
                ],
              ),
            ),
          ),
          const SizedBox(height: 6),
          Row(
            mainAxisAlignment: MainAxisAlignment.spaceBetween,
            children: [
              const Text(
                'Núcleo em modo sentinela (toque para restaurar)',
                style: TextStyle(
                  color: Color(0xFF686872),
                  fontSize: 10,
                ),
              ),
              GestureDetector(
                onTap: () => _setStage(CoreStage.center),
                child: SizedBox(
                  width: 76,
                  height: 76,
                  child: CoreOrb(
                    stage: stage,
                    shaderProgram: widget.shaderProgram,
                    energy: voiceService.isSpeaking ? 0.85 : 0.28,
                    accentColor: activePersona.accentColor,
                    coreProfile: activePersona.wakeProfile,
                  ),
                ),
              ),
            ],
          ),
        ],
      );

  Widget _buildFullscreenStage() => Container(
        padding: const EdgeInsets.all(14),
        decoration: BoxDecoration(
          color: const Color(0xFF18181D),
          borderRadius: BorderRadius.circular(16),
          border: Border.all(color: _border),
        ),
        child: Column(
          mainAxisAlignment: MainAxisAlignment.spaceBetween,
          children: [
            Container(
              padding: const EdgeInsets.only(bottom: 8),
              decoration: const BoxDecoration(
                border: Border(bottom: BorderSide(color: _border)),
              ),
              child: Row(
                mainAxisAlignment: MainAxisAlignment.spaceBetween,
                children: [
                  Text(
                    'MODO TELA CHEIA [FULLSCREEN]',
                    style: TextStyle(
                      color: _accent,
                      fontSize: 11,
                      fontWeight: FontWeight.bold,
                    ),
                  ),
                  InkWell(
                    onTap: () => _setStage(CoreStage.corner),
                    child: const Row(
                      children: [
                        Icon(
                          Icons.close_fullscreen,
                          size: 13,
                          color: Color(0xFF9A9AA3),
                        ),
                        SizedBox(width: 4),
                        Text(
                          'REDUZIR',
                          style: TextStyle(
                            color: Color(0xFF9A9AA3),
                            fontSize: 10,
                          ),
                        ),
                      ],
                    ),
                  ),
                ],
              ),
            ),
            Column(
              children: [
                const _TelemetryBox(
                  title: 'STATUS DO RENDERIZADOR:',
                  titleColor: _rose,
                  body:
                      'Núcleo descarregado da GPU (Ticker pausado). Consumo em repouso: 0.1%',
                ),
                const SizedBox(height: 10),
                _TelemetryBox(
                  title: 'FAILOVER DE PROVEDORES:',
                  titleColor: const Color(0xFF9A9AA3),
                  body:
                      'Ativo: $activeProviderUsed • Chave protegida no Keystore Android',
                ),
                const SizedBox(height: 10),
                _TelemetryBox(
                  title: 'ATUALIZAÇÃO GITHUB:',
                  titleColor: const Color(0xFF9A9AA3),
                  body:
                      'Versão instalada $installedVersion (${hasUpdate ? 'Nova release disponível' : 'Release verificado'})',
                ),
              ],
            ),
            SizedBox(
              width: double.infinity,
              child: FilledButton(
                onPressed: () => _setStage(CoreStage.center),
                style: FilledButton.styleFrom(
                  backgroundColor: _accent,
                  foregroundColor: _onAccent,
                  shape: RoundedRectangleBorder(
                    borderRadius: BorderRadius.circular(12),
                  ),
                ),
                child: const Text(
                  'RESTAURAR NÚCLEO AO CENTRO',
                  style: TextStyle(
                    fontSize: 11,
                    fontWeight: FontWeight.bold,
                  ),
                ),
              ),
            ),
          ],
        ),
      );

  Widget _buildSecurityPanel() {
    final pinLabel = hasPinConfigured == null
        ? 'Indisponível'
        : hasPinConfigured!
            ? 'Configurado (PBKDF2-SHA256)'
            : 'Não configurado';
    final duressLabel =
        hasDuressPinConfigured ? 'Ativo (Modo Camuflado)' : 'Não configurado';
    return Column(
      mainAxisAlignment: MainAxisAlignment.spaceBetween,
      children: [
        Expanded(
          child: ListView(
            padding: const EdgeInsets.symmetric(vertical: 12),
            children: [
              Container(
                padding: const EdgeInsets.all(14),
                decoration: BoxDecoration(
                  color: UltronColors.surface,
                  borderRadius: BorderRadius.circular(14),
                  border: Border.all(color: _border),
                ),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    const Text(
                      'STATUS DO AUTHGATE',
                      style: TextStyle(
                        color: UltronColors.textMuted,
                        fontSize: 11,
                        fontWeight: FontWeight.w600,
                        letterSpacing: 0.8,
                      ),
                    ),
                    const SizedBox(height: 8),
                    _SecurityRow(
                      label: 'Estado Atual:',
                      value: widget.gate.isAuthenticated
                          ? 'DESBLOQUEADO'
                          : 'BLOQUEADO',
                      valueColor: const Color(0xFF9A9AA3),
                    ),
                    const SizedBox(height: 6),
                    _SecurityRow(
                      label: 'Estágio de Acesso:',
                      value: widget.gate.levelBadge,
                      valueColor: widget.gate.hasBiometricAccess
                          ? const Color(0xFF22C55E)
                          : _rose,
                    ),
                    const SizedBox(height: 6),
                    _SecurityRow(
                      label: 'Cofre de PIN Principal:',
                      value: pinLabel,
                      valueColor: const Color(0xFFEEEEEE),
                    ),
                    const SizedBox(height: 6),
                    _SecurityRow(
                      label: 'PIN de Coação (Duress):',
                      value: duressLabel,
                      valueColor: hasDuressPinConfigured
                          ? const Color(0xFF9A9AA3)
                          : const Color(0xFF9A9AA3),
                    ),
                    const SizedBox(height: 6),
                    _SecurityRow(
                      label: 'Chaves NFC (Nível 2):',
                      value: nfcTags.isEmpty
                          ? 'Nenhuma cadastrada'
                          : '${nfcTags.length} tag(s) ativa(s)',
                      valueColor: nfcTags.isNotEmpty
                          ? const Color(0xFF22C55E)
                          : const Color(0xFF9A9AA3),
                    ),
                    const SizedBox(height: 6),
                    _SecurityRow(
                      label: 'Tentativas Falhas:',
                      value: '$authFailures',
                      valueColor: const Color(0xFFEEEEEE),
                    ),
                    if (!widget.gate.hasBiometricAccess) ...[
                      const SizedBox(height: 10),
                      SizedBox(
                        width: double.infinity,
                        child: OutlinedButton.icon(
                          onPressed: () => _elevateSessionTo(
                            AccessLevel.sovereign,
                            'Eleve para Nível 2 (NFC) ou Nível 3 (Biometria).',
                          ),
                          style: OutlinedButton.styleFrom(
                            foregroundColor: _rose,
                            side: const BorderSide(color: _border),
                            visualDensity: VisualDensity.compact,
                          ),
                          icon: const Icon(Icons.upgrade, size: 15),
                          label: const Text(
                            'ELEVAR ESTÁGIO DE SESSÃO',
                            style: TextStyle(
                              fontSize: 10,
                              fontWeight: FontWeight.bold,
                            ),
                          ),
                        ),
                      ),
                    ],
                  ],
                ),
              ),
              const SizedBox(height: 12),

              // NFC Key Configuration Card (Estágio 2)
              Container(
                padding: const EdgeInsets.all(14),
                decoration: BoxDecoration(
                  color: const Color(0xFF18181D),
                  borderRadius: BorderRadius.circular(12),
                  border: Border.all(color: _border),
                ),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    const Row(
                      children: [
                        Icon(Icons.nfc, size: 15, color: _rose),
                        SizedBox(width: 6),
                        Expanded(
                          child: Text(
                            'CHAVE FÍSICA NFC (NÍVEL 2) & REGRAS DOS 3 ESTÁGIOS',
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
                      '• Nível 1 (PIN): Ultron Base (chat, notas, hardware local).\n'
                      '• Nível 2 (NFC): libera WhatsApp/SMS/agenda/HTTP no celular (sem /pc e críticos).\n'
                      '• Nível 3 (Biometria): acesso total sem popup, só confirma críticos/autodestrutivos.',
                      style: TextStyle(
                        color: Color(0xFF9A9AA3),
                        fontSize: 10,
                        height: 1.4,
                      ),
                    ),
                    const SizedBox(height: 8),
                    _SecurityRow(
                      label: 'Chip NFC Android:',
                      value: !nfcStatus.available
                          ? 'Indisponível neste aparelho'
                          : (nfcStatus.enabled
                              ? 'Ativo e pronto'
                              : 'Desativado nas configurações'),
                      valueColor: nfcStatus.enabled
                          ? const Color(0xFF22C55E)
                          : const Color(0xFF9A9AA3),
                    ),
                    if (nfcStatus.available && !nfcStatus.enabled) ...[
                      const SizedBox(height: 6),
                      OutlinedButton.icon(
                        onPressed: () async {
                          await NfcAuthService.instance.openNfcSettings();
                        },
                        icon: const Icon(Icons.settings, size: 14),
                        label: const Text(
                          'ATIVAR NFC NO ANDROID',
                          style: TextStyle(fontSize: 10),
                        ),
                      ),
                    ],
                    if (nfcTags.isNotEmpty) ...[
                      const SizedBox(height: 8),
                      for (final tag in nfcTags)
                        Padding(
                          padding: const EdgeInsets.only(bottom: 4),
                          child: Row(
                            children: [
                              const Icon(
                                Icons.vpn_key_outlined,
                                size: 14,
                                color: _rose,
                              ),
                              const SizedBox(width: 6),
                              Expanded(
                                child: Text(
                                  '${tag.label} (****${tag.uidSuffix})',
                                  style: const TextStyle(
                                    color: Colors.white,
                                    fontSize: 11,
                                  ),
                                ),
                              ),
                              IconButton(
                                visualDensity: VisualDensity.compact,
                                tooltip: 'Remover tag NFC',
                                onPressed: () async {
                                  final ok = await _elevateSessionTo(
                                    AccessLevel.sovereign,
                                    'Remover chave NFC exige Biometria (Nível 3).',
                                  );
                                  if (!ok) return;
                                  await widget.vault.removeNfcTag(tag.id);
                                  final updated =
                                      await widget.vault.listNfcTags();
                                  if (!mounted) return;
                                  setState(() => nfcTags = updated);
                                },
                                icon: const Icon(
                                  Icons.delete_outline,
                                  size: 16,
                                  color: _rose,
                                ),
                              ),
                            ],
                          ),
                        ),
                    ],
                    const SizedBox(height: 8),
                    SizedBox(
                      width: double.infinity,
                      child: FilledButton.icon(
                        onPressed: _openNfcEnrollmentWizard,
                        style: FilledButton.styleFrom(
                          backgroundColor: _accent,
                          foregroundColor: _onAccent,
                          visualDensity: VisualDensity.compact,
                        ),
                        icon: const Icon(Icons.nfc, size: 15),
                        label: const Text(
                          'CADASTRAR NOVA CHAVE NFC',
                          style: TextStyle(
                            fontSize: 10.5,
                            fontWeight: FontWeight.bold,
                          ),
                        ),
                      ),
                    ),
                  ],
                ),
              ),
              const SizedBox(height: 12),

              // Duress PIN Configuration Card
              Container(
                padding: const EdgeInsets.all(14),
                decoration: BoxDecoration(
                  color: const Color(0xFF18181D),
                  borderRadius: BorderRadius.circular(12),
                  border: Border.all(color: _border),
                ),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    const Text(
                      'PIN DE COAÇÃO (DURESS PIN - MODO CAMUFLADO)',
                      style: TextStyle(
                        color: _rose,
                        fontSize: 11,
                        fontWeight: FontWeight.bold,
                      ),
                    ),
                    const SizedBox(height: 4),
                    const Text(
                      'Se digitado na tela de desbloqueio, limpa o histórico de conversas silenciosamente e abre um Bloco de Notas falso.',
                      style: TextStyle(
                        color: Color(0xFF9A9AA3),
                        fontSize: 10,
                        height: 1.4,
                      ),
                    ),
                    const SizedBox(height: 8),
                    Row(
                      children: [
                        Expanded(
                          child: TextField(
                            controller: duressPinController,
                            keyboardType: TextInputType.number,
                            obscureText: true,
                            maxLength: 8,
                            style: const TextStyle(
                              color: Colors.white,
                              fontSize: 12,
                            ),
                            decoration: const InputDecoration(
                              counterText: '',
                              isDense: true,
                              hintText: 'Novo PIN de Coação (4 a 8 dígitos)',
                              hintStyle: TextStyle(
                                color: Color(0xFF686872),
                                fontSize: 11,
                              ),
                            ),
                          ),
                        ),
                        const SizedBox(width: 8),
                        FilledButton(
                          onPressed: () async {
                            final bioOk = await _elevateSessionTo(
                              AccessLevel.sovereign,
                              'Alterar o PIN de Coação exige Biometria (Nível 3).',
                            );
                            if (!bioOk || !mounted) return;
                            final pin = duressPinController.text.trim();
                            try {
                              await widget.vault.setDuressPin(pin);
                              duressPinController.clear();
                              if (!mounted) return;
                              setState(() => hasDuressPinConfigured = true);
                              ScaffoldMessenger.of(context).showSnackBar(
                                const SnackBar(
                                  content: Text(
                                    'PIN de Coação configurado com sucesso.',
                                    style: TextStyle(fontSize: 11),
                                  ),
                                ),
                              );
                            } catch (e) {
                              if (!mounted) return;
                              final errMsg =
                                  e is ArgumentError ? '${e.message}' : '$e';
                              ScaffoldMessenger.of(context).showSnackBar(
                                SnackBar(
                                  content: Text(
                                    'Erro no PIN de Coação: $errMsg',
                                    style: const TextStyle(fontSize: 11),
                                  ),
                                ),
                              );
                            }
                          },
                          style: FilledButton.styleFrom(
                            backgroundColor: _crimson,
                            foregroundColor: const Color(0xFFEEEEEE),
                            visualDensity: VisualDensity.compact,
                          ),
                          child: const Text(
                            'SALVAR',
                            style: TextStyle(
                              fontSize: 10,
                              fontWeight: FontWeight.bold,
                            ),
                          ),
                        ),
                        if (hasDuressPinConfigured) ...[
                          const SizedBox(width: 6),
                          IconButton(
                            visualDensity: VisualDensity.compact,
                            tooltip: 'Remover PIN de Coação',
                            onPressed: () async {
                              final bioOk = await _elevateSessionTo(
                                AccessLevel.sovereign,
                                'Remover o PIN de Coação exige Biometria (Nível 3).',
                              );
                              if (!bioOk || !mounted) return;
                              await widget.vault.clearDuressPin();
                              if (!mounted) return;
                              setState(() => hasDuressPinConfigured = false);
                            },
                            icon: const Icon(
                              Icons.delete_outline,
                              size: 16,
                              color: Color(0xFF9A9AA3),
                            ),
                          ),
                        ],
                      ],
                    ),
                  ],
                ),
              ),
              const SizedBox(height: 12),

              // Immutable Audit Log Card (P5)
              Container(
                padding: const EdgeInsets.all(14),
                decoration: BoxDecoration(
                  color: const Color(0xFF18181D),
                  borderRadius: BorderRadius.circular(12),
                  border: Border.all(color: _border),
                ),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      'LOG IMUTÁVEL DE AUDITORIA (SHA-256 • P5)',
                      style: TextStyle(
                        color: _accent,
                        fontSize: 11,
                        fontWeight: FontWeight.bold,
                      ),
                    ),
                    const SizedBox(height: 4),
                    const Text(
                      'Cadeia criptográfica append-only de todas as ações sensíveis, Kill Switches, /pc e webhooks HTTP em Skills/*.md.',
                      style: TextStyle(
                        color: Color(0xFF9A9AA3),
                        fontSize: 10,
                        height: 1.4,
                      ),
                    ),
                    const SizedBox(height: 8),
                    SizedBox(
                      width: double.infinity,
                      child: OutlinedButton.icon(
                        onPressed: () {
                          _setPanel(_ActivePanel.main);
                          unawaited(_runCommand(UltronCommand.audit, ''));
                        },
                        style: OutlinedButton.styleFrom(
                          foregroundColor: _rose,
                          side: const BorderSide(color: _border),
                          visualDensity: VisualDensity.compact,
                        ),
                        icon:
                            const Icon(Icons.verified_user_outlined, size: 15),
                        label: const Text(
                          'VERIFICAR CADEIA & LOGS (/audit)',
                          style: TextStyle(
                            fontSize: 10,
                            fontWeight: FontWeight.bold,
                          ),
                        ),
                      ),
                    ),
                  ],
                ),
              ),
              const SizedBox(height: 12),

              // Remote PC Kill Switch Card
              Container(
                padding: const EdgeInsets.all(14),
                decoration: BoxDecoration(
                  color: const Color(0xFF18181D),
                  borderRadius: BorderRadius.circular(12),
                  border: Border.all(color: _border),
                ),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    const Text(
                      'KILL SWITCH REMOTO DO PC (LAN / WEBHOOK)',
                      style: TextStyle(
                        color: _crimson,
                        fontSize: 11,
                        fontWeight: FontWeight.bold,
                      ),
                    ),
                    const SizedBox(height: 4),
                    const Text(
                      'Envia pacote assinado (HMAC-SHA256) para suspender/travar seu PC na rede local e bloqueia o celular.',
                      style: TextStyle(
                        color: Color(0xFF9A9AA3),
                        fontSize: 10,
                        height: 1.4,
                      ),
                    ),
                    const SizedBox(height: 8),
                    Row(
                      children: [
                        Expanded(
                          child: TextField(
                            controller: pcKillSwitchUrlController,
                            style: const TextStyle(
                              color: Colors.white,
                              fontSize: 11,
                            ),
                            decoration: const InputDecoration(
                              isDense: true,
                              hintText: 'http://192.168.1.100:8765/kill',
                              hintStyle: TextStyle(
                                color: Color(0xFF686872),
                                fontSize: 11,
                              ),
                            ),
                          ),
                        ),
                        const SizedBox(width: 8),
                        OutlinedButton(
                          onPressed: () async {
                            final bioOk = await _elevateSessionTo(
                              AccessLevel.sovereign,
                              'Alterar o endpoint do Kill Switch exige Biometria (Nível 3).',
                            );
                            if (!bioOk || !mounted) return;
                            try {
                              await deviceService.savePcKillSwitchUrl(
                                pcKillSwitchUrlController.text,
                              );
                              if (!mounted) return;
                              ScaffoldMessenger.of(context).showSnackBar(
                                const SnackBar(
                                  content: Text(
                                    'Endpoint do Kill Switch salvo.',
                                    style: TextStyle(fontSize: 11),
                                  ),
                                ),
                              );
                            } catch (e) {
                              if (!mounted) return;
                              final msg =
                                  e is ArgumentError ? '${e.message}' : '$e';
                              ScaffoldMessenger.of(context).showSnackBar(
                                SnackBar(
                                  content: Text(
                                    'Endpoint inválido: $msg',
                                    style: const TextStyle(fontSize: 11),
                                  ),
                                ),
                              );
                            }
                          },
                          style: OutlinedButton.styleFrom(
                            foregroundColor: _accent,
                            side: const BorderSide(color: _border),
                            visualDensity: VisualDensity.compact,
                          ),
                          child: const Text(
                            'FIXAR IP',
                            style: TextStyle(
                              fontSize: 10,
                              fontWeight: FontWeight.bold,
                            ),
                          ),
                        ),
                      ],
                    ),
                    const SizedBox(height: 8),
                    Row(
                      children: [
                        Expanded(
                          child: TextField(
                            controller: pcLanSecretController,
                            obscureText: true,
                            style: const TextStyle(
                              color: Colors.white,
                              fontSize: 11,
                            ),
                            decoration: const InputDecoration(
                              isDense: true,
                              hintText: 'Chave secreta HMAC LAN (obrigatória)',
                              hintStyle: TextStyle(
                                color: Color(0xFF686872),
                                fontSize: 11,
                              ),
                            ),
                          ),
                        ),
                        const SizedBox(width: 6),
                        OutlinedButton(
                          onPressed: () async {
                            final bioOk = await _elevateSessionTo(
                              AccessLevel.sovereign,
                              'Salvar a chave HMAC LAN exige Biometria (Nível 3).',
                            );
                            if (!bioOk || !mounted) return;
                            await deviceService.savePcLanSecret(
                              pcLanSecretController.text,
                            );
                            if (!mounted) return;
                            ScaffoldMessenger.of(context).showSnackBar(
                              const SnackBar(
                                content: Text(
                                  'Chave HMAC LAN salva com segurança.',
                                  style: TextStyle(fontSize: 11),
                                ),
                              ),
                            );
                          },
                          style: OutlinedButton.styleFrom(
                            foregroundColor: _accent,
                            side: const BorderSide(color: _border),
                            visualDensity: VisualDensity.compact,
                          ),
                          child: const Text(
                            'CHAVE',
                            style: TextStyle(
                              fontSize: 10,
                              fontWeight: FontWeight.bold,
                            ),
                          ),
                        ),
                        const SizedBox(width: 4),
                        OutlinedButton(
                          onPressed: () async {
                            final bioOk = await _elevateSessionTo(
                              AccessLevel.sovereign,
                              'Gerar nova chave HMAC LAN exige Biometria (Nível 3).',
                            );
                            if (!bioOk || !mounted) return;
                            final gen =
                                await deviceService.generatePcLanSecret();
                            pcLanSecretController.text = gen;
                            if (!mounted) return;
                            ScaffoldMessenger.of(context).showSnackBar(
                              const SnackBar(
                                content: Text(
                                  'Nova chave HMAC LAN gerada e salva.',
                                  style: TextStyle(fontSize: 11),
                                ),
                              ),
                            );
                          },
                          style: OutlinedButton.styleFrom(
                            foregroundColor: _rose,
                            side: const BorderSide(color: _border),
                            visualDensity: VisualDensity.compact,
                          ),
                          child: const Text(
                            'GERAR',
                            style: TextStyle(
                              fontSize: 10,
                              fontWeight: FontWeight.bold,
                            ),
                          ),
                        ),
                      ],
                    ),
                    const SizedBox(height: 10),
                    SizedBox(
                      width: double.infinity,
                      child: FilledButton.icon(
                        onPressed: () async {
                          final ksBio = await _elevateSessionTo(
                            AccessLevel.sovereign,
                            'Disparar o Kill Switch exige Biometria (Nível 3) + confirmação.',
                          );
                          if (!ksBio || !mounted) return;
                          final sim = actionGate.simulate('KILL_SWITCH');
                          final confirmed = await _confirmActionGate(
                            title: '🚨 ${sim.description.toUpperCase()}',
                            message:
                                'Atenção Operador: ${sim.estimatedImpact} Alvo: ${sim.targetResource}. Confirmar execução tática?',
                            confirmText: 'DISPARAR KILL SWITCH',
                          );
                          if (!confirmed) {
                            await deviceService.recordAudit(
                              actor: 'OPERATOR',
                              action: 'KILL_SWITCH',
                              target: sim.targetResource,
                              status: 'DENIED',
                              detail:
                                  'Operador cancelou Kill Switch no painel Segurança',
                            );
                            if (!mounted) return;
                            ScaffoldMessenger.of(context).showSnackBar(
                              const SnackBar(
                                content: Text(
                                  'Kill Switch cancelado pelo Operador.',
                                  style: TextStyle(fontSize: 11),
                                ),
                              ),
                            );
                            return;
                          }
                          String msg;
                          try {
                            msg = await deviceService.triggerPcKillSwitch(
                              reason: 'security_panel_panic',
                            );
                          } catch (e) {
                            msg = 'Erro no Kill Switch remoto: $e';
                          }
                          if (!mounted) return;
                          ScaffoldMessenger.of(context).showSnackBar(
                            SnackBar(
                              content: Text(
                                msg,
                                style: const TextStyle(fontSize: 11),
                              ),
                            ),
                          );
                          _lockSession();
                        },
                        style: FilledButton.styleFrom(
                          backgroundColor: const Color(0xFFF10D28),
                          foregroundColor: Colors.white,
                          padding: const EdgeInsets.symmetric(vertical: 10),
                        ),
                        icon: const Icon(Icons.warning_amber_rounded, size: 16),
                        label: const Text(
                          'ACIONAR KILL SWITCH (PC + CELULAR)',
                          style: TextStyle(
                            fontSize: 10,
                            fontWeight: FontWeight.bold,
                          ),
                        ),
                      ),
                    ),
                  ],
                ),
              ),
              const SizedBox(height: 12),

              Container(
                padding: const EdgeInsets.all(14),
                decoration: BoxDecoration(
                  color: const Color(0xFF18181D),
                  borderRadius: BorderRadius.circular(12),
                  border: Border.all(color: _border),
                ),
                child: const Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      'POLÍTICAS LOCAIS FAIL-CLOSED',
                      style: TextStyle(
                        color: Color(0xFFEEEEEE),
                        fontSize: 11,
                        fontWeight: FontWeight.bold,
                      ),
                    ),
                    SizedBox(height: 6),
                    Text(
                      'Nenhuma ordem da IA sobrepõe a validação do dispositivo. O comando /security audita e bloqueia privilégios a qualquer momento.',
                      style: TextStyle(
                        color: Color(0xFF9A9AA3),
                        fontSize: 10,
                        height: 1.4,
                      ),
                    ),
                    SizedBox(height: 8),
                    Text(
                      '✓ Cifragem PBKDF2-HMAC-SHA256 (120k iter): Ativa',
                      style: TextStyle(
                        color: Color(0xFF9A9AA3),
                        fontSize: 10,
                      ),
                    ),
                    SizedBox(height: 4),
                    Text(
                      '✓ Isolação de Chaves de API no Keystore: Ativa',
                      style: TextStyle(
                        color: Color(0xFF9A9AA3),
                        fontSize: 10,
                      ),
                    ),
                    SizedBox(height: 4),
                    Text(
                      '✓ Exclusão de Backup em Nuvem (allowBackup=false): Ativa',
                      style: TextStyle(
                        color: Color(0xFF9A9AA3),
                        fontSize: 10,
                      ),
                    ),
                  ],
                ),
              ),
            ],
          ),
        ),
        SizedBox(
          width: double.infinity,
          child: FilledButton(
            onPressed: _lockSession,
            style: FilledButton.styleFrom(
              backgroundColor: _accent,
              foregroundColor: _onAccent,
              padding: const EdgeInsets.symmetric(vertical: 12),
              shape: RoundedRectangleBorder(
                borderRadius: BorderRadius.circular(12),
              ),
            ),
            child: const Text(
              'TRAVAR DISPOSITIVO AGORA',
              style: TextStyle(
                fontSize: 11,
                fontWeight: FontWeight.bold,
              ),
            ),
          ),
        ),
      ],
    );
  }

  Widget _buildDevicePanel() {
    final s = deviceStatus;
    final hasBat = s != null && s.batteryLevel >= 0;
    final batLevel = hasBat ? s.batteryLevel : 0;
    final batCharging = s?.isCharging ?? false;
    final hasTemp = s != null && s.batteryTempC > 0;
    final batTemp = hasTemp ? s.batteryTempC : 0.0;
    final batPct = hasBat ? (batLevel / 100.0).clamp(0.0, 1.0) : 0.0;

    final hasRam = s != null && s.ramTotalMb > 0;
    final ramTotal = hasRam ? s.ramTotalMb : 0;
    final ramUsed = hasRam ? s.ramUsedMb : 0;
    final ramPct = hasRam ? (ramUsed / ramTotal).clamp(0.0, 1.0) : 0.0;
    final ramVal = hasRam ? '${(ramPct * 100).round()}%' : '--';
    final ramSub =
        hasRam ? '${(ramUsed / 1024).toStringAsFixed(1)} GB' : 'Aguardando';

    final netType = s == null
        ? 'REDE'
        : (s.wifiConnected
            ? 'WI-FI'
            : (s.cellularConnected ? 'MÓVEL' : 'OFFLINE'));
    final netState = s == null
        ? '--'
        : (s.wifiConnected || s.cellularConnected ? 'ON' : 'OFF');
    final netPct =
        s == null ? 0.0 : ((s.wifiConnected || s.cellularConnected) ? 1.0 : 0.0);

    final batText = hasBat
        ? '$batLevel%${batCharging ? ' (carregando)' : ''}'
        : 'Aguardando leitura';
    final ramText = hasRam
        ? '${s.ramUsedMb} / ${s.ramTotalMb} MB (${s.ramFreeMb} MB livres)'
        : 'Aguardando leitura';
    final volText = s != null ? '${s.volumePercent}% (${s.ringerMode})' : '--';
    final modelText = s != null
        ? '${s.deviceModel} · Android ${s.androidVersion}'
        : 'Dispositivo Android';

    return Column(
      mainAxisAlignment: MainAxisAlignment.spaceBetween,
      children: [
        Expanded(
          child: ListView(
            padding: const EdgeInsets.symmetric(vertical: 8),
            children: [
              // 0. Telemetria Real do Hardware (sem valores simulados)
              UltronSurfaceCard(
                padding: const EdgeInsets.all(12),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    const UltronSectionLabel('Telemetria real do hardware'),
                    Row(
                      children: [
                        Expanded(
                          child: _CircularTelemetryGauge(
                            value: hasBat ? '$batLevel%' : '--',
                            label: 'BATERIA',
                            subLabel: batCharging
                                ? 'Carregando'
                                : (hasTemp
                                    ? '${batTemp.toStringAsFixed(1)}°C'
                                    : 'Sem leitura'),
                            percentage: batPct,
                            color: hasBat && batLevel < 20
                                ? UltronColors.warning
                                : _accent,
                          ),
                        ),
                        const SizedBox(width: 6),
                        Expanded(
                          child: _CircularTelemetryGauge(
                            value: ramVal,
                            label: 'RAM',
                            subLabel: ramSub,
                            percentage: ramPct,
                            color: _accent,
                          ),
                        ),
                        const SizedBox(width: 6),
                        Expanded(
                          child: _CircularTelemetryGauge(
                            value: hasTemp ? '${batTemp.round()}°C' : '--',
                            label: 'TEMP',
                            subLabel: !hasTemp
                                ? 'Sem sensor'
                                : (batTemp >= 42 ? 'Elevada' : 'Normal'),
                            percentage:
                                hasTemp ? (batTemp / 60.0).clamp(0.0, 1.0) : 0,
                            color: batTemp >= 42
                                ? UltronColors.warning
                                : UltronColors.textSecondary,
                          ),
                        ),
                        const SizedBox(width: 6),
                        Expanded(
                          child: _CircularTelemetryGauge(
                            value: netState,
                            label: netType,
                            subLabel: s?.ringerMode ?? 'Aguardando',
                            percentage: netPct,
                            color: netPct > 0
                                ? UltronColors.positive
                                : UltronColors.textMuted,
                          ),
                        ),
                      ],
                    ),
                  ],
                ),
              ),
              const SizedBox(height: 10),
              // 1. Hardware Telemetry Card
              Container(
                padding: const EdgeInsets.all(12),
                decoration: BoxDecoration(
                  color: UltronColors.surface,
                  borderRadius: BorderRadius.circular(12),
                  border: Border.all(color: _border),
                ),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      modelText,
                      style: const TextStyle(
                        color: UltronColors.textPrimary,
                        fontSize: 13,
                        fontWeight: FontWeight.w600,
                      ),
                    ),
                    const SizedBox(height: 8),
                    _SecurityRow(
                      label: 'Bateria:',
                      value: batText,
                      valueColor: const Color(0xFF9A9AA3),
                    ),
                    const SizedBox(height: 4),
                    _SecurityRow(
                      label: 'Memória RAM:',
                      value: ramText,
                      valueColor: const Color(0xFFEEEEEE),
                    ),
                    const SizedBox(height: 4),
                    _SecurityRow(
                      label: 'Volume de Mídia:',
                      value: volText,
                      valueColor: _rose,
                    ),
                    const SizedBox(height: 4),
                    _SecurityRow(
                      label: 'Lanterna Traseira:',
                      value: torchOn ? 'LIGADA (ON)' : 'DESLIGADA (OFF)',
                      valueColor: torchOn
                          ? const Color(0xFF9A9AA3)
                          : const Color(0xFF9A9AA3),
                    ),
                    const SizedBox(height: 4),
                    const _SecurityRow(
                      label: 'Flip-to-Shush (Acelerômetro):',
                      value: 'ATIVO (Virar tela p/ baixo silencia)',
                      valueColor: Color(0xFF9A9AA3),
                    ),
                    const SizedBox(height: 4),
                    _SecurityRow(
                      label: 'Modo Foco Noturno:',
                      value:
                          nightFocusMode ? 'ATIVO (Sussurro TTS)' : 'INATIVO',
                      valueColor: nightFocusMode
                          ? const Color(0xFF9A9AA3)
                          : const Color(0xFF9A9AA3),
                    ),
                    const SizedBox(height: 4),
                    _SecurityRow(
                      label: 'Sentinela de Voz (escuta contínua):',
                      value: ecoVadSentinelRunning
                          ? 'ATIVO (VAD adaptativo)'
                          : 'EM REPOUSO',
                      valueColor: ecoVadSentinelRunning
                          ? const Color(0xFF9A9AA3)
                          : const Color(0xFF9A9AA3),
                    ),
                    const SizedBox(height: 8),
                    Row(
                      children: [
                        Expanded(
                          child: FilledButton.icon(
                            onPressed: () => _setOfflineSentinelEnabled(
                              !ecoVadSentinelRunning,
                            ),
                            style: FilledButton.styleFrom(
                              backgroundColor: ecoVadSentinelRunning
                                  ? _accent
                                  : const Color(0xFF18181D),
                              foregroundColor: ecoVadSentinelRunning
                                  ? _onAccent
                                  : _rose,
                              visualDensity: VisualDensity.compact,
                            ),
                            icon: Icon(
                              ecoVadSentinelRunning
                                  ? Icons.hearing
                                  : Icons.hearing_disabled,
                              size: 13,
                            ),
                            label: Text(
                              ecoVadSentinelRunning
                                  ? 'DESATIVAR ECO-VAD'
                                  : 'ATIVAR SENTINELA ECO-VAD',
                              style: const TextStyle(
                                fontSize: 9,
                                fontWeight: FontWeight.bold,
                              ),
                            ),
                          ),
                        ),
                        const SizedBox(width: 8),
                        Expanded(
                          child: FilledButton.icon(
                            onPressed: () async {
                              final reply = await deviceService
                                  .speakOfflineFishVoice('que horas são');
                              if (!mounted) return;
                              ScaffoldMessenger.of(context).showSnackBar(
                                SnackBar(
                                  content: Text(
                                    '🔊 Voz Offline: $reply',
                                    style: const TextStyle(fontSize: 11),
                                  ),
                                ),
                              );
                            },
                            style: FilledButton.styleFrom(
                              backgroundColor: _accent,
                              foregroundColor: _onAccent,
                              visualDensity: VisualDensity.compact,
                            ),
                            icon: const Icon(Icons.graphic_eq, size: 13),
                            label: const Text(
                              'VOZ OFFLINE (HORAS)',
                              style: TextStyle(
                                fontSize: 9,
                                fontWeight: FontWeight.bold,
                              ),
                            ),
                          ),
                        ),
                      ],
                    ),
                    const SizedBox(height: 6),
                    SizedBox(
                      width: double.infinity,
                      child: OutlinedButton.icon(
                        onPressed: _showWakeWordDiagnostics,
                        style: OutlinedButton.styleFrom(
                          foregroundColor: _rose,
                          side: const BorderSide(color: _border),
                          visualDensity: VisualDensity.compact,
                        ),
                        icon: const Icon(Icons.troubleshoot, size: 13),
                        label: const Text(
                          'DIAGNÓSTICO DA PALAVRA DE ATIVAÇÃO',
                          style: TextStyle(
                            fontSize: 9,
                            fontWeight: FontWeight.bold,
                          ),
                        ),
                      ),
                    ),
                    const SizedBox(height: 10),
                    const Text(
                      'PERFIL DE TIMBRE NEURAL (PT-BR LIMPO SEM ROBÔ):',
                      style: TextStyle(
                        color: Color(0xFF9A9AA3),
                        fontSize: 9,
                        fontWeight: FontWeight.bold,
                      ),
                    ),
                    const SizedBox(height: 6),
                    Row(
                      children: [
                        for (final prof in VoiceProfile.values) ...[
                          Expanded(
                            child: Padding(
                              padding: const EdgeInsets.only(right: 4),
                              child: OutlinedButton(
                                onPressed: () async {
                                  HapticFeedback.selectionClick();
                                  await voiceService.setProfile(prof);
                                  if (!mounted) return;
                                  setState(() => selectedVoiceProfile = prof);
                                  await voiceService.preview();
                                },
                                style: OutlinedButton.styleFrom(
                                  backgroundColor: selectedVoiceProfile == prof
                                      ? _accent
                                      : const Color(0xFF18181D),
                                  foregroundColor: selectedVoiceProfile == prof
                                      ? _onAccent
                                      : _rose,
                                  side: BorderSide(
                                    color: selectedVoiceProfile == prof
                                        ? _accent
                                        : _border,
                                  ),
                                  visualDensity: VisualDensity.compact,
                                  padding: const EdgeInsets.symmetric(
                                    vertical: 6,
                                  ),
                                ),
                                child: Text(
                                  prof.label,
                                  style: const TextStyle(
                                    fontSize: 9,
                                    fontWeight: FontWeight.bold,
                                  ),
                                ),
                              ),
                            ),
                          ),
                        ],
                        OutlinedButton(
                          onPressed: () {
                            HapticFeedback.selectionClick();
                            voiceService.stop();
                          },
                          style: OutlinedButton.styleFrom(
                            backgroundColor: const Color(0xFF18181D),
                            foregroundColor: const Color(0xFF9A9AA3),
                            side: const BorderSide(color: _border),
                            visualDensity: VisualDensity.compact,
                            padding: const EdgeInsets.symmetric(
                              horizontal: 8,
                              vertical: 6,
                            ),
                          ),
                          child: const Text(
                            'CALAR',
                            style: TextStyle(
                              fontSize: 9,
                              fontWeight: FontWeight.bold,
                            ),
                          ),
                        ),
                      ],
                    ),
                    const SizedBox(height: 8),
                    SizedBox(
                      width: double.infinity,
                      child: OutlinedButton.icon(
                        onPressed: _openVoiceSelector,
                        style: OutlinedButton.styleFrom(
                          backgroundColor: const Color(0xFF18181D),
                          foregroundColor: _rose,
                          side: const BorderSide(color: _border),
                          visualDensity: VisualDensity.compact,
                        ),
                        icon: const Icon(Icons.record_voice_over, size: 14),
                        label: Text(
                          'TROCAR VOZ NO APARELHO (${voiceService.activeVoiceLabel})',
                          overflow: TextOverflow.ellipsis,
                          style: const TextStyle(
                            fontSize: 9.5,
                            fontWeight: FontWeight.bold,
                          ),
                        ),
                      ),
                    ),
                  ],
                ),
              ),
              const SizedBox(height: 10),

              // 1. Agenda & Briefing Matinal (P4)
              Container(
                padding: const EdgeInsets.all(12),
                decoration: BoxDecoration(
                  color: const Color(0xFF18181D),
                  borderRadius: BorderRadius.circular(12),
                  border: Border.all(color: _border),
                ),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      '📅 AGENDA ANDROID & BRIEFING MATINAL (P4)',
                      style: TextStyle(
                        color: _accent,
                        fontSize: 10,
                        fontWeight: FontWeight.bold,
                      ),
                    ),
                    const SizedBox(height: 8),
                    Row(
                      children: [
                        Expanded(
                          child: OutlinedButton.icon(
                            onPressed: () {
                              _setPanel(_ActivePanel.main);
                              unawaited(
                                  _runCommand(UltronCommand.calendar, 'hoje'));
                            },
                            style: OutlinedButton.styleFrom(
                              foregroundColor: _rose,
                              side: const BorderSide(color: _border),
                              visualDensity: VisualDensity.compact,
                            ),
                            icon: const Icon(Icons.calendar_today, size: 13),
                            label: const Text(
                              'AGENDA HOJE',
                              style: TextStyle(fontSize: 10),
                            ),
                          ),
                        ),
                        const SizedBox(width: 8),
                        Expanded(
                          child: FilledButton.icon(
                            onPressed: () {
                              _setPanel(_ActivePanel.main);
                              unawaited(_runMorningBriefing());
                            },
                            style: FilledButton.styleFrom(
                              backgroundColor: _accent,
                              foregroundColor: _onAccent,
                              visualDensity: VisualDensity.compact,
                            ),
                            icon: const Icon(Icons.wb_sunny_outlined, size: 14),
                            label: const Text(
                              'BRIEFING',
                              style: TextStyle(
                                fontSize: 10,
                                fontWeight: FontWeight.bold,
                              ),
                            ),
                          ),
                        ),
                      ],
                    ),
                  ],
                ),
              ),
              const SizedBox(height: 10),

              // 1A. Sentinela de Mensagens & Comunicação Autônoma (500x)
              Container(
                padding: const EdgeInsets.all(12),
                decoration: BoxDecoration(
                  color: const Color(0xFF18181D),
                  borderRadius: BorderRadius.circular(12),
                  border: Border.all(color: _border),
                ),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      mainAxisAlignment: MainAxisAlignment.spaceBetween,
                      children: [
                        Text(
                          '📨 SENTINELA DE MENSAGENS & WHATSAPP',
                          style: TextStyle(
                            color: _accent,
                            fontSize: 10,
                            fontWeight: FontWeight.bold,
                          ),
                        ),
                        Container(
                          padding: const EdgeInsets.symmetric(
                            horizontal: 6,
                            vertical: 2,
                          ),
                          decoration: BoxDecoration(
                            color: notificationSentinelEnabled
                                ? _accent
                                : const Color(0xFF18181D),
                            borderRadius: BorderRadius.circular(4),
                          ),
                          child: Text(
                            notificationSentinelEnabled
                                ? 'SENTINELA ATIVO'
                                : 'PERMISSÃO PENDENTE',
                            style: TextStyle(
                              color: notificationSentinelEnabled
                                  ? _onAccent
                                  : _rose,
                              fontSize: 8,
                              fontWeight: FontWeight.bold,
                            ),
                          ),
                        ),
                      ],
                    ),
                    const SizedBox(height: 6),
                    if (!notificationSentinelEnabled)
                      SizedBox(
                        width: double.infinity,
                        child: FilledButton.icon(
                          onPressed: () =>
                              deviceService.openNotificationListenerSettings(),
                          style: FilledButton.styleFrom(
                            backgroundColor: _accent,
                            foregroundColor: _onAccent,
                            visualDensity: VisualDensity.compact,
                          ),
                          icon: const Icon(
                            Icons.notifications_active,
                            size: 14,
                          ),
                          label: const Text(
                            'ATIVAR LEITURA E RESPOSTA EM 2º PLANO',
                            style: TextStyle(
                              fontSize: 9.5,
                              fontWeight: FontWeight.bold,
                            ),
                          ),
                        ),
                      )
                    else ...[
                      Wrap(
                        spacing: 6,
                        runSpacing: 6,
                        children: [
                          _StageChip(
                            label: '🔊 LER EM VOZ ALTA',
                            icon: Icons.record_voice_over,
                            onTap: _readRecentMessagesAloud,
                          ),
                          _StageChip(
                            label: '🧠 RESUMO TÁTICO IA',
                            icon: Icons.auto_awesome,
                            onTap: _summarizeMessagesWithAi,
                          ),
                          _StageChip(
                            label: '📇 AGENDA',
                            icon: Icons.contacts_outlined,
                            onTap: () async {
                              await deviceService.requestContactsPermission();
                              if (!mounted) return;
                              ScaffoldMessenger.of(context).showSnackBar(
                                const SnackBar(
                                  content: Text(
                                    'Permissão de contatos solicitada ao Android.',
                                    style: TextStyle(fontSize: 11),
                                  ),
                                ),
                              );
                            },
                          ),
                          if (recentMessages.isNotEmpty)
                            _StageChip(
                              label: 'LIMPAR',
                              icon: Icons.clear_all,
                              onTap: () async {
                                await deviceService.clearRecentMessages();
                                await _refreshDeviceStatus();
                              },
                            ),
                        ],
                      ),
                      const SizedBox(height: 8),
                      if (recentMessages.isEmpty)
                        Text(
                          '📭 Nenhuma mensagem capturada ainda. Quando chegar WhatsApp, Telegram, Instagram ou SMS, o ${activePersona.displayName} exibirá aqui para leitura ou resposta em 2º plano.',
                          style: const TextStyle(
                            color: Color(0xFF9A9AA3),
                            fontSize: 9.5,
                          ),
                        )
                      else
                        for (final m in recentMessages.take(4))
                          Container(
                            margin: const EdgeInsets.only(bottom: 6),
                            padding: const EdgeInsets.all(8),
                            decoration: BoxDecoration(
                              color: const Color(0xFF080808),
                              borderRadius: BorderRadius.circular(8),
                              border: Border.all(color: _border),
                            ),
                            child: Row(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                Expanded(
                                  child: Column(
                                    crossAxisAlignment:
                                        CrossAxisAlignment.start,
                                    children: [
                                      Text(
                                        '[${m.timeFormatted}] ${m.appLabel} • ${m.sender}',
                                        style: const TextStyle(
                                          color: _rose,
                                          fontSize: 9,
                                          fontWeight: FontWeight.bold,
                                        ),
                                      ),
                                      const SizedBox(height: 2),
                                      Text(
                                        m.text,
                                        style: const TextStyle(
                                          color: Color(0xFFEEEEEE),
                                          fontSize: 10.5,
                                        ),
                                        maxLines: 2,
                                        overflow: TextOverflow.ellipsis,
                                      ),
                                    ],
                                  ),
                                ),
                                if (m.canReplyInline)
                                  InkWell(
                                    onTap: () => _promptReplyToMessage(m),
                                    child: Container(
                                      padding: const EdgeInsets.symmetric(
                                        horizontal: 7,
                                        vertical: 4,
                                      ),
                                      decoration: BoxDecoration(
                                        color: const Color(0xFF18181D),
                                        borderRadius: BorderRadius.circular(6),
                                        border: Border.all(color: _border),
                                      ),
                                      child: Text(
                                        'RESPONDER',
                                        style: TextStyle(
                                          color: _accent,
                                          fontSize: 8.5,
                                          fontWeight: FontWeight.bold,
                                        ),
                                      ),
                                    ),
                                  ),
                              ],
                            ),
                          ),
                    ],
                    const Divider(color: _border, height: 14),
                    const Text(
                      'ENVIAR WHATSAPP OU SMS (NOME DO CONTATO OU NÚMERO):',
                      style: TextStyle(
                        color: _rose,
                        fontSize: 9,
                        fontWeight: FontWeight.bold,
                      ),
                    ),
                    const SizedBox(height: 6),
                    Row(
                      children: [
                        Expanded(
                          flex: 2,
                          child: TextField(
                            controller: messageTargetController,
                            style: const TextStyle(
                              color: Colors.white,
                              fontSize: 11,
                            ),
                            decoration: const InputDecoration(
                              isDense: true,
                              hintText: 'Contato ou 1199999...',
                              hintStyle: TextStyle(
                                color: Color(0xFF686872),
                                fontSize: 10,
                              ),
                            ),
                          ),
                        ),
                        const SizedBox(width: 8),
                        Expanded(
                          flex: 3,
                          child: TextField(
                            controller: messageBodyController,
                            style: const TextStyle(
                              color: Colors.white,
                              fontSize: 11,
                            ),
                            decoration: const InputDecoration(
                              isDense: true,
                              hintText: 'Texto da mensagem…',
                              hintStyle: TextStyle(
                                color: Color(0xFF686872),
                                fontSize: 10,
                              ),
                            ),
                          ),
                        ),
                      ],
                    ),
                    const SizedBox(height: 8),
                    Row(
                      children: [
                        Expanded(
                          child: FilledButton.icon(
                            onPressed: () => _sendQuickMessage(viaSms: false),
                            style: FilledButton.styleFrom(
                              backgroundColor: _accent,
                              foregroundColor: _onAccent,
                              visualDensity: VisualDensity.compact,
                            ),
                            icon: const Icon(Icons.chat_bubble, size: 13),
                            label: const Text(
                              'WHATSAPP',
                              style: TextStyle(
                                fontSize: 9.5,
                                fontWeight: FontWeight.bold,
                              ),
                            ),
                          ),
                        ),
                        const SizedBox(width: 8),
                        Expanded(
                          child: FilledButton.icon(
                            onPressed: () => _sendQuickMessage(viaSms: true),
                            style: FilledButton.styleFrom(
                              backgroundColor: const Color(0xFF18181D),
                              foregroundColor: _rose,
                              visualDensity: VisualDensity.compact,
                            ),
                            icon: const Icon(Icons.sms, size: 13),
                            label: const Text(
                              'ENVIAR SMS',
                              style: TextStyle(
                                fontSize: 9.5,
                                fontWeight: FontWeight.bold,
                              ),
                            ),
                          ),
                        ),
                      ],
                    ),
                  ],
                ),
              ),
              const SizedBox(height: 10),

              // 1B. Obsidian Quick Capture + Local Skills (.md)
              Container(
                padding: const EdgeInsets.all(12),
                decoration: BoxDecoration(
                  color: const Color(0xFF18181D),
                  borderRadius: BorderRadius.circular(12),
                  border: Border.all(color: _border),
                ),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      mainAxisAlignment: MainAxisAlignment.spaceBetween,
                      children: [
                        Text(
                          'OBSIDIAN SEGUNDO CÉREBRO & SKILLS (.MD)',
                          style: TextStyle(
                            color: _accent,
                            fontSize: 10,
                            fontWeight: FontWeight.bold,
                          ),
                        ),
                        InkWell(
                          onTap: () async {
                            final messenger = ScaffoldMessenger.of(context);
                            final opened =
                                await deviceService.openObsidianVault();
                            if (!mounted) return;
                            messenger.showSnackBar(
                              SnackBar(
                                content: Text(
                                  opened
                                      ? 'Abrindo cofre no app oficial Obsidian…'
                                      : 'Aplicativo Obsidian não encontrado.',
                                  style: const TextStyle(fontSize: 11),
                                ),
                              ),
                            );
                          },
                          borderRadius: BorderRadius.circular(4),
                          child: const Padding(
                            padding: EdgeInsets.symmetric(
                                horizontal: 4, vertical: 2),
                            child: Row(
                              children: [
                                Icon(Icons.open_in_new, size: 11, color: _rose),
                                SizedBox(width: 4),
                                Text(
                                  'ABRIR OBSIDIAN',
                                  style: TextStyle(
                                    color: _rose,
                                    fontSize: 8.5,
                                    fontWeight: FontWeight.bold,
                                  ),
                                ),
                              ],
                            ),
                          ),
                        ),
                      ],
                    ),
                    const SizedBox(height: 6),
                    Row(
                      children: [
                        Expanded(
                          child: TextField(
                            controller: quickNoteController,
                            textInputAction: TextInputAction.send,
                            onSubmitted: _saveQuickObsidianNote,
                            style: const TextStyle(
                              color: Colors.white,
                              fontSize: 11,
                            ),
                            decoration: const InputDecoration(
                              isDense: true,
                              hintText: 'Nota rápida para o Diário ou Inbox…',
                              hintStyle: TextStyle(
                                color: Color(0xFF686872),
                                fontSize: 10,
                              ),
                            ),
                          ),
                        ),
                        const SizedBox(width: 6),
                        FilledButton(
                          onPressed: () =>
                              _saveQuickObsidianNote(quickNoteController.text),
                          style: FilledButton.styleFrom(
                            backgroundColor: _accent,
                            foregroundColor: _onAccent,
                            visualDensity: VisualDensity.compact,
                            padding: const EdgeInsets.symmetric(horizontal: 10),
                          ),
                          child: const Text(
                            'DIÁRIO',
                            style: TextStyle(
                              fontSize: 9.5,
                              fontWeight: FontWeight.bold,
                            ),
                          ),
                        ),
                        const SizedBox(width: 4),
                        FilledButton(
                          onPressed: () =>
                              _saveObsidianInbox(quickNoteController.text),
                          style: FilledButton.styleFrom(
                            backgroundColor: const Color(0xFF18181D),
                            foregroundColor: _rose,
                            visualDensity: VisualDensity.compact,
                            padding: const EdgeInsets.symmetric(horizontal: 10),
                          ),
                          child: const Text(
                            'INBOX',
                            style: TextStyle(
                              fontSize: 9.5,
                              fontWeight: FontWeight.bold,
                            ),
                          ),
                        ),
                      ],
                    ),
                    if (mobileSkills.isNotEmpty) ...[
                      const SizedBox(height: 10),
                      const Text(
                        'SKILLS PROCEDURAIS LOCAIS (Skills/*.md):',
                        style: TextStyle(
                          color: _rose,
                          fontSize: 9,
                          fontWeight: FontWeight.bold,
                        ),
                      ),
                      const SizedBox(height: 6),
                      Wrap(
                        spacing: 6,
                        runSpacing: 6,
                        children: [
                          for (final skill in mobileSkills)
                            _StageChip(
                              label: skill.title,
                              icon: Icons.auto_awesome_outlined,
                              onTap: () => _executeSkillCard(skill),
                            ),
                        ],
                      ),
                    ],
                  ],
                ),
              ),
              const SizedBox(height: 10),

              // 2. Flashlight & Haptics Primary Button
              SizedBox(
                width: double.infinity,
                child: FilledButton.icon(
                  onPressed: _toggleTorchQuick,
                  style: FilledButton.styleFrom(
                    backgroundColor:
                        torchOn ? const Color(0xFF9A9AA3) : _accent,
                    foregroundColor: torchOn ? const Color(0xFF0B0B0D) : _onAccent,
                    padding: const EdgeInsets.symmetric(vertical: 12),
                    shape: RoundedRectangleBorder(
                      borderRadius: BorderRadius.circular(12),
                    ),
                  ),
                  icon: Icon(
                    torchOn ? Icons.flashlight_off : Icons.flashlight_on,
                    size: 16,
                  ),
                  label: Text(
                    torchOn
                        ? 'DESLIGAR LANTERNA DO CELULAR'
                        : 'LIGAR LANTERNA DO CELULAR',
                    style: const TextStyle(
                      fontSize: 11,
                      fontWeight: FontWeight.bold,
                    ),
                  ),
                ),
              ),
              const SizedBox(height: 10),

              // 3. Volume Controls
              Container(
                padding: const EdgeInsets.all(10),
                decoration: BoxDecoration(
                  color: const Color(0xFF18181D),
                  borderRadius: BorderRadius.circular(12),
                  border: Border.all(color: _border),
                ),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    const Text(
                      'CONTROLE DE ÁUDIO DO SISTEMA',
                      style: TextStyle(
                        color: _rose,
                        fontSize: 10,
                        fontWeight: FontWeight.bold,
                      ),
                    ),
                    const SizedBox(height: 8),
                    Row(
                      mainAxisAlignment: MainAxisAlignment.spaceBetween,
                      children: [
                        _StageChip(
                          label: 'MUDO',
                          icon: Icons.volume_off,
                          onTap: () async {
                            await deviceService.adjustVolume('mute');
                            await _refreshDeviceStatus();
                          },
                        ),
                        _StageChip(
                          label: 'VOL -',
                          icon: Icons.volume_down,
                          onTap: () async {
                            await deviceService.adjustVolume('down');
                            await _refreshDeviceStatus();
                          },
                        ),
                        _StageChip(
                          label: '50%',
                          icon: Icons.graphic_eq,
                          onTap: () async {
                            await deviceService.setVolume(50);
                            await _refreshDeviceStatus();
                          },
                        ),
                        _StageChip(
                          label: '100%',
                          icon: Icons.speaker,
                          onTap: () async {
                            await deviceService.setVolume(100);
                            await _refreshDeviceStatus();
                          },
                        ),
                        _StageChip(
                          label: 'VOL +',
                          icon: Icons.volume_up,
                          onTap: () async {
                            await deviceService.adjustVolume('up');
                            await _refreshDeviceStatus();
                          },
                        ),
                      ],
                    ),
                    const SizedBox(height: 8),
                    Wrap(
                      spacing: 6,
                      runSpacing: 6,
                      children: [
                        _StageChip(
                          label: 'ANTERIOR',
                          icon: Icons.skip_previous,
                          onTap: () => deviceService.controlMedia('previous'),
                        ),
                        _StageChip(
                          label: 'PLAY/PAUSE',
                          icon: Icons.play_arrow,
                          onTap: () => deviceService.controlMedia('play_pause'),
                        ),
                        _StageChip(
                          label: 'PARAR',
                          icon: Icons.stop,
                          onTap: () => deviceService.controlMedia('stop'),
                        ),
                        _StageChip(
                          label: 'PRÓXIMA',
                          icon: Icons.skip_next,
                          onTap: () => deviceService.controlMedia('next'),
                        ),
                      ],
                    ),
                  ],
                ),
              ),
              const SizedBox(height: 10),

              // 4. System Panels & Hardware Actions
              const Text(
                'AÇÕES DE SISTEMA E SENSORES',
                style: TextStyle(
                  color: _rose,
                  fontSize: 10,
                  fontWeight: FontWeight.bold,
                ),
              ),
              const SizedBox(height: 6),
              GridView.count(
                crossAxisCount: 2,
                shrinkWrap: true,
                physics: const NeverScrollableScrollPhysics(),
                mainAxisSpacing: 8,
                crossAxisSpacing: 8,
                childAspectRatio: 2.5,
                children: [
                  _QuickCommandCard(
                    command: '📷 CÂMERA',
                    description: 'Abrir câmera nativa',
                    onTap: () => deviceService.openApp('camera'),
                  ),
                  _QuickCommandCard(
                    command: '📶 WI-FI / REDE',
                    description: 'Painel de conectividade',
                    onTap: () => deviceService.openSystemSettings('wifi'),
                  ),
                  _QuickCommandCard(
                    command: '🦷 BLUETOOTH',
                    description: 'Dispositivos pareados',
                    onTap: () => deviceService.openSystemSettings('bluetooth'),
                  ),
                  _QuickCommandCard(
                    command: '🔆 TELA / BRILHO',
                    description: 'Ajustes de display',
                    onTap: () => deviceService.openSystemSettings('display'),
                  ),
                  _QuickCommandCard(
                    command: '⏰ ALARME / TIMER',
                    description: 'Abrir relógio do sistema',
                    onTap: () => deviceService.openApp('relogio'),
                  ),
                  _QuickCommandCard(
                    command: '📳 VIBRAR',
                    description: 'Testar motor háptico',
                    onTap: () => deviceService.vibrate(durationMs: 350),
                  ),
                ],
              ),
              const SizedBox(height: 12),

              // 5. Quick App Launcher
              const Text(
                'LANÇADOR RÁPIDO DE APLICATIVOS',
                style: TextStyle(
                  color: _rose,
                  fontSize: 10,
                  fontWeight: FontWeight.bold,
                ),
              ),
              const SizedBox(height: 6),
              Wrap(
                spacing: 8,
                runSpacing: 8,
                children: [
                  for (final app in const [
                    ('WhatsApp', Icons.chat_bubble_outline, 'whatsapp'),
                    ('YouTube', Icons.play_circle_outline, 'youtube'),
                    ('Chrome', Icons.public, 'chrome'),
                    ('Calculadora', Icons.calculate_outlined, 'calculadora'),
                    ('Mapas', Icons.map_outlined, 'maps'),
                    ('Telefone', Icons.phone_outlined, 'telefone'),
                    ('Ajustes', Icons.settings_outlined, 'configuracoes'),
                  ])
                    _StageChip(
                      label: app.$1,
                      icon: app.$2,
                      onTap: () async {
                        try {
                          await deviceService.openApp(app.$3);
                        } catch (e) {
                          if (!mounted) return;
                          ScaffoldMessenger.of(context).showSnackBar(
                            SnackBar(
                              content: Text(
                                '$e',
                                style: const TextStyle(fontSize: 11),
                              ),
                            ),
                          );
                        }
                      },
                    ),
                ],
              ),
            ],
          ),
        ),
        SizedBox(
          width: double.infinity,
          child: OutlinedButton(
            onPressed: () => _setPanel(_ActivePanel.main),
            style: OutlinedButton.styleFrom(
              backgroundColor: const Color(0xFF18181D),
              foregroundColor: _accent,
              side: const BorderSide(color: _border),
              padding: const EdgeInsets.symmetric(vertical: 12),
              shape: RoundedRectangleBorder(
                borderRadius: BorderRadius.circular(12),
              ),
            ),
            child: const Text(
              'VOLTAR AO NÚCLEO',
              style: TextStyle(
                fontSize: 11,
                fontWeight: FontWeight.bold,
              ),
            ),
          ),
        ),
      ],
    );
  }

  Future<void> _activatePreset(FreeProviderPreset preset) async {
    HapticFeedback.mediumImpact();
    final providers = await providerStore.load();
    final existingIdx = providers.indexWhere(
      (p) => p.baseUrl.toLowerCase() == preset.baseUrl.toLowerCase(),
    );
    List<AiProviderConfig> updated;
    if (existingIdx >= 0) {
      final copy = [...providers];
      copy[existingIdx] = copy[existingIdx].copyWith(
        enabled: true,
        priority: 0,
      );
      for (var i = 0; i < copy.length; i++) {
        if (i != existingIdx) {
          copy[i] = copy[i].copyWith(priority: copy[i].priority + 1);
        }
      }
      updated = copy;
    } else {
      final newConfig = AiProviderConfig(
        id: 'prov_${DateTime.now().millisecondsSinceEpoch}',
        name: preset.name,
        baseUrl: preset.baseUrl,
        model: preset.defaultModel,
        apiKey: preset.requiresKey ? '' : 'free',
        enabled: true,
        priority: 0,
      );
      updated = [newConfig, ...providers];
    }
    await providerStore.save(updated);
    if (!mounted) return;
    setState(() => activeProviderUsed = preset.name);
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text(
          'Provedor ativado: ${preset.name}',
          style: const TextStyle(fontSize: 11),
        ),
        backgroundColor: const Color(0xFF18181D),
        duration: const Duration(seconds: 2),
      ),
    );
  }

  Widget _buildProvidersPanel() {
    final t = sessionTelemetry;
    final tokPrefix = t.hasEstimatedTokens ? '~' : '';
    final promptStr = SessionTelemetry.formatCompactTokens(t.promptTokens);
    final compStr = SessionTelemetry.formatCompactTokens(t.completionTokens);
    final latStr = t.lastLatencyMs > 0 ? '${t.lastLatencyMs}ms' : '--';

    return ListView(
      padding: const EdgeInsets.fromLTRB(2, 8, 2, 24),
      children: [
        const UltronSectionLabel('Sessão de IA atual'),
        GestureDetector(
          onTap: _showTelemetryBreakdownSheet,
          child: UltronSurfaceCard(
            highlighted: true,
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  mainAxisAlignment: MainAxisAlignment.spaceBetween,
                  children: [
                    Expanded(
                      child: Text(
                        activeProviderUsed,
                        style: const TextStyle(
                          color: UltronColors.textPrimary,
                          fontSize: 14,
                          fontWeight: FontWeight.w600,
                        ),
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                      ),
                    ),
                    if (t.lastUsedFailover)
                      Container(
                        padding: const EdgeInsets.symmetric(
                          horizontal: 7,
                          vertical: 2,
                        ),
                        decoration: BoxDecoration(
                          color: UltronColors.warning.withValues(alpha: 0.16),
                          borderRadius: BorderRadius.circular(6),
                        ),
                        child: const Text(
                          'Failover',
                          style: TextStyle(
                            color: UltronColors.warning,
                            fontSize: 11,
                            fontWeight: FontWeight.w600,
                          ),
                        ),
                      ),
                  ],
                ),
                const SizedBox(height: 8),
                Text(
                  'Turnos: ${t.turns}  ·  Tokens: $tokPrefix↑$promptStr ↓$compStr  ·  Latência: $latStr',
                  style: UltronTheme.mono.copyWith(
                    color: UltronColors.textSecondary,
                    fontSize: 11.5,
                  ),
                ),
              ],
            ),
          ),
        ),
        const SizedBox(height: 14),
        const UltronSectionLabel('Voz em tempo real e pesquisa'),
        UltronActionTile(
          icon: geminiLiveService.isActive
              ? Icons.stop_circle_outlined
              : Icons.spatial_audio_off_rounded,
          title: geminiLiveService.isActive
              ? 'Encerrar Gemini Live (${geminiLiveService.state.label})'
              : 'Iniciar Gemini Live (Áudio bidirecional)',
          subtitle: geminiLiveService.isActive
              ? 'Sessão 16 kHz / 24 kHz ativa com barge-in instantâneo'
              : 'WebSocket 16 kHz / 24 kHz via microfone nativo e ActionGate',
          accentColor: geminiLiveService.isActive
              ? UltronColors.positive
              : _accent,
          onTap: () => unawaited(_toggleGeminiLive()),
        ),
        const SizedBox(height: 8),
        UltronActionTile(
          icon: Icons.travel_explore_rounded,
          title: 'Pesquisa profunda em segundo plano',
          subtitle: deepResearchService.hasActiveTasks
              ? 'Pesquisa ativa em andamento (/pesquisa status)'
              : 'Decomposição paralela com [DADOS EXTERNOS] e relatório no Obsidian',
          onTap: () => unawaited(_executeSlashFromSection('/pesquisa status')),
        ),
        const SizedBox(height: 14),
        const UltronSectionLabel('Visão computacional e OCR'),
        UltronActionTile(
          icon: Icons.center_focus_weak_rounded,
          title: 'Analisar imagem (Câmera ou Galeria)',
          subtitle: 'Anexa foto ao chat para leitura OCR ou inspeção visual',
          onTap: () {
            _selectSection(UltronSection.home, closeDrawer: false);
            unawaited(_openVisionPicker());
          },
        ),
        const SizedBox(height: 16),
        const UltronSectionLabel('Provedores e failover'),
        for (final preset in FreeProviderPreset.catalog)
          Container(
            margin: const EdgeInsets.only(bottom: 8),
            padding: const EdgeInsets.all(12),
            decoration: BoxDecoration(
              color: UltronColors.surface,
              borderRadius: BorderRadius.circular(12),
              border: Border.all(
                color: activeProviderUsed.contains(preset.name.split(' ').first)
                    ? _accentBorder
                    : UltronColors.borderSubtle,
              ),
            ),
            child: Row(
              children: [
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Row(
                        children: [
                          if (activeProviderUsed
                              .contains(preset.name.split(' ').first)) ...[
                            Container(
                              width: 7,
                              height: 7,
                              decoration: const BoxDecoration(
                                color: UltronColors.positive,
                                shape: BoxShape.circle,
                              ),
                            ),
                            const SizedBox(width: 7),
                          ],
                          Flexible(
                            child: Text(
                              preset.name,
                              style: const TextStyle(
                                color: UltronColors.textPrimary,
                                fontSize: 13.5,
                                fontWeight: FontWeight.w600,
                              ),
                              overflow: TextOverflow.ellipsis,
                            ),
                          ),
                          const SizedBox(width: 8),
                          Container(
                            padding: const EdgeInsets.symmetric(
                              horizontal: 6,
                              vertical: 2,
                            ),
                            decoration: BoxDecoration(
                              color: UltronColors.surfaceElevated,
                              borderRadius: BorderRadius.circular(6),
                              border: Border.all(
                                color: UltronColors.border,
                              ),
                            ),
                            child: Text(
                              preset.badge,
                              style: const TextStyle(
                                color: UltronColors.textSecondary,
                                fontSize: 10,
                                fontWeight: FontWeight.w500,
                              ),
                            ),
                          ),
                        ],
                      ),
                      const SizedBox(height: 4),
                      Text(
                        'Modelos: ${preset.recommendedModels.take(2).join(', ')}',
                        style: const TextStyle(
                          color: UltronColors.textSecondary,
                          fontSize: 11.5,
                        ),
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                      ),
                    ],
                  ),
                ),
                const SizedBox(width: 10),
                OutlinedButton(
                  onPressed: () => _activatePreset(preset),
                  style: OutlinedButton.styleFrom(
                    foregroundColor: UltronColors.textPrimary,
                    side: const BorderSide(color: UltronColors.border),
                    backgroundColor: UltronColors.surfaceElevated,
                    padding: const EdgeInsets.symmetric(
                      horizontal: 12,
                      vertical: 8,
                    ),
                    visualDensity: VisualDensity.compact,
                  ),
                  child: const Text('Ativar'),
                ),
              ],
            ),
          ),
        const SizedBox(height: 8),
        SizedBox(
          width: double.infinity,
          child: OutlinedButton.icon(
            onPressed: _openSettings,
            icon: const Icon(Icons.tune_rounded, size: 16),
            label: const Text('Configurar chaves, STT e diagnóstico acústico'),
          ),
        ),
      ],
    );
  }

  Widget _buildHelpPanel() => Column(
        mainAxisAlignment: MainAxisAlignment.spaceBetween,
        children: [
          Expanded(
            child: ListView(
              padding: const EdgeInsets.symmetric(vertical: 10),
              children: const [
                Text(
                  'Comandos rápidos e controles do celular (funcionam offline e pela IA):',
                  style: TextStyle(
                    color: Color(0xFF9A9AA3),
                    fontSize: 10,
                  ),
                ),
                SizedBox(height: 8),
                _HelpSyntaxItem(
                  cmd: '/note <texto> | anote: <texto>',
                  desc:
                      'Salva uma nota rápida com horário em Diario/AAAA-MM-DD.md (Obsidian Vault).',
                  highlight: true,
                ),
                _HelpSyntaxItem(
                  cmd: '/skill <nome> | /skills | ativar modo estudo',
                  desc:
                      'Executa ou lista as rotinas locais em Markdown (modo_estudo, foco_noturno, alerta_tatico).',
                  highlight: true,
                ),
                _HelpSyntaxItem(
                  cmd: '/killswitch | travar pc',
                  desc:
                      'Dispara pacote HMAC-SHA256 de bloqueio remoto para o PC e trava a sessão mobile.',
                  highlight: true,
                ),
                _HelpSyntaxItem(
                  cmd: '/device | /lanterna | ligar lanterna',
                  desc:
                      'Abre o painel de controle do celular ou liga/desliga o flash LED traseiro.',
                  highlight: false,
                ),
                _HelpSyntaxItem(
                  cmd: 'volume 80 | aumentar volume | silenciar',
                  desc: 'Controla o volume de mídia do Android de 0% a 100%.',
                  highlight: false,
                ),
                _HelpSyntaxItem(
                  cmd: 'abrir whatsapp | abrir câmera | abrir wifi',
                  desc:
                      'Inicia qualquer aplicativo instalado ou painel do Android.',
                  highlight: false,
                ),
                _HelpSyntaxItem(
                  cmd: 'alarme 07:30 | timer 5 minutos | bateria',
                  desc:
                      'Cria alarmes/timers no relógio do sistema ou lê telemetria real.',
                  highlight: false,
                ),
                _HelpSyntaxItem(
                  cmd: '/security | /security lock | /settings | /history',
                  desc:
                      'Configura Duress PIN (Modo Coação), Kill Switch, provedores de IA e histórico.',
                  highlight: true,
                ),
                _HelpSyntaxItem(
                  cmd: 'Flip-to-Shush (Gesto Físico)',
                  desc:
                      'Vire o celular com a tela para baixo na mesa para calar a voz do núcleo imediatamente.',
                  highlight: false,
                ),
              ],
            ),
          ),
          SizedBox(
            width: double.infinity,
            child: OutlinedButton(
              onPressed: () => _setPanel(_ActivePanel.main),
              style: OutlinedButton.styleFrom(
                backgroundColor: const Color(0xFF18181D),
                foregroundColor: _accent,
                side: const BorderSide(color: _border),
                padding: const EdgeInsets.symmetric(vertical: 12),
                shape: RoundedRectangleBorder(
                  borderRadius: BorderRadius.circular(12),
                ),
              ),
              child: const Text(
                'ENTENDIDO, VOLTAR AO NÚCLEO',
                style: TextStyle(
                  fontSize: 11,
                  fontWeight: FontWeight.bold,
                ),
              ),
            ),
          ),
        ],
      );
}

class _HomeQuickAction extends StatelessWidget {
  const _HomeQuickAction({
    required this.icon,
    required this.label,
    required this.active,
    required this.onTap,
    this.onLongPress,
  });

  final IconData icon;
  final String label;
  final bool active;
  final VoidCallback onTap;
  final VoidCallback? onLongPress;

  @override
  Widget build(BuildContext context) {
    final accent = UltronTheme.accentOf(context);
    final accentDark = UltronTheme.accentDarkOf(context);
    final accentBorder = UltronTheme.accentBorderOf(context);
    return Material(
      color: active ? accentDark : UltronColors.surface,
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(14),
        side: BorderSide(
          color: active ? accentBorder : UltronColors.border,
        ),
      ),
      clipBehavior: Clip.antiAlias,
      child: InkWell(
        onTap: onTap,
        onLongPress: onLongPress,
        child: Padding(
          padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 10),
          child: Row(
            mainAxisAlignment: MainAxisAlignment.center,
            children: [
              Icon(
                icon,
                size: 16,
                color: active ? accent : UltronColors.textSecondary,
              ),
              const SizedBox(width: 6),
              Flexible(
                child: Text(
                  label,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: TextStyle(
                    color: active
                        ? UltronColors.textPrimary
                        : UltronColors.textSecondary,
                    fontSize: 12.5,
                    fontWeight: FontWeight.w500,
                  ),
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}

class _StageChip extends StatelessWidget {
  const _StageChip({
    required this.label,
    required this.icon,
    required this.onTap,
  });

  final String label;
  final IconData icon;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) => InkWell(
        onTap: onTap,
        borderRadius: BorderRadius.circular(10),
        child: Container(
          padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
          decoration: BoxDecoration(
            color: UltronColors.surfaceElevated,
            borderRadius: BorderRadius.circular(10),
            border: Border.all(color: UltronColors.border),
          ),
          child: Row(
            mainAxisSize: MainAxisSize.min,
            children: [
              Icon(icon, size: 13, color: UltronColors.textSecondary),
              const SizedBox(width: 6),
              Text(
                label,
                style: const TextStyle(
                  color: UltronColors.textPrimary,
                  fontSize: 11,
                  fontWeight: FontWeight.w500,
                ),
              ),
            ],
          ),
        ),
      );
}

class _QuickCommandCard extends StatelessWidget {
  const _QuickCommandCard({
    required this.command,
    required this.description,
    required this.onTap,
  });

  final String command;
  final String description;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) => InkWell(
        onTap: onTap,
        borderRadius: BorderRadius.circular(8),
        child: Container(
          padding: const EdgeInsets.all(8),
          decoration: BoxDecoration(
            color: const Color(0xFF18181D),
            borderRadius: BorderRadius.circular(8),
            border: Border.all(color: const Color(0xFF222228)),
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            mainAxisAlignment: MainAxisAlignment.center,
            children: [
              Text(
                command,
                style: const TextStyle(
                  color: Color(0xFF9A9AA3),
                  fontSize: 10,
                  fontWeight: FontWeight.bold,
                ),
              ),
              const SizedBox(height: 2),
              Text(
                description,
                style: const TextStyle(
                  color: Color(0xFF9A9AA3),
                  fontSize: 9,
                ),
                overflow: TextOverflow.ellipsis,
              ),
            ],
          ),
        ),
      );
}

class _TelemetryBox extends StatelessWidget {
  const _TelemetryBox({
    required this.title,
    required this.titleColor,
    required this.body,
  });

  final String title;
  final Color titleColor;
  final String body;

  @override
  Widget build(BuildContext context) => Container(
        width: double.infinity,
        padding: const EdgeInsets.all(10),
        decoration: BoxDecoration(
          color: const Color(0xFF18181D),
          borderRadius: BorderRadius.circular(8),
          border: Border.all(color: const Color(0xFF222228)),
        ),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(
              title,
              style: TextStyle(
                color: titleColor,
                fontSize: 10,
                fontWeight: FontWeight.bold,
              ),
            ),
            const SizedBox(height: 4),
            Text(
              body,
              style: const TextStyle(
                color: Color(0xFFEEEEEE),
                fontSize: 11,
              ),
            ),
          ],
        ),
      );
}

class _SecurityRow extends StatelessWidget {
  const _SecurityRow({
    required this.label,
    required this.value,
    required this.valueColor,
  });

  final String label;
  final String value;
  final Color valueColor;

  @override
  Widget build(BuildContext context) => Row(
        mainAxisAlignment: MainAxisAlignment.spaceBetween,
        children: [
          Text(
            label,
            style: const TextStyle(
              color: Color(0xFF9A9AA3),
              fontSize: 10,
            ),
          ),
          Text(
            value,
            style: TextStyle(
              color: valueColor,
              fontSize: 10,
              fontWeight: FontWeight.bold,
            ),
          ),
        ],
      );
}

class _HelpSyntaxItem extends StatelessWidget {
  const _HelpSyntaxItem({
    required this.cmd,
    required this.desc,
    required this.highlight,
  });

  final String cmd;
  final String desc;
  final bool highlight;

  @override
  Widget build(BuildContext context) => Container(
        margin: const EdgeInsets.only(bottom: 8),
        padding: const EdgeInsets.all(10),
        decoration: BoxDecoration(
          color: const Color(0xFF18181D),
          borderRadius: BorderRadius.circular(12),
          border: Border.all(color: const Color(0xFF222228)),
        ),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(
              cmd,
              style: TextStyle(
                color: highlight
                    ? const Color(0xFF9A9AA3)
                    : const Color(0xFFEEEEEE),
                fontSize: 11,
                fontWeight: FontWeight.bold,
              ),
            ),
            const SizedBox(height: 3),
            Text(
              desc,
              style: const TextStyle(
                color: Color(0xFF9A9AA3),
                fontSize: 10,
              ),
            ),
          ],
        ),
      );
}

class _CircularTelemetryGauge extends StatelessWidget {
  const _CircularTelemetryGauge({
    required this.value,
    required this.label,
    required this.subLabel,
    required this.percentage,
    required this.color,
  });

  final String value;
  final String label;
  final String subLabel;
  final double percentage;
  final Color color;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(vertical: 8, horizontal: 4),
      decoration: BoxDecoration(
        color: const Color(0xFF18181D),
        borderRadius: BorderRadius.circular(12),
        border: Border.all(color: const Color(0xFF222228)),
      ),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          SizedBox(
            width: 52,
            height: 52,
            child: Stack(
              alignment: Alignment.center,
              children: [
                const CircularProgressIndicator(
                  value: 1.0,
                  strokeWidth: 4.5,
                  color: Color(0xFF222228),
                ),
                CircularProgressIndicator(
                  value: percentage.clamp(0.0, 1.0),
                  strokeWidth: 4.5,
                  strokeCap: StrokeCap.round,
                  color: color,
                ),
                Text(
                  value,
                  style: const TextStyle(
                    color: Colors.white,
                    fontSize: 10.5,
                    fontWeight: FontWeight.bold,
                  ),
                ),
              ],
            ),
          ),
          const SizedBox(height: 5),
          Text(
            label,
            style: const TextStyle(
              color: Color(0xFF9A9AA3),
              fontSize: 8.5,
              fontWeight: FontWeight.bold,
              letterSpacing: 0.5,
            ),
          ),
          Text(
            subLabel,
            style: TextStyle(
              color: color,
              fontSize: 8,
              fontWeight: FontWeight.w600,
            ),
            maxLines: 1,
            overflow: TextOverflow.ellipsis,
          ),
        ],
      ),
    );
  }
}
