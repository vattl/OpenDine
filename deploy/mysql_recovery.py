"""Isolated MySQL database recovery. See mysql-recovery.md for trust/safety limits."""
import argparse
from contextlib import contextmanager
from datetime import datetime, timezone
import getpass
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as ET

VERSION = '1.1'
class RecoveryError(Exception):
    """Operation failed; the target may retain partial MySQL DDL/data."""

def digest(data):
    return hashlib.sha256(data).hexdigest()

def identifier(value):
    if not isinstance(value,str) or not re.fullmatch(r'[A-Za-z][A-Za-z0-9_]{0,63}',value):
        raise RecoveryError('unsupported SQL identifier')
    return '`'+value+'`'

def canonical(path):
    return os.path.normcase(str(Path(path).resolve())).rstrip('\\/')

def validate_target(source,target):
    identifier(target['database'])
    if target['database'].lower() in {'mysql','sys','performance_schema','information_schema'}:
        raise RecoveryError('system target forbidden')
    if target['database'].lower()==source['database'].lower():
        raise RecoveryError('target must differ from source database name')
    if target['host']!='127.0.0.1' or not 1024<=int(target['port'])<=65535:
        raise RecoveryError('only explicit unprivileged loopback endpoint supported')

def verify_artifact(directory,expected_manifest_sha256):
    directory=Path(directory)
    raw=(directory/'manifest.json').read_bytes()
    if digest(raw)!=expected_manifest_sha256:
        raise RecoveryError('manifest pin mismatch')
    manifest=json.loads(raw)
    dump=(directory/'dump.sql').read_bytes()
    verify_dump(manifest,dump)
    return manifest

def verify_dump(manifest,dump):
    if manifest.get('format')!=1 or manifest.get('status')!='COMPLETE':
        raise RecoveryError('incomplete or unsupported backup')
    if len(dump)!=manifest['dump_bytes'] or digest(dump)!=manifest['dump_sha256']:
        raise RecoveryError('dump size/hash mismatch')
    if not dump.strip() or b'-- Dump completed on ' not in dump[-512:]:
        raise RecoveryError('dump is empty or truncated')
    # Only our pinned, trusted official-client output is supported, never arbitrary SQL.
    if re.search(rb'(?im)^\s*(?:USE\s|CREATE\s+DATABASE\s|DROP\s+DATABASE\s)',dump):
        raise RecoveryError('catalog redirect SQL forbidden')

@contextmanager
def credential_file(user,password):
    # Restrict the directory BEFORE writing secrets. mysql reads only this option file.
    with tempfile.TemporaryDirectory(prefix='opendine-mysql-') as temp:
        if os.name=='nt':
            account=os.environ.get('USERDOMAIN','')+'\\'+getpass.getuser()
            result=subprocess.run(['icacls',temp,'/inheritance:r','/grant:r',account+':(OI)(CI)F'],capture_output=True)
            if result.returncode: raise RecoveryError('cannot restrict credential directory')
        else: os.chmod(temp,0o700)
        path=Path(temp)/'client.cnf'
        def quote(value):
            if '\x00' in value or '\n' in value or '\r' in value: raise RecoveryError('unsupported credential characters')
            return '"'+value.replace('\\','\\\\').replace('"','\\"')+'"'
        try:
            path.write_text('[client]\nuser='+quote(user)+'\npassword='+quote(password)+'\n',encoding='utf-8')
            if os.name!='nt': os.chmod(path,0o600)
            yield path
        finally:
            if path.exists(): path.unlink()

