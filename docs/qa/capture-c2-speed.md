# 캡처 C2 속도 기록

설계 [0027](../design/0027-capture-rust.md)의 C2.7(속도)과 C2.8(메모리와 한도)의 숫자를 모읍니다. 이슈 #952.

- C2-0에서 지금 Kotlin의 기준값을 잽니다(이 문서의 "기준값").
- C2-5와 C2-5s의 라운드 표는 아래 "라운드" 절에 차례로 더합니다.

## 측정 방법

- 프로브: `captureStateTiming` (`app/src/androidTest/java/io/github/fate_grand_automata/qa/suites/CaptureStateProbeCase.kt`).
- 명령: `py -3 -I tools/device-qa/run.py --serial HA29GCWH --native --suite nativeProbe --cases docs/reference-images/cases/captureProbe.json`
- 결과 JSON은 `build/device-qa/<시각>/report-nativeProbe.json`에 남고, 모드마다 `FgaCaptureProbe` 태그로 logcat에도 찍힙니다.
- 본문은 모두 합성입니다. 계정 정보는 없습니다.
  - `login/top` 약 5 MB(행 26,500), `friend/top` 약 13 MB(서포트 6,000), `follower/list`(20명), 작은 `home/top`, 주회 중 `battle/result`, 전투 스크립트 밖 `item/use`(게임 밖 기록).
- 숫자는 한 번 데운 뒤 5회 중앙값(ms)입니다.
- 응답 처리 전체(`total`)는 `CaptureTracker.onGameResponse` 호출 하나의 시간입니다. 연결 스레드가 붙잡히는 시간입니다.
  - 매회 앞에서 캡처 폴더의 파일 쓰기가 끝날 때까지 기다립니다.
- `parse`는 같은 본문을 해석기만으로 다시 잰 값입니다. `rest`는 `total` 중앙값에서 `parse` 중앙값을 뺀 값입니다.
- 단계 열(`merge`, `roster`, `gains`, `capturedBattle`, `delta`)은 그 단계 함수만 따로 잰 값입니다.
- 해석기 모드
  - `kotlin`: 지금 Kotlin 해석기와 지금 Kotlin 반영입니다. **기준값은 이 열입니다**(완료 기준 5의 "지금 Kotlin").
  - `rust`: C1 해석기(Rust)와 지금 Kotlin 반영입니다. 참고용입니다.

## 기준값 (C2-0, 2026-12-09)

- 기기: 태블릿 HA29GCWH(TB322FC, arm64-v8a). 화면이 꺼진 유휴 상태에서 돌렸습니다.
- 베타 캡처는 켜 둔 채로 쟀습니다(소유자 2026-12-09, "그대로 측정").
- 빌드: PR #961 머리 `eb8a4312b`(`rust` 위 프로브 수정).
- 결과: `nativeProbe` 3/3 통과, `captureStateTiming` 283,753 ms, `engineMeasured=true`.

### 1. 응답 처리 전체 (C2.7의 1)

| 응답 | 풀린 바이트 | kotlin total | kotlin parse | kotlin rest | rust total | rust parse |
|---|---:|---:|---:|---:|---:|---:|
| `login/top` | 4,958,302 | 89.19 | 77.53 | 11.66 | 95.90 | 71.53 |
| `friend/top` | 13,014,183 | 379.51 | 347.67 | 31.84 | 492.92 | 229.92 |
| `follower/list` | 42,730 | 243.22 | 0.49 | 242.73 | 235.16 | 0.65 |
| `home/top`(작은 응답) | 871 | 138.90 | 0.07 | 138.83 | 145.03 | 0.05 |
| `battle/result`(주회 중) | 11,168 | 197.76 | 0.20 | 197.56 | 199.46 | 0.27 |
| `item/use`(게임 밖) | 903 | 128.68 | 0.07 | 128.61 | 130.25 | 0.05 |

### 2. 단계별 (따로 잰 값)

