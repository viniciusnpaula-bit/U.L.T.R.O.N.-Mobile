import 'dart:math' as math;
import 'dart:ui';

import 'package:flutter/material.dart';
import 'package:flutter/scheduler.dart';

/// Edge-to-edge reactive fluid-grid backdrop driven by `shaders/fluid_grid.frag`.
///
/// Enforces a strict lifecycle lock: any transition outside
/// [AppLifecycleState.resumed] stops the [Ticker] immediately without disposing
/// the preloaded [FragmentProgram] or shader uniforms, and resumes on return.
class FluidGridBackdrop extends StatefulWidget {
  const FluidGridBackdrop({
    super.key,
    this.program,
    required this.accentColor,
    this.coreNormalizedPos = const Offset(0.5, 0.42),
    this.audioLevel = 0.0,
    this.isActive = false,
    this.shockTrigger = 0,
    this.onTickerStateChanged,
  });

  final FragmentProgram? program;
  final Color accentColor;
  final Offset coreNormalizedPos;
  final double audioLevel;
  final bool isActive;
  final int shockTrigger;
  final ValueChanged<bool>? onTickerStateChanged;

  @override
  State<FluidGridBackdrop> createState() => _FluidGridBackdropState();
}

class _FluidGridBackdropState extends State<FluidGridBackdrop>
    with SingleTickerProviderStateMixin, WidgetsBindingObserver {
  static const Duration _idleFrameInterval = Duration(milliseconds: 38);
  static const Duration _activeFrameInterval = Duration(milliseconds: 16);
  static const double _shockDurationSeconds = 0.65;

  late final Ticker _ticker;
  final ValueNotifier<int> _paintFrame = ValueNotifier<int>(0);

  FragmentProgram? _cachedProgram;
  FragmentShader? _cachedShader;

  bool _lifecycleResumed = true;
  bool? _lastReportedTickerState;
  Duration _accumulatedElapsed = Duration.zero;
  Duration? _lastTickElapsed;
  Duration _lastRenderTimestamp = Duration.zero;
  double _timeSeconds = 0.0;
  double _shockProgress = 0.0;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    final currentLifecycle = WidgetsBinding.instance.lifecycleState;
    _lifecycleResumed =
        currentLifecycle == null || currentLifecycle == AppLifecycleState.resumed;
    _syncProgram();
    _ticker = createTicker(_onTick);
    _syncTicker();
  }

  void _syncProgram() {
    final next = widget.program;
    if (identical(next, _cachedProgram)) return;
    _cachedShader?.dispose();
    _cachedShader = null;
    _cachedProgram = next;
    if (next != null) {
      try {
        _cachedShader = next.fragmentShader();
      } catch (_) {
        _cachedShader = null;
      }
    }
  }

  void _onTick(Duration elapsed) {
    final prev = _lastTickElapsed;
    _lastTickElapsed = elapsed;
    final dt = prev == null ? Duration.zero : (elapsed - prev);
    _accumulatedElapsed += dt;

    final inShock = _shockProgress > 0.0;
    final highRate = widget.isActive || widget.audioLevel > 0.08 || inShock;
    final minInterval = highRate ? _activeFrameInterval : _idleFrameInterval;

    if ((_accumulatedElapsed - _lastRenderTimestamp) < minInterval &&
        _paintFrame.value > 0) {
      return;
    }

    final frameDtSeconds =
        (_accumulatedElapsed - _lastRenderTimestamp).inMicroseconds / 1000000.0;
    _lastRenderTimestamp = _accumulatedElapsed;
    _timeSeconds = _accumulatedElapsed.inMicroseconds / 1000000.0;

    if (_shockProgress > 0.0 && frameDtSeconds > 0) {
      _shockProgress =
          (_shockProgress + frameDtSeconds / _shockDurationSeconds);
      if (_shockProgress >= 1.0) {
        _shockProgress = 0.0;
      }
    }

    _paintFrame.value++;
  }

  @override
  void didUpdateWidget(covariant FluidGridBackdrop oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (!identical(oldWidget.program, widget.program)) {
      _syncProgram();
    }
    if (widget.shockTrigger != oldWidget.shockTrigger &&
        widget.shockTrigger > 0) {
      _shockProgress = 0.01;
      _paintFrame.value++;
    }
    if (oldWidget.onTickerStateChanged != widget.onTickerStateChanged) {
      _syncTicker();
    }
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    // Lifecycle lock: freeze Ticker on inactive/paused/hidden/detached, keep shader intact.
    _lifecycleResumed = state == AppLifecycleState.resumed;
    if (!_lifecycleResumed) {
      _lastTickElapsed = null;
    }
    _syncTicker();
  }

  void _syncTicker() {
    if (_lifecycleResumed) {
      if (!_ticker.isActive) {
        _lastTickElapsed = null;
        _ticker.start();
      }
    } else {
      if (_ticker.isActive) {
        _ticker.stop();
      }
    }
    if (_lastReportedTickerState != _ticker.isActive) {
      _lastReportedTickerState = _ticker.isActive;
      widget.onTickerStateChanged?.call(_ticker.isActive);
    }
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _ticker.dispose();
    _paintFrame.dispose();
    _cachedShader?.dispose();
    _cachedShader = null;
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return RepaintBoundary(
      child: CustomPaint(
        painter: _FluidGridPainter(
          repaint: _paintFrame,
          shader: _cachedShader,
          accentColor: widget.accentColor,
          coreNormalizedPos: widget.coreNormalizedPos,
          audioLevel: widget.audioLevel.clamp(0.0, 1.0),
          getTimeSeconds: () => _timeSeconds,
          getShockProgress: () => _shockProgress,
        ),
        child: const SizedBox.expand(),
      ),
    );
  }
}

