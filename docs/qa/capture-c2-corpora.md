# 캡처 C2-0b: 병합 코퍼스, 옛 파일 코퍼스, 계산 코퍼스, 시간 프로브 (설계 0027)

- 설계: [0027 로그 수집(캡처)의 Rust 전환](../design/0027-capture-rust.md) C2.5, C2.6, C2.7, C2.10 "C2-0", 추적 이슈 #952
- 이 단계는 **운영 코드를 바꾸지 않습니다.** 테스트 코드, 테스트 데이터, 프로브, 이 기록만 더했습니다.
- 모든 값은 합성입니다. `build/captures/`의 것은 하나도 쓰지 않았습니다.
- 정답은 지금 Kotlin의 실제 출력입니다. 설계자가 규칙을 적어서 맞추지 않았습니다.

## 다시 만드는 법

```bash
FGA_C2_CORPUS_WRITE=1 ./gradlew.bat :scripts:test --tests '*CaptureC2MergeCorpusTest.writeCorpus' --tests '*CaptureC2CalcCorpusTest.writeCorpus' --rerun-tasks
FGA_C2_CORPUS_WRITE=1 ./gradlew.bat :app:testCiUnitTest --tests '*CaptureC2OldFilesCorpusTest.writeCorpus' --rerun-tasks
```

- 환경 변수 `FGA_C2_CORPUS_WRITE=1`이 없으면 쓰기 테스트는 건너뜁니다.
- 검사 테스트는 코퍼스를 메모리에서 다시 만들어 파일과 바이트로 비교하고, 빠진 파일, 남는 파일, 다른 파일을 모두 실패로 셉니다.
  - `CaptureC2MergeCorpusTest.corpusMatchesTheKotlinMerge`, `CaptureC2CalcCorpusTest.corpusMatchesTheKotlinCalculations`, `CaptureC2OldFilesCorpusTest.corpusMatchesTodaysKotlinLoad`.
  - Gradle 입력으로 코퍼스 폴더를 걸어 두어, 코퍼스가 바뀌면 검사가 다시 돕니다(`scripts/build.gradle.kts`, `app/build.gradle.kts`).
- 각 폴더의 `.gitattributes`는 줄 끝을 바꾸지 않게 합니다(`* -text`).

## 병합 코퍼스: `native/fga-capture/tests/c2/merge/`

- 사례 하나는 이름이 같은 파일 몇 개입니다. C1 코퍼스와 같은 방식입니다.

| 파일 | 내용 |
|---|---|
| `<이름>.prev.json` | 이전 상태(`account-state.json`의 바이트). 없으면 이전 상태가 없는 사례입니다. |
| `<이름>.body` | 응답 본문 원문(압축 없음). |
| `<이름>.meta.json` | `target`(전체 주소), `now`(초), `loadPrevious`, `covers`(C2.5의 특이 동작 번호). |
| `<이름>.next.json` | 새 상태일 때만 있습니다. `AccountState.writeTo`가 쓰는 바이트입니다. |
| `<이름>.golden.json` | 아래 값. |

