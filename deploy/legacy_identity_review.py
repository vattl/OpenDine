"""Bounded offline historical-reference review; never an identity authority."""
import argparse
import ctypes
import hashlib
import json
import os
from pathlib import Path
import re
import stat
import tempfile
import unicodedata

MAX_BYTES = 4 * 1024 * 1024
MAX_ROWS = 10000
MAX_CHAIN = 8
MAX_ASSOCIATIONS = 100000
LIMITATION = 'Provided rows only. References and phone candidates do not prove historical ownership. Independent authorized review is required; no automatic merge or recovery decision.'

class ReviewError(Exception):
    """Generic refusal; values must never reach diagnostics."""


def sha(raw):
    return hashlib.sha256(raw).hexdigest()


def local_path(value, missing=False):
    # Reject namespaces before touching the filesystem, including remote Windows paths.
    value = os.fspath(value)
    if not isinstance(value, str) or not value or len(value) > 2048:
        raise ReviewError()
    if value.replace('/', '\\').startswith('\\\\') or '\x00' in value:
        raise ReviewError()
    path = Path(value)
    if not path.is_absolute() or '..' in path.parts:
        raise ReviewError()
    if os.name == 'nt':
        if not re.fullmatch('[A-Za-z]:', path.drive):
            raise ReviewError()
        for part in path.parts[1:]:
            stem = part.partition('.')[0].rstrip(' ').upper()
            if (part in {'.', '..'} or part[-1] in '. ' or re.search(r'[\x00-\x1f:*?"<>|]', part)
                    or stem in {'CON','PRN','AUX','NUL','CONIN$','CONOUT$'}
                    or re.fullmatch(r'(?:COM|LPT)[0-9\u00b9\u00b2\u00b3]', stem)):
                raise ReviewError()
        # Refuse drive aliases/redirectors without probing their destinations.
        kernel = ctypes.windll.kernel32
        query = kernel.QueryDosDeviceW
        query.argtypes = [ctypes.c_wchar_p, ctypes.POINTER(ctypes.c_wchar), ctypes.c_ulong]
        query.restype = ctypes.c_ulong
        buffer = ctypes.create_unicode_buffer(4096)
        if not query(path.drive, buffer, len(buffer)) or not re.fullmatch(r'\\Device\\HarddiskVolume[0-9]+', buffer.value, re.I):
            raise ReviewError()
    # Do not resolve: that would silently follow links before checking them.
    for node in [*reversed(path.parents), path]:
        try:
            info = node.lstat()
        except FileNotFoundError:
            if node == path and missing:
                return path
            raise ReviewError() from None
        if stat.S_ISLNK(info.st_mode) or getattr(info, 'st_file_attributes', 0) & 0x400:
            raise ReviewError()
        if node != path and not stat.S_ISDIR(info.st_mode):
            raise ReviewError()
    return path


def read_export(path):
    before = path.lstat()
    if not stat.S_ISREG(before.st_mode) or before.st_nlink != 1 or before.st_size > MAX_BYTES:
        raise ReviewError()
    fd = os.open(path, os.O_RDONLY | getattr(os, 'O_NOFOLLOW', 0) | getattr(os, 'O_BINARY', 0))
    with os.fdopen(fd, 'rb') as stream:
        opened = os.fstat(stream.fileno())
        raw = stream.read(MAX_BYTES + 1)
        after = os.fstat(stream.fileno())
    final = local_path(path).lstat()
    fields = lambda s: (s.st_dev, s.st_ino, s.st_size, s.st_mtime_ns, s.st_mode, s.st_nlink)
    # Windows path stat creation-time and handle stat change-time differ; compare like sources.
    if (len(raw) > MAX_BYTES or any(fields(s) != fields(before) for s in [opened, after, final])
            or before.st_ctime_ns != final.st_ctime_ns or opened.st_ctime_ns != after.st_ctime_ns):
        raise ReviewError()
    return raw


def pairs(items):
    result = {}
    for key, value in items:
        if key in result:
            raise ReviewError()
        result[key] = value
    return result


