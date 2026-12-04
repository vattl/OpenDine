"""Required migration lineage safety discovered during real recovery verification."""
import importlib.util
from pathlib import Path
import tempfile
import unittest
spec=importlib.util.spec_from_file_location('recovery_history',Path(__file__).parents[1]/'mysql_recovery.py')
r=importlib.util.module_from_spec(spec);spec.loader.exec_module(r)

class HistoryContractTest(unittest.TestCase):
    def test_recovery_contract(self):
        class SourceWithoutMigrationLineage:
            identity={'host':'127.0.0.1','port':54321,'database':'fixture','datadir':'owned'}
            def verify(self): return '8.0.42'
            def inventory(self): return {'tables':{'orders':{'rows':1}},'schema_versions':{},'routines':{},'triggers':[]}
            def run(self,program,options): return b'CREATE TABLE orders(id INT);\n-- Dump completed on 2026-11-16\n'
        with tempfile.TemporaryDirectory() as temp:
            with self.assertRaises(r.RecoveryError,msg='backup without migration version/checksum lineage must be refused'):
                r.backup(SourceWithoutMigrationLineage(),Path(temp)/'artifact')

if __name__=='__main__': unittest.main()
