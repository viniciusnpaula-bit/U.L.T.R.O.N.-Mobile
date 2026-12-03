import 'dart:math' as math;
import 'package:flutter/material.dart';
import '../../models/vault_models.dart';

/// 1px top status line inheriting active core `primaryHex` + optional compact telemetry strip.
class TopStatusBarLine extends StatelessWidget {
  const TopStatusBarLine({
    super.key,
    required this.palette,
    this.discreetMode = false,
    this.statusLabel = 'AIR-GAPPED // AES-256',
  });

  final VaultCorePalette palette;
  final bool discreetMode;
  final String statusLabel;

  @override
  Widget build(BuildContext context) {
    return Column(
      mainAxisSize: MainAxisSize.min,
      children: [
        Container(
          height: 1.0,
          width: double.infinity,
          decoration: BoxDecoration(
            color: palette.primary,
            boxShadow: [
              BoxShadow(
                color: palette.glow.withValues(alpha: 0.45),
                blurRadius: 6,
                spreadRadius: 0.5,
              ),
            ],
          ),
        ),
        Container(
          width: double.infinity,
          padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 6),
          color: VaultThemeTokens.bgSecondary,
          child: Row(
            children: [
              Container(
                width: 6,
                height: 6,
                decoration: BoxDecoration(
                  color: palette.primary,
                  shape: BoxShape.circle,
                ),
              ),
              const SizedBox(width: 8),
              Expanded(
                child: Text(
                  statusLabel,
                  style: const TextStyle(
                    fontSize: 10,
                    letterSpacing: 1.6,
                    fontWeight: FontWeight.w600,
                    color: VaultThemeTokens.textMuted,
                  ),
                  overflow: TextOverflow.ellipsis,
                ),
              ),
              if (discreetMode)
                Container(
                  padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 2),
                  decoration: BoxDecoration(
                    color: palette.dark,
                    border: Border.all(color: palette.border, width: 1),
                    borderRadius: BorderRadius.circular(3),
                  ),
                  child: Text(
                    'DISCRETO',
                    style: TextStyle(
                      fontSize: 9,
                      letterSpacing: 1.2,
                      fontWeight: FontWeight.w700,
                      color: palette.primary,
                    ),
                  ),
                ),
            ],
          ),
        ),
      ],
    );
  }
}

/// Obsidian card surface (`#252A30` fill, `1px` `#BFC7CE` 12% border).
class ObsidianCard extends StatelessWidget {
  const ObsidianCard({
    super.key,
    required this.child,
    this.padding = const EdgeInsets.all(14),
    this.borderColor,
    this.onTap,
  });

  final Widget child;
  final EdgeInsetsGeometry padding;
  final Color? borderColor;
  final VoidCallback? onTap;

  @override
  Widget build(BuildContext context) {
    final shape = RoundedRectangleBorder(
      borderRadius: BorderRadius.circular(10),
      side: BorderSide(
        color: borderColor ?? VaultThemeTokens.borderSteel,
        width: 1.0,
      ),
    );
    return Material(
      color: VaultThemeTokens.surfaceSteel,
      shape: shape,
      clipBehavior: Clip.antiAlias,
      child: onTap == null
          ? Padding(padding: padding, child: child)
          : InkWell(
              onTap: onTap,
              child: Padding(padding: padding, child: child),
            ),
    );
  }
}

/// Kinetic segmented tactical ring reacting to PIN digits, lock/unlock state, and `primaryHex`.
class KineticUnlockRing extends StatefulWidget {
  const KineticUnlockRing({
    super.key,
    required this.palette,
    required this.digitCount,
    this.isLocking = false,
    this.hasError = false,
    this.size = 148,
    this.centerIcon = Icons.lock_outline_rounded,
    this.onCenterTap,
  });

  final VaultCorePalette palette;
  final int digitCount;
  final bool isLocking;
  final bool hasError;
  final double size;
  final IconData centerIcon;
  final VoidCallback? onCenterTap;

