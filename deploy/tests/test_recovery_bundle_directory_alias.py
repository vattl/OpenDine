import copy, tempfile, unittest
from pathlib import Path
import test_recovery_bundle as fixture
b=fixture.b
class DirectoryAlias(unittest.TestCase):
    def test_directory_alias_is_refused_before_publication(self):
        with tempfile.TemporaryDirectory() as temp:
            root=Path(temp);roots,db,pin=fixture.BundleTests().fixture(root);artifact=root/'x.enc';password='synthetic directory alias passphrase'
            b.create_bundle(roots,db,pin,artifact,password,'a'*40,b.MAINTENANCE)
            payload=b.unseal(artifact.read_bytes(),password)
            first=next(x for x in payload['entries'] if x['path'].startswith('public/'))
            first['path']='public/A/x.txt'
            second=copy.deepcopy(first);second['path']='public/a/y.txt';payload['entries'].append(second)
            payload['manifest']['components']=[{k:v for k,v in x.items() if k!='data'} for x in payload['entries']]
            refused=False
            try:b.validate_payload(payload,pin)
            except b.BundleError:refused=True
            self.assertTrue(refused,'case-insensitive directory component aliases must fail authenticated preflight')
