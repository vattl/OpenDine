import os, tempfile, unittest
from pathlib import Path
from unittest.mock import patch
import test_recovery_bundle as fixture
b=fixture.b
class TraversalBoundaries(unittest.TestCase):
    def test_entry_type_and_iterator_errors_are_generic_fatal(self):
        with tempfile.TemporaryDirectory() as temp:
            root=Path(temp);(root/'file').write_bytes(b'synthetic')
            class BadEntry:
                name='file'
                def is_dir(self,follow_symlinks=False):raise OSError('SYNTHETIC_PRIVATE_PATH_NOT_FOR_LOGS')
            class BrokenScan:
                def __enter__(self):return iter([BadEntry()])
                def __exit__(self,*args):return False
            with patch.object(b.os,'scandir',return_value=BrokenScan()):
                with self.assertRaises(b.BundleError) as caught:list(b.strict_walk(root))
            self.assertNotIn('SYNTHETIC_PRIVATE_PATH',str(caught.exception))
            class MidScan:
                def __enter__(self):return self
                def __exit__(self,*args):return False
                def __iter__(self):
                    raise OSError('SYNTHETIC_PRIVATE_PATH_NOT_FOR_LOGS')
                    yield None
            with patch.object(b.os,'scandir',return_value=MidScan()):
                with self.assertRaises(b.BundleError) as caught:list(b.strict_walk(root))
            self.assertNotIn('SYNTHETIC_PRIVATE_PATH',str(caught.exception))
    def test_post_database_enumeration_error_records_failed_not_complete(self):
        with tempfile.TemporaryDirectory() as temp:
            root=Path(temp);roots,db,pin=fixture.BundleTests().fixture(root);artifact=root/'x.enc';target=root/'target';password='synthetic traversal boundary passphrase'
            b.create_bundle(roots,db,pin,artifact,password,'a'*40,b.MAINTENANCE);b.stage_bundle(artifact,password,pin,target)
            original=os.scandir;calls=[]
            def restore(*args):
                calls.append('synthetic DB restore');(target/'hidden').mkdir();(target/'hidden'/'extra').write_bytes(b'synthetic extra');return {'status':'SUCCESS','verified_inventory':True}
            def failing(path):
                if Path(path)==target/'hidden':raise OSError('synthetic post-restore traversal error')
                return original(path)
            with patch.object(b.mysql,'restore',side_effect=restore),patch.object(b.os,'scandir',side_effect=failing):
                with self.assertRaises(b.BundleError):b.complete_recovery(target,pin,object(),'synthetic_source','RESTORE target',artifact,password)
            self.assertEqual(len(calls),1)
            self.assertEqual(b.decode((target/'recovery-state.json').read_bytes())['status'],'FAILED')
