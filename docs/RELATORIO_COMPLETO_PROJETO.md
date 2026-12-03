# Relatório Técnico Completo — Ecossistema U.L.T.R.O.N. (Mobile + Plugins + Desktop)

> **Versão Mobile Atual:** `1.7.4+72` (`feat/swarm-update` / `main` @ `c3c0c81`)  
> **Plugin Smart Island:** `2.2.0` (`com.viniciusnpaula.ultron_smart_island`)  
> **Plugin Cofre (`ultron-vault`):** `1.0.0+1` (`com.viniciusnpaula.ultron_vault`, *air-gapped*)  
> **U.L.T.R.O.N. Desktop Companion:** `v3.1.0+` (`Python + Electron` @ `fc1abb9`)  
> **Alvo Android de Referência:** `arm64-v8a` (Samsung Galaxy A34 5G — `SM_A346M`)  
> **Última Atualização do Relatório:** `2026-12-03`

---

## 1. Visão Geral do Ecossistema

O projeto **U.L.T.R.O.N.** evoluiu de um cliente de voz experimental em Flutter (`v0.2.0`) para um **ecossistema modular autônomo multi-dispositivo**, composto por quatro artefatos principais com responsabilidades isoladas:

1. **`U.L.T.R.O.N. Mobile` (`lib/`, `android/`, `shaders/`)**: Nó autônomo Android em Flutter/Dart + Kotlin nativo (`1.7.4+72`). Executa wake-word offline, pipeline de voz não-Google, guardrails cognitivos anti-alucinação, cofre Obsidian FTS5, projetista elétrico NBR 5410, ETL em lote, modos táticos, telemetria em tempo real, Gemini Live e núcleos 3D renderizados via GLSL/Impeller.
2. **`Plugin Smart Island` (`plugins/ultron-smart-island/`, `v2.2.0`)**: APK companion separado que estende a Ilha Dinâmica com overlay glassmorphism, layout duplo simultâneo (mídia + micro-orbe), Painel Rápido (Wi-Fi, Bluetooth, DND, brilho, volume, arquivos), Focus Timer/Pomodoro, letras sincronizadas LRCLIB, QS Tile e barra segura abaixo de câmera/hora/bateria.
3. **`Plugin Cofre` (`plugins/ultron-vault/`, `v1.0.0+1`)**: APK companion **100% air-gapped** (zero permissão `INTERNET`, zero telemetria, zero indexação por IA, zero ponte LAN/Tailscale) para armazenamento local criptografado de segredos, acessível pelo Core apenas via Intent assinada passando tema visual/acústico (`primaryHex`, `sfxBank`, `discreetMode`).
4. **`U.L.T.R.O.N. Desktop` (`ultron-repo`, `v3.1.0+`, `188` commits)**: Motor autônomo Python + Electron com WebGL 3D (`Three.js`), HUD adaptativo Foco/Tático, motor SFX Web Audio, indexação SQLite de notas Obsidian e servidor WebSocket LAN/Tailscale opcional para sincronização com o Mobile.

---

## 2. Invariantes Arquiteturais & Regras Obrigatórias

Todas as entregas do ecossistema respeitam cinco invariantes normativos documentados em [`docs/SWARM_CONTRACTS.md`](./SWARM_CONTRACTS.md) e [`docs/bridge_protocol.json`](./bridge_protocol.json):

