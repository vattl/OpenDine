"""Run real Java lifecycle assertions; infrastructure failures are never RED."""
import subprocess
import unittest
from pathlib import Path
import xml.etree.ElementTree as ET


class RedisLifecycle(unittest.TestCase):
    def test_kds_redis_lifecycle(self):
        root = Path(__file__).resolve().parents[2]
        report = root / "server/target/surefire-reports/TEST-com.lanf.kds.event.KdsRedisEventBusLifecycleTest.xml"
        # Avoid treating a stale prior Surefire report as evidence of this execution.
        if report.exists():
            report.unlink()
        result = subprocess.run(
            ["cmd", "/c", "mvnw.cmd", "-Dtest=KdsRedisEventBusLifecycleTest", "test"],
            cwd=root / "server", capture_output=True, text=True, timeout=180)
        if not report.exists():
            raise RuntimeError("No fresh Surefire report: " + result.stdout[-5000:] + result.stderr[-1000:])
        suite = ET.parse(report).getroot()
        if suite.findall(".//error") or "COMPILATION ERROR" in result.stdout:
            raise RuntimeError("Java infrastructure/compiler failure: " + result.stdout[-5000:])
        failures = suite.findall(".//failure")
        self.assertEqual([], failures, "Redis lifecycle Java behavior assertion: " +
                         "\n".join(node.get("message", "") for node in failures))
        if result.returncode:
            raise RuntimeError("Maven failed outside Java assertions: " + result.stdout[-3000:])
