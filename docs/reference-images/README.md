# Reference images

Device-screen fixtures for the on-device reader QA. The authoritative check is `tools/device-qa/run.py`, which reads the case files under `cases/`.

## Case files

- `weeklyRoute`의 `view: "vault"` 14건: #44 소유자 캡처 `build/orchestration/inputs/weekly-vault/1.webp`…`14.webp`를 `{Jp,Kr}/weekly-vault/`에 720p 게임 영역·무손실 WebP로 보관합니다. JP 2는 홈, 3/4/5는 게이트, 6/7/8은 요일 목록이고 KR 9는 홈, 1/10/14는 게이트, 11/12/13은 요일 목록입니다. 배너·헤더의 부재/교차 판정, JP 8·KR 11의 노란 초급 수락과 탭 위치, 빨강/초록/다른 난이도 거부를 확인합니다. 템플릿 재추출: `tools/device-qa/cut_weekly_vault_templates.py`; 공용 `En/weekly_daily_quest.png`는 JP 8의 문자만 잘라 양 서버에 사용합니다.
- `weeklyRoute`의 #836 케이스 7건: `Kr/weekly-route/mumu-map-back-topleft.png`(MuMu 21:9 지도 화면의 왼쪽 위 단추 영역 190x70, 돌아가기; `screen` 케이스의 `Unknown`. 앵커 읽기 영역을 덮지 못해 `panelClosed` 케이스에는 못 씀. MuMu 전체 프레임은 레벨·AP·성정석이 보이고 앵커 영역과 겹쳐 가릴 수 없어 커밋하지 않음), `tablet-93000703-name.png`와 `tablet-93000703-ribbon.png`(태블릿 엔진이 읽은 퀘스트 이름과 스팟 리본의 잉크 자르기, `engineText` 보기). `panelClosed` 보기는 기존 KR 화면 24·26·29·30을 씀. 모두 이름이나 단추뿐이고 계정 정보 없음. 출처와 해시는 `Kr/weekly-route/sources.json`. 편집 하한을 0.80으로 내린 PR의 `weeklyRoute` 케이스 1건: `mumu-93020309-name.png`(MuMu KR 엔진이 `전전긍금`으로 읽은 이름 크롭 69x22, `engineText` 보기, 기대 `전전긍긍`). 보기가 크롭 전체를 읽으므로 읽는 영역이 픽스처 안에 있음.
- `cases/supportTag.json`: #1058 upstream (Fate-Grand-Automata/FGA#2087) buffed command-card screenshots under `En/battle/` (1584x720, SUPPORT tag on cards A and D only) and `Jp/battle/` (all five cards tagged, maximum buffs). The suite reads the SUPPORT tag score with the product's `supportCheckRegion` and `En/support.png`. No game input.
- `cases/hakunoShuffle.json`: #45 KR NP-shortage Close popup on the owner's 2560×1080 wide and 1920×1080 frames, normalized to 720p game areas as lossless WebP under `Kr/hakuno-shuffle/`. Sources: `build/orchestration/inputs/hakuno-np-close-kr-{2560x1080,1920x1080}.png`. The suite uses the product's named Close region and existing `Kr/close.png`; `Kr/battle/battle-screen.png` is the absence control. No game input.
- `cases/commandCode.json`: #919 command code reward and detail screens from the owner's JP and KR 2560x1080 captures (2026-12-07), game area scaled to 720p, lossless WebP under `{Jp,Kr}/command-code/` (3 frames: JP reward, JP detail, KR detail; no account data). Each case checks three detectors: the `CommandCodeReward` screen check, `isBond10RewardScreen` and `isCeDetailsScreen`. The reward frame expects the first true and the other two false; both detail frames expect only `ceDetails` true. The KR reward screen is not captured. No game input.
- `cases/ceEnhance.json`: #42 owner JP/KR CE enhancement screens, 16:9 and wide, under `{Jp,Kr}/ce-enhance/` (32 lossless 720p WebP frames). Sources are `build/orchestration/inputs/ce-enhance/{jp,kr}/`; cases retain each original filename. The game-area borders are removed using the `extract-template-asset` rules. Two existing KR servant frames guard against false CE detection. Every case checks the execute/reselect, recommended states, moved auto-set toggle, Close and confirm regions. KR 16:9 has no unobscured execute-dialog capture; its no-match popup is an absence case.

