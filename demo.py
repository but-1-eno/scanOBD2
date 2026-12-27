import argparse
import asyncio
from time import sleep
from obdcore import Core, ConnectionManager, ConnectionConfig, Interface

def main():
    p=argparse.ArgumentParser(description="OBD2: select an interface explicitly")
    p.add_argument("--interface", choices=[i.value for i in Interface])
    p.add_argument("--port", help="OS serial port (USB or paired SPP)")
    p.add_argument("--baudrate",type=int,default=38400)
    p.add_argument("--host")
    p.add_argument("--tcp-port",type=int)
    p.add_argument("--address")
    p.add_argument("--rfcomm-channel",type=int)
    p.add_argument("--tx-uuid",help="GATT characteristic to write commands")
    p.add_argument("--rx-uuid",help="GATT characteristic notifying responses")
    p.add_argument("--pair",action="store_true",help="request pairing for BLE")
    p.add_argument("--no-write-response",action="store_true")
    p.add_argument("--list-serial",action="store_true")
    p.add_argument("--scan-ble",action="store_true")
    args=p.parse_args()
    manager=ConnectionManager()
    if args.list_serial:
        for device in manager.list_serial(): print(device)
        return
    if args.scan_ble:
        for device in asyncio.run(manager.scan_ble()): print(device)
        return
    # Preserve v0.1 --port behavior, otherwise safe default simulator.
    interface=Interface(args.interface or ("serial" if args.port else "simulator"))
    config=ConnectionConfig(interface=interface,port=args.port,baudrate=args.baudrate,
        host=args.host,tcp_port=args.tcp_port,address=args.address,rfcomm_channel=args.rfcomm_channel,
        tx_uuid=args.tx_uuid,rx_uuid=args.rx_uuid,pair=args.pair,write_response=not args.no_write_response)
    c=Core(manager.create(config))
    try:
        print("Interface:",interface.value)
        print(c.connect())
        print("PIDs:", [(x.ecu,f"{x.number:02X}") for x in sorted(c.catalog)])
        print("Discovery warnings:",c.discovery_warnings)
        c.subscribe("demo",{x:.2 for x in c.catalog if x.number in (12,13)})
        for _ in range(5):
            sleep(.3)
            seq,samples=c.snapshot()
            print(seq, [(x.ecu,f"{x.number:02X}",s.value,s.unit,s.status,round(s.age_ms or 0)) for x,s in sorted(samples.items())])
    finally:
        c.close()

if __name__=="__main__":
    main()
