"""Comunicação com o ELM327 por um canal de bytes, com respostas por ECU.

A validação em hardware está pendente.
"""
import re
from time import monotonic
from .core import ProtocolInfo
from .connectivity.channels import SerialChannel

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
    def __init__(self, port=None, baudrate=38400, timeout=2.0, *, channel=None, trace=None):
        if (port is None) == (channel is None):
            raise ValueError("specify either serial port or channel")
        self.port, self.baudrate, self.timeout = port, baudrate, timeout
        self.channel = channel if channel is not None else SerialChannel(port, baudrate)
        self.trace = trace
        self.info = None
        self.adapter_id = None
        self._initial = None
        self._opened = False

    def _command(self, command, timeout=None):
        if not self._opened:
            raise OSError("channel not connected")
        started=monotonic()
        buf=bytearray()
        try:
            self._exchange(command, timeout, buf)
        except OSError as exc:
            # A próxima sessão deve começar sem bytes pendentes deste comando.
            self.close()
            self._trace(command, started, buf, str(exc))
            raise
        self._trace(command, started, buf)
        return buf.decode("ascii", errors="replace").strip()

    def _trace(self, command, started, buf, error=None):
        if self.trace is not None:
            self.trace(command, bytes(buf), (monotonic()-started)*1000, error)

    def _exchange(self, command, timeout, buf):
        self.channel.write((command+"\r").encode("ascii"))
        deadline=monotonic()+(self.timeout if timeout is None else timeout)
        while monotonic()<deadline:
            part=self.channel.read(1)
            # O prompt indica que o adaptador terminou de responder ao comando.
            if part==b">":
                return
            buf.extend(part)
            if len(buf)>65536:
                raise OSError("ELM response too large")
        raise TimeoutError(f"ELM command timed out: {command}")

    def _ok(self, command):
        if "OK" not in self._command(command).split():
            raise OSError(f"adapter rejected {command}")

    def connect(self):
        self.channel.open()
        self._opened = True
        try:
            return self._initialize()
        except BaseException:
            self.close()
            raise

    def _initialize(self):
        self._command("ATZ", 5)
        for cmd in ("ATE0","ATL1","ATS1","ATH1","ATAT1","ATSP0"):
            self._ok(cmd)
        self.adapter_id = self._command("ATI")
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
        try:
            if self._opened:
                self.channel.close()
        finally:
            self._opened = False
            self._initial = None
            self.info = None
            self.adapter_id = None
