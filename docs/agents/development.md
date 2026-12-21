# Implementation and delivery

These rules apply to anyone implementing changes. Check the approved requirements, expected behaviour, failure cases, relevant topic guides and [risk](verification.md) first.

## Choosing an implementation

- Choose Kotlin, Rust or both for each feature. Weigh the cost of recurring upstream integration against measured performance, accuracy and reliability. Include conversions, copies and cross-language calls. Compare the same inputs under equivalent conditions. Separate estimates from measurements.
- Reuse working interfaces and keep changes to shared upstream code small. Isolate a bottleneck when surrounding control flow changes frequently upstream. Avoid parallel implementations outside planned comparisons. Coordinate new dependencies or architecture with the planner.
- Keep `libautomata` game-agnostic and `scripts` free of Android dependencies. Put game rules in `scripts`, preference storage in `prefs` and Android implementations, Compose, Hilt and services in `app`. Follow [automation](automation-scripts.md) and [native boundaries](rust-native.md).
- Preserve user data and uncertain readings. Bound retries, recheck the screen before another input, release owned resources on cancellation and retain the cause of failures. Include the Korean manual with user-visible changes. Leave stable READMEs for release promotion.

## Comments

Code and tests carry no explanations, doc comments, block comments or Python docstrings. Only the forms below are allowed.

- A single line containing references only, such as `// owner YYYY-MM-DD, #123`, `FGA #N`, a repository path or an HTTPS URL. A marker can trail code.
- A Rust `// SAFETY:` justification immediately before an `unsafe` block.
- Tool directives recognized by [comment_check.py](../../tools/ci/comment_check.py) and version labels after workflow actions pinned to commit SHAs.

Keep upstream comments. Remove other fork comments from touched files. Preserve measurements and owner decisions in the issue, PR or design/QA records and point to the source. Locate its origin with `git log -S` when needed. Review shell, YAML, TOML and other uncovered file types by hand.

## Build and test

In the examples, `python` means a configured Python 3 interpreter. Keep interpreter flags when substituting a local launcher.

Use JDK 21 and the installed Android SDK via `ANDROID_HOME` or `local.properties`. Production bytecode targets Java 11. Tests in `scripts` target 17. On Windows use `.\gradlew.bat`. Run the following complete unit command before every code push, including native-only changes.

```sh
./gradlew :app:testCiUnitTest :prefs:testCiUnitTest :scripts:test :libautomata:test
```

- Before committing Kotlin run `./gradlew spotlessApply` and `./gradlew spotlessCheck`. Inspect the result. A focused test such as `./gradlew :scripts:test --tests '*SupportSelectionTest'` helps diagnose failures. Run `./gradlew :app:lintCi :prefs:lintCi` for Android lint and inspect any findings against the baselines.
- Run additional [native checks](rust-native.md) for Rust and binding work. Exercise the build without native libraries where applicable. Report no-source tasks, cache reuse and skipped cases separately.
- Assert observable outcomes and exact failure modes. Use only responses and exceptions possible for real implementations. Follow the [guard procedure](verification.md#evidence) for each new guard or regression test. Keep the failure and restoration evidence.
- Use the installed Python 3 interpreter for these commands. Run `python tools/ci/comment_check.py diff <base>...HEAD`, `check` and `touched` for the same range. Confirm no disallowed fork comments remain. A PR into `rust` uses `--held origin/main` with `check` for comments already on `main`.

## Delivery

- Fetch the target, create a dedicated worktree and short branch. Rebase onto the latest base before the first push. After publication merge the base into that branch instead. Preserve published authorship. Report unsafe conflicts or rejected pushes.
- Never stash, reset, switch over or stage other work. Stage your own paths only. Inspect `git diff --check`, the full PR diff and `git show --stat HEAD` before pushing.
- Never commit account data, raw captures, `build/` or `target/`. The [repository guard](../../tools/ci/run_repo_guard.sh) checks each commit and the overall diff. Keep models and dumps local. For an approved exception or a file over 5 MiB, check the [guard rules](../../tools/ci/repo_guard.py) and the exact allowed path. Stop if the required approval or entry is missing.
- Only PRs that change documentation alone can omit the local suite. Check the [CI classifier](../../tools/ci/ci_gate.py). `docs/reference-images/` and `LICENSE` count as code. A run targeting `rust` is classified against `main` so documentation on top of migration code can trigger a full build. Update CI filters together if tests begin reading a documentation path.
- Open a PR, check Main CI on each update, fix failures on the same branch and hand back a Korean report with changes, checks, uncovered paths and risks. Implementers stop before merging. Remove only temporary files you created.
