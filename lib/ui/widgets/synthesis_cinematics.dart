import 'dart:math' as math;

import 'package:flutter/material.dart';

import '../../services/synthesis_protocol_service.dart';
import '../theme/ultron_theme.dart';
import 'core_orb.dart';

/// Micro-glitch cromático em azul cobalto (`165ms`) exibido na 2ª provocação.
class CobaltGlitchOverlay extends StatefulWidget {
  const CobaltGlitchOverlay({
    super.key,
    required this.onFinished,
  });

  final VoidCallback onFinished;

  @override
  State<CobaltGlitchOverlay> createState() => _CobaltGlitchOverlayState();
}

class _CobaltGlitchOverlayState extends State<CobaltGlitchOverlay>
    with SingleTickerProviderStateMixin {
  late final AnimationController _ctrl;

  @override
  void initState() {
    super.initState();
    _ctrl = AnimationController(
      vsync: this,
      duration: const Duration(milliseconds: 165),
    )
      ..addStatusListener((status) {
        if (status == AnimationStatus.completed) {
          widget.onFinished();
        }
      })
      ..forward();
  }

  @override
  void dispose() {
    _ctrl.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return IgnorePointer(
      child: AnimatedBuilder(
        animation: _ctrl,
        builder: (context, _) {
          final p = _ctrl.value;
          final flash = math.sin(p * math.pi).clamp(0.0, 1.0);
          return Container(
            key: const Key('cobalt_glitch_overlay'),
            color: const Color(0xFF3E8FBF).withValues(alpha: 0.18 * flash),
            child: CustomPaint(
              painter: _StaticGlitchPainter(progress: p),
              child: const SizedBox.expand(),
            ),
          );
        },
      ),
    );
  }
}

class _StaticGlitchPainter extends CustomPainter {
  const _StaticGlitchPainter({required this.progress});

  final double progress;

  @override
  void paint(Canvas canvas, Size size) {
    final rng = math.Random((progress * 100).round() + 17);
    final paint = Paint()
      ..color = const Color(0xFF6EC4F7).withValues(alpha: 0.45);
    for (var i = 0; i < 9; i++) {
      final y = rng.nextDouble() * size.height;
      final h = 1.5 + rng.nextDouble() * 4.5;
      final w = size.width * (0.35 + rng.nextDouble() * 0.65);
      final x = rng.nextDouble() * (size.width - w);
      canvas.drawRect(Rect.fromLTWH(x, y, w, h), paint);
    }
  }

  @override
  bool shouldRepaint(covariant _StaticGlitchPainter oldDelegate) =>
      oldDelegate.progress != progress;
}

/// Desenha o núcleo real 3D no ponto `(center.dx, center.dy)` dentro de uma caixa quadrada de lado `side`.
void _paintCoreAt({
  required Canvas canvas,
  required Offset center,
  required double side,
  required double opacity,
  required void Function(Canvas c, Size boxSize) drawFn,
}) {
  if (side <= 2.0 || opacity <= 0.01) return;
  final rect = Rect.fromCenter(center: center, width: side, height: side);
  if (opacity < 0.999) {
    canvas.saveLayer(
      rect.inflate(side * 0.35),
      Paint()..color = Color.fromRGBO(255, 255, 255, opacity.clamp(0.0, 1.0)),
    );
  } else {
    canvas.save();
  }
  canvas.translate(rect.left, rect.top);
  drawFn(canvas, Size(side, side));
  canvas.restore();
}

