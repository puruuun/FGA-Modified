# Tesseract 제거 (#811 3a~3d, 4, 5단계): 기록

- 대상: 이슈 #811. `rust` 브랜치의 3a, 3b, 3c, 3d, 4, 5단계 PR 여섯 개. 마지막 병합 커밋은 `98afdc02`(#822).
- 이 기록은 단계별 사실과 마지막 병합 커밋의 기기 QA 결과를 모은 것이다. 판독기별 측정 표는 아래 링크한 기존 기록에 있고 여기에 옮기지 않았다.
- 기기 QA는 플래너가 실행했고 요약은 `build/orchestration/rust/qa822-final/`(엔진 포함)와 `build/orchestration/rust/qa811off-final/`(엔진 없는 빌드)에 있다. 두 폴더는 로컬 전용이며 커밋하지 않는다.

## 단계별 기록

PR 본문에 단계별 기기 QA 숫자는 없다. 각 PR은 "기기 QA는 플래너가 실행"이라고 적고 구현자는 기기를 쓰지 않았다. 그래서 기기 숫자는 단계 표가 아니라 아래 "98afdc02 전체 기기 QA"에 한 번에 있다. 표의 마지막 열은 그 단계가 건드린 판독을 어느 기기 스위트가 확인하는지를 가리킨다.

