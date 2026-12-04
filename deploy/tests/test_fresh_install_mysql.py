"""Opt-in real MySQL bootstrap contract. Requires a private, isolated WI113 runtime.
Run from repository root: python -m unittest discover -s deploy/tests -p test_fresh_install_mysql.py -v
The runtime is created by the documented local validation setup, never a shared database.
"""
import datetime
import hashlib
import json
import os
from pathlib import Path
import secrets
import shutil
import subprocess
import unittest
import uuid

import pymysql

ROOT = Path.cwd().resolve()
INPUTS = ("deploy/sql/init.sql", "server/docs/db_migration_rbac_v2.sql",
          "server/docs/db_migration_api_permission_full.sql", "server/docs/db_migration_kds_projection_intent.sql",
          "server/docs/db_migration_kds_shared_revision.sql", "server/docs/db_migration_report_job_recovery.sql",
          "server/docs/db_migration_shop_settle_flow.sql")


class FreshInstallMySqlTest(unittest.TestCase):
    def test_complete_fresh_install_chain(self):
        runtime = Path(os.environ.get("WI113_MYSQL_RUNTIME", str(ROOT / ".ai-runtime/wi113/mysql"))).resolve()
        cfg = json.loads((runtime / "private-connection.json").read_text(encoding="utf-8"))
        self.assertEqual("127.0.0.1", cfg["host"])
        self.assertEqual(runtime / "data", Path(cfg["datadir"]))
        self.assertNotEqual(3306, cfg["port"], "must use dedicated independent local MySQL")
        jar = ROOT / "server/target/diancan-0.0.1-SNAPSHOT.jar"
        self.assertTrue(jar.is_file(), "Build a real runnable JAR before this opt-in contract")
        run = runtime / ("run_" + uuid.uuid4().hex)
        run.mkdir()
        conn = pymysql.connect(host=cfg["host"], port=cfg["port"], user=cfg["user"],
                               password=cfg["password"], autocommit=True)
        report = {"observed_utc": datetime.datetime.now(datetime.timezone.utc).isoformat(),
                  "jar_sha256": hashlib.sha256(jar.read_bytes()).hexdigest(), "results": []}
        def query(sql, args=None):
            with conn.cursor() as q:
                q.execute(sql, args)
                return q.fetchall()
        def schemas():
            return {row[0] for row in query("SHOW DATABASES")}
        def tables(schema):
            return [row[0] for row in query("SELECT table_name FROM information_schema.tables WHERE table_schema=%s ORDER BY table_name", (schema,))]
        def fingerprint(schema):
            state = []
            for table in tables(schema):
                state.append((table, query("SHOW CREATE TABLE `" + schema + "`.`" + table + "`"),
                              sorted(str(row) for row in query("SELECT * FROM `" + schema + "`.`" + table + "`"))))
            return hashlib.sha256(repr(state).encode()).hexdigest()
        def bootstrap(schema, repository, label):
            env = dict(os.environ, MIGRATION_JDBC_URL="jdbc:mysql://127.0.0.1:" + str(cfg["port"]) + "/" + schema + "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC",
                       MIGRATION_DB_USER=cfg["user"], MIGRATION_DB_PASSWORD=cfg["password"],
                       BOOTSTRAP_ADMIN_USERNAME="wi113_owner", BOOTSTRAP_ADMIN_PASSWORD=secrets.token_urlsafe(24),
                       BOOTSTRAP_SHOP_NAME="WI113 synthetic shop", BOOTSTRAP_CONFIRM_EMPTY_DATABASE="YES",
                       BOOTSTRAP_REPOSITORY_ROOT=str(repository))
            log = run / (label + ".log")
            with log.open("wb") as output:
                process = subprocess.run(["java", "-Dfile.encoding=UTF-8", "-Dloader.main=com.lanf.database.FreshInstallBootstrap", "-cp", str(jar), "org.springframework.boot.loader.PropertiesLauncher"],
                                         env=env, cwd=ROOT, stdout=output, stderr=subprocess.STDOUT, timeout=900)
            result = {"label": label, "schema": schema, "exit": process.returncode,
                      "table_count": len(tables(schema)), "log_sha256": hashlib.sha256(log.read_bytes()).hexdigest()}
            report["results"].append(result)
            return process.returncode, log.read_text(encoding="utf-8", errors="replace")
        token = uuid.uuid4().hex
        fresh, unsafe, protected = ("wi113_" + part + "_" + token for part in ("fresh", "unsafe", "protected"))
        try:
            for schema in (fresh, unsafe, protected):
                query("CREATE DATABASE `" + schema + "` CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci")
            query("CREATE TABLE `" + protected + "`.sentinel(id INT PRIMARY KEY, amount INT NOT NULL)")
            query("INSERT INTO `" + protected + "`.sentinel VALUES(1,314159)")
            initial_schemas = schemas()
            hostile = run / "unsafe-repository"
            for name in INPUTS:
                destination = hostile / name
                destination.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(ROOT / name, destination)
            with (hostile / INPUTS[-1]).open("a", encoding="utf-8") as out:
                out.write("\nUSE `" + protected + "`; INSERT INTO sentinel VALUES(2,0);\n")
            code, _ = bootstrap(unsafe, hostile, "late-unsafe-input")
            self.assertNotEqual(0, code)
            self.assertEqual([], tables(unsafe), "Unsafe late prerequisite must fail before first DDL")
            self.assertEqual(((1, 314159),), query("SELECT * FROM `" + protected + "`.sentinel"))
            code, log = bootstrap(fresh, ROOT, "complete-install")
            self.assertEqual(0, code, "WI113_FULL_CHAIN: real complete bootstrap must succeed; stages:\n" + log)
            self.assertIn("Fresh installation complete.", log)
            self.assertIn("Stage: verify payment and KDS readiness", log)
            self.assertEqual((("wi113_owner", "ACTIVE"),), query("SELECT userName,account_status FROM `" + fresh + "`.t_admin"))
            password_hash = query("SELECT password FROM `" + fresh + "`.t_admin")[0][0]
            self.assertTrue(password_hash.startswith("$2"), "Administrator must use BCrypt")
            self.assertEqual((("FIRST", 0),), query("SELECT code,ordering_open FROM `" + fresh + "`.t_shop"))
            self.assertEqual((("cloud", 2),), query("SELECT authority_mode,protocol_version FROM `" + fresh + "`.t_kds_shop_authority"))
            migrations = sorted((ROOT / "server/src/main/resources/db/migration").glob("V*.sql"))
            expected = {p.name.split("__")[0]: hashlib.sha256(p.read_bytes().replace(b"\r\n", b"\n")).hexdigest() for p in migrations}
            actual = dict(query("SELECT version,checksum FROM `" + fresh + "`.t_app_schema_version"))
            self.assertEqual(expected, actual, "Every historical migration must be executed and checksummed")
            report["migration_checksums"] = actual
            before = fingerprint(fresh)
            code, _ = bootstrap(fresh, ROOT, "repeat-refused")
            self.assertNotEqual(0, code)
            self.assertEqual(before, fingerprint(fresh), "Repeat bootstrap must not mutate schema/data")
            self.assertEqual(initial_schemas, schemas(), "Installer must not create another database")
            self.assertEqual(((1, 314159),), query("SELECT * FROM `" + protected + "`.sentinel"))
            report["status"] = "PASS"
        finally:
            (run / "observed.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
            print("Real MySQL evidence: " + str(run))
            conn.close()


if __name__ == "__main__":
    unittest.main(verbosity=2)