| 응답 | 단계 | kotlin | rust 모드 |
|---|---|---:|---:|
| `login/top` | merge | 0.03 | 0.03 |
| `friend/top` | roster | 143.75 | 144.22 |
| `follower/list` | roster | 0.53 | 0.52 |
| `home/top` | merge | 0.06 | 0.04 |
| `battle/result` | merge | 60.89 | 59.04 |
| `battle/result` | gains | 54.15 | 59.75 |
| `battle/result` | capturedBattle | 57.39 | 61.32 |
| `item/use` | delta | 108.97 | 113.96 |
| `item/use` | merge | 0.10 | 0.10 |

### 3. 저장 한 번 (C2.7의 2)

| 항목 | kotlin | rust 모드 |
|---|---:|---:|
| `save`(상태 4,958,349 바이트) | 4.81 | 4.81 |
| 상태 텍스트 만들기(`writeTo`) | 5.91 | 5.55 |

### 4. 스크립트 시작과 끝 (C2.7의 3)

| 항목 | kotlin | rust 모드 |
|---|---:|---:|
| `outsideScriptStart` | 6.79 | 7.04 |
| `startRun` | 0.30 | 0.29 |
| `finishRun` | 0.23 | 0.23 |

### 5. 읽는 법과 C2에 넘길 것

- **작은 응답도 130~245 ms 걸리고, 해석은 1 ms가 안 됩니다.** 나머지는 반영 쪽 일입니다.
  - 단계 열에서 보이는 큰 몫: 게임 밖 응답의 `AccountDelta.between` 약 109 ms, 주회 중 `battle/result`의 병합·`BattleGains`·`CapturedBattle`이 각각 약 55~60 ms.
  - 모두 5 MB급 상태를 훑는 일이고, C2가 Rust로 옮기는 부분입니다. C2-5s 첫 라운드의 후보입니다.
- **`rest`는 두 중앙값의 차이라서 해석 시간이 흔들리면 틀립니다.**
  - `friend/top`의 kotlin `parse` 다섯 값이 116, 348, 125, 395, 372 ms로 두 무리로 갈렸고(GC로 보임), 그래서 kotlin `rest`가 31.84 ms로 roster 단계 하나(143.75 ms)보다도 작게 나왔습니다. 이 칸은 믿지 않습니다.
  - C2-5와 C2-5s의 프로브는 한 호출 안에서 단계별 시간을 재야 합니다(C2.7 라운드의 1). C2-5 프롬프트에 넣습니다.
- **C1 해석기만 바꿔서는 응답 처리 전체가 빨라지지 않습니다.**
  - `login/top`은 해석이 77.53 → 71.53 ms로 줄었지만 전체는 89.19 → 95.90 ms입니다. Rust 답을 Kotlin 객체로 푸는 시간이 `rest`로 갑니다(`captureParseTiming`의 `replyDecode` 중앙값 25.82 ms).
  - 완료 기준 5는 반영까지 Rust로 옮긴 C2-5에서 잽니다.
- 저장(4.81 ms)과 시작·끝(7 ms 아래)은 응답 처리보다 훨씬 작습니다. "느리지 않음" 최저선을 지키는 쪽입니다.

### 6. MuMu 참고 (기준값 아님)

- 프로브 수정을 먼저 MuMu `127.0.0.1:16416`(SM_A528B, x86_64에서 arm64를 번역 실행)에서 확인했습니다. 3/3 통과, 285,211 ms.
- 번역 실행이라 속도 기준으로 쓰지 않습니다. 방향만 같습니다: kotlin `login/top` 88.22, `friend/top` 394.36, `battle/result` 183.72, `item/use` 125.31 ms.

## 상태 크기 (C2.8)

바이트 수만 적습니다.

| 출처 | 계정 상태 파일 | 서포트 명단 파일 | 캡처 파일 합계 |
|---|---:|---:|---:|
| 프로브 합성 상태 | 4,958,349 | 9,006,036 | 13,965,253 |
| 소유자 녹화 재생, KR 최대(5개 흐름) | 4,854,654 | 866,290 | 7,110,661 |
| 소유자 녹화 재생, JP 최대(2개 흐름) | 5,273,646 | 1,424,763 | 8,770,203 |

