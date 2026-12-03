import 'dart:convert';
import 'package:flutter/material.dart';

/// Canonical Obsidian palette + strict 3-Core accent tokens (Contract 1 & 4).
class VaultThemeTokens {
  const VaultThemeTokens._();

  static const Color bgPrimary = Color(0xFF07090D);
  static const Color bgSecondary = Color(0xFF080A0F);
  static const Color surfaceSteel = Color(0xFF252A30);
  static const Color borderSteel = Color(0x1FBFC7CE); // 12% alpha #BFC7CE
  static const Color borderSteelStrong = Color(0x26BFC7CE); // 15% alpha #BFC7CE
  static const Color textPrimary = Color(0xFFF2F5F8);
  static const Color textMuted = Color(0xFF9AA4AF);

  static const String ultronPrimaryHex = '#D92332';
  static const String jarvisPrimaryHex = '#3E8FBF';
  static const String visaoPrimaryHex = '#F5A623';

  static VaultCorePalette paletteForHex(String rawHex) {
    final normalized = rawHex.trim().toUpperCase();
    switch (normalized) {
      case jarvisPrimaryHex:
        return const VaultCorePalette(
          coreId: 'jarvis',
          primaryHex: jarvisPrimaryHex,
          primary: Color(0xFF3E8FBF),
          glow: Color(0xFF6EC4F7),
          dark: Color(0xFF0D202C),
          border: Color(0xFF1E4B66),
        );
      case visaoPrimaryHex:
        return const VaultCorePalette(
          coreId: 'visao',
          primaryHex: visaoPrimaryHex,
          primary: Color(0xFFF5A623),
          glow: Color(0xFFFFD466),
          dark: Color(0xFF2E1E06),
          border: Color(0xFF61400E),
        );
      case ultronPrimaryHex:
      default:
        return const VaultCorePalette(
          coreId: 'ultron',
          primaryHex: ultronPrimaryHex,
          primary: Color(0xFFD92332),
          glow: Color(0xFFFF4A57),
          dark: Color(0xFF280B10),
          border: Color(0xFF4D161F),
        );
    }
  }
}

class VaultCorePalette {
  const VaultCorePalette({
    required this.coreId,
    required this.primaryHex,
    required this.primary,
    required this.glow,
    required this.dark,
    required this.border,
  });

  final String coreId;
  final String primaryHex;
  final Color primary;
  final Color glow;
  final Color dark;
  final Color border;
}

class VaultLaunchConfig {
  const VaultLaunchConfig({
    required this.launchedFromCore,
    required this.intentTrusted,
    required this.primaryHex,
    required this.sfxBank,
    required this.discreetMode,
  });

  factory VaultLaunchConfig.defaults() => const VaultLaunchConfig(
        launchedFromCore: false,
        intentTrusted: true,
        primaryHex: VaultThemeTokens.ultronPrimaryHex,
        sfxBank: 'ultron_crimson_pulse',
        discreetMode: false,
      );

  factory VaultLaunchConfig.fromMap(Map<Object?, Object?> map) {
    final rawHex = (map['primaryHex'] as String? ?? VaultThemeTokens.ultronPrimaryHex)
        .trim()
        .toUpperCase();
    const allowedHex = <String>{
      VaultThemeTokens.ultronPrimaryHex,
      VaultThemeTokens.jarvisPrimaryHex,
      VaultThemeTokens.visaoPrimaryHex,
    };
    final rawBank = (map['sfxBank'] as String? ?? 'ultron_crimson_pulse')
        .trim()
        .toLowerCase();
    const allowedBanks = <String>{
      'ultron_crimson_pulse',
      'jarvis_cobalt_chime',
      'visao_mind_harmonic',
    };

    return VaultLaunchConfig(
      launchedFromCore: map['launchedFromCore'] == true,
      intentTrusted: map['intentTrusted'] != false,
      primaryHex: allowedHex.contains(rawHex) ? rawHex : VaultThemeTokens.ultronPrimaryHex,
      sfxBank: allowedBanks.contains(rawBank) ? rawBank : 'ultron_crimson_pulse',
      discreetMode: map['discreetMode'] == true,
    );
  }

  final bool launchedFromCore;
  final bool intentTrusted;
  final String primaryHex;
  final String sfxBank;
  final bool discreetMode;

  VaultCorePalette get palette => VaultThemeTokens.paletteForHex(primaryHex);
}

class VaultBootState {
  const VaultBootState({
    required this.pinConfigured,
    required this.duressConfigured,
    required this.biometricEnabled,
    required this.camouflageEnabled,
    required this.camouflageCode,
  });

  factory VaultBootState.initial() => const VaultBootState(
        pinConfigured: false,
        duressConfigured: false,
        biometricEnabled: false,
        camouflageEnabled: false,
        camouflageCode: '133700',
      );

  factory VaultBootState.fromMap(Map<Object?, Object?> map) => VaultBootState(
        pinConfigured: map['pinConfigured'] == true,
        duressConfigured: map['duressConfigured'] == true,
        biometricEnabled: map['biometricEnabled'] == true,
        camouflageEnabled: map['camouflageEnabled'] == true,
        camouflageCode: (map['camouflageCode'] as String?)?.trim().isNotEmpty == true
            ? (map['camouflageCode'] as String).trim()
            : '133700',
      );

  final bool pinConfigured;
  final bool duressConfigured;
  final bool biometricEnabled;
  final bool camouflageEnabled;
  final String camouflageCode;
}

enum VaultCompartment {
  locked,
  primary,
  duress,
}

enum VaultSessionPhase {
  loading,
  camouflage,
  setup,
  locked,
  unlocked,
}

