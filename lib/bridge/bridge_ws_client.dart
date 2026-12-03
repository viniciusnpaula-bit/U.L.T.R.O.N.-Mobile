import 'dart:async';
import 'dart:collection';
import 'dart:convert';
import 'dart:io';
import 'dart:math';

import 'package:crypto/crypto.dart';
import 'package:path/path.dart' as p;

import '../services/desktop_pairing_service.dart';
import '../services/synthesis_protocol_service.dart';

/// Normative protocol constants matching `docs/bridge_protocol.json` (v2.0.0).
class BridgeProtocolConstants {
  BridgeProtocolConstants._();

  static const String protocolVersion = 'ultron-bridge/2.0';
  static const String wsPath = '/ws/mobile/bridge';
  static const Duration lanConnectTimeout = Duration(milliseconds: 400);
  static const Duration tailscaleConnectTimeout = Duration(seconds: 3);
  static const Duration heartbeatInterval = Duration(milliseconds: 5000);
  static const Duration heartbeatTimeout = Duration(milliseconds: 15000);
  static const int maxClockSkewMs = 60000;
  static const Duration antiReplayWindow = Duration(seconds: 120);
  static const int maxPayloadBytes = 262144;
  static const int maxMdNoteBytes = 524288;
  static const int maxMdBatchFiles = 100;

  static const Set<String> excludedMdDirectories = <String>{
    '.obsidian',
    '.trash',
    '.git',
    '.beads',
    '__pycache__',
    'node_modules',
  };
}

class BridgeRpcException implements Exception {
  const BridgeRpcException(this.code, this.message);

  final String code;
  final String message;

  @override
  String toString() => 'BridgeRpcException($code): $message';
}

class MdFileDigest {
  const MdFileDigest({
    required this.relativePath,
    required this.sha256Hex,
    required this.sizeBytes,
    required this.modifiedAtMs,
  });

  factory MdFileDigest.fromJson(Map<String, dynamic> map) => MdFileDigest(
        relativePath: (map['relativePath'] as String? ?? '').trim(),
        sha256Hex: (map['sha256'] as String? ?? '').trim().toLowerCase(),
        sizeBytes: (map['sizeBytes'] as num?)?.toInt() ?? 0,
        modifiedAtMs: (map['modifiedAtMs'] as num?)?.toInt() ?? 0,
      );

  final String relativePath;
  final String sha256Hex;
  final int sizeBytes;
  final int modifiedAtMs;

  Map<String, dynamic> toJson() => <String, dynamic>{
        'relativePath': relativePath,
        'sha256': sha256Hex,
        'sizeBytes': sizeBytes,
        'modifiedAtMs': modifiedAtMs,
      };
}

class MdFileDelta {
  const MdFileDelta({
    required this.relativePath,
    required this.sha256Hex,
    required this.modifiedAtMs,
    required this.contentUtf8,
    this.baseSha256Hex,
  });

  factory MdFileDelta.fromJson(Map<String, dynamic> map) => MdFileDelta(
        relativePath: (map['relativePath'] as String? ?? '').trim(),
        sha256Hex: (map['sha256'] as String? ?? '').trim().toLowerCase(),
        baseSha256Hex: (map['baseSha256'] as String?)?.trim().toLowerCase(),
        modifiedAtMs: (map['modifiedAtMs'] as num?)?.toInt() ?? 0,
        contentUtf8: map['contentUtf8'] as String? ?? '',
      );

  final String relativePath;
  final String sha256Hex;
  final String? baseSha256Hex;
  final int modifiedAtMs;
  final String contentUtf8;

  Map<String, dynamic> toJson() => <String, dynamic>{
        'relativePath': relativePath,
        'sha256': sha256Hex,
        if (baseSha256Hex != null) 'baseSha256': baseSha256Hex,
        'modifiedAtMs': modifiedAtMs,
        'contentUtf8': contentUtf8,
      };
}

class MdConflictResolution {
  const MdConflictResolution({
    required this.originalPath,
    required this.preservedConflictPath,
    this.rule = 'keep_both_with_device_suffix',
  });

  final String originalPath;
  final String preservedConflictPath;
  final String rule;

  Map<String, dynamic> toJson() => <String, dynamic>{
        'originalPath': originalPath,
        'preservedConflictPath': preservedConflictPath,
        'rule': rule,
      };
}

/// SHA-256 delta sync engine for Obsidian `.md` notes with `keep_both_with_device_suffix`
/// conflict preservation and strict air-gapped Vault exclusion (`plugins/ultron-vault`).
class MdDeltaSyncEngine {
  MdDeltaSyncEngine({DateTime Function()? now}) : _now = now ?? DateTime.now;

