# 캡처 C1-0: 응답 표본 녹화 (설계 0027)

- 설계: [0027 로그 수집(캡처)의 Rust 전환](../design/0027-capture-rust.md) C1-0, 추적 이슈 #879
- 방법: PC 녹화(소유자 결정, 2026-12-05). 절차의 출처는 #132의 2026-10-31 KR, 2026-11-04 1회용 CA, 2026-11-08 JP 루트 기록입니다.
- 표본은 `build/captures/c1/`에만 둡니다. 계정 데이터가 들어 있어 절대 커밋하지 않습니다(0025 D-16). 이 문서에는 개수만 적습니다.

## 원칙

- 저장하는 것은 게임 서버(KR `yfgo-game.netmarble.com`, JP `game.fate-go.jp`) 응답의 본문뿐입니다.
  - 본문은 **압축된 원본 바이트 그대로** `Content-Encoding`과 함께 저장합니다.
  - 요청, 요청 헤더, flow 파일은 남기지 않습니다.
  - 다른 호스트는 풀지 않고 그대로 통과시킵니다(`--allow-hosts`).
- 게임 조작은 소유자만 합니다. 설계자는 PC 쪽 녹화와 에뮬레이터 설정만 맡습니다.
- 에뮬레이터의 프록시와 인증서를 바꾸는 날마다 소유자에게 먼저 확인받습니다. 끝나면 이 문서의 "되돌리기"를 모두 합니다.
- 녹화하는 동안 FGA 캡처는 끕니다. 켜 두면 FGA의 VPN이나 루트 리다이렉트가 PC 프록시와 겹칩니다.
- 시리얼은 바뀝니다. 그날 `adb devices -l`이 보여 주는 값을 쓰고, 기록에 남깁니다.

## 도구 (로컬, git 무시)

- `build/captures/c1_raw.py`: mitmdump 애드온(환경 변수 `C1_OUT`에 저장 폴더). 같은 파일로 옛 `.flow` 파일에서 원본 응답을 뽑을 수도 있습니다(`py -3 c1_raw.py <파일.flow> <폴더>`).
  - 응답 하나마다 `<번호>-<경로>.body`(원본 바이트)와 `<번호>-<경로>.meta.json`(서버, 경로, 상태, `Content-Encoding`, `Content-Type`, 바이트 수, 시각)을 씁니다.
- mitmproxy는 사용자 설치본입니다. `py -3 -c "from mitmproxy.tools.main import mitmdump; mitmdump()" …`로 띄우고 `-I`는 주지 않습니다.
- 1회용 CA. CA 키는 처음부터 저장하지 않았고, 서명된 인증서(leaf)는 게임 호스트 하나만 덮습니다.
  - KR: `build/captures/fga-ca-single/` (`leaf.pem`, 2031-11-03까지)
  - JP: `build/captures/jp-ca-test/` (`leaf.pem`과 CA `65f25737.0`, 2027-11-07까지)
- 아래 명령은 Git Bash에서 저장소 루트를 기준으로 씁니다.

## KR (BlueStacks)

준비:
1. 소유자가 BlueStacks를 켜고, FGA 캡처를 끄고, 게임을 종료해 둡니다.
2. `adb devices -l`로 시리얼을 확인합니다.
3. 소유자가 설정 → 보안 → 신뢰할 수 있는 자격 증명 → 사용자 탭에서 FGA 캡처 CA(1회용)를 확인합니다.
   - 없으면 `build/captures/fga-ca-single/fga-capture-ca.cer`를 기기의 Download 폴더에 넣고, 소유자가 "CA 인증서"로 설치합니다.

녹화:
```bash
C1_OUT=build/captures/c1/KR/<날짜> py -3 -c "from mitmproxy.tools.main import mitmdump; mitmdump()" \
  --set confdir=build/captures/mitm-throwaway \
  --certs 'yfgo-game.netmarble.com=build/captures/fga-ca-single/leaf.pem' \
  --allow-hosts 'yfgo-game\.netmarble\.com' \
  --listen-host 127.0.0.1 --listen-port 8081 -s build/captures/c1_raw.py
adb -s <시리얼> shell settings put global http_proxy 10.0.2.2:8081
```
- `10.0.2.2`는 BlueStacks 안에서 본 PC입니다. 그래서 프록시는 PC의 `127.0.0.1`에서만 듣습니다.
- `confdir`의 CA는 다른 호스트용 자리일 뿐이고, 어디에도 설치하지 않습니다.
- 소유자가 게임을 시작하고 아래 목록대로 플레이합니다. mitmdump 화면에 `[c1]` 줄이 응답마다 찍힙니다.

