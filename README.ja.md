# FGA(mod)

[![Main CI](https://github.com/puruuun/FGA-Modified/actions/workflows/main-ci.yml/badge.svg?event=pull_request)](https://github.com/puruuun/FGA-Modified/actions/workflows/main-ci.yml?query=event%3Apull_request)

[한국어](README.md) | [English](README.en.md) | [日本語](README.ja.md)

**KR（韓国）・JP（日本）サーバーに限定してテストしています。他のサーバーでの動作は確認していません。**

[Fate/Grand Automata(FGA)](https://github.com/Fate-Grand-Automata/FGA)に機能を追加した修正版です。公式配布版とは別に管理しています。

**📖 [ユーザーマニュアルサイト](https://puruuun.github.io/FGA-Modified/ja/)** — 機能ごとの使い方をまとめています。

## ダウンロード・アップデート

**正式版 1.8.7** — コマンドカードを読んだあと条件ごとにコマンドを分ける機能（条件前コマンド、条件をいくつでも、以上・以下）を加え、ホームとウォークスルーを刷新しました。ホームは FGA の画面が見えているときだけアカウント記録を読みます。アプリ内でアップデートをダウンロード・確認してからインストールし、FGA を使っていないときは自動でインストールします。[変更内容（韓国語）](wiki/releases/1.8.7-KR.md)

| 配布版 | APK | Obtainium |
|---|---|---|
| **正式版 FGA(mod)** | [最新の正式版](https://github.com/puruuun/FGA-Modified/releases/latest) | [正式版を追加](https://apps.obtainium.imranr.dev/redirect?r=obtainium%3A%2F%2Fapp%2F%257B%2522id%2522%253A%2522io.github.fate_grand_automata.cardcount%2522%252C%2522url%2522%253A%2522https%253A%252F%252Fgithub.com%252Fpuruuun%252FFGA-Modified%2522%252C%2522author%2522%253A%2522puruuun%2522%252C%2522name%2522%253A%2522FGA%2528mod%2529%2522%252C%2522additionalSettings%2522%253A%2522%257B%255C%2522includePrereleases%255C%2522%253Afalse%252C%255C%2522apkFilterRegEx%255C%2522%253A%255C%2522%255EFGA-mod-.%252A-arm%255C%255C%255C%255C.apk%2524%255C%2522%257D%2522%257D) |

Obtainiumでは正式版のみ提供しています。[正式版設定ファイル](obtainium.json)をインポートして登録できます。開発ベータAPKはPCに保存するか、BlueStacksに直接インストールします。

入手元に関する注意: GitHub ReleasesおよびObtainium以外から入手したAPKはインストールしないでください。

[インストール案内](wiki/scripts/Modified-Features-JA.md#installation) · [サーヴァント図鑑番号での画像作成案内](wiki/scripts/Servant-Number-Portraits-JA.md)

Android 7以降のARM端末（arm64-v8a / armeabi-v7a）に対応しています。既存の修正版からは上書きアップデートできます。

## 追加・修正された機能

| カテゴリ | 主な機能 |
|---|---|
| **[ログ収集とアカウント管理](docs/features/logs.ja.md)** | アカウントダッシュボード、戦闘記録、フレンド管理、Chaldea 自動反映 |
| **[オートスキル・周回・強化](docs/features/automation.ja.md)** | カード条件によるコマンド分岐、サポート選択、概念礼装の自動強化 |
| **[便利機能](docs/features/tools.ja.md)** | 自動アップデート、イベントのウォークスルー、ウィジェット、スクリプト管理 |

設定方法や動作は[使用説明書](wiki/scripts/Modified-Features-JA.md)と[マニュアルサイト](https://puruuun.github.io/FGA-Modified/ja/)をご確認ください。

## 支援

FGA(mod)が役に立ちましたら、[Ko-fi](https://ko-fi.com/puruuun)からご支援いただけますと幸いです。

<a href="https://ko-fi.com/puruuun"><img height="36" src="https://storage.ko-fi.com/cdn/kofi2.png?v=6" alt="Buy Me a Coffee at ko-fi.com"></a>

## オリジナルおよびライセンス

[オリジナルリポジトリ](https://github.com/Fate-Grand-Automata/FGA) · [オリジナル版ガイド](https://github.com/Fate-Grand-Automata/FGA/wiki) · [MITライセンス](LICENSE)

ベースバージョン: 公式 FGA v3094 ([基準コミット](https://github.com/Fate-Grand-Automata/FGA/commit/972ff4c3469a2122da49054bb7210c29f15aa994))。オリジナル開発チームの著作権表示を保持しています。追加・修正部分の著作権は puruuun に帰属し、同じ MIT ライセンスで配布されます。

参照: 「Chaldeaリンクからコマンド入力」の変換ルールは [Unic31/fgo-converter](https://github.com/Unic31/fgo-converter)（コミット `c4b6571`）の変換ロジックを参考に Kotlin へ移植しています。
