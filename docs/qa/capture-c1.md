# 캡처 C1-0: 응답 표본 녹화 (설계 0027)

- 설계: [0027 로그 수집(캡처)의 Rust 전환](../design/0027-capture-rust.md) C1-0, 추적 이슈 #879
- 방법: PC 녹화(소유자 결정, 2026-12-05). 절차의 출처는 #132의 2026-10-31 KR, 2026-11-04 1회용 CA, 2026-11-08 JP 루트 기록입니다.
- 기기: KR과 JP 모두 MuMu(루트)입니다.
  - BlueStacks는 Android 7이라 기기 안에서 인증서를 설치할 수 없어 쓰지 않습니다(소유자, 2026-12-05).
  - 응답은 게임 서버가 만들기 때문에 기기가 달라도 내용은 같습니다.
- 표본은 `build/captures/c1/`에만 둡니다. 계정 데이터가 들어 있어 절대 커밋하지 않습니다(0025 D-16). 이 문서에는 개수만 적습니다.

## 원칙

- 저장하는 것은 게임 서버(KR `yfgo-game.netmarble.com`, JP `game.fate-go.jp`) 응답의 본문뿐입니다.
  - 본문은 **압축된 원본 바이트 그대로** `Content-Encoding`과 함께 저장합니다.
  - 요청, 요청 헤더, flow 파일은 남기지 않습니다. 주소의 쿼리(`_userId` 등)도 파일 이름에 넣지 않습니다.
  - 다른 호스트는 풀지 않고 그대로 통과시킵니다(`--allow-hosts`).
- 게임 조작은 소유자만 합니다. 설계자는 PC 쪽 녹화와 에뮬레이터 설정만 맡습니다.
- 에뮬레이터의 프록시와 인증서를 바꾸는 날마다 소유자에게 먼저 확인받고, 끝나면 이 문서의 "되돌리기"를 모두 합니다.
- MuMu를 쓰기 전과 되돌린 뒤에는 Kotlin 플래너에게 알립니다. 그동안 그 기기에서 기기 QA나 설치를 하지 않게 하기 위해서입니다.
- 녹화하는 동안 FGA 캡처는 끕니다. 켜 두면 FGA의 VPN이나 루트 리다이렉트가 PC 프록시와 겹칩니다.
- 시리얼은 바뀝니다. 그날 `adb devices -l`이 보여 주는 값을 쓰고, 기록에 남깁니다.

## 도구 (로컬, git 무시)

- `build/captures/c1_raw.py`: mitmdump 애드온입니다.
  - 환경 변수 `C1_OUT`을 기준 폴더로 받아 `<기준>/<KR|JP>/<yyyymmdd>/`에 씁니다.
  - 응답 하나마다 `<번호>-<경로>.body`(원본 바이트)와 `<번호>-<경로>.meta.json`(서버, 경로, 상태, `Content-Encoding`, `Content-Type`, 바이트 수, 시각)을 씁니다.
  - `<기준>/STOP` 파일을 만들면 2초 안에 스스로 꺼집니다. 프로세스를 강제로 끄지 않기 위해서입니다.
  - 옛 `.flow` 파일에서 원본 응답을 뽑을 수도 있습니다: `py -3 c1_raw.py <파일.flow> <폴더>`.
- `build/captures/c1-inject.sh`: `/data/local/tmp/c1ca/*.0`의 CA를 모두 시스템 저장소에 임시로 넣습니다. `jp-inject.sh`와 같은 방법이고, CA를 여러 개 받습니다.
- mitmproxy는 사용자 설치본입니다. `py -3 -c "from mitmproxy.tools.main import mitmdump; mitmdump()" …`로 띄우고 `-I`는 주지 않습니다.
- 1회용 CA. CA 키는 처음부터 저장하지 않았고, 서명된 인증서(leaf)는 게임 호스트 하나만 덮습니다.
  - KR: `build/captures/fga-ca-single/` (`leaf.pem`, CA `2c9bb32b.0`, 2031-11-03까지). `2c9bb32b.0`은 2026-12-05에 같은 폴더의 `fga-capture-ca.cer`를 PEM으로 바꿔 만들었습니다.
  - JP: `build/captures/jp-ca-test/` (`leaf.pem`, CA `65f25737.0`, 2027-11-07까지)
