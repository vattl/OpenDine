import ctypes, os, stat, tempfile, unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch
import test_recovery_bundle as fixture
b=fixture.b
class LocalAncestors(unittest.TestCase):
    def test_remote_mapped_drive_refuses_before_any_filesystem(self):
        if os.name!='nt':self.skipTest('Windows drive mapping policy')
        touched=[];refused=False
        def forbidden(*args,**kwargs):
            touched.append('filesystem')
            raise AssertionError('no mapped-drive filesystem access permitted')
        def redirector(drive,buffer,size):
            buffer.value=r'\Device\LanmanRedirector\synthetic-only';return len(buffer.value)+1
        kernel=ctypes.windll.kernel32
        with patch.object(kernel,'QueryDosDeviceW',side_effect=redirector),patch.object(kernel,'GetDriveTypeW',return_value=4),patch.object(b.Path,'lstat',side_effect=forbidden),patch.object(b.Path,'resolve',side_effect=forbidden):
            try:b.safe_local(r'Z:\synthetic-only',False)
            except b.BundleError:refused=True
            except AssertionError:pass
        self.assertTrue(refused,'remote drive mappings must be rejected before filesystem access')
        self.assertEqual(touched,[])
    def test_historical_reparse_ancestor_refuses_without_resolving(self):
        if os.name!='nt':self.skipTest('Windows reparse policy')
        touched=[];refused=False
        def lstat(path):
            name=str(path).replace('/','\\').lower();touched.append(name)
            if name.endswith('oldsource'):return SimpleNamespace(st_mode=stat.S_IFDIR|0o700,st_nlink=1,st_file_attributes=0x400)
            if 'oldsource\\child' in name:raise AssertionError('must stop at ancestor reparse before child')
            return SimpleNamespace(st_mode=stat.S_IFDIR|0o700,st_nlink=1,st_file_attributes=0)
        def resolve(*args,**kwargs):raise AssertionError('resolve must never follow historical roots')
        with patch.object(b.Path,'lstat',lstat),patch.object(b.Path,'resolve',side_effect=resolve):
            try:b.disjoint([r'C:\oldsource\child',r'C:\synthetic-target'])
            except b.BundleError:refused=True
            except AssertionError:pass
        self.assertTrue(refused,'historical existing reparse ancestors must be refused without resolve')
        self.assertTrue(any(x.endswith('oldsource') for x in touched))
    def test_missing_historical_source_is_allowed_without_resolving(self):
        if os.name!='nt':self.skipTest('Windows historical absolute paths')
        touched=[];completed=False
        def missing(path):
            name=str(path).replace('/','\\').lower();touched.append(name)
            if name.rstrip('\\')=='c:':return SimpleNamespace(st_mode=stat.S_IFDIR|0o700,st_nlink=1,st_file_attributes=0)
            raise FileNotFoundError('synthetic absent historical root')
        with patch.object(b.Path,'lstat',missing),patch.object(b.Path,'resolve',side_effect=AssertionError('no resolve for missing historical paths')):
            try:b.disjoint([r'C:\missing-old-source\child',r'C:\synthetic-new-target'])
            except (AssertionError,b.BundleError):pass
            else:completed=True
        self.assertTrue(completed,'cross-machine recovery must not require missing historical source directory')
    def test_existing_generated_local_paths_remain_supported(self):
        with tempfile.TemporaryDirectory() as temp:
            root=Path(temp);a=root/'a';c=root/'c';a.mkdir();c.mkdir()
            self.assertEqual(b.safe_local(a),a.absolute())
            b.disjoint([a,c])
