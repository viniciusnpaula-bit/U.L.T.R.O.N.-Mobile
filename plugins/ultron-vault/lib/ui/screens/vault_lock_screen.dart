import 'package:flutter/material.dart';
import '../../models/vault_models.dart';
import '../../services/vault_controller.dart';
import '../widgets/obsidian_primitives.dart';

class VaultLockScreen extends StatefulWidget {
  const VaultLockScreen({
    super.key,
    required this.controller,
    required this.isSetup,
  });

  final VaultController controller;
  final bool isSetup;

  @override
  State<VaultLockScreen> createState() => _VaultLockScreenState();
}

class _VaultLockScreenState extends State<VaultLockScreen> {
  String _pin = '';

  // Setup fields
  final TextEditingController _primaryPinCtrl = TextEditingController();
  final TextEditingController _duressPinCtrl = TextEditingController();
  final TextEditingController _camouflageCodeCtrl = TextEditingController(text: '133700');
  bool _enableBiometric = true;
  bool _enableCamouflage = false;
  String? _setupError;

  @override
  void dispose() {
    _primaryPinCtrl.dispose();
    _duressPinCtrl.dispose();
    _camouflageCodeCtrl.dispose();
    super.dispose();
  }

  void _appendDigit(String d) {
    if (widget.controller.busy || widget.controller.lockoutSecondsRemaining > 0) return;
    if (_pin.length >= 8) return;
    setState(() => _pin += d);
  }

  void _backspace() {
    if (_pin.isEmpty) return;
    setState(() => _pin = _pin.substring(0, _pin.length - 1));
  }

  Future<void> _submitPin() async {
    if (_pin.length < 4) return;
    final candidate = _pin;
    setState(() => _pin = '');
    await widget.controller.submitPin(candidate);
  }

