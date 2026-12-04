"""Compare explicitly scoped SaaS evidence snapshots without changing business state."""
import argparse
import json
import re

from legacy_identity_review import ReviewError, local_path, pairs, read_export, sha


FILES = ("legacy", "independent", "mapping", "current")
COMMON = frozenset(("kind", "as_of_ms", "scope"))
SCOPE = frozenset(("realm", "tenant", "store"))
TOKEN = re.compile(r"[a-zA-Z0-9][a-zA-Z0-9_.:-]{0,127}")
DIGEST = re.compile(r"[0-9a-f]{64}")
BOOLEAN_FIELDS = frozenset(("explicit_store_grant", "owner_active", "custom_role"))
SCHEMAS = {
    "subscription": (
        ("v2-payment", "tenant_status store_status scope_kind order_ref channel order_status payment_status "
         "transaction_ref order_fen paid_fen received_ms subscription_ref active_subscription_ref "
         "subscription_status plan_version billing_cycle start_ms end_ms"),
        ("provider-statement", "channel merchant_ref app_ref merchant_order_ref transaction_ref trade_state "
         "currency paid_fen settled_ms refund_state refunded_fen"),
        ("finance-scope-map", "legacy_scope legacy_order_ref legacy_plan_version "
         "legacy_billing_cycle current_plan_revision merchant_ref app_ref account_binding_ref "
         "legacy_subscription_ref activation_ref"),
        ("current-billing-scope", "tenant_status store_status plan_status plan_revision billing_state"),
    ),
    "store-grant": (
        ("v2-store-grant", "tenant_code tenant_status store_status member_ref admin_ref principal_type "
         "account_status member_status role explicit_store_grant"),
        ("owner-approval", "legacy_scope owner_ref current_admin_ref legacy_admin_ref source_member_ref "
         "binding_ref approval_ref role permission decision approved_ms revoked_ms"),
        ("identity-scope-map", "legacy_scope legacy_tenant_code legacy_admin_ref source_member_ref "
         "current_admin_ref binding_ref"),
        ("current-store-grant", "tenant_status store_status admin_ref account_status member_status "
         "owner_ref owner_active role custom_role explicit_store_grant"),
    ),
}


class Blocked(Exception):
    """Only constant reasons may be exposed in the comparison result."""


def token(value, pattern=TOKEN):
    return isinstance(value, str) and pattern.fullmatch(value) is not None


def integer(value, minimum, maximum):
    return type(value) is int and minimum <= value <= maximum


def timestamp(value):
    return integer(value, 1, 253402300799999)


def exact(obj, fields):
    return isinstance(obj, dict) and obj.keys() == fields


def scope(obj):
    return exact(obj, SCOPE) and all(token(value) for value in obj.values()) and obj["store"] != "0"


def validate_value(key, value):
    if key in {"scope", "legacy_scope"}:
        return scope(value)
    if key in BOOLEAN_FIELDS:
        return type(value) is bool
    if key.endswith("_ms"):
        return timestamp(value) or (key == "revoked_ms" and value is None)
    if key.endswith("_fen"):
        return integer(value, 0, 2147483647)
    return token(value)


def read_pinned(path, digest):
    if not token(digest, DIGEST):
        raise ReviewError()
    raw = read_export(local_path(path))
    if len(raw) > 65536 or sha(raw) != digest:
        raise ReviewError()
    return json.loads(raw.decode("utf-8"), object_pairs_hook=pairs)


def load_bundle(path, pin):
    manifest_path = local_path(path)
    manifest = read_pinned(manifest_path, pin)
    if (not exact(manifest, {"format", "kind", "as_of_ms", "sha256"})
            or manifest["format"] != "opendine.saas-provenance/v1"
            or not token(manifest["kind"]) or manifest["kind"] not in SCHEMAS
            or not timestamp(manifest["as_of_ms"]) or not exact(manifest["sha256"], set(FILES))):
        raise ReviewError()
    records = []
    for name, (kind, fields) in zip(FILES, SCHEMAS[manifest["kind"]]):
        record = read_pinned(manifest_path.with_name(f"{name}.json"), manifest["sha256"][name])
        if (not exact(record, COMMON | set(fields.split())) or record["kind"] != kind
                or not all(validate_value(key, value) for key, value in record.items())
                or record["as_of_ms"] != manifest["as_of_ms"]):
            raise ReviewError()
        records.append(record)
    return manifest["kind"], manifest["as_of_ms"], records


def active_scope(record):
    return record["tenant_status"] == record["store_status"] == "ACTIVE"


def active_grantee(record):
    return (active_scope(record) and record["member_status"] == record["account_status"] == "ACTIVE"
            and record["explicit_store_grant"])


def compare_scopes(legacy, independent, mapping, current, independent_scope):
    if (mapping["legacy_scope"] != legacy["scope"] or mapping["scope"] != current["scope"]
            or independent["scope"] != independent_scope or legacy["scope"]["realm"] == current["scope"]["realm"]):
        raise Blocked("SCOPE_MISMATCH")