- 녹화 재생 숫자는 C2-0a 하네스가 C1 녹화로 만든 단계별 golden(로컬 `build/c2-goldens/recorded/`, 커밋하지 않음)에서 각 단계의 파일 길이 중 최대입니다.
- 합성 상태는 실제 상태와 같은 크기대입니다. 합성 `friend/top`의 명단은 실제보다 6~10배 커서 명단 쪽은 실제보다 무겁게 잽니다.
- **상한 결정**: 계정 하나의 표 텍스트 상한은 출발점 64 MB 그대로 둡니다.
  - 실제 상태 최대 5,273,646 바이트의 약 12배이고, 응답 하나의 풀린 크기 한도 32 MB의 두 배입니다. 실제 상태가 닿지 않을 값이라는 C2.8의 조건에 맞습니다.

## 라운드

(C2-5부터 더합니다.)

## PC (C2-1)

- 날짜 2026-12-09, 소유자 PC(Windows 11), JDK 21, Rust `--release`.
- 같은 합성 본문과 상태(4,958,349 바이트)를 Kotlin과 Rust가 같이 씁니다. Kotlin `CaptureC2PcSpeedTest`가 본문과 상태를 쓰고 자기 시간을 재며, Rust `c2_speed`가 같은 파일로 잽니다.
- 5회 데운 뒤 5회 중앙값(ms). 기기 기준값이 아니라 C2-1 완료 기준(PC에서 Rust가 어느 줄에서도 느리지 않음)의 확인입니다.

| 측정 | Kotlin | Rust |
|---|---:|---:|
| 병합 `login/top`, 상태 없음 위에 | 0.093 | 0.000 |
| 병합 `home/top`, 5 MB 상태 위에 | 0.124 | 0.003 |
| 병합 `battle/result`, 5 MB 상태 위에 | 49.815 | 5.429 |
| 병합 `item/use`, 5 MB 상태 위에 | 0.022 | 0.003 |
| `account-state.json` 쓰기 | 6.157 | 2.483 |
| `account-state.json` 읽기 | 28.537 | 11.068 (정확한 길만: 30.468) |
| `AccountSummary` | 0.015 | 0.001 |

- 읽기는 정확한 길(C1 테이프 해석)만 쓰면 Kotlin보다 느려서(30.47 대 28.54 ms) 정규 텍스트 빠른 길을 더했습니다. 앱이 쓴 파일은 늘 빠른 길을 탑니다.

## PC (C2-2)

- 날짜 2026-12-09, 소유자 PC(Windows 11), JDK 21, Rust `--release`. 아래 값은 해석 때 추출에 계량기(`Meter`, 64 MiB 한도)를 넣은 뒤의 코드로 잰 것입니다.
- 본문: `friend/top` 친구 6,000명(13,014,183 바이트, `CaptureTimingBodies.friendTop(6000)`과 같은 모양), 이것으로 만든 `friends.json` 9,006,036 바이트, `follower/list` 지원 20명(42,735 바이트, 모두 명단에 있는 친구). 해석 때 뽑은 입력의 힙은 `friend/top` 10,805,592 바이트, `follower/list` 43,980 바이트입니다.
- Kotlin `CaptureC2FriendSpeedTest`(앱 테스트, `FGA_C2_SPEED_OUT`)가 본문과 `friends.json`, 병합 뒤 명단을 쓰고 자기 시간을 잽니다. Rust `c2_speed`의 `rust_friend_times_on_the_pc`(`#[ignore]`, `FGA_C2_SPEED_DIR`)가 같은 파일로 재고, 만든 `friends.json`과 병합 뒤 명단이 Kotlin 파일과 바이트로 같은지 먼저 확인합니다.
- 5회 데운 뒤 5회 중앙값(ms). 두 쪽을 번갈아 두 번씩 돌렸습니다. 배수는 Kotlin ÷ Rust(1회째끼리, 2회째끼리)이고, 1보다 작으면 Rust가 느린 것입니다. 이번 측정 때 PC에 다른 일이 돌고 있어 Kotlin 값이 앞선 측정(아래)보다 크게 나왔습니다.

