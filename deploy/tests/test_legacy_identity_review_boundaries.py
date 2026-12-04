"""Synthetic business/privacy/filesystem regressions for offline review."""
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from concurrent.futures import ThreadPoolExecutor
from unittest.mock import patch
from types import SimpleNamespace
from deploy.tests.test_legacy_identity_review import CLI, export, user

class ReviewBoundaries(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.folder = Path(self.temp.name)
        self.source = self.folder / 'e.json'
        self.output = self.folder / 'r.json'

    def run_cli(self, source=None, output=None, extra=()):
        return subprocess.run([sys.executable, '-B', str(CLI), 'review-legacy', '--input',
            str(source or self.source), '--output', str(output or self.output), *extra],
            capture_output=True, timeout=15)

    def report(self, value):
        raw = json.dumps(value).encode()
        self.source.write_bytes(raw)
        r = self.run_cli()
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertEqual(self.source.read_bytes(), raw)
        return json.loads(self.output.read_bytes())

    def refuse(self, raw, **kwargs):
        self.source.write_bytes(raw)
        r = self.run_cli(**kwargs)
        self.assertNotEqual(r.returncode, 0)
        self.assertEqual(self.source.read_bytes(), raw)
        self.assertFalse(self.output.exists())
        self.assertNotIn(b'SECRET', r.stdout + r.stderr)

    def test_duplicate_current_and_provenance_never_proves_owner(self):
        report = self.report(export([user(1, 'same'), user(2, 'same')],
            recharges=[{'id': 7, 'user_id': 1, 'openid': 'old'}],
            personal=[{'id': 9, 'user_id': 1, 'openid': 'old'}]))
        groups = {x['reference_sha256']: x for x in report['references']}
        self.assertEqual(groups[hashlib.sha256(b'same').hexdigest()]['classification'], 'AMBIGUOUS')
        self.assertEqual(groups[hashlib.sha256(b'old').hexdigest()]['classification'], 'AUDIT_ONLY')
        self.assertNotIn('PROVEN', json.dumps(report))

    def test_invalid_reference_not_trimmed_or_folded(self):
        report = self.report(export([user(i+1, value) for i, value in enumerate(
            ['', '  ', 'edge ', ' edge', 'a'*129, None, 'line\nkey'])]))
        self.assertEqual(len(report['references']), 7)
        for row in report['references']:
            self.assertEqual(row['classification'], 'REVIEW_REQUIRED')
            self.assertIn('INVALID_REFERENCE', row['reason_codes'])

    def test_chain_cycle_dangling_depth_partial(self):
        rows = [user(1, 'one', target=2), user(2, 'two', target=1), user(3, 'three', target=99)]
        rows += [user(i, 'depth'+str(i), target=i+1 if i<20 else None) for i in range(10,21)]
        report = self.report(export(rows, recharges=[{'id': 5, 'user_id': 88, 'openid': 'old'}]))
        reasons = {reason for row in report['references'] for reason in row['reason_codes']}
        self.assertTrue({'CHAIN_CYCLE','CHAIN_DANGLING','CHAIN_DEPTH_LIMIT','MISSING_USER_REFERENCE'} <= reasons)
        self.assertEqual(report['scope'], 'PROVIDED_ROWS_ONLY')
        self.assertTrue(all(r['classification']=='REVIEW_REQUIRED' for r in report['references'] if r['row_id'] in [1,2,3]))

    def test_phone_comparison_is_distinct_accounts_only(self):
        report = self.report(export([user(1,'A',' +86 138-0000-0000 '),
            user(2,'B','8613800000000'), user(3,'C','13800000001')]))
        self.assertEqual(report['phone_collisions'], [{'user_ids':[1,2], 'reason_codes':['UNVERIFIED_PHONE_COLLISION']}])
        self.assertNotIn('138', self.output.read_text())
        self.output.unlink()
        single = self.report(export([user(1,'A','13800000000')],
            personal=[{'id':1,'user_id':1,'openid':'A'}]))
        self.assertEqual(single['phone_collisions'], [])

    def test_duplicate_keys_invalid_schema_and_sensitive_columns(self):
        samples = [b'{"SECRET":1,"SECRET":2}', b'{', b'[]']
        for mutation in [lambda x:x.update(version=2), lambda x:x.update(version=True),
                         lambda x:x.update(SECRET='SECRET'), lambda x:x.update(users=[{'id':1,'openid':'SECRET','phone':None,'merged_into_user_id':None,'balance':1}]),
                         lambda x:x.update(users=[user(True,'SECRET')]), lambda x:x.update(users=[user(-1,'SECRET')]),
                         lambda x:x.update(users=[user(1,'SECRET'),user(1,'SECRET')]),
                         lambda x:x.update(users=[user(1,42)]), lambda x:x.update(users={})]:
            value=export();mutation(value);samples.append(json.dumps(value).encode())
        for raw in samples:
            with self.subTest(raw=raw[:30]): self.refuse(raw)

    def test_nonfinite_utf8_and_resource_bounds(self):
        samples=[b'{"version":NaN}', b'\xff', b' '* (4*1024*1024+1),
                 json.dumps(export([user(1,'x'*4097)])).encode(),
                 json.dumps(export([user(i+1,'x') for i in range(10001)])).encode(),
                 b'['*20+b']'*20]
        for raw in samples:
            with self.subTest(size=len(raw)): self.refuse(raw)

    def test_existing_output_and_input_output_refused(self):
        self.source.write_text(json.dumps(export()))
        self.output.write_bytes(b'existing-user-file')
        self.assertNotEqual(self.run_cli().returncode,0)
        self.assertEqual(self.output.read_bytes(),b'existing-user-file')
        raw=self.source.read_bytes()
        self.assertNotEqual(self.run_cli(output=self.source).returncode,0)
        self.assertEqual(self.source.read_bytes(),raw)

    def test_new_mode_rejects_database_and_sanitizes_argument_errors(self):
        self.refuse(json.dumps(export()).encode(), extra=['--database','SECRET'])

    def test_atomic_competing_publications(self):
        self.source.write_text(json.dumps(export([user(1,'A')])))
        with ThreadPoolExecutor(max_workers=2) as pool:
            results=list(pool.map(lambda _:self.run_cli(),range(2)))
        self.assertEqual(sorted(r.returncode for r in results),[0,1])
        self.assertEqual(json.loads(self.output.read_bytes())['status'],'REVIEW_ONLY')
        self.assertEqual(sorted(p.name for p in self.folder.iterdir()),['e.json','r.json'])

    def test_links_hardlinks_nonregular_and_relative_paths_refused(self):
        raw=json.dumps(export()).encode();self.source.write_bytes(raw)
        hard=self.folder/'hard.json';os.link(self.source,hard)
        self.assertNotEqual(self.run_cli(source=hard).returncode,0)
        hard.unlink()
        self.assertNotEqual(self.run_cli(source=self.folder).returncode,0)
        self.assertNotEqual(self.run_cli(source='relative.json').returncode,0)
        link=self.folder/'link.json'
        try: link.symlink_to(self.source)
        except OSError: pass  # Windows symlink privilege may be unavailable; mocked reparse check separately.
        else: self.assertNotEqual(self.run_cli(source=link).returncode,0)
        self.assertFalse(self.output.exists())

    def test_windows_namespace_and_alias_paths_refused(self):
        raw=json.dumps(export()).encode();self.source.write_bytes(raw)
        for value in ['\\\\server\\share\\SECRET','C:relative','\\\\?\\C:\\SECRET','C:/NUL','C:/tmp/SECRET:stream','C:/tmp/trailing.']:
            with self.subTest(path=value):
                r=self.run_cli(source=value)
                self.assertNotEqual(r.returncode,0)
                self.assertNotIn(b'SECRET',r.stdout+r.stderr)


    def helper(self):
        spec=importlib.util.spec_from_file_location('wi132_review',CLI.with_name('legacy_identity_review.py'))
        module=importlib.util.module_from_spec(spec);spec.loader.exec_module(module)
        return module

    def test_dense_duplicate_export_refuses_without_partial_report(self):
        self.refuse(json.dumps(export([user(i+1,'duplicate') for i in range(400)])).encode())

    def test_merge_provenance_is_audit_only_and_missing_rows_require_review(self):
        report=self.report(export([user(1,'current')], merges=[{'id':3,'primary_user_id':1,
            'secondary_user_id':None,'primary_openid':'old','secondary_openid':'other'}]))
        refs={r['field']:r for r in report['references'] if r['table']=='merges'}
        self.assertEqual(refs['primary_openid']['classification'],'AUDIT_ONLY')
        self.assertEqual(refs['secondary_openid']['classification'],'REVIEW_REQUIRED')
        self.assertIn('MISSING_USER_REFERENCE',refs['secondary_openid']['reason_codes'])

    def test_java_phone_whitespace_semantics_not_unicode_folding(self):
        report=self.report(export([user(1,'a','13800000000'),user(2,'b','\u00a013800000000')]))
        self.assertEqual(report['phone_collisions'],[])

    def test_reparse_ancestor_refused_before_read(self):
        helper=self.helper()
        self.source.write_text('{}')
        original=Path.lstat
        def marked(path):
            value=original(path)
            if path==self.source.parent:
                return SimpleNamespace(st_mode=value.st_mode,st_file_attributes=0x400)
            return value
        with patch.object(Path,'lstat',marked):
            with self.assertRaises(helper.ReviewError): helper.local_path(self.source)

    def test_read_rejects_identity_changes_and_handles_windows_ctime_sources(self):
        helper=self.helper();self.source.write_bytes(b'{}')
        before=self.source.lstat()
        def metadata(ctime,ino=before.st_ino):
            return SimpleNamespace(st_dev=before.st_dev,st_ino=ino,st_size=2,
                st_mtime_ns=before.st_mtime_ns,st_ctime_ns=ctime,st_mode=before.st_mode,st_nlink=1)
        # Windows path creation-time differs from handle change-time; each source is stable.
        original=Path.lstat
        def path_metadata(path):
            return metadata(100) if path==self.source else original(path)
        with patch.object(Path,'lstat',path_metadata),patch.object(helper.os,'fstat',return_value=metadata(200)):
            self.assertEqual(helper.read_export(self.source),b'{}')
        with patch.object(helper.os,'fstat',return_value=metadata(200,ino=before.st_ino+1)):
            with self.assertRaises(helper.ReviewError):helper.read_export(self.source)

    def test_publication_race_keeps_competing_file_and_cleans_own_temp(self):
        helper=self.helper();self.source.write_bytes(b'{}')
        def competitor(source,destination):
            Path(destination).write_bytes(b'competing-user-file')
            raise FileExistsError()
        with patch.object(helper.os,'link',side_effect=competitor):
            with self.assertRaises(FileExistsError):helper.publish(self.source,self.output,b'report')
        self.assertEqual(self.output.read_bytes(),b'competing-user-file')
        self.assertEqual(sorted(p.name for p in self.folder.iterdir()),['e.json','r.json'])

if __name__=='__main__': unittest.main()
