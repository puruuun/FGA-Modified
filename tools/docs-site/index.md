---
hide:
  - navigation
  - toc
---

# FGA(mod) 사용 설명서

이 사이트는 **FGA(mod)** 사용 설명서입니다. FGA(mod)는 *Fate/Grand Order*의 반복 주회를 도와주는 Android 앱 [Fate/Grand Automata](https://github.com/Fate-Grand-Automata/FGA)의 수정판입니다.

- 기본 자동화는 접근성 서비스로 화면을 조작하며 루트 없이 사용할 수 있습니다.
- 설치는 Android 7 이상 ARM 기기, 앱 내 업데이트는 Android 9 이상, 로그 수집은 Android 10 이상에서 지원합니다. 공식 JP의 로그 수집에는 루트 권한이 필요합니다.
- 로그 수집은 계정 요약과 획득 기록을 기기에 저장합니다. [서포트 목록 필터](scripts/Support-List-Filter-KR.md)를 켜면 게임으로 전달되는 서포트 목록 응답만 조건에 맞게 걸러냅니다. 게임에서 서버로 보내는 요청은 바꾸지 않습니다.

!!! note "테스트 범위"
    KR(한국)·JP(일본) 서버에서만 테스트했습니다. 다른 서버의 동작은 확인하지 않았습니다.

## 설치

[최신 정규판 (GitHub Releases)](https://github.com/puruuun/FGA-Modified/releases/latest)　·　정규판 릴리스 노트 {{stable_notes}}

- 현재 개발 베타는 비공개 테스트용입니다. 릴리스 목록에 남아 있는 과거 베타는 최신 개발판이 아닙니다. 개발 베타는 정규판과 **다른 앱**(`io.github.fate_grand_automata.beta`)으로 설치됩니다. 정규판의 설정은 옮겨지지 않습니다.
- GitHub Releases와 Obtainium 외의 곳에서 받은 APK는 설치하지 마세요.
- 자세한 설치 방법과 초기 권한 설정은 [설치 안내](scripts/Installation-KR.md), 로그 수집 시작은 [로그 수집 시작 설정](scripts/Log-Collection-Setup-KR.md), 원본 FGA에서의 이전은 [원본 FGA 데이터 가져오기](scripts/Original-FGA-Import-KR.md)를 확인하세요.

## 기능 설명서

[홈 화면과 제어 상태](scripts/Home-Controls-KR.md) · [커맨드 시작 조건](scripts/Card-Count-Start-KR.md) · [서포트 목록 필터](scripts/Support-List-Filter-KR.md)

## 문의

버그나 제안은 [GitHub Issues](https://github.com/puruuun/FGA-Modified/issues)에 남겨 주세요.
