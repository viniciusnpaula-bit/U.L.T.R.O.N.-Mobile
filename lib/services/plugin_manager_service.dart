import 'dart:convert';
import 'dart:io';

import 'package:crypto/crypto.dart';
import 'package:flutter/services.dart';
import 'package:open_filex/open_filex.dart';
import 'package:path_provider/path_provider.dart';

import 'app_update_service.dart';

typedef PluginPackageReader = Future<InstalledPluginInfo> Function(
    String packageName);
typedef PluginPackageLauncher = Future<bool> Function(String packageName);
typedef PluginReleasesFetcher = Future<List<Map<String, dynamic>>> Function(
    String repository);
typedef PluginTextFetcher = Future<String?> Function(Uri uri);
typedef PluginApkOpener = Future<void> Function(String filePath);
typedef PluginCatalogLoader = Future<List<PluginManifest>> Function();

class PluginManifest {
  const PluginManifest({
    required this.id,
    required this.name,
    required this.subtitle,
    required this.description,
    required this.packageName,
    required this.tagPrefix,
    required this.assetPrefix,
    this.checksumAsset = 'checksums.sha256',
    this.minCoreVersion = '1.7.4',
    this.requiresAndroid = '8.0+',
    this.features = const [],
    this.permissionsNote = '',
  });

  final String id;
  final String name;
  final String subtitle;
  final String description;
  final String packageName;
  final String tagPrefix;
  final String assetPrefix;
  final String checksumAsset;
  final String minCoreVersion;
  final String requiresAndroid;
  final List<String> features;
  final String permissionsNote;

  factory PluginManifest.fromJson(Map<String, dynamic> json) {
    return PluginManifest(
      id: (json['id'] as String? ?? '').trim(),
      name: (json['name'] as String? ?? '').trim(),
      subtitle: (json['subtitle'] as String? ?? '').trim(),
      description: (json['description'] as String? ?? '').trim(),
      packageName: (json['packageName'] as String? ?? '').trim(),
      tagPrefix: (json['tagPrefix'] as String? ?? '').trim(),
      assetPrefix: (json['assetPrefix'] as String? ?? '').trim(),
      checksumAsset:
          (json['checksumAsset'] as String? ?? 'checksums.sha256').trim(),
      minCoreVersion: (json['minCoreVersion'] as String? ?? '1.7.4').trim(),
      requiresAndroid: (json['requiresAndroid'] as String? ?? '8.0+').trim(),
      features: (json['features'] as List? ?? const [])
          .whereType<String>()
          .map((e) => e.trim())
          .where((e) => e.isNotEmpty)
          .toList(growable: false),
      permissionsNote: (json['permissionsNote'] as String? ?? '').trim(),
    );
  }
}

class PluginReleaseInfo {
  const PluginReleaseInfo({
    required this.version,
    required this.tagName,
    required this.downloadUrl,
    required this.assetName,
    this.sizeBytes,
    this.checksumSha256,
    this.checksumAssetUrl,
    this.publishedAt,
    this.releaseNotes,
  });

  final String version;
  final String tagName;
  final String downloadUrl;
  final String assetName;
  final int? sizeBytes;
  final String? checksumSha256;
  final String? checksumAssetUrl;
  final String? publishedAt;
  final String? releaseNotes;

  PluginReleaseInfo copyWith({String? checksumSha256}) {
    return PluginReleaseInfo(
      version: version,
      tagName: tagName,
      downloadUrl: downloadUrl,
      assetName: assetName,
      sizeBytes: sizeBytes,
      checksumSha256: checksumSha256 ?? this.checksumSha256,
      checksumAssetUrl: checksumAssetUrl,
      publishedAt: publishedAt,
      releaseNotes: releaseNotes,
    );
  }
}

class InstalledPluginInfo {
  const InstalledPluginInfo({
    required this.installed,
    required this.packageName,
    this.versionName,
    this.versionCode,
    this.signingSha256,
    this.sameSignatureAsCore = false,
  });

  final bool installed;
  final String packageName;
  final String? versionName;
  final int? versionCode;
  final String? signingSha256;
  final bool sameSignatureAsCore;

