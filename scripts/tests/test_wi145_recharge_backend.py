"""Verify WI-145 backend recharge ledger hardening and regression suite under JDK 8."""

from __future__ import annotations

import os
from pathlib import Path
import subprocess
import unittest


JDK8_HOME = r"D:\Program Files\Java\jdk1.8.0_171"
TEST_CLASSES = ",".join(
    [
        "AdminMemberRechargeHardeningTest",
        "MemberRechargeServiceTest",
        "AdminMemberControllerRechargeListTest",
        "AdminMemberRechargeShiftAttributionTest",
        "AdminMemberControllerParamTest",
        "MultiStoreIsolationAndCrossShopWalletTest",
        "WechatMemberRechargeNotifyHandlerTest",
        "WechatRechargeAtomicityTest",
        "DailyCloseServiceTest",
        "DrawerSessionServiceTest",
    ]
)


class Wi145RechargeBackendHardeningTest(unittest.TestCase):
    def test_wi145_recharge_backend_hardening(self) -> None:
        repo_root = Path(__file__).resolve().parents[2]
        server_dir = repo_root / "server"
        mvnw = server_dir / ("mvnw.cmd" if os.name == "nt" else "mvnw")
        if not mvnw.is_file():
            raise RuntimeError(f"Maven wrapper not found: {mvnw}")

        env = dict(os.environ)
        if Path(JDK8_HOME).is_dir():
            env["JAVA_HOME"] = JDK8_HOME
            env["PATH"] = f"{JDK8_HOME}\\bin;{env.get('PATH', '')}"

        proc = subprocess.run(
            [
                str(mvnw),
                "test",
                f"-Dtest={TEST_CLASSES}",
                "-DfailIfNoTests=true",
            ],
            cwd=server_dir,
            env=env,
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=300,
            shell=False,
        )
        output = (proc.stdout or "") + "\n" + (proc.stderr or "")
        if "COMPILATION ERROR" in output:
            raise RuntimeError(
                "Maven compilation failed before JUnit execution:\n" + output[-3000:]
            )

        self.assertEqual(
            proc.returncode,
            0,
            "WI145_RECHARGE_BACKEND_HARDENING_FAILED: JUnit suite failed "
            f"(exit={proc.returncode}):\n{output[-3000:]}",
        )


if __name__ == "__main__":
    unittest.main()