- `loadPrevious`는 앱처럼 `!replacesAccount`로 정합니다(`CaptureTracker`). 거짓이면 반영 함수는 이전 상태를 없음으로 봅니다(상태가 디스크에만 있고 올라와 있지 않은 때). 사례 이름에 `load-previous-false`가 있는 3개만 이 규칙을 일부러 어기고, 테스트가 그것을 확인합니다. `meta.json`에는 실제로 쓴 값이 적힙니다.
- golden의 값
  - `routing`: 응답이 병합까지 가는지. 앱이 병합 전에 걸러내는 조건을 앱과 같은 순서로 적은 값입니다.
    - `not-parsed-account-path`(`CaptureTracker.handleGameResponse`: 계정 경로), `not-parsed-no-server`(같은 곳: 모르는 호스트), `dropped-parse-refused`(해석기가 `null`), `dropped-friend-top`(`CaptureAccounts.apply`가 `friend/top`에서 `null`), `dropped-conflict`(소유 표의 `userId`가 충돌), `dropped-no-account`(`userId`도 현재 계정도 없음), `dropped-unsafe-id`(안전하지 않은 id), `applied`.
    - **Rust의 병합은 `applied` 사례에서만 불러야 하고, 나머지는 병합하지 않아야 합니다.** 나머지 사례의 `result`와 `summary` 등은 병합 함수 단독의 결과일 뿐 앱이 하는 일이 아닙니다.
    - 조건 목록은 `CaptureC2MergeCorpusTest.routing`이 손으로 옮긴 것이지만, `CaptureC2MergeRoutingTest`(app)가 모든 사례를 실제 `CaptureAccounts.apply`에 넣어 `applied`일 때만 응답이 오는지, 그리고 `result`가 같은지 확인합니다.
    - 그 확인에서 "현재 계정"은 이전 상태가 있는 사례의 계정 7001(그 호스트의 현재 계정)이고, 이전 상태가 없으면 계정이 없습니다.
  - `result`: 지금 쓰는 경로(`KotlinCaptureParser.parse` 다음 `AccountState.applyParsed`)의 결과. `none`(상태 없음), `unchanged`(같은 객체), `new`(새 상태), `refused`(해석기가 `null`), `skipped`(`friend/top`).
  - `reduceResult`, `reduceSameState`: 설계가 이름 붙인 `AccountState.reduce`(본문 트리)의 결과와, 두 경로의 상태가 같은지.
  - `facts`: 경계 D가 응답마다 돌려줄 사실. `userId`(`none`, `one`과 id, `conflict`; `AccountRouting.bodyUserId`), `friendOwner`(`AccountRouting.friendOwner`), `hasFollowerInfo`(`FriendRoster.hasFollowerInfo`), `replacesAccount`(`ParsedResponse.replacesAccount`). 모두 해석기가 돌려준 `view`에서 읽습니다.
  - `newLogin`: 지금 게임 밖 기록이 객체 동일성으로 가리는 값(`next.rawLoginResponse !== previous.rawLoginResponse`).
  - 새 상태일 때만: `summary`(`AccountSummary.from`), `delta`(`AccountDelta.between`), `period`(`OutsidePeriod.add`로 한 번 더한 결과), `loginGrant`(`LoginGrant`).
  - `battle/result`일 때: `capturedBattle`, `battleGains`, `runGains`(`RunGains.start(...).add(...).finish(...)`).
- 사례는 168개입니다: 새 상태 122, 같은 객체 29, 상태 없음 7, 해석 거부 4, 건너뜀(`friend/top`) 6. KR 호스트와 JP 호스트가 모두 있습니다.
- **`friend/top`은 상태에 반영되지 않습니다.** `CaptureAccounts.apply`가 `friend/top`에서 바로 `null`을 돌려주므로(`CaptureAccounts.kt`), `result`는 `skipped`이고 `facts`만 뜻이 있습니다. 명단 갱신은 C2-2의 몫입니다.
- 해석기가 거부하는 로그인(`nid`나 `resCode`가 객체나 배열인 행이 성공 행보다 앞에 있음)은 운영 경로에서 `refused`입니다. 해석기가 `null`을 돌려주므로 병합까지 가지 않습니다. 같은 본문을 트리로 읽어 `reduce`를 부르면 예외가 나므로 `reduceResult`는 `error`이고 `reduceSameState`는 거짓입니다.

### 특이 동작 → 사례

C2.5의 1~8(병합)과 9~15(값), 그리고 21(로그인 보상)을 덮습니다. 이름이 `q<번호>-`로 시작하는 사례가 그 번호를 덮고, 번호가 없는 `ordinary-`, `facts-` 사례는 일반 사례와 라우팅 사실입니다. 아래 표는 `meta.json`의 `covers`에서 만들었습니다.

