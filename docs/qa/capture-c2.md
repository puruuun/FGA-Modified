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

# 캡처 C2-1: 계정 상태 (Rust, 설계 0027)

- 설계: [0027](../design/0027-capture-rust.md) C2.2 경계 D, C2.4, C2.5, C2.8, C2.10 "C2-1", 추적 이슈 #952.
- `native/fga-capture`에 표 보관, 병합, `account-state.json` 쓰기와 읽기, 옛 상태 파일 판단, `AccountSummary`, 64 MB 상한을 넣었습니다. JNI는 아직 없습니다(C2-5).
- 운영 Kotlin은 바꾸지 않았습니다. Kotlin 쪽 변경은 테스트 전용입니다(하니스의 병합 기록, 단계 내보내기, PC 속도 테스트).
- 2026-12-09, owner 결정(#952): 루트의 옛 단일 파일 옮기기를 없앴습니다. 단일 파일 배치는 `feat/capture-tracker`에만 있었고(`1a3f5f0a7`, `313043ea7`로 계정 폴더로 바뀜), 번호가 붙은 첫 캡처 베타 1.8.0-beta.17(`eda89ae76`)과 정식 1.8.0은 이미 계정 폴더라 그 파일을 쓴 배포 빌드는 없습니다. Rust의 `legacy_root`, `root_decision`, `LegacyRoot`와 `root-single-file-*` 14건을 지우고(57건 → 43건) 폴더 사례 3건(`folder-without-summary-same-user-id-twice`, `folder-without-summary-numeric-user-id`, `folder-with-a-space-in-its-name-is-ignored`)을 더했습니다(43건 → 46건). 오늘의 수는 46건 중 27건 실행, 뒤 단계 19건, 명단 24개입니다. 새 사례의 가드 확인: `summary.rs`의 같은 id 허용 줄을 지우면 `same-user-id-twice`가, id를 문자열로만 받게 하면 `numeric-user-id`가 실패했고, 되돌렸습니다. 운영 Kotlin `CaptureAccounts.migrate(legacy)`는 C2-5에서 지웁니다. 남은 루트 파일은 건드리지 않습니다. 요약 없는 폴더(`migrateFolder`)와 `migrateLegacy` 플래그는 그대로입니다.
- 로컬 녹화(`build/captures/`)와 녹화 golden(`build/c2-goldens/`)은 커밋하지 않았습니다. 이 절에는 개수만 적습니다.

## 1. 모듈 배치

| 파일 | 하는 일 |
|---|---|
| `src/response.rs` | C1 해석 결과를 Kotlin 객체로 풀지 않고 그대로 넘기는 `ParsedResponse`(`replaced`, `updated`, `deleted`, `serverTime`, `replacesAccount`). C1의 golden 출력과 같은 파이프라인(`Finish` 트레이트)에서 만듭니다. |
| `src/canon.rs` | kotlinx 정규 JSON 텍스트를 다루는 도구: 값 끝 찾기, 배열·객체 훑기, 구조 비교(C2.5 2), `longOrNull`과 스트리밍 `decodeLong` 흉내, UTF-16 순서 비교, 정규 텍스트 검사(빠른 읽기 길). |
| `src/merge.rs` | 병합(C2.5 1~8). 결과 넷과 `newLogin`. |
| `src/state.rs` | `AccountState`(불변, `Send + Sync`), `writeTo`와 같은 바이트 쓰기, 임시 파일과 이름 바꾸기 한 번, 읽기(빠른 길과 정확한 길), 64 MB 상한. |
| `src/summary.rs` | `AccountSummary.from`, `atTime`, 게임 이름, 스냅숏 계정 id, 안전한 id 검사. |
| `src/legacy.rs` | 요약 없는 계정 폴더에 대한 판단을 값으로 돌려줍니다. 파일을 지우거나 옮기지 않습니다(경계 D: 경로와 색인은 Kotlin). |
| `src/lib.rs` | `parse_response`, `parse_response_with`. 기존 `parse`, `parse_detailed`, `parse_with`의 출력은 그대로입니다. |

## 2. C2-5가 부를 API

시간은 모두 호출하는 쪽이 줍니다(`now`, 초). 상태는 `Arc<AccountState>`로 나누는 불변 스냅숏입니다.

| 이름 | 돌려주는 것 |
|---|---|
| `parse_response(path, payload, enc)` | `Result<ParsedResponse, Refusal>`. 거절 코드는 C1과 같습니다. `ParsedResponse::held_bytes()`는 들고 있는 표 텍스트 바이트입니다. C2-2부터는 해석 때 뽑은 명단 입력과 진단의 실제 힙도 더합니다(아래 C2-2 6절). |
| `merge::merge(previous, &parsed, path, now, held_elsewhere)` | `Merged { result, new_login }`. `result`는 `Failure(Malformed \| TooLarge \| OutOfMemory)`, `NoState`, `Unchanged`, `Changed(Arc<AccountState>)`. `previous`는 Kotlin이 병합에 넘기는 상태와 같아야 합니다(`CaptureAccounts.kt:339`): `loadPrevious`(`!replacesAccount`)가 참이면 디스크에서 읽은 그 계정 상태(`stateOf`), 거짓이면 메모리에 올라와 있는 상태(`resident[id]`, 없으면 없음)입니다. 거짓일 때 늘 없음을 넘기면 상주 상태가 있는 계정의 응답에서 결과가 달라집니다(합성 열에 그런 단계가 4개 있음). `held_elsewhere`는 같은 계정이 따로 들고 있는 바이트로, 합이 64 MB를 넘으면 `TooLarge`입니다. |
| `merge::kind_of(path)` | `ApiKind`: `Account`(계정 경로, 병합하지 않음), `Login`, `Game`. |
| `AccountState::write_to(out)`, `to_bytes()` | Kotlin `AccountState.writeTo`와 같은 바이트. |
| `state::write_state_file(target, &state)` | `<이름>.tmp`에 쓰고 `rename` 한 번. fsync 없음. 실패는 `io::Error`. |
| `state::read_state_file(path)`, `read_state(bytes)` | `ReadState::Loaded(Loaded { state, dropped_other_tables })`, `Unreadable`, `TooLarge`. `TooLarge`면 상태를 열지 않으며, 지우는 판단도 하지 않습니다. |
| `AccountSummary::from(&state, now)` | `Result<AccountSummary, Malformed>`. |
| `AccountSummary::at_time(now)` | `Option<AccountSummary>`(최대 AP가 음수면 `None`, 아래 5절). |
| `summary::game_name(&state)`, `snapshot_id(&state)`, `safe_id(id)` | 게임 이름, 스냅숏 계정 id, 폴더 이름으로 써도 되는지. |
| `legacy::folder_without_summary(folder, name, now)` | `List(FolderAccount { state, summary, game_name, rewrite })` 또는 `Drop(Unreadable \| TooLarge \| IdDiffers)`. |

C2-5의 잠금 계획: 계정별 `Arc<AccountState>`를 `Mutex<HashMap>`에 세대 번호와 함께 둡니다. 잠금은 `Arc`를 복제하는 동안만 잡습니다. 순서는 늘 캡처 잠금 다음 Rust 잠금입니다.

## 3. 같음 확인

| 대상 | 테스트 | 결과 |
|---|---|---|
| C1 응답 corpus 전체를 `ParsedResponse`로 | `tests/c2_response.rs` | 2,398건, 다름 0 |
| 병합 corpus 본문 | `tests/c2_response.rs` | 168건, 다름 0 |
| 병합 corpus | `tests/c2_merge.rs` | 168건. `routing`이 `applied`인 151건을 병합(새 상태 118, 그대로 28, 상태 없음 5), 나머지 17건은 Kotlin도 병합하지 않는 경우. 다름 0 |
| 옛 파일 corpus | `tests/c2_old_files.rs` | 57건 중 36건 실행, 다름 0. 21건은 아래 뒤 단계 |
| calc `ap-recovery.json` | `tests/c2_calc.rs` | 137줄, 다름 0 |
| 합성 단계 열(Kotlin 내보내기) | `tests/c2_steps.rs` | 15열, 92단계, 바뀜 81, 초기화 1, 다름 0 |
| 녹화 단계 열(로컬, 커밋 안 함) | `tests/c2_steps.rs`, `FGA_C2_STEPS_DIR` | 7열(KR 5, JP 2), 96단계, 바뀜 91, 초기화 0, 다름 0 |
| 녹화 응답(로컬) | `tests/c2_response.rs`, `FGA_CAPTURE_SAMPLES` | 181건, 다름 0 |
| 빠른 읽기와 정확한 읽기 | `tests/c2_read_paths.rs` | 커밋된 상태 파일 364개(빠른 길 357), 무작위 변형 20,000회(빠른 길 9,001, 읽힘 8,405), 둘이 다름 0 |

옛 파일 corpus에서 뒤 단계로 미룬 21건:

| 단계 | 경우 |
|---|---|
| C2-2 (친구 명단) | `folder-with-summary-and-friends-before-grand-fields`, `folder-with-summary-and-friends-with-grand-fields` |
| C2-4 (게임 밖 기간) | `period-account-id-differs-from-the-folder`, `period-checkpoint-at-the-summary-time-is-restored`, `period-checkpoint-older-than-the-summary-is-not-restored`, `period-checkpoint-with-a-non-resource-table`, `period-checkpoint-with-card-tables`, `period-checkpoint-without-card-tables`, `period-checkpoint-without-state-file`, `period-duplicated-source`, `period-empty-delta-period-is-not-published`, `period-entry-with-script-flag`, `period-file-unknown-top-level-key`, `period-file-unreadable`, `period-file-without-an-account-summary-is-not-read`, `period-unknown-source-name-reads-as-other`, `period-unknown-source-name-with-path`, `period-with-logins`, `period-without-logins-and-script-fields`, `periods-and-warnings-of-several-accounts`, `periods-of-two-accounts` |

`c2_old_files`는 이 목록의 이름이 corpus에 모두 있는지도 확인합니다.

## 4. 단계 열 내보내기

- Kotlin `CaptureReplayHarness`에 `onMerge` 기록 고리를 더했습니다(테스트 전용). 응답마다 병합 직전 상태, 결과, `apply`, `newLogin`을 받습니다.
- `CaptureC2StepsExportTest`가 C2-0a의 합성 열 15개를 돌려 `native/fga-capture/tests/c2/steps/<열>.jsonl`로 씁니다(233 KB, `.gitattributes`는 `* -text`).
  - 첫 줄: `{"format":1,"flow":…,"full":…}`.
  - 다음 줄(응답 하나): `n`, `step`, `t`, `target`, `encoding`, `payload`(base64), `id`, `loadPrevious`, `previous`, `apply`, `newLogin`, `state`, `summary`.
  - `previous`: `null`(상태 없음), `"chain"`(그 계정의 마지막 상태, 즉 그 계정의 바로 앞 응답 줄이 남긴 상태), `{"reset": 상태 텍스트, "after": [단계 이름]}`(응답이 아닌 단계가 상태를 바꿨을 때. Rust는 이 텍스트에서 다시 시작합니다).
  - `state`: `{sha256, len, utf8}`(`full`이면 `utf8`이 있음) 또는 `null`.
- 초기화는 합성 열에서 1번입니다: `appRestartRestoresTheBaseline` 3번째 응답 앞(`tick`, `appStart`, `captureOn` 뒤, 재시작의 기준선 되돌리기).
- 확인 테스트: `committedStepsMatchWhatTheExporterProducesNow`(커밋된 파일이 지금 내보내기와 같음), `theSyntheticStepsHoldEveryReachableResultAndAReset`(상태 없음, 그대로, 바뀜, 초기화가 모두 있음. 병합 실패는 Kotlin 해석기를 거쳐서는 나오지 않아 Rust 단위 테스트와 `c2_cap`이 맡습니다).
- 다시 만드는 명령
  - 합성 열 다시 쓰기: `FGA_C2_STEPS_WRITE=1`로 `./gradlew :app:testCiUnitTest --tests '*CaptureC2StepsExportTest*'`.
  - 녹화 열: `FGA_CAPTURE_SAMPLES=build/captures/c1`, `FGA_C2_STEPS_OUT=build/c2-steps`로 같은 테스트, 그다음 `FGA_C2_STEPS_DIR=build/c2-steps`로 `cargo test -p fga-capture --test c2_steps`.
  - PC 속도: `FGA_C2_SPEED_OUT=build/c2-speed`로 `./gradlew :scripts:test --tests '*CaptureC2PcSpeedTest*'`, 그다음 `FGA_C2_SPEED_DIR=build/c2-speed`로 `cargo test -p fga-capture --release --test c2_speed -- --ignored --nocapture`.

## 5. 상한과 읽기 길

상한 테스트(`tests/c2_cap.rs`)

- 병합: 들고 있는 바이트와 `held_elsewhere`의 합이 상한을 넘으면 `Failure(TooLarge)`. 같으면 통과.
- 64 MiB 상태 파일: 표 텍스트가 상한과 같으면 읽힘, 한 바이트 넘으면 `TooLarge`. 빠른 길과 정확한 길 모두.
- `READ_LIMIT`(128 MiB)를 넘는 파일(`set_len`으로 만듦): 읽지 않고 `TooLarge`. 요약 없는 폴더는 `Drop(TooLarge)`이고, 파일은 그대로 남습니다.
- 메모리 위의 읽기 한도: 두 길 모두 `TooLarge`.
- 쓰기는 임시 파일을 거쳐 이름 바꾸기로 끝나고, 임시 파일이 남지 않습니다.
- `AccountState`, `ParsedResponse`, `Merged`가 `Send + Sync`.

읽기 길

- 빠른 길: 파일이 kotlinx가 쓴 정규 텍스트(공백 없음, 키 순서와 이스케이프가 `writeTo`와 같음, 중복 키 없음, 깊이 300 이하)이면 표 텍스트를 그대로 잘라 씁니다.
- 정확한 길: 그 밖에는 C1 테이프 해석기로 읽고 Kotlin의 규칙대로 다시 씁니다. `ReadOptions.exact`로 빠른 길을 끌 수 있고, `c2_read_paths`가 두 길의 결과를 견줍니다.

## 6. 알고 있는 차이

- (고침, #952 Gemini 검토 C) 읽기에서 같은 키가 두 번 이상 나오면 예전에는 테이프의 첫 자리와 마지막 값만 보아, 앞의 값이 잘못된 파일을 Kotlin과 다르게 읽었습니다(Kotlin은 앞의 잘못된 값도 거절). 이제 `state.rs` `read_tape`가 `write::occurrences`로 모든 나타남을 차례로 검사하고, 좋은 값이 여럿이면 Kotlin `LinkedHashMap`처럼 첫 자리에 마지막 값을 둡니다. 옛 파일 corpus에 `userGame` 두 번, `snapshotTime` 두 번, `tables` 두 번(앞이 잘못된 값) 세 건을 더했습니다(46건 → 49건).
- `snapshotTime`이 이스케이프가 든 따옴표 숫자(예: `"\u0031"`)이면 Rust는 받고, Kotlin의 스트리밍 `decodeLong`은 거절합니다.
- 상태 파일의 중첩이 400 가까이 되면 같음을 보장하지 않습니다.
- 128 MB를 넘는 파일은 읽지 않고 `TooLarge`입니다.
- 64 MB 상한 자체는 설계가 받아들인 차이입니다(Kotlin에는 상한이 없음).

Kotlin에서 이상해 보인 것(바꾸지 않음)

- `scripts/src/main/java/io/github/fate_grand_automata/scripts/capture/AccountSummary.kt:21-22`: `apAt`의 `coerceIn(0, max)`은 `max < 0`이면 예외를 던집니다. `from`은 최대 AP를 0 이상으로 자르므로 `from`으로 만든 요약에서는 나오지 않고, 저장된 요약을 읽어 `atTime`을 부를 때만 닿습니다. Rust `at_time`은 이때 `None`을 돌려줍니다.

## 7. 가드 확인

보호하는 줄을 바꿔 보고, 테스트가 실패하는 것을 확인한 뒤 되돌렸습니다.

| 바꾼 줄 | 실패한 테스트 |
|---|---|
| `merge.rs` 빈 `updated`가 표를 만드는 `\|\| existing.is_none()` 삭제 | `c2_merge` |
| `merge.rs` 행 키 `...Id` 정렬 삭제 | `merge` 단위 테스트 |
| `merge.rs` `new_login`을 늘 `false`로 | `c2_merge`, `c2_steps` |
| `merge.rs` 상한 검사 삭제 | `c2_cap` |
| `merge.rs` `deleted`의 행만 지우는 거름 삭제 | `c2_merge` |
| `summary.rs` AP의 `ceil`을 `floor`로 | `c2_calc` |
| `summary.rs` `userGame`과 `tblUserGame` 순서 바꿈 | `c2_merge` |
| `legacy.rs` `rewrite`를 늘 `false`로 | `c2_old_files` |
| `legacy.rs:34`의 `TooLarge`를 `Unreadable`로(2026-12-09, #970: 루트 쪽 `Delete` 행을 폴더 쪽으로 바꿈) | `c2_cap`(`c2_cap.rs:117`) |
| `state.rs` 빠른 길의 표 상한 검사 삭제 | `c2_cap` |
| `state.rs` 정확한 길의 표 상한 검사 삭제 | `c2_cap` |
| `state.rs` 메모리 위 읽기 한도 검사 삭제 | `c2_cap` |
| `state.rs` 쓰기에서 `serverTime` 빠뜨림 | `c2_merge` |
| `response.rs` `null` 서버 시각을 없음으로 바꾸는 줄 삭제 | `c2_response`, `c2_merge` |
| `canon.rs` 중복 키 검사 건너뜀 | `c2_read_paths` |
| `canon.rs` 대문자 16진 이스케이프를 정규로 받음 | `c2_read_paths` |
| `tests/c2/merge`의 `.next.json` 한 바이트 | `c2_merge` |
| `tests/c2/steps`의 `.jsonl` 한 바이트 | `c2_steps`, Kotlin `committedStepsMatchWhatTheExporterProducesNow` |
| `tests/c2/old-files`의 `after` 파일 한 바이트 | `c2_old_files` |
| `tests/c2/calc/ap-recovery.json` 한 바이트 | `c2_calc` |

# 캡처 C2-2: 친구 명단 (Rust, 설계 0027)

- 설계: [0027](../design/0027-capture-rust.md) C-8, C2.2 경계 D, C2.8, C2.10 "C2-2", 추적 이슈 #952.
- `native/fga-capture`에 라우팅 사실, `FriendRoster.update`와 같은 명단 갱신, `friends.json` 쓰기와 읽기, 친구 필드 진단을 넣었습니다. JNI는 아직 없습니다(C2-5).
- 경계 D: 어느 계정에 넣을지(`friendTarget`, `applyFriends`의 문, 색인과 `friendCount`)는 Kotlin이 계속 정합니다. Rust는 사실, 명단, 파일 바이트, 진단 바이트를 계산합니다. 시간은 호출하는 쪽이 주고 Rust는 시계를 읽지 않습니다.
- 운영 Kotlin은 바꾸지 않았습니다. Kotlin 쪽 변경은 테스트 전용입니다(corpus 생성기, 하니스의 명단 기록 고리, 단계 내보내기 형식 2, PC 속도 테스트, `app/build.gradle.kts`의 corpus 입력).
- 로컬 녹화(`build/captures/`)와 녹화 열(`build/c2-steps/`)은 커밋하지 않았습니다. 이 절에는 개수만 적습니다.

## 1. 모듈 배치

| 파일 | 하는 일 |
|---|---|
| `src/routing.rs` | `RoutingFacts { user_id, friend_owner, has_follower_info }`. `user_id`는 `OwnUserId::None \| One(id) \| Conflict`. 경로마다 Kotlin이 보는 `parsed.view`와 같은 범위에서 셉니다(아래). 행 수에 비례하는 할당을 하지 않습니다. |
| `src/roster.rs` | 명단 모델(`FriendRoster`, `RosterEntry`, `Friend`, `FriendSlot`, `FriendGrandSlot`, `FriendCe`, `BondEffect`), 해석 때 뽑는 입력(`FriendInput::Top \| Followers \| Refused`), `update`, `friends.json` 쓰기(기본값 빠뜨림)와 읽기(엄격한 형 해석, 중복 키는 나온 값마다 검사). |
| `src/friend_fields.rs` | 친구 필드 진단(`diagnostics/friend-fields.json`)을 해석 때 뽑아 두고, 호출하는 쪽이 준 서버와 시각으로 `recordFriendFields`와 같은 바이트를 만듭니다. |
| `src/meter.rs` | 해석 때 뽑는 명단 입력과 진단의 할당 계량기(`Meter`). 할당 전에 한도와 견주고, `try_reserve`로 할당합니다. 한도 `EXTRACT_LIMIT`(아래 6절). |
| `src/element.rs` | 테이프 읽기 도구: 필드 찾기(ABSENT 건너뜀), `contentOrNull`, `longOrNull`, Kotlin 공백, UTF-16 순서. |
| `src/response.rs` | `ParsedResponse`에 `facts`, `friends`, `friend_fields`를 더했습니다. `held_bytes`에 명단 입력과 진단의 실제 힙(용량 기준)이 들어갑니다. |
| `src/json.rs`, `src/write.rs` | 같은 키가 다시 나오면 테이프의 DEAD 항목에 키를 남깁니다(전에는 지움). `write::occurrences`가 객체의 값을 나온 순서대로 모두 줍니다. 기존 `entries`와 C1 출력은 그대로입니다(C1, C2 corpus 전체 다름 0). 중복 키가 많은 본문에서는 C1 테이프의 최대 크기가 늘어납니다(검증자가 잰 값: 트리 길, 29.4 MB 본문, 들고 있는 최대 5,971,602 → 35,538,252 바이트). 늘어도 같은 크기의, 키가 모두 다른 본문이 이미 쓰는 양을 넘지 않고, 운영의 `held_limit`은 `usize::MAX`라 거절이 바뀌는 경우는 없습니다. `stream.rs`(스트리밍 길, 291-297줄과 730-735줄 근처)는 여전히 `[DEAD][END]`로 키를 지웁니다. 그래서 `occurrences`는 `json::read`로 만든 테이프에서만 맞고, 엄격한 `friends.json` 읽기에서만 씁니다. |
| `src/lib.rs` | `Options.extract_limit`(기본 `EXTRACT_LIMIT`). |

Kotlin이 보는 범위(`parsed.view`)와 사실

- 일반 경로: 자기 표만 든 view. `friendOwner`와 `hasFollowerInfo`는 셈하지 않습니다(Kotlin view에 `tblFriend`, `userFollower`가 없으므로 늘 없음, 거짓).
- `follower/list`: 본문 전체. `battle/result`: `cache.updated.userFollower`가 들어감.
- `friend/top`(`FriendTopStream`): `tblFriend`, `otherUserGame`, 자기 표는 `{"userId": 문자열}`로 줄어든 행(공백 아닌 것, 중복 없음), 원시값이면 `serverTime`.
- 로그인: `cache.replaced.userGame`만.

## 2. C2-5가 부를 API

| Rust | 대신하는 Kotlin |
|---|---|
| `parse_response(path, payload, enc)?.facts.user_id` | `AccountRouting.bodyUserId(target, parsed.view)`(`Conflict`는 `AccountRouting.CONFLICT`) |
| `.facts.friend_owner` | `AccountRouting.friendOwner(parsed.view)` |
| `.facts.has_follower_info` | `FriendRoster.hasFollowerInfo(parsed.view)` |
| `.replaces_account`(기존) | `parsed.replacesAccount` |
| `roster::update(previous, &parsed, now, allow_new, held_elsewhere)` | `FriendRoster.update(previous, path, body, now, allowNew)`와 `next == null \|\| next == previous` 판단(`CaptureAccounts.kt:293-294`). 결과는 `NoChange`, `Changed(Changed { roster, friend_count, updated_at, held_bytes })`, `Failure(TooLarge \| OutOfMemory)`. |
| `roster::write_friends_file(target, &roster)` | `writeRoster`(`CaptureAccounts.kt:178-181`). `.tmp`에 쓰고 `rename` 한 번, fsync 없음. |
| `roster::read_friends_file(path)`, `read_friends(bytes)` | `roster(id)`(`CaptureAccounts.kt:172-176`, `FriendRoster.fromStream`). `Loaded(roster)`, `Unreadable`, `TooLarge`. |
| `friend_fields::diagnostic_bytes(&parsed, server, now)`, `write_diagnostic(capture_root, bytes)` | `recordFriendFields(target, body, now)`(`CaptureAccounts.kt:184`). 쓸 것이 없거나 추출이 한도에서 거절되면 `None`. |

`update`의 실패

- `TooLarge`: 새 명단의 파일 바이트와 `held_elsewhere`의 합이 64 MB(C2.8)를 넘을 때, 또는 해석 때 명단 입력 추출이 한도에서 거절됐을 때(`FriendInput::Refused`).
- `OutOfMemory`: 해석 때 명단 입력 추출에서 `try_reserve`가 실패했을 때.
- 거절된 `follower/list`나 `battle/result` 입력이라도 이전 명단이 없으면 Kotlin처럼 `NoChange`입니다(Kotlin은 이때 병합하지 않음).

`applyFriends`의 문(경로, 계정 확인, `friendCount == null`이면 `friend/top`만, `allowNew = ownId != null`)은 Kotlin에 남습니다. `previous`는 Kotlin처럼 `friendCount`가 있을 때만 읽은 명단을 넘깁니다.

## 3. corpus 형식과 수

- 생성기: `app/src/test/java/io/github/fate_grand_automata/capture/CaptureC2FriendCorpusTest.kt`. `FGA_C2_CORPUS_WRITE=1`이면 `native/fga-capture/tests/c2/friends/`를 다시 쓰고, 확인 테스트 `corpusMatchesTheKotlinFriendRoster`가 늘 다시 만들어 커밋된 파일과 견줍니다. `app/build.gradle.kts`가 폴더를 테스트 입력(`fga.captureC2Friends`)으로 잡습니다. `.gitattributes`는 `* -text`.
- `update/<이름>.*`(110건): `meta.json`(`target`, `now`, `allowNew`, `covers`), `body`, `prev.json`(43건), `golden.json`(`parse`, `facts`, `previous` = `none \| unreadable \| loaded`, `update` = `"noChange"` 또는 `{result, friendCount, updatedAt}`, `diagnostic`), `next.json`(66건), `diag.json`(84건).
- `read/<이름>.*`(64건): `json`, `golden.json`(`readable`, `friendCount`, `updatedAt`), `written.json`(읽힌 24건, 다시 쓴 바이트).
- 합계 676개 파일(`.gitattributes` 포함), 207,999 바이트.

## 4. 같음 확인

| 대상 | 테스트 | 결과 |
|---|---|---|
| 갱신 corpus | `tests/c2_friends.rs` | 110건(거절 4, 바뀜 66, 바뀜 없음 40, 진단 84). 사실, 갱신 결과, 다음 명단 바이트, `held_bytes`와 바이트 길이, 쓰고 다시 읽기, 임시 파일 남지 않음, 진단 바이트와 파일. 다름 0 |
| 읽기 corpus | `tests/c2_friends.rs` | 64건(읽힘 24). 읽힘 여부, 수, 시각, 다시 쓴 바이트, `held_bytes`. 다름 0. 중복 키 경우 24건(처음 2건, 1차 수정 18건, 2차 수정 4건)을 Kotlin 답으로 확인: 앞 값이 잘못됨, 세 번 중 가운데가 잘못됨(친구 필드와 칸 필드), 모르는 키(앞에만, 뒤에만), 빠진 필수 필드, `null`, 목록과 맵이 합쳐지지 않음, 같은 친구 키에 다른 `userId`, 템플릿을 따르는 두 번째 칸의 중복 |
| 병합 corpus의 라우팅 사실 | `tests/c2_friends.rs` | 168건 중 Kotlin이 해석한 164건(고정), 다름 0. 건너뛰는 4건의 이름도 고정: `ordinary-body-not-an-object-is-refused`, `q7-login-nid-array-before-success-row-throws`, `q7-login-nid-object-before-success-row-throws`, `q7-login-rescode-object-on-login-row-throws` |
| 옛 파일 corpus | `tests/c2_old_files.rs` | 46건 중 27건 실행, 19건 뒤 단계. 계정마다 `friends.json`을 읽은 명단 24개를 golden `roster`와 견줌, 요약 없는 폴더는 `friendCount`, `friendUpdatedAt`도. 다름 0 |
| 합성 단계 열 | `tests/c2_steps.rs` | 15열, 93줄, 병합 92단계(바뀜 81, 초기화 1), 명단 줄 11(`battle/result` 9, `follower/list` 1, `friend/top` 1, 명단 바뀜 3, 진단 4). 다름 0 |
| 녹화 단계 열(로컬, 커밋 안 함) | `tests/c2_steps.rs`, `FGA_C2_STEPS_DIR` | 7열, 99줄, 병합 96단계(바뀜 91), 명단 줄 23(`battle/result` 8, `follower/list` 12, `friend/top` 3, 명단 바뀜 5, 진단 23). 다름 0 |

옛 파일 corpus에서 이번에 실행하게 된 것: `folder-with-summary-and-friends-before-grand-fields`, `folder-with-summary-and-friends-with-grand-fields`. `LATER_STEPS`에는 C2-4(게임 밖 기간)의 19건이 남았습니다. `ran + later == 46`은 그대로 고정합니다.

## 5. 단계 열 내보내기(형식 2)

- `CaptureReplayHarness`에 `onRoster` 기록 고리를 더했습니다(테스트 전용). `friend/top`, `follower/list`, `battle/result` 응답마다 view, `replacesAccount`, `friendTarget` 결과, 갱신 전 `friendCount`와 `friends.json` 바이트, `applyFriends`가 바꿨는지, 갱신 뒤 바이트와 `friendCount`, `friendUpdatedAt`, 이 응답이 쓴 진단 바이트를 받습니다. 진단은 `recordFriendFields` 전에 파일을 치우고, 쓰지 않았으면 되돌려 놓습니다.
- 줄 형식: 첫 줄 `{"format":2,…}`. 응답 줄에 병합 필드(병합이 있을 때)와 `roster`가 붙습니다. `roster`: `facts`, `target`, `friendCountBefore`, `previous`(`null`, `"chain"`, `{"reset": 텍스트}`), `changed`, `friends`, `friendCount`, `friendUpdatedAt`, `diagnostic`(`{sha256, len, utf8}` 또는 `null`).
- Rust는 계정마다 명단 사슬을 이어 갑니다. Kotlin의 문을 그대로 따라 `friend/top`이거나(`friendCountBefore`가 있고 `has_follower_info`)일 때만 갱신하고, `allow_new`는 `user_id`가 `One`일 때입니다.
- 고정한 수: 15열, 93줄, 병합 92단계, 명단 줄 11.

## 6. 상한과 해석 때 추출 한도

해석 때 추출(설계 C-8, C2.8)

- 명단 입력(`FriendInput`)과 진단(`FriendFields`)은 해석 때 테이프에서 뽑습니다. 크기가 입력에 따라 커지는 할당은 모두 `Meter`를 거칩니다: 할당하기 전에 바이트를 세어 한도와 견주고, `Vec`은 `try_reserve_exact`, 해시 표는 `try_reserve`로 늘립니다. 세는 값은 늘기만 합니다(임시 할당과 버린 값도 포함).
  - `Vec`과 바이트 문자열은 용량 × 항목 크기로 정확히 셉니다. 해시 표는 hashbrown 배치를 어림해 버킷 수 × (항목 크기 + 1)로 셉니다.
  - 정렬은 `sort_unstable_by`라 임시 버퍼가 없습니다. 정렬하는 키는 그 자리에서 서로 다르므로(테이프 객체의 키, 해시 맵의 키) 안정 정렬과 출력이 같습니다. 바꾼 뒤 갱신과 읽기 corpus, 단계 열이 그대로 다름 0입니다.
- `Meter`를 거치지 않는 것
  - 크기가 고정된 `Arc` 상자: 친구 항목마다 `Arc<RosterEntry>`(세기는 하지만 할당 자체는 실패할 수 없음), `ParsedResponse`의 `Arc<FriendInput>`과 `Arc<FriendFields>` 하나씩(`held_bytes`에는 들어감). 안정 Rust에는 실패 가능한 `Arc` 할당이 없습니다.
  - 라우팅 사실(`routing.rs`): 행마다 id 하나를 잠깐 복사하고, 동시에 살아 있는 것은 id 몇 개뿐입니다. 행 수에 비례하는 할당은 없습니다.
  - 진단 바이트(`FriendFields::to_bytes`): 계량기 밖이지만 아래처럼 정확한 길이를 먼저 세어 한도로 막고 `try_reserve_exact`로 할당합니다.
  - 해석 뒤 `update`의 병합(`merge_followers`)과 명단 파일 쓰기는 해석 때 추출이 아닙니다. 이전 명단과 입력에 비례하고, 결과는 C2.8 상한으로 판단합니다.
- 한도 `EXTRACT_LIMIT` = C1 출력 한도 `MAX_OUTPUT`(64 MiB). 명단 입력과 진단이 따로 씁니다.
  - 이유: 실제 입력은 본문의 약 1배입니다(합성 `friend/top` 6,000명 13,014,183 바이트 → 입력 힙 10,805,592 바이트, 0.83배; `follower/list` 42,735 바이트 → 43,980 바이트). 본문 상한 32 MiB의 두 배라 실제 응답은 닿지 않습니다. 이 입력으로 만든 명단은 어차피 C2.8 상한(64 MB)을 지나야 저장되므로, 같은 크기를 쓰면 한 단위로 읽힙니다.
  - 부풀리는 본문의 비율(한도 없이 잰 값): `{"svtId":1}` 칸 50만 개의 `follower/list` 6,000,163 바이트 → 97,304,474 바이트(16배), `{"userId":"n"}` 친구 40만 명의 `friend/top` 7,889,081 바이트 → 101,572,140 바이트(13배). 한도가 없으면 32 MB 본문이 수백 MB까지 갑니다.
- 한도를 넘거나 할당이 실패하면 그 추출만 버립니다.
  - 명단 입력은 `FriendInput::Refused { failure: TooLarge | OutOfMemory }`가 되어 `update`가 `Failure`를 돌려줍니다.
  - 진단은 없음(`None`)이 됩니다.
  - 상태 구역(`sections`), `response_text`, 사실, `replacesAccount`, 병합 결과는 그대로입니다. 테스트가 한도 없는 해석과 견줘 고정합니다.
- `ParsedResponse::held_bytes()`와 `FriendInput::held_bytes()`는 들고 있는 값의 실제 힙을 용량 기준으로 셉니다(칸의 `skills`, `appends`, 해시 집합, `Arc` 포함). 저장 명단의 `held_bytes`는 C2.8 상한과 같은 기준인 파일 바이트입니다.
- 진단 바이트의 한도 `DIAGNOSTIC_LIMIT` = `MAX_OUTPUT`(64 MiB).
  - 진단에 든 키는 계량기 안에 있지만, 쓸 때 제어 문자는 `\u00XX`(6바이트)가 되어 최대 약 6배로 커집니다.
  - 그래서 `write::emit`과 `FriendRoster::to_bytes`처럼 이스케이프를 넣은 정확한 길이를 먼저 셉니다. 한도를 넘거나 `try_reserve_exact`가 실패하면 `None`(진단 없음)이고, 다른 것은 바뀌지 않습니다.
  - 한도는 C1 출력 한도와 같게 했습니다. 실제 진단은 작습니다(합성 corpus와 단계 열에서 가장 큰 것이 706 바이트).
  - 재현 모양: 첫 `otherUserGame` 행에 1,000바이트짜리 0x01 키 3만 개를 넣은 `friend/top` 30,288,961 바이트. 추출은 30,925,562 바이트로 한도 안이지만, 진단은 180,229,065 바이트가 되어 버립니다.

`tests/c2_cap.rs`에 더한 것

- 갱신: 명단 바이트와 `held_elsewhere`의 합이 상한과 같으면 통과, 한 바이트 넘으면 `Failure(TooLarge)`. 바뀌지 않는 응답은 상한과 관계없이 `NoChange`.
- 읽기: 들고 있는 바이트가 상한을 넘으면 `TooLarge`. `READ_LIMIT`을 넘는 파일은 열지 않고 `TooLarge`, 없는 파일은 `Unreadable`.
- `an_amplifying_support_list_is_refused_before_the_limit_and_keeps_its_state_and_facts`, `an_amplifying_friend_list_is_refused_before_the_limit_and_keeps_its_state_and_facts`: 위의 부풀리는 본문이 기본 한도에서 `Refused(TooLarge)`이고, 한도 없는 해석과 구역, 사실, 병합 결과가 같음. 이전 명단이 있으면 `Failure(TooLarge)`, 지원 목록에 이전 명단이 없으면 `NoChange`.
- `a_refused_extraction_drops_the_roster_input_and_the_diagnostic_but_nothing_else`: 작은 한도(10,000)에서 두 경로 모두 명단 입력과 진단만 빠지고 나머지는 같음.
- `a_diagnostic_that_escapes_past_the_limit_is_dropped_and_the_roster_input_stays`: 위 재현 본문. 추출은 한도 안, 진단 바이트는 한도를 넘어 `None`, 명단 입력과 구역은 그대로.
- `a_diagnostic_at_its_limit_is_written_and_one_byte_more_is_not`: 진단 길이와 같은 한도는 통과, 한 바이트 작으면 `None`.
- `roster.rs` 단위 테스트 `a_failed_allocation_in_the_extraction_is_out_of_memory_for_the_roster`: 불가능한 크기의 할당이 `Over::OutOfMemory`이고, 명단 입력은 `Refused(OutOfMemory)`, `update`는 `Failure(OutOfMemory)`.
- `FriendRoster`, `RosterUpdate`가 `Send + Sync`.

## 7. 알고 있는 차이

- 64 MB 상한(갱신과 읽기), 해석 때 추출 한도, 진단 바이트 한도, `READ_LIMIT`을 넘는 파일의 `TooLarge`는 설계가 받아들인 차이입니다(Kotlin에는 상한이 없음). 예를 들어 위 재현 본문에서 Kotlin `recordFriendFields`는 180 MB 진단 파일을 쓰고, Rust는 쓰지 않습니다.
- `friends.json`의 중복 키는 이제 Kotlin과 같이 나온 값마다 검사하고 마지막 값을 씁니다(읽기 corpus 24건). 알려진 차이는 없습니다.

Kotlin에서 이상해 보인 것(바꾸지 않음, Rust도 같게 맞춤)

- `scripts/src/main/java/io/github/fate_grand_automata/scripts/capture/FriendRoster.kt:79`: 짝 없는 surrogate가 든 이름은 `?`로 쓰입니다(특이 동작 22). 그래서 파일에서 다시 읽은 명단은 쓰기 전 명단과 이름이 다릅니다. corpus `top-name-with-a-lone-surrogate`(Rust 테스트는 다시 읽은 명단을 다시 쓴 바이트로 견줍니다).
- `app/src/main/java/io/github/fate_grand_automata/capture/CaptureAccounts.kt:294`: 명단 비교가 순서를 보지 않아, 같은 친구들이 다른 순서로 오면 "바뀜 없음"이고 파일은 옛 순서를 지킵니다.
- `FriendRoster.kt:116`: `otherUserGame`이 비었으면 친구 0명 명단이 되어 기존 명단을 지우고, 행이 있는데 `userId`가 하나도 없으면 바뀜 없음입니다.
- `FriendRoster.kt:172`: 지원 목록 병합은 `updatedAt`을 그대로 두어, 병합으로 바뀌어도 `friendUpdatedAt`이 앞으로 가지 않습니다.
- `FriendRoster.kt:124`, `:149`, `:181`, `:187-198`, `:208`, `:213`: `Long`을 `toInt()`로 자릅니다(범위 밖 값은 감김).
- `CaptureAccounts.kt:232-233`: 진단의 숫자 키를 글자 순서로 정렬합니다(특이 동작 20, `"10"`이 `"2"` 앞).

## 8. 가드 확인

보호하는 줄을 바꿔 보고, 테스트가 실패하는 것을 확인한 뒤 되돌렸습니다.

| 바꾼 줄 | 실패한 테스트 |
|---|---|
| `routing.rs` 로그인이 `replaced.userGame`만 보는 범위를 모든 표로 | `c2_friends` |
| `routing.rs` `friendOwner`를 `friend/top`, `follower/list` 밖에서도 셈 | `c2_friends` |
| `routing.rs` `friend/top`의 자기 id를 `entries` 대신 `live`로 훑음 | `c2_friends` |
| `routing.rs` `tblFriend` 행이 두 개 미만이면 없음(`< 2`를 `== 0`으로) | `c2_friends`(이를 위해 `facts-friend-owner-one-self-row-is-not-enough`를 더함) |
| `response.rs` 로그인을 `Shape::Tables`로 | `c2_friends` |
| `routing.rs` `followerInfo`의 `type == 1`을 아무 숫자로 | `c2_friends` |
| `roster.rs` 같은 친구 행의 마지막 값을 첫 위치에 두는 줄 삭제 | `c2_friends` |
| `roster.rs` 칸 중복 제거를 덱만으로(`classId` 무시) | `c2_friends`(이를 위해 같은 덱 다른 클래스 경우 `top-slots-with-the-same-deck-and-another-class-are-kept`를 더함) |
| `roster.rs` 명단 비교가 순서를 봄 | `c2_friends` |
| `roster.rs` 친구 요청 상태 `1 \| 2`를 `1`만 | `c2_friends` |
| `roster.rs` `allow_new` 검사 끔 | `c2_friends` |
| `roster.rs` 기본값 `appends`를 늘 씀 | `c2_friends` |
| `roster.rs` 읽기에서 모르는 키를 받음 | `c2_friends` |
| `roster.rs` 읽기의 `true` 대소문자 무시를 끔 | `c2_friends` |
| `roster.rs` 읽기에서 `grandSlots`를 버림 | `c2_old_files` |
| `roster.rs` 읽기의 최상위, 친구 맵을 나온 값마다가 아니라 마지막 값만(`occurrences`를 `live`로) | `c2_friends`(각각) |
| `roster.rs` 읽기에서 중복 친구 키를 첫 위치에 두지 않고 뒤에 더함 | `c2_friends` |
| `json.rs` 중복 키의 DEAD 항목에서 키를 지움(두 곳: 스칼라 빠른 길, `dedupe`) | `c2_friends`(각각. 빠른 길은 `duplicate-field-in-a-second-similar-slot`이 탐) |
| `roster.rs` 갱신 상한 검사 끔 | `c2_cap` |
| `roster.rs` 읽기 상한 검사 끔 | `c2_cap` |
| `meter.rs` 한도 검사 끔 | `c2_cap` |
| `roster.rs` 추출 거절 `TooLarge`를 `OutOfMemory`로 | `c2_cap` |
| `roster.rs` 거절된 입력의 갱신을 `NoChange`로 | `c2_cap` |
| `roster.rs` 이전 명단 없는 지원 목록의 `NoChange`를 뺌 | `c2_cap` |
| `friend_fields.rs` 진단 추출의 한도를 없앰 | `c2_cap` |
| `friend_fields.rs` 진단 바이트의 한도 검사를 없앰 | `c2_cap` |
| `friend_fields.rs` 진단 바이트 한도의 `<=`를 `<`로 | `c2_cap` |
| `roster.rs` 할당 실패 `OutOfMemory`를 `TooLarge`로 | `roster` 단위 테스트 |
| `meter.rs` `try_reserve_exact` 실패를 `TooLarge`로 | `roster` 단위 테스트 |
| `friend_fields.rs` 진단 키를 숫자 순서로 정렬 | `c2_friends` |
| `friend_fields.rs` `grandValues`의 `"0"`, `"1"` 시작값 삭제 | `c2_steps` |
| `tests/c2/friends`의 `.next.json` 한 바이트 | `c2_friends`, Kotlin `corpusMatchesTheKotlinFriendRoster` |
| `tests/c2/steps`의 `roster.changed` 한 값 | `c2_steps`, Kotlin `committedStepsMatchWhatTheExporterProducesNow` |
| `tests/c2/steps`의 `roster.facts` 한 값 | `c2_steps` |
| `tests/c2/old-files`의 `golden.json` 명단 키 한 바이트 | `c2_old_files` |

- 처음 고른 단계 열 바이트(`friendCountBefore` `null`→`0`, 첫 `friend/top` 줄)는 그 줄에서 갱신이 늘 불리고 이전 명단이 없어 결과가 같으므로 테스트가 실패하지 않았습니다. 결과를 바꾸는 값(`changed`, `facts`)으로 다시 확인했습니다.
- `json.rs`의 빠른 길은 처음에는 corpus가 타지 않아 가드가 통과했습니다. 템플릿을 따르는 두 번째 칸의 중복 경우를 corpus에 더한 뒤 실패를 확인했습니다.

다시 만드는 명령

- corpus: `FGA_C2_CORPUS_WRITE=1`로 `./gradlew :app:testCiUnitTest --tests '*CaptureC2FriendCorpusTest.writeCorpus'`.
- 단계 열: C2-1과 같습니다(`FGA_C2_STEPS_WRITE=1`, 녹화는 `FGA_CAPTURE_SAMPLES`, `FGA_C2_STEPS_OUT`, `FGA_C2_STEPS_DIR`).
- PC 속도: `FGA_C2_SPEED_OUT=build/c2-friend-speed`로 `./gradlew :app:testCiUnitTest --tests '*CaptureC2FriendSpeedTest' --rerun`, 그다음 `FGA_C2_SPEED_DIR=build/c2-friend-speed`로 `cargo test -p fga-capture --release --test c2_speed rust_friend_times -- --ignored --nocapture`. 결과는 [capture-c2-speed.md](capture-c2-speed.md) "PC (C2-2)".

# 캡처 C2-3: 주회 세션과 전투 결과 (Rust, 설계 0027)

- 설계: [0027](../design/0027-capture-rust.md) C2.2 경계 D, C2.8, C2.10 "C2-3", 추적 이슈 #952.
- `native/fga-capture`에 `CaptureRunSession`(`start`, `setRunning`, `collect`, `finish`, `stopCollection`, `discard`, `collectingFor`, `battle/setup` 퀘스트 id), `BattleGains.parse`, `RunGains`의 `start`, `add`, `finish`, `CapturedBattle.parse`를 옮겼습니다. 전투 기록에 쓰는 바이트(`withRunCount`, `summarized`, 전투 상세 목록)도 만듭니다. JNI와 Kotlin 어댑터(C2-5), 게임 밖 기간(C2-4)은 시작하지 않았습니다.
- 경계 D: 경로와 서버는 Kotlin이 `CaptureNames.path(target)`, `CaptureNames.server(target)`로 계산해 넘깁니다. 라우팅된 계정 id(`response.id`)도 Kotlin이 넘깁니다. 상태는 C2-1의 `Arc<AccountState>`를 그대로 함께 씁니다(복사하지 않음). 시간은 호출하는 쪽이 주고 Rust는 시계를 읽지 않습니다.
- 운영 Kotlin은 바꾸지 않았습니다. Kotlin 쪽 변경은 테스트 전용입니다(전투 corpus 생성기, 하니스의 주회 기록 고리, 단계 내보내기 형식 3, PC 속도 테스트, `app/build.gradle.kts`의 corpus 입력 `fga.captureC2Battles`).
- 로컬 녹화(`build/captures/`)와 녹화 열(`build/c2-steps/`)은 커밋하지 않았습니다. 이 절에는 개수만 적습니다.

## 1. 모듈 배치

| 파일 | 하는 일 |
|---|---|
| `src/battle.rs` | 해석 때 테이프에서 뽑는 전투 입력 `BattleInput`(합친 드롭과 QP, `CapturedBattle`용 드롭 맵, `oldUserGame`의 `exp`, `oldUserSvtCollection` 행, `oldUserSvt`의 `(id, svtId)`, 덱 행)과 `BattleRead::Result \| Refused(Over)`. `response[0].success`가 객체일 때만 만듭니다. 할당은 모두 `Meter`를 거칩니다. 첫 위치와 마지막 값을 지키는 순서 맵 `Ordered`도 여기 있습니다. |
| `src/gains.rs` | `BattleGains`, `RunGains`, `battle_gains`, 덱의 서번트 찾기(`Deck`), 보유 수(`userItem`), 실패 `BattleFailure`, Kotlin과 같은 JSON 바이트 쓰기(`bounded`: 세고, 한도와 견주고, `try_reserve_exact`). |
| `src/captured.rs` | `CapturedBattle`, `CapturedBond`, `captured_battle`. 슬롯은 최대 5개라 크기가 입력에 따라 커지는 할당은 덱 행 참조 목록과 `Deck`뿐입니다. |
| `src/run.rs` | `RunSession`(Kotlin `CaptureRunSession`과 같은 상태와 전이), `Responded`, `setup_quest`. |
| `src/rows.rs` | 정규 표 텍스트와 테이프에서 행, 필드, `longOrNull`, `booleanOrNull`을 읽는 도구. |
| `src/response.rs` | `ParsedResponse.battle: Option<Arc<BattleRead>>`. `battle/result` 경로에서만 채웁니다. `held_bytes`에 들어갑니다. |
| `src/meter.rs` | `map_heap`(해시 맵의 힙 어림)을 더했습니다. |

값은 해석 결과에서 읽습니다. 갱신 표(`cache.updated`의 `userGame`, `tblUserGame`, `userSvtCollection`, `userQuest`, `battle`, `userBattle`)는 `sections.updated`의 정규 텍스트에서, `success` 아래 값은 해석 때 뽑아 둔 `BattleInput`에서, 이전 상태는 `AccountState`의 표 텍스트에서 읽습니다. Kotlin이 보는 view(`CaptureView`)와 Rust 해석의 선택 범위는 같습니다.

## 2. C2-5가 부를 API

| Rust | 돌려주는 것 | 대신하는 Kotlin |
|---|---|---|
| `run::RunSession::new()` | 빈 세션(전투 목록 상한 `RUN_LIMIT`) | `CaptureRunSession()`(시계 인자는 없어지고 `collect`가 `now`를 받음) |
| `.start(vpn_running, state, current_id, server)` | `Result<(), BattleFailure>` | `start(vpnRunning, state, currentId, server)`(`CaptureTracker.kt:276-280`) |
| `.set_running(value, state)` | `Result<(), BattleFailure>` | `setRunning(value, state)` |
| `.respond(path, server, &parsed, previous, next, routed_id, now)` | `Responded { delivered: Option<Option<CapturedBattle>>, failure: Option<BattleFailure> }` | `runSession.collect(...)`와 전달 조건, `battleInbox.add(CapturedBattle.parse(...))`(`CaptureTracker.kt:259-263`). `delivered`가 `Some`이면 그 값(없음 포함)을 받은편지함에 넣습니다. |
| `.collect(path, server, &parsed, previous, next, routed_id, now)` | `Result<(), BattleFailure>` | `collect(target, body, previous, next, routedId)`(전달 없이) |
| `.delivers(path, server, routed_id)` | `bool` | `path == "battle/result" && collectingFor(id) && (expectedServer == null \|\| server == expectedServer)` |
| `.finish(state)` | `Result<Option<RunGains>, BattleFailure>` | `finish(state)`(`CaptureTracker.kt:285-299`) |
| `.stop_collection(state)`, `.discard()` | 없음 | `stopCollection`, `discard` |
| `.collecting_for(id)`, `.expected_server()`, `.account_id()` | `bool`, `Option<&str>` | 같은 이름의 속성 |
| `gains::battle_gains(&parsed, previous, now)` | `Result<Option<BattleGains>, BattleFailure>` | `BattleGains.parse(body, previous, now)` |
| `captured::captured_battle(&parsed, previous)` | `Result<Option<CapturedBattle>, BattleFailure>` | `CapturedBattle.parse(body, previous)` |
| `gains::RunGains::start(state)`, `.add(battle)`, `.finish(end)` | `Result<RunGains>`, `Result<()>`, `Result<RunGains>` | `RunGains.start`, `add`, `finish` |
| `.with_run_count(times_ran)`, `.summarized()` | `Result<RunGains>` | `withRunCount`, `summarized` |
| `RunGains::to_kotlin_json()`, `.detail_json()`, `BattleGains::to_kotlin_json()` | `Result<Vec<u8>>` | `BattleLogStorage`의 `Json { ignoreUnknownKeys = true }` 인코딩(기본값 빠뜨림, `Map<Long, …>` 키는 문자열, `Set`은 배열, `fruitUsed`의 없음은 `null`). 상세 파일은 `writeDetail`의 목록, 색인은 `BattleLogEntry`의 `gains` 부분 |

실패와 C2-5의 연결

- `BattleFailure::OutOfMemory` → `CaptureDropReason.OutOfMemory`, `TooLarge` → `TooLarge`, `Malformed` → `HandlerFailure`(`guardedCapture`, `CaptureTracker.kt:356-364`).
- `respond`는 병합이 끝난 뒤 부릅니다. 실패해도 상태는 이미 반영돼 있고, C2-5는 처리 실패로 기록하면 됩니다. Kotlin에서 `collect`가 던질 때처럼 세션의 끝 상태는 움직이지 않습니다(`account_id`는 Kotlin처럼 먼저 정해짐).
- 전달은 수집 실패와 따로 판단합니다. Kotlin이 전달하는 전투 결과는 Rust 쪽 상한(아래 6절의 run 상한)에 걸려도 전달됩니다(완료 기준 3). 테스트 `a_run_over_its_cap_refuses_the_battle_but_still_delivers_it_and_keeps_the_run`.
- `finish`가 실패하면 세션은 Kotlin처럼 버리지 않고 남습니다(`CaptureRunSession.kt:59-63`에서 던지면 `discard()`에 닿지 않음). C2-5는 이것을 `captureSafely("recordBattleExit")` 안의 예외로 바꿔 그 전투 기록 항목을 버립니다(`ScriptManager.kt:164-173`).

## 3. corpus 형식과 수

- 생성기: `app/src/test/java/io/github/fate_grand_automata/capture/CaptureC2BattleCorpusTest.kt`. `FGA_C2_CORPUS_WRITE=1`이면 `native/fga-capture/tests/c2/battles/`를 다시 쓰고, 확인 테스트 `corpusMatchesTheKotlinBattleResults`가 늘 다시 만들어 커밋된 파일과 바이트로 견줍니다. `caseNamesAreUniqueAndEveryKindHappens`는 이름이 겹치지 않는지, 결과 종류가 모두 나오는지, 특이 동작 9~15(13 제외)가 다 들었는지 봅니다. `app/build.gradle.kts`가 폴더를 테스트 입력(`fga.captureC2Battles`)으로 잡습니다. `.gitattributes`는 `* -text`. 값은 모두 합성입니다.
- `cases/<이름>.*`(134건): `meta.json`(`target`, `path`, `server`, `now`, `covers`), `body`, `prev.json`(50건, Kotlin `AccountState.writeTo` 바이트), `next.json`(50건, Kotlin `applyParsed` 결과), `golden.json`.
  - `golden.json`: `{"parse":"ok","merge":…,"battleGains":문자열 또는 null,"capturedBattle":…,"runGains":문자열 또는 null,"covers":[…]}`. `battleGains`와 `runGains`는 전투 기록과 같은 `Json { ignoreUnknownKeys = true }`로 인코딩한 문자열입니다. `runGains`는 `RunGains.start(prev).add(gains).finish(next)`. `capturedBattle`은 모든 필드를 적는 명시 형식(`drops`: 문자열 키 맵 또는 `null`, `bond`: `slot`, `svtId`, `oldRank`, `newRank`, `cap`, `gained`, `initPos` 행 목록 또는 `null`)입니다. Rust는 같은 텍스트를 만들어 파일 전체를 바이트로 견줍니다.
  - 나뉨: 전투 123, 결과 없음 11(`response`가 없음, 객체, 빈 배열, 문자열, 첫 행이 객체 아님, `success`가 `null`이나 배열, 둘째 행에만 `success`, 같은 키가 다시 나와 `success: null`, `battle/setup` 경로 2건). 병합 바뀜 26, 바뀜 없음 24, 상태 없음 84. 드롭 맵 15, 드롭 없음 108. 인연 행 58, 인연 없음 65.
  - 다룬 것: 아래 Kotlin 테스트에서 전투 결과와 주회 세션에 닿는 모든 경우(요약과 게임 밖 변화 쪽 단언은 C2-1, C2-4의 몫)(`BattleGainsTest`, `CapturedBattleTest`, `RunGainsTest`, `CaptureRunSessionTest`, `CaptureC2QuirksAppTest`의 시계와 퀘스트 둘, `CaptureC2QuirksTest` 152-282줄), 특이 동작 9~15(13 AP 회복은 요약 쪽이라 이 길에 없음), 이상한 결과 행(객체 아님, 따옴표 숫자, `1e1`, `+5`, 넘침, 음수, Long보다 큰 수, 소수), 인연 한계 돌파 경계(1000, 1001, `Int.MAX - 10`, `Int.MAX - 9`, 음수, 따옴표), 합이 넘치는 드롭, 한 run의 여러 전투(설정 있고 없음), 퀘스트 id를 없음으로 되돌리는 설정, `battle/result`의 `userFollower`, 중복 키, `cache`나 `updated`가 객체가 아님.
  - 범위 밖: `BattleGainsTest.oldJsonWithoutNewFieldsDecodes`, `displayDropsZeroRowsAndMarksMax`, `RunGainsTest.oldJsonWithoutItemsUsedDecodes`(저장 파일 읽기와 화면 표시), `CapturedBattleTest`의 `CaptureBondStop`(자동화 판단, Kotlin에 남음).
- `runs/<이름>.json`(42건): `states`(이름 → 상태 바이트), `bodies`(이름 → 본문), `ids`, `calls`(`start`, `setRunning`, `collect`(`target`, `path`, `server`, `body`, `previous`, `next`, `routedId`, `now`), `finish`(`state`, `timesRan`), `stopCollection`, `discard`), `covers`. `runs/<이름>.golden.json`: 호출마다 `collecting`(id마다 `collectingFor`), `expectedServer`, `accountId`, 전달이 있으면 `delivered.battle`, `finish`면 `finish`(끝낸 run), `stored`(`withRunCount(timesRan).summarized()`), `detail`(전투 상세 목록 바이트).
  - 호출 187개: `start` 45, `collect` 74, `finish` 48(없음 6), `setRunning` 12, `stopCollection` 6, `discard` 2. 전달 27.
  - 서버 확인이 계정 고정보다 먼저인 것: `the-account-is-fixed-only-after-the-server-check`(KR run을 현재 id 없이 시작하고, 7002로 라우팅된 JP 응답이 먼저 온 뒤 7001의 KR `battle/setup`, `battle/result`가 옴. 계정은 7001이 되고 KR 전투가 수집, 전달됨. 순서를 바꾸면 계정이 7002가 되어 KR 전투를 수집도 전달도 하지 않음).
- 합계 587개 파일(`.gitattributes` 포함), 493,422 바이트.

## 4. 같음 확인

| 대상 | 테스트 | 결과 |
|---|---|---|
| 전투 corpus | `tests/c2_battles.rs` `every_battle_case_gives_the_kotlin_values` | 134건(전투 123, 결과 없음 11, `CapturedBattle` 123). 병합 결과와 다음 상태 바이트, `BattleGains` 바이트, `CapturedBattle`, `RunGains` 바이트. 다름 0 |
| 주회 세션 열 | `tests/c2_battles.rs` `every_run_sequence_gives_the_kotlin_values` | 42열, 호출 187개. 호출마다 돌려준 값 모두. 다름 0 |
| 합성 단계 열(형식 3) | `tests/c2_steps.rs` | 15열, 응답 줄 93, 병합 92단계(바뀜 81, 초기화 1), 명단 줄 11, 작업 줄 69(주회 호출 75: `newSession` 18, `setRunning` 35, `discard` 8, `start` 6, `stopCollection` 4, `finish` 4), 주회 수집 92, 전달 8, `finish` 4. 다름 0 |
| 녹화 단계 열(로컬, 커밋 안 함) | `tests/c2_steps.rs`, `FGA_C2_STEPS_DIR` | 7열(KR, JP), 응답 줄 99, 병합 96단계(바뀜 91), 명단 줄 23, 작업 줄 35(주회 호출 35: `newSession` 7, `setRunning` 14, `start` 7, `finish` 7), 주회 수집 96, 전달 8, `finish` 7(모두 결과 있음, 전투 8: KR 4, JP 4). 다름 0 |
| PC 속도 측정의 값 | `tests/c2_speed.rs` `rust_battle_times_on_the_pc` | 26,500행 상태 위 `probe`, `bond` 본문의 `BattleGains`, `CapturedBattle`, 10전투 `finish`, 저장 요약, 상세 목록이 Kotlin 바이트와 같음 |

## 5. 단계 열 내보내기(형식 3)

- `CaptureReplayHarness`에 `onRun` 기록 고리를 더했습니다(테스트 전용). 세션 호출마다 호출 이름, 넘긴 상태, 인자, 호출 뒤 `accountId`와 `expectedServer`, `finish`의 결과, 응답의 전달 여부와 `CapturedBattle`을 받습니다. 하니스의 동작과 기존 출력은 그대로입니다(`CaptureReplayGoldenTest` 통과).
- 줄 형식: 첫 줄 `{"format":3,…}`.
  - 응답 줄에 `run`이 붙습니다: `server`, `routedId`, `delivered`, `battle`(명시 형식 텍스트), `accountId`, `expectedServer`. 수집에 넘기는 이전, 다음 상태는 그 줄의 병합 이전 상태와 병합 결과입니다(`CaptureAccounts.kt:339`의 `previous`와 같음).
  - 세션을 부른 작업(`appStart`, `captureOn`, `captureOff`, `scriptStart`, `startRunSession`, `scriptEnd`, `finishRun`, `discardRun`)마다 작업 줄 `{"n","step","t","op","run":[호출…]}`이 생깁니다. 호출: `call`(`newSession`, `discard`, `start`, `setRunning`, `stopCollection`, `finish`), 인자, `state`(`null`, `{"chain": id}`, `{"reset": 텍스트}`), `finish`면 `timesRan`, `finish`, `stored`, `detail`, 그리고 호출 뒤 `accountId`, `expectedServer`.
- 녹화 열 내보내기는 `captureOff` 뒤에 `finishRun`(`timesRan` = 녹화의 `battle/result` 수)을 더했습니다.
- Rust는 열마다 `RunSession` 하나를 이어 가며 같은 호출을 하고 값을 견줍니다.
- 고정한 수: 15열, 응답 줄 93, 병합 92단계, 명단 줄 11(이전과 같음), 작업 줄 69, 주회 호출 75(`finish` 4), 주회 수집 92, 전달 8, `finish` 4.

## 6. 상한과 계량

해석 때 추출(C-8, C2.8)

- `BattleInput`은 해석 때 `Meter`로 뽑습니다. 할당 전에 세고, 한도 `EXTRACT_LIMIT`(64 MiB, C2-2와 같음)와 견주고, `try_reserve`로 할당합니다. 넘거나 할당이 실패하면 전투 입력만 `BattleRead::Refused(TooLarge | OutOfMemory)`가 되고, 상태 구역, `response_text`, 사실, 명단 입력, 병합 결과는 그대로입니다(한도 없는 해석과 견주는 테스트).
- 실제 크기: 이 본문 모양에서 수 KB. 부풀리는 본문(덱 원소 `0` 130만 개, 2,600,155 바이트)은 한도 없이 117,440,512 바이트가 되고 기본 한도에서 거절됩니다.
- 거절된 입력으로는 `battle_gains`, `captured_battle`, `respond`가 `TooLarge`(또는 `OutOfMemory`)를 돌려주고, 전달은 없습니다(Kotlin은 이 크기도 풀지만, 받아들인 차이입니다).

호출마다 계량하는 것(한도 `GAINS_LIMIT` = 64 MiB, 호출마다 새 계량기)

- `battle_gains`: 덱 찾기(설정 덱 행, 색인, 찾을 `userSvtId` 맵), 이전 인연 맵, 인연과 MAX 순서 맵, 결과 복사.
- `captured_battle`: 드롭 복사, 자기 덱 행 참조 목록, 덱 찾기.
- `RunGains::start`, `finish`, `with_run_count`, `summarized`, `try_clone`: 보유 수 맵, 합계, 아이템, 과일, 쓴 아이템, 전투 복사.

계량하지 않는 것

- 정규 텍스트와 테이프를 읽을 때 이스케이프가 든 문자열 하나를 잠깐 푸는 것(`canon::content`의 `Cow`). 값 하나 크기이고 바로 버립니다.
- 세션의 계정 id와 서버 문자열(호출하는 쪽이 준 짧은 문자열), `Arc` 복제(할당 없음), 크기 고정 배열(`CapturedBattle` 슬롯 5개, 필드 찾기 배열).
- 이전 상태 표는 읽기만 하고 객체로 풀지 않습니다. `userSvt`, `userSvtStorage`는 필요한 id를 다 찾으면 멈춥니다.

run 상한과 출력 한도

- `RunGains::add`: run이 들고 있는 바이트(전투들의 힙 포함)와 새 전투의 합이 `RUN_LIMIT`(= `STATE_CAP`, 64 MiB)을 넘으면 `TooLarge`이고 run은 그대로입니다. 전투 목록은 `try_reserve`로 늘립니다. 전투 하나가 수 KB라 실제 run은 닿지 않습니다.
- 출력 바이트(`to_kotlin_json`, `detail_json`): 정확한 길이를 먼저 세고, `OUTPUT_LIMIT`(= `MAX_OUTPUT`, 64 MiB)을 넘으면 `TooLarge`, 그다음 `try_reserve_exact`(실패하면 `OutOfMemory`)로 한 번에 잡고 씁니다.

`tests/c2_battles.rs`와 단위 테스트에 더한 것

- `an_amplifying_battle_result_is_refused_before_the_limit_and_keeps_its_state_and_facts`: 위 부풀리는 본문이 기본 한도에서 `Refused(TooLarge)`, 한도 없는 해석과 구역, 사실, 병합이 같고, `held_bytes`는 거절된 쪽이 작음. `battle_gains`, `captured_battle`, `respond`는 `TooLarge`, 전달 없음, 세션의 끝 상태와 run은 그대로.
- `a_refused_battle_extraction_drops_the_battle_but_nothing_else`: 작은 한도(10,000)에서 전투 입력만 빠짐.
- `only_a_battle_result_with_a_result_row_holds_a_battle`: `battle/setup`, `item/use`, `follower/list`, 결과 행 없는 `battle/result`는 전투 입력이 없음.
- `a_run_over_its_cap_refuses_the_battle_but_still_delivers_it_and_keeps_the_run`, `a_failed_finish_keeps_the_session_like_kotlin`.
- 단위: `battle::a_failed_allocation_in_the_battle_extraction_is_out_of_memory`(불가능한 할당 → `Refused(OutOfMemory)`, 한도 → `Refused(TooLarge)`), `battle::an_ordered_map_keeps_the_first_position_and_counts_its_room`(해시 표 자리도 셈), `gains::a_failed_allocation_is_out_of_memory_for_the_gains`(`Over::OutOfMemory` → `BattleFailure::OutOfMemory`, `battle_gains`, `captured_battle`, `respond`까지), `gains::output_is_counted_then_refused_over_its_limit_then_reserved_exactly`(길이와 같은 한도는 통과하고 용량이 정확, 한 바이트 작으면 `TooLarge`, `try_reserve_exact` 실패는 `OutOfMemory`), `gains::integers_are_written_like_kotlin_longs`.
- 단위(입력마다 계량): 행 3,000개 본문으로 해석 때 추출을 돌리고, 계량기가 센 바이트가 그 입력이 든 바이트보다 적지 않은지 봅니다. 그 입력의 계량을 빼면 실패합니다.
  - `battle::the_summed_drops_are_metered_while_they_are_summed`: 합치는 동안의 드롭 순서 맵(`battle.rs:158`). 센 바이트 ≥ 합친 아이템 힙 + 행 수 × 순서 맵 항목 크기.
  - `battle::the_captured_drop_counts_are_metered_while_they_are_counted`: `CapturedBattle`용 드롭 맵(`battle.rs:260`). 센 바이트 ≥ 결과 힙 + 행 수 × 항목 크기.
  - `battle::the_old_collection_rows_are_metered`: `oldUserSvtCollection` 행(`battle.rs:184-192`). `{}` 행 하나가 64바이트(`BondRow`)로 커집니다.
  - `battle::the_old_user_svt_pairs_are_metered`: `oldUserSvt`의 `(id, svtId)`(`battle.rs:203`).
- `RunSession`, `RunGains`, `CapturedBattle`, `BattleRead`가 `Send + Sync`.

## 7. 알고 있는 차이

- 해석 때 추출 한도, run 상한, 출력 한도, 호출마다의 계량 한도는 설계가 받아들인 차이입니다(Kotlin에는 상한이 없음). 모두 64 MiB라 실제 응답과 run은 닿지 않습니다.
- 그 밖의 차이는 corpus, 세션 열, 합성과 녹화 단계 열에서 찾지 못했습니다.

Kotlin에서 이상해 보인 것(바꾸지 않음, Rust도 같게 맞춤)

- `app/src/main/java/io/github/fate_grand_automata/capture/CaptureRunSession.kt:47`: 설정의 퀘스트 id는 표의 첫 *원소*가 객체일 때만 봅니다. `BattleGains.kt:64-66`은 첫 *객체 행*을 봅니다. 그래서 `userQuest: [1, {"questId":9}]`이면 설정은 다음 표로 넘어가고 전투 결과는 9를 씁니다(세션 열 `the-setup-quest-order-skips-tables-whose-first-row-has-none`).
- `CaptureRunSession.kt:59-63`: `run.finish`가 던지면 `discard()`에 닿지 않아 세션이 살아 남습니다. 다음 `start`가 버리므로 해는 없습니다.
- `scripts/src/main/java/io/github/fate_grand_automata/scripts/capture/RunGains.kt:30`: 저장 요약의 `lastQuestId`는 `maxByOrNull { it.time }`이라 같은 시각의 전투가 여럿이면 가장 *앞선* 전투의 퀘스트입니다. 그 전투의 퀘스트가 없으면 다른 전투로 가지 않고 이전 `lastQuestId`로 갑니다. 세션 열 `several-battles-with-and-without-setup-and-a-quest-reset`에서 모든 전투가 같은 시각이라 마지막 전투(77)가 아니라 첫 전투(555)가 됩니다.
- `scripts/src/main/java/io/github/fate_grand_automata/scripts/capture/BattleGains.kt:67-69`: 이전 상태의 퀘스트 id는 `battle`, `userBattle`은 마지막 행, `userQuest`는 행이 하나뿐일 때만 씁니다.
- `scripts/src/main/java/io/github/fate_grand_automata/scripts/capture/CapturedBattle.kt:56-57`: 서번트를 찾지 못한 덱 행(`id` 없음)은 `svtId`가 없는(또는 숫자가 아닌) 인연 행을 읽습니다. corpus `captured-an-unresolved-id-reads-the-rows-without-a-svt-id`.
- `BattleGains.kt:30`과 `CapturedBattle.kt:26`: 드롭 종류를 `BattleGains`는 `toInt()`로 자른 뒤 비교하고(그래서 `4294967298`은 2, QP 판정도 자른 값), `CapturedBattle`은 자르지 않습니다(특이 동작 10).
- `BattleGains.kt:58`과 `CapturedBattle.kt:61`: 한계 돌파 범위가 0~1000과 0~`Int.MAX - 10`으로 다릅니다(특이 동작 11).
- `BattleGains.kt:86-88`, `CapturedBattle.kt:42-44`: 쓰지 않을 때도 이전 상태의 `userSvt` 전체를 객체로 풉니다. 값에는 영향이 없고 속도만 듭니다([capture-c2-speed.md](capture-c2-speed.md) "PC (C2-3)").
- `CaptureRunSession.kt:56`(Rust `run.rs:152`): `collect` 끝의 `endState = next`는 겉으로 드러나지 않습니다. 끝 상태는 수집 중이 아닐 때 `finish`만 읽는데, 수집이 멈추려면 `setRunning(false)`나 수집 중의 `stopCollection`을 거치고 둘 다 끝 상태를 바꿔 씁니다. 수집 중에 부른 `finish`는 인자를 씁니다. 그래서 Rust의 이 줄은 접근자를 쓰는 테스트만 고정합니다. 세션 열 `a-response-without-a-state-clears-the-end-state`와 `a-response-without-a-result-row-adds-no-battle-but-moves-the-end-state`도 이 줄이 있고 없음을 가르지 못합니다.

## 8. C2-5가 정할 것

- `RunSession::held_bytes`(run이 든 전투들)는 계정 상한(C2.8)에 세지 않습니다. `end_state`는 이전 상태 스냅숏을 붙들 수 있는데, 상태가 바뀐 뒤의 그 이전 판은 아무것도 세지 않습니다.
- 하나씩 고정한 테스트가 없는 `OutOfMemory`, `TooLarge` 길. 매핑은 모두 같은 `From<Over>`(테스트 있음)를 거치지만, 길마다의 테스트는 없습니다.
  - `RunGains::add_capped`의 `try_reserve`(`gains.rs:617-619`, 실패하면 `OutOfMemory`).
  - `start`, `set_running`을 거친 `RunGains::start`(보유 수 맵의 계량).
  - `finish`, `with_run_count`, `summarized`(호출마다의 계량).
- `RunGains::start`가 실패하면 `start`와 `set_running`은 이미 상태를 바꾼 뒤입니다(`run.rs:97-107`): `start`는 `discard`, `script_active`, `expected_server`, `account_id`를, `set_running`은 `running`을 먼저 바꿉니다. run은 없는 채로 수집 중이 되어, 전투는 더하지 못하지만 계정과 끝 상태는 움직입니다. 실패 때 `discard`할지 C2-5가 정합니다.
- Kotlin은 run `collect`가 던지면(`CaptureTracker.kt:259`) 전달(`:260-263`), 게임 밖 기록(`:264`), 저장 요청(`:266-269`)을 모두 건너뜁니다. Rust `respond`는 수집 실패와 따로 전달을 판단합니다(완료 기준 3). 수집이 실패한 응답에서 게임 밖 기록과 저장 요청을 할지 C2-5가 정합니다.

## 9. 가드 확인

보호하는 줄을 바꿔 보고, 테스트가 실패하는 것을 확인한 뒤 되돌렸습니다.

| 바꾼 줄 | 실패한 테스트 |
|---|---|
| `battle.rs` 합친 드롭의 `num >= 0` 거름 삭제 | `c2_battles` `every_battle_case_gives_the_kotlin_values` |
| `run.rs` `set_running(false)`의 끝 상태 기록 끔 | `c2_battles` `every_run_sequence_gives_the_kotlin_values` |
| `gains.rs` run의 QP 합을 마지막 값으로 | `c2_steps` `every_synthetic_flow_replays_its_state_chain_like_kotlin` |
| `battle.rs` 추출 한도를 `usize::MAX`로 | `c2_battles` `an_amplifying_…`, `a_refused_battle_extraction_…` |
| `response.rs` `held_bytes`에서 전투 입력 뺌 | `c2_battles` `an_amplifying_…` |
| `response.rs` 전투 입력을 모든 경로에서 만듦 | `c2_battles` `only_a_battle_result_with_a_result_row_holds_a_battle` |
| `gains.rs` run 상한 검사 삭제 | `c2_battles` `a_run_over_its_cap_…` |
| `run.rs` 수집이 실패하면 전달하지 않음 | `c2_battles` `a_run_over_its_cap_…` |
| `run.rs` `finish`가 실패해도 세션을 버림 | `c2_battles` `a_failed_finish_keeps_the_session_like_kotlin` |
| `battle.rs` 추출 실패를 늘 `TooLarge`로 | 단위 `a_failed_allocation_in_the_battle_extraction_is_out_of_memory` |
| `gains.rs` `Over::OutOfMemory`를 `TooLarge`로 | 단위 `a_failed_allocation_is_out_of_memory_for_the_gains` |
| `gains.rs` 출력 한도 검사 끔 | 단위 `output_is_counted_then_refused_over_its_limit_then_reserved_exactly` |
| `gains.rs` 출력 `try_reserve_exact` 실패를 `TooLarge`로 | 단위 `output_is_counted_…` |
| `battle.rs` 순서 맵의 해시 표 자리 계량 삭제 | 단위 `an_ordered_map_keeps_the_first_position_and_counts_its_room` |
| `tests/c2/battles/cases`의 `golden.json` 한 바이트 | `c2_battles` `every_battle_case_…`, Kotlin `corpusMatchesTheKotlinBattleResults` |
| `tests/c2/battles/runs`의 `golden.json` 한 값(`accountId`) | `c2_battles` `every_run_sequence_…` |
| `tests/c2/steps`의 전달된 전투 텍스트 한 바이트 | `c2_steps` `every_synthetic_flow_…` |
| Kotlin 생성기에서 경우 이름을 다른 경우와 같게 | Kotlin `caseNamesAreUniqueAndEveryKindHappens`(그리고 `corpusMatches…`) |
| Kotlin 내보내기에서 응답 줄의 `run`을 뺌 | Kotlin `theSyntheticStepsHoldEveryReachableResultAndAReset`, `committedStepsMatchWhatTheExporterProducesNow` |
| `run.rs` 계정 고정을 서버 확인 앞으로 | `c2_battles` `every_run_sequence_…`(다름 1건: `the-account-is-fixed-only-after-the-server-check`) |
| `battle.rs:158` 드롭 합치기의 계량을 뺌(계량기 자리에 한도 없는 새 계량기) | 단위 `the_summed_drops_are_metered_while_they_are_summed` |
| `battle.rs:260` `CapturedBattle` 드롭 맵의 계량을 뺌 | 단위 `the_captured_drop_counts_are_metered_while_they_are_counted` |
| `battle.rs:184` `oldUserSvtCollection` 행의 계량을 뺌 | 단위 `the_old_collection_rows_are_metered` |
| `battle.rs:203` `oldUserSvt`의 계량을 뺌 | 단위 `the_old_user_svt_pairs_are_metered` |

다시 만드는 명령

- corpus: `FGA_C2_CORPUS_WRITE=1`로 `./gradlew :app:testCiUnitTest --tests '*CaptureC2BattleCorpusTest.writeCorpus'`.
- 단계 열: C2-1과 같습니다(`FGA_C2_STEPS_WRITE=1`, 녹화는 `FGA_CAPTURE_SAMPLES`, `FGA_C2_STEPS_OUT`, `FGA_C2_STEPS_DIR`).
- PC 속도: `FGA_C2_SPEED_OUT=<폴더>`로 `./gradlew :app:testCiUnitTest --tests '*CaptureC2BattleSpeedTest' --rerun`, 그다음 `FGA_C2_SPEED_DIR=<폴더>`로 `cargo test -p fga-capture --release --test c2_speed rust_battle_times -- --ignored --nocapture`. 결과는 [capture-c2-speed.md](capture-c2-speed.md) "PC (C2-3)".

# 캡처 C2 읽기 계량: `friends.json`과 `account-state.json` (2026-12-09, #952)

- 설계: [0027](../design/0027-capture-rust.md) C-8, C2.4, C2.8, 추적 이슈 #952, PR #971. #968의 검증자와 설계자가 찾은 것으로, 두 읽기를 처음 부르는 C2-5 전에 넣었습니다.
- 전에는 두 읽기 모두 테이프 해석을 `Budget::new(usize::MAX)`로 하고, 명단과 상태를 한도 없이 다 만든 뒤에 상한(C2.8)을 봤습니다. 정규 텍스트 빠른 길도 표 텍스트 합만 상한과 견줬고, 표 이름, 로그인 응답, 서버 시각, `Arc` 상자, 표 목록, 빠른 길 검사(키 목록, 정렬 사본, 키를 복사한 템플릿)는 세지 않았습니다.
  - 예: 표 140만 개(`"t0":[]`부터)의 18,488,958 바이트 상태 파일은 표 텍스트가 2,800,000 바이트라 상한 안이지만, 만들면 158,443,366 바이트입니다.
  - 빈 친구 60만 명의 13,688,917 바이트 `friends.json`은 만들면 203,569,264 바이트입니다(1차 수정 뒤의 값으로, 항목마다 센 값 세 개, 24 바이트를 더 들고 있음).
- 1차 수정(같은 날, PR #971 검증 F1~F8): 설계자 결정 "앱이 쓰는 것은 모두 다시 읽혀야 한다". 명단 갱신과 상태 병합이 결과를 읽기 한도로 셉니다(5절).
- 운영 Kotlin과 C2 corpus, golden은 바꾸지 않았습니다.

## 1. 세는 것과 한도

| 단계 | 무엇 | 계량 | 한도 |
|---|---|---|---|
| 파일 바이트 | 파일을 메모리로 읽기 | 메타데이터 길이를 읽기 전에 견줌(전과 같음) | `READ_LIMIT` 128 MiB |
| 빠른 길 검사(`account-state.json`) | 열린 객체의 키 목록, 중복 검사용 정렬 사본, 깊이별 템플릿(이제 키를 복사하지 않고 원문 조각을 가리킴), 열린 값 스택 | `Budget`(살아 있는 바이트) | `READ_MEMORY` |
| 해석(정확한 길, `friends.json`) | 테이프, 읽기 버퍼, 키 색인, 프레임 | `Budget` | `READ_MEMORY` |
| 결과 | 상태: 표 이름, 표 텍스트, 로그인 응답, 서버 시각의 복사와 `Arc` 상자, 표 목록, 정확한 길의 시각 숫자 텍스트. 명단: 문자열, 목록(`skills`, `appends`, 덱 id, 칸, 그랜드 칸, 친구), 기본 `appends`, 따옴표 숫자의 임시 사본, 친구 `Arc`, 친구 색인 해시 표와 키 | `Meter`(세는 값은 늘기만 함) | `READ_MEMORY` |

- `READ_MEMORY` = 2 × `STATE_CAP` = 128 MiB(`state.rs`). `ReadOptions.memory`로 바꿀 수 있고(테스트용), 명단 읽기는 늘 기본값입니다.
- 상한 판단(C2.8)은 그대로입니다. 명단은 파일 바이트, 상태는 표 텍스트 합이 64 MB를 넘으면 `TooLarge`.
- 2배로 둔 이유
  - 상한(64 MiB) 그대로면 상한에 닿은 상태(표 텍스트 = 상한, `c2_cap`이 "읽힘"으로 고정)를 거절합니다. 이름, 상자, 로그인 응답만큼 상한보다 크기 때문입니다. 정확한 길에서 그 파일은 테이프 약 80 MiB(늘리는 단계 1.25배 포함)와 결과 64 MiB를 씁니다.
  - `READ_LIMIT`과 같은 2배입니다.
  - PC 속도 측정 파일에서 잰 크기입니다. 이 파일은 실제 녹화가 아니라 Kotlin 속도 테스트가 만든 합성 파일입니다(`CaptureC2PcSpeedTest`의 로그인 26,500행, `CaptureC2FriendSpeedTest`의 친구 6,000명 × 8칸).
    - `account-state.json` 4,958,349 바이트 → 테이프 7,461,523, 결과 4,958,624(빠른 길)와 4,958,644(정확한 길), 빠른 길 검사 1,056.
    - `friends.json` 9,006,036 바이트 → 테이프 11,683,623, 결과 14,369,740(파일의 1.6배). 1차 수정 뒤 결과는 항목마다 24 바이트가 늘었습니다.
    - 앱이 쓸 수 있는 모양별 한도는 5절에 있습니다.
- 최악의 메모리: 정확한 길은 입력 128 + 해석 128 + 결과 128 MiB입니다. 빠른 길은 검사 메모리를 결과를 만들기 전에 버리므로 입력 + 둘 중 큰 쪽입니다.
- 빠른 길 검사가 한도에 걸리면 빠른 길을 타지 않고 정확한 길로 읽습니다(`state.rs` `fast_path_within`).
  - 이 PR부터는 정규 파일도 검사가 128 MiB를 넘으면 정확한 길을 탑니다. 전에는 그런 파일도 빠른 길로 읽혔습니다.
  - 그래서 두 길은 정규 파일에서도 다를 수 있습니다. 전에는 읽히던 큰 정규 파일이 이제 정확한 길의 해석 한도에서 `TooLarge`일 수 있습니다.
  - 앱이 쓴 파일은 해당 없습니다. 병합이 두 길 모두에서 다시 읽히는 상태만 받습니다(5절).
- `Arc` 상자는 안정 Rust에 실패 가능한 할당이 없어 세기만 합니다(C2-2와 같음).

## 2. 한도를 넘거나 할당이 실패하면

- 한도를 넘으면 `TooLarge`입니다. 결과를 열지 않고 아무것도 지우지 않습니다.
- 할당 실패(`Meter`의 `OutOfMemory`, `Budget` 거절, 파일 버퍼의 `try_reserve_exact`, `read_to_end`의 `OutOfMemory` 종류)도 `TooLarge`입니다.
- 전(`a4406c42e`)에는 아래가 모두 `Unreadable`이었습니다.

| 실패 | 전 | 뒤 |
|---|---|---|
| 파일 버퍼 예약 실패 | `Unreadable` | `TooLarge` |
| 빠른 길 복사 실패 | `Unreadable` | `TooLarge` |
| 정확한 길 해석의 할당 실패(`Fail::OutOfMemory`) | `Unreadable` | `TooLarge` |
| `emit`의 할당 실패 | `Unreadable` | `TooLarge` |
| `emit`의 64 MiB(`MAX_OUTPUT`) 초과 | `Unreadable` | `Unreadable`(그대로) |
| `read_to_end`의 `OutOfMemory` | `Unreadable` | `TooLarge` |
| `read_to_end`의 다른 오류 | `Unreadable` | `Unreadable`(그대로) |

- 이유
  - `Unreadable`은 "파일 내용이 깨짐"입니다. C2.9는 깨진 상태 파일을 없는 것으로 봅니다.
  - Kotlin은 읽지 못한 명단을 없는 것으로 다룹니다(7절에 자세히).
  - 할당 실패는 파일에 대해 아무것도 말하지 않으므로 멀쩡한 파일일 수 있습니다. C2.8의 `TooLarge`는 "열지 않고, 남기고, 지우지 않음"이라 이 경우에 맞습니다.
  - 지금 Rust 호출자(`legacy::folder_decision`)에서는 둘의 결과가 같습니다. 계정이 이번 시작의 목록에서 빠지고 파일은 남으며 `DropReason`만 다릅니다. corpus 결과는 바뀌지 않습니다.
- 그대로 둔 것: 정확한 길에서 값 하나가 64 MiB(`MAX_OUTPUT`)를 넘으면 전처럼 `Unreadable`입니다(전의 `emit`과 같은 규칙).
  - 빠른 길은 같은 값이 표 텍스트면 상한에서 `TooLarge`이고, 로그인 응답이면 읽힙니다.
  - 그래서 두 길이 다를 수 있는 파일은 두 가지입니다: 64 MiB를 넘는 값이 하나 있는 파일, 그리고 1절의 검사 한도를 넘는 정규 파일.
  - 앱이 쓴 파일은 둘 다 해당 없습니다. 병합이 값 하나 64 MiB 이하와 두 길의 한도를 확인합니다(5절). 결과를 바꾸지 않으려고 두었습니다.

## 3. 같음 확인

전은 `origin/rust` `a4406c42e`를 내보내 같은 테스트로 셌습니다. 1차 수정 뒤에도 다시 돌려 같았습니다.

| 대상 | 전 | 뒤 |
|---|---|---|
| `c2_read_paths` 커밋된 상태 파일 | 555개(빠른 길 549), 다름 0 | 같음 |
| `c2_read_paths` 한 바이트 변형 20,000회 | 빠른 길 9,001, 읽힘 8,405, 다름 0 | 같음 |
| `c2_old_files` | 46건 중 27건 실행, 뒤 단계 19, 명단 24, 다름 0 | 같음 |
| `c2_friends` 읽기 | 64건(읽힘 24), 다름 0 | 같음 |
| `c2_friends` 갱신 | 110건(거절 4, 바뀜 66, 그대로 40, 진단 84), 다름 0 | 같음 |
| `c2_friends` 병합 사실 | 168건 중 164건 견줌, 다름 0 | 같음 |
| `c2_merge` | 168건(적용 151, 새 상태 118, 없음 5, 그대로 28), 다름 0 | 같음 |
| `c2_steps`, `c2_cap` | 2건, 13건 통과 | 같음 |

- C2-1 3절의 364개(빠른 길 357)는 C2-1 때의 수입니다. 그 뒤 수가 이렇게 바뀌었습니다: C2-2의 명단 갱신 corpus가 108개를 더했고, C2-3이 105개를 더했고, 루트 파일 제거(#970)가 22개를 뺐습니다(364 + 108 + 105 − 22 = 555).

## 4. 테스트(단위, `native/fga-capture/src/`)

처음 PR

- `state::an_amplifying_state_file_is_refused_before_its_limit_on_the_exact_path`, `..._on_the_fast_path`: 위 표 140만 개 파일(`READ_LIMIT` 안, 표 텍스트는 상한 안).
  - 한도 없는 계량기는 `READ_MEMORY`를 넘게 세고(158,443,366), 만든 상태의 힙보다 적지 않습니다.
  - 기본 한도의 계량기는 `Over`로 멈추고, 센 값이 한도 이하입니다. `read_state`는 `TooLarge`.
  - 정확한 길의 해석(테이프 37,827,664)과 빠른 길 검사(55,954,608)는 한도 안입니다.
- `roster::an_amplifying_friends_file_is_refused_before_its_limit`: 위 친구 60만 명 파일. 같은 방식으로 203,569,264를 세고, 한도에서 멈추며, `read_friends`는 `TooLarge`.
- 센 값이 만든 값의 힙보다 적지 않음: `state::the_read_state_is_metered_while_it_is_built_on_both_paths`, `roster::the_read_roster_is_metered_while_it_is_built`(친구 하나를 `d_friend`로, 그리고 중복 없는 파일), `roster::a_quoted_number_is_metered_while_it_is_read`.
- 해석에 필요한 바이트보다 1 작은 한도에서 `TooLarge`이고 정점은 한도 아래: `state::a_decode_over_its_budget_is_too_large_and_stops_before_its_budget`, `roster::a_friends_decode_over_its_budget_is_too_large`.
- `state::a_fast_path_check_over_its_budget_falls_back_to_the_exact_path`, `canon::the_canonical_check_counts_the_keys_it_holds_and_stops_at_its_budget`.
- `state::a_failed_allocation_in_a_read_is_too_large_and_not_unreadable`, `roster::a_failed_allocation_in_a_friends_read_is_too_large_and_not_unreadable`: `Over::OutOfMemory`, 파일 버퍼 예약 실패, `read_to_end`의 `OutOfMemory`가 `TooLarge`이고, 다른 읽기 오류는 `Unreadable`.
- `state::a_state_file_over_the_read_limit_is_refused_before_it_is_read`, `roster::a_friends_file_over_the_read_limit_is_refused_before_it_is_read`.
  - 두 파일 읽기가 쓰는 `read_state_from`, `read_friends_from`에 읽으면 세는 원본을 주고, 길이를 한도 + 1로 줍니다. 결과는 `TooLarge`이고 한 바이트도 읽지 않습니다.
  - 전에는 파일 읽기의 이 검사를 지워도 `read_state_with`가 같은 검사로 `TooLarge`를 내서 실패하는 테스트가 없었습니다(메모리만 달랐음).
- `meter::a_vec_reservation_...`, `a_map_reservation_...`, `a_set_reservation_that_the_allocator_refuses_is_out_of_memory`: `Meter::reserve`, `map_room`, `set_insert`의 할당 실패는 `OutOfMemory`(한도는 `TooLarge`).
  - 해시 표는 실제로 실패시킬 수 없어, 예약 함수를 받는 `map_room_by`, `set_insert_by`로 시험합니다. 운영 코드는 `try_reserve`를 넘깁니다.
- `meter::a_byte_copy_is_exact_and_keeps_every_byte`.

1차 수정

- 명단
  - `the_read_of_a_written_roster_charges_what_its_entries_counted`: 모양 7개(진짜 모양 8칸·1칸, 최소 칸 8칸·1칸, `userId`만, 그랜드 칸, 이상한 문자열)와 친구 수 0~700(해시 표가 커지는 경계 포함).
    - 셈과 진짜 읽기를 견줍니다. 테이프 길이, 계량, 쓴 바이트는 같고, 해석 필요량은 정점 이상이며 늘리는 단계 한 번 안입니다.
    - 이상한 문자열(서로게이트, 따옴표, 제어 문자, `0xFE`, 끊긴 UTF-8)은 셈이 진짜 이상입니다.
  - `every_roster_that_fits_its_read_reads_back_and_one_more_friend_does_not_fit`: 한도 2 MiB와 상한 2 MiB, 1 MiB, 256 KiB에서, 모양마다 받는 가장 큰 명단을 쓰고 다시 읽으면 `Loaded`이고 같습니다. 친구 하나를 더하면 받지 않습니다.
  - `an_update_that_would_not_read_back_is_too_large`: 최소 칸 1칸 친구 약 15만 명(쓴 바이트는 상한의 절반 아래, 계량은 `READ_MEMORY` 위)의 `friend/top`은 `TooLarge`이고, 절반은 받습니다.
  - F2: `a_friends_read_counts_the_friend_index_as_it_grows`, `a_friends_read_counts_the_key_it_keeps_for_each_friend`, `a_slot_read_without_appends_counts_its_default_appends`.
- 상태
  - `the_read_of_a_written_state_charges_no_more_than_it_counted`: 모양 9개(작은 표, 긴 이름, `{}` 행, `0` 행, 실제 비슷한 행, 키가 많은 행, 깊은 행, 큰 로그인 응답, 유효하지 않은 UTF-8)와 크기 0~2,000.
    - 정밀 셈과 진짜 읽기를 견줍니다. 파일, 테이프, 정확한 길 계량은 같고(UTF-8이 아닌 모양은 이상), 빠른 길 계량은 정확한 길 이하입니다.
    - 해석 필요량은 정점 이상입니다. 거친 셈은 정밀 셈 이상입니다. 두 길 모두 `Loaded`.
  - `every_state_that_fits_its_read_reads_back_on_both_paths_and_a_larger_one_does_not_fit`: 한도 2 MiB에서 상한·파일 한도 두 쌍으로, 모양마다 받는 가장 큰 상태가 두 길 모두 `Loaded`이고 같습니다. 하나 더 크면 받지 않습니다.
  - `a_merge_that_would_not_read_back_on_the_exact_path_is_too_large`: `{}` 행 64 MiB(표 텍스트는 상한 안)의 병합은 `TooLarge`이고, 절반은 받습니다. 전에는 받았습니다.
  - `a_wide_object_counts_its_key_index`, `a_deep_row_counts_its_parser_frames`, `a_state_with_a_value_over_the_output_limit_does_not_fit`.
- 셈 함수
  - `meter::pushed_is_what_a_run_of_pushes_charges`(0~2,099개), `meter::inserted_is_what_a_run_of_map_inserts_charges`(0~4,999개): 구조 셈이 `Meter`가 실제로 세는 값과 같습니다.
  - `canon::the_canonical_check_counts_the_template_it_keeps`.
- 진짜 한도의 숫자(5절)는 `#[ignore]` 테스트 두 개입니다: `every_app_written_roster_shape_reads_back_at_the_real_limits`, `every_app_written_state_shape_reads_back_at_the_real_limits`. `--release`로 돌립니다.

## 5. 쓰기와 읽기 맞춤(1차 수정, F1)

- 문제: 명단 갱신 상한은 쓴 바이트(파일 크기 ≤ `STATE_CAP`)를 세고, 읽기 한도는 읽기가 만드는 힙(`READ_MEMORY`)을 셉니다.
  - Opus 검증자가 앱의 쓰기 코드로 만든 명단입니다. 모두 갱신 상한 안입니다.

    | 모양 | 처음 PR 머리에서 |
    |---|---|
    | 진짜 모양, 8칸 | 65,506,884 바이트도 읽힘 |
    | 진짜 모양, 1칸 | 37,830,246 바이트부터 `TooLarge`(파일 1바이트에 계량 약 3.55), 전에는 읽힘 |
    | 최소 칸, 8칸 | 30,126,364 바이트부터 `TooLarge`(약 4.46) |
    | 최소 칸, 1칸 | 21,617,736 바이트부터 `TooLarge`(약 6.21) |

  - 명단은 지원 목록의 사용자가 병합될수록 커집니다. 오래 쓴 계정은 다시 시작한 뒤 자기 명단을 읽지 못할 수 있었습니다.
- 결정(설계자): 앱이 쓰는 것은 모두 다시 읽혀야 합니다.
- 명단(`roster.rs`)
  - `RosterEntry::new`가 항목마다 세 값을 구조로 셉니다. 쓴 파일을 해석하지 않습니다.
    - 쓰는 바이트: 전과 같습니다.
    - 읽기 테이프가 쓴 바이트보다 늘어나는 몫(`Tally`): 객체·배열마다 +3, 멤버와 리터럴마다 +2, 쉼표마다 −1. 문자열은 쓴 바이트로 위에서 묶습니다(이스케이프가 있으면 진짜 이상).
    - 읽기 계량기가 셀 값: `d_*`가 하는 할당 그대로입니다. 키(두 번), 문자열 복사, 목록 늘림(`pushed`), 남는 기본 `appends`, 그랜드 칸 효과 이름, 친구 `Arc`. 유효하지 않은 UTF-8 문자열은 3배로 셉니다.
  - `FriendRoster::read_back`: 위 값의 합에 친구 목록 늘림과 친구 색인 해시 표(`inserted`)를 더합니다. 해석 필요량은 `decode_need`로 냅니다: 테이프 + 늘리는 단계(테이프/4와 64 KiB 중 큰 쪽) + 키 색인(`index_need`) + 읽기 버퍼 + 프레임(`frames_need`).
  - `update`는 셋을 모두 만족하는 결과만 받습니다. 아니면 `TooLarge`이고 이전 명단을 둡니다.
    - 다시 읽힐 때의 쓴 바이트가 상한 이하. UTF-8이 아닌 문자열은 다시 쓸 때 늘 몫까지 셉니다.
    - 계량이 `READ_MEMORY` 이하.
    - 해석 필요량이 `READ_MEMORY` 이하.
  - 처음에는 테이프 몫을 쓰기 코드의 조각마다 세는 `Sink`로 셌습니다. `friend/top` 해석이 약 5 ms(5%) 느려져서 구조 셈으로 바꿨습니다(7절).
- 상태(`state.rs`, `merge.rs`)
  - 확인: 병합이 상한 안에서 받는 상태 가운데 다시 읽히지 않는 것이 있었습니다.
    - 작은 표가 많을 때: 표 140만 개는 계량에서 넘습니다(4절 처음 PR의 증폭 예).
    - 이름이 길 때: 파일 크기(`READ_LIMIT`)와 계량에서 넘습니다.
    - 행이 많을 때: `{}` 행 64 MiB는 정확한 길의 해석(테이프가 파일의 5/3배, 늘리는 단계 1.25배)에서 넘습니다. 빠른 길로는 읽힙니다.
  - `merge_capped`는 `AccountState::fits_read`를 모두 만족하는 상태만 받습니다. 아니면 `TooLarge`이고 이전 상태를 둡니다.
    - 값 하나 ≤ 64 MiB.
    - 표 텍스트 ≤ 상한.
    - 파일 ≤ `READ_LIMIT`.
    - 정확한 길 계량 ≤ `READ_MEMORY`. 빠른 길 계량은 이 값 이하입니다.
    - 정확한 길 해석 ≤ `READ_MEMORY`.
  - 셈은 두 단계입니다.
    - 먼저 거친 상한으로 봅니다: 텍스트 3배, 테이프는 파일의 3배, 키 색인은 파일의 4배. 이 상한은 토큰마다의 최댓값으로 정했습니다.
    - 거친 상한이 넘을 때만 텍스트를 한 번 훑어 정확히 셉니다(`scan`, 할당 없음, 깊이는 `MAX_NESTING`까지).
    - 실제 크기(5 MB) 상태는 훑지 않습니다. 대략 16 MiB를 넘는 상태부터 병합마다 훑습니다.
  - 정확한 길이 맞으면 두 길 모두 읽힙니다. 빠른 길 검사가 한도를 넘어도 정확한 길로 읽히기 때문입니다.
- 진짜 한도에서의 숫자(`--release`, 받는 가장 큰 크기)

  명단

  | 모양 | 친구 | 파일 | 계량(셈 = 읽기) | 해석 필요량 | 해석 정점 | 걸린 한도 |
  |---|---:|---:|---:|---:|---:|---|
  | 진짜 모양, 8칸 | 33,773 | 67,106,987 | 84,890,326 | 105,437,490 | 87,137,681 | 상한(쓴 바이트) |
  | 진짜 모양, 1칸 | 118,589 | 49,214,471 | 134,217,646 | 76,639,083 | 70,193,533 | 계량 |
  | 최소 칸, 8칸 | 76,193 | 27,810,481 | 134,216,183 | 45,847,650 | 44,948,585 | 계량 |
  | 최소 칸, 1칸 | 142,410 | 12,104,886 | 134,217,242 | 20,560,418 | 18,995,107 | 계량 |
  | `userId`만 | 398,311 | 13,940,921 | 134,217,689 | 24,892,686 | 22,668,778 | 계량 |

  상태

  | 모양 | 크기 | 파일 | 표 텍스트 | 계량(셈 = 읽기) | 해석 필요량 | 해석 정점 | 걸린 한도 |
  |---|---:|---:|---:|---:|---:|---:|---|
  | 작은 표 | 1,130,825개 | 14,720,580 | 2,261,650 | 134,217,715 | 34,119,125 | 28,779,876 | 계량 |
  | 긴 이름(500자) | 204,811개 | 104,957,073 | 409,622 | 124,717,016 | 134,217,371 | 109,622,761 | 해석 |
  | `{}` 행 | 21,473,017행 | 64,419,204 | 64,419,052 | 64,419,347 | 134,217,728 | 108,426,658 | 해석 |
  | `0` 행 | 33,554,431행 | 67,109,015 | 67,108,863 | 67,109,158 | 125,840,488 | 108,431,281 | 상한 |
  | 실제 비슷한 행 | 284,359행 | 67,108,876 | 67,108,725 | 67,109,019 | 98,826,123 | 86,745,632 | 상한 |
  | 키가 많은 행 | 4,235,071키 | 53,944,968 | 53,944,816 | 53,945,111 | 134,217,711 | 120,292,335 | 해석 |
  | 깊은 행(40단) | 528,810행 | 43,362,573 | 43,362,421 | 43,362,716 | 134,217,518 | 108,448,533 | 해석 |

  - 모든 줄이 다시 읽혀 `Loaded`입니다. 상태는 두 길 모두입니다. 한 단위 더 크면 받지 않습니다.
  - 명단 테이프 셈은 진짜 테이프와 같습니다. 예: 84,027,272 = 84,027,272.
  - 해석 정점은 늘 필요량 아래입니다. 둘의 차이는 테이프를 마지막으로 늘린 크기 안에 있습니다.
- 진짜 모양의 명단은 이제 쓴 바이트(64 MB) 또는 계량(128 MiB)에서 갱신이 멈추고, 받은 명단은 모두 다시 읽힙니다.
- 다시 읽히지 않을 갱신과 병합을 `TooLarge`로 버리는 것은 Kotlin과 다릅니다. Kotlin에는 상한이 없습니다. 설계 C2.8 "알고 받아들인 차이"에 적었습니다.

## 6. 가드 확인

보호하는 줄을 바꿔 보고, 테스트가 실패하는 것을 확인한 뒤 되돌렸습니다.

처음 PR

| 바꾼 줄 | 실패한 테스트 |
|---|---|
| `meter.rs` `reserve`의 `OutOfMemory`를 `TooLarge`로 | `a_vec_reservation_...` |
| `meter.rs` `map_room_by`의 `OutOfMemory`를 `TooLarge`로 | `a_map_reservation_...` |
| `meter.rs` `set_insert_by`의 `OutOfMemory`를 `TooLarge`로 | `a_set_reservation_...` |
| `meter.rs` `bytes`가 세지 않음 | `a_byte_copy_...` |
| `state.rs` 빠른 길 계량기를 `usize::MAX`로 | `..._on_the_fast_path` |
| `state.rs` 정확한 길 계량기를 `usize::MAX`로 | `..._on_the_exact_path` |
| `state.rs` 빠른 길 표 목록을 세지 않음 | `the_read_state_is_metered_...` |
| `state.rs` 정확한 길 표 텍스트 상자를 세지 않음 | `the_read_state_is_metered_...` |
| `state.rs` `file_bytes`의 읽기 전 길이 검사 삭제 | `a_state_file_over_the_read_limit_...`, `a_friends_file_over_the_read_limit_...` |
| `state.rs` 파일 버퍼 예약 실패를 `Unreadable`로 | `state::a_failed_allocation_...` |
| `state.rs` `read_to_end`의 `OutOfMemory` 갈래 삭제 | `state::a_failed_allocation_...` |
| `state.rs` `From<Over> for Fault`를 `Unreadable`로 | `state::a_failed_allocation_...` |
| `state.rs` 해석 거절을 `Unreadable`로 | `a_decode_over_its_budget_...`, `a_friends_decode_over_its_budget_...` |
| `state.rs` 해석 예산을 `usize::MAX`로 | `a_decode_over_its_budget_...` |
| `state.rs` 빠른 길 검사 예산을 `usize::MAX`로 | `a_fast_path_check_over_its_budget_...` |
| `canon.rs` 키 목록을 세지 않음 | `the_canonical_check_counts_...` |
| `roster.rs` 명단 계량기를 `usize::MAX`로 | `an_amplifying_friends_file_...` |
| `roster.rs` 명단 해석 예산을 `usize::MAX`로 | `a_friends_decode_over_its_budget_...` |
| `roster.rs` 친구 `Arc`를 세지 않음 | `the_read_roster_is_metered_...`, `an_amplifying_friends_file_...` |
| `roster.rs` `d_list`가 세지 않음 | `the_read_roster_is_metered_...` |
| `roster.rs` `Bad::Over`를 `Unreadable`로 | `roster::a_failed_allocation_...` |
| `roster.rs` `From<Over> for Bad`를 `Malformed`로 | `roster::a_failed_allocation_...` |
| `roster.rs` 따옴표 숫자 사본을 세지 않음 | `a_quoted_number_is_metered_...` |

- 처음 쓴 `the_read_roster_is_metered_while_it_is_built`는 같은 친구 키가 두 번 나오는 파일을 썼습니다. 그래서 바뀐 첫 항목의 센 값이 빈자리를 덮어, 친구 `Arc`와 `d_list`를 빼도 통과했습니다.
- 친구 하나를 `d_friend`로 세는 단언과 중복 없는 파일로 바꾼 뒤, 둘 다 실패하는 것을 확인했습니다.
- 1차 수정 뒤 위 23개를 다시 돌려 모두 실패를 확인했습니다.

1차 수정

| 바꾼 줄 | 실패한 테스트 |
|---|---|
| `roster.rs` `update`의 다시 읽힘 검사 삭제 | `an_update_that_would_not_read_back_is_too_large` |
| `roster.rs` `fits_read`의 계량, 해석, 쓴 바이트 조건을 하나씩 삭제 | `every_roster_that_fits_its_read_reads_back_...`(셋 다) |
| `roster.rs` 키를 한 번만, 친구 `Arc`, 남는 기본 `appends`, 효과 이름, 친구 목록 늘림, 친구 색인, UTF-8이 아닌 문자열 3배, 다시 쓸 때 늘 몫을 하나씩 빼기 | `the_read_of_a_written_roster_charges_...`(여덟 다) |
| `roster.rs` `Tally`의 +3, +2(멤버), +2(리터럴), 친구 객체의 쉼표, 칸의 `grand`, 그랜드 칸의 효과, 친구의 `userId`, 항목의 멤버, `ce1`을 하나씩 바꾸기 | `the_read_of_a_written_roster_charges_...`(아홉 다) |
| `state.rs` `decode_need`의 늘리는 단계 삭제 | 명단과 상태의 셈 테스트 둘 |
| `store.rs` `index_need`를 0으로 | `a_wide_object_counts_its_key_index` |
| `json.rs` `frames_need`를 0으로 | `a_deep_row_counts_its_parser_frames` |
| `merge.rs` 병합의 다시 읽힘 검사 삭제 | `a_merge_that_would_not_read_back_...` |
| `state.rs` `fits_read`의 해석, 계량, 파일 조건을 하나씩 삭제 | `every_state_that_fits_its_read_...`(셋 다) |
| `state.rs` 값 하나 64 MiB 조건 삭제 | `a_state_with_a_value_over_the_output_limit_...` |
| `state.rs` `scan`의 키 +5를 +2로, 시각 숫자 빼기, 거친 계량 1배, UTF-8이 아닌 텍스트 1배, 거친 해석 필요량을 0으로 | `the_read_of_a_written_state_charges_...`(다섯 다) |
| `state.rs` 행 안의 키 색인을 버림 | `a_wide_object_counts_its_key_index` |
| `roster.rs` `decode_roster`의 `m.map_room(&mut index)` 삭제(F2) | `a_friends_read_counts_the_friend_index_as_it_grows` |
| `roster.rs` `no_appends`가 세지 않음(F2) | `a_slot_read_without_appends_counts_its_default_appends` |
| `roster.rs` `m.bytes(&key)` 대신 복사(F2) | `a_friends_read_counts_the_key_it_keeps_for_each_friend` |
| `canon.rs` 템플릿을 예산 밖에서 늘림(`canon.rs:498`) | `the_canonical_check_counts_the_template_it_keeps` |

- 하나씩 가드되지 않는 것: 거친 해석 상한의 두 몫(테이프 3배를 1배로, 키 색인 4배를 0으로)은 하나만 바꿔서는 테스트가 실패하지 않습니다.
  - 각 몫이 넉넉해서, 한쪽이 다른 쪽을 덮기 때문입니다. 모든 모양에서 거친 값이 정밀 값 이상인 것은 테스트가 지킵니다.
  - 상한 자체는 토큰마다의 최댓값으로 정했습니다: 테이프 ≤ 3 × 파일(리터럴 `0`이 3배), 키 색인 ≤ 키마다 20 바이트, 키 ≤ 파일/5.
- `scan`의 깊이 한도(`MAX_NESTING`을 넘으면 받지 않음)도 따로 가드하지 않았습니다. 그런 텍스트는 응답 해석이 먼저 거절합니다.

## 7. 속도(PC, Rust `--release`, 5회 데운 뒤 5회 중앙값, ms)

처음 PR(`c2_speed`, 전 = `a4406c42e`와 번갈아)

| 측정 | 전 1 | 전 2 | 뒤 1 | 뒤 2 |
|---|---:|---:|---:|---:|
| `account-state.json` 읽기 | 11.182 | 11.253 | 12.164 | 12.365 |
| 같은 파일, 정확한 길만 | 33.194 | 32.808 | 32.566 | 32.654 |
| `friends.json` 읽기(9,006,036 바이트) | 90.194 | 89.022 | 75.706 | 75.827 |

- Opus 검증자가 다시 잰 값: 빠른 길은 +0.22~+0.65 ms(2~5%)로, 9%가 아니었습니다.
  - 늘어난 몫은 `canonical()` 검사에 있습니다. 계량한 복사는 느려지지 않았습니다.
  - `friends.json`은 약 15% 빨라졌습니다.

1차 수정 뒤(전 = `a4406c42e`, 같은 `c2_speed.rs`로 번갈아 두 번씩)

| 측정 | 전 1 | 전 2 | 뒤 1 | 뒤 2 |
|---|---:|---:|---:|---:|
| `account-state.json` 읽기 | 11.564 | 11.669 | 12.229 | 12.225 |
| 같은 파일, 정확한 길만 | 31.257 | 30.851 | 32.086 | 31.873 |
| `friends.json` 읽기 | 87.031 | 87.547 | 76.049 | 76.636 |
| `friend/top` 해석과 사실 | 92.287 | 92.033 | 94.383 | 94.116 |
| `friend/top` 합계(명단 없음) | 100.466 | 100.771 | 103.836 | 103.204 |
| 전체 명단에서 `friend/top` 갱신 | 0.722 | 0.704 | 0.731 | 0.688 |
| 전체 명단에 `follower/list` 병합 | 0.154 | 0.159 | 0.167 | 0.168 |
| 5 MB 상태에 `battle/result` 병합 | 5.442 | 5.512 | 5.916 | 5.690 |

- 상태 읽기 길은 1차 수정에서 바뀌지 않았습니다.
  - 이 두 번의 차이(+0.6 ms)는 같은 코드에서도 오갑니다. 같은 날 앞선 두 번은 뒤 11.596, 11.442, 전 11.735, 11.403이었습니다.
- `friends.json` 읽기는 12~13% 빨라졌습니다. 처음 PR의 15~16%보다 줄었습니다. 항목마다 세는 값 셋을 만들기 때문입니다.
- `friend/top` 해석은 +2 ms(2%)입니다. 응답의 항목마다 같은 셈을 합니다.
  - 처음에 쓴 조각 단위 셈(`Sink`)은 +5 ms였습니다(93 → 98). 구조 셈으로 바꿔 줄였습니다.
- 갱신과 병합에 더한 검사는 명단은 항목 합(친구 6,000명에 +0.01 ms 안팎)이고, 상태는 거친 셈만 합니다(5 MB는 훑지 않음). `battle/result` 병합의 차이는 위 상태 읽기와 같은 정도의 흔들림입니다.

## 8. 알고 받아들인 차이(1차 수정, F3)

- 읽기 계량은 늘기만 합니다. 그래서 같은 친구 키가 되풀이된 `friends.json`은 나올 때마다 셉니다(`roster.rs` `decode_roster`, 바뀐 항목을 덮어써도 센 값은 남음).
  - 예: `{"friends":{` 뒤에 `"1":{"userId":"1"}`를 100만 번 둔 파일(19,000,013 바이트)은 친구 하나지만, 259,000,164를 세어 `TooLarge`입니다. Kotlin과 전의 Rust는 친구 하나로 읽습니다.
  - 따옴표 숫자의 임시 사본(`d_long`)도 나올 때마다 셉니다(Sonnet 검증자).
  - 앱은 같은 키를 쓰지 않고, 숫자를 따옴표로 쓰지 않습니다(5절의 셈에 들지 않음).
- 설계 C2.8 "알고 받아들인 차이"에 적었습니다. 읽기 메모리 한도, 읽기의 할당 실패가 `TooLarge`인 것, 쓰기와 읽기 맞춤(5절)도 함께 적었습니다.

## 9. C2-5가 정할 것

- 읽기의 `TooLarge`(할당 실패 포함)를 `Unreadable`과 다르게 다룰지. 지금 Kotlin에서 읽지 못한 명단은 두 곳에서 없는 것이 됩니다.
  - 요약 없는 폴더를 옮길 때: `migrateFolder`는 명단을 `roster(id)`가 아니라 직접 읽습니다(`CaptureAccounts.kt:138`, `runCatching`). 읽지 못하면 `friendCount = null`인 요약을 저장합니다(`:148`).
  - 실행 중: `previous = roster(id)`(`:291`)가 실패하면 null입니다. 그러면 다음 `friend/top`이 이전 명단 없이 명단 전체를 응답만으로 바꾸고, 지원 목록은 이전 명단이 없어 병합하지 않습니다(`:292`).
  - 예: 명단 읽기가 `TooLarge`이면 `friendCount = null`을 저장하지 않고 다음 시작에 다시 읽고, 실행 중에는 그 명단을 덮어쓰지 않기.

# 캡처 C2-4: 게임 밖 기록의 열린 기간 (Rust, 설계 0027)

- 설계: [0027](../design/0027-capture-rust.md) C2.2 경계 D, C2.3, C2.4, C2.5(특이 동작 9, 10, 14~18, 21), C2.8, C2.9, C2.10 "C2-4", 추적 이슈 #952.
- `native/fga-capture`에 `CaptureOutsideSession`(`load`, `setRunning`, `scriptStart`, `scriptEnd`, `serviceStop`, `collect`, `record`, `checkpoint`, `close`, `delete`, `clear`, `publish`, `deleteEntry`), `AccountDelta`(`between`, `plus`, `isEmpty`), `OutsidePeriod`(`add`, `mergeDuplicateSources`, `withLogin`, `isEmpty`), `ChangeSource`(`of`, 모르는 이름은 `Other`), `LoginGrant`(`breakdown`, `friendPoints`), `gameDay`, `CaptureAccounts.restoreResourceBaseline`, `outside-period.json`의 읽기, 쓰기, 지우기를 옮겼습니다.
- 경계 D: Rust는 열린 기간만 듭니다. 닫힌 기간은 Rust가 항목으로 넘기고, Kotlin이 지금처럼 `outside-log.json`에 씁니다(`OutsideLogRepository.add`). 계정 색인, 저장, 서버, 표시 이름은 Kotlin `CaptureAccounts`에 남습니다. Rust는 그것들을 부르지 못하므로 입력(계정 → 서버 맵, 기간 id, 시각)을 인자로 받고, 할 일을 Kotlin 순서대로 효과 목록으로 돌려줍니다.
- 시간과 기간 id는 부르는 쪽이 줍니다(특이 동작 18). Rust는 시계를 읽지 않고 id를 만들지 않습니다.
- JNI와 Kotlin 어댑터(C2-5)는 시작하지 않았습니다. 운영 Kotlin은 바꾸지 않았습니다. Kotlin 쪽 변경은 테스트 전용입니다(게임 밖 corpus 생성기 `CaptureC2OutsideCorpusTest`, 하니스의 게임 밖 기록 고리, 단계 내보내기 형식 4, PC 속도 테스트 `CaptureC2OutsideSpeedTest`, `app/build.gradle.kts`의 corpus 입력 `fga.captureC2Outside`).
- 같은 때 돈 읽기 계량 PR #971(`origin/rust` `e76fb9d78`)을 병합해 그 규칙을 이 단계에도 적용했습니다(10절). `state.rs`는 `scan`, `text_charge`, `digits`를 크레이트 안에서 쓰도록 연 것만 바뀌었고, `roster.rs`, `meter.rs`는 바꾸지 않았습니다. `period.rs`의 로그인 응답 정규 검사는 #971이 `canon::canonical`에 더한 예산 인자로 `MAX_OUTPUT`을 넘깁니다.
- 로컬 녹화(`build/captures/`)와 녹화 열(`build/c2-steps/`)은 커밋하지 않았습니다. 이 절에는 개수만 적습니다.

## 1. 모듈 배치

| 파일 | 하는 일 |
|---|---|
| `src/delta.rs` | `AccountDelta`(`items`, `qp`, `mana`, `rare_pri`, `free_stone`, `charge_stone`, `svts`, `command_codes`, `friend_point`)와 `between`, `plus`, `is_empty`, `is_default`, `held_bytes`. 맵은 Kotlin `LinkedHashMap` 순서를 지키는 `Vec<(i64, i64)>`입니다. 상태는 C2-1의 표 텍스트(정규 텍스트)에서 행과 필드만 읽고 객체로 풀지 않습니다. 카드 표가 두 쪽에서 같은 `Arc`이거나 바이트가 같으면 세지 않습니다(차이가 0이라 값이 같음, `delta.rs:255-271`). |
| `src/period.rs` | `Group`, `ChangeSource`(`of`, `from_name`), `SourceDelta`, `LoginTopServant`, `LoginBreakdown`, `login_breakdown`, `login_friend_points`, `OutsidePeriod`(`new`, `add`, `merge_duplicate_sources`, `with_login`, `is_empty`, `held_bytes`, `to_json`), `GameDay`와 `game_day`(GMT+9 `GregorianCalendar` 흉내: 1582년 전은 율리우스력, 기원전 연도는 `1 - 연도`, `* 1000`과 `- 4 h`는 감싸며 넘침). JSON은 Kotlin `Json`의 기본값 빼기(`encodeDefaults = false`)와 같은 바이트로 씁니다. |
| `src/period_file.rs` | `outside-period.json`(`PERIOD_FILE`): `Pending`(`id`, `period: Arc<OutsidePeriod>`, `baseline: Vec<(표 이름, 표 텍스트)>`, `baseline_time`), 쓰기(`to_bytes`, `write_to`, `write_period_file`), 지우기(`delete_period_file`), 엄격한 읽기(`read_period_file`, `read_period`)와 `PeriodFailure`, `ReadPeriod`, `PeriodLimits`. 값 corpus용 `read_outside_period`, `read_account_delta`, `read_change_source`, `read_login_breakdown`. |
| `src/outside.rs` | `OutsideSession`(Kotlin과 같은 상태: 계정마다 열린 기간, `running`, `script_active`, `script_made`, `script_server`), `Collect`, `Outcome`, `Effect`, `OpenEntry`, `OutsideFailure`, `Restore`, `LoadOutcome`, `LoadWarning`, `restore_resource_baseline`. |
| `src/lib.rs` | 위 네 모듈을 더했습니다. |

- 기준선 표는 상태의 표 텍스트(C2-1의 `Arc<Vec<u8>>`)를 함께 씁니다. 복사하지 않습니다(C2.8, `outside.rs`의 `baseline_of`). 단위 테스트 `the_baseline_shares_the_state_text_and_only_unshared_text_is_held`가 `Arc::ptr_eq`로 확인합니다.

## 2. C2-5가 부를 API

| Rust | 돌려주는 것 | 대신하는 Kotlin |
|---|---|---|
| `OutsideSession::new()` | 빈 세션. 한도는 `PeriodLimits::default()`: 호출마다의 계량과 기간 값 `STATE_CAP`, 기간 파일 `READ_LIMIT`, 해석 `READ_MEMORY`(`with_cap`, `with_limits`는 테스트용) | `CaptureOutsideSession(stored, OutsideLogRepository::add, …)`(`CaptureTracker.kt:128-129`) |
| `.load(accounts_dir, ids)` | `LoadOutcome { outcome, restores, warnings }` | `outside.load(dir)`(`CaptureTracker.kt:165`). `ids`는 `CaptureAccounts.ids`를 그 순서 그대로 |
| `Restore::applies(summary_last_update_time)`, `restore_resource_baseline(state, summary_last_update_time, tables, time)` | `bool`, `Result<Option<AccountState>, OutsideFailure>` | `CaptureAccounts.restoreResourceBaseline`(`CaptureAccounts.kt:400-411`). `None`이면 되돌리지 않음. `Err(TooLarge)`이면 되돌린 상태가 다시 읽히지 않으므로 상태를 그대로 둠(10절) |
| `.set_running(value, now)` | `Outcome` | `setRunning`(`CaptureTracker.kt:217`) |
| `.collect(&Collect { path, server, account, previous, next, new_login, servers, now, period_id })` | `Outcome` | `outside.collect(target, response)`(`CaptureTracker.kt:264`). `path`, `server`는 `CaptureNames.path(target)`, `CaptureNames.server(target)`, `account`, `previous`, `next`는 `CaptureAccounts.Response`, `new_login`은 C2-1 병합의 `Merged::new_login` |
| `.script_start(battle, server, servers, now)` | `Outcome` | `scriptStart`(`CaptureTracker.kt:274`, `:278`) |
| `.script_end()` | 없음 | `scriptEnd`(`CaptureTracker.kt:282`, `:286`, `:291`, `:301`) |
| `.service_stop(now)` | `Outcome` | `serviceStop`(`CaptureTracker.kt:275`) |
| `.delete(account)`, `.clear()` | `Outcome` | `delete(id)`(`CaptureTracker.kt:322`), `clear()`(`:138`, `:306`) |
| `.delete_entry(&entry_id)` | `Outcome` | `deleteEntry`(`CaptureTracker.kt:133`). `entry_id`는 `Wtf8`(12절, Kotlin 문자열에서 만드는 법은 8절) |
| `.publish()` | `Outcome` | `publish`(`CaptureTracker.kt:315`, 이름 바꾸기 뒤) |
| `.held_bytes(account, state)` | `usize` | 없음(새 수, 아래 6절) |
| `.stopped_at(&mut outcome, k)` | `Result<(), OutsideFailure>` | 없음(효과 `k`가 실패했을 때 Kotlin이 멈춘 상태로 되돌림, 11절. `Err`는 12절) |
| `.pending(account)`, `.accounts()`, `.running()` | 열린 기간과 상태 | 없음. Kotlin `openEntries`는 마지막으로 실행한 `Publish`의 목록입니다(2차 검토에서 `.open_entries()`를 지움, 12절) |
| `wtf8::Wtf8`(`from_utf16`, `utf16`, `written`) | 기간 파일에서 온 문자열 | Kotlin `String`(짝 없는 서로게이트 포함, 12절) |
| `period_file::write_period_file`, `delete_period_file`, `read_period_file` | `io::Result<()>`, `ReadPeriod` | `writeCaptureStream(file) { Json.encodeToStream(pending) }`, `check(!exists \|\| delete())`, `Json.decodeFromStream<Pending>` |
| `AccountDelta::between`, `plus`, `OutsidePeriod::add`, `merge_duplicate_sources`, `with_login`, `ChangeSource::of`, `period::login_breakdown`, `login_friend_points`, `game_day` | 값(`Result<_, Over>` 또는 값) | 같은 이름의 Kotlin 함수 |

`Outcome`과 효과

- `Outcome { effects: Vec<Effect>, failure: Option<OutsideFailure>, period_id_used: bool }`. 부르는 쪽은 효과를 순서대로 실행합니다. 그 밖에 효과마다의 되돌림 표시, 되돌림 기록, 그 호출의 계량기를 숨겨 듭니다(11절).
  - `Save { account, unless_state_file }`: `accounts.save(account)`. `unless_state_file`이 참이면 그 계정 폴더에 `account-state.json`이 있을 때 건너뜁니다(`CaptureOutsideSession.kt:170`).
  - `WritePeriod { account, pending }`: `write_period_file(<accounts>/<account>/outside-period.json, pending)`.
  - `DeletePeriod { account }`: `delete_period_file(…)`.
  - `HandOver(OpenEntry)`: 닫힌 항목을 `OutsideLogRepository.add`에 넘김. 이름은 그때의 `accounts.displayName(id) ?: "#id"`.
  - `Publish(Vec<OpenEntry>)`: 열린 기간 목록을 공개(`openEntries`). 이름은 그때의 표시 이름.
- 순서(Kotlin과 같음):
  - 기록(`record`): `Publish` → `Save { unless_state_file: true }` → `WritePeriod`(`CaptureOutsideSession.kt:138-150`, `:168-173`). 폴더가 없으면(아직 `load` 전) 앞의 `Publish`만.
  - 체크포인트: `Save { unless_state_file: true }` → `WritePeriod`.
  - 닫기(`close`): `Save { unless_state_file: false }` → 비어 있지 않으면 `HandOver` → `DeletePeriod` → `Publish`(`:179-188`, `:161-165`).
  - `load`: 모든 계정을 읽은 뒤 `Publish` 하나. 되돌리기(`restores`)는 `Publish`보다 **먼저** 해야 표시 이름이 Kotlin과 같습니다(Kotlin은 읽는 동안 되돌리고 마지막에 공개, `:78-92`).
- 효과 `k`를 실행하다 실패하면(Kotlin에서 예외가 나는 자리) 부르는 쪽은 `stopped_at(&mut outcome, k)`를 부르고 나머지를 건너뜁니다. 세션의 열린 기간이 Kotlin이 멈춘 때의 것으로 돌아갑니다(넘기기가 실패하면 기간은 열린 채 남고, 다음 닫기에서 같은 id로 다시 넘김).
- `failure`: Rust가 계산 중에 멈춘 경우입니다. 그 앞의 효과는 목록에 있고 실행해야 합니다(Kotlin도 그만큼은 한 뒤 던짐).
  - `UnsafeId`: 계정 id가 `[a-zA-Z0-9_-]+`가 아님(Kotlin `require`, `CaptureOutsideSession.kt:191`, `IllegalArgumentException`).
  - `TooLarge`, `OutOfMemory`: 계량 한도를 넘음, 할당 실패(6절, 11절). `TooLarge`는 기록이나 체크포인트가 만든 기간 파일이 다시 읽히지 않을 때도 나옵니다(10절). 그때 그 계정의 기간과 `period_id_used`는 바뀌지 않습니다. 같은 호출에서 그보다 먼저 돈 닫기(같은 서버의 다른 계정, 새 게임 날)는 효과와 함께 목록에 남아 있고, 부르는 쪽은 그 효과를 실행합니다(12절 5항).
- `period_id_used`: 이 호출이 새 기간을 열어 `period_id`를 썼는지. Kotlin은 `periodId()`를 기간을 열 때만 부릅니다(`:140`). 효과가 실패해 `stopped_at`이 그 새 기간을 되돌리면 거짓으로 돌아갑니다(Kotlin은 `periodId()`를 부르기 전에 멈춤, 12절 3항).
- `LoadOutcome.warnings`: `(계정, LoadWarning::Read(PeriodFailure) | AccountDiffers)`. Kotlin `load`의 `runCatching { … }.onFailure { warn() }`(`:83-88`) 하나마다 하나입니다. 되돌린 상태의 요약 갱신(`touch`)이 실패하는 것도 Kotlin에서는 같은 경고 하나입니다(C2-5가 셈).

C2.9(실패)와의 연결

- Kotlin `outsideWork`(`CaptureTracker.kt:142-144`)는 게임 밖 쪽 예외를 모두 세지 않는 경고로 바꿉니다. C2-5는 `Outcome.failure`, 효과 실행 실패, `LoadOutcome.warnings`를 그 경고로 바꾸면 됩니다. 병합과 그 응답의 다른 결과는 영향을 받지 않습니다(게임 밖 호출은 병합 뒤).

## 3. corpus 형식과 수

- 생성기: `app/src/test/java/io/github/fate_grand_automata/capture/CaptureC2OutsideCorpusTest.kt`. `FGA_C2_OUTSIDE_WRITE=1`이면 `native/fga-capture/tests/c2/outside/`를 다시 쓰고, 확인 테스트 `corpusMatchesTheKotlinOutsideLog`가 늘 메모리에서 다시 만들어 커밋된 파일과 바이트로 견줍니다. `everyScenarioReachesWhatItCovers`는 넘기기, 실패, 경고, 새 로그인이 아닌 `login/top`, 서버 모름이 corpus에 있는지와 이름이 겹치지 않는지 봅니다. `app/build.gradle.kts`가 폴더를 테스트 입력(`fga.captureC2Outside`)으로 잡습니다. `.gitattributes`는 `* -text`. 값은 모두 합성입니다.
- `values/`(값, 줄마다 JSON 객체 하나):
  - `between.json` 21건: `previous`, `next`(표, 로그인 응답, 시각), `delta`(Kotlin 인코딩), `isEmpty`.
  - `plus.json` 5건: `a`, `b`, `sum`, `aIsEmpty`, `aIsDefault`.
  - `add.json` 9건(단계 23): 시작 `period`와 `steps`(`add`, `withLogin`, 단계마다 결과 바이트).
  - `merge.json` 4건: `period`, `merged`, `isEmpty`.
  - `login.json` 14건: `text`, `at`, `breakdown`, `friendPoints`.
  - `source.json` 23건: `target`, `path`, `source`.
  - `game-day.json` 33건: 극단값(`Long.MIN_VALUE`, `Long.MAX_VALUE`, 1582년 전환 앞뒤, 기원전, 넘침 근처). 기존 계산 corpus `tests/c2/calc/game-day.json` 44줄은 `tests/c2_calc.rs`가 따로 봅니다.
  - `period-file.json` 47건: `text`(파일 바이트)와 읽은 결과. 읽힘 21건(`written`: 다시 쓴 바이트 20건과 `writtenFailure` 1건, `merged`: 같은 출처를 합친 뒤 쓴 바이트), 읽기 실패 26건(`failure`: Kotlin 예외 종류). 1차 검토에서 짝 없는 서로게이트 이스케이프 5건을 더했습니다(11절). 옛 형식(`logins` 없음, 출처 중복, 모르는 출처 이름, `script` 없음, 카드 표 없는 체크포인트), 따옴표 숫자, 중복 키, 들여 쓴 파일, 이스케이프, 모르는 키(최상위, 기간, 출처, 변화, 로그인, 서번트), 빠진 필드, `null`, 소수, 넘침, 숫자 아닌 맵 키, 뒤에 붙은 글자, 빈 파일, 잘린 파일.
- `sessions/<이름>.json`(37건): `covers`, `states`(상태 바이트 목록), `calls`. 호출마다 `call`, `t`, 입력(`load`: `ids`, `summaryTimes`. `setRunning`: `value`. `scriptStart`: `battle`, `server`. `collect`: `target`, `path`, `server`, `id`, `previous`, `next`(상태 번호), `newLogin`, `changed`. `delete`, `deleteEntry`: `id`(`deleteEntry`는 짝 없는 서로게이트가 있으면 `idUtf16`도). 하니스 작업: `saveAll`, `writePeriod`, `block`, `unblock`, `blockState`, `unblockState`, `failNextHandOver`, `dropAccount`), `periodId`(이 호출이 쓰거나 쓸 id), `servers`, `names`, `expect`(`failure`(Kotlin 예외 종류), `failedIn`(실패했을 때만, 11절), `periodIdUsed`, `warnings`, `handOvers`, `handOverFiles`(넘기는 순간의 파일), `open`, `files`(계정마다 기간 파일 텍스트와 `account-state.json`의 sha256)). 항목(`handOvers`, `open`)은 문자열에 짝 없는 서로게이트가 있을 때만 `utf16`(12절)이 붙습니다.
  - Kotlin 쪽은 진짜 `CaptureAccounts`와 `CaptureOutsideSession`을 임시 폴더에서 돌립니다. Rust 쪽은 효과를 실행하고 Kotlin 저장(`save`)을 흉내 내어(바뀐 상태만 씀) 호출마다 모든 효과와 파일을 견줍니다.
  - 목록 순서: 재시작 뒤 Kotlin의 순서는 `File.listFiles()`가 주는 폴더 순서를 따르고 파일 시스템마다 다릅니다(위 C2-0a "재시작 뒤의 순서"). 생성기는 `CaptureAccounts.load` 뒤 색인을 폴더 이름순으로 다시 놓아(`CaptureReplayHarness.kt`의 `listFoldersByName`, NTFS의 목록 순서와 같음) corpus 바이트가 Windows와 Linux에서 같게 합니다. 처음 올린 커밋은 이것이 없어 Linux CI에서 확인 테스트 두 개가 실패했습니다. Rust는 기록된 `ids` 순서로 읽으므로 이 순서를 그대로 따릅니다.
  - 호출 373개: `collect` 139, `setRunning` 92, `load` 55, `publish` 12, `scriptStart` 8, `scriptEnd` 8, `deleteEntry` 6, `serviceStop` 4, `delete` 3, `clear` 1, 하니스 작업 45(`saveAll` 20, `writePeriod` 16, `blockState` 2, `unblockState` 2, `failNextHandOver` 2, `block` 1, `unblock` 1, `dropAccount` 1). 넘기기 49, 실패 9(`IOException` 6, `IllegalStateException` 1, `IllegalArgumentException` 2; 실패한 곳은 `save` 2, `writePeriod` 2, `deletePeriod` 1, `handOver` 2, `unsafeId` 2), 경고 2. 1차 검토 전에는 25열, 호출 249, 넘기기 37, 실패 6이었고, 1차 검토 뒤에는 33열, 호출 324, 넘기기 45, 실패 7이었습니다.
  - 다룬 것: `CaptureOutsideSessionTest`, `CaptureOutsideHooksTest`, `OutsideLogStoreTest`(열린 기간 쪽), `AccountDeltaTest`, `OutsidePeriodTest`, `LoginGrantTest`, `GameDayTest`, `CaptureC2QuirksAppTest`의 게임 밖 경우. 특이 동작 9, 10, 14~18, 21. 04:00(GMT+9) 날 경계(전투 스크립트 밖과 안), 한 서버의 두 계정, 두 서버 동시, 서버 모름, 다른 서버의 스크립트, 새 로그인이 아닌 로그인(실패한 로그인, 스냅숏을 바꾸지 않는 로그인), 과일만 바뀐 기간, 기간이 열린 채 지운 계정, 이름 바꾸기 뒤 `publish`, 새 계정의 첫 기간 파일 전 저장, 넘기기 실패 뒤 같은 id로 다시 넘김, 막힌 기간 파일(폴더)의 쓰기와 지우기 실패, 안전하지 않은 id, 요약보다 오래된 체크포인트와 새 체크포인트, 카드 표 없는 옛 체크포인트, 재시작 넷을 거친 기간, 아주 큰 시작 시각(`* 1000` 넘침). 1차 검토에서 더함: 특이 동작 17의 순서가 결과를 가르는 경우, 감싼 시작 시각이 같은 게임 날이라 닫지 않는 경우, 기간 파일 문자열의 짝 없는 서로게이트 5가지, 막힌 상태 파일(폴더)의 저장 실패(11절). 2차 검토에서 더함: 짝 없는 서로게이트만 다른 출처 경로와 기간 id(지우기 포함), 새 게임 날 로그인의 넘기기 실패와 저장 실패(12절).
- 합계 46개 파일(`.gitattributes` 포함), 540,227 바이트.

## 4. 같음 확인

| 대상 | 테스트 | 결과 |
|---|---|---|
| 값 corpus | `tests/c2_outside.rs`(`account_delta_between_equals_kotlin_on_every_pair`, `account_delta_plus_equals_kotlin`, `outside_period_add_and_with_login_equal_kotlin`, `merge_duplicate_sources_equals_kotlin`, `login_grant_equals_kotlin_on_every_text`, `change_source_of_a_path_equals_kotlin`, `game_day_equals_kotlin_on_the_extremes`, `period_files_read_and_write_like_kotlin`) | `between` 21, `plus` 5, `add` 9(단계 23), `merge` 4, 로그인 14, 출처 23, 게임 날 33, 기간 파일 47(읽힘 21, 실패 26). 값과 바이트 모두. 다름 0 |
| 세션 corpus | `tests/c2_outside.rs` `every_session_replays_like_kotlin` | 37열, 호출 373개. 호출마다 실패 여부(Rust가 계산한 실패는 예외 종류까지)와 실패한 곳(`failedIn`: `save`, `writePeriod`, `deletePeriod`, `handOver`, `publish`, `unsafeId`), `period_id_used`(효과를 실행하고 `stopped_at`을 부른 뒤), 경고 수, 넘긴 항목(이름, 짝 없는 서로게이트가 있으면 `utf16` 포함)과 그 순간의 파일, 공개 목록, 호출 뒤의 기간 파일 텍스트와 상태 파일 sha256. 합계를 고정합니다: 호출 373, 넘기기 49, 경고 2, 실패한 곳별 수(위 3절). 다름 0 |
| 게임 날 계산 corpus | `tests/c2_calc.rs` `game_day_equals_kotlin_on_every_row` | 44줄, 다름 0 |
| 옛 파일 corpus | `tests/c2_old_files.rs` `every_old_file_case_reads_like_kotlin` | 46건 모두 실행(기간 19건 포함, `LATER_STEPS` 없앰). `openPeriods`(기본값까지 적은 기간), `closedEntries`, `outsideWarnings`, 되돌린 계정의 요약과 갱신 시각과 표시 이름, 상태 파일 바이트. 다름 0 |
| 합성 단계 열(형식 4) | `tests/c2_steps.rs` | 아래 5절. 다름 0 |
| 녹화 단계 열(로컬, 커밋 안 함) | `tests/c2_steps.rs`, `FGA_C2_STEPS_DIR` | 7열(KR, JP), 응답 줄 99, 병합 96단계(바뀜 91), 명단 줄 23, 작업 줄 35, 주회 호출 35, 주회 수집 96, 전달 8, `finish` 7, 게임 밖 줄 124(호출 124: `collect` 96, `setRunning` 14, `load` 7, `scriptEnd` 7), 넘기기 7. 다름 0 |
| PC 속도 측정의 값 | `tests/c2_speed.rs` `rust_outside_times_on_the_pc` | 26,500행 상태 위 기간 파일 4,958,580 바이트가 Kotlin과 같음, `AccountDelta`, 로그인 보상이 같음 |

- 옛 파일 사례에서 되돌리기는 Kotlin처럼 요약의 `lastUpdateTime`(`summary.json`, 또는 요약 없는 폴더의 읽은 상태)을 먼저 보고(`Restore::applies`), 그다음 상태 파일을 읽습니다. 상태를 읽지 못하면 Kotlin `stateOf`처럼 "saved account state is unreadable" 경고를 더하고 되돌리지 않습니다(`period-checkpoint-without-state-file`).

## 5. 단계 열 내보내기(형식 4)

- `CaptureReplayHarness`에 `onOutside` 기록 고리를 더했습니다(테스트 전용). 고리가 있으면 `CaptureAccounts.load` 뒤 색인을 폴더 이름순으로 다시 놓습니다(3절의 목록 순서와 같은 까닭). 게임 밖 세션 호출(`load`, `setRunning`, `scriptStart`, `scriptEnd`, `serviceStop`, `collect`, `delete`, `clear`, `deleteEntry`, `publish`)마다 호출 이름, 인자, 새 기간 id를 썼는지, 실패(예외 종류), 넘긴 항목, 호출 뒤 공개 목록, 계정마다 서버와 표시 이름, 호출 앞뒤의 기간 파일 바이트를 받습니다. 고리가 없으면 하니스는 그대로입니다(`CaptureReplayGoldenTest` 통과).
- 줄 형식: 첫 줄 `{"format":4,…}`.
  - 게임 밖 세션에 닿은 줄에 `outside`(호출 목록)가 붙습니다. 호출: `call`, 인자(`ids`, `value`, `battle`, `server`, `path`, `id`, 짝 없는 서로게이트가 있으면 `idUtf16`), `periodId`, `periodIdUsed`, `servers`, `names`, `failure`, `handOvers`, `open`(항목: `id`, `accountId`, `accountName`, `startedAt`, `endedAt`, `period` 바이트, 짝 없는 서로게이트가 있을 때만 `utf16`), `filesBefore`, `files`(계정마다 `sha256`, `len`, 합성 열은 `utf8`까지). 실패했을 때만 `failedIn`(실패한 곳, 3절과 같은 이름, 1차 검토에서 더함)이 붙습니다. 실패가 없는 줄의 바이트는 전과 같습니다.
  - 응답 줄의 `collect`가 받는 상태는 그 줄의 병합 이전 상태와 결과이고, `new_login`은 그 줄의 병합 결과입니다.
  - 주회 호출 없이 게임 밖 호출만 있는 작업(`deleteAccount`, `rename`, `serviceStop`, `deleteOutsideEntry`, `clearOutsideEntries`, `deleteAll`)에도 작업 줄이 생깁니다(합성 7줄). 이 줄에는 `run`이 없고, 기존 작업 줄 수(69)에 세지 않습니다.
- Rust는 열마다 임시 폴더와 `OutsideSession` 하나를 이어 가며 같은 호출을 하고, 효과를 실행해 넘긴 항목, 공개 목록, 기간 파일을 견줍니다. 하니스가 세션 밖에서 파일을 바꾼 곳은 `filesBefore`에서 알 수 있고, 합성 열에서는 그 바이트를 그대로 써 두고 이어 갑니다. 그런 곳은 1곳입니다(`appRestartWithANewerSummarySkipsTheBaseline`의 `unstashFile` 뒤 `load`). 1차 검토 뒤로는 덮어쓴 곳을 세어 이 한 곳(`appRestartWithANewerSummarySkipsTheBaseline #5 load`)으로 고정하고, 수나 자리가 다르면 실패합니다. 녹화 열에서는 그런 곳이 있으면 다름으로 셉니다(0곳).
- 실패한 곳 비교(1차 검토): Rust가 실패시킨 효과의 종류를 `failedIn`과 견줍니다. 합성 열과 녹화 열에 게임 밖 실패가 하나도 없어, 이 비교를 깨도 실패하지 않습니다(가드로 확인되지 않음, 11절). 실패는 세션 corpus가 다룹니다.
- 고정한 수(기존과 같음): 15열, 응답 줄 93, 병합 92단계, 명단 줄 11, 작업 줄 69, 주회 호출 75(`finish` 4), 주회 수집 92, 전달 8, `finish` 4.
- 더 고정한 수: 게임 밖 줄 168(응답 줄 92, 작업 줄 76), 게임 밖만 있는 작업 줄 7, 게임 밖 호출 180(`collect` 92, `setRunning` 35, `load` 18, `scriptEnd` 16, `scriptStart` 12, `clear` 2, `delete` 2, `deleteEntry` 1, `publish` 1, `serviceStop` 1), 넘기기 23.
- 커밋된 열 가운데 이 단계를 다루는 것: `gameDayBoundaryOutsideBattleScript`, `loginDuringBattleScriptOnNewGameDay`, `krAndJpAccountsActiveTogetherAcrossTheGameDay`, `accountDeletedWhileOutsidePeriodOpen`, `twoAccountsAlternateOnTheSameServer`, `twoServersSavedAndClosedInOneStep`, `appRestartRestoresTheBaseline`, `appRestartWithANewerSummarySkipsTheBaseline`, `twoServersRestartWithOpenPeriodsClosingAtDifferentSeconds`, `lifecycleCallsRenameFlushAndDeletes`.

## 6. 상한과 계량

`outside-period.json` 읽기(C-8)

- #971의 도우미를 씁니다(10절). 폴더이거나 없으면 `Missing`. 연 파일의 길이가 `READ_LIMIT`(= 2 × `STATE_CAP`, 128 MiB)를 넘으면 한 바이트도 읽지 않고 `TooLarge`입니다(`file_bytes`).
- 길이만큼 `try_reserve_exact`로 잡고 `READ_LIMIT + 1` 바이트까지만 읽습니다. 예약 실패와 `read_to_end`의 `OutOfMemory`는 `TooLarge`, 다른 읽기 오류는 `Unreadable`입니다.
- 테이프 해석은 `file_tape`로 `READ_MEMORY`(128 MiB) 예산 안에서 합니다. 넘거나 할당이 실패하면 `TooLarge`.
- 값으로 푸는 할당은 모두 `Meter`(상한 `STATE_CAP`, 64 MiB)를 거칩니다. 문자열(기간 id, 계정 id, 출처 경로), 따옴표 숫자의 임시 사본(맵 키 포함), 기준선 표 텍스트(정규 텍스트로 다시 씀)와 이름, 그 `Arc`, 표 목록과 이름 색인(해시 표), 출처와 로그인 목록, 맵을 셉니다. 넘거나 할당이 실패하면 `TooLarge`.
- 엄격함: 모르는 키는 실패, 빠진 필수 필드는 실패, 같은 키는 뒤의 값(맵은 첫 위치에 마지막 값), 따옴표 숫자와 대소문자 섞인 불리언은 Kotlin `Json`처럼 받습니다. 실패는 `ReadPeriod::Failed(Unreadable | TooLarge)`이고 `load`는 그 계정을 건너뛰며 경고 하나를 셉니다.

세션이 쓰는 계량기(2차 검토 뒤, 11절, 12절)

| 계량기 | 몇 개 | 세는 것 | 가장 많이 |
|---|---|---|---|
| 호출의 계량기(`Outcome`이 듦, `OutsideSession::outcome`) | 세션 호출(`collect`, `set_running`, `script_start`, `service_stop`, `delete`, `clear`, `delete_entry`, `publish`, `load`)마다 하나. `stopped_at`은 받은 `Outcome`의 것을 이어 씀 | 아래 목록 | `cap`(기본 `STATE_CAP`, 64 MiB). 그 호출이 닫는 모든 계정과 `load`가 읽는 모든 파일에 걸친 합 |
| 기간 파일 읽기의 값 계량기(`read_period_file_with`) | `load`가 읽는 파일마다 하나 | 파일에서 푼 값(문자열, 맵, 기준선 표와 `Arc`, 출처와 로그인 목록) | 파일마다 `cap`. 읽은 `Pending`은 복사 없이 세션으로 옮겨 가 열린 기간이 됨 |
| 기간 파일 읽기의 해석 예산(`file_tape`의 `Budget`) | 파일마다 하나 | 테이프, 키 색인 | 파일마다 `memory`(`READ_MEMORY`, 128 MiB). 읽은 뒤 놓음 |

- 읽기 둘을 호출의 계량기로 옮기지 않은 까닭: 둘은 #971의 파일 읽기 도우미의 단위(파일 하나)이고, 같은 함수를 옛 파일 corpus와 `read_period_file`(C2-5가 부를 수 있음)도 씁니다. 읽기 한도는 파일마다의 한도(10절 `fits_read`, 쓴 것은 그 한도로 다시 읽혀야 함)입니다. 그래서 `load` 한 번이 들 수 있는 것은 파일마다 `cap`(값)과 `memory`(해석, 잠깐)에 호출의 계량기 `cap`을 더한 것입니다.
- 호출의 계량기가 세는 것. 모두 만들기 전에 세고, 모두 실패할 수 있습니다.
  - `AccountDelta::between`(아이템, 카드 수 맵), `OutsidePeriod::add`, `with_login`(`with_login_metered`), 기간 복사(`try_clone`, 출처 경로와 계정 id 포함), 출처 경로(`ChangeSource::of_metered`, `Wtf8`).
  - 새 기간과 `Pending`의 `Arc`, 기간 id와 계정 id(`Wtf8::copy_str`, `Wtf8::copy`), 계정 이름과 서버 이름의 복사(`Outcome::text`), 기준선 표 목록(`baseline_of`, 표 6개까지, `Arc`만 복제).
  - 효과 목록, 효과마다의 되돌림 표시(`marks`), 되돌림 기록(`undo`), 공개 목록과 그 문자열, 닫거나 지울 계정 목록(`gather`), 세션의 기간 목록 늘리기.
  - `load`: 되돌리기 목록, 경고 목록, 기준선 표 목록 복사(`copy_tables`), 기간의 `Arc`, 파일에서 읽은 기간의 복사(공유될 때만)와 같은 출처 합치기(2차 검토에서 파일마다의 계량기에서 옮김). 합치기가 거절되면 전처럼 그 파일의 경고 하나입니다.
  - `stopped_at`: 지운 기간을 다시 넣을 자리(`reserve`). 용량이 남아 있어 실제로는 세지도 잡지도 않습니다(12절 5항).
- 넘으면 `Outcome.failure = TooLarge`, 할당이 실패하면 `OutOfMemory`입니다. 그 앞의 효과는 목록에 있고 실행합니다(Kotlin이 던지기 전까지 한 것). 차이 계산에서 넘으면 그 계정의 기간은 바뀌지 않습니다(단위 테스트 `an_account_delta_over_the_cap_is_an_outside_failure_that_changes_nothing`).
- 합은 그 호출의 모든 계정에 걸칩니다. 예(12절 5항): 기간 파일 6,468,970 바이트(출처 90,000)인 계정 넷에서 `set_running(false)`는 효과 12개(넘기기 3) 뒤 `TooLarge`이고 한 계정이 열린 채 남습니다.

세션 밖에서 쓰는 계량기(C2-5나 테스트가 부름)

- 되돌리기(`restore_resource_baseline`): C2-5가 `Restore`마다 부르고, 자기 계량기(`ReadOptions.cap`)로 표 목록을 셉니다. 가장 많이 상태의 표 수 + 6개의 목록입니다.
- `write_period_file`: 흘려 쓰므로 계량기가 없습니다. `Pending::to_bytes`, `OutsidePeriod::to_json`(바이트 비교, 값 corpus)은 출력 계량기(`MAX_OUTPUT`, 64 MiB) 하나씩입니다.
- `Outcome::default()`: 빈 `Outcome`이고, 그 계량기는 세지 않습니다(하니스의 세션 밖 작업). 세션은 이제 쓰지 않습니다(`load` 끝의 `std::mem::take`를 없앰).
- `_metered`가 없는 값 함수(`AccountDelta::between`, `plus`, `OutsidePeriod::add`, `with_login`, `merge_duplicate_sources`): 저마다 `STATE_CAP` 계량기를 만듭니다. 값 corpus용이고, 세션은 `_metered` 쪽을 호출의 계량기로 부릅니다.
- `open_entries()`(자기 계량기)는 2차 검토에서 지웠습니다.

세지 않는 것(상수 상한)

- `stopped_at`의 되돌림: 기록을 거꾸로 풀어 `Arc`를 제자리에 돌려놓습니다. 새로 잡는 것은 위의 다시 넣을 자리뿐입니다.
- `Arc::new` 자체: 계량기가 크기를 먼저 세지만(`Meter::arc`), 표준 `Arc`는 할당 실패를 돌려주지 못합니다(안정판에 `try_new` 없음). 크기는 `Pending`, `OutsidePeriod`의 고정 크기입니다.
- 로그인 응답의 정규화(`login_friend_points`, `login_breakdown`의 `canonical`): C1의 `Budget`(`MAX_OUTPUT`)으로 셉니다. 행의 `nid`, `resCode`는 복사하지 않고 정규 텍스트의 바이트로 견줍니다(`period.rs` `plain_content`). 정규 텍스트의 문자열 이스케이프는 따옴표, 역슬래시, 제어 문자뿐이라 `login`, `00`과 견줄 때 풀 필요가 없습니다. 단위 테스트 `a_login_row_is_matched_on_its_canonical_text_without_a_copy`.
- `load`의 경로(`accounts_dir.to_path_buf()`, 파일마다 `join`): 경로 길이만큼이고, 파일마다 잠깐 듭니다.

쓰기

- `write_period_file`은 `write_state_file`과 같은 길입니다: 부모 폴더 만들기, `<이름>.tmp`에 `BufWriter`로 쓰기, `flush`, 이름 바꾸기 한 번, fsync 없음(C2.4). 기준선 표 텍스트는 따옴표 없이 그대로 들어갑니다.
- 기준선에 `null` 텍스트가 있으면 임시 파일을 만들기 전에 거절합니다(`PeriodFailure::Unwritable`, Kotlin은 `JsonEncodingException`, 7절).
- `Pending::to_bytes`는 길이를 먼저 세고 `MAX_OUTPUT`(64 MiB)을 넘으면 `TooLarge`입니다. 파일 쓰기는 흘려 쓰므로(`write_to`) 이 한도가 없습니다.

계정 상한(C2.8)과 `held_bytes`

- `OutsideSession::held_bytes(account, state)`: 그 계정의 열린 기간의 힙(`OutsidePeriod::held_bytes`, 기간 id)과, 기준선 표 가운데 `state`의 같은 이름 표와 같은 `Arc`가 **아닌** 것의 바이트를 더합니다. `state`에는 그 계정의 지금 상태를 넘깁니다.
  - 상태가 바뀌지 않았으면 기준선은 상태와 같은 텍스트라 0을 더합니다. 상태가 바뀐 뒤(예: 수집이 꺼졌거나 전투 스크립트 중이라 체크포인트가 없음) 기준선이 이전 판을 붙들고 있으면 그 바이트를 셉니다.
- 계정 하나의 합: 상태(C2-1 `AccountState`) + `held_bytes(account, 지금 상태)` + 해석이 끝나 아직 병합하지 않은 응답(`ParsedResponse::held_bytes`) + run(C2-3 `RunSession::held_bytes`, C2-3 기록대로 아직 계정 상한에 세지 않음). 어디서 견주고 넘으면 무엇을 할지는 C2-5가 정합니다(8절).

## 7. 알고 있는 차이

- 상한(기간 파일 읽기 128 MiB, 해석 128 MiB, 값 64 MiB, 호출마다의 계량 64 MiB, `to_bytes` 64 MiB)은 설계가 받아들인 차이입니다(Kotlin에는 없음). 실제 기간 파일은 상태 크기(최대 약 5 MB) 정도라 닿지 않습니다.
- 다시 읽히지 않을 기간과 되돌리기를 `TooLarge`로 버리는 것(10절)도 Kotlin과 다릅니다. Kotlin은 그런 기간 파일을 쓰고, 다음 시작에서 읽지 못하거나 메모리를 다 씁니다.
- 시각: Kotlin은 한 `collect` 안에서 `now()`를 여러 번 읽습니다(`CaptureOutsideSession.kt:121`, `:127`, `:139`, `:181`). Rust는 호출마다 시각 하나를 받습니다. 그 사이에 시계가 넘어가는 경우만 다르고, corpus와 단계 열(시계 고정)에서는 같습니다.
- 기준선에 `null` 표가 있는 기간을 쓸 때: Kotlin은 `outside-period.json.tmp`를 쓰다가 던져 반쯤 쓴 임시 파일을 남기고(`OutsideLogRepository.kt:101-109`), Rust는 임시 파일을 만들지 않습니다. `outside-period.json` 자체와 기간은 두 쪽이 같습니다.
- `AccountDelta.between`의 메모리 부족: Kotlin은 `runCatching`(`AccountDelta.kt:51`, `:87`)으로 `OutOfMemoryError`까지 삼켜 빈 차이를 냅니다(기록하지 않고 체크포인트만 함). Rust는 같은 카드 표를 세지 않고 건너뛰어 그 몫의 할당이 없고, 할당이 실패하면 `OutOfMemory`입니다(효과 없음, C2-5가 경고로 바꿈). 그래서 메모리가 모자랄 때 두 쪽이 다를 수 있습니다. 입력만으로는 생기지 않습니다(설계 0027 C2.8).
- 그 밖의 차이는 값, 세션, 옛 파일 corpus와 합성, 녹화 단계 열에서 찾지 못했습니다.

Kotlin에서 이상해 보인 것(바꾸지 않음, Rust도 같게 맞춤)

- `app/src/main/java/io/github/fate_grand_automata/capture/CaptureOutsideSession.kt:36-37`: 기준선 표를 `JsonUnquotedLiteral`로 쓰는데, 이 함수는 `null` 글자를 거절합니다. 그래서 기준선 표가 `null`인 기간 파일은 읽히지만(`:35`) 다시 쓰지 못하고(`JsonEncodingException`), 그 계정의 기록과 체크포인트가 그 뒤로 모두 실패합니다. 그런 파일을 읽으면 되돌리기가 `null` 텍스트를 상태에 넣고(`CaptureAccounts.kt:406`), 다음 기록이 그것을 기준선으로 가져가므로 앱 안에서도 이어집니다. corpus `period-file.json`의 `baseline-null-value`(`writtenFailure`).
- `CaptureOutsideSession.kt:125`: 새 로그인인지를 `rawLoginResponse`의 객체 동일성(`!==`)으로 봅니다(설계와 지시문은 `:139`라고 적었지만 지금 코드는 `:125`). Rust는 C2-1 병합의 `new_login`을 씁니다. corpus와 단계 열에서 같습니다.
- `CaptureOutsideSession.kt:65`, `:121`, `:185`: 초를 `* 1000`으로 밀리초로 바꿀 때 조용히 넘칩니다.
  - `:65`(공개)와 `:185`(넘기기)는 세션 `a-huge-start-time-wraps-in-the-game-day`가 다룹니다.
  - 처음 기록은 이 세션이 `:121`(로그인 때 게임 날 비교)도 다룬다고 적었는데, 틀렸습니다. 이 세션의 시작 시각(9223372036854776)은 감싸도 포화해도 다른 날이라, `:121`의 감싸기를 바꿔도 결과가 같았습니다(검증자 지적).
  - `:121`은 1차 검토에서 더한 `q10-a-start-time-that-wraps-into-the-same-game-day-keeps-the-period`가 다룹니다. 시작 시각이 지금 + 18446744073709551이라, 감싸면 같은 날이 되어 닫지 않고, 포화하면 닫습니다.
- `CaptureAccounts.kt:405-406`: 되돌리기는 `userGame`, `tblUserGame`, `userItem`을 체크포인트에 없어도 늘 상태에서 뺍니다. 그래서 `userGame`이 없는 체크포인트를 되돌리면 그 계정 상태의 `userGame`(그리고 요약의 바탕)이 사라집니다. 카드 표는 체크포인트에 있을 때만 바꿉니다.
- `CaptureAccounts.kt:406`: 체크포인트의 표 텍스트를 확인 없이 상태에 넣습니다(배열이 아닌 텍스트, `null` 포함).
- `CaptureAccounts.kt:407-409`: 되돌린 상태를 `resident`, `dirty`에 먼저 넣고 `touch`(요약 갱신)를 부릅니다. 요약이 실패하면 경고가 하나 나고, 상태는 되돌린 채 나중에 저장되지만 색인의 요약은 옛 값으로 남습니다.
- `CaptureTracker.kt:303-311`(`delete()`), `:313-318`(`rename`), `:320-326`(`delete(userId)`): 이 세 곳의 게임 밖 호출은 `outsideWork`로 감싸지 않아 예외가 밖으로 나갑니다. `delete(userId)`에서 기간 파일 지우기가 실패하면 `stored.delete`에 닿지 않습니다.

## 8. C2-5가 정할 것

- 효과 실행기: 효과를 순서대로 실행하고, 실패하면 `stopped_at(&mut outcome, k)` 뒤 멈춥니다. `outsideWork`로 감싼 호출(`CaptureTracker.kt:133`, `:138`, `:165`, `:217`, `:264`, `:274`, `:275`, `:278`)은 세지 않는 경고로, 감싸지 않은 세 곳(7절)은 지금처럼 던질지 정합니다.
- `load`의 되돌리기: `Restore::applies(요약의 lastUpdateTime)`을 먼저 보고, 참일 때만 상태를 얻어(`stateOf`) `restore_resource_baseline`을 부르고, 결과를 `resident`, `dirty`, 요약에 반영합니다. 모두 `Publish` 효과보다 먼저입니다. 경고 수는 `LoadOutcome.warnings`와 요약 실패의 합입니다.
  - `Err(TooLarge)`(되돌린 상태가 다시 읽히지 않음)와 `Err(OutOfMemory)`(표 목록의 할당 실패)이면 상태를 그대로 두고 경고 하나를 셉니다. 기간은 이미 열려 있습니다. Kotlin에서 되돌리기가 던질 때와 같은 자리입니다(`CaptureOutsideSession.kt:86-88`, `periods[id] = saved` 뒤의 `runCatching`).
- 기간 id: Rust는 `collect`마다 후보 id를 받고 `period_id_used`로 썼는지 알려 줍니다. Kotlin은 기간을 열 때만 `periodId()`(UUID)를 부릅니다. 호출마다 UUID를 만들지, 쓰지 않은 후보를 다음에 다시 쓸지 정합니다(id 값은 저장 바이트에 들어가므로 Kotlin처럼 열 때 하나).
- `Servers` 맵: `collect`, `script_start`에 열린 기간의 모든 계정과 응답 계정의 `accounts.serverOf`를 넘깁니다. 매 호출 맵을 만들지, 세션이 들고 있을지 정합니다.
- `held_bytes`를 계정 상한에 언제 더하고(응답마다, 저장 때), 넘으면 무엇을 할지(기간을 닫을지, 기록을 거절할지). run의 `held_bytes`를 함께 셀지도 C2-3에서 넘어온 몫입니다.
- 기간 파일 읽기의 빠른 길: 지금은 정확한 길(테이프 해석과 정규 텍스트 다시 쓰기)만 있고, 5 MB 파일에 PC에서 약 31 ms로 Kotlin과 비슷합니다([capture-c2-speed.md](capture-c2-speed.md) "PC (C2-4)"). C2-1 `account-state.json` 읽기의 정규 텍스트 빠른 길과 같은 것을 붙일지 속도 라운드에서 정합니다.
- C2-3 8절: run `collect`가 실패한 응답에서 게임 밖 기록을 할지.
- `OutOfMemory`(1차 검토): 세션 호출의 `Outcome.failure = OutOfMemory`는 다른 게임 밖 실패와 같이 세지 않는 경고 하나로 바꿉니다(`outsideWork`). 그 앞의 효과는 실행하고, 세션은 멈춘 상태 그대로 이어 갑니다. Kotlin에서 `OutOfMemoryError`가 그 자리에서 던져져 `outsideWork`의 `runCatching`이 받는 것과 같은 자리입니다. 되돌리기의 `Err(OutOfMemory)`는 위 `Err(TooLarge)`와 같습니다.
- 거절된 `keep`(2차 검토): `Outcome.failure = TooLarge`여도 목록의 효과(그 앞에 돈 다른 계정과 새 게임 날의 닫기)는 다른 실패 때처럼 실행합니다.
- 기간 파일에서 온 문자열(2차 검토, 12절): `OpenEntry`의 `id`, `account_id`, 기간의 `account_id`, 출처의 `path`는 `Wtf8`입니다.
  - Kotlin `String`으로: `Wtf8::utf16()`의 단위를 `jchar` 배열에 담아 JNI `NewString`으로 만듭니다. UTF-16 단위를 그대로 받으므로 짝 없는 서로게이트가 Kotlin이 읽은 그 문자로 들어갑니다. 출처 경로가 없으면(`None`) `null`입니다.
  - `NewStringUTF`는 쓰지 않습니다. 수정 UTF-8은 보조 평면 문자를 서로게이트 둘(6바이트)로 적어, `Wtf8`의 4바이트를 다르게 읽습니다.
  - `deleteEntry(entryId)`는 거꾸로 `GetStringLength`, `GetStringRegion`으로 단위를 얻어 `Wtf8::from_utf16`으로 넘깁니다.
  - 그렇게 만든 Kotlin 문자열이 로그 화면의 키(`CaptureLogItem.kt:8`, `LogScreen.kt:244`)와 `OutsideLogStore.add`(`OutsideLogRepository.kt:74`)로 갑니다. 지금 Kotlin과 같은 값이라 충돌도 Kotlin과 같습니다.
  - Kotlin에서 Rust로 가는 다른 문자열(계정 id, 응답 경로, `periodId()`, 서버 이름)은 지금 `&str`입니다. 계정 id는 안전한 id, 경로는 URL 경로, 기간 id는 UUID라 짝 없는 서로게이트가 없습니다. JNI에서 `&str`로 바꾸지 못하는 문자열이 오면 어떻게 할지 C2-5가 정합니다.
- `stopped_at`이 `Err`일 때(2차 검토, 12절 5항): 세지 않는 경고 하나(`outsideWork`와 같음)를 남기고, `publish()`의 `Publish`를 실행해 공개 목록을 세션과 맞춥니다. 운영에서는 생기지 않는 길입니다.

## 9. 가드 확인

보호하는 줄이나 corpus 한 바이트를 바꿔 보고, 테스트가 실패하는 것을 확인한 뒤 되돌렸습니다. #971 병합 전에 37건을 모두 실패로 확인했습니다. 병합 뒤 그 가운데 4건은 지운 코드를 가리켜 10절의 가드로 바꾸었습니다(아래 표에서 지움). 남은 33건 가운데 Rust 쪽 30건(corpus 한 바이트 세 건의 Rust 테스트 포함)을 바뀐 코드에서 다시 돌려 모두 실패를 확인했습니다. Kotlin 쪽 확인 6개(corpus와 단계 열 한 바이트 세 건의 Kotlin 테스트, Kotlin 하니스와 생성기 세 건)는 그 뒤 Kotlin과 corpus가 바뀌지 않아 다시 돌리지 않았습니다.

| 바꾼 것 | 실패한 테스트 |
|---|---|
| `delta.rs` `friend_point_change`의 뺄셈 방향 | `c2_outside` `account_delta_between_equals_kotlin_on_every_pair` |
| `delta.rs` 같은 카드 표 건너뛰기를 다른 표에서 건너뛰게 | `c2_outside` `account_delta_between_…` |
| `delta.rs` `plus`의 `qp`를 뺄셈으로 | `c2_outside` `account_delta_plus_equals_kotlin` |
| `period.rs` `add`가 다른 출처를 남기지 않게 | `c2_outside` `outside_period_add_and_with_login_equal_kotlin` |
| `period.rs` `ChangeSource::of`의 `gacha/` 조건 | `c2_outside` `change_source_of_a_path_equals_kotlin` |
| `period.rs` 모르는 출처 이름을 `Shop`으로 | `c2_outside` `period_files_read_and_write_like_kotlin`, `c2_old_files` `every_old_file_case_reads_like_kotlin` |
| `period.rs` 로그인 보상의 음수를 0으로 바꾸지 않게 | `c2_outside` `login_grant_equals_kotlin_on_every_text` |
| `period.rs` `game_day`의 시차 9 h → 8 h | `c2_calc` `game_day_equals_kotlin_on_every_row`, `c2_outside` `game_day_equals_kotlin_on_the_extremes` |
| `period.rs` `game_day`가 늘 그레고리력 | `c2_outside` `game_day_equals_kotlin_on_the_extremes` |
| `outside.rs` `load`에서 같은 출처를 합치지 않게 | `c2_outside` `every_session_replays_like_kotlin`, `c2_old_files` `every_old_file_case_…` |
| `outside.rs` 되돌리기의 요약 시각 비교를 늘 참으로 | 단위 `a_restore_moves_the_resources_to_the_end_and_keeps_cards_the_checkpoint_lacks`, `c2_old_files` `every_old_file_case_…`, `c2_outside` `every_session_…` |
| `outside.rs` 되돌리기가 체크포인트에 없는 카드 표도 뺌 | 단위 `a_restore_moves_…`, `c2_old_files` `every_old_file_case_…` |
| `outside.rs` 닫기의 `endedAt = max(…, now)`를 끔 | 단위 `a_new_period_publishes_then_saves_then_writes_its_file`, `c2_steps` `every_synthetic_flow_replays_its_state_chain_like_kotlin`, `c2_outside` `every_session_…` |
| `outside.rs` 기록 뒤 `WritePeriod`를 빼고 `Save`만 | 단위 `a_new_period_publishes_…`, `c2_outside` `every_session_…`, `c2_steps` `every_synthetic_flow_…` |
| `outside.rs` 기간을 열 때 `period_id_used`를 세우지 않게 | 단위 `the_period_id_is_used_only_when_a_period_opens`, `c2_outside` `every_session_…` |
| `outside.rs` `stopped_at`이 되돌리지 않게 | 단위 `a_failed_effect_puts_the_periods_back_to_where_kotlin_stopped`, `c2_outside` `every_session_…` |
| `outside.rs` 안전하지 않은 id 검사 끔 | 단위 `an_unsafe_id_fails_before_the_period_is_removed`, `c2_outside` `every_session_…` |
| `outside.rs` 폴더 없을 때 파일 효과를 내지 않는 검사 끔 | 단위 `without_a_directory_nothing_is_saved_written_or_deleted` |
| `outside.rs` 기준선 표를 복사(`Arc` 공유 대신) | 단위 `the_baseline_shares_the_state_text_and_only_unshared_text_is_held` |
| `outside.rs` `held_bytes`가 공유한 표도 셈 | 단위 `the_baseline_shares_…` |
| `outside.rs` `collect`의 차이 계산 계량기를 `STATE_CAP`으로 | 단위 `an_account_delta_over_the_cap_is_an_outside_failure_that_changes_nothing` |
| `outside.rs` `Over::OutOfMemory`를 `TooLarge`로 | 단위 `an_account_delta_over_the_cap_…` |
| `period_file.rs` 바이트 길이 검사 끔 | 단위 `a_period_file_over_the_read_limit_is_refused_before_it_is_parsed` |
| `period_file.rs` 읽기 계량기를 `STATE_CAP`으로(한도 무시) | 단위 `a_baseline_over_the_account_cap_is_refused` |
| `period_file.rs` 폴더를 `Missing`으로 보지 않게 | 단위 `a_missing_file_or_a_folder_reads_as_missing` |
| `period_file.rs` `null` 기준선 검사 끔 | 단위 `a_null_baseline_table_is_not_written`, `c2_outside` `period_files_…` |
| `period_file.rs` 이름 바꾸기 대신 복사 | 단위 `a_written_period_reads_back_to_the_same_bytes` |
| `tests/c2/outside/values/between.json` 한 바이트 | `c2_outside` `account_delta_between_…`, Kotlin `corpusMatchesTheKotlinOutsideLog` |
| `tests/c2/outside/sessions/a-period-that-holds-only-fruit-changes.json` 한 바이트(`startedAt`) | `c2_outside` `every_session_…`, Kotlin `corpusMatchesTheKotlinOutsideLog` |
| `tests/c2/steps/gameDayBoundaryOutsideBattleScript.jsonl` 넘긴 항목의 한 바이트 | `c2_steps` `every_synthetic_flow_…`, Kotlin `committedStepsMatchWhatTheExporterProducesNow` |
| Kotlin corpus 생성기가 실패를 기록하지 않게 | Kotlin `everyScenarioReachesWhatItCovers` |
| Kotlin 하니스가 넘긴 항목을 기록하지 않게 | Kotlin `committedStepsMatchWhatTheExporterProducesNow` |
| `listFoldersByName`이 이름의 역순으로 놓게(목록 순서가 바뀜) | Kotlin `corpusMatchesTheKotlinOutsideLog`, `committedStepsMatchWhatTheExporterProducesNow` |

다시 만드는 명령

- corpus: `FGA_C2_OUTSIDE_WRITE=1`로 `./gradlew :app:testCiUnitTest --tests '*CaptureC2OutsideCorpusTest.writeCorpus'`.
- 단계 열: C2-1과 같습니다(`FGA_C2_STEPS_WRITE=1`, 녹화는 `FGA_CAPTURE_SAMPLES`, `FGA_C2_STEPS_OUT`, `FGA_C2_STEPS_DIR`).
- PC 속도: `FGA_C2_SPEED_OUT=<폴더>`로 `./gradlew :app:testCiUnitTest --tests '*CaptureC2OutsideSpeedTest' --rerun`, 그다음 `FGA_C2_SPEED_DIR=<폴더>`로 `cargo test -p fga-capture --release --test c2_speed rust_outside_times -- --ignored --nocapture`. 결과는 [capture-c2-speed.md](capture-c2-speed.md) "PC (C2-4)".

## 10. #971 반영: 읽기 계량과 "쓴 것은 다시 읽혀야 한다"

- 계기: 이 PR을 올린 뒤 `origin/rust`에 #971(`friends.json`, `account-state.json` 읽기 계량, `e76fb9d78`)이 들어왔습니다. 위 "캡처 C2 읽기 계량" 절과 설계 0027 C2.8의 규칙을 이 단계에 적용했습니다.
  - 앱이 쓰는 것은 모두 다시 읽혀야 합니다(`merge_capped`, 명단 갱신과 같음).
  - 읽기는 #971의 도우미(`file_bytes`, `file_tape`, `READ_MEMORY`)를 쓰고, 읽기의 할당 실패는 `TooLarge`입니다.
- 병합은 `--no-ff`로 했고, 충돌은 이 문서 하나(두 절을 모두 남김)였습니다.

기간 파일 읽기(6절)

| 무엇 | 전(`bb52b8839`) | 뒤 |
|---|---|---|
| 파일 바이트 | 자체 코드, 메타데이터 길이 → 예약 → 읽기 | `file_bytes`(연 파일의 길이, `READ_LIMIT`) |
| 해석 예산 | `READ_LIMIT × 4`(512 MiB) | `READ_MEMORY`(128 MiB, `file_tape`) |
| 값 계량 | `Meter`(`STATE_CAP`) | 같음 |
| 버퍼 예약 실패, `read_to_end`의 `OutOfMemory` | `OutOfMemory`, `Unreadable` | `TooLarge` |
| 해석과 값의 할당 실패 | `OutOfMemory` | `TooLarge` |
| 문자열 | 계량은 길이 + 8만 하고, 세지 않는 임시 사본 둘(`owned`, `from_utf8_lossy`) | 센 버퍼 하나에 바로 씀(UTF-8이 아닌 곳은 U+FFFD, 결과는 전과 같음). 1차 검토에서 짝 없는 서로게이트를 `?`로 바꿨다가(11절), 2차 검토에서 `Wtf8`로 그대로 듦(12절) |
| 따옴표 숫자 임시 사본 | 실패하면 `Unreadable`, 세지 않음 | 셈, 실패하면 `TooLarge` |
| 기준선의 같은 이름 표 | 표마다 앞의 표를 모두 훑음(표 수의 제곱) | 이름 색인(해시 표, 셈) |

- `PeriodFailure::OutOfMemory`는 없앴습니다. `PeriodLimits`에 `memory`(기본 `READ_MEMORY`)를 더했습니다.
- `load`의 같은 출처 합치기(`merge_duplicate_sources_metered`)도 출처마다 앞의 출처를 모두 훑던 것을 해시 표로 바꾸었습니다(`ChangeSource`에 `Hash`). 출처 수의 제곱만큼 비교하던 길로, 읽기 상한 안에 출처가 수십만 개 들어갈 수 있습니다(시간은 재지 않음). 결과와 순서는 같습니다(`c2_outside` `merge_duplicate_sources_equals_kotlin`, 세션 corpus).
- 위 두 제곱 시간 수정은 시간으로 거는 테스트가 없습니다(가드 확인 없음). 결과는 같음 테스트가 지킵니다.

쓴 기간 파일이 다시 읽히는지(`Pending::fits_read`)

- `Pending::read_back(limits)`가 그 기간을 쓴 파일을 읽을 때의 값을 셉니다. 파일을 쓰거나 해석하지 않습니다.
  - 파일 바이트: 쓰기 코드로 길이만 셉니다(기준선 표는 길이만 더함).
  - 계량: 읽기가 하는 할당을 구조로 셉니다. 문자열 길이, 맵마다 키 임시 사본(자릿수 + 2)·색인(`inserted`)·목록(`pushed`)·복사, 출처와 로그인 목록(`pushed`), 기간 `Arc`, 기준선 표마다 텍스트·이름·`Arc` 둘, 표 목록과 이름 색인.
  - 해석 필요량: `decode_need(테이프, 키 색인, 깊이)`.
- 두 단계입니다(#971의 상태와 같음).
  - 거친 값: 테이프 = 파일 × 3, 키 색인 = 파일 × 4, 깊이 = `MAX_NESTING`, 계량 = 구조 값 + 기준선 텍스트 × 3(UTF-8 검사 없음).
  - 거친 값이 상한(`cap`)이나 해석 한도(`memory`)를 넘을 때만 정밀하게 봅니다. 기준선 표마다 `scan`으로 테이프, 키 색인, 깊이를 세고(`2 + 표 깊이`), 나머지 바이트(기간 부분과 구두점)는 거친 값(× 3, × 4)으로 둡니다. 기간 부분의 깊이는 6입니다. 계량의 텍스트는 `text_charge`(UTF-8이면 길이, 아니면 × 3).
  - 5 MB 기준선은 거친 값으로 끝납니다(아래 속도).
- `fits_read`: 파일 ≤ `read_limit`, 계량 ≤ `cap`, 해석 필요량 ≤ `memory`.
- 어디서 보나: `record`와 체크포인트가 새 기간을 세션에 넣기 전(`OutsideSession::keep`). 넘으면 `Outcome.failure = TooLarge`이고 그 계정의 기간과 `period_id_used`는 그대로입니다. 같은 호출에서 그보다 먼저 돈 닫기(같은 서버의 다른 계정, 새 게임 날)는 이미 효과를 냈고 그대로 남습니다(2차 검토에서 바로잡음, 12절 5항). 폴더가 없어 파일을 쓰지 않을 때도 봅니다(같은 기간이 나중에 쓰일 수 있음).
  - `period_id_used`는 이제 기간이 실제로 들어간 뒤에 세웁니다(전에는 기간을 열려고 할 때 세워, 계량 실패에도 참이었음).
- 세션의 읽기 한도는 `load`도 같이 씁니다(`OutsideSession::with_limits`, 기본은 `PeriodLimits::default()`).

되돌리기(`restore_resource_baseline`)

- 되돌린 상태를 `AccountState::fits_read(ReadOptions::default())`(#971의 `merge_capped`과 같은 검사)에 통과시키고, 넘으면 `Err(OutsideFailure::TooLarge)`입니다. 상태는 바뀌지 않습니다. 시험용 `restore_resource_baseline_with(…, options)`가 한도를 받습니다.
- 처리는 8절(경고 하나, 기간은 열린 채).
- `"userSvt":null`(1차 검토에서 Opus가 확인): 기간 파일의 기준선에 `null` 표가 있으면 되돌리기는 그 텍스트를 그대로 상태에 넣습니다(`outside.rs` `restore_resource_baseline_with`, 표 텍스트를 확인하지 않음). 그 상태를 쓴 `account-state.json`을 Rust는 `Unreadable`로 읽습니다. Kotlin도 엄격한 읽기(`AccountState.kt:324`, 배열이 아닌 표는 `check(!strict)`)로 그 파일을 읽지 못합니다. 두 쪽이 같습니다(Kotlin의 되돌리기도 확인 없이 넣음, 7절 `CaptureAccounts.kt:406`).

그 밖에 쓰는 것

- `Save` 효과가 쓰는 상태는 `merge_capped` 또는 위 되돌리기에서 온 것이라 둘 다 `fits_read`를 거쳤습니다. `load`가 읽은 상태도 읽기 한도 안입니다.
- `HandOver`는 Kotlin `outside-log.json`으로 가고, Rust는 그 파일을 읽지 않습니다(경계 D).
- `to_bytes`는 64 MiB(`MAX_OUTPUT`)를 넘으면 `TooLarge`입니다(바이트 비교용, 6절).

테스트(단위)

- `period_file`
  - `the_read_of_a_written_period_charges_what_it_counted`: 모양 7개(기준선, 출처 많음, 표 많음, 넓은 행, 깊은 행, 이스케이프와 한글 문자열, UTF-8이 아닌 기준선)와 크기 0~20,000.
    - 셈과 진짜 읽기를 견줍니다. 파일 바이트는 같고, 계량은 같습니다(UTF-8이 아닌 모양은 이상). 테이프와 해석 필요량은 진짜 테이프 길이와 예산 정점 이상입니다. 거친 값은 정밀 값 이상입니다.
  - `every_period_that_fits_its_read_reads_back_and_a_larger_one_does_not_fit`: 한도 세 벌(파일 40,000, 상한 60,000, 해석 400,000 바이트)과 모양 7개에서, 받는 가장 큰 기간을 쓰면 그 한도로 다시 읽히고 같은 바이트로 다시 쓰입니다(UTF-8이 아닌 모양은 읽히는 것만). 하나 더 크면 받지 않습니다.
  - `a_period_file_over_the_read_limit_is_refused_before_it_is_read`, `a_failed_allocation_in_a_period_read_is_too_large_and_not_unreadable`, `a_period_decode_over_its_memory_is_too_large`, `a_duplicated_baseline_table_keeps_its_first_place_and_its_last_rows`.
- `outside`
  - `a_period_that_would_not_read_back_is_too_large_and_changes_nothing`: 쓴 바이트보다 1 작은 파일 한도에서 새 기간이 거절되고(효과 없음, `period_id_used` 거짓), 딱 맞는 한도에서는 열립니다. 그 뒤 기준선만 커지는 체크포인트가 거절되고 기간은 같은 `Arc`로 남습니다.
  - `a_restore_that_would_not_read_back_is_too_large`: 상한이 되돌린 표 텍스트보다 1 작으면 `TooLarge`, 같으면 되돌립니다.
  - `a_load_reads_each_period_file_under_the_session_limits`.

가드 확인(#971 반영분, 46건)

| 바꾼 것 | 실패한 테스트 |
|---|---|
| `outside.rs` 되돌리기의 `fits_read` 검사 삭제 | `a_restore_that_would_not_read_back_is_too_large` |
| `outside.rs` `keep`의 `fits_read` 검사 삭제 | `a_period_that_would_not_read_back_…` |
| `outside.rs` 체크포인트가 `keep` 대신 `set` | `a_period_that_would_not_read_back_…` |
| `outside.rs` `period_id_used`를 `keep` 앞에서 세움 | `a_period_that_would_not_read_back_…` |
| `outside.rs` `load`가 세션 한도 대신 기본 한도로 읽음 | `a_load_reads_each_period_file_under_the_session_limits` |
| `period_file.rs` `fits_read`의 파일, 계량, 해석 조건을 하나씩 삭제 | `every_period_that_fits_its_read_…`(셋 다) |
| `period_file.rs` 구조 계량에서 id, 기간 `Arc`, 계정 id, 출처 목록, 합계, 기간 과일, 로그인 목록, 출처 경로, 출처 차이, 출처 과일, 표 목록, 표 색인, 표 `Arc` 하나, 맵 키 +2를 +1로, 맵 색인, 맵 목록, 맵 복사, 차이의 `svts`, 차이의 `commandCodes`를 하나씩 빼기 | `the_read_of_a_written_period_charges_what_it_counted`(열아홉 다) |
| `period_file.rs` 정밀 테이프에서 표 `scan` 테이프 빼기, 나머지 × 3을 × 1로, 표 키 색인 빼기, 표 깊이 빼기 | `the_read_of_a_written_period_charges_…`(넷 다) |
| `period_file.rs` 거친 테이프 × 3을 × 2로, 거친 깊이를 6으로, 거친 계량의 기준선 텍스트 × 3을 × 1로 | `the_read_of_a_written_period_charges_…`(셋 다) |
| `period_file.rs` 따옴표 숫자 사본, 문자열 버퍼, 기준선 이름 색인을 세지 않음 | `the_read_of_a_written_period_charges_…`(셋 다) |
| `period_file.rs` 같은 이름 표의 뒤 값을 버림 | `a_duplicated_baseline_table_keeps_…` |
| `period_file.rs` `file_bytes`에 한도 대신 `u64::MAX` | `a_period_file_over_the_read_limit_is_refused_before_it_is_read` |
| `period_file.rs` 해석 예산을 `usize::MAX`로 | `a_period_decode_over_its_memory_is_too_large` |
| `period_file.rs` `Bad::Over`, `Fault::Over`, `From<Over>`를 `Unreadable`로(하나씩) | `a_failed_allocation_in_a_period_read_…`(셋 다) |
| `period.rs` 같은 출처 합치기가 늘 합치는 길을 탐(출처가 모두 다를 때도) | `c2_outside` `merge_duplicate_sources_equals_kotlin`, `period_files_read_and_write_like_kotlin` |

- 하나씩 가드되지 않는 것(2건): 거친 키 색인(파일 × 4를 0으로)과 정밀 값의 나머지 키 색인(나머지 × 4를 0으로). 테이프를 × 3으로 넉넉히 잡은 몫이 덮습니다. #971의 상태 셈과 같은 사정이고, 모든 모양에서 셈이 진짜 이상인 것은 위 테스트가 지킵니다.
- 표의 44건은 모두 실패를 확인했습니다(병합 뒤 마지막 코드에서).

속도

- 기록마다 `fits_read`를 거칩니다. 처음 만든 셈(기준선 텍스트를 늘 `text_charge`로 UTF-8 검사)은 `item` `record`가 0.0033 → 0.0954 ms였습니다. 거친 값에서 UTF-8 검사를 빼(#971의 상태와 같은 방식) 0.0039 ms가 되었습니다.
- 다시 잰 표는 [capture-c2-speed.md](capture-c2-speed.md) "PC (C2-4, #971 반영 뒤)"에 있습니다.

## 11. 1차 검토 반영 (PR #972)

- 지시: 1차 검토(`c2-4-r1`). `origin/rust`는 `e76fb9d78` 그대로라 병합할 것이 없었습니다.
- 운영 Kotlin은 바꾸지 않았습니다. Kotlin 쪽은 corpus 생성기와 하니스(테스트 전용)만 바꾸었습니다.

1. 아무것도 고정하지 않던 테스트

- 특이 동작 17의 순서(`outside.rs` `collect_into`, 735-744행: 다른 계정 닫기 → 스크립트 검사)
  - 전의 세션 `q17-another-account-on-the-same-server-closes-before-the-script-check`는 `scriptStart(KR)`가 A를 이미 닫아, 순서를 바꿔도 결과가 같았습니다.
  - 새 세션 `q17-an-account-that-moves-to-the-script-server-closes-before-the-script-check`(Opus의 입력):
    1. A가 JP 응답으로 기간을 엽니다.
    2. `scriptStart(KR)`는 A가 JP라 닫지 않습니다.
    3. 본문 계정이 A인 KR 응답: 스크립트 중이라 기록하지 않지만, A의 서버가 KR이 됩니다.
    4. B의 KR 응답: 스크립트 검사 전에 A를 닫아 넘깁니다.
  - 순서를 바꾸면 이 세션 하나만 다릅니다(가드).
- `* 1000` 감싸기(747행): 새 세션 `q10-a-start-time-that-wraps-into-the-same-game-day-keeps-the-period`(시작 시각 = 지금 + 18446744073709551). 감싸면 같은 게임 날이라 닫지 않습니다. `saturating_mul`로 바꾸면 이 세션 하나만 다릅니다. 기록 정정은 7절.

2. `outside-period.json` 문자열의 짝 없는 서로게이트

- Kotlin: `\uDC00` 같은 이스케이프를 문자 하나로 읽고, 파일에 쓸 때 UTF-8 인코더가 `?`로 씁니다.
- Rust(전): `d_string`이 `utf8_chunks`로 UTF-8이 아닌 조각마다 U+FFFD를 썼습니다. 서로게이트 하나가 U+FFFD 셋이 되었습니다.
- Rust(뒤): `period_file.rs` `d_string`(403-413행)이 C2-1 쓰기의 규칙을 함께 씁니다(`write.rs` `unpaired`, `chars`, 245-268행).
  - 테이프의 짝 없는 서로게이트(WTF-8 3바이트)는 `?`, 입력에서 UTF-8이 아니던 바이트는 U+FFFD입니다.
  - 쓸 바이트 수를 먼저 세어(`Count`) 그만큼 계량기로 잡고 씁니다.
- 모든 문자열 필드(기간 id, 계정 id, 출처 경로)가 이 함수를 거칩니다. 다시 쓴 파일의 바이트는 Kotlin과 같았습니다.
- **2차 검토에서 바로잡음(12절 1항).** 여기에 "공개 항목, 넘기는 항목이 Kotlin과 같다"고 적었던 것은 틀렸습니다. Kotlin 메모리 안의 문자열은 짝 없는 서로게이트 문자를 들고, 이때 Rust는 `?`를 들었습니다. 그래서 서로게이트만 다른 두 문자열이나 서로게이트와 글자 `?`가 Rust에서 같아져, 같은 출처 합치기와 `delete_entry`가 Kotlin과 다를 수 있었습니다. corpus가 `?`로만 적어 테스트도 이 같음을 보이지 못했습니다. 지금은 `Wtf8`로 듭니다.
- corpus(Kotlin이 만듦):
  - 값 `period-file.json` 5건. 기간 id, 계정 id, 출처 경로에 같은 문자열을 넣었고, 읽기와 다시 쓰기를 봅니다.
  - 세션 5열 `a-period-file-string-with-*`(짝 없는 앞쪽, 짝 없는 뒤쪽, 맞는 쌍, 끝의 앞쪽, 뒤바뀐 쌍). 기간 파일을 써 두고 재시작해서 읽고, 공개하고, 다음 기록이 파일을 다시 쓰고, 닫을 때 넘깁니다.

3. 계량 밖 할당(C-8)

- 검증자가 짚은 곳:
  - `period.rs` `text_of`의 `Cow::into_owned`: 복사하지 않고 정규 텍스트의 바이트로 견줍니다(`plain_content`, 224행). 6절 "세지 않는 것"에 까닭을 적었습니다.
  - `with_login`의 새 `Meter::new(STATE_CAP)`: `record`는 호출의 계량기로 `with_login_metered`(421행)를 부릅니다. `with_login`은 값 corpus용으로 남겼습니다.
  - `stopped_at`의 복제와 효과마다의 스냅숏(계정 수 × 효과 수): 없앴습니다.
    - 대신 바뀐 것만 되돌림 기록(`Undo::Replaced`, `Pushed`, `Removed`)으로 남기고, 효과마다 그때의 기록 길이를 표시합니다.
    - 둘 다 호출의 계량기로 셉니다.
    - `stopped_at(k)`는 효과 `k`의 표시까지 기록을 거꾸로 풉니다.
  - `close_where`, `clear`의 `collect()`: `gather`(527행)가 개수를 먼저 세어 계량기로 잡고, id를 센 복사로 담습니다.
  - `c.period_id.to_owned()`: 센 복사(`Outcome::text`)로 바꾸었습니다. 6절이 `try_reserve_exact`라고 적던 것도 고쳤습니다.
- 더 찾은 곳(같이 고침):
  - 출처 경로(`ChangeSource::of`의 `to_owned`, `of_metered`로)
  - 효과의 계정 이름, 넘기는 항목의 id와 계정 id, 공개 목록 문자열
  - `load`의 경고와 되돌리기 목록, 세션의 기간 목록 늘리기
  - 서버 이름, `delete_entry`의 계정 id
- 지금의 규칙은 6절 "호출마다 계량하는 것"과 "세지 않는 것"입니다.
  - 호출 하나에 계량기 하나를 씁니다. 전에는 차이 계산, 기간 더하기, 기간 복사가 저마다 `STATE_CAP` 계량기를 받았습니다.
  - 그래서 한 호출이 새로 잡는 것의 합이 `cap` 아래입니다.
  - 기간이 `cap`에 아주 가까우면 전보다 먼저 `TooLarge`가 될 수 있습니다. 기간 파일은 실제로 수 MB 아래라 닿지 않습니다.
  - 합은 한 호출이 닫는 모든 계정에 걸칩니다(2차 검토에서 더함, Opus). 예: 기간 파일 6,468,970 바이트(출처 90,000)인 계정 넷에서 `set_running(false)`는 효과 12개(넘기기 3) 뒤 `TooLarge`이고 한 계정이 열린 채 남습니다. `f72198adb`는 넷을 모두 닫았습니다(닫기마다 계량기 하나). 닫기는 기간을 복사하므로(`ended_at`을 바꿈) 기간 크기의 합이 셉니다. 실제 기간은 기준선을 빼면 수 KB라 닿지 않습니다.
- 할당 주입:
  - `Meter`에 테스트 전용 고리를 더했습니다(`refusing_at`, `allocations`, `#[cfg(test)]`).
  - 고리는 계량한 할당의 n번째를 `OutOfMemory`로 거절합니다. 운영 빌드에서는 아무것도 하지 않습니다.
  - `OutsideSession`도 테스트에서만 그 n을 받습니다.
- 새 단위 테스트(`outside.rs`):
  - `every_allocation_of_a_call_is_counted_and_a_refused_one_is_out_of_memory`
    - 호출 11가지: 새 기간 기록, 다른 출처 기록, 로그인 보상, 체크포인트, 다른 계정 닫기와 기록, 수집 끄기, `load`(되돌리기 1, 경고 2), `script_start`, `delete_entry`, `clear`, `publish`.
    - 각 호출의 계량한 할당 수를 고정합니다: 35, 33, 29, 8, 53, 33, 16, 20, 8, 11, 7(합 253). 2차 검토에서 `load`가 19가 되었습니다(12절 4항).
    - 할당을 하나씩 거절하면 모두 `OutOfMemory`이고, 거절하지 않으면 성공하는지 봅니다.
    - 할당 하나를 계량기 밖으로 옮기면 수가 바뀌어 실패합니다(가드 43건).
  - `stopping_at_any_effect_leaves_the_periods_kotlin_held_there`
    - 두 계정의 기간이 열린 세션에서, B의 응답이 A를 닫고 B를 기록하는 호출(효과 7개)을 씁니다.
    - 효과마다 멈춰, 그때 Kotlin이 들고 있던 기간과 같은지 봅니다(목록 순서, `Arc`까지).
  - `a_restore_counts_its_table_list_and_a_refused_one_is_out_of_memory`: 되돌리기의 표 목록(할당 1, 48 바이트)과 그 거절.
  - `a_login_row_is_matched_on_its_canonical_text_without_a_copy`: `"login"`, `"00"`도 보상 30으로 읽고, `resCode` `01`은 0.
- 실제 할당 실패로 시험하지 않은 길(검증자 목록):
  - 목록: `owned`(지금은 `Outcome::text`, `text_copy`), `copy_tables`, `baseline_of`, `emit`, `set`, `open_entries`(`entries`, 2차 검토에서 `open_entries`는 지움), 되돌리기의 표 목록 예약.
  - 이제 모두 `Meter`의 `exact`, `push`, `reserve`, `arc`를 거칩니다. 위 주입 테스트가 할당마다 계량기 쪽에서 거절해 봅니다.
  - 할당자가 실제로 거절하는 경우는 `Meter` 단위 테스트(`a_vec_reservation_that_the_allocator_refuses_is_out_of_memory`, 용량 넘침으로 `try_reserve_exact`가 실제로 실패)만 봅니다.
  - 세션 호출에서 할당자가 거절하게 할 고리는 없습니다. 64 MiB 상한 안의 요청은 용량 넘침이 나지 않습니다.
  - `Arc::new`는 6절과 같습니다.

4. 느슨하던 비교

- 실패한 곳(`failedIn`) 기록:
  - Kotlin corpus 생성기와 단계 열 하니스가 실패한 곳을 적습니다(`CaptureReplayHarness.kt` `outsideFailedIn`).
  - 예외의 호출 스택에서 `CaptureOutsideSession`의 첫 프레임과 그것이 부른 함수로 정합니다: `save`, `writePeriod`, `deletePeriod`, `handOver`, `unsafeId`, 그 밖에는 세션 함수 이름.
- `c2_outside`:
  - Rust가 실패시킨 효과의 종류(`effect_kind`)를 `failedIn`과 견줍니다.
  - 세션 `a-blocked-state-file-fails-the-save`(상태 파일 자리를 폴더로 막음)를 더해 `save`도 다룹니다. Rust 흉내 저장도 실패를 돌려주고, 실패하면 저장 전 상태로 남습니다(Kotlin `dirty`와 같음).
  - `publish`의 실패는 corpus에 없습니다. Kotlin `publish`에서 던질 길이 없습니다.
- `c2_steps`: 같은 비교를 합니다. 다만 열에 게임 밖 실패가 없어 가드로 확인되지 않습니다(5절).
- `Outside::sync`: 덮어쓴 곳을 세어 한 곳으로 고정합니다(5절).
- `c2_outside` 합계: 호출 324, 넘기기 45, 경고 2, 실패한 곳별 수를 고정합니다(3절, 4절).

5. 기록과 설계

- 설계 0027 C2.8 "알고 받아들인 차이"에 넣은 것:
  - 다시 읽히지 않을 기간과 되돌리기의 `TooLarge`(Kotlin이 하는 일, C2-5가 할 일)
  - 게임 밖 호출의 계량과 `OutOfMemory`
  - `AccountDelta.between`의 메모리 부족 차이
- 이 문서: 6절(계량), 7절(`:121` 정정, `runCatching` 차이), 8절(`OutOfMemory`), 10절(`"userSvt":null`).
- 속도: 검증자의 표와 판정을 [capture-c2-speed.md](capture-c2-speed.md) "PC (C2-4, 1차 검토)"에 적었습니다.
  - Kotlin의 빠른 회(약 25~27 ms)가 Rust의 고른 값보다 빠릅니다.
  - 그래서 "Rust가 느리지 않다"는 `login` 해석(C1 해석기, C1s)과 `load`(정확한 길 읽기, 정규 텍스트 빠른 길은 C2-5s 후보)에서 맞지 않습니다.
  - 이번 바꿈 뒤 Rust만 한 번 다시 잰 값은 그 절에 있습니다(`record`, `login` 게임 밖은 전과 같음).

가드 확인(1차 검토분, 62건)

| 바꾼 것 | 실패한 테스트 |
|---|---|
| `outside.rs` `collect_into`의 스크립트 검사를 다른 계정 닫기보다 앞으로 | `c2_outside` `every_session_replays_like_kotlin`(`q17-an-account-that-moves-…` 하나만 다름) |
| `outside.rs` 로그인 게임 날 비교의 `wrapping_mul`을 `saturating_mul`로 | `c2_outside` `every_session_…`(`q10-a-start-time-that-wraps-…` 하나만 다름) |
| `period_file.rs` `d_string`을 전처럼 `from_utf8_lossy`로 | `c2_outside` `period_files_read_and_write_like_kotlin`, `every_session_…`(짝 없는 서로게이트 4열) |
| `write.rs` `unpaired`의 서로게이트 `?`를 U+FFFD로 | 같음 |
| `period_file.rs` `d_string` 버퍼를 세지 않음 | 단위 `the_read_of_a_written_period_charges_what_it_counted` |
| `outside.rs` `persist`가 `WritePeriod`를 `Save`보다 먼저 | `c2_outside` `every_session_…`(막힌 기간 파일, 막힌 상태 파일) |
| `c2_outside` `effect_kind`의 `Save`를 `writePeriod`로 | `c2_outside` `every_session_…`(막힌 상태 파일) |
| `c2_outside` 호출, 넘기기, 경고, 실패 합계를 하나씩 틀리게 셈 | `c2_outside` `every_session_…`(넷 다) |
| `c2_steps` 덮어쓴 곳을 세지 않음 | `c2_steps` `every_synthetic_flow_replays_its_state_chain_like_kotlin` |
| Kotlin `outsideFailedIn`의 `close` → `handOver`를 `close`로 | Kotlin `corpusMatchesTheKotlinOutsideLog` |
| `outside.rs` `stopped_at`이 지운 기간을 끝에 넣음, 바꾼 기간을 되돌리지 않음, 표시를 하나 앞으로(하나씩) | 단위 `stopping_at_any_effect_…`(셋 다) |
| `period.rs` 정규화하지 않은 로그인 텍스트로 견줌 | 단위 `a_login_row_is_matched_on_…` |
| `outside.rs` 되돌리기의 표 목록을 세지 않음 | 단위 `a_restore_counts_…` |
| `outside.rs`의 할당 43곳을 하나씩 계량기 밖으로. 효과 표시와 효과 목록, 되돌림 기록 예약 둘, `set`의 `Arc`·계정 id·기간 목록, 공개 목록·id·계정 id, 저장·쓰기·지우기의 이름, 닫기의 기간 복사와 그 `Arc`, 닫기 저장 이름, 넘기기 id와 계정 id, `gather` 목록과 id, `load`의 되돌리기 계정·표 목록·기간 `Arc`·되돌리기 목록·경고 id·경고 목록, `copy_tables`, 서버 이름, `delete_entry` 계정, 차이 계산, 출처 경로, 새 기간의 계정 id·`Arc`·기간 id·`Pending` `Arc`, `add`, `with_login`, 기록 id와 기간 `Arc`와 기준선, `baseline_of` 목록, 체크포인트 id와 기준선 | 단위 `every_allocation_of_a_call_…`(43건 다) |
| `c2_steps`가 실패한 효과에 붙이는 이름에서 `Save`를 `writePeriod`로 | **실패하지 않음.** 합성 열에 게임 밖 실패가 없습니다(녹화 열도 0) |

- 62건 가운데 61건이 실패했습니다. 실패하지 않은 1건은 위 표의 마지막 줄입니다.
- 앞 절(9절, 10절)의 가드도 이번에 바꾼 코드에서 다시 돌렸습니다.
  - 고쳐 쓴 코드를 가리키던 4건(저장 뒤 쓰기, `stopped_at` 되돌림, 호출 계량기의 한도, 체크포인트의 `keep`)은 새 코드의 같은 자리로 옮겼습니다.
  - 10절 표의 "문자열 버퍼"(`d_string`) 1건은 위 표의 `d_string` 버퍼 가드로 바꾸었습니다.
  - 결과: 9절 33건은 모두 실패했습니다(Kotlin 쪽 6개 포함, Kotlin 하니스와 생성기를 바꾸었으므로 다시 돌림). 10절 46건 가운데 위에서 바꾼 1건을 뺀 45건에서 43건이 실패했고, 남은 2건은 10절에 적은 대로 하나씩 가드되지 않는 거친 키 색인과 나머지 키 색인입니다.

## 12. 2차 검토 반영 (PR #972)

- 지시: 2차 검토(`c2-4-r2`). `origin/rust`는 `e76fb9d78` 그대로라 병합할 것이 없었습니다. 커밋은 설정을 덮어쓰지 않은 `git commit`으로 했습니다.
- 운영 Kotlin은 바꾸지 않았습니다. Kotlin 쪽은 corpus 생성기와 하니스(테스트 전용)만 바꾸었습니다.

1. 짝 없는 서로게이트: 쓰기뿐 아니라 비교도 Kotlin처럼

- 1차 검토 뒤의 문제(두 검증자가 돌려 봄): 읽을 때 짝 없는 서로게이트를 `?`로 바꿔, 그 서로게이트만 다른 두 문자열, 그리고 서로게이트와 글자 `?`가 Rust에서 같아졌습니다. Kotlin에서는 다릅니다.
  - 출처 `a\uD800b`와 `a\uD801b`가 `load`의 같은 출처 합치기에서 `a?b` 하나가 되었습니다(Kotlin은 둘).
  - 두 계정의 기간 id `p\uD800`, `p\uD801`가 둘 다 `p?`가 되어, `delete_entry`가 먼저 맞는 다른 계정의 기간을 지울 수 있었습니다.
- 지금: 기간 파일에서 읽은 문자열(기간 id, 계정 id, 출처 경로)을 `Wtf8`(`src/wtf8.rs`)로 듭니다.
  - 바이트는 테이프의 것입니다. 입력에서 UTF-8이 아니던 바이트(테이프의 `REPL_BYTE`)는 U+FFFD(EF BF BD)로 바꾸고, 짝 없는 서로게이트는 WTF-8 3바이트(ED A0..BF xx) 그대로 둡니다(`Wtf8::from_tape`, `Meter::copy`).
  - C1 테이프는 짝이 맞는 이스케이프를 늘 4바이트 문자 하나로 합칩니다(`json.rs` 309-322행). 그래서 같은 UTF-16 문자열은 늘 같은 바이트이고, `Wtf8`의 바이트가 같은 것과 Kotlin `String`이 같은 것이 일치합니다.
    - `wtf8::tests::equal_bytes_are_equal_utf16_and_each_round_trips`: UTF-16 열 14가지(글자 `?`, 앞쪽과 뒤쪽 서로게이트 여러 값, 맞는 쌍, 뒤바뀐 쌍, 끝의 앞쪽, 앞쪽 둘 뒤의 쌍, U+FFFD, 한글과 이모지, 빈 열)의 모든 짝에서 두 같음이 일치하고, 각각 같은 UTF-16으로 되돌아옵니다.
    - `a_tape_string_is_the_same_value_as_its_utf16`: 테이프의 `REPL_BYTE`와 서로게이트가 Kotlin 값(U+FFFD, D800)과 같은 `Wtf8`가 됩니다.
  - 이 값으로 견주는 곳: `load`의 같은 출처 합치기(해시 표 키 `ChangeSource`), `add`의 같은 출처 찾기, `delete_entry`의 id 찾기, 계정 id 검사.
    - 세션의 기간 목록은 계정 id(`String`)로 찾습니다. `load`는 안전한 id(`[a-zA-Z0-9_-]+`)만 받고 기간 파일의 계정 id가 그와 같아야 열므로, 열린 기간의 계정 id에는 서로게이트가 없습니다.
  - `?`로 바꾸는 규칙(`write::chars`, `escaped`)은 바이트를 쓸 때만 씁니다: 기간 파일(`write_period_file`, `to_bytes`)과 `OutsidePeriod::to_json`. 다시 읽힐지 미리 셀 때(`Pending::read_back`)는 쓸 바이트로 셉니다(`Wtf8::written_len`, 서로게이트 하나에 1바이트). `the_read_of_a_written_period_charges_what_it_counted`의 문자열 모양에 서로게이트를 넣어 셈이 진짜 읽기와 같음을 봅니다.
  - `OpenEntry`의 `id`, `account_id`, 기간의 `account_id`, 출처의 `path`가 `Wtf8`이고, `delete_entry`는 `&Wtf8`을 받습니다. C2-5가 Kotlin `String`으로 바꾸는 법은 8절입니다.
- corpus(Kotlin이 만듦):
  - `period-file-paths-that-differ-only-in-a-lone-surrogate-stay-apart`: 한 기간에 출처 `a\uD800b`(두 번), `a\uD801b`, 글자 `a?b`, `a\uDC00b`, `odd/\uD800`, `odd/x`.
    - 읽으면 `a\uD800b` 둘만 합쳐 6개입니다. 다음 `odd/x` 응답의 `add`는 파일의 `odd/x`에 더합니다.
    - 다시 쓴 파일은 모두 `?`라, 그다음 재시작은 `a?b` 넷을 하나로 합칩니다(Kotlin도 같음).
  - `period-ids-that-differ-only-in-a-lone-surrogate-delete-their-own-entry`: 세 계정의 기간 id `p\uD800`, `p\uD801`, `p\uDC00`. `deleteEntry("p?")`는 아무것도 지우지 않고, `p\uD801`, `p\uDC00`, `p\uD800` 순으로 지우면 저마다 그 계정의 것만 지웁니다.
  - 같은 자리의 앞쪽과 뒤쪽 서로게이트: 위 두 열(`p\uD800`과 `p\uDC00`, `a\uD800b`와 `a\uDC00b`).
  - 1차 검토의 5열 `a-period-file-string-with-*`도 이제 아래 `utf16`까지 견줍니다.
- corpus 형식: Kotlin은 corpus 바이트를 UTF-8로 쓰므로 짝 없는 서로게이트가 `?`가 됩니다. 그래서 짝 없는 서로게이트가 있을 때만 UTF-16 단위를 따로 적습니다.
  - 항목(`open`, `handOvers`): `utf16` = [id, accountId, 기간의 accountId, 출처마다 path(없으면 빈 열)]의 UTF-16 단위(`CaptureReplayHarness.kt` `entryUtf16`).
  - `deleteEntry`: `idUtf16`(`textWithUnits`).
  - Rust는 같은 규칙으로 `utf16`을 만들어 견주고(`tests/support/c2.rs` `entry_utf16`), `idUtf16`이 있으면 그것으로 `Wtf8`을 만듭니다(`text_with_units`). 단계 열(5절)도 같은 칸을 씁니다. 합성 열과 녹화 열에는 짝 없는 서로게이트가 없어 바이트가 그대로입니다.
- 결과: 세션 corpus 37열 다름 0(공개 항목, 넘기는 항목, 다시 쓴 파일, `utf16`까지).
- 11절 2항의 틀린 문장은 그 자리에서 바로잡았습니다.

2. `write.rs` `escaped`

- `escaped`를 `f72198adb`와 같은 바이트로 되돌렸습니다(1차 검토에서 `unpaired`를 부르게 바꿨던 것). `chars`만 `unpaired`를 씁니다.
- 두 쪽이 같은 바이트를 같게 바꾸는지 고정했습니다: `write::tests::the_file_writer_and_the_value_writer_replace_the_same_bytes`(`REPL_BYTE`, `ED A0..BF`, `ED 80..9F`, 맞는 쌍, 평문, 섞인 것 9건).
- 시간: [capture-c2-speed.md](capture-c2-speed.md) "PC (C2-4, 2차 검토)". 되돌린 뒤에도 `login` 해석은 약 +2%이고 범위가 겹치지 않습니다. `card` 차이 계산은 약 +3%로 범위가 거의 겹치지 않습니다. 맞추려고 바꾼 것은 없습니다.

3. `Undo::Pushed`의 가드

- Kotlin이 만든 세션 둘을 더했습니다.
  - `a-new-day-login-whose-hand-over-fails-keeps-the-old-period-and-opens-nothing`: A의 기간이 전날 열려 있고, 새 날 보상 있는 로그인이 A를 닫고(`Save` → `HandOver` → `DeletePeriod` → `Publish`) 새 기간을 넣는데(`Pushed`), 넘기기가 실패합니다. Kotlin은 넘기기에서 멈춰 옛 기간을 들고, 새 기간을 열지 않았습니다(`periodId()`도 부르지 않음).
  - `a-new-day-login-whose-save-fails-keeps-the-old-period`: 같은 자리에서 닫기의 저장이 실패합니다(상태 파일 자리를 폴더로 막음).
  - 두 열 모두 그 뒤 `publish`, 다음 응답, 수집 끄기로 Kotlin의 메모리 상태를 봅니다.
- 찾은 것: `stopped_at`이 새 기간을 빼도 `period_id_used`는 참으로 남았습니다(두 열에서 다름).
  - 이제 `Pushed`를 풀면 `period_id_used`도 거짓이 됩니다. 한 호출의 `Pushed`는 `record`가 기간을 열 때 하나뿐이고(`collect`는 계정 하나), `load`의 `Pushed`는 id를 쓰지 않습니다.
  - 세션 하니스는 이제 효과를 실행하고 `stopped_at`을 부른 뒤의 `period_id_used`를 견줍니다(단계 열 하니스는 전부터 그랬음).
- `self.periods.pop()`을 지워도, `period_id_used = false`를 지워도 위 두 열만 다릅니다(가드).

4. 계량기

- `load`가 파일마다 만들던 `Meter::new(cap)`(공유된 기간의 복사와 같은 출처 합치기)를 호출의 계량기로 옮겼습니다.
  - 거절되면 전처럼 그 파일의 경고 하나입니다(`LoadWarning::Read(TooLarge)`). Kotlin `runCatching`이 `OutOfMemoryError`까지 받는 자리입니다.
  - 그래서 할당 주입 테스트의 `load` 수가 16에서 19가 되었습니다. 늘어난 셋(합치기의 묶음 목록, 해시 표, 묶음 하나)은 거절하면 실패 대신 경고가 하나 늘고, 테스트가 그 수(3)를 고정합니다.
- `open_entries()`(자기 계량기)는 지웠습니다. 열린 목록은 `publish()`(호출의 계량기)나 마지막으로 실행한 `Publish`가 줍니다.
- `load` 끝의 `std::mem::take`(빈 `Outcome`과 그 계량기)도 없앴습니다.
- 6절에 세션이 쓰는 계량기를 모두 적었습니다. 기간 파일 읽기의 계량기와 해석 예산은 옮기지 않았고, 까닭과 가장 많이 드는 양을 6절에 적었습니다.

5. 기록과 설계의 문장

- 거절된 `keep`: 2절, 10절, 설계 0027 C2.8을 고쳤습니다.
  - 그 계정의 기간과 `period_id_used`는 그대로입니다. 같은 호출에서 먼저 돈 닫기(같은 서버의 다른 계정, 새 게임 날)는 효과와 함께 남고, 그 계정은 닫혔습니다. C2-5는 그 효과를 실행합니다(실패 뒤와 같음, 8절).
  - `a_refused_keep_keeps_the_closes_before_it_and_leaves_its_own_account`: 파일 한도 4,000 바이트, A가 KR에서 열려 있고 B의 KR 응답(카드 400장 상태)이 `TooLarge`입니다. 효과는 A의 `Save`, `HandOver`, `DeletePeriod`, `Publish`이고, A는 닫혔고 B는 열리지 않았으며 `period_id_used`는 거짓입니다.
- 호출마다의 합은 그 호출이 닫는 모든 계정에 걸칩니다(6절, 11절 3항).
  - 예(Opus의 입력, 이 머리에서 다시 잼): 기간 파일 6,468,970 바이트(출처 90,000)인 계정 넷에서 `set_running(false)`는 효과 12개(넘기기 3) 뒤 `TooLarge`이고, 한 계정이 열린 채 남습니다. `f72198adb`는 넷을 모두 닫았습니다.
  - 같은 파일 넷과 여덟을 `load`하는 것은 경고 없이 지나갔습니다. 합치기가 출처마다 잡는 것이 `load` 호출의 합에 들어가므로, 파일이 더 많으면 뒤 파일이 경고가 될 수 있습니다.
  - 이 확인은 임시 테스트로 했고 커밋하지 않았습니다.
- `stopped_at`의 실패:
  - 실패할 수 있는 곳은 지운 기간을 다시 넣을 자리 하나입니다. 이제 호출의 계량기(`reserve`)로 잡습니다.
  - `Vec::remove`, `pop`은 용량을 줄이지 않고, 세션은 기간 목록을 줄이지 않습니다. 그래서 다시 넣을 때 자리가 늘 남아 있어 새로 잡지도 세지도 않고, 운영에서는 실패하지 않습니다.
  - 그래도 실패하면(테스트는 목록 용량을 줄이고 그 할당을 거절해 만듦) 거기서 멈추고 남은 되돌림 기록을 버립니다(`undo.truncate`).
    - 세션은 그 지우기 바로 뒤의 상태입니다. 그 계정의 기간은 메모리에 없고, 파일은 남아 있습니다(`DeletePeriod`를 실행하지 않음). Kotlin은 그 자리에서 기간을 들고 있으므로, **Kotlin에 없는 상태**입니다.
    - 다음 호출에 안전한 까닭: 되돌림 기록이 비어 같은 `stopped_at`을 다시 불러도 아무것도 하지 않고, 기간 목록은 계정마다 하나인 바른 목록입니다. 그 계정의 다음 기록은 새 id로 기간을 열어 파일을 덮어씁니다(옛 기간은 넘겨지지 않음). 그 전에 앱이 다시 시작하면 `load`가 그 파일을 다시 읽습니다.
    - C2-5: 세지 않는 경고 하나, 그다음 `publish()`의 `Publish`를 실행해 공개 목록을 세션과 맞춥니다(8절).
  - `a_refused_undo_stops_at_the_removal_it_could_not_put_back_and_drops_the_rest`: 두 계정 닫기에서 첫 넘기기가 실패하고 B를 다시 넣지 못하면, A도 다시 넣지 않고 기록이 비며, 다시 불러도 그대로이고, `publish`는 빈 목록입니다.

새 수

- `cargo test --workspace`: 807 통과, 0 실패, 6 무시(1차 검토 뒤 801).
- 세션 corpus 37열, 호출 373, 넘기기 49, 경고 2, 실패한 곳 `save` 2, `writePeriod` 2, `deletePeriod` 1, `handOver` 2, `unsafeId` 2. 할당 주입 수 35, 33, 29, 8, 53, 33, 19, 20, 8, 11, 7.
- corpus 46개 파일(`.gitattributes` 포함), 540,227 바이트.

가드 확인(2차 검토분, 14건)

| 바꾼 것 | 실패한 테스트 |
|---|---|
| `wtf8.rs` `from_tape`가 `REPL_BYTE`를 U+FFFD로 바꾸지 않음 | 단위 `a_tape_string_is_the_same_value_as_its_utf16` |
| `wtf8.rs` `from_utf16`의 서로게이트 첫 바이트를 틀리게 | 단위 `equal_bytes_are_equal_utf16_and_each_round_trips` |
| `wtf8.rs` `written_len`이 서로게이트 하나에 1바이트만 뺌 | 단위 `a_lone_surrogate_is_written_as_a_question_mark` |
| `period_file.rs` 다시 읽기 셈에서 기간 id를 쓸 바이트 대신 든 바이트로 | 단위 `the_read_of_a_written_period_charges_what_it_counted` |
| `write.rs` `unpaired`의 서로게이트 범위를 `B0..`로 | 단위 `the_file_writer_and_the_value_writer_replace_the_same_bytes` |
| `write.rs` `escaped`의 서로게이트 범위를 `B0..`로 | 같음 |
| `wtf8.rs` `from_tape`가 1차 검토처럼 `?`로 바꿔 읽음 | `c2_outside` `every_session_replays_like_kotlin`(서로게이트 6열) |
| `outside.rs` `delete_entry`가 쓴 문자열(`?`)로 견줌 | `c2_outside` `every_session_…`(`period-ids-that-differ-only-…` 하나만) |
| `outside.rs` `stopped_at`이 `Pushed`에서 기간을 빼지 않음 | `c2_outside` `every_session_…`(새 날 로그인 실패 2열) |
| `outside.rs` `stopped_at`이 `Pushed`에서 `period_id_used`를 되돌리지 않음 | 같음 |
| `outside.rs` `stopped_at`이 실패할 때 남은 기록을 버리지 않음 | 단위 `a_refused_undo_stops_at_the_removal_…` |
| `outside.rs` `stopped_at`의 자리 잡기를 호출의 계량기 대신 `try_reserve`로 | 단위 `a_refused_undo_stops_at_the_removal_…` |
| `outside.rs` `collect_into`의 다른 계정 닫기를 지움 | 단위 `a_refused_keep_keeps_the_closes_before_it_and_leaves_its_own_account` |
| `outside.rs` `load`의 복사와 합치기를 다시 파일마다의 계량기로 | 단위 `every_allocation_of_a_call_is_counted_and_a_refused_one_is_out_of_memory` |

- 14건 모두 실패를 확인하고 되돌렸습니다.
- 앞 절(9절, 10절, 11절)의 가드는 다시 돌리지 않았습니다. 이번에 바꾼 자리를 가리키는 것(문자열 읽기, 되돌림, `load` 계량)은 위 표가 새 코드에서 다시 봅니다.

# 캡처 C2-5a: 엔진과 JNI (Rust, 설계 0027)

- 설계: [0027](../design/0027-capture-rust.md) C2.3 경계 D, C2.8, C2.9, C2.10 "C2-5", C2.12(planner 결정 1~12), 추적 이슈 #952.
- `native/fga-capture`에 엔진 객체 하나(`engine::Engine`)를 두어, 경계 D가 Rust에 두는 것(해석 결과 핸들, 상주 계정 상태와 세대, 주회 세션, 게임 밖 기록의 열린 기간)을 들고 C2-1~C2-4의 함수를 Kotlin 순서대로 부르게 했습니다. `native/fga-ffi`에 그 JNI 내보내기 38개를 더했습니다.
- 운영 Kotlin은 바꾸지 않았습니다. Kotlin 쪽 변경은 테스트 전용입니다: 게임 밖 corpus 생성기의 새 경우(`writePeriodBytes`, 3항), 답의 `\u` 이스케이프 풀기 확인 `CaptureEngineReplyTest`, PC 속도 `CaptureC2EngineSpeedTest`, 단계 열의 색인 기록(형식 5, 9절). 빌드 파일은 시험용 시스템 속성 `fga.captureC2Engine` 하나를 더했습니다(`app/build.gradle.kts`).
- 1차 검토(PR #973)에서 바꾼 것은 14절에 모았습니다.
- 2차 검토에서 바꾼 것은 15절에 모았습니다. 파일 일(읽기와 풀기, 직렬화와 쓰기)과 계산을 나눠, 계산은 Kotlin처럼 부르는 스레드에서 돕니다(7절 "디스크 스레드").
- 같은 입력에서 Kotlin과 같은 값과 바이트를 냅니다(9절). 시간과 id는 부르는 쪽이 줍니다. 엔진은 시계를 읽지 않고 id를 만들지 않습니다.
- 로컬 녹화(`build/captures/`)와 녹화 열(`build/c2-steps/`)은 커밋하지 않았습니다. 개수만 적습니다.

## 1. 모듈 배치

| 파일 | 하는 일 |
|---|---|
| `fga-capture/src/engine.rs` | `Engine`, `Limits`, `IndexView`, `EngineError`와 코드, `Reply`(= `Result<Vec<u8>, EngineError>`). 핸들 표, 상주 상태 표, 세션 슬롯, 캡처 폴더. 호출마다 `Mark`(패닉 표시)와 세션 꺼내기(5절). 파일을 청하는 답(`needsDisk`)과 `load`가 읽어 둔 것(`Loaded`), 옛 폴더 읽기 칸(`folder`)(7절 "디스크 스레드"). |
| `fga-capture/src/engine/tests.rs` | 결정 1~10, C2.9, 패닉, 동시성, 읽기 답, 디스크 요청과 스레드 나눔(결정 12)의 단위 테스트(7절, 8절, 11절). |
| `fga-capture/src/reply.rs` | 답 JSON 인코더(3절). 모든 성공 답의 첫 키는 `"schema":1`. |
| `fga-capture/src/write.rs` | `Units<S>` 싱크: `Wtf8`의 짝 없는 서로게이트를 `\udXXX`로 씀(4절). `view_output`(해석 답의 `follower/list` 보기). |
| `fga-capture/src/wtf8.rs` | `from_utf16_within(units, limit)`, `from_utf16_metered`(계량, C2-4 넘겨받은 일). 답에서 `Units`일 때 `\u` 이스케이프. |
| `fga-capture/src/lib.rs` | `pub mod engine`, `pub mod reply`, `parse_response_viewed`(해석과 `follower/list` 보기를 한 번에). |
| `fga-capture/src/roster.rs` | `read_friends_file_capped(path, cap)`(결정 4). |
| `fga-capture/src/gains.rs`, `run.rs` | `RunGains::start_within`, `RunSession`의 시작 한도(시험용 `set_start_limit`, 결정 3의 테스트). |
| `fga-capture/src/outside.rs` | `Outcome::pushed`(한 호출의 `Undo::Pushed` 수, C2-4 넘겨받은 일), 시험용 `refuse_at`, `shrink_periods`. |
| `fga-ffi/src/capture_engine_jni.rs` | 내보내기 38개, 각 내보내기의 `with_engine(engine, |e| *_entry_with(e, fetch))` 형태, 인자 읽기(`fetch_units`, `fetch_units_admitted`, `fetch_text`, `fetch_list`, `fetch_payload`), `entry_with`(패닉 잡기와 코드), `with_engine`(엔진 만들기도 패닉 잡기 안에서), `list_budget_take`(목록 전체 단위 한도), `deliver_parse`(`parse` 답이 Java 배열이 되지 못하면 그 핸들을 놓음, 3절). `unsafe` 블록은 넷이고 모두 `fetch_units_admitted` 안(`GetStringLength` 함수 꺼내기와 부르기, `GetStringRegion` 함수 꺼내기와 부르기)이며 각각 `// SAFETY:`가 붙습니다. |
| `fga-ffi/src/capture_engine_jni/tests.rs` | JNI 형태 테스트 14개(11절). |
| `fga-capture/tests/c2/engine/` | 답 문자열 고정 파일 `reply-strings.json`(Rust 답 바이트), `reply-strings-units.json`(그 id의 `Wtf8::utf16()` 단위). Rust 테스트가 쓰고(`FGA_C2_ENGINE_WRITE`) 비교하며, Kotlin `CaptureEngineReplyTest`가 읽습니다(4절). |
| `fga-ffi/src/capture_jni.rs` | `deliver`와 `deliver_on`(답 바이트를 `byte[]`로 만들고 배열이 Java에 닿았는지 함께 알림. `JavaOut`은 시험용 가짜를 넣는 자리), `clear_pending`(대기 중 예외 지우기)을 엔진 내보내기와 함께 씀(`pub(crate)`). |

## 2. 엔진 API와 JNI

JNI 클래스는 `io.github.fate_grand_automata.capture.RustCaptureEngine`입니다(C2-5b가 만듦). 메서드는 모두 `byte[]`를 돌려줍니다. 엔진은 프로세스에 하나(`OnceLock`)입니다.

| JNI 메서드(인자) | 엔진 | 답(`schema` 뒤의 키) |
|---|---|---|
| `open(root)` | `open` | 없음. 캡처 폴더(`CertStore.directory`)를 정함 |
| `parse(path, payload, contentEncoding?)` | `parse` | `handle`, `userId`, `conflict`, `friendOwner`, `hasFollowerInfo`, `replacesAccount`, `view`(`follower/list`일 때 `userFollower` 보기, 아니면 `null`) |
| `release(handle)` | `release` | 없음. 핸들과 그 단계를 버림 |
| `diagnose(handle, server, now)` | `diagnose` | `diagnostic`: `nothing` \| `noFolder` \| `ready`(진단 바이트를 그 단계에 둠, 파일은 쓰지 않음) |
| `writeDiagnostic(handle)` | `write_diagnostic` | `diagnostic`: `written` \| `failed`. `ready` 뒤에만(아니면 101) |
| `roster(handle, id, hasRoster, allowNew, now)` | `roster` | `roster`: `noChange` \| `changed`(`friendCount`, `updatedAt`) \| `tooLarge` \| `outOfMemory`. 또는 디스크 요청(`hasRoster`인데 명단을 아직 읽어 두지 않았을 때) |
| `writeRoster(handle)` | `write_roster` | 없음. 실패는 104 |
| `merge(handle, id, loadPrevious, inIndex, current, now)` | `merge` | `result`: `changed` \| `unchanged` \| `noState` \| `malformed` \| `tooLarge` \| `outOfMemory`, `newLogin`, `previousUnreadable`, `generation`, `changed`일 때 `summary`, `gameName`, `gameNameMalformed`, 그리고 `periodAccounts`. 또는 디스크 요청 |
| `run(handle, server?, now)` | `run` | `failure`, `accountId`, `expectedServer`, `delivered`, `battle`(`drops`, `bond`) |
| `outside(handle, server?, servers[], now, periodId)` | `outside` | 효과 답(아래) |
| `effect(index)` | `effect` | 없음. 기간 파일 쓰기와 지우기만. 실패는 104 |
| `stoppedAt(index)` | `stopped_at` | `ok`, `periodIdUsed` |
| `outsideLoad(ids[])` | `outside_load` | 효과 답 + `restores`(`account`, `time`), `warnings` |
| `restore(index, summaryTime, current)` | `restore` | `restore`: `notApplied` \| `noState`(`previousUnreadable`) \| `tooLarge` \| `outOfMemory` \| `unsafeId` \| `restored`(`generation`, `summary`, `gameName`, `gameNameMalformed`). 또는 디스크 요청 |
| `outsideSetRunning(value, now)`, `outsideScriptStart(battle, server, servers[], now)`, `outsideServiceStop(now)`, `outsideDelete(id)`, `outsideClear()`, `outsideDeleteEntry(entryId)`, `outsidePublish()` | 같은 이름 | 효과 답 |
| `outsideScriptEnd()` | `outside_script_end` | 없음 |
| `outsideAccounts()` | `outside_accounts` | `accounts`(열린 기간이 있는 계정) |
| `runSetRunning(value, ids[], current[], serverCurrent[])`, `runStart(vpnRunning, server, …)`, `runStopCollection(…)` | `run_set_running`, `run_start`, `run_stop_collection` | `failure`, `accountId`, `expectedServer`, `unreadable`. 또는 디스크 요청 |
| `runFinish(…, hasTimes, timesRan)` | `run_finish` | `failure`, `accountId`, `hadRun`, `finished`, `gains`, `stored`, `detail`(Kotlin `RunGains`, `withRunCount`, `summarized` JSON과 전투 상세 목록, `hasTimes`일 때만), `unreadable`. 또는 디스크 요청 |
| `runDiscard()` | `run_discard` | 없음 |
| `loadFolder(name)` | `load_folder` | 없음. 요약 없는 폴더의 상태 파일을 읽고, 상태의 id가 폴더 이름과 같으면 명단 파일도 읽어 둠 |
| `adoptFolder(name, now)` | `adopt_folder` | 바로 앞 `loadFolder(name)`이 읽어 둔 것으로 판정(없거나 이름이 다르면 101). `folder`: `unreadable` \| `tooLarge` \| `idDiffers` \| `listed`(`summary`, `gameName`, `rewrite`, `friendCount`, `friendUpdatedAt`) |
| `prefetch(id)` | `prefetch` | `loaded`, `unreadable` |
| `saveState(id)` | `save_state` | `saved`: `written` \| `notHeld`. 실패는 104 |
| `retain(keep[])`, `dropAccount(id)`, `clearAccounts()` | 같은 이름 | 없음. 상주 상태를 버림 |
| `readState(id, known, disk)` | `read_state` | 상태 읽기 답(3절) |
| `load()` | `load` | 없음. 바로 앞 호출이 디스크 요청으로 청한 파일 하나(상태나 명단)를 읽어 둠. 청한 것이 없으면 101 |
| `status()` | `status` | `unavailable`, `handles`, `waitingBytes`, `resident`(계정과 세대) |

- 효과 답: `failure`(`unsafeId` \| `tooLarge` \| `outOfMemory` \| `null`), `periodIdUsed`, `effects`. 효과는 C2-4 2절과 같은 순서이고 모양은 `{"save":id,"unlessStateFile":bool}`, `{"write":id}`, `{"delete":id}`, `{"handOver":항목}`, `{"publish":[항목…]}`입니다. 항목: `id`, `accountId`, `startedAt`, `endedAt`(ms), `period`(Kotlin `OutsidePeriod` JSON).
- `servers[]`, `serverCurrent[]`는 `[계정, 서버, 계정, 서버, …]`의 평평한 목록입니다(홀수 길이는 101). `ids[]`, `current[]`, `keep[]`는 계정 id 목록입니다. 목록은 4,096개(`MAX_LIST`), 문자열은 65,536 단위(`MAX_TEXT_UNITS`), 목록 하나의 문자열 합은 262,144 단위(`MAX_LIST_UNITS`)까지입니다. 합은 문자열마다 길이를 읽은 뒤, 단위를 담을 자리를 잡기 전에 셉니다(`list_budget_take`). 넘으면 101입니다.
- `IndexView`(`ids`, `current`, `serverCurrent`)는 Kotlin 색인에서 그 호출에 필요한 것만 넘깁니다. `ids`는 `id in stored`, `current`는 `isCurrent`(`CaptureAccounts.kt:93`), `serverCurrent`는 `currentId(server)`입니다. 엔진은 색인을 들지 않습니다.
- `readState`의 `known`이 0 이하이면 없음입니다(세대는 1부터).
- **디스크 요청**(2차 검토): `merge`, `restore`, `runSetRunning`, `runStart`, `runStopCollection`, `runFinish`, `roster`는 파일을 읽지 않습니다. 상주가 아니고 아직 읽어 두지 않은 상태(또는 명단)가 필요하면 아무것도 바꾸지 않고 `{"schema":1,"needsDisk":"state"|"roster","id":계정}`로 답합니다. Kotlin은 `disk.run { load() }`를 부른 뒤 같은 호출을 같은 인자로 다시 부릅니다. 주회 호출은 두 번까지 청할 수 있습니다(자기 계정을 읽지 못하면 서버의 현재 계정, Kotlin `runState()`와 같음). 읽어 둔 것은 청한 호출과 같은 종류의 다음 호출만 쓰고, 그 호출이 끝나거나 다른 호출이 오면 버립니다(6절, 7절).

## 3. 답 형식, 코드, schema

- 성공: UTF-8 JSON 객체 하나. 첫 키 `"schema":1`(`ENGINE_SCHEMA`). Kotlin은 첫 바이트가 `{`인지와 `schema`를 봅니다. 답의 모양을 바꾸면 `ENGINE_SCHEMA`를 올립니다.
- `parse`의 성공 답은 언제나 `{"schema":N,"handle":H,`로 시작합니다(`N`, `H`는 십진수). Kotlin은 답 전체를 풀기 전에 이 앞머리에서 핸들을 읽어 둡니다. 답의 나머지를 풀지 못해도 그 핸들을 `release`할 수 있어, 핸들이 64개 쌓여 103만 나오는 일이 없습니다. Rust의 같은 읽기는 `reply::parse_handle`입니다.
  - 테스트: `a_parse_reply_starts_with_its_handle_so_every_handle_can_be_released`(64개를 잘린 답에서 되찾아 놓음), 엔진 재생이 모든 `parse` 답에서 확인(합성 96, 녹화 99).
  - 답이 Kotlin에 닿지 못하면(JVM이 `byte[]`를 만들지 못함, 대기 중 예외, 답을 넘기는 중 패닉) Kotlin은 코드(11, 101, 100)만 받아 핸들을 모릅니다. 그때는 `parse` 내보내기가 앞머리에서 읽어 둔 핸들을 엔진에서 놓습니다(`deliver_parse`, 2차 검토). 그래서 이런 실패가 64번 쌓여도 `parse`가 103만 내지 않고, 해석 결과가 메모리에 남지 않습니다.
  - 테스트: `a_parse_reply_that_cannot_become_a_java_array_releases_its_handle`(배열 실패 셋: 11, 둘 다 실패해 `null`, 대기 중 예외 101), `a_panic_while_a_parse_reply_is_delivered_releases_its_handle`, `a_parse_reply_that_reaches_java_keeps_its_handle`. 가짜 `JavaOut`은 실제 `to_java_bytes`가 낼 수 있는 값만 냅니다(한 바이트 답의 실패는 `null`). 실제 `JNIEnv` 쪽은 JVM이 없어 단위 테스트로 돌리지 못합니다.
- 실패: 길이 1인 배열. 바이트 하나가 코드입니다.

| 코드 | 이름 | 뜻 | Kotlin이 할 일(제안, C2-5b가 정함) |
|---:|---|---|---|
| 2~10 | 해석 거절 | C1과 같은 `Refusal` 코드(`parse`만) | 지금 C1처럼(`RustCaptureParser.kt:97-98`) 기록하지 않음 |
| 11 | `CODE_OUT_OF_MEMORY` | 할당 실패 | `CaptureDropReason.OutOfMemory`(응답 호출), 경고(게임 밖 호출) |
| 100 | `CODE_PANIC` | JNI 경계에서 잡은 패닉(엔진은 그 뒤 102) | `HandlerFailure` |
| 101 | `CODE_BAD_ARGUMENT` | 잘못된 인자(널, 범위, 짝 없는 서로게이트, 안전하지 않은 id, 없는 핸들, 순서가 틀린 단계, 세션이 다른 호출에 나가 있음, 청하지 않은 `load`, `loadFolder` 없는 `adoptFolder`, `ready` 없는 `writeDiagnostic`) | `HandlerFailure`(응답 호출), 경고(게임 밖 호출) |
| 102 | `CODE_UNAVAILABLE` | 앞선 패닉으로 엔진을 쓰지 않음 | 라이브러리가 없을 때처럼 기록을 멈추고 이유를 보임 |
| 103 | `CODE_WAITING` | 기다리는 해석 결과가 64개나 128 MiB를 넘음(`parse`만) | `TooLarge`(결정 9) |
| 104 | `CODE_IO` | 파일 쓰기나 지우기 실패(`writeRoster`, `effect`, `saveState`) | Kotlin에서 `IOException`이 나던 자리와 같이 |

- 코드 2~11, 100, 101은 C1(`capture_jni.rs`)과 같은 값입니다(`the_engine_codes_are_the_ffi_codes`). 102~104가 새 코드입니다.
- 상태 읽기 답(`readState`): 첫 줄은 머리 JSON이고 `\n` 뒤에 바이트가 붙습니다.
  - `{"schema":1,"state":"resident"|"disk","generation":n|null,"snapshotTime","lastUpdateTime","serverTime":값|null,"loginResponse":길이,"tables":[[이름,길이],…]}` + `\n` + 로그인 응답 바이트 + 표 텍스트들(표 순서대로).
  - `known`이 지금 세대와 같으면 `{"schema":1,"state":"same","generation":n}`만 옵니다. 상주가 아니고 `disk`가 거짓이면 `none`, 파일을 읽지 못하면 `unreadable`입니다.
  - 테스트: `a_read_gives_the_state_parts_and_same_for_a_known_generation`.
- 디스크 요청 답: `{"schema":1,"needsDisk":"state"|"roster","id":계정}`(2절).
- 큰 텍스트는 응답 처리와 저장 동안 JNI를 건너지 않습니다. 엔진이 `account-state.json`, `friends.json`, `outside-period.json`, `diagnostics/friend-fields.json`을 씁니다. 상태 텍스트가 건너는 것은 상태 읽기(`readState`)뿐이고, 캡처 잠금 밖에서 부릅니다.

## 4. 문자열

- Kotlin → Rust: JNI가 `GetStringLength`, `GetStringRegion`으로 UTF-16 단위를 읽고 `char::decode_utf16`으로 바꿉니다. 짝 없는 서로게이트가 있으면 101입니다(결정 8). `outsideDeleteEntry`의 id만 `Wtf8::from_utf16_within`(65,536 × 3 바이트 한도, 계량)으로 받습니다.
- Rust → Kotlin: 답은 `byte[]` JSON입니다. `Wtf8` 문자열(기간 id, 계정 id, 출처 경로)의 짝 없는 서로게이트는 `\udXXX` 이스케이프로 씁니다(`Units` 싱크). kotlinx는 이 이스케이프를 같은 UTF-16 단위로 풉니다.
  - C2-4 8절은 `Wtf8::utf16()`과 `NewString`을 적었습니다. 답을 JSON 하나로 보내기로 해서 문자열을 따로 `NewString`으로 만들지 않고 같은 단위를 이스케이프로 실었습니다. `NewStringUTF`(수정 UTF-8)는 쓰지 않습니다.
  - planner가 이 방법을 받아들였습니다(2026-12-10, 설계 C2.12의 11). Opus가 kotlinx로 28가지 경우를 `parseToJsonElement`와 `decodeFromStream`으로 풀어 보았고 둘 다 정확히 `Wtf8::utf16()`과 같았습니다.
  - Rust 테스트 `the_reply_string_fixture_is_what_the_reply_encoder_writes`가 답 인코더(`reply::outcome`)로 7가지 id(따옴표와 역빗금, 제어 문자 7개, 진짜 U+FFFD, 끝의 높은 서로게이트, 짝 없는 낮은 서로게이트, 올바른 짝, 높은 서로게이트 뒤의 올바른 짝)를 쓴 답 바이트와 그 단위를 `native/fga-capture/tests/c2/engine/`의 고정 파일과 비교합니다. Rust가 다른 바이트를 내면 실패합니다.
  - Kotlin 테스트 `CaptureEngineReplyTest`는 그 고정 파일(Rust가 쓴 바이트)을 `Json.parseToJsonElement`와 `decodeFromStream`으로 풀어, id마다 UTF-16 단위가 Rust의 `Wtf8::utf16()`과 같은지 봅니다.
  - `units_text`(해석 사실의 문자열)는 `unit_text_escapes_quotes_backslashes_controls_and_lone_surrogates`가 정확한 바이트로 고정합니다.

## 5. 잠금

- 순서는 언제나 캡처 잠금(Kotlin `CaptureTracker.lock`) → Rust 잠금입니다. Rust 잠금은 Kotlin을 부르지 않고, 파일을 쓰지 않고, 서로 겹쳐 잡지 않습니다.
- Rust 잠금(모두 `std::sync::Mutex`, 독이 들면 안의 값을 그대로 씀)

| 잠금 | 드는 것 | 잡는 동안 하는 일 |
|---|---|---|
| `broken` | 사용 불가 이유 | 읽기, 패닉 때 쓰기 |
| `slot` | 세션(`Box<Session>`: run, 게임 밖 세션, 지금 단계, 마지막 효과 목록, 되돌리기 목록, 디스크 요청, 읽어 둔 것) | 꺼내기와 넣기 |
| `table` | 핸들 표(`Arc<Parked>`), 기다리는 바이트, 상주 상태(`Arc<AccountState>`, 세대) | 맵 항목 넣기와 빼기, `Arc` 복사 |
| `root` | 캡처 폴더 | 읽기와 바꾸기 |
| `folder` | `loadFolder`가 읽어 둔 옛 폴더(상태 읽기 결과와 명단 수) | 넣기와 꺼내기 |

- 세션 호출은 세션을 슬롯에서 꺼내 잠금 없이 일하고 다시 넣습니다(`with_session`). 그 사이 다른 세션 호출은 101입니다. Kotlin이 세션 호출을 모두 캡처 잠금 안에서 부르므로 운영에서는 생기지 않습니다.
- 캡처 잠금 밖에서 부르는 것: `parse`(지금처럼 연결 스레드에서), `release`, `readState`, `status`. 이것들은 세션을 꺼내지 않습니다.
- 파일 읽기와 쓰기(상태, 명단, 기간, 진단)는 Rust 잠금을 하나도 잡지 않은 채 합니다.
- 테스트: `the_rust_locks_are_never_nested_held_across_a_call_or_held_during_file_work`. 스레드 넷이 `parse`/`release`를 되풀이하고(핸들 8개 상한), 하나가 `readState`를 되풀이하는 동안, 시험용 캡처 잠금을 쥔 스레드가 응답 60개를 반영합니다. 끝에 핸들 0, 기다리는 바이트 0, 겹친 잠금 0(`order::NESTED`), 잠금을 쥔 채 한 파일 일 0(`order::FILE_WORK_HOLDING`)이고, 호출이 끝날 때마다 잡은 잠금 깊이가 0입니다.

## 6. 들고 있는 것과 세는 법

- 상주 상태: Kotlin `resident`와 같은 규칙입니다(현재 계정, 서버별 현재 계정, 저장 전인 계정). Kotlin이 `trim()`(`CaptureAccounts.kt:475-478`)을 부르던 세 자리(`CA:362`, `CA:410`, `CA:470`)에서 `retain(남길 계정)`을 부릅니다(7절). 상태가 바뀔 때마다 세대가 하나 오릅니다.
- 실패한 호출은 아무것도 바꾸지 않습니다. `merge`와 `restore`는 새 세대를 먼저 잡고(`reserve`), 답을 다 만든 뒤 마지막에 상태를 넣습니다(`commit`, 표 자리를 잡는 `try_reserve`가 넣기 전의 마지막 실패 자리). 답을 만들다 11이 나면 상태, 세대, 그 핸들의 단계가 그대로입니다. 세대 번호 하나는 쓰지 않고 건너뜁니다(세대는 같은지로만 비교).
  - 예외: 상주가 아닌 현재 계정의 상태를 파일에서 읽으면 그 자리에서 상주로 둡니다(`load`, `prefetch`). Kotlin `stateOf`(`CA:163`)도 같고, 값은 파일 그대로라 저장할 것이 생기지 않습니다.
  - 테스트: `a_failed_merge_reply_changes_nothing_and_the_merge_can_be_retried`, `a_failed_restore_reply_changes_nothing_and_the_restore_can_be_retried`(시험용 `reply::refuse_next_encode`로 답 만들기를 11로).
  - 실패한 `merge`는 그 핸들의 적용 결과(`applied`)도 지우지 않습니다(2차 검토, Sonnet N4). 같은 핸들의 앞선 병합이 낸 결과가 남습니다. Kotlin은 핸들마다 한 번 병합하므로(디스크 요청 뒤 다시 부르는 것은 계산 전에 끝난 첫 호출) 운영에서는 닿지 않는 길이고, "실패한 호출은 아무것도 바꾸지 않는다"에 맞췄습니다. 테스트: `a_failed_merge_keeps_the_applied_step_of_its_handle`.
- 읽어 둔 것(`load`, `loadFolder`): Kotlin `stateOf`가 상주가 아닌 계정에 주던 일시 사본, `roster(id)`가 읽던 명단과 같습니다. 세션의 것은 청한 호출과 같은 종류의 다음 호출만 쓰고, 그 호출이 끝나면 곧 버리며(`with_session`), 다른 호출이 와도 버립니다. 옛 폴더의 것은 다음 `adoptFolder`가 가져갑니다(이름이 달라도 버림).
- 해석 결과: 핸들 64개, 합 128 MiB(`MAX_HANDLES`, `MAX_WAITING_BYTES` = `STATE_CAP`의 2배). 바이트는 `ParsedResponse::held_bytes`입니다. Kotlin은 `finally`에서 `release`를 부릅니다.
- 계정 상한(결정 1, 64 MiB = `STATE_CAP`):
  - 병합: 다음 상태의 표 + 엔진이 아직 든 그 단계의 명단 + 그 계정 run의 전투(`RunSession::held_bytes`) + run 끝 상태의 공유하지 않는 표(`end_bytes`) + 열린 기간(`OutsideSession::held_bytes`).
    - 명단 몫은 `writeRoster`가 명단을 가져간 뒤(쓰기가 실패해도) 0입니다. 지도의 순서(`roster` → `writeRoster` → `merge`)에서는 언제나 0이고, `writeRoster`를 건너뛴 단계에서만 셉니다. 그 길을 `decision_1_a_roster_not_written_yet_counts_in_the_merge`가 고정합니다.
  - 명단 갱신: 명단 + 전투 + 끝 상태 + 열린 기간. 전투와 끝 상태는 주회 중의 `follower/list`에서 붙습니다(`decision_1_the_run_battles_and_end_state_count_in_a_roster_update_during_a_run`).
- 입력이 정하는 할당(C-8). 아래 "실패할 수 있는 것"은 할당이 실패하면 그 호출 하나를 `OutOfMemory`(11)로 거절하고, 성공한 결과와 바이트는 바꾸지 않습니다. 고친 것과 받아들인 것은 #952 Gemini 검토(B)에서 정했습니다.
  - 실패할 수 있는 것: 해석(C1), run, 게임 밖(C2-1~C2-4의 계량), 답 인코딩(정확한 길이를 먼저 세고 `try_reserve_exact`), JNI 인자(`try_reserve_exact`), 핸들 표와 상태 표(`try_reserve`).
  - 병합(`merge.rs`, `fallible.rs`): 표 목록 복사(`tables()`), `put`의 표 넣기, 색인 없는 길과 색인 길의 행 목록(`current`), 들어온 행 목록(`incoming`), `deleted`의 남길 행 목록과 키 집합, 키 복사본(`wanted`와 `first`에 넣는 네 곳), 키 지도와 꼬리표 집합, 색인.
  - 응답의 표 목록(`response.rs`의 `list` 두 곳): 해석이 거절(11)합니다.
  - 요약(`summary.rs`): 아이템 지도를 없애 행 수만큼의 할당이 없습니다. 일곱 아이템은 변수 일곱 개이고 같은 아이템의 마지막 행이 이깁니다(Kotlin `associate`와 같음). 행마다 `itemId`와 `num`을 읽는 것은 그대로라 잘못된 행의 `Malformed`도 그대로입니다.
  - 명단(`roster.rs`): `friend/top`의 친구 목록 복사, 앞 명단과의 비교(`same`)의 친구 지도, `merge_followers`의 목록, 지도, 친구와 슬롯 복사. 실패하면 `RosterFailure::OutOfMemory`입니다. `PartialEq`는 지도를 잡지 못하면 지도 없이 견주는 `same_in_place`로 같은 답을 냅니다.
  - 받아들인 것(실패할 수 없는 할당으로 둠): 값 하나 크기의 복사입니다. `canon::unescape`(이스케이프가 든 문자열 하나), `merge.rs`의 `push_part`(행 하나의 키 바이트), `suffixed`(행 하나의 접미 필드 목록), `canon::equal`의 `left`(견주는 객체 하나의 멤버 목록), `summary`의 `text`와 `snapshot_id`(이름이나 `userId` 하나), `element::owned`(문자열 값 하나).
    - 까닭: 크기가 응답이나 상태 전체가 아니라 값 하나(행 하나)로 묶이고, 그 값은 이미 실패할 수 있게 잡은 테이프나 표 텍스트 안에 있어 그보다 클 수 없습니다. 라우팅 id 복사를 계량 밖에 둔 것(위 C1 절의 "`Meter`를 거치지 않는 것")과 같은 까닭입니다. 실패할 수 있게 바꾸면 비교, 키, 요약을 부르는 모든 곳의 반환형이 바뀝니다.
    - `Arc` 상자 하나(명단 항목, 해석 결과)도 그대로입니다. 안정 Rust에는 실패 가능한 `Arc` 할당이 없습니다.
  - 테스트(시험용 할당 주입 `fallible::inject`, n번째 할당을 거절): `every_input_sized_allocation_of_a_merge_is_counted_and_a_refused_one_is_out_of_memory`, `every_section_list_growth_is_counted_and_a_refused_one_is_out_of_memory`, `every_input_sized_allocation_of_a_roster_update_is_counted_and_a_refused_one_is_out_of_memory`, `a_roster_comparison_without_room_for_its_index_still_compares_every_friend`, `the_last_row_of_an_item_wins_and_other_items_are_left_out`. 할당 횟수를 고정하고, 하나씩 거절해 모두 `OutOfMemory`인지 봅니다.

## 7. 호출 자리 지도 (C2-5b가 바꿀 줄)

- 줄 번호는 `rust` `9e324fd86`의 `app/src/main/java/io/github/fate_grand_automata/capture/`입니다. `CT`는 `CaptureTracker.kt`, `CA`는 `CaptureAccounts.kt`, `CO`는 `CaptureOutsideSession.kt`입니다.
- "그대로"는 Kotlin이 지금 줄을 그대로 두는 것입니다. 엔진 호출의 `now`는 `clockSeconds()`, `server`는 `CaptureNames.server(target)`, `path`는 `CaptureNames.path(target)`입니다.
- 엔진 답이 코드이면 3절의 표대로 합니다(응답 호출은 `guardedCapture`가 세는 예외로, 게임 밖 호출은 `outsideWork`의 경고로).
- 엔진 재생(`tests/c2_engine.rs`)이 아래 인자를 이 지도대로 만듭니다(9절): `servers`, `IndexView`, `loadPrevious`, `inIndex`, `current`, 되돌리기의 요약 시각, 남길 계정, 기간 id 후보, `outsideLoad`의 id 순서, 앱 시작의 미리 읽기.

**모든 호출에 같은 규칙**

- **`servers`**(결정 6, `outside`와 `outsideScriptStart`): 호출 바로 전에 `outsideAccounts()`를 부르고, 그 계정마다 `serverOf(id)`(`CA:90`)를 넣습니다. `serverOf`가 `null`인 계정은 뺍니다. 엔진은 맵에 없는 계정을 Kotlin과 같이 다룹니다: 스크립트 시작은 `serverOf(it) ?: server`(`CO:177`, `outside.rs:686`)처럼 그 서버의 것으로 보아 닫고, `collect`는 `serverOf(it) == server`(`CO:115`, `outside.rs:754-756`)처럼 닫지 않습니다(응답 서버를 모르면 응답 계정 밖을 모두 닫음). `outside`에는 응답 계정을 더합니다. 응답의 `serverOf`는 병합 뒤 서버 표시를 고친 다음(`CA:348-357`) 읽습니다.
  - `outside`에서는 병합 답의 `periodAccounts`가 `outsideAccounts()`와 같아(병합과 `outside` 사이에 열린 기간을 바꾸는 호출이 없음, 재생이 `collect`마다 확인) 그것을 써도 됩니다.
  - 스크립트 시작에는 앞선 병합 답의 `periodAccounts`를 쓰면 안 됩니다. 그 응답의 `outside`가 연 기간이 빠집니다(예: JP `item/use`가 연 JP 기간을 KR 스크립트 시작이 닫아 넘김, Kotlin은 둠). 테스트: `a_script_start_takes_servers_from_the_open_periods_read_right_before_it`.
- **`IndexView`**: `ids`는 `stored.ids`(색인 순서), `current`는 `isCurrent`(`CA:93`)가 참인 계정(`currentId`와 서버별 현재 계정), `serverCurrent`는 서버마다 `currentId(server)`(`CA:85`, 서버 표시가 맞는 것만)입니다. 호출 바로 전의 값입니다.
- **남길 계정(`retain`의 `keep`)**: `trim()`(`CA:475-478`)의 규칙 그대로 `isCurrent(id) || id in dirty`인 계정입니다. Kotlin은 `resident`를 들지 않고, `dirty`(상태 파일을 아직 쓰지 않은 계정)는 그대로 듭니다.
- **디스크 스레드(#258, `DiskRunner`, `CT:111-121`)**: 지금 Kotlin은 파일 일만 낮은 우선순위의 `capture-disk` 스레드(`THREAD_PRIORITY_BACKGROUND`, `CT:103-112`)에서 돌리고(`disk.run`), 부르는 쪽은 기다립니다. 계산은 부르는 스레드에서 합니다(예: 응답에서는 `CA:339`의 `stateOf`의 읽기만 디스크이고 `CA:340`의 `reduce`는 연결 스레드). 엔진도 같게 나눴습니다(planner 결정, 2차 검토). 파일 일(읽기와 풀기, 직렬화와 쓰기)만 하는 호출은 `disk.run { … }` 안에서, 나머지는 부르는 스레드에서 부릅니다.
  - **디스크 요청**(2절): 계산하는 호출이 상주가 아닌 상태나 명단 파일이 필요하면 아무것도 바꾸지 않고 `needsDisk`로 답합니다. Kotlin은 `disk.run { load() }` 뒤 같은 호출을 같은 인자로 다시 부릅니다. 엔진이 청하는 때는 Kotlin이 지금 `disk.run`으로 넘어가는 때와 같습니다(색인에 있고 상주가 아닐 때의 `stateOf`, 명단이 있을 때의 `roster(id)`). 그래서 디스크 스레드로 넘어가는 횟수도 같습니다. 다만 두 경우는 엔진이 덜 넘어갑니다. (a) 주회 호출의 자기 계정이 서버의 현재 계정이기도 하고 읽지 못할 때: Kotlin은 `runState()`의 두 `stateOf`(`CT:206`)로 같은 파일을 두 번 읽고(2번), 엔진은 한 번 청합니다(1번). (b) 요약 없는 옛 폴더(`CA:136`, `CA:138`): Kotlin은 상태와 명단을 따로 넘어가고(2번), 엔진은 `loadFolder` 한 번입니다(1번). 그 밖에는 주회 호출이 자기 계정을 읽지 못하면 서버의 현재 계정을 한 번 더 청합니다(`runState()`의 두 `stateOf`, `CT:206`). C2-5b가 호스트 라이브러리로 횟수를 비교했습니다("캡처 C2-5b" 6절).

| 엔진 호출 | 스레드 | 하는 일 | 지금 Kotlin의 같은 일과 스레드 |
|---|---|---|---|
| `load()`(상태) | `disk.run` | `account-state.json` 읽기와 풀기. 현재 계정이면 상주로 둠 | `stateOf`(`CA:159-166`) → `readStateChecked`의 `disk.run`(`CA:155`, 읽기와 풀기). 상주로 두기(`CA:163`)는 부르는 쪽, 맵에 넣기 하나 |
| `load()`(명단) | `disk.run` | `friends.json` 읽기와 풀기(상한, 결정 4) | `roster(id)`의 `disk.run`(`CA:175`, 읽기와 풀기) |
| `merge` | 부르는 스레드(연결 스레드) | 병합, 상한, 상주로 두기, 답 | `reduce`(`CA:340`)와 그 뒤(`CA:341-362`), 부르는 스레드 |
| `restore` | 부르는 스레드 | 기준 되돌리기 계산, 상주로 두기, 답 | `restoreResourceBaseline`(`CA:405-410`), 부르는 스레드(`CA:403`의 `stateOf` 읽기만 디스크) |
| `runSetRunning`, `runStart`, `runStopCollection`, `runFinish` | 부르는 스레드 | 주회 세션 계산 | `runSession.*`(`CT:216`, `:279`, `:283`, `:287`, `:294`), 부르는 스레드(`runState()`의 읽기만 디스크) |
| `roster` | 부르는 스레드 | 명단 갱신 계산 | `FriendRoster.update`(`CA:293`), 부르는 스레드 |
| `writeRoster` | `disk.run` | 명단 직렬화와 쓰기 | `CA:180` `disk.run { atomicWriteStream { roster.writeTo } }` |
| `diagnose` | 부르는 스레드 | 진단 JSON 만들기(그 단계에 둠) | `recordFriendFields`(`CA:184-234`), 부르는 스레드 |
| `writeDiagnostic` | `disk.run` | `diagnostics/friend-fields.json` 쓰기 | `CA:235-237` `disk.run { writeCaptureStream }` |
| `saveState` | `disk.run` | 상태 직렬화와 쓰기 | `CA:447` `disk.run { atomicWriteStream { state.writeTo } }`. 상주 상태 찾기(`CA:446`)만 부르는 쪽, 맵 조회 하나 |
| `prefetch` | `disk.run` | 상주가 아니면 상태 읽기와 풀기, 상주로 두기 | `stateOf`(`CT:174-175` → `CA:82`, `CA:88`)의 `disk.run`(`CA:155`). 상주인지 보기와 상주로 두기는 부르는 쪽(맵 조회와 넣기) |
| `loadFolder` | `disk.run` | 상태 읽기와 풀기, 상태의 id가 폴더 이름과 같으면 명단 읽기와 풀기 | `migrateFolder`의 `readStateChecked`(`CA:136`, `disk.run`)와 명단 `disk.run`(`CA:138`) |
| `adoptFolder` | 부르는 스레드 | 요약, 게임 이름, 판정, 상주로 두기, 답 | `storedFor`(`CA:139`, `CA:145-149`), 부르는 스레드 |
| `readState(disk = false)` | 부르는 스레드(캡처 잠금 밖) | 상주이면 머리와 표 텍스트 복사로 답, 아니면 `none` | `snapshot`의 `residentState`(`CT:197`), 부르는 스레드 |
| `readState(disk = true)` | `disk.run` | 상태 읽기와 풀기, 그다음 답 만들기 | `readState`(`CA:152`)의 `disk.run`(`CA:155`, 읽기와 풀기) |

- 나누지 않고 디스크 스레드에 남은 작은 일 셋입니다. 모두 연결 스레드의 응답 처리 밖입니다.
  - `readState(disk = true)`의 답 만들기: 읽고 푼 뒤 머리와 표 텍스트를 한 버퍼로 복사합니다(다시 풀지 않음). Kotlin은 푼 객체를 그대로 돌려줍니다. 이 복사를 부르는 스레드로 옮기려면 읽은 상태를 두 호출 사이에 들고 있을 표(핸들)가 필요하고, 그 표는 1번 항목(`parse` 핸들)과 같은 새는 길을 하나 더 만듭니다. 부르는 곳은 연결 스레드가 아닙니다(Chaldea 동기화 `ChaldeaSyncManager.kt:347`, 내보내기 `ChaldeaExportStore.kt:37`, 계정 화면 `AccountDashboardViewModel.kt:43`, `:95`의 `Dispatchers.IO`).
  - `prefetch`: 상주인지 보기와 상주로 두기(맵 조회와 넣기)가 디스크 스레드에서 돕니다. 상주여도 디스크 스레드로 넘어갑니다(Kotlin은 넘어가지 않음). 앱 시작에 `capture-save` 스레드에서 현재 계정마다 한 번입니다(`CT:170-179`).
  - `loadFolder`: 명단을 읽을지 정하는 id 검사(첫 `userGame` 행의 `userId` 하나)가 디스크 스레드에서 돕니다. Kotlin은 두 읽기 사이 부르는 쪽에서 봅니다(`CA:137`). 요약 없는 옛 폴더를 옮길 때(`init`) 폴더마다 한 번입니다.
- 기간 파일(`outsideLoad`, `effect`)은 지금 Kotlin도 부르는 스레드에서 읽고 씁니다(`CO:84`, `CO:162`, `CO:171`). 그대로 `disk.run` 밖에서 부릅니다.
- `open`, `parse`, `release`, `run`, `outside`와 게임 밖 호출, `stoppedAt`, `retain`, `dropAccount`, `clearAccounts`, `runDiscard`, `outsideAccounts`, `status`는 파일을 읽거나 쓰지 않아 부르는 스레드입니다(게임 밖 답의 `save` 효과는 아래 저장 행이 `disk.run`으로 씀).
- 테스트: `only_the_disk_calls_touch_files_and_the_others_ask_for_them`(호출마다 파일 일 수를 셈. 계산하는 호출은 0이고 디스크 요청을 냄, `load`, `writeDiagnostic`, `loadFolder`, `readState(disk = true)`, `saveState`는 1), `a_restore_asks_for_a_state_that_is_not_resident`, `a_load_serves_only_the_next_call_and_only_its_account`, `a_run_call_whose_own_account_is_unreadable_loads_twice_like_kotlin`, JNI `a_merge_that_needs_a_saved_state_asks_and_the_load_entry_reads_it`. 엔진 재생이 이 순서로 부르고 `load` 수를 고정합니다(9절).

**객체와 시작**

| 자리 | 지금 하는 일 | 엔진 호출(인자 → 답) | Kotlin이 결과로 하는 일 |
|---|---|---|---|
| `CT:126` | `CaptureAccounts` 생성 | 없음 | 그대로. 색인, 현재 표시, `dirty`, `sideDirty`, `summary.json`, `account.json`은 Kotlin |
| `CT:127` | `CaptureRunSession` 생성 | 없음(엔진 안의 세션) | 지움 |
| `CT:128-129` | `CaptureOutsideSession` 생성 | 없음(엔진 안의 세션) | 효과 실행기로 바꿈: `handOver` → `OutsideLogRepository.add`, `publish` → `openOutsideEntries`, 표시 이름은 그때의 `displayName(id) ?: "#id"`. 기간 id 후보 하나(결정 5) |
| `CT:152`(`initSummaries`), `CT:160`(`init`) → `CA:107` | `stored.load`가 `directory`를 정함 | `CA:107`이 `directory`를 정할 때마다 `open(root)` → 없음. `root`는 `CertStore.directory(context)` | 그대로. 위젯만 돈 프로세스(`initSummaries`만)에서도 `snapshot`, `loadState`가 엔진에서 파일을 읽습니다(열지 않으면 `readState`가 `none`, `engine.rs:1323-1325`) |
| `CT:152`(`initSummaries`) | 요약 있는 폴더만 색인(`migrateLegacy = false`) | 위 `open`뿐 | 그대로(상태 파일을 읽지 않음) |
| `CT:160`(`init`), `CA:108-116` | 요약 없는 폴더 옮기기(`migrateFolder`, `CA:135-143`) | 요약 없는 폴더마다 `disk.run { loadFolder(name) }`, 그다음 부르는 스레드에서 `adoptFolder(name, 0)` → `folder` | `listed`: `summary`, `gameName`, `friendCount`, `friendUpdatedAt`으로 색인 항목, `sideDirty`. `rewrite`이면 `dirty`(엔진이 상태를 상주로 듦). 그 밖: 경고 "saved account state is unreadable". 루트의 옛 단일 파일(`CA:129`, `migrate` `CA:484-502`)은 C2-5b가 지움(C2-5 계획) |
| `CA:128-131` | `migrate` 뒤 저장 전이면 `save()` | 아래 저장 행 | 실패는 경고(`CA:130`) 그대로 |
| `CT:162-164` | `OutsideLogRepository.init` | 없음 | 그대로 |
| `CT:165`(`CO:78-92`) | `outside.load(dir)` | `outsideLoad(ids)` → 효과 답, `restores`, `warnings`. `ids`는 `stored.ids`(색인의 넣은 순서, `CO:80`). `listFiles` 순서가 아닙니다. `initSummaries`가 먼저 돈 프로세스는 요약이 있던 폴더가 앞에 섭니다 | 되돌리기마다(`CO:87`, `CA:400-411`) `restore(k, 그 계정 요약의 lastUpdateTime(CA:402), isCurrent(id))`(디스크 요청이면 `disk.run { load() }` 뒤 다시) → `restored`이면 `dirty += id`, `touch(id, 답의 summary, time)`(`CA:409`), 그다음 `retain(남길 계정)`(`CA:410`의 `trim()`). `notApplied`, `noState`: 없음(`noState`의 `previousUnreadable`이면 경고). 그 뒤 효과 실행(`Publish`가 마지막). 경고 수 = `warnings` + 실패한 되돌리기 |
| `CT:170-179` | 현재 계정 상태 미리 읽기(`stored.state`, `currentServers.keys.forEach(stored::state)`) | `currentId`와, `currentServers`의 서버마다 `currentId(server)`에 `disk.run { prefetch(id) }` → `loaded`, `unreadable` | `unreadable`이면 경고 |
| `CT:180` | 저장 전이면 저장 | 아래 저장 행 | 그대로 |

**응답 하나(`handleGameResponse`, `CT:238-271`)**

| 자리 | 지금 하는 일 | 엔진 호출(인자 → 답) | Kotlin이 결과로 하는 일 |
|---|---|---|---|
| `CT:239-240` | 계정 경로와 서버 거르기, `path` | 없음 | 그대로 |
| `CT:241` | `parser.parse(target, payload, encoding)` | 캡처 잠금 밖에서 `parse(path, payload, encoding)` → 핸들과 사실(`userId`, `conflict`, `friendOwner`, `hasFollowerInfo`, `replacesAccount`), `follower/list`의 `view` | 코드 2~10이면 지금처럼 끝. 103이면 `TooLarge`. 답 앞머리에서 핸들을 먼저 읽고(3절), 아래 모두를 `try { … } finally { release(handle) }`로 감쌈(답을 풀지 못해도 놓음) |
| `CT:244-245` | 이전 현재 계정과 서버 | 없음 | 그대로 |
| `CT:247` | `recordFriendFields`: 진단 파일 | `diagnose(handle, server, now)` → `diagnostic`. `ready`이면 `disk.run { writeDiagnostic(handle) }` → `written`, `failed` | `failed`이면 경고(`CA:238`과 같음) |
| `CT:248` | `recordSupportListShape` | 없음 | 그대로. `follower/list`의 `view`로 만듦(서포트 목록 모양 진단은 Kotlin, C2.11) |
| `CT:249` | `friendTarget(target, body)` | 없음 | 그대로. 본문 대신 답의 사실을 씀(`CA:304-315`) |
| `CT:250`(`CA:260-302`) | `applyFriends`: 라우팅 검사, 명단 읽기, 갱신, 쓰기, 색인 | 라우팅 검사(`CA:261-290`)와 "명단 있음과 `hasFollowerInfo`" 검사(`CA:291`)는 Kotlin. 통과하면 `roster(handle, id, hasRoster = friendCount != null, allowNew = userId != null, now)` → `roster`(디스크 요청이면 `disk.run { load() }` 뒤 다시) | `changed`: `id in dirty`이면 먼저 `save(id)`(`CA:295`, 아래 저장 행 전체), 그다음 `disk.run { writeRoster(handle) }`(104이면 `IOException`처럼 던짐), 색인의 `friendCount`, `friendUpdatedAt`, `sideDirty`(`CA:297-300`). `tooLarge`, `outOfMemory`: 던지는 자리와 같이 셈(C2.9 "명단 쓰기 실패"와 같은 자리, 병합 전) |
| `CT:251-255` | 명단 판, 공개, 저장 예약 | 없음 | 그대로 |
| `CT:256-258`(`CA:321-365`) | `stored.apply`: 라우팅, 이전 상태, 병합, 색인 | 라우팅(`CA:327-338`)은 Kotlin. 그다음 `merge(handle, id, loadPrevious = !replacesAccount, inIndex = id in stored, current = isCurrent(id), now)` → `merged`(디스크 요청이면 `disk.run { load() }` 뒤 같은 인자로 다시). `inIndex`, `current`는 병합 전의 값 | `changed`: `dirty += id`, 요약 갱신(`summary`, `gameName`, `CA:345`의 `touch`). 서버와 현재 표시(`CA:347-361`)는 그대로. `unchanged`, `noState`: 지금 `Response(id, previous, next)`가 나오는 경우와 같이 이어 감. `malformed`, `outOfMemory`: 경고 하나 뒤 끝(`CA:340-341`과 같이 세지 않음, `trim` 전). `tooLarge`: `TooLarge`로 셈. `previousUnreadable`이면 경고 |
| `CA:362` | `trim()` | `changed`, `unchanged`, `noState`일 때만 `retain(남길 계정)`(서버와 현재 표시를 고친 뒤의 값). `malformed`, `outOfMemory`(Kotlin은 `CA:341`에서 `return null`)와 `tooLarge`(던지는 자리와 같이 셈)는 `trim()`에 닿지 않으므로 부르지 않음 | 그대로 이어 감 |
| `CT:259-263` | `runSession.collect`, 전투 결과 `CapturedBattle.parse` | `run(handle, server, now)` → `failure`, `delivered`, `battle` | `delivered`이면 `battleInbox.add(battle)`. 그다음 `failure`가 있으면 결정 2대로 던짐(`TooLarge`, `OutOfMemory`, `HandlerFailure`) |
| `CT:264` | `outside.collect(target, response)` | `outside(handle, server, servers, now, 후보 id)` → 효과 답. `servers`는 위 규칙(`periodAccounts` 또는 `outsideAccounts()`, 그리고 응답 계정) | 효과 실행기(아래). 최종 `periodIdUsed`(실패 뒤면 `stoppedAt` 답의 것)가 참이면 새 후보 |
| `CT:265-269` | 공개, 저장 예약 | 없음 | 그대로. 상태가 바뀌었는지는 `merged.result == "changed"` |

**수명주기**

| 자리 | 지금 하는 일 | 엔진 호출 | Kotlin이 결과로 하는 일 |
|---|---|---|---|
| `CT:206` | `runState()` | 없음(엔진이 `IndexView`로 계산, `engine.rs`의 `run_state`) | 지움 |
| `CT:216` | `runSession.setRunning(running, runState())` | `runSetRunning(running, view)`(디스크 요청이면 `disk.run { load() }` 뒤 다시, 두 번까지. 아래 주회 호출 모두 같음) | `failure`면 지금 던지던 자리에서 던짐(결정 3). `unreadable`만큼 경고 |
| `CT:217` | `outside.setRunning(running)` | `outsideSetRunning(running, now)` | 효과 실행. 실패는 경고 |
| `CT:229` | 수집을 끄면 `flush()` | 아래 저장 행 | 그대로 |
| `CT:274` | `outside.scriptStart(battle, server)` | `outsideScriptStart(battle, server, servers, now)`. `servers`는 바로 전의 `outsideAccounts()`로 | 효과 실행 |
| `CT:275` | `outside.serviceStop()` | `outsideServiceStop(now)` | 효과 실행 |
| `CT:277` | `battleInbox.clear()` | 없음 | 그대로 |
| `CT:278` | `outside.scriptStart(battle = true, server)` | `outsideScriptStart(true, server, servers, now)`. `servers`는 바로 전의 `outsideAccounts()`로 | 효과 실행 |
| `CT:279` | `runSession.start(...)` | `runStart(running, server, view)` | 결정 3 |
| `CT:282-283` | `scriptEnd`, `stopCollection` | `outsideScriptEnd()`, `runStopCollection(view)` | 경고 |
| `CT:286-287` | `scriptEnd`, `finish` | `outsideScriptEnd()`, `runFinish(view, hasTimes = false)` | `hadRun`, `failure` |
| `CT:291-299` | `scriptEnd`, `finish`, 기록 항목 | `outsideScriptEnd()`, `runFinish(view, true, entry.timesRan)` | `gains`(=`withRunCount`)를 기록 항목에. `failure`이면 지금처럼 던짐(`ScriptManager.kt:164-172`가 삼킴) |
| `CT:301` | `scriptEnd`, `discard` | `outsideScriptEnd()`, `runDiscard()` | 없음 |
| `CT:304-305` | 저장 예약 취소 | 없음 | 그대로 |
| `CT:306` | `outside.clear()` | `outsideClear()` | 효과 실행. 실패는 지금처럼 던짐(결정 7) |
| `CT:307`(`CA:427-436`) | `stored.clear()` | 폴더 지우기(`CA:428`의 `check`)가 성공한 뒤 `clearAccounts()` | 지우기가 실패하면 지금처럼 던지고, 색인과 엔진의 상주 상태는 그대로 둠(`CA:429-435`에 닿지 않음) |
| `CT:308-310` | 버린 응답 수, 공개, Chaldea 알림 | 없음 | 그대로 |
| `CT:314-317` | 이름 바꾸기, 공개, 저장 예약 | `CT:315`에서 `outsidePublish()` | `Publish` 실행. 나머지 그대로 |
| `CT:321` | 저장 예약 취소 | 없음 | 그대로 |
| `CT:322` | `outside.delete(userId)` | `outsideDelete(id)` | 효과 실행. 실패는 지금처럼 던짐(결정 7) |
| `CT:323`(`CA:413-425`) | `stored.delete(userId)` | 폴더 지우기(`CA:416`의 `check`)가 성공한 뒤 `dropAccount(id)`(`CA:418` 자리). `CA:424`의 `save()`는 아래 저장 행 | 지우기가 실패하면 지금처럼 던지고, 색인과 엔진의 상주 상태는 그대로 둠 |
| `CT:324-325` | 공개, Chaldea 알림 | 없음 | 그대로 |
| `CT:133` | `outside.deleteEntry(id)` | `outsideDeleteEntry(id)` | 효과 실행, 실패는 경고 |
| `CT:134` | `OutsideLogRepository.delete(id)` | 없음 | 그대로 |
| `CT:138` | `outside.clear()` | `outsideClear()` | 효과 실행, 실패는 경고 |
| `CT:139` | `OutsideLogRepository.clear()` | 없음 | 그대로 |

**저장과 읽기**

- `stored.save(userId)`(`CA:439-472`)는 여기서 부릅니다: `CT:345`(저장 예약과 `flush`의 `save`), `CA:130`(`load`의 다시 쓰기), `CA:295`(명단 쓰기 전), `CA:424`(`delete(id)`), `CA:500`(`migrate`), 게임 밖 답의 `save` 효과(지금 `CO:170` `persist`, `CO:182` `close`). 효과 실행기는 `stored.save(id)`(`CA:439`)를 부릅니다. `CaptureTracker.save`가 아닙니다.

| 자리 | 지금 하는 일 | 엔진 호출 | Kotlin이 결과로 하는 일 |
|---|---|---|---|
| `CA:442` | `dirty + sideDirty` 가운데 저장할 계정 | 없음 | 그대로 |
| `CA:445-449` | `dirty`이면 상주 상태를 `account-state.json`에(`disk.run`) | `disk.run { saveState(id) }` → `saved` | `written`: `written += id`. `notHeld`: `CA:446`의 `?: continue`와 같이 그 계정을 건너뜀(`dirty`로 남고, `account.json`, `summary.json`과 `CA:454-455`의 지우기도 건너뜀). 104: `IOException`처럼 던져 그 저장을 멈춤(C2.9 "쓰기 실패") |
| `CA:450-455` | `account.json`, `summary.json`, `dirty`와 `sideDirty`에서 빼기 | 없음 | 그대로 |
| `CA:458-469` | 현재 표시 파일 | 없음 | 그대로 |
| `CA:470` | `trim()` | `retain(남길 계정)`(저장 뒤의 `dirty`로 셈) | 그대로 |
| `CA:471` | `written` 돌려주기 | 없음 | `saved`가 `written`이었던 계정만 |
| `CT:344` | `pendingSaves.remove(userId)` | 없음 | 그대로 |
| `CT:346-349` | 위젯 갱신(`ApWidgetRefresh.onAccountSaved`), `notifyChaldeaSync(written)` | 없음 | 그대로(`written`이 비어 있지 않을 때 알림) |
| `CT:350` | 실패 경고 | 없음 | 그대로 |

- `trim()`을 부르는 세 자리(`CA:362` 응답, `CA:410` 되돌리기, `CA:470` 저장)는 모두 `retain(남길 계정)`이 됩니다. 저장 행이 `CA:470`을 덮으므로 `save()`를 부르는 모든 자리가 `retain`에 닿습니다.

| 자리 | 지금 하는 일 | 엔진 호출 | |
|---|---|---|---|
| `CA:159-166`(`stateOf`), `CA:82`, `CA:88` | 상주 상태나 파일 | 읽기는 `load`(디스크 요청 뒤)와 `prefetch`가 하고, 계산은 응답의 `merge`, 주회의 `run*`, 되돌리기의 `restore`가 함 | |
| `CT:193-200`(`snapshot`) | 상주 상태, 아니면 파일 읽기 | `id in stored` 검사는 잠금 안에서 그대로. 캡처 잠금 밖, 부르는 스레드에서 `readState(id, 아는 세대, disk = false)`. `none`이면 `disk.run { readState(id, 아는 세대, disk = true) }` | `same`이면 가진 사본, `resident`/`disk`이면 머리와 바이트로 `AccountState`를 만듦(세대로 사본을 둠), `unreadable`이면 경고와 `null` |
| `CT:202`(`loadState`) | `snapshot(userId)?.second` | 위와 같음 | |
| `CT:204`(`loadRoster`) | `stored.roster(userId)`: `friends.json`을 Kotlin이 읽음 | 없음 | 그대로. 엔진이 쓴 파일은 Kotlin이 쓰던 바이트와 같음(C2-2) |

**효과 실행기**(게임 밖 답마다, C2-4 2절)

- `save`: `unlessStateFile`이고 그 계정 폴더에 `account-state.json`이 있으면 건너뜀. 아니면 `stored.save(id)`(위 저장 행, 안에서 `saveState`와 `retain`).
- `write`, `delete`: `effect(k)`. 104이면 실패.
- `handOver`: `OutsideLogRepository.add(항목)`. `publish`: `openOutsideEntries` 갱신.
- 효과 `k`가 실패하면 `stoppedAt(k)` → `ok`가 거짓이면 경고 하나 더 하고 `outsidePublish()`의 `Publish` 실행(결정 7). 기간 id 후보는 `stoppedAt` 답의 `periodIdUsed`로 정합니다(결정 5).
- 답의 `failure`가 있으면 그 앞의 효과를 실행한 뒤 경고 하나.

## 8. 실패 표와 테스트

| 경우(C2.9와 결정) | 엔진이 하는 일 | 테스트 |
|---|---|---|
| 병합 중 예외(`malformed`) | 상태, 세대 그대로. 그 핸들의 `run`, `outside`는 101. 앞서 쓴 명단 파일은 남음 | `c2_9_a_malformed_merge_is_a_reply_and_the_earlier_roster_write_stays` |
| 명단 쓰기 실패 | `writeRoster` 104. 같은 핸들의 두 번째 `writeRoster`는 101. 상태는 반영되지 않음 | `c2_9_a_failed_roster_write_is_an_io_code_and_merges_nothing` |
| 병합 뒤 주회의 실패 | 상태는 반영된 채. `run` 답의 `failure`, `delivered`, `battle` | `decision_2_a_failed_run_step_is_reported_after_the_merge_and_the_battle_is_still_delivered` |
| 게임 밖 기록의 실패 | `failure`가 든 효과 답, 실패한 효과(104) 뒤 `stoppedAt`, `stoppedAt`의 `ok` 거짓. 엔진은 계속 씀 | `decision_7_outside_failures_are_replies_and_the_engine_goes_on`, `decision_5_…` |
| 상태 파일이 깨짐 | 없는 것으로(`noState`, `previousUnreadable`), 파일은 남김. `prefetch`의 `unreadable`, `readState`의 `unreadable` | `c2_9_a_broken_state_file_is_missing_with_a_warning_and_stays` |
| 쓰기 중간 실패 | `saveState` 104. 원래 파일 그대로, 상주 상태 그대로. 막힌 것을 치우면 다음 저장이 씀 | `c2_9_a_write_failure_in_the_middle_keeps_the_old_file_and_the_state` |
| 패닉(종류마다) | 이유를 남기고 그 뒤 `status`를 뺀 모든 호출 102 | `decision_10_a_panic_in_the_middle_of_any_call_makes_the_engine_unavailable` |
| 표시 뒤의 호출(결정 10) | 37종 모두 102. 파일, 상주 상태, `status` 답 그대로 | `decision_10_after_the_mark_every_call_but_status_is_unavailable_and_changes_nothing` |
| 답 만들기 실패(11) | `merge`, `restore`: 상태, 세대, 그 핸들의 단계 그대로. 같은 호출을 다시 부르면 됨 | `a_failed_merge_reply_changes_nothing_and_the_merge_can_be_retried`, `a_failed_restore_reply_changes_nothing_and_the_restore_can_be_retried` |
| 풀지 못한 `parse` 답 | 답 앞머리 `{"schema":N,"handle":H,`에서 핸들을 읽어 놓음 | `a_parse_reply_starts_with_its_handle_so_every_handle_can_be_released` |
| Kotlin에 닿지 못한 `parse` 답(JNI) | JNI가 그 핸들을 놓음 | `a_parse_reply_that_cannot_become_a_java_array_releases_its_handle`, `a_panic_while_a_parse_reply_is_delivered_releases_its_handle`, `a_parse_reply_that_reaches_java_keeps_its_handle` |
| 순서가 틀린 디스크 호출 | 청하지 않은 `load`, `loadFolder` 없는(또는 다른 이름의) `adoptFolder`, `ready` 없는 `writeDiagnostic`은 101. 앞선 다른 호출이 읽어 둔 것은 쓰지 않음 | `a_load_serves_only_the_next_call_and_only_its_account`, `only_the_disk_calls_touch_files_and_the_others_ask_for_them` |
| 실패한 병합 뒤의 같은 핸들 | 앞선 병합의 적용 결과가 남음 | `a_failed_merge_keeps_the_applied_step_of_its_handle` |
| 엔진을 만들다 패닉(JNI) | 100 | `a_panic_while_the_engine_is_made_is_code_100` |
| 목록 문자열 합이 262,144 단위를 넘음(JNI) | 101, 자리를 잡기 전 | `a_list_is_capped_by_its_total_units` |
| 계정 상한(결정 1) | `tooLarge`, 아무것도 바뀌지 않음 | `decision_1_…` 다섯(쓰지 않은 명단, 주회 중의 명단 갱신 포함) |
| 넘친 명단 파일(결정 4) | 없는 명단으로 | `decision_4_a_roster_file_over_the_cap_is_read_as_missing` |
| 기다리는 결과(결정 9) | 103 | `decision_9_waiting_parse_results_are_capped_by_count_and_bytes` |
| 안전하지 않은 id(결정 8) | 101, 파일을 건드리기 전 | `decision_8_an_unsafe_id_is_a_bad_argument_before_any_file_is_touched` |

- 패닉 테스트는 `KINDS`의 36종(`open`, `parse`, `release`, `diagnose`, `roster`, `writeRoster`, `merge`, `run`, `outside`, `effect`, `stoppedAt`, `outsideLoad`, `restore`, `outsideSetRunning`, `outsideScriptStart`, `outsideScriptEnd`, `outsideServiceStop`, `outsideDelete`, `outsideClear`, `outsideDeleteEntry`, `outsidePublish`, `runSetRunning`, `runStart`, `runStopCollection`, `runFinish`, `runDiscard`, `adoptFolder`, `prefetch`, `saveState`, `retain`, `dropAccount`, `clearAccounts`, `readState`, `load`, `loadFolder`, `writeDiagnostic`)마다, 상태를 바꾼 뒤(또는 바꾸는 중) 시험용 고리(`hook`)에서 패닉을 냅니다. `status`와 `outsideAccounts`는 읽기만 해서 넣지 않았습니다.
- 표시 뒤 확인은 그 36종에 `outsideAccounts`를 더한 37종입니다(`call_kind`가 준비 없이 고정된 인자로 부름). `status`만 답합니다.
- JNI에서 잡는 패닉(인자 읽기 중, 엔진 만들기 중)은 100입니다(`a_panic_in_any_fetch_is_code_100`, `a_panic_while_the_engine_is_made_is_code_100`).

## 9. 같음 확인

| 대상 | 테스트 | 결과 |
|---|---|---|
| 합성 단계 열(형식 5, 커밋됨) | `tests/c2_engine.rs` `the_engine_replays_every_synthetic_flow_like_kotlin` | 16열, 응답 줄 96, 병합 95단계(바뀜 84), 명단 줄 11(바뀜 3), 진단 4, 작업 줄 70, 주회 호출 76, 주회 응답 95, 전달 8, `finish` 4, 게임 밖 호출 184, 되돌리기 3, 넘기기 23, 효과 실행 246, `retain` 431, 상주 확인 488, 미리 읽기 7, 디스크 요청 뒤 `load` 7(병합 2, 되돌리기 3, 명단 2), 진단 쓰기 4, 상태 초기화 1, 주회 상태 초기화 2, 핸들 앞머리 96. 이 합계를 모두 고정합니다(`assert_eq`, 2차 검토에서 `retain`, 상주 확인, 미리 읽기, 초기화와 `load`, 진단 쓰기, 호출 종류별 수까지). 하니스가 열 사이에 기간 파일을 직접 쓴 자리 1곳(`appRestartWithANewerSummarySkipsTheBaseline` #5 `load`)은 `c2_steps`처럼 기록된 파일로 맞추고, 그 자리도 고정합니다. 다름 0 |
| 녹화 단계 열(로컬, 커밋 안 함) | 같은 파일, `FGA_C2_STEPS_DIR` | 형식 5로 다시 내보냄. 7열(KR, JP), 응답 줄 99, 병합 96단계(바뀜 91), 명단 줄 23(바뀜 5), 진단 23, 작업 줄 35, 주회 응답 96, 전달 8, `finish` 7, 게임 밖 호출 124, 넘기기 7, 효과 실행 262, `retain` 344, 상주 확인 372, 디스크 요청 뒤 `load` 4(모두 명단), 진단 쓰기 23, 핸들 앞머리 99. 다름 0 |
| 게임 밖 세션 corpus | `tests/c2_outside.rs` `every_session_replays_like_kotlin` | 38열(새 1), 호출 387, 넘기기 50, 경고 2. 다름 0. 호출마다 `Undo::Pushed`가 하나 이하인지 봅니다 |
| 나머지 C2 corpus | `c2_merge`, `c2_friends`, `c2_battles`, `c2_old_files`, `c2_calc`, `c2_cap`, `c2_steps` | 바꾸지 않음, 모두 통과 |
| PC 속도 측정의 값 | `tests/c2_speed.rs` `rust_engine_times_on_the_pc` | 같은 흐름 뒤 `account-state.json`(4,960,548 바이트)과 `friends.json`(9,006,036 바이트)이 Kotlin과 같음 |

- 재생은 지도(7절)대로 인자를 만듭니다(1차 검토, PR #973). 기록된 값을 넘기지 않고, 엔진 답과 기록된 Kotlin 색인에서 만든 뒤 기록된 값과 같은지 봅니다.
  - 단계 열 형식 5: Kotlin 내보내기(`CaptureC2StepsExportTest`)가 호출마다 그때의 Kotlin 색인을 적습니다(`CaptureReplayHarness.kt`의 `indexRecord`: `ids`(색인 순서), `current`, `currentServers`, `servers`(서버 표시), `times`(요약의 `lastUpdateTime`), `dirty`, `resident`). 응답 줄은 병합 전(`indexBefore`)과 병합 뒤(`indexAfter`), 게임 밖 호출은 호출 전(`indexBefore`)과 뒤(`index`), 작업 줄의 주회 호출은 `index`입니다. 형식 4의 값은 그대로이고 이 키만 더했습니다(16열 모두 확인).
  - `servers`: `outsideAccounts()`(스크립트 시작) 또는 병합 답의 `periodAccounts`(+응답 계정, `collect`)에 기록된 서버 표시. `collect`마다 `periodAccounts`가 그때의 `outsideAccounts()`와 같은지 봅니다.
  - `loadPrevious`는 `parse` 답의 `replacesAccount`, `inIndex`와 `current`는 병합 전 색인, `run`과 `outside`의 서버는 대상 주소에서, 주회 호출의 `IndexView`는 그때의 색인, 되돌리기의 요약 시각과 `current`는 `load` 전 색인, `outsideLoad`의 id는 색인 순서입니다.
  - 기간 id는 후보 하나(`period-n`)를 들고, 최종 `periodIdUsed`(실패 뒤면 `stoppedAt` 답의 것)가 참일 때만 다음으로 넘깁니다(결정 5). 후보가 기록된 id와 같은지 호출마다 봅니다.
  - `retain`: 병합 전, 병합 뒤(`malformed` 등 실패는 빼고), 게임 밖 호출마다, 주회 호출마다 그때 색인의 남길 계정(`isCurrent || dirty`)으로 부르고, 엔진의 상주 계정이 Kotlin `resident`와 같은지 봅니다(상주 확인). 형식 4 때의 "`previous`가 없으면 상주 상태를 버림" 맞춤은 지웠습니다.
  - 그래서 재생이 보는 것은 그 시점마다의 남길 계정과 상주 같음이지, `retain`을 부르는 자리가 아닙니다(2차 검토, Opus N1). 지도의 자리는 `trim()`의 셋(`CA:362`, `CA:410`, `CA:470`)이고 재생은 더 많은 자리에서 부릅니다. 단계 열에 Kotlin의 저장이 없어, 저장 때의 `trim()`(`CA:470`)을 그 자리에서 부를 수 없기 때문입니다. 지도의 자리만 부르면 저장 뒤 Kotlin이 버린 상태를 엔진이 계속 들어 상주 확인이 맞지 않습니다. 세 자리를 직접 고정하는 일은 C2-5b의 어댑터 테스트로 넘깁니다(13절).
  - 병합, 되돌리기, 주회 호출, 명단은 7절 순서대로 부릅니다. 디스크 요청이면 `load()` 뒤 같은 인자로 다시 부르고, 부른 호출별 `load` 수를 셉니다.
  - 앱 시작은 `load` 뒤 `currentId`와 서버별 현재 계정을 `prefetch`합니다(`CT:170-179`).
  - `diagnose`가 `ready`이면 `writeDiagnostic`을 부르고, 그 답이 엔진이 진단 파일을 쓴 것과 맞는지(`written`, `nothing`) 봅니다.
  - 새 합성 열 `anUnsavedAccountStaysResidentAfterAnotherLogin`: 수집을 켜지 않은 채 A 로그인, A 변경, 1초 뒤 B 로그인. B의 병합 뒤 A는 현재 계정이 아니지만 저장 전(`dirty`)이라 남아야 합니다. 남길 계정의 `dirty` 몫을 지키는 열이고, Kotlin 골든(`app/src/test/resources/capture-c2/`)도 하나 더했습니다. 다른 15열의 골든과 단계 열 값은 그대로입니다. 같은 단계 열을 읽는 C2-4의 `c2_steps`도 새 열만큼 고정 합계를 올렸습니다(16열, 응답 줄 96, 병합 95단계, 작업 줄 70, 주회 호출 76, 주회 응답 95, 게임 밖 호출 184, 다름 0). 2차 검토에서 `0`보다 큰지만 보던 바뀜 84, 명단 바뀜 3, 진단 4와 초기화 1도 `assert_eq`로 고정했습니다.
- 새 게임 밖 corpus 경우 `raw-invalid-bytes-and-an-escaped-replacement-character-read-alike`(C2-4 넘겨받은 일): Kotlin 생성기가 기간 파일에 원시 잘못된 바이트(`ED A0 80`, `C0 80`, 잘린 `E2 82`)와 이스케이프된 `\uFFFD`를 나란히 쓰고(`writePeriodBytes`), 다른 계정에 `"p\uFFFD"` id를 씁니다. Kotlin은 원시 `ED A0 80`과 이스케이프 `\uFFFD`를 같은 출처로 합치고(qp 1+2), 두 기간 id가 같아 `deleteEntry`가 차례로 하나씩 지웁니다. Rust가 호출마다 같습니다. 이 경우를 위해 Rust 재생의 파일 텍스트 비교가 Kotlin `readText`처럼 잘못된 바이트를 바꾸게 했습니다(`java_text`, `a_file_text_decodes_invalid_bytes_like_java`). 기존 37열의 파일은 다시 만들어도 바이트가 같았습니다. 고정 합계(열 37 → 38, 호출 373 → 387, 넘기기 49 → 50)는 새 경우만큼 올렸습니다.

## 10. 속도

[capture-c2-speed.md](capture-c2-speed.md) "PC (C2-5a)". Kotlin 열은 `KotlinCaptureParser`로 해석하고 지금 앱은 `RustCaptureParser`를 씁니다. 그래서 해석 줄은 앱이 돌리지 않는 해석기와 비교한 것이고, 기준 5(태블릿)는 지금 앱의 길과 비교합니다. Opus의 다시 잼과 `friends.json` 풀기 단계(Rust 약 71 ms, kotlinx 약 37 ms)도 그 절에 있습니다. 요약: `follower/list`, `home/top`, `item/use`, 주회 중 `battle/result`, 저장, 스크립트 시작과 끝은 Rust가 빠릅니다(1.25배~약 3×10³배). `login/top`(0.71, 0.96배)과 `friend/top`(0.89, 0.91배)은 Rust가 느리고, 두 줄 모두 시간을 쓰는 단계는 해석입니다.

## 11. 가드 확인

보호하는 줄을 바꿔 보고, 테스트가 실패하는 것을 확인한 뒤 되돌렸습니다. 처음 24건, 1차 검토의 19건(두 번째 표), 2차 검토의 22건(세 번째 표) 모두 실패했습니다.

| 바꾼 것 | 실패한 테스트 |
|---|---|
| `engine.rs` `merge`의 합에서 열린 기간(`held_bytes`)을 뺌 | `decision_1_the_open_period_counts_against_the_account_cap_and_nothing_changes` |
| `merge`의 합에서 run 끝 상태(`end_bytes`)를 뺌 | `decision_1_the_run_battles_and_end_state_count_only_for_their_own_account` |
| `merge`의 `elsewhere`에서 run 전투(`battle_bytes`)를 뺌 | 같은 테스트 |
| `roster`의 합에서 열린 기간을 뺌 | `decision_1_the_roster_counts_the_open_period_but_not_itself` |
| `run.rs` `respond`가 실패한 단계에서 전달하지 않게 함 | `decision_2_…` |
| `run.rs` `start`가 실패하면 세션을 버리게 함 | `decision_3_…` |
| `roster`가 상한 없는 `read_friends_file`을 씀 | `decision_4_…` |
| `outside.rs` `stopped_at`의 `period_id_used = false`를 지움 | `decision_5_…` |
| `outside`가 빈 `Servers`를 넘김 | `decision_6_…` |
| `stopped_at` 답이 늘 `ok`를 참으로 | `decision_7_…` |
| `merge`의 `checked_id`를 지움 | `decision_8_…`(1차는 다른 검사가 같이 막아 통과해서, `loadPrevious`와 `inIndex`를 거짓으로 한 호출로 고침) |
| `parse`의 기다리는 바이트 검사를 지움 | `decision_9_…` |
| `parse`의 핸들 수 검사를 지움 | `decision_9_…` |
| `Mark`의 `Drop`이 이유를 남기지 않음 | `decision_10_…` |
| `merge`가 실패한 결과에도 단계를 남김 | `c2_9_a_malformed_merge_is_a_reply_and_the_earlier_roster_write_stays` |
| `write_roster`가 쓰기 실패를 무시 | `c2_9_a_failed_roster_write_is_an_io_code_and_merges_nothing` |
| `state_of`가 읽지 못한 파일을 `previousUnreadable` 없이 | `c2_9_a_broken_state_file_is_missing_with_a_warning_and_stays` |
| `save_state`가 쓰기 실패를 무시 | `c2_9_a_write_failure_in_the_middle_keeps_the_old_file_and_the_state` |
| `read_state`의 `same` 비교를 늘 거짓으로 | `a_read_gives_the_state_parts_and_same_for_a_known_generation` |
| `save_state`가 `table` 잠금을 쥔 채 파일을 씀 | `the_rust_locks_are_never_nested_held_across_a_call_or_held_during_file_work` |
| `write.rs` `Units::units()`를 거짓으로(짝 없는 서로게이트가 `?`로 나감) | `an_entry_id_with_a_lone_surrogate_goes_out_as_a_unit_escape` |
| `wtf8.rs` `from_utf16_metered`가 단위당 1바이트만 셈 | `a_metered_conversion_charges_three_bytes_a_unit_and_gives_the_same_bytes` |
| `outside.rs` `set`이 `Undo::Pushed`를 두 번 넣음 | `c2_outside` `every_session_replays_like_kotlin`(한 호출에 하나 이하) |
| `text.rs` 서로게이트를 적은 3바이트를 `REPL` 1바이트 소비로(Rust 표준과 같게) | `c2_outside` `every_session_replays_like_kotlin`(새 경우만 12곳 다름) |

1차 검토(PR #973)

| 바꾼 것 | 실패한 테스트 |
|---|---|
| `merge`의 `elsewhere`에서 명단(`roster_bytes`)을 0으로 | `decision_1_a_roster_not_written_yet_counts_in_the_merge` |
| `roster`의 합에서 run 전투(`battle_bytes`)를 뺌 | `decision_1_the_run_battles_and_end_state_count_in_a_roster_update_during_a_run` |
| `roster`의 합에서 run 끝 상태(`end_bytes`)를 뺌 | 같은 테스트 |
| `reply::parsed`에서 `handle`을 `userId` 뒤로 | `a_parse_reply_starts_with_its_handle_so_every_handle_can_be_released` |
| 같은 바꿈 | 엔진 재생 `the_engine_replays_every_synthetic_flow_like_kotlin`(핸들 앞머리) |
| `merge`가 답을 만들기 전에 상태를 넣음(옛 순서) | `a_failed_merge_reply_changes_nothing_and_the_merge_can_be_retried` |
| `restore`가 답을 만들기 전에 상태를 넣음(옛 순서) | `a_failed_restore_reply_changes_nothing_and_the_restore_can_be_retried` |
| `retain`이 `mark`를 보지 않음 | `decision_10_after_the_mark_every_call_but_status_is_unavailable_and_changes_nothing` |
| `reply::accounts`(`outsideAccounts` 답)가 빈 목록 | `a_script_start_takes_servers_from_the_open_periods_read_right_before_it` |
| `units_text`가 따옴표를 이스케이프하지 않음 | `unit_text_escapes_quotes_backslashes_controls_and_lone_surrogates` |
| `Units::units()`를 거짓으로 | `the_reply_string_fixture_is_what_the_reply_encoder_writes` |
| 재생의 스크립트 시작 `servers`를 열린 기간 없이 | 엔진 재생(`krAndJpAccountsActiveTogetherAcrossTheGameDay`의 KR 스크립트 시작이 JP 기간을 닫음) |
| 재생이 `retain`을 부르지 않음 | 엔진 재생(상주 확인) |
| 재생의 남길 계정에서 `dirty`를 뺌 | 엔진 재생(`anUnsavedAccountStaysResidentAfterAnotherLogin`, 이 열을 더하기 전에는 통과해서 열을 더함) |
| `diagnose`가 쓴 뒤에도 `failed`로 답함 | `the_restored_battle_written_diagnostic_hand_over_and_dropped_replies_decode`(JNI) |
| 같은 바꿈 | 엔진 재생(`diagnose` 답 확인) |
| `with_engine`이 엔진을 패닉 잡기 밖에서 만듦 | `a_panic_while_the_engine_is_made_is_code_100` |
| `list_budget_take`가 남은 합을 보지 않음 | `a_list_is_capped_by_its_total_units` |
| 고정 파일 `reply-strings-units.json`의 단위 하나를 바꿈(Kotlin 테스트에는 운영 줄이 없어 고정 파일로 확인) | Kotlin `CaptureEngineReplyTest` |

2차 검토

| 바꾼 것 | 실패한 테스트 |
|---|---|
| `deliver_parse`가 닿지 못한 답의 핸들을 놓지 않음 | `a_parse_reply_that_cannot_become_a_java_array_releases_its_handle`, `a_panic_while_a_parse_reply_is_delivered_releases_its_handle` |
| `deliver_parse`가 닿은 답의 핸들도 놓음 | `a_parse_reply_that_reaches_java_keeps_its_handle` |
| `deliver_on`이 패닉 뒤의 답을 닿은 것으로 | `a_panic_while_a_parse_reply_is_delivered_releases_its_handle` |
| `state_of`가 청하지 않고 파일을 그 자리에서 읽음(옛 길) | `only_the_disk_calls_touch_files_and_the_others_ask_for_them` |
| 같은 바꿈 | `a_restore_asks_for_a_state_that_is_not_resident` |
| 같은 바꿈 | 엔진 재생(`load` 수) |
| `roster`가 `friends.json`을 그 자리에서 읽음 | `only_the_disk_calls_touch_files_and_the_others_ask_for_them` |
| `diagnose`가 진단 파일을 그 자리에서 씀 | 같은 테스트 |
| 같은 바꿈 | 엔진 재생(진단 쓰기 수) |
| `adoptFolder`가 폴더를 그 자리에서 읽음 | `only_the_disk_calls_touch_files_and_the_others_ask_for_them` |
| `adoptFolder`가 읽어 둔 것이 없으면 폴더를 읽음 | 같은 테스트(101) |
| `writeDiagnostic`이 `ready` 없이 빈 바이트를 씀 | 같은 테스트(101) |
| `with_session`이 다른 종류의 호출 앞에서 읽어 둔 것을 버리지 않음 | `a_load_serves_only_the_next_call_and_only_its_account` |
| `with_session`이 끝난 호출 뒤 읽어 둔 것을 버리지 않음 | 같은 테스트(`held_loads`) |
| 찾은 읽어 둔 것을 그 자리에서 다 버림(두 번 청하는 주회 호출이 끝나지 않음) | `a_run_call_whose_own_account_is_unreadable_loads_twice_like_kotlin` |
| `load`가 현재 계정을 상주로 두지 않음 | 같은 테스트 |
| JNI `load_entry_with`가 `load` 대신 `status`를 부름 | `a_merge_that_needs_a_saved_state_asks_and_the_load_entry_reads_it` |
| 실패한 `merge`가 먼저 `applied`를 지움(옛 순서) | `a_failed_merge_keeps_the_applied_step_of_its_handle` |
| 재생의 병합 뒤 `retain`을 지움(Opus의 실험, 전에는 `retain` 431 → 336, 상주 확인 488 → 393, 다름 0으로 통과) | 엔진 재생(`retain` 336 ≠ 431) |
| 재생의 주회 호출 뒤 상주 확인을 지움 | 엔진 재생(상주 확인 수) |
| 재생의 앱 시작 `prefetch`를 지움 | 엔진 재생(미리 읽기 수) |
| `c2_steps`의 진단 수를 하나 덜 셈 | `c2_steps` `every_synthetic_flow_replays_its_state_chain_like_kotlin` |

- JNI 테스트(`capture_engine_jni/tests.rs`)는 내보내기마다 인자 오류(101, 호출 전), 인자 읽기 중 패닉(100), 인자 할당 실패(11), 올바르지 않은 UTF-16, 숫자와 짝 목록, 답의 `schema`, 모든 답 모양의 왕복(흐름 하나로 38개 내보내기의 `*_entry_with`를 모두 부름), 103과 104를 봅니다. 1차 검토에서 둘째 흐름(`the_restored_battle_written_diagnostic_hand_over_and_dropped_replies_decode`)을 더해 `restored`와 `notApplied`, 전달된 `battle`, `diagnostic: written`, `save` 효과, `handOver` 항목, `saved: notHeld`, `folder: unreadable`도 풉니다. 엔진 만들기 중 패닉(100)과 목록 합 한도도 봅니다. 2차 검토에서 `parse` 답 넘기기 실패 셋과 디스크 요청 왕복(`needsDisk` → `load` → `merge`)을 더했습니다. Kotlin 테스트 `CaptureEngineReplyTest`는 Rust가 쓴 고정 파일의 답 바이트를 kotlinx로 풀어 봅니다.

## 12. 알고 있는 차이

설계 0027 C2.8 "C2-5 결정에서 생긴 차이"에 적었습니다: 계정 상한의 합(결정 1), 넘친 명단 파일(결정 4), 기다리는 해석 결과(결정 9), 실패한 run 단계의 전달(결정 2), 패닉 뒤 사용 불가(결정 10), 올바르지 않은 UTF-16(결정 8).

- 스레드(2차 검토): 디스크 스레드에 남은 작은 일 셋(`readState(disk = true)`의 답 복사, `prefetch`의 맵 조회와 넣기와 상주여도 넘어가는 것, `loadFolder`의 id 검사)은 7절 "디스크 스레드"에 적었습니다. 모두 연결 스레드의 응답 처리 밖입니다.
- 결정 10의 결과(1차 검토): 표시 뒤에는 `saveState`와 `readState`도 102라, 엔진이 든 저장 전 변경은 파일에 쓰이지 않습니다. 잃는 것은 마지막 저장 뒤의 변경까지입니다. 이유는 호출 종류뿐이고 패닉 메시지는 `capture_engine_jni.rs:60`에서 버립니다. C2-5b는 라이브러리가 없을 때와 같은 표시에 그 호출 종류를 넣어 보입니다.

## 13. C2-5b가 할 일

- `RustCaptureEngine`(JNI 클래스)과 어댑터: 7절의 지도대로 바꿉니다. 답 풀기는 kotlinx(`schema` 확인, 첫 바이트 `{`).
- 코드의 처리(3절의 제안 열)를 정합니다. 특히 102(사용 불가): 라이브러리가 없을 때와 같은 이유 표시(`engineUnavailable`)와 기록 멈춤을 제안합니다. 패닉 그 자체는 100이나 그 호출의 101로 한 번 `HandlerFailure`입니다.
- `parse`는 캡처 잠금 밖에서 부르고, 답 앞머리에서 핸들을 먼저 읽은 뒤(3절) 그 뒤 모든 단계를 `finally { release(handle) }`로 감쌉니다. C1의 `callLock`(`RustCaptureParser.kt:70`)을 둘지 정합니다(엔진은 `parse`를 동시에 받아도 됩니다, 5절).
- 효과 실행기와 기간 id 후보(7절, 결정 5), 호출마다의 `Servers` 맵(7절 "모든 호출에 같은 규칙", 결정 6), `IndexView`, 남길 계정과 `trim()` 세 자리의 `retain`, 디스크 스레드 표(7절): 파일 일만 `disk.run`, 계산은 부르는 스레드, `needsDisk` 답이면 `disk.run { load() }` 뒤 같은 호출을 같은 인자로 다시(주회 호출은 두 번까지, 그보다 많으면 실패로).
- 어댑터 테스트가 `trim()`의 세 자리(`CA:362` 응답, `CA:410` 되돌리기, `CA:470` 저장)에서 `retain`을 부르는지 직접 고정합니다. 엔진 재생은 단계 열에 저장이 없어 더 많은 자리에서 부르고 남길 계정과 상주 같음만 봅니다(9절).
- `open(root)`는 `CA:107`이 `directory`를 정할 때마다(`initSummaries`, `init`) 부릅니다. 폴더 지우기(`CA:416`, `CA:428`)가 성공한 뒤에만 `dropAccount`, `clearAccounts`를 부릅니다.
- `snapshot`, `loadState`: `readState`의 머리와 바이트로 `AccountState`를 만들고 세대로 사본을 둡니다. 캡처 잠금 밖에서, 부르는 스레드로 `disk = false`, `none`이면 `disk.run`에서 `disk = true`로 부릅니다.
- `init`의 요약 없는 폴더(`disk.run { loadFolder }` → `adoptFolder`)와 옛 단일 파일 이전(`CA:484-502`) 지우기, 라이브러리 없음 처리(C2.9 마지막 행).
- C2-5a에서 남긴 속도 후보: `login/top`, `friend/top`의 해석(C1s, C2-5s), `follower/list`의 명단 파일 읽기(C2-5s). JNI와 답 풀기 시간은 C2-5c 기기 프로브의 단계별 값으로 잽니다.

## 14. 1차 검토 반영 (PR #973)

두 검증자(Opus, Sonnet)가 돌려보낸 것과 고친 것입니다.

| 항목 | 고친 것 | 자리 |
|---|---|---|
| 1.1 `save()` 끝의 `trim()` | `trim()` 세 자리(`CA:362`, `CA:410`, `CA:470`)를 `retain` 행으로, `save()`를 부르는 여섯 자리를 저장 행에 | 7절 |
| 1.2 스크립트 시작의 `servers` | 모든 호출의 규칙(바로 전 `outsideAccounts()` + `serverOf`, `null` 뺌, `collect`는 응답 계정 더함). 재생이 지도대로 인자를 만듦. Opus 경우를 엔진 테스트로 | 7절, 9절, `a_script_start_takes_servers_from_the_open_periods_read_right_before_it` |
| 1.3 결정 1의 두 몫 | 병합의 명단 몫은 남기고 `writeRoster`를 건너뛴 길을 테스트로 고정. 명단 갱신의 run 몫은 주회 중 `follower/list` 테스트 | 6절, 설계 C2.12의 1 |
| 2 지도 나머지 | `open` 자리, 지우기 순서, 저장 행(`notHeld`, `written`, 위젯과 Chaldea, 효과의 `stored.save`), `outsideLoad` id 순서, `CT:134`, `CT:139`, `CT:277`, `disk.run` 목록 | 7절 |
| 3 핸들 되찾기 | `parse` 답 앞머리 `{"schema":N,"handle":H,` 약속과 `reply::parse_handle` | 3절 |
| 3 실패한 호출은 바꾸지 않음 | `merge`, `restore`가 세대를 먼저 잡고 답을 만든 뒤 상태를 넣음 | 6절 |
| 3 `engine()` | `with_engine`이 패닉 잡기 안에서 엔진을 만듦 | 1절, 8절 |
| 3 `fetch_list` | 목록 하나의 문자열 합 262,144 단위(`MAX_LIST_UNITS`) | 2절 |
| 4 재생 합계 | 바뀜, 명단 바뀜, 진단, 되돌리기, 효과, 덮어쓰기, 핸들 앞머리를 모두 `assert_eq`. 되돌리기의 요약 시각이 없으면 건너뛰지 않고 다름으로 셈 | 9절 |
| 4 `units_text`의 따옴표 | 정확한 바이트 테스트 | 4절 |
| 4 `CaptureEngineReplyTest` | Rust가 쓰고 비교하는 고정 파일을 읽음(7가지 경우) | 4절 |
| 4 JNI 왕복 | 둘째 흐름으로 `restored`, `battle`, `diagnostic: written` 등 | 11절 |
| 4 결정 10 | 표시 뒤 34종 모두 102와 파일, 상주 상태 그대로 | 8절 |
| 5 설계와 속도 기록 | C2.8의 결정 10 결과, C2.12의 6, 10, 11(문자열 결정), 속도 기록의 해석기 설명과 Opus 다시 잼 | 설계 0027, [capture-c2-speed.md](capture-c2-speed.md) |
| 5 글귀 | `unsafe` 블록 넷(모두 `fetch_units_admitted`), 6절의 명단 몫, 옮겨진 `file:line` | 1절, 6절 |

## 15. 2차 검토 반영 (PR #973)

Opus가 두 가지로 돌려보냈고(Sonnet은 1차를 통과), planner가 스레드 자리를 정했습니다.

| 항목 | 고친 것 | 자리 |
|---|---|---|
| 1.1 Kotlin에 닿지 못한 `parse` 답의 핸들(Opus B1) | `deliver_on`이 배열이 Java에 닿았는지 알리고, `parse` 내보내기는 닿지 못하면 앞머리의 핸들을 놓음(`deliver_parse`). 배열 실패와 넘기는 중 패닉을 가짜 `JavaOut`으로 고정 | 1절, 3절, 8절 |
| 1.2 재생 합계(Opus B2, Sonnet N1) | `retain`, 상주 확인, 미리 읽기, 초기화, 주회 초기화와 새 `load`, 진단 쓰기, 호출 종류별 수까지 모두 `assert_eq`. Opus의 실험(병합 뒤 `retain` 지우기)이 이제 실패. `c2_steps`의 남은 합계도 고정 | 9절, 11절 |
| 2 스레드 자리(planner 결정) | 파일 일만 `disk.run`, 계산은 부르는 스레드. 계산하는 호출은 파일을 읽지 않고 디스크 요청(`needsDisk`)을 내며, `load()`가 청한 파일 하나를 읽어 둠. `diagnose` → `writeDiagnostic`, `loadFolder` → `adoptFolder`로 나눔. `readState`는 `disk = false`를 먼저. 재생과 PC 속도 장치(`c2_speed.rs`)가 이 순서로 부름 | 2절, 6절, 7절 |
| 3 `retain`을 부르는 자리(Opus N1) | 재생은 자리가 아니라 시점마다의 남길 계정과 상주 같음을 본다는 것과 그 까닭(단계 열에 저장 없음)을 적고, 세 자리 고정을 C2-5b로 | 9절, 13절 |
| 3 설계 C2.12의 6(Opus N2) | `collect`는 맵에 없는 계정을 닫지 않음(`CO:115`), 스크립트 시작은 그 서버의 것으로 봄(`CO:177`) | 설계 0027, 7절 |
| 3 `CA:362` 행(Sonnet N2) | `changed`, `unchanged`, `noState`일 때만 `retain`, `tooLarge`, `malformed`, `outOfMemory`는 부르지 않음 | 7절 |
| 3 실패한 병합의 `applied`(Sonnet N4) | 지우지 않음(실패는 아무것도 바꾸지 않음) | 6절, `a_failed_merge_keeps_the_applied_step_of_its_handle` |

- 속도: 2차 검토에서 Opus 검증자가 PC에서 다시 쟀습니다. 나누기 전후 엔진의 차이는 -1.03~+2.84 ms로 흔들림 안이었습니다. 두 번 잰 값(ms, Kotlin / Rust): `login/top` 25.7, 35.2 / 37.1, 37.0, `friend/top` 160.0, 152.1 / 172.2, 167.7, `follower/list` 96.2, 93.0 / 77.7, 75.4, `battle/result` 82.7, 84.1 / 4.6, 4.5. 디스크 요청은 Kotlin이 디스크 스레드로 넘어가던 때에만 나므로 연결 스레드가 기다리는 횟수도 같습니다(두 예외는 7절). 앱 경로의 PC 값은 "캡처 C2-5b" 8절, 기준 5는 C2-5c의 태블릿 측정이 봅니다.

# 캡처 C2-5b: Kotlin 어댑터 (설계 0027)

- 날짜 2026-12-10, #952, 브랜치 `feat/c2-5b-adapter`(`rust` `e8f881832` 위). 지시: `c2-5b` 프롬프트의 planner 결정 1~10.
- 줄 번호는 이 브랜치의 `app/src/main/java/io/github/fate_grand_automata/capture/`입니다. `CT`는 `CaptureTracker.kt`, `CA`는 `CaptureAccounts.kt`, `CE`는 `CaptureEngine.kt`, `RCE`는 `RustCaptureEngine.kt`입니다. C2-5a 7절의 지도는 `rust` `9e324fd86`의 줄이고, 아래 표는 그 행마다 이 브랜치에서 구현한 줄입니다.

## 1. 이음매와 핵심 고르기

- `CaptureCore`(`CT:44`)는 둘입니다: `Kotlin`(지금까지의 계산)과 `Engine(engine)`. `CaptureTracker.core`(`CT:158`)의 기본값은 엔진이고, 바꾸면 `CaptureAccounts.engine`과 대시보드 사본이 함께 바뀝니다.
- 운영 길은 엔진 하나입니다(결정 1). Kotlin 핵심은 C2-6까지 이 이음매 뒤에 남고, 테스트가 `KotlinParserFixture`(`install`, `use`, `withParser`)로 넣습니다. 기존 테스트는 준비만 바꾸었고 단언은 그대로입니다(`RustCaptureParserTest`의 세 테스트, 기기 QA `CaptureStateProbeCase`도 Kotlin 핵심을 넣음).
- 라우팅, 색인, `dirty`/`sideDirty`, `summary.json`, `account.json`, 현재 표시 파일, 저장 예약, 버린 응답 수, 공개는 두 핵심이 같은 Kotlin 코드를 씁니다. `CaptureAccounts`는 공통 부분을 `route`(`CA:410`)와 `applyFriends`(`CA:300`)의 inline 함수로 나누고, 엔진 길은 그 안에서 `merge`, `roster`를 부릅니다. 응답의 사실은 `ResponseFacts`(Kotlin은 본문에서 늦게 읽는 `BodyFacts`, 엔진은 `EngineParsed`)로 같습니다.
- JNI: `RustCaptureEngine`(`RCE`, `external fun` 38개, 모두 `ByteArray?`)과 그것을 감싼 `CaptureEngineNative`. 어댑터 `CaptureEngine`(`CE:96`)이 코드, 풀기, `needsDisk`, 디스크 자리를 맡습니다.
- 테스트용 손잡이(모두 `internal`): `CaptureTracker.scheduler`, `diskRunner`, `warned`, `initAt`, `restartForTest`, `OutsideLogRepository.resetForTest`.

## 2. planner 결정과 구현

| 결정 | 구현 |
|---|---|
| 1 운영 길 하나, Kotlin은 이음매 뒤 | 위 1절. `CT:158`, `CT:169`(`engine()`), 엔진 길은 `handleEngineResponse`(`CT:427`), 수명주기는 각 함수의 `engine == null` 갈래 |
| 2 엔진 없음·멈춤 | `CaptureEngineUnavailable.Stopped(call)`(`RustCaptureParser.kt:36`). 102를 받으면 `status()`의 `unavailable`(호출 종류)을 이유로 둠(`CE:153-162`). 그 뒤 `available()`이 거짓이라 응답은 해석하지 않고(`CE:200-203`), 세지 않고(`guardedCapture`가 `CaptureEngineStopped`를 넘김, `CT:715`), 수명주기는 `engine.available()` 검사와 `lifecycle`/`quietly`로 건너뜀. 스크립트에 예외가 가지 않음. 이유 문구는 `ui/CaptureEngineReason.kt`(EN, KO, JA `capture_engine_stopped`, `capture_engine_stopped_unknown`, `capture_state_engine_unavailable`). 수집 화면(`GainsTrackerScreen.kt:936`), 대시보드(`AccountDashboardScreen.kt:95`), Chaldea 내보내기(`ChaldeaExportAction.kt:88`), Chaldea 자동 반영 상태 줄(`ChaldeaSyncSection.kt:60`)이 같은 이유를 보임. 카드와 위젯은 `summary.json`이라 그대로. 사용 설명서 `wiki/scripts/Log-Collection-Setup-KR.md` 67줄 |
| 3 해석은 하나씩, C1 잠금 | `parse`가 `callLock` 안에서 하나씩(`CE:202`). `RustCaptureParser`와 C1 내보내기는 그대로(C2-6에서 지움) |
| 4 코드 표 | 3절 |
| 5 `needsDisk` | `computed(bound)`(`CE:184-194`): `disk.run { load() }` 뒤 같은 인자로 다시. 상한은 `merge`, `restore`, `roster` 1, 주회 호출 2. 넘거나 `load`가 코드이면 실패 |
| 6 스레드 | `disk.run` 안: `load`, `writeRoster`, `writeDiagnostic`, `saveState`, `prefetch`, `loadFolder`, `readState(disk = true)`뿐(`CE:182` `onDisk`, `CE:339`, `CE:377`). 나머지는 부르는 스레드. 전환 횟수 비교는 6절 |
| 7 인자 | `servers`: `serversOf(outsideAccounts())`(`CT:540-543`, `CT:466`), 응답의 `outside`는 병합 답의 `periodAccounts` + 응답 계정(`CT:450`). `IndexView`(`CA:96`). 남길 계정 `keep()`(`CA:102`) = 현재 계정, 서버별 현재 계정, `dirty`, 세 `trim()` 자리(`CA:438` 응답, `CA:499` 되돌리기, `CA:564` 저장)에서 `retain`(`CA:568-576`). 기간 id 후보 하나(`CT:464`, 쓰이면 `CT:521`에서 비움). 효과 실행기 `execute`(`CT:496`): `unlessStateFile`(`CT:502`), `stoppedAt`과 `outsidePublish`(`CT:512-517`) |
| 8 `readState` | `CT:318-346`: 잠금 밖에서 `disk = false`, `none`일 때만 `disk = true`(`disk.run`). 세대로 `same`이면 가진 사본. 대시보드 계정 사본 하나(`dashboardCopy`, `loadState`만 둠), `releaseState`(`CT:314`)와 `AccountDashboardViewModel.onCleared`(`:135`)에서 버림 |
| 9 옛 단일 파일 | `CaptureAccounts.migrate(legacy)`와 그 부르기를 지움. 루트에 남은 `account-state.json`은 읽지도 지우지도 않음(`aLeftoverRootStateFileIsNeitherReadNorDeleted`). `CaptureAccountsTest`의 옛 테스트 둘을 지움. 설계 C2.9 "상태 파일이 깨짐" 행을 고침 |
| 10 지우기 순서, 폴더 | `dropAccount`(`CA:511`)와 `clearAccounts`(`CA:523`)는 폴더 지우기(`CA:509`, `CA:521`의 `check`)가 성공한 뒤. `loadFolder`와 `adoptFolder`는 붙여 부름(`CE:338-342`, 풀기는 둘 다 부른 뒤) |

## 3. 코드 처리

| 답 | 응답 자리(`guardedCapture`) | 바깥 자리(게임 밖, 수명주기) | 구현 |
|---|---|---|---|
| 2~10(해석이 거절) | 기록하지 않고 세지 않음 | - | `CE:213` |
| 11 | `OutOfMemory`로 셈 | 경고 하나(`outsideWork`, `quietly`) | `CE:139` |
| 100, 101 | `HandlerFailure`로 셈. 엔진이 멈췄으면(`status`에 이유) 그 뒤는 결정 2 | 경고 하나 | `CE:146-148` |
| 102 | 세지 않음, 결정 2 | 건너뜀 | `CE:140-143`, `CE:214-217` |
| 103 | `TooLarge`로 셈 | 경고 하나 | `CE:144`, `CT:720` |
| 104 | `IOException`이 그 자리에서 하던 일(응답 자리는 `HandlerFailure`, 저장은 저장 실패 경고, 효과는 `stoppedAt`) | 경고 | `CE:145` |
| 답이 `{`로 시작하지 않음, JSON이 아님, `schema` ≠ 1, 빈 답 | 실패(`RustCaptureFailure`) | 경고 | `CE:164-178`, `CE:132` |

- `parse` 답은 앞머리 `{"schema":N,"handle":H,`에서 핸들을 먼저 읽고(`CE.handleOf`), 풀기가 실패하면 그 핸들을 놓고 던집니다(`CE:220-239`). 응답 처리 전체는 `try { … } finally { releaseQuietly(handle) }`입니다(`CT:431-461`). 엔진이 그 사이에 멈추면 놓기는 102입니다. 그 대신 엔진이 멈춤 표시를 처음 본 호출(또는 `status`)에서 든 것을 한 번에 버립니다(13절 2항).
- 병합 답 `malformed`, `outOfMemory`는 Kotlin처럼 경고 하나 뒤 끝(`CA:390-393`), `tooLarge`는 `TooLarge`로 셈(`CA:394`). 명단 답 `tooLarge`, `outOfMemory`도 같은 자리에서 셈(`CA:294-295`).

## 4. 지도 행과 구현 줄

C2-5a 7절의 표 순서입니다.

| C2-5a 행 | 구현 |
|---|---|
| `CT:126-129` 객체 | `CT:152-155`, 효과 실행기 `CT:496-527`, 표시 이름 `CT:529-532` |
| `CA:107` `open(root)` | `CA:108`(`initSummaries`와 `init` 모두 `load`를 거침) |
| `CT:152` 요약 있는 폴더만 | `CA:104-136`(`migrateLegacy = false`이면 옮기지 않음) |
| `CA:108-116` 요약 없는 폴더 | `CA:118-121`, `CA:148-154`(`listed`이면 색인, `rewrite`이면 `dirty`, 그 밖은 경고 `CA:122`) |
| `CA:128-131` 저장 | `CA:134-136` |
| `CT:165` `outsideLoad` | `CT:233-234`, `CT:257-270`(`ids`는 색인 순서 `stored.ids`), 되돌리기 `CA:489-505` |
| `CT:170-179` 미리 읽기 | `CT:239-253`, `CT:272-281`(`dirty`와 이미 든 계정은 건너뜀) |
| `CT:239-241` 해석 | `CT:428-430`, `CE:200-240` |
| `CT:247` 친구 필드 진단 | `CA:247-260` |
| `CT:248` 서포트 목록 모양 | `CT:437`(`view`가 있을 때) |
| `CT:249-250` 명단 | `CT:438-444`, `CA:285-298`, `CA:300-340` |
| `CT:256-258` 병합, `CA:362` `trim()` | `CT:445`, `CA:380-408`, `CA:410-440` |
| `CT:259-263` 주회와 전투 결과 | `CT:446-448`(`delivered`이면 전달, 그다음 `failure`이면 던짐) |
| `CT:264` 게임 밖 기록 | `CT:449-452` |
| `CT:265-269` 공개, 저장 예약 | `CT:453-457` |
| `CT:216-217` 수집 켜기·끄기 | `CT:357-381` |
| `CT:274`, `CT:278` 스크립트 시작 | `CT:534-543`, `CT:551-561` |
| `CT:275` 서비스 멈춤 | `CT:545-549` |
| `CT:279` 주회 시작 | `CT:559` |
| `CT:282-283` 모으기 끝 | `CT:563-575` |
| `CT:286-287` 주회 끝(항목 없음) | `CT:577-593`(아래 7절의 차이) |
| `CT:291-299` 주회 끝(기록 항목) | `CT:595-621` |
| `CT:301` 버리기 | `CT:623-632` |
| `CT:306-307` 모두 지우기 | `CT:634-645`, `CA:520-529` |
| `CT:314-317` 이름 바꾸기 | `CT:647-654` |
| `CT:322-323` 계정 지우기 | `CT:656-665`, `CA:507-518` |
| `CT:133`, `CT:138` 게임 밖 항목 지우기 | `CT:189-201` |
| `CA:439-472` 저장 | `CA:531-566`(`saveState`가 `notHeld`이면 건너뜀 `CA:542`), `CT:682-691` |
| `CA:470` `trim()` | `CA:564`, `CA:568-576` |
| `CT:193-204` 읽기 | `CT:297-346` |
| 효과 실행기 | `CT:496-527` |

## 5. 테스트

| 테스트 | 무엇 | 수 |
|---|---|---|
| Rust `engine::tests::the_adapter_reply_fixture_is_what_the_engine_writes` | 엔진이 쓰는 답 바이트 79가지(`native/fga-capture/tests/c2/engine/adapter-replies.json`, 17,147 바이트)를 만들고 매번 비교(`FGA_C2_ENGINE_WRITE`로 다시 씀) | 1 |
| `CaptureEngineAdapterTest` | 가짜 네이티브(`FakeEngineNative`)가 위 바이트를 돌려줌. 해석·병합·명단·되돌리기·읽기·주회·게임 밖·폴더·저장 답의 풀기, 코드마다, 나쁜 답, 풀지 못한 해석 답의 핸들 놓기, `needsDisk` 상한, 엔진 없음(`NotPackaged`, `LoadFailed`, `Stopped`), 디스크 자리(기록하는 `RecordingDisk`, 38가지 호출), 세 `trim()` 자리의 `retain`과 남길 계정, 지우기 순서, `loadFolder` → `adoptFolder`, 추적기의 멈춤·코드·효과 실패 | 21 |
| `CaptureEngineEqualityTest`(`FGA_C2_ENGINE_LIB`) | 진짜 `CaptureTracker`를 Kotlin 핵심(+`RustCaptureParser`)과 엔진 핵심으로 같은 흐름에 돌려 단계마다 비교 | 2 |
| `CaptureEngineConcurrencyTest`(`FGA_C2_ENGINE_LIB`) | 응답 스레드 3, 읽기 스레드 1, 수명주기 스레드 1, 수집 켜기·끄기 스레드 1을 진짜 디스크 스레드와 함께 | 1 |
| `CaptureC2AppSpeedTest`(`FGA_C2_ENGINE_LIB`, `FGA_C2_SPEED_OUT`) | 8절 | 1 |
| `CaptureAccountsTest` | 옛 테스트 둘을 지우고 `aLeftoverRootStateFileIsNeitherReadNorDeleted` | 18 |

- 같음(6절): 합성 16흐름 283단계(응답 97), 녹화 7흐름 479단계(응답 175, `FGA_CAPTURE_SAMPLES=build/captures/c1`, 내용은 열거나 출력하지 않음). 다름 0, 전환 횟수 다름 0. 두 테스트 모두 다름과 전환 횟수 다름이 비었음을 단언합니다(1차 검토부터, 13절 1항).
- 동시: 단언하는 값은 실패 0, 교착 없음(300초 안에 끝남), 엔진 사용 가능, 끝에 핸들 0, 기다리는 바이트 0, 캡처 잠금을 쥔 채 `parse`를 부른 일 0, 디스크 호출이 디스크 스레드 밖에서 돈 일 0, 디스크 호출 하나 이상입니다. 호출 수는 스레드 순서에 따라 돌 때마다 다릅니다. 측정 한 번의 예: 응답 388, 엔진 호출 1,437(디스크 스레드 154). 처음 기록의 2,554, 검증자의 1,444와 1,455도 같은 테스트의 다른 실행입니다.
- `./gradlew.bat :app:compileDebugKotlin -Pfga.native=false` 통과. 같은 설정의 `aBuildWithoutTheEngineReportsItIsNotPackaged`가 `NotPackaged`를 확인(건너뛰지 않고 통과).
- 전체 단위 테스트와 Rust 검사의 수는 PR 설명에 적습니다.

## 6. 같음 확인(호스트 라이브러리)

- 라이브러리: `cargo build -p fga-ffi --release`(`native/target/release/fga_ffi.dll`, 약 24.9 MB). Kotlin 핵심의 해석기도 같은 라이브러리의 C1 해석입니다.
- 드라이버(`TrackerDriver`): 합성 흐름의 단계(`Op`, `Respond`)를 진짜 `CaptureTracker` 호출로 옮깁니다. 저장 예약은 2초 뒤 차례로 돌리고, 시각과 기간 id를 고정합니다. "새 프로세스"(`appStart`)는 엔진이 프로세스 하나에 하나라 `outsideClear`(효과는 실행하지 않음), `outsideSetRunning(false)`, `outsideScriptEnd`, `runDiscard`, `clearAccounts`로 엔진을 비우고 `restartForTest`, `initAt`을 부릅니다.
- 단계마다 비교한 것: 폴더의 모든 파일(SHA-256), 계정 목록(요약, 서버, 친구 수), 현재 계정과 서버별 현재 계정, 열린 게임 밖 항목, 게임 밖 기록, 그 단계에 전달된 전투 결과, 주회 끝의 이득과 기록 항목, 버린 응답 수(이유별), 경고, `disk.run` 전환 횟수. 끝에 계정마다 `snapshot`의 Chaldea 본문.
- 전환 횟수: 결정 6의 두 예외(주회 호출의 자기 계정이 현재 계정이고 읽지 못함, `CA:136`/`:138` 자리의 옛 폴더)는 이 흐름들에 나오지 않아, 모든 단계에서 같았습니다.
- 가드: 엔진 길의 병합 뒤 `dirty += id`를 지우거나, 스크립트 시작의 `servers`를 비우면 합성 비교가 실패합니다(7절 G11, G12).

## 7. 알고 있는 차이

- C2-5a 12절과 설계 C2.8 "C2-5 결정에서 생긴 차이" 그대로입니다. 이번에 더한 것:
  - 자바 `byte[]`가 되지 못한 상태 변경 답: 엔진은 바뀌었고 Kotlin은 11로 세며 `dirty`로 두지 않습니다(설계 C2.8).
  - `loaded`와 폴더 자리는 상한에 세지 않습니다(설계 C2.8).
  - 전환 횟수의 두 예외(C2-5a 7절, 위 6절).
  - 루트에 남은 옛 단일 파일을 읽지 않습니다(결정 9, 설계 C2.9).
  - 엔진이 멈춘 뒤 그 응답의 핸들은 `release`로 놓지 못합니다(놓기도 102). 대신 엔진이 멈춤 표시를 처음 본 호출에서 핸들 표, 상주 상태, 세션 자리, 폴더 자리를 한 번에 버립니다(13절 2항). 엔진은 그 프로세스에서 다시 쓰이지 않습니다.
  - 수집 끄기·켜기(`setRunning`)는 엔진 실패를 던지지 않습니다(13절 2항 1). Kotlin에는 그 실패가 없었습니다.
- 매개변수 없는 `finishRun()`(테스트만 부름)은 `runFinish(view, hasTimes = true, timesRan = 0)`으로 부르고 `finished`를 돌려줍니다. 지도의 `hasTimes = false`는 이득을 돌려주지 않아(`runFinish.noTimes`), 지금 Kotlin처럼 `RunGains`를 돌려주려고 바꾸었습니다. 앱(`ScriptManager`)은 기록 항목 판(`CT:595`)만 씁니다.

## 8. 속도

[capture-c2-speed.md](capture-c2-speed.md) "PC (C2-5b, app path)". 응답 줄과 저장 줄은 엔진이 1.3~31배 빠르고, 스크립트 시작과 끝은 엔진이 느립니다. 내 측정과 Opus의 다시 잼을 합친 범위는 시작 0.19~0.30배(Opus: Kotlin 0.0032~0.0046 ms, 엔진 0.0152~0.0166 ms), 끝 0.29~0.61배입니다. 시간은 JNI(시작 세 호출, 끝 두 호출)와 답 전체 풀기에 갑니다. `runFinish`에서는 어댑터가 `finished`와 `gains`를 둘 다 풉니다. 속도 자체는 C2-5s에 남깁니다.

- C2-5s 라운드 1(#952): `runFinish`는 이제 부르는 쪽이 쓸 판 하나만 풉니다(`finishRun()`은 `finished`, `finishRun(entry)`는 `gains`). 다른 판은 돌려주는 값에서 `null`입니다. 게임 밖 호출의 답도 트리를 거치지 않고 풉니다. 스위치 `CaptureEngine.exact`를 켜면 이 절의 읽기(둘 다 풂) 그대로입니다. 값과 알고 있는 차이는 [capture-c2-speed.md](capture-c2-speed.md) "C2-5s 라운드 1".

## 9. 가드 확인

보호하는 줄을 바꾸고 그 테스트만 돌려 실패를 확인한 뒤 되돌렸습니다. 13건 모두 실패했습니다.

| | 바꾼 줄 | 실패한 테스트 |
|---|---|---|
| G1 | 풀지 못한 해석 답의 `releaseQuietly(handle)`(`CE:237`) 지움 | `aParseReplyThatDoesNotDecodeReleasesItsHandle` |
| G2 | `needsDisk` 상한을 하나 늘림(`CE:188`) | `needsDiskLoadsOnDiskWithinItsBound` |
| G3 | `trim()`의 `retain`(`CA:573`) 지움 | `retainRunsAtTheThreeTrimSitesWithCurrentAndDirtyKept` |
| G4 | `dropAccount`를 폴더 지우기 앞으로 | `theEngineForgetsAnAccountOnlyAfterItsFolderIsGone` |
| G5 | 102의 이유 두기(`CE:161`) 지움 | `codeUnavailableStopsWithTheCallKindFromStatus` |
| G6 | `guardedCapture`의 `CaptureEngineStopped` 넘김(`CT:715`) 지움 | `aStopInTheMiddleOfAResponseIsNotCountedAndReleasesTheHandle` |
| G7 | `writeRoster`를 디스크 밖에서 | `onlyTheDiskCallsRunInsideTheDiskRunner` |
| G8 | `stoppedAt`이 거짓일 때의 `outsidePublish`(`CT:516`) 지움 | `aFailedEffectAsksWhereItStoppedAndPublishesWhenThatFails` |
| G9 | `schema` 검사(`CE:174`) 지움 | `aBadReplyIsAFailure` |
| G10 | 거절 코드를 2~9로 | `eachCodeBecomesItsFailure` |
| G11 | 엔진 병합 뒤 `dirty += id`(`CA:397`) 지움 | `CaptureEngineEqualityTest.syntheticFlowsGiveTheSameFilesAndStateOnBothCores` |
| G12 | 스크립트 시작의 `servers`를 빈 맵으로(`CT:541`) | 같은 테스트 |
| G13 | `loadFolder`와 `adoptFolder` 사이에 다른 호출 | `aLeftoverFolderIsLoadedAndAdoptedBackToBack` |

## 10. 주석 규칙

- 건드린 파일의 fork 주석을 지웠습니다(`comment_check.py touched`): `OutsideLogRepository.kt`, `ChaldeaExportAction.kt`, `AccountDashboardScreen.kt`, `AccountDashboardViewModel.kt`, `ChaldeaSyncSection.kt`, `CaptureAccounts.kt`. 이슈를 가리키던 것은 출처 표시(`// #258`, `// #730`)로 남겼습니다. 대시보드 제목 줄의 360dp 계산(아이콘 48dp 셋이면 제목 약 160dp라 좁은 화면에서 아이콘을 줄임)은 `d6253c6fd`에서 왔고 여기에 적습니다.

## 11. C2-6에 남는 것

- `RustCaptureParser`와 C1 `parse` 내보내기, Kotlin 핵심(`CaptureCore.Kotlin`, `CaptureRunSession`, `CaptureOutsideSession`, `AccountState` 계산, `KotlinCaptureParser`), `KotlinParserFixture`. 기존 테스트가 Kotlin 핵심으로 도는 동안 남깁니다.
- `CaptureAccounts`의 Kotlin 갈래(`resident`, `migrateFolder`, 본문 판 `apply`, `applyFriends`, `recordFriendFields`).

## 12. C2-5c가 할 일

- 태블릿(실제 ARM)에서 앱의 길 속도(기준 5)와 엔진 핵심의 메모리.
- 기기에서 엔진 없음·멈춤 문구(수집 화면, 대시보드, Chaldea)를 확인.
- 기기 QA `CaptureStateProbeCase`에 엔진 모드를 더함(1차 검토, planner 결정):
  - `CaptureTracker.init(context)` 전에 `CaptureCore.Engine(CaptureTracker.captureEngine)`을 넣어 `load`가 `open(root)`을 부르게 함;
  - 응답을 `onGameResponse`로 보내 엔진 `parse`를 거치게 함;
  - Kotlin 핵심과 엔진 핵심을 나란히 잼;
  - 먼저 `engine.unavailable`이 `null`인지 확인;
  - 핵심은 정리(`setRunning(false)`, `discardRun`, `delete()`)가 끝난 뒤에 되돌림.
- 호스트 라이브러리 같음 테스트를 CI 작업으로 둘지(planner 결정).

## 13. 1차 검토 반영 (PR #974)

Opus와 Sonnet이 하나(전환 횟수 단언)로 돌려보냈고, planner가 결정 셋을 더했습니다. 두 검증자는 지도 행을 깨 보았고 같음 테스트가 잡았습니다(마지막 병합의 `servers`로 스크립트 시작: 다름 35, `dirty` 없는 `retain`).

1. **전환 횟수 단언(막는 것).** `CaptureEngineEqualityTest`의 두 테스트가 `switchDifferences`가 비었음도 단언합니다. 이 흐름들은 결정 6의 두 예외에 닿지 않아 허용 목록은 없습니다. 검증자의 실험 둘(`writeRoster`를 `disk.run` 밖으로, `saveState`를 `disk.run` 밖으로)을 가드로 다시 돌려 둘 다 실패를 확인했습니다(전에는 통과).
2. **planner 결정**
   1. `setRunning`은 서비스에 던지지 않음: 엔진 핵심에서 `runSetRunning`의 모든 실패(주회 실패, 100, 11, 나쁜 답)는 세지 않는 경고 하나(`quietly`)이고, 그 뒤 `outsideSetRunning`, `_running`, 위젯 갱신, `flush()`가 그대로 돕니다(`CT:365-366`). 설계 C2.8에 적었습니다.
      - 서비스, 화면, 앱 시작에서 닿는 다른 엔진 호출(응답 길과 스크립트 길 밖)의 감사:

| 자리 | 엔진 호출 | 고른 것 |
|---|---|---|
| `init`/`initSummaries` → `load` | `open` | 경고(`CA:108`의 `runCatching`) |
| `load`의 요약 없는 폴더 | `loadFolder`, `adoptFolder` | 경고(폴더마다 `runCatching`, Kotlin의 `migrateFolder` 실패와 같음) |
| `load` 뒤 저장, 앱 시작의 저장 | `saveState`, `retain` | 경고(`runCatching`) |
| 앱 시작 `outsideLoad`, 되돌리기 | `outsideLoad`, `restore`, 효과 | 경고(`outsideWork`, 되돌리기마다 경고) |
| 앱 시작 미리 읽기 | `prefetch` | 경고 없이 넘김(예약 작업의 `runCatching`, Kotlin과 같음) |
| 저장 예약(`CaptureTracker.save`) | `saveState`, `retain` | 경고(`runCatching`) |
| `delete()` | `outsideClear` | 던짐(결정 7, Kotlin과 같은 자리) |
| `delete()` → `stored.clear()` | `clearAccounts` | 폴더를 지운 뒤라 102는 아무것도 하지 않음, 그 밖은 경고(`CA:523`, `forget`) |
| `rename` | `outsidePublish` | 던짐(결정 7) |
| `delete(userId)` | `outsideDelete` | 던짐(결정 7) |
| `delete(userId)` → `stored.delete` | `dropAccount` | 102는 아무것도 하지 않음, 그 밖은 경고(`CA:511`, `forget`) |
| `delete(userId)` → `stored.save` | `saveState`, `retain` | Kotlin의 `stored.save`가 던지는 자리에서 던짐(104는 `IOException`, 100과 11도 이 자리). `saveState`의 102는 `notHeld`처럼 건너뜀(`CA:542`, `savedByEngine`), `retain`의 102는 아무것도 하지 않음(`trim()`, `CA:568-576`) |
| `deleteOutsideEntry`, `clearOutsideEntries`, `serviceStop` | 게임 밖 호출 | 경고(`outsideWork`) |
| `snapshot`, `loadState`(대시보드, Chaldea) | `readState` | 경고와 `null`(`CT:318-346`) |
| `setRunning` | `runSetRunning`, `outsideSetRunning` | 경고(위) |

   2. **멈춘 엔진은 든 것을 버림(Rust).** 멈춤 표시를 처음 본 호출(`mark()`)과 `status()`가 한 번만(`released`) 핸들 표(핸들, `waiting = 0`), 상주 상태, 세션 자리, 폴더 자리를 비웁니다(`engine.rs` `release_held`). `Drop` 안에서는 하지 않습니다(패닉한 호출이 잠금을 쥐고 있을 수 있음). 그 뒤 `status`는 핸들 0, 기다리는 바이트 0, 상주 없음입니다. 멈춤 표시 전에 `mark()`를 지나 온 호출이 비운 뒤에 자기 몫을 도로 넣는 틈은 C2-5c가 막았습니다(아래 "캡처 C2-5c" 3절). 테스트: `a_stopped_engine_drops_what_it_holds_on_the_first_call_that_sees_the_mark`, `a_stopped_engine_status_drops_what_it_holds_too`, 그리고 `decision_10_after_the_mark_every_call_but_status_is_unavailable_and_changes_nothing`의 상주 단언을 "없음"으로 바꿈. 저장하지 않은 변경은 전처럼 잃습니다(`saveState`도 102).
   3. **기기 QA 정리 순서.** `CaptureStateProbeCase`는 정리(`setRunning(false)`, `discardRun`, `delete()`)를 Kotlin 핵심에서 마친 뒤 핵심을 되돌립니다. 엔진 모드는 C2-5c(12절).
3. **작은 것**
   - R8: `app/proguard-rust.pro`에 `RustCaptureEngine` 유지 규칙, `CheckRustKeepRules`(`app/build.gradle.kts`)에 네이티브 38개. `:app:minifyCiWithR8 -Pfga.native=false`는 통과합니다(이 변형은 엔진을 싣지 않아 `proguard-rust.pro`를 쓰지 않고 검사 작업도 없음, seeds에 네이티브 38개는 기본 규칙으로 남음). 검사는 엔진을 싣는 설정 `:app:checkRustKeepRulesCi -Pfga.native=true`로 돌려 통과했고, 새 규칙을 지우면 "R8 did not keep …"로 실패했습니다.
   - 동시성 수는 한 번의 측정으로 적었습니다(5절).
   - `readState`의 `same`인데 가진 사본이 없을 때: JNI가 `known <= 0`을 `None`으로 바꾸고 세대는 1부터라, 사본이 없으면(`known = 0`) `same`이 오지 않습니다. 그래도 오면 이미 `known = 0`으로 다시 읽습니다(`CT:324`의 조건이 `held == null`에서도 참). 테스트 `aSameReplyWithoutAHeldCopyIsReadAgain`이 고정합니다.
   - 속도 표의 스크립트 시작·끝 범위를 넓혔습니다(8절, 속도 기록).
4. **새 테스트**: `aSameReplyWithoutAHeldCopyIsReadAgain`, `stoppingCollectionGoesOnWhenTheRunCallFails`(100, 11, 나쁜 답, 주회 실패 각각 뒤에도 `outsideSetRunning`과 `running = false`, 경고 4, 버린 응답 0), `aStopRaceInDropAccountOrClearAccountsIsANoOp`(폴더를 지운 뒤 `dropAccount`, `clearAccounts`가 102여도 예외와 경고 없음), Rust 둘(위).
5. **가드(1차 검토분, 9건, 모두 실패 확인 뒤 되돌림)**

| | 바꾼 줄 | 실패한 테스트 |
|---|---|---|
| R1 | `writeRoster`를 `disk.run` 밖에서(Opus의 실험) | `syntheticFlowsGiveTheSameFilesAndStateOnBothCores`(전환 단언) |
| R2 | `saveState`를 `disk.run` 밖에서(Sonnet의 실험) | 같은 테스트(`CaptureEngineEqualityTest.kt:284`, 전환 단언) |
| R3 | `same` 다시 읽기를 가진 사본이 있을 때만 | `aSameReplyWithoutAHeldCopyIsReadAgain` |
| R4 | `setRunning`을 전의 `lifecycle` 하나로 | `stoppingCollectionGoesOnWhenTheRunCallFails` |
| R5 | `dropAccount`를 `forget` 없이 | `aStopRaceInDropAccountOrClearAccountsIsANoOp` |
| R6 | `clearAccounts`를 `forget` 없이 | 같은 테스트 |
| R7 | `mark()`의 `release_held` 지움 | `a_stopped_engine_drops_what_it_holds_on_the_first_call_that_sees_the_mark` |
| R8 | `status()`의 `release_held` 지움 | `a_stopped_engine_status_drops_what_it_holds_too` |
| R9 | `proguard-rust.pro`의 `RustCaptureEngine` 규칙 지움 | `:app:checkRustKeepRulesCi -Pfga.native=true` |

# 캡처 C2-5c: 기기 프로브의 엔진 모드와 멈춤 틈 (설계 0027)

이슈 #952. 기기에서 엔진 핵심의 속도(완료 기준 5)와 메모리를 재기 위한 준비입니다. 기기 실행은 planner가 합니다. 이 PR은 기기를 쓰지 않았습니다.

## 1. 프로브의 세 모드와 여섯 번의 차례

`captureStateTiming`(`CaptureStateProbeCase.kt`)은 같은 합성 본문, 같은 순서로 세 모드를 **한 프로세스에서 `kotlin, rust, engine, engine, rust, kotlin`(ABBA) 차례로** 돕니다. 첫 `kotlin` 차례가 C2-0의 자리를 지킵니다.

| 모드 | 핵심 | 해석기 | 뜻 |
|---|---|---|---|
| `kotlin` | `CaptureCore.Kotlin` | `KotlinCaptureParser` | C2-0 기준 열. 그대로입니다. |
| `rust` | `CaptureCore.Kotlin` | `RustCaptureParser` | 지금 앱의 길(안정판 1.8.x). |
| `engine` | `CaptureCore.Engine(CaptureTracker.captureEngine)` | 엔진 `parse` | C2 이후 운영 길. |

- **격리**: 차례마다 `CaptureCore`를 먼저 바꾸고(`core` 설정자가 `stored.engine`을 맞춤), `restartForTest()`, `OutsideLogRepository.resetForTest()`, 새 폴더를 `filesDir`로 삼는 `ContextWrapper`로 `CaptureTracker.init(context)`를 다시 부릅니다. 엔진 차례에서는 `load`가 새 폴더로 `open(root)`을 부릅니다. 차례 사이에는 `setRunning(false)`, `discardRun`, `delete()`, 게임 밖 기록 비우기, `engine.clearAccounts()`(상주 상태 비움)를 하고, 차례 안에서는 C2-0처럼 폴더를 가라앉히고 `capture/`를 비웁니다. 게임 밖 응답 번호(`outsideCounter`)는 차례마다 0으로 되돌려 모든 차례가 같은 본문 값을 보냅니다. 엔진은 차례가 바뀌어도 되풀이할 수 있습니다(`open`이 새 폴더를 받고 `clearAccounts`가 상주 상태를 비움).
- **프로브는 자기 폴더만 지웁니다**: 모든 폴더는 `cacheDir/capture-state-probe-<시각>/` 한 폴더 밑(`p<차례>-<모드>`, `p<차례>-<모드>-save`)에 만들고, 지우는 곳은 모두 `deleteOwned`를 거칩니다. 이 함수는 대상이 그 폴더 밑이 아니면 실행을 실패시킵니다(1차 검토, 전에는 저장 폴더의 부모인 `cacheDir` 전체를 지웠음).
- **결과**: 차례마다 `modes[]`에 값이 남고 `pass`(자리), `passes`(전체 수), `batteryTempC`(차례 시작 때 `ACTION_BATTERY_CHANGED`의 `EXTRA_TEMPERATURE`/10, 읽지 못하면 `null`)가 붙습니다. `combined`는 모드마다 차례별 중앙값(`passMedianMs`)과 두 차례의 라운드 값을 모은 중앙값(`combinedMedianMs`)을 응답, 스크립트 시작·끝, 저장에 대해 줍니다. 첫 차례와 마지막 차례의 차이(순서 영향)는 `passMedianMs`에서 읽습니다.
- **센 숫자는 처리된 응답만**: 응답마다 매 라운드 뒤에 `CaptureTracker.droppedCount`가 그대로인지, 엔진 모드에서는 `engine.unavailable`이 아직 `null`인지 확인하고, 아니면 그 차례를 이유와 함께 실패시킵니다(`guardedCapture`가 실패를 삼켜 버려진 응답이 빠르게 보이는 것을 막음). 엔진 모드는 로그인 뒤 `account-state.json`과 `account.json`이 모두 있어야 합니다.
- **Chaldea**: 프로브는 `ChaldeaSyncManager.hooks`를 `null`로 두고 돌며 `finally`에서 되돌립니다(`CaptureTracker.delete()`가 켜진 동기화의 기록을 지우지 못하게).
- **건너뜀**: 엔진을 쓸 수 없으면(`engine.available()` 뒤 `engine.unavailable.value`가 `null`이 아님) 그 이유를 `skippedModes.engine`과 logcat에 적고 엔진 차례를 빼며, Rust 해석기를 쓸 수 없으면 `skippedModes.rust`입니다. 실행은 실패하지 않습니다. 키 이름이 `skipped`가 아닌 것은 `tools/device-qa/run.py`의 `write_summary`가 결과에 `skipped` 키가 있으면 그 사례를 skip으로 세기 때문입니다(`--native`로 돌리면 실패로 끝남). 프로브가 이미 쓰인 프로세스여서 통째로 건너뛸 때만 `skipped`를 씁니다. 새 모양의 결과를 `write_summary`에 넣어 "통과 1, skip 0, 전체 결과 통과"가 나옴을 확인했습니다.
- **정리**: `finally`에서 `timer`를 `null`로, 정리(`setRunning(false)`, `discardRun`, `delete()`, `OutsideLogRepository.clear()`, `engine.clearAccounts()`)를 한 뒤 `parser`와 `core`를 되돌리고, 새 프로세스처럼 `restartForTest()`와 `OutsideLogRepository.resetForTest()`를 부른 다음 Chaldea 훅을 되돌리고 프로브 폴더를 지웁니다.
- `modes[].parser`가 모드 이름이고(차례마다 같은 이름이 두 번 나옴), `modes[].core`, `skippedModes`, `engineCoreMeasured`, `order`, `combined`가 더해집니다. `engineMeasured`는 전처럼 `rust` 모드를 쟀는지입니다. `tools/device-qa`는 `skipped` 키만 읽고(위), 그 밖의 키는 읽지 않습니다.

## 2. 잰 것과 이음매

- 응답마다 한 번 데운 뒤 5회 중앙값, 응답 여섯(`login/top`, `friend/top`, `follower/list`, `home/top`, 주회 중 `battle/result`, 밖 `item/use`), 저장 한 번(5 MB 상태), 스크립트 시작·끝은 C2-0과 같습니다. 엔진 모드의 저장은 `CaptureAccounts`에 엔진을 달아 `parse`, `apply`, `save("7001")`를 잽니다(`saveProbeEngine`). 끝나면 엔진 폴더를 프로브 폴더로 되돌립니다.
- **이음매**: `CaptureEngine.timer`(`@Volatile internal var timer: EngineTimer?`, 운영에서는 `null`). `call`, `onDisk`, `computed`, `parse`는 한 줄 `null` 확인만 하고, 값이 있을 때만 `System.nanoTime()`으로 JNI 호출(`raw`)과 답 해석(`decode`)을 따로 재서 `EngineTimer.call(이름, jni, decode)`로 알립니다. `onDisk`는 `disk.run`을 감싼 전체 시간에서 안쪽 JNI 시간을 뺀 것을 `diskWait`로 알립니다(디스크 스레드로 넘기고 기다린 시간). `roster`와 `merge`가 `needsDisk`로 부르는 `load`는 이름 `load`로 따로 적힙니다. 이름은 `parse`, `diagnose`, `writeDiagnostic`, `roster`, `load`, `writeRoster`, `merge`, `run`, `outside`, `effect`, `saveState`, `retain`이고 그 밖의 호출은 `other`입니다. `parse`의 JNI 시간에는 `callLock`을 기다린 시간과 `handleOf`(`CaptureEngine.kt:234-255`)가 들어갑니다.
- 운영은 `timer`를 설정하지 않습니다. `CaptureEngineTimerTest.productionEnginesHaveNoTimer`가 운영 엔진(`CaptureTracker.captureEngine`)과 새 엔진의 `timer`가 `null`임을 고정하고, 프로브만 응답 하나를 재는 동안(`engineMeasured`) 설정했다가 `finally`에서 되돌립니다.
- **한 호출 안의 단계**(C2.7, 라운드 1): 엔진 모드 응답마다 `engineStages`에 이름별 `callsMedian`, `jniMedianMs`, `decodeMedianMs`, `diskWaitMedianMs`가 있고 `all`이 모든 이름의 합입니다. 중앙값은 라운드마다(데움 제외 5개) 그 라운드의 합을 구한 뒤 잡습니다. `parseMedianMs`는 `parse`의 jni+decode이고 `restMedianMs`는 `totalMedianMs - parseMedianMs`입니다. Kotlin 모드의 단계 열(`stages`)은 그대로이고, 엔진 모드의 `stages`는 비어 있습니다(Kotlin 단계 함수가 엔진 길에 없음).
- 읽을 때 주의: 시간을 재는 동안 `System.nanoTime()` 호출과 동기화된 집계가 호출마다 붙습니다(호출 열 개 안쪽에서 마이크로초 단위). 응답 하나가 끝나기 전에 백그라운드에서 도는 예약 저장(`saveState`)의 호출도 같은 창에 잡힐 수 있습니다. 라운드 앞에서 폴더를 가라앉히므로 거의 잡히지 않습니다.

## 3. 멈춤 틈(Rust)

2차 검토(Opus)가 `release_held`가 한 번만 도는 점을 짚었습니다. `mark()`를 지난 호출이 멈춤 표시 전에 들어가 있다가 `release_held` 뒤에 자기 몫을 도로 넣으면 프로세스가 끝날 때까지 남습니다.
- 막은 곳 넷(`native/fga-capture/src/engine.rs`): 세션 되돌리기 `put_back`, 상주 상태 `commit`, 해석 핸들 삽입 `parse`, 폴더 읽기 `load_folder`(1차 검토에서 더함). 모두 해당 잠금(표, 슬롯, 폴더)을 쥔 채 `released`를 읽습니다. `release_held`는 `released`를 먼저 세운 뒤 그 잠금들을 잡으므로, 한쪽은 반드시 상대를 봅니다. 세워져 있으면 값을 넣지 않고 버립니다(`parse`와 `commit`은 `Unavailable`로 답).
- 테스트용 이음매: 테스트 전용 `stop_in(지점, 동작)`이 `hook()` 안에서 한 번 동작을 돌립니다. 지점은 기존 `parse`, `loadFolder`와 새 `putBack`, `commit`입니다. 테스트 넷(`engine/tests.rs`): `a_session_put_back_after_the_engine_stopped_is_dropped`, `a_parse_handle_inserted_after_the_engine_stopped_is_dropped`, `a_resident_state_committed_after_the_engine_stopped_is_dropped`, `a_folder_read_stored_after_the_engine_stopped_is_dropped`(`load_folder`는 `Unavailable`로 답). 각각 그 지점에서 `release_held`를 부르고, 호출이 끝난 뒤 슬롯, 핸들 표(`waiting` 포함), 상주 상태가 비었음을 단언합니다.

## 4. 호스트 라이브러리 테스트의 CI (보고만, 바꾸지 않음)

- `CaptureEngineEqualityTest`, `CaptureEngineConcurrencyTest`, `CaptureC2AppSpeedTest`는 `FGA_C2_ENGINE_LIB`이 없으면 건너뜁니다. CI(`main-ci.yml`의 `test-and-build`와 `native-ci.yml`)에는 이 변수와 호스트 라이브러리 빌드가 없어 지금은 CI에서 항상 건너뜁니다. `native-ci.yml`의 Android 빌드는 `cargo ndk`로 `.so`만 만들고 호스트용은 만들지 않습니다.
- 둘 곳: `test-and-build` 작업(ubuntu-latest, 제한 45분)이 적당합니다. Gradle 단계 앞에 `rustup toolchain install`(`native-ci.yml`과 같은 방식)과 `cargo build -p fga-ffi --release`(`native/`에서)를 넣고, `FGA_C2_ENGINE_LIB=$GITHUB_WORKSPACE/native/target/release/libfga_ffi.so`를 Gradle 단계에 줍니다. 새 도구는 필요 없습니다(`rustup`, `cargo`는 ubuntu 실행기에 있고 `native-ci.yml`이 이미 씀. NDK 불필요). `FGA_CAPTURE_SAMPLES`는 녹화가 저장소 밖이라 CI에 없고, 합성 16흐름만 돕니다.
- 캐시: `engine-apk.yml:98-104`는 이미 `native/target`을 캐시하고 `native-ci.yml`은 하지 않습니다. 호스트 라이브러리는 Linux에서 `libfga_ffi.so`(이 PC는 `fga_ffi.dll`)입니다.
- 비용: 이 PC에서 호스트 릴리스 빌드(`fga-ffi`) 시간은 5절에 적었습니다. CI의 새 실행기에서는 `native/target`을 캐시하지 않으면 그만큼이 매번 더해지고, 캐시(`actions/cache`)로 의존성 컴파일을 줄일 수 있습니다. 수치는 CI에서 재야 합니다. `native` 변경이 없는 PR에서는 `code`만 참이라 `native-ci`와는 별개로 돕니다.
- 결정은 planner가 합니다.

## 5. 검증

- Rust(`native/`): `cargo fmt --check` 통과, `cargo clippy --workspace --all-targets -- -D warnings` 통과, `cargo test --workspace` 867개 통과, 실패 0(51개 묶음).
- Gradle: `:app:testCiUnitTest :prefs:testCiUnitTest :scripts:test :libautomata:test` 통과(`FGA_C2_ENGINE_LIB`에 호스트 라이브러리를 줌: `CaptureEngineEqualityTest` 합성 흐름과 `CaptureEngineConcurrencyTest`가 돌고, 녹화 흐름 테스트 하나는 `FGA_CAPTURE_SAMPLES`가 없어 건너뜀). `-PfgaDeviceTests=true :app:compileDeviceTestAndroidTestKotlin` 통과.
- 호스트 릴리스 빌드(`cargo build -p fga-ffi --release`)는 이 PC에서 196초(이 작업 트리의 처음 릴리스 빌드, 같은 의존성의 개발 빌드는 이미 있었음).
- 새 Kotlin 테스트: `CaptureEngineTimerTest` 셋. 프로브의 폴더 안전, 처리된 응답 확인, 차례는 기기에서만 도는 코드라 단위 시험이 없고, `:app:compileDeviceTestAndroidTestKotlin`으로 컴파일만 확인했습니다(planner가 기기에서 돌림).

가드(모두 실패 확인 뒤 되돌림)

| | 바꾼 줄 | 실패한 테스트 |
|---|---|---|
| P1 | `put_back`의 `released` 확인을 `false`로 | `a_session_put_back_after_the_engine_stopped_is_dropped` |
| P2 | `parse`의 `released` 확인 지움 | `a_parse_handle_inserted_after_the_engine_stopped_is_dropped` |
| P3 | `commit`의 `released` 확인 지움 | `a_resident_state_committed_after_the_engine_stopped_is_dropped` |
| P4 | `CaptureEngine.timer`의 기본값을 빈 타이머로 | `productionEnginesHaveNoTimer` |
| P5 | `call`의 `timer.call(...)` 지움 | `aSetTimerSeesEveryNamedCallAndTheDiskWaits` |
| P6 | `load_folder`의 `released` 확인을 `false`로 | `a_folder_read_stored_after_the_engine_stopped_is_dropped` |

# 캡처 C2 Gemini 검토 반영 (#952, 2026-12-15)

Gemini의 Rust 검토와 Kotlin 검토에서 planner가 고르게 한 항목(A~G)과 planner가 더한 H입니다. 기준은 `rust` `e1a999d9f`입니다. 항목마다 먼저 기준 코드에서 실패하는 테스트로 확인했고, 새 테스트는 모두 지킨 줄을 끄면 실패하는 것을 확인했습니다.

- **A. `release`와 다른 호출이 겹칠 때 남는 단계**: 다른 호출이 세션을 든 동안 `release`가 그 핸들을 지우면, 세션을 돌려놓을 때 단계가 남았습니다. `put_back`이 세션을 돌려놓은 뒤 `table`만 잠가 핸들이 없으면 `slot`만 다시 잠가 그 핸들의 단계를 버립니다(`take_if`). 두 잠금은 겹치지 않습니다(위 C2-5a 5절의 규칙). `release`는 `table`에서 핸들을 지운 뒤 `slot`을 잠그므로, 둘 중 하나가 반드시 단계를 버립니다. 테스트: `a_handle_released_while_another_call_holds_the_session_leaves_no_step_held`.
- **B. 실패할 수 없던 입력 크기 할당**: 위 C2-5a 6절의 목록대로 고쳤고, 받아들인 것과 까닭도 거기 적었습니다.
- **C. 상태 파일의 겹친 키**: 위 C2-1 6절. 모든 나타남의 형식을 검사하고(앞의 잘못된 값도 거절), 표 목록은 지금처럼 첫 자리와 마지막 값으로 만듭니다. 처음 고침(표 이름을 목록에서 찾기)은 표가 아주 많은 파일에서 제곱 시간이 되어 `an_amplifying_state_file_is_refused_before_its_limit_on_the_exact_path`가 끝나지 않았고, 검사와 만들기를 나누어 고쳤습니다.
- **D. `ReplySpans`**: 빠른 길이 전체 디코더가 거절하는 답(깨진 `needsDisk` 값, 깨진 모르는 키, 앞이 깨진 겹친 키, 깨진 다른 벌의 키)을 받았습니다. `ReplySpans` 길을 지우고 `FinishBytes`가 받지 않은 답은 곧바로 `decode`로 읽습니다. 엔진의 `runFinishPart` 답은 `needsDisk`가 아니면 모두 `FinishBytes`가 받으므로(`capture-c2-speed.md` 4라운드: 20회 모두 `finishBytes`), 그 길에 남은 것은 작은 `needsDisk` 답뿐이라 잴 만한 비용이 없습니다. `ReplySpans`와 `GainsBytes`는 테스트 소스로 옮겼습니다. 테스트: `CaptureEngineFastReplyTest.aReplyOffTheEngineLayoutReadsOnTheFastPathAsTheFullDecoderReadsIt`.
- **E. Kotlin 색인과 Rust 상주 상태가 갈림**: 새 계정의 `merge`가 Rust에서 `commit`된 뒤 Kotlin이 `touch` 전에 실패하거나(`summary: null`, `commit` 뒤의 11), `delete`가 `dropAccount` 실패를 삼키면, 그 계정의 다음 응답이 상주 상태와 견줘 `unchanged`가 되어 `route`의 `index[id]!!`에서 떨어졌습니다(바뀌는 응답이 올 때까지 그 계정의 응답을 모두 버림). `main`의 Kotlin 길은 `resident`와 색인 항목을 같은 자리(`touch`)에서 만들고 `delete`는 늘 `resident`를 지우므로, 색인에 없는 계정은 앞 상태 없이 병합합니다. 엔진도 `inIndex`를 기준으로 삼아, 색인에 없는 계정에는 상주 상태와 그 행 색인을 앞 상태로 쓰지 않습니다(`loadPrevious = false` 길 포함). 테스트: `a_state_the_index_did_not_take_is_never_the_previous_state_of_that_account`(`loadPrevious = false`인 실패한 `login/top`이 색인에 없으면 `noState`, 색인에 있으면 `unchanged`), `CaptureEngineAdapterTest.anAccountTheIndexDidNotTakeIsMergedAgainAsOneTheIndexDoesNotHold`.
- **F. 보존 규칙 확인**: `CheckRustKeepRules.wanted`에 `runFinishPart`를 더했습니다.
- **G. 게임 밖 세션의 가장자리**: 효과가 실패한 뒤 `stoppedAt`이나 그 뒤의 `outsidePublish`가 던지면 `periodCandidate`를 비우지 않아 쓴 기간 id를 다시 냈습니다. `finally`로 옮겼습니다. 테스트(`CaptureEngineAdapterTest.aUsedPeriodIdIsNotOfferedAgainWhenAskingWhereAFailedEffectStoppedFails`)는 엔진이 낼 수 있는 차례입니다: `outside`(`periodIdUsed` 참) → 기간 쓰기 `effect` 104 → `stoppedAt`이 11(답 만들기 할당 실패). 이때 Kotlin의 `used`는 `outcome.periodIdUsed`(참) 그대로입니다. 2차 검토에서 처음 테스트의 `stoppedAt` 답(`ok` 거짓, `periodIdUsed` 참)은 엔진이 낼 수 없다는 지적을 받았습니다(`collect`에서 `Removed`는 언제나 `Pushed`보다 먼저 쌓이고 `stopped_at`은 뒤에서부터 되돌리므로, `ok` 거짓이면 `periodIdUsed`도 거짓). 엔진이 멈춘 뒤 `_openOutsideEntries`가 남는 것은 바꾸지 않았습니다. `main`에는 멈춘 엔진이 없고, 가장 가까운 경우(기간 파일 지우기 실패)에서 `CaptureOutsideSession.delete`는 `publish()` 전에 던져 열린 항목이 그대로 남습니다.
- **H. `current` 용량이 병합마다 두 배**: `capture-c2-speed.md` "Gemini 검토 반영" 절.
- 바꾸지 않은 것(planner 판정): Rust 3(빠른 길은 스위치와 같음 테스트가 따로 있음), Rust 4(OOM 세기가 `main` Kotlin과 C2.9와 같음), Rust 5(`Limits.account`가 운영에서 같음), Rust 7, 8, 9, Kotlin 4(겹친 키나 `-0` 키는 엔진이 만들지 않음).

## 전환 기준 (설계 0027 C2 완료 기준)

- 판정 대상: `rust` `e1e385d50`(`main` `582a6a5d6`, 1.8.5 정식을 합친 머리, PR #1052). 이 기록을 더한 브랜치 머리는 문서와 테스트(`CaptureEngineReasonScreensTest`, `CaptureEngineSummaryReadTest`)만 더해 앱 코드가 같습니다. 이 머리를 `main`으로 올려 1.8.6-beta.1에 싣습니다(설계 C-1).
- 기준은 설계 4장 "C2 완료 기준" 1~7입니다. 날짜는 근거가 기록된 날입니다.
- 상태는 "충족", "설계상 대기", "미충족" 셋 중 하나입니다. 근거가 모자라면 "미충족"으로 두고 모자란 것을 적습니다.

| 기준 | 상태 | 근거 | 날짜 |
|---|---|---|---|
| 1. PC 비교 | 충족 | 이 판정에서 다시 돌림(아래 "같음 다시 실행", `e1e385d50`): 합성 16흐름 283단계(응답 97) 다름 0, 전환 횟수 다름 0(빠른 답 켬과 끔 모두). 큰 서번트 표 흐름(스위치 끔과 켬) 56단계 다름 0. 색인 대 정확 17흐름 311단계 다름 0. 녹화 8흐름 518단계(응답 190) 다름 0, 전환 횟수 다름 0(두 답 모드 모두). 기록: C2-5b 5절(합성 16흐름 283단계, 녹화 7흐름 479단계, 다름 0), C2-5a 9절(Rust 엔진 재생: 합성 16열, 녹화 7열, 다름 0), PR #1042(합성 흐름에 일별 요약 파일이 들어간 뒤 다름 0, 녹화 7흐름 479단계 다름 0). C2-1~C2-4의 corpus와 단계 열은 각 절의 "같음 확인"입니다. 녹화 흐름 수가 7에서 8로 는 까닭은 아래 "같음 다시 실행"에 적었습니다. | 2026-12-15 |
| 2. 옛 파일 | 충족 | [capture-c2-corpora.md](capture-c2-corpora.md) "옛 파일 코퍼스": C2.4의 옛 형식마다 사례가 있고("옛 형식 → 사례" 표) 46개입니다. C2-4부터 `tests/c2_old_files.rs`가 46개 모두 돌립니다(위 C2-4). PR #1038(Gemini 검토 C)이 겹친 키 사례 3개를 더해 49개입니다. 루트의 옛 단일 파일 14개는 소유자 결정(2026-12-09, 설계 C2.4)으로 뺐고, C2-5b부터 읽지도 지우지도 않습니다(위 C2-5b 2절의 9, `aLeftoverRootStateFileIsNeitherReadNorDeleted`). `e1e385d50`에서 `cargo test --workspace` 920 통과, 실패 0(PR #1052). | 2026-12-15 |
| 3. 실패 | 충족 | 있는 것: C2.9의 행마다 위 C2-5a 8절 표의 테스트(병합 중 예외, 명단 쓰기 실패, 병합 뒤 주회 실패, 게임 밖 실패, 상태 파일 깨짐, 쓰기 중간 실패, 패닉). 이득 계산은 위 C2-3 3절의 corpus(결과 없음 11, 드롭 없음 108, 인연 없음 65)입니다. 주회 마무리 실패는 `a_failed_finish_keeps_the_session_like_kotlin`(위 C2-3 6절)입니다. 라이브러리 없음은 `CaptureEngineAdapterTest`의 `NotPackaged`, `LoadFailed`, `Stopped`(위 C2-5b 5절)와 `aBuildWithoutTheEngineReportsItIsNotPackaged`입니다. 전투 결과 전달: 녹화 단계 열에서 주회 수집 96, 전달 8, `finish` 7, 녹화 전투 8판(KR 4, JP 4), 다름 0(위 C2-3 4절, C2-5a 9절). Kotlin 같음 테스트는 단계마다 전달된 전투 결과를 견주고(위 C2-5b 6절), 이번 녹화 8흐름에서 다름 0입니다. C2.9 마지막 행의 "대시보드와 칼데아 내보내기·동기화도 저장된 상태를 열지 못하고 같은 이유를 보임"은 `CaptureEngineReasonScreensTest`(app, Robolectric/Compose)가 고정합니다. 엔진이 `NotPackaged`, `LoadFailed("boom")`, `Stopped("retain")`, `Stopped(null)`인 네 경우마다 대시보드(저장된 상태 없음), 칼데아 내보내기(`NoSnapshot`), 칼데아 동기화 상태 줄, 로그 수집 화면(수집 중)이 같은 엔진 이유 문구를 보이고, `CaptureTracker.stateUnavailable`과 `engineUnavailable`이 엔진의 `unavailable`을 따릅니다(가드 표는 아래 "C2.9 마지막 행 테스트"). 같은 행의 "계정 카드와 위젯은 `summary.json`이라 그대로"는 `CaptureEngineSummaryReadTest`(app)가 고정합니다: 엔진 네 경우마다 저장된 `summary.json`의 값이 계정 카드와 AP 위젯에 그대로 나오고 파일 바이트도 바뀌지 않습니다. C2-5b 12절이 C2-5c에 넘긴 기기 문구 확인은, 같은 Compose 화면을 Robolectric에서 이유 네 가지로 그려 확인하는 `CaptureEngineReasonScreensTest`로 대신합니다(planner 판정, 2026-12-15). 기기와 다를 수 있는 것은 글꼴과 줄바꿈 같은 표시뿐이고, 어떤 문구가 나오는지는 같은 코드가 정합니다. 베타와 정식에는 언제나 라이브러리가 있어서(0026 D-6) 이 문구는 실사용에서 보이지 않는 것이 정상입니다. | 2026-12-15 |
| 4. 검사와 CI | 충족 | `e1e385d50`(PR #1052)의 로컬 실행: `cargo fmt --check`, `cargo clippy --workspace --all-targets -D warnings` 통과, `cargo test --workspace` 920 통과, 실패 0, 무시 8. 전체 단위 테스트 통과(app 3154 중 건너뜀 34, prefs 83, scripts 2846 중 건너뜀 8, 실패 0). PR #1052의 `Main CI` 성공(`native / rust` 작업 포함: `cargo fmt`, `clippy`, `test`, `cargo deny check`). 가드 확인: 각 단계 절의 가드 표(위 C2-0a 5절, C2-1 7절, C2-2 8절, C2-3 9절, 읽기 계량 6절, C2-4 9절, C2-5a 11절, C2-5b 9절과 13절, C2-5c 5절, Gemini 검토 반영 절), [capture-c2-speed.md](capture-c2-speed.md) 라운드 5와 6의 8절, PR #1042의 가드 표. 호스트 라이브러리 테스트는 `Main CI`에서 건너뜁니다(위 C2-5c 4절). 이 판정에서는 로컬로 돌렸습니다(1행). | 2026-12-15 |
| 5. 속도 | 충족 | 태블릿: planner 확인 실행 `20261215-050429`(PR #1038 머리 `84d1cc8c8`, HA29GCWH, 실행 전 `Asleep`, 앞 창 `null`, 배터리 27.9 °C, `nativeProbe` 3/3 통과, 차례 `kotlin, rust, engine, engine, rust, kotlin`). [capture-c2-speed.md](capture-c2-speed.md) "Gemini 검토 반영" 3절: 잰 응답 모두 엔진이 빠릅니다(합친 중앙값, 엔진 대 Kotlin 핵심: `login/top` 68.0 대 94.4, `friend/top` 217.6 대 381.4, `follower/list` 128.2 대 230.4, `home/top` 15.9 대 134.4, `battle/result` 5.9 대 191.1, 운영 모양 `battle/result` 8.3 대 210.3, `item/use` 17.3 대 129.6 ms). 운영 모양 `battle/result`의 `merge`는 3.86 / 3.88 ms로 `8bfd73c25`의 11.8~12.9 ms에서 `e4dfe2072`의 3.6~3.75 ms 크기로 돌아왔습니다(H). 저장은 엔진 2.92~3.17 대 Kotlin 핵심 4.68~4.82 ms로 빠르고, 데운 시작·끝(`scriptWarmBare`)은 느리지 않습니다(`outsideScriptStart` 범위가 겹침, `startRun`과 `finishRun`은 엔진이 빠르거나 같음). 데우지 않은 `script`는 엔진이 느립니다(`outsideScriptStart` 11.7~12.2 대 6.1~6.4 ms 등). 라운드 4의 9절과 같은 갈래이고 그 판정과 가정(3라운드 5의 1, 엔진 차례의 낮은 CPU 주파수; 운영에서 이 상태를 만나는지는 재지 않음)을 그대로 씁니다. 멈춤 조건: 라운드 7의 6절(PR #1035)에서 잰 응답 모두에서 닿았고, planner가 그 판정을 받아 C2-5s를 7라운드로 끝냈습니다(같은 절의 "planner 판정", 소유자 2026-12-15). **태블릿에서 다시 재지 않은 `84d1cc8c8` 뒤의 변경**: 357c5895c(테스트만); PR #1042(엔진 길의 일별 요약. 저장 뒤 요약 스레드가 상태 파일을 다시 읽고, PC에서 `login/top` 크기 읽기 23~25 ms와 행 쓰기 6~7 ms가 모두 응답 스레드 밖에서 듭니다. 저장이 기다리는 것은 다른 게임 날짜의 읽기가 아직 남았을 때뿐입니다); PR #1052(`main` 합침, 캡처를 건드리지 않음). 이 변경의 실기기 확인은 기준 6이 맡습니다. | 2026-12-15 |
| 6. 베타 실사용 | 설계상 대기 | 소유자가 베타에서 KR과 JP의 캡처를 켜고 쓴 뒤 확인합니다(계정 카드, 대시보드, 칼데아 내보내기, 친구 명단, 주회 이득, 게임 밖 로그 이상 없음, 버린 응답 수 불변, 네이티브 크래시 0). `main`에 들어간 뒤 1.8.6-beta.1에서 하는 일이라 설계 4장 C2-6이 맡습니다(설계 C-1, 소유자 2026-12-15). | - |
| 7. APK 크기 | 충족 | 아래 "APK 크기". | 2026-12-15 |

### C2.9 마지막 행 테스트

- 파일: `app/src/test/java/io/github/fate_grand_automata/ui/CaptureEngineReasonScreensTest.kt`(Robolectric, Compose, `ko`).
- 엔진 네 경우는 `FakeEngineNative`로 만듭니다: `NotPackaged`는 라이브러리 없는 빌드(`CaptureEngine(false, …)`), `LoadFailed("boom")`은 `loadLibrary`가 실패를 돌려줌, `Stopped("retain")`은 호출이 102를 받고 `status`가 `"unavailable":"retain"`을 줌, `Stopped(null)`은 호출이 102를 받고 `status`도 한 바이트 실패 코드(100, 패닉)를 줌. 각 경우를 `CaptureTracker.core`에 넣고 화면을 그립니다.
- 대시보드, 칼데아 내보내기, 칼데아 동기화는 `capture_state_engine_unavailable` 다음 줄에 엔진 이유를, 로그 수집 화면은 엔진 이유를 보이는지 확인합니다.

| 테스트 | 끈 줄 | 끈 뒤 결과 |
|---|---|---|
| `theDashboardWithoutStateShowsTheEngineReason` | `AccountDashboardScreen.kt`의 `capturedStateUnavailable(it)`를 `null`로 | 실패(`assertExists`) |
| `theChaldeaExportWithoutASnapshotShowsTheEngineReason` | `ChaldeaExportAction.kt`의 `NoSnapshot` 엔진 이유를 `null`로 | 실패(`assertExists`) |
| `theChaldeaSyncStatusShowsTheEngineReason` | `ChaldeaSyncSection.kt`의 `ui.engine?.let { return listOf(capturedStateUnavailable(it)) }`를 빈 블록으로 | 실패(`assertExists`) |
| `theLogCollectionScreenShowsTheEngineReasonWhileRunning` | `GainsTrackerScreen.kt`의 엔진 이유 `Text`를 그리지 않게 | 실패(`assertExists`) |
| `theTrackerReportsTheEngineReasonForTheSavedStateAndForRecording` | `CaptureTracker.stateUnavailable`을 `stateReadable`만 보게 | 실패(`expected:<NotPackaged> but was:<null>`) |
| `theLogCollectionScreenShowsTheEngineReasonWhileRunning`(`Stopped(null)` 경우) | `CaptureEngineReason.kt`의 `capture_engine_stopped_unknown`을 빈 문자열로 | 실패(`assertExists`) |

- 줄을 되돌린 뒤 다섯 테스트 모두 통과합니다.
- 이미 있던 엔진 테스트: `CaptureEngineAdapterTest.aBuildWithoutTheEngineReportsItIsNotPackaged`(`CaptureTracker.engineUnavailable`), `codeUnavailableStopsWithTheCallKindFromStatus`, `RustCaptureParserTest`의 `NotPackaged`. `CaptureTracker.stateUnavailable`을 직접 본 테스트는 이 PR 전에 없었습니다.
- 계정 카드와 위젯: `app/src/test/java/io/github/fate_grand_automata/capture/CaptureEngineSummaryReadTest.kt`(Robolectric, Compose).
  - `summary.json`을 읽는 곳은 `CaptureAccounts.load`(계정 폴더마다 `summary.json`을 색인 `index`에 넣음) 하나이고, 화면은 그 색인을 `CaptureAccounts.accounts(now)` → `CaptureTracker.accountSummaries(now)`로 받습니다.
  - 계정 카드: 홈의 `rememberCaptureMain`이 `CaptureTracker.init` 뒤 `accountSummaries(now)`를 `profiles`로 넘기고 `CaptureProfileRow`/`CaptureProfileCard`가 그립니다. 테스트 `theAccountCardsShowTheSavedSummaryWhileTheEngineIsUnavailable`는 엔진 네 경우마다 `CaptureTracker.core`에 엔진을 넣고 `initAt`(앱의 `init`과 같은 길) 뒤 `accountSummaries(now)`가 저장된 값과 같은 `CaptureAccount`이고, `CaptureProfileRow`에 `AP 85 / 142`와 `KR`이 나오며, `summary.json` 바이트가 그대로인지 봅니다.
  - AP 위젯: `loadApWidgetState`가 `CaptureTracker.initSummaries`(색인만, `migrateLegacy = false`) 뒤 `accountSummaries(now)`로 `apWidgetState`를 만듭니다. 테스트 `theApWidgetShowsTheSavedSummaryWhileTheEngineIsUnavailable`는 엔진 네 경우마다 `CertStore.directory`의 `summary.json`에서 `ApWidgetState.Data`(이름, AP 85/142, 가득 찰 시각, 데이터 시각, 서버)가 나오고 파일 바이트가 그대로인지 봅니다.
  - 엔진 상태가 카드나 위젯 값에 닿는 경로는 찾지 못했고, 테스트는 바꾸지 않은 코드에서 통과합니다.
  - 가드 확인은 지키는 줄이 없으므로 **깨뜨리는 줄**을 넣어 했습니다(넣고 돌려 실패를 본 뒤 지움).

| 넣은 깨뜨리는 줄 | 돌린 테스트 | 결과 |
|---|---|---|
| `CaptureAccounts.load`: 엔진을 쓸 수 없으면 읽은 `summary.json`을 버림(`?.takeIf { engine?.unavailable?.value == null }`) | 두 테스트 | 둘 다 실패(카드 `but was:<[]>`, 위젯 `but was:<NoData>`) |
| `CaptureTracker.accountSummaries`: 엔진을 쓸 수 없으면 빈 목록 | 두 테스트 | 둘 다 실패(같은 메시지) |
| `loadApWidgetState`: 엔진을 쓸 수 없으면 `NoData` | 위젯 테스트 | 실패(`but was:<NoData>`) |
| `CaptureProfileRow`: 엔진을 쓸 수 없으면 아무것도 그리지 않음 | 카드 테스트 | 실패(`assertExists`) |

- 기기 문구 확인: C2-5b 12절이 C2-5c에 넘긴 기기 문구 확인은, 같은 Compose 화면을 Robolectric에서 이유 네 가지로 그려 확인하는 `CaptureEngineReasonScreensTest`로 대신합니다(planner 판정, 2026-12-15). 기기와 다를 수 있는 것은 글꼴과 줄바꿈 같은 표시뿐이고, 어떤 문구가 나오는지는 같은 코드가 정합니다. 베타와 정식에는 언제나 라이브러리가 있어서(0026 D-6) 이 문구는 실사용에서 보이지 않는 것이 정상입니다.

### 같음 다시 실행

- 호스트 라이브러리: `cargo build -p fga-ffi --release`(`CARGO_TARGET_DIR`는 작업 트리 안의 `native/target`). `fga_ffi.dll` 24,910,848 바이트.
- 1차(`FGA_C2_ENGINE_LIB`만): `:app:testCiUnitTest --tests '*CaptureEngineEqualityTest' --tests '*CaptureEngineDailySummaryTest' --tests '*CaptureEngineConcurrencyTest'`. 모두 통과, 실패 0.
  - `CaptureEngineEqualityTest` 6개 중 4개가 돌고 녹화 흐름 2개는 건너뜀.
  - 합성: 16흐름, 283단계, 응답 97, 다름 0, 전환 횟수 다름 0. 빠른 답을 끈 것도 같습니다.
  - 큰 서번트 표: 2회(스위치 끔과 켬), 56단계, 응답 22, 다름 0.
  - 색인 대 정확: 17흐름, 311단계, 응답 108, 다름 0.
  - `CaptureEngineDailySummaryTest` 8개 중 7개 통과(녹화 흐름 1개 건너뜀), `CaptureEngineConcurrencyTest` 1개 통과.
- 2차(`FGA_CAPTURE_SAMPLES=build/captures/c1`도 줌): 녹화 흐름 테스트만 따로 돌렸습니다(`--tests '*CaptureEngineEqualityTest.recordedFlows*'`). 테스트 힙은 바꾸지 않았고, 모자라지 않았습니다.
  - 녹화: 8흐름, 518단계, 응답 190, 다름 0, 전환 횟수 다름 0. 빠른 답을 끈 것도 같습니다.
  - 같은 설정으로 `CaptureEngineDailySummaryTest` 8개 모두 통과(녹화 흐름의 저장 시각 테스트 포함).
- 녹화 흐름 수: 앞 기록(C2-5b, PR #1042)은 7흐름 479단계입니다. 이번에는 8흐름 518단계입니다. `build/captures/c1` 아래 폴더 수와 날짜만 세었고, 2026-12-15 날짜의 폴더가 하나 있습니다. 녹화 내용은 열거나 출력하지 않았습니다.

### APK 크기

- 같은 명령으로 `main` `582a6a5d6`과 `rust` `e1e385d50`을 빌드했습니다. APK는 `build/apk-c2/`에만 둡니다(커밋하지 않음).
  - 명령: `./gradlew.bat :app:assembleCi -Pfga.native=true -Pfga.ocr.model=<PP-OCRv6_rec_small.onnx> -Pfga.ocr.model.kr=<korean_PP-OCRv5_rec_mobile.onnx>`

| | `main` `582a6a5d6` | `rust` `e1e385d50` | 차이 |
|---|---:|---:|---:|
| APK | 125,536,890 B | 126,802,554 B | +1,265,664 B |
| `lib/arm64-v8a/libfga_ffi.so` | 17,226,616 B | 17,956,304 B | +729,688 B |
| `lib/armeabi-v7a/libfga_ffi.so` | 10,519,072 B | 11,044,104 B | +525,032 B |

- 두 `.so`는 APK 안에서 압축되지 않은 채(저장 크기 = 원래 크기) 들어 있습니다.
- C1의 표(`capture-c1.md` "APK 크기")는 다른 `main`과 다른 `rust`를 견준 다른 측정입니다.