/// Desenha arcos elétricos/dados segmentados entre dois pontos ou anéis.
void _drawJaggedArc(
  Canvas canvas,
  Offset from,
  Offset to,
  Color color,
  double seed, {
  double amplitude = 14.0,
  double strokeWidth = 1.4,
}) {
  final dx = to.dx - from.dx;
  final dy = to.dy - from.dy;
  final dist = math.sqrt(dx * dx + dy * dy).clamp(1.0, 9999.0);
  final nx = -dy / dist;
  final ny = dx / dist;

  final path = Path()..moveTo(from.dx, from.dy);
  const segments = 6;
  for (var i = 1; i < segments; i++) {
    final f = i / segments;
    final jitter = math.sin(seed * 21.0 + i * 7.9) * amplitude;
    path.lineTo(
      from.dx + dx * f + nx * jitter,
      from.dy + dy * f + ny * jitter,
    );
  }
  path.lineTo(to.dx, to.dy);

  canvas.drawPath(
    path,
    Paint()
      ..style = PaintingStyle.stroke
      ..strokeWidth = strokeWidth * 2.2
      ..color = color.withValues(alpha: 0.24),
  );
  canvas.drawPath(
    path,
    Paint()
      ..style = PaintingStyle.stroke
      ..strokeWidth = strokeWidth
      ..strokeCap = StrokeCap.round
      ..color = color,
  );
}

/// Grade fluida cinemática compartilhada pelas sequências de invasão e fusão.
void _drawCinematicFluidGrid(
  Canvas canvas,
  Size size, {
  required Offset center,
  required Color primaryColor,
  Color? borderInterferenceColor,
  double interferenceAlpha = 0.0,
  double gravityWell = 0.0,
  double shockRadius = 0.0,
  double shockAlpha = 0.0,
  Color shockColor = const Color(0xFF6EC4F7),
  double shockWidth = 3.2,
}) {
  const step = 36.0;
  final maxDist = math.max(size.width, size.height).clamp(1.0, 9999.0);

  for (double gx = 0; gx <= size.width + step; gx += step) {
    final edgeDist = (gx - center.dx).abs() / (size.width * 0.5 + 1.0);
    final blendBorder =
        borderInterferenceColor != null && interferenceAlpha > 0.01
            ? (edgeDist * interferenceAlpha).clamp(0.0, 1.0)
            : 0.0;
    final lineColor = Color.lerp(primaryColor, borderInterferenceColor ?? primaryColor, blendBorder)!;

    final path = Path();
    for (double gy = 0; gy <= size.height; gy += 18.0) {
      final dx = gx - center.dx;
      final dy = gy - center.dy;
      final d = math.sqrt(dx * dx + dy * dy) + 1.0;
      final pull = gravityWell * math.exp(-d / 185.0) * 38.0;
      final px = gx - (dx / d) * pull;
      final py = gy - (dy / d) * pull;
      if (gy == 0) {
        path.moveTo(px, py);
      } else {
        path.lineTo(px, py);
      }
    }
    canvas.drawPath(
      path,
      Paint()
        ..style = PaintingStyle.stroke
        ..strokeWidth = 0.85
        ..color = lineColor.withValues(alpha: 0.22 + blendBorder * 0.14),
    );
  }

  for (double gy = 0; gy <= size.height + step; gy += step) {
    final edgeDist = (gy - center.dy).abs() / (size.height * 0.5 + 1.0);
    final blendBorder =
        borderInterferenceColor != null && interferenceAlpha > 0.01
            ? (edgeDist * interferenceAlpha).clamp(0.0, 1.0)
            : 0.0;
    final lineColor = Color.lerp(primaryColor, borderInterferenceColor ?? primaryColor, blendBorder)!;

    final path = Path();
    for (double gx = 0; gx <= size.width; gx += 18.0) {
      final dx = gx - center.dx;
      final dy = gy - center.dy;
      final d = math.sqrt(dx * dx + dy * dy) + 1.0;
      final pull = gravityWell * math.exp(-d / 185.0) * 38.0;
      final px = gx - (dx / d) * pull;
      final py = gy - (dy / d) * pull;
      if (gx == 0) {
        path.moveTo(px, py);
      } else {
        path.lineTo(px, py);
      }
    }
    canvas.drawPath(
      path,
      Paint()
        ..style = PaintingStyle.stroke
        ..strokeWidth = 0.85
        ..color = lineColor.withValues(alpha: 0.22 + blendBorder * 0.14),
    );
  }

  if (shockRadius > 0 && shockAlpha > 0.01) {
    final a = (shockAlpha * (1.0 - (shockRadius / (maxDist * 1.15)))).clamp(0.0, 1.0);
    canvas.drawCircle(
      center,
      shockRadius,
      Paint()
        ..style = PaintingStyle.stroke
        ..strokeWidth = shockWidth * 2.2
        ..color = shockColor.withValues(alpha: a * 0.28),
    );
    canvas.drawCircle(
      center,
      shockRadius,
      Paint()
        ..style = PaintingStyle.stroke
        ..strokeWidth = shockWidth
        ..color = shockColor.withValues(alpha: a),
    );
  }
}

