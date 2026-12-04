import os, tempfile, unittest
from pathlib import Path
from unittest.mock import patch
import test_recovery_bundle as fixture
b=fixture.b
class CapacityBound(unittest.TestCase):
    def test_real_fixed_content_limit_refuses_before_read(self):
        with tempfile.TemporaryDirectory() as temp:
            root=Path(temp);roots,db,pin=fixture.BundleTests().fixture(root);large=roots['public']/'over-content.bin'
            with large.open('wb') as stream:stream.truncate(b.LIMIT+1)
            original=b.os.open
            def guarded(path,*args,**kwargs):
                if Path(path)==large:raise AssertionError('oversized source must not be opened')
                return original(path,*args,**kwargs)
            with patch.object(b.os,'open',side_effect=guarded),patch.object(b,'seal',side_effect=AssertionError('must not encrypt oversized input')):
                with self.assertRaises(b.BundleError):b.create_bundle(roots,db,pin,root/'never.enc','synthetic limit passphrase','a'*40,b.MAINTENANCE)
            self.assertFalse((root/'never.enc').exists())
    def test_aggregate_limit_refuses_even_when_each_file_fits(self):
        with tempfile.TemporaryDirectory() as temp:
            root=Path(temp);roots,db,pin=fixture.BundleTests().fixture(root)
            (roots['public']/'a.bin').write_bytes(b'a'*2200);(roots['private']/'b.bin').write_bytes(b'b'*2200)
            with patch.object(b,'LIMIT',4096),patch.object(b,'seal',side_effect=AssertionError('aggregate must fail before encryption')):
                with self.assertRaises(b.BundleError):b.create_bundle(roots,db,pin,root/'never.enc','synthetic aggregate passphrase','a'*40,b.MAINTENANCE)
            self.assertFalse((root/'never.enc').exists())
    def test_serialized_limit_refuses_before_kdf(self):
        with patch.object(b,'ENVELOPE_LIMIT',8192),patch.object(b,'derive',side_effect=AssertionError('oversized serialized input must not run KDF')):
            with self.assertRaises(b.BundleError):b.seal({'synthetic':'x'*5000},'synthetic serialized passphrase')
