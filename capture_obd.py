"""Registra uma rodada de leitura dos PIDs anunciados pelo veículo."""

import argparse
import json
from dataclasses import asdict
from datetime import datetime, timezone
from pathlib import Path
from threading import Lock
from time import monotonic, sleep

from obdcore import Core, ELM327, Simulator


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    source = parser.add_mutually_exclusive_group(required=True)
    source.add_argument("--port", help="Porta serial do ELM327, por exemplo COM3")
    source.add_argument("--simulate", action="store_true")
    parser.add_argument("--baudrate", type=int, default=38400)
    parser.add_argument("--seconds", type=int, default=60,
                        help="Limite da coleta após descobrir os PIDs")
    parser.add_argument("--output", type=Path, help="Caminho de um novo arquivo JSONL")
    args = parser.parse_args()
    if args.seconds <= 0:
        parser.error("--seconds deve ser maior que zero")

    stamp = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%S%fZ")
    output = args.output or Path(__file__).resolve().parent / "codex-files" / f"obd-{stamp}.jsonl"
    try:
        output.parent.mkdir(parents=True, exist_ok=True)
        log = output.open("x", encoding="utf-8", buffering=1)
    except OSError as exc:
        parser.exit(1, f"Falha ao abrir o arquivo de captura: {exc}\n")

    log_lock = Lock()

    def record(event, **fields):
        entry = {"time": datetime.now(timezone.utc).isoformat(), "event": event, **fields}
        with log_lock:
            log.write(json.dumps(entry, ensure_ascii=False) + "\n")

    def trace(command, raw, latency_ms, error):
        record("elm", command=command, response=raw.decode("ascii", errors="replace"),
               response_hex=raw.hex().upper(), latency_ms=round(latency_ms, 2), error=error)

    transport = Simulator() if args.simulate else ELM327(args.port, args.baudrate, trace=trace)
    core = Core(transport, min_interval=0.1)
    print(f"Arquivo de captura: {output}", flush=True)
    with log:
        record("start", simulated=args.simulate, port=args.port, baudrate=args.baudrate)
        try:
            protocol = core.connect()
            catalog = sorted(core.catalog)
            warnings = core.discovery_warnings
            deadline = monotonic() + args.seconds
            _, samples = core.snapshot()
            while len(samples) < len(catalog) and monotonic() < deadline:
                sleep(0.05)
                _, samples = core.snapshot()
        except (OSError, RuntimeError, ImportError, ValueError, KeyboardInterrupt) as exc:
            record("error", kind=type(exc).__name__, message=str(exc))
            print(f"Captura interrompida: {str(exc) or type(exc).__name__}")
            return 1
        finally:
            core.close()

        record("catalog", protocol=asdict(protocol), warnings=warnings,
               pids=[{"ecu": pid.ecu, "pid": f"{pid.number:02X}"} for pid in catalog])
        for pid in catalog:
            sample = samples.get(pid)
            fields = {"status": "not_polled"}
            if sample is not None:
                fields = dict(status=sample.status, value=sample.value, unit=sample.unit,
                              raw=sample.raw.hex().upper() if sample.raw is not None else None,
                              timestamp=sample.timestamp, latency_ms=sample.latency_ms)
            record("sample", ecu=pid.ecu, pid=f"{pid.number:02X}", **fields)

    received = sum(sample.status == "ok" for sample in samples.values())
    print(f"{len(catalog)} entradas no catálogo, {len(samples)} consultadas, {received} com resposta válida.")
    return 0 if len(samples) == len(catalog) else 1


if __name__ == "__main__":
    raise SystemExit(main())
