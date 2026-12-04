import hashlib, importlib.util, json, os, tempfile, unittest
from pathlib import Path
spec=importlib.util.spec_from_file_location('bundle',Path(__file__).resolve().parents[1]/'recovery_bundle.py')
b=importlib.util.module_from_spec(spec);spec.loader.exec_module(b)
class BundleTests(unittest.TestCase):
    def fixture(self,root):
        roots={}
        for name in ['public','private','environment','config','jar']:
            p=root/name;p.mkdir();(p/('application.jar' if name=='jar' else 'data.txt')).write_bytes(('SYNTHETIC_ONLY_SENTINEL_'+name).encode());roots[name]=p
        db=root/'db';db.mkdir();dump=b'-- synthetic dump\n-- Dump completed on synthetic\n';(db/'dump.sql').write_bytes(dump)
        m={'format':1,'status':'COMPLETE','source':{'database':'synthetic_source'},'inventory':{'schema_versions':{'t_app_schema_version':[{'version':'V1','checksum':'synthetic'}]}},'dump_bytes':len(dump),'dump_sha256':hashlib.sha256(dump).hexdigest()}
        raw=json.dumps(m).encode();(db/'manifest.json').write_bytes(raw)
        return roots,db,hashlib.sha256(raw).hexdigest()
    def test_authenticated_resource_roundtrip(self):
        with tempfile.TemporaryDirectory() as temp:
            root=Path(temp);roots,db,pin=self.fixture(root);artifact=root/'bundle.enc'
            result=b.create_bundle(roots,db,pin,artifact,'synthetic passphrase with sufficient entropy','a'*40,'NO_CONCURRENT_DDL_OR_DML')
            self.assertEqual(result['status'],'ENCRYPTED')
            self.assertNotIn(b'SYNTHETIC_ONLY_SENTINEL',artifact.read_bytes())
            stage=b.stage_bundle(artifact,'synthetic passphrase with sufficient entropy',pin,root/'target')
            self.assertEqual(stage['status'],'FILES_STAGED')
            self.assertEqual((root/'target'/'resources'/'private'/'data.txt').read_bytes(),b'SYNTHETIC_ONLY_SENTINEL_private')
            self.assertEqual(stage['manifest']['code_identity'],'a'*40)
            self.assertEqual(stage['manifest']['database_pin'],pin)
            self.assertEqual(stage['manifest']['jar_identity'],hashlib.sha256((roots['jar']/'application.jar').read_bytes()).hexdigest())
