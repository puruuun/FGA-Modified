# 캡처 C2-0a: Kotlin 기준 하니스와 golden (설계 0027)

- 설계: [0027 로그 수집(캡처)의 Rust 전환](../design/0027-capture-rust.md) C2.3, C2.4, C2.5, C2.6, C2.10 "C2-0", 추적 이슈 #952
- 이 단계는 Rust를 쓰기 전에 오늘의 Kotlin 동작을 기준으로 고정합니다. 코드는 `rust` 브랜치에 들어갑니다.
- 로컬 녹화(`build/captures/c1/`)는 계정 데이터가 들어 있어 커밋하지 않습니다. 이 문서에는 개수와 크기만 적습니다.
- 속도 프로브와 실제 상태 크기 측정(C2-0의 나머지)은 태블릿이 필요해서 이 단계(C2-0a)에 들어 있지 않습니다.

## 1. 주입 지점 (운영 코드의 유일한 변경)

각 주입은 매개변수이고, 기본값은 오늘의 식과 같습니다. 줄 번호는 이 PR 기준입니다.

| 파일 | 줄 | 전 | 후 |
|---|---|---|---|
| `CaptureRunSession.kt` | 8-10 (생성자) | `class CaptureRunSession {` | `class CaptureRunSession(private val now: () -> Long = { System.currentTimeMillis() / 1000 })` |
| `CaptureRunSession.kt` | 52 | `BattleGains.parse(body, previous)` (기본값이 `System.currentTimeMillis() / 1000`) | `BattleGains.parse(body, previous, now())` |
| `CaptureOutsideSession.kt` | 47 (생성자) | (없음) | `private val periodId: () -> String = { UUID.randomUUID().toString() }` |
| `CaptureOutsideSession.kt` | 140 | `Pending(UUID.randomUUID().toString(), …)` | `Pending(periodId(), …)` |
| `CaptureTracker.kt` | 46 | (없음) | `internal var periodId: () -> String = { UUID.randomUUID().toString() }` (트래커의 기간 id 공급자) |
| `CaptureTracker.kt` | 83 (`recordDroppedResponse`) | `System.currentTimeMillis() / 1000` | `clockSeconds()` (기본값이 같은 식) |
| `CaptureTracker.kt` | 183 (`summary(now = …)` 기본값) | `System.currentTimeMillis() / 1000` | `clockSeconds()` |
| `CaptureTracker.kt` | 127-129 (`runSession`, `outside` 생성) | `CaptureRunSession()`, `CaptureOutsideSession(stored, add, warn = …)` | `CaptureRunSession { clockSeconds() }`, `CaptureOutsideSession(stored, add, { clockSeconds() }, warn = …, periodId = { periodId() })` |

- 설계가 꼽은 시계 셋 가운데 `CaptureTracker.clockSeconds`는 이미 주입 가능했습니다. `CaptureOutsideSession.now`도 이미 매개변수였고, 트래커가 그것을 쓰도록 연결했습니다. `BattleGains.parse`의 기본값만 새로 주입했습니다.
- 캡처 경로의 다른 시계를 더 찾았습니다: `CaptureTracker.kt:83`(원래 82)과 `summary` 기본값(위 표). `OutsideLogStore`의 `UUID.randomUUID()`는 손상된 로그 파일 이름뿐이라 상태와 무관해 건드리지 않았습니다. `CaptureBattleFeed`의 `System.nanoTime()`은 대기 시간 재기라 상태와 무관합니다.
- 주입할 수 없어 멈춘 시계나 id는 없습니다.

## 2. 하니스

- 파일: `app/src/test/java/io/github/fate_grand_automata/capture/CaptureReplayHarness.kt` (하니스), `CaptureSyntheticFlows.kt` (합성 열), `CaptureReplayGoldenTest.kt` (생성기와 확인 테스트). 기존 `CaptureParserReplayTest`는 그대로 두었고 단언도 바꾸지 않았습니다.
- 진짜 객체를 구동합니다: `CaptureAccounts`, `CaptureRunSession`, `CaptureOutsideSession`, `OutsideLogStore`, 그리고 `AccountState`, `CapturedBattle`, `ChaldeaExport`.
- `CaptureTracker`는 직접 구동하지 않습니다. 싱글턴이고 `Context`, 실행기 스레드, `OutsideLogRepository` 싱글턴, `WidgetRefresh`, Chaldea 동기화에 묶여 있어, 파일을 만드는 `init(context)` 경로를 단위 테스트에서 매번 새로 만들 수 없기 때문입니다. 그래서 `CaptureTracker`의 순서를 줄 단위로 옮깁니다. 옮긴 곳은 다음 표와 같고, 하니스 코드의 `// <경로>` 표지가 그 파일을 가리킵니다.
- 시간: 단계(`FlowStep`)마다 자기 시각(초)이 있습니다. 시계(`CaptureRunSession`, `CaptureOutsideSession`)와 `now`는 모두 그 시각입니다.
- 기간 id: 열이 정합니다(`period-1`, `period-2`, 만든 순서). 나중에 바꿔 넣지 않습니다.
- 저장 일정: 트래커의 2초 디바운스(`scheduleSave`, `CaptureTracker.kt:332`)를 가상 일정으로 옮겼습니다. 단계 시각보다 먼저 만기가 된 저장은 만기 시각 순서(같으면 예약 순서)로 단계 사이에 돌고, 각각 `autoSave` 기록이 됩니다.
- 파일: 저장 폴더(`capture/`)와 `files/outside-log.json`을 바이트로 읽어 sha256과 길이를 단계마다 기록합니다. 끝에는 모든 바이트를 UTF-8 글자(또는 base64)로 남깁니다.