  final DateTime Function() _now;
  static final RegExp _shaRegex = RegExp(r'^[0-9a-f]{64}$');
  static final RegExp _suffixRegex = RegExp(r'^[a-z0-9][a-z0-9_-]{1,23}$');

  static String sanitizeDeviceSuffix(String raw) {
    final norm = raw
        .trim()
        .toLowerCase()
        .replaceAll(RegExp(r'[^a-z0-9_-]+'), '-')
        .replaceAll(RegExp(r'^-+|-+$'), '');
    if (norm.length < 2) return 'mobile';
    return norm.length > 24 ? norm.substring(0, 24) : norm;
  }

  /// Validates that [relativePath] is a safe Obsidian `.md` path and NEVER
  /// touches `plugins/ultron-vault` or excluded internal directories.
  static bool isSafeRelativeMdPath(String relativePath) {
    if (relativePath.isEmpty || relativePath.contains('\x00')) return false;
    final posix = relativePath.replaceAll('\\', '/');
    if (posix.startsWith('/') || RegExp(r'^[a-zA-Z]:').hasMatch(posix)) {
      return false;
    }
    if (!posix.toLowerCase().endsWith('.md')) return false;
    final parts = posix.split('/');
    for (final part in parts) {
      if (part.isEmpty || part == '.' || part == '..') return false;
      if (BridgeProtocolConstants.excludedMdDirectories.contains(part)) {
        return false;
      }
    }
    final lower = posix.toLowerCase();
    if (lower == 'ultron-vault' ||
        lower.startsWith('ultron-vault/') ||
        lower.contains('/ultron-vault/') ||
        lower.startsWith('plugins/ultron-vault')) {
      return false;
    }
    return true;
  }

  static String sha256OfString(String utf8Text) =>
      sha256.convert(utf8.encode(utf8Text)).toString().toLowerCase();

  static String buildConflictRelativePath({
    required String originalRelativePath,
    required String deviceSuffix,
    required int timestampMs,
  }) {
    final posix = originalRelativePath.replaceAll('\\', '/');
    final dir = p.posix.dirname(posix);
    final stem = p.posix.basenameWithoutExtension(posix);
    final safeSuffix = sanitizeDeviceSuffix(deviceSuffix);
    final conflictName = '$stem.conflict-$safeSuffix-$timestampMs.md';
    return dir == '.' ? conflictName : '$dir/$conflictName';
  }

  Future<List<MdFileDigest>> buildManifest(Directory vaultRoot) async {
    if (!await vaultRoot.exists()) return const <MdFileDigest>[];
    final digests = <MdFileDigest>[];
    final rootPath = p.normalize(vaultRoot.path);
    await for (final entity in vaultRoot.list(recursive: true, followLinks: false)) {
      if (entity is! File) continue;
      final rel = p.relative(entity.path, from: rootPath).replaceAll('\\', '/');
      if (!isSafeRelativeMdPath(rel)) continue;
      final stat = await entity.stat();
      if (stat.size > BridgeProtocolConstants.maxMdNoteBytes) continue;
      final bytes = await entity.readAsBytes();
      final digest = sha256.convert(bytes).toString().toLowerCase();
      digests.add(
        MdFileDigest(
          relativePath: rel,
          sha256Hex: digest,
          sizeBytes: bytes.length,
          modifiedAtMs: stat.modified.millisecondsSinceEpoch,
        ),
      );
    }
    digests.sort((a, b) => a.relativePath.compareTo(b.relativePath));
    return digests;
  }