def identifier(value, nullable=False):
    if nullable and value is None:
        return
    if type(value) is not int or not 1 <= value <= 2147483647:
        raise ReviewError()


def text(value):
    if value is not None and (not isinstance(value, str) or len(value.encode('utf-8')) > 4096):
        raise ReviewError()


def decode(raw):
    # Depth scan respects quoted/escaped JSON; cap before the recursive parser.
    depth = 0
    quoted = escaped = False
    for char in raw.decode('utf-8'):
        if quoted:
            if escaped:
                escaped = False
            elif char == '\\':
                escaped = True
            elif char == '"':
                quoted = False
        elif char == '"':
            quoted = True
        elif char in '[{':
            depth += 1
            if depth > 16:
                raise ReviewError()
        elif char in ']}':
            depth -= 1
    def nonfinite(_):
        raise ReviewError()
    data = json.loads(raw.decode('utf-8'), object_pairs_hook=pairs, parse_constant=nonfinite)
    required = {'format','version','users','merges','recharges'}
    if (not isinstance(data, dict) or not required <= data.keys() or data.keys() - required - {'personal'}
            or data['format'] != 'opendine.legacy-identity-export' or type(data['version']) is not int or data['version'] != 1):
        raise ReviewError()
    schemas = {'users': {'id','openid','phone','merged_into_user_id'},
               'merges': {'id','primary_user_id','secondary_user_id','primary_openid','secondary_openid'},
               'recharges': {'id','user_id','openid'}, 'personal': {'id','user_id','openid'}}
    total = 0
    for table, columns in schemas.items():
        rows = data.setdefault(table, [])
        if not isinstance(rows, list):
            raise ReviewError()
        total += len(rows)
        if total > MAX_ROWS:
            raise ReviewError()
        seen = set()
        for row in rows:
            if not isinstance(row, dict) or row.keys() != columns:
                raise ReviewError()
            identifier(row['id'])
            if row['id'] in seen:
                raise ReviewError()
            seen.add(row['id'])
            for key, value in row.items():
                if key == 'id':
                    continue
                if key.endswith('user_id'):
                    identifier(value, nullable=True)
                else:
                    text(value)
    return data


def valid_reference(value):
    return (isinstance(value, str) and bool(value) and value == value.strip()
            and len(value.encode('utf-8')) <= 128 and not any(unicodedata.category(c) == 'Cc' for c in value))


def chain_reasons(row_id, users):
    seen = set()
    current = row_id
    for _ in range(MAX_CHAIN + 1):
        if current in seen:
            return ['CHAIN_CYCLE']
        if current not in users:
            return ['CHAIN_DANGLING']
        seen.add(current)
        target = users[current]['merged_into_user_id']
        if target is None:
            return []
        current = target
    return ['CHAIN_DEPTH_LIMIT']


def java_utf16_length(value):
    """Java String.length counts UTF16 code units rather than Unicode code points."""
    return len(value.encode('utf-16-le')) // 2


def normalize_phone(value):
    # Mirror Java String.trim and default (ASCII) regex \s, not Unicode stripping.
    if value is None:
        return None
    value = re.sub(r'^[\x00-\x20]+|[\x00-\x20]+$', '', value)
    value = re.sub(r'[ \t\n\x0b\f\r]+', '', value)
    if value.startswith('+86'):
        value = value[3:]
    elif java_utf16_length(value) == 13 and value.startswith('86'):
        value = value[2:]
    return value.replace('-', '') or None


def reference_status(value, current_ids):
    if not valid_reference(value):
        return 'REVIEW_REQUIRED', ['INVALID_REFERENCE']
    if len(current_ids) > 1:
        return 'AMBIGUOUS', ['DUPLICATE_CURRENT_ASSOCIATION']
    if current_ids:
        return 'CURRENT_REFERENCE_ONLY', ['CURRENT_NOT_HISTORICAL_PROOF']
    return 'AUDIT_ONLY', ['NO_CURRENT_ASSOCIATION']


