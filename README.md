# FGA(mod)

[![Main CI](https://github.com/puruuun/FGA-Modified/actions/workflows/main-ci.yml/badge.svg?event=pull_request)](https://github.com/puruuun/FGA-Modified/actions/workflows/main-ci.yml?query=event%3Apull_request)

[한국어](README.md) | [English](README.en.md) | [日本語](README.ja.md)

FGA(mod)는 [Fate/Grand Automata(FGA)](https://github.com/Fate-Grand-Automata/FGA)를 기반으로 전투 자동화를 확장하고 로그 수집과 계정 관리 기능을 더한 수정판입니다. 원본 FGA의 새 기능과 버그 수정도 꾸준히 반영합니다.

KR(한국)·JP(일본) 서버에 한정해 테스트했습니다. 다른 서버의 동작은 확인하지 않았습니다.

- **앱 설치** — Android 7 이상 ARM 기기(`arm64-v8a` / `armeabi-v7a`)를 지원합니다. 기존 수정판을 사용 중이라면 그대로 업데이트할 수 있습니다.
- **앱 내 업데이트** — Android 9부터 지원합니다. Android 9~11에서는 설치 확인이 필요하고, Android 12 이상에서는 자동 설치가 가능합니다. Android 7·8에서는 릴리스 페이지가 열립니다.
- **로그 수집** — 계정 대시보드와 프렌드 관리를 포함해 Android 10 이상에서 지원합니다. 공식 JP 서버에서 로그를 수집하려면 루트 권한이 필요합니다.

**📖 [사용 설명서 사이트](https://puruuun.github.io/FGA-Modified/)** — 기능별 사용법을 정리했습니다.

<details>
<summary><strong>추가·수정된 기능</strong></summary>

### 편의 기능

| 기능 | 설명 |
|---|---|
| [앱 안에서 업데이트](wiki/scripts/Modified-Features-KR.md) | 새 정규 릴리스를 앱 안에서 받아 SHA-256·패키지·버전·서명을 확인한 뒤 설치합니다(Android 9+). 자동 업데이트는 FGA·스크립트·로그 수집·게임을 쓰지 않을 때만 설치합니다. 설정은 옵션 → 고급 → 업데이트 설정에 있습니다. |
| [워크스루](wiki/scripts/Event-Progress-KR.md) | 진행 중인 이벤트의 미션 순서와 횟수, 포인트 진행을 보여 줍니다. 룰렛은 지금 상자 회차와 남은 상품, 가진 코인으로 갈 수 있는 총 진행 상황을 보여 줍니다. 게임은 조작하지 않습니다. |
| [홈 화면 위젯](wiki/scripts/Widgets-KR.md) | 서비스 시작·중지 위젯과 계정별 AP 위젯을 둡니다. 기본은 시스템 테마를 따릅니다. |
| [오토 스킬 폴더](wiki/scripts/Battle-Config-Folders-KR.md) | 배틀 설정을 폴더 상자로 묶어 목록과 런처에서 접고 폅니다. |
| [FGA 스크립트 관리](wiki/scripts/Script-Management-KR.md) | 오토 스킬 스크립트와 서포트 이미지를 한 화면에서 가져오고 골라서 내보냅니다. |
| [원본 FGA 데이터 가져오기](wiki/scripts/Original-FGA-Import-KR.md) | 원본 FGA의 스크립트·서포트 이미지를 가져옵니다. |
| [Chaldea 링크로 커맨드 입력](wiki/scripts/Chaldea-Import-KR.md) | 공유 링크의 전투 행동을 커맨드로 변환하고, 퀘스트의 웨이브 수로 웨이브와 턴을 나눕니다. |
| [서번트 번호 이미지 생성](wiki/scripts/Servant-Number-Portraits-KR.md) | 도감 번호·이름으로 서포트 이미지를 만들어 저장하고, 선호 서번트·예장 선택창에서 바로 받거나 길게 눌러 지웁니다. |
| [게임 영역](wiki/scripts/Game-Area-Preview-KR.md) | 분할 화면의 게임 영역을 미리 보며 맞추고, 스크린샷으로 자동 맞춤합니다. |
| [추가 기능 미세 조정](wiki/scripts/Added-Features-Fine-Tune-KR.md) | 수정판 기능의 대기 시간과 인식 유사도를 구역별로 조정합니다. |

### 오토 스킬·주회·강화

| 기능 | 설명 |
|---|---|
| [커맨드 카드 판독 후 조건별 커맨드 분기](wiki/scripts/Card-Count-Start-KR.md) | 조건 전 커맨드를 실행한 뒤, 판단 시점 전열 자리(1·2·3번)의 카드 수 조건(이상·이하, AND/OR)을 위에서부터 확인해 먼저 맞는 조건의 커맨드를 실행합니다. 조건 수에 제한이 없고, 조건마다 카드 우선순위를 둡니다. 건너뛴 N번째 턴에 간드로 스턴할 수 있습니다. |
| [카드 우선순위 확장](wiki/scripts/Card-Priority-KR.md) | 최대 10개 항목, 웨이브·턴 구분, 서번트 방식을 지원하고, 방식과 서번트 우선순위를 항목마다 정합니다. 마이티·색 체인을 만드는 체인 우선순위와 아오코 카드 변화 감지를 켤 수 있습니다. |
| [공격 순서 직접 지정](wiki/scripts/Direct-Cards-KR.md) | 한 턴의 카드·보구 순서를 직접 정합니다. |
| [첫 턴 셔플](wiki/scripts/Modified-Features-KR.md#first-turn-shuffle) | 시작 조건이 부족하면 셔플 후 다시 검사합니다. |
| [하쿠노 셔플](wiki/scripts/Hakuno-Shuffle-KR.md) | NP를 쓰는 1스킬을 카드 조건이 맞을 때까지 반복합니다. |
| [적 배치별 타겟](wiki/scripts/Enemy-Layout-Targets-KR.md) | 6타겟·레이드 배치의 적을 지정합니다. |
| [영주 버튼 고정 위치 탭](wiki/scripts/Command-Spell-Tap-KR.md) | 영주 버튼을 화면 비율별 고정 위치로 바로 누릅니다. |
| [그랜드 서포트 예장](wiki/scripts/Support-Grand-CE-KR.md) | 선호 서번트 없이 예장만으로 그랜드 서포트를 고르고, 일반·보상 슬롯 예장과 인연 예장 효과를 확인합니다. 필수 예장을 정할 수 있습니다. |
| [서포트 어펜드 스킬](wiki/scripts/Support-Append-Skills-KR.md) | 어펜드 스킬이 레벨 10인 서포트를 고릅니다. |
| [서포트 스코어](wiki/scripts/Support-Score-62-KR.md) | 클래스 +62·그랜드 +16 서포트를 고릅니다. 선호 서번트 없이도 쓸 수 있고, 약하게 읽힌 +62·+16도 놓치지 않습니다. |
| [서포트 보구 레벨](wiki/scripts/Support-NP-Level-KR.md) | 설정한 최소 보구 레벨 이상의 서포트를 선택합니다. |
| [재림 구분](wiki/scripts/Ascension-Select-KR.md) | 재림이 다른 서번트를 이름+보구 그림으로 구분해 고릅니다. |
| [주간 미션 클리어](wiki/scripts/Weekly-Mission-Route-KR.md) | 고른 미션의 최소 AP 경로를 계산하고, 보물창고 초급을 포함해 전체 경로를 반복합니다. |
| [연속 출격 전 미션 팝업 지우기](wiki/scripts/Mission-Popup-Clear-KR.md) | 쌓인 미션 팝업이 웨이브·턴 표시를 가리지 않게 미리 지웁니다. |
| [티포트·스톰포드](wiki/scripts/Quest-Items-KR.md) | 퀘스트 시작 전에 ON/OFF를 맞춥니다. |
| [턴 제한 퇴각](wiki/scripts/Turn-Limit-Retreat-KR.md) | 전멸하거나 N턴에 도달하면 퇴각하고 다시 시작하며, 연속 퇴각 횟수에서 멈춥니다. |
| [인연포인트·MAX 정지](wiki/scripts/Bond-Tracking-KR.md) | 획득 인연포인트를 합산하고 MAX가 되면 멈춥니다. |
| [퀘스트 후 친구 신청](wiki/scripts/Modified-Features-KR.md#auto-friend-request) | 친구가 아닌 서포트를 쓴 뒤 친구 신청을 보냅니다. |
| [개념예장 자동 강화](wiki/scripts/CE-Auto-Enhance-KR.md) | 추천 선택 필터로 자동 세트를 켜고 강화를 반복합니다. |
| [스킬·어펜드 스킬 자동 강화](wiki/scripts/Auto-Skill-Level-KR.md) | 패널과 확인창의 레벨을 교차 확인하며, 칸마다 정한 목표 레벨까지 강화합니다. |
| [FP 소환 자동 판매](wiki/scripts/FP-Auto-Sell-KR.md) | 서번트칸이 가득 차면 잠금이 아닌 카드를 판매하고, 설정한 배너 위치로 돌아가 소환을 이어 갑니다. |

### 로그 수집과 계정 관리

| 기능 | 설명 |
|---|---|
| [로그 수집](wiki/scripts/Gains-Tracker-KR.md) | 게임 서버 응답으로 스크립트별 획득량과 스크립트 밖 변화를 기록합니다(Android 10+, KR·JP). FGA VPN·외부 앱 프록시·루트 중에서 연결 방식을 고릅니다. 계정 상태 계산은 엔진이 하며, 엔진이 없거나 멈추면 이유를 보여 줍니다. |
| [계정 대시보드](wiki/scripts/Gains-Tracker-KR.md#계정-대시보드) | 홈의 계정 카드에서 AP, 재화, 서번트, 아이템, 편성, 퀘스트 기록, 상점, 지난 이벤트를 섹션별로 확인합니다. 서번트 모음은 인연 레벨과 레벨 안 포인트(상한이면 MAX), 클래스별 인연 합계를 보여 줍니다. 홈에는 진행 중인 이벤트와 최근 변화가 함께 보입니다. |
| [전투 기록 로그](wiki/scripts/Battle-Log-KR.md) | 끝난 전투와 스크립트 밖 변화를 종류별 최대 200개까지 저장하고, 날짜·출처·자원으로 걸러 보며, 게임 날짜별로 묶어 볼 수 있습니다. |
| [프렌드 관리](wiki/scripts/Friend-Manager-KR.md) | 친구 목록의 편성 서번트·예장을 모아 보고 조건으로 거릅니다. |
| [서포트 목록 필터](wiki/scripts/Support-List-Filter-KR.md) | 로그 수집 중 게임이 받는 서포트 목록에서 조건(서번트와 재림·의상, 예장, +62, 관위, 그랜드 +16, 그랜드 클래스 인연 합계 등)에 맞지 않는 서포트를 빼고 보여 줍니다. |
| [Chaldea 자동 반영](wiki/scripts/Chaldea-Sync-KR.md) | 수집한 계정 데이터를 Shizuku·루트로 Chaldea에 자동으로 써 넣습니다. |

</details>

## 다운로드·업데이트

**정규판 1.8.7** — 커맨드 카드를 읽은 뒤 조건별로 커맨드를 나누는 기능(조건 전 커맨드, 조건 여러 개, 이상·이하)을 넣고, 홈과 워크스루를 개편했습니다. 홈은 FGA 화면이 보일 때만 계정 기록을 읽습니다. 앱 안에서 업데이트를 받아 확인한 뒤 설치하고, FGA를 쓰지 않을 때 자동으로 설치합니다. [변경 사항](wiki/releases/1.8.7-KR.md).

| 배포판 | APK | Obtainium |
|---|---|---|
| **정규판 FGA(mod)** | [최신 정규판](https://github.com/puruuun/FGA-Modified/releases/latest) | [정규판 추가](https://apps.obtainium.imranr.dev/redirect?r=obtainium%3A%2F%2Fapp%2F%257B%2522id%2522%253A%2522io.github.fate_grand_automata.cardcount%2522%252C%2522url%2522%253A%2522https%253A%252F%252Fgithub.com%252Fpuruuun%252FFGA-Modified%2522%252C%2522author%2522%253A%2522puruuun%2522%252C%2522name%2522%253A%2522FGA%2528mod%2529%2522%252C%2522additionalSettings%2522%253A%2522%257B%255C%2522includePrereleases%255C%2522%253Afalse%252C%255C%2522apkFilterRegEx%255C%2522%253A%255C%2522%255EFGA-mod-.%252A-arm%255C%255C%255C%255C.apk%2524%255C%2522%257D%2522%257D) |

Obtainium은 정규판만 제공합니다. [정규판 설정 파일](obtainium.json)을 가져와 등록할 수 있습니다. 개발 베타 APK는 컴퓨터에 저장하거나 블루스택에 직접 설치합니다.

## 후원

FGA(mod)가 도움이 되었다면 [Ko-fi](https://ko-fi.com/puruuun)에서 후원해 주세요.

<a href="https://ko-fi.com/puruuun"><img height="36" src="https://storage.ko-fi.com/cdn/kofi2.png?v=6" alt="Buy Me a Coffee at ko-fi.com"></a>

## 원본 및 라이선스

[원본 저장소](https://github.com/Fate-Grand-Automata/FGA) · [원본 사용 안내](https://github.com/Fate-Grand-Automata/FGA/wiki) · [MIT 라이선스](LICENSE)

수정 기준: 공식 FGA v3094 ([기준 커밋](https://github.com/Fate-Grand-Automata/FGA/commit/972ff4c3469a2122da49054bb7210c29f15aa994)). 원본 개발팀의 저작권 고지를 유지합니다. 추가·수정한 부분의 저작권은 puruuun에게 있으며, 같은 MIT 라이선스로 배포합니다.

참조: Chaldea 링크로 커맨드 입력의 변환 규칙은 [Unic31/fgo-converter](https://github.com/Unic31/fgo-converter)(커밋 `c4b6571`)의 변환 로직을 참조해 Kotlin으로 옮겼습니다.