| 번호 | 사례 수 | 사례 |
|---|---|---|
| 1 | 13 | `facts-own-user-id-one-id-from-several-tables`, `ordinary-cache-not-object-keeps-previous`, `ordinary-no-cache-keeps-previous`, `ordinary-replaced-table`, `q1-deleted-without-matching-row-leaves-state-unchanged`, `q1-only-other-player-tables-leaves-state-unchanged`, `q1-order-replaced-then-updated-then-deleted`, `q1-other-player-tables-skipped-in-all-sections`, `q1-replaced-absent-table-appends-it`, `q1-replaced-non-array-table-is-ignored`, `q1-updated-identical-row-leaves-state-unchanged`, `q1-updated-to-absent-table-creates-it`, `q7-login-updated-and-deleted-apply-after-replaced` |
| 2 | 7 | `q2-nested-object-compared-structurally`, `q2-null-and-missing-field-differ`, `q2-number-1-and-1-point-0-differ`, `q2-number-1-and-string-1-differ`, `q2-replaced-key-order-differs-is-new-text`, `q2-replaced-same-text-is-unchanged`, `q2-row-key-order-only-keeps-old-text` |
| 3 | 3 | `q1-updated-to-absent-table-creates-it`, `q3-empty-updated-creates-an-empty-table`, `q3-empty-updated-on-existing-table-is-unchanged` |
| 4 | 7 | `ordinary-deleted-row`, `q1-deleted-without-matching-row-leaves-state-unchanged`, `q4-deleted-all-rows-keeps-an-empty-table`, `q4-deleted-empty-rows-is-unchanged`, `q4-deleted-removes-every-row-with-the-key`, `q4-deleted-rows-without-key-delete-nothing`, `q4-deleted-unknown-table-is-skipped` |
| 5 | 14 | `ordinary-table-kinds-by-id-and-suffix-keys`, `ordinary-table-kinds-by-named-key`, `ordinary-updated-existing-row-replaced-in-place`, `ordinary-updated-new-row-is-appended`, `q4-deleted-rows-without-key-delete-nothing`, `q5-existing-rows-without-key-stay-in-the-table`, `q5-id-field-null-row-is-not-merged`, `q5-key-value-null-object-array-rows-are-not-merged`, `q5-mixed-key-types-in-one-table`, `q5-no-key-field-rows-in-deleted-delete-nothing`, `q5-number-and-string-keys-are-the-same-key`, `q5-row-without-id-or-suffix-keys-is-not-merged`, `q5-suffix-id-keys-are-sorted-and-user-id-excluded`, `q5-user-id-only-keyed-tables` |
| 6 | 5 | `q4-deleted-removes-every-row-with-the-key`, `q6-duplicate-update-equal-to-first-existing-is-unchanged`, `q6-existing-duplicates-only-first-is-indexed`, `q6-same-response-duplicate-of-new-row-appended-once`, `q6-same-response-later-row-replaces-earlier` |
| 7 | 23 | `ordinary-login-replaces-previous-tables`, `ordinary-no-previous-game-response-is-none`, `q7-failed-login-with-server-time-is-a-new-state-with-old-login`, `q7-failed-login-without-previous-is-none`, `q7-load-previous-false-failed-login-is-none`, `q7-load-previous-false-game-response-is-none`, `q7-load-previous-false-login-replaces-without-previous`, `q7-login-bad-row-after-success-row-does-not-throw`, `q7-login-nid-array-before-success-row-throws`, `q7-login-nid-not-login-merges-and-keeps-old-login`, `q7-login-nid-number-is-not-a-login`, `q7-login-nid-object-before-success-row-throws`, `q7-login-rescode-not-00-merges-and-keeps-old-login`, `q7-login-rescode-object-on-login-row-throws`, `q7-login-snapshot-time-is-the-response-time`, `q7-login-success-replaces-state-and-resets-server-time`, `q7-login-success-with-server-time-keeps-it`, `q7-login-updated-and-deleted-apply-after-replaced`, `q7-login-usergame-without-object-row-keeps-previous`, `q7-login-without-cache-keeps-previous`, `q7-login-without-response-merges-like-a-game-response`, `q7-login-without-usergame-row-and-no-previous-is-none`, `q7-login-without-usergame-row-keeps-previous` |
| 8 | 12 | `q1-updated-identical-row-leaves-state-unchanged`, `q2-replaced-key-order-differs-is-new-text`, `q2-replaced-same-text-is-unchanged`, `q7-failed-login-with-server-time-is-a-new-state-with-old-login`, `q7-login-rescode-not-00-merges-and-keeps-old-login`, `q8-new-login-identity-versus-inherited-login`, `q8-same-tables-and-server-time-is-the-same-state`, `q8-server-time-change-alone-is-a-new-state`, `q8-server-time-in-previous-absent-and-response-absent`, `q8-server-time-null-keeps-the-old-one`, `q8-server-time-string-is-kept-as-text`, `q8-update-time-is-the-response-time` |
| 9 | 9 | `q9-delta-reads-friend-point-from-tblusergame-first`, `q9-delta-reads-qp-from-usergame-before-tblusergame`, `q9-empty-usergame-table-hides-tblusergame`, `q9-first-usergame-row-not-an-object-reads-zero`, `q9-only-the-first-usergame-row-is-read`, `q9-result-old-game-falls-back-to-previous-usergame-then-tblusergame`, `q9-result-tblusergame-only-previous-gives-no-old-exp`, `q9-tblusergame-used-when-no-usergame-table`, `q9-usergame-wins-over-tblusergame-in-summary` |
| 10 | 10 | `q10-delta-wraps-on-overflow`, `q10-drop-count-sum-overflow-leaves-drops-unknown`, `q10-drop-type-wider-than-int-is-truncated`, `q10-float-and-exponent-forms`, `q10-follower-flag-forms-in-result-deck`, `q10-integers-beyond-long-read-as-zero`, `q10-non-ascii-digit-forms`, `q10-quoted-drop-and-quest-numbers`, `q10-quoted-numbers-read-as-numbers`, `q10-sign-and-space-forms` |
| 11 | 6 | `q11-exceed-count-1000-is-within-both-limits`, `q11-exceed-count-1001-passes-only-the-captured-battle`, `q11-exceed-count-int-max-minus-10-passes-the-captured-battle`, `q11-exceed-count-int-max-minus-9-fails-both`, `q11-exceed-count-negative-fails-both`, `q11-rank-above-int-range-reads-unknown` |
| 12 | 8 | `q12-quest-id-battle-before-userbattle`, `q12-quest-id-first-row-without-quest-id-is-unknown`, `q12-quest-id-first-updated-userquest-row`, `q12-quest-id-from-previous-battle-last-row`, `q12-quest-id-from-previous-userbattle-last-row`, `q12-quest-id-previous-single-userquest-row`, `q12-quest-id-previous-userquest-only-when-a-single-row`, `q9-result-old-game-falls-back-to-previous-usergame-then-tblusergame` |
| 13 | 9 | `q13-ap-301-seconds-ahead-is-two-short`, `q13-ap-exactly-300-seconds-ahead-is-one-short`, `q13-ap-far-future-clamps-to-zero`, `q13-ap-huge-recover-time-clamps-to-zero`, `q13-ap-negative-max-clamps-to-zero`, `q13-ap-one-second-ahead-is-one-short`, `q13-ap-recover-time-before-now-is-full`, `q13-ap-recover-time-equal-to-now-is-full`, `q13-ap-recover-time-zero-is-full` |
| 14 | 11 | `q14-card-changes-count-rows`, `q14-field-vanishing-reads-as-a-negative-change`, `q14-friend-point-change`, `q14-friend-point-missing-on-one-side-is-zero`, `q14-fruit-use-and-gain-in-one-period-entry`, `q14-run-gains-fruit-use-reports-zero-and-negative`, `q14-run-gains-items-used-keep-positive-only`, `q14-run-gains-unknown-holdings-leave-fruit-null`, `q14-vanished-item-row-is-a-negative-change`, `q14-zero-changes-are-dropped-from-maps`, `q9-delta-reads-friend-point-from-tblusergame-first` |
| 15 | 6 | `q1-replaced-absent-table-appends-it`, `q15-battle-items-sum-in-first-seen-order`, `q15-delta-maps-follow-first-seen-order`, `q15-new-tables-follow-the-response-order`, `q15-replaced-existing-table-keeps-its-position`, `q15-updated-after-replaced-table-order` |
| 21 | 4 | `q21-login-grant-missing-success-object-grants-nothing`, `q21-login-grant-reads-first-success-row-and-ignores-quoted-numbers`, `q21-login-grant-skips-a-success-row-without-a-success-object`, `q21-login-grant-top-servants-need-positive-values` |