| 측정 | Kotlin 1 | Kotlin 2 | Rust 1 | Rust 2 | 배수 1 | 배수 2 |
|---|---:|---:|---:|---:|---:|---:|
| `friend/top` 해석과 사실 | 159.684 | 164.153 | 95.980 | 96.158 | 1.66 | 1.71 |
| `friend/top` 명단, 명단 없음에서 | 54.741 | 70.257 | 0.046 | 0.046 | 1190 | 1527 |
| `friend/top` 명단, 같은 6,000명 명단에서(바뀜 없음) | 59.404 | 74.372 | 0.726 | 0.805 | 81.8 | 92.4 |
| `friends.json` 쓰기(임시 파일, 이름 바꾸기) | 49.115 | 55.777 | 9.674 | 9.686 | 5.08 | 5.76 |
| 친구 필드 진단(만들고 쓰기) | 12.500 | 15.945 | 0.815 | 0.760 | 15.3 | 21.0 |
| `friend/top` 전체, 명단 없음 | 323.975 | 320.752 | 104.836 | 109.798 | 3.09 | 2.92 |
| `follower/list` 해석과 사실 | 0.483 | **0.212** | 0.238 | **0.242** | 2.03 | 0.88 |
| `follower/list`, 6,000명 명단에 병합 | 0.693 | 0.495 | 0.154 | 0.157 | 4.50 | 3.15 |
| `follower/list` 전체(해석, 병합, 쓰기, 진단) | 45.537 | 59.692 | 11.020 | 11.929 | 4.13 | 5.00 |

- 표의 "해석과 사실"은 두 쪽이 하는 일이 다릅니다. Rust는 해석 때 명단 입력(`FriendInput`)과 진단 재료까지 뽑아 두고(테이프는 해석 뒤 버려짐) 명단 갱신은 그것만 씁니다. Kotlin은 해석 때 JSON 트리만 만들고, 같은 일을 갱신(`FriendRoster.update`)과 `recordFriendFields`에서 트리를 다시 훑으며 합니다.
- 그래서 `follower/list` 해석 줄은 Rust가 Kotlin보다 느립니다(굵은 값: Kotlin 2회째 0.212 대 Rust 0.242. Kotlin 1회째 0.483은 다른 일의 영향으로 보입니다). 앞선 측정에서도 Kotlin 0.189/0.201, Rust 0.223으로 같았습니다. 요구(어느 줄에서도 느리지 않음)에 맞지 않아 숫자를 그대로 적습니다. 같은 일을 묶은 해석과 병합의 합은 Rust 0.392/0.399, Kotlin 1.176/0.707입니다. 전체 줄의 배수는 `friend/top` 3.09/2.92배, `follower/list` 4.13/5.00배입니다.
- 계량기를 넣기 전 같은 PC의 앞선 측정(Kotlin 118.358/138.513, Rust 88.636 등)과 비교하면 Rust `friend/top` 해석이 약 7 ms(8%), `follower/list` 해석이 약 0.015 ms 늘었습니다.
- 처음 잰 Rust는 `follower/list` 병합이 15.488 ms, 전체가 55.333 ms로 Kotlin보다 느렸습니다. 갱신마다 명단 전체를 직렬화해 크기를 셌기 때문입니다. 친구마다 쓴 길이를 만들 때 한 번 세어 두도록 바꾸고(`RosterEntry::new`), 숫자 쓰기에서 문자열 할당을 없애 고쳤습니다.
- 2차 수정에서 진단 바이트를 정확한 길이로 먼저 세고 한도로 막게 바꾼 뒤 Rust 진단 줄을 다시 쟀습니다: 0.769/0.828 ms로 위 표(0.815/0.760)와 같은 범위입니다. `friend/top` 전체는 100.235/99.606, `follower/list` 해석은 0.232/0.234, `follower/list` 전체는 10.923/10.177 ms였습니다.

## PC (C2-3)

