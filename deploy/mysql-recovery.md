# Isolated MySQL database recovery

`python deploy/mysql_recovery.py --help` exposes a standard-library Python 3 CLI using installed **official MySQL 8.x** `mysql` and `mysqldump`. It supports local, administrator-owned, isolated database recovery. It does not connect application APIs or create/drop databases. An administrator must create a distinct empty target first.

## Before use

Stop all DDL and DML writers for the entire backup and restore interval. `--maintenance-confirmation NO_CONCURRENT_DDL_OR_DML` is an operator assertion: this tool cannot prove external writers stopped. `--single-transaction` protects the dump snapshot for InnoDB; independent inventories before/after additionally detect observed changes, but do not replace maintenance. Only InnoDB base tables are supported; views/events and non-InnoDB tables fail closed. Routines/triggers are dumped and independently compared. At least one populated recognized migration history (`t_app_schema_version`, `schema_version`, or `flyway_schema_history`) with recorded version/checksum is required; its actual rows are included in the manifest. Missing migration lineage fails closed. This inherited guard is an explicit supported-source restriction, not a general MySQL requirement and not an assertion that every OpenDine installation has one of these tables. A source using another migration mechanism requires a separately reviewed extension; no generic-database coverage is claimed. SQL identifiers must use ASCII letters followed by letters/digits/underscore (maximum 64 characters). Data must be representable in MySQL XML output; unsupported binary/XML data fails rather than claiming verification.

Use `127.0.0.1`, an explicit unprivileged port, and the exact expected `@@datadir`; mismatches abort. No remote/production override exists. This is still not a proof that a human-selected local datadir is nonproduction: use a separately owned isolated instance and verify its provenance. Do not use application production credentials. The account needs catalog read/dump privileges, routine/trigger visibility and target DDL/DML rights. Administrative instance initialization is deliberately outside this CLI.

The password is read with a hidden terminal prompt, written only after a temporary directory is restricted to the current account, supplied via the official client's **first** `--defaults-file` option and removed in `finally` after the operation. Credentials never appear in command arguments or JSON output. `MYSQL_PWD` is removed and the implicit login-file path is redirected to a nonexistent file within the private temporary directory. Existing option/login files are not inspected or printed. Abrupt OS/process termination can leave a private temporary directory; operators must inspect their own abandoned temp directories, without printing contents. The tool never deletes failed target databases or retained dumps.

## Backup

```powershell
python deploy/mysql_recovery.py backup --bin-dir 'C:/Program Files/MySQL/MySQL Server 8.0/bin' --port <owned-port> --datadir '<owned-datadir>' --database recovery_source --user recovery_operator --artifact '<new-output-directory>' --maintenance-confirmation NO_CONCURRENT_DDL_OR_DML
```

Success JSON includes `manifest_sha256`, dump size and measured duration. Store that manifest digest in a **separate trusted location**, outside the writable artifact directory. The manifest binds source endpoint/catalog/datadir, complete table DDL and sorted row-content hashes, migration/version tables (like every other table), routine/trigger definitions, dump digest/size, tool version and UTC start/completion/duration. Dumps contain confidential business data and must be encrypted/access-controlled by the operator; this CLI does not implement encryption or retention. Only a completed, nonempty official-client dump with a completion marker can verify. A failed directory is evidence, not a usable backup. The tool validates the persisted dump before publishing `manifest.json` through a same-directory atomic rename. A rejected or interrupted backup has no consumable COMPLETE manifest. Failures retain `dump.sql` when obtained and a non-secret `failure.json` with stage/time when diagnostic storage is available. A crash may retain a `.pending` manifest; it is never a usable completion manifest. Existing artifact directories are refused unchanged, including failed directories; choose a new directory for each attempt. File contents are flushed before rename; this is not a certification against storage hardware or whole-system power loss.

## Restore

```powershell
python deploy/mysql_recovery.py restore --bin-dir 'C:/Program Files/MySQL/MySQL Server 8.0/bin' --port <owned-port> --datadir '<owned-datadir>' --database recovery_target --source-database recovery_source --user recovery_operator --artifact '<backup-directory>' --manifest-sha256 '<independently-trusted-digest>' --confirm 'RESTORE recovery_target' --maintenance-confirmation NO_CONCURRENT_DDL_OR_DML
```

Never derive the supplied digest anew from an untrusted downloaded manifest. An attacker able to change dump and manifest must not control this separately trusted digest. Only trusted tool-generated official-client SQL is supported, never arbitrary SQL from another party. The tool checks the digest before any database write; `CREATE DATABASE`, `DROP DATABASE`, and `USE` statements are forbidden. The separate target name must differ from the backed-up source name even across servers. All target tables/routines/triggers must be absent. Existing target data is never dropped or overwritten. A second restore refuses. After import the independently queried schema/data/routine/trigger inventory must match exactly before `SUCCESS`.

