import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:ultron_mobile/services/plugin_manager_service.dart';
import 'package:ultron_mobile/ui/sections/plugins_section.dart';
import 'package:ultron_mobile/ui/theme/ultron_theme.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  group('PluginManagerService catalog & verification', () {
    test('parses plugins/plugins.json official catalog cleanly', () {
      final raw = File('plugins/plugins.json').readAsStringSync();
      final items = PluginManagerService.parseCatalogJson(raw);

      expect(items, isNotEmpty);
      final smartIsland =
          items.firstWhere((m) => m.id == 'ultron-smart-island');
      expect(smartIsland.packageName, 'com.viniciusnpaula.ultron_smart_island');
      expect(smartIsland.tagPrefix, 'smart-island-v');
      expect(smartIsland.assetPrefix, 'ultron-smart-island-');
      expect(smartIsland.checksumAsset, 'checksums.sha256');
      expect(smartIsland.minCoreVersion, isNotEmpty);
    });

    test('parseChecksumFile handles directory paths and leading asterisk', () {
      const hashA =
          '0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef';
      const hashB =
          'fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210';
      final parsed = PluginManagerService.parseChecksumFile('''
# Release checksums
$hashA  build/outputs/ultron-smart-island-1.0.0.apk
$hashB *other-plugin-2.1.0.apk
invalid-line
''');

      expect(parsed['ultron-smart-island-1.0.0.apk'], hashA);
      expect(parsed['other-plugin-2.1.0.apk'], hashB);
      expect(parsed.length, 2);
    });

    test('compareVersions handles numeric semver and build metadata', () {
      expect(PluginManagerService.compareVersions('1.0.1', '1.0.0'), greaterThan(0));
      expect(PluginManagerService.compareVersions('v1.10.0', 'v1.2.0'), greaterThan(0));
      expect(PluginManagerService.compareVersions('1.2.0+5', '1.2.0'), 0);
      expect(PluginManagerService.compareVersions('1.0.0', '1.2.0'), lessThan(0));
    });

    test(
        'pickReleaseForPlugin filters by tagPrefix, skips drafts/untrusted URLs and parses digest',
        () {
      final manifest = PluginManagerService.builtInCatalog.first;
      const validHash =
          'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa';

      final releases = <Map<String, dynamic>>[
        {
          'tag_name': 'v1.7.4',
          'draft': false,
          'prerelease': false,
          'assets': [
            {
              'name': 'ultron-mobile-1.7.4.apk',
              'browser_download_url':
                  'https://github.com/viniciusnpaula-bit/U.L.T.R.O.N.-Mobile/releases/download/v1.7.4/app.apk',
            }
          ],
        },
        {
          'tag_name': 'smart-island-v1.1.0',
          'draft': true,
          'prerelease': false,
          'assets': [
            {
              'name': 'ultron-smart-island-1.1.0.apk',
              'browser_download_url':
                  'https://github.com/viniciusnpaula-bit/U.L.T.R.O.N.-Mobile/releases/download/smart-island-v1.1.0/ultron-smart-island-1.1.0.apk',
            }
          ],
        },
        {
          'tag_name': 'smart-island-v1.0.5',
          'draft': false,
          'prerelease': false,
          'assets': [
            {
              'name': 'ultron-smart-island-1.0.5.apk',
              'browser_download_url': 'https://evil.example.com/fake.apk',
            }
          ],
        },
        {
          'tag_name': 'smart-island-v1.0.0',
          'draft': false,
          'prerelease': false,
          'assets': [
            {
              'name': 'ultron-smart-island-1.0.0.apk',
              'browser_download_url':
                  'https://github.com/viniciusnpaula-bit/U.L.T.R.O.N.-Mobile/releases/download/smart-island-v1.0.0/ultron-smart-island-1.0.0.apk',
              'size': 2048000,
              'digest': 'sha256:$validHash',
            }
          ],
        },
      ];

      final picked =
          PluginManagerService.pickReleaseForPlugin(releases, manifest);
      expect(picked, isNotNull);
      expect(picked!.tagName, 'smart-island-v1.0.0');
      expect(picked.version, '1.0.0');
      expect(picked.checksumSha256, validHash);
      expect(picked.sizeBytes, 2048000);
    });

    test('fetchLatestRelease resolves SHA-256 from checksums.sha256 asset',
        () async {
      final manifest = PluginManagerService.builtInCatalog.first;
      const expectedSha =
          'bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb';
      final service = PluginManagerService(
        releasesFetcher: (_) async => [
          {
            'tag_name': 'smart-island-v1.0.0',
            'draft': false,
            'prerelease': false,
            'assets': [
              {
                'name': 'ultron-smart-island-1.0.0.apk',
                'browser_download_url':
                    'https://github.com/viniciusnpaula-bit/U.L.T.R.O.N.-Mobile/releases/download/smart-island-v1.0.0/ultron-smart-island-1.0.0.apk',
              },
              {
                'name': 'checksums.sha256',
                'browser_download_url':
                    'https://github.com/viniciusnpaula-bit/U.L.T.R.O.N.-Mobile/releases/download/smart-island-v1.0.0/checksums.sha256',
              },
            ],
          }
        ],
        textFetcher: (uri) async =>
            '$expectedSha  ultron-smart-island-1.0.0.apk\n',
      );

      final release = await service.fetchLatestRelease(manifest);
      expect(release, isNotNull);
      expect(release!.checksumSha256, expectedSha);
    });

    test('downloadPluginApk fails closed on untrusted URL or missing SHA-256',
        () async {
      final service = PluginManagerService();
      final tmpDir = Directory.systemTemp.createTempSync('ultron_plugin_test_');
      addTearDown(() => tmpDir.deleteSync(recursive: true));

      const untrustedUrlRelease = PluginReleaseInfo(
        version: '1.0.0',
        tagName: 'smart-island-v1.0.0',
        downloadUrl: 'https://untrusted.example.org/plugin.apk',
        assetName: 'ultron-smart-island-1.0.0.apk',
        checksumSha256:
            'cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc',
      );
      await expectLater(
        () => service.downloadPluginApk(
          untrustedUrlRelease,
          targetDirectory: tmpDir,
        ),
        throwsStateError,
      );

      const missingShaRelease = PluginReleaseInfo(
        version: '1.0.0',
        tagName: 'smart-island-v1.0.0',
        downloadUrl:
            'https://github.com/viniciusnpaula-bit/U.L.T.R.O.N.-Mobile/releases/download/smart-island-v1.0.0/ultron-smart-island-1.0.0.apk',
        assetName: 'ultron-smart-island-1.0.0.apk',
      );
      await expectLater(
        () => service.downloadPluginApk(
          missingShaRelease,
          targetDirectory: tmpDir,
        ),
        throwsStateError,
      );
    });

    test('PluginCatalogEntry.status evaluates all 4 availability states', () {
      final manifest = PluginManagerService.builtInCatalog.first;
      const release100 = PluginReleaseInfo(
        version: '1.0.0',
        tagName: 'smart-island-v1.0.0',
        downloadUrl: 'https://github.com/example/r.apk',
        assetName: 'ultron-smart-island-1.0.0.apk',
      );
      const release110 = PluginReleaseInfo(
        version: '1.1.0',
        tagName: 'smart-island-v1.1.0',
        downloadUrl: 'https://github.com/example/r2.apk',
        assetName: 'ultron-smart-island-1.1.0.apk',
      );

      final notPublished = PluginCatalogEntry(
        manifest: manifest,
        installed: const InstalledPluginInfo(
          installed: false,
          packageName: 'com.viniciusnpaula.ultron_smart_island',
        ),
      );
      expect(notPublished.status, PluginAvailabilityStatus.notPublishedYet);

      final notInstalled = PluginCatalogEntry(
        manifest: manifest,
        installed: const InstalledPluginInfo(
          installed: false,
          packageName: 'com.viniciusnpaula.ultron_smart_island',
        ),
        latestRelease: release100,
      );
      expect(notInstalled.status, PluginAvailabilityStatus.notInstalled);

      final upToDate = PluginCatalogEntry(
        manifest: manifest,
        installed: const InstalledPluginInfo(
          installed: true,
          packageName: 'com.viniciusnpaula.ultron_smart_island',
          versionName: '1.0.0',
          sameSignatureAsCore: true,
        ),
        latestRelease: release100,
      );
      expect(upToDate.status, PluginAvailabilityStatus.installedUpToDate);

      final updateAvail = PluginCatalogEntry(
        manifest: manifest,
        installed: const InstalledPluginInfo(
          installed: true,
          packageName: 'com.viniciusnpaula.ultron_smart_island',
          versionName: '1.0.0',
          sameSignatureAsCore: true,
        ),
        latestRelease: release110,
      );
      expect(updateAvail.status, PluginAvailabilityStatus.updateAvailable);
    });
  });

  group('PluginsSection widget', () {
    testWidgets(
        'shows Baixar e Instalar and opens Play Protect educational dialog',
        (tester) async {
      final service = PluginManagerService(
        catalogLoader: () async => PluginManagerService.builtInCatalog,
        packageReader: (pkg) async => InstalledPluginInfo(
          installed: false,
          packageName: pkg,
        ),
        releasesFetcher: (_) async => [
          {
            'tag_name': 'smart-island-v1.0.0',
            'draft': false,
            'prerelease': false,
            'assets': [
              {
                'name': 'ultron-smart-island-1.0.0.apk',
                'browser_download_url':
                    'https://github.com/viniciusnpaula-bit/U.L.T.R.O.N.-Mobile/releases/download/smart-island-v1.0.0/ultron-smart-island-1.0.0.apk',
                'digest':
                    'sha256:dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd',
              }
            ],
          }
        ],
      );

      await tester.pumpWidget(
        MaterialApp(
          theme: UltronTheme.dark(),
          home: Scaffold(
            body: PluginsSection(
              dynamicIslandEnabled: false,
              onToggleDynamicIsland: () {},
              onConfigureDynamicIsland: () {},
              pluginManager: service,
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.text('ULTRON Dynamic islands'), findsOneWidget);
      expect(find.text('Baixar e Instalar'), findsOneWidget);
      expect(find.text('Ilha Dinâmica Nativa (Fallback Core)'), findsOneWidget);

      await tester.tap(find.text('Baixar e Instalar'));
      await tester.pumpAndSettle();

      expect(find.text('Instalação de Plugin U.L.T.R.O.N.'), findsOneWidget);
      expect(find.textContaining('Play Protect'), findsOneWidget);

      await tester.tap(find.text('Cancelar'));
      await tester.pumpAndSettle();
      expect(find.text('Instalação de Plugin U.L.T.R.O.N.'), findsNothing);
    });

    testWidgets('shows Configurar Ilha and launches plugin when installed',
        (tester) async {
      String? launchedPackage;
      final service = PluginManagerService(
        catalogLoader: () async => PluginManagerService.builtInCatalog,
        packageReader: (pkg) async => InstalledPluginInfo(
          installed: true,
          packageName: pkg,
          versionName: '1.0.0',
          versionCode: 1,
          sameSignatureAsCore: true,
        ),
        packageLauncher: (pkg) async {
          launchedPackage = pkg;
          return true;
        },
        releasesFetcher: (_) async => const [],
      );

      await tester.pumpWidget(
        MaterialApp(
          theme: UltronTheme.dark(),
          home: Scaffold(
            body: PluginsSection(
              dynamicIslandEnabled: true,
              onToggleDynamicIsland: () {},
              onConfigureDynamicIsland: () {},
              pluginManager: service,
              checkRemoteOnInit: false,
            ),
          ),
        ),
      );
      await tester.pumpAndSettle();

      expect(find.text('Configurar Ilha'), findsOneWidget);
      expect(
        find.text('Assinatura verificada em paridade com o U.L.T.R.O.N. Core'),
        findsOneWidget,
      );

      await tester.tap(find.text('Configurar Ilha'));
      await tester.pumpAndSettle();

      expect(launchedPackage, 'com.viniciusnpaula.ultron_smart_island');
    });
  });
}
