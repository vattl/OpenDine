"""Independent Unicode CLI counterexamples from R01 quality review."""
import json
import hashlib
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from test_legacy_identity_review import CLI, export, user

class UnicodeReviewSemantics(unittest.TestCase):
    def report(self, users):
        with tempfile.TemporaryDirectory() as folder:
            source=Path(folder)/'export.json';output=Path(folder)/'report.json'
            raw=json.dumps(export(users)).encode();source.write_bytes(raw)
            result=subprocess.run([sys.executable,'-B',str(CLI),'review-legacy','--input',str(source),'--output',str(output)],capture_output=True,timeout=15)
            self.assertEqual(result.returncode,0,result.stdout+result.stderr)
            self.assertEqual(source.read_bytes(),raw)
            report=json.loads(output.read_bytes())
            self.assertEqual(report['scope'],'PROVIDED_ROWS_ONLY')
            self.assertEqual(report['status'],'REVIEW_ONLY')
            return report

    def test_unicode_review_semantics_c1_controls(self):
        values=['A\u0080B','A\u009fB']
        report=self.report([user(i+1,value) for i,value in enumerate(values)])
        refs={r['row_id']:r for r in report['references']}
        for i,value in enumerate(values):
            row=refs[i+1]
            self.assertEqual(row['classification'],'REVIEW_REQUIRED')
            self.assertIn('INVALID_REFERENCE',row['reason_codes'])
            self.assertEqual(row['current_user_ids'],[])
            self.assertEqual(row['reference_sha256'],hashlib.sha256(value.encode()).hexdigest())

    def test_unicode_review_semantics_java_utf16_phone(self):
        # First pair differs in Java: prefix phone has14 UTF16 units, not13.
        report=self.report([user(1,'a','861234567890\U0001f600'),user(2,'b','1234567890\U0001f600'),
            user(3,'c','+86 138-0000-0000'),user(4,'d','8613800000000')])
        self.assertEqual(report['phone_collisions'],[{'user_ids':[3,4],'reason_codes':['UNVERIFIED_PHONE_COLLISION']}])

if __name__=='__main__':unittest.main()
