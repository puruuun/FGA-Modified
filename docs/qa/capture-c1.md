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
adb -s <시리얼> shell settings put global http_proxy :0
for k in global_http_proxy_host global_http_proxy_port global_http_proxy_exclusion_list global_proxy_pac_url; do
  adb -s <시리얼> shell settings delete global $k
done
adb -s <시리얼> shell 'settings get global http_proxy; settings get global global_http_proxy_host; settings get global global_http_proxy_port'
adb -s <시리얼> reverse --remove tcp:8082
adb -s <시리얼> shell su -c 'rm -rf /data/local/tmp/c1ca /data/local/tmp/c1-inject.sh'
touch c1/STOP
```
- 프록시를 먼저 되돌리고 mitmdump를 끕니다. 반대로 하면 게임이 통신하지 못합니다.
- 확인값은 `http_proxy`가 `:0`(또는 `null`), host와 port가 `null`입니다.
- `http_proxy`만 지우면 안 됩니다. 남은 `global_http_proxy_host`/`_port`가 재부팅 때 다시 프록시가 되어 모든 앱의 인터넷이 끊깁니다. 1차 녹화 뒤 실제로 그랬습니다(2026-12-07, `docs/agents/devices-and-safety.md`).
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
- 되돌릴 때 `http_proxy`만 지웠습니다. 남은 host와 port 때문에 2026-12-07에 MuMu가 재부팅되자 인터넷이 끊겼고, 같은 날 Kotlin 플래너가 소유자 허락을 받아 지웠습니다. 위 "되돌리기"는 그 뒤에 고친 것입니다.

### 2026-12-07 2차 (MuMu `127.0.0.1:16416`, SM_A528B, Android 15)

- 목적은 날이 바뀐 첫 로그인(04:00 이후)과 1차 뒤 남은 표본입니다.
- MuMu를 켰을 때 `adb devices -l`에 기기가 없어서 `adb connect 127.0.0.1:16416`으로 붙였습니다.
- 주입 전 상태: 두 게임 모두 꺼져 있었고, `http_proxy` `:0`, 시스템 CA 145개, FGA 리다이렉트와 감시 프로세스 없음.
- 04:13 주입(`system=147`, 두 CA `zygote64=1`). 소유자가 JP, KR 순서로 각각 새로 시작해 날이 바뀐 첫 로그인부터 플레이했습니다.
- 되돌림: 고친 "되돌리기" 순서대로 했습니다. 확인값은 `http_proxy` `:0`, host와 port `null`이었고, `adb reverse` 없음, 임시 파일 삭제, `STOP`으로 정상 종료했습니다. 소유자가 재부팅한 뒤 시스템 CA 145개, 주입한 CA 없음을 확인했습니다.
- KR 22개, JP 27개. 상태 200 응답은 모두 `deflate`(raw)입니다.
- JP `gamedata/top` 4개는 1차처럼 본문이 빈 303입니다.
- 이름 풀이 실패 줄 135개는 1차와 같은 현상이고, 게임 서버 연결에는 없었습니다.
- 소유자 결정(2026-12-07): 전투가 서버마다 목록보다 1판씩 모자라지만 더 녹화하지 않습니다. 해석기는 전투 응답을 경로별로 같게 다루고, 부족한 것이 드러나면 그 종류만 다시 받습니다.

### 표본 수

| 출처 | 응답 | 로그인 | 홈 | `friend/top` | `follower/list` | `battle/setup` | `battle/result` | 선물함 목록/받기 | 그 밖 |
|---|---|---|---|---|---|---|---|---|---|
| KR `kr-20261031.flow` (되살림) | 31 | 2 | 1 | 0 | 2 | 1 | 1 | 1/1 | `battle/resume` 1, `shop/Verify` 1, 결제 반영 2, 게임 데이터와 계정 서비스 |
| KR `fga-ca-b-test-20261104.flow` (되살림) | 21 | 1 | 1 | 0 | 0 | 0 | 0 | 0/0 | `shop/Verify` 1, 결제 반영 1, 게임 데이터와 계정 서비스 |
| KR `fga-ca-single-test-20261104.flow` (되살림) | 15 | 1 | 1 | 0 | 0 | 0 | 0 | 1/0 | `shop/Verify` 1, 결제 반영 1, 게임 데이터와 계정 서비스 |
| KR 2026-12-05 | 46 | 1 | 3 | 2 | 2 | 2 | 2 | 3/3 | `gacha/draw` 1, `card/combine` 1, `userformation/Setup` 1, `shop/Verify` 1, 결제 반영 2, 게임 데이터 3, 계정 서비스 19 |
| JP 2026-12-05 | 19 | 1 | 2 | 1 | 1 | 1 | 1 | 1/0 | `shop/purchase` 4, `item/recover` 1, `eventDeck/setup` 1, `card/combine` 1, 결제 반영 2, `gamedata/top` 303 2 |
| KR 2026-12-07 | 22 | 1 (날이 바뀐 첫 로그인) | 2 | 0 | 3 | 1 | 1 | 0/0 | `shop/Verify` 1, 결제 반영 1, 게임 데이터 3, 계정 서비스 9 |
| JP 2026-12-07 | 27 | 2 (날이 바뀐 첫 로그인 포함) | 5 | 0 | 4 | 3 | 3 | 1/2 | `eventDeck/setup` 1, 결제 반영 2, `gamedata/top` 303 4 |

- 옛 flow 파일에서 되살린 것은 `c1_raw.py`로 2026-12-05에 추출했습니다. JP는 flow 파일이 남아 있지 않습니다.
- KR 합계는 로그인 6, `friend/top` 2, `follower/list` 7, 전투 4판, 선물함 받기 4입니다.
- JP 합계는 로그인 3, `friend/top` 1, `follower/list` 5, 전투 4판, 선물함 받기 2입니다.

### 목록 대비 남은 것

- 날이 바뀐 첫 로그인은 2차에서 두 서버 모두 받았습니다.
- 전투는 두 서버 모두 4판으로 목록(5판)보다 1판 모자랍니다. 소유자 결정으로 더 받지 않습니다(위 2차 기록).
- 나머지 항목은 모두 채웠습니다.

### 표본 비교 (2026-12-07, `rust` `4596bfa8`)

- 2차 표본까지 Kotlin golden을 다시 만들었습니다(`CaptureGoldenGenerator`). 1차까지의 golden은 바이트 하나 바뀌지 않았습니다.
- Rust 해석기(`native/fga-capture/tests/samples.rs`): 파일 181, 비교 169, 건너뜀 12(로그인과 친구 목록, C1-2c), 거절 6, 불일치 0.

### 표본에서 알게 된 것

- **KR과 JP 모두 게임 응답을 zlib 머리 없는 raw deflate(RFC 1951)로 보냅니다.** 1차 녹화의 압축 응답 63개(KR 46, JP 17)가 전부 그렇습니다. `BodyDecoder`의 "zlib 실패 → raw" 경로가 두 서버 모두의 실제 경로입니다. C1-2의 압축 해제 테스트는 이 경우를 중심에 둡니다.
- 가장 큰 응답:
  - KR `gamedata/top`: 13,749,706 바이트, 풀면 18,151,937 바이트.
  - JP `friend/top`: 1,073,711 바이트, 풀면 13,360,568 바이트.
  - KR `friend/top`: 529,878 바이트, 풀면 7,856,451 바이트.
  - 모두 32 MB 한도 안입니다. KR `gamedata/top`이 한도의 약 54%입니다.
- 2차에서 가장 큰 응답은 로그인입니다. JP `login/top`은 290,028 바이트, 풀면 5,421,770 바이트이고, KR `login/top`은 322,229 바이트, 풀면 4,947,230 바이트입니다. 2차의 KR `gamedata/top` 2개는 작습니다.

## 전환 기준 (설계 0027 5장)

- 판정 대상: `rust` `1579fa15`(`main` `cd2e10e6`을 합친 머리)를 `main`으로 올리는 PR #950. 날짜는 근거가 기록된 날입니다.
- 상태는 "충족", "설계상 대기", "미충족" 셋 중 하나입니다.

| 기준 | 상태 | 근거 | 날짜 |
|---|---|---|---|
| 1. 표본 | 충족 | 위 "표본 수": KR 합계는 로그인 6, `friend/top` 2, `follower/list` 7, 전투 4판, 선물함 받기 4이고 JP 합계는 로그인 3, `friend/top` 1, `follower/list` 5, 전투 4판, 선물함 받기 2입니다. 전투는 두 서버 모두 목록(5판)보다 1판 모자라지만, 소유자가 더 받지 않기로 했습니다(위 2차 기록). 날이 바뀐 첫 로그인은 두 서버 모두 받았습니다. | 2026-12-07 |
| 2. PC 비교 | 충족 | 위 "표본 비교": `4596bfa8`에서 파일 181, 비교 169, 건너뜀 12(로그인과 친구 목록), 불일치 0. 건너뛴 12는 C1-2c(#901)에서 흘려 읽는 두 경로가 들어와 모두 비교됩니다. 설계 4장 C1-2c: 실제 표본 181개를 하나도 건너뛰지 않고 비교, 불일치 0. | 2026-12-07 |
| 3. 재생 | 충족 | 설계 4장 "C1-3 결과 (#905)": 로컬 표본 7개 폴더에서 Kotlin 해석기와 Rust 출력의 결과가 모두 같습니다(계정 상태 파일, 칼데아 내보내기, 친구 명단, 주회 이득, 전투 결과, 게임 밖 기록, 요약). 설계 4장 "C1-3s 결과 (#913)": 속도 개선 뒤에도 재생 결과가 같습니다. | 2026-12-07 |
| 4. 한도와 손상 입력 | 충족 | 설계 4장 "시험 (C1-2b, C1-2c)": 코퍼스 2,398건을 CI에서 건너뛰는 것 없이 돌립니다. 한도 시험은 32 MiB 경계, 출력 상한, 중첩 400과 401, 깨진 압축, 인코딩 16단계와 17단계, 할당 실패이고, 검사 하나만 걸리는 깨진 스트림(raw, zlib, gzip)도 코퍼스에 있습니다. 두 길(정확한 흉내와 빠른 길)의 차등 테스트는 시드 두 개 × 경로 묶음마다 5,000건입니다(설계 4장 "C1-3s 결과"). 맞출 수 없어 받아들인 차이 다섯 가지는 설계 4장 "알고 받아들인 차이"에 있습니다. | 2026-12-07 |
| 5. 검사와 CI | 충족 | 이 PR(`fix/c1-main-gate`)의 로컬 실행: `cargo fmt --check`, `cargo clippy --workspace --all-targets -- -D warnings`, `cargo test -p fga-capture`, 전체 단위 테스트(`:app:testCiUnitTest :prefs:testCiUnitTest :scripts:test :libautomata:test`). 결과는 PR 본문에 있습니다. `Main CI`는 이 PR과 #950에서 다시 돌고, #950의 첫 실행은 `CaptureView.kt`의 주석 네 개("Refuse comments outside the allow-list")로 실패했으며 이 PR이 고칩니다. | 2026-12-09 |
| 6. 베타 실사용 | 설계상 대기 | 소유자가 베타에서 KR과 JP의 캡처를 켜고 쓴 뒤 확인합니다(로그, 계정 카드, 칼데아 내보내기 이상 없음, 버린 응답 수 불변, 네이티브 크래시 0). `main`에 들어간 뒤에 하는 일이라 설계 4장 C1-4("올리기와 정리")가 맡습니다. | - |
| 7. APK 크기 | 충족(기록함) | 아래 "APK 크기". | 2026-12-09 |
| 8. 속도(C1-3s) | 충족(두 응답은 C2로 넘김) | 설계 4장 "C1-3s 결과 (#913)", 태블릿 HA29GCWH(arm64), 합성 응답, 5회 중앙값: Rust 호출(JNI 포함)은 세 응답 모두 Kotlin 전체보다 빠릅니다(`login/top` 42.3 대 87.1 ms, `friend/top` 92.6 대 188 ms, `battle/result` 0.123 대 0.27 ms). `login/top`은 Kotlin이 결과를 읽는 시간까지 더한 경로 합계도 빠릅니다(71.9 대 87.1 ms). 설계가 C1의 기준으로 삼지 않고 C2에 넘긴 것은 둘입니다: `friend/top`(경로 합계 248 대 188 ms)과 `battle/result` 크기의 통째 경로 응답(경로 합계 0.32 대 0.27 ms, 소유자가 C2로 넘김, 2026-12-07). 두 응답의 숫자는 기록되어 있고, C2의 상세 절이 기준을 정합니다(설계 4장 "C2"). | 2026-12-07 |

### APK 크기

- 같은 명령으로 `main` `cd2e10e6`과 `rust` 머리를 빌드했습니다. APK는 디버그 서명이고 `build/apk950/`에만 둡니다(커밋하지 않음).
  - 명령: `./gradlew.bat :app:assembleCi -Pfga.native=true -Pfga.ocr.model=<PP-OCRv6_rec_small.onnx> -Pfga.ocr.model.kr=<korean_PP-OCRv5_rec_mobile.onnx>`
  - `rust` 쪽은 `1579fa15` 위에 `CaptureView.kt`의 주석 네 개를 지운 커밋 `2d3e6db19`입니다. 지운 것은 주석뿐이고 코드는 같습니다.

| | `main` `cd2e10e6` | `rust` | 차이 |
|---|---:|---:|---:|
| APK | 124,762,561 B | 125,188,545 B | +425,984 B |
| `lib/arm64-v8a/libfga_ffi.so` | 16,963,856 B | 17,224,448 B | +260,592 B |
| `lib/armeabi-v7a/libfga_ffi.so` | 10,334,296 B | 10,517,488 B | +183,192 B |

- 두 `.so`는 APK 안에서 압축되지 않은 채(저장 크기 = 원래 크기) 들어 있습니다.
- 설계의 C1-3과 C1-3s 결과에 적힌 `libfga_ffi.so` 증가(strip 뒤 C1-3 arm64 +149,808 B, armeabi-v7a +102,936 B, C1-3s arm64 +37,112 B, armeabi-v7a +31,576 B)는 단계별로 잰 값입니다. 위 표는 APK 안의 `main` 대 `rust` 전체 차이를 같은 명령으로 새로 잰 것이고, 두 값은 서로 다른 측정입니다.