| Invariante | Regra Aplicada |
| :--- | :--- |
| **1. Independência Cognitiva Total** | A IA do Desktop (`cerebro.py`, `ferramentas.py`) e a IA do Mobile (`cognicao_service.dart`, `ai_provider_service.dart`) são completamente autônomas. System prompts, registros de ferramentas e pipelines LLM nunca são compartilhados entre dispositivos; a comunicação Desktop ↔ Mobile é opcional e ocorre exclusivamente via RPC assinado LAN/Tailscale (`bridge_protocol.json`). |
| **2. Isolamento Air-Gapped do Cofre** | `plugins/ultron-vault` opera 100% offline, sem permissão `INTERNET`, sem ponte de rede e sem exposição de segredos para IA local, nuvem ou Tailscale. O Core envia apenas extras visuais/acústicos (`primaryHex`, `sfxBank`, `discreetMode`). |
| **3. Cânone Estrito de 3 Núcleos** | Apenas **`ULTRON`** (`#D92332`), **`JARVIS`** (`#3E8FBF`) e **`VISAO`** (`#F5A623`) existem no ecossistema. Instalações limpas iniciam sempre em `ULTRON` com identidade dinâmica ligada a `activeProfile` (zero `"Ultron"` fixo em saudações/HUD/TTS e zero exposição de estados bloqueados na UI). |
| **4. Voz 100% Não-Google** | Proibido usar `android.speech.SpeechRecognizer`, `RecognizerIntent` ou pacote Google Speech. Toda captura usa exclusivamente `AudioRecord` nativo (`AudioCaptureHandler.kt`), KWS offline `sherpa-onnx` e STT compatível com Whisper/Groq ou Gemini Live. |
| **5. Identidade Visual Obsidiana** | Fundo `#07090D` / `#080A0F`, superfícies em aço escuro `#252A30`, bordas `1px` em prata frio `#BFC7CE` (10%–15% de opacidade), sem caixas aninhadas e sem grid CSS estático. |

---

## 3. Linha do Tempo Completa da Evolução do Projeto

### Fase 1 — Fundação Mobile, Voz Inicial & Controle Android (`v0.2.0` → `v1.3.2` | 03/11/2026 – 06/11/2026)
- **`v0.2.0` – `v0.5.0`**: Estruturação do app Flutter + ponte Kotlin nativa (`MethodChannel`), cofre PIN inicial, failover entre modelos de IA com *auto-discovery* (`/models`) e primeiros controles nativos do dispositivo (lanterna, volume, alarmes, lançador de apps).
- **`v0.6.0` – `v0.9.1`**: Catálogo de **9 provedores gratuitos de IA** (incluindo Pollinations Zero-Key), entrada de voz em PT-BR, serviço de sentinela em segundo plano (`UltronAudioService`) e trava half-duplex anti-eco.
- **`v1.0.0` – `v1.2.1`**: Sanitizador de TTS neural, **Action Gate tático** por níveis de risco, primeiros **16 Slash Commands**, visão multimodal (câmera/galeria), telemetria circular AMOLED Carmesim e integração inicial com o **Segundo Cérebro Obsidian**.
- **`v1.3.0` – `v1.3.2`**: Atualizador in-app com verificação e reinstalação, integração inicial com **Fish Audio TTS** (com fallback local pt-BR) e introdução do motor offline **`sherpa-onnx` Zipformer KWS** para wake-word PT-BR.

### Fase 2 — Pipeline de Voz Não-Google & Hardening P1–P5 (`v1.4.0` → `v1.4.2+52` | 17/11/2026 – 19/11/2026)
- **Remoção total do Google Speech**: Substituição definitiva por captura PCM via `AudioRecord` nativo (`AudioCaptureHandler.kt`) com `AcousticEchoCanceler` (AEC), `NoiseSuppressor` (NS) e AGC, alimentando o KWS `sherpa-onnx` e o `GroqWhisperSttService`.
- **Hands-Free 24h em Segundo Plano**: Implementação de `BackgroundVoiceResponder.kt` + `BackgroundChatStore.kt`, permitindo despertar por voz, transcrever, consultar a IA ou executar ações no aparelho e responder por áudio sem abrir a interface.
- **Fish Studio / Fish Audio TTS (`v1.4.1`)**: Suporte a vozes neurais dedicadas por perfil + seletor interativo (`VoiceSelectorSheet`) e fallback automático offline via `UltronTtsHelper.kt`.
- **Pacote de Segurança & Infraestrutura P1–P5 (`v1.4.2+52`)**:
  - **SQLCipher v2** com chave AES-256 protegida no Android Keystore (`DatabaseKeyVault`) + **PBKDF2-HMAC-SHA256** (`PinVault`) com suporte a **Duress PIN (Coação)**.
  - **Obsidian RAG FTS5/BM25** local (`VaultSearchService`).
  - **Ponte Desktop LAN assinada com HMAC-SHA256 + QR Code** (`DesktopPairingService`, nonce anti-replay e janela de ±60s).
  - **CalendarContract + Briefing Matinal** e **Log de Auditoria em cadeia SHA-256** (`AuditLogService`).

