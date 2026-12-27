# 🚗 OBD2 Scanner

**Núcleo de aquisição de dados automotivos em Python, pensado para alimentar um futuro painel de telemetria.**

`Python 3.10+` · `OBD2 Mode 01` · `ELM327 serial` · `v0.1.0`

> **Estado do projeto:** protótipo funcional em simulação. O protocolo usado pelo carro ainda precisa ser confirmado com um adaptador real.

[Finalidade](#-finalidade) · [Como funciona](#-como-funciona) · [Executar](#-executar) · [Capturar respostas](#-capturar-respostas) · [Integrar uma interface](#-integrar-uma-interface)

## 🎯 Finalidade

O projeto é a base de um scanner automotivo próprio. A ideia é conectar um adaptador OBD2, identificar o protocolo selecionado pelo ELM327 e descobrir quais parâmetros cada central eletrônica do veículo (ECU) anuncia no **Mode 01**, serviço de leitura de dados atuais.

Cada parâmetro é identificado por um **PID**, como `0x0C` para rotação do motor e `0x0D` para velocidade. Como várias ECUs podem responder ao mesmo PID, o catálogo identifica cada entrada pelo par **ECU + PID**. Isso permite que uma futura interface monte uma lista de sensores a partir das respostas do veículo.

## ⚙️ Como funciona

```mermaid
flowchart LR
    V["Veículo e ECUs"] <--> E["ELM327 serial"]
    E <--> C["Core OBD2"]
    S["Simulador"] <--> C
    C --> M["Cache em memória"]
    M --> A["Demo ou futura interface"]
```

1. **Descoberta.** O Core consulta os mapas de suporte do Mode 01 (`0100`, `0120`, `0140` etc.). Cada ECU indica se há outro bloco para consultar. Mapas ausentes ou inválidos são sinalizados em `discovery_warnings`.
2. **Aquisição.** Uma thread envia as consultas em sequência. Uma consulta pode atualizar dados de várias ECUs. Todos os PIDs do catálogo têm um período-alvo padrão de 5 segundos, e consumidores podem solicitar atualizações mais frequentes.
3. **Decodificação.** O Core converte 15 PIDs comuns em valores com unidade, incluindo rotação, velocidade, temperatura e tensão. PIDs sem decodificador continuam acessíveis como bytes brutos.
4. **Leitura.** A aplicação consulta o cache em memória enquanto o Core conversa com o veículo. Cada amostra inclui estado, idade e latência da última tentativa. Se uma ECU deixa de responder, o último dado recebido continua disponível com o estado da falha.

Os períodos de atualização são metas. A taxa efetiva depende da latência do adaptador, das respostas das ECUs e da quantidade de PIDs consultados. Por padrão, há um intervalo mínimo de 50 ms entre inícios de requisições.

## 🚀 Executar

Rode os comandos na raiz do projeto com **Python 3.10 ou superior**.

### 🧪 Com o simulador

```bash
python demo.py
```

O simulador reproduz duas ECUs e funciona sem adaptador ou dependências externas. A demonstração mostra o protocolo, os PIDs encontrados e as últimas amostras. Ela pede atualizações mais frequentes para rotação e velocidade.

### 🔌 Com um ELM327

Com o veículo estacionado e a ignição ligada, use a porta serial do adaptador:

```bash
python -m pip install -e ".[hardware]"
python demo.py --port COM3 --baudrate 38400
```

Substitua `COM3` pela porta do adaptador, como `/dev/ttyUSB0` no Linux. Ajuste `--baudrate` se o adaptador usar outra velocidade. O driver usa ELM327 com porta serial, como USB ou Bluetooth clássico (SPP).

### ✅ Testes

```bash
python -m unittest discover -s tests -v
```

A suíte verifica mapas de suporte, conversão de RPM, interpretação de quadros CAN e respostas legadas, descoberta de PIDs e acesso ao cache.

## 📋 Capturar respostas

Use o [script de captura](capture_obd.py) para registrar o catálogo e uma rodada de amostras em **JSONL**, com um evento por linha.

```bash
# Captura com o adaptador
python capture_obd.py --port COM3

# Captura simulada
python capture_obd.py --simulate --output captura-obd.jsonl
```

O script exibe o caminho do arquivo criado. Com hardware, o relatório também registra os comandos enviados ao ELM327, suas respostas brutas e a latência. Use `--output` para escolher onde salvar o relatório e `--seconds` para ajustar o limite da coleta após a descoberta.

## 🧩 Integrar uma interface

O Core expõe uma API Python local. Em uma interface gráfica, execute `connect()` fora da thread de renderização e use `get()` ou `snapshot()` para ler os dados que já chegaram.

```python
from time import sleep

from obdcore import Core, Simulator

core = Core(Simulator())
try:
    core.connect()

    # Usa o catálogo descoberto para selecionar os PIDs de rotação.
    rpm = {pid: 0.2 for pid in core.catalog if pid.number == 0x0C}
    core.subscribe("painel", rpm)

    # No painel, chame snapshot() a cada atualização da tela.
    for _ in range(3):
        sleep(0.3)
        sequencia, amostras = core.snapshot()
        for pid in rpm.keys() & amostras.keys():
            amostra = amostras[pid]
            print(sequencia, pid, amostra.value, amostra.unit, amostra.status, amostra.age_ms)
finally:
    core.close()
```

| API | Função |
| --- | --- |
| `connect()` | Abre a sessão, descobre o protocolo e os PIDs e inicia a aquisição. |
| `protocol`, `catalog`, `discovery_warnings`, `state` | Expõem os metadados e o estado da sessão. |
| `subscribe(consumer, {pid: segundos})` | Solicita períodos de atualização. O Core usa o menor período pedido por número de PID. |
| `unsubscribe(consumer)` | Remove a assinatura do consumidor. A aquisição padrão continua. |
| `get(pid)` | Retorna a última amostra ou `None` antes da primeira aquisição. |
| `snapshot()` | Retorna a sequência do cache e uma cópia do mapa de amostras. |
| `close()` | Encerra a aquisição, fecha o transporte e limpa o cache. |

Para indicar se um valor está atual, apresente `status` junto com `age_ms`. O `timestamp` representa a hora em que o Core recebeu a resposta.

## 📁 Estrutura

| Arquivo | Responsabilidade |
| --- | --- |
| [`obdcore/core.py`](obdcore/core.py) | Descoberta, agendamento, decodificação e cache. |
| [`obdcore/elm.py`](obdcore/elm.py) | Comunicação serial com o ELM327 e interpretação das respostas. |
| [`obdcore/simulator.py`](obdcore/simulator.py) | Simulação de duas ECUs. |
| [`demo.py`](demo.py) | Demonstração de aquisição e leitura do cache no terminal. |
| [`capture_obd.py`](capture_obd.py) | Registro de catálogo, amostras e respostas do adaptador em JSONL. |
| [`tests/test_core.py`](tests/test_core.py) | Testes automatizados do núcleo e dos parsers. |

## 🛠️ Escopo e próximos passos

- A versão atual realiza **somente leitura pelo Mode 01** e cobre os PIDs anunciados pelas ECUs que responderam à descoberta. Leitura ou limpeza de códigos de falha (DTCs), atuação, codificação, UDS e diagnósticos específicos de fabricantes estão fora desse escopo.
- O driver possui parsers para CAN de 11 e 29 bits, ISO-TP básico e respostas legadas. A compatibilidade com veículos e adaptadores reais ainda precisa ser validada. BLE e Wi-Fi estão fora do transporte atual.
- A reconexão é manual. Após um timeout serial, o driver fecha a porta. Para iniciar uma nova sessão na mesma instância, chame `close()` e depois `connect()`.
- A próxima etapa é capturar respostas reais de um veículo e medir a latência e a taxa efetiva de leitura. A escolha da plataforma do painel ainda está em aberto.

## 📚 Referências

- [Datasheet do ELM327](https://www.elmelectronics.com/wp-content/uploads/2017/01/ELM327DS.pdf)
- [Tabela de PIDs OBD2 e escalas](https://www.csselectronics.com/pages/obd2-pid-table-on-board-diagnostics-j1979)
- [Documentação do ISO-TP no kernel Linux](https://docs.kernel.org/networking/iso15765-2.html)
