"""Contract for the published V1 migration history and isolated V2 entity mappings."""
import hashlib
from pathlib import Path
import re
import unittest


ROOT = Path(__file__).resolve().parents[2]
MIGRATIONS = ROOT / 'server/src/main/resources/db/migration'
SAAS = ROOT / 'server/src/main/java/com/lanf/saas'


class UnifiedSchemaTest(unittest.TestCase):
    def test_published_v1_history_and_unique_versions(self):
        seen = set()
        shipped = hashlib.sha256()
        for path in sorted(MIGRATIONS.glob('V*.sql')):
            version = int(path.name[1:path.name.index('__')])
            self.assertNotIn(version, seen, path.name)
            seen.add(version)
            if version <= 106:
                shipped.update(path.name.encode() + b'\0')
                shipped.update(path.read_bytes().replace(b'\r\n', b'\n') + b'\0')
        self.assertEqual('2535f1c97ea21c6ce431a4cde96f4d8d891fa7fa0528e9a868a802dc7684625a',
                         shipped.hexdigest(), 'The V1/stable 6bd89105 migration history is immutable')

    def test_v2_tables_are_owned_by_v2_entities(self):
        tables = set()
        for path in MIGRATIONS.glob('V*.sql'):
            if int(path.name[1:path.name.index('__')]) <= 106:
                continue
            sql = path.read_text(encoding='utf-8')
            for table in re.findall(r'CREATE TABLE(?: IF NOT EXISTS)?\s+`?(\w+)', sql, re.I):
                if table.startswith('saas_') and '__v2_saas_' in path.name:
                    self.fail('V2 migration creates a V1 SaaS table: ' + path.name)
                if not table.startswith('v2_saas_'):
                    continue
                self.assertNotIn(table, tables, path.name)
                tables.add(table)
        mapped = set()
        for path in SAAS.glob('*/entity/*.java'):
            match = re.search(r'@TableName\("(\w+)"\)', path.read_text(encoding='utf-8'))
            self.assertIsNotNone(match, path.name)
            self.assertTrue(match.group(1).startswith('v2_saas_'), path.name)
            mapped.add(match.group(1))
        self.assertTrue({'v2_saas_tenant', 'v2_saas_store', 'v2_saas_member', 'v2_saas_billing_order'} <= mapped)
        self.assertTrue(mapped <= tables, mapped - tables)