class Client:
    def __init__(self,bin_dir,config,identity):
        self.bin_dir=Path(bin_dir); self.config=config; self.identity=identity
    def run(self,program,options,input_data=None):
        executable=self.bin_dir/(program+('.exe' if os.name=='nt' else ''))
        argv=[str(executable),'--defaults-file='+str(self.config),'--protocol=TCP','--host=127.0.0.1','--port='+str(self.identity['port']),'--default-character-set=utf8mb4']+options
        env=os.environ.copy()
        env.pop('MYSQL_PWD',None); env.pop('MYSQL_TEST_LOGIN_FILE',None)
        # Disable implicit .mylogin.cnf credentials; environment contains no tool password.
        env['MYSQL_TEST_LOGIN_FILE']=str(Path(self.config).parent/'absent-login.cnf')
        try: result=subprocess.run(argv,input=input_data,stdout=subprocess.PIPE,stderr=subprocess.PIPE,env=env,timeout=300)
        except (OSError,subprocess.TimeoutExpired): raise RecoveryError(program+' unavailable or timed out') from None
        if result.returncode: raise RecoveryError(program+' failed (exit '+str(result.returncode)+'); target may be partial')
        return result.stdout
    def query(self,sql,database=None):
        opts=['--batch','--xml','--binary-mode']
        if database: opts+=['--database='+database]
        # Retry only the closed set of internal, side-effect-free inventory queries.
        # A generic SELECT can call a mutating function or write a file; it is not safe.
        name=r'[A-Za-z][A-Za-z0-9_]{0,63}'
        safe_patterns=[
            r'SELECT \* FROM `'+name+'`',
            r'SHOW (?:DATABASES|FULL TABLES|TRIGGERS)',
            r'SHOW CREATE (?:TABLE|PROCEDURE|FUNCTION) `'+name+'`',
            r'SELECT @@datadir AS datadir(?:, @@port AS port, @@version AS version)?',
            r"SELECT EVENT_NAME FROM information_schema.EVENTS WHERE EVENT_SCHEMA='"+name+"'",
            r"SELECT ROUTINE_NAME, ROUTINE_TYPE FROM information_schema.ROUTINES WHERE ROUTINE_SCHEMA='"+name+"'",
        ]
        attempts=2 if any(re.fullmatch(pattern,sql.strip(),re.IGNORECASE) for pattern in safe_patterns) else 1
        for attempt in range(attempts):
            # Nonzero exit, transport and timeout failures are not XML-output retries.
            raw=self.run('mysql',opts,(sql+';\n').encode('utf-8'))
            try:
                root=ET.fromstring(raw)
                if root.tag!='resultset': raise RecoveryError('invalid mysql query output')
                rows=[]
                for row in root:
                    if row.tag!='row': raise RecoveryError('invalid mysql query output')
                    values={}
                    for field in row:
                        name=field.attrib.get('name')
                        if field.tag!='field' or name is None or name in values or len(field):
                            raise RecoveryError('invalid mysql query output')
                        values[name]=None if field.attrib.get('{http://www.w3.org/2001/XMLSchema-instance}nil')=='true' else (field.text or '')
                    rows.append(values)
                return rows
            except (ET.ParseError,RecoveryError):
                if attempt+1==attempts:
                    raise RecoveryError('invalid mysql query output') from None
    def verify(self):
        if self.identity.get('host')!='127.0.0.1' or not 1024<=int(self.identity['port'])<=65535:
            raise RecoveryError('only explicit unprivileged loopback endpoint supported')
        row=self.query('SELECT @@datadir AS datadir, @@port AS port, @@version AS version')[0]
        if canonical(row['datadir'])!=canonical(self.identity['datadir']) or int(row['port'])!=int(self.identity['port']):
            raise RecoveryError('server datadir/port mismatch')
        if not row['version'].startswith('8.'): raise RecoveryError('only MySQL 8.x supported')
        db=self.identity['database']; identifier(db)
        if db.lower() in {'mysql','sys','performance_schema','information_schema'}: raise RecoveryError('system database forbidden')
        rows=self.query('SHOW DATABASES')
        if db not in [list(r.values())[0] for r in rows]: raise RecoveryError('selected database must already exist')
        return row['version']
    def inventory(self):
        db=self.identity['database']; tables={}; schema_versions={}
        for row in self.query('SHOW FULL TABLES',db):
            name=list(row.values())[0]; identifier(name)
            if list(row.values())[1]!='BASE TABLE': raise RecoveryError('views unsupported')
            create=self.query('SHOW CREATE TABLE '+identifier(name),db)[0]['Create Table']
            if 'ENGINE=InnoDB' not in create: raise RecoveryError('only InnoDB tables supported')
            rows=self.query('SELECT * FROM '+identifier(name),db)
            encoded=sorted(json.dumps(r,ensure_ascii=False,sort_keys=True,separators=(',',':')) for r in rows)
            if name.lower() in {'schema_version','t_app_schema_version','flyway_schema_history'}:
                schema_versions[name]=[json.loads(row) for row in encoded]
            tables[name]={'create':create,'rows':len(rows),'data_sha256':digest(('\n'.join(encoded)).encode('utf-8'))}
        # Information schema checks are identifier-safe because database names are restricted.
        literal="'"+db+"'"
        events=self.query('SELECT EVENT_NAME FROM information_schema.EVENTS WHERE EVENT_SCHEMA='+literal)
        if events: raise RecoveryError('events unsupported; export separately under reviewed procedure')
        routines={}
        for row in self.query('SELECT ROUTINE_NAME, ROUTINE_TYPE FROM information_schema.ROUTINES WHERE ROUTINE_SCHEMA='+literal):
            name=row['ROUTINE_NAME']; kind=row['ROUTINE_TYPE']
            if kind not in {'PROCEDURE','FUNCTION'}: raise RecoveryError('unsupported routine')
            detail=self.query('SHOW CREATE '+kind+' '+identifier(name),db)[0]
            routines[name]=detail
        triggers=self.query('SHOW TRIGGERS',db)
        # SHOW TRIGGERS Created timestamp changes on restore; definition/security metadata must not.
        for trigger in triggers: trigger.pop('Created',None)
        return {'tables':tables,'schema_versions':schema_versions,'routines':routines,'triggers':sorted(triggers,key=lambda x:x['Trigger'])}

