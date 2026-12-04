import copy, importlib.util, os, tempfile, unittest
from pathlib import Path
from unittest.mock import patch
import test_recovery_bundle as fixture
b=fixture.b
PASSWORD='synthetic traversal passphrase only'
class TraversalFailure(unittest.TestCase):
    def test_first_collection_error_refuses_publication(self):
        with tempfile.TemporaryDirectory() as temp:
            root=Path(temp);roots,db,pin=fixture.BundleTests().fixture(root);artifact=root/'bundle.enc'
            restricted=roots['private']/'restricted';restricted.mkdir();(restricted/'secret.key').write_bytes(b'SYNTHETIC_ONLY_UNREADABLE_KEY')
            original=os.scandir
            def failing(path):
                if Path(path)==restricted:raise PermissionError('synthetic enumeration failure')
                return original(path)
            refused=False
            with patch.object(b.os,'scandir',side_effect=failing):
                try:b.create_bundle(roots,db,pin,artifact,PASSWORD,'a'*40,b.MAINTENANCE)
                except (b.BundleError,OSError):refused=True
            self.assertTrue(refused,'unreadable explicit-source subtree must refuse rather than omit files')
            self.assertFalse(artifact.exists())
    def test_second_collection_error_refuses_publication(self):
        with tempfile.TemporaryDirectory() as temp:
            root=Path(temp);roots,db,pin=fixture.BundleTests().fixture(root);artifact=root/'bundle.enc'
            restricted=roots['private']/'restricted';restricted.mkdir()
            original=os.scandir;armed=False
            original_seal=b.seal
            def seal(payload,password):
                nonlocal armed
                raw=original_seal(payload,password);armed=True;return raw
            def failing(path):
                if armed and Path(path)==restricted:raise PermissionError('synthetic second-collection failure')
                return original(path)
            refused=False
            with patch.object(b,'seal',side_effect=seal),patch.object(b.os,'scandir',side_effect=failing):
                try:b.create_bundle(roots,db,pin,artifact,PASSWORD,'a'*40,b.MAINTENANCE)
                except (b.BundleError,OSError):refused=True
            self.assertTrue(refused,'post-encryption source enumeration error must refuse publication')
            self.assertFalse(artifact.exists())
    def test_stage_verification_unreadable_extra_subtree_never_complete(self):
        with tempfile.TemporaryDirectory() as temp:
            root=Path(temp);roots,db,pin=fixture.BundleTests().fixture(root);artifact=root/'bundle.enc';target=root/'target'
            b.create_bundle(roots,db,pin,artifact,PASSWORD,'a'*40,b.MAINTENANCE)
            original_verify=b.verify_stage;original_scan=os.scandir
            def failing(path):
                if Path(path)==target/'hidden':raise PermissionError('synthetic unreadable extra subtree')
                return original_scan(path)
            def verify(target,manifest):
                hidden=target/'hidden';hidden.mkdir(exist_ok=True);(hidden/'unrecorded').write_bytes(b'synthetic additional file')
                return original_verify(target,manifest)
            refused=False
            with patch.object(b,'verify_stage',side_effect=verify),patch.object(b.os,'scandir',side_effect=failing):
                try:b.stage_bundle(artifact,PASSWORD,pin,target)
                except (b.BundleError,OSError):refused=True
            self.assertTrue(refused,'unreadable unexpected staged subtree must not certify file completeness')
            self.assertEqual(b.decode((target/'recovery-state.json').read_bytes())['status'],'FAILED')
    def test_complete_preflight_unreadable_extra_subtree_never_calls_database(self):
        with tempfile.TemporaryDirectory() as temp:
            root=Path(temp);roots,db,pin=fixture.BundleTests().fixture(root);artifact=root/'bundle.enc';target=root/'target'
            b.create_bundle(roots,db,pin,artifact,PASSWORD,'a'*40,b.MAINTENANCE);b.stage_bundle(artifact,PASSWORD,pin,target)
            hidden=target/'hidden';hidden.mkdir();(hidden/'extra').write_bytes(b'synthetic extra')
            original=os.scandir;calls=[]
            def failing(path):
                if Path(path)==hidden:raise PermissionError('synthetic enumeration failure')
                return original(path)
            refused=False
            with patch.object(b.os,'scandir',side_effect=failing),patch.object(b.mysql,'restore',side_effect=lambda *args:calls.append('DB') or {'status':'SUCCESS','verified_inventory':True}):
                try:b.complete_recovery(target,pin,object(),'synthetic_source','RESTORE target',artifact,PASSWORD)
                except (b.BundleError,OSError):refused=True
            self.assertTrue(refused,'unreadable unexpected subtree must refuse before DB restore')
            self.assertEqual(calls,[])
            self.assertNotEqual(b.decode((target/'recovery-state.json').read_bytes())['status'],'COMPLETE')
