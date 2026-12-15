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
- 모드(한 번의 실행에서 같은 본문, 같은 순서로, 차례마다 새 폴더와 `CaptureTracker.init`). 차례는 `kotlin, rust, engine, engine, rust, kotlin`(ABBA)입니다. 차례마다 값이 `modes[]`에 `pass`(자리)와 `batteryTempC`(차례 시작 때 배터리 온도)와 함께 남고, `combined`가 모드마다 차례별 중앙값과 두 차례를 모은 중앙값을 줍니다. 표는 두 차례와 모은 값을 모두 적습니다. 첫 `kotlin` 차례가 C2-0의 자리입니다.
  - `kotlin`: 지금 Kotlin 해석기와 지금 Kotlin 반영입니다. **기준값은 이 열입니다**(완료 기준 5의 "지금 Kotlin").
  - `rust`: C1 해석기(Rust)와 지금 Kotlin 반영입니다. 지금 앱의 길(안정판 1.8.x)입니다.
  - `engine`(C2-5c): `CaptureCore.Engine(CaptureTracker.captureEngine)`, C2 이후 운영 길입니다. 응답은 `onGameResponse`로 보내 엔진 `parse`를 거칩니다. 엔진이 없거나 멈췄으면(`engine.unavailable`) 이유를 `skippedModes.engine`에 적고 건너뜁니다.
- 한 호출 안의 단계(`engine` 모드, 응답마다 `engineStages`): `parse`, `diagnose`, `writeDiagnostic`, `roster`, `load`, `writeRoster`, `merge`, `run`, `outside`, `effect`, `saveState`, `retain`(그 밖은 `other`), `all`은 합.

| 열 | 뜻 |
|---|---|
| `callsMedian` | 그 이름의 엔진 호출 수(응답 하나 안) |
| `jniMedianMs` | JNI 호출 시간(Rust 일 + 경계) |
| `decodeMedianMs` | Kotlin이 답을 푸는 시간 |
| `diskWaitMedianMs` | `disk.run`으로 디스크 스레드에 넘기고 기다린 시간(안쪽 JNI 제외) |

  - 중앙값은 라운드(5개)마다 합을 구한 뒤 잡습니다. 이음매는 `CaptureEngine.timer`(운영에서는 `null`)이고, 응답 하나를 재는 동안만 프로브가 설정합니다. 시간을 재는 비용(호출마다 `System.nanoTime()`과 동기화된 집계)이 `total`에 조금 들어갑니다.
  - `rust`와 `kotlin` 모드의 `stages`(`merge`, `roster` 등)는 Kotlin 단계 함수를 따로 잰 값이라 엔진 모드에는 없습니다. 엔진 모드의 `parseMedianMs`는 `engineStages.parse`의 jni+decode, `restMedianMs`는 `total - parse`입니다.
- 스크립트 시작과 끝, 저장의 단계(C2-5s-0, `engine` 모드만): 응답과 같은 모양의 `engineStages`를 이 넷에도 남깁니다.
  - `modes[].script.outsideScriptStartEngineStages`, `startRunEngineStages`, `finishRunEngineStages`, `modes[].save.engineStages`. 한 호출 이름은 `other`, `load`, `saveState` 등이고, 한 트래커 호출이 같은 이름을 두 번 부르면(`needsDisk` 뒤 `load`) `callsMedian`에 보입니다.
  - `...KotlinRestMs`(저장은 `kotlinRestMs`)는 라운드마다 `total - (모든 엔진 호출의 jni + decode + diskWait)`이고, `...KotlinRestMedianMs`는 그 라운드별 값의 중앙값입니다(중앙값끼리 빼지 않습니다). 엔진 밖 Kotlin 일(`outside-log.json` 쓰기, `execute`, `lifecycle`, `disk.run`으로 쓰는 `account.json`/`summary.json`)이 여기 들어갑니다.
  - 저장은 프로브가 `CaptureAccounts.save("7001")`을 재는 스레드에서 직접 부릅니다(스케줄러 스레드가 아님). 운영의 예약 저장은 스케줄러 스레드이지만, 같은 함수가 같은 일을 하므로 총합은 같습니다. 프로브는 일을 다른 스레드로 옮기지 않습니다.
  - `combined.engine.script`에 `...KotlinRestMs`, `combined.engine.saveStages.saveKotlinRestMs`로 두 차례를 모은 값이 있습니다.
- 재는 스레드의 CPU(C2-5s-0, 모드 전부, `login-top-5mb`와 `friend-top-13mb`의 `cpuSamples`): 재는 라운드마다 호출 직전과 직후에 `/proc/thread-self/stat` 39번째 필드(`processor`; 없으면 `/proc/self/task/<tid>/stat`)와 그 CPU의 `scaling_cur_freq`(kHz)를 `cpuBefore`, `cpuAfter`, `freqKHzBefore`, `freqKHzAfter`에 적습니다. 못 읽으면 `null`입니다. 읽기만 하고 고정하거나 바꾸지 않으며, 읽는 일은 재는 구간 밖입니다.
- 메모리(`modes[].memory.atStart`, `afterRun`): 모드마다 시작 때와 주회·스크립트까지 끝난 뒤(저장 프로브 앞)에, `gc()` 요청 후 300 ms 쉬고 세 번 읽습니다. `javaHeapBytes`(`totalMemory - freeMemory`), `pssKb`(`Debug.getPss()`), `nativeHeapBytes`(`Debug.getNativeHeapAllocatedSize()`, Rust 힙을 포함). 중앙값과 세 번의 폭(`...Spread`)을 함께 적습니다. 자바 힙은 `gc()`가 요청일 뿐이라 흔들리고(폭을 보세요), 앞 모드의 찌꺼기가 뒤 모드에 남을 수 있어 `atStart`와의 차이로 읽습니다. 별도 의존성은 없습니다.
- 호출 이름별 엔진 단계, 답을 읽은 길, 회차별 기록(스레드, CPU, 실행 대기, GC, 쓰기, `disk.run`), `saveOnDiskThread`, 같은 CPU 데우기 뒤의 `scriptWarm`과 `saveOnDiskThreadWarm`(C2-5s-3, 모드 전부): 아래 "C2-5s 라운드 3"의 2.
- 엔진 타이머 없이 같은 데우기 뒤에 잰 `scriptWarmBare`(C2-5s-4, 모드 전부, 단계마다 전체 시간만)와 `combined.<모드>.scriptWarmBare`: 아래 "C2-5s 라운드 4"의 2.
- 행이 바뀌는 `battle/result`(`battle-result-production`, C2-5s-6, 모드 전부)와 `battle-result-collecting`의 `cpuSamples`: 아래 "C2-5s 라운드 6"의 2.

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

## PC (C2-4, #971 반영 뒤)