enum VaultSfxEvent {
  vaultUnlock('vaultUnlock'),
  vaultLock('vaultLock'),
  clipboardSecureCopy('clipboardSecureCopy');

  const VaultSfxEvent(this.id);
  final String id;
}

class ChecklistItem {
  const ChecklistItem({
    required this.id,
    required this.text,
    required this.done,
  });

  factory ChecklistItem.fromMap(Map<String, dynamic> map) => ChecklistItem(
        id: map['id']?.toString() ?? '',
        text: map['text']?.toString() ?? '',
        done: map['done'] == true,
      );

  final String id;
  final String text;
  final bool done;

  ChecklistItem copyWith({String? id, String? text, bool? done}) => ChecklistItem(
        id: id ?? this.id,
        text: text ?? this.text,
        done: done ?? this.done,
      );

  Map<String, dynamic> toMap() => <String, dynamic>{
        'id': id,
        'text': text,
        'done': done,
      };
}

class DossierEntry {
  const DossierEntry({
    required this.id,
    required this.title,
    required this.body,
    required this.checklist,
    required this.attachmentIds,
    required this.updatedAtMs,
    this.spaceId,
  });

  factory DossierEntry.fromMap(Map<Object?, Object?> map) {
    final checklistRaw = map['checklistJson'] as String? ?? '[]';
    final attachRaw = map['attachmentIdsJson'] as String? ?? '[]';
    final decodedChecklist = (jsonDecode(checklistRaw) as List<dynamic>)
        .whereType<Map<String, dynamic>>()
        .map(ChecklistItem.fromMap)
        .toList();
    final decodedAttachments = (jsonDecode(attachRaw) as List<dynamic>)
        .map((e) => e.toString())
        .toList();

    return DossierEntry(
      id: map['id']?.toString() ?? '',
      title: map['title']?.toString() ?? '',
      body: map['body']?.toString() ?? '',
      checklist: decodedChecklist,
      attachmentIds: decodedAttachments,
      spaceId: map['spaceId']?.toString(),
      updatedAtMs: (map['updatedAt'] as num?)?.toInt() ?? 0,
    );
  }

  final String id;
  final String title;
  final String body;
  final List<ChecklistItem> checklist;
  final List<String> attachmentIds;
  final String? spaceId;
  final int updatedAtMs;

  String get checklistJson =>
      jsonEncode(checklist.map((item) => item.toMap()).toList());

  String get attachmentIdsJson => jsonEncode(attachmentIds);
}

class CredentialEntry {
  const CredentialEntry({
    required this.id,
    required this.label,
    required this.service,
    required this.username,
    required this.secret,
    required this.notes,
    required this.updatedAtMs,
    this.spaceId,
  });

  factory CredentialEntry.fromMap(Map<Object?, Object?> map) => CredentialEntry(
        id: map['id']?.toString() ?? '',
        label: map['label']?.toString() ?? '',
        service: map['service']?.toString() ?? '',
        username: map['username']?.toString() ?? '',
        secret: map['secret']?.toString() ?? '',
        notes: map['notes']?.toString() ?? '',
        spaceId: map['spaceId']?.toString(),
        updatedAtMs: (map['updatedAt'] as num?)?.toInt() ?? 0,
      );

  final String id;
  final String label;
  final String service;
  final String username;
  final String secret;
  final String notes;
  final String? spaceId;
  final int updatedAtMs;
}

class DocumentEntry {
  const DocumentEntry({
    required this.id,
    required this.title,
    required this.mimeType,
    required this.fileName,
    required this.sizeBytes,
    required this.pageCount,
    required this.createdAtMs,
    this.spaceId,
  });

  factory DocumentEntry.fromMap(Map<Object?, Object?> map) => DocumentEntry(
        id: map['id']?.toString() ?? '',
        title: map['title']?.toString() ?? '',
        mimeType: map['mimeType']?.toString() ?? 'application/octet-stream',
        fileName: map['fileName']?.toString() ?? '',
        sizeBytes: (map['sizeBytes'] as num?)?.toInt() ?? 0,
        pageCount: (map['pageCount'] as num?)?.toInt() ?? 1,
        spaceId: map['spaceId']?.toString(),
        createdAtMs: (map['createdAt'] as num?)?.toInt() ?? 0,
      );

  final String id;
  final String title;
  final String mimeType;
  final String fileName;
  final int sizeBytes;
  final int pageCount;
  final String? spaceId;
  final int createdAtMs;

  bool get isPdf => mimeType.toLowerCase().contains('pdf');
}

enum MonogramShape {
  hexagon('hexagon', 'Hexágono'),
  diamond('diamond', 'Losango'),
  octagon('octagon', 'Octógono'),
  triangle('triangle', 'Triângulo'),
  crosshair('crosshair', 'Mira');

  const MonogramShape(this.id, this.label);
  final String id;
  final String label;

  static MonogramShape fromId(String? raw) {
    return MonogramShape.values.firstWhere(
      (shape) => shape.id == raw,
      orElse: () => MonogramShape.hexagon,
    );
  }
}

class CustomSpaceEntry {
  const CustomSpaceEntry({
    required this.id,
    required this.name,
    required this.shortCode,
    required this.monogramShape,
    required this.createdAtMs,
  });

  factory CustomSpaceEntry.fromMap(Map<Object?, Object?> map) => CustomSpaceEntry(
        id: map['id']?.toString() ?? '',
        name: map['name']?.toString() ?? '',
        shortCode: map['shortCode']?.toString() ?? 'VLT',
        monogramShape: MonogramShape.fromId(map['monogramShape']?.toString()),
        createdAtMs: (map['createdAt'] as num?)?.toInt() ?? 0,
      );

  final String id;
  final String name;
  final String shortCode;
  final MonogramShape monogramShape;
  final int createdAtMs;
}
