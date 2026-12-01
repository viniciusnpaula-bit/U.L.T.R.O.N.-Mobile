# Crest v1.7.0 → ULTRON Dynamic Islands (`ultron-smart-island` v2.2.0) — Backlog & Architecture Mapping

> **Source Dossier:** `D:\downloads\REA-opencode\relatorio-crest-para-ultron.md` (Crest v1.7.0 `io.github.andrealo20.crest`)  
> **Target Companion APK:** `plugins/ultron-smart-island` (`com.viniciusnpaula.ultron_smart_island`, v2.2.0, `versionCode = 4`)  
> **Core Bridge:** `SmartIslandCoreBridge.kt` ↔ `UltronCoreBridgeReceiver.kt` (SHA-256 signing-cert verified)

---

## 1. Validated Mapping of the 65 `taskbar_*` Commands

Summary: **19 Ported** (overlay/gestures/UI) · **30 Replaced by native Android APIs** · **16 Desktop-Only discarded**.

### 1.1 Ported in Companion Overlay / UI (19)

| Crest Command | Android Companion Equivalent | Permission / Requirement | Status |
|---|---|---|---|
| `taskbar_apply` | `LayoutConfig` + `SmartIslandOverlayController.buildLayoutParams` | `SYSTEM_ALERT_WINDOW` / Accessibility | Implemented v2.1 |
| `taskbar_arrange` | `ToolsConfig.launcherApps` + `InstalledAppsPickerDialog` | `QUERY_ALL_PACKAGES` | Implemented v2.1 |
| `taskbar_ask` | `IslandMode.CONFIRM` + `ActionConfirmationDialog` / `ActionGate` | Core SHA-256 Broadcast | Implemented v2.1 |
| `taskbar_auto_hide` | `PrivacyConfig.hideWhenIdle` + `autoHidePackages` + `idleHideRunnable` | Accessibility `TYPE_WINDOW_STATE_CHANGED` | Implemented v2.1 |
| `taskbar_front` | `TYPE_ACCESSIBILITY_OVERLAY` / `TYPE_APPLICATION_OVERLAY` | Accessibility / `SYSTEM_ALERT_WINDOW` | Implemented v2.1 |
| `taskbar_hit_rects` | `buildLayoutParams(nonTouchable = inExcludedApp)` (`FLAG_NOT_TOUCHABLE`) | WindowManager | Implemented v2.1 |
| `taskbar_icons` | `AppIconCache` + `NotificationActivity.appIcon` + launcher icons | PackageManager | Implemented v2.1 |
| `taskbar_import_pins` | `ToolsConfig.launcherApps` + `SmartIslandConfigStore` JSON | SharedPreferences | Implemented v2.1 |
| `taskbar_input` | Inline reply `EditText` (`FLAG_NOT_TOUCH_MODAL`) + `MainActivity` search | `BIND_NOTIFICATION_LISTENER_SERVICE` | Implemented v2.1 |
| `taskbar_own_pins_keep` | `SmartIslandConfigStore` persistence across updates (`fromJson` migration) | SharedPreferences | Implemented v2.1 |
| `taskbar_panel` | `quickPanelMode` expanded controls (`quickPanelContainer`) + 4-tab `MainActivity` | Overlay | **Implemented v2.2** |
| `taskbar_preview` | `liveDragPreview` banner (`previewDragDirection`) + expanded cards | Touch / GestureDetector | Implemented v2.1 |
| `taskbar_release` | `MotionEvent.ACTION_UP` + `SpringAnimation` snap-back | `androidx.dynamicanimation` | Implemented v2.1 |
| `taskbar_reserve_reachable` | `LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES` + `DisplayCutoutDetector` + `WindowInsetsCompat` | Android P+ Cutout API | Implemented v2.1 |
| `taskbar_reveal` | `GestureDirection.TAP` / `SWIPE_DOWN` / `SmartIslandQuickTileService` | Overlay / `BIND_QUICK_SETTINGS_TILE` | **Implemented v2.2** |
| `taskbar_settings` | `MainActivity` (Permissions, Layout, Appearance, Tools tabs) | App Activity | Implemented v2.1 |
| `taskbar_slid` | `SpringAnimation` (`springX`, `springY`, `springScaleX`, `springScaleY`) | DynamicAnimation | Implemented v2.1 |
| `taskbar_slide_blocked` | `GesturesConfig.slideBlocked` + `TOGGLE_SLIDE_LOCK` (blocks drag/swipes, keeps tap/long-press) | Config / Touch handler | **Implemented v2.2** |
| `taskbar_spread` | `triggerMorphSpring(opening)` + `widthDp` / `heightDp` presets | DynamicAnimation | Implemented v2.1 |

