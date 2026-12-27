"""Explicit interface selection; discovery never probes ECUs or opens ports."""
from dataclasses import dataclass
from enum import Enum
import asyncio

from .channels import SerialChannel, TCPChannel, RFCOMMChannel
from .ble import BLEChannel

class Interface(str, Enum):
    SIMULATOR = "simulator"
    USB = "usb"
    SERIAL = "serial"
    BLUETOOTH_SPP = "bluetooth-spp"
    BLUETOOTH_RFCOMM = "bluetooth-rfcomm"
    BLUETOOTH_BLE = "bluetooth-ble"
    WIFI = "wifi"

@dataclass(frozen=True)
class Device:
    interface: Interface
    address: str
    name: str

@dataclass(frozen=True)
class ConnectionConfig:
    interface: Interface
    port: str | None = None
    baudrate: int = 38400
    host: str | None = None
    tcp_port: int | None = None
    address: str | None = None
    rfcomm_channel: int | None = None
    tx_uuid: str | None = None
    rx_uuid: str | None = None
    pair: bool = False
    write_response: bool = True
    timeout: float = 30

class ConnectionManager:
    @staticmethod
    def interfaces():
        return tuple(Interface)

    @staticmethod
    def list_serial():
        try:
            from serial.tools import list_ports
        except ImportError as exc:
            raise OSError("install obd2-scanner-core[hardware]") from exc
        # OS serial endpoints are not reliably classified as USB vs SPP.
        return [Device(Interface.SERIAL, p.device, p.description) for p in list_ports.comports()]

    @staticmethod
    async def scan_ble(timeout=5):
        try:
            from bleak import BleakScanner
        except ImportError as exc:
            raise OSError("install obd2-scanner-core[ble]") from exc
        devices = await BleakScanner.discover(timeout=timeout)
        return [Device(Interface.BLUETOOTH_BLE, d.address, d.name or d.address) for d in devices]

    @staticmethod
    def create(config: ConnectionConfig):
        from ..elm import ELM327
        from ..simulator import Simulator
        kind = Interface(config.interface)
        if kind is Interface.SIMULATOR:
            return Simulator()
        if config.timeout <= 0:
            raise ValueError("timeout must be positive")
        if kind in (Interface.USB, Interface.SERIAL, Interface.BLUETOOTH_SPP):
            if not config.port or config.baudrate <= 0:
                raise ValueError("serial port and positive baudrate required")
            if config.pair:
                raise ValueError("SPP pairing must be completed in OS Bluetooth settings first")
            channel = SerialChannel(config.port, config.baudrate)
        elif kind is Interface.WIFI:
            if not config.host or not config.tcp_port or not 1 <= config.tcp_port <= 65535:
                raise ValueError("Wi-Fi host and TCP port required")
            channel = TCPChannel(config.host, config.tcp_port, min(config.timeout, 10))
        elif kind is Interface.BLUETOOTH_RFCOMM:
            if not config.address or not config.rfcomm_channel or not 1 <= config.rfcomm_channel <= 30:
                raise ValueError("Bluetooth address and RFCOMM channel 1–30 required")
            if config.pair:
                raise ValueError("classic pairing must be completed in the OS first")
            channel = RFCOMMChannel(config.address, config.rfcomm_channel, config.timeout)
        elif kind is Interface.BLUETOOTH_BLE:
            if not all((config.address, config.tx_uuid, config.rx_uuid)):
                raise ValueError("BLE address and write/notify UUIDs required")
            channel = BLEChannel(config.address, config.tx_uuid, config.rx_uuid,
                                 config.pair, config.write_response, config.timeout)
        else:
            raise ValueError(f"unsupported interface: {kind}")
        return ELM327(channel=channel)
