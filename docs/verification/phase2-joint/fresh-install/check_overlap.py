"""Read-only diagnostic for objects created unconditionally twice on an empty install."""
import re
import subprocess
from pathlib import Path

root = Path(__file__).resolve().parents[4]
def tracked(path):
    return subprocess.check_output(["git", "-C", str(root), "show", "HEAD:" + path]).decode("utf-8")

def creates(source):
    return set(re.findall(r"(?im)^CREATE TABLE (?!IF NOT EXISTS)(?:`)?([a-z_0-9]+)", source))

baseline = creates(tracked("deploy/sql/init.sql"))
prefix = "server/src/main/resources/db/migration/"
duplicates = {}
for migration in ("V093__courier_cancellation_recovery.sql", "V095__courier_dispatch_source.sql"):
    overlap = sorted(creates(tracked(prefix + migration)) & baseline)
    if overlap:
        duplicates[migration] = overlap
print(duplicates)
raise SystemExit(bool(duplicates))
