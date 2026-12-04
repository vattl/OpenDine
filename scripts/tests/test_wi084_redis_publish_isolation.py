"""Observed Java behavior assertions; missing reports/compiler failures remain ERROR."""
import subprocess
import unittest
from pathlib import Path
import xml.etree.ElementTree as ET

class RedisPublishIsolation(unittest.TestCase):
    def test_kds_redis_publish_isolation(self):
        root = Path(__file__).resolve().parents[2]
        report = root / 'server/target/surefire-reports/TEST-com.lanf.kds.event.KdsRedisPublishIsolationTest.xml'
        if report.exists():
            report.unlink()
        result = subprocess.run(['cmd', '/c', 'mvnw.cmd', '-Dtest=KdsRedisPublishIsolationTest', 'test'],
                                cwd=root / 'server', capture_output=True, text=True, timeout=180)
        if not report.exists():
            raise RuntimeError('No fresh Java report: ' + result.stdout[-4000:] + result.stderr[-1000:])
        suite = ET.parse(report).getroot()
        if suite.findall('.//error') or 'COMPILATION ERROR' in result.stdout:
            raise RuntimeError('Java infrastructure/compiler failure: ' + result.stdout[-5000:])
        failures = suite.findall('.//failure')
        self.assertEqual([], failures, 'Redis isolation Java behavior assertion: ' +
                         '\n'.join(n.get('message','') for n in failures))
        if result.returncode:
            raise RuntimeError('Maven failed outside assertions: ' + result.stdout[-3000:])
