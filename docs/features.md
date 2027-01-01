# 추가·수정된 기능

[← README](../README.md) · [한국어](features.md) | [English](features.en.md) | [日本語](features.ja.md)

## 편의 기능

| 기능 | 설명 |
|---|---|
| [앱 안에서 업데이트](https://puruuun.github.io/FGA-Modified/scripts/Modified-Features-KR/#_24) | 새 정규 릴리스를 앱 안에서 받아 SHA-256·패키지·버전·서명을 확인한 뒤 설치합니다(Android 9+). 자동 업데이트는 FGA·스크립트·로그 수집·게임을 쓰지 않을 때만 설치합니다. 설정은 옵션 → 고급 → 업데이트 설정에 있습니다. 지금 업데이트 확인으로 직접 조회할 수 있습니다. |
| [Shizuku·루트 모드](https://puruuun.github.io/FGA-Modified/scripts/Shizuku-KR/) | 홈에서 연결 상태를 확인하고 탭·스와이프·화면 캡처를 처리합니다. Shizuku에서도 두 손가락으로 주간 미션 지도를 축소할 수 있습니다. |
| [워크스루](https://puruuun.github.io/FGA-Modified/scripts/Event-Progress-KR/) | 진행 중인 이벤트의 미션 순서와 횟수, 포인트 진행을 보여 줍니다. 룰렛은 지금 상자 회차와 남은 상품, 가진 코인으로 갈 수 있는 총 진행 상황을 보여 줍니다. 게임은 조작하지 않습니다. |
| [홈 화면 위젯](https://puruuun.github.io/FGA-Modified/scripts/Widgets-KR/) | 서비스 시작·중지 위젯과 계정별 AP 위젯을 둡니다. 기본은 시스템 테마를 따릅니다. |
| [오토 스킬 폴더](https://puruuun.github.io/FGA-Modified/scripts/Battle-Config-Folders-KR/) | 배틀 설정을 폴더 상자로 묶어 목록과 런처에서 접고 폅니다. |
| [FGA 데이터 관리](https://puruuun.github.io/FGA-Modified/scripts/Script-Management-KR/) | 스크립트와 서포트 이미지를 가져오고 내보냅니다. 기기를 옮길 때 계정 변동 기록을 별도로 저장하고 복원할 수 있습니다. |
| [원본 FGA 데이터 가져오기](https://puruuun.github.io/FGA-Modified/scripts/Original-FGA-Import-KR/) | 원본 FGA의 스크립트·서포트 이미지를 가져옵니다. |
| [Chaldea 링크로 커맨드 입력](https://puruuun.github.io/FGA-Modified/scripts/Chaldea-Import-KR/) | 공유 링크의 전투 행동을 커맨드로 변환하고, 퀘스트의 웨이브 수로 웨이브와 턴을 나눕니다.<br>[Unic31/fgo-converter](https://github.com/Unic31/fgo-converter)의 변환 로직(커밋 `c4b6571`)을 참고해 Kotlin으로 구현했습니다. |
| [서번트 번호 이미지 생성](https://puruuun.github.io/FGA-Modified/scripts/Servant-Number-Portraits-KR/) | 도감 번호·이름으로 서포트 이미지를 만들어 저장하고, 선호 서번트·예장 선택창에서 바로 받거나 길게 눌러 지웁니다. |
| [게임 영역](https://puruuun.github.io/FGA-Modified/scripts/Game-Area-Preview-KR/) | 분할 화면의 게임 영역을 미리 보며 맞추고, 스크린샷으로 자동 맞춤합니다. |
| [추가 기능 미세 조정](https://puruuun.github.io/FGA-Modified/scripts/Added-Features-Fine-Tune-KR/) | 수정판 기능의 대기 시간과 인식 유사도를 구역별로 조정합니다. |

## 오토 스킬·주회·강화

| 기능 | 설명 |
|---|---|
| [커맨드 카드 판독 후 조건별 커맨드 분기](https://puruuun.github.io/FGA-Modified/scripts/Card-Count-Start-KR/) | 조건 전 커맨드를 실행한 뒤, 판단 시점 전열 자리(1·2·3번)의 카드 수 조건(이상·이하, AND/OR)을 위에서부터 확인해 먼저 맞는 조건의 커맨드를 실행합니다. 조건 수에 제한이 없고, 조건마다 카드 우선순위를 둡니다. 건너뛴 N번째 턴에 간드로 스턴할 수 있습니다. |
| [카드 우선순위 확장](https://puruuun.github.io/FGA-Modified/scripts/Card-Priority-KR/) | 최대 10개 항목, 웨이브·턴 구분, 서번트 방식을 지원하고, 방식과 서번트 우선순위를 항목마다 정합니다. 마이티·색 체인을 만드는 체인 우선순위와 아오코 카드 변화 감지를 켤 수 있습니다. |
| [공격 순서 직접 지정](https://puruuun.github.io/FGA-Modified/scripts/Direct-Cards-KR/) | 한 턴의 카드·보구 순서를 직접 정합니다. |
| [첫 턴 셔플](https://puruuun.github.io/FGA-Modified/scripts/Modified-Features-KR/#first-turn-shuffle) | 시작 조건이 부족하면 셔플 후 다시 검사합니다. |
| [하쿠노 셔플](https://puruuun.github.io/FGA-Modified/scripts/Hakuno-Shuffle-KR/) | NP를 쓰는 1스킬을 카드 조건이 맞을 때까지 반복합니다. |
| [적 배치별 타겟](https://puruuun.github.io/FGA-Modified/scripts/Enemy-Layout-Targets-KR/) | 6타겟·레이드 배치의 적을 지정합니다. |
| [영주 버튼 고정 위치 탭](https://puruuun.github.io/FGA-Modified/scripts/Command-Spell-Tap-KR/) | 영주 버튼을 화면 비율별 고정 위치로 바로 누릅니다. |
| [그랜드 서포트 예장](https://puruuun.github.io/FGA-Modified/scripts/Support-Grand-CE-KR/) | 선호 서번트 없이 예장만으로 그랜드 서포트를 고르고, 일반·보상 슬롯 예장과 인연 예장 효과를 확인합니다. 필수 예장을 정할 수 있습니다. |
| [서포트 어펜드 스킬](https://puruuun.github.io/FGA-Modified/scripts/Support-Append-Skills-KR/) | 어펜드 스킬이 레벨 10인 서포트를 고릅니다. |
| [서포트 스코어](https://puruuun.github.io/FGA-Modified/scripts/Support-Score-62-KR/) | 클래스 +62·그랜드 +16 서포트를 고릅니다. 선호 서번트 없이도 쓸 수 있고, 약하게 읽힌 +62·+16도 놓치지 않습니다. |
| [서포트 보구 레벨](https://puruuun.github.io/FGA-Modified/scripts/Support-NP-Level-KR/) | 설정한 최소 보구 레벨 이상의 서포트를 선택합니다. |
| [재림 구분](https://puruuun.github.io/FGA-Modified/scripts/Ascension-Select-KR/) | 재림이 다른 서번트를 이름+보구 그림으로 구분해 고릅니다. |
| [주간 미션 클리어](https://puruuun.github.io/FGA-Modified/scripts/Weekly-Mission-Route-KR/) | 고른 미션의 최소 AP 경로를 계산하고, 보물창고 초급을 포함해 전체 경로를 반복합니다. |
| [연속 출격 전 미션 팝업 지우기](https://puruuun.github.io/FGA-Modified/scripts/Mission-Popup-Clear-KR/) | 쌓인 미션 팝업이 웨이브·턴 표시를 가리지 않게 미리 지웁니다. |
| [티포트·스톰포드](https://puruuun.github.io/FGA-Modified/scripts/Quest-Items-KR/) | 퀘스트 시작 전에 ON/OFF를 맞춥니다. |
| [턴 제한 퇴각](https://puruuun.github.io/FGA-Modified/scripts/Turn-Limit-Retreat-KR/) | 전멸하거나 N턴에 도달하면 퇴각하고 다시 시작하며, 연속 퇴각 횟수에서 멈춥니다. |
| [인연포인트·MAX 정지](https://puruuun.github.io/FGA-Modified/scripts/Bond-Tracking-KR/) | 서버별로 실행 창에서 획득량 추적·MAX 정지·무시할 자리를 설정하면 같은 서버의 모든 퀘스트에 적용합니다. |
| [퀘스트 후 친구 신청](https://puruuun.github.io/FGA-Modified/scripts/Modified-Features-KR/#auto-friend-request) | 친구가 아닌 서포트를 쓴 뒤 친구 신청을 보냅니다. |
| [개념예장 자동 강화](https://puruuun.github.io/FGA-Modified/scripts/CE-Auto-Enhance-KR/) | 추천 선택 필터로 자동 세트를 켜고 강화를 반복합니다. |
| [스킬·어펜드 스킬 자동 강화](https://puruuun.github.io/FGA-Modified/scripts/Auto-Skill-Level-KR/) | 패널과 확인창의 레벨을 교차 확인하며, 칸마다 정한 목표 레벨까지 강화합니다. |
| [FP 소환 자동 판매](https://puruuun.github.io/FGA-Modified/scripts/FP-Auto-Sell-KR/) | 서번트칸이 가득 차면 잠금이 아닌 카드를 판매하고, 설정한 배너 위치로 돌아가 소환을 이어 갑니다. |

## 로그 수집과 계정 관리

| 기능 | 설명 |
|---|---|
| [로그 수집](https://puruuun.github.io/FGA-Modified/scripts/Gains-Tracker-KR/) | 게임 서버 응답으로 스크립트별 획득량과 스크립트 밖 변화를 기록합니다(Android 10+, KR·JP). FGA VPN·외부 앱 프록시·루트 중에서 연결 방식을 고릅니다. 계정 상태 계산은 엔진이 하며, 엔진이 없거나 멈추면 이유를 보여 줍니다. |
| [계정 대시보드](https://puruuun.github.io/FGA-Modified/scripts/Gains-Tracker-KR/#_10) | 홈의 계정 카드에서 AP, 재화, 서번트, 아이템, 편성, 퀘스트 기록, 상점, 지난 이벤트를 섹션별로 확인합니다. 서번트 모음은 인연 레벨과 레벨 안 포인트(상한이면 MAX), 클래스별 인연 합계를 보여 줍니다. 홈에는 진행 중인 이벤트와 최근 변화가 함께 보입니다. |
| [계정 변동 기록](https://puruuun.github.io/FGA-Modified/scripts/Account-Archive-KR/) | 재화·아이템·인연 등 기간별 변화를 한 차트에서 비교합니다. |
| [전투 기록 로그](https://puruuun.github.io/FGA-Modified/scripts/Battle-Log-KR/) | 끝난 전투와 스크립트 밖 변화를 종류별 최대 200개까지 저장하고, 날짜·출처·자원으로 걸러 보며, 게임 날짜별로 묶어 볼 수 있습니다. |
| [프렌드 관리](https://puruuun.github.io/FGA-Modified/scripts/Friend-Manager-KR/) | 일반·이벤트·관위 전체 편성을 확인하고 고유 편성이 6개 미만이거나 클래스별 빈자리가 있는 친구를 찾습니다. |
| [서포트 목록 필터](https://puruuun.github.io/FGA-Modified/scripts/Support-List-Filter-KR/) | 로그 수집 중 게임이 받는 서포트 목록에서 조건(서번트와 재림·의상, 예장, +62, 관위, 그랜드 +16, 그랜드 클래스 인연 합계 등)에 맞지 않는 서포트를 빼고 보여 줍니다. 선택한 스크립트의 조건이나 연결한 프로필을 자동으로 불러옵니다. 한국·일본 서버 설정은 별개입니다. |
| [Chaldea 자동 반영](https://puruuun.github.io/FGA-Modified/scripts/Chaldea-Sync-KR/) | 수집한 계정 데이터를 Shizuku·루트로 Chaldea에 자동으로 써 넣습니다. |

[← README](../README.md)
