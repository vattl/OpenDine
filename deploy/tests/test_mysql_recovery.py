import hashlib
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest

spec=importlib.util.spec_from_file_location("mysql_recovery",Path(__file__).parents[1]/"mysql_recovery.py")
r=importlib.util.module_from_spec(spec)
spec.loader.exec_module(r)

class RecoveryContractTest(unittest.TestCase):
    def test_recovery_contract(self):
        with tempfile.TemporaryDirectory() as temp:
            p=Path(temp)
            dump=b"CREATE TABLE t (id int PRIMARY KEY);\nINSERT INTO t VALUES (1);\n-- Dump completed on 2026-11-16\n"
            (p/'dump.sql').write_bytes(dump)
            manifest={"format":1,"status":"COMPLETE","dump_sha256":hashlib.sha256(dump).hexdigest(),"dump_bytes":len(dump),"source":{"host":"127.0.0.1","port":59001,"database":"source_db","datadir":"C:/owned"},"inventory":{"tables":{"t":{}}}}
            (p/'manifest.json').write_text(json.dumps(manifest),encoding='utf-8')
            pin=hashlib.sha256((p/'manifest.json').read_bytes()).hexdigest()
            self.assertEqual(manifest,r.verify_artifact(p,pin),"valid bound backup must be independently verifiable")
            (p/'dump.sql').write_bytes(dump[:-12])
            with self.assertRaises(r.RecoveryError): r.verify_artifact(p,pin)
            (p/'dump.sql').write_bytes(dump)
            with self.assertRaises(r.RecoveryError): r.verify_artifact(p,'0'*64)
            same=dict(manifest['source'])
            with self.assertRaises(r.RecoveryError): r.validate_target(same,same)
            different=dict(same,database='target_db')
            self.assertIsNone(r.validate_target(same,different))
            with self.assertRaises(r.RecoveryError): r.validate_target(same,dict(different,database='bad; DROP DATABASE source_db'))

if __name__=='__main__': unittest.main()
