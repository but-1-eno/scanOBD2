"""Byte channels. Each is owned by one Adapter Driver, not the UI."""
from __future__ import annotations
import socket
from typing import Protocol

class Channel(Protocol):
    def open(self) -> None: ...
    def write(self, data: bytes) -> None: ...
    def read(self, size: int = 1) -> bytes: ...
    def close(self) -> None: ...

class SerialChannel:
    def __init__(self, port: str, baudrate: int = 38400):
        self.port, self.baudrate = port, baudrate
        self._serial = None

    def open(self):
        if self._serial is not None:
            raise OSError("channel already open")
        try:
            import serial
        except ImportError as exc:
            raise OSError("install obd2-scanner-core[hardware] for serial/SPP") from exc
        self._serial = serial.Serial(self.port, self.baudrate, timeout=.05, write_timeout=1)

    def write(self, data):
        if self._serial is None:
            raise OSError("channel closed")
        if self._serial.write(data) != len(data):
            raise OSError("short serial write")

    def read(self, size=1):
        if self._serial is None:
            raise OSError("channel closed")
        return self._serial.read(size)

    def close(self):
        if self._serial is not None:
            port, self._serial = self._serial, None
            port.close()

class SocketChannel:
    """TCP or RFCOMM byte stream; chunk buffering avoids one recv per byte."""
    def __init__(self, connector):
        self._connector = connector
        self._socket = None
        self._buffer = bytearray()

    def open(self):
        if self._socket is not None:
            raise OSError("channel already open")
        self._buffer.clear()
        sock = self._connector()
        try:
            sock.settimeout(.05)
        except BaseException:
            sock.close()
            raise
        self._socket = sock

    def write(self, data):
        if self._socket is None:
            raise OSError("channel closed")
        self._socket.sendall(data)

    def read(self, size=1):
        if self._socket is None:
            raise OSError("channel closed")
        if not self._buffer:
            try:
                data = self._socket.recv(4096)
            except socket.timeout:
                return b""
            if not data:
                raise OSError("peer disconnected")
            self._buffer.extend(data)
        part = bytes(self._buffer[:size])
        del self._buffer[:size]
        return part

    def close(self):
        if self._socket is not None:
            sock, self._socket = self._socket, None
            sock.close()
        self._buffer.clear()

class TCPChannel(SocketChannel):
    def __init__(self, host, port, timeout=5):
        def connect():
            return socket.create_connection((host, port), timeout=timeout)
        super().__init__(connect)

class RFCOMMChannel(SocketChannel):
    """Direct classic Bluetooth when OS/Python supports RFCOMM sockets."""
    def __init__(self, address, channel, timeout=10):
        def connect():
            try:
                sock = socket.socket(socket.AF_BLUETOOTH, socket.SOCK_STREAM, socket.BTPROTO_RFCOMM)
            except AttributeError as exc:
                raise OSError("RFCOMM socket unavailable; use paired serial port") from exc
            try:
                sock.settimeout(timeout)
                sock.connect((address, channel))
                return sock
            except BaseException:
                sock.close()
                raise
        super().__init__(connect)
