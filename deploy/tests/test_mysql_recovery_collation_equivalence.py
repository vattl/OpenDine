"""Current public restore contract: valid redundant charset is not a schema change."""
import importlib.util
from pathlib import Path
import tempfile
import unittest

spec=importlib.util.spec_from_file_location('recovery_collation_contract',Path(__file__).parents[1]/'mysql_recovery.py')
r=importlib.util.module_from_spec(spec);spec.loader.exec_module(r)
ORIGINAL="CREATE TABLE `t` (\n  `identity` varchar(128) COLLATE utf8mb4_unicode_ci DEFAULT NULL COMMENT 'CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci',\n  PRIMARY KEY (`identity`)\n) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci"
REDUNDANT=ORIGINAL.replace('varchar(128) COLLATE','varchar(128) CHARACTER SET utf8mb4 COLLATE',1)

def inventory(ddl):
    return {'tables':{'t':{'create':ddl,'rows':1,'data_sha256':'actual-controlled-row-digest'}},'schema_versions':{'t_app_schema_version':[{'version':'V001','checksum':'controlled-migration-checksum'}]},'routines':{},'triggers':[]}

class Source:
    identity={'host':'127.0.0.1','port':54321,'database':'source','datadir':'owned'}
    def verify(self):return '8.0.42'
    def inventory(self):return inventory(ORIGINAL)
    def run(self,program,options):
        return b'mysql8' if '--version' in options else (ORIGINAL+';\n-- Dump completed on 2026-11-16\n').encode()

class Target:
    identity=dict(Source.identity,database='target')
    def __init__(self,ddl):self.ddl=ddl;self.imported=False
    def verify(self):return '8.0.42'
    def inventory(self):return inventory(self.ddl) if self.imported else {'tables':{},'schema_versions':{},'routines':{},'triggers':[]}
    def run(self,program,options,data):self.imported=True;return b''
    def query(self,sql):
        if sql!='SELECT COLLATION_NAME, CHARACTER_SET_NAME FROM information_schema.COLLATION_CHARACTER_SET_APPLICABILITY':
            raise AssertionError('Unexpected schema capability query: '+sql)
        return [{'COLLATION_NAME':'utf8mb4_unicode_ci','CHARACTER_SET_NAME':'utf8mb4'},{'COLLATION_NAME':'utf8mb3_unicode_ci','CHARACTER_SET_NAME':'utf8mb3'}]

class CollationEquivalenceTest(unittest.TestCase):
    def restore(self,ddl):
        target=Target(ddl)
        with tempfile.TemporaryDirectory() as tmp:
            directory=Path(tmp)/'database';backup=r.backup(Source(),directory)
            result=r.restore(target,directory,backup['manifest_sha256'],'source','RESTORE target')
        self.assertTrue(target.imported)
        return result

    def test_valid_redundant_column_charset_preserves_restore(self):
        try:result=self.restore(REDUNDANT)
        except r.RecoveryError as failure:
            self.fail('MYSQL_VALID_REDUNDANT_COLUMN_CHARSET: equivalent valid charset/collation must restore: '+str(failure))
        self.assertEqual('SUCCESS',result['status'])
        self.assertTrue(result['verified_inventory'])

    def test_real_schema_differences_and_literal_changes_still_refuse(self):
        variants={
            'real_charset_and_collation':REDUNDANT.replace('CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci','CHARACTER SET utf8mb3 COLLATE utf8mb3_unicode_ci',1),
            'unverified_charset_pair':REDUNDANT.replace('CHARACTER SET utf8mb4','CHARACTER SET utf8mb3',1),
            'different_collation':REDUNDANT.replace('COLLATE utf8mb4_unicode_ci','COLLATE utf8mb4_general_ci',1),
            'different_type':REDUNDANT.replace('varchar(128)','char(128)',1),
            'different_length':REDUNDANT.replace('varchar(128)','varchar(129)',1),
            'different_default':REDUNDANT.replace('DEFAULT NULL',"DEFAULT 'other'",1),
            'different_nullable':REDUNDANT.replace('DEFAULT NULL','NOT NULL',1),
            'comment_literal':REDUNDANT.replace("COMMENT 'CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci'","COMMENT 'COLLATE utf8mb4_unicode_ci'",1),
            'table_collation':REDUNDANT.replace('COLLATE=utf8mb4_general_ci','COLLATE=utf8mb4_unicode_ci'),
            'key':REDUNDANT.replace('PRIMARY KEY','UNIQUE KEY'),
        }
        for label,ddl in variants.items():
            with self.subTest(label=label),self.assertRaisesRegex(r.RecoveryError,'restored inventory mismatch'):
                self.restore(ddl)

if __name__=='__main__':unittest.main()
