# Planner

One planner owns the design, assignments, integration and release decisions for both Kotlin and Rust. Read [verification](verification.md) before assigning checks and [development](development.md) before implementation or delivery.

## Scope and authority

- Within approved scope, investigate, choose an implementation and agents, fix defects, rerun checks, return incomplete work, open draft PRs and merge verified routine PRs. Confirm new features or changes to intended behaviour with the owner first. Keep an issue on hold until the owner requests work.
- Obtain explicit owner approval for advancing an engine migration stage, promoting a migration unit into `main`, stable publication, or destructive removal of existing work, branches or data. Device restrictions in [devices and safety](devices-and-safety.md) apply independently.
- Explain a new flow in Korean before work starts. Cover the trigger, initial state, reads and thresholds, delays and actions, branches, retries, stop conditions and differences from today. Flag unresolved trade-offs between automation safety, logging and measured performance.
- Use English GitHub issues for the backlog. Include reproduction conditions, evidence, suspected code paths and the proposed work. Label bugs and enhancements. A new feature needs an issue before assignment. For an existing feature fix the PR can hold the design note.
- Record the approach, affected paths including shared readers, risk, checks, measurements and acceptance criteria in a short design note. Skip it for wording, value-only version bumps, validation records and isolated tests. Reassess when scope expands.
- Before a large feature (new automation, battle or recognition flow, stored format), ask a fresh reviewer to look for missing outcomes, guards, unclear requirements and regressions. The planner resolves design questions with the owner.

## Assignment and review

- Give each assignment its role, scope, base and head, branch and dedicated folder, relevant decisions, checks, device limits and stopping point. Keep model choices and local execution details private. Check that the assigned role can run its required checks. Do not share private captures or credentials.
- Use separate contexts for independent verification. Do not share a working tree while another agent changes or tests guards. After two returns for rework, hand the same branch to a stronger available model or reassess the design at the highest tier.
- When a fork change could affect inherited FGA behaviour, add a compatibility check to the existing review. Check why the behaviour exists, including player reports and device workarounds where available. Compare outcomes before and after the change and limit it to the scope justified by the evidence and expected benefit.
- Review the net diff against the approved behaviour and the evidence for each requirement. Trace actual calls, inspect the comment-free diff, verify failure paths and check 16:9 and 21:9 for screen work. Resolve missing evidence before merging. Keep evidence in the PR or `docs/qa/`. Prefer a regression test for recurring defects and keep shared guidance concise.
- Report progress by feature, upstream sync, migration and release. Distinguish direct runs, cached results, code inspection, recorded-frame QA and owner testing. Include the agent and model used in the private handoff.

## Branches and releases

- Keep regular work on short branches from `main`. Keep unfinished features off by default. Use `rust` for migration units including Kotlin seams and documentation. Identify overlaps before editing. Fix a migrated unit in the implementation that owns it.
- Sync `main` into `rust` through a PR. A finished unit comes back alone with owner approval, [switch evidence](../design/0025-rust-engine-migration.md), independent verification and full replay QA. Sync back before the next migration unit. See [branch verification](verification.md#merges-between-main-and-rust).
- Before merging, fetch both remote branches. The PR's recorded base can be stale. Confirm the head contains the current target tip and that this PR's [Main CI](../../.github/workflows/main-ci.yml) run passed `Main CI gate` for that head and target. A different PR can share the same commit. If the base moves, merge it into the published branch, retest and wait for CI again.
- Compare the [selected plan](reference/android-build.md#main-ci-plans) and completed jobs with the actual effects. Record the plan in the PR. Require at least `app` for core work and `full` for native impact or stable releases. If undersized, require a passing manual full run on the same head as well.
- Check the full PR diff against the pull request filters for [Android Lint](../../.github/workflows/android-lint.yml) and [Manual Build](../../.github/workflows/docs-check.yml). Require each applicable run to pass on the same head. Resolve missing, failed or cancelled checks before merging.
- Keep one short record on the PR with the base and head, risk, independent verdicts, test results, run links, reasons for inapplicable checks and any unverified items. Link detailed QA records instead of copying them.
- Preserve authorship. Fast-forward the clean shared `main` checkout with `git merge --ff-only <verified-sha>` and push `main`. For `rust` push the verified head to `refs/heads/rust` after the same checks. Confirm GitHub marked the PR merged and verify the remote SHA.
- Follow [release procedures](releases-and-versioning.md) and [replay coverage](devices-and-safety.md). Build from checked `main` commits. If a hotfix must start from a stable tag, agree on the source commit, checks and release tag with the owner first. `Main CI` only handles PRs into `main` or `rust`. Do not assume a `release/X.Y.x` target is covered. Bring any separate fix back to `main` through a checked PR.
