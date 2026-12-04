import unittest
from unittest.mock import patch
import test_recovery_bundle as fixture
b=fixture.b
class LocalComponentAliases(unittest.TestCase):
    def test_absolute_device_and_alias_components_refuse_before_lstat(self):
        values=[r'C:\synthetic\CONIN$',r'C:\synthetic\CONOUT$.txt',r'C:\synthetic .\child',r'C:\synthetic\artifact.enc:stream']
        touched=[];refused=[]
        def forbidden(*args,**kwargs):
            touched.append('filesystem access')
            raise AssertionError('unsafe local component must never reach filesystem')
        with patch.object(b.Path,'lstat',side_effect=forbidden),patch.object(b.Path,'resolve',side_effect=forbidden):
            for value in values:
                try:b.safe_local(value,False)
                except b.BundleError:refused.append(value)
                except AssertionError:pass
        self.assertEqual(touched,[])
        self.assertEqual(refused,values)
