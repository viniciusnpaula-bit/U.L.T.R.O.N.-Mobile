import 'package:flutter/material.dart';
import '../../models/vault_models.dart';

/// Neutral utility calculator facade for Camouflage Mode (Contract 4.3 #3).
/// Hides all U.L.T.R.O.N. Vault branding and reveals the real Vault gate when
/// the secret numeric code is entered + `=` pressed (or via long-press on `=`).
class CamouflageCalculatorScreen extends StatefulWidget {
  const CamouflageCalculatorScreen({
    super.key,
    required this.secretCode,
    required this.onSecretTriggered,
  });

  final String secretCode;
  final VoidCallback onSecretTriggered;

  @override
  State<CamouflageCalculatorScreen> createState() =>
      _CamouflageCalculatorScreenState();
}

class _CamouflageCalculatorScreenState extends State<CamouflageCalculatorScreen> {
  String _display = '0';
  String _expression = '';
  double? _accumulator;
  String? _pendingOperator;
  bool _resetOnNextDigit = false;
  String _rawDigitSequence = '';

  void _onDigit(String digit) {
    setState(() {
      _rawDigitSequence = (_rawDigitSequence + digit).length > 16
          ? (_rawDigitSequence + digit).substring((_rawDigitSequence + digit).length - 16)
          : (_rawDigitSequence + digit);

      if (_resetOnNextDigit || _display == '0') {
        _display = digit == '.' ? '0.' : digit;
        _resetOnNextDigit = false;
      } else {
        if (digit == '.' && _display.contains('.')) return;
        if (_display.length < 14) {
          _display += digit;
        }
      }
    });
  }

  void _onOperator(String op) {
    final current = double.tryParse(_display) ?? 0.0;
    setState(() {
      _rawDigitSequence = '';
      if (_accumulator != null && _pendingOperator != null && !_resetOnNextDigit) {
        _accumulator = _applyOp(_accumulator!, current, _pendingOperator!);
        _display = _formatNumber(_accumulator!);
      } else {
        _accumulator = current;
      }
      _pendingOperator = op;
      _expression = '${_formatNumber(_accumulator!)} $op';
      _resetOnNextDigit = true;
    });
  }

  void _onEquals() {
    final cleanDisplay = _display.trim();
    if (cleanDisplay == widget.secretCode ||
        _rawDigitSequence.endsWith(widget.secretCode)) {
      _rawDigitSequence = '';
      widget.onSecretTriggered();
      return;
    }

    if (_accumulator == null || _pendingOperator == null) {
      setState(() {
        _rawDigitSequence = '';
        _resetOnNextDigit = true;
      });
      return;
    }

    final rhs = double.tryParse(_display) ?? 0.0;
    final res = _applyOp(_accumulator!, rhs, _pendingOperator!);
    setState(() {
      _expression = '${_formatNumber(_accumulator!)} $_pendingOperator ${_formatNumber(rhs)} =';
      _display = res.isNaN || res.isInfinite ? 'Erro' : _formatNumber(res);
      _accumulator = null;
      _pendingOperator = null;
      _resetOnNextDigit = true;
      _rawDigitSequence = '';
    });
  }

  void _onClear() {
    setState(() {
      _display = '0';
      _expression = '';
      _accumulator = null;
      _pendingOperator = null;
      _resetOnNextDigit = false;
      _rawDigitSequence = '';
    });
  }

  void _onBackspace() {
    setState(() {
      if (_rawDigitSequence.isNotEmpty) {
        _rawDigitSequence = _rawDigitSequence.substring(0, _rawDigitSequence.length - 1);
      }
      if (_display.length <= 1 || _display == 'Erro') {
        _display = '0';
      } else {
        _display = _display.substring(0, _display.length - 1);
      }
    });
  }

  void _onToggleSign() {
    final val = double.tryParse(_display);
    if (val == null || val == 0) return;
    setState(() {
      _display = _formatNumber(-val);
    });
  }

  void _onPercent() {
    final val = double.tryParse(_display);
    if (val == null) return;
    setState(() {
      _display = _formatNumber(val / 100.0);
    });
  }

  double _applyOp(double a, double b, String op) {
    switch (op) {
      case '+':
        return a + b;
      case '-':
        return a - b;
      case '×':
        return a * b;
      case '÷':
        return b == 0 ? double.nan : a / b;
      default:
        return b;
    }
  }

  String _formatNumber(double val) {
    if (val == val.roundToDouble()) {
      return val.toInt().toString();
    }
    return val.toStringAsPrecision(10).replaceFirst(RegExp(r'\.?0+$'), '');
  }

