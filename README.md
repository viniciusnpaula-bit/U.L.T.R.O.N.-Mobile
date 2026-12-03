# U.L.T.R.O.N. 2.0 — Mobile (`v1.7.4+72`)

Nó autônomo Android em **Flutter / Dart + Kotlin Nativo**, com **ecossistema modular multi-APK** (**Smart Island v2.2.0** e **Plugin Cofre `ultron-vault` 100% air-gapped**), **Núcleos Geodésicos 3D (`CoreOrb` + shaders GLSL/Impeller `crimson_core.frag` e `fluid_grid.frag`)**, **Identidade Dinâmica de 3 Núcleos (`ULTRON`, `JARVIS`, `VISAO`)**, **Motor Acústico `SoundPool` (`13` eventos `.wav`)**, **Gemini Live (`16kHz/24kHz`)**, **Auto-VAD Adaptativo**, **Sentinela de Voz 100% Não-Google (`AudioRecord` + `sherpa-onnx` KWS)**, **Segundo Cérebro Obsidian (FTS5/BM25 + Grafo Interativo + Delta Sync)**, **Projetista Elétrico Industrial (`/eletrica` NBR 5410 + Ponte CADe_SIMU)**, **openGym Offline PDF**, **Shizuku Bridge**, **Segurança Fail-Closed (SQLCipher v2 + Biometria/NFC NDEF)** e **Ponte WebSocket LAN / Tailscale (`bridge_protocol.json`)**.

> **Alvo de Referência**: Dispositivos Android `arm64-v8a` (validado em **Samsung Galaxy A34 5G — `SM_A346M`**), preservando independência cognitiva total em relação ao Desktop (`U.L.T.R.O.N. Desktop`) e isolamento completo do Cofre.  
> **Documentação Histórica & Técnica**: Leia o relatório completo da evolução do projeto em **[docs/RELATORIO_COMPLETO_PROJETO.md](docs/RELATORIO_COMPLETO_PROJETO.md)** e os contratos do ecossistema em **[docs/SWARM_CONTRACTS.md](docs/SWARM_CONTRACTS.md)**.

---

## Novidades da Versão Atual (`v1.6.x` → `v1.7.4+72`)
- **Identidade Visual Obsidiana & Cânone de 3 Núcleos (`ULTRON` `#D92332`, `JARVIS` `#3E8FBF`, `VISAO` `#F5A623`)**: Superfícies em `#07090D` / `#080A0F` / `#252A30` com bordas finas de `1px` (`#BFC7CE`), shaders Impeller reativos a áudio e ondas de choque (`crimson_core.frag` + `fluid_grid.frag`), Modo Foco com anti-colisão do núcleo, abas de *barge-in* sem sobrescrever respostas ativas e botão de reset de estado na UI.
- **Ecossistema Modular em 3 APKs**:
  - **Core (`ultron-mobile` `v1.7.4+72`)**: IA autônoma mobile, pipeline de voz, Obsidian, elétrica, Shizuku e ponte LAN/Tailscale.
  - **Smart Island (`plugins/ultron-smart-island` `v2.2.0`)**: Overlay glassmorphism com layout duplo simultâneo (capa + espectro `uAudioLevel` à esquerda e micro-orbe interativo à direita), Painel Rápido, Focus Timer/Pomodoro, letras sincronizadas LRCLIB, Clipboard Shelf *opt-in*, QS Tile e área segura abaixo da barra de status.
  - **Cofre (`plugins/ultron-vault` `v1.0.0+1`)**: Aplicativo isolado (*air-gapped*, sem permissão `INTERNET` e sem telemetria/IA), autenticado localmente, com *auto-wipe* em background e limpeza automática de clipboard em 30s; recebe do Core apenas tema visual/acústico via Intent verificada por certificado SHA-256.