  factory InstalledPluginInfo.fromChannelMap(
    Map<dynamic, dynamic>? raw, {
    required String packageName,
  }) {
    if (raw == null) {
      return InstalledPluginInfo(installed: false, packageName: packageName);
    }
    final versionCodeRaw = raw['versionCode'];
    return InstalledPluginInfo(
      installed: raw['installed'] == true,
      packageName: (raw['packageName'] as String? ?? packageName).trim(),
      versionName: (raw['versionName'] as String?)?.trim(),
      versionCode: versionCodeRaw is num ? versionCodeRaw.toInt() : null,
      signingSha256: (raw['signingSha256'] as String?)?.trim(),
      sameSignatureAsCore: raw['sameSignatureAsCore'] == true,
    );
  }
}

enum PluginAvailabilityStatus {
  notInstalled,
  installedUpToDate,
  updateAvailable,
  notPublishedYet,
}

class PluginCatalogEntry {
  const PluginCatalogEntry({
    required this.manifest,
    required this.installed,
    this.latestRelease,
    this.errorMessage,
  });

  final PluginManifest manifest;
  final InstalledPluginInfo installed;
  final PluginReleaseInfo? latestRelease;
  final String? errorMessage;

  PluginAvailabilityStatus get status {
    final release = latestRelease;
    if (!installed.installed) {
      return release == null
          ? PluginAvailabilityStatus.notPublishedYet
          : PluginAvailabilityStatus.notInstalled;
    }
    if (release != null) {
      final current = installed.versionName ?? '';
      if (current.isEmpty ||
          PluginManagerService.compareVersions(release.version, current) > 0) {
        return PluginAvailabilityStatus.updateAvailable;
      }
    }
    return PluginAvailabilityStatus.installedUpToDate;
  }
}

class PluginManagerService {
  PluginManagerService({
    PluginPackageReader? packageReader,
    PluginPackageLauncher? packageLauncher,
    PluginReleasesFetcher? releasesFetcher,
    PluginTextFetcher? textFetcher,
    PluginApkOpener? apkOpener,
    PluginCatalogLoader? catalogLoader,
    this.repository = AppUpdateService.repository,
  })  : _packageReader = packageReader,
        _packageLauncher = packageLauncher,
        _releasesFetcher = releasesFetcher,
        _textFetcher = textFetcher,
        _apkOpener = apkOpener,
        _catalogLoader = catalogLoader;

  static const catalogAssetPath = 'plugins/plugins.json';
  static const MethodChannel _deviceChannel =
      MethodChannel('com.viniciusnpaula.ultron_mobile/device');
  static final RegExp _sha256HexPattern = RegExp(r'^[a-fA-F0-9]{64}$');

  final String repository;
  final PluginPackageReader? _packageReader;
  final PluginPackageLauncher? _packageLauncher;
  final PluginReleasesFetcher? _releasesFetcher;
  final PluginTextFetcher? _textFetcher;
  final PluginApkOpener? _apkOpener;
  final PluginCatalogLoader? _catalogLoader;

  static const List<PluginManifest> builtInCatalog = <PluginManifest>[
    PluginManifest(
      id: 'ultron-smart-island',
      name: 'ULTRON Dynamic islands',
      subtitle: 'Ilha Dinâmica modular e extensível (Companion APK)',
      description:
          'Plugin em APK separado para expandir a Ilha Dinâmica do U.L.T.R.O.N. com controles dedicados, visuais avançados e evolução independente do aplicativo principal.',
      packageName: 'com.viniciusnpaula.ultron_smart_island',
      tagPrefix: 'smart-island-v',
      assetPrefix: 'ultron-smart-island-',
      checksumAsset: 'checksums.sha256',
      minCoreVersion: '1.7.4',
      requiresAndroid: '8.0+',
      features: <String>[
        'Download verificado via GitHub Releases com SHA-256',
        'Comunicação segura validada com a assinatura do U.L.T.R.O.N. Core',
        'Instalação e atualização independentes do app principal',
        'Fallback automático para a Ilha Dinâmica integrada quando ausente',
      ],
      permissionsNote:
          'Ao abrir pela primeira vez, o módulo poderá pedir Sobreposição e Acesso a Notificações.',
    ),
  ];

  Future<List<PluginManifest>> loadCatalog({AssetBundle? bundle}) async {
    final loader = _catalogLoader;
    if (loader != null) {
      return loader();
    }
    try {
      final raw = await (bundle ?? rootBundle).loadString(catalogAssetPath);
      final parsed = parseCatalogJson(raw);
      if (parsed.isNotEmpty) return parsed;
    } catch (_) {
      // Fallback para o catálogo embutido caso asset não esteja acessível no runtime/teste.
    }
    return builtInCatalog;
  }

