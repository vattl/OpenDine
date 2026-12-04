# Project release archive and local build handoff

This is a reusable workflow tool. All versions and build commands belong to the **target product project**, not AI Development OS. The runner can live in a different repository. It does not deploy, publish, tag, install dependencies or infer an official release.

## First read after an agent handoff

Run one inspect command with explicit absolute paths (quote paths containing spaces):

```text
python "<workflow-root>/.ai/scripts/release_build.py" inspect --root "<target-project-root>" --profile .ai/config/release-profile.json
```

Read the target profile, referenced release evidence and target `docs/releases/builds/*/record.json` before rebuilding. Inspect returns at most five recent build summaries (project/version, UTC start/end, status and record path), without historical logs. EMPTY explicitly means no local history; malformed, missing or unreadable recent records produce ERROR and a nonzero inspection exit. Each inspected record has a 1 MiB read limit. `inspect` and `plan` do not run build commands. A missing profile reports metadata file hints; package.json version/scripts and pyproject.toml presence are discovery hints, never official-release proof. Inspection exits nonzero for missing prerequisites/unconfigured profile while still showing actionable blockers.

## Configure once per product

Copy `<workflow-root>/.ai/templates/RELEASE_PROFILE.json` to `<target-project-root>/.ai/config/release-profile.json`. The template deliberately contains empty project identity/version and `configured=false`.

Set project_id, project_name and project_version from the product's authoritative metadata. Set working_directory relative to target root; prerequisites and artifacts are also target-root-relative. Record every required output file explicitly. Steps contain a descriptive name, argv string array, and timeout_seconds (1–3600). Review commands as executable policy: no shell expansion occurs; use the actual interpreter/executable and separate arguments. Do not put secret values in commands, names, paths or profile fields. required_environment contains variable **names only**; supply values through the process environment. The runner redacts declared values and conventional secret environment values from bounded recorded output, but cannot recognize every arbitrary secret a command prints. Commands must avoid printing secrets.

Example step (adapt to the actual target project, do not copy as a claimed build):

```json
{"name":"build", "argv":["python", "tools/build.py"], "timeout_seconds":300}
```

Leave latest_released_version and release_evidence null until actual official deployment/publication is independently verified. Then record the confirmed product version and a project-relative evidence file based on RELEASE_EVIDENCE.md. Merely finding an evidence file does not validate its claims: inspect labels it EVIDENCE_REQUIRES_REVIEW. Retain historical release evidence; build never changes these fields.

Set configured=true only after commands, prerequisites and outputs are reviewed. Explicit commands may execute arbitrary code, so do not build an untrusted profile. Configure prerequisites and environment before building; the runner does not install or start services.

## Explicit local build

```text
python "<workflow-root>/.ai/scripts/release_build.py" build --root "<target-project-root>" --profile .ai/config/release-profile.json
```

Every started run creates a unique target `docs/releases/builds/<UTC>-<uuid>/record.json` without overwriting history. Records include project/version, profile hash, Git commit/dirty state (null if unavailable), UTC start/end, elapsed seconds, per-step exits, bounded redacted output, and actual output path/hash/size. Retain this folder with the project's normal evidence policy; it may make Git dirty. Failed commands, timeouts, absent outputs or unchanged stale outputs yield FAILED and nonzero exit. Reproducible builds that deliberately preserve timestamp and bytes must produce a fresh output path or update output timestamps; stale files cannot establish this run's success. Output is continuously drained through a pipe while retaining only a bounded initial segment in memory; no unbounded temporary output file is created. Timeouts kill the direct child; commands must manage their own descendants. A descendant retaining the output pipe produces OutputDrainIncomplete and FAILED rather than indefinite waiting or fake success. Review failures before retrying; each retry has a new record.

BUILT means required local build steps and fresh artifacts passed. It never means deployed, official, accepted or RELEASED. Apply the normal release gates and independently record publication evidence for official version history.
