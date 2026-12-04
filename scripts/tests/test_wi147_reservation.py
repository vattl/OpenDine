import os
import subprocess
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
JDK8_HOME = r"D:\Program Files\Java\jdk1.8.0_171"


def _run(cmd, cwd, env=None):
    merged = os.environ.copy()
    merged["PYTHONDONTWRITEBYTECODE"] = "1"
    if env:
        merged.update(env)
    return subprocess.run(
        cmd,
        cwd=str(cwd),
        env=merged,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        shell=isinstance(cmd, str),
    )


class TestWi147Reservation(unittest.TestCase):
    def test_wi147_reservation_fullstack(self):
        failures = []

        # 1. miniprogram Node test
        r_mp = _run(
            ["node", "--test", "tests/wi147_reservation_schedule.test.mjs"],
            ROOT / "miniprogram",
        )
        if r_mp.returncode != 0:
            failures.append(
                f"[miniprogram exit={r_mp.returncode}]\n{r_mp.stdout[-2000:]}\n{r_mp.stderr[-1000:]}"
            )

        # 2. pos_app Flutter test (including production desktop & tablet PNG capture)
        r_pos = _run(
            "flutter test test/wi147_reservation_test.dart",
            ROOT / "pos_app",
        )
        if r_pos.returncode != 0:
            failures.append(
                f"[pos_app exit={r_pos.returncode}]\n{r_pos.stdout[-2000:]}\n{r_pos.stderr[-1000:]}"
            )

        # 3. server JUnit 5 test under JDK 8
        java_env = {
            "JAVA_HOME": JDK8_HOME,
            "PATH": f"{JDK8_HOME}\\bin;{os.environ.get('PATH', '')}",
        }
        r_srv = _run(
            "mvnw.cmd test -Dtest=OrderReservationWorkflowTest",
            ROOT / "server",
            env=java_env,
        )
        if r_srv.returncode != 0:
            failures.append(
                f"[server exit={r_srv.returncode}]\n{r_srv.stdout[-2000:]}\n{r_srv.stderr[-1000:]}"
            )

        if failures:
            self.fail(
                "WI147_RESERVATION_FAILED\n" + "\n---\n".join(failures)
            )


if __name__ == "__main__":
    unittest.main()
