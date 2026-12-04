import copy, importlib.util, json, os, struct, tempfile, unittest
from pathlib import Path
from unittest.mock import patch
import test_recovery_bundle as fixture
b=fixture.b
PASSWORD='synthetic passphrase for negative tests'
class NegativeTests(unittest.TestCase):
    def setup_bundle(self,root):
        roots,db,pin=fixture.BundleTests().fixture(root);artifact=root/'x.enc'
        b.create_bundle(roots,db,pin,artifact,PASSWORD,'a'*40,b.MAINTENANCE)
        return roots,db,pin,artifact
    def test_authentication_tampering_and_pin_refuse_without_target(self):
        with tempfile.TemporaryDirectory() as t:
            root=Path(t);roots,db,pin,artifact=self.setup_bundle(root);raw=artifact.read_bytes();target=root/'out'
            with self.assertRaises(b.BundleError): b.stage_bundle(artifact,'incorrect passphrase long enough',pin,target)
            self.assertFalse(target.exists())
            changed=bytearray(raw);changed[-1]^=1;artifact.write_bytes(changed)
            with self.assertRaises(b.BundleError): b.stage_bundle(artifact,PASSWORD,pin,target)
            self.assertFalse(target.exists())
            artifact.write_bytes(raw)
            with self.assertRaises(b.BundleError): b.stage_bundle(artifact,PASSWORD,'0'*64,target)
            self.assertFalse(target.exists())
            n=struct.unpack('>I',raw[5:9])[0];header=b.decode(raw[9:9+n]);header['n']=2**30;h=b.encode(header)
            artifact.write_bytes(b.MAGIC+struct.pack('>I',len(h))+h+raw[9+n:])
            with patch.object(b,'derive',side_effect=AssertionError('KDF must not run')):
                with self.assertRaises(b.BundleError):b.stage_bundle(artifact,PASSWORD,pin,target)
            self.assertFalse(target.exists())
    def test_authenticated_component_missing_hash_collision_and_unsafe_paths(self):
        with tempfile.TemporaryDirectory() as t:
            root=Path(t);roots,db,pin,artifact=self.setup_bundle(root);payload=b.unseal(artifact.read_bytes(),PASSWORD)
            broken=copy.deepcopy(payload);broken['entries'][0]['data']='YWJj'
            with self.assertRaises(b.BundleError):b.validate_payload(broken,pin)
            missing=copy.deepcopy(payload);missing['entries']=[e for e in missing['entries'] if not e['path'].startswith('private/')]
            with self.assertRaises(b.BundleError):b.validate_payload(missing,pin)
            collision=copy.deepcopy(payload);other=copy.deepcopy(collision['entries'][0]);other['path']=other['path'].upper();collision['entries'].append(other)
            with self.assertRaises(b.BundleError):b.validate_payload(collision,pin)
            for unsafe in ['../escape','/absolute','C:/drive','public/CON.txt','private/../up','config/a\\b','jar/a:stream','public/trailing.','public/NUL','private/COM1.txt']:
                invalid=copy.deepcopy(payload);invalid['entries'][0]['path']=unsafe
                with self.assertRaises(b.BundleError):b.validate_payload(invalid,pin)
            with self.assertRaises(b.BundleError):b.decode(b'{"a":1,"a":2}')
            unicode_collision=copy.deepcopy(payload);x=copy.deepcopy(payload['entries'][0]);y=copy.deepcopy(x);x['path']='public/caf\u00e9';y['path']='public/cafe\u0301';unicode_collision['entries']=[x,y]+payload['entries'][1:]
            with self.assertRaises(b.BundleError):b.validate_payload(unicode_collision,pin)
    def test_missing_stale_mutated_sources_and_overlap_refuse(self):
        with tempfile.TemporaryDirectory() as t:
            root=Path(t);roots,db,pin=fixture.BundleTests().fixture(root)
            with self.assertRaises(b.mysql.RecoveryError):b.create_bundle(roots,db,'0'*64,root/'bad.enc',PASSWORD,'a'*40,b.MAINTENANCE)
            with self.assertRaises(b.BundleError):b.create_bundle(roots,db,pin,roots['public']/'x.enc',PASSWORD,'a'*40,b.MAINTENANCE)
            original=b.seal
            def mutate(payload,password):
                raw=original(payload,password);(roots['private']/'data.txt').write_bytes(b'changed');return raw
            with patch.object(b,'seal',side_effect=mutate):
                with self.assertRaises(b.BundleError):b.create_bundle(roots,db,pin,root/'mutation.enc',PASSWORD,'a'*40,b.MAINTENANCE)
            self.assertFalse((root/'mutation.enc').exists())
            (roots['config']/'data.txt').unlink()
            with self.assertRaises(b.BundleError):b.create_bundle(roots,db,pin,root/'missing.enc',PASSWORD,'a'*40,b.MAINTENANCE)
    def test_hardlinks_nonempty_overlap_bounds_and_source_unchanged(self):
        with tempfile.TemporaryDirectory() as t:
            root=Path(t);roots,db,pin,artifact=self.setup_bundle(root)
            before=(roots['private']/'data.txt').read_bytes()
            target=root/'out';target.mkdir();(target/'keep').write_bytes(b'keep')
            with self.assertRaises(b.BundleError):b.stage_bundle(artifact,PASSWORD,pin,target)
            self.assertEqual(sorted(x.name for x in target.iterdir()),['keep'])
            with self.assertRaises(b.BundleError):b.stage_bundle(artifact,PASSWORD,pin,roots['public']/'empty')
            hard=root/'hard';os.link(roots['private']/'data.txt',hard)
            with self.assertRaises(b.BundleError):b.create_bundle(roots,db,pin,root/'hard.enc',PASSWORD,'a'*40,b.MAINTENANCE)
            hard.unlink()
            oversized=root/'oversized'
            with oversized.open('wb') as stream:stream.truncate(b.ENVELOPE_LIMIT+1)
            with self.assertRaises(b.BundleError):b.stage_bundle(oversized,PASSWORD,pin,root/'bigout')
            self.assertEqual((roots['private']/'data.txt').read_bytes(),before)
    def test_native_junction_refused(self):
        if os.name != 'nt':self.skipTest('native Windows junction check')
        import subprocess
        with tempfile.TemporaryDirectory() as t:
            root=Path(t);source=root/'source';source.mkdir();link=root/'junction'
            result=subprocess.run(['cmd','/c','mklink','/J',str(link),str(source)],capture_output=True)
            self.assertEqual(result.returncode,0)
            try:
                with self.assertRaises(b.BundleError):b.safe_local(link)
            finally:os.rmdir(link)

    def test_staged_receipt_and_file_tampering_never_reaches_database(self):
        with tempfile.TemporaryDirectory() as t:
            root=Path(t);roots,db,pin,artifact=self.setup_bundle(root);target=root/'target'
            staged=b.stage_bundle(artifact,PASSWORD,pin,target)
            client=object()
            state_path=target/'recovery-state.json';raw=state_path.read_bytes();state=json.loads(raw)
            state['manifest']['code_identity']='b'*40;state_path.write_bytes(b.encode(state))
            with patch.object(b.mysql,'restore',side_effect=AssertionError('must not reach DB')):
                with self.assertRaises(b.BundleError):b.complete_recovery(target,pin,client,'synthetic_source','RESTORE target',artifact,PASSWORD)
                state_path.write_bytes(raw)
                restored=target/'resources/private/data.txt';original=restored.read_bytes();restored.write_bytes(b'tampered')
                with self.assertRaises(b.BundleError):b.complete_recovery(target,pin,client,'synthetic_source','RESTORE target',artifact,PASSWORD)
                restored.write_bytes(original)
            with patch.object(b.mysql,'restore',side_effect=b.mysql.RecoveryError('synthetic client failure')):
                with self.assertRaises(b.mysql.RecoveryError):b.complete_recovery(target,pin,client,'synthetic_source','RESTORE target',artifact,PASSWORD)
            self.assertEqual(json.loads(state_path.read_bytes())['status'],'FAILED')
            with self.assertRaises(b.BundleError):b.complete_recovery(target,pin,client,'synthetic_source','RESTORE target',artifact,PASSWORD)
            self.assertTrue((target/'database/dump.sql').is_file())

    def test_authenticated_directory_aliases_never_create_target(self):
        with tempfile.TemporaryDirectory() as t:
            root=Path(t);roots,db,pin,artifact=self.setup_bundle(root)
            original=b.unseal(artifact.read_bytes(),PASSWORD)
            for left,right in [('public/A/x','public/a/y'),('public/caf\u00e9/x','public/cafe\u0301/y')]:
                payload=copy.deepcopy(original)
                first=next(e for e in payload['entries'] if e['path'].startswith('public/'))
                first['path']=left;second=copy.deepcopy(first);second['path']=right;payload['entries'].append(second)
                payload['manifest']['components']=[{k:v for k,v in e.items() if k!='data'} for e in payload['entries']]
                artifact.write_bytes(b.seal(payload,PASSWORD))
                with self.assertRaises(b.BundleError):b.stage_bundle(artifact,PASSWORD,pin,root/'target')
                self.assertFalse((root/'target').exists())
