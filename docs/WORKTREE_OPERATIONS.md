# Native Git worktree operations

The workstream manager uses native Git. Worktrunk inspired the inventory and exact lookup ergonomics; no Worktrunk installation or copied implementation is required.

## Inspect and locate

```text
python .ai/scripts/workstream.py inventory
python .ai/scripts/workstream.py lookup --branch codex/example
python .ai/scripts/workstream.py lookup --path "C:\work\example"
```

Existing human `status` and registered-workstream `list` commands remain available. Inventory includes every live Git worktree regardless of registration. It uses NUL-delimited porcelain metadata and binary subprocess capture with explicit UTF-8 decoding, preserving legal CR/CRLF path characters without text-mode newline translation. No shell hooks, services, port allocation, shared caches, summaries, rebase, squash or branch switching occur during inspection.

Inventory schema is `ai-development-os.worktree-inventory/v1`, with `worktrees` and `errors`. Each record contains `path`, nullable short `branch`, `head`, `current`, `detached`, `bare`, `locked`, `lock_reason`, `prunable`, `prune_reason`, nullable `dirty`, nullable `upstream`, `upstream_status`, nullable integer `ahead`/`behind`, `errors`, and `readiness: NOT_ASSESSED`. Ahead/behind are measured against the configured local upstream reference, without fetching. No upstream yields NO_UPSTREAM and null counts; detached yields DETACHED; bare repositories yield NOT_APPLICABLE. Failed status/divergence remains UNKNOWN/null with a diagnostic. A bare repository has no working tree, so dirty is null.

Lookup schema is `ai-development-os.worktree-lookup/v1`, containing `status`, nullable `worktree`, and `errors`. Status is FOUND, NOT_FOUND, AMBIGUOUS or ERROR. Exact branches accept short or refs/heads names. Paths are lexical absolute paths normalized using platform case conventions, relative to the invoking process when relative input is used. Symlink aliases are not resolved. Path comparison itself does not inspect or create a target path. It reads inventory through Git and fails closed if any inventory inspection fails. Missing/prunable directories remain visible with inspection errors, never falsely CLEAN. Duplicate exact branch/path matches are AMBIGUOUS.

Exit zero means a complete inventory or one FOUND lookup. Exit 2 means inspection, missing or ambiguous failure; argument-parser errors also return 2. Repository discovery failure retains the existing exit 1 behavior. JSON escapes Unicode for terminal-encoding portability. Read-only inventory and status Git queries have a 30-second per-query limit; a timed-out query returns an explicit diagnostic, and inventory/lookup fails closed. Mutating Git operations do not inherit this limit. Commands are read-only with optional Git locks disabled; status also disables fsmonitor hooks. Worktrees may change during the sequential read, so this is an observation, not an atomic reservation or lock. A later mutating action must revalidate.

## CREATED and READY

`ensure` can create a branch/worktree and its state: this is CREATED. It does not run arbitrary setup hooks or claim READY. The existing repository-owned command profile drives `worktree_preflight.py`, and `validate_worktree_readiness.py` verifies live mapping, submodule guard, setup and clean passing baseline. Run the ordinary `/work` readiness gate before production edits. A clean Git record or old state file cannot substitute for these gates. Inventory deliberately does not promote readiness.

## Lifecycle and cleanup

Use the existing `/workstream` ensure/close/cleanup lifecycle. Creation preserves unrelated dirty work. Cleanup remains explicit and restricted to recorded managed paths, MERGED/ABANDONED status and a clean worktree; Git refuses locked worktree removal. Do not use inventory as cleanup authorization. Branches are preserved and no force removal is added. Existing cleanup limitations are unchanged; this change does not add an automatic merge or retention policy.