  Future<Map<String, dynamic>> handleIncomingRequest(
    Directory vaultRoot,
    Map<String, dynamic> payload,
  ) async {
    final phase = (payload['phase'] as String? ?? '').trim();
    final peerSuffix = sanitizeDeviceSuffix(
      payload['deviceSuffix'] as String? ?? 'peer',
    );
    switch (phase) {
      case 'manifest':
        final rawFiles = payload['files'] as List<dynamic>? ?? const [];
        final peerFiles = <String, MdFileDigest>{};
        for (final item in rawFiles) {
          if (item is! Map) continue;
          final d = MdFileDigest.fromJson(Map<String, dynamic>.from(item));
          if (!isSafeRelativeMdPath(d.relativePath)) {
            if (d.relativePath.toLowerCase().contains('ultron-vault')) {
              throw const BridgeRpcException(
                'vault_isolation_violation',
                'Syncing plugins/ultron-vault is strictly forbidden.',
              );
            }
            throw BridgeRpcException(
              'invalid_payload',
              'Unsafe markdown path: ${d.relativePath}',
            );
          }
          if (!_shaRegex.hasMatch(d.sha256Hex)) {
            throw const BridgeRpcException('invalid_payload', 'Invalid SHA-256');
          }
          peerFiles[d.relativePath] = d;
        }
        final localManifest = await buildManifest(vaultRoot);
        final localByPath = <String, MdFileDigest>{
          for (final d in localManifest) d.relativePath: d,
        };
        final missingOnPeer = <String>[];
        final divergentPaths = <String>[];
        for (final local in localManifest) {
          final peer = peerFiles[local.relativePath];
          if (peer == null) {
            missingOnPeer.add(local.relativePath);
          } else if (peer.sha256Hex != local.sha256Hex) {
            divergentPaths.add(local.relativePath);
          }
        }
        for (final peer in peerFiles.values) {
          if (!localByPath.containsKey(peer.relativePath) &&
              !divergentPaths.contains(peer.relativePath)) {
            divergentPaths.add(peer.relativePath);
          }
        }
        missingOnPeer.sort();
        divergentPaths.sort();
        return <String, dynamic>{
          'phase': 'manifest',
          'missingOnPeer': missingOnPeer,
          'divergentPaths': divergentPaths,
        };

      case 'fetch':
        final requested = (payload['requestedPaths'] as List<dynamic>? ?? const [])
            .map((e) => e.toString().trim())
            .take(BridgeProtocolConstants.maxMdBatchFiles)
            .toList(growable: false);
        final deltas = <Map<String, dynamic>>[];
        for (final rel in requested) {
          if (!isSafeRelativeMdPath(rel)) {
            throw BridgeRpcException(
              rel.toLowerCase().contains('ultron-vault')
                  ? 'vault_isolation_violation'
                  : 'invalid_payload',
              'Invalid requested path: $rel',
            );
          }
          final file = File(p.join(vaultRoot.path, rel));
          if (!await file.exists()) continue;
          final content = await file.readAsString();
          if (utf8.encode(content).length >
              BridgeProtocolConstants.maxMdNoteBytes) {
            continue;
          }
          final stat = await file.stat();
          deltas.add(
            MdFileDelta(
              relativePath: rel,
              sha256Hex: sha256OfString(content),
              modifiedAtMs: stat.modified.millisecondsSinceEpoch,
              contentUtf8: content,
            ).toJson(),
          );
        }
        return <String, dynamic>{
          'phase': 'fetch',
          'deltas': deltas,
        };

      case 'push':
        final rawDeltas = (payload['deltas'] as List<dynamic>? ?? const [])
            .take(BridgeProtocolConstants.maxMdBatchFiles);
        final conflicts = <Map<String, dynamic>>[];
        final nowMs = _now().millisecondsSinceEpoch;
        for (final item in rawDeltas) {
          if (item is! Map) continue;
          final delta = MdFileDelta.fromJson(Map<String, dynamic>.from(item));
          if (!isSafeRelativeMdPath(delta.relativePath)) {
            throw BridgeRpcException(
              delta.relativePath.toLowerCase().contains('ultron-vault')
                  ? 'vault_isolation_violation'
                  : 'invalid_payload',
              'Invalid delta path: ${delta.relativePath}',
            );
          }
          if (utf8.encode(delta.contentUtf8).length >
              BridgeProtocolConstants.maxMdNoteBytes) {
            throw const BridgeRpcException(
              'invalid_payload',
              'Markdown note exceeds 512 KiB limit.',
            );
          }
          final computedSha = sha256OfString(delta.contentUtf8);
          if (computedSha != delta.sha256Hex) {
            throw const BridgeRpcException(
              'invalid_payload',
              'Delta SHA-256 mismatch.',
            );
          }
          final targetFile = File(p.join(vaultRoot.path, delta.relativePath));
          if (!await targetFile.exists()) {
            await targetFile.parent.create(recursive: true);
            await targetFile.writeAsString(delta.contentUtf8);
            continue;
          }
          final existingContent = await targetFile.readAsString();
          final localSha = sha256OfString(existingContent);
          if (localSha == delta.sha256Hex) {
            continue; // Already identical
          }
          final canFastForward = delta.baseSha256Hex != null &&
              delta.baseSha256Hex == localSha;
          if (canFastForward) {
            await targetFile.writeAsString(delta.contentUtf8);
          } else {
            // Conflict rule: keep_both_with_device_suffix
            final suffix = _suffixRegex.hasMatch(peerSuffix)
                ? peerSuffix
                : sanitizeDeviceSuffix(peerSuffix);
            final conflictRel = buildConflictRelativePath(
              originalRelativePath: delta.relativePath,
              deviceSuffix: suffix,
              timestampMs: nowMs,
            );
            final conflictFile = File(p.join(vaultRoot.path, conflictRel));
            await conflictFile.parent.create(recursive: true);
            await conflictFile.writeAsString(delta.contentUtf8);
            conflicts.add(
              MdConflictResolution(
                originalPath: delta.relativePath,
                preservedConflictPath: conflictRel,
              ).toJson(),
            );
          }
        }
        return <String, dynamic>{
          'phase': 'push',
          'conflictsResolved': conflicts,
        };

      case 'ack':
        return const <String, dynamic>{'phase': 'ack'};

      default:
        throw BridgeRpcException(
          'invalid_payload',
          'Unsupported md_delta_sync phase: $phase',
        );
    }
  }
}