  @override
  State<KineticUnlockRing> createState() => _KineticUnlockRingState();
}

class _KineticUnlockRingState extends State<KineticUnlockRing>
    with SingleTickerProviderStateMixin {
  late final AnimationController _controller;

  @override
  void initState() {
    super.initState();
    _controller = AnimationController(
      vsync: this,
      duration: const Duration(seconds: 9),
    )..repeat();
  }

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return SizedBox(
      width: widget.size,
      height: widget.size,
      child: AnimatedBuilder(
        animation: _controller,
        builder: (context, child) {
          return CustomPaint(
            painter: _KineticRingPainter(
              progress: _controller.value,
              palette: widget.palette,
              digitCount: widget.digitCount,
              isLocking: widget.isLocking,
              hasError: widget.hasError,
            ),
            child: Center(child: child),
          );
        },
        child: GestureDetector(
          onTap: widget.onCenterTap,
          child: Container(
            width: widget.size * 0.42,
            height: widget.size * 0.42,
            decoration: BoxDecoration(
              color: VaultThemeTokens.bgSecondary,
              shape: BoxShape.circle,
              border: Border.all(
                color: widget.hasError
                    ? const Color(0xFFFF5A5F)
                    : widget.palette.primary.withValues(alpha: 0.65),
                width: 1,
              ),
              boxShadow: [
                BoxShadow(
                  color: widget.palette.glow.withValues(alpha: 0.16),
                  blurRadius: 18,
                ),
              ],
            ),
            child: Icon(
              widget.centerIcon,
              color: widget.hasError ? const Color(0xFFFF5A5F) : widget.palette.primary,
              size: widget.size * 0.19,
            ),
          ),
        ),
      ),
    );
  }
}

class _KineticRingPainter extends CustomPainter {
  _KineticRingPainter({
    required this.progress,
    required this.palette,
    required this.digitCount,
    required this.isLocking,
    required this.hasError,
  });

  final double progress;
  final VaultCorePalette palette;
  final int digitCount;
  final bool isLocking;
  final bool hasError;

  @override
  void paint(Canvas canvas, Size size) {
    final center = Offset(size.width / 2, size.height / 2);
    final outerR = (math.min(size.width, size.height) / 2) - 4;
    final accent = hasError ? const Color(0xFFFF5A5F) : palette.primary;

    final hairlinePaint = Paint()
      ..color = VaultThemeTokens.borderSteelStrong
      ..style = PaintingStyle.stroke
      ..strokeWidth = 1.0;
    canvas.drawCircle(center, outerR, hairlinePaint);

    // Outer rotating kinetic arcs.
    final spin = (isLocking ? -progress : progress) * math.pi * 2;
    final arcPaint = Paint()
      ..color = accent
      ..style = PaintingStyle.stroke
      ..strokeWidth = 2.2
      ..strokeCap = StrokeCap.butt;

    const arcCount = 3;
    const sweep = math.pi * 0.36;
    for (var i = 0; i < arcCount; i++) {
      final start = spin + (i * (math.pi * 2 / arcCount));
      canvas.drawArc(
        Rect.fromCircle(center: center, radius: outerR - 6),
        start,
        sweep,
        false,
        arcPaint,
      );
    }

    // Inner counter-rotating segmented ticks reflecting entered PIN digits.
    final innerR = outerR - 16;
    final tickPaint = Paint()..strokeWidth = 1.6;
    const totalTicks = 24;
    final activeTicks = (digitCount * 3).clamp(0, totalTicks);
    for (var i = 0; i < totalTicks; i++) {
      final angle = -spin * 0.6 + (i * (math.pi * 2 / totalTicks));
      final active = i < activeTicks;
      tickPaint.color = active ? accent : VaultThemeTokens.borderSteel;
      final p1 = Offset(
        center.dx + math.cos(angle) * (innerR - 4),
        center.dy + math.sin(angle) * (innerR - 4),
      );
      final p2 = Offset(
        center.dx + math.cos(angle) * innerR,
        center.dy + math.sin(angle) * innerR,
      );
      canvas.drawLine(p1, p2, tickPaint);
    }
  }

