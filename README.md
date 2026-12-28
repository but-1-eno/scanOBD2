# OBD2 Scan

O **OBD2 Scan** é um app Android para ler PIDs OBD2 e plotar os valores em tempo real num painel automotivo. O app se conecta à central eletrônica do veículo (ECU) por meio de um adaptador ELM327 com Bluetooth clássico (SPP/RFCOMM) e exibe dados como rotação, velocidade, temperaturas e carga do motor.

## O painel

A interface usa Kotlin, Jetpack Compose e Material 3. O painel abre em tela cheia, na horizontal. Deslize para os lados para navegar entre as telas.

| Tela | O que mostra |
| --- | --- |
| **Direção** | RPM, velocidade, avanço da ignição, temperatura do motor, carga, lambda e consumo, conforme os dados disponíveis. |
| **Direção · Pedal** | Mostradores de direção com uma barra lateral para a posição da borboleta (TPS). |
| **Mecânica** | Correções de combustível de curto e longo prazo, TPS, sondas de oxigênio, teor de etanol e pressão barométrica. |
| **Sensores** | Grade com leituras individuais e suas unidades. |
| **Config** | Tema, contraste, orientação do mostrador de RPM, limite do alerta de troca de marcha e diagnóstico da comunicação. |

## O que o Kotlin faz

1. **Conecta e descobre os PIDs.** A `MainActivity` lista os adaptadores já pareados, e o `TelemetryEngine` tenta reconectar ao último adaptador salvo ao abrir o app. O `ElmBluetooth` inicializa o ELM327, identifica o protocolo e consulta os mapas de suporte do Modo 01 para descobrir quais PIDs a ECU anuncia.
2. **Lê e interpreta os dados.** O `ElmBluetooth` agenda as consultas de acordo com o intervalo de cada sensor. O `ElmProtocol` interpreta as respostas, e `Telemetry.kt` converte os bytes em valores com unidades, como RPM, km/h, °C e kPa. O diagnóstico mostra a taxa de leitura e a latência observadas.
3. **Atualiza os mostradores.** O `HudViewModel` fornece o estado ao Compose, que atualiza barras, escalas e valores numéricos. Leituras indisponíveis ou desatualizadas aparecem como **—**. O cálculo de consumo em km/L depende de leituras válidas de velocidade e vazão de combustível.
4. **Coleta e grava em segundo plano.** O `TelemetryService` mantém a coleta ativa com o app minimizado e usa a localização do Android quando autorizada. Com o veículo conectado e a função **REC** ativa, `TelemetryDatabase.kt` registra sessões, amostras de PIDs e localização no SQLite local e consolida os dados disponíveis por segundo.

## Como usar

1. Pareie um ELM327 com suporte a **Bluetooth clássico SPP** nos ajustes do Android.
2. Com o veículo estacionado e a ignição ligada, abra o app, toque em **Conectar Bluetooth**, conceda a permissão solicitada e escolha o adaptador.
3. Aguarde a descoberta dos PIDs. As métricas exibidas dependem dos dados que a ECU disponibiliza no Modo 01.

Para explorar o painel sem hardware, selecione **Entrar em simulação** na tela inicial. Nesse modo, o app exibe valores gerados localmente e a gravação fica desativada.

## Compilar o app

Abra a pasta `android/` no Android Studio com **JDK 17** e a **plataforma Android SDK 36**. O app roda no Android 6.0 (API 23) ou superior. Para compilar e verificar pelo PowerShell, execute a partir da raiz do repositório.

```powershell
Set-Location .\android
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug
```

O APK de depuração fica em `android/app/build/outputs/apk/debug/app-debug.apk` e pode ser instalado pelo Android Studio ou pelo ADB.

A documentação interna detalha a arquitetura, o protocolo e o armazenamento. [Documentação técnica do Android](android/docs/README.md)