### 1.2 Replaced by Native Android OS APIs (30)

| Crest Command | Android OS API / Mechanism | Required Permission | Fail-Closed Fallback | Status |
|---|---|---|---|---|
| `taskbar_airplane_set` | `Settings.ACTION_AIRPLANE_MODE_SETTINGS` | None (OS settings) | Opens OS Airplane settings | **Implemented v2.2** (OS Panel Fallback) |
| `taskbar_app_volume` | `AudioManager` per-stream (`STREAM_MUSIC`, `STREAM_RING`) | None (per-app is private on Android) | Stream volume SeekBar in Quick Panel | **Implemented v2.2** |
| `taskbar_bt_devices` | `BluetoothManager.adapter` + `bondedDevices` + `Settings.ACTION_BLUETOOTH_SETTINGS` | `BLUETOOTH_CONNECT` (API 31+, runtime-checked) | Shows status without crashing; opens BT settings | **Implemented v2.2** |
| `taskbar_calendar` | `CalendarContract` (Core) / Notification calendar events | `READ_CALENDAR` (if queried directly) | Notification listener captures calendar alerts | Implemented v2.1 (Notif) |
| `taskbar_disk_open` | `Intent.ACTION_OPEN_DOCUMENT` (SAF) | None | Falls back to `Settings.ACTION_INTERNAL_STORAGE_SETTINGS` | **Implemented v2.2** (OS Panel Fallback) |
| `taskbar_disk_scan` | `StatFs(Environment.getDataDirectory().path)` | None | Safe `0` / `"--"` on error | **Implemented v2.2** |
| `taskbar_disk_scan_stop` | Instant `StatFs` read (no background crawler needed) | None | N/A (synchronous snapshot) | **Implemented v2.2** |
| `taskbar_disks` | `StatFs` internal storage summary (`formatStorageSummary`) | None | Safe fallback text | **Implemented v2.2** |
| `taskbar_dnd_set` | `NotificationManager.setInterruptionFilter` | `isNotificationPolicyAccessGranted` | Opens `Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS` | **Implemented v2.2** |
| `taskbar_eject` | `StorageManager` / SAF (OS-managed on Android) | OS Storage settings | `openStorageExplorer` fallback | **OS Panel Fallback** |
| `taskbar_end_task` | `performHardStop()` (voice/AI cancel) + `clearNotification` | Core Broadcast | Cancels active AI turn / clears island card | Implemented v2.1 |
| `taskbar_hello` | `BiometricPrompt` (`IslandBiometricActivity` in Core) | `USE_BIOMETRIC` | Core `ActionGate` fail-closed | Implemented v2.1 (Core) |
| `taskbar_hotspot` | `Settings.Panel.ACTION_INTERNET_CONNECTIVITY` / Wi-Fi settings | None | Opens OS panel | **OS Panel Fallback** |
| `taskbar_hotspot_set` | OS Tethering / Connectivity panel (restricted on Android 10+) | System-privileged | Opens OS settings | **OS Panel Fallback** |
| `taskbar_jump_list` | `ToolsConfig.launcherApps` + `IslandSnapshot.recentApps` | `QUERY_ALL_PACKAGES` | Launcher tray inside expanded island | Implemented v2.1 |
| `taskbar_jump_open` | `PackageManager.getLaunchIntentForPackage` | `QUERY_ALL_PACKAGES` | Safe toast if app missing | Implemented v2.1 |
| `taskbar_night_set` | `UiModeManager` / `Configuration.UI_MODE_NIGHT_MASK` + `ACTION_NIGHT_DISPLAY_SETTINGS` | None | Reads night status; opens Night Display / Display settings | **Implemented v2.2** (OS Panel Fallback) |
| `taskbar_recent` | `SmartIslandAccessibilityService.onAccessibilityEvent` (`recentApps`) | Accessibility | Tracks up to 6 non-launcher recent packages | Implemented v2.1 |
| `taskbar_recycle` | `NotificationHistoryDb` (SQLite, 7/14/30d retention, bank-excluded) | Local SQLite | Dismissed notifications recoverable in Tools tab | Implemented v2.1 |
| `taskbar_recycle_do` | `NotificationHistoryDb.clearAll()` / `purgeOlderThanDays()` | Local SQLite | Explicit user clear button | Implemented v2.1 |
| `taskbar_toggles` | `SmartIslandQuickTileService` (`TileService`) + Quick Panel | `BIND_QUICK_SETTINGS_TILE` | Toggles Quick Panel or starts overlay/MainActivity | **Implemented v2.2** |
| `taskbar_tray` | `SmartIslandOverlayService` persistent foreground notification | `FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS` | Foreground notification fallback | Implemented v2.1 |
| `taskbar_tray_click` | `PendingIntent.getActivity(..., MainActivity)` | `FLAG_IMMUTABLE` | Opens `MainActivity` | Implemented v2.1 |
| `taskbar_tray_images` | `R.drawable.ic_smart_island_launcher` monochrome small icon | App resource | Vector icon | Implemented v2.1 |
| `taskbar_tray_on` | `SmartIslandOverlayService.start` / `stop` | `SYSTEM_ALERT_WINDOW` | Managed via service lifecycle | Implemented v2.1 |
| `taskbar_wifi_allow` | `ConnectivityManager` network capability read | `ACCESS_NETWORK_STATE` | Read-only transport check | **Implemented v2.2** |
| `taskbar_wifi_connect` | `Settings.Panel.ACTION_WIFI` (API 29+) | None | Opens OS Wi-Fi panel | **Implemented v2.2** (OS Panel Fallback) |
| `taskbar_wifi_disconnect` | `Settings.Panel.ACTION_WIFI` / `ACTION_WIFI_SETTINGS` | None | Opens OS Wi-Fi panel | **Implemented v2.2** (OS Panel Fallback) |
| `taskbar_wifi_focus` | `CrestQuickPanelHelper.openWifiPanel(context)` | None | Opens OS Wi-Fi panel | **Implemented v2.2** (OS Panel Fallback) |
| `taskbar_wifi_scan` | `Settings.Panel.ACTION_WIFI` (avoids forcing `ACCESS_FINE_LOCATION`) | None | Delegated to OS Wi-Fi panel | **Implemented v2.2** (OS Panel Fallback) |