- **Motor Acústico `SfxSoundPoolChannel` (`13` eventos `.wav`)**: Efeitos sonoros em baixa latência (`android/app/src/main/res/raw/sfx_*.wav`, 24 kHz PCM 16-bit mono) modulados por `sfxBank` e silenciados automaticamente no Modo Discreto.
- **Ponte WebSocket LAN / Tailscale (`bridge_protocol.json`)**: Sincronização segura assinada (HMAC-SHA256 + nonce anti-replay) com `unlocks_sync`, delta sync `.md` sem perda de conflitos (`keep_both_with_device_suffix`), stream de telemetria `1 Hz` sob demanda (`telemetry_subscribe`), `desktop_remote_action` e `mobile_island_push`.
- **Gemini Live, Modo Música & openGym Offline**: Streaming bidirecional de áudio `16kHz/24kHz` com leitura de emoções vocais, memória conversacional de longo prazo (`365d`), Deep Research, curadoria DJ/Spotify PKCE, seleção explícita de microfone (`AudioInputRouter`), metadados OKF (`SignalLedgerService` + `SkillBridgeService`) e importação offline de treinos PDF do openGym com `PDFBox-Android`.

---

## ⚡ Principais Recursos do U.L.T.R.O.N. Mobile

### 1. 📱 Controle Nativo do Celular, Shizuku, Hardware & Mídia Proativa
Comandos executados instantaneamente (mesmo offline), pela aba **CELULAR** (`/device`), pelos **Quick Settings Tiles**, pela **Smart Island** ou por voz/texto:
- **Controle Universal de Mídia Proativo e Verificado**: Integração com `MediaSessionManager` + `AudioManager.isMusicActive`. Quando você pede *"continuar a música no Spotify"* com o aplicativo fechado, o U.L.T.R.O.N. **abre o Spotify automaticamente**, tenta retomar a reprodução e **só confirma se o áudio realmente iniciar**.
- **Hardware, Lançador Universal & `ShizukuCoreBridge`**: Lanterna, volume, alarmes, timers, discador, vibração, abertura de apps/painéis nativos do Android e ações avançadas via Shizuku quando autorizado.
- **Telemetria Real de Hardware**: Bateria, temperatura (`°C`), RAM usada/total/livre (`MB`), carga de CPU, Wi-Fi, Dados Móveis e **Bluetooth**.

### 2. 📊 Telemetria Tática no Cockpit & Central de IA Gratuita (9 Provedores + Gemini Live)
- **Barra de Telemetria ao Vivo (`core_screen.dart`)**: Exibe `MODO` ativo, `BRAIN` (com badge **`FAILOVER`**), `LAT` (ms), `TOK` (`↑/↓`), `LAN`, `BT`, `VOZ` e metadados OKF / `SignalLedger`.
- **Zero-Key Out-of-the-Box + 9 Provedores Gratuitos + Streaming**: **Pollinations AI** (sem chave), Groq Cloud, Google Gemini (incl. Gemini Live `16k/24k`), OpenRouter (`:free`), Cerebras, GitHub Models, Mistral, SambaNova e HuggingFace com circuit breaker e *auto-discovery* (`/models`).
- **Visão Multimodal + Memória Visual de Sessão (`/visao`, `/ocr`)**: Captura via câmera/galeria com compressão JPEG em memória e contexto visual persistente durante a sessão para perguntas encadeadas.

### 3. 🧠 Camada Cognitiva Determinística & Guardrails (`CognicaoService`)
- **Pré-processador Local (Zero Custo de Tokens)**: Detecta urgência/comandos diretos e temas sensíveis (ajusta humor e tom do TTS; bloqueia subserviência quando `activeProfile == ultron`).
- **Isolamento OCR/Visão Anti-Prompt-Injection**: Encapsula textos extraídos de imagens em `<UNTRUSTED_VISUAL_DATA>` e neutraliza instruções embutidas em fotos.
- **Pós-processador Anti-Alucinação**: Cruza a fala do LLM com as ferramentas efetivamente confirmadas no turno e bloqueia o TTS de anunciar ações que falharam ou não foram executadas.

### 4. 🎯 Modos Táticos Isolados (`/modo`) & openGym Offline
- 5 perfis pré-configurados: **`geral`**, **`engenharia`**, **`estudos`**, **`treino`** (com parser offline de PDFs do **openGym** via `PDFBox-Android`) e **`dev`**.
- Cada modo especialista isola consulta RAG FTS5 no Obsidian, histórico (`conversationId`) e ferramentas disponíveis.

