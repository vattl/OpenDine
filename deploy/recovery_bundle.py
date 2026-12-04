"""Explicit-source, authenticated small-scale recovery. See recovery-bundle.md."""
import argparse
import base64
import ctypes
import getpass
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import re
import stat
import struct
import subprocess
import sys
import time
import unicodedata

from cryptography.exceptions import InvalidTag
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from cryptography.hazmat.primitives.kdf.scrypt import Scrypt

_spec = importlib.util.spec_from_file_location('accepted_mysql_recovery', Path(__file__).with_name('mysql_recovery.py'))
mysql = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(mysql)
VERSION = '1.0'
MAGIC = b'ODRB\x01'
LIMIT = 128 * 1024 * 1024
ENVELOPE_LIMIT = 192 * 1024 * 1024
ENTRY_LIMIT = 4096
GROUPS = {'public', 'private', 'environment', 'config', 'jar'}
MAINTENANCE = 'NO_CONCURRENT_DDL_OR_DML'


class BundleError(Exception):
    """Refusal/failure; staged resources may remain and are never rolled back."""


def sha(raw):
    return hashlib.sha256(raw).hexdigest()


def encode(obj):
    return json.dumps(obj, ensure_ascii=True, sort_keys=True, separators=(',', ':')).encode('ascii')


