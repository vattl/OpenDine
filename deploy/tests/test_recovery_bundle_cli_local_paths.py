import io, sys, unittest
from unittest.mock import patch
import test_recovery_bundle as fixture
b=fixture.b
class CliLocalPaths(unittest.TestCase):
    def test_complete_cli_namespaces_refuse_before_prompt_or_filesystem(self):
        touched=[];statuses=[]
        def forbidden(*args,**kwargs):
            touched.append('forbidden prompt/filesystem')
            raise AssertionError('invalid namespace must never reach filesystem or prompt')
        base=['bundle','complete','--target',r'C:\synthetic-target','--artifact',r'C:\synthetic-artifact.enc','--bin-dir',r'C:\synthetic-bin','--datadir',r'C:\synthetic-data','--database','synthetic_target','--user','synthetic','--source-database','synthetic_source','--confirm','RESTORE synthetic_target','--port','54321','--maintenance-confirmation',b.MAINTENANCE,'--database-manifest-sha256','0'*64]
        for field in ['--target','--artifact','--bin-dir','--datadir']:
            args=list(base);args[args.index(field)+1]=r'\\invalid.example\share\resource'
            with patch.object(sys,'argv',args),patch.object(b.Path,'lstat',side_effect=forbidden),patch.object(b.Path,'resolve',side_effect=forbidden),patch.object(b.getpass,'getpass',side_effect=forbidden),patch.object(sys,'stderr',new=io.StringIO()):
                try:statuses.append(b.main())
                except AssertionError:statuses.append('UNSAFE')
        self.assertEqual(touched,[],'all CLI paths must be guarded before accepted canonical/client or passphrase prompt')
        self.assertEqual(statuses,[1]*4)