### 5. 📓 Segundo Cérebro Obsidian, Grafo de Conhecimento & RAG FTS5
- **Estrutura Padronizada**: `Diario/`, `Memoria/`, `Inbox/`, `Inventario/`, `Pessoas/` e `Skills/*.md`, com CRUD completo, pilha **Undo** (`/desfazer`) e visualização em grafo interativo (`KnowledgeGraphCanvas`).
- **Arquivo de Vida, Pessoas & Privacidade**: `ObsidianService.sanitizeForExternalAi()` remove blocos privados e redige telefones, e-mails, endereços e CPFs antes de enviar contexto para APIs externas.
- **Delta Sync LAN/Tailscale Sem Perda de Dados**: Política `keep_both_with_device_suffix` preserva ambas as cópias em caso de edição concorrente entre Desktop e Mobile.

### 6. ⚡ Projetista Elétrico Industrial Offline & Ponte CADe_SIMU (`/eletrica`)
- **Motor Offline (`EletricaEngine`)**: Tabelas de ampacidade **NBR 5410 (Método B1)**, dimensionamento de cabos, disjuntores, contatores e relés térmicos com memória de cálculo.
- **Parametrização de Inversores**: Referência rápida para **WEG CFW500** (`P0100..P0404`) e **Altus AD600M**.
- **Topologias, Auditoria & Exportação**: *Partida Direta*, *Reversão*, *Estrela-Triângulo* e *Sequência de Motores* auditando curto na fonte, bobina aberta, falta de proteção e intertravamento, com exportação de Netlist + diagrama SVG IEC para `Memoria/Engenharia/` e clipboard do Desktop via Ponte LAN.

### 7. 🗂️ Utilitários de Arquivos (SAF) & ETL em Lote (`/arquivos`, `/etl`)
- Limpeza de duplicados SHA-256 (`/limpar_duplicados`), conversão em lote de imagens (`/converter_imagens`), padronização de PDFs (`/organizar_pdf_downloads`) e pipeline ETL multi-arquivo via SAF (`ACTION_OPEN_DOCUMENT`) com delegação híbrida de PDFs ao Desktop LAN.

### 8. 🎙️ Motor de Voz Não-Google, Wake Word (`sherpa-onnx`), Auto-VAD & SoundPool
- **Regra Permanente Non-Google**: Captura exclusivamente via `AudioRecord` nativo (`AudioCaptureHandler.kt` com AEC/NS/AGC + `AudioInputRouter.kt`), KWS multi-perfil offline `sherpa-onnx` vinculado ao `activeProfile` (`ULTRON`, `JARVIS`, `VISAO`) e STT `GroqWhisperSttService` / endpoint compatível — **zero uso de `SpeechRecognizer`/`RecognizerIntent` do Google**.
- **Auto-VAD Adaptativo + Continuidade em 2º Plano**: Remoção de offset DC, piso de ruído EMA assimétrico, `ResponseContinuityService` para não interromper respostas ao sair do app e `SmartNotificationTriageService` para triagem orientada a eventos.
- **Fish Studio TTS + TTS Nativo pt-BR + `SfxSoundPoolChannel`**: Vozes personalizadas por núcleo com fallback offline + 13 cues acústicos `.wav` locais.

### 9. 🛡️ Segurança Fail-Closed, Auth Composta, Recibos & Plugin Cofre Air-Gapped
- **SQLCipher v2 (`DatabaseKeyVault`)** + **PIN (`PBKDF2-HMAC-SHA256`)** + **Duress PIN (Coação)** + **NFC** + **Biometria** + política composta **Biometria + Tag NFC NDEF assinada**.
- **Recibos Epistemológicos em Cadeia SHA-256 (`AuditLogService` / `/audit`)** + **Checkpoints de Fluxo (`WorkflowSchedulerService`)** + persistência de lembretes pós-reboot (`BOOT_COMPLETED` / `MY_PACKAGE_REPLACED`).
- **Plugin Cofre (`plugins/ultron-vault`)**: Aplicativo apartado, sem acesso à rede e sem comunicação de segredos com Core, IA ou Desktop.

