import unittest
import test_recovery_bundle as fixture
b=fixture.b
class ReservedDevices(unittest.TestCase):
    def test_all_windows_reserved_device_stems_are_refused_purely(self):
        names=['CONIN$','CONOUT$','CON .txt','LPT1 .txt','conin$.json','ConOut$ .key','PRN .pem','AUX .env','NUL .jar','COM1 .bin','COM\u00b9 .txt','LPT\u00b2 .txt']
        accepted=[]
        for name in names:
            try:b.portable_path('private/'+name)
            except b.BundleError:pass
            else:accepted.append(name)
        self.assertEqual(accepted,[],'all Windows reserved device stems must be rejected without opening any path')