### 하니스 단계와 앱 코드의 대응

| 하니스 단계 | 앱 코드 |
|---|---|
| 응답: 계정 경로·서버 없음이면 건너뜀 | `CaptureTracker.kt:239` |
| 응답: 해석 | `:241` (앱은 `parser`, 하니스는 `KotlinCaptureParser`) |
| 친구 필드 진단, 서포트 목록 모양 진단 | `:247-248` |
| `friendTarget`, `applyFriends` | `:249-250` |
| 명단 저장 예약 조건 | `:252-255` |
| `apply`(상태 반영), `loadPrevious = !replacesAccount` | `:256-258` |
| 주회 수집 | `:259` |
| 전투 결과 전달 조건과 `CapturedBattle.parse` | `:260-263` |
| 게임 밖 기록 `outside.collect` (실패는 삼킴) | `:264`, `outsideWork` |
| 저장 예약 조건 | `:266-269` |
| 응답 전체를 `try/catch` | `guardedCapture` `:356` |
| `appStart` | `init` `:157-180` (`summariesFirst`면 `initSummaries` `:149-155`를 먼저) |
| `captureOn`, `captureOff` | `setRunning` `:213-` (`captureOff`는 `flush` `:337`) |
| `serviceStop` | `:275` |
| `scriptStart` | `CaptureAutoStart.kt:35-42`: `discardRun`(35), `outsideScriptStart`(37), 전투면 `startRun`(42, `CaptureTracker.kt:276`) |
| `scriptEnd` | `endRunCollection` `:281` |
| `finishRun` | `finishRun(entry)` `:290` |
| `discardRun` | `:301` |
| `deleteAccount` | `delete(userId)` `:320` |
| `deleteAll` | `delete()` `:303` |
| `deleteOutsideEntry`, `clearOutsideEntries` | `:132`, `:137` |
| `rename` | `:313` |
| `save`, `flush` | `save` `:343`, `flush` `:337` |
| `stashFile`, `unstashFile` | 앱에 없음. 테스트가 오래된 기간 파일을 다시 놓는 도구입니다. |
| `startRunSession` | 앱에 없음. 기존 `CaptureParserReplayTest`가 첫 상태가 생길 때 주회 세션만 여는 방식을 녹화 열에서 그대로 씁니다. |

### 앱과 다른 점

바이트나 값이 달라지는 차이는 찾지 못했습니다. 다른 점은 다음과 같고, 모두 의도입니다.

- 생략: `publish()`와 `_rosterRevision`, `starting`, `resetDropped`, Chaldea 동기화, 위젯 갱신, `battleInbox.add`(전달된 값을 기록으로 대신). 상태 파일과 기록 값에 닿지 않습니다.
- 스레드: 앱은 저장을 `capture-save`와 `capture-disk` 스레드에서 돌립니다. 하니스는 한 스레드에서 순서대로 돌립니다. 한 스레드로 본 쓰기 바이트와 순서는 같습니다. 응답과 저장이 겹치는 경합은 재현하지 않습니다(C2-5에서 따로 시험).
- `flush`의 `io.execute { save() }`는 하니스에서 바로 돕니다. 앱에서는 곧바로 이어서 도는 것과 같습니다.
- `appStart`는 비정상 종료로 봅니다: 대기 중인 저장은 버리고 새 객체로 같은 폴더를 읽습니다.
- 앱의 해석기는 Rust 엔진(`rustParser`)입니다. 하니스는 Kotlin 해석기를 씁니다. 두 해석기의 결과는 C1이 같다고 고정했습니다(`CaptureParserReplayTest`).
- 앱의 `guardedCapture`는 처리 실패를 세고 로그를 남깁니다. 하니스는 `dropped` 필드에 이유와 예외 이름만 남깁니다.
- `trim`은 밖에서 부르는 호출이 아니라 `apply`와 `save` 안에서 돕니다. 하니스는 단계마다 `resident`(상태가 메모리에 있는 계정)를 기록해 `trim`의 결과를 고정합니다.
- `scriptStart`는 프록시 시작, 인증서, 동의 검사(`CaptureAutoStart.kt:43-` 이후)를 모릅니다. `startRun` 인자(기본 켜짐)로 "준비가 되어 주회를 시작하는 길"과 "아닌 길"을 고릅니다.