/// Cinemática de Invasão e Hackeamento Real do J.A.R.V.I.S. (4 Fases — 5.2s):
/// 1. Brecha de Segurança (`0.0s–1.2s`): glitch horizontal + logs cobalto nos cantos
/// 2. Invasão do Núcleo Real do J.A.R.V.I.S. (`1.2s–2.8s`): núcleo cobalto 1.35x ao redor + varredura + arcos
/// 3. Expulsão e Substituição (`2.8s–4.0s`): colapso em faíscas do U.L.T.R.O.N. + contração 1.35x->1.0x + choque cobalto
/// 4. Estabilização (`4.0s–5.2s`): núcleo real do J.A.R.V.I.S. no centro + fade suave para a HUD #3E8FBF
class JarvisRebootOverlay extends StatefulWidget {
  const JarvisRebootOverlay({
    super.key,
    required this.onComplete,
    this.duration = const Duration(milliseconds: 5200),
  });

  final VoidCallback onComplete;
  final Duration duration;

  @override
  State<JarvisRebootOverlay> createState() => _JarvisRebootOverlayState();
}

class _JarvisRebootOverlayState extends State<JarvisRebootOverlay>
    with SingleTickerProviderStateMixin {
  late final AnimationController _ctrl;

  @override
  void initState() {
    super.initState();
    _ctrl = AnimationController(
      vsync: this,
      duration: widget.duration,
    )
      ..addStatusListener((status) {
        if (status == AnimationStatus.completed) {
          widget.onComplete();
        }
      })
      ..forward();
  }

  @override
  void dispose() {
    _ctrl.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final totalSec = widget.duration.inMilliseconds / 1000.0;
    return Material(
      key: const Key('jarvis_reboot_overlay'),
      color: const Color(0xFF07090D),
      child: AnimatedBuilder(
        animation: _ctrl,
        builder: (context, _) {
          final t = _ctrl.value * totalSec;
          final fadeOut = t >= 4.85
              ? (1.0 - ((t - 4.85) / 0.35)).clamp(0.0, 1.0)
              : 1.0;

          final showLine1 = t >= 0.12;
          final showLine2 = t >= 0.58;
          final showLine3 = t >= 3.85;

          return Opacity(
            opacity: fadeOut,
            child: Stack(
              children: [
                Positioned.fill(
                  child: CustomPaint(
                    painter: _JarvisInvasionPainter(timeSeconds: t),
                  ),
                ),
                // Telemetria cobalto discreta apenas nos cantos, preservando 100% do centro
                SafeArea(
                  child: Padding(
                    padding: const EdgeInsets.all(16),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      mainAxisAlignment: MainAxisAlignment.spaceBetween,
                      children: [
                        Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            if (showLine1)
                              _TelemetryCornerLine(
                                text: SynthesisProtocolService
                                    .nexusBackupTerminalLines[0],
                                color: const Color(0xFF6EC4F7),
                              ),
                            if (showLine2) ...[
                              const SizedBox(height: 6),
                              _TelemetryCornerLine(
                                text: SynthesisProtocolService
                                    .nexusBackupTerminalLines[1],
                                color: const Color(0xFF3E8FBF),
                              ),
                            ],
                          ],
                        ),
                        if (showLine3)
                          _TelemetryCornerLine(
                            text: SynthesisProtocolService
                                .nexusBackupTerminalLines[2],
                            color: const Color(0xFF6EC4F7),
                            bold: true,
                          ),
                      ],
                    ),
                  ),
                ),
              ],
            ),
          );
        },
      ),
    );
  }
}

