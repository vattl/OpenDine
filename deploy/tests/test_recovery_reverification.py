import tempfile
import unittest
from pathlib import Path
from unittest.mock import Mock

import test_recovery_bundle as support


class RecoveryReverificationTest(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        roots, database, self.pin = support.BundleTests().fixture(self.root)
        self.artifact = self.root / "bundle.enc"
        self.target = self.root / "target"
        self.password = "synthetic recovery verification passphrase"
        support.b.create_bundle(roots, database, self.pin, self.artifact, self.password, "a" * 40,
                                support.b.MAINTENANCE)
        staged = support.b.stage_bundle(self.artifact, self.password, self.pin, self.target)
        self.manifest = staged["manifest"]
        self.client = Mock(spec=support.b.mysql.Client)
        self.client.identity = {"host": "127.0.0.1", "port": 57021, "database": "restored_target"}
        self.client.inventory.return_value = support.b.mysql.verify_artifact(database, self.pin)["inventory"]

    def verify(self):
        return support.b.verify_recovery(self.target, self.pin, self.client, self.artifact, self.password)

    def complete_state(self):
        support.b.receipt(self.target, "COMPLETE", self.manifest, "verified_all_requested_components")

    def test_verified_recovery_is_read_only(self):
        self.assertTrue(callable(getattr(support.b, 'verify_recovery', None)),
                        'Completed recovery must support a read-only recheck')
        self.complete_state()
        before = (self.target / "recovery-state.json").read_bytes()
        result = self.verify()
        self.assertEqual("VERIFIED", result["status"])
        self.assertEqual(self.manifest["jar_identity"], result["jar_sha256"])
        self.assertEqual(before, (self.target / "recovery-state.json").read_bytes())
        self.client.verify.assert_called_once_with()
        self.client.inventory.assert_called_once_with()
        self.client.run.assert_not_called()

    def test_stage_and_changed_files_are_rejected_before_database_reads(self):
        with self.assertRaises(support.b.BundleError):
            self.verify()
        self.complete_state()
        (self.target / "resources" / "private" / "data.txt").write_bytes(b"changed")
        with self.assertRaises(support.b.BundleError):
            self.verify()
        self.client.verify.assert_not_called()

    def test_database_drift_is_rejected(self):
        self.complete_state()
        self.client.inventory.return_value = {"tables": {}}
        with self.assertRaises(support.b.BundleError):
            self.verify()
        self.client.run.assert_not_called()

    def test_non_object_receipt_is_refused_before_database_reads(self):
        (self.target / "recovery-state.json").write_bytes(b"[]")
        with self.assertRaises(support.b.BundleError):
            self.verify()
        self.client.verify.assert_not_called()