| File | Suite | Labels from | Cases |
|---|---|---|---|
| `cases/support.json` | support | `Jp/support-scores/manifest.json` (101), `Kr/support-scores/manifest.json` (26), `Kr/support-np-20261017/manifest.json` (38), `support-np-*.png` extras (3), full screens (26), `Jp/wide-2340/` 0013 (3), `support-score-holdout` (27), `Jp/support-scores-live` (24), #23 Grand CE (1), #495 tablet NP crops (3) | 252 |
| `cases/supportLayout.json` | supportLayout | #757 support screen tab bar (10 tabs or 11 with the Recommended tab): 1 JP tablet 11-tab frame `Jp/support/support-11-tab-recommended-tablet-empty.webp` (empty follower list, no account data; 16:9 game area of the owner's 3040x1904 capture, scaled to 720p, lossless WebP), 4 existing 10-tab full frames (JP 16:9, JP wide, JP 21:9, KR 2560 wide) and 8 non-support screens (`isInSupport` false). Checks `isAnyDialogOpen`, the tap x of All/Caster/Mix (and the measured tab centres on the 11-tab frame), `isInSupport` and the header `FirstSupportSelection` waits on, with the four template scores in the report. No game input | 13 |
| `cases/bond.json` | bond | `tools/bond-image-cases.json` (20; removed with `verify_bond_images.py` in #811 step 3b) | 20 |
| `cases/questItems.json` | questItems | `quest-items-crops.json` (38 crops, 13 screens) | 13 |
| `cases/noblePhantasm.json` | noblePhantasm | `Jp/np-20261018/`, `Jp/np-20261018-r3/` (owner JP screens, names/comments masked; existing 3x3 and NP-only cases, eight normal rows, Grand/normal Olga cross-layout matches and production maker crop checks) | 18 |
| `cases/skillLevel.json` | skillLevel | 0008 owner screens `Jp/skill-level/`, `Kr/skill-level/` (24 frames normalized to 1280x720 by `tools/device-qa/normalize_skill_level.py`; title/mode, instruction band, confirm dialog, `Lv.current` OCR, append padlocks, result), plus #504 selected-slot glow: 16 icon-row crops `Jp/skill-select/`, `Kr/skill-select/` (region720 `[400, 186, 860, 150]`, file names carry mode and selected slot) and 19 full frames with a selected slot, the same files `cases/skillLevelPanel.json` uses (14 at 21:9, 5 at 16:9) | 194 |
| `cases/giftBox.json` | giftBox | #804 gift box gold ember count crops: 20 crops of 150x50 (720p, `{Jp,Kr}/gift-box/`), cut where `AutoGiftBox.countRegion` cuts them from the owner's KR and JP captures (`작업/선물함`) by `build/orchestration/rust/giftbox/make_cases.py` (local): 17 with a count (6 to 200: 11 real crops and 6 shifted, scaled or resized copies) and 3 that show an item name and no count. Crops only, no account data. `frame: "crop"`, `region720` is `[320 or 315, 193, 150, 50]` and `giftLocation1440` the check box the region is measured from | 20 |

Pass the assigned device serial and suite names. For example, with `SERIAL` set to the
current device serial, run the three reader suites below. Replace the list with `all`
for every registered suite. See the [runner instructions](../../tools/README.md) for
optional engine flags and local fixtures.

```bash
py -3 tools/device-qa/run.py --serial "$SERIAL" --build --native --suite support,bond,questItems
```

## Case format (v1)

- Support `view: "CESelection"`: saved full frame through `SupportBoundsFinder` and `CESelection.check`, with `builtInCes`, `mlb`, `bothSlots` and per-row `effects` expectations. Reports contain both bond-template scores and the beta diagnostic line. An explicitly labelled `partial` row uses its measured `y` when its confirm button is outside the capture.
- `Jp/ce-bonus/jp-tablet-bonus-portraits-720.png`: #618 owner's JP tablet (3040×1904, 16:10) support list during an event, 2026-11-22, scaled to 720p; the left portrait column only (x 0..212, y 100..720 of the 720p frame), so no names or comments. Row 1 has Chaldea Teatime under a "+100%" event bonus label that covers the bottom of the CE strip. Used by `scripts/.../CeTemplateCropTest` (unit test, not a device QA suite).
- `Jp/wide-2560/27-grand-lancer-support.webp`: #23 owner JP 2560×1080 frame, lossless WebP with player names/comments masked. Row 1 Scáthach uses Foreign God + Chaldea Teatime, MLB and both slots on; NP=true, Default=false, Ignore=true. Partial Grand row 3 has the Default icon and NP=false.

- `frame: "crop"`: the fixture is a crop, placed at `region720` on a black 1280x720 canvas. Reads outside the crop fail the case (coverage, D-4).
- `bleedRight720`: a single crop case may read this many 720p pixels past its right edge (black canvas there). Set to 5 on the 55x30 score crops, since the score region is 60 px wide.
- `pieces`: several crops of one screen, each with its own `region720`. Used by the quest item suite.
- `masked720`: rectangles hidden for privacy. A read that overlaps one fails the case.
- Full frames (no `frame`): any aspect ratio. The frame is scaled to 720 high and the coordinates use the same formulas as `ScriptAreaTransforms`.
- `skip`: a reason string. The case is left out of the run and listed in `summary-<suite>.md`.
- Support row `grandAllowed: [null, 16]`: retains the `grand: 16` ground-truth label while testing that D-1 returns either 16 or unknown, never another number (199.webp row 2).
- Support row `protectiveUnknown: ["class", "grand"]` (either field or both): requires those fields to return **null** and their selection conditions to fail. Original numeric labels and `policy` remain unchanged. Use only for documented D-1 veto regressions; a passing veto test is not a successful numeric detection.

## Rules for new fixtures

- Crop the reader's own region. Do not add whole game screens that show player names or friend codes; if a whole screen is needed, mask the name area with `masked720`.
- Keep the label next to its fixture in the case file. Do not change an expected value to make a run pass. A mismatch is reported, not fixed.
- Record the source (device, date) in the case `name` or the manifest it came from.

## Skipped cases

A product case is graded or removed; it is not kept as a skip (owner 2026-12-07).

- A case that the product reads correctly is graded.
- A case that cannot cover its reads is removed from the case file. Its image stays only while another case file, test or tool still uses it.
- A wrong or unknown read stays as a failing case and is investigated.

A probe case whose `requires` names a build flag the run did not set (`--native-ort`, `--native-threads`, `--native-crypto`) is left out of the run by `tools/device-qa/run.py`. It is not counted as a skip, and the summary lists it. With the flag set, a skipped probe fails the run.

The removed cases:
- The three support NP crops (448x48 against a 448x52 name region). `npSqueeze` and the engine tests still use these images.
- The eight quest item main-control crops (no heading area). `tools/verify_quest_item_images.py` still uses these images.

Full KR/JP party screens with Teapot and Storm Pod on and off would replace them.

QA frames are converted to gray like live capture (`IMREAD_COLOR` followed by `cvtColor`), so colour chunks (sRGB, gAMA) in fixture PNGs do not change results.