class _TelemetryCornerLine extends StatelessWidget {
  const _TelemetryCornerLine({
    required this.text,
    required this.color,
    this.bold = false,
  });

  final String text;
  final Color color;
  final bool bold;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 5),
      decoration: BoxDecoration(
        color: const Color(0xB3070C16),
        borderRadius: BorderRadius.circular(8),
        border: Border.all(color: color.withValues(alpha: 0.42)),
      ),
      child: Text(
        text,
        style: UltronTheme.mono.copyWith(
          color: color,
          fontSize: 10.5,
          letterSpacing: 0.5,
          fontWeight: bold ? FontWeight.w700 : FontWeight.w500,
        ),
      ),
    );
  }
}

class _JarvisInvasionPainter extends CustomPainter {
  const _JarvisInvasionPainter({required this.timeSeconds});

  final double timeSeconds;

  @override
  void paint(Canvas canvas, Size size) {
    if (size.isEmpty) return;
    final t = timeSeconds;
    final cx = size.width * 0.5;
    final cy = size.height * 0.44;
    final center = Offset(cx, cy);
    final baseSide = math.min(size.shortestSide * 0.56, 224.0);

    const ultronCrimson = Color(0xFFD92332);
    const ultronGlow = Color(0xFFFF4A57);
    const jarvisCobalt = Color(0xFF3E8FBF);
    const jarvisGlow = Color(0xFF6EC4F7);

    canvas.drawRect(
      Offset.zero & size,
      Paint()..color = const Color(0xFF07090D),
    );

    // Grade fluida transita do carmesim (com interferência cobalto nas bordas) para cobalto sólido na Fase 3
    final gridColorTransition = t < 2.8
        ? ultronCrimson
        : Color.lerp(
            ultronCrimson,
            jarvisCobalt,
            ((t - 2.8) / 1.05).clamp(0.0, 1.0),
          )!;
    final borderInterference = t < 2.8
        ? (t / 1.2).clamp(0.25, 1.0)
        : 0.0;

    final p3 = ((t - 2.8) / 1.2).clamp(0.0, 1.0);
    final shockRadius =
        (t >= 2.85 && t <= 4.1) ? ((t - 2.85) / 1.25) * size.longestSide : 0.0;

    _drawCinematicFluidGrid(
      canvas,
      size,
      center: center,
      primaryColor: gridColorTransition,
      borderInterferenceColor: jarvisCobalt,
      interferenceAlpha: borderInterference,
      shockRadius: shockRadius,
      shockAlpha: 0.85,
      shockColor: jarvisGlow,
      shockWidth: 3.4,
    );

    // Fase 1 & 2 & início da Fase 3: Núcleo real do U.L.T.R.O.N. no centro
    if (t < 3.45) {
      var ultronScale = 1.0;
      var ultronOpacity = 1.0;
      var glitchOffsetX = 0.0;

      if (t < 1.2) {
        // Glitch de sinal intermitente na Fase 1
        final spike = math.sin(t * 38.0) > 0.72 ? math.sin(t * 97.0) * 6.0 : 0.0;
        glitchOffsetX = spike;
      } else if (t < 2.8) {
        final p2 = ((t - 1.2) / 1.6).clamp(0.0, 1.0);
        glitchOffsetX = math.sin(t * 53.0) * (2.5 + 3.5 * p2);
        ultronOpacity = (1.0 - p2 * 0.42).clamp(0.45, 1.0);
      } else {
        final collapse = ((t - 2.8) / 0.65).clamp(0.0, 1.0);
        ultronScale = (1.0 - Curves.easeInBack.transform(collapse).clamp(0.0, 1.0))
            .clamp(0.0, 1.0);
        ultronOpacity = (1.0 - collapse).clamp(0.0, 1.0);
      }

      _paintCoreAt(
        canvas: canvas,
        center: Offset(cx + glitchOffsetX, cy),
        side: baseSide * ultronScale,
        opacity: ultronOpacity,
        drawFn: (c, box) => paintUltronCoreGeometry(
          c,
          box,
          t * 1.4,
          t >= 1.2 ? 0.95 : 0.45,
          accentColor: ultronCrimson,
        ),
      );

      // Faixas horizontais rápidas de glitch sobre a região central na Fase 1/2
      if (t < 2.8) {
        final rng = math.Random((t * 18).floor() + 9);
        final sliceCount = t < 1.2 ? 4 : 6;
        final slicePaint = Paint()
          ..color = (t < 1.2 ? jarvisGlow : ultronGlow).withValues(alpha: 0.45);
        for (var i = 0; i < sliceCount; i++) {
          final sy = cy - baseSide * 0.42 + rng.nextDouble() * (baseSide * 0.84);
          final sw = baseSide * (0.28 + rng.nextDouble() * 0.62);
          final sx = cx - sw * 0.5 + (rng.nextDouble() - 0.5) * 44.0;
          canvas.drawRect(Rect.fromLTWH(sx, sy, sw, 2.0), slicePaint);
        }
      }
    }

    // Fase 2, 3 e 4: Materialização, contração 1.35x -> 1.0x e estabilização do núcleo real J.A.R.V.I.S.
    if (t >= 1.2) {
      late final double jarvisScale;
      late final double jarvisOpacity;
      late final double jarvisRotTime;

      if (t < 2.8) {
        final p2 = ((t - 1.2) / 1.6).clamp(0.0, 1.0);
        jarvisScale = 1.35;
        jarvisOpacity = Curves.easeOut.transform((p2 * 1.35).clamp(0.0, 1.0));
        // Contra-rotação durante a invasão sobre a malha carmesim
        jarvisRotTime = -t * 1.8;
      } else if (t < 4.0) {
        final easeP3 = Curves.easeInOutCubic.transform(p3);
        jarvisScale = 1.35 - 0.35 * easeP3;
        jarvisOpacity = 1.0;
        jarvisRotTime = -2.8 * 1.8 + (t - 2.8) * 1.35;
      } else {
        jarvisScale = 1.0;
        jarvisOpacity = 1.0;
        jarvisRotTime = t * 1.15;
      }

      _paintCoreAt(
        canvas: canvas,
        center: center,
        side: baseSide * jarvisScale,
        opacity: jarvisOpacity,
        drawFn: (c, box) => paintJarvisCoreGeometry(
          c,
          box,
          jarvisRotTime,
          t < 4.0 ? 0.92 : 0.45,
          accentColor: jarvisCobalt,
        ),
      );

      // Fase 2: Scanlines radiais + arcos de hackeamento conectando anéis externos aos vértices do U.L.T.R.O.N.
      if (t < 2.8) {
        final p2 = ((t - 1.2) / 1.6).clamp(0.0, 1.0);
        final outerR = baseSide * 0.58;
        final innerR = baseSide * 0.22;
        final scanAngle = t * 4.4;

        // Varredura radial
        final sweepPaint = Paint()
          ..shader = RadialGradient(
            colors: [
              jarvisGlow.withValues(alpha: 0.26 * p2),
              Colors.transparent,
            ],
          ).createShader(Rect.fromCircle(center: center, radius: outerR));
        canvas.drawArc(
          Rect.fromCircle(center: center, radius: outerR),
          scanAngle,
          0.95,
          true,
          sweepPaint,
        );

        // 6 arcos de dados azuis desmontando os vértices vermelhos
        for (var i = 0; i < 6; i++) {
          final aOuter = scanAngle + i * (math.pi / 3.0);
          final aInner = aOuter + math.sin(t * 6.0 + i) * 0.22;
          final from = Offset(
            cx + math.cos(aOuter) * outerR,
            cy + math.sin(aOuter) * outerR * 0.85,
          );
          final to = Offset(
            cx + math.cos(aInner) * innerR,
            cy + math.sin(aInner) * innerR,
          );
          _drawJaggedArc(
            canvas,
            from,
            to,
            i.isEven ? jarvisGlow : jarvisCobalt,
            t * 2.5 + i,
            amplitude: 9.0,
            strokeWidth: 1.35,
          );
        }
      }
    }

    // Fase 3: Estilhaços/faíscas carmesins do colapso do U.L.T.R.O.N.
    if (t >= 2.8 && t <= 3.9) {
      final burstP = ((t - 2.8) / 1.1).clamp(0.0, 1.0);
      final easeOut = 1.0 - math.pow(1.0 - burstP, 3);
      final sparkPaint = Paint()..style = PaintingStyle.fill;
      for (var i = 0; i < 28; i++) {
        final a = (i / 28.0) * math.pi * 2.0 + (i % 3) * 0.14;
        final r = baseSide * (0.06 + easeOut * (0.45 + (i % 5) * 0.12));
        final alpha = (1.0 - burstP).clamp(0.0, 1.0);
        sparkPaint.color =
            (i.isEven ? ultronGlow : ultronCrimson).withValues(alpha: alpha);
        canvas.drawCircle(
          Offset(cx + math.cos(a) * r, cy + math.sin(a) * r),
          (2.2 - burstP * 1.4).clamp(0.6, 2.5),
          sparkPaint,
        );
      }
    }
  }

