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