- 16(게임 날)과 13(AP 회복)의 계산은 아래 "계산 코퍼스"가 맡습니다.
- 17(게임 밖 기간의 닫는 순서), 18(시계), 19~20(명단과 진단), 22~23은 병합 한 번으로는 볼 수 없습니다. C2-0a의 응답 열 golden과 C2-2, C2-4의 코퍼스가 맡습니다.
- 값 읽기 9~15는 병합 결과(`summary`)에서 읽는 값과, 같은 입력으로 부르는 이득 계산(`AccountDelta`, `BattleGains`, `CapturedBattle`, `RunGains`)의 출력으로 고정했습니다.

## 계산 코퍼스: `native/fga-capture/tests/c2/calc/`

- `game-day.json`: `gameDay(epochMs)`의 입력과 출력(44줄). 04:00 정각, 1 ms 전, 1초 전, 자정, 연말, 윤일, 0과 음수, 연도 9999와 `1e15`까지.
- `ap-recovery.json`: `AccountSummary.atTime`(`apAt`)과 `AccountSummary.from`의 AP(137줄). `ceil` 경계(0, 1, 299, 300, 301, 599~601), 최대치와 `max*300` 근처, 먼 미래, `Long`의 양 끝, `2^53` 근처(`Double` 정밀도), 음수 최대치.
  - `atTime`이 `"error"`인 줄은 `coerceIn(0, max)`가 `max < 0`에서 예외를 내는 경우입니다. `from`은 최대치를 0 이상으로 자르므로 이 예외가 나지 않습니다.