## 3. golden 형식

- 한 열마다 한 파일 `<열 이름>.golden.jsonl`입니다. 줄마다 JSON 객체 하나이고, 키 순서와 줄바꿈(`\n`)이 결정적입니다. Rust 테스트는 줄 단위로 `serde_json`으로 읽고 같은 기록을 만들어 줄 글자로 비교하면 됩니다.
- 첫 줄: `{"format":1,"flow":"<열 이름>"}`.
- 단계 줄: `n`(번호), `op`(`response`, `autoSave`, 또는 생명주기 호출 이름), `t`(초).
  - 응답이면: `path`, `server`, `skipped`(`notGameResponse` 또는 `notParsed`), `replacesAccount`, `friendTarget`, `rosterChanged`, `roster`(`friendCount`, `friendUpdatedAt`), `apply`(`mergeFailure` 또는 `noState` 또는 `unchanged` 또는 `changed`), `routedId`, `newLogin`, `capturedBattle`(전달된 전투 결과의 글자), `summary`(`AccountSummary`), `displayName`(`CaptureAccounts.displayName`: 사용자가 붙인 이름, 없으면 게임 안 이름, 그것도 없으면 `#<id>`), `gameName`(상태의 `userGame` 첫 행의 `name`, 앱이 요약에 쓰는 값 그대로), `dropped`(`HandlerFailure <예외 이름>` 또는 `OutOfMemory <예외 이름>`, `guardedCapture`와 같은 분류).
  - 생명주기 호출이면 호출 인자와 `written`, `gains`, `failure` 같은 반환 값.
  - 모든 단계 줄에: `current`, `currentServers`, `resident`, `unsaved`, `pendingSaves`, `outsideOpen`(화면에 보이는 열린 기간들), `outsideClosed`(이 단계에서 닫혀 로그에 쓴 항목들), `files`(경로 → `sha256`, `len`).
- 마지막 줄: `final: true`, `files`(경로 → `sha256`, `len`, `utf8` 또는 `base64`), `chaldea`(계정마다 칼데아 내보내기 본문), `runGains`, `accounts`, `outsideLogEntries`, `warnings`.
- 파일 경로는 `capture/accounts/<id>/…`, `capture/accounts/current`, `capture/diagnostics/…`, `files/outside-log.json` 입니다.
- `apply`의 `mergeFailure`는 `CaptureAccounts.apply`가 `null`을 돌려준 모든 경우입니다(`friend/top`, 충돌, 계정 없음, 병합 예외). 설계 C2.3의 "병합 실패"와 같은 뜻입니다.
- `newLogin`은 `CaptureOutsideSession.kt:125`의 조건(`next.rawLoginResponse !== previous.rawLoginResponse`)을 모든 반영된 응답에 대해 값으로 적은 것입니다.
- 생성: 환경 변수 `FGA_C2_GOLDEN_OUT=<폴더>`가 있으면 `CaptureReplayGoldenTest.writeSyntheticGoldensWhenAFolderIsGiven`이 `<폴더>/synthetic/`에 쓰고, `FGA_CAPTURE_SAMPLES`도 있으면 `recordedFlowsReplayTheSameTwiceAndWriteGoldensOutsideTheRepository`가 `<폴더>/recorded/<서버>/<폴더 이름>.golden.jsonl`에 씁니다. 녹화 golden은 저장소 밖(`build/c2-goldens/`)에만 둡니다.
- 확인: `committedSyntheticGoldensMatchWhatTheHarnessProducesNow`가 커밋된 golden과 지금 하니스 결과를 글자로 비교하고 한 줄이라도 다르면 실패합니다. `everySyntheticFlowGivesTheSameRecordTwice`는 같은 열을 두 번 돌려 결정성을 봅니다.
- 위치: `app/src/test/resources/capture-c2/<열 이름>.golden.jsonl` (15개). `.gitattributes`에 줄바꿈을 `lf`로 고정하는 줄을 더했습니다.
- 녹화 열: 응답마다 `1_800_000_060 + 60 × 번호`초를 줍니다(녹화에 시각이 없어서). 처음에 `appStart`, `captureOn`, 첫 상태가 생기는 응답 앞에서 주회 세션 시작(기존 하니스와 같음), 끝에 `captureOff`입니다.

## 4. 합성 열

모두 만든 이름과 값입니다(녹화 값을 베끼지 않음). 열마다 `expect`가 그 사례가 실제로 일어났는지 golden 기록으로 확인합니다(`everySyntheticFlowHappensAsItsNameSays`).