- 아래 명령은 Git Bash에서 `build/captures/`를 기준으로 씁니다. `/data/...` 경로가 바뀌지 않게 `export MSYS_NO_PATHCONV=1`을 먼저 둡니다.

## 절차 (MuMu, KR과 JP 함께)

준비:
1. 소유자가 MuMu를 켜고(루트 스위치 켜짐), FGA 캡처를 끄고, KR과 JP 게임을 모두 종료해 둡니다.
2. `adb devices -l`로 시리얼을 확인하고, `pidof com.netmarble.fgok`와 `pidof com.aniplex.fategrandorder`가 비어 있는지 봅니다.
3. CA 두 개를 넣습니다. 재부팅하면 사라집니다.
   ```bash
   adb -s <시리얼> shell mkdir -p /data/local/tmp/c1ca
   adb -s <시리얼> push fga-ca-single/2c9bb32b.0 /data/local/tmp/c1ca/2c9bb32b.0
   adb -s <시리얼> push jp-ca-test/65f25737.0 /data/local/tmp/c1ca/65f25737.0
   adb -s <시리얼> push c1-inject.sh /data/local/tmp/c1-inject.sh
   adb -s <시리얼> shell su -c 'sh /data/local/tmp/c1-inject.sh'
   ```
   - 확인: `system=`이 주입 전보다 2 많고, 두 CA 모두 `zygote64=1`입니다.

녹화:
```bash
C1_OUT=c1 py -3 -c "from mitmproxy.tools.main import mitmdump; mitmdump()" \
  --set confdir=mitm-throwaway \
  --certs 'yfgo-game.netmarble.com=fga-ca-single/leaf.pem' \
  --certs 'game.fate-go.jp=jp-ca-test/leaf.pem' \
  --allow-hosts 'yfgo-game\.netmarble\.com' --allow-hosts 'game\.fate-go\.jp' \
  --listen-host 127.0.0.1 --listen-port 8082 -s c1_raw.py
adb -s <시리얼> reverse tcp:8082 tcp:8082
adb -s <시리얼> shell settings put global http_proxy 127.0.0.1:8082
```
- mitmdump는 백그라운드로 띄우고, `HTTP(S) proxy listening at 127.0.0.1:8082`가 찍힌 뒤에 프록시를 돌립니다.
- `confdir`의 CA는 다른 호스트용 자리일 뿐이고, 어디에도 설치하지 않습니다.
- 주의: `--ignore-hosts`의 부정 정규식은 IP 형태에도 걸려 게임 호스트를 그냥 통과시킵니다. 반드시 `--allow-hosts`를 씁니다.
- 소유자가 게임을 **새로** 시작하고(주입 뒤에 시작한 앱만 CA를 봅니다), 아래 목록대로 플레이합니다. 한 번에 한 게임씩 합니다.

되돌리기:
```bash
adb -s <시리얼> shell settings delete global http_proxy
adb -s <시리얼> reverse --remove tcp:8082
adb -s <시리얼> shell su -c 'rm -rf /data/local/tmp/c1ca /data/local/tmp/c1-inject.sh'
touch c1/STOP
```
- 프록시를 먼저 되돌리고 mitmdump를 끕니다. 반대로 하면 게임이 통신하지 못합니다.
- 소유자가 MuMu를 재부팅해 주입한 CA를 없앱니다.
- `/data/local/tmp`의 다른 파일(FGA의 `fga_cap_watchdog*.sh` 등)과 사용자 인증서는 건드리지 않습니다.

## 녹화 목록 (KR, JP 각각)

- 로그인 2회 이상. 날이 바뀐 첫 로그인(04:00 이후)을 포함합니다.
- 홈.
- 친구 목록(`friend/top`).
- 서포트 목록(`follower/list`) 3회 이상.
- 전투 5판 이상(`battle/setup`, `battle/result`). 일반 퀘스트, 드롭이 있는 판, 인연이 오르는 판, 이벤트 퀘스트를 포함합니다.
- 선물함 목록과 받기.
- 사과, 성정석, 아이템이나 포인트를 쓰는 동작(AP 회복, 상점 구매, 프렌드 포인트 소환)은 목록에 넣지 않습니다. 평소에 할 때 나오면 함께 담깁니다.