def now(): return datetime.now(timezone.utc).isoformat()

def write_json_atomic(path,raw):
    temporary=path.with_name('.'+path.name+'.pending')
    with temporary.open('xb') as stream:
        stream.write(raw)
        stream.flush()
        os.fsync(stream.fileno())
    os.replace(temporary,path)

def backup(client,directory):
    start=now(); clock=time.monotonic()
    directory=Path(directory); directory.mkdir(parents=True,exist_ok=False)
    stage='source_verification'
    try:
        server_version=client.verify()
        before=client.inventory()
        if not before['tables']: raise RecoveryError('empty source not supported')
        lineage=before.get('schema_versions',{})
        if not any(row.get('version') and row.get('checksum') is not None and str(row['checksum']).strip() for rows in lineage.values() for row in rows):
            raise RecoveryError('source requires recorded migration version/checksum lineage')
        stage='dump'
        dump=client.run('mysqldump',['--single-transaction','--quick','--routines','--triggers','--skip-events','--hex-blob','--no-tablespaces','--set-gtid-purged=OFF','--skip-add-drop-table',client.identity['database']])
        (directory/'dump.sql').write_bytes(dump)
        stage='source_stability'
        after=client.inventory()
        if before!=after: raise RecoveryError('source changed during maintenance backup')
        manifest={'format':1,'tool_version':VERSION,'server_version':server_version,'mysql_client':client.run('mysql',['--version']).decode('utf-8').strip(),'mysqldump_client':client.run('mysqldump',['--version']).decode('utf-8').strip(),'status':'COMPLETE','source':client.identity,'inventory':before,'dump_sha256':digest(dump),'dump_bytes':len(dump),'started':start,'completed':now(),'duration_seconds':time.monotonic()-clock,'consistency':'operator-confirmed maintenance; InnoDB only; no concurrent DDL/DML'}
        stage='dump_validation'
        # No COMPLETE manifest is visible until the exact persisted dump passes all checks.
        verify_dump(manifest,(directory/'dump.sql').read_bytes())
        raw=json.dumps(manifest,ensure_ascii=False,sort_keys=True,indent=2).encode('utf-8')
        stage='manifest_publication'
        write_json_atomic(directory/'manifest.json',raw)
        return {'status':'SUCCESS','manifest_sha256':digest(raw),'dump_bytes':len(dump),'duration_seconds':manifest['duration_seconds']}
    except (RecoveryError,OSError,ValueError,KeyError,TypeError):
        failure={'status':'FAILED','stage':stage,'started':start,'failed':now(),'duration_seconds':time.monotonic()-clock,'message':'Backup incomplete; retain directory for investigation. No completion manifest published.'}
        try: write_json_atomic(directory/'failure.json',json.dumps(failure,sort_keys=True,indent=2).encode('utf-8'))
        except OSError: pass  # Preserve the original failure even if diagnostic storage fails.
        raise

_REDUNDANT_COLUMN_CHARSET = re.compile(
    r'(?m)^([ \t]*`(?:``|[^`])+`[ \t]+(?:varchar|char)\([0-9]+\)[ \t]+)'
    r'CHARACTER[ \t]+SET[ \t]+([A-Za-z0-9_]+)[ \t]+COLLATE[ \t]+([A-Za-z0-9_]+)(?=[ \t,\r\n])',
    re.IGNORECASE,
)
_SQL_STRING_LITERAL = re.compile(r"'(?:''|\\.|[^'\\])*'|\"(?:\"\"|\\.|[^\"\\])*\"", re.DOTALL)


