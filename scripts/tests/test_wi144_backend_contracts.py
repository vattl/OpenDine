"""Contract and security verification for WI-144 T01 backend deliverables."""

from __future__ import annotations

from pathlib import Path
import re
import unittest


class Wi144BackendContractsTest(unittest.TestCase):
    def test_wi144_backend_contracts_and_security(self) -> None:
        repo_root = Path(__file__).resolve().parents[2]
        failures: list[str] = []

        # (a) V213 migration existence & idempotent clauses
        v213_path = (
            repo_root
            / "server/src/main/resources/db/migration"
            / "V213__admin_courier_credentials_and_invoice_tokens.sql"
        )
        if not v213_path.is_file():
            failures.append("v213_migration_absent")
        else:
            v213 = v213_path.read_text(encoding="utf-8")
            for required_token in (
                "information_schema",
                "t_order_invoice",
                "token_hash",
                "token_expire_at",
                "token_used_at",
                "idx_token_hash",
                "t_takeout_courier_platform",
                "is_builtin",
                "account_username",
                "account_password_cipher",
                "account_role",
                "login_mode",
                "uk_shop_platform_code",
                "'ZSQ'",
                "t_shop",
                "t_api_permission",
                "/admin/takeout/platforms/*",
            ):
                if required_token not in v213:
                    failures.append(f"v213_missing_{required_token}")
            if not re.search(r"'PUT'\s*,\s*'/admin/takeout/platforms/\*", v213):
                failures.append("v213_missing_put_takeout_platforms_permission")

        # (b) ZsqProperties, application.yml, application-zsq-example.yml de-hardcoding
        zsq_props_path = (
            repo_root
            / "server/src/main/java/com/lanf/integration/config/ZsqProperties.java"
        )
        zsq_props = zsq_props_path.read_text(encoding="utf-8")
        for forbidden in (
            "private String username",
            "private String password",
            "getUsername(",
            "setUsername(",
            "getPassword(",
            "setPassword(",
            "hasConfiguredAccount(",
        ):
            if forbidden in zsq_props:
                failures.append(f"zsq_properties_retains_{forbidden}")

        app_yml = (repo_root / "server/src/main/resources/application.yml").read_text(
            encoding="utf-8"
        )
        if "ZSQ_USERNAME" in app_yml or "ZSQ_PASSWORD" in app_yml:
            failures.append("application_yml_retains_zsq_env_credentials")
        zsq_block_match = re.search(r"(?ms)^zsq:\r?\n(.*?)(?=^\S|\Z)", app_yml)
        if zsq_block_match:
            zsq_block = zsq_block_match.group(1)
            if re.search(r"(?m)^\s*(?:username|password)\s*:", zsq_block):
                failures.append("application_yml_zsq_block_retains_username_or_password")

        zsq_example_yml = (
            repo_root / "server/src/main/resources/application-zsq-example.yml"
        ).read_text(encoding="utf-8")
        if re.search(r"(?m)^\s*(?:username|password)\s*:", zsq_example_yml):
            failures.append("application_zsq_example_retains_username_or_password")

        # (c) CourierCredentialCipher + AdminTakeoutCourierPlatformController + ZsqAuthService
        cipher_path = (
            repo_root
            / "server/src/main/java/com/lanf/integration/security/CourierCredentialCipher.java"
        )
        if not cipher_path.is_file():
            failures.append("courier_credential_cipher_absent")
        else:
            cipher_src = cipher_path.read_text(encoding="utf-8")
            for token in (
                "AES/GCM/NoPadding",
                "COURIER_CREDENTIAL_MASTER_KEY",
                "PAYMENT_CONFIG_MASTER_KEY",
                "APPROVAL_TOKEN_ENVELOPE_KEY",
                "AUTH_JWT_CURRENT_SECRET",
                "maskAccount",
            ):
                if token not in cipher_src:
                    failures.append(f"cipher_missing_{token}")

        platform_ctrl = (
            repo_root
            / "server/src/main/java/com/lanf/controller/admin/AdminTakeoutCourierPlatformController.java"
        ).read_text(encoding="utf-8")
        for token in (
            '@PutMapping("/{id}")',
            "hasPassword",
            "accountUsernameMasked",
            "loginMode",
            "accountRole",
        ):
            if token not in platform_ctrl:
                failures.append(f"platform_ctrl_missing_{token}")
        if "ZSQ_BUILTIN" in platform_ctrl or "SERVER_CONFIGURED" in platform_ctrl:
            failures.append("platform_ctrl_retains_synthetic_zsq_builtin")
        if re.search(r'\.put\(\s*"account_password_cipher"', platform_ctrl) or re.search(
            r'\.put\(\s*"accountPassword"', platform_ctrl
        ):
            failures.append("platform_ctrl_exposes_password_field_in_response")

        zsq_auth = (
            repo_root
            / "server/src/main/java/com/lanf/integration/service/ZsqAuthService.java"
        ).read_text(encoding="utf-8")
        for token in (
            "ConcurrentHashMap",
            "executeWithShopAuth",
            "getShopAuthorization",
            "invalidateShopAuthorization",
        ):
            if token not in zsq_auth:
                failures.append(f"zsq_auth_missing_{token}")

        # (d) AdminReportController 4-tab businessOverview
        report_ctrl = (
            repo_root
            / "server/src/main/java/com/lanf/controller/admin/AdminReportController.java"
        ).read_text(encoding="utf-8")
        overview_idx = report_ctrl.find("public R businessOverview(")
        overview_body = report_ctrl[overview_idx:] if overview_idx >= 0 else ""
        for section_key in (
            '"unsettled"',
            '"discounts"',
            '"dishSales"',
            '"channelGroups"',
            '"byChannel"',
            '"member"',
            '"majorCategories"',
            '"middleCategories"',
            '"storedBalancePool"',
            '"activeBalanceMembers"',
        ):
            if section_key not in overview_body:
                failures.append(f"business_overview_missing_{section_key.strip('\"')}")
        if (
            'Arrays.asList("unsettled", "discounts", "dishSales", "member"'
            in overview_body
        ):
            failures.append("business_overview_hardcodes_4tab_sections_unavailable")

        # (e) AdminReconciliationController & ReconciliationServiceImpl date-range support
        recon_ctrl = (
            repo_root
            / "server/src/main/java/com/lanf/controller/admin/AdminReconciliationController.java"
        ).read_text(encoding="utf-8")
        recon_svc = (
            repo_root
            / "server/src/main/java/com/lanf/service/impl/ReconciliationServiceImpl.java"
        ).read_text(encoding="utf-8")
        for token in ("start_date", "end_date"):
            if token not in recon_ctrl:
                failures.append(f"reconciliation_ctrl_missing_{token}")
        if "startDate" not in recon_svc or "endDate" not in recon_svc:
            failures.append("reconciliation_service_missing_date_range")

        # (f) ApiPermissionMapping + openapi.yaml + API.md sync
        perm_mapping = (
            repo_root / "server/src/main/java/com/lanf/config/ApiPermissionMapping.java"
        ).read_text(encoding="utf-8")
        if not re.search(
            r'add\(\s*METHOD_PUT\s*,\s*"/admin/takeout/platforms/\*"\s*,\s*"order:config"\s*\)',
            perm_mapping,
        ):
            failures.append("api_permission_mapping_missing_put_takeout_platforms")
        if not re.search(
            r'add\(\s*METHOD_POST\s*,\s*"/admin/order/invoice/insert-card"\s*,\s*"order:operate\|order:invoice:operate"\s*\)',
            perm_mapping,
        ):
            failures.append("api_permission_mapping_missing_post_invoice_insert_card")

        openapi = (repo_root / "server/docs/openapi.yaml").read_text(encoding="utf-8")
        platforms_id_idx = openapi.find("  /admin/takeout/platforms/{id}:")
        platforms_id_block = (
            openapi[platforms_id_idx : platforms_id_idx + 1800]
            if platforms_id_idx >= 0
            else ""
        )
        if "    put:" not in platforms_id_block or "hasPassword" not in platforms_id_block:
            failures.append("openapi_missing_put_takeout_platforms_id")

        overview_schema_idx = openapi.find("    CashierV2ReportOverview:")
        overview_schema_block = (
            openapi[overview_schema_idx : overview_schema_idx + 4000]
            if overview_schema_idx >= 0
            else ""
        )
        for schema_prop in ("unsettled:", "discounts:", "dishSales:", "channelGroups:", "member:"):
            if schema_prop not in overview_schema_block:
                failures.append(f"openapi_overview_missing_{schema_prop.rstrip(':')}")

        recon_openapi_idx = openapi.find("  /admin/reconciliation/overview:")
        recon_openapi_block = (
            openapi[recon_openapi_idx : recon_openapi_idx + 3500]
            if recon_openapi_idx >= 0
            else ""
        )
        if "name: start_date" not in recon_openapi_block or "name: end_date" not in recon_openapi_block:
            failures.append("openapi_reconciliation_missing_date_range_params")

        api_md = (repo_root / "server/docs/API.md").read_text(encoding="utf-8")
        if "PUT /admin/takeout/platforms/{id}" not in api_md:
            failures.append("api_md_missing_put_takeout_platforms_id")
        if "start_date" not in api_md or "end_date" not in api_md:
            failures.append("api_md_missing_reconciliation_date_range")
        if "dishSales" not in api_md or "channelGroups" not in api_md:
            failures.append("api_md_missing_overview_4tab_contract")

        self.assertEqual(
            failures,
            [],
            "WI144_BACKEND_CONTRACT_FAILED: " + ", ".join(failures),
        )


if __name__ == "__main__":
    unittest.main()