  Future<void> _submitSetup() async {
    final p1 = _primaryPinCtrl.text.trim();
    final duress = _duressPinCtrl.text.trim();
    final pinRx = RegExp(r'^[0-9]{4,8}$');

    if (!pinRx.hasMatch(p1)) {
      setState(() => _setupError = 'PIN primário deve ter entre 4 e 8 dígitos numéricos.');
      return;
    }
    if (duress.isNotEmpty) {
      if (!pinRx.hasMatch(duress)) {
        setState(() => _setupError = 'PIN de coação deve ter entre 4 e 8 dígitos numéricos.');
        return;
      }
      if (duress == p1) {
        setState(() => _setupError = 'PIN de coação deve ser diferente do PIN primário.');
        return;
      }
    }
    setState(() => _setupError = null);

    try {
      await widget.controller.completeInitialSetup(
        primaryPin: p1,
        duressPin: duress.isEmpty ? null : duress,
        biometricEnabled: _enableBiometric && widget.controller.canUseBiometric,
        camouflageEnabled: _enableCamouflage,
        camouflageCode: _camouflageCodeCtrl.text.trim(),
      );
    } catch (e) {
      if (mounted) {
        setState(() => _setupError = e.toString());
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    final palette = widget.controller.palette;
    return Scaffold(
      backgroundColor: VaultThemeTokens.bgPrimary,
      body: SafeArea(
        child: Column(
          children: [
            TopStatusBarLine(
              palette: palette,
              discreetMode: widget.controller.launchConfig.discreetMode,
              statusLabel: widget.isSetup
                  ? 'COFRE // PROVISIONAMENTO OFFLINE'
                  : 'COFRE // CONTROLE CRIPTOGRÁFICO',
            ),
            Expanded(
              child: widget.isSetup
                  ? _buildSetupView(palette)
                  : _buildUnlockView(palette),
            ),
          ],
        ),
      ),
    );
  }

  Widget _buildSetupView(VaultCorePalette palette) {
    return ListView(
      padding: const EdgeInsets.all(20),
      children: [
        Center(
          child: KineticUnlockRing(
            palette: palette,
            digitCount: _primaryPinCtrl.text.length,
            size: 112,
            centerIcon: Icons.shield_outlined,
          ),
        ),
        const SizedBox(height: 16),
        const Text(
          'Inicializar Cofre Offline',
          textAlign: TextAlign.center,
          style: TextStyle(
            fontSize: 22,
            fontWeight: FontWeight.w700,
            color: VaultThemeTokens.textPrimary,
            letterSpacing: 0.3,
          ),
        ),
        const SizedBox(height: 6),
        const Text(
          'SQLCipher AES-256 + Android Keystore local. Zero acesso à rede.',
          textAlign: TextAlign.center,
          style: TextStyle(fontSize: 13, color: VaultThemeTokens.textMuted),
        ),
        const SizedBox(height: 20),
        ObsidianCard(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              TextField(
                key: const Key('setup_primary_pin'),
                controller: _primaryPinCtrl,
                obscureText: true,
                keyboardType: TextInputType.number,
                maxLength: 8,
                style: const TextStyle(color: VaultThemeTokens.textPrimary),
                decoration: const InputDecoration(
                  labelText: 'PIN Primário (4–8 dígitos)',
                  labelStyle: TextStyle(color: VaultThemeTokens.textMuted),
                  counterText: '',
                  border: OutlineInputBorder(),
                ),
                onChanged: (_) => setState(() {}),
              ),
              const SizedBox(height: 12),
              TextField(
                key: const Key('setup_duress_pin'),
                controller: _duressPinCtrl,
                obscureText: true,
                keyboardType: TextInputType.number,
                maxLength: 8,
                style: const TextStyle(color: VaultThemeTokens.textPrimary),
                decoration: const InputDecoration(
                  labelText: 'PIN de Coação / Isca (opcional, distinto)',
                  labelStyle: TextStyle(color: VaultThemeTokens.textMuted),
                  counterText: '',
                  border: OutlineInputBorder(),
                ),
              ),
              const SizedBox(height: 10),
              if (widget.controller.canUseBiometric)
                SwitchListTile(
                  contentPadding: EdgeInsets.zero,
                  title: const Text(
                    'Desbloqueio Biométrico',
                    style: TextStyle(color: VaultThemeTokens.textPrimary, fontSize: 14),
                  ),
                  subtitle: const Text(
                    'BiometricPrompt local na sessão primária',
                    style: TextStyle(color: VaultThemeTokens.textMuted, fontSize: 12),
                  ),
                  activeColor: palette.primary,
                  value: _enableBiometric,
                  onChanged: (v) => setState(() => _enableBiometric = v),
                ),
              SwitchListTile(
                key: const Key('setup_camouflage_switch'),
                contentPadding: EdgeInsets.zero,
                title: const Text(
                  'Modo Camuflagem (Calculadora)',
                  style: TextStyle(color: VaultThemeTokens.textPrimary, fontSize: 14),
                ),
                subtitle: const Text(
                  'Disfarça ícone e tela inicial como utilitário neutro',
                  style: TextStyle(color: VaultThemeTokens.textMuted, fontSize: 12),
                ),
                activeColor: palette.primary,
                value: _enableCamouflage,
                onChanged: (v) => setState(() => _enableCamouflage = v),
              ),
              if (_enableCamouflage) ...[
                const SizedBox(height: 8),
                TextField(
                  key: const Key('setup_camouflage_code'),
                  controller: _camouflageCodeCtrl,
                  keyboardType: TextInputType.number,
                  maxLength: 10,
                  style: const TextStyle(color: VaultThemeTokens.textPrimary),
                  decoration: const InputDecoration(
                    labelText: 'Código Secreto na Calculadora (+ "=")',
                    labelStyle: TextStyle(color: VaultThemeTokens.textMuted),
                    counterText: '',
                    border: OutlineInputBorder(),
                  ),
                ),
              ],
              if (_setupError != null) ...[
                const SizedBox(height: 10),
                Text(
                  _setupError!,
                  style: const TextStyle(color: Color(0xFFFF5A5F), fontSize: 12),
                ),
              ],
              const SizedBox(height: 16),
              SizedBox(
                width: double.infinity,
                height: 48,
                child: FilledButton(
                  key: const Key('setup_confirm_btn'),
                  style: FilledButton.styleFrom(
                    backgroundColor: palette.primary,
                    foregroundColor: Colors.white,
                  ),
                  onPressed: widget.controller.busy ? null : _submitSetup,
                  child: const Text(
                    'SELAR E ATIVAR COFRE',
                    style: TextStyle(letterSpacing: 1.1, fontWeight: FontWeight.w700),
                  ),
                ),
              ),
            ],
          ),
        ),
      ],
    );
  }