### 1.3 Desktop-Only Commands Discarded (16)

`taskbar_all_desktops`, `taskbar_decor`, `taskbar_decor_images`, `taskbar_desktop_icons`, `taskbar_desktop_icons_set`, `taskbar_focus`, `taskbar_keys`, `taskbar_keys_status`, `taskbar_launch_window`, `taskbar_pin_window`, `taskbar_shell`, `taskbar_window`, `taskbar_window_menu`, `taskbar_window_order`, `taskbar_windows`, `taskbar_windows_pins`.

*Rationale:* Android does not expose multi-desktop window chrome, desktop icon grids, arbitrary `ShellExecute`, or global desktop hotkeys to companion overlays.

---

## 2. Event Bus & IPC Contract Mapping

| Crest Event / IPC | ULTRON Smart Island Equivalent |
|---|---|
| `status://airplane`, `status://bt`, `status://display`, `status://focus`, `status://net`, `status://output`, `status://power` | `CrestQuickPanelHelper.readSnapshot()` + `SystemEventMonitor` + `ChargingStateMonitor` |
| `status://mic` | `SmartIslandCoreBridge.ACTION_ISLAND_SET_MIC_MUTE` + `AudioAndAiConfig.micMuted` |
| `theme://system-accent` | `IslandThemePreset.SYSTEM_ACCENT` (`android.R.color.system_accent1_400` on Android 12+) + `DUSK` / `DRACULA` / `EVERFOREST` / `OBSIDIAN` |
| `media://update` + `lyrics_*` | `MediaSessionTracker` + `LrclibLyricsClient` (`https://lrclib.net/api/get`) |
| `notices://*` | `SmartIslandNotificationService` + `NotificationHistoryDb` + `DraftReplyStore` |
| `timer-window://*` + `timer_*` | `IslandTimerEngine` + `ActivityKind.TIMER` in `IslandPriorityQueue` (`TIMER(50)`) |
| `clipboard://update` + `clipboard_*` | `IslandClipboardShelf` (opt-in, memory-only, fail-closed sensitivity filter) |
| `shelf_*` / `quick_*` | `SmartIslandQuickTileService` + `quickPanelMode` inside `SmartIslandOverlayController` |