- 두 파일은 줄마다 JSON 객체 하나이고 전체가 JSON 배열입니다. Rust가 같은 입력으로 같은 출력을 내는지 C2-1과 C2-4에서 비교합니다.

## 옛 파일 코퍼스: `native/fga-capture/tests/c2/old-files/`

- 사례 하나는 폴더 하나입니다.

| 경로 | 내용 |
|---|---|
| `<사례>/before/<상대 경로>` | 앱을 켜기 전 `capture/` 폴더의 모든 파일. |
| `<사례>/after/<상대 경로>` | 앱 시작 경로가 끝난 뒤 **바뀌었거나 새로 생긴** 파일의 바이트. |
| `<사례>/golden.json` | 아래 값. |

- 순서: 앱이 다시 시작한 뒤 열린 기간의 순서는 `File.listFiles()`가 돌려주는 폴더 순서를 따라서(`CaptureAccounts.load`의 색인) 파일 시스템마다 다릅니다(NTFS는 이름순, ext4는 아닙니다). 그래서 그 순서는 고정하지 않습니다. golden의 `openPeriods`는 (계정 id, 기간 id)순, `warnings`는 문자열순으로 정렬해서 적습니다. `accounts`는 앱 자신의 정렬(현재 계정, 갱신 시각, id)이라 순서가 정해져 있습니다.
- 앱 시작 경로: `CaptureAccounts.load(capture)`, `CaptureOutsideSession.load(capture)`, 쓸 것이 남았으면 `save()`(`CaptureTracker.init`와 같은 순서).
- `golden.json`: `currentId`, `currentServers`, `accounts`(id, 표시 이름, 서버, 요약, 갱신 시각, 친구 수, 명단, 상태를 읽을 수 있는지와 표 이름 순서), `openPeriods`, `closedEntries`, `warnings`(Kotlin 경고 문구), `outsideWarnings`(기간 파일을 못 읽은 수), `files`(파일마다 `unchanged`, `written`, `created`, `deleted`).
- 사례는 57개입니다. 현재 시각은 1800000000으로 고정하고, 기간 id는 파일에 적힌 값입니다.

### 옛 형식 → 사례