  Widget _buildUnlockView(VaultCorePalette palette) {
    final hasError = widget.controller.statusMessage != null;
    final bioAvailable =
        widget.controller.bootState.biometricEnabled && widget.controller.canUseBiometric;

    return Padding(
      padding: const EdgeInsets.symmetric(horizontal: 24, vertical: 14),
      child: Column(
        children: [
          const Spacer(flex: 1),
          KineticUnlockRing(
            palette: palette,
            digitCount: _pin.length,
            hasError: hasError,
            size: 144,
            centerIcon: bioAvailable ? Icons.fingerprint_rounded : Icons.lock_outline_rounded,
            onCenterTap: bioAvailable ? widget.controller.submitBiometric : null,
          ),
          const SizedBox(height: 18),
          const Text(
            'COFRE TÁTICO',
            style: TextStyle(
              fontSize: 18,
              fontWeight: FontWeight.w700,
              letterSpacing: 2.2,
              color: VaultThemeTokens.textPrimary,
            ),
          ),
          const SizedBox(height: 6),
          Text(
            widget.controller.statusMessage ?? 'Digite seu PIN de acesso',
            key: const Key('lock_status_text'),
            style: TextStyle(
              fontSize: 12,
              color: hasError ? const Color(0xFFFF5A5F) : VaultThemeTokens.textMuted,
            ),
          ),
          const SizedBox(height: 18),
          Row(
            mainAxisAlignment: MainAxisAlignment.center,
            children: List.generate(8, (index) {
              final filled = index < _pin.length;
              return Container(
                margin: const EdgeInsets.symmetric(horizontal: 5),
                width: 11,
                height: 11,
                decoration: BoxDecoration(
                  shape: BoxShape.circle,
                  color: filled ? palette.primary : Colors.transparent,
                  border: Border.all(
                    color: filled ? palette.primary : VaultThemeTokens.borderSteelStrong,
                    width: 1,
                  ),
                ),
              );
            }),
          ),
          const Spacer(flex: 1),
          _buildKeypad(palette, bioAvailable),
          const SizedBox(height: 8),
        ],
      ),
    );
  }

  Widget _buildKeypad(VaultCorePalette palette, bool bioAvailable) {
    final rows = [
      ['1', '2', '3'],
      ['4', '5', '6'],
      ['7', '8', '9'],
    ];

    return Column(
      children: [
        for (final row in rows)
          Padding(
            padding: const EdgeInsets.only(bottom: 10),
            child: Row(
              mainAxisAlignment: MainAxisAlignment.spaceEvenly,
              children: row.map((d) => _keyButton(d, () => _appendDigit(d))).toList(),
            ),
          ),
        Row(
          mainAxisAlignment: MainAxisAlignment.spaceEvenly,
          children: [
            _iconKeyButton(
              key: const Key('pin_key_backspace'),
              icon: Icons.backspace_outlined,
              onTap: _backspace,
            ),
            _keyButton('0', () => _appendDigit('0')),
            if (_pin.length >= 4)
              _iconKeyButton(
                key: const Key('pin_key_submit'),
                icon: Icons.arrow_forward_rounded,
                accent: palette.primary,
                onTap: _submitPin,
              )
            else if (bioAvailable)
              _iconKeyButton(
                key: const Key('pin_key_biometric'),
                icon: Icons.fingerprint_rounded,
                accent: palette.primary,
                onTap: widget.controller.submitBiometric,
              )
            else
              _iconKeyButton(
                key: const Key('pin_key_submit'),
                icon: Icons.arrow_forward_rounded,
                onTap: _submitPin,
              ),
          ],
        ),
      ],
    );
  }

  Widget _keyButton(String label, VoidCallback onTap) {
    return SizedBox(
      width: 72,
      height: 58,
      child: Material(
        color: VaultThemeTokens.surfaceSteel,
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(14),
          side: const BorderSide(color: VaultThemeTokens.borderSteel, width: 1),
        ),
        child: InkWell(
          key: Key('pin_key_$label'),
          borderRadius: BorderRadius.circular(14),
          onTap: onTap,
          child: Center(
            child: Text(
              label,
              style: const TextStyle(
                fontSize: 22,
                fontWeight: FontWeight.w500,
                color: VaultThemeTokens.textPrimary,
              ),
            ),
          ),
        ),
      ),
    );
  }

  Widget _iconKeyButton({
    required Key key,
    required IconData icon,
    required VoidCallback onTap,
    Color? accent,
  }) {
    return SizedBox(
      width: 72,
      height: 58,
      child: Material(
        color: accent?.withValues(alpha: 0.16) ?? VaultThemeTokens.bgSecondary,
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(14),
          side: BorderSide(
            color: accent?.withValues(alpha: 0.65) ?? VaultThemeTokens.borderSteel,
            width: 1,
          ),
        ),
        child: InkWell(
          key: key,
          borderRadius: BorderRadius.circular(14),
          onTap: onTap,
          child: Center(
            child: Icon(
              icon,
              color: accent ?? VaultThemeTokens.textMuted,
              size: 22,
            ),
          ),
        ),
      ),
    );
  }
}