| 열 | 다루는 것 | 확인 |
|---|---|---|
| `gameDayBoundaryOutsideBattleScript` | 04:00 경계(전투 스크립트 밖, C2.5 16, 17) | 첫 로그인이 이전 날 기간(`period-1`)을 닫고 로그인 보상으로 `period-2`가 열림 |
| `loginDuringBattleScriptOnNewGameDay` | 전투 스크립트 안에서 새 게임 날의 로그인(10, 경계 안쪽) | 스크립트 시작이 열린 기간을 닫고, 안의 로그인은 기록에 닿지 않고, 전투 결과 전달, 주회 이득, 스크립트 뒤 새 기간 |
| `krAndJpAccountsActiveTogetherAcrossTheGameDay` | KR과 JP 동시(3), KR 전투 스크립트 중 JP의 날 경계 | 서버별 기간이 각각 열림, KR 스크립트는 KR만 닫음, JP 로그인이 JP 기간을 닫음, `currentServers` 둘 |
| `twoAccountsAlternateOnTheSameServer` | 같은 서버 두 계정 교대(2) | 다른 계정 로그인이 이전 기간을 닫음, 아이디 있는 응답은 그 계정으로, 없는 응답은 현재 계정으로 |
| `failedLoginAndLoginWithoutUserGame` | 실패한 로그인, `userGame` 행이 없는 로그인(4, C2.5 7) | 실패 로그인은 병합(바뀜, 새 로그인 아님), 행 없는 로그인과 빈 `userGame`은 바뀌지 않음, 낯선 계정의 실패 로그인은 상태 없음 |
| `deletedRowsWithOddKeys` | `deleted`와 이상한 키 값(5, C2.5 3 4 5 6) | 키 없음, `null`, 객체, 배열, 행이 아닌 값, 모르는 표, 숫자와 글자 키, 빈 `updated` 표, 소수 형태 |
| `battleResultCarriesUserFollower` | `battle/result`가 `userFollower`를 실음(6) | 명단이 전투 결과로 바뀜, 전투 결과 모두 전달 |
| `runWithSeveralBattles` | 주회: 스크립트 시작, `battle/setup`, 여러 `battle/result`, 끝(7) | 전투 결과 셋, 주회 이득에 세 판, 게임 밖 기간이 열리지 않음 |
| `runDiscarded` | 버려진 주회(7) | 버린 뒤의 전투 결과는 전달되지 않음, 이득 없음 |
| `accountDeletedWhileOutsidePeriodOpen` | 기간이 열린 채 계정 삭제, 그 뒤 응답(8) | 삭제는 기간을 닫지 않고 버림, 폴더가 사라짐, 이후 응답은 병합 실패와 상태 없음, 새 로그인 뒤 새 기간 |
| `appRestartRestoresTheBaseline` | 열린 기간이 있는 채로 재시작, 기준선 되돌리기(9) | 기간이 살아남고 상태 파일 바이트가 바뀜(표 순서), 기간이 이어짐 |
| `appRestartWithANewerSummarySkipsTheBaseline` | 요약이 기준선보다 새로운 재시작(9) | 재시작 단계에 저장(`save`)이 없고 `account-state.json`의 sha256이 재시작 앞뒤로 같음(되돌리기가 돌면 저장이 일어나 둘 다 깨짐) |
| `twoServersRestartWithOpenPeriodsClosingAtDifferentSeconds` | KR과 JP 계정 둘이 열린 기간을 가진 채 재시작, 서로 다른 초에 닫힘(파일 목록 순서) | 재시작 뒤 기간 둘이 살아 있고, KR 스크립트 시작이 KR만 닫고, 캡처 끄기가 JP를 닫음 |
| `twoServersSavedAndClosedInOneStep` | 캡처가 꺼진 채 KR과 JP가 로그인하고, 한 번의 저장이 둘을 씀, 캡처 끄기가 두 기간을 한 단계에서 닫음(하니스 정렬) | 저장 한 번의 `written`이 둘, 두 서버의 기간이 함께 열림, 캡처 끄기 단계에서 `period-1`과 `period-2`가 닫힘 |
| `lifecycleCallsRenameFlushAndDeletes` | 이름 바꾸기, `flush`, 서비스 정지, 캡처 끄기/켜기, 게임 밖 항목 삭제, 전체 삭제 | 서비스 정지와 캡처 끄기가 기간을 닫음, 이름 바꾸기가 저장을 예약, 전체 삭제가 폴더를 지움 |

## 5. 특이 동작과 테스트

"기존"은 이 PR 전에 있던 테스트이고, "새"는 이 PR에서 더한 테스트입니다. 새 테스트는 오늘 코드의 동작을 그대로 고정하고, 운영 코드는 바꾸지 않았습니다. 약어: `S` = `scripts/src/test/java/io/github/fate_grand_automata/scripts/capture/CaptureC2QuirksTest.kt`, `A` = `app/src/test/java/io/github/fate_grand_automata/capture/CaptureC2QuirksAppTest.kt`, `G` = golden 확인(`CaptureReplayGoldenTest`와 위 열).