| 단계 | PR | rust의 병합 커밋 | 엔진으로만 읽게 된 것 | 관련 기기 스위트 (98afdc02 엔진 포함 결과) |
|---|---|---|---|---|
| 3a | [#814](https://github.com/puruuun/FGA-Modified/pull/814) | `7b83c3e8` | 지원 점수(FSC2)와 NP 레벨(FNL1). 한 줄을 엔진이 거절하면 그 줄은 "일치 안 함"이고 이유가 로그에 남음. 점수·NP 레벨 조건이 켜진 채 엔진을 쓸 수 없으면 서포터를 고르기 전에, 퀘스트 진입 전에 멈추고 알림 | `support` 231/231 (skip 21), `npSqueeze` 52/52, `supportLayout` 13/13 |
| 3b | [#815](https://github.com/puruuun/FGA-Modified/pull/815) | `92e4cbd5` | 인연 획득량과 레벨업 레벨(FBD1), NP 종류 변경 배너의 남은 턴(FNT1), 선물함 금 불씨 개수(FGC1). 거절이나 엔진 없음은 "모름"이고 실행은 계속. 선물함은 개수를 모르는 카드를 건너뜀 | `bond` 35/35, `npType` 13/13, `giftBox` 20/20 |
| 3c | [#816](https://github.com/puruuun/FGA-Modified/pull/816) | `ef552d5f` | 스킬·어펜드 레벨(레벨업 대화상자 `SkillLevelDigits`, 패널 `SkillLevelPanelReader`; FSL1). 읽지 못한 레벨의 슬롯은 확인 탭 없이 건너뛰고 결과에 이유와 함께 보고, 다른 슬롯은 계속 | `skillLevel` 194/194, `skillLevelPanel` 309/309 |
| 3d | [#820](https://github.com/puruuun/FGA-Modified/pull/820) | `d039543d` | 주간 루트의 AP, 퀘스트 이름, 스팟 리본, 금고 AP, 금고 이름(로그용). 한국어 인식기가 실패하면 KR 루트가 멈춤. 주간 probe는 엔진만으로 동작 | `weeklyRoute` 332/332 |
| 4 | [#817](https://github.com/puruuun/FGA-Modified/pull/817) | `a4fd3cb9` | 점수/NP 레벨 스캔 도구가 Tesseract 판독기 없이 엔진의 답만 기록. `SupportScoreReader`와 그 템플릿 13개, PC 도구 5개 삭제 | `support`, `npSqueeze`, `ocrProbe` 19개 중 통과 11, skip 8 |
| 5 | [#822](https://github.com/puruuun/FGA-Modified/pull/822) | `98afdc02` | 앱에서 Tesseract 제거: `tesseract4android`, `tessdata/`, `TesseractOcrService`, `OcrService`, `Region.detectText`, 라이선스 고지, 기기 QA의 Tesseract 코드 | 모든 스위트 (아래) |

단계 3a~3d의 판독기별 측정은 기존 기록에 있다: 지원 점수 [`0025-stage-0-baseline.md`](0025-stage-0-baseline.md) 4.15, NP 레벨 [`np-level-engine.md`](np-level-engine.md), 인연 [`bond-engine.md`](bond-engine.md), NP 턴 [`np-turns-engine.md`](np-turns-engine.md), 선물함 [`gift-count-engine.md`](gift-count-engine.md), 스킬 레벨 [`skill-level-engine.md`](skill-level-engine.md), 주간 루트 [`weekly-engine.md`](weekly-engine.md), 자릿수 회복 [`engine-digit-recovery.md`](engine-digit-recovery.md).

### 지원 점수 측정의 합계 ("약 2,300장")

이슈 #811 3a 설계 노트와 `SupportSuite` KDoc의 "약 2,300 크롭"은 [`0025-stage-0-baseline.md`](0025-stage-0-baseline.md) 4.15의 확정 설정 표를 합한 것이다. 각 표본에서 틀린 값, 거짓 62, 거짓 16은 0이다.

| 표본 | 칸 수 | 비고 |
|---|---:|---|
| 저장 표본 | 370 | +62 86/86, +16 167/167 |
| MuMu 스캔 | 831 | |
| 태블릿 스캔 | 535 | |
| 태블릿 JP | 391 | |
| 태블릿 KR | 221 | |
| **합계** | **2,348** | 370 + 831 + 535 + 391 + 221 |

같은 칸이 여러 표본에 겹쳐 들어갔는지는 4.15에 적혀 있지 않아, 2,348은 표의 칸 수를 더한 값이다. 이슈의 "약 2,300"과 같은 규모다.

## 5단계(#822) 결과

### APK 크기

`:app:assembleCi -Pfga.native=true`(같은 플래그, 같은 `CARGO_TARGET_DIR`, 이전은 `origin/rust` `d039543d`):

| | 바이트 |
|---|---:|
| 이전 | 164,189,908 |
| 이후 | 124,541,962 |
| 차이 | −39,647,446 (−39.6 MB, −24.1%) |

- 빠진 네이티브 라이브러리: `libtesseract.so`, `libleptonica.so`, `libjpeg.so`, `libpngx.so`, 배포하는 두 ABI(arm64-v8a, armeabi-v7a) 모두.
- 빠진 에셋: `tessdata/`(`eng`, `jpn_weekly`, `kor_weekly`, 합쳐 약 31 MB)와 `licenses/tessdata-best/`.
- 그 밖에 압축 크기가 20 KB 넘게 바뀐 항목은 없고 추가된 항목도 없다.

### 업그레이드한 설치의 정리

이전 버전은 traineddata를 앱의 `filesDir/tessdata`에도 복사했다(설치마다 약 31 MB). 지금은 아무것도 읽지 않으므로 `AutomataApplication.onCreate`가 시작할 때 그 폴더 하나를 `Dispatchers.IO`에서 지운다(`util/LegacyTessdata.kt`). 폴더가 없으면 아무 일도 하지 않고, 지운 바이트 수를 한 줄 로그로 남기며, 실패는 잡아서 기록하므로 시작을 막지 않는다. `filesDir`의 다른 것은 건드리지 않는다.

### 엔진 없는 빌드(`-Pfga.native=false`)의 실행 시 동작

판독이 필요한 기능은 각자의 "엔진을 쓸 수 없음" 메시지로 멈추거나(지원 점수·NP 레벨 조건, 스킬 레벨업, 주간 루트), 값을 "모름"으로 읽는다(인연, NP 턴, 선물함 개수). 네이티브 라이브러리는 불러오지 않고 앱은 죽지 않는다. 출처는 #822 PR 본문.

## 98afdc02 전체 기기 QA (엔진 포함)

기기 `emulator-5556`, 요약 18개. 케이스는 요약이 적은 대로 옮겼다. 실패는 모든 스위트에서 0이다.

| 스위트 | 케이스 | 통과 | 실패 | skip |
|---|---:|---:|---:|---:|
| bond | 35 | 35 | 0 | 0 |
| cardSwap | 25 | 25 | 0 | 0 |
| ceEnhance | 36 | 36 | 0 | 0 |
| fpSell | 803 | 803 | 0 | 0 |
| giftBox | 20 | 20 | 0 | 0 |
| hakunoShuffle | 3 | 3 | 0 | 0 |
| nativeProbe | 7 | 5 | 0 | 2 |
| noblePhantasm | 18 | 18 | 0 | 0 |
| npSqueeze | 52 | 52 | 0 | 0 |
| npType | 13 | 13 | 0 | 0 |
| ocrProbe | 19 | 11 | 0 | 8 |
| questItems | 11 | 11 | 0 | 8 |
| rankUp | 5 | 5 | 0 | 0 |
| skillLevel | 194 | 194 | 0 | 0 |
| skillLevelPanel | 309 | 309 | 0 | 0 |
| support | 231 | 231 | 0 | 21 |
| supportLayout | 13 | 13 | 0 | 0 |
| weeklyRoute | 332 | 332 | 0 | 0 |

skip의 이유:

- `nativeProbe` 2개(`ringProbe`, `rustlsProbe`)와 `ocrProbe` 8개(ONNX Runtime 4개, tract 스레드 4개): 이 빌드에는 `crypto-probes`, `ort-probe`, `tract-threads` 기능이 없다. `run.py --native`만으로는 허용되는 skip이다(해당 플래그를 주면 실패로 센다).
- `questItems` 8개와 `support` 21개: 원본 범위 불일치로 케이스 파일이 skip으로 표시한 것(요약의 "Skip 케이스"). `support`의 21개는 `native-holdout-*`와 `Jp-np-support-*`, `Kr-np-support-*` 일부다.

## 98afdc02 엔진 없는 빌드의 기기 QA

엔진을 넣지 않은 APK로 같은 기기에서 실행했다(요약 14개). 엔진이 필요한 케이스는 "엔진이 이 빌드에 없음 (run.py --native)"과 이유를 적고 skip으로 끝난다. 두 가지를 뺀 모든 스위트가 통과했다.

| 스위트 | 케이스 | 통과 | 실패 | skip | 결과 |
|---|---:|---:|---:|---:|---|
| bond | 35 | 12 | 0 | 23 | 통과 |
| fpSell | 803 | 803 | 0 | 0 | 통과 |
| giftBox | 20 | 0 | 0 | 20 | 통과 |
| nativeProbe | 7 | 0 | 0 | 7 | 통과 |
| npSqueeze | 52 | 0 | 0 | 52 | 통과 |
| npType | 13 | 10 | 0 | 3 | 통과 |
| ocrProbe | 19 | 1 | 2 | 16 | **실패** |
| questItems | 11 | 11 | 0 | 8 | 통과 |
| skillLevel | 194 | 154 | 0 | 40 | 통과 |
| skillLevelPanel | 309 | 240 | 0 | 69 | 통과 |
| support (첫 실행) | 231 | 0 | 27 | 225 | **실패** |
| support (같은 APK 재실행) | 231 | 1 | 0 | 251 | 통과 |
| weeklyRoute | 332 | 213 | 0 | 119 | 통과 |

- `support` 첫 실행: 한 프로세스에서 27개 케이스가 실패했다(예: `initial.png`의 `Skills at 183: {"skills":[true,false,false]} != … [true,true,true]`). 같은 APK를 다시 실행하니 실패 0으로 통과했다. 원인은 알려지지 않았고 이슈 [#825](https://github.com/puruuun/FGA-Modified/issues/825)에서 추적한다. 재실행 요약의 개수(통과 1, skip 251)는 요약이 적은 그대로이며, 엔진이 필요한 케이스가 모두 skip이라 이 표의 통과 수는 작다.
- `ocrProbe` 실패 2개(`rust-engine-damaged-model`, `rust-engine-short-model`): 모델 핀 에셋 `ocr/ocr-model.properties`가 없어서 `FileNotFoundException`. `-Pfga.native=false` 빌드는 모델을 넣지 않는다. 이 PR이 고친다(아래).

## 이 PR의 ocrProbe 변경

`OcrProbeSuite.damagedModelCase`는 핀 에셋(`RustSupportScoreEngine.PIN_ASSET`)이 없으면 skip으로 끝난다. 이유는 "the OCR model is not packaged in this build (run.py --native)"이고 다른 ocrProbe 케이스와 같은 `skipped` 키를 쓰므로 `run.py --native`는 이 skip을 실패로 센다. 모델은 있고 라이브러리만 없는 APK(설계 0026의 경로)는 그대로 `unavailable` 결과를 검사한다. `rust-engine-after-close`는 핀 에셋을 열지 않고 엔진의 이유를 보므로 같은 문제가 없다. 엔진 없는 빌드의 위 실행에서도 통과했다.

## Kotlin(Tesseract) 판독기와의 비교

판독기마다 이전 Tesseract 판독기와 한 비교가 어디에 있는지 적는다. 숫자는 `docs/qa/`의 기록과 이슈 #811 댓글(3a, 3b 설계 노트)에서만 가져왔고, 기록이 없는 비교는 없다고 적는다.

- **지원 점수:** 실게임 스캔 465칸을 두 판독기가 모두 읽어 서로 다른 값을 낸 칸이 0이다. +62는 Rust 114, Kotlin 112이고 +16은 둘 다 63이다. JP에서 Kotlin이 못 읽고 Rust만 읽은 칸은 82개다. 저장 표본 370장에서는 Rust +62 86/86, +16 167/167, Kotlin +62 74/86, +16 142/167이다(태블릿, rust.7). 출처: [`0025-stage-0-baseline.md`](0025-stage-0-baseline.md) 4.15.
- **NP 레벨:** 이슈 #811 3a 설계 노트는 "엔진만 2,045/2,047(2개는 합성 squeeze), 지금의 Tesseract는 JP 숫자 집합에서 37개를 놓치고 3개를 잘못 받는다"고 적는다. 측정 표는 [`np-level-engine.md`](np-level-engine.md)와 [`engine-digit-recovery.md`](engine-digit-recovery.md)에 있다. 37과 3은 이슈 노트의 값이며 이 기록들에서 다시 확인하지 않았다.
- **인연:** 이슈 #811 3b 설계 노트의 기기 보고: "인연 59칸 엔진 / Tesseract 0". 같은 크기로 옮긴 가혹한 크롭에서는 약 718개가 모름이고 그중 194개를 Tesseract가 읽었다(같은 노트). [`bond-engine.md`](bond-engine.md)의 "#788 검증" 항목은 같은 194개를 "맞게 읽던 194개가 Tesseract로 감"으로 적는다(1,378개 중 엔진의 틀린 값 0).
- **선물함 개수:** 이슈 #811 3b 설계 노트의 기기 보고: "선물함 17개 엔진 / Tesseract만 읽은 것 0". [`gift-count-engine.md`](gift-count-engine.md)는 PC에서 Tesseract를 돌릴 수 없어 같은 크롭의 Tesseract 판독 비교를 하지 못했다고 적는다. PR #810 본문([#807 선물함 개수](https://github.com/puruuun/FGA-Modified/pull/810))의 Results는 "기기에서 Tesseract가 17개 개수 모두에서 엔진과 일치했다"(On device, Tesseract agreed with the engine on all 17 counts)고 적는다.
- **스킬·어펜드 레벨:** Tesseract 판독을 직접 돌린 수치는 없다. 케이스 단위로 "지금 Tesseract가 답하고 엔진만으로는 읽지 못하게 되는 케이스 0"(레벨업 40케이스, 패널 69케이스 모두 엔진이 읽음)이고, 엔진 측정은 1,597개 중 1,597개 맞음(틀림 0)이다. 출처: [`skill-level-engine.md`](skill-level-engine.md).
- **주간 루트:** 엔진 우선 판독의 판정을 `spotPanel` 101개와 `anchoredPanel` 10개 케이스의 `expected`(Tesseract 시기의 판정)와 비교했다. 6개가 달랐고 모두 케이스 파일의 빈틈(엔진이 목표 이름을 `quest-name`으로 맞게 읽음)이었다. 이름 그림 케이스 3개는 엔진이 리본 `庵`으로 맞게 일치시켰다. `anchoredPanel`은 모두 같았다. 출처: [`weekly-engine.md`](weekly-engine.md)의 "기기 QA (MuMu, 4b56ed14)".
- **NP 변경 턴:** 비교 기록이 없다. 엔진은 배너 33/33을 읽었지만 실제 배너는 3개뿐이고 Tesseract와 맞대어 본 기록은 없다. 출처: 이슈 #811 3b 설계 노트.

## 일부러 남긴 것

- 역사 기록: `docs/design`, `docs/qa`의 이전 기록, 릴리스 노트.
- `util/LegacyTessdata.kt`: 업그레이드한 설치의 `filesDir/tessdata`를 한 번 지운다.
- `tools/ci/repo_guard.py`의 `.traineddata` 거부: 파일이 저장소에 다시 들어오는 것을 막는다. 허용 목록 항목 3개만 지웠다.
- `docs/agents/upstream-sync.md`: 업스트림 FGA는 아직 Tesseract를 쓰므로 동기화 지침에 Tesseract가 남는다.
- 스키마 이력 주석(`WeeklyEngineRecorder.kt`, `SupportScoreScanLog.kt`): 예전 기록 형식을 읽을 때 필요하다.
- `tools/device-qa/report_panel_levels.py`: 1단계 역사 기록 `panel-level-reader-phase1.md`(Tesseract 시기의 측정)를 만든 생성기이므로 역사로 남긴다.
- 점수/NP 레벨 스캔 도구: Tesseract 부분을 뺀 채 남겼다(4단계).