- 날짜 2026-12-09, 같은 PC와 같은 방법(위 절). `origin/rust` `e76fb9d78`(#971 읽기 계량)을 병합하고, 기간 파일 읽기를 #971의 도우미로 바꾸고, 기록과 체크포인트가 새 기간이 다시 읽히는지(`Pending::fits_read`), 되돌리기가 되돌린 상태가 다시 읽히는지(`AccountState::fits_read`) 보게 한 뒤입니다([capture-c2.md](capture-c2.md) C2-4 10절).
- Kotlin 1 → Rust 1 → Kotlin 2 → Rust 2 순서로 번갈아 돌렸습니다. Kotlin 코드는 바뀌지 않았고 다시 잰 값입니다. 기간 파일은 4,958,580 바이트로 Kotlin과 바이트가 같았습니다(측정 전 확인).

| 측정 | Kotlin 1 | Kotlin 2 | Rust 1 | Rust 2 | 배수 1 | 배수 2 |
|---|---:|---:|---:|---:|---:|---:|
| `item` 해석 | 0.0391 | 0.0680 | 0.0083 | 0.0122 | 4.71 | 5.57 |
| `item` 병합 | 0.0316 | 0.0309 | 0.0008 | 0.0011 | 약 40 | 약 28 |
| `item` `AccountDelta.between` | 49.3638 | 41.7957 | 0.0016 | 0.0013 | 약 3×10⁴ | 약 3×10⁴ |
| `item` `record` | 53.7599 | 45.2968 | 0.0039 | 0.0038 | 약 1×10⁴ | 약 1×10⁴ |
| `item` 기간 파일 바이트 | 5.0601 | 4.7321 | 0.6572 | 0.6358 | 7.70 | 7.44 |
| **`item` 전체** | **51.3795** | **44.5010** | **0.6418** | **0.6575** | **80.06** | **67.68** |
| `card` `AccountDelta.between` | 48.0381 | 39.4525 | 6.9901 | 6.7941 | 6.87 | 5.81 |
| **`card` 전체** | **85.8206** | **79.0461** | **13.0709** | **13.3108** | **6.57** | **5.94** |
| `login` 해석 | **28.7368** | **40.7470** | **36.4300** | **35.5372** | **0.79** | **1.15** |
| `login` 병합 | 0.0059 | 0.0058 | 0.0003 | 0.0004 | 약 20 | 약 15 |
| `login` 게임 밖(닫기, 체크포인트, 보상) | 0.1223 | 0.1207 | 0.0029 | 0.0035 | 42.17 | 34.49 |
| **`login` 전체** | **27.2769** | **43.5529** | **35.2565** | **34.5898** | **0.77** | **1.26** |
| `load` 기간 파일 읽기 | 32.0478 | 32.9309 | 30.6738 | 30.9337 | 1.04 | 1.06 |
| **`load` 전체** | **34.5321** | **27.2844** | **30.4400** | **30.7850** | **1.13** | **0.89** |

- 판정: 위 절과 같은 줄이 요구(어느 줄에서도 Rust가 느리지 않음)에 맞지 않습니다. 숫자를 그대로 적습니다.
  - `login` 해석과 `login` 전체: 1회째에 Rust가 느립니다(0.79, 0.77배). 이 단계에서 바꾸지 않은 C1 해석기 시간입니다. Rust는 35.5~36.4 ms로 고르고, Kotlin은 같은 회의 다섯 번이 24.4~44.7 ms로 흔들립니다. 2회째는 Rust가 빠릅니다(1.15, 1.26배).
  - `load` 전체: 2회째만 Rust가 느립니다(0.89배). 위 절과 같이 Kotlin의 `load` 전체가 같은 회의 파일 읽기(32.9309)보다 짧게 나온 회입니다. Rust 읽기는 30.7~30.9 ms로 #971 반영 전(30.6~32.0 ms)과 같습니다.
- #971 반영으로 바뀐 줄
  - `item` `record`: 0.0033/0.0039 → 0.0039/0.0038 ms. 기록마다 `Pending::fits_read`를 셉니다. 처음 만든 셈(기준선 텍스트를 늘 UTF-8로 검사)은 0.0954 ms였고, 거친 값에서 그 검사를 빼서 이렇게 되었습니다.
  - `login` 게임 밖: 0.0031/0.0035 → 0.0029/0.0035 ms(체크포인트와 보상 기록이 각각 셈).
  - `load` 전체: 되돌린 상태의 `AccountState::fits_read`(거친 값만)를 더했습니다. 위 숫자의 흔들림 안입니다.

## PC (C2-4, 1차 검토)

- PR #972 1차 검토의 검증자가 같은 방법(위 절)으로 세 번 잰 값입니다(ms, 20회 데운 뒤 5회 중앙값). 이 표는 검증자의 숫자를 그대로 옮긴 것입니다.

| 줄 | Kotlin 1 / 2 / 3 | Rust 1 / 2 / 3 |
|---|---|---|
| `login` 해석 | 33.68 / 29.98 / 39.04 | 34.64 / 35.03 / 35.12 |
| `login` 전체 | 37.94 / 37.42 / 37.98 | 35.32 / 35.12 / 35.10 |
| `load` 읽기 | 33.81 / 44.36 / 30.99 | 30.72 / 31.50 / 31.54 |
| `load` 전체 | 28.24 / 36.91 / 36.03 | 30.52 / 31.28 / 31.11 |

- 판정
  - Kotlin의 빠른 회(약 25~27 ms)는 Rust의 고른 값보다 빠릅니다.
  - 그래서 "Rust가 느리지 않다"는 두 곳에서 맞지 않습니다.
    - `login` 해석: C1 해석기입니다. C1s(응답 해석 속도 반복)에서 다룹니다.
    - `load`: 기간 파일을 정확한 길로 읽습니다. 정규 텍스트 빠른 길이 C2-5s 후보입니다. 이번 검토에서는 더하지 않았습니다.
- 1차 검토 반영 뒤 한 번 더 잰 값(2026-12-10, 같은 PC, Kotlin 1회 → Rust 1회)
  - 이번에 바꾼 것: 호출마다 계량기 하나, 효과마다의 스냅숏 대신 되돌림 기록, 문자열 읽기 규칙.
  - 기간 파일은 4,958,580 바이트로 Kotlin과 바이트가 같았습니다(측정 전 확인).

| 측정 | Kotlin | Rust | 배수 |
|---|---:|---:|---:|
| `item` `record` | 45.9391 | 0.0041 | 약 1×10⁴ |
| `item` 전체 | 60.5236 | 0.6732 | 89.90 |
| `card` 전체 | 79.9690 | 14.3272 | 5.58 |
| `login` 해석 | 42.9117 | 36.7357 | 1.17 |
| `login` 게임 밖(닫기, 체크포인트, 보상) | 0.1165 | 0.0031 | 37.58 |
| `login` 전체 | 31.4539 | 36.6579 | **0.86** |
| `load` 기간 파일 읽기 | 31.1230 | 31.5722 | **0.99** |
| `load` 전체 | 27.2934 | 31.5263 | **0.87** |

- Rust `record` 0.0041 ms와 `login` 게임 밖 0.0031 ms는 반영 전(0.0038~0.0039, 0.0029~0.0035)과 같은 범위입니다.
- 느린 줄(`login` 전체, `load`)은 위 판정과 같은 까닭입니다. 이번 바꿈이 닿지 않는 길입니다(해석기, 기간 파일 읽기).

## PC (C2-4, 2차 검토)

- 지시: PR #972 2차 검토. 1차 검토가 `write.rs` `escaped`(C2-1의 쓰기 반복)를 고친 뒤, 검증자(Opus)가 `f72198adb`와 번갈아 재어 `card` 차이 계산 +10%, `login` 해석 +4%, `load` 읽기 +3.5%를 보았습니다.
- 이번: `escaped`를 `f72198adb`와 바이트까지 같게 되돌린 머리(`1e21abb42`)와 `f72198adb`(따로 만든 분리 작업 트리, 잰 뒤 지움)를 번갈아 네 번씩 쟀습니다(새 머리 1회 → `f72198adb` 1회 → 새 머리 2회 → … → `f72198adb` 4회). 2026-12-10, 같은 PC.
  - 명령: `FGA_C2_SPEED_DIR=<폴더>`로 `cargo test --release -p fga-capture --test c2_speed rust_outside_times_on_the_pc -- --ignored --nocapture`. 입력 파일은 `CaptureC2OutsideSpeedTest`가 쓴 것 하나를 두 쪽이 같이 씁니다.
  - 값은 줄마다 20회 데운 뒤 5회의 중앙값(ms)입니다. 맞추려고 바꾼 것은 없습니다.

| 줄 | `f72198adb` 1 / 2 / 3 / 4 | 새 머리 1 / 2 / 3 / 4 | 새 / 옛(가운데 둘의 평균) |
|---|---|---|---:|
| `item` 해석 | 0.0052 / 0.0047 / 0.0051 / 0.0045 | 0.0047 / 0.0096 / 0.0047 / 0.0085 | 1.35 |
| `item` 병합 | 0.0008 / 0.0008 / 0.0008 / 0.0008 | 0.0008 / 0.0008 / 0.0008 / 0.0009 | 1.00 |
| `item` `AccountDelta.between` | 0.0013 / 0.0015 / 0.0015 / 0.0015 | 0.0015 / 0.0015 / 0.0015 / 0.0015 | 1.00 |
| `item` `record` | 0.0032 / 0.0041 / 0.0042 / 0.0041 | 0.0039 / 0.0038 / 0.0039 / 0.0037 | 0.94 |
| `item` 기간 파일 바이트 | 0.6788 / 0.6856 / 0.6860 / 0.6960 | 0.6471 / 0.6654 / 0.6651 / 0.6385 | 0.96 |
| `item` 전체 | 0.7297 / 0.7054 / 0.6748 / 0.7295 | 0.6413 / 0.6874 / 0.7201 / 0.7442 | 0.98 |
| `card` `AccountDelta.between` | 7.2267 / 6.5934 / 6.9922 / 7.1166 | 7.5109 / 7.3140 / 7.2627 / 7.1974 | 1.03 |
| `card` 전체 | 13.3358 / 13.0346 / 13.4641 / 12.8470 | 13.5818 / 13.8936 / 13.4545 / 13.6883 | 1.03 |
| `login` 해석 | 35.8494 / 35.8087 / 35.1181 / 35.2615 | 35.9830 / 36.4544 / 37.0197 / 36.1091 | 1.02 |
| `login` 병합 | 0.0004 / 0.0003 / 0.0003 / 0.0004 | 0.0004 / 0.0004 / 0.0004 / 0.0004 | 1.14 |
| `login` 게임 밖(닫기, 체크포인트, 보상) | 0.0031 / 0.0030 / 0.0033 / 0.0033 | 0.0031 / 0.0030 / 0.0028 / 0.0027 | 0.91 |
| `login` 전체 | 35.5750 / 36.5186 / 34.7599 / 35.2895 | 37.2458 / 36.9478 / 37.2815 / 35.9725 | 1.05 |
| `load` 기간 파일 읽기 | 30.7025 / 30.2298 / 30.8183 / 31.7409 | 31.1897 / 31.0959 / 30.6391 / 31.1565 | 1.01 |
| `load` 전체 | 31.0260 / 31.1516 / 30.9724 / 31.4852 | 30.7599 / 31.4060 / 31.1050 / 31.1019 | 1.00 |

- 판정
  - `escaped`를 되돌린 뒤에도 차이가 남는 줄이 있습니다.
    - `login` 해석(C1 해석기): 새 머리 35.98~37.02, 옛 35.12~35.85로 범위가 겹치지 않습니다. 약 +2%.
    - `card` 차이 계산: 새 7.20~7.51, 옛 6.59~7.23으로 거의 겹치지 않습니다(7.20~7.23만 겹침). 약 +3%.
    - `load` 읽기는 범위가 겹칩니다(약 +1%).
  - C1 해석기와 `AccountDelta::between`은 `f72198adb` 뒤로 논리가 바뀌지 않았습니다. 기간 파일 읽기는 이 2차 검토에서 문자열 읽기가 바뀌었습니다(`period_file.rs`의 문자열이 `d_text`, `Wtf8::from_tape`로 `Wtf8`을 만듦, [capture-c2.md](capture-c2.md) C2-4 12절). 그 밖의 읽기 길은 같습니다. `escaped`는 같은 바이트이고, `Meter`의 시험용 고리는 운영 빌드에서 아무것도 하지 않습니다(`#[inline(always)]`의 `Ok(())`). 바뀐 것은 같은 크레이트의 다른 함수(게임 밖 세션, `Wtf8`)라, 남은 차이는 코드 배치의 몫으로 보입니다. 원인을 따로 찾지는 않았습니다.
  - `item` 해석의 1.35는 새 머리 2, 4회의 튄 값(0.0096, 0.0085) 때문입니다. 1, 3회는 옛 값과 같습니다.
  - 게임 밖 세션 자체(`record` 0.0037~0.0039, `login` 게임 밖 0.0027~0.0031)는 옛 값과 같거나 빠릅니다.

## PC (C2-5a)

- 날짜 2026-12-10, 소유자 PC(Windows 11), JDK 21, Rust `--release`. 태블릿은 재지 않았습니다(기기 작업 없음). JNI는 붙지 않습니다(PC에서는 엔진을 Rust에서 바로 부름). JNI와 답 풀기는 C2-5b, C2-5c에서 기기로 잽니다.
- 상태: `login/top` 행 26,500(C2-4 절과 같은 모양)을 반영한 상태. 저장된 `account-state.json` 4,960,548 바이트.
- 본문(모두 합성):
  - `login/top` 4,958,378 바이트(행 26,500).
  - `friend/top` 13,014,183 바이트(친구 6,000, C2-2 절과 같은 모양). 명단 파일 `friends.json` 9,006,036 바이트가 이미 있는 상태(바뀜 없음)에서 잽니다.
  - `follower/list` 42,751 바이트(지원 20명, 모두 명단에 있는 친구).
  - 작은 `home/top`(`userGame` 1행 갱신, 회마다 값이 바뀜).
  - 전투 스크립트 밖 `item/use`(`userItem` 1행 갱신, 회마다 값이 바뀜). 기간이 열려 있고 회마다 기간 파일을 씁니다.
  - 주회 중 `battle/result`(C2-3 절의 `probe` 모양, 드롭 60행, 덱 6행, 회마다 `userGame` 값이 바뀜).
- Kotlin `CaptureC2EngineSpeedTest`(앱 테스트, `FGA_C2_SPEED_OUT`)가 본문을 쓰고, `CaptureTracker.handleGameResponse`(`CaptureTracker.kt:238-271`)와 같은 순서(해석 → 친구 필드 진단 → 명단 → 병합 → 주회 수집과 전투 결과 → 게임 밖 기록)를 진짜 `CaptureAccounts`, `CaptureRunSession`, `CaptureOutsideSession`으로 임시 폴더에서 돌려 잽니다. Kotlin에 남는 일(서포트 목록 모양 진단, `publish()`, 저장 예약)은 두 쪽 모두 넣지 않았습니다.
- Rust `c2_speed`의 `rust_engine_times_on_the_pc`(`#[ignore]`, `FGA_C2_SPEED_DIR`)가 같은 본문을 엔진(`Engine`)에 같은 순서로 넣습니다: `parse` → `diagnose` → `roster`(+`writeRoster`) → `merge` → `run` → `outside`(+효과 실행) → `release`. 답의 JSON 풀기(`serde_json`)도 시간에 들어갑니다. 라우팅(계정, `friend/top`은 병합하지 않음)은 Kotlin 결과와 같게 고정했습니다.
  - PR #973 2차 검토 뒤에는 파일 일을 따로 부릅니다: `diagnose` → `writeDiagnostic`(진단 단계에 셈), 명단이 있으면 `roster` → `load` → `roster`(명단 단계에 셈), 상주가 아니면 `merge` → `load` → `merge`. 같은 일을 두 호출로 나눈 것이라 아래 값은 다시 재지 않았습니다. 나눈 장치를 Kotlin 테스트가 쓴 본문으로 끝까지 돌려(`--release --ignored`), `account-state.json`과 `friends.json`이 Kotlin과 바이트로 같다는 확인이 통과하는 것만 보았습니다.
- 재기 전에 같은 흐름(로그인, `friend/top`, `follower/list`, `home/top`, `item/use`, 스크립트 시작, `battle/result`, 스크립트 끝, 저장)을 두 쪽에서 돌려 `account-state.json`과 `friends.json`이 바이트로 같은지 확인했습니다.
- 20회 데운 뒤 5회 중앙값(ms). Kotlin 1 → Rust 1 → Kotlin 2 → Rust 2 순서로 번갈아 돌렸습니다. 배수는 Kotlin ÷ Rust(1회째끼리, 2회째끼리)이고, 1보다 작으면 Rust가 느린 것입니다.
- 저장은 `account-state.json` 쓰기만입니다(Kotlin은 `CaptureAccounts.save`의 `atomicWriteStream { state.writeTo }`와 같은 임시 파일과 이름 바꾸기, Rust는 `save_state`). `summary.json`, `account.json`, 현재 표시 파일은 Kotlin에 남습니다.
- 스크립트 시작은 `outside.scriptStart(battle = true)` + `runSession.start`(Rust는 `outsideScriptStart` + `runStart`), 끝은 `outside.scriptEnd()` + `runSession.finish`(Rust는 `outsideScriptEnd` + `runFinish`, 기록 바이트 없음)입니다.

| 측정 | Kotlin 1 | Kotlin 2 | Rust 1 | Rust 2 | 배수 1 | 배수 2 |
|---|---:|---:|---:|---:|---:|---:|
| **`login/top`** | 26.8549 | 35.2384 | 37.6523 | 36.8445 | **0.71** | **0.96** |
| **`friend/top`**(명단 있음, 바뀜 없음) | 152.5576 | 153.7960 | 170.7361 | 169.7124 | **0.89** | **0.91** |
| `follower/list` | 95.9476 | 97.3661 | 76.9827 | 78.0368 | 1.25 | 1.25 |
| `home/top`(작은 응답) | 53.0985 | 53.3887 | 0.0175 | 0.0173 | 약 3×10³ | 약 3×10³ |
| `item/use`(게임 밖, 기간 파일 쓰기 포함) | 63.2760 | 62.4696 | 1.9284 | 2.0100 | 32.81 | 31.08 |
| `battle/result`(주회 중) | 88.3678 | 78.1497 | 4.7857 | 4.8028 | 18.46 | 16.27 |
| `account-state.json` 저장 | 6.2711 | 8.0142 | 2.1477 | 1.9901 | 2.92 | 4.03 |
| 스크립트 시작 | 0.0033 | 0.0037 | 0.0013 | 0.0013 | 약 2.5 | 약 2.8 |
| 스크립트 끝 | 0.0068 | 0.0071 | 0.0011 | 0.0011 | 약 6.2 | 약 6.5 |

단계(한 호출 안에서 잰 값의 5회 중앙값, ms, 1회째 / 2회째)

| 응답 | 단계 | Kotlin | Rust |
|---|---|---|---|
| `login/top` | 해석 | 26.7140 / 35.0453 | 37.4826 / 36.6727 |
| `login/top` | 병합 | 0.1425 / 0.1338 | 0.0179 / 0.0191 |
| `login/top` | 핸들 놓기 | - | 0.1267 / 0.1344 |
| `friend/top` | 해석 | 53.1271 / 55.5794 | 89.6426 / 90.3037 |
| `friend/top` | 친구 필드 진단 | 5.7075 / 5.4332 | 0.6576 / 0.7170 |
| `friend/top` | 명단(9 MB 파일 읽기와 갱신) | 92.4367 / 91.8131 | 76.6452 / 75.5603 |
| `friend/top` | 핸들 놓기 | - | 3.0046 / 3.1505 |
| `follower/list` | 명단 | 35.3236 / 40.3042 | 75.4870 / 76.5247 |
| `follower/list` | 게임 밖 기록 | 58.0717 / 54.0611 | 0.0103 / 0.0090 |
| `home/top` | 게임 밖 기록 | 52.9186 / 53.1834 | 0.0020 / 0.0020 |
| `item/use` | 게임 밖 기록(효과 실행 포함) | 63.0588 / 62.2353 | 1.8738 / 1.9340 |
| `battle/result` | 병합 | 33.2736 / 24.4967 | 4.6613 / 4.6852 |
| `battle/result` | 주회 수집과 전투 결과 | 57.1635 / 54.8754 | 0.0051 / 0.0049 |

- 판정: 요구(어느 줄에서도 Rust가 느리지 않음)에 맞지 않는 줄이 둘 있습니다. 숫자를 그대로 적습니다.
  - `login/top`(0.71, 0.96배): 시간을 쓰는 단계는 **해석**입니다(Rust 36.7~37.5 ms, Kotlin 26.7~35.0 ms). C1 해석기(`fga_capture::parse_response`)이고 이번 단계에서 바꾸지 않았습니다. C2-4 절의 `login` 해석과 같은 줄입니다(C1s). 병합은 Rust가 빠릅니다(0.018 대 0.14 ms). 핸들을 놓을 때 5 MB 해석 결과를 버리는 0.13 ms가 더 붙습니다.
  - `friend/top`(0.89, 0.91배): 시간을 쓰는 단계는 **해석**입니다(Rust 89.6~90.3 ms, Kotlin 53.1~55.6 ms). Rust 해석은 명단 입력(`FriendInput`)과 진단 재료를 해석 때 뽑아 두므로(C2-2 절) Kotlin의 해석보다 하는 일이 많습니다. 해석, 진단, 명단을 더하면 Rust 166.9/166.6 ms, Kotlin 151.3/152.8 ms로 Rust가 약 15 ms 느립니다. 명단 단계(9 MB `friends.json` 읽기와 갱신)는 Rust가 빠르고(76 대 92 ms), 진단도 빠릅니다(0.7 대 5.6 ms). 핸들을 놓을 때 13 MB 해석 결과를 버리는 3 ms가 더 붙습니다. C2-2 절에서는 `friend/top` 해석과 사실이 Kotlin 159.7/164.2, Rust 96.0/96.2 ms였고, 이번 Kotlin 해석(53~56 ms)은 그때보다 훨씬 빠릅니다(데우기 5회 → 20회, 해석만 잼). C1s와 C2-5s의 후보입니다.
  - `follower/list`의 명단 단계는 Rust가 느립니다(75.5~76.5 대 35.3~40.3 ms). 두 쪽 모두 9 MB `friends.json`을 매번 읽습니다(Kotlin `CaptureAccounts.kt:292`, `:172-176`). 줄 전체는 Kotlin의 게임 밖 기록(`AccountDelta.between`, 54~58 ms)이 커서 Rust가 빠릅니다(1.25배). Rust 명단 읽기가 `friend/top` 줄(76 ms)과 같은 값이라, Kotlin이 `follower/list` 때 더 빨리 읽는 까닭(JIT, 버퍼)은 따로 찾지 않았습니다. C2-5s 후보입니다.
- 나머지 줄은 Rust가 빠릅니다. 작은 응답과 게임 밖 응답의 큰 몫이던 Kotlin `AccountDelta.between`(약 53~63 ms)이 Rust에서는 표가 같으면 건너뛰어 0.002~0.01 ms입니다(C2-4 절). `item/use`의 Rust 1.9 ms는 5 MB 기간 파일 쓰기입니다.
- Kotlin 열의 해석기(1차 검토, PR #973): Kotlin 열은 `KotlinCaptureParser`로 해석합니다(`CaptureC2EngineSpeedTest.kt:105`). 지금 앱은 `RustCaptureParser`를 씁니다(`CaptureTracker.kt:48-49`). 같은 C1 Rust 해석기에 JNI와 보기(`view`)의 kotlinx 풀기가 붙은 길입니다. 그래서 `login/top`, `friend/top`의 해석 줄은 앱이 지금 돌리지 않는 해석기와 비교한 것입니다. 기준 5(태블릿)는 지금 앱의 길(`RustCaptureParser`)과 비교합니다.
- Opus의 다시 잼(1차 검토, 같은 PC, 같은 방법, 세 번, ms, Kotlin / Rust)

| 측정 | 1회 | 2회 | 3회 |
|---|---|---|---|
| `login/top` | 40.43 / 36.43 | 27.33 / 37.28 | 24.31 / 36.85 |
| `friend/top` | 149.48 / 173.37 | 150.58 / 167.30 | 143.21 / 168.94 |
| `follower/list` | 100.45 / 80.07 | 96.16 / 75.90 | 88.86 / 75.14 |

  - `login/top`의 Kotlin 값은 24~40 ms로 흔들리고 Rust는 36~37 ms로 고릅니다. `friend/top`은 세 번 모두 Rust가 느리고(약 17~25 ms), `follower/list`는 세 번 모두 Rust가 빠릅니다.
  - 단계: 같은 9 MB `friends.json`을 처음부터 끝까지 읽을 때, Rust의 풀기(약 71 ms)가 kotlinx의 풀기(약 37 ms)보다 약 1.8배 느립니다. C2-5s 후보입니다.

## PC (C2-5b, app path)

- 날짜 2026-12-10, 소유자 PC(Windows 11), JDK 21. 엔진은 호스트 라이브러리(`cargo build -p fga-ffi --release`, `native/target/release/fga_ffi.dll`)를 JNI로 부릅니다. 태블릿은 재지 않았습니다(C2-5c).
- 장치: `CaptureC2AppSpeedTest.bothCoresThroughTheTrackerOnThePc`(`FGA_C2_ENGINE_LIB`, `FGA_C2_SPEED_OUT`). 진짜 `CaptureTracker.onGameResponse`와 수명주기 호출을 두 핵심으로 돌립니다.
  - Kotlin 핵심: 지금 앱의 길(C1 `RustCaptureParser` 해석 + Kotlin 계산).
  - 엔진 핵심: C2-5b의 길(`CaptureEngine` 어댑터, JNI, 답 풀기, `needsDisk` 왕복 포함).
  - 두 쪽 모두 `DiskRunner.Direct`(디스크 스레드로 넘어가는 시간은 빼고, 파일 일은 넣음), 저장 예약은 돌리지 않음(저장 줄에서 따로 잼). `publish()`, 서포트 목록 모양 진단 같은 Kotlin에 남는 일은 두 쪽 모두 들어갑니다.
- 본문과 상태는 "PC (C2-5a)"와 같은 생성기입니다: `login/top` 행 26,500, `friend/top` 친구 6,000(명단 있음, 바뀜 없음), `follower/list` 지원 20명, 작은 `home/top`, 기간이 열린 `item/use`, 주회 중 `battle/result`(드롭 60행). 저장된 `account-state.json`은 4 MB를 넘는지 확인합니다(약 5 MB).
- 저장은 `CaptureTracker.save(id)`(상태, `account.json`, `summary.json`, 현재 표시 파일, `retain`)입니다. 스크립트 시작은 `startRun("KR")`(게임 밖 스크립트 시작 + 주회 시작), 끝은 `finishRun(entry)`(게임 밖 스크립트 끝 + 주회 끝)입니다.
- 20회 데운 뒤 5회 중앙값(ms). Kotlin 1 → 엔진 1 → 엔진 2 → Kotlin 2 순서로 번갈아 돌렸습니다. 배수는 Kotlin ÷ 엔진(1회째끼리, 2회째끼리)이고, 1보다 작으면 엔진이 느린 것입니다. 재기 전에 버린 응답 0, 엔진 사용 가능, 전투 결과 전달을 확인합니다.

| 측정 | Kotlin 1 | Kotlin 2 | 엔진 1 | 엔진 2 | 배수 1 | 배수 2 |
|---|---:|---:|---:|---:|---:|---:|
| `login/top`(행 26,500) | 63.8184 | 60.0616 | 39.8140 | 39.4358 | 1.60 | 1.52 |
| `friend/top`(친구 6,000) | 234.5117 | 230.9881 | 171.2711 | 168.1623 | 1.37 | 1.37 |
| `follower/list` | 115.8362 | 103.4078 | 79.2738 | 78.1701 | 1.46 | 1.32 |
| `home/top`(작은 응답) | 61.2994 | 56.3566 | 2.1767 | 2.0012 | 28.16 | 28.16 |
| `item/use`(게임 밖, 기간 파일 쓰기 포함) | 60.5427 | 58.0762 | 2.4048 | 1.8786 | 25.18 | 30.91 |
| `battle/result`(주회 중) | 75.0880 | 66.5408 | 4.9625 | 4.8741 | 15.13 | 13.65 |
| 저장(5 MB 상태) | 10.2429 | 9.5270 | 6.4303 | 6.3395 | 1.59 | 1.50 |
| **스크립트 시작** | 0.0044 | 0.0032 | 0.0170 | 0.0143 | **0.26** | **0.22** |
| **스크립트 끝** | 0.0104 | 0.0084 | 0.0275 | 0.0177 | **0.38** | **0.47** |

- 판정
  - 응답 줄과 저장 줄은 모두 엔진이 빠릅니다. "PC (C2-5a)"에서 Rust가 느리던 `login/top`, `friend/top`은 앱의 길에서는 엔진이 빠릅니다. 지금 앱의 Kotlin 길은 C1 Rust 해석에 JNI와 보기(`view`)의 kotlinx 풀기가 붙고, 엔진 길은 보기를 만들지 않기 때문입니다(`follower/list`만 보기를 받음).
  - 스크립트 시작과 끝은 엔진이 느립니다. 이 표(0.22~0.47배)와 1차 검토에서 Opus가 다시 잰 값을 합친 범위는 시작 0.19~0.30배(Opus: Kotlin 0.0032~0.0046 ms, 엔진 0.0152~0.0166 ms), 끝 0.29~0.61배입니다. 절대값은 0.014~0.028 ms입니다. 시간을 쓰는 단계는 **JNI와 답 풀기**입니다(추정): 엔진 길은 시작에 세 호출(`outsideAccounts`, `outsideScriptStart`, `runStart`), 끝에 두 호출(`outsideScriptEnd`, `runFinish`)을 JNI로 건너고 답마다 kotlinx로 풉니다. 엔진 안의 일은 "PC (C2-5a)"에서 Rust로 바로 부를 때 0.0013 ms, 0.0011 ms였고, 상태가 상주라 `needsDisk` 왕복은 없습니다. `runFinish`에서는 어댑터가 `finished`와 `gains`를 둘 다 풉니다. 이 줄은 스크립트마다 한 번이고 자동화의 판단에 닿지 않습니다. 속도 자체는 C2-5s에 남깁니다.
- 출력: 콘솔의 `C2-5b PC APP` 줄. 본문 파일은 쓰지 않습니다.

## 기기 (C2-5c, 2026-12-11)

- 커밋 `ae0448cc0`, 프로브 `captureStateTiming`, ABBA(`kotlin, rust, engine, engine, rust, kotlin`), 차례마다 5회. 배터리 온도: 태블릿 25~26 °C, MuMu 36 °C.
- 두 차례를 모은 중앙값(ms), `kotlin / rust / engine`. 나머지 응답은 두 기기 모두 엔진이 훨씬 빠릅니다.

| 항목 | 태블릿 HA29GCWH (arm64) | MuMu (x86_64) |
|---|---|---|
| outsideScriptStart | 6.6 / 6.9 / **12.3** | 2.12 / 1.78 / **2.61** |
| startRun | 0.29 / 0.31 / **0.65** | 0.14 / 0.13 / **0.29** |
| finishRun | 0.16 / 0.14 / **2.1** | 0.24 / 0.21 / **1.17** |
| save | 4.78 / 4.80 / **6.29** | 6.59 / 6.56 / 2.77 |
| login-top (5 MB) | 90.7 / 117.8 / 111.3 | 88.1 / 107.1 / 81.8 |

- 태블릿의 엔진 두 차례는 `login/top` 해석 JNI 중앙값이 67 ms와 116 ms였고 두 번째 차례 5회가 모두 느렸습니다. MuMu는 77과 82로 고릅니다. CPU 스케줄링(big.LITTLE) 추정은 C2-5s-0의 `cpuSamples`로 확인합니다.
- 스크립트 시작과 끝, 저장은 합계만 있어 어느 단계에 시간이 드는지 알 수 없었습니다. C2-5s-0이 단계를 넓혔고, 1라운드는 그 결과로 가장 큰 단계를 고칩니다.

## C2-5s 라운드 1 (PC, 2026-12-14)

설계 0027 C2.7의 한 라운드입니다. 대상은 태블릿에서 엔진이 느렸던 `outsideScriptStart`와 `finishRun`입니다(기준 커밋 `rust` `a7cc84e45`). 기기는 재지 않았습니다. 태블릿 값은 planner가 잽니다.

### 1. 장치

- `CaptureC2ScriptSpeedTest.scriptStartAndRunFinishOnBothCoresOnThePc`(`FGA_C2_ENGINE_LIB`, `FGA_C2_SPEED_OUT`가 둘 다 있을 때만 돎). 기기 프로브와 같은 순서를 진짜 `CaptureTracker`로 돌립니다: 게임 밖 `item/use`(아이템 20행) → `outsideScriptStart` → `startRun` → 주회 중 `battle/result`(드롭 60행) → `finishRun()`. 상태는 `login/top` 행 26,500(약 5 MB)입니다.
- 20회 데운 뒤 30회 중앙값(ms). 호출마다 `EngineTimer`로 엔진 호출의 JNI와 풀기를 나누고, `kotlin rest`는 라운드마다 `total - (jni + decode + diskWait)`의 중앙값입니다. `DiskRunner.Direct`, 저장 예약은 라운드 사이에 돌려 비웁니다.
- 차례: `kotlin, exact, fast, fast, exact, kotlin`(ABBA). `exact`는 엔진 핵심에 스위치 `CaptureEngine.exact = true`(이번 라운드 전의 읽기), `fast`는 스위치 끔(이번 라운드의 읽기)입니다.
- JIT 값과 함께 `-Xint`(해석기만) 값을 적습니다. 태블릿에서는 한 스크립트에 한 번 부르는 이 코드가 데워지지 않은 채 돌기 쉬워, PC JIT보다 `-Xint`가 기기의 차이를 더 닮았습니다(태블릿 `finishRun` 엔진 1.84 대 Kotlin 0.30 ms). `-Xint`는 잴 때만 로컬에서 `jvmArgs`에 넣었고 커밋하지 않았습니다.
- 하위 단계는 로컬 임시 계측(커밋 전 지움)으로 쟀습니다. 운영 코드에 새 계측 이음매는 없습니다.
- 타이머 이음매의 경계가 이 라운드에서 바뀌었습니다. 빠른 길에서는 `EngineTimer`의 `decode` 단계에 답을 효과로 바꾸는 일(게임 밖 호출 여덟 개의 `outcome`)과 `runFinish`의 `RunGains` 풀기가 들어갑니다. 그래서 1라운드부터의 `decode`는 C2-5s-0의 "답 풀기"와 견줄 수 없습니다(C2-5s-0에서는 이 일이 `kotlin rest`에 있었습니다).

### 2. 하위 단계 (바꾸기 전, `a7cc84e45` + 임시 계측)

차례 `kotlin, engine, engine, kotlin`, 값은 두 차례 중앙값(ms). `-`는 그 길에 없는 단계입니다.

| 단계 | Kotlin JIT | 엔진 JIT | Kotlin `-Xint` | 엔진 `-Xint` |
|---|---|---|---|---|
| `outsideScriptStart` 전체 | 7.01 / 7.13 | 6.34 / 6.34 | 12.95 / 12.85 | 13.24 / 13.52 |
| ㄴ 현재 계정 파일 저장(`CaptureAccounts.save`의 `disk.run`) | 2.03 / 2.11 | 2.11 / 2.12 | 2.47 / 2.57 | 2.30 / 2.38 |
| ㄴ `outside-log.json` 쓰기(`OutsideLogRepository.add`) | 4.27 / 4.09 | 3.57 / 3.59 | 9.62 / 9.87 | 9.46 / 9.19 |
| ㄴ `outside-period.json` 지우기 | 0.63 / 0.63 | 0.44 / 0.45 (`effect` JNI) | 0.68 / 0.66 | 0.49 / 0.50 |
| ㄴ 저장 뒤 `trim`(엔진은 `retain` 호출) | 0.005 / 0.003 | 0.032 / 0.022 | 0.007 / 0.007 | 0.086 / 0.089 |
| ㄴ `outsideAccounts` + `serversOf` | - | 0.014 + 0.003 | - | 0.060 + 0.006 |
| ㄴ `outsideScriptStart` 답 풀기(트리) | - | 0.010 | - | 0.315 |
| ㄴ 답을 효과로 바꾸기(`outcome`, `OutsidePeriod` 트리 풀기) | - | 0.054 / 0.041 | - | 0.56 / 0.56 |
| ㄴ `entryOf`, `publish` | 0.004, 0.009 | 0.003, 0.003 | 0.006, 0.011 | 0.006, 0.006 |
| ㄴ `warn` | 불리지 않음 | 불리지 않음 | 불리지 않음 | 불리지 않음 |
| `startRun` 전체 | 0.076 / 0.071 | 0.085 / 0.082 | 1.33 / 1.32 | 0.269 / 0.268 |
| `finishRun` 전체 | 0.179 / 0.148 | 0.201 / 0.172 | 1.56 / 1.57 | 8.42 / 8.62 |
| ㄴ `runFinish` JNI | - | 0.048 | - | 0.050 |
| ㄴ 답 풀기(트리, `RunGains` 네 벌) | - | 0.069 / 0.058 | - | 3.85 / 3.99 |
| ㄴ `gains` 풀기(두 번, `finished`와 `gains`) | - | 0.062 / 0.051 | - | 4.47 / 4.55 |
| ㄴ `indexView`, `outsideScriptEnd` | - | 0.005, 0.004 | - | 0.012, 0.041 |
| ㄴ Kotlin `runSession.finish` | 0.168 / 0.133 | - | 1.55 / 1.55 | - |

- `outsideScriptStart`에서 두 번 도는 단계는 없습니다. 파일 일(현재 계정 파일, `outside-log.json`, `outside-period.json`)은 두 길이 같은 일을 같은 스레드에서 하고, 시간도 같은 범위입니다. 엔진 길에만 있는 일은 `outsideAccounts` 호출, 저장 뒤 `retain` 호출(`-Xint` 0.09 ms), 그리고 **답 풀기**(트리로 푼 뒤 효과와 `OutsidePeriod`를 다시 트리에서 풂)입니다. 이것이 엔진 길에만 있는 가장 큰 단계입니다(`-Xint` 0.87 ms).
- `finishRun`의 가장 큰 단계는 **답 풀기**입니다. `runFinish` 답에는 `RunGains`가 네 벌(`finished`, `gains`, `stored`, `detail`) 있는데, 어댑터가 넷을 모두 트리로 풀고 둘(`finished`, `gains`)을 `RunGains`로 다시 풉니다. 부르는 쪽은 하나만 씁니다(`finishRun()`은 `finished`, `finishRun(entry)`는 `gains`). `-Xint`에서 이 둘이 8.3 ms로 엔진 `finishRun`의 거의 전부입니다.
- 두 호출의 원인은 하나입니다: 답 전체를 kotlinx 트리로 푼 뒤 다시 타입으로 푸는 일, 그리고 쓰지 않는 부분까지 푸는 일.

### 3. 고친 것

- `outsideScriptStart`와 다른 게임 밖 호출(`outside`, `outsideSetRunning`, `outsideServiceStop`, `outsideDelete`, `outsideClear`, `outsideDeleteEntry`, `outsidePublish`)의 답: 트리를 거치지 않고 답 모양 그대로의 클래스로 한 번에 풉니다(`fastOutcome`). 효과의 순서, 값 확인(`text`, `bool`, `long`), 실패 메시지는 정확한 길과 같은 함수로 합니다. 모양이 다르거나(모르는 효과, 빈 효과, `null` 항목, 빠진 `period`) 풀다 실패하면 같은 바이트를 정확한 길로 다시 읽습니다. 그래서 어떤 답이든 결과와 실패가 정확한 길과 같습니다.
- `runFinish`: 부르는 쪽이 쓸 부분(`FinishPart.Finished` 또는 `Gains`)을 넘깁니다. 바이트에서 최상위 키의 자리만 훑고(`ReplySpans`), 작은 값(`schema`, `failure`, `accountId`, `hadRun`, `unreadable`)과 쓸 `RunGains` 한 벌만 풉니다. `needsDisk`면 지금처럼 `disk.run { load() }` 뒤 다시 부르고 횟수 한도(2)도 같습니다. 훑기나 풀기가 실패하면 같은 바이트를 정확한 길로 다시 읽습니다. 쓰지 않는 부분은 돌려주는 값에서 비웁니다(`null`).
- Rust와 답의 모양은 바꾸지 않았습니다.

### 4. 바꾼 뒤 (`kotlin, exact, fast, fast, exact, kotlin`)

차례별 중앙값(ms). `exact`의 값이 바꾸기 전의 읽기입니다.

| 호출 | 모드 | Kotlin | exact | fast | fast | exact | Kotlin |
|---|---|---|---|---|---|---|---|
| `outsideScriptStart` 전체 | JIT | 8.57 | 7.81 | 9.91 | 8.62 | 7.92 | 8.43 |
| ㄴ 엔진 답 풀기(`other` decode) | JIT | - | 0.091 | 0.098 | 0.082 | 0.082 | - |
| `startRun` 전체 | JIT | 0.110 | 0.133 | 0.150 | 0.130 | 0.113 | 0.086 |
| `finishRun` 전체 | JIT | 0.204 | 0.233 | 0.183 | 0.162 | 0.201 | 0.150 |
| ㄴ 엔진 답 풀기 | JIT | - | 0.067 + `gains` 풀기(rest) | 0.096 | 0.088 | 0.061 + `gains` 풀기(rest) | - |
| `outsideScriptStart` 전체 | `-Xint` | 17.77 | 14.20 | 13.72 | 17.61 | 13.77 | 16.05 |
| ㄴ 엔진 답 풀기(`other` decode) | `-Xint` | - | 0.891 | 0.538 | 0.563 | 0.899 | - |
| `startRun` 전체 | `-Xint` | 1.382 | 0.267 | 0.278 | 0.285 | 0.269 | 1.380 |
| ㄴ 엔진 답 풀기 | `-Xint` | - | 0.151 | 0.163 | 0.161 | 0.152 | - |
| `finishRun` 전체 | `-Xint` | 1.595 | 8.493 | 2.296 | 2.418 | 8.493 | 1.610 |
| ㄴ 엔진 답 풀기 | `-Xint` | - | 3.911 | 2.207 | 2.307 | 3.915 | - |
| ㄴ 엔진 `kotlin rest` | `-Xint` | - | 4.533 | 0.037 | 0.045 | 4.521 | - |

- `finishRun`(엔진): `-Xint`에서 8.49 → 2.30~2.42 ms(약 3.6배). `kotlin rest`의 두 번 `gains` 풀기(4.5 ms)가 없어지고 답 풀기가 3.9 → 2.2 ms입니다. Kotlin 핵심(1.6 ms)보다는 아직 0.7~0.8 ms 느립니다. 남은 시간은 쓸 `RunGains` 한 벌의 풀기와 나머지 세 벌을 바이트로 훑는 일입니다.
- `outsideScriptStart`(엔진): 답 풀기가 `-Xint`에서 0.89 → 0.54~0.56 ms입니다. 전체는 디스크 쓰기(`outside-log.json`의 `fsync` 쓰기, 9~12 ms)가 흔들려 차례끼리 3~4 ms씩 달라 이 차이가 보이지 않습니다. JIT에서는 답 풀기가 0.1 ms 아래라 두 길의 차이는 흔들림 안입니다.
- JIT의 `finishRun`은 엔진 0.20~0.23 → 0.16~0.18 ms로, Kotlin(0.15~0.20 ms)과 같은 범위입니다.
- `startRun`: 바꾼 읽기는 작은 답(효과가 없거나 짧은 답)에서 약 0.01 ms 느립니다. `-Xint` 답 풀기 0.151 → 0.162 ms(전체 0.268 → 0.278~0.285), JIT 답 풀기 0.012~0.019 → 0.026~0.039 ms(전체는 흔들림 안). JIT에서는 `outsideScriptStart`의 답 풀기도 줄지 않았습니다(0.08~0.09 ms 그대로). 작은 답만 따로 잰 값(`-Xint`, 가짜 네이티브, 3,000회): 효과 없는 답 0.054 → 0.045 ms, `delete`+빈 `publish` 답 0.070 → 0.074 ms, `handOver`가 있는 답 0.70 → 0.55 ms. 이 라운드에서는 고치지 않았습니다(아래 6).

### 5. 쓰기와 스레드 (바꾸기 전과 뒤가 같음)

| 쓰기 | Kotlin 길 | 엔진 길 |
|---|---|---|
| 현재 계정 파일(`current`, 서버별 현재) | `disk.run`(디스크 스레드), `CaptureAccounts.save` | 같음 |
| `outside-log.json` | 부르는 스레드, `OutsideLogRepository.add` | 같음(`HandOver` 효과) |
| `outside-period.json` 지우기 | 부르는 스레드, `CaptureOutsideSession.delete` | 부르는 스레드, Rust `effect(k)` |
| `runFinish`의 `needsDisk` 읽기(`load`) | - | `disk.run`(바꾸기 전과 같은 횟수와 한도) |

- 옮긴 쓰기는 없습니다. 계산은 모두 부르는 스레드입니다(C2.12).

### 6. 스위치, 같음, 알고 있는 차이

- 스위치: `CaptureEngine.exact`(기본 `false`). `true`면 이번 라운드의 두 빠른 길이 모두 꺼지고 바꾸기 전 코드(`computed(2)`와 트리 풀기, `outcome`)를 그대로 탑니다.
- 같음(호스트 라이브러리, `FGA_CAPTURE_SAMPLES` 없음): `CaptureEngineEqualityTest` 합성 16흐름이 스위치 끔과 켬 모두 `differences=0 switchDifferences=0`(steps 283, responses 97, switches 318). 녹화 흐름 테스트 둘(스위치 끔, 켬)은 샘플이 없어 건너뜀, planner가 돌립니다.
- `CaptureEngineFastReplyTest`: 어댑터 답 묶음(`adapter-replies.json`)의 모든 답을 두 길로 읽어 결과와 실패가 같음을 확인합니다(게임 밖 답과 `runFinish`의 쓰는 부분).
- 알고 있는 차이(빠른 길 켬): `runFinish` 답에서 쓰지 않는 부분은 풀지 않으므로, 그 안의 잘못된 JSON, 모르는 키, 깊이 초과를 정확한 길은 실패로 보고 빠른 길은 보지 않습니다. 쓰지 않는 부분은 셋입니다.
  - `stored`, `detail`, 쓰지 않는 `RunGains` 한 벌;
  - 모르는 최상위 키(빠른 길은 이름을 아는 키만 풉니다);
  - `needsDisk` 답의 나머지(빠른 길은 `schema`를 확인한 뒤 `needsDisk` 키가 있는지만 봅니다).
- 진짜 엔진은 이런 답을 만들지 않습니다. 답은 엔진 자신의 쓰기 코드(`reply.rs`의 `encode`와 `Fields`, `RunGains`는 `gains.rs`의 `bounded`)가 쓰고, `tests/c2_battles.rs`가 그 바이트를 Kotlin golden과 바이트로 비교합니다. (이 줄의 처음 판은 "Rust `serde_json`이 쓰는 모양"이라고 적었는데 틀렸습니다. 2라운드에서 고침.) 스위치를 켜면 정확한 길과 같습니다.
- 게임 밖 답의 빠른 길에도 차이가 하나 있습니다. 항목의 `period` 안에서 쉼표가 빠진 JSON을 빠른 길의 kotlinx 스트림 풀기는 받아들이고, 정확한 길의 트리 풀기는 실패로 봅니다. 1라운드부터 있던 차이이고(2라운드에서 PR #1006 검토가 찾음), 엔진의 쓰기 코드는 이런 답을 만들지 않습니다. 2라운드의 `OutcomeBytes`는 `period` 구간을 같은 스트림 풀기에 넘기므로 차이를 더하지 않습니다. (이 줄의 처음 판은 "게임 밖 답의 빠른 길은 관찰되는 차이가 없습니다"라고 적었는데 정확하지 않았습니다.)
- 다음 라운드 후보: (1) `runFinish`가 부르는 쪽이 쓸 부분만 답에 쓰게 하는 Rust 쪽 선택지(네 벌 → 한 벌, 훑기와 JNI 복사가 줄어듦), (2) 스크립트 시작마다 따로 건너는 `outsideAccounts` 호출, (3) 작은 게임 밖 답의 읽기(`startRun`의 0.01 ms).

### 7. 태블릿 (planner가 잼, 2026-12-14)

태블릿 HA29GCWH, `2804af138`. 중앙값(ms), `kotlin / rust / engine`. 괄호는 C2-5s-0(`a7cc84e45`)의 값입니다.

| 호출 | kotlin | rust | engine |
|---|---|---|---|
| `outsideScriptStart` | 7.15 (6.34) | 6.71 (6.27) | 8.07 (10.0) |
| `startRun` | 0.33 (0.36) | 0.32 (0.35) | 0.39 (0.41) |
| `finishRun` | 0.18 (0.30) | 0.17 (0.21) | 0.70 (1.84) |
| save | 4.82 (9.0) | 4.74 (8.8) | 3.76 (5.75) |

엔진 단계(엔진 차례 3과 4, ms):

| 호출 | 전체 | Kotlin 쪽 나머지 | `effect` JNI | 다른 JNI | `decode` | `retain` |
|---|---|---|---|---|---|---|
| `outsideScriptStart` | 12.35 / 7.40 | 8.0 / 5.0 | 2.92 / 1.50 | 0.24 | 0.85 / 0.73 | 0.02 |
| `finishRun` | 0.83 / 0.52 | 0.03 | - | 0.18 / 0.17 | 0.57 / 0.33 | - |

- `outsideScriptStart`의 Kotlin 쪽 나머지는 `outside-log.json`의 `fsync` 쓰기와 `disk.run`의 현재 계정 파일입니다. `decode`는 위 1의 경계(효과로 바꾸는 일 포함)이고, `finishRun`의 `decode`에는 `RunGains` 한 벌 풀기가 들어 있습니다.
- 엔진은 아직 스크립트 시작에서 약 0.9 ms, 주회 끝에서 0.5 ms, 주회 시작에서 0.06 ms 느립니다. 2라운드가 이어서 고칩니다.

## C2-5s 라운드 2 (PC, 2026-12-14)

설계 0027 C2.7의 두 번째 라운드입니다. 기준 커밋은 `rust` `bb8925acb`(1라운드 `2804af138`과 그 뒤 main 병합, Spotless 정리)입니다. 기기는 재지 않았습니다. 장치와 차례는 1라운드와 같습니다(`CaptureC2ScriptSpeedTest`, 20회 데운 뒤 30회 중앙값, `kotlin, exact, fast, fast, exact, kotlin`). 하위 단계는 로컬 임시 계측(커밋 전 지움)으로 쟀고, `-Xint`는 잴 때만 로컬에서 넣었습니다.

### 1. 남은 시간이 어디에 드는가 (바꾸기 전, `bb8925acb` + 임시 계측, 엔진 `fast` 차례)

1. 스크립트 시작의 `effect`는 **지우기**입니다. `HandOver` 뒤의 `DeletePeriod`로, `accounts/<id>/outside-period.json`을 지웁니다. Kotlin 핵심도 같은 순간(계정 파일 저장과 `outside-log.json` 쓰기 다음)에 같은 파일을 부르는 스레드에서 지웁니다(`CaptureOutsideSession.delete`: `exists()` 뒤 `delete()`). Rust는 세션 잠금 안에서 `symlink_metadata` 뒤 `remove_file`을 하고 `{"schema":1}`을 돌려줍니다. 폴더 확인은 없습니다(경로는 메모리의 계정 폴더에서 만듦).
   - PC에서 Rust 쪽이 더 들지 않습니다. JIT: Kotlin 지우기 0.70 ms, `effect` JNI 0.47 ms. `-Xint`: Kotlin 0.81 ms, `effect` JNI 0.69 ms. 두 길 모두 시간의 거의 전부가 지우기 시스템 호출입니다.
   - 엔진 길에만 있던 것은 그 답(`{"schema":1}`)을 kotlinx 트리로 푸는 일이었습니다: JIT 0.01 ms, `-Xint` 0.10 ms.
   - 태블릿의 `effect` 2.92/1.50 ms는 같은 지우기가 기기 파일 시스템에서 드는 시간으로 보입니다. Kotlin 길의 지우기를 기기에서 따로 잰 값이 없어 확인하지 못했습니다.
2. 스크립트 시작에서 JNI를 네 번 건넜습니다(엔진 `fast`, JNI + 풀기, ms).

| 호출 | JIT | `-Xint` |
|---|---|---|
| `outsideAccounts` | 0.004 + 0.003 | 0.004 + 0.044 |
| `outsideScriptStart`(답 859바이트, `handOver`와 `publish` 하나씩) | 0.028 + 0.070 | 0.035 + 0.55 |
| `effect`(지우기) | 0.47 + 0.01 | 0.69 + 0.10 |
| `retain`(계정 저장 뒤 `trim`) | 0.011 + 0.009 | 0.021 + 0.09 |

3. `runFinish`: 답 14,244바이트에 `RunGains`가 네 벌 있었습니다.
   - 네 벌 쓰기와 JNI 복사: JNI 시간(Rust 일 포함) 0.065 ms 중 쓰지 않는 세 벌 몫은 약 0.02 ms입니다(한 벌만 쓰면 0.045~0.050 ms).
   - 최상위 키 훑기(`ReplySpans`): JIT 0.019 ms, `-Xint` 0.20 ms.
   - 남은 `RunGains` 한 벌 풀기(kotlinx, 스트림): JIT 0.051 ms, **`-Xint` 2.17 ms**. 엔진 `finishRun`(`-Xint` 2.69 ms)의 대부분입니다.
4. `startRun`의 차이(태블릿 0.06 ms): `outsideAccounts`(`-Xint` 0.049 ms), 빈 게임 밖 답(61바이트) 풀기 0.077 ms, `runStart` 답의 트리 풀기 0.055 ms. Kotlin 핵심 `startRun`은 `-Xint`에서 1.3~1.4 ms로 엔진(0.34 ms)보다 느리고, JIT에서는 0.08~0.09 ms로 엔진(0.11~0.12 ms)보다 조금 빠릅니다.

- `outsideScriptStart`에서 엔진 길에만 있는 가장 큰 일은 **답 풀기**(`-Xint` 합 0.79 ms: 게임 밖 답 0.55, `effect` 0.10, `retain` 0.09, `outsideAccounts` 0.04)입니다. 파일 일은 두 길이 같습니다.
- `finishRun`의 가장 큰 일은 **`RunGains` 한 벌 풀기**입니다.

### 2. 고친 것

- `runFinish`: 새 JNI `runFinishPart(ids, current, serverCurrent, hasTimes, timesRan, part)`(`part` 0 = `finished`, 1 = `gains`)가 부르는 쪽이 쓸 `RunGains` 한 벌만 답에 씁니다. 답은 전체 답에서 다른 세 벌(`finished`나 `gains` 중 다른 하나, `stored`, `detail`)을 뺀 것과 바이트로 같습니다. 크기 초과(`TooLarge`) 실패를 전체 답과 맞추려고 Rust는 쓰지 않는 벌도 크기만 셉니다(`kotlin_json_fits_within`: 쓰는 벌과 같은 순서로 `finished`, `gains`, `stored`). 쓰지 않는 벌의 메모리는 잡지 않습니다(아래 5의 알고 있는 차이). `detail`은 셀 필요가 없습니다(`detail`은 `[`배틀들`]`이고 `finished`와 `gains`는 같은 배틀을 `{"battles":[...]...}`로 쓰므로 언제나 짧거나 같음). `needsDisk`면 지금처럼 `disk.run { load() }` 뒤 다시 부르고, 잠금과 표시 이름(`runFinish`)도 같습니다.
- `RunGains` 풀기: 엔진이 쓰는 모양(키 순서 고정, 공백 없음, 기본값이면 키 없음, 정수는 Kotlin `Long` 표기)만 받는 바이트 읽기 `GainsBytes`로 풉니다. 조금이라도 다르면(공백, 순서, 모르는 키, `null`, 앞의 0, 넘치는 수, 소수, 따옴표 친 수 등) `null`을 돌려주고 같은 바이트를 1라운드의 kotlinx 풀기로 읽습니다.
- 게임 밖 답: 같은 방식의 바이트 읽기 `OutcomeBytes`를 1라운드 `fastOutcome` 앞에 둡니다. `period`는 그 구간만 kotlinx로 풉니다(1라운드 빠른 길과 같은 풀기). 모양이 다르면 1라운드 빠른 길로, 그다음 정확한 길로 갑니다.
- 답이 정확히 `{"schema":1}`이면(`effect`, `retain`, `release` 등) 풀지 않고 같은 `JsonObject`를 씁니다.
- 스크립트 시작: `outsideAccounts`를 부르지 않고, 색인의 모든 계정과 서버 짝을 넘깁니다(`indexServers`). Rust `script_start`는 열린 기간이 있는 계정만 보고 그 계정의 서버만 찾으므로, 넘기는 짝이 열린 계정의 짝을 포함하면 결과가 같습니다(Rust 테스트 `a_script_start_with_the_servers_of_every_indexed_account_closes_what_the_open_period_map_closes`). 짝이 엔진의 목록 한도(`MAX_LIST` 4096개 항목, 합 `1 << 18` 단위, 문자열 하나 `64 * 1024` 단위)를 넘거나, 짝이 없는 서로게이트가 있는 문자열(엔진이 `Bad`로 거부)이 있으면 지금처럼 `outsideAccounts`를 부릅니다. 캐시는 없습니다(부를 때마다 `stored`에서 만듦). 그래서 무효화할 것이 없습니다.
- Kotlin 핵심(엔진 없음)은 바꾸지 않았습니다.

### 3. 바꾼 뒤 (`kotlin, exact, fast, fast, exact, kotlin`)

차례별 중앙값(ms). 바꾸기 전은 `bb8925acb`(JIT는 계측 없음, `-Xint`는 임시 계측 포함)입니다. `exact`는 1라운드 이전의 읽기입니다.

| 호출 | 모드 | 때 | Kotlin | exact | fast | fast | exact | Kotlin |
|---|---|---|---|---|---|---|---|---|
| `outsideScriptStart` | JIT | 전 | 7.26 | 7.06 | 7.18 | 7.17 | 7.13 | 7.61 |
| | | 뒤 | 6.92 | 6.35 | 6.35 | 6.13 | 6.27 | 6.77 |
| `startRun` | JIT | 전 | 0.086 | 0.102 | 0.119 | 0.106 | 0.093 | 0.078 |
| | | 뒤 | 0.095 | 0.101 | 0.110 | 0.090 | 0.090 | 0.070 |
| `finishRun` | JIT | 전 | 0.203 | 0.209 | 0.152 | 0.137 | 0.175 | 0.145 |
| | | 뒤 | 0.176 | 0.204 | **0.117** | **0.095** | 0.176 | 0.146 |
| `outsideScriptStart` | `-Xint` | 전 | 20.04 | 19.27 | 17.96 | 17.86 | 30.79 | 18.02 |
| | | 뒤 | 12.60 | 15.31 | 14.54 | 15.66 | 17.06 | 12.53 |
| `startRun` | `-Xint` | 전 | 1.417 | 0.306 | 0.339 | 0.335 | 0.423 | 1.379 |
| | | 뒤 | 1.341 | 0.278 | **0.220** | **0.227** | 0.308 | 1.323 |
| `finishRun` | `-Xint` | 전 | 1.806 | 10.28 | 2.686 | 2.739 | 12.61 | 1.600 |
| | | 뒤 | 1.552 | 8.714 | **0.361** | **0.354** | 9.385 | 1.549 |

엔진 단계(`fast` 두 차례, ms):

| 단계 | JIT 전 | JIT 뒤 | `-Xint` 전 | `-Xint` 뒤 |
|---|---|---|---|---|
| `outsideScriptStart` JNI 횟수 | 4 | 3 | 4 | 3 |
| ㄴ 답 풀기 합 | 0.09 | 0.05~0.10 | 0.78~0.79 | 0.41~0.42 |
| ㄴ `effect` JNI | 0.42~0.47 | 0.40~0.42 | 0.62~0.69 | 0.49~0.51 |
| `finishRun` 답 크기 | 14,244 B | 4,785 B | 14,244 B | 4,785 B |
| ㄴ JNI | 0.050 | 0.042~0.043 | 0.064~0.068 | 0.049~0.050 |
| ㄴ 답 풀기(훑기 + `RunGains`) | 0.087 | 0.042~0.054 | 2.56~2.60 | 0.27 |

- `finishRun`(엔진): `-Xint` 2.69~2.74 → 0.35~0.36 ms(약 7.6배)로 Kotlin 핵심(1.55 ms)보다 빨라졌습니다. JIT도 0.14~0.15 → 0.10~0.12 ms로 Kotlin(0.15~0.18 ms)보다 빠릅니다. `RunGains` 풀기가 `-Xint` 2.17 → 0.13 ms, JIT 0.05 → 0.02 ms입니다.
- `outsideScriptStart`(엔진): 엔진 길에만 있는 답 풀기가 `-Xint` 0.79 → 0.41 ms, JNI 한 번이 줄었습니다. 전체는 디스크 쓰기(`outside-log.json`의 `fsync` 쓰기와 계정 파일)가 흔들려 차례끼리 1~3 ms씩 달라(`-Xint` 뒤: 엔진 `kotlin rest` 13.5~15.4 ms, Kotlin 12.5~12.6 ms) 이 차이가 전체에서는 보이지 않습니다. JIT에서는 엔진 6.13~6.35 ms, Kotlin 6.77~6.92 ms입니다.
- `startRun`(엔진): `-Xint` 0.34 → 0.22 ms(`outsideAccounts`가 빠지고 빈 게임 밖 답이 바이트 읽기). 남은 것은 `runStart` 답의 트리 풀기(`-Xint` 약 0.09 ms)와 JNI 두 번(약 0.05 ms)입니다. JIT는 흔들림 안입니다.

### 4. 쓰기와 스레드 (바꾸기 전과 뒤가 같음)

| 쓰기 | Kotlin 길 | 엔진 길 |
|---|---|---|
| 현재 계정 파일 | `disk.run`(디스크 스레드), `CaptureAccounts.save` | 같음 |
| `outside-log.json` | 부르는 스레드, `OutsideLogRepository.add` | 같음(`HandOver` 효과) |
| `outside-period.json` 지우기 | 부르는 스레드, `CaptureOutsideSession.delete` | 부르는 스레드, Rust `effect(k)` |
| `runFinish`의 `needsDisk` 읽기(`load`) | - | `disk.run`(같은 횟수와 한도 2), 이제 `runFinishPart` 사이 |

- 옮기거나 더한 쓰기는 없습니다. 계산은 모두 부르는 스레드입니다(C2.12).

### 5. 스위치, 같음

- 스위치: `CaptureEngine.exact = true`이면 1라운드와 2라운드의 빠른 길이 모두 꺼집니다. 스크립트 시작은 `outsideAccounts`를 부르고, `runFinish`는 예전 JNI `runFinish`(네 벌)를 부르며, 바이트 읽기와 `{"schema":1}` 지름길도 꺼집니다.
- 같음(호스트 라이브러리, `FGA_CAPTURE_SAMPLES` 없음): `CaptureEngineEqualityTest` 합성 16흐름이 스위치 끔과 켬 모두 `differences=0 switchDifferences=0`(steps 283, responses 97, switches 318). 녹화 흐름 테스트 둘은 샘플이 없어 건너뜀, planner가 돌립니다.
- 알고 있는 차이(빠른 길 켬): `runFinishPart`는 쓰지 않는 `RunGains` 벌의 크기만 세고 그 버퍼를 잡지 않습니다(`measured`, `room` 없음). 그래서 전체 답이 쓰지 않는 벌의 메모리를 잡다가 `OutOfMemory`로 실패하는 경우, 한 벌 답은 성공하거나 뒤의 `TooLarge`로 끝날 수 있습니다. 실패 길이 같은 것은 `TooLarge`까지이고, 쓰지 않는 벌의 할당 실패는 같지 않습니다. 64 MiB 안의 `try_reserve`가 실패할 때만 생기는 일입니다. 스위치를 켜면 전체 답(`runFinish`)이라 지금과 같습니다.
- 스크립트 시작의 짝 목록은 엔진이 받는 목록만 한 번에 넘깁니다. 개수, 합, 문자열 길이 한도를 넘거나 짝이 없는 서로게이트가 있는 문자열(Rust `text_of`가 `Bad`로 거부)이 있으면 `outsideAccounts`를 부르는 예전 길로 갑니다.
- 알고 있는 차이(빠른 길 켬): 빠른 스크립트 시작은 색인의 모든 계정과 서버 짝을 넘기므로, 열린 기간이 있는 계정만 넘기는 정확한 길보다 서버 목록이 깁니다. 그래서 Rust가 그 목록을 읽는 동안(`fetch_list`, `text_of`, `servers_of`의 `try_reserve`) `OutOfMemory`가 나는 경우가 정확한 길은 성공하는 곳에서도 생길 수 있습니다. 목록은 합 `1 << 18`(2^18) 단위로 묶여 있어, 메모리가 다 떨어졌을 때만 생기는 일입니다. 스위치를 켜면 정확한 길이라 지금과 같습니다.
- `CaptureEngineBytesTest`: 엔진이 쓴 `RunGains`(C2 주회 golden의 `finish`와 `stored` 84개, 어댑터 답의 `RunGains`, `startHoldings`와 `Long`/`Int` 끝값을 담은 Kotlin 인코딩)를 바이트 읽기와 kotlinx가 같은 값과 같은 순서로 읽는지, 엔진 모양이 아닌 것을 모두 kotlinx에 넘기는지 확인합니다.
- `CaptureEngineFastReplyTest`: 어댑터 답 묶음의 모든 게임 밖 답을 바이트 읽기와 정확한 길이 같게 읽고, 엔진 모양이 아닌 답은 바이트 읽기가 넘기며 두 길의 결과가 같음, 빠른 길은 `runFinishPart`를, 정확한 길은 `runFinish`를 부름, 스크립트 시작에서 `outsideAccounts`는 정확한 길에서만 부름, 목록 한도와 상수가 Rust와 같음.
- Rust: `adapter-replies.json`에 `runFinishPart.finished`와 `runFinishPart.gains`를 더했습니다. 한 벌 답이 전체 답에서 다른 벌을 뺀 것과 바이트로 같음, 모든 크기 한도에서 실패가 전체 답과 같음, `needsDisk`와 고장 표시가 `runFinish`와 같음을 테스트합니다.

### 6. 태블릿 (planner가 잼, 2026-12-14)

태블릿 HA29GCWH, `b89143750`. ABBA, 차례마다 5회, `nativeProbe` 3/3 통과, 23.1~24.1 °C. 시작 때 태블릿은 잠든 상태(화면 꺼짐)였습니다. 중앙값(ms), `kotlin / rust / engine`. 괄호는 1라운드(`2804af138`)의 값입니다.

| 호출 | kotlin | rust | engine |
|---|---|---|---|
| `outsideScriptStart` | 6.78 (7.15) | 6.85 (6.71) | **11.13** (8.07) |
| `startRun` | 0.31 (0.33) | 0.33 (0.32) | **0.63** (0.39) |
| `finishRun` | 0.22 (0.18) | 0.18 (0.17) | **0.62** (0.70) |
| save | 4.77 (4.82) | 4.78 (4.74) | **6.84** (3.76) |

엔진 차례의 회차별 값(ms):

| 차례 | `outsideScriptStart` | 그 Kotlin 쪽 나머지 | `startRun` | `finishRun` | save |
|---|---|---|---|---|---|
| 1라운드, 차례 3 | 12.35, 7.59, 12.58, 7.86, 12.8 | 8.24, 5.09, 8.0, 5.35, 8.15 | 0.57, 0.22, 0.59, 0.22, 0.58 | 0.96, 0.68, 0.74, 0.88, 0.83 | 9.69, 5.77, 5.68, 3.29, 3.5 |
| 1라운드, 차례 4 | 7.4, 7.33, 8.07, 11.13, 7.14 | 4.99, 4.79, 5.21, 6.81, 5.01 | 0.2, 0.2, 0.39, 0.52, 0.2 | 0.48, 0.41, 0.68, 0.7, 0.52 | 8.73, 3.54, 3.76, 3.16, 2.95 |
| 2라운드, 차례 3 | 10.99, 11.13, 6.98, 11.86, 8.67 | 7.18, 6.93, 4.83, 7.88, 5.38 | 0.66, 0.63, 0.31, 0.64, 0.53 | 0.91, 0.76, 0.47, 0.52, 0.7 | 9.58, 8.48, 6.16, 5.99, 5.42 |
| 2라운드, 차례 4 | 12.63, 11.15, 6.85, 7.26, 12.6 | 9.07, 7.5, 4.91, 4.99, 8.58 | 0.63, 0.64, 0.31, 0.27, 0.64 | 0.77, 0.62, 0.41, 0.44, 0.6 | 9.27, 8.22, 6.84, 5.66, 5.51 |

- `kotlin`과 `rust` 차례는 고릅니다: `outsideScriptStart` 5.6~8.0, `startRun` 0.26~0.46, `finishRun` 0.12~0.36(한 번 1.26), save 4.6~6.2.
- 엔진 차례는 두 갈래입니다. `outsideScriptStart`가 약 7 ms(Kotlin과 같음)이거나 11~12.8 ms이고, `startRun`이 0.2~0.3이거나 0.52~0.66입니다. 느린 회차는 둘이 함께 느립니다. 1라운드 차례 3에서는 번갈아 나왔습니다. 뛴 시간의 대부분은 JNI가 아니라 Kotlin 쪽 나머지(약 5 → 7~9 ms)입니다. 중앙값은 5회 중 3회를 차지한 갈래를 따르므로 실행마다 흔들립니다.
- `effect`(Rust의 기간 파일 지우기)는 2라운드에서 2.7~2.9 ms, 1라운드에서 1.5~2.9 ms입니다.
- `finishRun`의 `decode`는 0.42~0.52 ms로 1라운드(0.33~0.57)와 비슷하고, JNI는 0.16 ms입니다.
- 엔진 save는 1라운드 3~3.8 ms에서 2라운드 5.4~9.6 ms가 되었습니다. 2라운드는 저장을 바꾸지 않았고, `saveState` JNI가 5.4~6.2 ms입니다.
- 엔진은 아직 스크립트 시작, 주회 시작, 주회 끝, 저장에서 Kotlin보다 느립니다(완료 기준 5). 원인은 아래 "C2-5s 라운드 3"의 5입니다.

## C2-5s 라운드 3 (2026-12-14)

설계 0027 C2.7의 세 번째 라운드입니다. 2라운드 태블릿 표(위 6)에서 엔진이 아직 느린 네 곳의 원인을 태블릿에서 찾는 라운드입니다. 기준 커밋은 `rust` `b89143750`(planner의 2라운드 실행)입니다.

### 1. 기기 실행

태블릿 HA29GCWH(TB322FC, SM8750P). cpu0~5가 한 주파수 묶음(384~3532.8 MHz, capacity 792)이고 cpu6~7이 프라임 묶음(1017.6~4320 MHz, capacity 1024)입니다. 실행 전마다 `dumpsys power`의 `mWakefulness`와 `dumpsys window`의 `mCurrentFocus`를 확인했습니다(owner 규칙 2026-12-14: 화면이 꺼져 있고 앞 창이 런처, 잠금 화면, `NotificationShade`면 실행. 뒤에 남은 FGA 베타와 게임 프로세스는 건드리지 않음).

| 실행 | 폴더 (`build/device-qa/`) | 커밋 | 실행 전 화면 | 앞 창 | 온도(실행 전 / 차례) | 결과 |
|---|---|---|---|---|---|---|
| - | - | `36e533bee` | Asleep | `NotificationShade` | - | 이전 규칙(게임과 FGA 베타 프로세스가 없어야 함)으로 건너뜀(두 번 확인, `pidof`가 FGA 베타와 KR, JP 게임을 냄) |
| 1 | `20261214-125910` | `36e533bee` | Asleep | `NotificationShade` | 23.7 / 24.3~24.5 °C | 통과 3/3 |
| 2 | `20261214-131810` | `12ed36f9a` | Asleep | `NotificationShade` | 24.5 / - | 돌지 않음: `instrumentation report exceeds 256KB`(아래 2, 보고 크기) |
| 3 | `20261214-134254` | `920ff4a38`과 같은 작업 트리(커밋 전) | Asleep | `NotificationShade` | 25.1 / 25.5 °C | 통과 3/3 |
| 4 | `20261214-140124` | `920ff4a38` | Asleep | `NotificationShade` | 26.3 / 25.9~26.3 °C | 통과 3/3 |
| planner 확인 실행 | `20261214-155536` | `50d562044` | Asleep | `NotificationShade` | - / 24.3~25.3 °C | 통과 3/3 |

모든 차례에서 `interactive=false`였습니다. 프로브 실행은 여덟 번 중 네 번을 썼습니다.

### 2. 프로브 변경 (측정만)

세 모드(`kotlin`, `rust`, `engine`)를 같은 방법으로 잽니다. 기존 필드는 뜻이 그대로이고, 반복 수(5)와 ABBA 차례도 그대로입니다.

- **엔진 호출 이름별 단계.** `EngineTimer.callOf(stage, label, …)`와 `diskWaitOf`가 단계(`other`, `effect` 등) 옆에 호출 이름(`outsideScriptStart`, `outsideScriptEnd`, `runFinishPart`, `runStart`, `outsideAccounts`, `retain`, `load` 등, 네이티브 함수 이름)을 넘깁니다. 효과는 `effectWrite`와 `effectDelete`로 나뉩니다(단계는 그대로 `effect`). 결과: `script.<호출>EngineCalls`, `save.engineCalls`(호출 이름마다 회차별 `calls`, `jniMs`, `decodeMs`, `diskWaitMs`).
- **답을 읽은 길.** `EngineTimer.read(path)`: `runFinish`는 `gainsBytes`(바이트 읽기가 받음), `gainsStream`(kotlinx로 넘김), `finishTree`(훑기 실패, 트리), `finishFull`(스위치 켬). 게임 밖 답은 `outcomeBytes`, `outcomeWire`, `outcomeTree`. 결과: `script.<호출>EngineReads`(회차별 횟수). 운영 로그나 운영 타이머는 없습니다. 이음매는 기존 `CaptureEngine.timer`(운영에서 `null`)입니다.
- **회차별 기록** `script.iterations[]`와 `save.iterations[]`, `saveOnDiskThread.iterations[]`. 단계(`outsideScriptStart`, `startRun`, `finishRun`, `save`)마다:
  - `totalMs`, 엔진이면 `kotlinRestMs`;
  - 재는 스레드의 `cpu`, `freqKHz`(전, 뒤), `/proc/thread-self/schedstat`의 `runMs`, `runqueueMs`(CPU를 기다린 시간), `slices`;
  - `gcCount`, `gcMs`, `blockingGcCount`, `blockingGcMs`(`Debug.getRuntimeStat("art.gc.*")`의 전후 차이);
  - `/proc/meminfo`의 `dirtyKb`, `writebackKb`(전, 뒤);
  - `events`: 그 단계 동안의 사건. `diskRun`(`disk.run` 하나: `totalMs`, 넘기고 시작까지 `queueMs`, 디스크 스레드 안 `blockMs`, 끝나고 돌아오기까지 `returnMs`, 부른 스레드), `diskBlock`(디스크 스레드 쪽), `write`(`outside-log.json` 쓰기와 `fsync`, Kotlin의 `outside-period.json` 쓰기, `outside-period.json delete`), `call`, `diskWait`, `read`.
  - 사건의 모양: 실행 1(`36e533bee`)은 객체로 `atMs`(회차 시작부터), 스레드 이름, `tid`, `lastCpu`, `lastFreqKHz`를 남깁니다. `920ff4a38`부터는 아래 "보고 크기"의 짧은 행으로, `tid`가 없고 주파수는 MHz(`lastFreqMHz`)입니다.
  - `lastCpu`와 주파수는 단계가 끝난 뒤 그 스레드가 마지막으로 돈 CPU와 그때 그 CPU의 주파수입니다. 호출 중의 주파수가 아닙니다.
  - 단계 밖의 사건도 남깁니다: `prelude`(회차 앞의 `item/use` 응답과 `settle`, 예약 저장 포함), `battle`(주회 중 `battle/result`), `between`.
- **이음매.** `disk.run`은 기존 `CaptureTracker.diskRunner`를 프로브가 감쌉니다. Kotlin 쪽 쓰기는 새 `captureWriteTimer`(운영에서 `null`)가 `writeCaptureFile`, `writeCaptureStream`, `CaptureOutsideSession.delete`에서 잽니다. 두 핵심이 같은 함수를 지나므로 같은 방법입니다.
- **측정 구간 안에 더한 것.** `/proc` 읽기(CPU, 주파수, `schedstat`, `meminfo`, 스레드별 `lastCpu`)는 모두 재는 구간 밖입니다. 구간 안의 사건 기록 하나는 `SystemClock.elapsedRealtimeNanos()`, `Process.myTid()`, 스레드 이름, 사건 객체 하나의 할당, 동기화된 목록 추가입니다.
  - **세 모드에 같은 것**: `disk.run` 감싸기(`diskRun`, `diskBlock`)와 `captureWriteTimer`(`write`). 같은 함수를 지나므로 같은 쓰기에 같은 비용입니다. 다만 기간 파일 지우기는 Kotlin 핵심에서 `write` 사건이고, 엔진에서는 Rust 효과라 `write` 사건이 없습니다.
  - **엔진만 내는 것**: `ProbeTimer.callOf`, `diskWaitOf`, `read`. 호출마다 동기화된 맵 갱신 한두 번과 사건 기록 하나입니다. 단계마다 약 3개입니다(`outsideScriptStart`: `call` 3과 `read` 1, Kotlin 핵심보다 `write` 1이 적음. `startRun`과 `finishRun`: `call` 2와 `read` 1, Kotlin 핵심은 0). `read`는 `fastOutcome`과 `fastFinish` 안에서 불려 풀기 시간에 들어갑니다. `callOf`의 기록은 JNI와 풀기 시간 밖이지만 단계 전체 시간 안입니다.
  - **엔진만 내는 비용의 크기**: 따로 재지 않았습니다. 상한은 `finishRun`의 `kotlinRestMs`(단계 전체 − JNI − 풀기 − 디스크 대기)입니다. 여기에 `callOf` 기록 2개와 Kotlin 쪽 나머지가 들어 있고, 데운 측정 0.011~0.025 ms, 데우지 않은 측정 0.020~0.054 ms입니다(실행 1, 3, 4). 사건 하나는 이보다 작으므로, 단계마다 3개면 데운 측정에서 대략 0.04 ms 이하입니다.
- **화면 상태**: 모드마다 `interactive`(`PowerManager.isInteractive`). 실행 전 `dumpsys power`의 `mWakefulness`도 보고에 적습니다.
- **저장 프로브의 측정 차이(측정 보정).** 기존 `save`는 두 핵심을 같은 스레드에서 재지 않습니다.
  - Kotlin 핵심: 프로브의 `CaptureAccounts()`가 `DiskRunner.Direct`라 5 MB 상태 쓰기가 재는 스레드(보통 우선순위)에서 돕니다.
  - 엔진 핵심: `saveState`가 엔진의 `disk`(트래커의 `capture-disk`, `THREAD_PRIORITY_BACKGROUND`)에서 돕니다. 계정 파일은 재는 스레드입니다.
  - 운영은 두 핵심 모두 트래커의 `disk`(`capture-disk`)를 씁니다.
  - 기존 `save`는 이전 라운드와 견주려고 그대로 두고, `saveOnDiskThread`를 더했습니다: 같은 순서로, 저장소가 트래커의 `disk`를 써서 두 핵심의 파일 일이 운영처럼 모두 `capture-disk`에서 돕니다. 속도 이득이 아니라 측정 보정입니다.
- **같은 CPU 데우기 뒤의 두 번째 측정(측정 보정).** 아래 5의 1에서 본 원인 때문에 모든 모드를 같은 CPU 상태에서 한 번 더 잽니다. 재기 바로 전에 코어 수만큼의 스레드(부르는 스레드 포함)가 200 ms 동안 계산만 하고 끝납니다(`warmCpus`, `WARM_MS = 200`). 데우기는 재는 구간 밖이고, 세 모드가 같습니다.
  - `scriptWarm`: `script`와 같은 순서와 회차로, `outsideScriptStart`, `startRun`, `finishRun` 앞마다 데웁니다. 회차 앞의 `prelude` 사건은 `script`에 이미 있으므로 남기지 않습니다.
  - `saveOnDiskThreadWarm`: `saveOnDiskThread`와 같고, 저장 앞마다 데웁니다(폴더 `saveFolder-disk-warm`, 끝나면 지움).
  - 기존 `script`, `save`, `saveOnDiskThread`는 그대로 남겨 이전 라운드와 견줍니다.
- **보고 크기.** `run.py`는 계측 보고가 256 KB를 넘으면 멈춥니다(`instrumentation report exceeds 256KB`). 사건은 짧은 행 `[kind, name, stage, atMs, thread, lastCpu, lastFreqMHz, 값…]`이 되고(값: `diskRun`은 `totalMs, queueMs, blockMs, returnMs`, `diskBlock`·`write`는 `ms`, `call`은 `jniMs, decodeMs`), `diskWait` 사건은 빠집니다(`engineCalls`의 `diskWaitMs`에 있음). 시간은 µs로 반올림합니다. 재는 구간 밖의 일입니다.

### 3. PC에서 본 것 (`b89143750` + 위 이음매, JIT)

`CaptureC2ScriptSpeedTest`(20회 데운 뒤 30회 중앙값, `kotlin, exact, fast, fast, exact, kotlin`)에 호출 이름, 읽은 길, Kotlin 쪽 쓰기를 더해 찍었습니다. ms.

| 항목 | Kotlin #1 | exact #2 | fast #3 | fast #4 | exact #5 | Kotlin #6 |
|---|---|---|---|---|---|---|
| `outsideScriptStart` 전체 | 7.49 | 6.34 | 6.27 | 6.21 | 6.17 | 6.27 |
| ㄴ `outside-log.json` 쓰기(`fsync`) | 3.99 | 3.26 | 3.25 | 3.31 | 3.20 | 3.28 |
| ㄴ 기간 파일 지우기 | 0.62 (Kotlin) | 0.42 (`effectDelete` JNI) | 0.43 | 0.42 | 0.42 | 0.58 (Kotlin) |
| ㄴ 게임 밖 답 읽은 길 | - | `outcomeTree` | `outcomeBytes` | `outcomeBytes` | `outcomeTree` | - |
| `startRun` 전체 | 0.080 | 0.098 | 0.099 | 0.089 | 0.083 | 0.064 |
| `finishRun` 전체 | 0.165 | 0.207 | 0.120 | 0.100 | 0.179 | 0.142 |
| ㄴ `runFinishPart` 풀기 | - | - | 0.058 | 0.044 | - | - |
| ㄴ `outsideScriptEnd` 풀기 | - | 0.001 | 0.0003 | 0.0003 | 0.001 | - |
| ㄴ `RunGains` 읽은 길 | - | `finishFull` | `gainsBytes` | `gainsBytes` | `finishFull` | - |

- `finishRun`의 `other` 단계의 풀기는 거의 모두 `runFinishPart`입니다. `outsideScriptEnd`의 답은 `{"schema":1}`이라 지름길이 풀지 않고 같은 객체를 씁니다.
- `GainsBytes`는 30회 모두 답을 받았습니다(`gainsBytes`). 답은 같은 Rust 코드가 쓰고, 기기 프로브의 `battle/result`도 같은 모양(드롭 60행)이라 기기에서도 같은 길일 것으로 보지만, 태블릿에서는 `finishRunEngineReads`로 확인해야 합니다.
- PC에서는 두 갈래가 보이지 않습니다. 엔진 길과 Kotlin 길의 파일 일은 같은 순서(현재 계정 파일 `disk.run` → `outside-log.json` 쓰기와 `fsync` → 기간 파일 지우기)로 같은 스레드에서 돕니다.

### 4. 태블릿 결과

중앙값(ms), 차례 순서 `kotlin, rust, engine, engine, rust, kotlin`, 차례마다 5회. 실행 3 / 실행 4.

**데우지 않은 측정(기존 필드).** 2라운드와 같은 두 갈래가 다시 나옵니다.

| 호출 | kotlin #1 | rust #2 | engine #3 | engine #4 | rust #5 | kotlin #6 |
|---|---|---|---|---|---|---|
| `outsideScriptStart` | 6.40 / 7.01 | 6.46 / 6.62 | **11.23 / 7.31** | **9.19 / 10.56** | 6.28 / 6.82 | 6.42 / 6.35 |
| `startRun` | 0.28 / 0.28 | 0.31 / 0.32 | **0.60 / 0.26** | **0.55 / 0.57** | 0.32 / 0.32 | 0.24 / 0.29 |
| `finishRun` | 0.17 / 0.17 | 0.13 / 0.21 | **0.70 / 0.63** | **0.50 / 0.60** | 0.12 / 0.11 | 0.11 / 0.11 |
| `save` | 4.83 / 4.84 | 4.71 / 4.72 | 5.67 / 5.59 | 5.76 / 2.92 | 4.65 / 4.72 | 4.89 / 4.76 |
| `saveOnDiskThread` | 9.42 / 9.56 | 8.90 / 8.89 | 6.21 / 5.47 | 5.71 / 3.96 | 8.54 / 8.57 | 8.67 / 8.90 |

실행 1(`36e533bee`, 데운 측정 없음)도 같습니다: `outsideScriptStart` 6.90, 6.62, **11.14, 8.67**, 6.58, 6.25, `saveOnDiskThread` 8.93, 8.80, 6.84, 6.09, 8.64, 8.55.

**같은 CPU 데우기 뒤의 측정(`scriptWarm`, `saveOnDiskThreadWarm`).** 모든 모드에서 재는 스레드가 프라임 코어(cpu6~7, 4320 MHz)에서 돕니다.

| 호출 | kotlin #1 | rust #2 | engine #3 | engine #4 | rust #5 | kotlin #6 |
|---|---|---|---|---|---|---|
| `outsideScriptStart` | 3.52 / 3.56 | 3.41 / 3.83 | 4.19 / 3.94 | 3.78 / 3.49 | 3.43 / 3.65 | 3.92 / 3.68 |
| `startRun` | 0.15 / 0.15 | 0.15 / 0.16 | **0.13 / 0.13** | **0.11 / 0.13** | 0.15 / 0.16 | 0.14 / 0.14 |
| `finishRun` | 0.21 / 0.22 | 0.18 / 0.18 | 0.28 / 0.28 | 0.22 / 0.22 | 0.17 / 0.17 | 0.17 / 0.18 |
| `saveOnDiskThreadWarm` | 8.75 / 8.53 | 9.07 / 8.48 | **3.18 / 3.02** | **3.20 / 2.84** | 9.08 / 9.12 | 8.46 / 8.39 |

호출별 회차 범위(ms). 데운 측정은 실행 3과 4(엔진 차례 회차 20개, Kotlin 핵심은 `kotlin`과 `rust` 차례 회차 40개)이고, 데우지 않은 측정은 실행 1, 3, 4(엔진 회차 30개, Kotlin 핵심 회차 60개)입니다. "Kotlin 핵심"은 `kotlin`과 `rust` 차례를 합친 값입니다.

| 호출 | 데운 측정 | 데우지 않은 측정 |
|---|---|---|
| 엔진 `outsideScriptStart` 답 JNI | 0.044~0.079 | 0.194~0.395 |
| 엔진 `outsideScriptStart` 답 풀기 | 0.098~0.160 (`outcomeBytes` 20/20) | 0.532~0.949 (`outcomeBytes` 30/30) |
| 엔진 `effectDelete` JNI | 0.506~0.887 | 0.966~3.316 |
| Kotlin 핵심 `outside-period.json delete` | 0.458~0.732 | 0.745~1.716 |
| `outside-log.json` 쓰기와 `fsync`, Kotlin 핵심 | 1.852~2.526 | 2.417~5.458 |
| `outside-log.json` 쓰기와 `fsync`, 엔진 | 1.806~3.985 | 2.921~4.264 |
| 엔진 `runStart` JNI | 0.026~0.038 | 0.053~0.289 |
| 엔진 `runStart` 풀기 | 0.021~0.060 | 0.030~0.138 |
| 엔진 `runFinishPart` JNI | 0.051~0.088 | 0.091~0.201 |
| 엔진 `runFinishPart` 풀기 | 0.123~0.215 (`gainsBytes` 20/20) | 0.258~0.703 (`gainsBytes` 30/30) |

저장(`saveOnDiskThreadWarm`, 실행 3과 4, ms). 주파수는 `capture-disk` 스레드가 저장 뒤 마지막으로 돈 CPU의 주파수입니다.

| 핵심 | `capture-disk`가 cpu0~5(3532 MHz) | `capture-disk`가 cpu6~7(4320 MHz) |
|---|---|---|
| 엔진 `saveState` JNI | 2.006~2.969 (20회, 풀기 0.009~0.038) | 없음 |
| 엔진 저장 전체 | 2.372~3.512 (20회) | 없음 |
| Kotlin 핵심 저장 전체 | 6.021~9.791 (32회) | 5.342~6.394 (8회, 모두 차례의 마지막 회차) |

### 5. 네 질문에 대한 답

1. **엔진 차례에만 있는 느린 갈래는 쓰기가 아니라 CPU 주파수입니다.**
   - `kotlin`과 `rust` 차례에서 재는 스레드는 `outsideScriptStart`와 `startRun`을 cpu0~1에서 2400 MHz로, `finishRun`을 cpu6~7에서 4320 MHz로 돕니다.
   - 엔진 차례에서는 재는 스레드가 cpu0~5 묶음에 있고, 묶음이 748.8 MHz에 머뭅니다. 호출 앞뒤 모두 748.8 MHz인 회차는 `outsideScriptStart` 9.2~12.4 ms, `startRun` 0.55~0.66 ms입니다. `finishRun`은 1363~3072 MHz에서 0.37~0.93 ms입니다.
   - 같은 엔진 차례에서도 `outsideScriptStart` 중에 묶음이 2400 MHz로 올라간 회차(앞 748.8, 뒤 2400)는 `outsideScriptStart` 6.5~7.3 ms, 이어지는 `startRun` 0.17~0.26 ms로 Kotlin과 같습니다(실행 3 차례 3 회차 1, 차례 4 회차 2~3, 실행 4 차례 3 회차 1, 4, 5, 차례 4 회차 3).
   - 실행 대기(`runqueueMs` 0~0.18)와 GC(0회)는 없었습니다.
   - 까닭: 회차 사이의 예약 저장이 Kotlin 핵심은 약 22~33 ms(2400 MHz), 엔진은 약 8~10 ms(748 MHz)입니다(실행 1의 `prelude`). 엔진 차례는 CPU 일이 적어 주파수 관리자가 묶음을 내린 채로 두고, 그다음 가벼운 호출이 낮은 주파수에서 돕니다.
   - 같은 데우기 뒤에는 두 갈래가 사라집니다(위 표).
   - 낮은 주파수는 엔진의 더 가벼운 일이 만든 상태입니다. Kotlin 핵심은 748.8 MHz에서 한 번도 재지 못했으므로, 같은 주파수에서 두 길을 견준 값은 데운 측정뿐입니다.
   - **가정(재지 않음)**: 운영에서는 게임과 화면 읽기가 CPU를 계속 써서 묶음이 이렇게 내려가지 않을 것으로 봅니다. 운영 중에 엔진 호출이 이 상태를 만나는지는 재지 않았습니다.
2. **기간 파일 지우기.** 데운 측정(실행 3, 4)에서 Kotlin 핵심 0.458~0.732 ms, 엔진 `effectDelete` 0.506~0.887 ms로 같습니다. 데우지 않은 측정(실행 1, 3, 4)의 엔진 값 0.966~3.316 ms는 위 1의 낮은 주파수 회차입니다(Kotlin 핵심 0.745~1.716 ms, 2400 MHz). PC는 Kotlin 0.58~0.62, Rust 0.42~0.43입니다.
3. **`finishRun`의 풀기.** `runFinishPart`가 갖습니다(`outsideScriptEnd`의 풀기는 약 0). `GainsBytes`가 모든 답을 받았습니다(`gainsBytes`, 엔진 차례가 있는 보고 셋, 실행 1, 3, 4의 엔진 차례 모두 5/5). 풀기는 데운 측정(실행 3, 4)에서 0.123~0.215 ms, 데우지 않은 측정(실행 1, 3, 4)에서 0.258~0.703 ms(주파수를 따름)입니다.
4. **엔진 save가 1라운드와 2라운드 사이에 바뀐 까닭.**
   - 엔진의 `saveState`는 `capture-disk`(cpu0~5 묶음)에서 돕니다. 그 JNI 시간은 묶음 주파수를 따릅니다(`save`, `saveOnDiskThread`, `saveOnDiskThreadWarm`의 엔진 회차, 주파수는 저장 뒤 그 스레드의 마지막 CPU의 값, ms):

     | 주파수 | 실행 1 | 실행 3 | 실행 4 |
     |---|---|---|---|
     | 748.8 MHz | 8.46~8.63 (3회) | | |
     | 960 MHz | 6.45~6.64 (2회) | | |
     | 1152 MHz | 5.26~5.75 (3회) | 5.14~5.63 (8회) | 5.20~5.47 (5회) |
     | 1363 MHz | 4.85~7.26 (5회) | 4.59~5.45 (9회) | 4.50~5.38 (5회) |
     | 1785~2227 MHz | 3.24~4.67 (1997 MHz, 2회) | | 3.18~3.52 (1785 MHz, 3회), 3.37 (2227 MHz, 1회) |
     | 2400 MHz | 3.03~7.55 (5회) | | |
     | 3532 MHz | | 2.01~3.63 (13회) | 1.95~4.02 (16회) |

   - 낮은 주파수일수록 대체로 느리지만 같은 주파수에서도 흩어집니다(실행 1의 2400 MHz 3.03~7.55). 주파수는 저장 뒤에 읽은 값이라 저장 중의 주파수와 다를 수 있습니다.
   - 1라운드와 2라운드의 차이가 이 주파수 차이라는 것은 **추정**입니다. 두 라운드에는 주파수 기록이 없습니다.
   - 기존 `save`는 두 핵심을 같은 스레드에서 재지 않습니다(위 2). Kotlin 핵심의 상태 쓰기는 `DiskRunner.Direct`라 재는 스레드, 곧 프라임 코어(4320 MHz)에서 4.53~5.62 ms(실행 1, 3, 4)입니다. 엔진은 운영처럼 `capture-disk`에서 돕니다.
   - 운영처럼 두 핵심 모두 `capture-disk`에서 재면(`saveOnDiskThreadWarm`, 위 4의 저장 표), `capture-disk`가 cpu0~5(3532 MHz)일 때 Kotlin 핵심 6.02~9.79 ms, 엔진 2.37~3.51 ms입니다. Kotlin 핵심의 5.34~6.39 ms는 `capture-disk`가 프라임 코어(4320 MHz)로 간 회차(차례마다 마지막 회차)입니다. 중앙값은 Kotlin 핵심 8.39~9.12, 엔진 2.84~3.20으로, 엔진 저장이 약 2.8배 빠릅니다.

### 6. 고친 것

- **가장 큰 원인은 프로브의 측정 조건이었고, 프로브를 고쳤습니다(측정 보정, 속도 이득 아님).**
  - `saveOnDiskThread`(두 핵심의 파일 일을 운영처럼 `capture-disk`에서)와 `scriptWarm`, `saveOnDiskThreadWarm`(모든 모드를 같은 CPU 데우기 뒤에)을 더했습니다. 기존 필드는 이전 라운드와 견주려고 그대로입니다.
  - 운영 코드와 Rust는 측정 이음매 외에 바꾸지 않았습니다. 엔진을 빠르게 보이려고 조정한 것은 없습니다.
- **같은 조건에서 엔진이 아직 느린 곳(다음 라운드 후보).** 같은 데우기 뒤의 중앙값 기준입니다.
  - `finishRun`: 엔진 0.22~0.28 대 Kotlin 0.17~0.22. 차이 약 0.05 ms는 위 2의 엔진만 내는 측정 비용 상한(단계마다 대략 0.04 ms)과 같은 크기이므로, 엔진이 느리다고 보이지 못했습니다. 엔진 쪽 시간의 대부분은 `runFinishPart`의 풀기(0.123~0.215 ms)입니다. `fastFinish`는 `GainsBytes` 외에 `schema`, `failure`, `accountId`, `hadRun`, `unreadable` 다섯 값을 따로 `parseToJsonElement`로 읽습니다. 이 중 어디에 시간이 드는지는 아직 나누지 않았습니다.
  - `outsideScriptStart`: 엔진 3.49~4.19 대 Kotlin 3.52~3.92, Rust 3.41~3.83. 엔진만의 몫은 답 JNI와 풀기 0.14~0.24 ms(측정 비용 포함)이고, 나머지(`outside-log.json` 쓰기와 `fsync`, 기간 파일 지우기, 현재 계정 파일)는 두 길이 같습니다. 차이는 회차 흔들림과 같은 크기입니다.
  - `startRun`(엔진 0.11~0.13 대 0.14~0.16, 엔진만 내는 측정 비용을 안고도)과 저장(위 5의 4)은 엔진이 빠릅니다.

### 7. 쓰기와 스레드 (바꾸기 전과 뒤가 같음)

| 쓰기 | Kotlin 길 | 엔진 길 |
|---|---|---|
| 현재 계정 파일 | `disk.run`(`capture-disk`), `CaptureAccounts.save` | 같음 |
| `outside-log.json` | 부르는 스레드, `OutsideLogRepository.add` | 같음(`HandOver` 효과) |
| `outside-period.json` 쓰기 | 부르는 스레드, `CaptureOutsideSession.persist` | 부르는 스레드, Rust `effect(k)`(`effectWrite`) |
| `outside-period.json` 지우기 | 부르는 스레드, `CaptureOutsideSession.delete` | 부르는 스레드, Rust `effect(k)`(`effectDelete`) |
| 예약 저장의 상태 파일 | `capture-save`에서 `disk.run`(`capture-disk`) | `capture-save`에서 `saveState`(`capture-disk`) |

### 8. 스위치, 같음

- 스위치 `CaptureEngine.exact`는 바뀌지 않았습니다. 새 빠른 길은 없습니다.
- 같음(호스트 라이브러리, `FGA_CAPTURE_SAMPLES` 없음): `CaptureEngineEqualityTest` 합성 16흐름이 스위치 끔과 켬 모두 `differences=0 switchDifferences=0`(responses 97, switches 318). 녹화 흐름 테스트 둘은 샘플이 없어 건너뜀.
- `CaptureEngineTimerTest`: 호출 이름과 단계, 읽은 길(`gainsBytes`, `outcomeBytes`, `finishFull`, `outcomeTree`), 쓰기 이음매(`outside-log.json`, `outside-period.json delete`), 운영에서 쓰기 이음매가 `null`임을 확인합니다.

## C2-5s 라운드 4 (2026-12-14)

설계 0027 C2.7의 네 번째 라운드입니다. 3라운드 planner 확인 실행(`50d562044`, `20261214-155536`)에서 같은 데우기 뒤에도 엔진이 느렸던 `finishRun`(약 0.05~0.1 ms)을 프로브 비용과 나누고, 그 시간이 어디에 드는지 찾아 줄이는 라운드입니다. 기준 커밋은 `rust` `50d562044`입니다.

### 1. 기기 실행

태블릿 HA29GCWH(TB322FC). 실행 전마다 `dumpsys power`의 `mWakefulness`와 `dumpsys window`의 `mCurrentFocus`를 확인했습니다(owner 규칙 2026-12-14). 온도는 실행 전 `dumpsys battery`와 차례 시작 때의 `batteryTempC`입니다.

| 실행 | 폴더 (`build/device-qa/`) | 커밋 | 실행 전 화면 | 앞 창 | 온도(실행 전 / 차례) | 결과 |
|---|---|---|---|---|---|---|
| 1 | - | `7d7914182` | Asleep | `NotificationShade` | 26.3 / - | 돌지 않음: `run.py --build`의 Gradle `:app:packageDeviceTest`가 `java.lang.OutOfMemoryError: Java heap space`(`ApkFlinger.close`)로 멈춤. 기기에는 아무것도 설치하지 않았습니다 |
| 2 | `20261214-175328` | `7d7914182` | Asleep | `NotificationShade` | 25.5 / 25.3~26.5 °C | 통과 3/3 |
| 3 | `20261214-181231` | `7d7914182` | Asleep | `NotificationShade` | 26.7 / 26.5~27.1 °C | 통과 3/3 |
| planner 확인 실행 | - | - | Awake | FGA 베타 `MainActivity` | - | 건너뜀: 태블릿 사용 중(화면 켜짐, FGA 베타가 앞, 2026-12-14 19:32). 5라운드가 이 자리의 "전" 실행을 맡았지만 그것도 태블릿 사용 중이라 돌지 않았습니다(아래 "C2-5s 라운드 5"의 1) |

- 실행 2와 3의 APK는 `run.py` 밖에서 빌드했습니다. 실행 1은 `run.py --serial HA29GCWH --build --native --ocr-model <모델>/PP-OCRv6_rec_small.onnx --ocr-model-kr <모델>/korean_PP-OCRv5_rec_mobile.onnx --suite nativeProbe --cases docs/reference-images/cases/captureProbe.json`이었고(`<모델>`은 주 체크아웃의 `build/orchestration/rust/ocr/models`), 같은 Gradle 명령을 데몬으로 한 번 더 돌린 것(`--stacktrace`만 더함)도 같은 `OutOfMemoryError`로 멈췄습니다. 그 데몬은 같은 작업 트리의 단위 테스트를 여러 번 돌린 데몬이었습니다(`org.gradle.jvmargs=-Xmx1536m`). 데몬을 멈추지는 않았습니다.
  - 실행 2와 3의 APK를 만든 명령(작업 트리 `build/worktrees/c25s4`, `ANDROID_HOME=%LOCALAPPDATA%\Android\Sdk`):
    `./gradlew.bat --no-daemon -Pfga.native=true "-Pfga.ocr.model.kr=<모델>/korean_PP-OCRv5_rec_mobile.onnx" "-Pfga.ocr.model=<모델>/PP-OCRv6_rec_small.onnx" -PfgaDeviceTests=true :app:assembleDeviceTest :app:assembleDeviceTestAndroidTest --console=plain`
    `run.py --build --native --ocr-model --ocr-model-kr`가 넘기는 것(`gradle_command`)과 플래그와 순서가 같고, `--no-daemon`만 더했습니다. 그다음 `run.py`를 `--build` 없이 같은 인자로(`--ocr-model`, `--ocr-model-kr` 빼고) 돌렸습니다.
  - 작업 트리: 빌드 시작 10분 전에 `7d7914182`를 커밋했고, 그사이 추적 파일을 바꾸지 않았습니다. 빌드가 끝난 직후 `git status --short`가 비어 있었고 `HEAD`가 `7d7914182`였습니다. 빌드 도중의 상태는 따로 보지 않았습니다.
  - 보고서에는 커밋 sha가 없습니다. 이번 라운드 코드가 설치되었음을 보이는 것은 두 보고서 모두에서 `scriptWarmBare` 필드가 있는 것, 엔진 차례 `finishRun` 회차 20개(`script` 10, `scriptWarm` 10)의 읽은 길이 모두 `finishBytes`인 것(3라운드 코드에는 없는 이름), `skippedModes`가 비어 있는 것입니다.
- 모든 차례에서 `interactive=false`였습니다. 보고 크기(공백 없는 JSON)는 `captureStateTiming` 하나가 199,134 B와 199,315 B로 256 KB 아래입니다(3라운드 planner 실행 196,974 B).

### 2. 프로브 변경 (측정만, 속도 이득 아님)

- **`scriptWarmBare`**(모드 전부): `scriptWarm`과 같은 순서, 같은 회차(데우기 1회 + 5회), 같은 CPU 데우기(`warmCpus`, 200 ms)를 하되 `CaptureEngine.timer`를 모든 모드에서 `null`로 둡니다(호출마다 `check(engine.timer == null)`). 단계(`outsideScriptStart`, `startRun`, `finishRun`)마다 전체 시간만 남깁니다(`...Ms`, `...MedianMs`, µs로 반올림). `combined.<모드>.scriptWarmBare`에 두 차례를 모은 값이 있습니다.
  - 회차 기록(`IterationLog`)도 하지 않아 `ProbeTrace`가 꺼져 있습니다. 그래서 재는 구간 안에 남는 프로브 일은 세 모드에 같은 `disk.run` 감싸기와 `captureWriteTimer`의 시각 읽기뿐이고, 사건은 기록되지 않습니다(3라운드 2의 "세 모드에 같은 것").
  - `scriptWarmBare`는 `scriptWarm` 뒤에 돕니다. 같은 모드 안에서 `scriptWarm`보다 늦게 재므로 두 값을 서로 빼지 않고, 같은 측정 안에서 모드끼리만 견줍니다.
- 기존 필드는 뜻이 그대로입니다. 바꾼 것은 엔진 `finishRun`의 읽은 길 이름뿐입니다(아래 4: `gainsBytes` 대신 `finishBytes`).
- PC `CaptureC2ScriptSpeedTest`: 회차를 한 벌 더 돌려 타이머 없는 전체(`bare median`)를 찍고, `fast` 차례의 마지막 `runFinishPart` 답으로 읽기를 나눠 잽니다(`C2-5s-4 PC SPLIT`, 500번씩 40묶음의 호출당 중앙값).

### 3. PC에서 본 것 (`kotlin, exact, fast, fast, exact, kotlin`, ms)

`finishRun`, 20회 데운 뒤 30회 중앙값. "전"은 `50d562044` + 위 측정, "뒤"는 `7d7914182`입니다. 다른 작업 트리의 Gradle 빌드가 같은 PC에서 함께 돈 때가 있어 흔들림이 큽니다.

| 항목 | 모드 | 때 | Kotlin #1 | exact #2 | fast #3 | fast #4 | exact #5 | Kotlin #6 |
|---|---|---|---|---|---|---|---|---|
| 전체(타이머 있음) | JIT | 전 | 0.211 | 0.292 | 0.131 | 0.087 | 0.310 | 0.104 |
| | | 뒤 | 0.165 | 0.213 | **0.066** | **0.063** | 0.170 | 0.095 |
| 전체(타이머 없음, bare) | JIT | 전 | 0.162 | 0.185 | 0.102 | 0.089 | 0.265 | 0.128 |
| | | 뒤 | 0.152 | 0.156 | **0.059** | **0.060** | 0.156 | 0.106 |
| ㄴ `runFinishPart` 풀기 | JIT | 전 | - | - | 0.065 | 0.015 | - | - |
| | | 뒤 | - | - | 0.013 | 0.010 | - | - |
| ㄴ `runFinishPart` JNI | JIT | 전 / 뒤 | - | - | 0.044 / 0.040 | 0.043 / 0.041 | - | - |
| 전체(타이머 있음) | `-Xint` | 전 | 1.616 | 8.602 | 0.368 | 0.366 | 8.717 | 2.032 |
| | | 뒤 | 1.651 | 8.686 | **0.235** | **0.240** | 8.833 | 1.580 |
| 전체(타이머 없음, bare) | `-Xint` | 전 | 1.592 | 8.550 | 0.330 | 0.328 | 9.112 | 2.309 |
| | | 뒤 | 1.607 | 8.469 | **0.203** | **0.209** | 8.930 | 1.618 |
| ㄴ `runFinishPart` 풀기 | `-Xint` | 전 / 뒤 | - | - | 0.271 / 0.142 | 0.269 / 0.143 | - | - |
| ㄴ `runFinishPart` JNI | `-Xint` | 전 / 뒤 | - | - | 0.046 / 0.044 | 0.046 / 0.045 | - | - |
| ㄴ `outsideScriptEnd` JNI + 풀기 | `-Xint` | 뒤 | - | 0.034 | 0.0025 | 0.0025 | 0.034 | - |

`fastFinish`의 읽기 나누기(같은 4,785 B 답, 호출당 ms, `fast #3 / #4`):

| 읽기 | JIT 전 | JIT 뒤 | `-Xint` 전 | `-Xint` 뒤 |
|---|---|---|---|---|
| `ReplySpans.of` | 0.0043 / 0.0024 | (쓰지 않음) | 0.070 / 0.072 | (쓰지 않음) |
| 다섯 값 `parseToJsonElement` | 0.0005 / 0.0003 | (쓰지 않음) | 0.028 / 0.029 | (쓰지 않음) |
| `GainsBytes` | 0.0039 / 0.0026 | (`FinishBytes` 안) | 0.134 / 0.136 | (`FinishBytes` 안) |
| `FinishBytes`(답 전체) | - | 0.0028 / 0.0029 | - | 0.131 / 0.136 |
| 엔진 풀기 전체(`runFinish`, 가짜 네이티브) | 0.0058 / 0.0100 | 0.0030 / 0.0032 | 0.259 / 0.255 | 0.140 / 0.142 |

- `-Xint`에서 훑기(`ReplySpans`)와 다섯 값 읽기가 풀기의 약 38%(0.10 / 0.26 ms)였고, 나머지는 `GainsBytes`(0.13 ms)였습니다. 이 둘을 없애 `-Xint` 풀기가 0.27 → 0.14 ms, `finishRun` 전체가 0.37 → 0.24 ms가 되었습니다.
- `-Xint` "뒤" 실행에는 `CanonicalBytes.long()`의 자리마다 나눗셈을 없앤 바꿈이 함께 들어 있었습니다. `GainsBytes`가 0.134~0.136 → 0.135~0.154 ms로 줄지 않아 그 바꿈은 넣지 않았습니다. 그래서 위 `-Xint` 뒤 숫자는 넣은 코드의 값과 같다고 보지만, 그 바꿈 없이 다시 재지는 않았습니다(가정).
- JNI(`runFinishPart`)는 PC에서 0.04~0.046 ms로 라운드 전후 같고, `outsideScriptEnd`는 0.003 ms 아래입니다. 엔진 `finishRun` 전체가 JIT와 `-Xint` 모두 Kotlin 핵심보다 빨라, Rust를 바꿀 비용은 보이지 않았습니다. Rust는 바꾸지 않았습니다.

### 4. 고친 것

- **`FinishBytes`**(`CaptureEngineBytes.kt`): 엔진이 쓰는 `runFinishPart` 답 전체를 바이트에서 바로 읽습니다. 모양은 `{"schema":1,"failure":` 문자열이나 `null` `,"accountId":` 문자열이나 `null` `,"hadRun":` 참거짓 `,"finished":`(또는 `"gains":`, 부르는 쪽이 고른 한 벌) `null`이나 `RunGains` `,"unreadable":` 정수 `}`이고 뒤에 아무것도 없어야 합니다. `RunGains`는 `GainsBytes`와 같은 읽기(`GainsReader`로 옮긴 같은 코드)입니다.
  - 문자열은 `CanonicalBytes.text()`라 역슬래시, 제어 문자, ASCII 밖 바이트가 있으면 받지 않습니다. 정수는 같은 `long()`이고, `unreadable`은 정확한 길과 같이 `Long`을 `toInt()`합니다.
  - 공백, 키 순서, 모르는 키, 겹친 키, 다른 벌의 키, `needsDisk` 답, 따옴표 친 수, 앞의 0, 넘치는 수, 소수 등 조금이라도 다르면 `null`을 돌려주고, 같은 바이트를 3라운드까지의 읽기(`ReplySpans` + 다섯 값 + `GainsBytes`, 그다음 트리)가 읽습니다. `needsDisk` 답은 그 길이 지금처럼 `load` 뒤 다시 부르게 합니다.
- 읽은 길 이름: 바이트 읽기가 받으면 `finishBytes`입니다(3라운드의 `gainsBytes`는 이제 `FinishBytes`가 넘긴 답에서만 나옵니다).
- 스위치 `CaptureEngine.exact = true`이면 `runFinish`가 예전 JNI `runFinish`(네 벌)를 부르고 트리로 읽으므로 `FinishBytes`도 꺼집니다(`finishFull`).
- Kotlin 핵심, 엔진의 다른 호출, Rust는 바꾸지 않았습니다.

### 5. 태블릿 결과 (실행 2 / 실행 3, 차례 순서 `kotlin, rust, engine, engine, rust, kotlin`, 중앙값 ms)

**같은 CPU 데우기 뒤(`scriptWarm`, 엔진 타이머 있음).** 괄호는 3라운드 planner 실행(`50d562044`)입니다.

| 호출 | kotlin #1 | rust #2 | engine #3 | engine #4 | rust #5 | kotlin #6 |
|---|---|---|---|---|---|---|
| `outsideScriptStart` | 4.12 / 4.64 (4.55) | 3.78 / 4.25 (4.43) | 3.58 / 4.30 (3.50) | 3.90 / 3.29 (4.17) | 3.71 / 3.55 (3.25) | 3.35 / 3.81 (3.32) |
| `startRun` | 0.14 / 0.14 (0.14) | 0.15 / 0.15 (0.15) | 0.12 / 0.12 (0.13) | 0.12 / 0.12 (0.12) | 0.15 / 0.15 (0.16) | 0.12 / 0.12 (0.14) |
| `finishRun` | 0.23 / 0.23 (0.20) | 0.16 / 0.17 (0.18) | **0.20 / 0.21** (0.28) | **0.16 / 0.17** (0.23) | 0.16 / 0.16 (0.16) | 0.16 / 0.15 (0.13) |
| `saveOnDiskThreadWarm` | 8.56 / 9.39 (8.97) | 8.80 / 9.26 (9.33) | 3.30 / 3.28 (3.33) | 2.44 / 3.41 (3.25) | 8.47 / 8.46 (9.15) | 9.53 / 8.31 (8.44) |

엔진 `finishRun`의 회차별 값(데운 측정, 엔진 차례 회차 20개, ms): `runFinishPart` 풀기 0.078~0.134(3라운드 planner 실행 0.134~0.219), JNI 0.053~0.072(0.059~0.077), Kotlin 쪽 나머지 0.010~0.027. 읽은 길은 20회 모두 `finishBytes`입니다. 재는 스레드는 cpu6~7(4320 MHz)이었고, 한 회차만 cpu5(3532.8 MHz)에서 시작했습니다.

**엔진 타이머 없이(`scriptWarmBare`).** 세 모드가 재는 구간 안에서 같은 코드를 돕니다.

| 호출 | kotlin #1 | rust #2 | engine #3 | engine #4 | rust #5 | kotlin #6 |
|---|---|---|---|---|---|---|
| `outsideScriptStart` | 4.86 / 4.94 | 4.01 / 4.49 | 4.67 / 3.92 | 4.50 / 4.44 | 3.62 / 4.71 | 4.02 / 3.59 |
| `startRun` | 0.165 / 0.173 | 0.164 / 0.160 | 0.181 / 0.229 | 0.180 / 0.179 | 0.248 / 0.171 | 0.198 / 0.137 |
| `finishRun` | 0.242 / 0.246 | 0.226 / 0.230 | **0.145 / 0.173** | **0.167 / 0.176** | 0.187 / 0.252 | 0.240 / 0.224 |

- 회차 범위(ms, 실행 2와 3): `finishRun` 엔진 0.133~0.394(20회 중 0.25를 넘은 것 2회), Kotlin 핵심(`kotlin`, `rust`) 0.149~0.357. `startRun` 엔진 0.110~0.323, Kotlin 핵심 0.107~0.277. `outsideScriptStart` 엔진 3.48~4.87, Kotlin 핵심 3.11~6.25.
- 모든 모드에서 `scriptWarmBare`의 `finishRun`과 `startRun`이 같은 모드의 `scriptWarm`보다 대체로 깁니다(Kotlin 핵심 `finishRun` 0.15~0.23 → 0.19~0.25). `scriptWarmBare`가 같은 모드에서 나중에 돌기 때문으로 보지만 원인은 재지 않았습니다(가정). 그래서 두 측정의 차이를 프로브 비용으로 읽지 않습니다.

**데우지 않은 측정(기존 `script`).** 3라운드의 낮은 주파수 갈래가 그대로입니다(엔진 차례의 `finishRun`은 20회 모두 재는 스레드가 cpu0~5 묶음, 1363~3321 MHz).

| 호출 | kotlin #1 | rust #2 | engine #3 | engine #4 | rust #5 | kotlin #6 |
|---|---|---|---|---|---|---|
| `outsideScriptStart` | 6.55 / 6.56 | 6.20 / 6.60 | 10.50 / 10.41 | 10.88 / 7.69 | 6.16 / 6.48 | 5.80 / 6.56 |
| `startRun` | 0.30 / 0.28 | 0.28 / 0.32 | 0.77 / 0.78 | 0.57 / 0.27 | 0.26 / 0.32 | 0.26 / 0.29 |
| `finishRun` | 0.25 / 0.25 | 0.13 / 0.13 | 0.59 / 0.61 | 0.41 / 0.33 | 0.12 / 0.11 | 0.12 / 0.11 |

- 엔진 `finishRun`의 `runFinishPart` 풀기는 데우지 않은 측정에서 0.167~0.423 ms(3라운드 planner 실행 0.277~0.520)입니다.

### 6. 바뀐 것

- 엔진 `finishRun`(같은 데우기 뒤, 타이머 있음): 0.28 / 0.23 → 0.20~0.21 / 0.16~0.17 ms(약 25~29% 줄어듦). 풀기는 회차 범위로 0.134~0.219 → 0.078~0.134 ms입니다.
- 타이머 없이 재면 엔진 `finishRun` 0.145~0.176 ms, Kotlin 핵심 0.187~0.252 ms로 엔진이 빠릅니다. 타이머가 있으면 엔진 0.16~0.21, Kotlin 핵심 0.15~0.23으로 흔들림 안에서 겹칩니다. 3라운드에서 엔진이 느리게 보인 0.05~0.1 ms 중 일부가 엔진만 내는 프로브 비용(엔진 타이머)이었다는 것은 재지 않은 가정입니다. 잰 것은 이번 라운드의 풀기 바꿈이 줄인 몫(PC 나누기와 태블릿 풀기 회차 값)뿐이고, 프로브 비용의 몫은 재지도 나누지도 않았습니다(위 5의 순서 효과 때문에 `scriptWarm`과 `scriptWarmBare`를 빼서 나눌 수 없음).
- `outsideScriptStart`, `startRun`, 저장은 바꾸지 않았고 3라운드와 같은 범위입니다.

### 7. 쓰기와 스레드 (바꾸기 전과 뒤가 같음)

- 이번 라운드는 답 읽기만 바꿨습니다. 읽기는 부르는 스레드에서 돌고(바이트 배열 하나를 한 번 훑음), 파일 일과 그 스레드(`disk.run`의 `load`, 현재 계정 파일, `outside-log.json`, `outside-period.json`, 예약 저장)는 3라운드 7의 표와 같습니다. 옮기거나 더한 쓰기는 없습니다(C2.12).

### 8. 스위치, 같음

- 스위치: `CaptureEngine.exact = true`이면 `FinishBytes`를 포함해 1~4라운드의 빠른 길이 모두 꺼집니다(`CaptureEngineFinishBytesTest.theExactSwitchReadsTheFullReplyAndNeverThePartBytes`: 빠른 길은 `runFinishPart`와 `finishBytes`, 정확한 길은 `runFinish`와 `finishFull`).
- `CaptureEngineFinishBytesTest`(새로 더함). 바이트 읽기가 받으면 그 값이 트리 읽기(정확한 길과 같은 `text`/`bool`/`long().toInt()`/`RunGains` 풀기)와 같고, 받지 않으면 `null`입니다. 엔진을 거친 비교는 가짜 네이티브로 같은 답을 `exact` 켬과 끔에 줍니다.
  - 엔진이 쓰는 모든 모양: 두 벌 각각 실패(`tooLarge`, `outOfMemory`, `malformed`, 주회 있음과 없음), 주회 없음, `times_ran` 있음과 없음(`null` 벌), 빈 `RunGains`, `unreadable` 0, 1, 2, 7, `Int.MAX_VALUE`, `Int.MAX_VALUE + 1`, `Long.MAX_VALUE`, DEL과 `/`가 든 계정. 모두 바이트 읽기가 받고 트리와 같으며, 두 엔진 길이 같습니다.
  - 어댑터 답 묶음(`adapter-replies.json`): `runFinishPart.finished`와 `runFinishPart.gains` 둘만 받고 트리와 같습니다.
  - 이스케이프(`\"`, `\\`, `\u0001`, `\n`)와 ASCII 밖 문자(한글, 서로게이트 짝, `é`)가 든 계정과 실패 문자열: 바이트 읽기가 넘기고, 두 엔진 길이 같습니다.
  - 엔진 모양이 아닌 답 23가지(위 4의 목록): 바이트 읽기가 넘기고, 두 엔진 길이 같습니다. 벌마다 자기 키만 받습니다.
  - 무작위 답 3,000개(무작위 `RunGains`, `Long`/`Int` 끝값, 따옴표·역슬래시·제어 문자·한글·이모지가 든 문자열): 바이트 읽기가 받은 것은 트리와 같고, 모든 답에서 두 엔진 길이 같습니다.
  - 한 바이트 바꿈 20,000개(바꾸기, 끼우기, 지우기): 바이트 읽기가 받은 것은 모두 트리와 같습니다.
  - 진짜 Rust 작성기(호스트 `fga_ffi.dll`, `FGA_C2_ENGINE_LIB`): 트래커로 주회 120번(무작위 드롭, QP, 인연, 퀘스트, `finishRun()`과 `finishRun(entry)`, 시작 없는 마무리)을 돌려 엔진이 쓴 `runFinishPart` 답을 모두 바이트 읽기가 받고 트리와 같음을 봅니다. 2라운드에 `GainsBytes`용 무작위 작성기 장치는 없었습니다(2라운드는 golden과 Kotlin 인코딩으로 봄). 그래서 이 테스트를 새로 넣었습니다. 이 테스트(`everyRunFinishReplyTheRealEngineWritesReadsFromTheBytesAsTheTreeReadsIt`)는 `FGA_C2_ENGINE_LIB`가 없으면 건너뜁니다. Main CI는 이 변수를 두지 않으므로 CI에서는 돌지 않고, 이 PR에서는 로컬 호스트 라이브러리로만 돌았습니다.
- 같음(호스트 라이브러리, `FGA_CAPTURE_SAMPLES` 없음): `CaptureEngineEqualityTest` 합성 16흐름이 스위치 끔과 켬 모두 `differences=0 switchDifferences=0`(steps 283, responses 97, switches 318). 녹화 흐름 테스트 둘은 샘플이 없어 건너뜀.
- `CaptureEngineTimerTest`: 빠른 길의 읽은 길이 `finishBytes`가 되었습니다.
- 보호 줄을 끄고 테스트가 실패하는지 확인했습니다(끈 뒤 되돌림):
  - `fastFinish`의 `FinishBytes` 줄을 지우면 `CaptureEngineTimerTest.aSetTimerSeesWhichReaderTookTheReply`와 `theExactSwitchReadsTheFullReplyAndNeverThePartBytes`가 실패.
  - `FinishBytes.read`의 `done()`을 지우면 `aReplyOffTheEngineLayoutIsLeftToTheTreeAndReadsTheSame`과 `singleByteChangesToARunFinishReplyReadTheSameOnTheBytesAndTheTree`가 실패.
  - 끝의 `take(CLOSE)`를 지우면 위 둘과 모양, 어댑터, 무작위, 스위치 테스트까지 6개가 실패.
  - 벌 키를 늘 `"gains"`로 두면 `eachPartReaderTakesOnlyItsOwnKey`와 모양, 어댑터, 무작위, 스위치 테스트 5개가 실패.

### 9. 완료 기준 5와 멈춤 조건

완료 기준 5(같은 CPU 데우기 뒤의 태블릿 중앙값, 실행 2와 3):

- 응답 처리(1): 이번 라운드는 바꾸지 않았습니다.
- 저장(2): 엔진이 빠릅니다(`saveOnDiskThreadWarm` 엔진 2.44~3.41, Kotlin 핵심 8.31~9.53 ms).
- `outsideScriptStart`(3): 느리지 않습니다. 데운 측정 엔진 3.29~4.30, Kotlin 핵심 3.35~4.64 ms이고, 타이머 없이도 엔진 3.92~4.67, Kotlin 핵심 3.59~4.94 ms로 흔들림 안에서 겹칩니다.
- `startRun`(3): 데운 측정에서 엔진이 빠릅니다(0.118~0.120 대 0.122~0.153 ms). 타이머 없이는 엔진 0.179~0.229, Kotlin 핵심 0.137~0.248 ms로 흔들림 안입니다.
- `finishRun`(3): 타이머 없이 엔진이 빠릅니다(0.145~0.176 대 0.187~0.252 ms). 타이머가 있으면 흔들림 안에서 겹칩니다(0.16~0.21 대 0.15~0.23 ms).
- 데우지 않은 측정에서는 엔진의 `outsideScriptStart`, `startRun`, `finishRun`이 여전히 느립니다. 3라운드 5의 1(엔진 차례의 낮은 CPU 주파수)과 같은 갈래이고, 이번 라운드는 그것을 바꾸지 않았습니다. 운영에서 이 상태를 만나는지는 재지 않았습니다(3라운드의 가정 그대로).

멈춤 조건(C2.7):

- **"그 라운드의 이득이 모두 5% 미만"은 아직 아닙니다.** 이번 라운드 `finishRun`이 같은 데우기 뒤 약 25~29%(planner 실행 0.28 / 0.23 → 0.20~0.21 / 0.16~0.17 ms) 줄었습니다. `outsideScriptStart`, `startRun`, 저장은 이번 라운드에 바꾸지 않아 이득이 0%이고, 3라운드 planner 실행과의 차이는 흔들림 안입니다.
- 엔진 `finishRun`에 남은 시간(데운 측정): `runFinishPart` JNI 0.053~0.072 ms(Rust의 주회 마무리, 답 쓰기와 크기 세기 두 번, 인덱스 배열 셋 넘기기)와 4.8 KB 답을 한 번 읽어 `RunGains`(드롭 60행)를 만드는 0.078~0.134 ms입니다. 읽기는 이제 "모든 바이트를 한 번 읽기"이고, JNI는 PC에서 0.04 ms입니다. 둘 중 무엇을 더 줄일 수 있는지는 재지 않았습니다.
- 그래서 멈춤 여부는 다음 라운드에서 `finishRun`의 이득이 5% 미만인지로 판단하는 것이 C2.7의 규칙에 맞습니다. 타이머 없는 비교에서 흔들림을 넘어 Kotlin보다 느린 엔진 호출은 없습니다. 다만 모든 호출이 빠르지는 않습니다. 차례 중앙값(엔진 4개, Kotlin 핵심 8개)의 중앙값으로 `startRun`은 엔진 약 0.180 대 Kotlin 핵심 약 0.168 ms(차례 범위 0.179~0.229 대 0.137~0.248), `outsideScriptStart`는 엔진 약 4.47 대 Kotlin 핵심 약 4.25 ms(3.92~4.67 대 3.59~4.94)로 엔진이 조금 길지만 범위가 겹칩니다. 빠른 것은 `finishRun`(엔진 약 0.170 대 Kotlin 핵심 약 0.235 ms, 0.145~0.176 대 0.187~0.252)과 저장(`saveOnDiskThreadWarm`, 데운 측정, 엔진 약 3.29 대 Kotlin 핵심 약 8.68 ms)입니다.

## C2-5s 라운드 5 (2026-12-14)

설계 0027 C2.7의 다섯 번째 라운드입니다. 4라운드 태블릿 실행(`20261214-175328`, `-181231`)에서 엔진 응답 처리의 큰 단계로 보인 `load`(`friend/top`, `follower/list`)와 `merge`(`battle/result`)가 무엇이고 어디에 시간이 드는지 나누고, 운영이 응답마다 만나는 가장 큰 단계를 고치는 라운드입니다. 기준 커밋은 `rust` `0975daaaa`입니다(4라운드 실행 2와 3의 `7d7914182`와 코드가 같고, 그 뒤 커밋은 이 문서뿐).

### 1. 기기 실행

태블릿 HA29GCWH(TB322FC). owner 규칙(2026-12-14)대로 실행마다 바로 전에 `dumpsys power`의 `mWakefulness`와 `dumpsys window`의 `mCurrentFocus`를 읽었습니다. 두 번 모두 화면이 켜져 있고 FGA 베타가 앞이라 돌리지 않았습니다. 기다리거나 다시 시도하지 않았습니다.

| 실행 | 폴더 | 커밋 | 실행 전 화면 | 앞 창 | 온도(실행 전) | 결과 |
|---|---|---|---|---|---|---|
| 전 | - | `0975daaaa`(작업 트리 `build/worktrees/c25s5-base`) | Awake (20:00:25) | `io.github.fate_grand_automata.beta/...MainActivity` | 31.1 °C | 돌지 않음: 태블릿 사용 중. 빌드도 하지 않았습니다 |
| 뒤 | - | `d71720d44` | Awake (20:19:32) | `io.github.fate_grand_automata.beta/...MainActivity` | 29.3 °C | 돌지 않음: 태블릿 사용 중. 빌드도 하지 않았습니다 |
| planner 확인 실행 | `20261214-220442` | `9e78ee227`(`rust`, #1020 병합분) | Asleep (21:57:41) | `NotificationShade` | 24.5 / 24.7~25.7 °C | 통과 3/3 |

- 그 앞 19:51에도 한 번 읽었고(실행 전 확인이 아님) 같은 상태였습니다(Awake, FGA 베타 `MainActivity`, 30.7 °C).
- 프로브 실행은 5회 중 0회를 썼습니다. 이 라운드에는 태블릿 숫자가 없습니다. 아래 태블릿 값은 모두 4라운드 실행 2와 3(이번 라운드의 "전"과 같은 코드)입니다.

### 2. `load`는 무엇인가

- **읽는 파일**: `accounts/<id>/friends.json`(서포트 명단). 프로브에서 9,006,036 바이트입니다(합성 친구 6,000명 × 8칸, C2-0 "상태 크기"의 값과 같음). 상태 파일(`account-state.json`) 읽기가 아닙니다.
- **길**: 엔진 `roster` 호출이 그 계정의 명단이 있는데(`hasRoster`, Kotlin `entry.stored.friendCount != null`) 읽어 둔 명단이 없으면 아무것도 바꾸지 않고 `needsDisk`로 답합니다. Kotlin이 `disk.run { load() }`로 디스크 스레드에서 `load`를 부르고(`engine.rs` `load`의 `Want::Roster`, `roster::read_friends_file_capped`), 같은 `roster`를 다시 부릅니다. 그래서 `roster`가 두 번, `load`가 한 번입니다.
- **Rust가 하는 일**: 파일 바이트를 메모리로 읽기(`file_bytes`) → C1 JSON 해석기로 테이프 만들기(`file_tape`, `text::Text` + `json::read` + `Store`) → 테이프에서 명단 만들기(`decode_roster`: 친구마다 문자열 복사, 목록, 칸, `Arc`, 친구 색인 해시 표, 읽기 계량 `Meter`). 압축은 없습니다(`friends.json`은 평문).
- **PC에서 나눈 값**(임시 계측, 커밋 전 지움; Kotlin 속도 테스트가 쓴 같은 `friends.json`, `--release`, 5회 데운 뒤 20회 중앙값, ms):

  | 단계 | 1회째 | 2회째(PC에 다른 일이 돌 때) |
  |---|---:|---:|
  | 파일 열기 | 0.13 | 0.22 |
  | 바이트 읽기 | 2.61 | 3.88 |
  | 테이프 만들기(C1 해석기) | 43.41 | 54.50 |
  | 명단 만들기 | 26.41 | 34.95 |
  | `read_friends_file_capped` 전체 | 73.33 | 99.17 |

  테이프 길이 11,454,048 바이트, 읽기 계량 14,513,740 바이트. 태블릿 `load`(62~93 ms)는 PC 1회째와 같은 크기입니다. 태블릿에서는 나누어 재지 않았습니다(기기 실행 없음).
- **운영도 응답마다 만납니다.** 처음 한 번이나 세션마다가 아닙니다.
  - 엔진은 명단을 응답 하나 동안만 듭니다(C2.12의 1). 읽어 둔 명단(`session.loaded`)은 다음 호출 하나만 씁니다(`a_load_serves_only_the_next_call_and_only_its_account`).
  - 그래서 명단이 이미 있는 계정의 `friend/top`과 `followerInfo`가 있는 `follower/list`(서포트 목록을 받을 때마다)는 매번 `load`를 부릅니다. 계정이 상주인지(C2.8의 상주 규칙)와는 관계없습니다. 상주는 상태(`account-state.json`)의 규칙이고 명단에는 상주가 없습니다.
  - 프로브의 계정 `7001`은 색인에 있고 명단이 있어 운영과 같은 길입니다. 프로브가 운영에 없는 `load`를 만들지는 않습니다.
  - 프로브와 운영의 차이는 크기입니다. 합성 명단은 실제보다 6~10배 큽니다(실제 최대 KR 866,290, JP 1,424,763 바이트). 같은 명단을 잘라 다시 쓴 파일로 잰 PC 값(위 2회째와 같은 때): 600명 900,636 바이트 13.13 ms, 950명 1,425,986 바이트 14.68 ms, 1,500명 2,251,536 바이트 29.40 ms, 3,000명 4,503,036 바이트 39.42 ms. 같은 때 잰 9,006,036 바이트(99.17 ms)와 견주면 실제 크기 명단의 `load`는 프로브 값의 약 13~15%로 봅니다(태블릿에서 재지 않은 추정).
- **Kotlin은 같은 자리에서 같은 일을 합니다.** `CaptureAccounts.applyFriends`가 `friendCount`가 있으면 `roster(id)` → `disk.run { FriendRoster.fromStream }`으로 `friends.json`을 매번 디스크에서 읽고 다 풉니다. 메모리에 두는 명단은 캡처 폴더가 없을 때(`memoryRosters`)뿐입니다. 그래서 Kotlin이 메모리에 들고 엔진만 다시 읽는 것은 없습니다.
  - PC에서 Kotlin의 그 읽기(`CaptureAccounts.roster("7001")`, 같은 9,006,036 바이트 파일, `CaptureC2FriendSpeedTest`에 임시로 한 줄 더해 잼, 커밋 전 지움): 중앙값 66.45 ms(55.71~105.41). 엔진 `load`(73.33 ms)와 같은 크기입니다. 둘을 번갈아 재지 않아 어느 쪽이 빠르다고 하지 못합니다.
  - C2-0의 `friend/top` `kotlin rest` 31.84 ms는 C2-0 5에서 믿지 않기로 한 칸입니다(해석 시간이 두 무리로 갈림). Kotlin은 `friend/top`에서도 명단을 읽고(위 66 ms), 갱신(PC 약 97 ms)과 쓰기(PC 약 80 ms)를 하므로, 그 32 ms는 Kotlin의 실제 나머지가 아닙니다.

### 3. `merge`는 무엇인가

- `battle/result`의 `cache.updated`(`userItem` 60행, `userSvt` 6행, `userQuest` 1행, `userGame` 1행)를 계정 상태에 합칩니다(`merge::merge_capped` → `reduce`).
- **PC에서 나눈 값**(임시 계측, 커밋 전 지움; 엔진 PC 장치 `rust_engine_times_on_the_pc`의 `battle/result` 25회 평균, 바꾸기 전, ms):

  | 단계 | 한 번 |
  |---|---:|
  | 있던 표의 행 나누기(`canon::items`, 갱신이 있는 표마다) | 3.30 |
  | 있던 표의 모든 행에 키 만들기와 키 지도(`first`) | 3.26 |
  | 들어온 행 나누기와 키 | 0.04 |
  | 들어온 행 반영 | 0.011 |
  | 표 텍스트 다시 만들기(`join`) | 0.04 |
  | 표 목록 복사, `replaced`, `deleted`, 같음 판정, 새 상태 | 0.001 미만씩 |
  | 다시 읽힘 확인(`fits_read`) | 0.001 |
  | 엔진 쪽(상한 합, 답 쓰기, 반영) | 0.05 |
  | `merge_capped` 전체 | 7.46 |

- **응답이 아니라 상태에 비례합니다(확인).** 두 큰 단계는 모두 있던 `userSvt` 표 26,500행(약 4.9 MB)을 훑는 일입니다. 행 나누기는 표의 모든 바이트를 한 번 읽고, 키 지도는 행마다 키를 만들어 복사본(26,500개 할당)을 해시 표에 넣습니다. 응답은 그중 6행만 바꿉니다.
  - `join`이 작은 까닭: 프로브는 같은 `battle/result`를 되풀이하므로 두 번째부터 `userSvt`와 `userItem` 행이 같아 그 표는 다시 만들지 않고, `@N@`가 바뀌는 `userGame`만 다시 만듭니다. 운영의 전투는 덱 서번트의 경험치가 바뀌므로 `userSvt` 표 텍스트(4.9 MB)를 한 번 복사합니다.
  - `fits_read`는 크기만 셉니다(`Count` 싱크). 5 MB 상태는 거친 상한 안이라 텍스트를 훑지 않습니다.
- 태블릿 `merge`는 29~37 ms로 PC의 4~5배입니다. `load`는 태블릿과 PC가 같은 크기라 이 차이는 PC 대 태블릿의 일반 속도로 설명되지 않습니다. 작은 할당 26,500개와 그 해제(키 지도)가 기기의 할당기에서 더 비싸다는 것은 **가정**입니다(태블릿에서 나누어 재지 않음).
- 운영도 응답마다 만납니다: 주회 중의 `battle/result`마다, 그리고 `userSvt`처럼 큰 표를 갱신하는 모든 응답에서 그 표 크기만큼입니다. 실제 상태 크기(4,854,654~5,273,646 바이트)는 프로브(4,958,349)와 같은 크기대입니다.

### 4. 고친 단계와 까닭

- 프로브 숫자로는 `load`(62~93 ms)가 `merge`(29~37 ms)보다 큽니다. 그러나 운영 크기로 보면 순서가 바뀝니다.
  - `load`는 명단 크기에 비례하고, 프로브 명단은 실제의 6~10배입니다(위 2). 실제 크기에서는 PC 약 13~15 ms입니다.
  - `merge`는 상태 크기에 비례하고, 프로브 상태는 실제와 같은 크기입니다. 실제 크기에서도 태블릿 29~37 ms입니다.
  - 횟수: `battle/result`는 전투마다, `follower/list`는 서포트 목록을 받을 때마다로 봅니다. 운영에서 응답별 횟수는 재지 않았습니다.
- 그래서 운영이 응답마다 만나는 가장 큰 단계로 `merge`를 고쳤습니다. `load`는 다음 라운드 후보로 남깁니다(아래 9).
- `load`를 이번에 고치지 않은 까닭(숫자와 함께): 시간의 59%가 테이프 만들기(C1 해석기, `file_tape`)이고 36%가 명단 만들기입니다. 테이프 만들기는 `parse`와 같은 C1 해석기라 이번 라운드에서 바꾸지 않습니다(프롬프트, C1s의 몫). 테이프를 거치지 않는 길(상태 읽기의 정규 텍스트 빠른 길과 같은 방식)은 읽기 계량(`READ_MEMORY`)과 `TooLarge` 판정, 쓰기 쪽 `read_back` 셈과 같은 결과를 보여야 해서 한 라운드의 덧붙임으로 넣지 않았습니다. 명단 만들기의 할당을 줄이면 계량 값이 바뀌어 쓰기 쪽 셈(`RosterEntry::new`의 `Tally`)도 함께 바뀌어야 합니다.

### 5. 고친 것

- `merge_updated_rows`(`merge.rs`): 있던 표의 모든 행에 지금처럼 키를 만들되(`row_key`), 키 지도에는 들어온 행이 가진 키만 넣습니다. 들어온 행의 키를 먼저 모아 두고(`wanted`), 있던 행의 키가 그 안에 있고 아직 지도에 없을 때만 그 행의 자리를 넣습니다.
- 결과가 같은 까닭: 원래 지도는 있던 행의 키마다 처음 자리를 들고, 반영 단계는 들어온 행의 키로만 찾습니다. 새 지도는 그 찾는 키들에 대해 같은 처음 자리를 들고, 반영 단계(찾기, 같은 행 비교, 덧붙이기와 그 키 넣기)는 바꾸지 않았습니다.
- 실패가 같은 까닭: 있던 행마다 지금처럼 `row_key`를 한 번 부르고(형식이 틀린 행은 갱신이 그 행을 가리키지 않아도 `Malformed`), 들어온 행에는 `wanted`를 만들 때와 반영 단계에서 두 번 부릅니다(같은 행에 같은 결과라 실패 여부가 같음). 같은 행 쌍에 `canon::equal`을 부릅니다. 지도 `first`의 `try_reserve`(있던 행 수 + 들어온 행 수)는 그대로입니다. 새로 생긴 들어온 키의 집합 `wanted`도 들어온 행 수만큼 `try_reserve`로 먼저 잡고, 실패하면 `first`와 같이 `OutOfMemory`입니다(설계 0027 C2의 규칙: 입력 크기에 따른 메모리는 키 색인을 포함해 `try_reserve`를 거침). 실패로 바뀌는 `try_reserve` 자리는 이 둘입니다. 그 밖의 작은 할당(키 복사본, 행 목록)은 전과 같이 실패하지 않는 할당입니다. 들어온 행이 없으면 지금처럼 있던 행을 보지 않고 `Ok(false)`입니다. 상한(C2.8)과 `TooLarge`, `fits_read`, `join`은 바꾸지 않았습니다.
- 스위치가 필요 없는 까닭: 빠른 길을 옆에 둔 것이 아니라 같은 함수의 같은 출력을 더 적은 할당으로 내는 바꿈입니다. 돌려주는 값, 실패, 파일 바이트가 모든 입력에서 같습니다(아래 8의 차등 테스트). 할당 실패는 `first`의 예약 자리가 같고, `wanted`의 예약(들어온 행 수만큼, 위 실패 항목)이 하나 더 생겼습니다. 할당기가 실패할 때만 나뉘는 자리입니다. `CaptureEngine.exact`는 Rust까지 닿지 않는 Kotlin 쪽 스위치이고(1~4라운드의 빠른 길은 모두 Kotlin 답 읽기), 이 바꿈에는 끌 길이 없습니다. 바꾸기 전 함수는 테스트 안에 기준 구현으로 남겨 두 구현을 견줍니다.

### 6. PC 결과

엔진 PC 장치(`rust_engine_times_on_the_pc`, 20회 데운 뒤 5회 중앙값, ms). 차례는 `전, 뒤, 뒤, 전`(전 = `0975daaaa`, 뒤 = `d71720d44`)입니다. PC에 다른 일이 함께 돌아 `friend/top`, `follower/list` 값은 차례끼리 흔들립니다(두 응답의 코드는 바꾸지 않았습니다).

| 응답 | 단계 | 전 #1 | 뒤 #2 | 뒤 #3 | 전 #4 |
|---|---|---:|---:|---:|---:|
| `battle/result`(주회 중) | `merge` | 5.04 | 4.00 | 3.22 | 5.97 |
| | 응답 전체 | 5.17 | 4.13 | 3.35 | 6.10 |
| `friend/top` | 응답 전체 | 192.01 | 229.27 | 239.80 | 260.65 |
| `follower/list` | 응답 전체 | 76.58 | 173.92 | 83.62 | 93.28 |

- `battle/result`의 `merge`: 전 5.04~5.97 → 뒤 3.22~4.00 ms(두 차례 평균 5.51 → 3.61, 약 34% 줄어듦). 같은 날 따로 돌린 뒤 3회는 응답 전체 3.18~3.34 ms였습니다.
- 줄어든 몫은 위 3의 키 지도(3.26 ms)입니다. 남은 것은 행 나누기(약 3.3 ms, 표의 모든 바이트를 한 번 읽기)입니다.

### 7. 태블릿 결과

- 이번 라운드에는 없습니다(위 1). 4라운드 실행 2와 3이 이번 "전"과 같은 코드이고, 엔진 차례의 `battle-result-collecting` `merge`(JNI + 풀기)는 37.08, 29.29 / 29.88, 33.91 ms, 응답 전체는 41.11, 32.87 / 32.47, 37.77 ms입니다.
- 태블릿의 이득은 재지 않았습니다. PC의 이득 비율(약 34%)이 태블릿에서도 같다는 것은 **가정**이고, 위 3의 가정(할당기)이 맞으면 태블릿 이득은 더 클 수 있습니다. planner 확인 실행(위 1의 빈 행)이 이 라운드의 태블릿 숫자가 됩니다. "전"은 4라운드 실행 2와 3을 쓸 수 있습니다(같은 코드, 다른 때).
- **planner 확인 실행(`20261214-220442`, `9e78ee227`)**: 엔진 차례 #3, #4의 `battle-result-collecting` `merge`(JNI + 풀기)는 23.26, 23.07 ms, 응답 전체는 27.5, 26.7 ms입니다. 4라운드 실행 2와 3(같은 기준 코드, 다른 때)의 `merge` 네 값 29.29~37.08 ms(평균 32.54)와 견주면 평균 23.17 ms로 약 29% 줄었습니다. 이번 두 값이 4라운드 네 값의 가장 작은 값(29.29)보다도 6 ms 넘게 작고, 이번 두 차례는 서로 0.2 ms 안입니다.
  - 바꾸지 않은 응답은 4라운드와 같은 크기입니다(엔진 `friend-top` 211.3~219.2, `follower-list` 132.4~135.5, `load` 63.4~64.1 / 91.0~92.3, `home-top` 16.5~16.8, `login-top` 67.3~67.4 ms). Kotlin과 Rust 파서 차례도 4라운드와 같은 크기입니다(`battle-result` Kotlin 181.0, 185.6 ms).
  - 메모리(`modes[].memory`, 엔진 차례 시작 중앙값): 네이티브 힙 7,351,472 / 7,355,648 바이트, 자바 힙 3,403,968 / 3,621,056 바이트로 4라운드 실행 3(7,352,592 / 7,356,912, 3,403,984 / 3,621,072)과 같은 크기입니다.
  - 남은 태블릿 `merge` 23 ms는 PC 뒤 값(3.22~4.00 ms)의 약 6~7배입니다. 위 3에서 PC에 남은 큰 몫은 행 나누기(약 3.3 ms)였으므로, 태블릿에서도 남은 시간의 대부분이 행 나누기라는 것은 **가정**입니다(태블릿에서 나누어 재지 않음). 줄어든 몫(약 9 ms)이 PC에서 줄어든 몫(약 1.9 ms)보다 큰 것은 위 3의 할당기 가정과 맞는 방향이지만 증명은 아닙니다.

### 8. 쓰기, 스레드, 메모리, 같음

- **쓰기와 스레드**: 바뀌지 않았습니다. `merge`는 부르는 스레드에서 계산만 하고 파일을 건드리지 않습니다(C2.12). `load`, 명단 쓰기, 진단 쓰기, 기간 파일 효과는 3라운드 7의 표와 같습니다.
- **메모리**: 상주하는 것은 바뀌지 않았습니다(상태, 명단, 기간). `merge` 한 번 동안의 일시 할당이 줄었습니다: 있던 행마다의 키 복사본(26,500개)이 없어지고, 들어온 행의 키(이 응답에서 최대 60개)만 둡니다. 키 하나는 `row_key`가 쓰는 모양 그대로 필드 이름 앞의 8 바이트 길이 + 필드 이름 + 값 앞의 8 바이트 길이 + 값입니다(`userSvt`의 `id` 키는 8 + 2 + 8 + 값 길이, 프로브의 `id` 5001~31500은 22~23 바이트). 지도의 예약 크기는 그대로이고, 들어온 키의 집합(`wanted`)도 들어온 행 수만큼 `try_reserve`로 먼저 잡습니다(실패하면 `OutOfMemory`). 태블릿 `modes[].memory`는 기기 실행이 없어 재지 못했습니다. 4라운드 엔진 차례의 값(실행 2와 3): 네이티브 힙 시작 7,352,560~7,357,664, 주회 뒤 12,322,144~12,326,928 바이트, 자바 힙 시작 3,395,744~3,621,072, 주회 뒤 3,555,488~3,756,240 바이트.
- **같음**
  - Rust 단위 테스트(`merge.rs`): `the_updated_rows_merge_matches_the_whole_table_key_map_on_random_tables`(무작위 표 20,000개, 표 다섯 종류: `id` 키, 고정 키 셋, `...Id` 키 묶음, 따옴표 친 키, `null`·배열 키, 키 없는 행, 형식이 틀린 행, 겹친 키; 바꾸기 전 함수와 결과·행·실패가 같음, 바뀜·그대로·실패가 각각 2,000개 넘게 나옴), `the_first_current_row_with_a_key_takes_the_update_and_later_twins_stay`, `a_malformed_current_row_fails_the_merge_even_when_no_update_names_it`, `an_empty_update_leaves_even_a_malformed_table_alone`.
  - C2 corpus와 golden(바이트 비교, `cargo test --workspace`): `c2_merge`(병합 corpus), `c2_steps`(단계별 golden, 합성), `c2_engine`(엔진 재생, 어댑터 답), `c2_battles`, `c2_friends`, `c2_outside`, `c2_cap`, `c2_read_paths`, `c2_old_files`, `c2_response`, `c2_calc`, `corpus`, `differential` 모두 통과. 녹화 표본을 쓰는 테스트는 `FGA_CAPTURE_SAMPLES`를 두지 않아 건너뜀입니다(`build/captures/`, `build/c2-goldens/`, `build/c2-steps/`는 열지 않음).
  - 합성 16흐름(`CaptureEngineEqualityTest`, 호스트 `fga_ffi.dll` = 이 브랜치): 스위치 끔과 켬 모두 `differences=0 switchDifferences=0`(responses 97, switches 318). 녹화 흐름 테스트 둘은 샘플이 없어 건너뜀.
  - 보호 줄을 끄고 테스트가 실패하는지 확인했습니다(끈 뒤 되돌림):
    - `!first.contains_key(...)`를 지우면(나중 행이 자리를 덮음) `the_first_current_row_with_a_key_takes_the_update_and_later_twins_stay`와 무작위 테스트가 실패.
    - 들어온 행의 키를 `wanted`에 넣지 않으면 같은 두 테스트가 실패.
    - 들어온 키가 없을 때 있던 행의 `row_key`를 건너뛰면(`!wanted.is_empty() &&`) `a_malformed_current_row_fails_the_merge_even_when_no_update_names_it`와 무작위 테스트가 실패.

### 9. 완료 기준 5와 멈춤 조건

완료 기준 5(태블릿 숫자는 4라운드 실행 2와 3, 이번 라운드는 기기 실행 없음):

- 응답 처리(1): 4라운드 숫자로 엔진이 잰 응답 모두에서 Kotlin보다 빠릅니다(`login/top` 64~70 대 90~103, `friend/top` 211~218 대 379~386, `follower/list` 132~136 대 220~236, `home/top` 13.5~15.8 대 125~139, `battle/result` 32~41 대 185~194, `item/use` 15~18 대 124~129 ms). 이번 라운드는 `battle/result`만 바꿨고 태블릿 값은 아직 없습니다.
- 저장(2)과 시작·끝(3): 이번 라운드에 바꾸지 않았습니다. 4라운드 9의 판정 그대로입니다.

멈춤 조건(C2.7): **닿지 않았습니다.**

- 이번 라운드의 이득은 `battle/result` `merge`가 PC에서 약 34%로 5%를 넘습니다(태블릿은 재지 못함).
- 응답마다 남은 것(4라운드 태블릿 단계, ms)과 그 종류:

| 응답 | 남은 큰 단계 | 종류 |
|---|---|---|
| `login/top` | `parse` 63~69 | C1 해석기(압축 해제와 모든 바이트 읽기 포함). C1s의 몫 |
| `friend/top` | `parse` 137~139, `load` 62~64, `roster` 6.5~7, `other` 4~4.4(`release`) | `parse`는 C1s. `load`는 줄일 수 있는 일(테이프를 거치지 않는 읽기, 명단 만들기의 할당)이 남아 있음. 다음 라운드 후보 |
| `follower/list` | `load` 88~93, `roster` 9~20, `parse` 8.7~9 | `load`는 위와 같음. `roster`(2회)는 20명을 6,000명 명단에 합치는 일로, 명단 크기에 비례하는지 나누지 않았음 |
| `battle/result` | `merge`(바꾼 뒤 태블릿 값 없음). PC에서 남은 것은 행 나누기 약 3.3 ms | 표의 모든 바이트를 한 번 읽기. 이 표를 읽지 않고 바꿀 행을 찾는 방법(행 색인을 상태와 함께 두기)은 메모리를 더 듭니다 |
| `home/top` | `effect` 10~12(`outside-period.json` 쓰기) | 디스크 쓰기 |
| `item/use` | `effect` 10~11.6(`outside-period.json` 쓰기) | 디스크 쓰기 |

- 다음 라운드: 이번 바꿈의 태블릿 이득(planner 확인 실행)을 보고, `load`(명단 읽기)를 단계로 고칠지 정합니다.
- planner 판정(확인 실행 뒤): 태블릿 이득도 약 29%로 5%를 넘어 멈춤 조건에 닿지 않았습니다. 다음 라운드(6)를 엽니다.

## C2-5s 라운드 6 (2026-12-15)

설계 0027 C2.7의 여섯 번째 라운드입니다. 운영 모양의 `battle/result`(덱 서번트의 `userSvt` 행이 응답마다 바뀜)가 무엇을 내는지 나누고, 5라운드 뒤에도 태블릿 `merge`가 23 ms(PC의 약 6.8배)인 까닭을 찾고, 운영이 응답마다 만나는 가장 큰 단계를 고치는 라운드입니다. 기준 커밋은 `rust` `9194310f1`입니다.

### 1. 기기 실행

태블릿 HA29GCWH(TB322FC). owner 규칙(2026-12-14)대로 실행마다 바로 전에 `dumpsys power`의 `mWakefulness`와 `dumpsys window`의 `mCurrentFocus`를 읽었습니다. 세 번 모두 화면이 꺼져 있고 앞 창이 `NotificationShade`라 돌렸습니다.

| 실행 | 폴더 | 커밋 | 실행 전 화면 | 앞 창 | 온도(실행 전 배터리 / CPU 영역, 차례 시작 배터리) | 결과 |
|---|---|---|---|---|---|---|
| 1 전 | `20261214-231749` | `7ef90122e`(`9194310f1` + 프로브 변경만) | Asleep (23:17:16) | `NotificationShade` | 23.9 °C / -, 24.1~25.3 °C | 통과 |
| 2 진단 | `20261214-234143` | `be3f1542a`(`7ef90122e` + 임시 계측, 푸시하지 않고 지움) | Asleep (23:40:59) | `NotificationShade` | 25.9 / 30.1~35.5 °C, 25.3~26.3 °C | 통과 |
| 3 뒤 | `20261215-000423` | `e4dfe2072` | Asleep (00:03:02) | `NotificationShade` | 26.5 / 30.1~33.9 °C, 26.1~26.7 °C | 통과 |
| planner 확인 실행 | - | - | Awake (2026-12-15 02:26) | - | - | 건너뜀: 소유자가 태블릿에서 UI 미리보기를 보는 중이었습니다. 이 라운드를 대신하는 실행은 아래 "C2-5s 라운드 7"의 1입니다 |

- 폴더는 작업 트리 `build/worktrees/c25s6/build/device-qa/` 아래입니다. 세 실행 모두 작업 트리가 깨끗한 상태에서 프롬프트의 `run.py --build` 명령 그대로 돌렸습니다. Gradle 메모리 부족은 없었습니다(`--no-daemon` 길을 쓰지 않음).
- 프로브 실행은 5회 중 3회를 썼습니다. 리포트 크기는 205,182(실행 1), 218,839(실행 2, 임시 기록 포함), 205,054 바이트(실행 3)로 256 KB 아래입니다.
- 실행 2의 임시 계측(`merge.rs`와 `engine.rs`의 단계 시계, 임시 JNI 함수 `tempMergeLaps`, `tempScanBench`)은 지역 임시 브랜치에만 있었고 이 PR에 없습니다.

### 2. 프로브 변경 (측정만, 속도 이득 아님)

- `battle-result-collecting`도 `cpuSamples`를 남깁니다(값과 의미는 그대로).
- 새 본문 `battle-result-production`: 라운드마다 새 본문을 만들어(`prepare`) `userSvt` 6행의 `exp`, `userItem` 60행의 `num`, `userGame`의 `exp`를 그 라운드 값으로 바꿉니다. 그래서 라운드마다 `userSvt` 표(26,500행, 약 4.9 MB)가 실제로 바뀌고 다시 만들어집니다. 운영의 주회 중 전투(덱 서번트가 경험치를 얻음)와 같은 모양입니다. 같은 본문을 되풀이하는 `battle-result-collecting`은 두 번째 라운드부터 그 표가 그대로라 `join`을 거치지 않습니다(5라운드 3).
- 새 본문은 `outside-item-update` 뒤에 따로 연 주회(`CaptureTracker.startRun("KR")` … `finishRun()`)에서 재고 `responses` 끝에 붙습니다. 있던 응답의 순서, 필드, 의미는 바뀌지 않습니다. 세 모드가 같은 단계를 돕니다. 엔진 모드는 `totalMs`, `cpuSamples`, `parseMedianMs`, `restMedianMs`, `engineStages`를, Kotlin과 Rust 파서 모드는 전체, 해석, `merge` 단계(다음 본문으로 잼)를 남깁니다.

### 3. 운영이 응답마다 내는 것 (PC)

새 PC 장치 `rust_battle_merge_shapes_on_the_pc`(`native/fga-capture/tests/c2_speed.rs`, `#[ignore]`): 26,500행 로그인 뒤, 같은 본문(프로브)과 바뀌는 본문(운영)을 번갈아 엔진에 보냅니다(`EngineRig`, 20회 데운 뒤 5회 중앙값, `--release`). 단계 값은 바꾸기 전 코드에 임시 시계를 넣어 잰 것이고 커밋 전 지웠습니다(ms).

| 모양 | `merge` | 응답 전체 |
|---|---:|---:|
| 프로브(같은 본문) | 3.11~3.42 | 3.2~3.6 |
| 운영(`userSvt`가 바뀜) | 3.85~4.17 | 4.1~4.4 |

운영 모양의 단계:

| 단계 | ms |
|---|---:|
| 있던 표의 행 나누기(`canon::items`) | 2.47~2.49 |
| 있던 행마다 키(`row_key`, 26,500행) | 0.82~0.87 |
| 표 텍스트 다시 만들기(`join`, 4.9 MB) | 0.71~0.76 |
| 들어온 행 나누기와 키 | 0.03 |
| 반영 | 0.015 |
| 다시 읽힘 확인(`fits_read`) | 0.0005 |
| 새 상태 | 약 0 |
| 엔진 답 쓰기 | 0.026 |
| 이전 상태 놓기(`release`) | 0.12~0.15 |
| `run` | 0.007 |

- 행 나누기와 키, 곧 4.9 MB 표를 처음부터 끝까지 훑는 일이 `merge`의 약 80%입니다. 응답은 그중 6행만 바꿉니다.
- `join`은 운영에서만 보입니다(프로브의 같은 본문에서는 0). 바뀐 표 하나를 새로 복사하는 일이라 결과 바이트를 만드는 데 꼭 필요합니다.
- 명단 `load`는 5라운드 2의 숫자 그대로입니다(실제 크기 명단은 PC 약 13~15 ms, 그중 59%가 C1 해석기의 테이프 만들기라 이번 범위 밖).

### 4. 태블릿에서 23 ms인 까닭

실행 2(임시 계측)의 엔진 차례 #3, #4에서 나눈 값(ms, 라운드 6개씩):

| 단계 | `battle-result-production` | `battle-result-collecting`(둘째 라운드부터) |
|---|---:|---:|
| 행 나누기 | 13.9~22.6 | 15.1~24.2 |
| 있던 행마다 키 | 4.0~4.7 | 4.5~4.7 |
| `join` | 5.0~5.6 | 0.0004 |
| 들어온 행, 반영 | 0.12~0.15, 0.09~0.13 | 0.12~0.16, 0.04~0.05 |
| `fits_read` | 0.003~0.004 | - |
| `merge_capped` 전체 | 23.3~32.8 | 19.9~29.1 |

- **CPU가 까닭입니다.** 이 호출은 작은 코어(cpu 0~5)에 남고, 시작 클록 556~748 MHz(한 번 2,745 MHz)에서 끝날 때 대개 1,363 MHz(몇 번 1,785~3,532 MHz)까지만 오릅니다(실행 1, 2의 엔진 차례 `cpuSamples`). 큰 호출(`login-top-5mb`, `friend-top-13mb`, 60~220 ms)은 cpu 0, 1의 2.4 GHz에서 시작해 cpu 6, 7의 4.32 GHz로 옮겨 끝납니다.
- 같은 스레드에서 같은 4,957,996 바이트 표를 13번 훑는 임시 벤치(마지막 10번 중앙값):

  | 조건 | 행 나누기 | 키 | `join` |
  |---|---:|---:|---:|
  | 데우지 않음(cpu 1, 5의 557 MHz에서 시작해 cpu 6, 7의 4.2~4.3 GHz로 옮김) | 3.53~3.55 | 1.03~1.28 | 0.24~0.27 |
  | 데움(`warmCpus`, cpu 0, 5, 6의 3.5~4.3 GHz에서 시작해 cpu 6, 7의 4.32 GHz로 끝남) | 2.39~2.41 | 0.56 | 0.12~0.13 |
  | PC(위 3) | 2.47~2.49 | 0.82~0.87 | 0.71~0.76 |

- 큰 코어에서 태블릿은 PC와 같은 속도입니다. 20~30 ms 한 번의 호출은 스케줄러가 큰 코어로 옮기기 전에 끝나서 작은 코어의 낮은 클록에서 PC의 6~9배가 걸립니다. 행 나누기와 키가 같은 비율로 느리므로 5라운드 3의 할당기 가정은 필요 없습니다.
- 운영의 연결 스레드도 같은 작은 코어에서 이 일을 한다는 것은 **가정**입니다(운영 스레드의 CPU는 재지 않음). 프로브는 CPU를 읽기만 하고 고정하거나 바꾸지 않습니다.

### 5. 고친 단계와 까닭

- 운영이 응답마다 만나는 가장 큰 단계는 `battle/result`의 행 나누기와 키입니다(PC에서 `merge`의 약 80%, 태블릿에서 약 26/31 ms). 주회 중 전투마다, 그리고 큰 표를 갱신하는 모든 응답에서 그 표 크기만큼 듭니다.
- `load`(5라운드 2)는 실제 크기에서 PC 약 13~15 ms이고, 그 59%가 이번 범위 밖인 C1 테이프 만들기라 이번에 고치지 않았습니다.
- 두 길을 견줬습니다. 표를 더 빨리 훑는 길은 태블릿의 까닭(작은 코어 클록)을 그대로 두므로, 표를 훑지 않고 바뀔 행만 찾는 길을 골랐습니다. 5라운드 9에 적은 후보(행 색인을 상태와 함께 두기)입니다.

### 6. 고친 것

- **행 색인**(`merge.rs` `RowIndex`, `StateIndex`): 표 텍스트 하나의 행 시작 자리(`u32`)와 행마다 키 꼬리표(`u64`, 키 바이트의 64비트 해시, 키 없는 행은 0)입니다.
  - 만드는 때: 그 표를 이미 나누고 키를 만든 `merge` 안에서 함께 만듭니다(따로 훑지 않음). 바뀐 표는 예전 꼬리표와 덧붙은 행의 꼬리표로 새 텍스트의 색인을 만듭니다.
  - 두는 곳: 엔진의 상주 상태 옆(`engine.rs` `Resident.rows`, `Arc`). 바뀐 `merge`는 새 상태와 함께 `commit`하고, 그대로인 `merge`는 지금 상태에 붙입니다(`attach`, 상태가 같은 `Arc`일 때만).
  - 쓰는 때: 다음 `merge`가 같은 표 이름과 **같은 텍스트**(`Arc::ptr_eq`)일 때만 씁니다. `login/top`이 표를 바꾸면 텍스트가 달라 색인은 쓰이지 않고, 그 `merge`가 다시 나누며 새로 만듭니다.
  - 조건: 텍스트가 64 KiB 이상이고, 색인이 그 텍스트의 1/8 이하일 때만 둡니다(`INDEX_MIN_TEXT`, `INDEX_SHARE`). 행이 `[`로 시작해 쉼표로 이어진 정규 텍스트가 아니면 만들지 않습니다.
  - 상주 상태의 색인은 그 계정의 지금 상태를 가리키는 것만 씁니다. 엔진이 넘기는 색인은 상주 계정의 것이고, 표마다 `StateIndex::get`이 같은 텍스트(`Arc::ptr_eq`)인지 확인합니다. 처음에는 엔진에도 "상주 상태가 `previous`와 같은 `Arc`일 때만" 거르는 줄이 있었습니다. 이 줄을 꺼도 결과가 바뀌는 경우가 없어 지웠습니다(planner 질문 3): 다른 상태의 색인이라도 텍스트가 다른 표는 `get`이 쓰지 않고, 텍스트가 같은 표는 같은 행입니다.
  - 붙이기(`attach`)는 상주 상태가 그 `merge`의 상태와 같은 `Arc`일 때만 합니다. 그 사이 다른 `merge`가 새 상태를 `commit`했으면, 늦은 `attach`는 옛 텍스트의 색인을 새 상태에 걸지 않습니다.
- **색인이 있을 때의 `merge`**: 행 목록을 시작 자리에서 바로 만들고(`canon::items`로 훑지 않음), 들어온 키의 꼬리표와 같은 꼬리표의 행에만 `row_key`를 부릅니다. 꼬리표가 같아도 실제 키 바이트를 견줘 확인하므로 해시 충돌은 결과를 바꾸지 않습니다. 반영 단계와 `join`, `fits_read`, 새 상태, 상한(C2.8), `TooLarge`는 바꾸지 않았습니다.
- **결과가 같은 까닭**: 색인은 그 텍스트(바뀌지 않는 `Arc` 바이트)를 나눈 행과 그 행의 키에서만 만들어지므로, 색인에서 꺼낸 행은 `canon::items`의 행과 같고, 꼬리표가 다른 행은 들어온 키와 키가 같을 수 없습니다. 첫 자리 규칙(`!first.contains_key`, 앞 행이 갱신을 받음)은 행 차례대로 훑어 그대로입니다.
- **실패가 같은 까닭**: 색인은 모든 행이 오류 없이 나뉘고 키가 만들어진 텍스트에만 생기므로, 그 행들을 건너뛰어도 숨는 `Malformed`가 없습니다. 들어온 행은 지금처럼 모두 나누고 키를 만듭니다.
- **할당**: 규칙은 입력 크기에 따른 할당이 모두 실패할 수 있는 할당(`try_reserve`)이고, 실패하면 그 응답 하나를 거절한다는 것입니다(planner 판정, PR #1029). 색인 길의 입력 크기 할당은 다음과 같습니다.
  - 색인의 시작 자리와 꼬리표(만들 때, 덧붙은 행, 합칠 때 모두 `try_reserve_exact`), `StateIndex`의 표 목록(`try_reserve`), 한 `merge` 안에서 만든 색인 목록(`try_reserve`): 실패하면 색인만 없고 응답은 그대로입니다.
  - 키 지도 `first`, 들어온 키 집합 `wanted`, 찾는 꼬리표 집합(`try_reserve`), 색인에서 만드는 행 목록(`try_reserve_exact`), 덧붙는 행을 위한 행 목록 늘리기(`try_reserve`): 실패하면 `OutOfMemory`로 그 응답을 거절합니다.
  - 색인 길의 `first`는 들어온 행 수만큼 예약합니다(지도에 들어가는 키는 모두 들어온 키). 바꾸기 전 길은 있던 행 수 + 들어온 행 수를 예약했습니다. 그래서 **할당기가 실패할 때 `OutOfMemory`가 나는 자리는 5라운드와 같지 않습니다.** planner가 이것을 받아들였습니다(같은 자리를 맞추려고 약 1 MB를 더 예약하지 않음). 성공한 결과는 다르지 않습니다.
  - 들어온 행의 목록, 키 복사본, 색인 없는 길의 행 목록 만들기는 5라운드와 같습니다. **이 줄은 그때의 사실이고, 이 셋은 실패할 수 없는 할당이었습니다**(규칙과 어긋남, #952 Gemini 검토 B). 고친 뒤(아래 "Gemini 검토 반영")에는 이 셋과 `deleted`의 목록과 키 집합, 표 목록 복사, `put`이 모두 실패할 수 있고, 값 하나 크기의 복사(`push_part`, `suffixed`, `canon::unescape` 등)는 받아들인 것으로 남습니다. 목록은 `capture-c2.md` C2-5a 6절에 있습니다.
  - "덧붙는 행을 위한 행 목록 늘리기(`try_reserve`)"는 행 목록의 용량을 두 배로 키웠습니다(아래 "Gemini 검토 반영" H). 지금은 색인에서 행 목록을 만들 때 들어온 행 수까지 한 번에 정확히 잡습니다.
- **스위치**(planner 판정: 설계 0027 C2.7 2단계, 빠른 길은 정확한 길 옆에 있고 스위치 하나가 모든 빠른 길을 끔): `CaptureEngine.exact`가 이제 엔진 `merge`까지 닿습니다(`CaptureEngineNative.merge`와 JNI `merge`의 `exact` 인자, `Engine::merge_with`). 켜면 `merge`가 `Indexing::Off`로 돌아 색인을 만들지도, 쓰지도, 두지도 않습니다. 그 `merge`의 계정이 들고 있던 색인은 `merge`의 맨 앞에서 버려집니다(`drop_rows`). 그래서 `TooLarge`, `Malformed`, 거절처럼 `commit`이나 `attach`에 닿지 않는 실패에서도 버려집니다. **다른 계정의 색인은 그 계정의 다음 `merge`까지 남습니다.** 스위치는 `merge` 호출마다 넘어가는 인자이고 엔진에 남는 상태가 아니기 때문입니다. 끄면(운영 기본) 위의 색인 길입니다. `merge::merge`와 `merge_capped`(테스트와 다른 부르는 곳)는 늘 `Indexing::Off`입니다. 바꾸기 전 함수(5라운드의 `merge_updated_rows`)는 테스트 안에 기준 구현(`updated_rows_before`)으로 남겨 견줍니다.
  - 프로브는 `exact`를 켜지 않으므로 프로브의 엔진 모드는 실행 3과 같은 길입니다(바뀐 것은 인자 하나). 그래서 스위치 뒤에 태블릿 실행을 더 하지 않았습니다.

### 7. PC와 태블릿 결과

**PC**(`rust_battle_merge_shapes_on_the_pc`, 20회 데운 뒤 5회 중앙값, ms). 차례는 `전, 뒤, 뒤, 전`이고 한 차례 안에서 같은 본문과 운영 본문을 두 번씩 잽니다(전 = `7ef90122e`, 뒤 = `e4dfe2072`).

| 모양 | 값 | 전 #1 | 뒤 #2 | 뒤 #3 | 전 #4 | 전 평균 → 뒤 평균 |
|---|---|---|---|---|---|---|
| 같은 본문 | `merge` | 3.12, 3.10 | 0.16, 0.15 | 0.14, 0.14 | 3.11, 3.18 | 3.13 → 0.15(-95.3%) |
| | 응답 전체 | 3.22, 3.22 | 0.28, 0.28 | 0.25, 0.25 | 3.22, 3.33 | 3.25 → 0.26(-91.9%) |
| 운영 본문 | `merge` | 3.95, 4.01 | 1.42, 1.74 | 1.09, 1.11 | 3.98, 4.24 | 4.04 → 1.34(-66.9%) |
| | 응답 전체 | 4.22, 4.25 | 1.71, 2.06 | 1.31, 1.34 | 4.28, 4.65 | 4.35 → 1.61(-63.1%) |

**태블릿**(엔진 차례 #3, #4, 중앙값 ms; `merge`는 `engineStages.merge`의 JNI + 풀기). 전 = 실행 1(새 본문 포함)과 planner 실행 `20261214-220442`(있던 응답), 뒤 = 실행 3.

| 응답 | 값 | planner `220442` | 실행 1 | 실행 3 | 이득(실행 1 → 3) | 이득(planner → 3) |
|---|---|---|---|---|---|---|
| `battle-result-collecting` | `merge` | 23.26, 23.07 | 21.83, 21.21 | 1.22, 1.18 | -94.4% | -94.8% |
| | 응답 전체 | 27.46, 26.73 | 25.68, 24.93 | 5.69, 4.86 | -79.2% | -80.5% |
| `battle-result-production` | `merge` | - | 23.51, 30.26 | 3.75, 3.59 | -86.3% | - |
| | 응답 전체 | - | 26.82, 33.25 | 8.29, 7.96 | -72.9% | - |

- 바꾸지 않은 응답은 planner 실행, 실행 1, 실행 3이 같은 크기입니다(엔진 `login-top` 67.4~68.8, `friend-top` 211.3~219.2, `follower-list` 128.7~135.5, `home-top` 15.2~17.2, `outside-item-update` 15.3~19.0 ms). Kotlin과 Rust 파서 차례도 같은 크기입니다(`battle-result-collecting` 179~197, `battle-result-production` 186~219 ms).
- 뒤의 엔진 `merge`는 작은 코어(cpu 0, 4, 5)의 556~748 MHz에서 끝나 클록이 오르지 않습니다(실행 3의 `cpuSamples`). 운영 본문에 남은 3.6~3.8 ms의 대부분이 `join`(바뀐 표 4.9 MB 복사)이라는 것은 **가정**입니다(실행 3에는 임시 계측이 없음; 실행 2의 `join`은 5.0~5.6 ms).

### 8. 쓰기, 스레드, 메모리, 같음

- **쓰기와 스레드**: 바뀌지 않았습니다. `merge`와 색인은 부르는 스레드에서 계산만 하고 파일을 건드리지 않습니다(C2.12). 파일 I/O는 그대로 `disk.run` 안뿐입니다.
- **메모리**: 계정마다 색인된 표의 행마다 12 바이트(시작 자리 4 + 꼬리표 8)를 상주 상태와 함께 더 듭니다. 64 KiB 이상의 표에만 두고 표 텍스트의 1/8을 넘지 않습니다. 색인은 계정 상한과 합계 상한(C2.8)에 세지 않습니다. 표마다 1/8로 묶이므로 64 MiB 상한에서 계정마다 약 8 MiB가 최대입니다(설계 0027 C2.8에 같은 줄을 더함). 프로브에서는 `userSvt`(26,500행)만 해당해 약 318 KB(4,958,349 바이트 텍스트의 약 6.4%)입니다. 실제 계정의 색인 크기는 그 계정의 큰 표 행 수에 따르며 재지 않았습니다(실제 상태 크기 4.9~5.3 MB는 프로브와 같은 크기대, 5라운드 3). 바뀐 `merge` 동안은 예전 색인과 새 색인이 잠깐 함께 있습니다(예전 상태를 놓을 때까지).

  | 엔진 차례 | 네이티브 힙 시작 | 네이티브 힙 주회 뒤 | 자바 힙 시작 | 자바 힙 주회 뒤 |
  |---|---:|---:|---:|---:|
  | 실행 1 #3, #4 | 7,353,376, 7,358,000 | 12,322,528, 12,328,288 | 3,440,832, 3,662,016 | 3,608,768, 3,809,472 |
  | 실행 3 #3, #4 | 7,352,480, 7,356,352 | 12,689,984, 12,687,552 | 3,440,832, 3,666,112 | 3,608,768, 3,809,472 |

  주회 뒤 네이티브 힙이 367,456, 359,264 바이트 늘었습니다. 계산한 색인(약 318 KB)보다 약 41~49 KB 많은 몫은 나누지 않았고, 할당기의 쪽 단위 올림과 캐시로 보는 것은 **가정**입니다. 자바 힙은 같습니다. Kotlin과 Rust 파서 차례는 바뀌지 않았습니다.
- **같음**
  - Rust 단위 테스트(`merge.rs`): 바꾸기 전 함수 `updated_rows_before`와의 차등 테스트 `the_updated_rows_merge_matches_the_whole_table_key_map_on_random_tables`가 이제 색인 없음, 색인 만들기, 색인 쓰기의 세 길을 모두 견줍니다(세 번째 라운드마다 모든 꼬리표가 충돌하도록 강제). 새 테스트 `a_carried_row_index_merges_every_response_as_the_plain_merge_does`(60개 흐름 × 14단계, 색인을 이어 쓴 결과가 매번 색인 없는 `merge`와 같고, 색인의 행과 꼬리표가 `canon::items`와 `row_key`의 값과 같고, 크기가 1/8 이하), `an_index_of_another_text_is_never_used`, `a_table_of_short_rows_gets_no_index_and_a_long_one_stays_within_its_share`. 엔진(`engine/tests.rs`): `a_resident_row_index_serves_the_next_merges_and_the_state_matches_the_plain_merge`(상주 상태가 매 단계 색인 없는 `merge` 사슬과 같고, 색인이 그대로인 `merge`에 붙고, 바뀐 `merge`에 이어지고, `login/top`이 표를 바꾸면 버려짐).
  - C2 corpus와 golden(바이트 비교, `cargo test --workspace`, 테스트 바이너리 51개 통과): `c2_merge`, `c2_steps`, `c2_engine`(어댑터 재생), `c2_battles`, `c2_friends`, `c2_outside`, `c2_cap`, `c2_read_paths`, `c2_old_files`, `c2_response`, `c2_calc`, `corpus`, `differential`. 녹화 표본을 쓰는 테스트는 `FGA_CAPTURE_SAMPLES`를 두지 않아 건너뜀입니다(`build/captures/`, `build/c2-goldens/`, `build/c2-steps/`는 열지 않음).
  - 합성 흐름(`CaptureEngineEqualityTest`, 호스트 `fga_ffi.dll` = 이 PR의 head에서 빌드):
    - 16흐름, Kotlin 대 엔진: 스위치 끔과 켬 모두 `differences=0 switchDifferences=0`(responses 97, switches 318).
    - 16흐름에는 64 KiB 이상의 표가 없어 색인이 생기지 않습니다. 그래서 큰 `userSvt` 표(1,200행, 약 180 KB)로 전투, 덧붙음, 겹친 키, 지움, 같은 응답의 되풀이, 표를 바꾸는 로그인을 지나는 흐름 `largeServantTableThroughBattlesAndALogin`을 `SyntheticFlows.largeServantTable`로 더했습니다(`all`에 넣지 않아 기존 golden과 단계 파일은 그대로). Kotlin 대 엔진, 스위치 끔과 켬 모두 `differences=0 switchDifferences=0`(responses 22, switches 62).
    - 색인 대 정확(`everySyntheticFlowGivesTheSameFilesAndStateWithAndWithoutTheRowIndex`): 같은 엔진을 스위치 끔(색인)과 켬(정확)으로 17흐름 끝까지 돌려 견줌, `differences=0 switchDifferences=0`(responses 108, switches 349).
    - 녹화 흐름 테스트 둘은 샘플이 없어 건너뜀.
  - 베타 APK의 R8 보존 확인(`checkRustKeepRulesBeta`)이 기대하는 JNI 시그니처 목록(`app/build.gradle.kts`)을 새 `merge(long,String,boolean,boolean,boolean,long,boolean)`로 고쳤습니다. 첫 push의 Main CI가 이 확인에서 실패했습니다. `proguard-rust.pro`는 `native <methods>`를 모두 지켜 바꿀 것이 없었습니다. 로컬에서 CI와 같은 `:app:assembleBeta -PfgaDebugSigning=true`로 확인을 통과했고, `seeds.txt`에 새 시그니처가 있습니다.
  - 스위치 테스트: `an_exact_merge_that_fails_still_drops_that_accounts_row_index_and_no_other`(스위치를 켠 `merge`가 `TooLarge`로 실패해도 그 계정의 색인은 버려지고 상태와 세대는 그대로, 다른 계정의 색인은 남음), `the_exact_switch_builds_keeps_and_uses_no_row_index`(매 단계 색인 없음, 상태는 색인 없는 `merge` 사슬과 같음), `turning_the_exact_switch_on_drops_a_held_row_index_and_off_builds_it_again`(그대로인 `merge`의 `attach`와 바뀐 `merge`의 `commit`에서 버려지고, 끈 뒤 그 표를 합치는 `merge`에서 다시 생김), `a_merge_with_the_index_off_builds_none_and_matches_the_merge_with_it_on`(`merge.rs`), Kotlin `theExactSwitchReachesTheEngineMergeOnEveryCall`(`CaptureEngine.exact`가 `merge` 호출마다 그대로 넘어감).
  - 보호 줄을 끄고 테스트가 실패하는지 확인했습니다(끈 뒤 되돌림):
    - `StateIndex::get`의 `Arc::ptr_eq`(같은 텍스트만): 이어 쓰기, 다른 텍스트, 엔진 테스트가 실패.
    - `StateIndex::get`의 표 이름 비교: `an_index_of_another_text_is_never_used`가 실패.
    - 색인 길의 `!first.contains_key`: 첫 자리 테스트, 무작위 차등 테스트, 이어 쓰기 테스트가 실패.
    - 덧붙은 행의 꼬리표(0을 넣음): 첫 자리, 무작위, 이어 쓰기, 엔진 테스트가 실패.
    - 꼬리표 마스크 미리 거르기(틀린 비트): 같은 네 테스트가 실패.
    - 엔진이 바뀐 `merge`의 색인을 `commit`에 넘기기, 그대로인 `merge`에 `attach`하기: 엔진 테스트가 각각 실패.
    - 색인 크기 1/8 한도: `a_table_of_short_rows_gets_no_index_and_a_long_one_stays_within_its_share`가 실패.
    - 엔진의 `if exact { Indexing::Off }`(늘 색인 길로): 두 스위치 엔진 테스트가 실패.
    - `reduce`의 `indexing &&`(끈 길에서도 색인을 만듦): `merge.rs`의 끈 길 테스트와 두 스위치 엔진 테스트가 실패.
    - `CaptureEngine.merge`가 `exact` 대신 `false`를 넘김: `theExactSwitchReachesTheEngineMergeOnEveryCall`이 실패.
    - 스위치를 켠 `merge` 맨 앞의 `drop_rows`: `an_exact_merge_that_fails_still_drops_that_accounts_row_index_and_no_other`가 실패.
    - `attach`의 `Arc::ptr_eq(&resident.state, state)`: `a_late_attach_does_not_hang_an_old_row_index_on_a_newer_state`가 실패. 이 테스트는 `attach` 직전의 시험 고리(`stop_in("attach")`)에서 새 상태를 `commit`해, 늦은 `attach`가 새 상태에 옛 색인을 걸지 않는지 봅니다.
    - JNI 내보내기의 `flag(exact)`는 이를 끄면 실패하는 테스트가 없습니다. 색인은 답과 파일을 바꾸지 않아 호스트 테스트에서 보이지 않기 때문입니다(검토로 확인).

### 9. 완료 기준 5와 멈춤 조건

완료 기준 5(실행 3):

- 응답 처리(1): 엔진이 잰 응답 모두에서 Kotlin보다 빠릅니다(`login/top` 67.9~68.5 대 88.7~96.6, `friend/top` 213~217 대 378~390, `follower/list` 133~134 대 219~237, `home/top` 15.3~17.2 대 130~139, `battle/result` 4.9~5.7 대 179~187, 운영 모양 `battle/result` 8.0~8.3 대 186~216, `item/use` 17.7~18.2 대 127~140 ms).
- 저장(2)과 시작·끝(3): 이번 라운드에 바꾸지 않았습니다. 4라운드 9의 판정 그대로입니다.

멈춤 조건(C2.7): **닿지 않았습니다.** 이번 라운드의 이득은 태블릿 `battle/result` 응답 전체 약 73~80%, PC 약 63~92%로 5%를 넘습니다.

owner 규칙(2026-12-15, PR #1030: 이득은 일을 줄여서 나와야 하고 PC와 태블릿에서 같은 쪽으로 보여야 하며, 코어와 클록은 Android에 맡기고, 작은 코어와 큰 코어 배치로만 설명되는 태블릿 차이는 잡음)으로 판정하면 이 이득은 셉니다. 응답마다 4.9 MB 표를 훑는 일을 없앤 것이고, PC와 태블릿 모두 줄었으며, 뒤의 태블릿 `merge`도 작은 코어의 556~748 MHz에서 돌았으므로 코어 배치에서 온 이득이 아닙니다. 위 4의 데운 벤치는 까닭을 찾는 진단이었고 이득 판정에 쓰지 않았습니다.

응답마다 남은 것(실행 3, ms)과 그 종류:

| 응답 | 남은 큰 단계 | 종류 |
|---|---|---|
| `login/top` | `parse` 67~68 | C1 해석기. C1s의 몫 |
| `friend/top` | `parse` 138~143, `load` 63~65 | `parse`는 C1s. `load`는 5라운드 4에 적은 일(테이프를 거치지 않는 읽기, 명단 만들기의 할당)이 남아 있음 |
| `follower/list` | `load` 90~93, `roster` 12~20, `parse` 8.8~8.9 | `load`는 위와 같음. 다음 라운드 후보 |
| `battle/result` | 운영 모양 `merge` 3.6~3.8, `parse` 1.5~1.6 | 바뀐 표의 `join`으로 봄(위 7의 가정). 결과 바이트를 만드는 복사 |
| `home/top` | `effect` 12.1~12.7(`outside-period.json` 쓰기) | 디스크 쓰기 |
| `item/use` | `effect` 11.3~12.2(`outside-period.json` 쓰기) | 디스크 쓰기 |

- 다음 라운드: 이번 바꿈의 planner 확인 실행(위 1의 빈 행)을 보고, `load`(명단 읽기)를 단계로 고칠지 정합니다.

## C2-5s 라운드 7 (2026-12-15)

설계 0027 C2.7의 일곱 번째 라운드입니다. 6라운드(#1029) 뒤에 남은 명단 `load`(`friend/top`, `follower/list`)와 운영 모양 `battle/result`의 약 3.7 ms를 **운영 크기에서** 나누고, 남은 것 가운데 한 라운드를 들일 만한 것이 있는지 숫자로 정하는 라운드입니다. 기준 커밋은 `rust` `8bfd73c25`입니다. **코드는 바꾸지 않았습니다**(아래 4). 이 라운드는 멈춤 판정입니다.

### 1. 기기 실행

| 실행 | 폴더 | 커밋 | 실행 전 화면 | 앞 창 | 온도 | 결과 |
|---|---|---|---|---|---|---|
| 이 라운드의 측정(`origin/rust`) | - | `8bfd73c25` | Awake (03:01:14) | `null` | 배터리 29.1 °C | 건너뜀: 03:01에는 화면이 켜져 있었고(소유자가 UI 미리보기를 보는 중) 다시 시도하지 않았습니다. 그 뒤 소유자가 태블릿을 정식 출시 작업에 쓰기로 해서(owner 2026-12-15) 이 라운드에서는 태블릿에 아무것도 돌리지 않았습니다. 빌드도 하지 않았습니다 |
| planner 확인 실행(#1038 머리) | `20261215-050429` | `84d1cc8c8` | Asleep (04:54:46) | `null` | 배터리 27.9 °C | 통과 3/3(`nativeProbe`, `captureProbe.json`). 아래 "Gemini 검토 반영" 3절 |

- 그 앞에는 planner가 태블릿에 UI 미리보기를 두 번 설치하는 동안 태블릿 실행을 멈추게 했고(설치 뒤 풀림), 그다음 PC의 adb 서버가 응답하지 않아(`cannot connect to daemon at tcp:5037`) adb 명령을 모두 멈추게 했습니다(03:00에 풀림). 풀린 뒤 owner 규칙대로 `dumpsys power`와 `dumpsys window`를 한 번 읽고 온도를 적으려고 `dumpsys battery`를 읽었으며, 그 밖의 adb 명령은 돌리지 않았습니다. 프로브 실행은 3회 중 0회를 썼습니다.
- 그래서 이 라운드의 숫자는 PC뿐이고, 6라운드의 planner 확인 실행도 채워지지 않았습니다. 코드를 바꾸지 않았으므로 6라운드 실행 3(`20261215-000423`, `e4dfe2072`)이 지금 `rust`의 엔진과 같은 코드입니다(그 뒤에 더해진 것은 스위치 인자뿐이고, 프로브는 스위치를 켜지 않음).
- planner 확인 실행은 이 라운드보다 뒤에, Gemini 검토 반영 PR #1038의 머리 `84d1cc8c8`에서 돌았습니다. 이 라운드는 코드를 바꾸지 않았으므로 이 실행이 재는 것은 7라운드의 고침이 아니라 그 시점의 엔진(B와 H 포함) 전체입니다. 명령은 `tools/device-qa/run.py --serial HA29GCWH --build --native --ocr-model … --ocr-model-kr … --suite nativeProbe --cases docs/reference-images/cases/captureProbe.json`, 차례는 `kotlin, rust, engine, engine, rust, kotlin`(차례마다 5회)이고, 아래 값은 두 차례를 합친 중앙값입니다. 결과는 "Gemini 검토 반영" 3절에 있습니다.

### 2. 운영 크기의 명단 응답 (PC)

- 장치: 임시 PC 장치(엔진 `Engine`에 응답을 넣는 6라운드의 `EngineRig`를 그대로 쓰고, `roster` 단계를 첫 `roster`, `load`, 둘째 `roster`, `writeRoster`로, 진단을 `diagnose`와 `writeDiagnostic`으로 나눔. `--release`, 20회 데운 뒤 5회 중앙값, ms). 커밋 전에 지웠습니다.
- 본문: Kotlin 속도 장치(`CaptureC2EngineSpeedTest`)와 같은 모양의 합성 `friend/top`, `follower/list`를 친구 수만 바꿔 만들었습니다. 상태는 `login/top` 26,500행입니다. 운영 크기는 5라운드 2의 600~1,500명(`friends.json` 900,636~2,251,536 바이트, 실제 최대 KR 866,290, JP 1,424,763)입니다.
- **가정**: 실제 `friend/top` 본문의 크기는 녹화가 없어 모릅니다(설계 0027 1.5). 합성 본문은 친구 수에 비례한다고 보고 600명 1,301,574, 950명 2,060,724, 1,500명 3,253,674 바이트를 썼습니다(6,000명은 13,014,174 바이트).
- 모양 넷: `friend/top` 같은 본문(명단 바뀜 없음, 프로브와 같음), `friend/top` 새 `serverTime`(명단의 `updatedAt`이 바뀌어 `writeRoster`까지 감, 운영 모양), `follower/list` 같은 본문(바뀜 없음, 프로브와 같음), `follower/list` 바뀜(20명의 `updatedAt`이 라운드마다 바뀜).
- 같은 날 두 번 돌렸습니다(A / B). PC에는 다른 일이 함께 돕니다.

응답 전체와 큰 단계(ms, A / B):

| 친구 | 모양 | 응답 전체 | `parse` | `writeDiagnostic` | `load` | 둘째 `roster` | `writeRoster` | `release` |
|---:|---|---:|---:|---:|---:|---:|---:|---:|
| 600 | `friend/top` 같은 본문 | 17.87 / 18.20 | 9.14 / 9.30 | 0.66 / 0.89 | 7.04 / 7.41 | 0.45 / 0.44 | - | 0.32 / 0.32 |
| 600 | `friend/top` 새 `serverTime` | 20.50 / 24.23 | 9.65 / 9.59 | 0.81 / 0.79 | 7.28 / 7.34 | 0.31 / 0.56 | 1.67 / 1.85 | 0.45 / 0.58 |
| 600 | `follower/list` 같은 본문 | 9.55 / 8.75 | 0.64 / 0.65 | 0.79 / 0.61 | 7.25 / 6.76 | 0.51 / 0.41 | - | 0.01 / 0.01 |
| 600 | `follower/list` 바뀜 | 14.38 / 13.31 | 0.64 / 0.63 | 0.65 / 0.62 | 11.04 / 10.17 | 0.07 / 0.07 | 1.69 / 1.66 | 0.03 / 0.01 |
| 950 | `friend/top` 같은 본문 | 29.73 / 27.27 | 15.79 / 13.90 | 0.70 / 0.66 | 11.08 / 11.23 | 0.65 / 0.51 | - | 0.69 / 0.61 |
| 950 | `friend/top` 새 `serverTime` | 31.35 / 28.24 | 14.89 / 13.83 | 0.68 / 0.70 | 11.76 / 10.73 | 0.45 / 0.28 | 2.63 / 2.25 | 0.51 / 0.32 |
| 950 | `follower/list` 같은 본문 | 13.59 / 13.59 | 0.61 / 0.58 | 0.77 / 0.77 | 11.72 / 11.48 | 0.46 / 0.41 | - | 0.01 / 0.01 |
| 950 | `follower/list` 바뀜 | 17.15 / 17.16 | 0.54 / 0.54 | 0.57 / 0.56 | 13.65 / 13.47 | 0.08 / 0.09 | 2.16 / 2.36 | 0.01 / 0.01 |
| 1,500 | `friend/top` 같은 본문 | 41.41 / 43.28 | 21.44 / 22.37 | 0.67 / 0.71 | 17.59 / 18.35 | 0.87 / 1.05 | - | 0.46 / 0.58 |
| 1,500 | `friend/top` 새 `serverTime` | 42.78 / 42.30 | 21.63 / 21.27 | 0.61 / 0.70 | 16.95 / 16.76 | 0.49 / 0.43 | 2.79 / 2.75 | 0.54 / 0.50 |
| 1,500 | `follower/list` 같은 본문 | 20.24 / 18.34 | 0.67 / 0.54 | 0.80 / 0.67 | 18.01 / 16.60 | 0.65 / 0.48 | - | 0.01 / 0.01 |
| 1,500 | `follower/list` 바뀜 | 25.20 / 26.39 | 0.54 / 0.54 | 0.60 / 0.68 | 20.30 / 21.56 | 0.11 / 0.16 | 3.54 / 3.83 | 0.01 / 0.01 |

- 첫 `roster`(`needsDisk` 답), `diagnose`(만들기), `merge`, `run`, `outside`는 모두 0.03 ms 아래입니다.
- `follower/list` 바뀜의 `load`가 같은 본문보다 3~4 ms 큰 것은, 바로 앞 라운드의 `writeRoster`가 쓴 파일을 곧바로 다시 읽기 때문으로 봅니다(**가정**, Windows의 새 파일 읽기 비용. 엔진이 하는 일은 같은 크기의 파일 읽기로 같음).

`load`를 나눈 값(`read_friends_file_capped`와 같은 순서로 따로 잼, 20회 데운 뒤 5회 중앙값, ms, A / B)과 응답 전체에서의 몫:

| 친구 | 파일 열기 | 바이트 읽기 | 테이프(C1 해석기) | 명단 만들기 | 놓기 |
|---:|---:|---:|---:|---:|---:|
| 600 | 0.10 / 0.09 | 0.10 / 0.09 | 3.79 / 3.86 | 2.61 / 2.57 | 0.22 / 0.35 |
| 950 | 0.17 / 0.14 | 0.37 / 0.34 | 6.69 / 6.04 | 4.20 / 3.77 | 0.67 / 0.46 |
| 1,500 | 0.15 / 0.11 | 0.67 / 0.65 | 10.73 / 10.03 | 6.25 / 5.90 | 0.77 / 0.57 |

| 친구 | 모양 | 파일 읽기(열기 + 바이트) | 테이프 | 명단 만들기 |
|---:|---|---:|---:|---:|
| 600 | `follower/list` 같은 본문 / 바뀜 | 2% / 1% | 40~44% / 26~29% | 27~29% / 18~19% |
| 600 | `friend/top` 같은 본문 / 새 `serverTime` | 1% / 1% | 21% / 16~18% | 14~15% / 11~13% |
| 950 | `follower/list` 같은 본문 / 바뀜 | 4% / 3% | 44~49% / 35~39% | 28~31% / 22~24% |
| 950 | `friend/top` 같은 본문 / 새 `serverTime` | 2% / 2% | 22% / 21% | 14% / 13% |
| 1,500 | `follower/list` 같은 본문 / 바뀜 | 4% / 3% | 53~55% / 38~43% | 31~32% / 22~25% |
| 1,500 | `friend/top` 같은 본문 / 새 `serverTime` | 2% / 2% | 23~26% / 24~25% | 14~15% / 14~15% |

- 5라운드 2의 59% 대 36%(테이프 대 명단 만들기)는 운영 크기에서도 같은 비율입니다(600명 약 60 : 40). `friend/top`은 운영 크기에서도 `parse`(C1)가 응답의 40~53%입니다.

### 3. 운영 모양 `battle/result`의 3.7 ms (PC)

- 장치: 임시 PC 장치(6라운드 `rust_battle_merge_shapes_on_the_pc`와 같은 본문, `merge` 안을 단계 시계로 나눔, 20회 데운 뒤 5회 중앙값, ms). 커밋 전에 지웠습니다.
- 운영 본문(`userSvt` 6행이 바뀜)을 여섯 번 실행해 잰 값(운영 본문 줄 11개): 응답 전체 1.42~2.05, `merge` 1.16~1.63, 그 안의 `join`(바뀐 `userSvt` 표 4,957,996 바이트 다시 만들기) 0.83~1.18, 색인에서 행 목록 0.08~0.11, 들어온 행 반영 0.12~0.16, 새 색인 0.04~0.06, `fits_read` 0.001. 한 번은 PC의 다른 일로 전체 6.87, `join` 4.79였고 빼고 읽었습니다.
- **6라운드의 가정이 PC에서 맞습니다.** `join`이 `merge`의 71~74%, 응답 전체의 57~62%입니다. 태블릿에서는 나누어 재지 않았습니다(기기 실행 없음).
- 같은 PC에서 새로 잡은 4,957,996 바이트 버퍼에 같은 크기를 한 번 복사하는 시간: 중앙값 0.82 / 0.86 ms(가장 작은 값 0.73 / 0.77). `join`은 이 복사 바닥과 같은 크기입니다. 새 큰 버퍼의 첫 쓰기(쪽 할당)와 메모리 대역이 대부분이고, 행마다 나누어 붙이는 비용은 작습니다.
- 바뀌지 않은 행의 이어진 구간을 한 번에 복사하는 시제품(임시, 커밋 전 지움; 결과 바이트는 같음)과 지금 `join`을 번갈아 세 번 쟀습니다(운영 본문 두 줄씩, `join` ms):

  | 차례 | 구간 복사 | 지금 `join` |
  |---|---:|---:|
  | 1 | 0.74, 0.78 | 0.83, 0.87 |
  | 2 | 1.39, 1.29 | 1.12, 1.18 |
  | 3 | 1.13, 0.80 | 1.13, 1.10 |

  차이의 방향이 차례마다 바뀝니다. 복사하는 바이트 수가 같기 때문입니다. 복사 자체를 없애려면 표 텍스트를 이어진 한 덩어리가 아닌 모양으로 두어야 하고, 이는 상태의 표 저장 방식(C2.4, 모든 읽는 곳)을 바꾸는 일이라 한 라운드의 범위가 아닙니다.

### 4. 판단: 한 라운드를 들일 후보가 없음

기준(프롬프트): 그 응답의 운영 크기 엔진 전체에서 5% 이상을 얻을 수 있어야 후보입니다.

- **명단 만들기**(`load` 안, `decode_roster`): 운영 크기에서 `follower/list`의 18~32%, `friend/top`의 11~15%라 몫으로는 큽니다. 그러나 줄일 수 있는 부분이 작습니다.
  - 명단 만들기 안(600명, 따로 잼): 친구마다 필드 읽기(`d_friend`) 2.24~2.29 ms(약 82%), 쓰기 쪽 셈(`RosterEntry::new`의 `Count`, `Tally`, `charge`, `swell`) 0.24 ms(약 9%), `Arc`와 친구 색인 0.12~0.13 ms, 키 복사 0.04 ms. 1,500명과 6,000명도 같은 비율입니다.
  - 바닥: 같은 테이프의 모든 값을 한 번 훑고 숫자를 푸는 일만 하는 시간(600명)이 1.40 ms, `decode_roster`가 3.06 ms입니다. 1,500명 3.30 대 6.87 ms.
  - 할당 줄이기 시제품(빈 `appends` 5칸을 먼저 만들지 않음, 목록을 항목 수만큼 한 번에 잡음, 계량 없이; 임시, 커밋 전 지움): 명단 만들기 600명 2.73 → 2.60 ms(-0.13), 1,500명 7.01 → 6.18 ms(-0.83), 6,000명 28.36 → 27.87 ms(-0.49), 한 번씩. 600명에서 `follower/list` 같은 본문 응답의 약 1.4%, 1,500명에서 약 4.3%입니다.
  - 상한을 보려고, 계량, 형식 검사, `grandSlots` 읽기를 모두 뺀 가장 가벼운 명단 만들기(같은 결과 구조, 같은 `RosterEntry::new`; 임시, 커밋 전 지움)를 `decode_roster`와 번갈아 두 번 쟀습니다: 600명 2.52 대 2.64, 2.08 대 2.57 ms(-0.12, -0.48), 1,500명 10.09 대 8.80, 5.34 대 6.79 ms(+1.28, -1.45, 방향이 바뀜), 6,000명 26.4 대 39.8, 27.3 대 38.3 ms. 운영 크기 600명에서 이 상한은 `follower/list` 같은 본문의 1.3~5.5%(두 번 중 한 번만 5%를 넘음), 바뀜의 0.9~3.6%, `friend/top`의 0.5~2.7%입니다. 실제 고침은 읽기 계량(`READ_MEMORY`, `TooLarge`)과 `Unreadable` 판정, 쓰기 쪽 셈을 그대로 지켜야 하므로 이 상한보다 덜 얻습니다. 6,000명(프로브 크기)에서는 약 30%로 커지지만, 판단은 운영 크기로 합니다(프롬프트).
  - 그래서 5%에 닿지 않는다고 판단했습니다. 코드를 바꾸지 않았습니다.
- **`join`의 전체 복사**: 위 3처럼 복사 바닥과 같고, 구간 복사는 방향이 바뀝니다. 후보가 아닙니다.
- **그 밖에 나눈 값에서 보인 것**
  - 테이프 만들기(`load`의 약 60%)와 `parse`: C1 해석기라 C1s의 몫입니다.
  - `writeRoster` 1.7~3.8 ms, `writeDiagnostic` 0.6~0.9 ms, 기간 파일 `effect`: 디스크 쓰기입니다.
  - 둘째 `roster`(0.07~1.05 ms), `release`(0.01~0.69 ms), 파일 열기와 바이트 읽기(1~4%)는 5%에 못 미칩니다.
  - **planner에게 남기는 관찰(이 라운드에서 하지 않음)**: `load` 전체를 없애는 길, 곧 엔진이 마지막으로 쓴 명단을 응답 사이에 들고 있는 길은 운영 크기 `follower/list`의 76~90%(`load`의 몫)를 없앨 수 있습니다. 그러나 엔진이 명단을 응답 하나 동안만 든다는 C2.12의 1(계정 상한의 합에 명단을 세는 방식)과 메모리(C2.8)를 바꾸고, 쓴 파일을 다시 읽은 명단과 들고 있던 명단이 언제나 같은지(대체 문자, 계량)도 따로 보여야 해서 속도 라운드가 아니라 설계 결정이 필요한 일입니다. Kotlin도 응답마다 `friends.json`을 다시 읽습니다(5라운드 2).

### 5. 쓰기, 스레드, 메모리, 같음

- 코드를 바꾸지 않았으므로 쓰기와 스레드(C2.12), 메모리(C2.8), 같은 결과는 6라운드 그대로입니다. 차등 테스트, 가드 확인, 스위치 확인은 할 것이 없습니다.
- 녹화 표본을 쓰는 테스트는 `FGA_CAPTURE_SAMPLES`를 두지 않아 건너뜀입니다(`build/captures/`, `build/c2-goldens/`, `build/c2-steps/`는 열지 않음).
- 임시 장치와 시제품(`roster.rs`, `merge.rs`, `c2_speed.rs`의 임시 함수)은 측정 뒤 모두 되돌렸고, 이 PR에는 이 문서만 있습니다.

### 6. 완료 기준 5와 멈춤 조건

완료 기준 5: 이번 라운드에 바꾼 코드가 없어 6라운드 9의 판정(실행 3) 그대로입니다.

멈춤 조건(C2.7, 같은 CPU 기준 포함): **잰 응답 모두에서 닿았습니다.** 이 라운드는 고칠 것이 없는 라운드이고, 이득은 0입니다(5% 미만).

| 응답 | 남은 큰 단계(운영 크기 PC, 이 라운드) | 닿은 멈춤 조건 |
|---|---|---|
| `login/top` | `parse`(태블릿 67~68 ms, 6라운드) | C1 해석기(압축 해제, 모든 바이트 읽기). C1s의 몫이고 C2에서 줄일 일이 아님 |
| `friend/top` | `parse` 40~53%, `load`의 테이프 16~26%, 명단 만들기 11~15%, `writeRoster` | `parse`와 테이프는 C1s의 몫. 명단 만들기는 상한 시제품으로도 0.5~2.7%로 5% 미만. `writeRoster`는 디스크 쓰기 |
| `follower/list` | `load`의 테이프 26~55%, 명단 만들기 18~32%, `writeRoster` | 테이프는 C1s의 몫. 명단 만들기는 계량과 검사를 뺀 상한 시제품으로도 0.9~5.5%(5%를 넘은 것은 두 번 중 한 번)이고, 1,500명에서는 차이의 방향이 바뀜. 계량과 검사를 지키는 실제 고침은 이보다 덜 얻으므로 5% 미만으로 봄 `writeRoster`는 디스크 쓰기 |
| `battle/result`(운영 모양) | `merge`의 `join` 71~74% | 바뀐 표를 결과 바이트로 한 번 쓰는 일로 복사 바닥과 같음(줄일 수 없음). 구간 복사는 방향이 바뀜 |
| `battle/result`(같은 본문) | 6라운드 뒤 `merge` 1.2 ms(태블릿) | 6라운드에서 표 훑기를 없앤 뒤 남은 것이 작음. 바꿀 후보 없음 |
| `home/top` | `effect`(`outside-period.json` 쓰기) | 디스크 쓰기 |
| `item/use` | `effect`(`outside-period.json` 쓰기) | 디스크 쓰기 |

- 같은 CPU 기준: 이 라운드에는 고친 것이 없어 PC와 태블릿의 방향을 견줄 이득이 없습니다. 판단에 쓴 숫자는 모두 PC이고, 태블릿 확인 실행은 위 1의 까닭으로 없습니다. 판단이 PC 숫자에만 기대는 것은 **가정**을 남깁니다: 6라운드 4처럼 태블릿의 짧은 호출은 작은 코어에서 돌아 PC보다 몇 배 느리지만, 같은 CPU 기준에 따라 그 차이는 이득으로 세지 않으므로 몫(%)은 PC와 같은 크기로 봅니다.
- planner 판정: 이 라운드의 멈춤 판정을 받아들이고 C2-5s를 7라운드로 끝냅니다(소유자 2026-12-15 "일단은 그대로하자", 같은 CPU 기준 유지). 태블릿 확인은 #1038 머리 `84d1cc8c8`의 실행 `20261215-050429`이고, 응답 처리는 잰 응답 모두 엔진이 빠르고, 저장도 빠르며, 데운 시작·끝은 느리지 않습니다("Gemini 검토 반영" 3절).

## Gemini 검토 반영 (#952, 2026-12-15)

C2 Gemini 검토의 B(실패할 수 있는 할당)와 planner가 더한 H(`current` 용량)의 속도 기록입니다. 고친 것 전체는 `capture-c2.md`의 "캡처 C2 Gemini 검토 반영" 절에 있습니다.

### 1. B: 실패할 수 있는 할당의 PC 속도

- 장치: 6라운드의 `rust_battle_merge_shapes_on_the_pc`(운영 모양 `battle/result`)와 임시 장치(`login/top` 26,500행, `friend/top` 600명 뒤의 `follower/list` 20명, 같은 본문과 `updatedAt`이 바뀐 본문; 커밋 전에 지움). `--release`, 20회 데운 뒤 5회 중앙값, ms. 전 = `rust` `e1a999d9f`, 뒤 = B 커밋. 차례는 전, 뒤, 뒤, 전, 전, 뒤이고 한 차례에 두 줄씩입니다.

| 값 | 전 #1 | 뒤 #2 | 뒤 #3 | 전 #4 | 전 #5 | 뒤 #6 | 전 평균 → 뒤 평균 |
|---|---|---|---|---|---|---|---|
| `battle/result` 운영 본문, 응답 전체 | 1.544, 1.291 | 1.561, 1.284 | 1.485, 1.442 | 1.775, 1.625 | 1.638, 2.415 | 1.393, 1.241 | 1.715 → 1.401 |
| 그 안의 `merge` | 1.253, 1.069 | 1.228, 1.053 | 1.204, 1.177 | 1.399, 1.375 | 1.363, 2.045 | 1.119, 1.015 | 1.417 → 1.133 |
| `follower/list` 600명, 같은 본문 | 9.384, 9.067 | 9.542, 9.369 | 10.485, 9.340 | 9.277, 10.453 | 9.666, 9.147 | 9.671, 9.004 | 9.499 → 9.569(+0.7%) |
| `follower/list` 600명, 바뀐 본문 | 14.944, 14.101 | 14.320, 12.852 | 14.919, 15.065 | 17.107, 18.237 | 13.325, 13.982 | 14.152, 12.821 | 15.28 → 14.02 |

- 느려진 것은 없습니다. `follower/list` 같은 본문의 +0.7%(중앙값 9.33 → 9.46, +1.3%)는 차례 사이의 흩어짐(9.07~10.49) 안이고 3% 아래입니다. 명단 단계는 `load`(파일 읽기 약 7 ms)가 대부분입니다. `battle/result`의 전 #5 둘째 줄(2.415)은 PC의 다른 일로 보이며 빼도 방향은 같습니다.
- 태블릿에서는 재지 않았습니다(기기 작업 없음).

### 2. H: 병합마다 두 배가 된 `current` 용량

- 6라운드(`8bfd73c25`)의 `merge_updated_rows`는 덧붙을 행을 위해 `current.try_reserve(incoming.len())`를 불렀습니다. 색인에서 만든 `current`는 행 수와 용량이 같아서, 이 호출이 언제나 용량을 두 배로 키웠습니다(운영 `userSvt` 26,500 → 53,000, 덧붙는 행이 없어도 병합마다 약 848 KB 할당과 424 KB 복사).
- planner 태블릿 실행 `20261215-031851`(`8bfd73c25`)에서 운영 모양 `battle/result`의 `merge`가 `e4dfe2072`의 3.6~3.75 ms에서 11.8~12.9 ms가 되었습니다(같은 작은 코어). PC에서는 차이가 없었습니다. 까닭은 PC에서 용량을 따라가 찾았고, 이 큰 블록이 `join`의 4.9 MB 블록 재사용(scudo)을 깬다는 설명은 **증명하지 않은 가정**입니다.
- 고친 것: `RowIndex::rows`가 행 목록을 `시작 자리 수 + 들어온 행 수`로 한 번에 정확히 잡고(`fallible::reserve_exact`), 뒤의 예약도 `reserve_exact`입니다. 실패할 수 있는 할당 그대로이고, 다시 잡는 일이 없습니다.
- 테스트: `an_indexed_merge_holds_its_rows_in_one_exact_block_and_never_doubles_it`(2,000행 상태에 들어온 행 1개와 3개, 용량 ≤ 행 수 + 들어온 행 수). 가드: 예전 `try_reserve`로 되돌리면 `4000 for 2000 rows and 1 incoming`으로 실패.
- PC(H 뒤, `rust_battle_merge_shapes_on_the_pc` 두 번, 운영 본문 두 줄씩, ms): 응답 전체 1.324, 1.422 / 1.567, 1.687, `merge` 1.108, 1.172 / 1.334, 1.429. B 뒤(위 1)의 1.24~1.56과 같은 크기이고, PC에서는 H 전에도 차이가 없었으므로 이 숫자는 PC에서 느려지지 않았음만 보입니다.
- 태블릿 확인은 planner가 이 PR의 머리에서 돌립니다.

### 3. 태블릿 확인 (planner, #1038 머리 `84d1cc8c8`)

- 실행 `20261215-050429`, 기기 HA29GCWH, 실행 전 `Asleep`(04:54:46), 앞 창 `null`, 배터리 27.9 °C. `nativeProbe` 스위트, `captureProbe.json` 3/3 통과. 차례 `kotlin, rust, engine, engine, rust, kotlin`(차례마다 5회). 이 절은 보고서의 프로브 시간만 읽었습니다.
- **H**: 운영 모양 `battle/result`의 엔진 `merge`(`engineStages.merge`의 JNI + 풀기, 엔진 차례 #3 / #4 중앙값)는 3.86 / 3.88 ms입니다. `8bfd73c25`(실행 `20261215-031851`)의 11.8~12.9 ms에서 `e4dfe2072`(6라운드 실행 3)의 3.6~3.75 ms와 같은 크기로 돌아왔습니다. 같은 본문의 `battle-result-collecting` `merge`는 1.24 / 1.21 ms(6라운드 실행 3은 1.22 / 1.18)입니다. 운영 모양 응답 전체는 합친 중앙값 8.34 ms(차례별 8.34 / 7.76, 6라운드 실행 3은 8.29 / 7.96)입니다.
- 응답 처리(합친 중앙값, ms, 엔진 / Kotlin 핵심): `login-top-5mb` 68.03 / 94.36, `friend-top-13mb` 217.62 / 381.40, `follower-list` 128.20 / 230.44, `home-top-small` 15.94 / 134.44, `battle-result-collecting` 5.87 / 191.14, `outside-item-update` 17.31 / 129.61, `battle-result-production` 8.34 / 210.34. 잰 응답 모두 엔진이 빠릅니다.
- 저장(차례별 중앙값, ms): 엔진 3.17 / 2.92, Kotlin 핵심 4.82 / 4.68.
- 데운 스크립트 시작과 끝(`scriptWarmBare`, 차례별 중앙값, ms, 엔진 / Kotlin 핵심): `outsideScriptStart` 4.35, 3.67 / 4.96, 3.59(범위가 겹침), `startRun` 0.171, 0.162 / 0.235, 0.217, `finishRun` 0.226, 0.216 / 0.241, 0.214. 느린 것은 없습니다.
- 데우지 않은 `script`(차례별 중앙값, ms, 엔진 / Kotlin 핵심): `outsideScriptStart` 11.67, 12.24 / 6.38, 6.06, `startRun` 0.603, 0.718 / 0.291, 0.262, `finishRun` 1.256, 1.025 / 0.229, 0.114로 엔진이 느립니다. 4라운드 9와 같은 갈래입니다: 3라운드 5의 1(엔진 차례의 낮은 CPU 주파수)과 같은 갈래이고, 운영에서 이 상태를 만나는지는 재지 않았습니다(3라운드의 가정 그대로).