되돌리기:
```bash
adb -s <시리얼> shell settings put global http_proxy :0
```
- 그다음 mitmdump를 끕니다. 프록시를 되돌리기 전에 mitmdump가 꺼지면 게임이 통신하지 못합니다.

## JP (MuMu, 루트)

준비:
1. 소유자가 MuMu를 켜고(루트 스위치 켜짐), FGA 캡처를 끄고, 게임을 종료해 둡니다.
2. `adb devices -l`로 시리얼을 확인합니다.
3. CA를 시스템 저장소에 임시로 넣습니다. Android 14 이상의 방법입니다.
   - tmpfs 위에 기존 인증서와 우리 CA를 모읍니다.
   - zygote, zygote64와 그 자식 앱의 마운트 공간에 bind mount합니다.
   - 재부팅하면 사라집니다.
   ```bash
   adb -s <시리얼> push build/captures/jp-ca-test/65f25737.0 /data/local/tmp/65f25737.0
   adb -s <시리얼> push build/captures/jp-inject.sh /data/local/tmp/jp-inject.sh
   adb -s <시리얼> shell su -c 'sh /data/local/tmp/jp-inject.sh'
   ```
   - 확인: 마지막 줄들에 `65f25737.0`이 보이고, 인증서 수가 주입 전보다 하나 많습니다(2026-11-08에는 145 → 146).

녹화:
```bash
adb -s <시리얼> reverse tcp:8082 tcp:8082
C1_OUT=build/captures/c1/JP/<날짜> py -3 -c "from mitmproxy.tools.main import mitmdump; mitmdump()" \
  --set confdir=build/captures/mitm-throwaway \
  --certs 'game.fate-go.jp=build/captures/jp-ca-test/leaf.pem' \
  --allow-hosts 'game\.fate-go\.jp' \
  --listen-host 127.0.0.1 --listen-port 8082 -s build/captures/c1_raw.py
adb -s <시리얼> shell settings put global http_proxy 127.0.0.1:8082
```
- 소유자가 게임을 **새로** 시작합니다(주입 뒤에 시작한 앱만 CA를 봅니다). 그다음 아래 목록대로 플레이합니다.
- 주의: `--ignore-hosts`의 부정 정규식은 IP 형태에도 걸려 게임 호스트를 그냥 통과시킵니다. 반드시 `--allow-hosts`를 씁니다.

되돌리기:
```bash
adb -s <시리얼> shell settings delete global http_proxy
adb -s <시리얼> reverse --remove tcp:8082
adb -s <시리얼> shell su -c 'rm -f /data/local/tmp/65f25737.0 /data/local/tmp/jp-inject.sh'
```
- 그다음 mitmdump를 끕니다.
- 소유자가 MuMu를 재부팅해 주입한 CA를 없앱니다.

## 녹화 목록 (KR, JP 각각)

- 로그인 2회 이상. 날이 바뀐 첫 로그인(04:00 이후)을 포함합니다.
- 홈.
- 친구 목록(`friend/top`).
- 서포트 목록(`follower/list`) 3회 이상.
- 전투 5판 이상(`battle/setup`, `battle/result`). 일반 퀘스트, 드롭이 있는 판, 인연이 오르는 판, 이벤트 퀘스트를 포함합니다.
- 선물함 목록과 받기.
- 사과, 성정석, 아이템이나 포인트를 쓰는 동작(AP 회복, 상점 구매, 프렌드 포인트 소환)은 목록에 넣지 않습니다. 평소에 할 때 나오면 함께 담깁니다.

## 표본 수

옛 flow 파일에서 되살린 KR 원본 응답(2026-12-05, `c1_raw.py`로 추출). 모두 `deflate`입니다.

| 출처 | 응답 | 로그인 | 홈 | `friend/top` | `follower/list` | `battle/setup` | `battle/result` | 선물함 목록/받기 | 그 밖 |
|---|---|---|---|---|---|---|---|---|---|
| `kr-20261031.flow` | 31 | 2 | 1 | 0 | 2 | 1 | 1 | 1/1 | `battle/resume` 1, `shop/Verify` 1, 결제 반영 2, 게임 데이터와 계정 서비스 |
| `fga-ca-b-test-20261104.flow` | 21 | 1 | 1 | 0 | 0 | 0 | 0 | 0/0 | `shop/Verify` 1, 결제 반영 1, 게임 데이터와 계정 서비스 |
| `fga-ca-single-test-20261104.flow` | 15 | 1 | 1 | 0 | 0 | 0 | 0 | 1/0 | `shop/Verify` 1, 결제 반영 1, 게임 데이터와 계정 서비스 |

- JP는 flow 파일이 남아 있지 않아 되살린 것이 없습니다.
- 새 녹화는 날짜마다 여기에 줄을 더합니다(서버, 날짜, 시리얼과 기종, 개수).
