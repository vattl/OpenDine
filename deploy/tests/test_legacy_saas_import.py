import csv
import io
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest


CLI = Path(__file__).resolve().parents[1] / 'mysql_recovery.py'
FACT_COLUMNS = (
    'tenant_id,saas_store_id,source_id,source_record_id,external_order_no,business_date,'
    'order_status,gross_amount_fen,discount_amount_fen,net_amount_fen,refund_amount_fen'
)
EVIDENCE_COLUMNS = (
    'tenant_id,saas_store_id,source_id,source_record_id,completed_at,currency,paid_fen,refunded_fen'
)
COVERAGE_COLUMNS = 'tenant_id,saas_store_id,source_id,business_date,close_status,order_count'
FACT_A = '12,34,56,source-a,order-A,2026-11-01,PAID,1000,100,900,0'
FACT_B = '12,34,56,source-b,order-B,2026-11-02,REFUNDED,2000,250,1750,450'
EVIDENCE_A = '12,34,56,source-a,2026-11-02T05:59:59.999+08:00,CNY,900,0'
EVIDENCE_B = '12,34,56,source-b,2026-11-02T06:00:00+08:00,CNY,1750,450'
COVERAGE_A = '12,34,56,2026-11-01,CLOSED,1'
COVERAGE_B = '12,34,56,2026-11-02,CLOSED,1'


class LegacySaasImportTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.facts = self.root / 'v2-facts.csv'
        self.evidence = self.root / 'payment-evidence.csv'
        self.coverage = self.root / 'closed-days.csv'
        self.output = self.root / 'analytics-import.csv'

    def write_input(self, facts=(FACT_B, FACT_A), evidence=(EVIDENCE_A, EVIDENCE_B),
                    coverage=(COVERAGE_A, COVERAGE_B)):
        self.facts.write_text('\n'.join([FACT_COLUMNS, *facts]) + '\n', encoding='utf-8')
        self.evidence.write_text('\n'.join([EVIDENCE_COLUMNS, *evidence]) + '\n', encoding='utf-8')
        self.coverage.write_text('\n'.join([COVERAGE_COLUMNS, *coverage]) + '\n', encoding='utf-8')

    def invoke(self, publish=True, include_coverage=True, **overrides):
        flags = {
            'facts': str(self.facts), 'evidence': str(self.evidence),
            'source-tenant': '12', 'source-store': '34', 'source-id': '56',
            'target-tenant': '120', 'target-store': '340', 'timezone': 'Asia/Shanghai',
            'close': '06:00:00', 'from': '2026-11-01', 'through': '2026-11-02',
        }
        if publish:
            flags['output'] = str(self.output)
        if include_coverage:
            flags['coverage'] = str(self.coverage)
        flags.update(overrides)
        command = [sys.executable, '-B', str(CLI), 'prepare-v2-saas-import']
        for flag, value in flags.items():
            command.extend(['--' + flag, value])
        return subprocess.run(command, capture_output=True, text=True, timeout=15)

    def test_exact_provenance_yields_existing_api_format(self):
        self.write_input()
        raw_inputs = (self.facts.read_bytes(), self.evidence.read_bytes())
        dry_run = self.invoke(publish=False)
        self.assertEqual(dry_run.returncode, 0, dry_run.stderr or dry_run.stdout)
        dry_report = json.loads(dry_run.stdout)
        self.assertEqual(dry_report['status'], 'DRY_RUN')
        self.assertFalse(self.output.exists())

        result = self.invoke()
        self.assertEqual(result.returncode, 0, result.stderr or result.stdout)
        report = json.loads(result.stdout)
        self.assertEqual(report['status'], 'PREPARED')
        self.assertEqual(report['receiver'], '/admin/me/saas/tenants/120/stores/340/analytics/imports')
        self.assertEqual(report['rows'], 2)
        self.assertEqual(dry_report['output_sha256'], report['output_sha256'])
        rows = list(csv.reader(io.StringIO(self.output.read_text(encoding='ascii'))))
        self.assertEqual(rows, [
            ['externalOrderId', 'completedAt', 'paidFen', 'refundedFen', 'costFen'],
            ['order-A', '2026-11-01T21:59:59.999000Z', '900', '0', ''],
            ['order-B', '2026-11-01T22:00:00Z', '1750', '450', ''],
        ])
        self.assertEqual((self.facts.read_bytes(), self.evidence.read_bytes()), raw_inputs)

    def test_deterministic_bytes_and_no_clobber(self):
        self.write_input()
        result = self.invoke()
        self.assertEqual(result.returncode, 0, result.stderr or result.stdout)
        first = self.output.read_bytes()
        self.write_input(facts=(FACT_A, FACT_B), evidence=(EVIDENCE_B, EVIDENCE_A))
        self.assertNotEqual(self.invoke().returncode, 0)
        self.assertEqual(self.output.read_bytes(), first)
        self.output = self.root / 'repeat.csv'
        result = self.invoke()
        self.assertEqual(result.returncode, 0, result.stderr or result.stdout)
        self.assertEqual(self.output.read_bytes(), first)

    def test_wrong_scope_missing_extra_or_duplicate_evidence(self):
        for bad_facts, bad_evidence, code in [
            ((FACT_A, FACT_B.replace('12,34,56,', '13,34,56,')), (EVIDENCE_A, EVIDENCE_B), 'SCOPE_MISMATCH'),
            ((FACT_A, FACT_B), (EVIDENCE_A, EVIDENCE_B.replace('12,34,56,', '12,34,57,')), 'SCOPE_MISMATCH'),
            ((FACT_A, FACT_B), (EVIDENCE_A,), 'EVIDENCE_MISSING'),
            ((FACT_A,), (EVIDENCE_A, EVIDENCE_B), 'EVIDENCE_EXTRA'),
            ((FACT_A, FACT_B), (EVIDENCE_A, EVIDENCE_B, EVIDENCE_A), 'EVIDENCE_DUPLICATE'),
            ((FACT_A, FACT_B.replace('order-B', 'order-A')), (EVIDENCE_A, EVIDENCE_B), 'FACT_DUPLICATE'),
        ]:
            with self.subTest(code=code, facts=bad_facts, evidence=bad_evidence):
                self.write_input(bad_facts, bad_evidence)
                result = self.invoke()
                self.assertNotEqual(result.returncode, 0)
                self.assertEqual(json.loads(result.stdout)['reason'], code)
                self.assertFalse(self.output.exists())

    def test_amount_period_and_time_conflicts_refuse_export(self):
        for fact, evidence, code in [
            (FACT_A.replace(',900,0', ',899,0'), EVIDENCE_A, 'AMOUNT_CONFLICT'),
            (FACT_A, EVIDENCE_A.replace(',900,0', ',900,1'), 'AMOUNT_CONFLICT'),
            (FACT_B.replace(',1750,450', ',1750,1800'), EVIDENCE_B, 'AMOUNT_CONFLICT'),
            (FACT_A.replace('PAID', 'CANCELLED'), EVIDENCE_A, 'STATUS_UNSUPPORTED'),
            (FACT_A, EVIDENCE_A.replace('+08:00', ''), 'COMPLETION_INVALID'),
            (FACT_A, EVIDENCE_A.replace('+08:00', '-00:00'), 'COMPLETION_INVALID'),
            (FACT_A, EVIDENCE_A.replace('CNY', 'USD'), 'CURRENCY_UNSUPPORTED'),
            (FACT_A, EVIDENCE_A.replace('05:59:59.999', '06:00:00'), 'BUSINESS_DAY_CONFLICT'),
        ]:
            with self.subTest(code=code, fact=fact, evidence=evidence):
                self.write_input((fact,), (evidence,))
                result = self.invoke()
                self.assertNotEqual(result.returncode, 0)
                self.assertEqual(json.loads(result.stdout)['reason'], code)
                self.assertFalse(self.output.exists())

        self.write_input()
        result = self.invoke(**{'through': '2026-12-31', 'from': '2026-01-01'})
        self.assertEqual(json.loads(result.stdout)['reason'], 'TARGET_WINDOW_INVALID')
        self.assertFalse(self.output.exists())

    def test_wrong_header_and_sensitive_values_do_not_leak(self):
        self.write_input()
        self.facts.write_text('secret-looking-value\n', encoding='utf-8')
        result = self.invoke()
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(json.loads(result.stdout)['reason'], 'FACT_HEADER_INVALID')
        self.assertNotIn('secret-looking-value', result.stdout + result.stderr)
        self.assertFalse(self.output.exists())

    def test_coverage_needs_matching_closed_source_counts(self):
        self.write_input(facts=(FACT_A,), evidence=(EVIDENCE_A,))
        result = self.invoke(include_coverage=False)
        self.assertNotEqual(result.returncode, 0, 'a partial period without close evidence must be refused')
        self.assertFalse(self.output.exists())

        for coverage, reason in [
            ((COVERAGE_A,), 'COVERAGE_MISSING'),
            ((COVERAGE_A, COVERAGE_B), 'COVERAGE_COUNT_CONFLICT'),
            ((COVERAGE_A, COVERAGE_A), 'COVERAGE_DUPLICATE'),
            ((COVERAGE_A, COVERAGE_B.replace('CLOSED', 'REOPENED')), 'COVERAGE_DAY_INVALID'),
            ((COVERAGE_A, COVERAGE_B.replace('12,34,56,', '12,99,56,')), 'SCOPE_MISMATCH'),
        ]:
            with self.subTest(reason=reason):
                self.write_input(facts=(FACT_A,), evidence=(EVIDENCE_A,), coverage=coverage)
                result = self.invoke()
                self.assertNotEqual(result.returncode, 0)
                self.assertEqual(json.loads(result.stdout)['reason'], reason)
                self.assertFalse(self.output.exists())

        self.write_input(facts=(FACT_A,), evidence=(EVIDENCE_A,),
                         coverage=(COVERAGE_A, COVERAGE_B.replace('CLOSED,1', 'CLOSED,0')))
        result = self.invoke()
        self.assertEqual(result.returncode, 0, result.stdout or result.stderr)
        self.assertEqual(json.loads(result.stdout)['rows'], 1)


if __name__ == '__main__':
    unittest.main()
