# OBD2 Scan

Painel Android para ler PIDs OBD2 e plotar a telemetria do veículo em tempo real. O app se conecta a um adaptador ELM327 por Bluetooth clássico (SPP/RFCOMM), consulta a central eletrônica (ECU) e exibe as leituras em barras, escalas e indicadores numéricos.

## Painel ao vivo

O painel abre em tela cheia na horizontal. Deslize para os lados para mudar de tela.

| Tela | O que você pode acompanhar |
| --- | --- |
| **Direção** | Rotação, velocidade, avanço da ignição, temperatura do líquido de arrefecimento, carga do motor, lambda e consumo. |
| **Direção · Pedal** | Painel de direção com uma barra lateral que mostra a abertura da borboleta (TPS). |
| **Mecânica** | Correções de combustível de curto e longo prazo, sondas de oxigênio, teor de etanol e pressão barométrica. |
| **Sensores** | Grade de leituras individuais, com valor e unidade. |
| **Config** | Cores e contraste do painel, posição do mostrador de RPM, limite do alerta de troca de marcha e dados da conexão. |

Na conexão, o app identifica o protocolo e descobre quais PIDs do **Modo 01** a ECU informa como disponíveis. Cada sinal tem seu próprio intervalo de consulta. Em **Config**, você pode ver a versão do adaptador, a ECU selecionada, a quantidade de PIDs suportados e ativos, a taxa de leitura e a latência. Leituras ausentes ou desatualizadas aparecem como **—**.

O consumo em km/L depende de leituras de velocidade e vazão de combustível. A luz de troca de marcha depende de leituras recentes de rotação, velocidade e marcha engatada, além do limite configurado.

## Conectar ao veículo

1. Com o veículo estacionado e a ignição ligada, ligue um ELM327 com suporte a Bluetooth clássico (SPP) à tomada OBD2 e pareie o adaptador nos ajustes de Bluetooth do Android.
2. Abra o app, toque em **CONECTAR BLUETOOTH**, autorize o acesso a dispositivos próximos se solicitado e selecione o adaptador pareado.
3. Aguarde a descoberta dos PIDs. Na próxima abertura, o app tenta reconectar ao último adaptador salvo.

Para conhecer o painel sem veículo ou adaptador, escolha **Entrar em simulação** na tela inicial.

## Gravar uma sessão

Com o veículo conectado, use **REC** para controlar a gravação. O app salva as sessões e as amostras OBD2 em um banco SQLite no aparelho. Com a permissão de localização, a sessão também pode incluir posição, altitude e velocidade de GPS. O banco mantém as amostras individuais e uma série consolidada por segundo.

O serviço de telemetria mantém a coleta ativa com o app minimizado. Para encerrar a conexão e a gravação, use **ENCERRAR APLICATIVO** em **Config**. As leituras do simulador são apenas para visualização.

## Como a telemetria é implementada

O app usa corrotinas e fluxos de Kotlin para ligar a comunicação Bluetooth ao núcleo de telemetria e atualizar o painel.

```mermaid
flowchart LR
    ELM[ELM327] <-->|Bluetooth RFCOMM| BT[ElmBluetooth]
    BT -->|Flow de ElmEvent| CORE[TelemetryEngine]
    CORE -->|StateFlow de HudState| VM[HudViewModel]
    VM --> HUD[Painel Compose]
    CORE -->|REC ativo| DB[(SQLite)]
```

- **Ponte Bluetooth.** `TelemetryEngine.connect(device)` cria o socket RFCOMM e inicia a coleta de `ElmBluetooth.events()` em uma corrotina. O fluxo executa a comunicação em `Dispatchers.IO`. Internamente, `command()` envia os comandos AT e recebe as respostas do ELM327, enquanto `request()` consulta os PIDs do Modo 01.
- **Interpretação das respostas.** `ElmProtocol.responses()` extrai os bytes do PID e agrupa as respostas por ECU. `ElmProtocol.supported()` converte os mapas de bits em conjuntos de PIDs. Para cada sinal consultado, `Signal.decode()` converte os bytes em um valor na unidade do sinal.
- **API interna entre a ponte e o núcleo.** `events()` devolve um `Flow<ElmEvent>`, cujo contrato tem dois eventos. `Connected` informa a ECU, o protocolo, a versão do adaptador, as contagens de PIDs e a taxa-alvo. `Sample` entrega o sinal, uma leitura quando disponível e a latência da consulta. A leitura contém o valor decodificado, o instante da coleta e os bytes originais em hexadecimal. Por exemplo, para medir a rotação, a ponte envia `010C` e `Signal.decode()` calcula o RPM com `(256 × A + B) / 4`, usando os dois bytes da resposta.
- **Estado e atualização do painel.** `TelemetryEngine` consome os eventos e guarda a última leitura de cada sinal. Entre consultas, o painel usa essa amostra enquanto ela estiver válida. `SessionStatistics.snapshot()` filtra as amostras por idade e calcula indicadores como o consumo instantâneo e médio. O núcleo publica o estado em `StateFlow<HudState>`, que o `HudViewModel` repassa ao Compose para atualizar os mostradores. No modo de simulação, `simulatedReadings()` gera valores para esse mesmo fluxo de atualização do painel.

## Compilar

O app requer **Android 6.0 (API 23) ou superior**. Para compilar, abra a pasta `android/` no Android Studio com **JDK 17** e a **plataforma Android SDK 36**. No Windows, execute a partir da raiz do repositório.

```powershell
Set-Location .\android
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug
```

O APK de depuração é gerado em `android/app/build/outputs/apk/debug/app-debug.apk`.

Para detalhes do fluxo de leitura, da interface e do banco local, consulte a [documentação técnica do app](android/docs/README.md).
