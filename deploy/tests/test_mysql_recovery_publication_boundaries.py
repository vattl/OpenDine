"""Additional failure/empty-query boundary checks; separate from immutable canonical cycle."""
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

spec=importlib.util.spec_from_file_location('recovery_publication_boundaries',Path(__file__).parents[1]/'mysql_recovery.py')
r=importlib.util.module_from_spec(spec); spec.loader.exec_module(r)

class Source:
    identity={'host':'127.0.0.1','port':54321,'database':'fixture','datadir':'owned'}
    def verify(self): return '8.0.42'
    def inventory(self): return {'tables':{'t':{'rows':1}},'schema_versions':{'t_app_schema_version':[{'version':'V1','checksum':'fixture'}]},'routines':{},'triggers':[]}
    def run(self,program,options):
        return b'mysql 8.0.42' if '--version' in options else b'CREATE TABLE t(id INT);\n-- Dump completed on 2026-11-16\n'

class PublicationBoundaryTest(unittest.TestCase):
    def test_failed_atomic_publication_has_no_consumable_manifest(self):
        with tempfile.TemporaryDirectory() as temp:
            artifact=Path(temp)/'backup'
            replace=r.os.replace
            def interrupted(source,target):
                if Path(target).name=='manifest.json': raise OSError('controlled publication interruption')
                return replace(source,target)
            with patch.object(r.os,'replace',side_effect=interrupted):
                with self.assertRaises(OSError): r.backup(Source(),artifact)
            self.assertFalse((artifact/'manifest.json').exists())
            self.assertTrue((artifact/'dump.sql').exists())
            self.assertEqual('manifest_publication',json.loads((artifact/'failure.json').read_bytes())['stage'])
            with self.assertRaises(FileNotFoundError): r.verify_artifact(artifact,'0'*64)

    def test_source_client_and_stability_failure_are_truthful(self):
        class Unavailable(Source):
            def verify(self): raise r.RecoveryError('controlled client failure')
        class Changing(Source):
            calls=0
            def inventory(self):
                self.calls+=1
                result=super().inventory()
                result['tables']['t']['rows']=self.calls
                return result
        for client in [Unavailable(),Changing()]:
            with tempfile.TemporaryDirectory() as temp:
                artifact=Path(temp)/'backup'
                with self.assertRaises(r.RecoveryError): r.backup(client,artifact)
                self.assertFalse((artifact/'manifest.json').exists())
                self.assertEqual('FAILED',json.loads((artifact/'failure.json').read_bytes())['status'])

    def test_xml_shapes_and_client_error_cannot_be_empty_data(self):
        class Output(r.Client):
            def __init__(self,raw): self.raw=raw
            def run(self,*args,**kwargs):
                if self.raw is None: raise r.RecoveryError('controlled mysql exit failure')
                return self.raw
        for raw in [None,b'<resultset><unexpected/></resultset>',b'<resultset><row><field/></row></resultset>',b'<resultset><row><field name="a"/><field name="a"/></row></resultset>']:
            with self.assertRaises(r.RecoveryError): Output(raw).query('SELECT * FROM t')
        self.assertEqual([],Output(b'<resultset statement="SELECT * FROM empty"/>').query('SELECT * FROM empty'))
        self.assertEqual([{'n':None,'e':'','d':'1234567890123456789012.12345678'}],Output(b'<resultset xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"><row><field name="n" xsi:nil="true"/><field name="e"/><field name="d">1234567890123456789012.12345678</field></row></resultset>').query('SELECT * FROM t'))

if __name__=='__main__': unittest.main()