  @override
  bool shouldRepaint(covariant _JarvisInvasionPainter oldDelegate) =>
      oldDelegate.timeSeconds != timeSeconds;
}

/// Player cinemático Flutter em 4 atos (8.0s) usando as geometrias 3D reais de
/// U.L.T.R.O.N., J.A.R.V.I.S. e V.I.S.Ã.O. com singularidade dourada pura (zero roxo).
class VisionFusionOverlay extends StatefulWidget {
  const VisionFusionOverlay({
    super.key,
    required this.onComplete,
    this.duration = const Duration(milliseconds: 8000),
  });

  final VoidCallback onComplete;
  final Duration duration;

  @override
  State<VisionFusionOverlay> createState() => _VisionFusionOverlayState();
}

class _VisionFusionOverlayState extends State<VisionFusionOverlay>
    with SingleTickerProviderStateMixin {
  late final AnimationController _ctrl;

  @override
  void initState() {
    super.initState();
    _ctrl = AnimationController(
      vsync: this,
      duration: widget.duration,
    )
      ..addStatusListener((status) {
        if (status == AnimationStatus.completed) {
          widget.onComplete();
        }
      })
      ..forward();
  }

  @override
  void dispose() {
    _ctrl.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final totalSec = widget.duration.inMilliseconds / 1000.0;
    return Material(
      key: const Key('vision_fusion_overlay'),
      color: const Color(0xFF07090D),
      child: AnimatedBuilder(
        animation: _ctrl,
        builder: (context, _) {
          final t = _ctrl.value * totalSec;
          final showSubtitle = t >= 5.5;
          return Stack(
            children: [
              Positioned.fill(
                child: CustomPaint(
                  painter: _VisionFusionPainter(timeSeconds: t),
                ),
              ),
              if (showSubtitle)
                Align(
                  alignment: Alignment.bottomCenter,
                  child: SafeArea(
                    child: Padding(
                      padding: const EdgeInsets.fromLTRB(24, 0, 24, 48),
                      child: AnimatedOpacity(
                        opacity: ((t - 5.5) / 0.65).clamp(0.0, 1.0),
                        duration: const Duration(milliseconds: 250),
                        child: const Text(
                          '"${SynthesisProtocolService.visionOfficialAwakeningLine}"',
                          textAlign: TextAlign.center,
                          style: TextStyle(
                            color: Color(0xFFFFF6DC),
                            fontSize: 16,
                            fontWeight: FontWeight.w500,
                            height: 1.45,
                          ),
                        ),
                      ),
                    ),
                  ),
                ),
            ],
          );
        },
      ),
    );
  }
}