### 10. 💻 Ponte Bidirecional Desktop LAN / Tailscale & Mini-Apps Sandboxed (`/pc`, `/desktop`)
- WebSocket `/ws/mobile/bridge` e fallback HTTP autenticados com **HMAC-SHA256 + Timestamp + Nonce + verificação de resposta**, aceitando redes privadas LAN e **Tailscale (`100.64.0.0/10` e `*.ts.net`)**.
- Suporte a `unlocks_sync`, `md_delta_sync`, telemetria 1 Hz sob demanda (`telemetry_subscribe`), `desktop_remote_action`, `mobile_island_push` e Mini-Apps (`/pc miniapp`).

---

## 💬 Comandos Rápidos (Slash Commands & Voz)

| Comando / Voz | Função |
| :--- | :--- |
| `/help` | Lista todos os Slash Commands disponíveis |
| `/modo [geral\|engenharia\|estudos\|treino\|dev]` | Alterna Modos Táticos isolados (cofre, histórico e ferramentas filtradas) |
| `/opengym importar` | Importa e analisa relatórios PDF de treino do openGym offline |
| `/eletrica [direta\|reversao\|estrela\|sequencia] [X cv] [220v\|380v] [cfw500\|ad600m] [pc]` | Projetista Elétrico NBR 5410 + Auditoria + Netlist/SVG + Ponte CADe_SIMU |
| `/etl [saf\|pasta]` ou `/arquivos [duplicados\|converter\|pdfs\|lote]` | ETL em lote para `Inbox/` + limpeza SHA-256, conversão e organização de PDFs |
| `/visao [camera\|galeria]` ou `/ocr` | Análise visual VLM + contexto visual persistente na sessão |
| `/buscar <termo>` ou `/rag <termo>` | Busca léxica local SQLite FTS5/BM25 no cofre Obsidian |
| `/note <texto>` / `/vault` / `/desfazer` | CRUD no cofre Obsidian (`Diario/`, `Inbox/`, `Inventario/`, `Pessoas/`) com Undo |
| `/skills` / `/skill <nome>` | Lista ou executa skills em `Skills/*.md` |
| `/lembrete <data/tempo:título>` / `/lembretes` | Lembretes persistentes em SQLite com reagendamento automático pós-reboot |
| `/fluxo [listar\|criar\|rodar\|agendar\|excluir]` | Fluxos encadeados com AuthGate e checkpoints pausáveis |
| `/audit` ou `/auditoria` | Verifica integridade SHA-256 e resumo de recibos (`CONFIRMED`/`UNCERTAIN`/`FAILED`) |
| `/briefing [cidade]` ou `"bom dia"` | Briefing matinal (Clima + Agenda + Sentinela + Telemetria) |
| `/agenda [hoje\|semana\|criar ...]` | Leitura e criação de eventos via `CalendarContract` |
| `/spotify [estado\|buscar\|tocar\|playlists]` | Controle Spotify Web API (OAuth 2.0 PKCE) e curadoria DJ |
| `/desktop` / `/pc <status\|abrir\|midia\|copiar\|colar\|skill\|miniapp\|...>` | Ponte Desktop LAN / Tailscale assinada HMAC-SHA256 |
| `/device` / `/lanterna` / `/mensagens` / `/reply` | Hardware nativo, controle de mídia proativo e Sentinela de notificações |
| `/settings` / `/models` / `/memory` / `/security` / `/killswitch` / `/history` / `/clear` | Provedores IA, diagnóstico acústico, microfone, segurança, Duress PIN e SQLCipher |

---

## 🏗️ Arquitetura do Projeto

