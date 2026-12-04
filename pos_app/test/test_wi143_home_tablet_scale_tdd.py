from __future__ import annotations

from pathlib import Path
import shutil
import subprocess
import unittest


class Wi143HomeTabletScaleTddTest(unittest.TestCase):
    def test_wi143_home_tablet_scale(self) -> None:
        repo_root = Path(__file__).resolve().parents[2]
        pos_app_dir = repo_root / "pos_app"
        flutter_exe = shutil.which("flutter") or r"C:\tools\flutter\bin\flutter.bat"
        proc = subprocess.run(
            [flutter_exe, "test", "test/cashier_home_page_test.dart"],
            cwd=pos_app_dir,
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
        )
        if proc.returncode == 0:
            return
        combined = f"{proc.stdout}\n{proc.stderr}"
        is_compile_error = (
            "Error: Compilation failed" in combined
            or "Failed to load" in combined
        )
        has_assertion_failure = (
            "EXCEPTION CAUGHT BY FLUTTER TEST FRAMEWORK" in combined
            or "TestFailure" in combined
            or "Some tests failed" in combined
            or "Expected:" in combined
        )
        if is_compile_error or not has_assertion_failure:
            raise RuntimeError(
                f"Flutter test execution error (exit={proc.returncode}): "
                f"{combined[-400:]}"
            )
        self.fail(
            f"FLUTTER_TDD_RED_ASSERTION: flutter test exited with {proc.returncode}; "
            "failed assertions observed in test/cashier_home_page_test.dart"
        )


if __name__ == "__main__":
    unittest.main()
