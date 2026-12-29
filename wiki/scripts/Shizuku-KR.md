# Shizuku로 터치·스크린샷

<div class="manual-example" markdown="1">

[![Shizuku로 터치·스크린샷 · 예시](../img/guide/advanced-KR.png){ width="320" }](../img/guide/advanced-KR.png)

<div markdown="1">

**예시**

고급 설정에서 제어 방식을 고른 다음 홈에서 연결 상태를 확인하세요.

</div>

</div>

[Shizuku](https://shizuku.rikka.app)를 쓰면 FGA가 **접근성 서비스와 화면 캡처 권한 없이** 탭·스와이프와 스크린샷을 처리합니다. 원본 FGA(upstream)에서 가져온 기능이며, 설정은 기본으로 꺼져 있습니다. 꺼져 있으면 FGA는 지금까지처럼 접근성 서비스와 화면 캡처(또는 루트 스크린샷)를 씁니다.

이럴 때 쓰면 좋습니다.

- 안드로이드가 FGA의 접근성 서비스를 자꾸 끄거나, Google Play 밖에서 설치한 앱이라 접근성 서비스를 켤 수 없을 때
- 서비스를 시작할 때마다 화면 캡처를 허용하고 싶지 않을 때(안드로이드 14 이상은 매번 다시 묻습니다)
- 루팅된 기기일 때: 루트로 시작한 Shizuku는 **루트 권한으로 스크린샷 하기**를 대신하며 스크린샷이 훨씬 빠릅니다

[Chaldea 자동 반영](Chaldea-Sync-KR.md)도 Shizuku를 씁니다. 같은 Shizuku 앱 하나로 두 기능을 함께 쓸 수 있습니다.

아래 단계는 [영상 가이드](https://youtu.be/X3xHAr5Lg8Y)(영어)에도 나옵니다.

이 안내는 Shizuku의 포크인 [Shizuku-Next](https://github.com/rushiranpise/Shizuku-Next/)를 기준으로 합니다. 무선 디버깅 페어링을 스스로 처리하고 안드로이드 17에서 더 잘 동작합니다. Google Play의 원래 [Shizuku 앱](https://shizuku.rikka.app/download/)도 FGA에서 쓸 수 있으며, 설정 방법은 [Shizuku 가이드](https://shizuku.rikka.app/guide/setup/)에 있습니다.

## 1단계: Shizuku-Next 설치

1. 원래 Shizuku 앱이 설치되어 있으면 지웁니다. Shizuku-Next는 원래 앱을 대신하므로 함께 설치할 수 없습니다.
2. [Shizuku-Next 최신 릴리스](https://github.com/rushiranpise/Shizuku-Next/releases/latest)를 엽니다.
3. **Assets** 아래의 `shizuku-next.apk`를 눌러 내려받습니다.
4. 내려받은 파일을 열고 **설치**를 누릅니다. 안드로이드가 물으면 브라우저의 앱 설치를 허용합니다.
5. Shizuku-Next를 열고 **Continue**를 누릅니다.
6. **Wireless debugging**(무선 디버깅)을, 루팅된 기기라면 **Root**를 고르고 **Continue**를 누릅니다.

   ![Shizuku를 어떻게 시작할지 고르는 화면: Root 또는 Wireless debugging](https://raw.githubusercontent.com/Fate-Grand-Automata/FGA/0fb6f094ba12990ab494734f7ced1f003767df02/wiki/img/shizuku/start-method.png)

7. 각 권한 옆의 **Allow**를 누릅니다.
   - **Notifications**(알림)
   - **Battery optimization**(배터리 최적화): 앱이 항상 백그라운드에서 실행되어도 되는지 묻습니다. **허용**을 누릅니다.
   - **Pairing service**(페어링 서비스): 접근성 설정이 열립니다. **Use Shizuku-Next**를 켜고 **허용**을 누른 뒤 돌아옵니다.

   ![선택 권한: Notifications, Battery optimization, Pairing service](https://raw.githubusercontent.com/Fate-Grand-Automata/FGA/0fb6f094ba12990ab494734f7ced1f003767df02/wiki/img/shizuku/permissions.png)

8. **Done**을 누릅니다.

페어링 서비스가 있으면 Shizuku-Next가 무선 디버깅 페어링을 스스로 합니다. 없으면 페어링 코드를 직접 입력해야 합니다.

## 2단계: Shizuku 시작

기기에 따라 시작 방법이 다릅니다.

- **루팅된 기기:** Shizuku-Next에서 **Start**를 누르고 루트 관리 앱에서 허용합니다. 3단계로 넘어갑니다.
- **안드로이드 7~10:** `adb`가 있는 컴퓨터가 필요합니다. [Shizuku 가이드](https://shizuku.rikka.app/guide/setup/)를 따라 한 뒤 3단계로 넘어갑니다.
- **안드로이드 11 이상:** 아래처럼 무선 디버깅을 씁니다.

### 개발자 옵션 켜기

1. 안드로이드 설정에서 **휴대전화 정보**로 갑니다.
2. **빌드 번호**를 일곱 번 눌러 **개발자가 되었습니다** 메시지가 나올 때까지 누릅니다.

**빌드 번호**가 보이지 않으면 **소프트웨어 정보** 같은 하위 메뉴에 있을 수 있습니다. 설정 검색으로 찾아도 됩니다.

### 무선 디버깅 켜기

집처럼 믿을 수 있는 Wi-Fi에서만 하세요. 공용 Wi-Fi에서는 다른 사람이 기기를 조작하려 할 수 있습니다.

1. 안드로이드 설정에서 **개발자 옵션**으로 갑니다. 대부분 **시스템** 아래에 있습니다.
2. **디버깅** 구역에서 스위치가 아니라 **무선 디버깅** 글자를 누릅니다.

   ![개발자 옵션의 디버깅 구역에 있는 무선 디버깅](https://raw.githubusercontent.com/Fate-Grand-Automata/FGA/0fb6f094ba12990ab494734f7ced1f003767df02/wiki/img/shizuku/developer-options.png)

3. **무선 디버깅 사용**을 켭니다.
4. **이 네트워크에서 항상 허용**에 체크하고 **허용**을 누릅니다.

   ![이 네트워크에서 무선 디버깅을 허용할지 묻는 창](https://raw.githubusercontent.com/Fate-Grand-Automata/FGA/0fb6f094ba12990ab494734f7ced1f003767df02/wiki/img/shizuku/allow-network.png)

이제 Shizuku-Next가 스스로 페어링하고 시작합니다. 메인 화면에 **Running**이 표시됩니다. 계속 **Stopped**이면 **Start**를 누릅니다.

![Running을 표시하는 Shizuku-Next](https://raw.githubusercontent.com/Fate-Grand-Automata/FGA/0fb6f094ba12990ab494734f7ced1f003767df02/wiki/img/shizuku/running.png)

**USB 디버깅**은 켜지 않아도 됩니다.

### 무선 디버깅이 안 될 때

일부 기기는 무선 디버깅을 제한합니다. 그러면 Shizuku가 시작되지 않거나, 시작되어도 FGA가 탭이나 스크린샷을 하지 못합니다. 기기에 맞는 설정을 확인하세요. 따로 적지 않았으면 개발자 옵션에 있습니다.

| 기기 | 설정 |
|---|---|
| Xiaomi, POCO (MIUI) | **USB 디버깅(보안 설정)**을 켭니다. "USB 디버깅"과는 다른 스위치입니다. |
| OPPO, OnePlus (ColorOS) | **권한 모니터링**을 끕니다. ColorOS 17(안드로이드 17)에서는 이름이 **시스템 최적화 비활성화**이며, 이것을 켭니다. |
| Meizu (Flyme) | **Flyme 결제 보호**를 끕니다. |
| GrapheneOS | 설정 → 보안의 **Secure app spawning**을 꺼야 할 수 있습니다. |

## 3단계: FGA에서 켜기

1. FGA 서비스가 켜져 있으면 끕니다.
2. **옵션 → 고급**에서 **접근성과 화면 캡처 대신 Shizuku 사용**을 켭니다.
3. Shizuku가 FGA의 사용을 허용할지 묻습니다. **Always allow**(원래 Shizuku 앱에서는 **항상 허용**)를 누릅니다.

   ![FGA의 Shizuku 사용을 허용할지 묻는 창](https://raw.githubusercontent.com/Fate-Grand-Automata/FGA/0fb6f094ba12990ab494734f7ced1f003767df02/wiki/img/shizuku/allow-fga.png)

4. Shizuku-Next 아래쪽의 두 번째 아이콘(앱 탭)을 열고 FGA(mod)가 켜져 있는지 확인합니다. 그림은 원본 FGA이며, FGA(mod)는 이름이 **FGA(mod)**, 패키지가 정식판은 `io.github.fate_grand_automata.cardcount`, 베타판은 `io.github.fate_grand_automata.beta`로 표시됩니다.

   ![Shizuku-Next의 앱 탭에서 켜진 FGA](https://raw.githubusercontent.com/Fate-Grand-Automata/FGA/0fb6f094ba12990ab494734f7ced1f003767df02/wiki/img/shizuku/apps-tab.png)

5. FGA 서비스를 시작합니다. 이제 접근성 서비스나 화면 캡처를 묻지 않습니다.

스위치가 켜지지 않으면 스위치 아래에 이유가 표시됩니다.

- **Shizuku 서비스가 실행 중이 아닙니다. 먼저 Shizuku 앱에서 시작하세요.** 2단계로 Shizuku를 먼저 시작합니다.
- **Shizuku 권한이 거부되었습니다** Shizuku 앱에서 FGA(mod)를 허용한 뒤 다시 켭니다.

## 기기를 다시 시작한 뒤

루트가 없으면 기기를 다시 시작할 때 Shizuku가 멈춥니다. FGA를 쓰기 전에 다시 시작합니다.

1. 전과 같은 Wi-Fi에 연결합니다.
2. 개발자 옵션에서 **무선 디버깅 사용**을 켭니다.
3. Shizuku-Next가 스스로 시작합니다. **Stopped**이면 **Start**를 누릅니다.

## 켜면 달라지는 것

- 탭, 스와이프, 스크롤, 두 손가락 오므리기(핀치)와 스크린샷을 Shizuku로 처리합니다. 그래서 [주간 미션 루트](Weekly-Mission-Route-KR.md)도 Shizuku 모드에서 쓸 수 있습니다. **루트 권한으로 스크린샷 하기**가 켜져 있어도 Shizuku를 씁니다.
- **게임 서버: 자동 감지**는 Shizuku에 지금 열린 FGO 앱을 묻습니다.
- **화면 녹화**를 모든 안드로이드 버전에서 쓸 수 있습니다.
- 홈 상단에 **Shizuku 모드**가 표시되면 사용할 준비가 된 상태입니다. **Shizuku 모드: 미연결**을 누르면 연결과 권한을 다시 확인합니다.

## FGA(mod)에서 아직 안 되는 것

- [게임 영역 미리보기](Game-Area-Preview-KR.md)의 테두리 표시는 접근성 서비스가 켜져 있어야 합니다.

## 문제 해결

**"Shizuku를 사용할 수 없습니다"**가 서비스를 시작할 때 뜨면: Shizuku가 실행 중이 아니거나 FGA(mod)에 권한이 없습니다. Shizuku 앱을 열어 시작하고, 허용된 앱 목록에 FGA(mod)가 있는지 확인하세요.

스크립트를 시작하거나 실행하는 중에 Shizuku를 쓸 수 없으면 두 메시지 중 하나가 뜹니다.

- **"Shizuku 서비스가 실행 중이 아닙니다"**: Shizuku가 멈췄습니다. Shizuku 앱에서 서비스를 시작하세요.
- **"FGA와 Shizuku 서비스의 연결이 끊어졌습니다"**: Shizuku는 실행 중이지만 FGA(mod)와의 연결이 끊겼거나 FGA(mod)에 권한이 없습니다. Shizuku 앱에서 서비스를 다시 시작하고, 허용된 앱 목록에 FGA(mod)가 있는지 확인한 뒤 다시 시도하세요.

**Shizuku가 저절로 멈출 때:**

- Shizuku가 백그라운드에서 실행되도록 허용합니다. [dontkillmyapp.com](https://dontkillmyapp.com)을 참고하세요.
- 개발자 옵션과 USB 디버깅을 켜 둡니다.
- 안드로이드 11 이상에서는 개발자 옵션의 **adb 권한 승인 시간 초과 사용 중지**를 켭니다.
- 개발자 옵션의 **기본 USB 설정**을 **데이터 전송 안 함**으로 둡니다.

Shizuku 자체를 시작하는 문제는 [Shizuku 가이드](https://shizuku.rikka.app/guide/setup/)의 FAQ를 보세요.

접근성 서비스와 화면 캡처로 돌아가려면 설정을 끄고 FGA 서비스를 다시 시작합니다.

## 루트 권한으로 직접 실행하기 (Shizuku 앱 없이)

홈 상단에 **루트 모드**가 표시되면 루트 권한을 사용할 수 있습니다. **루트 모드: 권한 없음**을 누르면 권한을 다시 확인합니다.

루팅된 기기나 앱플레이어에서는 Shizuku 앱을 설치하지 않고 **옵션 → 고급 → 접근성과 화면 캡처 대신 루트 사용**을 켜서 같은 터치·캡처·서버 감지 서비스를 루트 권한(`RootService`)으로 실행할 수 있습니다. **Shizuku 사용**과는 동시에 켤 수 없으며, 서비스를 멈추면 루트 서비스 연결과 미러를 모두 해제합니다.
