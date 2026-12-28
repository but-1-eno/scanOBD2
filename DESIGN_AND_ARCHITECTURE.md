# OBD2 Scan — Especificação de Design e Arquitetura (v2)

> Referência de interface e arquitetura do painel OBD2.

---

## 1. Telas, Identidade Visual e Navegação (Horizontal Swipe — Cockpit Paisagem Imersivo)

- **Modo Full Screen Imersivo e Orientação Fixa Horizontal:**
  - `MainActivity` opera com orientação bloqueada em paisagem bidirecional (`android:screenOrientation="sensorLandscape"`).
  - O manifesto também declara `android:configChanges="orientation|screenSize|screenLayout|smallestScreenSize|keyboardHidden|uiMode"`, evitando recriar a Activity em giros de 180° ou mudanças de configuração.
  - Tela cheia imersiva em `MainActivity.onCreate()`: `enableEdgeToEdge()` + `WindowCompat.setDecorFitsSystemWindows(window, false)` + (API 28+) `layoutInDisplayCutoutMode = LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES` (desenha sob o notch) + `hideSystemBars()`.
  - `hideSystemBars()` usa `WindowInsetsControllerCompat` com `BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE` e `hide(WindowInsetsCompat.Type.systemBars())`; é chamado em `onCreate()` e a cada `onWindowFocusChanged(hasFocus = true)` (barras reaparecem só por gesto de borda e voltam a se ocultar).
- **Ícone do app no launcher:**
  - Adaptive Icon em `res/mipmap-anydpi-v26/ic_launcher.xml` e `ic_launcher_round.xml` com fundo preto `#000000` (`@color/ic_launcher_background`), foreground `@drawable/ic_launcher_foreground` (`ic_obd2_gauge` branco `#FFFFFF`) e camada `monochrome` para ícones temáticos do Android 13+, além de fallback legado em `res/mipmap-anydpi/` + `drawable/ic_launcher_legacy.xml` para Android 6.0–7.1 (API 23–25).
- **Navegação principal:** `HorizontalPager` (deslizar da direita para a esquerda na horizontal).
  - **Sem botões/abas de navegação** na interface.
  - Faixa de status (entre a barra de RPM e os cards) exibe: **LED de status puro** + **nome da tela atual** (+ badge `GPS` com fixação) à esquerda, e **indicador de paginação discreto** (`▬ ◦ ◦ ◦`) à direita.
  - **Indicador `● GRAVANDO`** (`RecordingIndicator`, texto vermelho `#FF2A2A`, centralizado): linha própria **entre a barra de RPM e a `StatusStrip`/cards**, exibida somente quando `HudState.isActivelyRecording` (`isRecording && mode == Connected`).
- **LED de status de conexão (sem cápsula de texto):**
  - **Ao vivo (Bluetooth conectado na ECU):** LED **verde puro `#00E600`** com halo sutil (bem distinto do verde-água `#22E58B` usado nas métricas normais).
  - **Dados simulados / desconectado:** LED **cinza `#6B7785`**.
- **Botão `REC` (canto superior direito, ao lado da barra de RPM):**
  - Quadrado elegante (`#1B0B0B`, borda vermelha `#FF2A2A`) com **bolinha vermelha (`#FF2A2A`)** acima e texto **`REC`** abaixo.
  - Controla/indica a permissão de gravação dos dados reais de PID + GPS no SQLite local (em modo de simulação, **nenhum dado** é gravado no banco).
  - Em `Mode.Simulation` o botão fica com `alpha = 0.35` e **não clicável** (`enabled = mode != Simulation`); o estado ativo exibido usa `isActivelyRecording`.

### Boards de Referência no Penpot
1. **`09 · Splash · 3s`** — Tela de abertura e auto-conexão OBD2:
   - Fundo preto OLED puro (`#000000`), **ícone do OBD2 Scan** em branco (`#FFFFFF`) e apenas uma barra horizontal fina de carregamento.
   - Duração nominal: **3,0 s** (tenta conectar automaticamente no último dispositivo Bluetooth OBD2 salvo).
   - Fallback (1º uso ou falha): exibe botão discreto **`CONECTAR BLUETOOTH`** e link **`Entrar em simulação`**.
2. **`07 · HUD Direção · Cluster Racing`** — Tela 1 (`DIREÇÃO`):
   - Barra de RPM **branca** crescente no topo com marca amarela **`5.8 SHIFT`** e zona vermelha acima de `5.800 RPM`.
   - Palco central: **Velocidade (`km/h`, branco)** + **RPM (verde em faixa útil)**.
   - Asa esquerda: **Ponto / Avanço (`°`, branco, mín./máx.)**, **Arrefecimento (`°C`, verde — só o número, sem barra)** e **Carga do motor (`%`, branco + barra segmentada)**.
   - Asa direita: **Lambda (`B1S1`, verde + barra `POBRE | OK | RICA`)** e **Consumo instantâneo / médio (`km/L`, branco + `ZERAR`)**.
