"""Validate a scoped V2 settlement export and prepare a dev SaaS analytics CSV offline."""

import argparse
from collections import Counter
import csv
from datetime import date, datetime, time, timedelta, timezone
import io
import json
import os
import re
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

from legacy_identity_review import ReviewError, local_path, publish, read_export, sha


SCOPE_COLUMNS = ('tenant_id', 'saas_store_id', 'source_id')
FACT_COLUMNS = (*SCOPE_COLUMNS, 'source_record_id', 'external_order_no', 'business_date',
                'order_status', 'gross_amount_fen', 'discount_amount_fen', 'net_amount_fen',
                'refund_amount_fen')
EVIDENCE_COLUMNS = (*SCOPE_COLUMNS, 'source_record_id', 'completed_at', 'currency',
                    'paid_fen', 'refunded_fen')
COVERAGE_COLUMNS = (*SCOPE_COLUMNS, 'business_date', 'close_status', 'order_count')
TARGET_HEADER = 'externalOrderId,completedAt,paidFen,refundedFen,costFen'
MAX_ROWS = 5000
MAX_OUTPUT_BYTES = 1024 * 1024
ORDER_ID = re.compile(r'[A-Za-z0-9._:/-]{1,128}')
DATE = re.compile(r'[0-9]{4}-[0-9]{2}-[0-9]{2}')
OFFSET_TIMESTAMP = re.compile(
    r'[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}'
    r'(?:\.[0-9]{1,6})?(?:Z|[+-][0-9]{2}:[0-5][0-9])'
)


class ImportRefused(Exception):
    def __init__(self, reason, row=None):
        super().__init__(reason)
        self.row = row


class SafeParser(argparse.ArgumentParser):
    def error(self, message):
        self.exit(2, 'Invalid V2 SaaS import arguments.\n')


def positive_id(value):
    if not re.fullmatch(r'[1-9][0-9]{0,18}', value) or int(value) > 2**63 - 1:
        raise argparse.ArgumentTypeError('expected a positive BIGINT')
    return value


def target_window(args):
    try:
        if not DATE.fullmatch(args.from_date) or not DATE.fullmatch(args.through):
            raise ValueError()
        first, last = date.fromisoformat(args.from_date), date.fromisoformat(args.through)
        if first.year < 2000 or not 0 <= (last - first).days < 90:
            raise ValueError()
        if not re.fullmatch(r'[0-9]{2}:[0-9]{2}(?::[0-9]{2})?', args.close):
            raise ValueError()
        return first, last, ZoneInfo(args.timezone), time.fromisoformat(args.close)
    except (ValueError, ZoneInfoNotFoundError):
        raise ImportRefused('TARGET_WINDOW_INVALID') from None


def rows(raw, columns, label):
    try:
        reader = csv.reader(io.StringIO(raw.decode('utf-8-sig'), newline=''), strict=True)
        if tuple(next(reader, ())) != columns:
            raise ImportRefused(label + '_HEADER_INVALID')
        found = False
        for number, record in enumerate(reader, 2):
            if number - 1 > MAX_ROWS or len(record) != len(columns):
                raise ImportRefused(label + '_ROWS_INVALID', number)
            found = True
            yield number, dict(zip(columns, record))
        if not found:
            raise ImportRefused(label + '_ROWS_INVALID')
    except (UnicodeError, csv.Error):
        raise ImportRefused(label + '_CSV_INVALID') from None


def require_scope(row, scope, number):
    if tuple(row[column] for column in SCOPE_COLUMNS) != scope:
        raise ImportRefused('SCOPE_MISMATCH', number)


def source_record(row, scope, number):
    require_scope(row, scope, number)
    record_id = row['source_record_id']
    if not record_id or len(record_id) > 128 or any(ord(char) < 32 or ord(char) == 127 for char in record_id):
        raise ImportRefused('SOURCE_RECORD_INVALID', number)
    return record_id


def fen(value, number):
    if not re.fullmatch(r'[0-9]{1,12}', value):
        raise ImportRefused('AMOUNT_INVALID', number)
    return int(value)


def completion(value, number):
    if not OFFSET_TIMESTAMP.fullmatch(value) or value.endswith('-00:00'):
        raise ImportRefused('COMPLETION_INVALID', number)
    try:
        instant = datetime.fromisoformat(value)
        if abs(instant.utcoffset()) > timedelta(hours=18):
            raise ValueError()
        return instant.astimezone(timezone.utc)
    except (ValueError, OverflowError):
        raise ImportRefused('COMPLETION_INVALID', number) from None


def settlement_evidence(raw, scope):
    evidence = {}
    for number, row in rows(raw, EVIDENCE_COLUMNS, 'EVIDENCE'):
        record_id = source_record(row, scope, number)
        if record_id in evidence:
            raise ImportRefused('EVIDENCE_DUPLICATE', number)
        if row['currency'] != 'CNY':
            raise ImportRefused('CURRENCY_UNSUPPORTED', number)
        evidence[record_id] = (completion(row['completed_at'], number),
                               fen(row['paid_fen'], number), fen(row['refunded_fen'], number))
    return evidence


