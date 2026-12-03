# 엔진 호출 시간 제한 (#673)

- 날짜: 2026-12-04
- 대상: `RustSupportScoreEngine`(앱의 Rust OCR 엔진 연결), 브랜치 `fix/engine-call-deadline` (대상 브랜치 `rust`)
- 기기 측정은 하지 않음. 아래 근거 표는 이미 저장된 기록을 다시 모은 것

## 결정 (소유자, 2026-12-04)

- **제한은 호출 하나마다 따로 둔다. 합계 시간은 재지 않는다.** 주간 루트처럼 계속 읽는 실행도 각 판독이 제때 답하면 절대 끊기지 않는다.
- **판독 10초:** `readScore`, `readNpLevel`, `readSkillLevel`, `readNpTurns`, `readBond`, `readWeekly`, `readGiftCount` 각 호출.
- **불러오기 30초:** `load`, `loadKorean` 각 호출. 그 앞의 모델 복사(Kotlin 파일 작업)는 제한 밖.
- 제한을 넘기면 엔진은 그 실행에서 엔진 오류(#665)와 같이 끝나고, 소비하는 기능은 실행을 멈춘다. 이유 글에는 엔진이 제한 시간 안에 답하지 않았고 FGA를 다시 시작해야 엔진을 다시 쓸 수 있다고 적는다.

## 근거: 저장된 기록에서 가장 느린 호출

`build/` 아래의 엔진 기록(주간 `weekly-engine/*.json`의 `engine.callTimeUs`, 서포트 점수 진단 `support-score-engine/*.json`과 스캔 `scan.jsonl`의 `callTimeUs`·`rust.callMicros`, NP 레벨 스캔, 인연 진단, `ocrProbe` 기기 보고서의 `perField`·`loadMs`, 주간 루트 기기 보고서의 `koreanLoadMs`) 4,745개 파일을 모두 읽었다. 판독 시간은 Kotlin 쪽에서 잰 네이티브 호출 하나의 시간(JNI 포함)이다. BlueStacks 값과 일부 불러오기 값은 원본 파일이 로컬에 없어 [`0025-stage-0-baseline.md`](0025-stage-0-baseline.md)의 표에서 옮겼다.

판독(호출 하나, 최대):

| 판독 | 기기 | 호출 수 | 최대 | 출처 |
|---|---|---|---|---|
| `readScore` | 태블릿 (TB322FC, HA29GCWH) | 3,546 | 44.4 ms | 서포트 점수 진단, 스캔 |
| `readScore` | MuMu | 2,949 | **398.0 ms** | 2026-11-20 스캔(200 ms 넘는 호출 6개) |
| `readScore` | Samsung SM-A528B | 279 | 127.5 ms | 스캔 기록 |
| `readScore` (`tract` JNI 호출) | BlueStacks | 370 | 156.3 ms | 0025 기준선 표 |
| `readScore` (Rust 판독기) | BlueStacks | 370 | 153.9 ms | 0025 기준선 표 |
| `readScore` (`ocrProbe`) | 태블릿 | 54개 보고 | 42.1 ms | `ocrProbe` 8회 |
| `readNpLevel` | 태블릿 | 610 | 67.0 ms | NP 레벨 스캔 |
| `readBond` | 기기 미상(소유자 진단) | 20 | 65.9 ms | 인연 진단 |
| `readWeekly` AP | MuMu / 태블릿 | 171 / 328 | 136.1 / 55.7 ms | 주간 엔진 기록 |
| `readWeekly` KR 이름 | MuMu / 태블릿 | 171 / 161 | 108.3 / 56.4 ms | 주간 엔진 기록 |
| `readWeekly` KR 지점 | MuMu / 태블릿 | 158 / 159 | 88.8 / 33.0 ms | 주간 엔진 기록 |
| `readWeekly` JP 이름 / 지점 | 태블릿 | 167 / 166 | 61.3 / 39.7 ms | 주간 엔진 기록 |
| `readSkillLevel`, `readNpTurns`, `readGiftCount` | 기기 기록 없음 | - | PC 중앙값 31, 27~53, 26 ms | 각 판독기 QA 기록 |

불러오기(최대):

| 불러오기 | 기기 | 횟수 | 최대 | 출처 |
|---|---|---|---|---|
| 엔진 첫 사용(라이브러리, 모델 복사, 슬롯 대기, `load` 합계) | 태블릿 | 80 | 209 ms | 서포트 점수 진단 |
| 같은 값 | 기기 미상 | 10 | 194 ms | 서포트 점수 진단 |
| `ocrProbe` 모델 불러오기 | 태블릿 | 81 | 225 ms | `ocrProbe` 보고서 |
| `loadKorean` (복사, 검사 포함) | MuMu | 3 | 365 ms | 주간 루트 기기 보고서 |
| 모델 불러오기 | 태블릿 / MuMu / BlueStacks | - | 83 / 601 / **1,045 ms** | 0025 기준선 표 |

- 판독은 모두 1초 아래(최대 398 ms, MuMu), 불러오기는 모두 3초 아래(최대 1,045 ms, BlueStacks)다. 그래서 정한 제한(10초, 30초)은 그대로 둔다. 10초는 가장 느린 판독의 25배, 0025 기준선의 BlueStacks 최대(156 ms)의 60배가 넘는다.
- 제외한 것: Tesseract 시간(0025 기준선의 Kotlin 판독기, 스캔의 `kotlin.micros`)과 1-0 단계 `nativeProbe`의 케이스 시간은 엔진 호출이 아니다. 주간 루트 로그의 `load ... ms=10022`는 퀘스트 목록 데이터 불러오기이고 엔진이 아니다.

## 규칙

- **스레드.** 판독 7개와 불러오기 2개는 엔진 객체마다 하나 있는 작업 스레드(`fga-engine-<번호>`, 데몬)에서 돌고, 스크립트 스레드는 제한 시간까지 답을 기다린다. 스레드는 첫 불러오기 때 만들어지고, 엔진을 닫을 때, 제한을 넘겼을 때, 1분 동안 호출이 없을 때 끝난다. 라이브러리 불러오기, 모델 복사, `isLoaded`, 두 가지 `unload`는 지금처럼 호출한 스레드에서 돈다.
- **제한을 넘기면.** 엔진 상태는 그 이유로 실패가 되고(한국어 인식기도), 그 엔진 객체는 네이티브 호출을 다시 하지 않는다. 닫을 때와 엔진 오류 뒤의 `unload`도 하지 않는다(멈춘 호출이 Rust의 잠금을 쥐고 있어 기다리게 되기 때문). 그래서 메인 스레드의 닫기는 바로 돌아온다. 넘긴 판독은 엔진 오류로 답하고, 그 뒤 판독은 모두 같은 이유로 사용 불가로 답한다. 넘긴 `load`는 실패한 불러오기와 같고, 넘긴 `loadKorean`은 한국어 칸만이 아니라 엔진 전체를 끝낸다(잠금 때문에 다른 판독도 할 수 없음).
- **늦게 돌아온 호출.** 답은 버리고 경고 로그만 남긴다. 모델은 내리지 않고 프로세스가 끝날 때까지 둔다. 그때 내리면 다음 실행이 빈 슬롯을 보고 막 불러온 모델을 내릴 수 있기 때문이다.
- **같은 프로세스의 다음 실행.** 호출이 아직 멈춰 있으면 `isLoaded`가 "사용 중", 늦게 돌아왔으면 "불러옴"으로 답하므로, 기존의 슬롯 대기(3초)가 끝나고 그 실행은 엔진 없이 멈춘다. 이 프로세스가 제한을 넘긴 호출을 버린 적이 있을 때만 이유 끝에 FGA를 다시 시작하라는 말이 붙는다. 그런 적이 없으면 이유는 지금과 같다.
- **정지.** 지금처럼 호출이 끝난 뒤에 적용된다. 정상 판독은 200 ms 안쪽이고 중간에 끊으면 멀쩡한 엔진을 버리게 되므로 호출의 답을 제한 시간까지 기다린다. 따라서 멈춘 호출 중의 정지는 늦어도 제한 시간(판독 10초, 불러오기 30초)에 적용된다. 기다리는 스레드가 인터럽트되어도 기다림을 끊지 않고, 끝난 뒤 인터럽트 표시를 다시 세운다.

## 사용자가 보는 것

- 서포트 선택, 스킬·어펜드 레벨업, 주간 루트: 지금의 `OCR 엔진을 사용할 수 없어…` 메시지에 이유가 `the engine did not answer readWeekly within 10s and is not used again; FGA must be restarted before the engine can be used again`처럼 나온다(호출 이름과 제한은 그때의 것). 그 판독에서 멈추고 더 누르지 않는다.
- 인연, NP 교체 턴, 선물함 개수(기록용 판독): 읽지 못함으로 남고 실행은 계속된다.
- FGA를 다시 시작하지 않고 다음 실행을 하면 엔진이 필요한 기능은 `an earlier run's engine was still loaded when the wait for it ended; this run has no engine; an engine of this process did not answer within its time limit, so FGA must be restarted before the engine can be used again` 이유로 시작하지 않는다.
- 매뉴얼: 엔진 정지 메시지를 설명하는 네 페이지(`wiki/scripts/Support-Score-62-KR.md`, `Support-NP-Level-KR.md`, `Auto-Skill-Level-KR.md`, `Weekly-Mission-Route-KR.md`)에 이 경우를 한 문장씩 더했다.

## 검사

- 앱 단위 테스트(`RustSupportScoreEngineTest`): Rust의 엔진 잠금을 흉내 낸 가짜(멈춘 호출은 잠금을 쥔 채 래치를 기다리고, `isLoaded`는 그동안 "사용 중")로 판독 7종의 시간 초과, 그 뒤 호출 0회, 메인 스레드의 닫기, `load`·`loadKorean` 시간 초과, 제한 직전의 정상 답, 늦은 반환, 다음 엔진의 슬롯 대기, 정지와 인터럽트를 확인. 제한은 테스트에서만 짧게(300 ms 등) 주고 앱 값(10초, 30초)은 테스트 하나가 고정한다.
- 스크립트 단위 테스트: 시간 초과 이유가 주간 루트, 스킬 레벨업, 서포트 선택(점수, NP 레벨)의 정지 이유까지 그대로 가는지 확인.

## 기기에서 확인하지 못한 것

- 실제 기기에서 네이티브 호출을 멈추게 할 방법이 없어 시간 초과 경로는 기기에서 재현하지 못했다. 위 테스트는 가짜 라이브러리로만 확인한 것이다.
- 작업 스레드에서의 JNI 호출 자체(정상 경로)는 기기 QA의 엔진 판독 스위트(`support`, `npSqueeze`, `bond`, `npType`, `giftBox`, `skillLevel`, `skillLevelPanel`, `weeklyRoute`, `ocrProbe`의 `rust-engine`)로 확인할 수 있다. 이번 작업에서는 돌리지 않았다(플래너의 기기 QA).
- 판독마다 스레드를 오가는 비용은 재지 않았다. 판독 하나(태블릿 25 ms 이상)에 비해 작을 것으로 보지만 기기 값은 없다.
