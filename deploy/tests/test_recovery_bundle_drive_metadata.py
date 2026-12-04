import ctypes, os, unittest
from unittest.mock import patch
import test_recovery_bundle as fixture
b=fixture.b
class DriveMetadata(unittest.TestCase):
    def assert_refused_without_filesystem(self,mapping,kind):
        if os.name!='nt':self.skipTest('Windows drive policy')
        touched=[]
        def forbidden(*args,**kwargs):
            touched.append('filesystem')
            raise AssertionError('drive policy must refuse before filesystem access')
        def query(drive,buffer,size):buffer.value=mapping;return len(mapping)+1
        kernel=ctypes.windll.kernel32
        with patch.object(kernel,'QueryDosDeviceW',side_effect=query),patch.object(kernel,'GetDriveTypeW',return_value=kind),patch.object(b.Path,'lstat',side_effect=forbidden),patch.object(b.Path,'resolve',side_effect=forbidden):
            with self.assertRaises(b.BundleError):b.safe_local(r'Z:\synthetic-only',False)
        self.assertEqual(touched,[])
    def test_reported_remote_type_is_refused(self):self.assert_refused_without_filesystem(r'\Device\HarddiskVolume99',4)
    def test_subst_mapping_is_refused(self):self.assert_refused_without_filesystem(r'\??\C:\synthetic-only',3)
    def test_unknown_mapping_is_refused(self):self.assert_refused_without_filesystem(r'\Device\UnknownSyntheticVolume',3)
    def test_absent_historical_drives_do_not_require_filesystem_presence(self):
        if os.name!='nt':self.skipTest('Windows absent DOS mapping')
        kernel=ctypes.windll.kernel32
        with patch.object(kernel,'QueryDosDeviceW',return_value=0),patch.object(kernel,'GetLastError',return_value=2),patch.object(b.Path,'lstat',side_effect=AssertionError('missing drive must not be probed')),patch.object(b.Path,'resolve',side_effect=AssertionError('missing drive must never resolve')):
            b.disjoint([r'Q:\absent-old-source\child',r'R:\separate-empty-target'])
            with self.assertRaises(b.BundleError):b.safe_local(r'Q:\actual-target',False)
    def test_ordinary_posix_lexical_path_is_preserved(self):
        self.assertEqual(b.lexical_local('/tmp/synthetic-local-only'),'/tmp/synthetic-local-only')