def closed_day_counts(raw, scope, first, last):
    expected_days = {(first + timedelta(days=offset)).isoformat()
                     for offset in range((last - first).days + 1)}
    declared = {}
    for number, row in rows(raw, COVERAGE_COLUMNS, 'COVERAGE'):
        require_scope(row, scope, number)
        day = row['business_date']
        count = row['order_count']
        if (day not in expected_days or row['close_status'] != 'CLOSED'
                or not re.fullmatch(r'[0-9]{1,4}', count) or int(count) > MAX_ROWS):
            raise ImportRefused('COVERAGE_DAY_INVALID', number)
        if day in declared:
            raise ImportRefused('COVERAGE_DUPLICATE', number)
        declared[day] = int(count)
    if declared.keys() != expected_days:
        raise ImportRefused('COVERAGE_MISSING')
    return declared


def canonical_sales(raw_facts, raw_evidence, raw_coverage, scope, window):
    first, last, zone, close = window
    evidence = settlement_evidence(raw_evidence, scope)
    declared_counts = closed_day_counts(raw_coverage, scope, first, last)
    observed_counts = Counter()
    sales = {}
    seen_records = set()
    for number, row in rows(raw_facts, FACT_COLUMNS, 'FACT'):
        record_id = source_record(row, scope, number)
        order = row['external_order_no']
        if not ORDER_ID.fullmatch(order):
            raise ImportRefused('EXTERNAL_ORDER_ID_INVALID', number)
        if record_id in seen_records or order in sales:
            raise ImportRefused('FACT_DUPLICATE', number)
        seen_records.add(record_id)
        if record_id not in evidence:
            raise ImportRefused('EVIDENCE_MISSING', number)
        instant, paid, refunded = evidence.pop(record_id)

        gross = fen(row['gross_amount_fen'], number)
        discount = fen(row['discount_amount_fen'], number)
        net_before_refund = fen(row['net_amount_fen'], number)
        if (paid == 0 or gross - discount != net_before_refund or paid != net_before_refund
                or refunded != fen(row['refund_amount_fen'], number) or refunded > paid):
            raise ImportRefused('AMOUNT_CONFLICT', number)
        expected_refunds = {'PAID': refunded == 0, 'REFUNDED': refunded > 0,
                            'PARTIAL_REFUND': 0 < refunded < paid}
        if not expected_refunds.get(row['order_status'], False):
            raise ImportRefused('STATUS_UNSUPPORTED', number)

        local = instant.astimezone(zone)
        day = local.date()
        if local.time() < close:
            day -= timedelta(days=1)
        if row['business_date'] != day.isoformat() or not first <= day <= last:
            raise ImportRefused('BUSINESS_DAY_CONFLICT', number)
        observed_counts[row['business_date']] += 1
        utc = instant.isoformat().removesuffix('+00:00') + 'Z'
        sales[order] = f'{order},{utc},{paid},{refunded},\n'
    if evidence:
        raise ImportRefused('EVIDENCE_EXTRA')
    if any(observed_counts[day] != count for day, count in declared_counts.items()):
        raise ImportRefused('COVERAGE_COUNT_CONFLICT')
    output = (TARGET_HEADER + '\n' + ''.join(sales[order] for order in sorted(sales))).encode('ascii')
    if len(output) > MAX_OUTPUT_BYTES:
        raise ImportRefused('OUTPUT_TOO_LARGE')
    return output, len(sales)


def main(argv):
    parser = SafeParser(prog='mysql_recovery.py prepare-v2-saas-import',
                        description=__doc__, allow_abbrev=False)
    for flag in ('facts', 'evidence', 'coverage', 'timezone', 'close', 'through'):
        parser.add_argument('--' + flag, required=True)
    for flag in ('source-tenant', 'source-store', 'source-id', 'target-tenant', 'target-store'):
        parser.add_argument('--' + flag, type=positive_id, required=True)
    parser.add_argument('--from', dest='from_date', required=True)
    parser.add_argument('--output', help='New absolute local CSV path. Omit for a dry run.')
    args = parser.parse_args(argv)

    try:
        scope = (args.source_tenant, args.source_store, args.source_id)
        window = target_window(args)
        facts = local_path(args.facts)
        evidence = local_path(args.evidence)
        coverage = local_path(args.coverage)
        if len({os.path.normcase(str(path)) for path in (facts, evidence, coverage)}) != 3:
            raise ImportRefused('INPUT_PATH_CONFLICT')
        raw_facts, raw_evidence = read_export(facts), read_export(evidence)
        raw_coverage = read_export(coverage)
        output, count = canonical_sales(raw_facts, raw_evidence, raw_coverage, scope, window)
        if args.output:
            publish(facts, args.output, output)
        receiver = f'/admin/me/saas/tenants/{args.target_tenant}/stores/{args.target_store}/analytics/imports'
        print(json.dumps({
            'status': 'PREPARED' if args.output else 'DRY_RUN', 'receiver': receiver,
            'from': args.from_date, 'through': args.through, 'rows': count,
            'facts_sha256': sha(raw_facts), 'evidence_sha256': sha(raw_evidence),
            'coverage_sha256': sha(raw_coverage), 'output_sha256': sha(output),
        }))
        return 0
    except ImportRefused as error:
        failure = {'status': 'FAILED', 'reason': str(error)}
        if error.row is not None:
            failure['row'] = error.row
        print(json.dumps(failure))
    except (ReviewError, OSError, ValueError, OverflowError):
        print(json.dumps({'status': 'FAILED', 'reason': 'LOCAL_FILE_OR_FORMAT_REFUSED'}))
    return 1
