import os, struct, tempfile, unittest
from pathlib import Path
import test_recovery_bundle as fixture
b=fixture.b
class NativeLinkAndHeader(unittest.TestCase):
    def test_real_file_and_ancestor_symlink_are_refused(self):
        with tempfile.TemporaryDirectory() as temp:
            root=Path(temp);source=root/'source';source.mkdir();(source/'file').write_bytes(b'synthetic')
            os.symlink(source/'file',root/'file-link')
            with self.assertRaises(b.BundleError):b.read_regular(root/'file-link')
            os.symlink(source,root/'directory-link',target_is_directory=True)
            with self.assertRaises(b.BundleError):b.read_regular(root/'directory-link'/'file')
    def test_valid_parameter_header_tamper_fails_authentication(self):
        with tempfile.TemporaryDirectory() as temp:
            root=Path(temp);roots,db,pin=fixture.BundleTests().fixture(root);artifact=root/'x.enc';password='synthetic header-authentication passphrase'
            b.create_bundle(roots,db,pin,artifact,password,'a'*40,b.MAINTENANCE)
            raw=artifact.read_bytes();length=struct.unpack('>I',raw[5:9])[0];header=b.decode(raw[9:9+length])
            header['nonce']=('0' if header['nonce'][0]!='0' else '1')+header['nonce'][1:]
            encoded=b.encode(header);artifact.write_bytes(b.MAGIC+struct.pack('>I',len(encoded))+encoded+raw[9+length:])
            with self.assertRaises(b.BundleError):b.stage_bundle(artifact,password,pin,root/'target')
            self.assertFalse((root/'target').exists())
