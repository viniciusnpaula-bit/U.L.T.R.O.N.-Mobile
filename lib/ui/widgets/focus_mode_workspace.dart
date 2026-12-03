import 'dart:async';
import 'dart:convert';
import 'dart:ui';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../../models/assistant_persona.dart';
import '../../models/execution_route_info.dart';
import '../../services/desktop_pairing_service.dart';
import '../../services/device_control_service.dart';
import '../../services/discreet_mode_service.dart';
import '../../services/gesture_config_service.dart';
import '../../services/knowledge_graph_service.dart';
import '../../services/shizuku_bridge_service.dart';
import '../../services/synthesis_protocol_service.dart';
import '../theme/ultron_theme.dart';
import 'core_orb.dart';
import 'execution_route_badge.dart';
import 'fluid_grid_backdrop.dart';
import 'focus_directional_gestures.dart';
import 'focus_utilities_card.dart';
import 'hybrid_telemetry_card.dart';
import 'knowledge_graph_card.dart';
import 'persona_radial_overlay.dart';
import 'shizuku_system_card.dart';

/// Entrada de resposta exibida no card principal do Palco Central.
class FocusResponseEntry {
  const FocusResponseEntry({
    required this.senderLabel,
    required this.visualContent,
    required this.timestamp,
    this.spokenSummary,
    this.isUser = false,
  });

  final String senderLabel;
  final String visualContent;
  final String timestamp;
  final String? spokenSummary;
  final bool isUser;
}

/// Workspace full-screen `EdgeToEdge` em 4 camadas do Modo Foco / Minimalista:
///
/// - Camada 0: `FluidGridBackdrop` reativo (`shaders/fluid_grid.frag`)
/// - Camada 1: `CoreOrb` com física de repouso (42%), fusão na Smart Island (`scale: 0.24`)
///             e elevação acima do teclado (`scale: 0.42`) atualizando `uCorePos`
/// - Camada 2: Palco Central com `PageView` *barge-in* horizontal e pull-down dismiss
/// - Camada 3: HUD `SafeArea` (Smart Island, Pílula de Comando e Dock 4 ícones)
class FocusModeWorkspace extends StatefulWidget {
  const FocusModeWorkspace({
    super.key,
    required this.activePersona,
    required this.coreShaderProgram,
    required this.fluidGridProgram,
    required this.audioLevel,
    required this.sending,
    required this.listeningVoice,
    required this.isSpeaking,
    required this.discreetState,
    required this.gestureConfig,
    required this.executionRoute,
    required this.shockTrigger,
    required this.activeCardIndex,
    required this.responses,
    required this.commandController,
    this.commandFocusNode,
    this.pendingImageBytes,
    this.pendingImageLabel,
    required this.onClearPendingImage,
    required this.onPickImage,
    required this.onSubmitCommand,
    required this.onToggleMic,
    required this.onOpenDrawer,
    required this.onExitFocusMode,
    required this.onOpenCard,
    required this.onDismissCard,
    required this.onSelectPersona,
    required this.onOpenGestureConfig,
    required this.onToggleDiscreetMode,
    required this.onStopSpeaking,
    required this.deviceStatus,
    required this.desktopStatus,
    required this.pcLanConfigured,
    this.pcTelemetrySummary,
    this.loadingPhoneTelemetry = false,
    this.loadingPcTelemetry = false,
    required this.onRefreshPhoneTelemetry,
    required this.onRefreshPcTelemetry,
    required this.onOpenDesktopPairing,
    required this.knowledgeGraph,
    this.loadingGraph = false,
    this.focusedNodeQuery,
    required this.onRefreshGraph,
    required this.onOpenVaultSettings,
    required this.shizukuAvailability,
    required this.onRefreshShizuku,
    required this.onRequestShizukuPermission,
    required this.onShizukuToggleWifi,
    required this.onShizukuToggleBluetooth,
    required this.onShizukuToggleRotationLock,
    required this.onShizukuMuteApp,
    required this.onShizukuForceStop,
    required this.upcomingEvents,
    required this.onMediaAction,
    required this.onAdjustVolume,
    required this.onSaveQuickNote,
    required this.onRefreshCalendar,
    required this.onNavigateMaps,
    this.unlockedPersonas = const <AssistantPersona>[AssistantPersona.ultron],
    this.onSmartIslandSwipe,
    this.isReadyForSecretHold = false,
    this.onSmartIslandHoldComplete,
    this.onReplaySynthesis,
    this.directionalGestureConfig = const FocusDirectionalGestureConfig(),
    this.onOpenVault,
  });

  final AssistantPersona activePersona;
  final List<AssistantPersona> unlockedPersonas;
  final SmartIslandSecretResult Function(double dx, double dy)?
      onSmartIslandSwipe;
  final bool isReadyForSecretHold;
  final VoidCallback? onSmartIslandHoldComplete;
  final VoidCallback? onReplaySynthesis;
  final FocusDirectionalGestureConfig directionalGestureConfig;
  final VoidCallback? onOpenVault;
  final FragmentProgram? coreShaderProgram;
  final FragmentProgram? fluidGridProgram;
  final double audioLevel;
  final bool sending;
  final bool listeningVoice;
  final bool isSpeaking;
  final DiscreetModeState discreetState;
  final GestureConfig gestureConfig;
  final ExecutionRouteInfo executionRoute;
  final int shockTrigger;

  /// `null` = repouso (sem card no Palco Central); `0..4` = índice do card aberto.
  final int? activeCardIndex;
  final List<FocusResponseEntry> responses;

  final TextEditingController commandController;
  final FocusNode? commandFocusNode;
  final Uint8List? pendingImageBytes;
  final String? pendingImageLabel;
  final VoidCallback onClearPendingImage;
  final VoidCallback onPickImage;
  final VoidCallback onSubmitCommand;
  final VoidCallback onToggleMic;
  final VoidCallback? onOpenDrawer;
  final VoidCallback onExitFocusMode;
  final ValueChanged<int> onOpenCard;
  final VoidCallback onDismissCard;
  final ValueChanged<AssistantPersona> onSelectPersona;
  final VoidCallback onOpenGestureConfig;
  final VoidCallback onToggleDiscreetMode;
  final VoidCallback onStopSpeaking;

  final DeviceStatus? deviceStatus;
  final DesktopConnectionStatus desktopStatus;
  final bool pcLanConfigured;
  final String? pcTelemetrySummary;
  final bool loadingPhoneTelemetry;
  final bool loadingPcTelemetry;
  final VoidCallback onRefreshPhoneTelemetry;
  final VoidCallback onRefreshPcTelemetry;
  final VoidCallback onOpenDesktopPairing;

  final KnowledgeGraphSnapshot knowledgeGraph;
  final bool loadingGraph;
  final String? focusedNodeQuery;
  final VoidCallback onRefreshGraph;
  final VoidCallback onOpenVaultSettings;