On any failure, the exit status is nonzero and JSON says `FAILED`. MySQL DDL is not transactional: partial target tables/data may remain. Preserve the target and artifacts, investigate under a separate approved procedure, and choose a new empty target for another attempt. There is no automatic rollback or destructive cleanup. Client errors are intentionally summarized without echoing SQL/data/password-bearing stderr. Query output must be an XML resultset with named fields. For the closed set of internal side-effect-free inventory queries only, one invalid-output response may be retried once; the second result must independently pass the full XML contract. Nonzero client failures are not retried, and arbitrary SQL, generic SELECT/functions/file output or multi-statements are never eligible. No missing output is converted to an empty result. This bounded reliability enhancement does not explain the underlying observed client anomaly; empty resultsets remain valid, while malformed or unrelated XML is a failure. NULL, empty string and decimal text remain distinct. An earlier WI119 partial-inventory XML anomaly lacks original SQL/stdout and has unknown root cause; the independent malformed-root guard does not claim to reproduce or explain it.

## Proven and pending scope

Restore verification preserves the pinned raw schema and all row digests. MySQL may
reprint a CHAR/VARCHAR column's implicit character set explicitly after import.
Only that redundant column declaration is normalized for comparison, after the
target server confirms that the named collation belongs to that exact character
set. Types, lengths, defaults, nullability, keys, table options, collation names
and quoted literals/comments remain strict. Unknown charset/collation pairs and
all other schema differences still refuse completion and retain the target.

WI119 remains PARTIAL/NOT_ACCEPTED; its later successful experiment does not repair its rejected original TDD evidence. WI120's successor `docs/work-items/WI-120/run_synthetic_mysql.py` owns a new randomly selected loopback port and datadir, verifies that identity, creates synthetic Chinese financial/member/stock facts and independently compares known conservation totals, schema/data and retry-key/foreign-key/check constraints. Its JSON observations report synthetic bytes/time, not a production RPO/RTO promise. It shuts down only its own server and retains datadir/failure evidence.

Database backup alone does **not** restore public/private files, merchant payment private keys, external encryption keys, environment/configuration, JAR/container artifacts or external provider state. Those remain separate required and unverified recovery coverage. Production recovery objectives, encrypted/offsite retention, scheduled backup operations, operator drills, failover and full phase-3 commercial readiness remain pending.


## Offline historical identity review (review only)

This separate command never connects to MySQL or a network and does not prompt for credentials:

```powershell
python -B deploy/mysql_recovery.py review-legacy --input C:/private/export.json --output C:/private/new-review.json
```

Use an operator-owned local directory. Report paths must be new. Inputs and ancestors must be ordinary absolute local paths, with no symlinks/junctions, hardlinked inputs, network shares, Windows drive aliases, device names or alternate streams. Publication requires same-filesystem hardlink support and creates a complete new report atomically without replacing a competing file. Concurrent hostile replacement of directory ancestors is outside the trusted local-directory boundary. No automatic export, SQL execution or whole-database scan is provided. Export files may contain sensitive identity evidence: retain both files only in authorized local tooling storage.

Export version1 example (synthetic; all table arrays required except personal):

```json
{
  "format": "opendine.legacy-identity-export",
  "version": 1,
  "users": [{"id": 1, "openid": "CaseSensitiveReference", "phone": null, "merged_into_user_id": null}],
  "merges": [{"id": 2, "primary_user_id": 1, "secondary_user_id": 3, "primary_openid": "CaseSensitiveReference", "secondary_openid": "HistoricalReference"}],
  "recharges": [{"id": 4, "user_id": 1, "openid": "HistoricalReference"}],
  "personal": [{"id": 5, "user_id": 1, "openid": "HistoricalReference"}]
}
```

Allowlisted columns mirror t_user, t_member_merge_log and t_member_recharge; personal is optional operator-supplied provenance only, never proof. Do not include balances, amounts, names, birthdays, credentials, tokens or other fields: unknown columns/duplicate keys/unsupported versions are rejected. IDs must be positive integers <=2147483647, unique per table. Reference, phone and pointer columns are nullable. Limits:4MiB input,10000 total rows,4096 UTF8 bytes per string,16 JSON nesting levels,8 chain hops and100000 aggregate current candidate associations; excessive exports refuse rather than truncate.

The deterministic report binds exact input SHA256, contains only internal row IDs/reasons/reference hashes and always says PROVIDED_ROWS_ONLY / REVIEW_ONLY. Identity reference case/bytes remain exact. Invalid blank/edge-whitespace/Unicode-Cc-control/over128-byte references require review. One current account association is CURRENT_REFERENCE_ONLY (no historical proof); duplicate current associations are AMBIGUOUS; merge/recharge/personal-only keys are AUDIT_ONLY. Missing/cyclic/deep pointers require review. Phone normalization mirrors Java UTF16 length, trim and ASCII whitespace semantics and groups unverified candidates across different accounts, never grants assets or authorizes a merge; same-row provenance alone is no collision. Raw identity references and phone values are omitted.

Exit0 publishes review-only output; exit1 is a generic refusal; invalid arguments exit2 without echoing supplied values. This report cannot establish historical ownership, select an original owner, repair chains, authorize recovery or prove complete production coverage. A partial export can omit decisive evidence. Use reason codes to investigate under an independently authorized process; do not automatically merge or move assets. Existing backup/restore and encrypted bundle modes retain their existing contracts. WI131 identity/client/UI and full phase-one qualification remain incomplete.
