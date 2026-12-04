import copy, tempfile, unittest
from pathlib import Path
from unittest.mock import patch
import test_recovery_bundle as fixture
b=fixture.b
NAMESPACES=[r'\\invalid.example\share\resource',r'\\?\C:\resource',r'\\.\C:\resource']
class LocalNamespace(unittest.TestCase):
    def test_unsupported_windows_namespaces_refuse_before_filesystem(self):
        touched=[];refused=[]
        def forbidden(*args,**kwargs):
            touched.append('filesystem operation')
            raise AssertionError('no UNC/device filesystem access permitted')
        with patch.object(b.Path,'lstat',side_effect=forbidden),patch.object(b.Path,'resolve',side_effect=forbidden):
            for value in NAMESPACES:
                try:b.safe_local(value,False)
                except b.BundleError:refused.append(value)
                except AssertionError:pass
        self.assertEqual(touched,[],'unsupported namespace must be rejected lexically before any filesystem access')
        self.assertEqual(refused,NAMESPACES)
    def test_disjoint_validates_all_namespaces_before_any_resolve(self):
        touched=[];refused=[]
        def forbidden(*args,**kwargs):
            touched.append('resolve')
            raise AssertionError('no filesystem resolution permitted')
        with patch.object(b.Path,'lstat',side_effect=forbidden),patch.object(b.Path,'resolve',side_effect=forbidden):
            for value in NAMESPACES:
                try:b.disjoint([r'C:\synthetic-local-only',value])
                except b.BundleError:refused.append(value)
                except AssertionError:pass
        self.assertEqual(touched,[])
        self.assertEqual(refused,NAMESPACES)
    def test_authenticated_original_root_namespace_is_purely_refused(self):
        with tempfile.TemporaryDirectory() as temp:
            root=Path(temp);roots,db,pin=fixture.BundleTests().fixture(root);artifact=root/'safe.enc';password='synthetic local namespace passphrase'
            b.create_bundle(roots,db,pin,artifact,password,'a'*40,b.MAINTENANCE);original=b.unseal(artifact.read_bytes(),password)
            touched=[];refused=[]
            def forbidden(*args,**kwargs):
                touched.append('filesystem operation')
                raise AssertionError('no metadata namespace filesystem access permitted')
            with patch.object(b.Path,'lstat',side_effect=forbidden),patch.object(b.Path,'resolve',side_effect=forbidden):
                for value in NAMESPACES:
                    payload=copy.deepcopy(original);payload['manifest']['source_roots'][3]=value
                    try:b.validate_payload(payload,pin)
                    except b.BundleError:refused.append(value)
            self.assertEqual(touched,[])
            self.assertEqual(refused,NAMESPACES)