| 옛 형식 | 사례 |
|---|---|
| root file | `root-single-file-readable`, `root-single-file-with-other-player-tables` |
| root file unreadable | `root-single-file-unreadable`, `root-single-file-empty` |
| root file unreadable; unknown key | `root-single-file-unknown-top-level-key` |
| no single account id | `root-single-file-no-user-id`, `root-single-file-two-user-ids` |
| single account id | `root-single-file-same-user-id-twice`, `root-single-file-numeric-user-id` |
| unsafe id | `root-single-file-unsafe-id`, `root-single-file-id-with-space` |
| target folder already present | `root-single-file-target-folder-present`, `root-single-file-target-folder-present-without-summary` |
| root file with other accounts | `root-single-file-next-to-a-saved-account` |
| folder without summary | `folder-without-summary-readable` |
| folder without summary; friends | `folder-without-summary-with-metadata-and-friends` |
| folder without summary; friends unreadable | `folder-without-summary-friends-unreadable` |
| folder without summary; other player tables | `folder-without-summary-other-player-tables`, `folder-without-summary-one-other-player-table` |
| folder without summary; unreadable state | `folder-without-summary-unreadable-state`, `folder-without-summary-missing-state` |
| unknown key | `folder-without-summary-unknown-top-level-key`, `folder-with-summary-unknown-top-level-key` |
| id differs | `folder-without-summary-id-differs-from-folder-name`, `folder-without-summary-no-user-id`, `folder-without-summary-two-user-ids` |
| unsafe folder | `folder-with-unsafe-name-is-ignored` |
| summary id differs | `folder-summary-id-differs-from-folder-name` |
| summary unreadable | `folder-summary-unreadable-state-is-rebuilt` |
| summary present; state unreadable | `folder-with-summary-state-is-not-read-at-start` |
| friends before grand fields | `folder-with-summary-and-friends-before-grand-fields` |
| friends current format | `folder-with-summary-and-friends-with-grand-fields` |
| account.json unreadable | `folder-account-json-unreadable-falls-back-to-kr` |
| summary old | `folder-summary-without-optional-fields` |
| current markers | `markers-current-and-per-server`, `markers-pointing-at-missing-accounts`, `markers-absent-newest-account-is-current`, `markers-per-server-label-mismatch` |
| period file without logins; entry without script | `period-without-logins-and-script-fields` |
| period file with logins | `period-with-logins` |
| duplicated source | `period-duplicated-source` |
| unknown source name | `period-unknown-source-name-reads-as-other`, `period-unknown-source-name-with-path` |
| entry with script | `period-entry-with-script-flag` |
| empty period | `period-empty-delta-period-is-not-published` |
| old checkpoint without card tables | `period-checkpoint-without-card-tables` |
| checkpoint with card tables; table order | `period-checkpoint-with-card-tables` |
| baseline time | `period-checkpoint-older-than-the-summary-is-not-restored`, `period-checkpoint-at-the-summary-time-is-restored` |
| baseline tables | `period-checkpoint-with-a-non-resource-table` |
| baseline without state | `period-checkpoint-without-state-file` |
| period account id | `period-account-id-differs-from-the-folder` |
| period unreadable | `period-file-unreadable` |
| period unknown key | `period-file-unknown-top-level-key` |
| period of an unlisted account | `period-file-without-an-account-summary-is-not-read` |
| two periods | `periods-of-two-accounts` |

### 코퍼스가 알려 준 것

- `account-state.json`에 **모르는 최상위 키가 있으면 읽지 못합니다**(설계 C2.4의 짐작이 맞습니다). 루트의 옛 단일 파일이면 "읽을 수 있는 계정 id 없음"으로 지워지고(`root-single-file-unknown-top-level-key`), 요약이 없는 폴더는 목록에서 빠지며 파일은 남습니다(`folder-without-summary-unknown-top-level-key`). 요약이 있는 폴더는 목록에 남고 상태 읽기만 실패합니다(`folder-with-summary-unknown-top-level-key`).
- 요약 없는 폴더의 상태를 읽지 못하면 경고가 두 번 나옵니다(`load`의 `runCatching`과 `readStateChecked`).
- 기준선(`resourceBaseline`)을 되돌리면 자원 표가 표 순서의 맨 뒤로 갑니다(`period-checkpoint-with-card-tables`).

