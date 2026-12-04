"""Boundary checks added after the original frozen assertion; no live DB dependency."""
import importlib.util
from pathlib import Path
import tempfile
import unittest
spec=importlib.util.spec_from_file_location('recovery_boundaries',Path(__file__).parents[1]/'mysql_recovery.py')
r=importlib.util.module_from_spec(spec); spec.loader.exec_module(r)

class RecoveryBoundaryTest(unittest.TestCase):
    def test_recovery_contract_null_empty_precision(self):
        class XmlClient(r.Client):
            def run(self,*args,**kwargs):
                return b'''<?xml version="1.0"?><resultset xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"><row><field name="null" xsi:nil="true"/><field name="empty"></field><field name="decimal">1234567890123456789012.12345678</field></row></resultset>'''
        client=XmlClient('.',None,{})
        self.assertEqual([{'null':None,'empty':'','decimal':'1234567890123456789012.12345678'}],client.query('SELECT 1'))

    def test_recovery_contract_credentials_removed(self):
        with r.credential_file('synthetic','test-secret-no-business-use') as path:
            self.assertTrue(path.is_file())
            directory=path.parent
        self.assertFalse(path.exists())
        self.assertFalse(directory.exists())

    def test_recovery_contract_identifier_and_remote_refusal(self):
        source={'database':'source'}
        for name in ['mysql','sys','source','bad-name','x;DELETE','', 'a'*65]:
            with self.assertRaises(r.RecoveryError):
                r.validate_target(source,{'host':'127.0.0.1','port':54321,'database':name})
        with self.assertRaises(r.RecoveryError):
            r.validate_target(source,{'host':'example.com','port':54321,'database':'target'})

if __name__=='__main__': unittest.main()
