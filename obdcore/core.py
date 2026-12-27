from __future__ import annotations
from dataclasses import dataclass
from threading import Thread, Event, RLock
from time import monotonic, time
from typing import Protocol

@dataclass(frozen=True)
class ProtocolInfo:
    id: str
    name: str
    family: str

@dataclass(frozen=True, order=True)
class PID:
    # O mesmo número de PID pode ser respondido por mais de uma ECU.
    ecu: str
    number: int

@dataclass(frozen=True)
class Sample:
    raw: bytes | None
    value: float | None
    unit: str | None
    timestamp: float | None
    received_monotonic: float | None
    latency_ms: float
    status: str

    @property
    def age_ms(self):
        # O relógio monotônico evita que ajustes na hora do sistema afetem a idade.
        return None if self.received_monotonic is None else (monotonic()-self.received_monotonic)*1000

class Transport(Protocol):
    def connect(self) -> ProtocolInfo: ...
    def request(self, pid: int) -> dict[str, bytes]: ...
    def close(self) -> None: ...

# PIDs do modo 01. Cada entrada tem tamanho em bytes, fator, deslocamento e unidade.
# PIDs sem entrada continuam disponíveis como bytes brutos na amostra.
DECODERS = {
    0x04: (1, 100/255, 0, "%"),
    0x05: (1, 1, -40, "°C"),
    0x06: (1, 100/128, -100, "%"),
    0x07: (1, 100/128, -100, "%"),
    0x0B: (1, 1, 0, "kPa"),
    0x0C: (2, .25, 0, "rpm"),
    0x0D: (1, 1, 0, "km/h"),
    0x0E: (1, .5, -64, "°"),
    0x0F: (1, 1, -40, "°C"),
    0x10: (2, .01, 0, "g/s"),
    0x11: (1, 100/255, 0, "%"),
    0x2F: (1, 100/255, 0, "%"),
    0x42: (2, .001, 0, "V"),
    0x5C: (1, 1, -40, "°C"),
    0x5E: (2, .05, 0, "L/h"),
}

def decode(pid: int, raw: bytes):
    if pid not in DECODERS:
        return None, None
    size, factor, offset, unit = DECODERS[pid]
    if len(raw) != size:
        raise ValueError("invalid PID payload length")
    return int.from_bytes(raw, "big") * factor + offset, unit

def bitmap(base: int, raw: bytes) -> set[int]:
    if len(raw) != 4:
        raise ValueError("support bitmap must have four bytes")
    bits = int.from_bytes(raw, "big")
    # O bit mais significativo indica base + 1. O último indica base + 32.
    return {base + i for i in range(1, 33) if bits & (1 << (32-i)) and base+i <= 255}

