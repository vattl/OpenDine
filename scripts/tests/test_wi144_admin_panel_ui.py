"""UI, API isolation, and global time-range contract verification for WI-144 T02."""

from __future__ import annotations

from pathlib import Path
import re
import shutil
import subprocess
import unittest


class Wi144AdminPanelUiTest(unittest.TestCase):
    def test_wi144_admin_panel_ui_and_timerange(self) -> None:
        repo_root = Path(__file__).resolve().parents[2]
        admin_root = repo_root / "admin_panel"
        v21_dir = admin_root / "lib/src/features/admin_v21"
        failures: list[str] = []

        # (a) V21TimeRangeBar & V21BusinessReportView exist with required types
        timebar_path = v21_dir / "v21_time_range_bar.dart"
        report_view_path = v21_dir / "v21_business_report_view.dart"
        if not timebar_path.is_file():
            failures.append("v21_time_range_bar_absent")
        else:
            timebar_src = timebar_path.read_text(encoding="utf-8")
            for sym in (
                "V21TimePreset",
                "V21TimeRangeValue",
                "V21TimeRangeBar",
                "V21DualCalendarRangeDialog",
            ):
                if sym not in timebar_src:
                    failures.append(f"timebar_missing_{sym}")

        if not report_view_path.is_file():
            failures.append("v21_business_report_view_absent")
        else:
            report_src = report_view_path.read_text(encoding="utf-8")
            for token in (
                "V21BusinessReportView",
                "adminReportOverviewEndpoint",
                "V21TimeRangeBar(",
                "营业数据",
                "菜品销售",
                "收款对账",
                "会员数据",
                "includeStoredBalance",
            ):
                if token not in report_src:
                    failures.append(f"report_view_missing_{token}")

        # (b) v21_overview_page.dart removes L2 trailing date toolbar & embeds report view
        overview_src = (v21_dir / "v21_overview_page.dart").read_text(encoding="utf-8")
        if "_buildRangeToolbar" in overview_src:
            failures.append("overview_page_retains_l2_range_toolbar")
        l2_match = re.search(r"V21L2TabBar\((.*?)\),\s*Expanded\(", overview_src, re.S)
        if l2_match and "trailing:" in l2_match.group(1):
            failures.append("overview_page_l2_tabbar_has_trailing")
        if "V21TimeRangeBar(" not in overview_src:
            failures.append("overview_page_missing_timebar")
        if "V21BusinessReportView(" not in overview_src:
            failures.append("overview_page_missing_business_report_view")

        # (c) API contract endpoints + strict /admin/* isolation (zero /cashier/* in admin_v21 & daily_close)
        api_contract_src = (admin_root / "lib/src/core/api_contract.dart").read_text(
            encoding="utf-8"
        )
        for ep_token in (
            "adminReportOverviewEndpoint",
            "'/admin/report/overview'",
            "adminTakeoutCourierPlatformUpdateEndpoint",
            "'/admin/takeout/platforms/{id}'",
            "adminOrderInvoiceInsertCardEndpoint",
            "'/admin/order/invoice/insert-card'",
            "adminDailyZReportsEndpoint",
            "'/admin/daily/z-reports'",
            "adminReconciliationBatchesEndpoint",
        ):
            if ep_token not in api_contract_src:
                failures.append(f"api_contract_missing_{ep_token.strip(chr(39))}")

        guarded_files = list(v21_dir.glob("*.dart")) + list(
            (admin_root / "lib/src/features/daily_close").rglob("*.dart")
        )
        for dart_file in guarded_files:
            content = dart_file.read_text(encoding="utf-8")
            if "/cashier/" in content or "cashierReportOverview" in content:
                failures.append(f"forbidden_cashier_endpoint_in_{dart_file.name}")

        # (d) Global V21TimeRangeBar embedded across all required surfaces
        expected_timebar_counts = {
            v21_dir / "v21_overview_page.dart": 1,
            admin_root / "lib/src/features/orders/presentation/order_console_page.dart": 1,
            v21_dir / "v21_orders_takeout_page.dart": 2,
            admin_root
            / "lib/src/features/daily_close/presentation/daily_reconciliation_page.dart": 1,
            v21_dir / "v21_finance_page.dart": 2,
            v21_dir / "v21_coupons_page.dart": 1,
            v21_dir / "v21_rbac_page.dart": 1,
        }
        for file_path, min_count in expected_timebar_counts.items():
            src = file_path.read_text(encoding="utf-8")
            if src.count("V21TimeRangeBar(") < min_count:
                failures.append(f"insufficient_timebar_in_{file_path.name}")

        # (e) OrderQuery startTime/endTime + OrderConsolePage & Takeout default today
        order_query_src = (
            admin_root / "lib/src/features/orders/domain/order_query.dart"
        ).read_text(encoding="utf-8")
        if "'startTime'" not in order_query_src or "'endTime'" not in order_query_src:
            failures.append("order_query_missing_start_end_time")

        order_console_src = (
            admin_root / "lib/src/features/orders/presentation/order_console_page.dart"
        ).read_text(encoding="utf-8")
        if "V21TimePreset.today" not in order_console_src:
            failures.append("order_console_not_defaulting_today")

        # (f) Takeout ZSQ/custom courier credential editing + editable distance fee tiers + invoice metrics
        takeout_src = (v21_dir / "v21_orders_takeout_page.dart").read_text(
            encoding="utf-8"
        )
        for token in (
            "V21TimePreset.today",
            "adminTakeoutCourierPlatformUpdateEndpoint",
            "accountUsername",
            "accountPassword",
            "delivery_fee_tiers_json",
            "toKm",
            "fee",
            "adminOrderInvoiceInsertCardEndpoint",
            "countWaiting",
        ):
            if token not in takeout_src:
                failures.append(f"takeout_page_missing_{token}")

        # (g) Read-only historical DailyCloseRecordPage via adminDailyZReportsEndpoint
        daily_page_src = (
            admin_root
            / "lib/src/features/daily_close/presentation/daily_reconciliation_page.dart"
        ).read_text(encoding="utf-8")
        daily_repo_src = (
            admin_root / "lib/src/features/daily_close/data/daily_close_repository.dart"
        ).read_text(encoding="utf-8")
        if (
            "adminDailyZReportsEndpoint" not in daily_page_src
            and "adminDailyZReportsEndpoint" not in daily_repo_src
        ):
            failures.append("daily_close_missing_z_reports_endpoint")
        if "fetchZReports" not in daily_page_src:
            failures.append("daily_page_missing_fetch_z_reports")
        for forbidden_btn in ("executeDailySettle(", "dailySettleEndpoint", "dailyReopenEndpoint"):
            if forbidden_btn in daily_page_src:
                failures.append(f"daily_page_retains_{forbidden_btn}")

        # (h) Finance reconciliation start_date/end_date, coupons startDate/endDate, RBAC approvals
        finance_src = (v21_dir / "v21_finance_page.dart").read_text(encoding="utf-8")
        if "'start_date'" not in finance_src or "'end_date'" not in finance_src:
            failures.append("finance_recon_missing_start_end_date")
        coupons_src = (v21_dir / "v21_coupons_page.dart").read_text(encoding="utf-8")
        if "'startDate'" not in coupons_src or "'endDate'" not in coupons_src:
            failures.append("coupons_attribution_missing_start_end_date")
        rbac_src = (v21_dir / "v21_rbac_page.dart").read_text(encoding="utf-8")
        if "adminAccessApprovalsEndpoint" not in rbac_src:
            failures.append("rbac_missing_access_approvals")

        # (i) Execute dedicated WI-144 Flutter widget/unit test suite once timebar exists
        flutter_test_rel = Path("test/features/admin_v21/wi144_admin_v21_test.dart")
        if timebar_path.is_file():
            if not (admin_root / flutter_test_rel).is_file():
                failures.append("wi144_flutter_widget_test_absent")
            else:
                flutter_bin = shutil.which("flutter.bat") or shutil.which("flutter")
                if not flutter_bin:
                    failures.append("flutter_binary_unavailable")
                else:
                    proc = subprocess.run(
                        [flutter_bin, "test", flutter_test_rel.as_posix()],
                        cwd=admin_root,
                        text=True,
                        capture_output=True,
                        shell=False,
                    )
                    if proc.returncode != 0:
                        failures.append("wi144_flutter_widget_test_failed")

        self.assertEqual(
            failures,
            [],
            "WI144_ADMIN_UI_FAILED: " + ", ".join(failures),
        )


if __name__ == "__main__":
    unittest.main()