  static List<PluginManifest> parseCatalogJson(String jsonSource) {
    final decoded = jsonDecode(jsonSource);
    if (decoded is! Map<String, dynamic>) return const [];
    final rawList = decoded['plugins'];
    if (rawList is! List) return const [];
    return rawList
        .whereType<Map>()
        .map((e) => PluginManifest.fromJson(Map<String, dynamic>.from(e)))
        .where((m) => m.id.isNotEmpty && m.packageName.isNotEmpty)
        .toList(growable: false);
  }

  static Map<String, String> parseChecksumFile(String content) {
    final map = <String, String>{};
    for (final rawLine in const LineSplitter().convert(content)) {
      final line = rawLine.trim();
      if (line.isEmpty || line.startsWith('#')) continue;
      final match = RegExp(r'^([a-fA-F0-9]{64})\s+[*]?(.+)$').firstMatch(line);
      if (match == null) continue;
      final hash = match.group(1)!.toLowerCase();
      final rawName = match.group(2)!.trim();
      final fileName = rawName.split(RegExp(r'[/\\]')).last.toLowerCase();
      if (fileName.isNotEmpty) {
        map[fileName] = hash;
      }
    }
    return map;
  }

  static int compareVersions(String rawA, String rawB) {
    List<int> parts(String s) {
      final cleaned = s
          .trim()
          .replaceFirst(RegExp(r'^[vV]'), '')
          .split('+')
          .first
          .split('-')
          .first;
      return cleaned
          .split('.')
          .map((p) => int.tryParse(p.trim()) ?? 0)
          .toList(growable: false);
    }

    final a = parts(rawA);
    final b = parts(rawB);
    final len = a.length > b.length ? a.length : b.length;
    for (var i = 0; i < len; i++) {
      final va = i < a.length ? a[i] : 0;
      final vb = i < b.length ? b[i] : 0;
      if (va != vb) return va.compareTo(vb);
    }
    return 0;
  }

  static PluginReleaseInfo? pickReleaseForPlugin(
    List<Map<String, dynamic>> releases,
    PluginManifest manifest,
  ) {
    final tagPrefixLower = manifest.tagPrefix.toLowerCase();
    final assetPrefixLower = manifest.assetPrefix.toLowerCase();
    final checksumAssetLower = manifest.checksumAsset.toLowerCase();

    for (final release in releases) {
      if (release['draft'] == true || release['prerelease'] == true) {
        continue;
      }
      final tagName = (release['tag_name'] as String? ?? '').trim();
      if (tagPrefixLower.isNotEmpty &&
          !tagName.toLowerCase().startsWith(tagPrefixLower)) {
        continue;
      }
      final assets =
          (release['assets'] as List? ?? const []).whereType<Map>().map(
                (e) => Map<String, dynamic>.from(e),
              );
      Map<String, dynamic>? apkAsset;
      Map<String, dynamic>? checksumAsset;
      for (final asset in assets) {
        final name = (asset['name'] as String? ?? '').trim();
        final lower = name.toLowerCase();
        if (lower.endsWith('.apk') &&
            (assetPrefixLower.isEmpty || lower.startsWith(assetPrefixLower))) {
          apkAsset ??= asset;
        }
        if (checksumAssetLower.isNotEmpty && lower == checksumAssetLower ||
            lower.endsWith('.sha256')) {
          checksumAsset ??= asset;
        }
      }
      if (apkAsset == null) continue;
      final downloadUrl =
          (apkAsset['browser_download_url'] as String? ?? '').trim();
      final downloadUri = Uri.tryParse(downloadUrl);
      if (downloadUri == null ||
          !AppUpdateService.isTrustedDownloadUri(downloadUri)) {
        continue;
      }
      final assetName = (apkAsset['name'] as String? ?? '').trim();
      final version = tagPrefixLower.isNotEmpty &&
              tagName.toLowerCase().startsWith(tagPrefixLower)
          ? tagName.substring(manifest.tagPrefix.length).trim()
          : tagName.replaceFirst(RegExp(r'^[vV]'), '').trim();
      final digestRaw = (apkAsset['digest'] as String?)?.trim() ?? '';
      String? sha256;
      if (digestRaw.startsWith('sha256:')) {
        final hex = digestRaw.substring(7).trim();
        if (_sha256HexPattern.hasMatch(hex)) {
          sha256 = hex.toLowerCase();
        }
      } else if (_sha256HexPattern.hasMatch(digestRaw)) {
        sha256 = digestRaw.toLowerCase();
      }
      final checksumUrl =
          (checksumAsset?['browser_download_url'] as String?)?.trim();
      return PluginReleaseInfo(
        version: version.isEmpty ? '0.0.0' : version,
        tagName: tagName,
        downloadUrl: downloadUrl,
        assetName: assetName,
        sizeBytes: (apkAsset['size'] as num?)?.toInt(),
        checksumSha256: sha256,
        checksumAssetUrl: checksumUrl,
        publishedAt: (release['published_at'] as String?)?.trim(),
        releaseNotes: (release['body'] as String?)?.trim(),
      );
    }
    return null;
  }