def analyze(raw):
    data = decode(raw)
    users = {r['id']: r for r in data['users']}
    current = {}
    phones = {}
    for row in users.values():
        if valid_reference(row['openid']):
            current.setdefault(row['openid'], []).append(row['id'])
        phone = normalize_phone(row['phone'])
        if phone is not None:
            phones.setdefault(phone, []).append(row['id'])
    references = []
    associations = 0
    for table in ['users','merges','recharges','personal']:
        for row in data[table]:
            for field in sorted(k for k in row if k.endswith('openid')):
                value = row[field]
                candidates = current.get(value, []) if valid_reference(value) else []
                associations += len(candidates)
                if associations > MAX_ASSOCIATIONS:
                    raise ReviewError()
                ids = sorted(candidates)
                classification, reasons = reference_status(value, ids)
                pointer_field = ('primary_user_id' if field == 'primary_openid' else
                                 'secondary_user_id' if field == 'secondary_openid' else 'user_id')
                linked = row['id'] if table == 'users' else row[pointer_field]
                evidence_reasons = set()
                for row_id in set(ids + ([linked] if linked is not None else [])):
                    if row_id not in users:
                        evidence_reasons.add('MISSING_USER_REFERENCE')
                    else:
                        evidence_reasons.update(chain_reasons(row_id, users))
                if linked is None and table != 'users':
                    evidence_reasons.add('MISSING_USER_REFERENCE')
                if evidence_reasons:
                    classification = 'REVIEW_REQUIRED'
                    reasons.extend(sorted(evidence_reasons))
                references.append({'table':table, 'row_id':row['id'], 'field':field,
                    'reference_sha256':sha(value.encode('utf-8')) if value is not None else None,
                    'classification':classification, 'reason_codes':sorted(reasons), 'current_user_ids':ids})
    collisions = [{'user_ids':sorted(ids), 'reason_codes':['UNVERIFIED_PHONE_COLLISION']}
                  for ids in phones.values() if len(set(ids)) > 1]
    return {'format':'opendine.legacy-identity-review', 'version':1, 'scope':'PROVIDED_ROWS_ONLY',
        'status':'REVIEW_ONLY', 'input_sha256':sha(raw), 'limitations':LIMITATION,
        'references':sorted(references, key=lambda r:(r['table'],r['row_id'],r['field'])),
        'phone_collisions':sorted(collisions, key=lambda r:r['user_ids'])}


def publish(source, output, raw):
    source = local_path(source)
    output = local_path(output, missing=True)
    if os.path.normcase(str(source)) == os.path.normcase(str(output)) or output.exists():
        raise ReviewError()
    fd, name = tempfile.mkstemp(prefix='.legacy-review-', dir=output.parent)
    temporary = Path(name)
    try:
        with os.fdopen(fd, 'wb') as stream:
            stream.write(raw)
            stream.flush()
            os.fsync(stream.fileno())
        local_path(source)
        local_path(output, missing=True)
        # link is atomic create-if-absent on both Windows and POSIX, no replace fallback.
        os.link(temporary, output)
    finally:
        temporary.unlink()


class SafeParser(argparse.ArgumentParser):
    def error(self, message):
        self.exit(2, 'Invalid offline review arguments.\n')


def main(argv):
    parser = SafeParser(description=__doc__, allow_abbrev=False)
    parser.add_argument('--input', required=True)
    parser.add_argument('--output', required=True)
    args = parser.parse_args(argv)
    try:
        source = local_path(args.input)
        output = local_path(args.output, missing=True)
        if source == output or output.exists():
            raise ReviewError()
        report = analyze(read_export(source))
        raw = (json.dumps(report, ensure_ascii=True, sort_keys=True, separators=(',',':')) + '\n').encode('ascii')
        publish(source, output, raw)
        print(json.dumps({'status':'REVIEW_ONLY'}))
        return 0
    except (ReviewError, OSError, ValueError, TypeError, RecursionError, UnicodeError):
        print(json.dumps({'status':'FAILED','message':'Offline review refused; verify the export contract and choose a new local report path.'}))
        return 1