class _VisionFusionPainter extends CustomPainter {
  const _VisionFusionPainter({required this.timeSeconds});

  final double timeSeconds;

  @override
  void paint(Canvas canvas, Size size) {
    if (size.isEmpty) return;
    final t = timeSeconds;
    final cx = size.width * 0.5;
    final cy = size.height * 0.44;
    final center = Offset(cx, cy);
    final unit = size.shortestSide;
    final coreSide = math.min(unit * 0.38, 168.0);
    final finalSide = math.min(unit * 0.56, 224.0);

    canvas.drawRect(
      Offset.zero & size,
      Paint()..color = const Color(0xFF07090D),
    );

    const ultronCrimson = Color(0xFFD92332);
    const ultronGlow = Color(0xFFFF4A57);
    const jarvisCobalt = Color(0xFF3E8FBF);
    const jarvisGlow = Color(0xFF6EC4F7);
    const visaoAmber = Color(0xFFF5A623);
    const visaoGlow = Color(0xFFFFD466);

    // Distorção gravitacional e transição dourada pós-impacto (4.4s)
    double gravityWell = 0.0;
    if (t >= 1.8 && t < 4.4) {
      gravityWell = (((t - 1.8) / 2.6).clamp(0.0, 1.0)) * 1.35;
    } else if (t >= 4.4 && t < 5.5) {
      gravityWell = (1.0 - ((t - 4.4) / 1.1).clamp(0.0, 1.0)) * 0.5;
    }

    final goldBlend = t >= 4.4 ? ((t - 4.4) / 0.85).clamp(0.0, 1.0) : 0.0;
    final gridColor = Color.lerp(
      const Color(0xFF4B5568),
      visaoAmber,
      goldBlend,
    )!;
    final shockRadius = t >= 4.4
        ? ((t - 4.4) / 1.3).clamp(0.0, 1.0) * size.longestSide * 1.15
        : 0.0;

    _drawCinematicFluidGrid(
      canvas,
      size,
      center: center,
      primaryColor: gridColor,
      gravityWell: gravityWell,
      shockRadius: shockRadius,
      shockAlpha: 0.9,
      shockColor: visaoGlow,
      shockWidth: 3.6,
    );

    if (t < 1.8) {
      // Ato 1 — Separação (0.0s -> 1.8s)
      final p1 = Curves.easeOutCubic.transform((t / 1.8).clamp(0.0, 1.0));
      final sep = unit * 0.25 * p1;
      _paintCoreAt(
        canvas: canvas,
        center: Offset(cx - sep, cy),
        side: coreSide,
        opacity: 1.0,
        drawFn: (c, box) => paintUltronCoreGeometry(
          c,
          box,
          t * 1.5,
          0.6,
          accentColor: ultronCrimson,
        ),
      );
      _paintCoreAt(
        canvas: canvas,
        center: Offset(cx + sep, cy),
        side: coreSide,
        opacity: p1,
        drawFn: (c, box) => paintJarvisCoreGeometry(
          c,
          box,
          -t * 2.3,
          0.65,
          accentColor: jarvisCobalt,
        ),
      );
    } else if (t < 4.4) {
      // Ato 2 — Órbita Binária & Poço Gravitacional (1.8s -> 4.4s)
      final p2 = ((t - 1.8) / 2.6).clamp(0.0, 1.0);
      final orbitR = unit * 0.25 * math.pow(1.0 - p2, 1.45);
      final angle = t * (2.6 + p2 * p2 * 14.0);
      final uPos = Offset(
        cx - math.cos(angle) * orbitR,
        cy + math.sin(angle) * orbitR * 0.72,
      );
      final jPos = Offset(
        cx + math.cos(angle) * orbitR,
        cy - math.sin(angle) * orbitR * 0.72,
      );
      final shrink = 1.0 - p2 * 0.22;

      _paintCoreAt(
        canvas: canvas,
        center: uPos,
        side: coreSide * shrink,
        opacity: 1.0,
        drawFn: (c, box) => paintUltronCoreGeometry(
          c,
          box,
          t * (1.8 + p2 * 3.0),
          0.95,
          accentColor: ultronCrimson,
        ),
      );
      _paintCoreAt(
        canvas: canvas,
        center: jPos,
        side: coreSide * shrink,
        opacity: 1.0,
        drawFn: (c, box) => paintJarvisCoreGeometry(
          c,
          box,
          -t * (2.4 + p2 * 3.2),
          0.95,
          accentColor: jarvisCobalt,
        ),
      );

      // Arcos elétricos vermelhos e azuis entre os dois núcleos
      for (var arcIdx = 0; arcIdx < 3; arcIdx++) {
        _drawJaggedArc(
          canvas,
          uPos,
          jPos,
          arcIdx.isEven ? ultronGlow : jarvisGlow,
          t * 3.2 + arcIdx * 1.7,
          amplitude: 16.0 * (1.0 - p2 * 0.4),
          strokeWidth: 1.5,
        );
      }
    } else if (t < 5.5) {
      // Ato 3 — Singularidade da Joia da Mente (4.4s -> 5.5s, Dourado Solar Puro, zero roxo)
      final p3 = ((t - 4.4) / 1.1).clamp(0.0, 1.0);
      final burstEase = 1.0 - math.pow(1.0 - p3, 3);

      // Clarão solar controlado
      final flashRadius = 38.0 + (1.0 - p3) * (unit * 0.34);
      final flashPaint = Paint()
        ..shader = RadialGradient(
          colors: [
            const Color(0xFFFFFCE8),
            visaoGlow.withValues(alpha: 0.9 * (1.0 - p3 * 0.35)),
            visaoAmber.withValues(alpha: 0.45 * (1.0 - p3 * 0.5)),
            Colors.transparent,
          ],
          stops: const [0.0, 0.28, 0.62, 1.0],
        ).createShader(Rect.fromCircle(center: center, radius: flashRadius));
      canvas.drawCircle(center, flashRadius, flashPaint);

      // 64 partículas solares que freiam no espaço
      final pPaint = Paint()..style = PaintingStyle.fill;
      for (var i = 0; i < 64; i++) {
        final a = (i / 64.0) * math.pi * 2.0 + (i % 5) * 0.12;
        final dist = (90.0 + (i % 7) * 32.0) * burstEase;
        final px = cx + math.cos(a) * dist;
        final py = cy + math.sin(a) * dist;
        pPaint.color = (i.isEven ? visaoGlow : visaoAmber)
            .withValues(alpha: (0.88 - p3 * 0.25).clamp(0.2, 0.95));
        canvas.drawCircle(Offset(px, py), 1.6 + (i % 3) * 0.75, pPaint);
      }
    } else {
      // Ato 4 — O Despertar do Núcleo Real do V.I.S.Ã.O. (5.5s -> 8.0s)
      final p4 = ((t - 5.5) / 2.5).clamp(0.0, 1.0);
      final converge = 1.0 - Curves.easeOutCubic.transform((p4 * 1.4).clamp(0.0, 1.0));

      if (converge > 0.02) {
        final pPaint = Paint()..style = PaintingStyle.fill;
        for (var i = 0; i < 64; i++) {
          final a = (i / 64.0) * math.pi * 2.0 + (i % 5) * 0.12 + p4 * 0.9;
          final dist = (90.0 + (i % 7) * 32.0) * converge;
          pPaint.color = (i.isEven ? visaoGlow : visaoAmber)
              .withValues(alpha: (0.75 * converge).clamp(0.0, 0.85));
          canvas.drawCircle(
            Offset(cx + math.cos(a) * dist, cy + math.sin(a) * dist),
            1.4 + (i % 3) * 0.65,
            pPaint,
          );
        }
      }

      final crystalScale = 0.72 + 0.28 * Curves.easeOutBack.transform((p4 * 1.25).clamp(0.0, 1.0));
      _paintCoreAt(
        canvas: canvas,
        center: center,
        side: finalSide * crystalScale,
        opacity: (p4 * 2.0).clamp(0.0, 1.0),
        drawFn: (c, box) => paintVisaoCoreGeometry(
          c,
          box,
          t,
          0.45 + 0.35 * (1.0 - p4),
          accentColor: visaoAmber,
        ),
      );
    }
  }

  @override
  bool shouldRepaint(covariant _VisionFusionPainter oldDelegate) =>
      oldDelegate.timeSeconds != timeSeconds;
}