typedef WebSocketConnector = Future<WebSocket> Function(
  Uri uri,
  Map<String, dynamic> headers,
  Duration timeout,
);

/// WebSocket RPC client for LAN (400ms priority) -> Tailscale MagicDNS/CGNAT
/// (`/ws/mobile/bridge`), conforming 100% to `docs/bridge_protocol.json`.
class BridgeWsClient {
  BridgeWsClient({
    required this.pairingService,
    WebSocketConnector? connector,
    DateTime Function()? now,
    String Function()? nonceGenerator,
    String Function()? idGenerator,
    this.lanConnectTimeout = BridgeProtocolConstants.lanConnectTimeout,
    this.tailscaleConnectTimeout =
        BridgeProtocolConstants.tailscaleConnectTimeout,
    this.heartbeatInterval = BridgeProtocolConstants.heartbeatInterval,
    this.heartbeatTimeout = BridgeProtocolConstants.heartbeatTimeout,
    this.onUnlocksSync,
    this.onRemoteAction,
    this.onIslandPush,
    this.onTelemetrySampleRequested,
    this.obsidianVaultRootProvider,
    this.localDeviceSuffix = 'mobile',
  })  : _connector = connector ?? _defaultWebSocketConnector,
        _now = now ?? DateTime.now,
        _nonceGenerator = nonceGenerator ?? DesktopPairingService.generateNonce,
        _idGenerator = idGenerator ?? _defaultIdGenerator,
        _mdSync = MdDeltaSyncEngine(now: now);

  final DesktopPairingService pairingService;
  final WebSocketConnector _connector;
  final DateTime Function() _now;
  final String Function() _nonceGenerator;
  final String Function() _idGenerator;
  final Duration lanConnectTimeout;
  final Duration tailscaleConnectTimeout;
  final Duration heartbeatInterval;
  final Duration heartbeatTimeout;

  final Future<SynthesisUnlocksState> Function(SynthesisUnlocksState remote)?
      onUnlocksSync;
  final Future<Map<String, dynamic>> Function(
    String commandId,
    String command,
    Map<String, dynamic> args,
  )? onRemoteAction;
  final Future<Map<String, dynamic>> Function(Map<String, dynamic> payload)?
      onIslandPush;
  final Future<Map<String, dynamic>> Function(String subscriptionId)?
      onTelemetrySampleRequested;
  final Future<Directory> Function()? obsidianVaultRootProvider;
  final String localDeviceSuffix;

  final MdDeltaSyncEngine _mdSync;
  final Map<String, Completer<Map<String, dynamic>>> _pendingRequests =
      <String, Completer<Map<String, dynamic>>>{};
  final LinkedHashMap<String, int> _seenNonces = LinkedHashMap<String, int>();

  WebSocket? _socket;
  StreamSubscription<dynamic>? _socketSub;
  DesktopPairingConfig? _activeConfig;
  Uri? _activeEndpointUri;
  Timer? _heartbeatTimer;
  Timer? _telemetryTimer;
  String? _activeTelemetrySubId;
  DateTime? _lastPeerActivityAt;
  bool _telemetrySubscribed = false;

  bool get isConnected => _socket != null;
  Uri? get activeEndpointUri => _activeEndpointUri;
  bool get isTelemetrySubscribed => _telemetrySubscribed;
  String? get activeTelemetrySubscriptionId => _activeTelemetrySubId;

  static Future<WebSocket> _defaultWebSocketConnector(
    Uri uri,
    Map<String, dynamic> headers,
    Duration timeout,
  ) async {
    final client = HttpClient()..connectionTimeout = timeout;
    return WebSocket.connect(
      uri.toString(),
      headers: headers,
      customClient: client,
    ).timeout(timeout);
  }

  static String _defaultIdGenerator() {
    final rng = Random.secure();
    final buf = StringBuffer('mob_');
    for (var i = 0; i < 12; i++) {
      buf.write(rng.nextInt(16).toRadixString(16));
    }
    return buf.toString();
  }

