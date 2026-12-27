"""Comunicação serial com o ELM327, com respostas identificadas por ECU.

A validação em hardware está pendente.
"""
import re
from time import monotonic
from .core import ProtocolInfo

FAMILIES = {"1":"J1850 PWM","2":"J1850 VPW","3":"ISO 9141-2",
            "4":"KWP2000","5":"KWP2000","6":"CAN","7":"CAN","8":"CAN","9":"CAN"}

def parse_can(text, pid, extended=False):
    """Lê quadros ISO-TP de uma saída CAN com cabeçalhos habilitados."""
    result, pending = {}, {}
    width = 8 if extended else 3
    for line in text.splitlines():
        s = re.sub(r'\s+', '', line).upper()
        if not re.fullmatch(r'[0-9A-F]+', s) or len(s) <= width:
            continue
        ecu = s[:width]
        try:
            frame = bytes.fromhex(s[width:])
        except ValueError:
            continue
        if not frame:
            continue
        typ = frame[0] >> 4
        if typ == 0:
            # Em um quadro único, o nibble inferior indica o tamanho dos dados.
            n = frame[0]&15
            if not 0 < n <= len(frame)-1:
                continue
            payload = frame[1:1+n]
        elif typ == 1 and len(frame)>=3:
            # O primeiro quadro informa o tamanho total. Guardamos os dados por ECU.
            length = ((frame[0]&15)<<8)|frame[1]
            pending[ecu] = (length, bytearray(frame[2:]), 1)
            continue
        elif typ == 2 and ecu in pending:
            # Confere a sequência antes de anexar os dados do quadro consecutivo.
            length, buf, seq = pending[ecu]
            if frame[0]&15 != seq:
                del pending[ecu]
                continue
            buf.extend(frame[1:])
            if len(buf)<length:
                pending[ecu]=(length,buf,(seq+1)%16)
                continue
            payload=bytes(buf[:length])
            del pending[ecu]
        else:
            continue
        # 0x41 indica uma resposta positiva ao modo 01, seguida do PID consultado.
        if payload[:2] == bytes((0x41,pid)):
            result[ecu]=payload[2:]
    return result

def parse_legacy(text, pid, checksum=True):
    result={}
    for line in text.splitlines():
        s=re.sub(r'\s+', '', line).upper()
        if not re.fullmatch(r'(?:[0-9A-F]{2}){5,}',s):
            continue
        b=bytes.fromhex(s)
        # O terceiro byte do cabeçalho identifica a ECU de origem.
        # Com checksum habilitado, o último byte fica fora dos dados.
        payload=b[3:-1] if checksum else b[3:]
        if payload[:2]==bytes((0x41,pid)):
            result[f"{b[2]:02X}"]=payload[2:]
    return result

class ELM327:
    def __init__(self, port, baudrate=38400, timeout=2.0, *, trace=None):
        self.port, self.baudrate, self.timeout = port, baudrate, timeout
        self.trace=trace
        self.serial=None
        self.info=None
        self._initial=None

    def _command(self, command, timeout=None):
        if self.serial is None:
            raise OSError("serial port not connected")
        started=monotonic()
        buf=bytearray()
        try:
            self._exchange(command, timeout, buf)
        except OSError as exc:
            self._trace(command, started, buf, str(exc))
            raise
        self._trace(command, started, buf)
        return buf.decode("ascii", errors="replace").strip()

    def _trace(self, command, started, buf, error=None):
        if self.trace is not None:
            self.trace(command, bytes(buf), (monotonic()-started)*1000, error)

    def _exchange(self, command, timeout, buf):
        self.serial.write((command+"\r").encode("ascii"))
        deadline=monotonic()+(self.timeout if timeout is None else timeout)
        while monotonic()<deadline:
            part=self.serial.read(1)
            # O prompt indica que o adaptador terminou de responder ao comando.
            if part==b">":
                return
            buf.extend(part)
            if len(buf)>65536:
                raise OSError("ELM response too large")
        # Fecha a porta para evitar que uma resposta atrasada seja lida pelo próximo comando.
        self.close()
        raise TimeoutError(f"ELM command timed out: {command}")

    def _ok(self, command):
        if "OK" not in self._command(command).split():
            raise OSError(f"adapter rejected {command}")

    def connect(self):
        import serial
        self.serial=serial.Serial(self.port, self.baudrate, timeout=.05, write_timeout=1)
        self._command("ATZ", 5)
        for cmd in ("ATE0","ATL1","ATS1","ATH1","ATAT1","ATSP0"):
            self._ok(cmd)
        # A primeira consulta OBD aciona a detecção automática do protocolo.
        raw=self._command("0100", 30)
        code=self._command("ATDPN").strip().upper()
        # No retorno do ATDPN, o prefixo A indica seleção automática.
        code=code[1:] if len(code)==2 and code.startswith("A") else code
        if code not in FAMILIES:
            raise OSError(f"unsupported protocol {code!r}")
        self.info=ProtocolInfo(code,self._command("ATDP"),FAMILIES[code])
        self._initial=self._parse(raw,0)
        if not self._initial:
            raise OSError("no valid vehicle response")
        return self.info

    def _parse(self, text, pid):
        if self.info.family=="CAN":
            return parse_can(text,pid,self.info.id in ("7","9"))
        return parse_legacy(text,pid)

    def request(self,pid):
        if not 0<=pid<=255:
            raise ValueError("PID out of range")
        # Reaproveita uma vez o mapa de suporte obtido durante a conexão.
        if pid==0 and self._initial is not None:
            out,self._initial=self._initial,None
            return out
        raw=self._command(f"01{pid:02X}")
        if any(s in raw.upper() for s in ("CAN ERROR","BUS ERROR","STOPPED","BUFFER FULL","UNABLE TO CONNECT")):
            raise OSError(raw)
        return self._parse(raw,pid)

    def close(self):
        if self.serial is not None:
            self.serial.close()
            self.serial=None
        self._initial=None
