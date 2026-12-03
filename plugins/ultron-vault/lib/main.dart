import 'package:flutter/material.dart';
import 'models/vault_models.dart';
import 'services/vault_controller.dart';
import 'services/vault_driver.dart';
import 'ui/screens/camouflage_calculator_screen.dart';
import 'ui/screens/vault_home_screen.dart';
import 'ui/screens/vault_lock_screen.dart';

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  runApp(UltronVaultApp(driver: MethodChannelVaultDriver()));
}

class UltronVaultApp extends StatefulWidget {
  const UltronVaultApp({
    super.key,
    required this.driver,
  });

  final VaultDriver driver;

  @override
  State<UltronVaultApp> createState() => _UltronVaultAppState();
}

class _UltronVaultAppState extends State<UltronVaultApp>
    with WidgetsBindingObserver {
  late final VaultController _controller;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _controller = VaultController(driver: widget.driver)..initialize();
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _controller.dispose();
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.paused ||
        state == AppLifecycleState.hidden ||
        state == AppLifecycleState.detached) {
      _controller.lockImmediately(exitToCore: false);
    }
  }

  @override
  Widget build(BuildContext context) {
    return AnimatedBuilder(
      animation: _controller,
      builder: (context, _) {
        final palette = _controller.palette;
        return MaterialApp(
          title: _controller.phase == VaultSessionPhase.camouflage
              ? 'Calculadora'
              : 'U.L.T.R.O.N. Vault',
          debugShowCheckedModeBanner: false,
          theme: ThemeData.dark().copyWith(
            scaffoldBackgroundColor: VaultThemeTokens.bgPrimary,
            colorScheme: ColorScheme.dark(
              primary: palette.primary,
              secondary: palette.glow,
              surface: VaultThemeTokens.surfaceSteel,
            ),
          ),
          home: _buildCurrentScreen(),
        );
      },
    );
  }

  Widget _buildCurrentScreen() {
    switch (_controller.phase) {
      case VaultSessionPhase.loading:
        return Scaffold(
          backgroundColor: VaultThemeTokens.bgPrimary,
          body: Center(
            child: CircularProgressIndicator(color: _controller.palette.primary),
          ),
        );
      case VaultSessionPhase.camouflage:
        return CamouflageCalculatorScreen(
          secretCode: _controller.bootState.camouflageCode,
          onSecretTriggered: _controller.revealVaultFromCamouflage,
        );
      case VaultSessionPhase.setup:
        return VaultLockScreen(controller: _controller, isSetup: true);
      case VaultSessionPhase.locked:
        return VaultLockScreen(controller: _controller, isSetup: false);
      case VaultSessionPhase.unlocked:
        return VaultHomeScreen(controller: _controller);
    }
  }
}