### Fase 3 — Cockpit Tático, Guardrails, Elétrica & Redesign AMOLED (`v1.5.0` | 23/11/2026)
- **Camada Cognitiva & Guardrails (`CognicaoService`)**:
  - Pré-processador local zero-token (detecção de urgência e temas sensíveis).
  - Isolamento anti-prompt-injection para OCR/Visão (`<UNTRUSTED_VISUAL_DATA>`).
  - Pós-auditoria anti-alucinação impedindo o TTS de confirmar ações que falharam ou não rodaram.
- **Modos Táticos Isolados (`/modo`)**: 5 perfis (`geral`, `engenharia`, `estudos`, `treino`, `dev`) com isolamento de histórico (`conversationId`), filtro de ferramentas e escopo FTS5 dedicado no Obsidian.
- **Projetista Elétrico Industrial Offline (`EletricaEngine` — `/eletrica`)**: Tabelas **NBR 5410 (Método B1)**, dimensionamento de cabos/disjuntores/contatores/relés, parametrização **WEG CFW500** e **Altus AD600M**, auditoria de curto/bobina/proteção/intertravamento e exportação de **Netlist + diagrama SVG IEC**.
- **Utilitários SAF & ETL em Lote (`/arquivos`, `/etl`)**: Limpeza de duplicados SHA-256, conversão em lote de imagens, organização padronizada de PDFs e pipeline ETL híbrido (offline + delegação de PDFs ao Desktop LAN).
- **Checkpoints de Fluxo & Recibos Epistemológicos**: `WorkflowSchedulerService` com estados `CONFIRMED`, `UNCERTAIN` e `FAILED` e retomada segura pós-pausa/reboot (`BootReceiver`, `ReminderAlarmReceiver`).
- **Mídia Proativa Verificada**: Integração com `MediaSessionManager` + `AudioManager.isMusicActive` para abrir player/Spotify sob demanda e só confirmar após o áudio realmente iniciar.
- **Redesign AMOLED + CoreOrb 3D + Auto-VAD + Triagem de Notificações**:
  - Nova UI AMOLED minimalista com malha geodésica 3D (`CoreOrb`) e navegação lateral em 10 seções.
  - Auto-VAD adaptativo com remoção de offset DC, piso de ruído EMA assimétrico e 3 perfis (`Silencioso`, `Balanceado`, `Ruidoso`).
  - `ResponseContinuityService` para manter respostas longas/TTS em segundo plano e `SmartNotificationTriageService` para triagem orientada a eventos de WhatsApp/Telegram/E-mail com registro em `Inbox/Urgencias_*.md`.

### Fase 4 — Multimodalidade Real-Time, Memória 365d & openGym (`v1.6.0` → `v1.6.9` | 25/11/2026 – 26/11/2026)
- **Gemini Live (`16kHz` entrada / `24kHz` saída PCM)**: Sessão de áudio bidirecional em streaming de baixa latência (`gemini_live_service.dart` + `PcmStreamPlayerHandler.kt`) com parsing de emoções na voz (`VoiceEmotionParser`).
- **Memória de Longo Prazo & Deep Research**: Expansão do recall conversacional para 120 dias e depois **365 dias**, aliado ao `DeepResearchService`.
- **Modo Música & Curadoria DJ (`MusicCuratorService` + `SpotifyService`)**: Curadoria contextual multi-player (Spotify OAuth 2.0 PKCE + players locais) com motor de BPM/humor.
- **Ilha Dinâmica Nativa & Proteção de Área Segura**: `DynamicIslandService.kt` com configurador interativo (topo, laterais em pé, posição livre) e proteção obrigatória abaixo da barra de status, câmera frontal, hora e bateria.
- **Integração Offline openGym (`OpenGymService`)**: Importação e parser nativo de relatórios PDF de treino usando **PDFBox-Android** com regras dedicadas R8/ProGuard para builds release.