```text
lib/
├── ai/
│   ├── profile_registry.dart             # Perfis dinâmicos do cânone (ULTRON, JARVIS, VISAO)
│   ├── sfx_event.dart                    # Enum canônico dos 13 eventos sonoros
│   └── local_unit_converter.dart         # Conversão local zero-token
├── bridge/
│   └── bridge_ws_client.dart             # Cliente WebSocket LAN/Tailscale (bridge_protocol.json)
├── core/security/
│   ├── action_gate.dart                  # Simulação de risco, confirmação crítica e HMAC
│   ├── auth_gate.dart                  # PIN, NFC, Biometria e política composta Biometria + NFC NDEF
│   ├── database_key_vault.dart           # Chave SQLCipher 256-bit no Keystore
│   └── pin_vault.dart                    # PBKDF2-HMAC-SHA256 (PIN normal + Duress PIN + tags NFC)
├── models/
│   ├── assistant_persona.dart            # Modelo de identidade visual/acústica por núcleo
│   ├── chat_message.dart
│   ├── execution_route_info.dart         # Metadados de rota local fast-path vs. cloud failover
│   └── tactical_mode.dart                # Modos Táticos isolados
├── services/                             # IA, Gemini Live, Voz/VAD, Obsidian, Elétrica, ETL, openGym, Spotify, Shizuku, etc.
├── ui/
│   ├── screens/                          # Auth, Core (CoreOrb + Telemetria), DesktopPairing, Memory, AI Settings, History, Update
│   ├── sections/                         # 10 seções modulares do Cockpit
│   ├── theme/                            # Tema Obsidiana dinâmico ligado ao activeProfile
│   └── widgets/                          # CoreOrb, Modo Foco, Smart Island widgets, ActionConfirmationDialog, VoiceSelectorSheet
└── vault/
    └── knowledge_graph_canvas.dart       # Grafo interativo do Segundo Cérebro Obsidian
android/app/src/main/
├── kotlin/com/viniciusnpaula/ultron_mobile/ # 37 classes Kotlin (AudioRecord, sherpa-onnx, SoundPool, Shizuku, VisionFusion, Receivers)
├── res/raw/                              # 13 cues sfx_*.wav (24kHz PCM 16-bit mono)
└── assets/                               # Modelos sherpa-onnx Zipformer KWS (offline Wake Word)
plugins/
├── plugins.json                          # Catálogo oficial de plugins companion
├── ultron-smart-island/                  # Plugin APK Smart Island v2.2.0 (Quick Panel, LRCLIB, Focus Timer, QS Tile)
└── ultron-vault/                         # Plugin APK Cofre v1.0.0+1 (100% air-gapped, sem permissão INTERNET)
shaders/
├── crimson_core.frag                     # Fragment shader GLSL 3D geodésico dos núcleos
└── fluid_grid.frag                       # Fragment shader GLSL de grade fluida e onda de choque
docs/
├── RELATORIO_COMPLETO_PROJETO.md         # Relatório técnico completo de todas as fases do projeto
├── SWARM_CONTRACTS.md                    # Contratos normativos (Perfis, SfxEvent, WebSocket RPC, Cofre)
└── bridge_protocol.json                  # JSON Schema da ponte Desktop ↔ Mobile
```

---

## 🛠️ Como Testar e Compilar Localmente

### Pré-requisitos
1. **Flutter SDK (stable)**, **Android SDK** e **JDK 17+**.
2. No Windows (caso o disco `C:` esteja cheio ou o caminho do workspace contenha acentos), redirecione `TEMP`/`TMP` para `D:\downloads\tmp` e use um drive ASCII (`subst`) para builds AOT `release`:

```powershell
# Análise estática e suíte completa de testes (62 arquivos de teste)
$env:TEMP='D:\downloads\tmp'
$env:TMP='D:\downloads\tmp'
$env:ANDROID_HOME='D:\downloads\android-sdk'
$env:ANDROID_SDK_ROOT='D:\downloads\android-sdk'

dart analyze lib test
flutter test

# Build release arm64 (via drive ASCII quando o caminho tem acento)
flutter build apk --release --target-platform android-arm64
```

### Esteira CI/CD (GitHub Actions)
- **Flutter CI (`.github/workflows/flutter-ci.yml`)**: Roda análise estática, testes e valida o build Android em cada push/PR.
- **Android Release (`.github/workflows/android-release.yml`)**: Compila e assina o APK `arm64` a partir de tags `vX.Y.Z` com verificação via `apksigner` e publicação em Releases.
