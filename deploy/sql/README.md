# Fresh-install baseline contract

`init.sql` is an empty-database-only prerequisite fixture for `FreshInstallBootstrap`, not an upgrade script or a claim that all versioned migrations have already run. It must remain replay-compatible with the complete packaged `db/migration/V*.sql` chain. In particular, V021 owns `t_member_recharge.operator_id`, `drawer_session_id` and their two attribution indexes; the prerequisite fixture must not pre-create those non-idempotent additions. V033 likewise owns refund merchant binding columns/indexes, merchant notification lookup and order-number uniqueness; V037 owns approval binding_version. Both repeated approval CREATE definitions remain free of V037 additions until replay.

The installer prevalidates and snapshots all baseline, catalog, explicit prerequisite and versioned SQL before the first DDL, then applies historical versions in order. A version marker is recorded only after that migration succeeds, with SHA-256 over UTF-8 bytes normalized from CRLF to LF. Historical V files are immutable. Never skip a failed version, swallow duplicate-DDL exceptions or seed fictitious version markers to reconcile a dump. Introduce genuinely new schema capabilities through a higher versioned migration.

The supplied administrator and first closed shop are created after schema replay, followed by payment/KDS/report readiness checks. The CLI reports success only after all checks pass. A failed DDL may leave a partial schema: inspect its evidence and provision a different empty schema; repeat bootstrap always refuses existing tables. Existing installations continue to use their explicit upgrade procedures and are outside this fresh-install contract.

The real local-only regression is `deploy/tests/test_fresh_install_mysql.py`. It requires a runnable JAR and a separately provisioned disposable MySQL8 runtime with private connection metadata in `private-connection.json` (`host`, `port`, `user`, `password`, `datadir`). Set `WI113_MYSQL_RUNTIME` to that private runtime directory; its datadir must be `data` under that directory and the server must bind only to 127.0.0.1 on a non-3306 port. Credentials remain outside tracked files. Run from the repository root:

```
python -m unittest discover -s deploy/tests -p test_fresh_install_mysql.py -v
```

Each run creates unique synthetic schemas, preserves raw stage logs and records migration checksums/JAR hash. It verifies unsafe late-input zero writes, complete installation, administrator/closed-shop/cloud-authority defaults, every historical checksum, repeat schema/data fingerprint stability and no unexpected database creation. This is installation evidence, not a production release or an existing-database upgrade certification.
