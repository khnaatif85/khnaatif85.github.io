"""A pretend Daly BMS on a pretend Bluetooth radio (Bumble), for testing the Inower Android app."""
import struct
import time
from bumble.core import AdvertisingData
from bumble.device import Device
from bumble.gatt import Characteristic, CharacteristicValue, Service
from bumble.hci import Address

class Bms:
    def __init__(self, name='DL-4052', address='F0:F1:F2:F3:40:52', announce=True, service='FFF0', chars=('FFF1', 'FFF2')):
        self.name, self.address, self.announce, self.service, self.chars, self.switched = name, address, announce, service, chars, []
        self.chg, self.dis, self.obey, self.soc, self.v, self.i, self.faults = 1, 1, True, 64.0, 51.9, -28.4, [0] * 8
        self.log, self.connection, self.device = [], None, None

    def answer(self, cmd):
        u = lambda n: [(n >> 8) & 255, n & 255]
        cur = self.i if (self.dis if self.i < 0 else self.chg) else 0.0
        rem = round(self.soc * 1000)
        return {0x90: [*u(round(self.v * 10)), 0, 0, *u(round(-cur * 10) + 30000), *u(round(self.soc * 10))],
                0x92: [71, 1, 69, 2, 0, 0, 0, 0],
                0x93: [1 if cur > 0 else 2 if cur < 0 else 0, self.chg, self.dis, 0, *struct.pack('>I', rem)],
                0x94: [16, 2, 0, 0, 0, 0, 42, 0], 0x96: [1, 71, 69, 0, 0, 0, 0, 0], 0x98: self.faults}.get(cmd)

    async def written(self, connection, value):
        v = bytes(value)
        if len(v) != 13 or v[0] != 0xA5 or sum(v[:12]) & 255 != v[12]:
            self.log.append(('bad', v.hex())); return
        cmd = v[2]; self.log.append((cmd, v[4]))
        if cmd in (0xD9, 0xDA):
            self.switched.append((time.time(), cmd, v[4]))
            if self.obey: setattr(self, 'dis' if cmd == 0xD9 else 'chg', v[4])
            return
        d = self.answer(cmd)
        if d:
            f = bytes([0xA5, 0x01, cmd, 8, *d])
            await self.device.notify_subscriber(connection, self.out, f + bytes([sum(f) & 255]))

    async def start(self, source, sink):
        self.device = Device.with_hci(self.name, Address(self.address), source, sink)
        P = Characteristic.Properties
        self.out = Characteristic(self.chars[0], P.NOTIFY | P.READ, Characteristic.READABLE, b'\0')
        inp = Characteristic(self.chars[1], P.WRITE | P.WRITE_WITHOUT_RESPONSE, Characteristic.WRITEABLE, CharacteristicValue(write=self.written))
        self.device.add_service(Service(self.service, [self.out, inp]))
        ad = [(AdvertisingData.COMPLETE_LOCAL_NAME, self.name.encode())]
        if self.announce: ad.append((AdvertisingData.INCOMPLETE_LIST_OF_16_BIT_SERVICE_CLASS_UUIDS, struct.pack('<H', 0xFFF0)))
        self.device.advertising_data = bytes(AdvertisingData(ad))
        def on(connection):
            self.connection = connection; self.log.append(('connected', 0))
            connection.on('disconnection', lambda reason: (self.log.append(('disconnected', reason)), setattr(self, 'connection', None)))
        self.device.on('connection', on)
        await self.device.power_on()
        await self.device.start_advertising(auto_restart=True)
