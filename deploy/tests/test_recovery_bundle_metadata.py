import importlib.util, os, tempfile, time, unittest
from pathlib import Path
spec=importlib.util.spec_from_file_location('bundle_metadata',Path(__file__).resolve().parents[1]/'recovery_bundle.py')
b=importlib.util.module_from_spec(spec);spec.loader.exec_module(b)
class NativeMetadata(unittest.TestCase):
    def test_native_windows_stable_file_read(self):
        with tempfile.TemporaryDirectory() as temp:
            path=Path(temp)/'application.jar'
            with path.open('wb') as stream:
                time.sleep(.02)
                stream.write(b'synthetic immutable jar bytes')
            read_ok=False
            try:
                data,mode=b.read_regular(path)
                read_ok=(data==b'synthetic immutable jar bytes' and mode==path.stat().st_mode & 0o777)
            except b.BundleError:
                pass
            self.assertTrue(read_ok,'unchanged native regular file must be readable despite Windows stat/fstat ctime semantics')