3. **`11 · HUD Mecânica · Rápido`** — Tela 2 (`MECÂNICA`):
   - **Ajustes de mistura (`STFT 0x06` / `LTFT 0x07`):** barras centradas no zero (`-25% TIRA` azul | `0%` verde | `+25% ADIC.` vermelho).
   - **Borboleta (`TPS 0x11`):** valor grande + barra crescente em cunha (`0% FECHADA → 100% WOT`).
   - **Sondas O2 (`0x14` pré-cat / `0x15` pós-cat):** barras de tensão narrowband (`V`) com faixas azul/verde/vermelha.
   - **`% Álcool` (`0x52`):** valor grande + barra dividida (**Etanol / Gasolina**).
   - **Pressão barométrica (`0x33`):** exibida em **`atm`** (`kPa ÷ 101,325`) com referência de altitude aproximada.
4. **`10 · HUD Sensores · Cluster Racing`** — Tela 3 (`SENSORES`):
   - Grade 4×4 com os **16 sensores do painel**: `0x0C`, `0x0D`, `0x04`, `0x11`, `0x0E`, `0x0B`, `0x0F`, `0x33`, `0x14`, `0x15`, `0x44`, `0x06/0x07`, `0x05`, `0x42`, `0x2F`, `0x52`.
5. **`08 · Configurações · Tema & Fundo`** — Tela 4 (`CONFIG`):
   - 6 presets de fundo (`Carbono #0A0D10`, `Preto OLED #000000`, `Grafite #14191E`, `Verde Cockpit #0D1514`, `Azul Noturno #0A111A`, `Modo Dia #E8EEF2`) + seletor **HEX personalizado**.
   - Ajuste do limite da **Shift Light** (`5.800 RPM` padrão) e contraste das bordas dos cards (`SUAVE` / `FORTE`).
   - Preferências persistidas localmente (DataStore / JSON) para alterar o visual sem recompilar.
6. **`06 · Shift Light · 5.800 RPM`** — Overlay de alerta em tela cheia:
   - Quando `RPM >= shiftLightRpm` (padrão **`5.800 RPM`**), pisca tela cheia **amarela (`#FFD600`)** com **`SHIFT`** gigante em preto (`#101617`), barra cheia e faixa inferior legível (`RPM`, `Velocidade`, `Arrefecimento`).

---

## 2. Requisito Obrigatório de Layout: Landscape Imersivo, Sem Quebra de Texto e Sem Scroll nas Telas de Direção

- **Full screen imersivo em `sensorLandscape`:** barras do sistema ocultadas (`enableEdgeToEdge` + `setDecorFitsSystemWindows(false)` + cutout `shortEdges` em API 28+ + `hideSystemBars()` com `BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE`) e orientação horizontal fixa compatível com ambos os lados do suporte veicular.
- **Zero scroll vertical** nas telas de telemetria (`DIREÇÃO`, `MECÂNICA`, `SENSORES`).
- **Proibição de quebra de linha nos cards:** todos os textos passam pelo wrapper `HudText` (em `Hud.kt`), que força internamente `maxLines = 1`, `softWrap = false` e `overflow = Ellipsis` (`Visible` é convertido em `Ellipsis`; os parâmetros `softWrap`/`maxLines` são ignorados), combinados com escalonamento tipográfico proporcional ao viewport horizontal (`BoxWithConstraints`).
- **`CONFIG` pode ter scroll vertical** (`verticalScroll`) para acomodar com folga os controles de tema, Shift Light e o painel técnico de **Diagnóstico do Adaptador OBD2 & Limites da ECU**.
- Em `CONFIG`, exibir:
  - **Adaptador OBD2:** nome, MAC salvo, versão ELM327 (`ATI`), protocolo (`ATDPN`), ECU selecionada e quantidade de PIDs suportados.
  - **Velocidade de leitura:** taxa real (`leit/s` / `Hz`), latência média e mínima/última (`ms/PID`).
  - **Limites da ECU / adaptador:** teto estimado de atualização (`1000 / minLatencyMs` e média) vs. taxa alvo somada dos PIDs ativos.
- Todas as telas devem respeitar `WindowInsets.safeDrawing` e algarismos tabulares (`fontFeatureSettings = "tnum"`).

---

## 3. Tipografia e Padrão Semântico de Cores