## 녹화 기록

### 2026-12-05 1차 (MuMu `emulator-5556`, SM_A528B, Android 15)

- KR `com.netmarble.fgok` 8.1.0, JP `com.aniplex.fategrandorder` 2.141.1.
- 14:49 주입(`system=147`, 두 CA `zygote64=1`), 소유자 플레이 뒤 모두 되돌림(`http_proxy` null, `adb reverse` 없음, 임시 파일 삭제, 녹화 프로그램 `STOP`으로 정상 종료). MuMu 재부팅은 소유자.
- KR 46개, JP 19개. 상태 200 응답은 모두 `deflate`이고, 압축을 풀면 JSON입니다.
- JP `gamedata/top` 2개는 본문이 빈 303입니다.
- 녹화 프로그램 기록에는 처음 몇 초 동안 PC가 일부 게임 밖 호스트의 이름을 풀지 못한 줄(`getaddrinfo failed`)이 있습니다. 2026-11-08과 같은 현상이고 게임은 정상이었습니다.

### 표본 수

| 출처 | 응답 | 로그인 | 홈 | `friend/top` | `follower/list` | `battle/setup` | `battle/result` | 선물함 목록/받기 | 그 밖 |
|---|---|---|---|---|---|---|---|---|---|
| KR `kr-20261031.flow` (되살림) | 31 | 2 | 1 | 0 | 2 | 1 | 1 | 1/1 | `battle/resume` 1, `shop/Verify` 1, 결제 반영 2, 게임 데이터와 계정 서비스 |
| KR `fga-ca-b-test-20261104.flow` (되살림) | 21 | 1 | 1 | 0 | 0 | 0 | 0 | 0/0 | `shop/Verify` 1, 결제 반영 1, 게임 데이터와 계정 서비스 |
| KR `fga-ca-single-test-20261104.flow` (되살림) | 15 | 1 | 1 | 0 | 0 | 0 | 0 | 1/0 | `shop/Verify` 1, 결제 반영 1, 게임 데이터와 계정 서비스 |
| KR 2026-12-05 | 46 | 1 | 3 | 2 | 2 | 2 | 2 | 3/3 | `gacha/draw` 1, `card/combine` 1, `userformation/Setup` 1, `shop/Verify` 1, 결제 반영 2, 게임 데이터 3, 계정 서비스 19 |
| JP 2026-12-05 | 19 | 1 | 2 | 1 | 1 | 1 | 1 | 1/0 | `shop/purchase` 4, `item/recover` 1, `eventDeck/setup` 1, `card/combine` 1, 결제 반영 2, `gamedata/top` 303 2 |

- 옛 flow 파일에서 되살린 것은 `c1_raw.py`로 2026-12-05에 추출했습니다. JP는 flow 파일이 남아 있지 않습니다.
- KR 합계는 로그인 5, `friend/top` 2, `follower/list` 4, 전투 3판, 선물함 받기 4입니다.

### 목록 대비 남은 것

- KR: 전투 2판 이상. 날이 바뀐 첫 로그인이 표본에 있는지는 확인하지 못했습니다.
- JP: 로그인 1회 이상(날이 바뀐 첫 로그인 포함), `follower/list` 2회 이상, 전투 4판 이상, 선물함 받기.

### 표본에서 알게 된 것

- **KR과 JP 모두 게임 응답을 zlib 머리 없는 raw deflate(RFC 1951)로 보냅니다.** 1차 녹화의 압축 응답 63개(KR 46, JP 17)가 전부 그렇습니다. `BodyDecoder`의 "zlib 실패 → raw" 경로가 두 서버 모두의 실제 경로입니다. C1-2의 압축 해제 테스트는 이 경우를 중심에 둡니다.
- 가장 큰 응답:
  - KR `gamedata/top`: 13,749,706 바이트, 풀면 18,151,937 바이트.
  - JP `friend/top`: 1,073,711 바이트, 풀면 13,360,568 바이트.
  - KR `friend/top`: 529,878 바이트, 풀면 7,856,451 바이트.
  - 모두 32 MB 한도 안입니다. KR `gamedata/top`이 한도의 약 54%입니다.