  Future<PluginReleaseInfo?> fetchLatestRelease(PluginManifest manifest) async {
    final releases = await (_releasesFetcher?.call(repository) ??
        _defaultFetchReleases(repository));
    var picked = pickReleaseForPlugin(releases, manifest);
    if (picked == null) return null;
    if ((picked.checksumSha256 ?? '').isEmpty &&
        (picked.checksumAssetUrl ?? '').isNotEmpty) {
      final checksumUri = Uri.tryParse(picked.checksumAssetUrl!);
      if (checksumUri != null &&
          AppUpdateService.isTrustedDownloadUri(checksumUri)) {
        final body =
            await (_textFetcher?.call(checksumUri) ?? _defaultFetchText(checksumUri));
        if (body != null && body.isNotEmpty) {
          final parsed = parseChecksumFile(body);
          final hash = parsed[picked.assetName.toLowerCase()];
          if (hash != null && _sha256HexPattern.hasMatch(hash)) {
            picked = picked.copyWith(checksumSha256: hash);
          }
        }
      }
    }
    return picked;
  }

  Future<InstalledPluginInfo> getInstalledInfo(String packageName) async {
    final reader = _packageReader;
    if (reader != null) {
      return reader(packageName);
    }
    try {
      final raw = await _deviceChannel.invokeMapMethod<String, dynamic>(
        'getInstalledPackageInfo',
        {'packageName': packageName},
      );
      return InstalledPluginInfo.fromChannelMap(raw, packageName: packageName);
    } catch (_) {
      return InstalledPluginInfo(installed: false, packageName: packageName);
    }
  }

  Future<bool> launchPlugin(String packageName) async {
    final launcher = _packageLauncher;
    if (launcher != null) {
      return launcher(packageName);
    }
    try {
      final ok = await _deviceChannel.invokeMethod<bool>(
        'launchExternalPackage',
        {'packageName': packageName},
      );
      return ok ?? false;
    } catch (_) {
      return false;
    }
  }

  Future<List<PluginCatalogEntry>> inspectCatalog({
    bool checkRemote = true,
    AssetBundle? bundle,
  }) async {
    final manifests = await loadCatalog(bundle: bundle);
    final entries = <PluginCatalogEntry>[];
    for (final manifest in manifests) {
      final installed = await getInstalledInfo(manifest.packageName);
      PluginReleaseInfo? release;
      String? errorMessage;
      if (checkRemote) {
        try {
          release = await fetchLatestRelease(manifest);
        } catch (e) {
          errorMessage = e.toString();
        }
      }
      entries.add(PluginCatalogEntry(
        manifest: manifest,
        installed: installed,
        latestRelease: release,
        errorMessage: errorMessage,
      ));
    }
    return entries;
  }