- **Fontes:** `Oxanium` (números grandes), `Chakra Petch` (títulos de mostradores e `SHIFT`), `JetBrains Mono` (unidades, PIDs, escalas e microcopy).
- **Barra de RPM:** segmentos ativos sempre em **branco (`#F2F7FA`)**, marca **`5.8 SHIFT`** em amarelo (`#FFD600`) e zona vermelha no topo.
- **Padrão semântico das métricas:**
  - **Azul (`#38BDF8`):** frio, cedo, abaixo do normal (ex.: motor frio, mistura pobre).
  - **Verde (`#22E58B`):** normal, dentro da condição ideal de uso.
  - **Branco (`#F2F7FA`):** valores sem nominal fixo (ex.: velocidade, consumo, ponto, carga, TPS, barométrica).
  - **Vermelho (`#FF4D42`):** acima do nominal / alerta.
  - **Amarelo (`#FFD600`):** exclusivo da **Shift Light**.
- **Regra automática de contraste WCAG 2.1:**
  - Todos os temas escuros passam em WCAG AA (`>= 4.5:1`).
  - Se o usuário escolher um fundo claro (ex.: `Modo Dia #E8EEF2`), o app **troca automaticamente** para a paleta de alto contraste para dia:
    - Texto principal: `#0E1419` (`18.54:1`)
    - Verde Dia: `#047857` (`5.48:1`)
    - Azul Dia: `#0369A1` (`5.93:1`)
    - Vermelho Dia: `#C81E1E` (`5.74:1`)
    - Muted Dia: `#475569` (`7.58:1`)

---

## 4. Persistência Obrigatória de Telemetria em SQLite (Padrão Android)

### Requisito de Negócio
- **Gravar exclusivamente conexões reais (`Mode.Connected`)**: todas as leituras de PID e GPS por timestamp são persistidas em um banco **SQLite** local no armazenamento interno privado do app quando conectado a um adaptador OBD2 real com `REC` ativo.
- **Modo de simulação NÃO grava no SQLite**: sessões em `Mode.Simulation` servem apenas para inspeção visual do painel e jamais criam registros em `telemetry_sessions`, `pid_samples`, `gps_samples` ou `telemetry_1hz`, mantendo a base 100% íntegra apenas com telemetria real do veículo.
- - Regra única: `HudState.isActivelyRecording = isRecording && mode == Mode.Connected`. `TelemetryService` (`TelemetryEngine`) **não abre sessão** em simulação (`simulate()` chama `closeRecordingSession()`; `openRecordingSession` retorna se `simulated` ou `mode != Connected`) e só envia amostras PID/GPS ao recorder quando `isActivelyRecording`.
- Sempre que `isActivelyRecording`, o indicador **`● GRAVANDO`** aparece entre a barra de RPM e a `StatusStrip`/cards.
- Por enquanto a gravação é **apenas local**; futuramente os dados serão enviados a uma instância remota para análise (o schema já nasce preparado para sincronização incremental).

### Diretório e Boas Práticas Android
- Localização: **`context.getDatabasePath("obd2_telemetry.db")`** (`/data/user/0/app.obd2scan/databases/obd2_telemetry.db`).
  - Armazenamento interno privado do app: **zero permissões de armazenamento** necessárias, protegido contra limpeza/alteração acidental por outros apps, gerenciado pelo ciclo de vida do Android e alinhado às diretrizes oficiais.
- Recomendação de implementação: **SQLite via Room** (ou `SQLiteOpenHelper` com `WAL` habilitado via `enableWriteAheadLogging()`).
- **Escrita fora da Main Thread:** fila assíncrona / buffer em `Dispatchers.IO` com flush em **batch/transação** (ex.: a cada `500 ms` ou `50` amostras) para não causar jank na UI nem adicionar latência ao loop de polling Bluetooth do ELM327.
- **Retenção/integridade:** índice por `(session_id, timestamp_ms)` e índice em `synced_at_ms` para futura fila de upload; nunca bloquear conexão/leitura caso o disco esteja cheio (falhar graciosamente e sinalizar no indicador `REC`).

### Schema Sugerido (pronto para upload futuro)