class Core:
    """Controla o transporte e oferece aos consumidores leituras em memória."""
    def __init__(self, transport: Transport, min_interval=.05):
        if min_interval <= 0:
            raise ValueError("positive interval required")
        self.transport = transport
        self.min_interval = min_interval
        self.protocol = None
        self.catalog = frozenset()
        self.discovery_warnings = ()
        self._lock = RLock()
        self._stop = Event()
        self._wake = Event()
        self._worker = None
        self._samples = {}
        self._subscriptions = {}
        self._due = {}
        self._failures = {}
        self._sequence = 0
        self.state = "disconnected"

    def connect(self):
        if self._worker is not None or self.state != "disconnected":
            raise RuntimeError("close existing session first")
        self.state = "discovering"
        try:
            protocol = self.transport.connect()
            first = self.transport.request(0)
            if not first:
                raise RuntimeError("no positive Mode 01 support response")
            catalog, warnings = set(), []
            responses = first
            expected = set(first)
            # Cada mapa cobre 32 PIDs. Só seguimos com as ECUs que anunciam outro mapa.
            for base in range(0, 0x100, 32):
                following = set()
                for ecu in expected:
                    try:
                        supported = bitmap(base, responses[ecu])
                    except (ValueError, KeyError):
                        warnings.append(f"{ecu}: missing/invalid bitmap {base:02X}")
                        continue
                    # Os múltiplos de 32 identificam mapas de suporte.
                    catalog.update(PID(ecu,p) for p in supported if p % 32)
                    if base+32 in supported:
                        following.add(ecu)
                if not following or base == 0xE0:
                    break
                expected = following
                try:
                    responses = self.transport.request(base+32)
                except (OSError, TimeoutError, ValueError) as exc:
                    warnings.append(f"bitmap {base+32:02X}: {exc}")
                    break
            if not catalog:
                raise RuntimeError("no data PIDs discovered")
            with self._lock:
                self.protocol = protocol
                self.catalog = frozenset(catalog)
                self.discovery_warnings = tuple(warnings)
                self._samples = {}
                # A assinatura padrão mantém todos os PIDs descobertos em atualização.
                self._subscriptions = {"default": {p: 5.0 for p in catalog}}
                self._due = {p.number: 0.0 for p in catalog}
                self._failures = {}
                self._sequence += 1
                self.state = "ready"
            self._stop.clear()
            self._worker = Thread(target=self._run, daemon=True)
            self._worker.start()
            return protocol
        except BaseException:
            self.transport.close()
            self.state = "disconnected"
            raise

    def subscribe(self, consumer: str, rates: dict[PID, float]):
        """Registra intervalos desejados, em segundos, entre consultas aos PIDs."""
        if consumer == "default":
            raise ValueError("reserved consumer")
        if any(p not in self.catalog or not (.05 <= s <= 3600) for p,s in rates.items()):
            raise ValueError("unknown PID or invalid period")
        with self._lock:
            self._subscriptions[consumer] = dict(rates)
            for p in rates:
                self._due[p.number] = min(self._due.get(p.number, 0), monotonic())
        self._wake.set()

    def unsubscribe(self, consumer):
        if consumer == "default":
            raise ValueError("reserved consumer")
        with self._lock:
            self._subscriptions.pop(consumer, None)
        self._wake.set()

    def snapshot(self):
        """Retorna a versão do cache e uma cópia do mapa de amostras imutáveis."""
        with self._lock:
            return self._sequence, dict(self._samples)

    def get(self, pid: PID):
        with self._lock:
            return self._samples.get(pid)

    def _run(self):
        while not self._stop.is_set():
            with self._lock:
                periods = {}
                # Uma consulta pode receber respostas de várias ECUs. Para cada número
                # de PID, usamos o menor intervalo solicitado pelos consumidores.
                for rates in self._subscriptions.values():
                    for p, period in rates.items():
                        periods[p.number] = min(period, periods.get(p.number, period))
                now = monotonic()
                number = min(periods, key=lambda p: (self._due[p], p))
                wait = max(0, self._due[number] - now)
            if wait:
                self._wake.wait(wait)
                self._wake.clear()
                continue
            started = monotonic()
            # A consulta usa o transporte fora do lock, deixando o cache acessível.
            try:
                replies = self.transport.request(number)
                failure = "no_data"
            except (OSError, ValueError, TimeoutError):
                replies, failure = {}, "transport_error"
            end = monotonic()
            with self._lock:
                if replies:
                    self.state = "ready"
                elif failure == "transport_error":
                    self.state = "degraded"
                for p in self.catalog:
                    if p.number != number:
                        continue
                    old = self._samples.get(p)
                    if p.ecu in replies:
                        raw = replies[p.ecu]
                        try:
                            value, unit = decode(number, raw)
                            sample = Sample(raw, value, unit, time(), end, (end-started)*1000, "ok")
                        except ValueError:
                            sample = Sample(raw, None, None, time(), end, (end-started)*1000, "invalid_payload")
                    else:
                        # Preserva o último valor recebido e registra a falha atual.
                        sample = Sample(old.raw if old else None, old.value if old else None,
                            old.unit if old else None, old.timestamp if old else None,
                            old.received_monotonic if old else None, (end-started)*1000, failure)
                    self._samples[p] = sample
                # Sem respostas, aumenta a espera entre tentativas até 30 segundos.
                count = 0 if replies else self._failures.get(number,0)+1
                self._failures[number] = count
                self._due[number] = end + max(periods[number], min(30, 2**min(count,5)) if count else 0)
                self._sequence += 1
            self._stop.wait(max(0, self.min_interval-(monotonic()-started)))

    def close(self):
        self._stop.set()
        self._wake.set()
        # Aguarda a thread sair antes de fechar o transporte que ela usa.
        if self._worker:
            self._worker.join()
            self._worker = None
        self.transport.close()
        with self._lock:
            self._samples = {}
            self.catalog = frozenset()
            self.protocol = None
            self.state = "disconnected"
            self._sequence += 1
