import asyncio
import socketserver
import sys
import threading
import types
import unittest
from unittest.mock import patch

from obdcore import Core, ELM327, Simulator, ConnectionManager, ConnectionConfig, Interface, PID
from obdcore.connectivity.channels import SerialChannel, TCPChannel, RFCOMMChannel
from obdcore.connectivity.ble import BLEChannel

def reply(command):
    return {"ATZ":"ELM327 v1.4","ATI":"ELM327 v1.4", "ATDPN":"A6",
            "ATDP":"AUTO, ISO 15765-4 CAN 11/500", "0100":"7E8 06 41 00 00 10 00 00",
            "010C":"7E8 04 41 0C 1A F8"}.get(command,"OK")

class Handler(socketserver.StreamRequestHandler):
    def handle(self):
        buf=bytearray()
        while True:
            b=self.rfile.read(1)
            if not b: return
            if b == b"\r":
                self.wfile.write((reply(buf.decode())+"\r>").encode())
                buf.clear()
            else: buf.extend(b)

class FakeChannel:
    def __init__(self): self.opened=False; self.buf=bytearray()
    def open(self): self.opened=True
    def write(self,data): self.buf.extend((reply(data.decode().strip())+"\r>").encode())
    def read(self,size): out=bytes(self.buf[:size]); del self.buf[:size]; return out
    def close(self): self.opened=False

class FakeBleakClient:
    def __init__(self,address,**kwargs): self.callback=None; self.pair=kwargs["pair"]
    async def connect(self): pass
    async def start_notify(self,uuid,callback): self.callback=callback
    async def write_gatt_char(self,uuid,data,response):
        self.callback(None,bytearray((reply(data.decode().strip())+"\r>").encode()))
    async def disconnect(self): pass

class ConnectivityTests(unittest.TestCase):
    def test_factory(self):
        m=ConnectionManager()
        self.assertEqual(len(m.interfaces()),7)
        self.assertIsInstance(m.create(ConnectionConfig(Interface.SIMULATOR)),Simulator)
        for kind in (Interface.USB, Interface.SERIAL, Interface.BLUETOOTH_SPP):
            self.assertIsInstance(m.create(ConnectionConfig(kind,port="COM3")).channel,SerialChannel)
        self.assertIsInstance(m.create(ConnectionConfig(Interface.BLUETOOTH_RFCOMM,address="AA:BB:CC:DD:EE:FF",rfcomm_channel=1)).channel,RFCOMMChannel)
        self.assertIsInstance(m.create(ConnectionConfig(Interface.WIFI,host="127.0.0.1",tcp_port=35000)).channel,TCPChannel)
        self.assertIsInstance(m.create(ConnectionConfig(Interface.BLUETOOTH_BLE,address="test",tx_uuid="tx",rx_uuid="rx")).channel,BLEChannel)

    def test_invalid_settings(self):
        for kind in (Interface.USB, Interface.WIFI, Interface.BLUETOOTH_BLE, Interface.BLUETOOTH_RFCOMM):
            with self.assertRaises(ValueError):
                ConnectionManager.create(ConnectionConfig(kind))
        with self.assertRaises(ValueError):
            ConnectionManager.create(ConnectionConfig(Interface.BLUETOOTH_SPP,port="COM3",pair=True))

    def test_injected_driver(self):
        channel=FakeChannel()
        elm=ELM327(channel=channel)
        try:
            self.assertEqual(elm.connect().id,"6")
            self.assertEqual(elm.adapter_id,"ELM327 v1.4")
            self.assertEqual(elm.request(12),{"7E8":bytes.fromhex("1AF8")})
        finally: elm.close()
        self.assertFalse(channel.opened)

    def test_tcp_full_core(self):
        with socketserver.ThreadingTCPServer(("127.0.0.1",0),Handler) as server:
            thread=threading.Thread(target=server.serve_forever,daemon=True); thread.start()
            config=ConnectionConfig(Interface.WIFI,host="127.0.0.1",tcp_port=server.server_address[1])
            c=Core(ConnectionManager.create(config))
            try:
                self.assertEqual(c.connect().id,"6")
                self.assertIn(PID("7E8",12),c.catalog)
                import time
                limit=time.monotonic()+2
                while c.get(PID("7E8",12)) is None and time.monotonic()<limit: time.sleep(.01)
                self.assertEqual(c.get(PID("7E8",12)).value,1726)
            finally:
                c.close()
                server.shutdown()
                thread.join()

    def test_ble_mock(self):
        module=types.SimpleNamespace(BleakClient=FakeBleakClient)
        with patch.dict(sys.modules,{"bleak":module}):
            driver=ConnectionManager.create(ConnectionConfig(Interface.BLUETOOTH_BLE,address="device",tx_uuid="tx",rx_uuid="rx",pair=True))
            try:
                self.assertEqual(driver.connect().id,"6")
                self.assertTrue(driver.channel._client.pair)
                self.assertEqual(driver.request(12),{"7E8":bytes.fromhex("1AF8")})
            finally:
                driver.close()
            self.assertIsNone(driver.channel._thread)

    def test_timeout_closes_channel(self):
        channel=FakeChannel()
        events = []
        driver = ELM327(channel=channel, timeout=.01, trace=lambda *event: events.append(event))
        driver.connect()
        driver.request(12)
        command, raw, latency, error = events[-1]
        self.assertEqual((command, raw, error), ("010C", b"7E8 04 41 0C 1A F8\r", None))
        self.assertGreaterEqual(latency, 0)

        channel.write = lambda _: channel.buf.extend(b"7E8")
        with self.assertRaises(TimeoutError):
            driver.request(12)
        self.assertFalse(channel.opened)
        command, raw, latency, error = events[-1]
        self.assertEqual((command, raw), ("010C", b"7E8"))
        self.assertGreaterEqual(latency, 0)
        self.assertIn("timed out", error)

    def test_serial_mock(self):
        class Port:
            def __init__(self,*args,**kwargs): self.f=FakeChannel(); self.f.open()
            def write(self,b): self.f.write(b); return len(b)
            def read(self,n): return self.f.read(n)
            def close(self): self.f.close()
        with patch.dict(sys.modules,{"serial":types.SimpleNamespace(Serial=Port)}):
            for driver in (
                ELM327("COM3", 38400),
                ConnectionManager.create(ConnectionConfig(Interface.BLUETOOTH_SPP, port="COM3")),
            ):
                try:
                    self.assertEqual(driver.connect().family, "CAN")
                    self.assertEqual(driver.request(12), {"7E8": bytes.fromhex("1AF8")})
                finally:
                    driver.close()

if __name__=="__main__": unittest.main()