---

## 3. External Integrations & Excluded Surfaces

- **Included (Keyless HTTPS):** `LrclibLyricsClient` → `https://lrclib.net/api/get`
  - Strict host/scheme allowlist (`https://lrclib.net` only), 4s connect/read timeouts, LRU cache (32 tracks), opt-in toggle (`ToolsConfig.lyricsEnabled`), zero API keys.
- **Explicitly Excluded:**
  - All desktop crypto/trading/billing `.key` plaintext integrations (`binance.key`, `kraken.key`, `coinbase.key`, `stripe.key`, `etoro.key`, `t212.key`, `bitpanda.key`).
  - Desktop renderer CSP/ACL wildcards (`mirror-*`, `taskbar-*`, `crustplugin.localhost`).
  - Any Google voice recognition APIs (`SpeechRecognizer`, `RecognizerIntent`).

---

## 4. Prioritized Backlog (P0 / P1 / P2)

### P0 — Implemented in `ultron-smart-island` v2.2.0
1. **Crest Quick Panel (`CrestQuickPanelHelper` + `quickPanelMode`)**: Wi-Fi, Bluetooth, DND, Airplane, Night Display, Slide Lock (`taskbar_slide_blocked`), Media Volume SeekBar, Brightness control/fallback, Storage summary & SAF Explorer.
2. **Android Quick Settings Tile (`SmartIslandQuickTileService`)**: 1-tap toggle from Android notification shade to open Quick Panel / start overlay.
3. **Live Focus / Pomodoro Timer (`IslandTimerEngine` + `ActivityKind.TIMER`)**: 1m/5m/15m/25m presets, live 1s countdown in pill & expanded card, pause/resume/+1m/stop, completion alert.
4. **Crest Design System Themes (`IslandThemePreset`)**: `Obsidian`, `Dusk`, `Dracula`, `Everforest`, `Material You` (`SYSTEM_ACCENT`) with `clampMinLuminance` readability guard.
5. **Gesture & Config v2.2.0 (`SmartIslandConfig`, `GestureActionEngine`)**: `OPEN_QUICK_PANEL`, `TOGGLE_SLIDE_LOCK`, `START_QUICK_TIMER`, full backward-compatible JSON migration from v1/v2.0/v2.1.

### P1 — Implemented in `ultron-smart-island` v2.2.0 (Opt-in / Media Enhancement)
1. **Synced Lyrics in Media Card (`LrclibLyricsClient`)**: key-free LRC parser + active line sync during `mediaTickRunnable`.
2. **Privacy-Guarded Clipboard Shelf (`IslandClipboardShelf`)**: opt-in (`clipboardShelfEnabled = false` by default), RAM-only ring buffer (max 8), rejects banking/excluded foreground apps, OTPs, card numbers, and secrets/tokens.

### P2 — Future / Core-Side Coordination
1. Mirror Crest `/pc` desktop bridge actions into `desktop_command_listener.dart` using contract names (`media_*`, `volume_*`, `display_*`, `timer_*`) with existing HMAC/Ed25519 pairing + `ActionGate`.
2. Optional `Battery/System` extended telemetry sync between Core and Companion via signature-verified `SmartIslandCoreBridge`.

---

## 5. `AGENTS.md` Compliance Checklist

- [x] **Zero Google Speech / Voice APIs:** No `android.speech.SpeechRecognizer` or `RecognizerIntent` used anywhere in plugin or bridge.
- [x] **No plaintext `.key` files:** Zero API keys stored; `LrclibLyricsClient` is keyless and host-pinned to `https://lrclib.net`.
- [x] **Fail-closed security & privacy:**
  - `SignatureVerifier` enforces Core APK SHA-256 certificate parity on IPC broadcasts.
  - `CrestQuickPanelHelper` checks `BLUETOOTH_CONNECT`, `isNotificationPolicyAccessGranted`, and `Settings.System.canWrite` before mutating state, falling back to OS panels otherwise.
  - `IslandClipboardShelf` is disabled by default, memory-only, and blocks banking apps, OTPs, card PANs, and auth tokens.
