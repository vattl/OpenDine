import importlib.util, json, tempfile, unittest
from pathlib import Path
from unittest.mock import patch
spec=importlib.util.spec_from_file_location('bundle_race',Path(__file__).resolve().parents[1]/'recovery_bundle.py')
b=importlib.util.module_from_spec(spec);spec.loader.exec_module(b)
class TargetRace(unittest.TestCase):
    def test_target_changed_during_authentication_refuses_before_writes(self):
        with tempfile.TemporaryDirectory() as temp:
            root=Path(temp);target=root/'target';target.mkdir()
            roots={}
            for group in b.GROUPS:
                p=root/group;p.mkdir();(p/('app.jar' if group=='jar' else 'file')).write_bytes(b'synthetic');roots[group]=p
            db=root/'db';db.mkdir();dump=b'-- Dump completed on synthetic\n';(db/'dump.sql').write_bytes(dump)
            manifest={'format':1,'status':'COMPLETE','source':{'database':'synthetic'},'dump_bytes':len(dump),'dump_sha256':b.sha(dump),'inventory':{'schema_versions':{}}}
            raw=json.dumps(manifest).encode();(db/'manifest.json').write_bytes(raw);pin=b.sha(raw)
            artifact=root/'bundle.enc';password='synthetic test passphrase only'
            b.create_bundle(roots,db,pin,artifact,password,'a'*40,b.MAINTENANCE)
            original=b.unseal
            def concurrent(raw,password):
                payload=original(raw,password)
                (target/'preexisting').write_bytes(b'operator file')
                return payload
            refused=False
            with patch.object(b,'unseal',side_effect=concurrent):
                try: b.stage_bundle(artifact,password,pin,target)
                except b.BundleError: refused=True
            self.assertTrue(refused)
            self.assertEqual(sorted(p.name for p in target.iterdir()),['preexisting'],'nonempty target must be refused before publishing receipt or restored bytes')
