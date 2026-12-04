import io, json, sys, tempfile, unittest
from pathlib import Path
from unittest.mock import patch
import test_recovery_bundle as fixture
b=fixture.b
class CliLocalCompatibility(unittest.TestCase):
    def test_generated_local_cli_create_still_encrypts_real_fixture(self):
        with tempfile.TemporaryDirectory() as temp:
            root=Path(temp);roots,db,pin=fixture.BundleTests().fixture(root);artifact=root/'actual-cli.enc';argv=['bundle','create']
            for name,path in roots.items():argv+=['--'+name,str(path)]
            argv+=['--database-artifact',str(db),'--artifact',str(artifact),'--code-commit','a'*40,'--database-manifest-sha256',pin,'--maintenance-confirmation',b.MAINTENANCE]
            output=io.StringIO()
            with patch.object(sys,'argv',argv),patch.object(b.getpass,'getpass',return_value='synthetic CLI compatibility passphrase'),patch.object(sys,'stdout',new=output):
                status=b.main()
            self.assertEqual(status,0)
            self.assertEqual(json.loads(output.getvalue())['status'],'ENCRYPTED')
            self.assertNotIn(b'SYNTHETIC_ONLY_SENTINEL',artifact.read_bytes())