  @override
  Widget build(BuildContext context) {
    const bg = VaultThemeTokens.bgPrimary;
    const panel = Color(0xFF14181F);
    const opColor = Color(0xFF3E8FBF);

    return Scaffold(
      backgroundColor: bg,
      body: SafeArea(
        child: Column(
          children: [
            const Padding(
              padding: EdgeInsets.symmetric(horizontal: 20, vertical: 14),
              child: Row(
                children: [
                  Icon(Icons.calculate_outlined, color: VaultThemeTokens.textMuted, size: 18),
                  SizedBox(width: 8),
                  Text(
                    'Calculadora',
                    style: TextStyle(
                      color: VaultThemeTokens.textMuted,
                      fontSize: 15,
                      fontWeight: FontWeight.w500,
                    ),
                  ),
                ],
              ),
            ),
            Expanded(
              child: Container(
                width: double.infinity,
                padding: const EdgeInsets.symmetric(horizontal: 24, vertical: 20),
                alignment: Alignment.bottomRight,
                child: Column(
                  mainAxisAlignment: MainAxisAlignment.end,
                  crossAxisAlignment: CrossAxisAlignment.end,
                  children: [
                    Text(
                      _expression,
                      style: const TextStyle(
                        color: VaultThemeTokens.textMuted,
                        fontSize: 18,
                      ),
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                    ),
                    const SizedBox(height: 8),
                    FittedBox(
                      fit: BoxFit.scaleDown,
                      alignment: Alignment.centerRight,
                      child: Text(
                        _display,
                        key: const Key('camouflage_display'),
                        style: const TextStyle(
                          color: VaultThemeTokens.textPrimary,
                          fontSize: 56,
                          fontWeight: FontWeight.w300,
                        ),
                      ),
                    ),
                  ],
                ),
              ),
            ),
            Container(
              padding: const EdgeInsets.all(14),
              decoration: const BoxDecoration(
                color: panel,
                border: Border(
                  top: BorderSide(color: VaultThemeTokens.borderSteel, width: 1),
                ),
              ),
              child: Column(
                children: [
                  _buildRow([
                    _CalcBtn('C', onTap: _onClear, isSecondary: true),
                    _CalcBtn('+/-', onTap: _onToggleSign, isSecondary: true),
                    _CalcBtn('%', onTap: _onPercent, isSecondary: true),
                    _CalcBtn('÷', onTap: () => _onOperator('÷'), accent: opColor),
                  ]),
                  _buildRow([
                    _CalcBtn('7', onTap: () => _onDigit('7')),
                    _CalcBtn('8', onTap: () => _onDigit('8')),
                    _CalcBtn('9', onTap: () => _onDigit('9')),
                    _CalcBtn('×', onTap: () => _onOperator('×'), accent: opColor),
                  ]),
                  _buildRow([
                    _CalcBtn('4', onTap: () => _onDigit('4')),
                    _CalcBtn('5', onTap: () => _onDigit('5')),
                    _CalcBtn('6', onTap: () => _onDigit('6')),
                    _CalcBtn('-', onTap: () => _onOperator('-'), accent: opColor),
                  ]),
                  _buildRow([
                    _CalcBtn('1', onTap: () => _onDigit('1')),
                    _CalcBtn('2', onTap: () => _onDigit('2')),
                    _CalcBtn('3', onTap: () => _onDigit('3')),
                    _CalcBtn('+', onTap: () => _onOperator('+'), accent: opColor),
                  ]),
                  _buildRow([
                    _CalcBtn('⌫', onTap: _onBackspace, isSecondary: true),
                    _CalcBtn('0', onTap: () => _onDigit('0')),
                    _CalcBtn('.', onTap: () => _onDigit('.')),
                    _CalcBtn(
                      '=',
                      onTap: _onEquals,
                      onLongPress: widget.onSecretTriggered,
                      isEquals: true,
                      accent: opColor,
                    ),
                  ]),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }

  Widget _buildRow(List<_CalcBtn> buttons) {
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 5),
      child: Row(
        children: buttons
            .map(
              (btn) => Expanded(
                child: Padding(
                  padding: const EdgeInsets.symmetric(horizontal: 5),
                  child: SizedBox(
                    height: 62,
                    child: Material(
                      color: btn.isEquals
                          ? (btn.accent ?? const Color(0xFF3E8FBF))
                          : btn.isSecondary
                              ? const Color(0xFF1E242C)
                              : VaultThemeTokens.surfaceSteel,
                      borderRadius: BorderRadius.circular(14),
                      child: InkWell(
                        key: Key('calc_btn_${btn.label}'),
                        borderRadius: BorderRadius.circular(14),
                        onTap: btn.onTap,
                        onLongPress: btn.onLongPress,
                        child: Center(
                          child: Text(
                            btn.label,
                            style: TextStyle(
                              fontSize: 22,
                              fontWeight: FontWeight.w500,
                              color: btn.isEquals
                                  ? Colors.white
                                  : (btn.accent ?? VaultThemeTokens.textPrimary),
                            ),
                          ),
                        ),
                      ),
                    ),
                  ),
                ),
              ),
            )
            .toList(),
      ),
    );
  }
}

class _CalcBtn {
  const _CalcBtn(
    this.label, {
    required this.onTap,
    this.onLongPress,
    this.accent,
    this.isSecondary = false,
    this.isEquals = false,
  });

  final String label;
  final VoidCallback onTap;
  final VoidCallback? onLongPress;
  final Color? accent;
  final bool isSecondary;
  final bool isEquals;
}