  final ShizukuAvailability shizukuAvailability;
  final VoidCallback onRefreshShizuku;
  final VoidCallback onRequestShizukuPermission;
  final ValueChanged<bool> onShizukuToggleWifi;
  final ValueChanged<bool> onShizukuToggleBluetooth;
  final ValueChanged<bool> onShizukuToggleRotationLock;
  final void Function(String packageOrApp, bool muted) onShizukuMuteApp;
  final ValueChanged<String> onShizukuForceStop;

  final List<CalendarEvent> upcomingEvents;
  final ValueChanged<String> onMediaAction;
  final ValueChanged<String> onAdjustVolume;
  final ValueChanged<String> onSaveQuickNote;
  final VoidCallback onRefreshCalendar;
  final ValueChanged<String> onNavigateMaps;

  @override
  State<FocusModeWorkspace> createState() => _FocusModeWorkspaceState();
}

class _FocusModeWorkspaceState extends State<FocusModeWorkspace>
    with TickerProviderStateMixin {
  static const double _orbBaseSize = 200.0;
  static const int _pageCount = 5;

  late final AnimationController _physicsCtrl;
  late final AnimationController _holdRingCtrl;
  late Animation<double> _normYAnim;
  late Animation<double> _scaleAnim;
  double _currentNormY = 0.42;
  double _currentScale = 1.0;

  late PageController _pageController;
  late final FocusNode _internalFocusNode;
  bool _showPersonaRadial = false;
  double _dragPullOffset = 0.0;

  Offset _islandDragDelta = Offset.zero;
  SmartIslandSecretFeedback _islandPulse = SmartIslandSecretFeedback.none;
  Timer? _islandPulseTimer;
  int _lastHoldHapticStep = -1;

  Timer? _orbHoldTimer;
  bool _orbHoldArmedForVolume = false;
  double _orbDownY = 0.0;
  double _orbLastVolY = 0.0;
  bool _orbVolumeDragActive = false;
  bool _orbQuickDragStarted = false;
  String? _volumeHudBadge;
  Timer? _volumeHudTimer;
  DateTime? _lastOrbTapAt;
  DateTime? _lastIslandTapAt;
  int _islandTapStreak = 0;

  FocusNode get _effectiveFocusNode =>
      widget.commandFocusNode ?? _internalFocusNode;

  @override
  void initState() {
    super.initState();
    _internalFocusNode = FocusNode();
    _pageController = PageController(
      initialPage: (widget.activeCardIndex ?? 0).clamp(0, _pageCount - 1),
    );
    _physicsCtrl = AnimationController(
      vsync: this,
      duration: const Duration(milliseconds: 450),
    )..addListener(() {
        setState(() {
          _currentNormY = _normYAnim.value;
          _currentScale = _scaleAnim.value;
        });
      });
    _holdRingCtrl = AnimationController(
      vsync: this,
      duration: const Duration(milliseconds: 2000),
    )
      ..addListener(() {
        if (!mounted) return;
        final step = (_holdRingCtrl.value * 5).floor();
        if (_holdRingCtrl.isAnimating && step > _lastHoldHapticStep) {
          _lastHoldHapticStep = step;
          HapticFeedback.selectionClick();
        }
        setState(() {});
      })
      ..addStatusListener((status) {
        if (status == AnimationStatus.completed) {
          HapticFeedback.heavyImpact();
          _lastHoldHapticStep = -1;
          widget.onSmartIslandHoldComplete?.call();
          if (mounted) {
            _holdRingCtrl.reset();
          }
        }
      });
    _normYAnim = AlwaysStoppedAnimation<double>(_currentNormY);
    _scaleAnim = AlwaysStoppedAnimation<double>(_currentScale);
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    _schedulePhysicsUpdate(animate: false);
  }

  @override
  void didUpdateWidget(covariant FocusModeWorkspace oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (widget.activeCardIndex != null &&
        widget.activeCardIndex != oldWidget.activeCardIndex) {
      final target = widget.activeCardIndex!.clamp(0, _pageCount - 1);
      if (_pageController.hasClients) {
        if ((_pageController.page?.round() ?? -1) != target) {
          _pageController.animateToPage(
            target,
            duration: const Duration(milliseconds: 280),
            curve: Curves.easeOutCubic,
          );
        }
      } else {
        _pageController.dispose();
        _pageController = PageController(initialPage: target);
      }
    }
    _schedulePhysicsUpdate(animate: true);
  }

  void _schedulePhysicsUpdate({required bool animate}) {
    final mq = MediaQuery.of(context);
    final totalH = mq.size.height <= 0 ? 800.0 : mq.size.height;
    final topPad = mq.padding.top;
    final bottomInset = mq.viewInsets.bottom;
    final bottomPad = mq.padding.bottom;

    final keyboardOpen = bottomInset > 20.0;
    final cardOpen = widget.activeCardIndex != null;

    late final double targetY;
    late final double targetScale;

    if (keyboardOpen) {
      // Teclado ativo: Núcleo acima da pílula de comando com scale 0.42
      final pillTopY = totalH - bottomInset - bottomPad - 134.0;
      targetY = (pillTopY / totalH).clamp(0.14, 0.72);
      targetScale = 0.42;
    } else if (cardOpen) {
      // Card aberto: Núcleo funde suavemente na cápsula Smart Island superior (scale 0.24)
      final islandCenterY = topPad + 28.0;
      targetY = (islandCenterY / totalH).clamp(0.04, 0.22);
      targetScale = 0.24;
    } else {
      // Repouso: Núcleo centralizado em ~42% da altura
      targetY = 0.42;
      targetScale = 1.0;
    }

    if ((targetY - _normYAnim.value).abs() < 0.002 &&
        (targetScale - _scaleAnim.value).abs() < 0.002) {
      return;
    }

    if (!animate) {
      _currentNormY = targetY;
      _currentScale = targetScale;
      _normYAnim = AlwaysStoppedAnimation<double>(targetY);
      _scaleAnim = AlwaysStoppedAnimation<double>(targetScale);
      return;
    }

    final curved = CurvedAnimation(
      parent: _physicsCtrl,
      curve: Curves.easeOutCubic,
    );
    _normYAnim = Tween<double>(
      begin: _currentNormY,
      end: targetY,
    ).animate(curved);
    _scaleAnim = Tween<double>(
      begin: _currentScale,
      end: targetScale,
    ).animate(curved);
    _physicsCtrl
      ..reset()
      ..forward();
  }

  @override
  void dispose() {
    _islandPulseTimer?.cancel();
    _volumeHudTimer?.cancel();
    _orbHoldTimer?.cancel();
    _physicsCtrl.dispose();
    _holdRingCtrl.dispose();
    _pageController.dispose();
    _internalFocusNode.dispose();
    super.dispose();
  }

  void _triggerIslandPulse(SmartIslandSecretFeedback feedback) {
    _islandPulseTimer?.cancel();
    if (feedback == SmartIslandSecretFeedback.none) {
      setState(() => _islandPulse = SmartIslandSecretFeedback.none);
      return;
    }
    if (feedback == SmartIslandSecretFeedback.dualPulse) {
      HapticFeedback.mediumImpact();
    } else {
      HapticFeedback.lightImpact();
    }
    setState(() => _islandPulse = feedback);
    _islandPulseTimer = Timer(const Duration(milliseconds: 360), () {
      if (mounted) {
        setState(() => _islandPulse = SmartIslandSecretFeedback.none);
      }
    });
  }

  void _executeGestureAction(GestureAction action) {
    HapticFeedback.lightImpact();
    switch (action) {
      case GestureAction.toggleVoice:
        widget.onToggleMic();
        break;
      case GestureAction.openPersonaRadial:
        // Zero-Spoiler: nunca abre seletor de perfis se apenas U.L.T.R.O.N. existir.
        if (widget.unlockedPersonas.length > 1) {
          setState(() => _showPersonaRadial = true);
        }
        break;
      case GestureAction.focusCommandInput:
        _effectiveFocusNode.requestFocus();
        break;
      case GestureAction.dismissCard:
        widget.onDismissCard();
        break;
      case GestureAction.toggleDiscreetMode:
        widget.onToggleDiscreetMode();
        break;
      case GestureAction.openTelemetryCard:
        widget.onOpenCard(1);
        break;
      case GestureAction.openKnowledgeGraph:
        widget.onOpenCard(2);
        break;
      case GestureAction.openShizukuPanel:
        widget.onOpenCard(3);
        break;
      case GestureAction.stopSpeaking:
        widget.onStopSpeaking();
        break;
      case GestureAction.toggleFocusMode:
        widget.onExitFocusMode();
        break;
    }
  }

  void _executeDirectionalAction(FocusDirectionalAction action) {
    if (action == FocusDirectionalAction.none) return;
    HapticFeedback.lightImpact();
    switch (action) {
      case FocusDirectionalAction.none:
        return;
      case FocusDirectionalAction.toggleVoice:
        widget.onToggleMic();
        break;
      case FocusDirectionalAction.openPersonaRadial:
        if (widget.unlockedPersonas.length > 1) {
          setState(() => _showPersonaRadial = true);
        }
        break;
      case FocusDirectionalAction.focusCommandInput:
        _effectiveFocusNode.requestFocus();
        break;
      case FocusDirectionalAction.dismissCard:
        widget.onDismissCard();
        break;
      case FocusDirectionalAction.toggleDiscreetMode:
        widget.onToggleDiscreetMode();
        break;
      case FocusDirectionalAction.openTelemetryCard:
        widget.onOpenCard(1);
        break;
      case FocusDirectionalAction.openKnowledgeGraph:
        widget.onOpenCard(2);
        break;
      case FocusDirectionalAction.openShizukuPanel:
        widget.onOpenCard(3);
        break;
      case FocusDirectionalAction.openMediaUtilities:
        widget.onOpenCard(4);
        break;
      case FocusDirectionalAction.stopSpeaking:
        widget.onStopSpeaking();
        break;
      case FocusDirectionalAction.openVault:
        _triggerOpenVault();
        break;
    }
  }

  void _triggerOpenVault() {
    HapticFeedback.mediumImpact();
    if (widget.onOpenVault != null) {
      widget.onOpenVault!();
      return;
    }
    unawaited(
      VaultLauncherBridge.openVault(
        activePersona: widget.activePersona,
        discreetMode: widget.discreetState.effectiveSilent,
      ),
    );
  }

  void _showVolumeBadge(String label) {
    _volumeHudTimer?.cancel();
    setState(() => _volumeHudBadge = label);
    _volumeHudTimer = Timer(const Duration(milliseconds: 900), () {
      if (mounted) {
        setState(() => _volumeHudBadge = null);
      }
    });
  }

  String _cardTitle(int index) => switch (index) {
        0 => 'RESPOSTA & VOZ',
        1 => 'TELEMETRIA HÍBRIDA',
        2 => 'GRAFO OBSIDIAN',
        3 => 'SISTEMA SHIZUKU',
        _ => 'MÍDIA, AGENDA & MAPAS',
      };

  @override
  Widget build(BuildContext context) {
    final accent = widget.activePersona.accentColor;
    final size = MediaQuery.sizeOf(context);
    final viewInsetsBottom = MediaQuery.viewInsetsOf(context).bottom;
    final keyboardOpen = viewInsetsBottom > 20.0;
    final cardOpen = widget.activeCardIndex != null && !keyboardOpen;
    final effectiveOrbSize = _orbBaseSize * _currentScale;
    final orbLeft = (size.width / 2) - (effectiveOrbSize / 2);
    final orbTop = (size.height * _currentNormY) - (effectiveOrbSize / 2);

    final statusSummary = widget.sending
        ? 'Processando...'
        : widget.listeningVoice
            ? 'Ouvindo...'
            : widget.isSpeaking
                ? 'Falando...'
                : widget.discreetState.effectiveSilent
                    ? 'Modo Discreto'
                    : 'Pronto';

    final smartIslandLabel = widget.isSpeaking
        ? widget.activePersona.speakingHudCaption.toUpperCase()
        : '${widget.activePersona.displayName} · ${statusSummary.toUpperCase()}';

    return Material(
      key: const Key('focus_mode_workspace'),
      color: const Color(0xFF07090D),
      child: Stack(
        children: [
          // Camada 0: EdgeToEdge Fluid Grid GLSL Backdrop
          Positioned.fill(
            child: FluidGridBackdrop(
              key: const Key('focus_fluid_grid'),
              program: widget.fluidGridProgram,
              accentColor: accent,
              coreNormalizedPos: Offset(0.5, _currentNormY),
              audioLevel: widget.audioLevel,
              isActive:
                  widget.sending || widget.listeningVoice || widget.isSpeaking,
              shockTrigger: widget.shockTrigger,
            ),
          ),

          // Camada 1: CoreOrb com física contínua, drag de volume (hold >= 180ms) e gestos 4 direções
          Positioned(
            left: orbLeft,
            top: orbTop,
            width: effectiveOrbSize,
            height: effectiveOrbSize,
            child: Listener(
              onPointerDown: (ev) {
                _orbHoldTimer?.cancel();
                _orbHoldArmedForVolume = false;
                _orbDownY = ev.position.dy;
                _orbLastVolY = ev.position.dy;
                _orbVolumeDragActive = false;
                _orbQuickDragStarted = false;
                _orbHoldTimer = Timer(const Duration(milliseconds: 180), () {
                  if (mounted && !_orbQuickDragStarted) {
                    _orbHoldArmedForVolume = true;
                  }
                });
              },
              onPointerMove: (ev) {
                final totalDy = ev.position.dy - _orbDownY;
                if (!_orbVolumeDragActive && !_orbQuickDragStarted) {
                  if (totalDy.abs() >= 12.0) {
                    if (_orbHoldArmedForVolume) {
                      _orbVolumeDragActive = true;
                      _orbLastVolY = _orbDownY;
                      HapticFeedback.selectionClick();
                    } else {
                      _orbQuickDragStarted = true;
                      _orbHoldTimer?.cancel();
                    }
                  }
                }
                if (_orbVolumeDragActive) {
                  final stepDy = ev.position.dy - _orbLastVolY;
                  if (stepDy <= -26.0) {
                    _orbLastVolY = ev.position.dy;
                    widget.onAdjustVolume('up');
                    _showVolumeBadge('VOLUME +');
                  } else if (stepDy >= 26.0) {
                    _orbLastVolY = ev.position.dy;
                    widget.onAdjustVolume('down');
                    _showVolumeBadge('VOLUME -');
                  }
                }
              },
              onPointerUp: (_) {
                _orbHoldTimer?.cancel();
                _orbHoldArmedForVolume = false;
                _orbQuickDragStarted = false;
              },
              onPointerCancel: (_) {
                _orbHoldTimer?.cancel();
                _orbHoldArmedForVolume = false;
                _orbVolumeDragActive = false;
                _orbQuickDragStarted = false;
              },
              child: GestureDetector(
                key: const Key('focus_core_orb_hit'),
                behavior: HitTestBehavior.opaque,
                onTap: () {
                  final now = DateTime.now();
                  final prevTap = _lastOrbTapAt;
                  _lastOrbTapAt = now;
                  if (widget.directionalGestureConfig.vaultTriggerMode ==
                          VaultSecretTriggerMode.doubleTapOrb &&
                      prevTap != null &&
                      now.difference(prevTap).inMilliseconds <= 280) {
                    _lastOrbTapAt = null;
                    _triggerOpenVault();
                    return;
                  }
                  _executeGestureAction(
                    widget.gestureConfig.actionFor(GestureSlot.coreShortTap),
                  );
                },
                onLongPress: () {
                  if (_orbVolumeDragActive) return;
                  _executeGestureAction(
                    widget.gestureConfig.actionFor(GestureSlot.coreLongPress),
                  );
                },
                onVerticalDragEnd: (details) {
                  if (_orbVolumeDragActive) {
                    _orbVolumeDragActive = false;
                    return;
                  }
                  final v = details.primaryVelocity ?? 0.0;
                  if (v.abs() > 140) {
                    final dir = v < 0
                        ? FocusSwipeDirection.up
                        : FocusSwipeDirection.down;
                    final dirAction =
                        widget.directionalGestureConfig.actionFor(dir);
                    if (dirAction != FocusDirectionalAction.none) {
                      _executeDirectionalAction(dirAction);
                    } else {
                      _executeGestureAction(
                        widget.gestureConfig
                            .actionFor(GestureSlot.coreVerticalDrag),
                      );
                    }
                  }
                },
                onHorizontalDragEnd: (details) {
                  if (_orbVolumeDragActive) {
                    _orbVolumeDragActive = false;
                    return;
                  }
                  final v = details.primaryVelocity ?? 0.0;
                  if (v.abs() > 140) {
                    final dir = v < 0
                        ? FocusSwipeDirection.left
                        : FocusSwipeDirection.right;
                    _executeDirectionalAction(
                      widget.directionalGestureConfig.actionFor(dir),
                    );
                  }
                },
                child: CoreOrb(
                  stage: CoreStage.center,
                  shaderProgram: widget.coreShaderProgram,
                  energy: (0.2 + widget.audioLevel * 0.9).clamp(0.15, 1.2),
                  accentColor: accent,
                  coreProfile: widget.activePersona.wakeProfile,
                ),
              ),
            ),
          ),

          if (_volumeHudBadge != null)
            Positioned(
              top: 74,
              left: 0,
              right: 0,
              child: IgnorePointer(
                child: Center(
                  child: Container(
                    key: const Key('focus_volume_drag_badge'),
                    padding: const EdgeInsets.symmetric(
                      horizontal: 12,
                      vertical: 5,
                    ),
                    decoration: BoxDecoration(
                      color: const Color(0xCC252A30),
                      borderRadius: BorderRadius.circular(999),
                      border: Border.all(
                        color: const Color(0x26BFC7CE),
                      ),
                    ),
                    child: Text(
                      _volumeHudBadge!,
                      style: UltronTheme.mono.copyWith(
                        fontSize: 10.5,
                        letterSpacing: 1.2,
                        color: accent,
                        fontWeight: FontWeight.w700,
                      ),
                    ),
                  ),
                ),
              ),
            ),

          // Camada 2 + 3: HUD SafeArea + Palco Central + Pílula + Dock
          Positioned.fill(
            child: SafeArea(
              child: Column(
                children: [
                  _buildTopSmartIslandBar(accent, smartIslandLabel),
                  Expanded(
                    child: cardOpen
                        ? _buildCentralStage(accent)
                        : _buildRestHintArea(accent, keyboardOpen),
                  ),
                  _buildBottomHud(
                    accent: accent,
                    viewInsetsBottom: viewInsetsBottom,
                    keyboardOpen: keyboardOpen,
                  ),
                ],
              ),
            ),
          ),

          // Overlay radial de personas (somente após desbloqueio Nível 1+)
          if (_showPersonaRadial && widget.unlockedPersonas.length > 1)
            Positioned.fill(
              child: PersonaRadialOverlay(
                activePersona: widget.activePersona,
                unlockedPersonas: widget.unlockedPersonas,
                onReplaySynthesis: widget.onReplaySynthesis,
                onSelect: (persona) {
                  setState(() => _showPersonaRadial = false);
                  widget.onSelectPersona(persona);
                },
                onDismiss: () => setState(() => _showPersonaRadial = false),
              ),
            ),
        ],
      ),
    );
  }

  Widget _buildTopSmartIslandBar(Color accent, String statusSummary) {
    return Padding(
      padding: const EdgeInsets.fromLTRB(12, 8, 12, 4),
      child: Row(
        children: [
          IconButton(
            key: const Key('ultron_menu_button'),
            tooltip: 'Navegação',
            onPressed: widget.onOpenDrawer,
            icon: const Icon(
              Icons.menu_rounded,
              color: UltronColors.textPrimary,
            ),
          ),
          const SizedBox(width: 4),
          Expanded(
            child: Center(
              child: GestureDetector(
                onPanStart: (_) => _islandDragDelta = Offset.zero,
                onPanUpdate: (d) => _islandDragDelta += d.delta,
                onPanEnd: (_) {
                  final delta = _islandDragDelta;
                  _islandDragDelta = Offset.zero;
                  if (widget.onSmartIslandSwipe != null &&
                      delta.distance > 14.0) {
                    final res = widget.onSmartIslandSwipe!(delta.dx, delta.dy);
                    _triggerIslandPulse(res.feedback);
                  }
                },
                onLongPressStart: (_) {
                  if (widget.isReadyForSecretHold) {
                    _lastHoldHapticStep = -1;
                    _holdRingCtrl.forward(from: 0.0);
                  }
                },
                onLongPressEnd: (_) {
                  if (_holdRingCtrl.isAnimating) {
                    _holdRingCtrl.reset();
                  }
                },
                onLongPressCancel: () {
                  if (_holdRingCtrl.isAnimating) {
                    _holdRingCtrl.reset();
                  }
                },
                child: CustomPaint(
                  foregroundPainter: _holdRingCtrl.value > 0
                      ? _IslandGoldRingPainter(progress: _holdRingCtrl.value)
                      : null,
                  child: InkWell(
                    key: const Key('focus_smart_island_pill'),
                    borderRadius: BorderRadius.circular(999),
                    onTap: () {
                      if (widget.directionalGestureConfig.vaultTriggerMode ==
                          VaultSecretTriggerMode.tripleTapIsland) {
                        final now = DateTime.now();
                        final prev = _lastIslandTapAt;
                        _lastIslandTapAt = now;
                        if (prev != null &&
                            now.difference(prev).inMilliseconds <= 380) {
                          _islandTapStreak++;
                          if (_islandTapStreak >= 3) {
                            _islandTapStreak = 0;
                            _lastIslandTapAt = null;
                            _triggerOpenVault();
                            return;
                          }
                        } else {
                          _islandTapStreak = 1;
                        }
                      }
                      if (widget.activeCardIndex == null) {
                        widget.onOpenCard(0);
                      } else {
                        widget.onDismissCard();
                      }
                    },
                    child: ClipRRect(
                      borderRadius: BorderRadius.circular(999),
                      child: BackdropFilter(
                        filter: ImageFilter.blur(sigmaX: 18, sigmaY: 18),
                        child: AnimatedContainer(
                          duration: const Duration(milliseconds: 160),
                          height: 44,
                          padding: const EdgeInsets.symmetric(horizontal: 14),
                          decoration: BoxDecoration(
                            color: const Color.fromRGBO(8, 10, 15, 0.78),
                            borderRadius: BorderRadius.circular(999),
                            gradient: _islandPulse ==
                                    SmartIslandSecretFeedback.dualPulse
                                ? const LinearGradient(
                                    colors: [
                                      Color(0x55D92332),
                                      Color.fromRGBO(8, 10, 15, 0.78),
                                      Color(0x553E8FBF),
                                    ],
                                  )
                                : null,
                            border: Border.all(
                              width: _islandPulse !=
                                      SmartIslandSecretFeedback.none
                                  ? 1.6
                                  : 1.0,
                              color: switch (_islandPulse) {
                                SmartIslandSecretFeedback.crimsonPulse =>
                                  const Color(0xFFD92332),
                                SmartIslandSecretFeedback.cobaltPulse =>
                                  const Color(0xFF3E8FBF),
                                SmartIslandSecretFeedback.dualPulse =>
                                  const Color(0xFF6EC4F7),
                                _ => widget.activeCardIndex != null
                                    ? accent.withValues(alpha: 0.55)
                                    : const Color.fromRGBO(191, 199, 206, 0.12),
                              },
                            ),
                          ),
                          child: Row(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              // Reserva espaço para o núcleo fundido quando um card estiver aberto
                              AnimatedContainer(
                                duration: const Duration(milliseconds: 280),
                                width: widget.activeCardIndex != null ? 36 : 8,
                                height: 8,
                                alignment: Alignment.centerLeft,
                                child: widget.activeCardIndex != null
                                    ? const SizedBox.shrink()
                                    : Container(
                                        width: 8,
                                        height: 8,
                                        decoration: BoxDecoration(
                                          color: accent,
                                          shape: BoxShape.circle,
                                        ),
                                      ),
                              ),
                              const SizedBox(width: 8),
                              Flexible(
                                child: Text(
                                  statusSummary,
                                  maxLines: 1,
                                  overflow: TextOverflow.ellipsis,
                                  style: UltronTheme.mono.copyWith(
                                    fontSize: 10,
                                    letterSpacing: 1.8,
                                    fontWeight: FontWeight.w600,
                                    fontFeatures: const [
                                      FontFeature.tabularFigures(),
                                    ],
                                    color: UltronColors.textPrimary,
                                  ),
                                ),
                              ),
                              if (widget.discreetState.effectiveSilent) ...[
                                const SizedBox(width: 6),
                                const Icon(
                                  Icons.volume_off_rounded,
                                  size: 14,
                                  color: Color(0xFFF59E0B),
                                ),
                              ],
                            ],
                          ),
                        ),
                      ),
                    ),
                  ),
                ),
              ),
            ),
          ),
          const SizedBox(width: 2),
          IconButton(
            key: const Key('focus_vault_secret_btn'),
            tooltip: 'Cofre Secreto',
            onPressed: _triggerOpenVault,
            visualDensity: VisualDensity.compact,
            icon: Icon(
              Icons.shield_outlined,
              size: 18,
              color: const Color(0xFFBFC7CE).withValues(alpha: 0.42),
            ),
          ),
          IconButton(
            key: const Key('focus_gestures_button'),
            tooltip: 'Configurar gestos',
            onPressed: widget.onOpenGestureConfig,
            icon: const Icon(
              Icons.touch_app_outlined,
              size: 20,
              color: UltronColors.textSecondary,
            ),
          ),
          IconButton(
            key: const Key('focus_exit_button'),
            tooltip: 'Modo Clássico',
            onPressed: widget.onExitFocusMode,
            icon: const Icon(
              Icons.view_agenda_outlined,
              size: 20,
              color: UltronColors.textSecondary,
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildRestHintArea(Color accent, bool keyboardOpen) {
    final latest = widget.responses.isNotEmpty ? widget.responses.last : null;
    if (keyboardOpen || latest == null) {
      return const IgnorePointer(child: SizedBox.shrink());
    }
    return Align(
      alignment: const Alignment(0, 0.68),
      child: Padding(
        padding: const EdgeInsets.symmetric(horizontal: 24),
        child: GestureDetector(
          onTap: () => widget.onOpenCard(0),
          child: ClipRRect(
            borderRadius: BorderRadius.circular(14),
            child: BackdropFilter(
              filter: ImageFilter.blur(sigmaX: 18, sigmaY: 18),
              child: Container(
                padding: const EdgeInsets.symmetric(
                  horizontal: 14,
                  vertical: 10,
                ),
                decoration: BoxDecoration(
                  color: const Color.fromRGBO(13, 17, 24, 0.70),
                  borderRadius: BorderRadius.circular(14),
                  border: Border.all(
                    color: const Color.fromRGBO(191, 199, 206, 0.10),
                  ),
                ),
                child: Text(
                  latest.spokenSummary ?? latest.visualContent,
                  maxLines: 2,
                  overflow: TextOverflow.ellipsis,
                  textAlign: TextAlign.center,
                  style: const TextStyle(
                    color: UltronColors.textSecondary,
                    fontSize: 12.5,
                  ),
                ),
              ),
            ),
          ),
        ),
      ),
    );
  }

  Widget _buildCentralStage(Color accent) {
    final currentIdx = (widget.activeCardIndex ?? 0).clamp(0, _pageCount - 1);
    return AnimatedSwitcher(
      duration: const Duration(milliseconds: 260),
      child: Transform.translate(
        key: const Key('focus_central_stage'),
        offset: Offset(0, _dragPullOffset),
        child: Container(
          margin: const EdgeInsets.fromLTRB(14, 8, 14, 8),
          decoration: BoxDecoration(
            color: const Color(0xEB080A0F),
            borderRadius: BorderRadius.circular(20),
            border: Border.all(
              color: const Color.fromRGBO(191, 199, 206, 0.14),
            ),
          ),
          child: Column(
            children: [
              // Alça superior pull-down-to-dismiss + Cabeçalho com ExecutionRouteBadge
              GestureDetector(
                key: const Key('focus_card_pull_handle'),
                behavior: HitTestBehavior.opaque,
                onVerticalDragUpdate: (details) {
                  if (details.delta.dy > 0 || _dragPullOffset > 0) {
                    setState(() {
                      _dragPullOffset = (_dragPullOffset + details.delta.dy)
                          .clamp(0.0, 140.0);
                    });
                  }
                },
                onVerticalDragEnd: (details) {
                  final velocity = details.primaryVelocity ?? 0.0;
                  if (_dragPullOffset >= 64.0 || velocity > 420.0) {
                    setState(() => _dragPullOffset = 0.0);
                    _executeGestureAction(
                      widget.gestureConfig
                          .actionFor(GestureSlot.cardPullDown),
                    );
                  } else {
                    setState(() => _dragPullOffset = 0.0);
                  }
                },
                child: Padding(
                  padding: const EdgeInsets.fromLTRB(14, 8, 8, 6),
                  child: Column(
                    children: [
                      Container(
                        width: 36,
                        height: 4,
                        decoration: BoxDecoration(
                          color: UltronColors.border,
                          borderRadius: BorderRadius.circular(99),
                        ),
                      ),
                      const SizedBox(height: 8),
                      Row(
                        children: [
                          Flexible(
                            flex: 2,
                            child: Text(
                              _cardTitle(currentIdx),
                              maxLines: 1,
                              overflow: TextOverflow.ellipsis,
                              style: UltronTheme.mono.copyWith(
                                fontSize: 11,
                                fontWeight: FontWeight.w700,
                                color: UltronColors.textPrimary,
                              ),
                            ),
                          ),
                          const SizedBox(width: 8),
                          Expanded(
                            flex: 3,
                            child: Align(
                              alignment: Alignment.centerLeft,
                              child: ExecutionRouteBadge(
                                route: widget.executionRoute,
                                personaAccent: accent,
                              ),
                            ),
                          ),
                          IconButton(
                            key: const Key('focus_card_close_btn'),
                            visualDensity: VisualDensity.compact,
                            tooltip: 'Recolher card',
                            onPressed: widget.onDismissCard,
                            icon: const Icon(
                              Icons.keyboard_arrow_down_rounded,
                              color: UltronColors.textSecondary,
                            ),
                          ),
                        ],
                      ),
                    ],
                  ),
                ),
              ),
              const Divider(height: 1, color: UltronColors.border),
              Expanded(
                child: PageView(
                  key: const Key('focus_central_pageview'),
                  controller: _pageController,
                  onPageChanged: (idx) => widget.onOpenCard(idx),
                  children: [
                    _buildResponseCard(accent),
                    Padding(
                      padding: const EdgeInsets.all(12),
                      child: HybridTelemetryCard(
                        accentColor: accent,
                        deviceStatus: widget.deviceStatus,
                        desktopStatus: widget.desktopStatus,
                        pcLanConfigured: widget.pcLanConfigured,
                        pcTelemetrySummary: widget.pcTelemetrySummary,
                        loadingPhone: widget.loadingPhoneTelemetry,
                        loadingPc: widget.loadingPcTelemetry,
                        onRefreshPhone: widget.onRefreshPhoneTelemetry,
                        onRefreshPc: widget.onRefreshPcTelemetry,
                        onOpenPairing: widget.onOpenDesktopPairing,
                      ),
                    ),
                    Padding(
                      padding: const EdgeInsets.all(12),
                      child: KnowledgeGraphCard(
                        snapshot: widget.knowledgeGraph,
                        accentColor: accent,
                        loading: widget.loadingGraph,
                        focusedNodeQuery: widget.focusedNodeQuery,
                        onRefresh: widget.onRefreshGraph,
                        onOpenVaultSettings: widget.onOpenVaultSettings,
                      ),
                    ),
                    Padding(
                      padding: const EdgeInsets.all(12),
                      child: ShizukuSystemCard(
                        accentColor: accent,
                        availability: widget.shizukuAvailability,
                        onRefreshStatus: widget.onRefreshShizuku,
                        onRequestPermission: widget.onRequestShizukuPermission,
                        onToggleWifi: widget.onShizukuToggleWifi,
                        onToggleBluetooth: widget.onShizukuToggleBluetooth,
                        onToggleRotationLock:
                            widget.onShizukuToggleRotationLock,
                        onMuteAppNotifications: widget.onShizukuMuteApp,
                        onForceStopPackage: widget.onShizukuForceStop,
                      ),
                    ),
                    Padding(
                      padding: const EdgeInsets.all(12),
                      child: FocusUtilitiesCard(
                        accentColor: accent,
                        upcomingEvents: widget.upcomingEvents,
                        onMediaAction: widget.onMediaAction,
                        onAdjustVolume: widget.onAdjustVolume,
                        onSaveQuickNote: widget.onSaveQuickNote,
                        onRefreshCalendar: widget.onRefreshCalendar,
                        onNavigateMaps: widget.onNavigateMaps,
                      ),
                    ),
                  ],
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }

  Widget _buildResponseCard(Color accent) {
    final entries = widget.responses.reversed.toList(growable: false);
    if (entries.isEmpty) {
      return const Center(
        child: Text(
          'Nenhuma resposta ainda. Toque no núcleo ou digite abaixo.',
          style: TextStyle(color: UltronColors.textMuted, fontSize: 12.5),
        ),
      );
    }

    return ListView.separated(
      key: const Key('focus_response_list'),
      padding: const EdgeInsets.all(12),
      itemCount: entries.length,
      separatorBuilder: (_, __) => const SizedBox(height: 10),
      itemBuilder: (context, index) {
        final item = entries[index];
        final isSilent = widget.discreetState.effectiveSilent;
        return Container(
          padding: const EdgeInsets.all(12),
          decoration: BoxDecoration(
            color: item.isUser
                ? const Color(0xFF252A30).withValues(alpha: 0.45)
                : const Color(0xFF080A0F),
            borderRadius: BorderRadius.circular(14),
            border: Border.all(
              color: item.isUser
                  ? const Color.fromRGBO(191, 199, 206, 0.14)
                  : accent.withValues(alpha: 0.35),
            ),
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                children: [
                  Flexible(
                    child: Text(
                      item.senderLabel,
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: UltronTheme.mono.copyWith(
                        fontSize: 10.5,
                        fontWeight: FontWeight.w700,
                        color: item.isUser ? UltronColors.textSecondary : accent,
                      ),
                    ),
                  ),
                  if (!item.isUser && (item.spokenSummary != null || isSilent)) ...[
                    const SizedBox(width: 8),
                    Flexible(
                      child: Align(
                        alignment: Alignment.centerRight,
                        child: Text(
                          isSilent
                              ? 'DISCRETO // TEXTO'
                              : 'VOZ // RESUMO',
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                          style: UltronTheme.mono.copyWith(
                            fontSize: 9,
                            color: isSilent
                                ? const Color(0xFFF59E0B)
                                : const Color(0xFF10B981),
                          ),
                        ),
                      ),
                    ),
                  ],
                ],
              ),
              const SizedBox(height: 6),
              SelectableText(
                item.visualContent,
                style: const TextStyle(
                  color: UltronColors.textPrimary,
                  fontSize: 13.5,
                  height: 1.4,
                ),
              ),
              if (!item.isUser &&
                  !isSilent &&
                  (item.spokenSummary ?? '').trim().isNotEmpty &&
                  item.spokenSummary!.trim() != item.visualContent.trim()) ...[
                const SizedBox(height: 8),
                const Divider(
                  height: 1,
                  color: Color.fromRGBO(191, 199, 206, 0.12),
                ),
                const SizedBox(height: 6),
                Text(
                  'Síntese falada: ${item.spokenSummary}',
                  style: const TextStyle(
                    color: UltronColors.textSecondary,
                    fontSize: 11.5,
                  ),
                ),
              ],
            ],
          ),
        );
      },
    );
  }

  Widget _buildBottomHud({
    required Color accent,
    required double viewInsetsBottom,
    required bool keyboardOpen,
  }) {
    final activeIdx = widget.activeCardIndex;
    return Padding(
      padding: EdgeInsets.fromLTRB(12, 4, 12, 8 + viewInsetsBottom),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          // Pílula flutuante de comando + Micro-indicador de rota (Glassmorphism 18px, sem caixa aninhada)
          ClipRRect(
            borderRadius: BorderRadius.circular(24),
            child: BackdropFilter(
              filter: ImageFilter.blur(sigmaX: 18, sigmaY: 18),
              child: Container(
                padding: const EdgeInsets.fromLTRB(10, 6, 8, 6),
                decoration: BoxDecoration(
                  color: const Color.fromRGBO(13, 17, 24, 0.70),
                  borderRadius: BorderRadius.circular(24),
                  border: Border.all(
                    color: widget.listeningVoice
                        ? accent
                        : const Color.fromRGBO(191, 199, 206, 0.10),
                  ),
                ),
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    if (widget.pendingImageBytes != null)
                      Padding(
                        padding: const EdgeInsets.only(bottom: 6),
                        child: Row(
                          children: [
                            ClipRRect(
                              borderRadius: BorderRadius.circular(6),
                              child: Image.memory(
                                widget.pendingImageBytes!,
                                width: 30,
                                height: 30,
                                fit: BoxFit.cover,
                              ),
                            ),
                            const SizedBox(width: 8),
                            Expanded(
                              child: Text(
                                widget.pendingImageLabel ?? 'Imagem anexada',
                                maxLines: 1,
                                overflow: TextOverflow.ellipsis,
                                style: const TextStyle(
                                  color: UltronColors.textSecondary,
                                  fontSize: 11.5,
                                ),
                              ),
                            ),
                            IconButton(
                              visualDensity: VisualDensity.compact,
                              onPressed: widget.onClearPendingImage,
                              icon: const Icon(
                                Icons.close_rounded,
                                size: 16,
                                color: UltronColors.textMuted,
                              ),
                            ),
                          ],
                        ),
                      ),
                    Row(
                      children: [
                        IconButton(
                          visualDensity: VisualDensity.compact,
                          tooltip: 'Anexar imagem',
                          onPressed: widget.onPickImage,
                          icon: const Icon(
                            Icons.image_outlined,
                            size: 20,
                            color: UltronColors.textSecondary,
                          ),
                        ),
                        Expanded(
                          child: TextField(
                            key: const Key('focus_command_input'),
                            controller: widget.commandController,
                            focusNode: _effectiveFocusNode,
                            textInputAction: TextInputAction.send,
                            onSubmitted: (_) => widget.onSubmitCommand(),
                            style: const TextStyle(
                              color: UltronColors.textPrimary,
                              fontSize: 14,
                            ),
                            decoration: InputDecoration(
                              isDense: true,
                              border: InputBorder.none,
                              hintText: widget.activePersona.inputPlaceholder,
                              hintStyle: const TextStyle(
                                color: UltronColors.textMuted,
                                fontSize: 13,
                              ),
                            ),
                          ),
                        ),
                        IconButton(
                          key: const Key('focus_mic_button'),
                          tooltip: 'Microfone nativo (AudioRecord)',
                          onPressed: widget.onToggleMic,
                          icon: Icon(
                            widget.listeningVoice
                                ? Icons.graphic_eq_rounded
                                : Icons.mic_none_rounded,
                            color: widget.listeningVoice
                                ? accent
                                : UltronColors.textSecondary,
                          ),
                        ),
                        Material(
                          color: accent,
                          shape: const CircleBorder(),
                          child: InkWell(
                            key: const Key('focus_send_button'),
                            customBorder: const CircleBorder(),
                            onTap: widget.sending
                                ? null
                                : widget.onSubmitCommand,
                            child: SizedBox(
                              width: 40,
                              height: 40,
                              child: Icon(
                                widget.sending
                                    ? Icons.hourglass_top_rounded
                                    : Icons.arrow_upward_rounded,
                                size: 19,
                                color: UltronTheme.onAccentFor(accent),
                              ),
                            ),
                          ),
                        ),
                      ],
                    ),
                    Padding(
                      padding: const EdgeInsets.only(top: 2, left: 6, right: 6),
                      child: Row(
                        mainAxisAlignment: MainAxisAlignment.spaceBetween,
                        children: [
                          Flexible(
                            flex: 3,
                            child: ExecutionRouteBadge(
                              route: widget.executionRoute,
                              personaAccent: accent,
                            ),
                          ),
                          const SizedBox(width: 8),
                          Flexible(
                            flex: 2,
                            child: GestureDetector(
                              onTap: widget.onToggleDiscreetMode,
                              child: Text(
                                'MODO: ${widget.discreetState.statusChipLabel.toUpperCase()}',
                                maxLines: 1,
                                overflow: TextOverflow.ellipsis,
                                textAlign: TextAlign.end,
                                style: UltronTheme.mono.copyWith(
                                  fontSize: 10,
                                  letterSpacing: 1.8,
                                  fontFeatures: const [
                                    FontFeature.tabularFigures(),
                                  ],
                                  color: widget.discreetState.effectiveSilent
                                      ? const Color(0xFFF59E0B)
                                      : UltronColors.textMuted,
                                ),
                              ),
                            ),
                          ),
                        ],
                      ),
                    ),
                  ],
                ),
              ),
            ),
          ),

          if (!keyboardOpen) ...[
            if (widget.unlockedPersonas.length > 1) ...[
              const SizedBox(height: 6),
              Wrap(
                spacing: 6,
                alignment: WrapAlignment.center,
                children: widget.unlockedPersonas.map((p) {
                  final selected =
                      p.wakeProfile == widget.activePersona.wakeProfile;
                  return InkWell(
                    key: Key('focus_dock_persona_${p.wakeProfile.id}'),
                    borderRadius: BorderRadius.circular(999),
                    onTap: () => widget.onSelectPersona(p),
                    child: AnimatedContainer(
                      duration: const Duration(milliseconds: 180),
                      padding: const EdgeInsets.symmetric(
                        horizontal: 10,
                        vertical: 4,
                      ),
                      decoration: BoxDecoration(
                        color: selected
                            ? p.accentColor.withValues(alpha: 0.16)
                            : const Color.fromRGBO(13, 17, 24, 0.70),
                        borderRadius: BorderRadius.circular(999),
                        border: Border.all(
                          color: selected
                              ? p.accentColor.withValues(alpha: 0.75)
                              : const Color.fromRGBO(191, 199, 206, 0.10),
                        ),
                      ),
                      child: Row(
                        mainAxisSize: MainAxisSize.min,
                        children: [
                          Container(
                            width: 6,
                            height: 6,
                            decoration: BoxDecoration(
                              shape: BoxShape.circle,
                              color: p.accentColor,
                            ),
                          ),
                          const SizedBox(width: 5),
                          Text(
                            p.shortDockLabel,
                            style: UltronTheme.mono.copyWith(
                              fontSize: 10,
                              letterSpacing: 2.0,
                              fontWeight: selected
                                  ? FontWeight.w700
                                  : FontWeight.w500,
                              color: selected
                                  ? UltronColors.textPrimary
                                  : UltronColors.textSecondary,
                            ),
                          ),
                        ],
                      ),
                    ),
                  );
                }).toList(growable: false),
              ),
            ],
            const SizedBox(height: 8),
            // Bolinhas de paginação quando Palco Central aberto
            if (activeIdx != null)
              Padding(
                padding: const EdgeInsets.only(bottom: 6),
                child: Row(
                  mainAxisAlignment: MainAxisAlignment.center,
                  children: List.generate(_pageCount, (i) {
                    final selected = i == activeIdx;
                    return AnimatedContainer(
                      duration: const Duration(milliseconds: 200),
                      margin: const EdgeInsets.symmetric(horizontal: 3),
                      width: selected ? 16 : 6,
                      height: 6,
                      decoration: BoxDecoration(
                        color: selected ? accent : UltronColors.border,
                        borderRadius: BorderRadius.circular(99),
                      ),
                    );
                  }),
                ),
              ),

            // Dock inferior minimalista de 4 ícones com glassmorphism sutil
            ClipRRect(
              borderRadius: BorderRadius.circular(20),
              child: BackdropFilter(
                filter: ImageFilter.blur(sigmaX: 18, sigmaY: 18),
                child: Container(
                  key: const Key('focus_bottom_dock'),
                  padding:
                      const EdgeInsets.symmetric(horizontal: 8, vertical: 4),
                  decoration: BoxDecoration(
                    color: const Color.fromRGBO(13, 17, 24, 0.70),
                    borderRadius: BorderRadius.circular(20),
                    border: Border.all(
                      color: const Color.fromRGBO(191, 199, 206, 0.10),
                    ),
                  ),
                  child: Row(
                    children: [
                      Expanded(
                        child: _DockIconButton(
                          key: const Key('dock_btn_response'),
                          icon: Icons.chat_bubble_outline_rounded,
                          label: 'Resposta',
                          selected: activeIdx == 0,
                          accentColor: accent,
                          onTap: () => widget.onOpenCard(0),
                        ),
                      ),
                      Expanded(
                        child: _DockIconButton(
                          key: const Key('dock_btn_telemetry'),
                          icon: Icons.speed_rounded,
                          label: 'Telemetria',
                          selected: activeIdx == 1,
                          accentColor: accent,
                          onTap: () => widget.onOpenCard(1),
                        ),
                      ),
                      Expanded(
                        child: _DockIconButton(
                          key: const Key('dock_btn_graph'),
                          icon: Icons.hub_outlined,
                          label: 'Grafo',
                          selected: activeIdx == 2,
                          accentColor: accent,
                          onTap: () => widget.onOpenCard(2),
                        ),
                      ),
                      Expanded(
                        child: _DockIconButton(
                          key: const Key('dock_btn_system'),
                          icon: Icons.tune_rounded,
                          label: 'Sistema',
                          selected: activeIdx == 3 || activeIdx == 4,
                          accentColor: accent,
                          onTap: () {
                            // Alterna entre Painel Shizuku (3) e Mídia/Agenda/Mapas (4)
                            final next = activeIdx == 3 ? 4 : 3;
                            widget.onOpenCard(next);
                          },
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
    );
  }
}

class _DockIconButton extends StatelessWidget {
  const _DockIconButton({
    super.key,
    required this.icon,
    required this.label,
    required this.selected,
    required this.accentColor,
    required this.onTap,
  });

  final IconData icon;
  final String label;
  final bool selected;
  final Color accentColor;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    return InkWell(
      borderRadius: BorderRadius.circular(14),
      onTap: onTap,
      child: Container(
        constraints: const BoxConstraints(minHeight: 46),
        padding: const EdgeInsets.symmetric(horizontal: 4, vertical: 6),
        decoration: BoxDecoration(
          color: selected
              ? accentColor.withValues(alpha: 0.14)
              : Colors.transparent,
          borderRadius: BorderRadius.circular(14),
        ),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            Icon(
              icon,
              size: 19,
              color: selected ? accentColor : UltronColors.textSecondary,
            ),
            const SizedBox(height: 2),
            Text(
              label,
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: TextStyle(
                fontSize: 10,
                fontWeight: selected ? FontWeight.w700 : FontWeight.w500,
                color: selected
                    ? UltronColors.textPrimary
                    : UltronColors.textMuted,
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class _IslandGoldRingPainter extends CustomPainter {
  const _IslandGoldRingPainter({required this.progress});

  final double progress;

  @override
  void paint(Canvas canvas, Size size) {
    final p = progress.clamp(0.0, 1.0);
    if (p <= 0.0 || size.isEmpty) return;

    final rrect = RRect.fromRectAndRadius(
      Offset.zero & size,
      Radius.circular(size.height / 2),
    );
    final path = Path()..addRRect(rrect);
    final metrics = path.computeMetrics().toList(growable: false);
    if (metrics.isEmpty) return;

    final metric = metrics.first;
    final sub = metric.extractPath(0.0, metric.length * p);

    canvas.drawPath(
      sub,
      Paint()
        ..style = PaintingStyle.stroke
        ..strokeWidth = 2.4
        ..strokeCap = StrokeCap.round
        ..color = const Color(0xFFF5A623),
    );
  }

  @override
  bool shouldRepaint(covariant _IslandGoldRingPainter oldDelegate) =>
      oldDelegate.progress != progress;
}

/// Helper puro para converter [pendingImageBase64] em bytes sem bloquear o build.
Uint8List? tryDecodeAttachmentPreview(String? base64Str) {
  if (base64Str == null || base64Str.isEmpty) return null;
  try {
    return base64Decode(base64Str);
  } catch (_) {
    return null;
  }
}