def equivalent_restored_inventory(client, expected, actual):
    """Normalize only a server-verified redundant charset on quoted CHAR/VARCHAR columns.

    Raw artifact DDL stays pinned. No literal/comment, type, length, default, key,
    table option, row digest or collation is removed from the comparison.
    """
    if expected == actual:
        return True
    candidates = [table.get('create', '') for value in (expected, actual)
                  for table in value.get('tables', {}).values()]
    if not any(_REDUNDANT_COLUMN_CHARSET.search(ddl) for ddl in candidates):
        return False
    rows = client.query('SELECT COLLATION_NAME, CHARACTER_SET_NAME FROM information_schema.COLLATION_CHARACTER_SET_APPLICABILITY')
    collations = {}
    for row in rows:
        collation, charset = row.get('COLLATION_NAME'), row.get('CHARACTER_SET_NAME')
        if not isinstance(collation, str) or not isinstance(charset, str):
            raise RecoveryError('invalid server collation capability proof')
        name, value = collation.lower(), charset.lower()
        if name in collations and collations[name] != value:
            raise RecoveryError('conflicting server collation capability proof')
        collations[name] = value

    def normalized(inventory):
        result = dict(inventory)
        result['tables'] = {}
        for name, table in inventory.get('tables', {}).items():
            item = dict(table)
            if 'create' in item:
                literals = [literal.span() for literal in _SQL_STRING_LITERAL.finditer(item['create'])]
                item['create'] = _REDUNDANT_COLUMN_CHARSET.sub(
                    lambda match: match[1] + 'COLLATE ' + match[3]
                    if collations.get(match[3].lower()) == match[2].lower()
                    and not any(start <= match.start() < end for start, end in literals)
                    else match[0],
                    item['create'],
                )
            result['tables'][name] = item
        return result
    return normalized(expected) == normalized(actual)


def restore(client,directory,pin,source_database,confirmation):
    clock=time.monotonic(); manifest=verify_artifact(directory,pin)
    if manifest['source']['database']!=source_database: raise RecoveryError('source identity confirmation mismatch')
    validate_target(manifest['source'],client.identity)
    if confirmation!='RESTORE '+client.identity['database']: raise RecoveryError('explicit target confirmation required')
    client.verify()
    empty=client.inventory()
    if empty['tables'] or empty['routines'] or empty['triggers']: raise RecoveryError('target is not empty')
    # Recheck pinned bytes immediately before client input; no external SQL path is executed.
    verify_artifact(directory,pin)
    dump=(Path(directory)/'dump.sql').read_bytes()
    if digest(dump)!=manifest['dump_sha256']: raise RecoveryError('dump changed before restore')
    client.run('mysql',['--binary-mode','--database='+client.identity['database']],dump)
    if not equivalent_restored_inventory(client,manifest['inventory'],client.inventory()):
        raise RecoveryError('restored inventory mismatch; target retained')
    return {'status':'SUCCESS','target':client.identity,'duration_seconds':time.monotonic()-clock,'verified_inventory':True}

def main():
    operation = sys.argv[1:2]
    if operation == ['prepare-v2-saas-import']:
        from legacy_saas_import import main as prepare_import
        return prepare_import(sys.argv[2:])
    if operation == ['review-v2-saas-provenance']:
        from legacy_saas_provenance import main as review_provenance
        return review_provenance(sys.argv[2:])
    if operation == ['review-legacy']:
        from legacy_identity_review import main as review_main
        return review_main(sys.argv[2:])
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('operation',choices=['backup','restore'])
    p.add_argument('--bin-dir',required=True); p.add_argument('--port',type=int,required=True)
    p.add_argument('--datadir',required=True); p.add_argument('--database',required=True)
    p.add_argument('--user',required=True); p.add_argument('--artifact',required=True)
    p.add_argument('--maintenance-confirmation',required=True,choices=['NO_CONCURRENT_DDL_OR_DML'])
    p.add_argument('--manifest-sha256'); p.add_argument('--source-database'); p.add_argument('--confirm')
    args=p.parse_args()
    identity={'host':'127.0.0.1','port':args.port,'datadir':canonical(args.datadir),'database':args.database}
    try:
        identifier(args.database)
        if not 1024<=args.port<=65535: raise RecoveryError('invalid local port')
        password=getpass.getpass('MySQL password: ')
        with credential_file(args.user,password) as config:
            client=Client(args.bin_dir,config,identity)
            result=backup(client,args.artifact) if args.operation=='backup' else restore(client,args.artifact,args.manifest_sha256,args.source_database,args.confirm)
        print(json.dumps(result,ensure_ascii=False)); return 0
    except (RecoveryError,OSError,ValueError,KeyError,TypeError):
        # Never echo client stderr, data, configuration or exception values containing secrets.
        print(json.dumps({'status':'FAILED','message':'Operation failed; no rollback claimed. Preserve artifact/target for investigation.'})); return 1

if __name__=='__main__': sys.exit(main())
