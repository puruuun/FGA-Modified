[← README](../../README.md)

# 오토 스킬·주회·강화

[한국어](automation.md) | [English](automation.en.md) | [日本語](automation.ja.md)

카드를 읽은 뒤 실행할 커맨드를 정하거나, 주회에 쓸 서포트와 종료 조건을 설정할 수 있습니다.

[커맨드와 카드 선택](#커맨드와-카드-선택) · [서포트 선택](#서포트-선택) · [주회와 종료 조건](#주회와-종료-조건) · [소환과 강화](#소환과-강화)

## 커맨드와 카드 선택

| 기능 | 설명 |
|---|---|
| [커맨드 카드 판독 후 조건별 커맨드 분기](../../wiki/scripts/Card-Count-Start-KR.md) | 조건 전 커맨드를 실행한 뒤, 판단 시점 전열 자리(1·2·3번)의 카드 수 조건(이상·이하, AND/OR)을 위에서부터 확인해 먼저 맞는 조건의 커맨드를 실행합니다. 조건 수에 제한이 없고, 조건마다 카드 우선순위를 둡니다. 건너뛴 N번째 턴에 간드로 스턴할 수 있습니다. |
| [카드 우선순위 확장](../../wiki/scripts/Card-Priority-KR.md) | 최대 10개 항목, 웨이브·턴 구분, 서번트 방식을 지원하고, 방식과 서번트 우선순위를 항목마다 정합니다. 마이티·색 체인을 만드는 체인 우선순위와 아오코 카드 변화 감지를 켤 수 있습니다. |
| [공격 순서 직접 지정](../../wiki/scripts/Direct-Cards-KR.md) | 한 턴의 카드·보구 순서를 직접 정합니다. |
| [첫 턴 셔플](../../wiki/scripts/Modified-Features-KR.md#first-turn-shuffle) | 시작 조건이 부족하면 셔플 후 다시 검사합니다. |
| [하쿠노 셔플](../../wiki/scripts/Hakuno-Shuffle-KR.md) | NP를 쓰는 1스킬을 카드 조건이 맞을 때까지 반복합니다. |
| [적 배치별 타겟](../../wiki/scripts/Enemy-Layout-Targets-KR.md) | 6타겟·레이드 배치의 적을 지정합니다. |
| [영주 버튼 고정 위치 탭](../../wiki/scripts/Command-Spell-Tap-KR.md) | 영주 버튼을 화면 비율별 고정 위치로 바로 누릅니다. |

## 서포트 선택

| 기능 | 설명 |
|---|---|
| [그랜드 서포트 예장](../../wiki/scripts/Support-Grand-CE-KR.md) | 선호 서번트 없이 예장만으로 그랜드 서포트를 고르고, 일반·보상 슬롯 예장과 인연 예장 효과를 확인합니다. 필수 예장을 정할 수 있습니다. |
| [서포트 어펜드 스킬](../../wiki/scripts/Support-Append-Skills-KR.md) | 어펜드 스킬이 레벨 10인 서포트를 고릅니다. |
| [서포트 스코어](../../wiki/scripts/Support-Score-62-KR.md) | 클래스 +62·그랜드 +16 서포트를 고릅니다. 선호 서번트 없이도 쓸 수 있고, 약하게 읽힌 +62·+16도 놓치지 않습니다. |
| [서포트 보구 레벨](../../wiki/scripts/Support-NP-Level-KR.md) | 설정한 최소 보구 레벨 이상의 서포트를 선택합니다. |
| [재림 구분](../../wiki/scripts/Ascension-Select-KR.md) | 재림이 다른 서번트를 이름+보구 그림으로 구분해 고릅니다. |

## 주회와 종료 조건

| 기능 | 설명 |
|---|---|
| [주간 미션 클리어](../../wiki/scripts/Weekly-Mission-Route-KR.md) | 고른 미션의 최소 AP 경로를 계산하고, 보물창고 초급을 포함해 전체 경로를 반복합니다. |
| [연속 출격 전 미션 팝업 지우기](../../wiki/scripts/Mission-Popup-Clear-KR.md) | 쌓인 미션 팝업이 웨이브·턴 표시를 가리지 않게 미리 지웁니다. |
| [티포트·스톰포드](../../wiki/scripts/Quest-Items-KR.md) | 퀘스트 시작 전에 ON/OFF를 맞춥니다. |
| [턴 제한 퇴각](../../wiki/scripts/Turn-Limit-Retreat-KR.md) | 전멸하거나 N턴에 도달하면 퇴각하고 다시 시작하며, 연속 퇴각 횟수에서 멈춥니다. |
| [인연포인트·MAX 정지](../../wiki/scripts/Bond-Tracking-KR.md) | 획득 인연포인트를 합산하고 MAX가 되면 멈춥니다. |
| [퀘스트 후 친구 신청](../../wiki/scripts/Modified-Features-KR.md#auto-friend-request) | 친구가 아닌 서포트를 쓴 뒤 친구 신청을 보냅니다. |

## 소환과 강화

| 기능 | 설명 |
|---|---|
| [개념예장 자동 강화](../../wiki/scripts/CE-Auto-Enhance-KR.md) | 추천 선택 필터로 자동 세트를 켜고 강화를 반복합니다. |
| [스킬·어펜드 스킬 자동 강화](../../wiki/scripts/Auto-Skill-Level-KR.md) | 패널과 확인창의 레벨을 교차 확인하며, 칸마다 정한 목표 레벨까지 강화합니다. |
| [FP 소환 자동 판매](../../wiki/scripts/FP-Auto-Sell-KR.md) | 서번트칸이 가득 차면 잠금이 아닌 카드를 판매하고, 설정한 배너 위치로 돌아가 소환을 이어 갑니다. |

---

[← README](../../README.md) · [로그 수집과 계정 관리](logs.md) · [편의 기능](tools.md)