### Fase 5 — Telemetria Granular, Roteamento de Áudio & Plugin Smart Island v2 (`v1.7.0` → `v2.2.0` | 27/11/2026 – 01/12/2026)
- **Roteador de Microfone (`AudioInputRouter.kt`)**: Seleção explícita de fonte de entrada de áudio (microfone interno, headset Bluetooth/USB-C).
- **Metadados OKF, Signal Ledger & Skill Bridge**: Rastreamento estruturado de sinais (`SignalLedgerService`), metadados operacionais (`okf_metadata.dart`), ponte modular de skills (`SkillBridgeService`) e detalhamento fino de latência/tokens.
- **Plugin `ultron-smart-island` (`v2.0.0` → `v2.2.0`)**: Extração e evolução da Ilha Dinâmica para APK companion independente em `plugins/ultron-smart-island/`, incorporando Quick Panel (Wi-Fi, BT, DND, brilho, volume, arquivos), Focus Timer/Pomodoro, letras sincronizadas LRCLIB, Clipboard Shelf fail-closed, QS Tile e polimento visual *design-taste-frontend*.

### Fase 6 — Protocolo Síntese, Orquestração Swarm Ondas 1–3 & Hardening (`v1.7.4+72` @ `c3c0c81` | 02/12/2026 – 03/12/2026)
- **Trava de Contratos (Onda 1)**: Criação de [`docs/SWARM_CONTRACTS.md`](./SWARM_CONTRACTS.md) e [`docs/bridge_protocol.json`](./bridge_protocol.json) unificando schemas de `activeProfile`, 13 eventos `SfxEvent`, WebSocket RPC e contrato do Cofre entre Desktop e Mobile.
- **Núcleos 3D Reais, Shaders Impeller & Identidade Dinâmica**:
  - Shaders GLSL em `shaders/crimson_core.frag` e `shaders/fluid_grid.frag` alimentando a paleta Obsidiana (`#07090D` / `#252A30` / `#BFC7CE`) e as geometrias distintas de `ULTRON` (`#D92332`), `JARVIS` (`#3E8FBF`) e `VISAO` (`#F5A623`).
  - Remoção de menções obsoletas fora do cânone de 3 núcleos e bloqueio explícito de palavras de subserviência quando `activeProfile == ultron`.
  - Protocolo Síntese completo (`SynthesisProtocolService` + `VisionFusionActivity.kt`) com cinemáticas de transição e botão de reset de estado na UI.
