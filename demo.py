import argparse
from time import sleep
from obdcore import Core, Simulator, ELM327
p=argparse.ArgumentParser()
p.add_argument("--port")
p.add_argument("--baudrate",type=int,default=38400)
args=p.parse_args()
# Sem uma porta serial informada, usa as respostas do simulador.
c=Core(ELM327(args.port,args.baudrate) if args.port else Simulator())
try:
    print(c.connect())
    print("PIDs:", [(x.ecu,f"{x.number:02X}") for x in sorted(c.catalog)])
    print("Discovery warnings:",c.discovery_warnings)
    # Solicita atualizações de rotação (0C) e velocidade (0D) a cada 0,2 s.
    c.subscribe("demo",{x:.2 for x in c.catalog if x.number in (12,13)})
    for _ in range(5):
        sleep(.3)
        # Exibe as últimas amostras coletadas pela thread de consulta.
        seq,samples=c.snapshot()
        print(seq, [(x.ecu,f"{x.number:02X}",s.value,s.unit,s.status,round(s.age_ms or 0)) for x,s in sorted(samples.items())])
finally:
    c.close()
