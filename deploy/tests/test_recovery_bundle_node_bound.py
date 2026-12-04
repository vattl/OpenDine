import copy, tempfile, unittest
from pathlib import Path
import test_recovery_bundle as fixture
b=fixture.b
class FilesystemBound(unittest.TestCase):
    def test_authenticated_directory_node_limit_before_writes(self):
        with tempfile.TemporaryDirectory() as temp:
            root=Path(temp);roots,db,pin=fixture.BundleTests().fixture(root);artifact=root/'x.enc';password='synthetic directory bound passphrase'
            b.create_bundle(roots,db,pin,artifact,password,'a'*40,b.MAINTENANCE)
            payload=b.unseal(artifact.read_bytes(),password)
            first=next(x for x in payload['entries'] if x['path'].startswith('public/'))
            for number in range(21):
                entry=copy.deepcopy(first);entry['path']='public/p'+str(number)+'/'+('d/'*199)+'file';payload['entries'].append(entry)
            payload['manifest']['components']=[{k:v for k,v in x.items() if k!='data'} for x in payload['entries']]
            refused=False
            try:b.validate_payload(payload,pin)
            except b.BundleError:refused=True
            self.assertTrue(refused,'authenticated files-plus-directory node count must be bounded before publication')
