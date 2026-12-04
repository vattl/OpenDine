# Install v4.3

## Complexity-based UI routing

Follow `WORKFLOW_ROUTER_RULES.md`: MINOR + REFINE uses `UI Gate: MINOR` and `UI_MINOR_VERIFICATION.md` with real visual/functional/profile evidence and preserved backend/permissions/business invariants; no prototype-specific artifacts or prototype approval. STRUCTURAL, REFACTOR, REDESIGN or an explicit prototype request requires the complete HTML approval/lock/fidelity/capability/adaptive track below. Unknown/conflicting classification and mandatory-action removal block/escalate. Explicit prototype CLI flags remain strict. The remaining prototype-specific sections apply only to `UI Gate: REQUIRED`.

1. Copy the package contents into the repository root.
2. Ask the agent to read `.ai/SKILL.md` and `AGENTS.md`.
3. For an existing project, run `/baseline` once to initialize durable project/design/architecture knowledge.
4. Use `/work` for normal engineering requests.

Optional validation:

```bash
python .ai/scripts/validate_v41_package.py
python .ai/scripts/validate_baseline.py
python .ai/scripts/validate_contract_handoff.py
```

The baseline placeholder is intentionally `NOT_INITIALIZED` until a real repository is inspected.

## Optional Hallmark UI layer

Hallmark is included at `skills/hallmark/` and requires Node 18+ for its direction and lint scripts. Run:

```bash
node skills/hallmark/scripts/sloplint.mjs <prototype-or-ui-path> --render --json
```

The render option uses the browser when available; the static floor checks remain usable without browser dependencies. Hallmark's MIT license and upstream attribution are included with the skill. It is a supporting UI quality check and does not bypass the required HTML prototype approval or UI acceptance gates.


## v4.3 UI enforcement check

After installation, required HTML prototype evidence for the complete track can be checked with:

```bash
python .ai/scripts/validate_ui_gate.py --root . --require-ui-prototype
```

The legacy `--require-structural-ui` flag remains a compatibility alias. Both flags intentionally block unless an HTML/HTM prototype, screenshot, explicit `Approval Status: APPROVED`, and UI lock are present.

Before production UI editing and again before UI acceptance, run:

```bash
python .ai/scripts/validate_ui_fidelity.py --root . --ui-dir design/visual-verification/UI001 --phase plan
python .ai/scripts/validate_ui_fidelity.py --root . --ui-dir design/visual-verification/UI001 --phase accept
```

The plan phase blocks unmapped prototype/legacy regions. The accept phase additionally blocks missing screenshots/diffs, retained legacy structure, target-state mismatch, material deltas, or missing final user confirmation.