## 시간 프로브: `captureStateTiming`

- 파일: `app/src/androidTest/java/io/github/fate_grand_automata/qa/suites/CaptureStateProbeCase.kt`. 사례는 `docs/reference-images/cases/captureProbe.json`의 `captureStateTiming`(`nativeProbe` 묶음)입니다.
- 엔진이 없어도 돕니다. Kotlin 해석기로 먼저 재고, 엔진이 올라와 있으면 Rust 해석기(지금 운영 기본)로 한 번 더 잽니다. 결과의 `modes[].parser`가 `kotlin`과 `rust`이고, `engineMeasured`가 뒤의 것을 쟀는지 말해 줍니다.
- 실제 `CaptureTracker`를 잽니다. 앱 폴더의 `cacheDir` 밑에 새 폴더를 만들어 `filesDir`로 삼는 `ContextWrapper`로 `CaptureTracker.init`을 부르고, 끝에 `delete()`와 폴더 삭제로 모두 지웁니다. 첫 로그인 뒤 상태 파일이 새 폴더에 생겼는지 확인하고, 아니면(트래커가 이미 다른 곳에서 켜진 경우) 실패합니다.
- 합성 응답은 C1 프로브와 같은 모양입니다: `login/top`(약 5 MB), `friend/top`(약 13 MB), `follower/list`(20명), `home/top`(작음), 주회를 모으는 중의 `battle/result`(약 11 KB), 전투 스크립트 밖의 `item/use`(게임 밖 기록으로 가는 비로그인 응답, 호출마다 값이 바뀜).
- 응답마다 5라운드를 재고 라운드별 값과 중앙값(ms)을 모두 적습니다. 라운드 사이에 2초 저장 지연과 파일 쓰기가 끝나도록 폴더가 가라앉기를 기다려서, 예약된 저장이 다음 라운드를 방해하지 않습니다.

| 키 | 뜻 |
|---|---|
| `modes[].responses[].totalMs`, `totalMedianMs` | 1. 응답 처리 전체: `CaptureTracker.onGameResponse` 하나(해석, 잠금, 라우팅, 병합, 주회, 게임 밖 기록, 응답 안에서 쓰는 파일까지). |
| `parseMs`, `parseMedianMs` | 위의 해석 단계만 따로 쟌 값. `restMedianMs`는 `totalMedianMs - parseMedianMs`(잠금, 병합, 파일 쓰기 등). |
| `stages.mergeMs` | `AccountState.applyParsed` 단독(이전 상태는 트래커가 들고 있는 것). 로그인은 이전 상태가 영향 없음. |
| `stages.rosterMs` | `FriendRoster.update` 단독(`friend/top`, `follower/list`). |
| `stages.gainsMs`, `stages.capturedBattleMs` | `BattleGains.parse`, `CapturedBattle.parse` 단독. |
| `stages.deltaMs` | 게임 밖 응답의 `AccountDelta.between` 단독. |
| `modes[].save.saveMs` | 2. 저장 한 번: `CaptureAccounts.save(id)`, 5 MB 상태(`stateBytes`)와 작은 파일들. 응답마다 값이 바뀐 상태를 저장합니다. |
| `save.stateTextMs` | 위 저장 가운데 상태 텍스트를 만드는 부분(`AccountState.writeTo`를 메모리로). 디스크 쓰기는 `saveMs - stateTextMs`로 어림합니다. |
| `modes[].script.outsideScriptStartMs` | 3. `CaptureTracker.outsideScriptStart(true, "KR")`: 열린 기간을 닫고 상태를 저장합니다. 라운드마다 먼저 게임 밖 응답으로 기간을 열어 둡니다. |
| `script.startRunMs`, `script.finishRunMs` | 3. `startRun("KR")`와 `finishRun()`(그 사이에 전투 결과 하나를 먹입니다). |
| `modes[].fileSizes.afterLoginTop`, `afterFriendTop` | 저장 파일마다 바이트 수(경로는 계정 id를 `<id>`로 바꿈, 내용은 읽지 않음). C2.8의 상한을 정하는 데 씁니다. |
| `modes[].save.files` | 저장 프로브만 쓴 폴더의 파일 크기. |