- 날짜 2026-12-09, 소유자 PC(Windows 11), JDK 21, Rust `--release`. 태블릿은 재지 않았습니다(기기 작업 없음).
- 상태: `login/top` 행 26,500(`CaptureTimingBodies.login(26_500)`과 같은 모양)을 반영한 4,958,349 바이트. 본문:
  - `probe`: 태블릿 프로브와 같은 `battle/result`(`CaptureTimingBodies.battleResult(60)`, 드롭 60행, 덱 6행). 덱이 6행이라 `CapturedBattle`의 인연 줄은 없음(1~5행만 셈)이고, `cache.updated`에 `userSvtCollection`이 없어 인연 계산도 없습니다.
  - `bond`: 같은 모양에 덱 5행을 `userSvt` 표의 맨 끝 5행(`userSvtId` 31,496~31,500, `svtId` 없음, `oldUserSvt` 없음)으로 바꾸고 `userSvtCollection` 갱신을 넣은 본문. 두 쪽 모두 26,500행 `userSvt`에서 서번트를 찾아야 합니다(가장 나쁜 경우).
  - `setup`: `battle/setup`(전투 행 1개, 덱 6행, `userQuest` 1행).
- Kotlin `CaptureC2BattleSpeedTest`(앱 테스트, `FGA_C2_SPEED_OUT`)가 본문, 상태, Kotlin 값(`BattleGains`, `CapturedBattle`, 10전투 `finish`, 저장 요약, 전투 상세 바이트)을 쓰고 자기 시간을 잽니다. Rust `c2_speed`의 `rust_battle_times_on_the_pc`(`#[ignore]`, `FGA_C2_SPEED_DIR`)가 같은 파일을 읽어 값이 Kotlin과 바이트로 같은지 먼저 확인하고 잽니다.
- 20회 데운 뒤 5회 중앙값(ms). 두 쪽을 번갈아 두 번씩 돌렸습니다. 배수는 Kotlin ÷ Rust(1회째끼리, 2회째끼리)이고, 1보다 작으면 Rust가 느린 것입니다. Rust 값 0.0001~0.0004는 출력 자릿수(0.0001 ms)에 걸린 값이라 배수는 어림입니다.
- 단계는 따로 잰 값이고, `total`은 한 덩어리로 잰 값입니다.
  - `battle/result` `total`: 해석 → 병합 → 주회 세션 수집(`BattleGains`와 run 추가) → 전달 조건과 `CapturedBattle`. Kotlin은 `CaptureRunSession.collect`와 `CapturedBattle.parse`, Rust는 `RunSession::respond`.
  - `setup` `total`: 해석 → 병합 → 주회 세션 수집(퀘스트 id).
  - `run add`: 9전투 run에 10번째를 더함(Rust는 더한 뒤 빼서 매회 같은 크기).
  - `finish`: 10전투 run의 `finish`. "battle log bytes"는 `finish` 뒤 `withRunCount(10).summarized()`의 JSON과 전투 상세 목록의 JSON까지.

| 측정 | Kotlin 1 | Kotlin 2 | Rust 1 | Rust 2 | 배수 1 | 배수 2 |
|---|---:|---:|---:|---:|---:|---:|
| `probe` 해석 | 0.1043 | 0.1541 | 0.0766 | 0.0794 | 1.36 | 1.94 |
| `probe` 병합 | 47.0859 | 40.0857 | 5.9391 | 6.7591 | 7.93 | 5.93 |
| `probe` `BattleGains` | 31.6942 | 30.8964 | 0.0004 | 0.0003 | 약 8×10⁴ | 약 1×10⁵ |
| `probe` `CapturedBattle` | 31.3853 | 29.9067 | <0.0001 | <0.0001 | >3×10⁵ | >2×10⁵ |
| `probe` run 추가 | 0.0007 | 0.0007 | 0.0002 | 0.0002 | 약 3.5 | 약 3.5 |
| **`probe` 전체** | **103.5104** | **108.5821** | **5.8872** | **6.5859** | **17.58** | **16.49** |
| `bond` 해석 | 0.0857 | 0.0845 | 0.0736 | 0.0770 | 1.16 | 1.10 |
| `bond` 병합 | 32.8135 | 36.4626 | 5.9023 | 6.4198 | 5.56 | 5.68 |
| `bond` `BattleGains` | 65.9732 | 53.5248 | 6.6161 | 6.7323 | 9.97 | 7.95 |
| `bond` `CapturedBattle` | 65.1794 | 62.7154 | 6.6357 | 7.0585 | 9.82 | 8.89 |
| `bond` run 추가 | 0.0008 | 0.0006 | 0.0001 | 0.0001 | 약 8 | 약 6 |
| **`bond` 전체** | **168.2584** | **157.3570** | **20.6358** | **20.0075** | **8.15** | **7.86** |
| `setup` 해석 | 0.0214 | 0.0211 | 0.0151 | 0.0143 | 1.42 | 1.48 |
| `setup` 병합 | 0.0066 | 0.0062 | 0.0013 | 0.0016 | 5.08 | 3.87 |
| `setup` 주회 세션 | 0.0022 | 0.0023 | 0.0001 | 0.0001 | 약 22 | 약 23 |
| **`setup` 전체** | **0.0261** | **0.0227** | **0.0136** | **0.0175** | **1.92** | **1.30** |
| `finish`, 10전투 | 0.2131 | 0.2189 | 0.0217 | 0.0220 | 9.82 | 9.95 |
| `finish`, 10전투와 전투 기록 바이트 | 0.4283 | 0.3890 | 0.0368 | 0.0374 | 11.64 | 10.40 |

