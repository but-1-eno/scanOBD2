from time import sleep
from .core import ProtocolInfo

class Simulator:
    """Simula duas ECUs para executar o scanner sem um adaptador físico."""

    def __init__(self, latency=.01):
        self.latency=latency
        self.pids={"7E8":{5:b"\x82",12:b"\x1A\xF8",13:b"\x00",66:b"\x36\xB0"},
                   "7E9":{13:b"\x00", 17:b"\x13"}}
    def connect(self):
        return ProtocolInfo("6","ISO 15765-4 CAN 11/500 (simulated)","CAN")
    def request(self,pid):
        sleep(self.latency)
        out={}
        for ecu,values in self.pids.items():
            if pid%32==0:
                # Monta um mapa de suporte por ECU para o bloco consultado.
                bits=0
                for n in values:
                    if pid<n<pid+32:
                        bits|=1<<(32-(n-pid))
                    elif n>=pid+32:
                        # O último bit indica que a descoberta deve consultar outro bloco.
                        bits|=1
                if bits:
                    out[ecu]=bits.to_bytes(4,"big")
            elif pid in values:
                out[ecu]=values[pid]
        return out
    def close(self): pass
