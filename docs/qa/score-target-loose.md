# 서포터 점수: 약하게 읽힌 +62와 +16 받기

오너 결정 2026-12-16, 이슈 #1059. 1.8.6에 들어갑니다. 위험한 변경(네이티브 판독기)이라 검증자 2명이 봅니다.

## 문제

KR 태블릿 점수 스캔(2026-12-16, 라벨 113칸)에서 진짜 `+16`(그랜드) 3칸을 판독기가 모름으로 두었습니다. 셋 다 형식은 맞지만 둘째 부호 한 글자가 약해서 글 하한(0.86) 또는 글자 하한(0.5)에 걸렸습니다.

| 크롭 | 읽은 글 | 글 평균 | 글자별 신뢰도 | 정답 |
|---|---|---|---|---|
| `001635/s000-r0` | `+45/+16` | 0.85142 | `+` .982, `4` 1.000, `5` 1.000, `/` .585, `+` .393, `1` 1.000, `6` 1.000 | +45/+16 |
| `001653/s000-r0` | `+621÷16` | 0.87686 | `+` .984, `6` .999, `2` 1.000, `1` .786, `÷` .368, `1` 1.000, `6` 1.000 | +62/+16 |
| `001708/s000-r0` | `+591+16` | 0.87958 | `+` .987, `5` 1.000, `9` 1.000, `1` .683, `+` .487, `1` 1.000, `6` 1.000 | +59/+16 |

비교: `001635/s000-r1`의 `+621÷16`은 평균 0.91749, `÷` .601로 지금 규칙에서도 62/16입니다. (`001653/s000-r0`은 라벨 파일의 `20261215-180119/crops/s000-r0.png`와 바이트가 같습니다.)

서포트 선택은 "클래스가 62인가, 그랜드가 16인가"만 묻습니다(`SupportScoreSelection.matches`). 모름은 조건 불통과이므로 진짜 +16을 지나칩니다. 오너 판단: 틀린 62·16을 가끔 고르는 비용은 작고, 진짜를 놓치는 비용은 큽니다.

## 규칙 (E, 느슨한 하한 0.60)

`native/fga-sensing/src/readers/support_score.rs`의 `decide`가 세 단계로 판단합니다.

1. 지금 규칙(엄격한 글, 부호 보정, 슬래시 고침 포함, `decide_strict`)으로 읽습니다. 어느 칸이든 값이 나오면 그 답을 지금처럼 씁니다.
2. 아무 값도 안 나오면, 같은 규칙을 글자 하한 없이, 글 하한을 `ScoreConfig::target_loose_floor`(기본 0.60, 모든 글자의 평균)로 한 번 더 읽습니다. 그 답에서 **클래스 62와 그랜드 16만** 남기고, 다른 칸은 1단계의 모름과 그 이유를 그대로 둡니다. 느슨한 읽기가 그랜드를 `not_shown`으로 둔 경우는 `not_shown`입니다. 표시 형식(`display`), `sign_corrected`, `slash_corrected`, 관측값은 느슨한 읽기의 것입니다.
3. 그것도 아니면 지금처럼 모두 모름입니다.

형식, 범위(`RangePolicy::Joint`, 그래서 `+63/+16`은 16도 내지 않습니다), 잘림, 빈 칸 규칙은 2단계에도 그대로입니다. 62와 16이 아닌 값은 지금과 똑같이 엄격합니다. 와이어 형식과 flags는 바뀌지 않습니다. 2단계에서 나온 답이라는 표시는 따로 없고, 기록의 `confidence`·`minCharConfidence`로 알 수 있습니다.

`target_loose_floor: None`이면 2단계를 끕니다. `support_score_eval --target-loose <floor|off>`로 잽니다. `--analysis`는 엄격한 하한을 고른 표이므로 2단계를 끈 채로 돕니다.

세 KR 칸은 각각 클래스 모름(`low_confidence`)·그랜드 16, 62/16, 클래스 모름·그랜드 16이 됩니다. 그래서 첫째와 셋째는 그랜드 +16 조건만 통과하고 클래스 +62 조건과 둘 다 조건은 통과하지 않습니다.

## 측정 (PC, release, 모델 `PP-OCRv6_rec_small.onnx`)

느슨한 하한을 0.80, 0.75, 0.70, 0.60, 0.50, 0(하한 없음)으로 잤습니다. 모든 하한에서 모든 자료의 틀린 62(F62)와 틀린 16(F16)은 0이고, 62·16이 아닌 답은 지금 판독기와 모두 같습니다.

### 1. 잘라내기 스윕 (`--sweep`, 18,480개, 규칙 A 행)

| 하한 | F62 | F16 | OTHER | 맞음 | 늘어난 맞음 | 늘어난 맞음의 가장 낮은 평균 |
|---|---|---|---|---|---|---|
| 지금(A) | 0 | 0 | 1315 | 8695 | – | – |
| 0.80 | 0 | 0 | 1315 | 8728 | 33 | 0.81292 |
| 0.75 | 0 | 0 | 1315 | 8732 | 37 | 0.75713 |
| 0.70 | 0 | 0 | 1315 | 8734 | 39 | 0.71616 |
| **0.60** | 0 | 0 | 1315 | 8735 | 40 | 0.62657 |
| 0.50 | 0 | 0 | 1315 | 8735 | 40 | 0.62657 |
| 0 | 0 | 0 | 1315 | 8735 | 40 | 0.62657 |