| 번호 | 테스트 |
|---|---|
| 1 순서, 다른 플레이어 표 | 새 `S.replacedUpdatedAndDeletedApplyInThatOrderAndSkipTheOtherPlayersTables`; 기존 `AccountStateTest.upsertReplaceAndDelete`, `otherPlayersTablesAreNeverKept` |
| 2 행 비교(키 순서, 숫자 형태) | 새 `S.rowsThatDifferOnlyInKeyOrderKeepTheOldTextAndTheSameState`, `S.numberFormsOfOneValueAreDifferentRowsForUpdatedButReplacedComparesText` |
| 3 빈 `updated` | 새 `S.anEmptyUpdatedArrayCreatesAnEmptyTableAndAnEmptyDeletedChangesNothing`; `G` `deletedRowsWithOddKeys` |
| 4 `deleted` | 새 `S.deletedKeepsTheTableSkipsUnknownTablesAndRemovesEveryRowWithTheKey`; `G` `deletedRowsWithOddKeys` |
| 5 행 키 | 새 `S.rowKeysUseIdThenSortedIdSuffixesAndANumberEqualsItsString`, `S.rowsWithoutAUsableKeyAreNotAddedAndNotDeletedAndTheOnesAlreadyThereStay`; 기존 `AccountStateTest.rowKeyRules` |
| 6 같은 키 여러 행 | 새 `S.anUpdatedRowReplacesOnlyTheFirstOfTwoRowsWithTheSameKeyAndLaterRowsOfOneResponseReplaceEarlierOnes`; 기존 `AccountStateOddTablesTest.aRepeatedKeyKeepsItsLastValueAsReduceDoes` |
| 7 로그인 | 새 `S.aLoginRowWithAnObjectNidOrResCodeDropsTheWholeResponseButOnlyUpToTheFirstSuccessRow`, `S.aLoginIsAlwaysANewStateAtNowThatDropsTheOldServerTimeAndAServerTimeAloneIsAChange`, `S.aFailedLoginMergesLikeAnyResponseAndKeepsTheOldLoginResponse`; `G` `failedLoginAndLoginWithoutUserGame`; 기존 `AccountStateTest.loginWithoutUserGameNeverReplacesAnExistingSnapshot`, `newLoginResetsTables` |
| 8 바뀜과 새 로그인(객체 동일성) | `G`의 `apply`와 `newLogin` 필드(모든 열); 기존 `CaptureOutsideSessionTest.loginThatDoesNotReplaceTheSnapshotDoesNotRepeatThePreviousGrant`, `failedLoginWithCacheDoesNotRepeatThePreviousGrant` |
| 9 `userGame`과 `tblUserGame` 선택 | 새 `S.theGameRowReadersDisagreeAboutUserGameAndTblUserGame`, `S.anEmptyUserGameTableMakesTheSummaryAndTheDeltaIgnoreTblUserGameButBattleGainsFallsBackToIt`(`userGame: []`와 `tblUserGame` 객체 행: 요약과 변화는 `tblUserGame`을 무시하고 `BattleGains`만 되돌아가 읽음), `A.theGameNameComesOnlyFromTheUserGameTableAndNeverFromTblUserGame`; 기존 `AccountDeltaTest.friendPointComesFromTblUserGameWhenBothTablesArePresent`; 옛 파일 계정 id는 `CaptureAccountsTest.readableLegacyMigratesOnceAndNeverOverwritesNewerState` |
| 10 정수 | 새 `S.battleGainsTreatsTheFollowerFlagTheTypeAndTheNpcIdAsSupportLikeCapturedBattle`(`BattleGains.isSupport`도 같은 규칙: `true` 대소문자 무관, 따옴표도 받음, 숫자 `1`은 아님, `followerType`과 `npcFollowerSvtId`), 새 `S.quotedNumbersAreReadAsIntegersAndSignsAndOtherFormsFollowTheJsonLibrary`(따옴표 `"5"` 받음, `+5` 받지 않음, `-5` 받음, 앞 공백 `" 5"` 받음, `"1e1"`과 `1e1`은 10, `5.0`, `"5.0"`, 16진수, 비ASCII 숫자 `"٥"`, `true`, `null`은 받지 않음), `S.theFollowerFlagIsASupportForTrueInAnyCaseAlsoQuotedAndNotForNumbers`(`true`, `"true"`, `"True"`, `"TRUE"`는 지원, `1`, `"1"`, `null`, `""`은 아님), `S.anItemTypeThatDoesNotFitAnIntIsTruncatedBeforeItIsCompared`, `S.deltaSumsWrapSilentlyButCapturedDropsGoNullOnOverflow` |
| 11 허용 범위 | 새 `S.theBondLimitBreakRangeIsThousandForTheLogAndNearlyIntMaxForTheCapturedBattle`; 기존 `BattleGainsTest.reachingRank12WithTwoExceedIsMax` |
| 12 퀘스트 id 순서 | 새 `S.theQuestIdComesFromTheResultTablesThenTheLastRowOfThePreviousSetupTables`, `A.aSetupWithoutAQuestIdClearsTheRememberedQuest`; 기존 `CaptureRunSessionTest.setupQuestIsKeptWithoutSnapshotAndResultQuestTakesPrecedence` |
| 13 AP 회복 | 기존 `AccountSummaryTest.apEdgeCases` |
| 14 0과 사라진 값 | 기존 `AccountDeltaTest.friendPointIsZeroWhenEitherSideLacksIt`, `missingItemTableOnEitherSideCountsAsZero`, `OutsidePeriodTest.fruitUseCountsDecreasesOfAllFourFruitsWithoutErasingLaterClaims`, `RunGainsTest.noStartSnapshotKeepsGainsAndEndHoldingsButFruitIsUnknown`, `missingStartOrEndGivesEmptyItemsUsed` |
| 15 맵 순서 | 새 `S.replacingAnExistingTableKeepsItsPositionAndANewTableGoesLast`, `S.addingASourceAgainMovesItToTheEndOfTheSourceList`, `A.restoringTheBaselineMovesTheResourceTablesToTheEndAndASummaryNewerThanItSkipsTheRestore`; `G` `appRestartRestoresTheBaseline`, `appRestartWithANewerSummarySkipsTheBaseline` |
| 16 게임 날 | 기존 `GameDayTest.boundariesInKst`; `G` `gameDayBoundaryOutsideBattleScript` |
| 17 기간 닫는 순서 | 새 `A.aResponseForAnotherAccountClosesTheOldPeriodEvenWhileABattleScriptIsActive`; `G` `loginDuringBattleScriptOnNewGameDay`, `krAndJpAccountsActiveTogetherAcrossTheGameDay`; 기존 `CaptureOutsideSessionTest.switchingAccountClosesOldPeriodBeforeCountingNewOne`, `firstLoginAfterFourClosesTheOldPeriodAndTheGrantOpensTheNewOne`, `loginGrantDuringBattleScriptOnTheSameServerIsDropped` |
| 18 시계 셋과 기간 id | 새 `A.theRunSessionStampsItsBattlesWithTheInjectedClock`, `A.theOutsidePeriodIdComesFromTheInjectedSupplier`, `A.theTrackerClockAndPeriodIdDriveTheRunTheOutsidePeriodTheDropRecordAndTheSummaryDefault`(주회 전투 시각, 기간 시각과 id, `recordDroppedResponse` 시각, `summary()` 기본 시계) |
| 19 `FriendRoster` | 새 `S.aDuplicatedFriendRowGivesTheLastValueAtTheFirstPosition`, `S.slotsWithTheSameDeckAndClassKeepTheFirstOneInAFriendTop`; 기존 `FriendRosterTest.malformedBodiesLeaveTheRosterUnchanged`, `rosterRoundTripsThroughJson`; `friends.json` 바이트는 `G` `battleResultCarriesUserFollower` |
| 20 친구 필드 진단 정렬 | 새 `A.theFriendFieldDiagnosticSortsNumericKeysAsText`; 기존 `FriendFieldsDiagnosticsTest.friendTopWritesOnlySortedFieldNamesAndCountsOnKrAndJp` |
| 21 `LoginGrant` | 새 `S.aLoginGrantReadsTheFirstSuccessRowEvenWhenNidIsAnObjectAndSkipsRowsWithoutASuccessObject`; 기존 `LoginGrantTest.nonIntegerAndNegativeValuesCountAsZero` |
| 22 짝 없는 surrogate | 기존 `CaptureParserReplayTest.aLoneSurrogateInAKeptStringStoresTheSameBytes` |
| 23 `replaced` 표 텍스트를 한 번 더 감쌈 | Kotlin 쪽에 해당 동작이 없습니다. C1의 JNI 결과 형식이라 `ParsedResponseJsonBytesTest`가 고정하고, D 경계에서는 사라집니다. |