  Future<File> downloadPluginApk(
    PluginReleaseInfo release, {
    void Function(double? progress)? onProgress,
    Directory? targetDirectory,
  }) async {
    final uri = Uri.tryParse(release.downloadUrl);
    if (uri == null || !AppUpdateService.isTrustedDownloadUri(uri)) {
      throw StateError(
          'URL de download do plugin não confiável: ${release.downloadUrl}');
    }
    final expectedSha = release.checksumSha256?.trim().toLowerCase() ?? '';
    if (!_sha256HexPattern.hasMatch(expectedSha)) {
      throw StateError(
        'Checksum SHA-256 ausente no catálogo do plugin. Instalação bloqueada por segurança.',
      );
    }

    final dir = targetDirectory ?? await getTemporaryDirectory();
    final safeName =
        release.assetName.replaceAll(RegExp(r'[^a-zA-Z0-9._-]'), '_');
    final file = File(
        '${dir.path}${Platform.pathSeparator}${safeName.isEmpty ? "plugin_update.apk" : safeName}');
    if (await file.exists()) {
      await file.delete();
    }

    final client = HttpClient()
      ..connectionTimeout = const Duration(seconds: 15);
    try {
      final request =
          await client.getUrl(uri).timeout(const Duration(seconds: 20));
      request.headers.set(HttpHeaders.userAgentHeader, 'ULTRON-Mobile-Updater');
      final response =
          await request.close().timeout(const Duration(seconds: 20));
      if (response.statusCode != 200) {
        throw HttpException(
            'Download do plugin falhou (HTTP ${response.statusCode}).');
      }
      final totalBytes =
          response.contentLength > 0 ? response.contentLength : release.sizeBytes ?? -1;
      var received = 0;
      final sink = file.openWrite();
      final digestOutput = _SingleDigestSink();
      final hasher = sha256.startChunkedConversion(digestOutput);
      try {
        await for (final chunk in response) {
          sink.add(chunk);
          hasher.add(chunk);
          received += chunk.length;
          if (totalBytes > 0) {
            onProgress?.call((received / totalBytes).clamp(0.0, 1.0));
          } else {
            onProgress?.call(null);
          }
        }
        await sink.flush();
      } finally {
        await sink.close();
      }
      hasher.close();

      final actualSha = digestOutput.value.toString().toLowerCase();
      if (actualSha != expectedSha) {
        if (await file.exists()) {
          await file.delete();
        }
        throw StateError(
          'Falha na verificação SHA-256 do plugin (esperado $expectedSha, obtido $actualSha).',
        );
      }
      onProgress?.call(1.0);
      return file;
    } catch (e) {
      if (await file.exists()) {
        await file.delete();
      }
      rethrow;
    } finally {
      client.close(force: true);
    }
  }

  Future<void> installApkFile(File apkFile) async {
    final opener = _apkOpener;
    if (opener != null) {
      await opener(apkFile.path);
      return;
    }
    final res = await OpenFilex.open(
      apkFile.path,
      type: 'application/vnd.android.package-archive',
    );
    if (res.type != ResultType.done) {
      throw StateError(
        res.message.isNotEmpty
            ? res.message
            : 'Android não conseguiu abrir o instalador do plugin (${res.type.name}).',
      );
    }
  }

  static Future<List<Map<String, dynamic>>> _defaultFetchReleases(
      String repository) async {
    final uri = Uri.parse(
        'https://api.github.com/repos/$repository/releases?per_page=30');
    final client = HttpClient()
      ..connectionTimeout = const Duration(seconds: 15);
    try {
      final request =
          await client.getUrl(uri).timeout(const Duration(seconds: 20));
      request.headers
          .set(HttpHeaders.acceptHeader, 'application/vnd.github+json');
      request.headers.set(HttpHeaders.userAgentHeader, 'ULTRON-Mobile-Updater');
      final response =
          await request.close().timeout(const Duration(seconds: 20));
      if (response.statusCode == 404) {
        await response.drain<void>();
        return const [];
      }
      final body = await response.transform(utf8.decoder).join();
      if (response.statusCode != 200) {
        throw HttpException(
            'GitHub Releases respondeu HTTP ${response.statusCode}.');
      }
      final decoded = jsonDecode(body);
      if (decoded is! List) return const [];
      return decoded
          .whereType<Map>()
          .map((e) => Map<String, dynamic>.from(e))
          .toList(growable: false);
    } finally {
      client.close(force: true);
    }
  }

  static Future<String?> _defaultFetchText(Uri uri) async {
    if (!AppUpdateService.isTrustedDownloadUri(uri)) return null;
    final client = HttpClient()
      ..connectionTimeout = const Duration(seconds: 15);
    try {
      final request =
          await client.getUrl(uri).timeout(const Duration(seconds: 20));
      request.headers.set(HttpHeaders.userAgentHeader, 'ULTRON-Mobile-Updater');
      final response =
          await request.close().timeout(const Duration(seconds: 20));
      if (response.statusCode != 200) {
        await response.drain<void>();
        return null;
      }
      return await response.transform(utf8.decoder).join();
    } finally {
      client.close(force: true);
    }
  }
}

class _SingleDigestSink implements Sink<Digest> {
  Digest? _value;

  Digest get value {
    final v = _value;
    if (v == null) {
      throw StateError('SHA-256 digest não calculado.');
    }
    return v;
  }

  @override
  void add(Digest data) {
    _value = data;
  }

  @override
  void close() {}
}