- **Modo Foco Polido & HUD Mobile**: Anti-colisão do núcleo ao abrir cards/overlays, controle de abas em *barge-in* sem sobrescrever respostas ativas e layout duplo simultâneo na Smart Island (capa + espectro `uAudioLevel` à esquerda e micro-orbe interativo à direita).
- **Motor Acústico SoundPool (`SfxSoundPoolChannel.kt`)**: Síntese e empacotamento dos 13 arquivos RIFF/WAV (24 kHz, 16-bit PCM, mono) em `android/app/src/main/res/raw/sfx_*.wav` com respeito ao Modo Discreto (`DiscreetModeStore`).
- **Ponte LAN/Tailscale WebSocket & Shizuku**: Cliente `BridgeWsClient` (`lib/bridge/bridge_ws_client.dart`) para `unlocks_sync` (OR-merge monotônico), `md_delta_sync` (resolução segura `keep_both_with_device_suffix`), stream de telemetria `1 Hz` sob demanda (`telemetry_subscribe`), `desktop_remote_action` e `mobile_island_push`, além da integração privilegiada via `ShizukuCoreBridge.kt` e `KnowledgeGraphCanvas` (grafo interativo Obsidian).
- **Plugin Cofre Air-Gapped (`plugins/ultron-vault`)**: Aplicativo Flutter/Kotlin separado sem `INTERNET`, com autenticação biométrica/PIN local, auto-wipe em background, clipboard com limpeza automática em 30s e verificação mútua de assinatura de certificado SHA-256 com o Core.
- **Desktop Companion Sincronizado (`fc1abb9`)**: Núcleos WebGL (`Three.js` — `fluid-grid-shader.js`, `persona-cores.js`), HUD Foco/Tático (`adaptive-stage.js`), motor SFX Web Audio (`sfx-player.js`), vulnerabilidades Electron zeradas (`npm audit` = `0 vulnerabilities`, `114/114` testes) e migração do runtime Python embarcado para `tools/requirements-lock-win-py314.txt` (`17/17` testes).
- **Auditoria Gatekeeper (Onda 3) & Distribuição**: Relatório de conformidade (`RELATORIO_GATEKEEPER_ONDA3.md`), publicação dos 3 APKs na pre-release `onda3-20261203` do GitHub e instalação validada via ADB no `SM_A346M` (`RXCW4065G3R`).

---

## 4. Mapa Consolidado da Arquitetura Atual

```text
U.L.T.R.O.N.-Mobile/
├── lib/
│   ├── main.dart                         # Boot, inicialização fail-closed e roteamento de sessão
│   ├── ai/
│   │   ├── profile_registry.dart         # Registro dinâmico dos 3 núcleos (ULTRON, JARVIS, VISAO)
│   │   ├── sfx_event.dart                # Enum canônico dos 13 eventos sonoros
│   │   └── local_unit_converter.dart     # Conversões rápidas determinísticas zero-token
│   ├── bridge/
│   │   └── bridge_ws_client.dart         # WebSocket LAN/Tailscale (unlocks_sync, md_delta_sync, 1Hz telemetry)
│   ├── core/security/
│   │   ├── action_gate.dart              # Simulação de risco, confirmação crítica e assinatura HMAC
│   │   ├── auth_gate.dart                # Biometria, PIN, NFC NDEF composto e bloqueio soberano
│   │   ├── database_key_vault.dart       # Chave AES-256 SQLCipher protegida no Keystore
│   │   └── pin_vault.dart                # PBKDF2-HMAC-SHA256 (PIN normal, Duress PIN e tags NFC)
│   ├── models/                           # assistant_persona, chat_message, execution_route_info, tactical_mode
│   ├── services/                         # ~46 serviços autônomos (IA, Voz, Obsidian, Elétrica, ETL, Spotify, Shizuku, etc.)
│   ├── ui/                               # Telas, seções, tema dinâmico e widgets (CoreOrb, overlays, seletores)
│   └── vault/
│       └── knowledge_graph_canvas.dart   # Visualização interativa do grafo de notas Obsidian
├── android/app/src/main/
│   ├── kotlin/com/viniciusnpaula/ultron_mobile/ # 37 classes Kotlin (AudioRecord, sherpa-onnx, SoundPool, Shizuku, Biometria, HUD, Receivers)
│   ├── res/raw/                          # 13 assets sfx_*.wav (24kHz PCM 16-bit mono)
│   └── assets/                           # Modelos KWS sherpa-onnx Zipformer PT-BR
├── shaders/
│   ├── crimson_core.frag                 # Fragment shader 3D geodésico dos núcleos
│   └── fluid_grid.frag                   # Grid fluido reativo a áudio e ondas de choque
├── plugins/
│   ├── plugins.json                      # Catálogo e metadados SHA-256 dos plugins oficiais
│   ├── ultron-smart-island/              # Plugin APK v2.2.0 (Kotlin nativo + Quick Panel + LRCLIB + Focus Timer)
│   └── ultron-vault/                     # Plugin APK v1.0.0+1 air-gapped (Flutter + Keystore + Zero INTERNET)
├── docs/
│   ├── SWARM_CONTRACTS.md                # Contrato normativo dos 3 núcleos, SfxEvent, Bridge e Cofre
│   ├── bridge_protocol.json              # JSON Schema oficial da ponte WebSocket LAN/Tailscale
│   └── RELATORIO_COMPLETO_PROJETO.md     # Este relatório histórico e arquitetural
└── test/                                 # 62 suítes de testes automatizados Dart/Flutter
```

