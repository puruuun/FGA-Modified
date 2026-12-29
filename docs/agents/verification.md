# Verification

The planner classifies the actual effects before implementation and revisits the decision when scope changes. Each level includes planner review. Apply the highest relevant level to the affected paths. Check the [Main CI plan](reference/android-build.md#main-ci-plans) separately. CI cannot replace independent execution or required device QA.

| Level | Independent verifiers | Examples |
| --- | --- | --- |
| Ordinary | 0 | Layout or wording without behaviour changes, translations, documentation, isolated test additions, version values alone, independent changes from an official upstream release |
| Risky | 1 | Features and settings, gameplay automation, readers, coordinates, templates, taps and guards, ordinary capture and logging, file I/O, services and permissions, build or version logic, routine Rust work and optimization, overlapping upstream behaviour |
| Highest | 2 | Incompatible saved data, migrations or potential stored-data loss, core traffic collection and proxy changes, security, certificates, signing, automatic installation, FFI contracts, engine lifecycle changes and promoting a migration unit into `main` |

- Classify game automation the same way in either language. Gameplay guards, including those for resource use, are risky and require one independent verifier. A separate storage migration or engine transition retains its own checks.
- For an [upstream release](upstream-sync.md), inspect behaviour, ownership, existing fork fixes, shared resources, KR and official JP even if Git merged cleanly. A shared filename alone does not imply overlap. Verify manual logic merges, duplicate corrections and plausible regressions on the affected paths. Apply highest risk to qualifying fork adaptations. Tests, CI and required replay QA still apply.
- Verifiers use fresh contexts independent of the implementer. Two verifiers use different models, at least one different from the implementer. Both must pass. Select by capability and risk across Kotlin and Rust. No particular provider is mandatory.
- Read-only advice can inform review. Assign required execution to someone who can perform it. Never count unrun tests, advice or the implementer's report as independent execution. Withhold a pass if required evidence is missing. Tell the planner what remains unverified.

## Evidence

1. Work at the assigned commit in isolation. Compare each requirement and approved decision with the code. Check the scope of a decided value and its implementation. For image matching, confirm the weakest correct score and strongest false match on separate validation frames. Look for missing exits, wrong inputs, unintended effects and off-by-one boundaries.
2. Read `python tools/ci/comment_check.py diff <base>...HEAD` and `python tools/ci/comment_check.py show <path>`. Trace the actual calls. Check the [comment allow-list](development.md#comments) separately. Explanations, test names and prior reports cannot establish behaviour.
3. Each verifier runs focused counterexamples against the changed paths. Divide failure modes between verifiers. Review the implementer's results, screenshot output and test doubles. Repeat broader checks only for gaps or suspect results. Never operate the game.
4. For each new guard or regression test the implementer temporarily disables the protected behaviour, observes the intended failure, restores it immediately, confirms a pass and checks the worktree. Record the test and failure. Verifiers repeat this for critical or doubtful protections. Unrelated failures do not count.
5. For changes affecting screen or background memory, hide and reopen the screen. Verify that display-only work stops and its data is released while automation and log collection continue, then confirm the screen reloads current data. For capture and logs, report retained data, per-screen or per-response allocation, maximum growth, cleanup and peak memory even when they pass.
6. Return a Korean verdict with one row per requirement. Separate reproduced defects, remaining risks, skipped work and missing evidence. Restore temporary edits. Do not change the product, push or merge.

| Requirement | Implementation path | Test and failure → recovery | Direct run, inspection or unconfirmed | Verdict and reason |
| --- | --- | --- | --- | --- |

The planner checks findings in the code, resolves unconfirmed or untested requirements, records the evidence in the PR or validation record, and decides whether to return the change or merge.

## Merges between main and rust

- **`main` into `rust`** requires one verifier even without conflicts. Verify a single merge of the latest base into the migration branch. Compare against `git merge-tree` or a separate clean merge. Account for each manual resolution. Check shared paths and confirm the net difference from `main` is solely migration work. Verify CI covers the merge and outstanding native changes. Target unresolved cross-branch risks with focused tests or [assigned replay](devices-and-safety.md#recorded-frame-replay-scope).
- **`rust` into `main`** requires two verifiers, full device replay QA and owner approval. Account for every file in the unit. Check [design 0025](../design/0025-rust-engine-migration.md) against recorded accuracy, Kotlin comparison, memory and zero native crashes in `docs/qa/`. Compare affected replays with Kotlin selected and native disabled where supported. Preserve the Kotlin path until its documented removal stage.