def object_pairs(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise BundleError('duplicate JSON field')
        result[key] = value
    return result


def decode(raw):
    try:
        return json.loads(raw, object_pairs_hook=object_pairs)
    except (ValueError, UnicodeError, RecursionError):
        raise BundleError('invalid bounded JSON') from None


def pin(value):
    if not isinstance(value, str) or not re.fullmatch('[0-9a-f]{64}', value):
        raise BundleError('explicit SHA256 required')
    return value


def portable_path(value):
    if not isinstance(value, str) or not value or len(value) > 512:
        raise BundleError('invalid resource path')
    parts = value.split('/')
    for part in parts:
        # Windows resolves device stems before extensions and ignores stem-tail spaces.
        device_stem = part.partition('.')[0].rstrip(' ').upper()
        reserved_device = (device_stem in {'CON','PRN','AUX','NUL','CONIN$','CONOUT$'}
                           or re.fullmatch(r'(?:COM|LPT)[0-9\u00b9\u00b2\u00b3]',device_stem))
        if (not part or part in {'.', '..'} or part[-1] in '. '
                or len(part) > 128 or any(ord(c) < 32 for c in part)
                or re.search(r'[\\:*?"<>|]', part)
                or reserved_device):
            raise BundleError('unsafe portable path')
    return '/'.join(unicodedata.normalize('NFC', x).casefold() for x in parts)


def lexical_local(path):
    """Reject nonlocal namespaces before abspath, lstat, resolve or drive queries."""
    value = os.fspath(path)
    if not isinstance(value,str) or not value or len(value)>2048 or '\x00' in value:
        raise BundleError('unsupported local path')
    windows = value.replace('/',chr(92))
    if windows.startswith(chr(92)*2) or (os.name=='nt' and windows.startswith(chr(92)+'??'+chr(92))):
        raise BundleError('UNC and device namespaces forbidden')
    return value


def windows_drive(drive, allow_missing=False):
    """Read only the DOS drive-letter mapping; never open or enumerate its target."""
    if not re.fullmatch('[A-Za-z]:',drive):
        raise BundleError('ordinary local drive letter required')
    kernel = ctypes.windll.kernel32
    query = kernel.QueryDosDeviceW
    query.argtypes=[ctypes.c_wchar_p,ctypes.POINTER(ctypes.c_wchar),ctypes.c_ulong]
    query.restype=ctypes.c_ulong
    error = kernel.GetLastError;error.argtypes=[];error.restype=ctypes.c_ulong
    buffer=ctypes.create_unicode_buffer(4096)
    count=query(drive,buffer,len(buffer))
    if not count:
        missing=error() in {2,3}
        if allow_missing and missing:return False
        raise BundleError('drive mapping unavailable')
    # Reject SUBST/redirector/unknown mappings before querying a volume or lstat.
    if not re.fullmatch(r'\\Device\\(?:HarddiskVolume[0-9]+|CdRom[0-9]+|Floppy[0-9]+|Ramdisk[0-9]*)',buffer.value,re.I):
        raise BundleError('drive aliases and remote mappings forbidden')
    kind=kernel.GetDriveTypeW;kind.argtypes=[ctypes.c_wchar_p];kind.restype=ctypes.c_uint
    value=kind(drive+chr(92))
    if value==1 and allow_missing:return False
    if value not in {2,3,5,6}:
        raise BundleError('nonlocal or unknown drive type forbidden')
    return True


def local_absolute(path, allow_missing_drive=False):
    value=lexical_local(path)
    absolute=Path(os.path.abspath(value))  # lexical normalization, never resolve links
    present=True
    if os.name=='nt':
        drive,tail=os.path.splitdrive(str(absolute))
        for component in tail.replace('/',chr(92)).split(chr(92)):
            if not component:continue
            # Absolute input components obey the same reserved/alias safety policy,
            # without imposing relative manifest length limits on an ancestor name.
            stem=component.partition('.')[0].rstrip(' ').upper()
            if (component[-1] in '. ' or ':' in component or any(ord(c)<32 for c in component)
                    or re.search(r'[?"<>|]',component)
                    or stem in {'CON','PRN','AUX','NUL','CONIN$','CONOUT$'}
                    or re.fullmatch(r'(?:COM|LPT)[0-9\u00b9\u00b2\u00b3]',stem)):
                raise BundleError('unsafe absolute local path component')
        present=windows_drive(drive,allow_missing_drive)
    return absolute,present


def inspect_ancestors(path, allow_missing=False, final_may_be_missing=False, present=True):
    if not present:return
    for node in [*reversed(path.parents),path]:
        try:info=node.lstat()
        except FileNotFoundError:
            if allow_missing:return  # old source trees need not exist on recovery host
            if node==path and final_may_be_missing:return
            raise BundleError('missing path ancestor') from None
        if stat.S_ISLNK(info.st_mode) or getattr(info,'st_file_attributes',0)&0x400:
            raise BundleError('links/reparse points forbidden')
        if node!=path and not stat.S_ISDIR(info.st_mode):
            raise BundleError('non-directory ancestor forbidden')
        if stat.S_ISREG(info.st_mode) and info.st_nlink!=1:
            raise BundleError('hardlinks forbidden')


def safe_local(path, must_exist=True):
    path,present=local_absolute(path)
    inspect_ancestors(path,final_may_be_missing=not must_exist,present=present)
    return path


def historical_paths(paths):
    # Validate every namespace/drive before probing any existing ancestors.
    values=[lexical_local(path) for path in paths]
    prepared=[local_absolute(path,allow_missing_drive=True) for path in values]
    for path,present in prepared:
        inspect_ancestors(path,allow_missing=True,present=present)
    return [path for path,_ in prepared]


def disjoint(paths):
    values=[unicodedata.normalize('NFC',str(path)).casefold().rstrip('\\/') for path in historical_paths(paths)]
    for i,left in enumerate(values):
        for right in values[i+1:]:
            if left==right or left.startswith(right+os.sep) or right.startswith(left+os.sep):
                raise BundleError('source/artifact/target overlap')


def read_regular(path, maximum=LIMIT):
    path = safe_local(path)
    before = path.stat()
    if not stat.S_ISREG(before.st_mode) or before.st_size > maximum:
        raise BundleError('unsupported file type or size')
    # O_NOFOLLOW where available. Windows ancestor reparse checks above apply.
    fd = os.open(path, os.O_RDONLY | getattr(os, 'O_NOFOLLOW', 0))
    with os.fdopen(fd, 'rb') as stream:
        opened = os.fstat(stream.fileno())
        if (opened.st_dev, opened.st_ino, opened.st_nlink) != (before.st_dev, before.st_ino, 1):
            raise BundleError('file identity changed')
        raw = stream.read(maximum + 1)
        after = os.fstat(stream.fileno())
    final = safe_local(path).stat()
    fields = lambda s: (s.st_dev, s.st_ino, s.st_size, s.st_mtime_ns, s.st_mode, s.st_nlink)
    if len(raw) > maximum or fields(before) != fields(after) or fields(before) != fields(final) or before.st_ctime_ns != final.st_ctime_ns or opened.st_ctime_ns != after.st_ctime_ns:
        raise BundleError('source changed during read')
    return raw, stat.S_IMODE(before.st_mode)


def strict_walk(root):
    """Enumerate completely or refuse; scandir and entry-type errors are fatal."""
    pending = [safe_local(root)]
    nodes = 0
    while pending:
        directory = safe_local(pending.pop())
        directories, files = [], []
        try:
            with os.scandir(directory) as entries:
                for entry in entries:
                    nodes += 1
                    # Bounded enumeration includes fixed staging scaffold overhead.
                    if nodes > ENTRY_LIMIT + 16:
                        raise BundleError('directory enumeration node limit exceeded')
                    if entry.is_dir(follow_symlinks=False):
                        directories.append(entry.name)
                    else:
                        files.append(entry.name)
        except OSError:
            raise BundleError('directory enumeration failed; completeness unverified') from None
        yield directory, directories, files
        pending.extend(directory / name for name in reversed(directories))


def collect(roots):
    entries = []
    keys = set()
    used = 0
    for group in sorted(roots):
        root = safe_local(roots[group])
        if not root.is_dir():
            raise BundleError('explicit root must be a directory')
        count = 0
        for directory, dirs, files in strict_walk(root):
            for name in dirs + files:
                path = safe_local(Path(directory) / name)
                relative = group + '/' + path.relative_to(root).as_posix()
                key = portable_path(relative)
                if key in keys:
                    raise BundleError('case/Unicode collision')
                keys.add(key)
                if len(keys) > ENTRY_LIMIT: raise BundleError('entry limit exceeded')
                if path.is_dir():
                    continue
                raw, mode = read_regular(path)
                used += len(raw)
                count += 1
                if used > LIMIT or len(entries) >= ENTRY_LIMIT:
                    raise BundleError('resource limit exceeded')
                entries.append({'path': relative, 'size': len(raw), 'sha256': sha(raw),
                                'mode': mode, 'data': base64.b64encode(raw).decode('ascii')})
        if not count:
            raise BundleError('required component is empty')
    return entries


def derive(password, salt):
    if not isinstance(password, str) or not 16 <= len(password.encode('utf-8')) <= 1024:
        raise BundleError('passphrase must be 16..1024 UTF8 bytes')
    return Scrypt(salt=salt, length=32, n=2**17, r=8, p=1).derive(password.encode('utf-8'))


def seal(payload, password):
    raw = encode(payload)
    if len(raw) > ENVELOPE_LIMIT - 4096:
        raise BundleError('serialized resource limit exceeded')
    salt, nonce = os.urandom(16), os.urandom(12)
    header = encode({'format': 1, 'cipher': 'AES-256-GCM', 'kdf': 'scrypt',
                     'n': 2**17, 'r': 8, 'p': 1, 'salt': salt.hex(), 'nonce': nonce.hex()})
    prefix = MAGIC + struct.pack('>I', len(header)) + header
    return prefix + AESGCM(derive(password, salt)).encrypt(nonce, raw, prefix)


def unseal(raw, password):
    if not 30 < len(raw) <= ENVELOPE_LIMIT or raw[:5] != MAGIC:
        raise BundleError('unsupported envelope')
    length = struct.unpack('>I', raw[5:9])[0]
    if not 1 <= length <= 1024 or 9 + length + 16 >= len(raw):
        raise BundleError('invalid header length')
    header = decode(raw[9:9 + length])
    # Exact fixed allowlist BEFORE key derivation; attacker cannot raise KDF costs.
    if not isinstance(header, dict) or set(header) != {'format','cipher','kdf','n','r','p','salt','nonce'}:
        raise BundleError('unsupported header')
    if any(header.get(k) != v for k,v in {'format':1,'cipher':'AES-256-GCM','kdf':'scrypt','n':2**17,'r':8,'p':1}.items()):
        raise BundleError('unsupported crypto parameters')
    if not isinstance(header['salt'],str) or not re.fullmatch('[0-9a-f]{32}',header['salt']) or not isinstance(header['nonce'],str) or not re.fullmatch('[0-9a-f]{24}',header['nonce']):
        raise BundleError('invalid nonce/salt')
    try:
        plaintext = AESGCM(derive(password, bytes.fromhex(header['salt']))).decrypt(bytes.fromhex(header['nonce']), raw[9+length:], raw[:9+length])
    except InvalidTag:
        raise BundleError('authentication failed') from None
    return decode(plaintext)


def validate_payload(payload, database_pin):
    pin(database_pin)
    if not isinstance(payload,dict) or set(payload) != {'manifest','entries'}:
        raise BundleError('invalid payload')
    manifest, entries = payload['manifest'], payload['entries']
    if not isinstance(manifest,dict) or manifest.get('format') != 1 or manifest.get('tool_version') != VERSION or manifest.get('database_pin') != database_pin:
        raise BundleError('manifest version or independent database pin mismatch')
    pin(manifest.get('tool_sha256'));pin(manifest.get('mysql_tool_sha256'))
    if not isinstance(manifest.get('source_roots'),list) or len(manifest['source_roots']) != 6 or not all(isinstance(x,str) and Path(x).is_absolute() for x in manifest['source_roots']):
        raise BundleError('invalid original source roots')
    historical_paths(manifest['source_roots'])
    if not re.fullmatch('[0-9a-f]{40}',str(manifest.get('code_identity',''))):
        raise BundleError('invalid code identity')
    if not isinstance(entries,list) or not 1 <= len(entries) <= ENTRY_LIMIT:
        raise BundleError('invalid entry count')
    keys, paths, groups, decoded = set(), set(), set(), {}
    directory_spellings = {}
    used = 0
    for item in entries:
        if not isinstance(item,dict) or set(item) != {'path','size','sha256','mode','data'}:
            raise BundleError('invalid component')
        key = portable_path(item['path'])
        parts = item['path'].split('/')
        for depth in range(1,len(parts)):
            spelling = '/'.join(parts[:depth])
            canonical_directory = portable_path(spelling)
            if canonical_directory in directory_spellings and directory_spellings[canonical_directory] != spelling:
                raise BundleError('case/Unicode directory alias')
            directory_spellings[canonical_directory] = spelling
        if key in keys:
            raise BundleError('case/Unicode collision')
        keys.add(key); paths.add(item['path'])
        if len(keys | directory_spellings.keys()) > ENTRY_LIMIT:
            raise BundleError('filesystem node limit exceeded')
        group = item['path'].split('/')[0]
        if group not in GROUPS | {'database'} or '/' not in item['path']:
            raise BundleError('unknown component group')
        groups.add(group)
        if type(item['size']) != int or not 0 <= item['size'] <= LIMIT or type(item['mode']) != int or not 0 <= item['mode'] <= 0o777:
            raise BundleError('invalid size/permission metadata')
        try:
            data = base64.b64decode(item['data'],validate=True)
        except (ValueError,TypeError):
            raise BundleError('invalid component encoding') from None
        used += len(data)
        if used > LIMIT or len(data) != item['size'] or sha(data) != pin(item['sha256']):
            raise BundleError('component size/hash mismatch')
        decoded[item['path']] = data
    # Reject file-as-directory and case/Unicode prefix collisions before writes.
    for key in keys:
        if any('/'.join(key.split('/')[:i]) in keys for i in range(1,len(key.split('/')))):
            raise BundleError('file/directory collision')
    if groups != GROUPS | {'database'} or {p for p in paths if p.startswith('database/')} != {'database/dump.sql','database/manifest.json'}:
        raise BundleError('missing required component')
    dbraw = decoded['database/manifest.json']
    if sha(dbraw) != database_pin:
        raise BundleError('database manifest pin mismatch')
    dbmanifest = decode(dbraw)
    mysql.verify_dump(dbmanifest, decoded['database/dump.sql'])
    if manifest.get('schema_identity') != sha(encode(dbmanifest['inventory']['schema_versions'])):
        raise BundleError('schema identity mismatch')
    jars = [x for x in entries if x['path'].startswith('jar/')]
    if len(jars) != 1 or not jars[0]['path'].lower().endswith('.jar') or manifest.get('jar_identity') != jars[0]['sha256']:
        raise BundleError('exactly one bound JAR required')
    summary = [{k:v for k,v in x.items() if k != 'data'} for x in entries]
    if manifest.get('components') != summary:
        raise BundleError('manifest component mismatch')
    return decoded


def windows_acl(path, protect=False):
    literal = "'" + str(path).replace("'", "''") + "'"
    script = "$ErrorActionPreference='Stop';$env:PSModulePath=$PSHOME+'\\Modules';$p=" + literal + ";$sid=[Security.Principal.WindowsIdentity]::GetCurrent().User;"
    if protect:
        script += ("$acl=New-Object Security.AccessControl.DirectorySecurity;"
                   "$acl.SetAccessRuleProtection($true,$false);$acl.SetOwner($sid);"
                   "$rule=New-Object Security.AccessControl.FileSystemAccessRule($sid,'FullControl','ContainerInherit,ObjectInherit','None','Allow');"
                   "$acl.AddAccessRule($rule);Set-Acl -LiteralPath $p -AclObject $acl;")
    script += ("$acl=Get-Acl -LiteralPath $p;"
               "$rules=@($acl.Access|ForEach-Object {@{sid=$_.IdentityReference.Translate([Security.Principal.SecurityIdentifier]).Value;"
               "rights=[int]$_.FileSystemRights;allow=($_.AccessControlType -eq 'Allow')}});"
               "@{sid=$sid.Value;protected=$acl.AreAccessRulesProtected;rules=$rules}|ConvertTo-Json -Compress -Depth 4")
    result = subprocess.run(['powershell','-NoProfile','-NonInteractive','-Command',script],capture_output=True,timeout=30)
    if result.returncode:
        raise BundleError('cannot set/read protected Windows ACL')
    try:
        actual=json.loads(result.stdout.decode('utf-8-sig'))
        if not actual['rules'] or any(x['sid'] != actual['sid'] or not x['allow'] or x['rights'] != 2032127 for x in actual['rules']):
            raise BundleError('unexpected Windows file access grant')
        if protect and not actual['protected']:
            raise BundleError('Windows ACL inheritance not protected')
    except (ValueError,KeyError,TypeError):
        raise BundleError('invalid Windows ACL evidence') from None
    return actual


def restrict(directory):
    if os.name == 'nt':
        windows_acl(directory,protect=True)
    else:
        os.chmod(directory,0o700)
        if stat.S_IMODE(directory.stat().st_mode) != 0o700:
            raise BundleError('directory permissions not restricted')


def create_bundle(roots, database, database_pin, artifact, password, code_identity, maintenance):
    if set(roots) != GROUPS or maintenance != MAINTENANCE or not re.fullmatch('[0-9a-f]{40}', code_identity):
        raise BundleError('explicit required sources, code identity and maintenance assertion required')
    artifact = safe_local(artifact,False)
    if artifact.exists():
        raise BundleError('artifact already exists')
    roots = {k:safe_local(v) for k,v in roots.items()}
    database = safe_local(database)
    disjoint([*roots.values(),database,artifact])
    pin(database_pin)
    read_regular(database/'manifest.json');read_regular(database/'dump.sql')
    mysql.verify_artifact(database,database_pin)
    entries = collect({**roots,'database':database})
    if {x['path'] for x in entries if x['path'].startswith('database/')} != {'database/manifest.json','database/dump.sql'}:
        raise BundleError('database artifact must contain only verified manifest and dump')
    dbmanifest = decode(next(base64.b64decode(x['data']) for x in entries if x['path']=='database/manifest.json'))
    jars = [x for x in entries if x['path'].startswith('jar/')]
    if len(jars) != 1:
        raise BundleError('exactly one JAR source required')
    manifest = {'format':1,'tool_version':VERSION,'database_status':'VERIFIED','database_pin':database_pin,
                'code_identity':code_identity,'jar_identity':jars[0]['sha256'],
                'schema_identity':sha(encode(dbmanifest['inventory']['schema_versions'])),
                'tool_sha256':sha(Path(__file__).read_bytes()),
                'mysql_tool_sha256':sha(Path(mysql.__file__).read_bytes()),
                'source_roots':[str(p) for p in [*roots.values(),database]],
                'code_identity_scope':'operator-declared commit; actual tool/JAR bytes hashed independently',
                'consistency':'operator maintenance assertion; no cross-resource atomic snapshot',
                'components':[{k:v for k,v in x.items() if k != 'data'} for x in entries]}
    payload = {'manifest':manifest,'entries':entries}
    validate_payload(payload,database_pin)
    encrypted = seal(payload,password)
    # Recollect after expensive encryption, detect added/removed/changed resource data.
    if collect({**roots,'database':database}) != entries:
        raise BundleError('source mutation during packaging')
    mysql.verify_artifact(database,database_pin)
    safe_local(artifact,False)
    with artifact.open('xb') as stream:
        stream.write(encrypted);stream.flush();os.fsync(stream.fileno())
    return {'status':'ENCRYPTED','bundle_sha256':sha(encrypted),'database_pin':database_pin}


def receipt(target, status, manifest, stage):
    result = {'status':status,'stage':stage,'manifest':manifest,
              'atomic':False,'warning':'No rollback. Files/database may remain partially restored.'}
    raw = encode(result)
    # Replacing only our receipt is allowed; business files never overwritten.
    mysql.write_json_atomic(target/'recovery-state.json',raw)
    return result


def verify_stage(target, manifest):
    if os.name == 'nt': windows_acl(target)
    elif stat.S_IMODE(target.stat().st_mode) != 0o700: raise BundleError('target permissions changed')
    expected = set()
    for item in manifest['components']:
        relative = ('database/' + item['path'].split('/',1)[1]) if item['path'].startswith('database/') else 'resources/' + item['path']
        path = target / relative
        raw, mode = read_regular(path)
        if os.name == 'nt': windows_acl(path)
        if sha(raw) != item['sha256'] or len(raw) != item['size'] or mode != item['mode']:
            raise BundleError('staged component bytes/permissions changed')
        expected.add(relative)
    actual = set()
    for directory, dirs, files in strict_walk(target):
        for name in dirs + files:
            safe_local(Path(directory)/name)
        for name in files:
            relative = (Path(directory)/name).relative_to(target).as_posix()
            if relative != 'recovery-state.json': actual.add(relative)
    if actual != expected:
        raise BundleError('staged file set changed')


def stage_bundle(artifact, password, database_pin, target):
    artifact = safe_local(artifact)
    target = safe_local(target,False)
    disjoint([artifact,target])
    if target.exists() and (not target.is_dir() or any(target.iterdir())):
        raise BundleError('file target must be empty')
    raw,_ = read_regular(artifact,ENVELOPE_LIMIT)
    payload = unseal(raw,password)
    decoded = validate_payload(payload,database_pin)
    manifest = payload['manifest']
    disjoint([target,artifact,*manifest['source_roots']])
    safe_local(target,False)
    if target.exists():
        if not target.is_dir() or any(target.iterdir()): raise BundleError('target changed during authentication')
    else:
        target.mkdir(exist_ok=False)
    restrict(target)
    receipt(target,'STAGING',manifest,'filesystem')
    try:
        for item in payload['entries']:
            relative = ('database/' + item['path'].split('/',1)[1]) if item['path'].startswith('database/') else 'resources/' + item['path']
            path = target / relative
            path.parent.mkdir(parents=True,exist_ok=True)
            safe_local(path.parent)
            safe_local(path,False)
            with path.open('xb') as stream:
                stream.write(decoded[item['path']]);stream.flush();os.fsync(stream.fileno())
            os.chmod(path,item['mode'])
        verify_stage(target,manifest)
        mysql.verify_artifact(target/'database',database_pin)
        return receipt(target,'FILES_STAGED',manifest,'database_restore_required')
    except Exception:
        receipt(target,'FAILED',manifest,'filesystem')
        raise


def complete_recovery(target, database_pin, client, source_database, confirmation, artifact, password):
    target = safe_local(target)
    raw,_ = read_regular(target/'recovery-state.json',ENVELOPE_LIMIT)
    state = decode(raw)
    if state.get('status') != 'FILES_STAGED' or state.get('manifest',{}).get('database_pin') != database_pin:
        raise BundleError('matching FILES_STAGED state required; no rerun')
    encrypted,_ = read_regular(safe_local(artifact),ENVELOPE_LIMIT)
    payload = unseal(encrypted,password)
    validate_payload(payload,database_pin)
    if state['manifest'] != payload['manifest']: raise BundleError('staged manifest lost authentication binding')
    manifest = payload['manifest']
    disjoint([target,safe_local(artifact),*manifest['source_roots']])
    verify_stage(target,manifest)
    mysql.verify_artifact(target/'database',database_pin)
    receipt(target,'DATABASE_RESTORING',manifest,'database')
    try:
        result = mysql.restore(client,target/'database',database_pin,source_database,confirmation)
        if result.get('status') != 'SUCCESS' or not result.get('verified_inventory'):
            raise BundleError('database did not verify')
        verify_stage(target,manifest)
        return receipt(target,'COMPLETE',manifest,'verified_all_requested_components')
    except Exception:
        receipt(target,'FAILED',manifest,'database_may_be_partial')
        raise


def verify_recovery(target, database_pin, client, artifact, password):
    started = time.monotonic()
    target = safe_local(target)
    artifact = safe_local(artifact)
    disjoint([target, artifact])
    raw, _ = read_regular(target / 'recovery-state.json', ENVELOPE_LIMIT)
    state = decode(raw)
    if not isinstance(state, dict) or state.get('status') != 'COMPLETE':
        raise BundleError('completed recovery required')
    encrypted, _ = read_regular(artifact, ENVELOPE_LIMIT)
    payload = unseal(encrypted, password)
    validate_payload(payload, database_pin)
    manifest = payload['manifest']
    if state.get('manifest') != manifest:
        raise BundleError('recovery receipt lost authentication binding')
    disjoint([target, artifact, *manifest['source_roots']])
    verify_stage(target, manifest)
    database = mysql.verify_artifact(target / 'database', database_pin)
    mysql.validate_target(database['source'], client.identity)
    client.verify()
    if not mysql.equivalent_restored_inventory(client, database['inventory'], client.inventory()):
        raise BundleError('database inventory changed')
    return {
        'status': 'VERIFIED',
        'database_pin': database_pin,
        'jar_sha256': manifest['jar_identity'],
        'schema_sha256': manifest['schema_identity'],
        'duration_seconds': time.monotonic() - started,
    }


def validate_cli_paths(args):
    """Guard every CLI file input before credentials or accepted client handoff."""
    if args.command=='create':
        fields=[(name,True) for name in sorted(GROUPS)]+[('database_artifact',True),('artifact',False)]
    elif args.command=='stage':
        fields=[('artifact',True),('target',False)]
    else:
        fields=[('artifact',True),('target',True),('bin_dir',True),('datadir',True)]
    # Reject any namespace or remote drive before touching even another input.
    values=[lexical_local(getattr(args,name)) for name,_ in fields]
    prepared=[local_absolute(value) for value in values]
    for (name,must_exist),(path,present) in zip(fields,prepared):
        inspect_ancestors(path,final_may_be_missing=not must_exist,present=present)
        if name in GROUPS|{'database_artifact','bin_dir','datadir'} and not path.is_dir():
            raise BundleError('explicit directory input required')
    for (name,_),(path,_) in zip(fields,prepared):
        setattr(args,name,str(path))


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    commands=parser.add_subparsers(dest='command',required=True)
    create=commands.add_parser('create')
    for name in sorted(GROUPS): create.add_argument('--'+name,required=True)
    create.add_argument('--database-artifact',required=True)
    create.add_argument('--artifact',required=True)
    create.add_argument('--code-commit',required=True)
    create.add_argument('--maintenance-confirmation',required=True,choices=[MAINTENANCE])
    stage=commands.add_parser('stage');stage.add_argument('--artifact',required=True);stage.add_argument('--target',required=True)
    complete=commands.add_parser('complete')
    verify=commands.add_parser('verify')
    for command in [complete, verify]:
        for name in ['target','artifact','bin-dir','datadir','database','user']:
            command.add_argument('--'+name,required=True)
        command.add_argument('--port',type=int,required=True)
        command.add_argument('--maintenance-confirmation',required=True,choices=[MAINTENANCE])
    for name in ['source-database','confirm']:
        complete.add_argument('--'+name,required=True)
    for command in [create,stage,complete,verify]: command.add_argument('--database-manifest-sha256',required=True)
    args=parser.parse_args()
    try:
        validate_cli_paths(args)
        if args.command=='create':
            password=getpass.getpass('Bundle passphrase: ')
            if password != getpass.getpass('Confirm bundle passphrase: '): raise BundleError('passphrase confirmation mismatch')
            result=create_bundle({n:getattr(args,n) for n in GROUPS},args.database_artifact,args.database_manifest_sha256,args.artifact,password,args.code_commit,args.maintenance_confirmation)
        elif args.command=='stage':
            result=stage_bundle(args.artifact,getpass.getpass('Bundle passphrase: '),args.database_manifest_sha256,args.target)
        else:
            identity={'host':'127.0.0.1','port':args.port,'datadir':args.datadir,'database':args.database}
            with mysql.credential_file(args.user,getpass.getpass('Local MySQL password: ')) as cfg:
                client = mysql.Client(args.bin_dir, cfg, identity)
                password = getpass.getpass('Bundle passphrase: ')
                if args.command == 'verify':
                    result = verify_recovery(args.target, args.database_manifest_sha256, client, args.artifact, password)
                else:
                    result = complete_recovery(args.target, args.database_manifest_sha256, client,
                                               args.source_database, args.confirm, args.artifact, password)
        # Manifest filenames may be sensitive; CLI never prints them or source content.
        print(json.dumps({k:v for k,v in result.items() if k!='manifest'},sort_keys=True))
        return 0
    except (BundleError,mysql.RecoveryError,OSError,ValueError,KeyError,TypeError,RecursionError):
        print('Recovery bundle failed/refused; inspect protected local state. No rollback or completion claim.',file=sys.stderr)
        return 1


if __name__=='__main__':
    raise SystemExit(main())
