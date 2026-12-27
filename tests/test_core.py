import unittest
from time import sleep, monotonic
from obdcore import Core, PID, Simulator
from obdcore.core import bitmap, decode
from obdcore.elm import parse_can, parse_legacy

class Tests(unittest.TestCase):
    def test_bitmap(self):
        self.assertEqual(bitmap(0, bytes.fromhex("80000001")), {1,32})
    def test_decode(self):
        self.assertEqual(decode(12, bytes.fromhex("1AF8")), (1726,"rpm"))
    def test_can(self):
        self.assertEqual(parse_can("7E8 04 41 0C 1A F8\r7E9 04 41 0C 10 00",12),
                         {"7E8":b"\x1a\xf8","7E9":b"\x10\x00"})
    def test_extended(self):
        self.assertEqual(parse_can("18 DA F1 10 03 41 0D 22",13,True),{"18DAF110":b"\x22"})
    def test_multi_frame(self):
        self.assertEqual(parse_can("7E8 10 09 41 70 01 02 03 04\r7E8 21 05 06 07 00 00 00 00",0x70),
                         {"7E8":bytes(range(1,8))})
    def test_legacy(self):
        self.assertEqual(parse_legacy("48 6B 10 41 0C 1A F8 22",12),{"10":b"\x1a\xf8"})
    def test_discovery_and_cache(self):
        c=Core(Simulator(.04),min_interval=.05)
        c.connect()
        try:
            self.assertIn(PID("7E8",66),c.catalog)
            self.assertIn(PID("7E9",13),c.catalog)
            self.assertEqual(len(c.catalog),6)
            self.assertEqual(c.discovery_warnings,())
            c.subscribe("dashboard",{PID("7E8",12):.1})
            deadline=monotonic()+2
            while c.get(PID("7E8",12)) is None and monotonic()<deadline:
                sleep(.01)
            self.assertEqual(c.get(PID("7E8",12)).value,1726)
            t=monotonic()
            for _ in range(100): c.snapshot()
            self.assertLess(monotonic()-t,.04)
        finally:
            c.close()
        self.assertEqual(c.state,"disconnected")
if __name__=="__main__": unittest.main()
