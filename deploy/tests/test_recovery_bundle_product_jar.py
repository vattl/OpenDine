import hashlib, json, shutil, tempfile, unittest, zipfile
from pathlib import Path
import test_recovery_bundle as fixture
b=fixture.b
PRODUCT=Path('C:/Users/Admin/.codex/worktrees/wi123-void-refund-truth/OpenDine-dev/server/target/diancan-0.0.1-SNAPSHOT.jar')
PIN='816bf3b6c300faecb1771dc7d9c37d088215ab2c810db1a808bf605ede2cd58c'
class ProductJar(unittest.TestCase):
    def test_explicit_pinned_product_jar_encrypts_and_recovers_without_execution(self):
        self.assertTrue(PRODUCT.is_file(),'explicit authorized build artifact must be available before this behavior assertion')
        self.assertLess(PRODUCT.stat().st_size,128*1024*1024)
        with tempfile.TemporaryDirectory() as temp:
            root=Path(temp);roots,db,pin=fixture.BundleTests().fixture(root);old=roots['jar']/'application.jar';old.unlink();jar=roots['jar']/'diancan.jar'
            digest=hashlib.sha256()
            with PRODUCT.open('rb') as source,jar.open('xb') as target:
                for chunk in iter(lambda:source.read(1024*1024),b''):digest.update(chunk);target.write(chunk)
            self.assertEqual(digest.hexdigest(),PIN)
            artifact=root/'bundle.enc';password='synthetic product artifact passphrase';result=None
            try:result=b.create_bundle(roots,db,pin,artifact,password,'a'*40,b.MAINTENANCE)
            except b.BundleError:pass
            self.assertIsNotNone(result,'fixed bounded bundle must support the explicitly pinned current product JAR size')
            self.assertEqual(result['status'],'ENCRYPTED')
            staged=b.stage_bundle(artifact,password,pin,root/'target');self.assertEqual(staged['status'],'FILES_STAGED')
            recovered=root/'target/resources/jar/diancan.jar'
            self.assertEqual(hashlib.file_digest(recovered.open('rb'),'sha256').hexdigest(),PIN)
            self.assertEqual(recovered.stat().st_size,PRODUCT.stat().st_size)
            self.assertEqual(staged['manifest']['jar_identity'],PIN)
            with zipfile.ZipFile(recovered) as zipped:
                meta=zipped.getinfo('META-INF/MANIFEST.MF');self.assertLess(meta.file_size,65536)
                text=zipped.read(meta).decode('utf-8');self.assertIn('org.springframework.boot.loader.JarLauncher',text);self.assertIn('Start-Class: com.lanf.Application',text)
                self.assertIn('BOOT-INF/classes/com/lanf/Application.class',zipped.namelist())
