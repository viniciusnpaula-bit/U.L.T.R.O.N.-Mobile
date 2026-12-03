/// Canonical 13 acoustic feedback events shared across Core, Desktop, and Vault (Contract 2).
enum SfxEvent {
  wakeDetected('wake_detected', 'sfx_wake_detected.wav'),
  speechEnd('speech_end', 'sfx_speech_end.wav'),
  ttsStart('tts_start', 'sfx_tts_start.wav'),
  ttsEnd('tts_end', 'sfx_tts_end.wav'),
  actionDone('action_done', 'sfx_action_done.wav'),
  modeSwitch('mode_switch', 'sfx_mode_switch.wav'),
  cardOpen('card_open', 'sfx_card_open.wav'),
  cardDismiss('card_dismiss', 'sfx_card_dismiss.wav'),
  jarvisTakeover('jarvis_takeover', 'sfx_jarvis_takeover.wav'),
  visionFusion('vision_fusion', 'sfx_vision_fusion.wav'),
  vaultUnlock('vault_unlock', 'sfx_vault_unlock.wav'),
  vaultLock('vault_lock', 'sfx_vault_lock.wav'),
  clipboardSecureCopy('clipboard_secure_copy', 'sfx_clipboard_secure_copy.wav');

  const SfxEvent(this.snakeId, this.androidRawFilename);

  /// Snake-case identifier matching Android `UltronSoundCue.id` and `docs/SWARM_CONTRACTS.md`.
  final String snakeId;

  /// Exact RIFF/WAV 24 kHz 16-bit PCM mono filename in `android/app/src/main/res/raw/`.
  final String androidRawFilename;

  static SfxEvent? tryFromId(String? raw) {
    final clean = (raw ?? '').trim();
    if (clean.isEmpty) return null;
    final lower = clean.toLowerCase();
    for (final ev in SfxEvent.values) {
      if (ev.snakeId == lower ||
          ev.name.toLowerCase() == lower ||
          ev.androidRawFilename.toLowerCase() == lower) {
        return ev;
      }
    }
    return null;
  }

  static SfxEvent fromId(String? raw) => tryFromId(raw) ?? SfxEvent.wakeDetected;
}