---

## 5. Inventário de Capacidades por Domínio

| Domínio | Recursos Principais |
| :--- | :--- |
| **IA & Cognição** | 9 provedores gratuitos com failover + Gemini Live 16k/24k + pré-processador de urgência/tom + isolamento visual `<UNTRUSTED_VISUAL_DATA>` + auditoria anti-alucinação + Deep Research + memória 365 dias. |
| **Voz & Acústica** | `AudioRecord` nativo non-Google + KWS offline `sherpa-onnx` + Auto-VAD adaptativo (AEC/NS/AGC) + Groq/Whisper STT + Fish Studio TTS + fallback pt-BR + `SfxSoundPoolChannel` (`13` eventos `.wav`). |
| **Identidades & UI** | Cânone dinâmico `ULTRON` / `JARVIS` / `VISAO` + shaders Impeller (`crimson_core.frag`, `fluid_grid.frag`) + Modo Foco anti-colisão + Modo Tático (`/modo`) + botão de reset + Protocolo Síntese. |
| **Segundo Cérebro** | Obsidian Markdown CRUD + stack Undo + busca local SQLite FTS5/BM25 + grafo interativo + sanitizador de privacidade + delta sync LAN/Tailscale sem perda de dados (`keep_both_with_device_suffix`). |
| **Engenharia & ETL** | Motor offline **NBR 5410** (`/eletrica`, WEG CFW500, Altus AD600M, auditoria de topologia, Netlist & SVG IEC) + ETL SAF em lote (`/etl`) + leitor offline de PDFs openGym via PDFBox-Android. |
| **Sistema Android** | Hardware nativo, mídia proativa verificada, lançador de apps/painéis, `ShizukuCoreBridge`, triagem de notificações em tempo real, lembretes pós-reboot e `ResponseContinuityService`. |
| **Segurança** | SQLCipher v2, PIN PBKDF2, Duress PIN, Auth composta Biometria + NFC NDEF, cadeia de recibos SHA-256 (`AuditLogService`), `ActionGate` e Plugin Cofre 100% air-gapped (`ultron-vault`). |

---

## 6. Métricas & Estado Atual de Entrega

- **Histórico Versionado**: **`210+` commits** no `U.L.T.R.O.N.-Mobile` (`32` tags de release desde `v0.2.0` até `v1.7.4+72`) e **`188` commits** no `U.L.T.R.O.N. Desktop`.
- **Cobertura de Testes**: **`62` arquivos de teste** em `U.L.T.R.O.N.-Mobile/test/`, além de `114/114` testes no `electron/` e `17/17` no runtime Python embarcado (`py314`) do Desktop.
- **Artefatos Compilados & Publicados**:
  - `ultron-mobile-onda3.apk` (Core `1.7.4+72` release)
  - `ultron-smart-island-onda3.apk` (Smart Island `2.2.0`)
  - `ultron-vault-onda3.apk` (Cofre `1.0.0+1` air-gapped)
  - Publicados na tag [`onda3-20261203`](https://github.com/viniciusnpaula-bit/U.L.T.R.O.N.-Mobile/releases/tag/onda3-20261203) e validados via instalação ADB no dispositivo de referência (`SM_A346M` / `RXCW4065G3R`).