```sql
CREATE TABLE IF NOT EXISTS telemetry_sessions (
    id              TEXT PRIMARY KEY,       -- UUID v4 da sessão
    device_name     TEXT,                   -- Nome do adaptador Bluetooth
    device_address  TEXT,                   -- MAC Bluetooth salvo para auto-connect
    ecu_id          TEXT,                   -- Ex.: "7E8"
    protocol        TEXT,                   -- Resposta ATDPN
    simulated       INTEGER NOT NULL,       -- 0 = real, 1 = simulação
    started_at_ms   INTEGER NOT NULL,       -- Epoch UTC ms
    ended_at_ms     INTEGER,                -- Epoch UTC ms (NULL enquanto aberta)
    synced_at_ms    INTEGER                 -- NULL = pendente de upload futuro
);

CREATE TABLE IF NOT EXISTS pid_samples (
    id              INTEGER PRIMARY KEY AUTOINCREMENT,
    session_id      TEXT NOT NULL,
    timestamp_ms    INTEGER NOT NULL,       -- Epoch UTC ms da leitura
    pid_hex         TEXT NOT NULL,          -- Ex.: "0C", "0D", "05", "14"
    signal_name     TEXT NOT NULL,          -- Ex.: "RPM", "SPEED", "COOLANT"
    value           REAL NOT NULL,          -- Valor já decodificado
    unit            TEXT NOT NULL,          -- Ex.: "RPM", "km/h", "C", "V", "kPa"
    raw_hex         TEXT,                   -- Frame bruto opcional para auditoria
    synced_at_ms    INTEGER,                -- NULL = pendente de upload futuro
    FOREIGN KEY (session_id) REFERENCES telemetry_sessions(id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_pid_samples_session_time
    ON pid_samples(session_id, timestamp_ms);

CREATE INDEX IF NOT EXISTS idx_pid_samples_unsynced
    ON pid_samples(synced_at_ms) WHERE synced_at_ms IS NULL;

CREATE TABLE IF NOT EXISTS gps_samples (
    id              INTEGER PRIMARY KEY AUTOINCREMENT,
    session_id      TEXT NOT NULL,
    timestamp_ms    INTEGER NOT NULL,       -- Epoch UTC ms da fixação GPS
    latitude        REAL NOT NULL,
    longitude       REAL NOT NULL,
    altitude_m      REAL,
    speed_mps       REAL,
    bearing_deg     REAL,
    accuracy_m      REAL,
    synced_at_ms    INTEGER,
    FOREIGN KEY (session_id) REFERENCES telemetry_sessions(id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_gps_samples_session_time
    ON gps_samples(session_id, timestamp_ms);

-- Snapshot consolidado a cada 1 segundo (PIDs + GPS alinhados no tempo)
-- Ideal para leitura direta por segundo em análises futuras, sem perder o dado bruto.
CREATE TABLE IF NOT EXISTS telemetry_1hz (
    session_id      TEXT NOT NULL,
    second_epoch_s  INTEGER NOT NULL,       -- timestamp_ms / 1000
    rpm             REAL,
    speed_kmh       REAL,
    load_pct        REAL,
    tps_pct         REAL,
    advance_deg     REAL,
    coolant_c       REAL,
    intake_c        REAL,
    map_kpa         REAL,
    baro_kpa        REAL,
    stft_pct        REAL,
    ltft_pct        REAL,
    o2_pre_v        REAL,
    o2_post_v       REAL,
    lambda_target   REAL,
    module_v        REAL,
    fuel_level_pct  REAL,
    ethanol_pct     REAL,
    latitude        REAL,
    longitude       REAL,
    altitude_m      REAL,
    gps_speed_kmh   REAL,
    synced_at_ms    INTEGER,
    PRIMARY KEY (session_id, second_epoch_s),
    FOREIGN KEY (session_id) REFERENCES telemetry_sessions(id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_telemetry_1hz_unsynced
    ON telemetry_1hz(synced_at_ms) WHERE synced_at_ms IS NULL;
```

### Execução em Segundo Plano (`ForegroundService`)
- Para continuar coletando **OBD2 + GPS** e gravando no SQLite mesmo com o app **minimizado, usando Google Maps/Waze, ou com a UI/Activity fechada**, o motor de coleta (`ElmBluetooth` + `LocationManager` GPS + `TelemetryRecorder`) deve rodar em um **`ForegroundService`**:
  - `android:foregroundServiceType="connectedDevice|location"`
  - Notificação persistente discreta (`OBD2 Scan · Gravando telemetria`) com ação para parar a sessão.
  - A UI Jetpack Compose / `MainActivity` é apenas um observador leve via `StateFlow` — quando minimizada ou fechada, pode ser descarregada pelo Android sem interromper o log.
- Permissões necessárias no `AndroidManifest.xml`:
  - `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_CONNECTED_DEVICE`, `FOREGROUND_SERVICE_LOCATION`
  - `POST_NOTIFICATIONS` (Android 13+)
  - `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`

### Por que SQLite local?
- **SQLite com WAL** é a melhor escolha para gravação local no Android: embutido no OS (zero dependência externa), ACID/seguro contra queda de energia, altíssima performance de escrita em batch, e fácil de ler depois em Python (`sqlite3`/Pandas/DuckDB), DBeaver ou exportar para CSV/Parquet.
- Para o **upload futuro**, recomenda-se enviar lotes incrementais (onde `synced_at_ms IS NULL`) comprimidos em JSON/NDJSON ou Parquet.

### Persistência do Último Adaptador Bluetooth
- Salvar `device_name` e `device_address` (MAC) em **DataStore Preferences** (`app_preferences`) ao conectar com sucesso.
- Ao abrir o app (tela **Splash de 3 s**), tentar reconectar automaticamente ao dispositivo salvo.