- 판정: PC에서는 `battle/result` 전체 길(해석, 병합, `BattleGains`, `CapturedBattle`, run 추가)에서 Rust가 빠릅니다. 위 표의 어느 줄에서도 Rust가 느리지 않았습니다.
- 다만 같은 테스트를 처음 한 번 돌렸을 때(소수 셋째 자리 출력) `setup` 해석이 Kotlin 0.013, Rust 0.014 ms로 Rust가 0.001 ms 느렸습니다. 위 두 번(0.0214/0.0211 대 0.0151/0.0143)과 어긋나는, 1 KB 본문에서 잡음 크기의 차이입니다. 숫자를 그대로 적습니다. 해석은 C1 코드이고 이번 단계에서 바꾸지 않았습니다.
- `probe`의 `BattleGains`와 `CapturedBattle`이 거의 0인 까닭: Kotlin은 이전 상태의 `userSvt` 26,500행(과 `userSvtStorage`)을 먼저 모두 객체로 풀어 둡니다. `BattleGains`는 덱이 있을 때(`BattleGains.kt:86-88`), `CapturedBattle`은 늘(`CapturedBattle.kt:42-44`) 그렇습니다. Rust는 덱의 서번트를 행에 든 `svtId`, 설정 덱, `userSvt` 순으로 찾되 필요할 때만 찾고, 찾으면 멈춥니다. `probe`에는 새 인연 행이 없고(`BattleGains`) 자기 덱이 6행이라(`CapturedBattle`은 1~5행일 때만 찾음) 찾을 일이 없습니다. 값은 corpus와 이 측정의 바이트 비교에서 Kotlin과 같습니다. `bond`는 표 끝까지 훑는 경우이고, 이때도 8~10배 빠릅니다.
- C1 기준(태블릿, `battle/result` Rust 경로 합계 0.32 ms 대 지금 Kotlin 0.27 ms, 소유자 2026-12-07 "C2로 넘기기")과의 관계: 그 0.32 ms는 C1 해석과 Kotlin이 결과를 다시 읽는 시간(0.184 ms)의 합이었습니다. 이번 PC 표의 `probe` 해석은 Rust가 빠르고(1.36/1.94배), 전체 길은 Rust 5.9~6.6 ms 대 Kotlin 103~109 ms입니다. 태블릿에서의 판정은 JNI가 붙는 C2-5 라운드에서 합니다.
- 해석에서 뽑아 두는 전투 입력의 힙(`BattleRead::held_bytes`): 이 본문 크기에서는 수 KB입니다. 부풀리는 본문(덱 원소 `0` 130만 개, 2,600,155 바이트)은 한도 없이 117,440,512 바이트까지 커지고, 기본 한도에서 거절됩니다(`c2_battles`의 `an_amplifying_battle_result_is_refused_before_the_limit_and_keeps_its_state_and_facts`).

## PC (C2-4)

