# FGA-Modified

FGA is an Android screen reader and farming assistant for Fate/Grand Order. It reads captures, matches images and OCR results, and requests accessibility gestures. It never modifies the game process.

## At the start of a task

Read the relevant guides before working. Use the same rules in every worktree.

- One [planner](docs/agents/agent-team.md) coordinates both languages, approves assignments and checks, reviews PRs and handles merges and releases.
- [Implementers](docs/agents/development.md) implement, test, open a PR and hand it back. This guide also applies to a planner writing code.
- [Verifiers](docs/agents/verification.md) check independently and report without changing the product, pushing or merging. Classify work by its effects before implementation. Ordinary work needs planner review, risky work one independent verifier and highest-risk work two on different models.

## Shared rules

- Work within the approved scope. Design, specify and test new behaviour for KR and official JP (`GameServer.Jp.Original`). Keep existing upstream support for other servers.
- Never operate the game. Only the planner can assign device work. Read [device safety](docs/agents/devices-and-safety.md) before any adb command, APK install or live screen inspection.
- Work on a short branch in a dedicated worktree. Leave the shared checkout on `main`. Preserve other work, commits and the configured `puruuun` identity. Never force-push, rewrite published history, bypass checks or discard someone else's files.
- Every change, including documentation, needs a PR against the latest target. Use `main` for regular development and `rust` for migration work, including related Kotlin preparation and documentation. Choose the implementation language per feature.
- Run builds and tests in the foreground. Run the full [unit suite](docs/agents/development.md#build-and-test) before pushing code. Check the [Main CI plan](docs/agents/reference/android-build.md#main-ci-plans) after each push. Require full CI for core changes and stable releases. Merge only the exact passing commit containing the latest base.
- Judge behaviour from code and observed results. Keep tests realistic. Disable each new guard temporarily, prove its regression test fails for the intended reason, restore it and confirm a pass. A comment cannot justify a pass.
- No explanatory comments in code or tests. Follow the [allow-list](docs/agents/development.md#comments) for source markers, Rust safety notes, tool directives and pinned workflow versions. Preserve upstream comments.
- Keep captures, measurements, models and diagnostic files local under `build/`. Commit only reviewed app assets and anonymized regression images referenced by a QA case. Never commit account data or secrets.
- Report blocked work, precise errors and missing evidence. Respect permissions and device stops. Do not install missing tools, change access rules or weaken a check to get a pass.
- Use Korean for owner communication and verification records. Use English for GitHub issues, PR titles and descriptions. Link a resolved issue with `Closes #N`.

## Topic guides

| When working on | Read |
| --- | --- |
| Scripts, automation, Hilt wiring or the runner | [Automation](docs/agents/automation-scripts.md) |
| Coordinates, gestures, recognition scores, screen regions or templates | [Coordinates and matching](docs/agents/coordinates.md) |
| Server selection or anything in `app/src/main/assets/` | [Servers and assets](docs/agents/servers-and-assets.md) |
| Resource strings, localized names or upstream translations | [Translations](docs/agents/translations.md) |
| Catalog, wrapper or Gradle build files | [Dependencies](docs/agents/dependencies.md) |
| `native/`, bindings, engine builds or CI | [Rust and Android](docs/agents/rust-native.md) |
| User-visible changes, README files, wiki, MkDocs or docs tools | [Manual and site](docs/agents/docs-site.md) |
| An upstream update | [Upstream sync](docs/agents/upstream-sync.md) |
| Version properties, release notes or beta and stable builds | [Releases](docs/agents/releases-and-versioning.md) |

For nested guides and editor integration see the [guide index](docs/agents/README.md).