0.62657은 `0044` (0,6) `+62`(`+` .312, `6` .879, `2` .689)입니다. 칸 단위로 나뉜 예: `0265` (0,6) `+54/+16` → 클래스 모름, 그랜드 16. 0.60 아래로 내려도 더 얻는 것이 없습니다.

`model.rs`의 `cut_sweep_has_no_wrong_pick`을 같은 방식으로 따라 센 값은 모든 하한에서 OTHER 49, F62·F16 0이었고, 한도 49는 바꾸지 않았습니다.

### 2. 표본 370개 (`support_score_eval`, 기본 설정)

| | 지금 | 0.60 |
|---|---|---|
| +62 | 86/86 | 86/86 |
| +16 | 167/167 | 167/167 |
| 잘못 받아들임 | 0 | 0 |
| 틀린 값 | 0 | 0 |
| 답이 다른 행 | – | 0 |

### 3. KR 태블릿 라벨 113칸 (2026-12-16)

| | 지금 | 0.60 |
|---|---|---|
| +62 | 12/13 | 13/13 |
| +16 | 14/17 | 17/17 |
| 틀린 값 | 0 | 0 |

늘어난 칸은 4개(위 세 칸의 그랜드 16 셋과 `001653/s000-r0`의 클래스 62)입니다.

### 4. 그 밖의 자료

- 로컬 스캔 자료(`all-full`, `tablet-full`, `full`, `full-kr`, `all-partial`, `tablet-partial`, `partial`)와 기기 자료(`tablet-jp`, `tablet-kr`): F62·F16 0, 62·16이 아닌 답은 지금과 같습니다.
- 라벨이 없는 `tablet-20261215` 523칸: 답이 바뀐 칸 없음.

## 비교한 다른 방식 (채택하지 않음)

- 글자 하한을 숫자에만 걸거나(B0, B) 글 하한을 낮추면(C) 다른 값이 틀립니다: `0` 하나가 0.44~0.50인 `16`→`10`, `+48`→`+40`, `+58`→`+50`(`0286` (0,-10), `+` .759, `5` .780, `0` .956, 평균 0.83170).
- D(숫자에만 글자 하한, 글 평균은 모든 글자, 0.86)는 틀린 값이 0이지만 KR 세 칸 중 둘만 읽고, 0.85·0.84에서는 틀린 값 4개(`+40`)가 생깁니다.

## 테스트와 가드 확인

Rust 단위 테스트(`support_score/tests.rs`):

- `the_kr_tablet_plus_16_reads_keep_only_their_targets`: 세 KR 글(글자별 신뢰도 그대로) → 모름/16, 62/16, 모름/16.
- `the_kr_tablet_plus_16_reads_are_unknown_under_the_strict_rule_alone`: 2단계를 끄면 셋 다 모름.
- `a_weak_read_of_another_value_stays_unknown`: `+50`(`0286`), `+40`(`0157`), `+18/+10`(`0062`) 등 62·16이 아닌 약한 글은 모름.
- `a_weak_compound_keeps_its_target_and_leaves_the_other_field_unknown`: `+62/+10` → 62/모름, `+62`(`0044`) → 62, 그랜드 `not_shown`.
- `a_target_read_below_the_loose_floor_stays_unknown`: 평균 0.59999는 모름, 0.60은 62/16.
- `the_loose_step_keeps_every_other_rule`: 잘림, 빈 칸, 형식, 범위 규칙은 2단계에도 그대로.
- `a_read_that_passes_the_strict_rule_is_unchanged`: 1단계를 통과하는 글은 2단계를 켜도 끄도 같은 답.
- `switched_off_the_loose_step_reads_no_weak_target`, `the_defaults_are_pinned`(기본 0.60).

엄격한 규칙의 기존 테스트는 2단계를 끈 설정으로 읽습니다(`read_as`). 기본 설정의 동작은 위 테스트가 따로 고정합니다.

Kotlin 테스트: `EngineSupportScoreReaderTest`(클래스 모름·그랜드 16 → +16 조건만 통과, 클래스 62·그랜드 모름 → +62 조건만 통과, 진단 기록의 글과 이유), `SupportScoreScanTest`(점수 스캔 `rust` 객체의 `classScore` 없음, `grandScore` 16, `classReason` `low_confidence`). `EngineScoreCompletenessTest`는 이미 클래스 모름·그랜드 16 → 그랜드만을 고정합니다.

가드를 하나씩 끄고 실패하는 테스트를 확인한 뒤 되돌렸습니다(되돌린 뒤 104개 모두 통과).

| 끈 것 | 실패한 테스트 |
|---|---|
| 2단계 전체(`decide`가 1단계 답을 바로 돌려줌) | `the_kr_tablet_plus_16_reads_keep_only_their_targets`, `a_weak_compound_keeps_its_target_and_leaves_the_other_field_unknown`, `a_target_read_below_the_loose_floor_stays_unknown`, `switched_off_the_loose_step_reads_no_weak_target` |
| 62·16만 남기기(`keep_targets`가 모든 값을 남김) | `a_weak_read_of_another_value_stays_unknown`, `the_kr_tablet_plus_16_reads_keep_only_their_targets`, `a_weak_compound_keeps_its_target_and_leaves_the_other_field_unknown` |

모델 환경 변수를 두고 `cargo test --release -p fga-sensing --features tract --test model`을 돌리면 10개 모두 통과합니다(`cut_sweep_has_no_wrong_pick`: OTHER 49, 한도 49, F62·F16 0).
