"""Independent synthetic business examples through the existing offline CLI."""
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

CLI = Path(__file__).resolve().parents[1] / 'mysql_recovery.py'

def export(users=None, merges=None, recharges=None, personal=None):
    value = {'format': 'opendine.legacy-identity-export', 'version': 1,
             'users': users or [], 'merges': merges or [], 'recharges': recharges or []}
    if personal is not None:
        value['personal'] = personal
    return value

def user(row_id, openid, phone=None, target=None):
    return {'id': row_id, 'openid': openid, 'phone': phone, 'merged_into_user_id': target}

class LegacyReviewCLI(unittest.TestCase):
    def invoke(self, source, output, *extra):
        return subprocess.run([sys.executable, '-B', str(CLI), 'review-legacy',
                               '--input', str(source), '--output', str(output), *extra],
                              capture_output=True, text=True, timeout=15)

    def test_cli_case_distinct_review_only(self):
        with tempfile.TemporaryDirectory() as folder:
            source = Path(folder) / 'export.json'
            output = Path(folder) / 'report.json'
            raw = json.dumps(export([user(1, 'OpenCase'), user(2, 'opencase')],
                recharges=[{'id': 10, 'user_id': 1, 'openid': 'historicalOnly'}])).encode()
            source.write_bytes(raw)
            # Existing recovery boundary is callable; the requested valid capability is absent.
            result = self.invoke(source, output)
            self.assertEqual(result.returncode, 0, 'valid offline review capability is absent: ' + result.stderr)
            report = json.loads(output.read_bytes())
            self.assertEqual(report['scope'], 'PROVIDED_ROWS_ONLY')
            self.assertEqual(report['status'], 'REVIEW_ONLY')
            refs = {r['reference_sha256']: r for r in report['references']}
            for key, row in [('OpenCase', 1), ('opencase', 2)]:
                evidence = refs[hashlib.sha256(key.encode()).hexdigest()]
                self.assertEqual(evidence['classification'], 'CURRENT_REFERENCE_ONLY')
                self.assertEqual(evidence['current_user_ids'], [row])
            self.assertEqual(refs[hashlib.sha256(b'historicalOnly').hexdigest()]['classification'], 'AUDIT_ONLY')
            self.assertEqual(report['input_sha256'], hashlib.sha256(raw).hexdigest())
            self.assertEqual(source.read_bytes(), raw)
            second = Path(folder) / 'repeat.json'
            self.assertEqual(self.invoke(source, second).returncode, 0)
            self.assertEqual(second.read_bytes(), output.read_bytes())
            for private in ['OpenCase', 'opencase', 'historicalOnly', 'PROVEN']:
                self.assertNotIn(private, output.read_text())
            help_result = subprocess.run([sys.executable, '-B', str(CLI), '--help'], capture_output=True, text=True)
            self.assertEqual(help_result.returncode, 0)
            self.assertIn('backup', help_result.stdout)
            self.assertIn('restore', help_result.stdout)

if __name__ == '__main__':
    unittest.main()