알 수 없던 것
- C2.4 `account-state.json`에 모르는 최상위 키: 새 `S.aStateFileWithAnUnknownTopLevelKeyCannotBeRead`. 읽기에 실패합니다.
- C2.5 10의 부호와 비ASCII 숫자: 위 표 10. `+`는 받지 않고 `-`는 받으며, 비ASCII 숫자는 받지 않습니다. 따옴표 문자열 `"1e1"`은 10으로 읽히고, `" 5"`(앞 공백)도 받습니다. 이것은 `kotlinx.serialization`의 `longOrNull`이 정하는 것입니다.
- `isFollowerSvt`: `booleanOrNull`은 `true`/`false`를 대소문자 가리지 않고 받고, 따옴표 문자열도 받습니다. 숫자 `1`과 빈 문자열은 받지 않습니다(지원 아님).

### 가드 확인

새 테스트마다 보호하는 줄을 바꿔 보고, 그 테스트만 실패하는 것을 확인한 뒤 되돌렸습니다. 같은 표 줄을 고치는 변경은 서로 겹치지 않게 나눠 돌렸습니다.

| 바꾼 줄 | 실패한 테스트 |
|---|---|
| `AccountState.kt` 빈 `updated`가 없는 표를 만드는 `|| existing == null` 삭제 | `S.anEmptyUpdatedArray…` |
| 행 키의 `.sorted()` 삭제 | `S.rowKeysUseIdThen…` |
| `putIfAbsent`를 `put`으로 | `S.anUpdatedRowReplacesOnlyTheFirstOf…` |
| `nid`를 `jsonPrimitive` 대신 안전 변환 | `S.aLoginRowWithAnObjectNid…` |
| 새 상태의 `lastUpdateTime`을 `now` 대신 옛 값으로 | `S.aLoginIsAlwaysANewState…` |
| `BattleGains`의 `0..1000` 제한 삭제 | `S.theBondLimitBreakRange…` |
| `CapturedBattle`의 드롭 합계 넘침 검사 삭제 | `S.deltaSumsWrapSilently…` |
| `questId` 조회 순서 바꿈 | `S.theQuestIdComesFrom…` |
| `AccountSummary`가 `tblUserGame`을 먼저 봄 | `S.theGameRowReaders…` |
| `OutsidePeriod.add`가 같은 소스를 끝으로 옮기지 않음 | `S.addingASourceAgain…` |
| `FriendRoster`가 중복에서 첫 값을 남김 | `S.aDuplicatedFriendRow…` |
| 슬롯 `distinctBy` 앞에 `reversed()` | `S.slotsWithTheSameDeckAndClass…` |
| `LoginGrant`의 성공 행이 `as?`가 아닌 `as` | `S.aLoginGrantReadsTheFirstSuccessRow…` |
| `isFollowerSvt`를 `booleanOrNull` 대신 글자 `"true"` 비교 | `S.theFollowerFlagIsASupport…` |
| `AccountDelta` 항목 수를 `longOrNull` 대신 `content.toLongOrNull()` | `S.quotedNumbersAreRead…` |
| `AccountState.json`에 `ignoreUnknownKeys = true` | `S.aStateFileWithAnUnknownTopLevelKey…` |
| `BattleGains`의 `type`을 `toInt()` 전에 범위 검사 | `S.anItemTypeThatDoesNotFit…` |
| `replaced`가 `putIfAbsent` | `S.replacedUpdatedAndDeleted…` |
| `replaced`가 표를 지우고 다시 넣음 | `S.replacingAnExistingTable…` |
| 빈 표를 `deleted`가 표째 지움 | `S.deletedKeepsTheTable…` |
| `deleted`가 키 없는 행을 하나로 셈 | `S.rowsWithoutAUsableKey…` |
| 행 비교를 글자 비교로 | `S.rowsThatDifferOnlyInKeyOrder…` |
| 실패한 로그인도 로그인으로 취급 | `S.aFailedLoginMerges…` |
| 표 비교를 키 비교로 | `S.numberFormsOfOneValue…` |
| `CaptureRunSession`이 주입한 시계 대신 기본 시계 | `A.theRunSessionStamps…` |
| `CaptureOutsideSession`이 `UUID`를 직접 씀 | `A.theOutsidePeriodId…` |
| 트래커가 `outside`에 `clockSeconds` 대신 시스템 시계 | `A.theTrackerClockAndPeriodId…` |
| 주회 `questId`를 지우지 않고 남김 | `A.aSetupWithoutAQuestId…` |
| 기준선 되돌리기의 "요약이 더 새로우면 건너뜀" 삭제 | `A.restoringTheBaseline…` |
| 기준선 되돌리기의 표 순서 | `A.restoringTheBaseline…` |
| `storedFor`가 `tblUserGame`도 봄 | `A.theGameNameComes…` |
| 다른 계정 기간 닫기를 스크립트 확인 뒤로 옮김 | `A.aResponseForAnotherAccount…` |
| 진단 정렬을 숫자 순서로 | `A.theFriendFieldDiagnostic…` |
| 날이 바뀐 로그인 닫기 조건 반전 | `G` 확인(`committedSyntheticGoldens…`) |
| 스크립트 중 기록 중단(`if (scriptActive && matchesScript) return`) 삭제 | `G` `everySyntheticFlowHappensAsItsNameSays` |
| `CaptureAccounts.kt:402`의 `summary.lastUpdateTime > time` 건너뜀 삭제 | `G` `everySyntheticFlowHappensAsItsNameSays`(`appRestartWithANewerSummarySkipsTheBaseline`의 재시작 단계에 저장이 생김) |
| `CaptureTracker.kt:127`을 `CaptureRunSession()`으로 되돌림 | `A.theTrackerClockAndPeriodId…`(주회 전투 시각) |
| `CaptureTracker.kt:83`을 시스템 시계로 되돌림 | 같은 테스트(`recordDroppedResponse` 시각) |
| `CaptureTracker.kt:183`을 시스템 시계로 되돌림 | 같은 테스트(`summary()`의 AP) |
| `AccountSummary`, `AccountDelta`가 빈 `userGame`을 건너뛰고 `tblUserGame`을 읽음 | `S.anEmptyUserGameTable…` (둘을 따로 확인) |
| `BattleGains`의 `tblUserGame` 되돌아가기 삭제 | `S.anEmptyUserGameTable…` |
| `BattleGains.isSupport`의 `booleanOrNull`을 글자 `"true"` 비교로 | `S.battleGainsTreatsTheFollowerFlag…` |
| 하니스 `written.sorted()`(저장 목록 정렬) 삭제 | `G` `theHarnessSortsHoldWhenTheCreationOrderIsNotTheSortedOrder` |
| 하니스 `outsideOpen`의 `sortedWith(entryOrder)` 삭제 | 같은 테스트 |
| 하니스 `outsideClosed`의 `sortedWith(entryOrder)` 삭제 | 같은 테스트 |
| `capture-c2/`에 짝 없는 `strayFlow.golden.jsonl`을 둠 | `G` `committedSyntheticGoldensMatchWhatTheHarnessProducesNow`(골든 파일 집합과 열 이름 집합이 같아야 함) |
| 한 열의 두 기간을 같은 초에 닫게 바꿈 | `G` `theGoldenDoesNotDependOnTheOrderTheFileSystemListsTheAccountFolders`(파일 목록 순서가 `outside-log.json`에 드러남) |

