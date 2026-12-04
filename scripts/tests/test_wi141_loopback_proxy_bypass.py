"""Verify Flutter IoHttpTransport bypasses HTTP_PROXY/HTTPS_PROXY for loopback hosts."""

from __future__ import annotations

import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

PACKAGES = (
    ("admin_panel", "admin_panel_flutter"),
    ("pos_app", "pos_app"),
    ("packages/shop_core", "shop_core"),
)
TARGET_TEST = "test/core/http_transport_io_test.dart"


def _resolve_executable(windows_name: str, posix_name: str) -> str:
    candidates = (windows_name, posix_name) if os.name == "nt" else (posix_name,)
    for candidate in candidates:
        resolved = shutil.which(candidate)
        if resolved:
            return resolved
    return candidates[0]


def _dart_probe_source(package_name: str) -> str:
    return (
        "import 'dart:io';\n"
        f"import 'package:{package_name}/src/core/http_transport_io.dart';\n"
        "Future<void> main() async {\n"
        "  final server = await HttpServer.bind(InternetAddress.loopbackIPv4, 0);\n"
        "  server.listen((request) async {\n"
        "    request.response.headers.set(HttpHeaders.connectionHeader, 'close');\n"
        "    request.response\n"
        "      ..statusCode = HttpStatus.ok\n"
        "      ..write('ok');\n"
        "    await request.response.close();\n"
        "  });\n"
        "  try {\n"
        "    final transport = IoHttpTransport();\n"
        "    final response = await transport.send(\n"
        "      method: 'GET',\n"
        "      uri: Uri.parse('http://127.0.0.1:${server.port}/ping'),\n"
        "      headers: const {},\n"
        "    );\n"
        "    if (response.statusCode != HttpStatus.ok || response.body != 'ok') {\n"
        "      stderr.writeln('UNEXPECTED_RESPONSE:${response.statusCode}:${response.body}');\n"
        "      exitCode = 1;\n"
        "    }\n"
        "  } catch (err) {\n"
        "    stderr.writeln('TRANSPORT_FAILURE:${err.runtimeType}');\n"
        "    exitCode = 1;\n"
        "  } finally {\n"
        "    await server.close(force: true);\n"
        "  }\n"
        "}\n"
    )


class LoopbackProxyBypassTest(unittest.TestCase):
    def test_loopback_bypasses_proxy_across_flutter_transports(self) -> None:
        repo_root = Path(__file__).resolve().parents[2]
        flutter_bin = _resolve_executable("flutter.bat", "flutter")
        dart_bin = _resolve_executable("dart.bat", "dart")
        failures: list[str] = []

        for package_rel, package_name in PACKAGES:
            package_dir = repo_root / package_rel

            # 1. Run Flutter test suite for the transport (ensure flutter_tester's own
            #    local VM/WebSocket channel is not broken by ambient host HTTP_PROXY).
            flutter_env = dict(os.environ)
            for key in ("HTTP_PROXY", "HTTPS_PROXY", "http_proxy", "https_proxy"):
                flutter_env.pop(key, None)
            flutter_env["NO_PROXY"] = "127.0.0.1,localhost,::1"
            flutter_env["no_proxy"] = "127.0.0.1,localhost,::1"

            flutter_proc = subprocess.run(
                [flutter_bin, "test", "--no-pub", TARGET_TEST],
                cwd=package_dir,
                env=flutter_env,
                capture_output=True,
                text=True,
                encoding="utf-8",
                errors="replace",
                timeout=180,
                shell=False,
            )
            flutter_output = (flutter_proc.stdout or "") + "\n" + (flutter_proc.stderr or "")
            if "Failed to load" in flutter_output or "Compilation failed" in flutter_output:
                raise RuntimeError(
                    f"Flutter test failed to compile/load in {package_rel}: "
                    f"{flutter_output[-2000:]}"
                )
            if flutter_proc.returncode != 0:
                failures.append(f"{package_rel}:flutter_test(exit={flutter_proc.returncode})")

            # 2. Run a real standalone Dart VM probe with dead OS HTTP_PROXY/HTTPS_PROXY
            #    and NO_PROXY removed, with zero HttpOverrides.
            probe_env = dict(os.environ)
            for key in ("NO_PROXY", "no_proxy"):
                probe_env.pop(key, None)
            for key in ("HTTP_PROXY", "HTTPS_PROXY", "http_proxy", "https_proxy"):
                probe_env[key] = "http://127.0.0.1:1"

            package_config = package_dir / ".dart_tool" / "package_config.json"
            if not package_config.is_file():
                raise RuntimeError(f"Missing package_config.json for {package_rel}: {package_config}")

            with tempfile.TemporaryDirectory() as tmp_dir:
                probe_script = Path(tmp_dir) / "loopback_probe.dart"
                probe_script.write_text(_dart_probe_source(package_name), encoding="utf-8")
                probe_proc = subprocess.run(
                    [dart_bin, f"--packages={package_config}", str(probe_script)],
                    cwd=package_dir,
                    env=probe_env,
                    capture_output=True,
                    text=True,
                    encoding="utf-8",
                    errors="replace",
                    timeout=60,
                    shell=False,
                )
            probe_output = (probe_proc.stdout or "") + "\n" + (probe_proc.stderr or "")
            if "Error:" in probe_output and "TRANSPORT_FAILURE:" not in probe_output:
                raise RuntimeError(
                    f"Dart probe failed to compile/run in {package_rel}: {probe_output[-2000:]}"
                )
            if probe_proc.returncode != 0:
                failures.append(f"{package_rel}:os_env_proxy_probe(exit={probe_proc.returncode})")

        self.assertEqual(
            failures,
            [],
            "WI141_LOOPBACK_PROXY_BYPASS_FAILED: loopback requests failed under "
            f"HTTP_PROXY=http://127.0.0.1:1: {', '.join(failures)}",
        )


if __name__ == "__main__":
    unittest.main()
