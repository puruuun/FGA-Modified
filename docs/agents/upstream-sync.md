# Upstream sync

This repository is a fork of [Fate-Grand-Automata/FGA](https://github.com/Fate-Grand-Automata/FGA)
(default branch `master`). The fork keeps taking upstream updates while developing its own
features, so every sync follows the same rules instead of being decided again each time
(owner decision, 2026-10-24).

## Remote and cadence

- Remote: `git remote add upstream https://github.com/Fate-Grand-Automata/FGA.git` (once), then
  `git fetch upstream`.
- Upstream tags every published build as `v<versionCode>` (for example `v3065`). Check
  `git log --no-merges main..upstream/master` when upstream publishes a new tag, and before
  starting a fork release.

## How to sync

1. Branch `sync/upstream-v<code>` from the latest `origin/main`.
2. `git merge --no-ff upstream/master`. Always merge — never rebase or cherry-pick upstream
   commits — so upstream history and authorship stay intact and the next merge base is exact.
3. Resolve conflicts with the ownership table below. Title the merge commit
   `Merge upstream FGA master (<short sha>) into the fork`; the body lists what was taken and
   what was not, and why.
4. **Built-in Craft Essence curation check**: Never blindly adopt upstream CE additions, renames,
   or restorations of deleted CEs. Inspect
   `git diff main..upstream/master -- app/src/main/assets/Support/ce/ app/src/main/java/io/github/fate_grand_automata/util/SupportNameResources.kt`,
   look up any newly added or modified CEs on Atlas Academy (`collectionNo`, `id`, Korean
   translation, and whether MLB grants a 20% Bond Point bonus), present the candidate list to the
   owner, and only include/exclude/format them (plus regenerate `builtin-ids.json`) per the
   owner's decision.
5. Fork follow-ups (the owner's Korean/Japanese text for new or conflicting upstream strings,
   adaptations of fork code) go in separate commits after the merge commit.
6. Deliver it like any code change: full unit suite, PR, `Main CI`, `--ff-only` merge
   (see `AGENTS.md`). Device QA on BlueStacks covers the upstream behaviour changes that touch
   KR/JP play.
7. Add a row to the sync log below (in the sync PR, or in a documentation-only PR).

## Ownership

| Area | Owner | On conflict |
| --- | --- | --- |
| App code, assets, `scripts/`, `libautomata/`, `prefs/` | Upstream, plus fork features | Merge both; keep fork behaviour, adopt upstream fixes |
| Built-in Craft Essences (`app/src/main/assets/Support/ce/`, `SupportNameResources.ceNameResIds`, `ce_name_*` in `localized.xml`, `builtin-ids.json`) | **Fork (owner-curated)** | Do not automatically add, rename, or restore deleted CEs from upstream; inspect Atlas Academy (`collectionNo`, `id`, KR translation, 20% Bond bonus condition) and ask the owner before applying |
| Gradle wrapper, `gradle/libs.versions.toml`, `build.gradle.kts` | Upstream | Take upstream, keep fork-only additions |
| English strings `values/localized.xml` | Upstream, plus fork strings | Merge both |
| Translations `values-ko`, `values-ja` | **Owner** — the fork does not use POEditor | Take upstream's changes to strings the fork never touched; list every conflicting string (fork text and upstream text) for the owner to choose; the owner decides the ko/ja text of new upstream strings (propose drafts). See `translations.md` |
| Other translations (`values-b+zh+CN`, `values-vi`, …) | Upstream | Take upstream, conflicts included |
| `.github/workflows/` and `.github/workflows/actions.lock` | **Fork** | Keep the fork's set; do not take the lockfile, `ci.yml`, `close-issues.yml` or `upload-translations.yml` |
| `AGENTS.md`, `docs/agents/`, `.claude/`, `.github/instructions/` | **Fork** | Keep the fork's text; take upstream guides only when they apply to the fork (not the lockfile guide) |
| `version.properties`, `README.md`, `README.en.md`, `README.ja.md`, `wiki/`, `docs/design/`, `docs/releases/`, `docs/qa/` | **Fork** | Keep the fork's files (`README.md` is Korean, `README.en.md` is English, and `README.ja.md` is Japanese; keep all three) |
| `renovate.json` | **Fork (deleted)** | Keep it deleted (owner, 2026-10-30). The Renovate app was never installed on the fork, so it opened no PRs; dependencies come in through upstream syncs |
| Removed upstream leftovers: `fastlane/`, `Gemfile`, `Gemfile.lock`, `FUNDING.yml`, `.github/ISSUE_TEMPLATE/`, `.github/workflows/publish-wiki.yml` | **Fork (deleted)** | Keep them deleted (owner, 2026-10-30). The fork does not publish to the Play Store or the GitHub wiki, does not take donations for upstream, and files issues through the planner |
| Removed upstream wiki pages: `wiki/Home.md`, `_Sidebar.md`, `_Footer.md`, `Donations.md`, `Privacy-Policy.md`, `Troubleshooting.md`, `Running-on-Emulators.md`, `Game-Area-detection.md`, `Fine-tune.md`, `Friend-Point-Summon.md`, `Gift-Box.md`, `wiki/scripts/_Sidebar.md`, `Battle.md`, `Lottery.md`, `Support-Image-Maker.md`, `wiki/img/` | **Fork (deleted)** | Keep them deleted (owner, 2026-10-30). `wiki/` holds only the fork's manual; readers who need the original guides use the upstream wiki linked from the README |

Upstream's `.claude/skills/render-template-asset/` (v3073) is not taken (owner, 2026-11-19): the fork
drafts templates from a server's APK with `tools/templates/apk-template-asset/` instead. Keep it
deleted if a sync brings it in.

When upstream changes something the fork has deleted (modify/delete conflict), keep it deleted
unless the table says otherwise.

## Keeping future syncs cheap

- The fork has no Tesseract (issue #811). An upstream change that adds or uses it (the library, tessdata, an OCR service or `detectText`) is not merged as is: port it to the engine or leave it out, and ask the owner.
- Put fork features in new files or packages and keep edits to upstream files to the minimal
  hook.
- Kotlin is formatted by Spotless with ktlint, as upstream configures them (`.editorconfig`, the root `build.gradle.kts`, `gradle/libs.versions.toml`). Run `./gradlew spotlessApply` before committing Kotlin, and do not reformat code by hand otherwise.

## Sync log

| Date | Upstream | Fork PR | Taken | Not taken |
| --- | --- | --- | --- | --- |
| 2026-10-19 | `bf75acf0` (Gradle 9.8.1) | `011240c6` | NA servant enhancement fix, Gradle 9.8.1 | `ci.yml`, `close-issues.yml`, actions lockfile and pin changes |
| 2026-10-24 | `cfb0593c` (v3065) | [#13](https://github.com/puruuun/FGA-Modified/pull/13) (`2a3d8b99`) | Support screen `notFoundRegion` fix (v3063), server auto-detect error instead of NA (v3064), Gradle 9.8.2 (v3065), Renovate config | Actions lockfile and its guide, `upload-translations.yml` |
| 2026-11-07 | `59f73632` (v3070) | [#223](https://github.com/puruuun/FGA-Modified/pull/223) (`bd9d759d`) | Grand Servant gating of the bond CE options (v3068, merged with the fork's one-crop scoring; new `En/bond_ce_effect_np.png` adopted after the reference-frame score table), auto-extract of support images on app update (v3068), zh-CN/zh-TW/vi translations, ko/ja strings the fork never touched, reference images, removal of `Jp/skill_ten.png` and `Jp/support.png` (En fallback), `Kr/rank_up.png` (already identical) | `505833e8` actions lockfile; ko/ja strings the fork owns (14 kept the fork text) |
| 2026-11-17 | `14f7878a` (v3071) | [#465](https://github.com/puruuun/FGA-Modified/pull/465) (`8162a136`) | Grand bond CE effect icon matched at 0.6 (v3071; kept the fork's diagnostic decision shape, constant `CESelection.BOND_EFFECT_SIMILARITY` shared with the reference test and device QA), sub-pixel offset hint in `docs/agents/coordinates.md` | — (no CE asset changes) |
| 2026-11-23 | `3852388b` (v3081 + one docs commit) | [#656](https://github.com/puruuun/FGA-Modified/pull/656) | `DroidCvPattern.resize` INTER_CUBIC when enlarging and `Pattern.findBestMatch` (owner: take, confirm by device QA); AGP 9.5.2 + compileSdk 37.1, Gradle 9.9.2, Kotlin 2.4.21 / KSP 2.3.14, Compose BOM 2026.11.01, core-ktx, lifecycle, serialization, nav3, mockk, ben-manes, with the Compose API adaptations in `FineTuneSetter`, `Preference`, `SpamScreen`, `OnboardingItems`, `DroidCvPattern`; Rank Up template moved to `En` (byte-identical to the old `Jp`/`Kr` copies); CN/TW inventory full; "Command Editor" activity label and `battle_config_cmd_not_set` (owner, 2026-11-24); ko/ja strings the fork never touched (including ja `p_rearrange_cards`); zh-CN/zh-TW/vi (including zh `p_rearrange_cards`); `IMREAD_GRAYSCALE` note in `coordinates.md`; three reference images of the taken fixes (`En/battle-result/battle-result-np-rank-up.png`, `En` and `Tw/friend-summon/friend_summon_inventory_full.png`) | Chain priority and NP type detection `e92c0c53` (ported on the fork's card code in #654; the fork's `Card`, `ServantTracker`, `FaceCardPriority`, card priority UI and `En/support.png` kept); skill auto-leveling `624182be` with its `EnhancementScreen` refactor and `detectText(upscale)` (the fork has its own, design 0008); OpenCV 5.1.0 and removal of the aligned libc++ workaround (#653); built-in CE crops (fork files pixel-identical; three stay deleted); ko/ja strings both sides changed (7, fork text kept); `p_battle_config_use_servant_priority` deletion (the fork uses it); wiki pages, workflows, lockfile, CodeRabbit, Crowdin, Renovate, fastlane, APK skills and the game-data guide |
| 2026-11-30 | `a8c25ea6` (v3086) | [#765](https://github.com/puruuun/FGA-Modified/pull/765) | Servant enhancement retry (`clickEnhanceUntilConfirmed`, ascension 5 / auto fill 3 attempts) merged with the fork's KR `Ok`/`OkKR` patterns; `finalConfirmRegion` and `autoSelectMinEmberLowQPRegion` widened to 170x100 (KR/JP reference frames: dialog scores unchanged, best non-dialog score 0.46; `ceEnhance` QA ranges re-recorded); support refresh polling every 0.5 s within the 10 s bound (the `En` refresh icon scores 0.64-0.68 on KR, so KR waits the bound as before); Gradle 9.9.3; toast seconds without decimals | `SkillLocations.confirmationDialogRegion` and the KR skill-enhancement reference image (the fork deleted skill auto-leveling, #468) — no CE or string changes upstream |
| 2026-12-04 | `52367e59` (v3088) | [#860](https://github.com/puruuun/FGA-Modified/pull/860) | `SupportSelectionGrandChecker.isGrand(bounds)` used by `CESelection` and `PreferredSupportSelection`; `ServantSelection` drops its own grand check; the Grand Servant switch outside the servants block (FGA #2343: Grand Servant works with preferred CEs only, on KR and JP, no server branching); the fork copies of the old rule adapted (support list filter builder and launcher summary, settings screen scope labels, manual pages) | `PreferredSupportScreen` merge text (the fork screen kept, switch moved by hand); the fork keeps its `CESelection` grand diagnostics, `BOND_EFFECT_SIMILARITY`, bond CE gating and `PreferredSupportSelection` flow — no CE, string or asset changes upstream |
| 2026-12-11 | `525e5aee` (v3088 + 7, part 1 of v3092) | [#992](https://github.com/puruuun/FGA-Modified/pull/992) | Spotless 8.12.0 + ktlint 1.8.0 (`.editorconfig`, root `build.gradle.kts`, versions), the fork's Kotlin formatted and every lint fixed by hand; English names of the built-in CEs the fork ships; `.git-blame-ignore-revs` with the fork's formatting commits | `golden_sumo` and `gudaguda_poster_girl` CE names (removed CEs); changes to files the fork deleted; `pr-build.yml` spotlessCheck step; `.claude` hook and settings; upstream `AGENTS.md` lines; `Gemfile.lock`; Shizuku (`1baf9e41b`, part 2) |
| 2026-12-14 | `cbc3fdef` (v3093, part 2 of v3092-v3094) | [#999](https://github.com/puruuun/FGA-Modified/pull/999) | Shizuku support (FGA #2347, `1baf9e41b`): the `use_shizuku` switch (default off), Shizuku gestures, screenshots, recording and server detection; the `ScreenMirror` / `ImageReaderScreenshotService` / `ScreencapScreenshotService` structure with the fork's MediaProjection resize and full-display capture behind `ResizableScreenMirror`; run resources and the start coroutine in `ScriptManager` around the fork's start body; per-run image closing in `scripts`; fixed-bitrate recording; `ShizukuGestures.scroll` for the fork's gesture API (`pinch` returns false); the direct battery optimization request and the shortened description (`cbc3fdef9`); draft ko/ja for the five new Shizuku strings; fork manual page `Shizuku` (KR/EN/JA) from upstream's guide at `0fb6f094b`, its seven images linked from upstream at that commit (`wiki/img/` stays deleted) | Tesseract (`OcrService`, `ocrService()`); `DroidCvPattern` hole helpers; `skillUpgradeState()`; the main screen accessibility block; duplicate Shizuku catalog and Gradle lines; upstream wiki pages and `wiki/img/`; v3094 (`40ea4378a`, `972ff4c34`: Boost Item removal, Shizuku stopped/lost errors) for part 3 |
| 2026-12-14 | `972ff4c3` (v3094, includes the wiki-only `40ea4378`; part 3 PR 1 of v3092-v3094) | sync/upstream-v3094 (PR #1011) | Boost Item removal (FGA #2351: `BoostItem`, the `selected_boost_item` pref, the quest-start step and boost-shifted Continue tap, the locations and the settings row); the Shizuku stopped/lost error split (`shizukuUnavailableReason`, `ShizukuNotRunning` / `ShizukuConnectionLost`); `FgaDialog` remaining-height lists; Fine-tune cards in columns inside the fork's `CappedWidth`; `ListPreference` hint and `preferenceSummaryStyle`; `Tabbed` transparent tab row; `SupportGroup` / `ShuffleCardsGroup` modifier parameter (default keeps the fork padding); unused tab files `MainNavigation`, `ScriptGuide`, `SetupChecklist`, `SettingsGrid` and `Route.Settings` / `Route.Help`; the `ui/more` → `ui/settings` moves of `AdvancedGroup`, `BattleGroup`, `StorageGroup` and `SettingsViewModel` with the fork's content; English, zh-CN, zh-TW and vi strings; upstream ko/ja for new keys. The tab layout is wired in PR 2 (design 0031 D-8) | Upstream `FgaApp` tabs and `MainScreen` home (the fork's first screen stays); `SettingsScreen` (needs `SettingsEntries` groups) and `HelpScreen` (needs the upstream Discord, donation and troubleshooting links the fork removed in `b64a69e5`); settings summaries, hints, sub-option and icons in the moved groups; `BattleConfigListScreen` rewrite and name-only sort; `BattleConfigScreen` two-column layout (the fork has its own); `Tabbed` without the first-page reset (the fork's server tabs need it); the "Settings" label in the server-not-detected error; `link_wiki`, `link_donate`; ko/ja `p_use_shizuku`, `p_use_shizuku_summary`, `p_screenshot_bond_summary` (fork text kept for the owner to choose); ko/ja `shizuku_not_running` (both sides changed it; upstream's wording taken over the fork's #999 draft, listed for the owner to choose); upstream wiki pages, `wiki/img/`, `bug_report.yml` |