  /// Deterministic canonical JSON (sorted keys recursively, compact separators).
  static String canonicalJson(Object? value) {
    Object? normalize(Object? v) {
      if (v is Map) {
        final keys = v.keys.map((k) => k.toString()).toList()..sort();
        return <String, Object?>{
          for (final k in keys) k: normalize(v[k]),
        };
      }
      if (v is List) {
        return v.map(normalize).toList(growable: false);
      }
      return v;
    }

    return jsonEncode(normalize(value));
  }

  static String signEnvelope({
    required String timestamp,
    required String nonce,
    required Map<String, dynamic> payload,
    required String sharedSecret,
  }) {
    final digest = DesktopPairingService.computeSignature(
      timestamp: timestamp,
      nonce: nonce,
      body: canonicalJson(payload),
      sharedSecret: sharedSecret,
    ).toLowerCase();
    return 'sha256=$digest';
  }

  static bool _constantTimeEquals(String a, String b) {
    if (a.length != b.length) return false;
    var diff = 0;
    for (var i = 0; i < a.length; i++) {
      diff |= a.codeUnitAt(i) ^ b.codeUnitAt(i);
    }
    return diff == 0;
  }

  /// Connects using LAN priority (`400ms` timeout) -> Tailscale fallback (`*.ts.net` / `100.64.0.0/10`).
  Future<Uri?> connect({DesktopPairingConfig? configOverride}) async {
    final cfg = configOverride ?? await pairingService.loadPairing();
    if (cfg == null) return null;
    if (!DesktopPairingService.isValidEndpoint(
      cfg.baseUrl,
      allowNonPrivateHost: cfg.allowNonPrivateHost,
    )) {
      return null;
    }
    await disconnect();

    final candidates = cfg.endpointCandidates;
    for (final rawHttpBase in candidates) {
      final wsUri = DesktopPairingService.toWebSocketUri(
        rawHttpBase,
        path: BridgeProtocolConstants.wsPath,
      );
      final isTs = DesktopPairingService.isTailscaleHost(wsUri.host);
      final timeout = isTs ? tailscaleConnectTimeout : lanConnectTimeout;

      final ts = _now().millisecondsSinceEpoch.toString();
      final nonce = _nonceGenerator();
      final handshakePayload = <String, dynamic>{
        'path': BridgeProtocolConstants.wsPath,
      };
      final sig = signEnvelope(
        timestamp: ts,
        nonce: nonce,
        payload: handshakePayload,
        sharedSecret: cfg.sharedSecret,
      );
      final headers = <String, dynamic>{
        'X-Ultron-Device': cfg.deviceId,
        'X-Ultron-Timestamp': ts,
        'X-Ultron-Nonce': nonce,
        'X-Ultron-Signature': sig,
      };

      try {
        final ws = await _connector(wsUri, headers, timeout);
        _socket = ws;
        _activeConfig = cfg;
        _activeEndpointUri = wsUri;
        _lastPeerActivityAt = _now();
        _socketSub = ws.listen(
          (data) {
            if (data is String) {
              unawaited(handleIncomingText(data));
            }
          },
          onDone: _handleDisconnect,
          onError: (_) => _handleDisconnect(),
          cancelOnError: true,
        );
        _startHeartbeat();
        return wsUri;
      } catch (_) {
        // LAN timed out at 400ms or refused -> proceed to Tailscale candidate
      }
    }
    return null;
  }

  void _startHeartbeat() {
    _heartbeatTimer?.cancel();
    _heartbeatTimer = Timer.periodic(heartbeatInterval, (_) {
      final last = _lastPeerActivityAt;
      if (last != null && _now().difference(last) > heartbeatTimeout) {
        // 15s heartbeat timeout -> auto-unsubscribe telemetry and disconnect
        _stopTelemetry();
        unawaited(disconnect());
        return;
      }
      if (_socket != null) {
        unawaited(_sendEnvelope(
          type: 'event',
          id: _idGenerator(),
          method: 'ping',
          payload: <String, dynamic>{
            'ts': _now().millisecondsSinceEpoch,
          },
        ).catchError((_) {}));
      }
    });
  }

  void _handleDisconnect() {
    _stopTelemetry();
    _heartbeatTimer?.cancel();
    _heartbeatTimer = null;
    _socketSub = null;
    _socket = null;
    _activeEndpointUri = null;
    for (final completer in _pendingRequests.values) {
      if (!completer.isCompleted) {
        completer.completeError(
          const BridgeRpcException('ws_disconnected', 'WebSocket disconnected'),
        );
      }
    }
    _pendingRequests.clear();
  }