- 날짜 2026-12-09, 소유자 PC(Windows 11), JDK 21, Rust `--release`. 태블릿은 재지 않았습니다(기기 작업 없음).
- 상태: `login/top` 행 26,500(`CaptureStateProbeCase.kt`, `CaptureTimingBodies.login(26_500)`과 같은 모양)을 반영한 4,958,425 바이트. 기간 파일은 이 상태 위에서 연 기간 하나와 그 기준선(`userGame`, `tblUserGame`, `userItem`, `userSvt`)으로 4,958,580 바이트입니다.
- 본문:
  - `item`: 전투 스크립트 밖 `item/use`(`userItem` 1행 갱신). 카드 표는 바뀌지 않습니다.
  - `card`: `gacha/draw`(`userSvt`에 행 1개 더함). 카드 수가 바뀌어 두 쪽 모두 `userSvt` 26,500행을 셉니다.
  - `login`: 보상(`addFriendPoint` 30)이 있는 `login/top`. 기간은 전날 23:00(KST)에 열렸고 로그인은 다음 날 05:00라 게임 날이 바뀝니다. 닫기 → 체크포인트 → 보상 기록이 차례로 일어납니다.
  - `load`: 위 기간 파일 하나를 읽는 앱 시작.
- Kotlin `CaptureC2OutsideSpeedTest`(앱 테스트, `FGA_C2_SPEED_OUT`)가 상태, 본문, 기간 파일을 쓰고 자기 시간을 잽니다. Rust `c2_speed`의 `rust_outside_times_on_the_pc`(`#[ignore]`, `FGA_C2_SPEED_DIR`)가 같은 파일을 읽고, 기간 파일 바이트가 Kotlin과 같은지, `AccountDelta`(`item` 100: −1, `card` 100100: +1)와 보상 30이 같은지 먼저 확인한 뒤 잽니다.
- 20회 데운 뒤 5회 중앙값(ms). 두 쪽을 번갈아 두 번씩 돌렸습니다. 배수는 Kotlin ÷ Rust(1회째끼리, 2회째끼리)이고, 1보다 작으면 Rust가 느린 것입니다. Rust 값 0.0003~0.0039는 출력 자릿수(0.0001 ms)에 가까워 배수는 어림입니다.
- 단계는 따로 잰 값이고, `total`은 한 덩어리로 잰 값입니다.
  - `record`: 기간이 이미 열린 세션에 같은 응답을 한 번 더 넣는 `collect`(차이 계산, 기록, 공개). 파일은 쓰지 않습니다(폴더 없음).
  - `item`, `card`의 `total`: 해석 → 병합 → `collect` → 기간 파일 바이트.
  - `login`의 게임 밖: 닫기, 체크포인트, 보상 기록(`collect` 한 번). `total`은 해석 → 병합 → `collect`.
  - `load`의 `total`: 기간 파일 읽기, 같은 출처 합치기, 기준선 되돌리기. Kotlin은 `CaptureOutsideSession.load`(되돌리기 안의 요약 갱신 `touch` 포함), Rust는 `OutsideSession::load`, `restore_resource_baseline`, `AccountSummary::from`.

| 측정 | Kotlin 1 | Kotlin 2 | Rust 1 | Rust 2 | 배수 1 | 배수 2 |
|---|---:|---:|---:|---:|---:|---:|
| `item` 해석 | 0.0843 | 0.0385 | 0.0167 | 0.0049 | 5.05 | 7.86 |
| `item` 병합 | 0.0346 | 0.0315 | 0.0009 | 0.0010 | 약 38 | 약 32 |
| `item` `AccountDelta.between` | 52.7526 | 44.2770 | 0.0013 | 0.0016 | 약 4×10⁴ | 약 3×10⁴ |
| `item` `record` | 52.8980 | 49.5835 | 0.0033 | 0.0039 | 약 2×10⁴ | 약 1×10⁴ |
| `item` 기간 파일 바이트 | 4.6924 | 5.3737 | 0.6835 | 0.6785 | 6.87 | 7.92 |
| **`item` 전체** | **45.2639** | **58.8849** | **0.6622** | **0.6827** | **68.35** | **86.25** |
| `card` `AccountDelta.between` | 49.5413 | 47.7620 | 7.6663 | 7.8135 | 6.46 | 6.11 |
| **`card` 전체** | **109.5291** | **83.5980** | **14.1928** | **14.7668** | **7.72** | **5.66** |
| `login` 해석 | **31.4798** | **36.2195** | **36.1204** | **36.7795** | **0.87** | **0.98** |
| `login` 병합 | 0.0058 | 0.0059 | 0.0003 | 0.0003 | 약 19 | 약 20 |
| `login` 게임 밖(닫기, 체크포인트, 보상) | 0.1193 | 0.1231 | 0.0031 | 0.0035 | 38.48 | 35.17 |
| **`login` 전체** | **44.8526** | **36.4120** | **36.4031** | **35.8570** | **1.23** | **1.02** |
| `load` 기간 파일 읽기 | 31.0268 | 37.0726 | 30.8869 | 30.6128 | 1.00 | 1.21 |
| **`load` 전체** | **36.1099** | **29.8605** | **31.1329** | **34.9047** | **1.16** | **0.86** |