def compare_subscription(legacy, provider, mapping, current, as_of):
    compare_scopes(legacy, provider, mapping, current, legacy["scope"])
    if (provider["refund_state"] != "CLEAR" or provider["refunded_fen"] != 0
            or legacy["order_status"].startswith("REFUND") or legacy["payment_status"].startswith("REFUND")):
        raise Blocked("REFUND_NOT_CLEAR")
    if (legacy["scope_kind"] != "STORE" or legacy["channel"] != "WECHAT_PAY"
            or provider["channel"] != "WECHAT_PAY" or legacy["order_status"] != "PAID"
            or legacy["payment_status"] != "SUCCESS" or provider["trade_state"] != "SUCCESS"
            or provider["currency"] != "CNY"
            or legacy["order_ref"] != provider["merchant_order_ref"] or legacy["order_ref"] != mapping["legacy_order_ref"]
            or legacy["transaction_ref"] != provider["transaction_ref"]
            or provider["merchant_ref"] != mapping["merchant_ref"] or provider["app_ref"] != mapping["app_ref"]
            or legacy["order_fen"] <= 0 or legacy["order_fen"] != legacy["paid_fen"]
            or legacy["paid_fen"] != provider["paid_fen"]
            or not provider["settled_ms"] <= legacy["received_ms"] <= as_of):
        raise Blocked("PAYMENT_PROVENANCE_MISMATCH")
    duration = {"MONTHLY": 30, "YEARLY": 365}.get(legacy["billing_cycle"])
    if (not active_scope(legacy) or not active_scope(current) or legacy["subscription_status"] != "ACTIVE"
            or legacy["subscription_ref"] != legacy["active_subscription_ref"]
            or legacy["subscription_ref"] != mapping["legacy_subscription_ref"]
            or legacy["plan_version"] != mapping["legacy_plan_version"]
            or duration is None or legacy["billing_cycle"] != mapping["legacy_billing_cycle"]
            or current["plan_status"] != "PUBLISHED" or current["plan_revision"] != mapping["current_plan_revision"]
            or legacy["received_ms"] != legacy["start_ms"]
            or not legacy["start_ms"] <= as_of < legacy["end_ms"]
            or legacy["end_ms"] - legacy["start_ms"] != duration * 86400000):
        raise Blocked("SUBSCRIPTION_MISMATCH")
    if current["billing_state"] != "NO_OPEN_BILLING":
        raise Blocked("CURRENT_BILLING_REVIEW_REQUIRED")


def compare_store_grant(legacy, owner, mapping, current, as_of):
    compare_scopes(legacy, owner, mapping, current, current["scope"])
    if (owner["legacy_scope"] != legacy["scope"] or legacy["principal_type"] != "ADMIN"
            or legacy["tenant_code"] != mapping["legacy_tenant_code"]
            or legacy["member_ref"] != owner["source_member_ref"] or legacy["member_ref"] != mapping["source_member_ref"]
            or legacy["admin_ref"] != mapping["legacy_admin_ref"] or legacy["admin_ref"] != owner["legacy_admin_ref"]
            or current["admin_ref"] != mapping["current_admin_ref"] or current["admin_ref"] != owner["current_admin_ref"]
            or owner["binding_ref"] != mapping["binding_ref"] or owner["owner_ref"] != current["owner_ref"]):
        raise Blocked("SCOPE_MISMATCH")
    if (not active_grantee(legacy) or not active_grantee(current) or not current["owner_active"]
            or owner["decision"] != "APPROVED" or owner["revoked_ms"] is not None or owner["approved_ms"] > as_of):
        raise Blocked("AUTHORIZATION_INACTIVE")
    if (legacy["role"] not in {"STAFF", "ANALYST", "MANAGER"} or current["role"] not in {"MEMBER", "CASHIER"}
            or current["custom_role"] or owner["permission"] != "VIEW" or owner["role"] != current["role"]):
        raise Blocked("ROLE_RECONCILIATION_REQUIRED")


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--manifest", required=True)
    parser.add_argument("--manifest-sha256", required=True)
    args = parser.parse_args(argv)
    try:
        kind, as_of, records = load_bundle(args.manifest, args.manifest_sha256)
        compare = compare_subscription if kind == "subscription" else compare_store_grant
        compare(*records, as_of)
    except Blocked as exc:
        print(json.dumps({"status": "BLOCKED", "reason": str(exc)}))
        return 1
    except (ReviewError, OSError, ValueError, RecursionError):
        print(json.dumps({"status": "BLOCKED", "reason": "BUNDLE_INVALID"}))
        return 1
    print(json.dumps({"status": "MATCHED", "kind": kind, "as_of_ms": as_of,
                      "manifest_sha256": args.manifest_sha256, "authority": "NONE"}))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
