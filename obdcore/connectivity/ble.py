"""BLE UART bridge using explicit GATT characteristics and a private asyncio loop."""
import asyncio
from concurrent.futures import TimeoutError as FutureTimeout
from queue import Queue, Empty, Full
from threading import Thread, Event

class BLEChannel:
    def __init__(self, address, tx_uuid, rx_uuid, pair=False, response=True, timeout=30):
        self.address, self.tx_uuid, self.rx_uuid = address, tx_uuid, rx_uuid
        self.pair, self.response, self.timeout = pair, response, timeout
        self._loop = self._thread = self._client = None
        self._queue = Queue(maxsize=1024)
        self._buffer = bytearray()
        self._lost = Event()

    def _submit(self, coro):
        future = asyncio.run_coroutine_threadsafe(coro, self._loop)
        try:
            return future.result(self.timeout + 2)
        except FutureTimeout as exc:
            future.cancel()
            raise TimeoutError("BLE operation timed out") from exc
        except Exception as exc:
            raise OSError(f"BLE operation failed: {exc}") from exc

    def _run_loop(self, ready):
        asyncio.set_event_loop(self._loop)
        ready.set()
        self._loop.run_forever()
        pending = asyncio.all_tasks(self._loop)
        for task in pending:
            task.cancel()
        if pending:
            self._loop.run_until_complete(asyncio.gather(*pending, return_exceptions=True))
        self._loop.close()

    def _notify(self, _sender, data):
        try:
            self._queue.put_nowait(bytes(data))
        except Full:
            self._lost.set()

    async def _connect(self):
        from bleak import BleakClient
        self._client = BleakClient(self.address, pair=self.pair, timeout=self.timeout,
                                    disconnected_callback=lambda _: self._lost.set())
        await self._client.connect()
        await self._client.start_notify(self.rx_uuid, self._notify)

    def open(self):
        if self._thread is not None:
            raise OSError("BLE channel already open")
        try:
            import bleak
        except ImportError as exc:
            raise OSError("install obd2-scanner-core[ble] for BLE") from exc
        self._queue = Queue(maxsize=1024)
        self._buffer.clear()
        self._lost.clear()
        self._loop = asyncio.new_event_loop()
        ready = Event()
        self._thread = Thread(target=self._run_loop, args=(ready,), daemon=True)
        self._thread.start()
        ready.wait()
        try:
            self._submit(self._connect())
        except BaseException:
            self.close()
            raise

    def write(self, data):
        if self._client is None or self._lost.is_set():
            raise OSError("BLE disconnected or notification overflow")
        self._submit(self._client.write_gatt_char(self.tx_uuid, data, response=self.response))

    def read(self, size=1):
        if self._client is None or self._lost.is_set():
            raise OSError("BLE disconnected or notification overflow")
        if not self._buffer:
            try:
                self._buffer.extend(self._queue.get(timeout=.05))
            except Empty:
                return b""
        part = bytes(self._buffer[:size])
        del self._buffer[:size]
        return part

    def close(self):
        if self._thread is None:
            return
        try:
            if self._client is not None:
                self._submit(self._client.disconnect())
        except OSError:
            pass
        finally:
            self._loop.call_soon_threadsafe(self._loop.stop)
            self._thread.join()
            self._client = self._loop = self._thread = None
            self._lost.set()
            self._buffer.clear()