- 판정: 요구(어느 줄에서도 Rust가 느리지 않음)에 맞지 않는 줄이 있습니다. 숫자를 그대로 적습니다.
  - `login` 해석: 두 번 모두 Rust가 느립니다(0.87, 0.98배). 같은 입력으로 앞서 두 번 더 돌린 값(이 단계의 계량 정리 전 코드, 해석 코드는 같음)은 Kotlin 35.8602/45.0994, Rust 36.8397/36.6704였습니다. 이 줄은 C1 해석기(`fga_capture::parse_response`, 4,958,302 바이트 `login/top` 테이프 해석)의 시간이고 이번 단계에서 바꾸지 않았습니다. Rust는 36.1~36.8 ms로 고르고, Kotlin이 31.5~45.1 ms로 흔들립니다.
  - `load` 전체: 2회째만 Rust가 느립니다(29.8605 대 34.9047). Kotlin의 `load` 전체가 같은 회의 파일 읽기(37.0726)보다 짧게 나온 회이고, 1회째와 앞선 두 번(Kotlin 41.7586/38.3639, Rust 35.8876/31.7720)은 Rust가 빠릅니다. 시간 대부분은 Rust 기간 파일 읽기(30.6~32.0 ms)입니다. 이 읽기는 정확한 길(파일 전체를 C1 테이프로 해석하고, 기준선 표마다 정규 텍스트를 다시 씀, `period_file.rs`의 `read_period_with`, `d_baseline`)만 씁니다. C2-1의 `account-state.json` 읽기도 정확한 길만으로는 30.47 ms였고, 정규 텍스트 빠른 길을 더해 11.07 ms가 되었습니다. 같은 빠른 길이 기간 파일 읽기의 후보입니다. 이번 단계에서는 더하지 않았습니다(측정에 맞추어 고치지 않음).
- 두 쪽이 하는 일:
  - `item`의 `AccountDelta.between`과 `record`: Kotlin은 카드 수를 셀 때 이전, 다음 상태의 `userSvt`, `userSvtStorage`, `userCommandCode`를 모두 객체로 풀어 셉니다(`AccountDelta.kt:64-76`, `:83-84`). 이 응답은 카드 표를 바꾸지 않아 두 상태가 같은 표 텍스트를 가리킵니다. Rust는 두 쪽 표가 같은 `Arc`이거나 바이트가 같으면 세지 않습니다(`delta.rs:255-271`, 차이가 0이라 결과가 같음). 그래서 이 두 줄의 배수가 큽니다.
  - `card`: 카드 표가 바뀌어 Rust도 두 쪽 `userSvt` 26,500행을 셉니다(정규 텍스트에서 `svtId`만 읽음). 이 줄이 같은 일을 할 때의 배수(6.1~6.5배)입니다.
  - 기간 파일 바이트: Kotlin은 기준선 표 텍스트를 `JsonUnquotedLiteral`로 감싸 스트림 인코더로 씁니다(`CaptureOutsideSession.kt:36-37`). Rust는 같은 바이트를 길이를 세어 한 번 잡고 씁니다. 두 쪽 결과는 바이트로 같습니다(측정 전 확인).
  - `load` 읽기: Kotlin은 기준선 표를 `JsonElement` 트리로 풀고 `toString()`으로 다시 씁니다(`CaptureOutsideSession.kt:35`). Rust도 표를 하나도 건너뛰지 않고 테이프로 읽어 정규 텍스트로 다시 씁니다. 같은 일입니다.