  @override
  bool shouldRepaint(covariant _KineticRingPainter oldDelegate) {
    return oldDelegate.progress != progress ||
        oldDelegate.digitCount != digitCount ||
        oldDelegate.isLocking != isLocking ||
        oldDelegate.hasError != hasError ||
        oldDelegate.palette.primaryHex != palette.primaryHex;
  }
}

/// Geometric monogram glyph for Espaços Customizáveis.
class MonogramGlyph extends StatelessWidget {
  const MonogramGlyph({
    super.key,
    required this.shape,
    required this.shortCode,
    required this.accentColor,
    this.size = 44,
  });

  final MonogramShape shape;
  final String shortCode;
  final Color accentColor;
  final double size;

  @override
  Widget build(BuildContext context) {
    return SizedBox(
      width: size,
      height: size,
      child: CustomPaint(
        painter: _MonogramPainter(shape: shape, accentColor: accentColor),
        child: Center(
          child: Text(
            shortCode.toUpperCase(),
            style: TextStyle(
              fontSize: size * 0.25,
              fontWeight: FontWeight.w800,
              letterSpacing: 0.8,
              color: VaultThemeTokens.textPrimary,
            ),
          ),
        ),
      ),
    );
  }
}

class _MonogramPainter extends CustomPainter {
  _MonogramPainter({required this.shape, required this.accentColor});

  final MonogramShape shape;
  final Color accentColor;

  @override
  void paint(Canvas canvas, Size size) {
    final center = Offset(size.width / 2, size.height / 2);
    final r = math.min(size.width, size.height) * 0.45;
    final fill = Paint()
      ..color = accentColor.withValues(alpha: 0.14)
      ..style = PaintingStyle.fill;
    final stroke = Paint()
      ..color = accentColor
      ..style = PaintingStyle.stroke
      ..strokeWidth = 1.4;

    final path = Path();
    switch (shape) {
      case MonogramShape.hexagon:
        _addPolygon(path, center, r, 6, -math.pi / 2);
      case MonogramShape.octagon:
        _addPolygon(path, center, r, 8, math.pi / 8);
      case MonogramShape.diamond:
        _addPolygon(path, center, r, 4, 0);
      case MonogramShape.triangle:
        _addPolygon(path, center, r, 3, -math.pi / 2);
      case MonogramShape.crosshair:
        canvas.drawCircle(center, r * 0.85, fill);
        canvas.drawCircle(center, r * 0.85, stroke);
        canvas.drawLine(Offset(center.dx - r, center.dy), Offset(center.dx - r * 0.55, center.dy), stroke);
        canvas.drawLine(Offset(center.dx + r * 0.55, center.dy), Offset(center.dx + r, center.dy), stroke);
        canvas.drawLine(Offset(center.dx, center.dy - r), Offset(center.dx, center.dy - r * 0.55), stroke);
        canvas.drawLine(Offset(center.dx, center.dy + r * 0.55), Offset(center.dx, center.dy + r), stroke);
        return;
    }
    canvas.drawPath(path, fill);
    canvas.drawPath(path, stroke);
  }

  void _addPolygon(Path path, Offset center, double radius, int sides, double startAngle) {
    for (var i = 0; i < sides; i++) {
      final angle = startAngle + (i * 2 * math.pi / sides);
      final pt = Offset(
        center.dx + math.cos(angle) * radius,
        center.dy + math.sin(angle) * radius,
      );
      if (i == 0) {
        path.moveTo(pt.dx, pt.dy);
      } else {
        path.lineTo(pt.dx, pt.dy);
      }
    }
    path.close();
  }

  @override
  bool shouldRepaint(covariant _MonogramPainter oldDelegate) {
    return oldDelegate.shape != shape || oldDelegate.accentColor != accentColor;
  }
}