### 재시작 뒤의 순서 (받아들일 차이 후보)

- `CaptureAccounts.load`는 `File.listFiles()` 순서로 색인을 채웁니다(`CaptureAccounts.kt:108`). 재시작 뒤 `CaptureOutsideSession.load`, `closeAll`, `restoreResourceBaseline`, `migrateFolder`, `save`가 이 순서를 따릅니다.
- 그래서 재시작 뒤 앱 자신의 순서는 파일 시스템의 목록 순서에 달려 있고 고정되어 있지 않습니다: 화면에 보이는 열린 기간의 순서, 기간이 닫히는 순서, 같은 초에 끝난 두 게임 밖 로그 항목의 순서(`OutsideLogStore.add`가 `endedAt`로만 정렬하므로 동률은 닫힌 순서). Rust는 이 자리에서 다른 순서를 골라도 됩니다. 설계의 "알고 받아들인 차이"에 넣을 메모입니다. 운영 코드는 바꾸지 않았습니다.
- golden은 이 순서에 기대지 않게 적습니다: `outsideOpen`, `outsideClosed`, 저장 `written` 목록은 정렬해서 기록하고(`currentServers`, `resident`, `unsaved`, `pendingSaves`, `files`도 정렬), 합성 열 `twoServersRestartWithOpenPeriodsClosingAtDifferentSeconds`는 두 기간을 서로 다른 초에 닫아 `outside-log.json`이 동률에 기대지 않게 합니다.
- 정렬 자체는 `theHarnessSortsHoldWhenTheCreationOrderIsNotTheSortedOrder`가 직접 고정합니다. 합성 열 `twoServersSavedAndClosedInOneStep`(캡처가 꺼진 채 두 계정이 로그인하고 한 번의 저장이 둘을 씀, 두 기간이 한 단계에서 닫힘)를 계정 id를 맞바꿔(생성 순서가 정렬 순서와 달라짐) 돌려, 정규화 없이 `written`과 `outsideOpen`, `outsideClosed`가 정렬되어 있고 둘이 든 경우가 실제로 있는지 확인합니다. 정렬을 하나씩 지우면 실패합니다. 위 순서 테스트의 정규화는 id를 맞바꿔 순서가 뒤집히는 목록(`written`, `save`, `flush`, `resident`, `unsaved`, `pendingSaves`, `outsideOpen`, `outsideClosed`)만 정렬하고, `accounts`, `outsideLogEntries`, `sources` 같은 다른 배열의 순서는 그대로 비교합니다.
- 확인: `theGoldenDoesNotDependOnTheOrderTheFileSystemListsTheAccountFolders`가 같은 열을 계정 id를 맞바꿔(목록 순서가 뒤집힘) 돌리고, id를 되돌려 비교합니다(객체 키와 id 순으로 정렬된 목록만 정렬하고 `sha256`은 내용에 id가 있어 뺍니다. 내용은 `utf8`로 비교).

## 6. 녹화 재생

`FGA_CAPTURE_SAMPLES=build/captures/c1`로 `recordedFlowsReplayTheSameTwiceAndWriteGoldensOutsideTheRepository`를 돌렸습니다. 각 폴더를 두 번 돌려 golden이 글자까지 같은지 확인했습니다(다르면 실패, 결과 0건).

| 서버 | 폴더 | 응답 | 전달된 응답(2xx, 본문 있음) |
|---|---|---|---|
| KR | 5 | 135 | 135 |
| JP | 2 | 46 | 40 |

- 쓴 golden: 7개(폴더당 1개), 합계 76,824,919 바이트. 위치는 `build/c2-goldens/recorded/`(저장소 밖)입니다.
- 합성 golden: 15개, 합계 약 0.50 MB. `app/src/test/resources/capture-c2/`.
- 불안정한 폴더: 0.
