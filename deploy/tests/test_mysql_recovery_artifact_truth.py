"""Frozen regression for current backup publication and query-output truth defects."""
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest

spec=importlib.util.spec_from_file_location('recovery_artifact_truth',Path(__file__).parents[1]/'mysql_recovery.py')
r=importlib.util.module_from_spec(spec); spec.loader.exec_module(r)

class ArtifactTruthTest(unittest.TestCase):
    def test_recovery_artifact_truth(self):
        class ControlledSource:
            identity={'host':'127.0.0.1','port':54321,'database':'fixture','datadir':'owned'}
            def __init__(self,dump): self.dump=dump
            def verify(self): return '8.0.42'
            def inventory(self): return {'tables':{'t':{'rows':1}},'schema_versions':{'t_app_schema_version':[{'version':'V1','checksum':'fixture'}]},'routines':{},'triggers':[]}
            def run(self,program,options):
                return b'mysql 8.0.42' if '--version' in options else self.dump
        valid=b'CREATE TABLE t(id INT);\n-- Dump completed on 2026-11-16\n'
        for label,dump in [('empty',b''),('truncated',b'CREATE TABLE t(id INT);'),('redirect',b'USE other;\n'+valid)]:
            with tempfile.TemporaryDirectory() as temp:
                artifact=Path(temp)/'backup'
                with self.assertRaises(r.RecoveryError): r.backup(ControlledSource(dump),artifact)
                self.assertEqual(dump,(artifact/'dump.sql').read_bytes(),'failed client bytes retained for diagnosis')
                published=artifact/'manifest.json'
                self.assertFalse(published.exists() and json.loads(published.read_bytes()).get('status')=='COMPLETE','rejected backup must never publish COMPLETE')
                failure=json.loads((artifact/'failure.json').read_bytes())
                self.assertEqual('FAILED',failure['status'])
        with tempfile.TemporaryDirectory() as temp:
            artifact=Path(temp)/'backup'
            result=r.backup(ControlledSource(valid),artifact)
            manifest=r.verify_artifact(artifact,result['manifest_sha256'])
            self.assertEqual('COMPLETE',manifest['status'])
            before={p.name:p.read_bytes() for p in artifact.iterdir()}
            with self.assertRaises(FileExistsError): r.backup(ControlledSource(valid),artifact)
            self.assertEqual(before,{p.name:p.read_bytes() for p in artifact.iterdir()},'existing backup cannot be overwritten')
        class OutputClient(r.Client):
            def __init__(self,raw): self.raw=raw
            def run(self,*args,**kwargs): return self.raw
        for raw in [b'',b'not xml',b'<resultset><row>',b'<unexpected/>']:
            with self.assertRaises(r.RecoveryError,msg='non-resultset output cannot masquerade as empty inventory'):
                OutputClient(raw).query('SELECT * FROM t')
        self.assertEqual([],OutputClient(b'<resultset/>').query('SELECT * FROM empty_t'))

if __name__=='__main__': unittest.main()