class _FluidGridPainter extends CustomPainter {
  _FluidGridPainter({
    required Listenable repaint,
    required this.shader,
    required this.accentColor,
    required this.coreNormalizedPos,
    required this.audioLevel,
    required this.getTimeSeconds,
    required this.getShockProgress,
  }) : super(repaint: repaint);

  final FragmentShader? shader;
  final Color accentColor;
  final Offset coreNormalizedPos;
  final double audioLevel;
  final double Function() getTimeSeconds;
  final double Function() getShockProgress;

  @override
  void paint(Canvas canvas, Size size) {
    if (size.isEmpty) return;

    final s = shader;
    final t = getTimeSeconds();
    final shock = getShockProgress();

    if (s != null) {
      // Uniforms match shaders/fluid_grid.frag strictly:
      // 0,1: uResolution | 2: uTime | 3,4: uCorePos | 5: uAudioLevel | 6: uShockProgress | 7,8,9: uColor
      s.setFloat(0, size.width);
      s.setFloat(1, size.height);
      s.setFloat(2, t);
      s.setFloat(3, coreNormalizedPos.dx.clamp(0.0, 1.0));
      s.setFloat(4, coreNormalizedPos.dy.clamp(0.0, 1.0));
      s.setFloat(5, audioLevel);
      s.setFloat(6, shock);
      s.setFloat(7, accentColor.r);
      s.setFloat(8, accentColor.g);
      s.setFloat(9, accentColor.b);
      canvas.drawRect(Offset.zero & size, Paint()..shader = s);
      return;
    }

    // Deterministic canvas fallback for unit/widget tests or software renderers.
    canvas.drawRect(
      Offset.zero & size,
      Paint()..color = const Color(0xFF07090D),
    );

    final center = Offset(
      size.width * coreNormalizedPos.dx.clamp(0.0, 1.0),
      size.height * coreNormalizedPos.dy.clamp(0.0, 1.0),
    );
    final maxR = math.max(size.width, size.height) * 0.72;

    canvas.drawCircle(
      center,
      maxR * (0.45 + 0.12 * audioLevel),
      Paint()
        ..shader = RadialGradient(
          colors: [
            accentColor.withValues(alpha: 0.16 + 0.14 * audioLevel),
            accentColor.withValues(alpha: 0.04),
            Colors.transparent,
          ],
        ).createShader(Rect.fromCircle(center: center, radius: maxR * 0.65)),
    );

    final gridPaint = Paint()
      ..color = Color.lerp(
        const Color(0xFF252A30),
        accentColor,
        0.16 + 0.12 * audioLevel,
      )!
          .withValues(alpha: 0.42)
      ..strokeWidth = 0.7;

    const cols = 10;
    final step = size.width / cols;
    final rows = (size.height / step).ceil();

    for (var i = 0; i <= cols; i++) {
      final x = i * step;
      canvas.drawLine(Offset(x, 0), Offset(x, size.height), gridPaint);
    }
    for (var j = 0; j <= rows; j++) {
      final y = j * step;
      canvas.drawLine(Offset(0, y), Offset(size.width, y), gridPaint);
    }

    if (shock > 0.0) {
      final ringR = shock * maxR * 1.1;
      canvas.drawCircle(
        center,
        ringR,
        Paint()
          ..style = PaintingStyle.stroke
          ..strokeWidth = 2.0
          ..color = accentColor.withValues(alpha: (1.0 - shock) * 0.55),
      );
    }
  }

  @override
  bool shouldRepaint(covariant _FluidGridPainter oldDelegate) =>
      oldDelegate.shader != shader ||
      oldDelegate.accentColor != accentColor ||
      oldDelegate.coreNormalizedPos != coreNormalizedPos ||
      (oldDelegate.audioLevel - audioLevel).abs() > 0.005;
}