- 해석 단계와 합계는 같은 응답을 따로 잰 것이라 `restMedianMs`는 어림입니다. 해석 안의 세부 단계(디코딩 등)는 운영 코드를 바꾸지 않고는 나눌 수 없어 나누지 않았습니다.
- 실행(설계자가 태블릿에서): `docs/agents/devices-and-safety.md`와 `docs/agents/rust-native.md`의 기기 QA 방식 그대로입니다.

```bash
py -3 tools/device-qa/run.py --build --native --suite nativeProbe
```

  - 엔진까지 재려면 `--native`가 필요합니다. 없으면 Kotlin 해석기만 잽니다(`engineMeasured`가 거짓).
  - 결과는 logcat 태그 `FgaCaptureProbe`와 `run.py`의 결과 JSON에 같은 키로 남습니다.
- 두 모드(`kotlin`, `rust`)는 같은 상태에서 시작합니다. 모드마다 시작 전에 가라앉기를 기다리고, 주회와 저장 예약을 버리고(`discardRun`, `delete`), 게임 밖 기록 저장소를 비우고(`clearOutsideEntries`), 프로브 폴더의 `capture/`(계정, 진단 파일)를 지우고, 저장 프로브 폴더를 모드별로 새로 만들고, 게임 밖 응답 번호를 0으로 되돌리고, GC를 한 번 부릅니다. 시작 때 폴더에 `outside-log.json` 말고 파일이 남아 있으면 실패하며 메시지에 모드 이름이 있습니다.
- 모드가 끝날 때마다 그 모드의 결과를 logcat(`FgaCaptureProbe`, `captureStateTiming: mode <이름> [i/n]: ...`)에 3000자씩 나눠 바로 적고, 응답마다도 적습니다. 뒤의 모드가 실패해도 앞 모드의 값이 남습니다. 합친 결과(`modes[]`)는 그대로 마지막에 돌려줍니다. 뒤 모드는 JIT이 이미 데워진 채 시작하므로(각 측정이 한 번 먼저 도는 것은 같음) 모드 순서의 영향이 조금 있습니다.
- 안전: 프로브는 시작 전에 트래커가 이 프로세스에서 이미 쓰였는지 봅니다(`CaptureTracker`의 `initialized`와 `indexLoaded`를 리플렉션으로 읽고, `running`/`starting`, `OutsideLogRepository`의 `store`도 봅니다). 쓰였으면 아무것도 지우거나 쓰지 않고 `skipped`와 이유를 돌려줍니다. 필드를 읽지 못해도 같습니다. 프로브가 직접 켠 트래커만 지웁니다. 기기 QA 빌드(`deviceTest`)는 `isMinifyEnabled = false`라 필드 이름이 줄지 않습니다. 기기에서는 아직 확인하지 않았습니다.
- 주의: 프로브가 끝나면 트래커는 임시 폴더를 가리킨 채 남습니다. 그래서 이 프로브는 이후에 `CaptureTracker`를 쓰는 다른 케이스가 없는 프로세스에서 돌려야 합니다.
- 바깥 영향: 저장 때마다 `WidgetRefresh.requestUpdate`와 `ApWidgetRefresh.onAccountSaved`가 돕니다. 둘 다 홈 화면에 놓인 위젯이 있을 때만 Glance 위젯을 갱신합니다(위젯이 놓인 앱의 데이터에 쓰일 수 있음). 임시 폴더 밖에는 그 밖에 쓰는 것이 없습니다. 다만 앱에서 칼데아 동기화가 켜져 있으면 저장 뒤 `ChaldeaSyncManager.onAccountsSaved`가 자료 내려받기를 시작할 수 있으므로, 프로브는 동기화가 꺼진 테스트 앱에서 돌립니다.
- 이 단계에서는 기기를 쓰지 않았습니다. 프로브는 `./gradlew.bat :app:compileDeviceTestAndroidTestKotlin -PfgaDeviceTests=true`로 컴파일만 확인했습니다.