  Future<void> disconnect() async {
    _stopTelemetry();
    _heartbeatTimer?.cancel();
    _heartbeatTimer = null;
    final sub = _socketSub;
    _socketSub = null;
    await sub?.cancel();
    final ws = _socket;
    _socket = null;
    _activeEndpointUri = null;
    try {
      await ws?.close();
    } catch (_) {}
    for (final completer in _pendingRequests.values) {
      if (!completer.isCompleted) {
        completer.completeError(
          const BridgeRpcException('ws_disconnected', 'WebSocket closed'),
        );
      }
    }
    _pendingRequests.clear();
  }

  void _stopTelemetry() {
    _telemetryTimer?.cancel();
    _telemetryTimer = null;
    _telemetrySubscribed = false;
    _activeTelemetrySubId = null;
  }

  Map<String, dynamic> buildEnvelope({
    required String type,
    required String id,
    required String method,
    required Map<String, dynamic> payload,
    required DesktopPairingConfig config,
    bool? ok,
    Map<String, String>? error,
  }) {
    final ts = _now().millisecondsSinceEpoch.toString();
    final nonce = _nonceGenerator();
    final sig = signEnvelope(
      timestamp: ts,
      nonce: nonce,
      payload: payload,
      sharedSecret: config.sharedSecret,
    );
    return <String, dynamic>{
      'protocol': BridgeProtocolConstants.protocolVersion,
      'type': type,
      'id': id,
      'method': method,
      'device_id': config.deviceId,
      'timestamp': ts,
      'nonce': nonce,
      'signature': sig,
      if (ok != null) 'ok': ok,
      'payload': payload,
      if (error != null) 'error': error,
    };
  }

  Future<void> _sendEnvelope({
    required String type,
    required String id,
    required String method,
    required Map<String, dynamic> payload,
    bool? ok,
    Map<String, String>? error,
  }) async {
    final ws = _socket;
    final cfg = _activeConfig;
    if (ws == null || cfg == null) {
      throw const BridgeRpcException('ws_disconnected', 'Not connected');
    }
    final env = buildEnvelope(
      type: type,
      id: id,
      method: method,
      payload: payload,
      config: cfg,
      ok: ok,
      error: error,
    );
    final encoded = jsonEncode(env);
    if (utf8.encode(encoded).length > BridgeProtocolConstants.maxPayloadBytes) {
      throw const BridgeRpcException(
        'invalid_payload',
        'Envelope exceeds maxPayloadBytes (256 KiB).',
      );
    }
    ws.add(encoded);
  }

  Future<Map<String, dynamic>> sendRequest(
    String method,
    Map<String, dynamic> payload, {
    Duration timeout = const Duration(seconds: 8),
  }) async {
    final id = _idGenerator();
    final completer = Completer<Map<String, dynamic>>();
    _pendingRequests[id] = completer;
    try {
      await _sendEnvelope(
        type: 'request',
        id: id,
        method: method,
        payload: payload,
      );
      return await completer.future.timeout(timeout);
    } finally {
      _pendingRequests.remove(id);
    }
  }

  /// Sends `unlocks_sync` and OR-merges Desktop's state locally.
  Future<SynthesisUnlocksState> syncUnlocks(
    SynthesisUnlocksState localState, {
    String reason = 'manual',
  }) async {
    final resp = await sendRequest('unlocks_sync', <String, dynamic>{
      'state': localState.toJson(),
      'reason': reason,
    });
    final remoteState = resp['state'];
    if (remoteState is Map) {
      return localState.mergeWithRemote(Map<String, dynamic>.from(remoteState));
    }
    return localState;
  }

  /// Sends `desktop_remote_action` over WS or falls back to HTTP `/api/mobile/command`.
  Future<Map<String, dynamic>> sendDesktopRemoteAction({
    required String command,
    Map<String, dynamic> args = const <String, dynamic>{},
    required Future<bool> Function(String command, Map<String, dynamic> args)
        confirmAction,
    bool requiresLocalConfirmation = false,
  }) async {
    final cmdId = _idGenerator();
    if (_socket != null && _activeConfig != null) {
      return sendRequest('desktop_remote_action', <String, dynamic>{
        'command_id': cmdId,
        'command': command,
        'args': args,
        'requiresLocalConfirmation': requiresLocalConfirmation,
      });
    }
    final res = await pairingService.sendCommand(
      command: command,
      args: args,
      confirm: (_) => confirmAction(command, args),
    );
    return <String, dynamic>{
      'command_id': cmdId,
      'command': command,
      'ok': res.sent,
      'status': res.deniedByUser
          ? 'cancelled'
          : (res.sent ? 'executed' : 'failed'),
      'message': res.responseBody ?? res.error ?? '',
    };
  }

