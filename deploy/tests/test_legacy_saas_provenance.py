import hashlib
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest


CLI = Path(__file__).resolve().parents[1] / "mysql_recovery.py"
AS_OF = 1735689600000
DAY = 86400000
LEGACY = {"realm": "v2-prod-a", "tenant": "lt-104", "store": "ls-801"}
CURRENT = {"realm": "dev-target-b", "tenant": "ct-20", "store": "cs-9"}


def checksum(raw):
    return hashlib.sha256(raw).hexdigest()


def evidence(kind, scope, **facts):
    return {"kind": kind, "as_of_ms": AS_OF, "scope": scope, **facts}


class LegacySaasProvenanceTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.path = Path(directory.name) / "manifest.json"

    def bundle(self, kind, records):
        digests = {}
        for name, record in records.items():
            raw = json.dumps(record, sort_keys=True).encode()
            self.path.with_name(name + ".json").write_bytes(raw)
            digests[name] = checksum(raw)
        raw = json.dumps({
            "format": "opendine.saas-provenance/v1", "kind": kind,
            "as_of_ms": AS_OF, "sha256": digests,
        }, sort_keys=True).encode()
        self.path.write_bytes(raw)
        return checksum(raw)

    def run_review(self, pin):
        return subprocess.run([
            sys.executable, "-B", str(CLI), "review-v2-saas-provenance",
            "--manifest", str(self.path), "--manifest-sha256", pin,
        ], capture_output=True, text=True, check=False, timeout=10)

    def payment(self):
        legacy = evidence("v2-payment", LEGACY, tenant_status="ACTIVE", store_status="ACTIVE",
                          scope_kind="STORE", order_ref="legacy-order", channel="WECHAT_PAY",
                          order_status="PAID", payment_status="SUCCESS", transaction_ref="tx-ref",
                          order_fen=5900, paid_fen=5900, received_ms=AS_OF - 8 * DAY,
                          subscription_ref="sub-10", active_subscription_ref="sub-10",
                          subscription_status="ACTIVE", plan_version="PRO:1", billing_cycle="MONTHLY",
                          start_ms=AS_OF - 8 * DAY, end_ms=AS_OF + 22 * DAY)
        independent = evidence("provider-statement", LEGACY, channel="WECHAT_PAY",
                               merchant_ref="mch-ref", app_ref="app-ref", merchant_order_ref="legacy-order",
                               transaction_ref="tx-ref", trade_state="SUCCESS", currency="CNY", paid_fen=5900,
                               settled_ms=AS_OF - 8 * DAY - 2000, refund_state="CLEAR", refunded_fen=0)
        mapping = evidence("finance-scope-map", CURRENT, legacy_scope=LEGACY,
                           legacy_order_ref="legacy-order",
                           legacy_plan_version="PRO:1", legacy_billing_cycle="MONTHLY",
                           current_plan_revision="OD_PRO:3", merchant_ref="mch-ref", app_ref="app-ref",
                           account_binding_ref="reviewed-provider-binding",
                           legacy_subscription_ref="sub-10", activation_ref="activation-evidence-ref")
        current = evidence("current-billing-scope", CURRENT, tenant_status="ACTIVE", store_status="ACTIVE",
                           plan_status="PUBLISHED", plan_revision="OD_PRO:3", billing_state="NO_OPEN_BILLING")
        return dict(legacy=legacy, independent=independent, mapping=mapping, current=current)

    def grant(self):
        legacy = evidence("v2-store-grant", LEGACY, tenant_code="DEFAULT_SELF", tenant_status="ACTIVE",
                          store_status="ACTIVE", member_ref="member-v2", admin_ref="admin-v2",
                          principal_type="ADMIN", account_status="ACTIVE", member_status="ACTIVE",
                          role="STAFF", explicit_store_grant=True)
        independent = evidence("owner-approval", CURRENT, legacy_scope=LEGACY, owner_ref="target-owner",
                               current_admin_ref="target-admin", legacy_admin_ref="admin-v2",
                               source_member_ref="member-v2", binding_ref="bound-actor",
                               approval_ref="approval-8", role="MEMBER", permission="VIEW", decision="APPROVED",
                               approved_ms=AS_OF - DAY, revoked_ms=None)
        mapping = evidence("identity-scope-map", CURRENT, legacy_scope=LEGACY,
                           legacy_tenant_code="DEFAULT_SELF", legacy_admin_ref="admin-v2",
                           source_member_ref="member-v2", current_admin_ref="target-admin",
                           binding_ref="bound-actor")
        current = evidence("current-store-grant", CURRENT, tenant_status="ACTIVE", store_status="ACTIVE",
                           admin_ref="target-admin", account_status="ACTIVE", member_status="ACTIVE",
                           owner_ref="target-owner", owner_active=True, role="MEMBER",
                           custom_role=False, explicit_store_grant=True)
        return dict(legacy=legacy, independent=independent, mapping=mapping, current=current)

    def assert_blocked(self, kind, records, reason):
        result = self.run_review(self.bundle(kind, records))
        self.assertEqual(result.returncode, 1, result.stderr)
        self.assertEqual(json.loads(result.stdout), {"status": "BLOCKED", "reason": reason})

    def assert_matched(self, kind, records):
        pin = self.bundle(kind, records)
        result = self.run_review(pin)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(json.loads(result.stdout), {
            "status": "MATCHED", "kind": kind, "as_of_ms": AS_OF,
            "manifest_sha256": pin, "authority": "NONE",
        })

    def test_matching_payment_chain(self):
        self.assert_matched("subscription", self.payment())

    def test_matching_grant_chain(self):
        self.assert_matched("store-grant", self.grant())

    def test_payment_scope_account_transaction_or_money_mismatch(self):
        cases = (
            ("independent", "merchant_ref", "other-mch"),
            ("independent", "app_ref", "other-app"),
            ("legacy", "transaction_ref", "other-trans"),
            ("legacy", "order_fen", 5901),
            ("legacy", "scope_kind", "TENANT"),
            ("current", "scope", {**CURRENT, "store": "different-store"}),
            ("independent", "currency", "USD"),
            ("independent", "settled_ms", AS_OF + DAY),
            ("legacy", "channel", "MANUAL"),
        )
        for name, field, change in cases:
            with self.subTest(name=name, field=field):
                records = self.payment()
                records[name][field] = change
                reason = "SCOPE_MISMATCH" if field == "scope" else "PAYMENT_PROVENANCE_MISMATCH"
                self.assert_blocked("subscription", records, reason)

    def test_partial_refund_pending_and_target_refunding_block(self):
        for name, field, value in (
            ("independent", "refund_state", "PENDING"),
            ("independent", "refunded_fen", 50),
            ("legacy", "payment_status", "REFUNDED"),
            ("legacy", "order_status", "REFUNDED"),
        ):
            with self.subTest(name=name, field=field):
                records = self.payment()
                records[name][field] = value
                self.assert_blocked("subscription", records, "REFUND_NOT_CLEAR")

    def test_legacy_subscription_pointer_status_and_target_bounds(self):
        for name, field, value in (
            ("legacy", "active_subscription_ref", "other-sub"),
            ("legacy", "subscription_status", "CANCELLED"),
            ("legacy", "start_ms", AS_OF - 8 * DAY - 1),
            ("legacy", "end_ms", AS_OF + 23 * DAY),
            ("current", "plan_status", "RETIRED"),
            ("current", "plan_revision", "OD_PRO:4"),
        ):
            with self.subTest(name=name, field=field):
                records = self.payment()
                records[name][field] = value
                self.assert_blocked("subscription", records, "SUBSCRIPTION_MISMATCH")

    def test_current_pending_refunding_paid_or_unknown_state_blocks(self):
        for billing_state in ("PAID_ACTIVE", "PENDING", "REFUNDING", "UNKNOWN"):
            with self.subTest(billing_state=billing_state):
                records = self.payment()
                records["current"]["billing_state"] = billing_state
                self.assert_blocked("subscription", records, "CURRENT_BILLING_REVIEW_REQUIRED")

    def test_revocation_and_inactive_accounts_or_grants(self):
        for name, field, value in (
            ("independent", "decision", "REVOKED"),
            ("independent", "revoked_ms", AS_OF - 1),
            ("current", "member_status", "REVOKED"),
            ("current", "account_status", "DISABLED"),
            ("current", "owner_active", False),
            ("legacy", "explicit_store_grant", False),
        ):
            with self.subTest(name=name, field=field):
                records = self.grant()
                records[name][field] = value
                self.assert_blocked("store-grant", records, "AUTHORIZATION_INACTIVE")

    def test_escalated_roles_or_incomplete_identity_proofs_block(self):
        for name, field, value in (
            ("legacy", "role", "OWNER"),
            ("current", "role", "OWNER"),
            ("current", "role", "MANAGER"),
            ("current", "custom_role", True),
            ("independent", "permission", "IMPORT"),
        ):
            with self.subTest(name=name, field=field):
                records = self.grant()
                records[name][field] = value
                self.assert_blocked("store-grant", records, "ROLE_RECONCILIATION_REQUIRED")
        for name, field, value in (
            ("independent", "binding_ref", "other-binding"),
            ("legacy", "principal_type", "SAAS_USER"),
            ("mapping", "legacy_tenant_code", "other-tenant"),
            ("independent", "owner_ref", "other-owner"),
            ("current", "scope", {**CURRENT, "realm": "other-environment"}),
        ):
            with self.subTest(name=name, field=field):
                records = self.grant()
                records[name][field] = value
                self.assert_blocked("store-grant", records, "SCOPE_MISMATCH")

    def test_pins_each_role_and_rejects_extra_fields(self):
        records = self.payment()
        pin = self.bundle("subscription", records)
        result = self.run_review("0" * 64)
        self.assertEqual(json.loads(result.stdout)["reason"], "BUNDLE_INVALID")
        self.path.with_name("independent.json").write_bytes(b"{}")
        result = self.run_review(pin)
        self.assertEqual(json.loads(result.stdout)["reason"], "BUNDLE_INVALID")
        records["legacy"]["unredacted_extra"] = "do-not-output"
        self.assert_blocked("subscription", records, "BUNDLE_INVALID")

    def test_duplicate_json_snapshot_mismatch_and_numeric_types_block(self):
        records = self.payment()
        records["current"]["as_of_ms"] -= 1
        self.assert_blocked("subscription", records, "BUNDLE_INVALID")
        records = self.payment()
        records["independent"]["refunded_fen"] = False
        self.assert_blocked("subscription", records, "BUNDLE_INVALID")
        pin = self.bundle("subscription", self.payment())
        raw = self.path.read_bytes().replace(b'"format":', b'"format": "shadow", "format":', 1)
        self.assertNotEqual(pin, checksum(raw))
        self.path.write_bytes(raw)
        result = self.run_review(checksum(raw))
        self.assertEqual(result.returncode, 1)
        self.assertEqual(json.loads(result.stdout)["reason"], "BUNDLE_INVALID")

    def test_refuses_missing_files_or_missing_activation_binding_attestation(self):
        records = self.payment()
        pin = self.bundle("subscription", records)
        self.path.with_name("independent.json").unlink()
        self.assertEqual(json.loads(self.run_review(pin).stdout)["reason"], "BUNDLE_INVALID")
        del records["mapping"]["activation_ref"]
        self.assert_blocked("subscription", records, "BUNDLE_INVALID")
