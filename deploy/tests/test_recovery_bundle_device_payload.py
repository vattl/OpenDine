import copy, tempfile, unittest
from pathlib import Path
from unittest.mock import patch
import test_recovery_bundle as fixture
b=fixture.b
class DevicePayload(unittest.TestCase):
    def test_authenticated_reserved_payloads_refuse_before_any_publication(self):
        with tempfile.TemporaryDirectory() as temp:
            root=Path(temp);roots,db,pin=fixture.BundleTests().fixture(root);artifact=root/'safe-artifact.enc';password='synthetic reserved payload passphrase'
            b.create_bundle(roots,db,pin,artifact,password,'a'*40,b.MAINTENANCE)
            original=b.unseal(artifact.read_bytes(),password)
            for name in ['CONIN$','CONOUT$','CON .txt','LPT1 .txt','conin$.json','ConOut$ .key','PRN .pem','AUX .env','NUL .jar','COM1 .bin','COM\u00b9 .txt','LPT\u00b2 .txt']:
                payload=copy.deepcopy(original);entry=next(e for e in payload['entries'] if e['path'].startswith('private/'));entry['path']='private/'+name
                payload['manifest']['components']=[{k:v for k,v in e.items() if k!='data'} for e in payload['entries']]
                # Never open any reserved path, even if a later regression weakens validation.
                with self.assertRaises(b.BundleError):b.validate_payload(payload,pin)
                artifact.write_bytes(b.seal(payload,password))
                with patch.object(b.Path,'mkdir',side_effect=AssertionError('unexpected publication boundary')),patch.object(b.Path,'open',side_effect=AssertionError('no file publication allowed')):
                    with self.assertRaises(b.BundleError):b.stage_bundle(artifact,password,pin,root/'never-created-target')
                self.assertFalse((root/'never-created-target').exists())
