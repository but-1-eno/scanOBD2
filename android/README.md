# OBD2 Scan para Android

Aplicativo Kotlin e Jetpack Compose. A tela inicial abre em simulação e se reorganiza de acordo com o espaço disponível, em retrato e paisagem. O scanner Python continua na raiz do repositório.

## Compilar

Use JDK 17 e Android SDK com a plataforma API 36. Abra esta pasta no Android Studio ou rode no PowerShell:

```powershell
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug
```

O APK de depuração fica em `app/build/outputs/apk/debug/app-debug.apk`.

## Conectar

1. Pareie o adaptador com o telefone nos ajustes de Bluetooth.
2. Abra o painel, toque em **Conectar Bluetooth**, conceda a permissão solicitada e selecione o dispositivo pareado, por exemplo **OBDII**.
3. Os valores disponíveis aparecem quando a ECU responde. Leituras sem suporte ou desatualizadas aparecem como **—**.

O aplicativo lê PIDs OBD2 do Modo 01 pela porta serial Bluetooth clássica (SPP/RFCOMM). O nome “OBDII” pode aparecer também em adaptadores BLE. Esta versão precisa de um adaptador que ofereça SPP. 

Os extremos de avanço usam amostras válidas da sessão. **Zerar médias** reinicia os acumuladores de consumo. O consumo em km/L depende de a ECU fornecer velocidade e vazão de combustível.