  bool verifyIncomingEnvelope(
    Map<String, dynamic> env,
    DesktopPairingConfig config,
  ) {
    if (env['protocol'] != BridgeProtocolConstants.protocolVersion) {
      return false;
    }
    final deviceId = (env['device_id'] as String? ?? '').trim();
    if (deviceId != config.deviceId) return false;
    final tsStr = (env['timestamp']?.toString() ?? '').trim();
    final tsMs = int.tryParse(tsStr);
    if (tsMs == null) return false;
    final nowMs = _now().millisecondsSinceEpoch;
    if ((nowMs - tsMs).abs() > BridgeProtocolConstants.maxClockSkewMs) {
      return false;
    }
    final nonce = (env['nonce'] as String? ?? '').trim();
    if (!RegExp(r'^[0-9a-fA-F]{32}$').hasMatch(nonce)) return false;

    // Prune expired anti-replay nonces (> 120s)
    final cutoffMs =
        nowMs - BridgeProtocolConstants.antiReplayWindow.inMilliseconds;
    _seenNonces.removeWhere((_, seenAt) => seenAt < cutoffMs);
    if (_seenNonces.containsKey(nonce)) return false;

    final sig = (env['signature'] as String? ?? '').trim().toLowerCase();
    if (!RegExp(r'^sha256=[0-9a-f]{64}$').hasMatch(sig)) return false;
    final rawPayload = env['payload'];
    final payload = rawPayload is Map
        ? Map<String, dynamic>.from(rawPayload)
        : const <String, dynamic>{};

    final expectedCanonical = signEnvelope(
      timestamp: tsStr,
      nonce: nonce,
      payload: payload,
      sharedSecret: config.sharedSecret,
    );
    final rawEncodedSig = 'sha256=${DesktopPairingService.computeSignature(
      timestamp: tsStr,
      nonce: nonce,
      body: jsonEncode(payload),
      sharedSecret: config.sharedSecret,
    ).toLowerCase()}';

    final ok = _constantTimeEquals(sig, expectedCanonical) ||
        _constantTimeEquals(sig, rawEncodedSig);
    if (!ok) return false;

    _seenNonces[nonce] = nowMs;
    return true;
  }

  /// Processes an incoming WS frame (exposed for unit tests and live sockets).
  Future<Map<String, dynamic>?> handleIncomingText(
    String rawJson, {
    DesktopPairingConfig? configOverride,
  }) async {
    final cfg = configOverride ?? _activeConfig;
    if (cfg == null) return null;
    _lastPeerActivityAt = _now();

    final Map<String, dynamic> env;
    try {
      final decoded = jsonDecode(rawJson);
      if (decoded is! Map) return null;
      env = Map<String, dynamic>.from(decoded);
    } catch (_) {
      return null;
    }

    if (!verifyIncomingEnvelope(env, cfg)) {
      return null;
    }

    final type = (env['type'] as String? ?? '').trim();
    final id = (env['id'] as String? ?? '').trim();
    final method = (env['method'] as String? ?? '').trim();
    final payload = env['payload'] is Map
        ? Map<String, dynamic>.from(env['payload'] as Map)
        : <String, dynamic>{};

    if (type == 'response' || type == 'error') {
      final pending = _pendingRequests.remove(id);
      if (pending != null && !pending.isCompleted) {
        if (type == 'error' || env['ok'] == false) {
          final errMap = env['error'] is Map
              ? Map<String, dynamic>.from(env['error'] as Map)
              : const <String, dynamic>{};
          pending.completeError(
            BridgeRpcException(
              errMap['code']?.toString() ?? 'internal_error',
              errMap['message']?.toString() ?? 'RPC error',
            ),
          );
        } else {
          pending.complete(payload);
        }
      }
      return null;
    }

    if (method == 'ping') {
      return null;
    }

    try {
      final responsePayload = await _dispatchMethod(method, payload);
      final respEnv = buildEnvelope(
        type: 'response',
        id: id,
        method: method,
        payload: responsePayload,
        config: cfg,
        ok: true,
      );
      if (_socket != null) {
        _socket!.add(jsonEncode(respEnv));
      }
      return respEnv;
    } on BridgeRpcException catch (e) {
      final errEnv = buildEnvelope(
        type: 'error',
        id: id,
        method: method,
        payload: const <String, dynamic>{},
        config: cfg,
        ok: false,
        error: <String, String>{'code': e.code, 'message': e.message},
      );
      if (_socket != null) {
        _socket!.add(jsonEncode(errEnv));
      }
      return errEnv;
    } catch (e) {
      final errEnv = buildEnvelope(
        type: 'error',
        id: id,
        method: method,
        payload: const <String, dynamic>{},
        config: cfg,
        ok: false,
        error: <String, String>{
          'code': 'internal_error',
          'message': redactError(e.toString(), cfg.sharedSecret),
        },
      );
      if (_socket != null) {
        _socket!.add(jsonEncode(errEnv));
      }
      return errEnv;
    }
  }

  static String redactError(String msg, String secret) {
    final s = secret.trim();
    return s.isEmpty ? msg : msg.replaceAll(s, '[redacted]');
  }

  Future<Map<String, dynamic>> _dispatchMethod(
    String method,
    Map<String, dynamic> payload,
  ) async {
    switch (method) {
      case 'unlocks_sync':
        final rawState = payload['state'];
        if (rawState is! Map) {
          throw const BridgeRpcException('invalid_payload', 'Missing state');
        }
        final remote = SynthesisUnlocksState.fromJson(
          Map<String, dynamic>.from(rawState),
        );
        final merged = onUnlocksSync != null
            ? await onUnlocksSync!(remote)
            : remote;
        final newlyUnlocked = <String>[
          if (merged.jarvisUnlocked && !remote.jarvisUnlocked) 'jarvis',
          if (merged.visaoUnlocked && !remote.visaoUnlocked) 'visao',
        ];
        return <String, dynamic>{
          'state': merged.toJson(),
          'newly_unlocked': newlyUnlocked,
        };

      case 'telemetry_subscribe':
        final action = (payload['action'] as String? ?? '').trim();
        final subId =
            (payload['subscriptionId'] as String? ?? 'sub_default').trim();
        final intervalMs =
            ((payload['intervalMs'] as num?)?.toInt() ?? 1000).clamp(1000, 5000);
        if (action == 'subscribe') {
          _telemetryTimer?.cancel();
          _telemetrySubscribed = true;
          _activeTelemetrySubId = subId;
          _telemetryTimer = Timer.periodic(
            Duration(milliseconds: intervalMs),
            (_) => unawaited(_emitTelemetrySample(subId)),
          );
          return <String, dynamic>{
            'subscribed': true,
            'subscriptionId': subId,
            'intervalMs': intervalMs,
          };
        }
        if (action == 'unsubscribe') {
          _stopTelemetry();
          return <String, dynamic>{
            'subscribed': false,
            'subscriptionId': subId,
            'intervalMs': intervalMs,
          };
        }
        throw BridgeRpcException(
          'invalid_payload',
          'Unknown telemetry action: $action',
        );

      case 'md_delta_sync':
        final provider = obsidianVaultRootProvider;
        if (provider == null) {
          throw const BridgeRpcException(
            'internal_error',
            'Obsidian vault provider not configured.',
          );
        }
        final vaultRoot = await provider();
        return _mdSync.handleIncomingRequest(vaultRoot, payload);

      case 'desktop_remote_action':
        final cmdId = (payload['command_id'] as String? ?? '').trim();
        final cmd = (payload['command'] as String? ?? '').trim().toUpperCase();
        final args = payload['args'] is Map
            ? Map<String, dynamic>.from(payload['args'] as Map)
            : const <String, dynamic>{};
        if (cmdId.isEmpty || cmd.isEmpty) {
          throw const BridgeRpcException(
            'invalid_payload',
            'Missing command_id or command.',
          );
        }
        if (onRemoteAction == null) {
          return <String, dynamic>{
            'command_id': cmdId,
            'command': cmd,
            'ok': false,
            'status': 'unsupported',
            'message': 'Remote action handler not configured.',
          };
        }
        return onRemoteAction!(cmdId, cmd, args);

      case 'mobile_island_push':
        if (onIslandPush == null) {
          return const <String, dynamic>{
            'delivered': false,
            'suppressedByDiscreetMode': false,
          };
        }
        return onIslandPush!(payload);

      default:
        throw BridgeRpcException('invalid_payload', 'Unknown method: $method');
    }
  }

  Future<void> _emitTelemetrySample(String subscriptionId) async {
    if (!_telemetrySubscribed || _socket == null) {
      _stopTelemetry();
      return;
    }
    final provider = onTelemetrySampleRequested;
    if (provider == null) return;
    try {
      final sample = await provider(subscriptionId);
      if (!_telemetrySubscribed || _socket == null) return;
      await _sendEnvelope(
        type: 'event',
        id: _idGenerator(),
        method: 'telemetry_sample',
        payload: sample,
      );
    } catch (_) {}
  }
}
