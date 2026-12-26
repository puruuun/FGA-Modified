# FGA(mod)

[![Main CI](https://github.com/puruuun/FGA-Modified/actions/workflows/main-ci.yml/badge.svg?event=pull_request)](https://github.com/puruuun/FGA-Modified/actions/workflows/main-ci.yml?query=event%3Apull_request)

[한국어](README.md) | [English](README.en.md) | [日本語](README.ja.md)

FGA(mod) は [Fate/Grand Automata（FGA）](https://github.com/Fate-Grand-Automata/FGA) のアップデートを継続的に取り入れ、戦闘の自動化を拡張し、ログ収集やアカウント管理機能を追加した修正版です。

KR（韓国）・JP（日本）サーバーに限定してテストしています。他のサーバーでの動作は確認していません。

- **インストール** — Android 7 以降の ARM 端末（`arm64-v8a` / `armeabi-v7a`）に対応しています。既存の修正版から上書き更新できます。
- **アプリ内アップデート** — Android 7～8 ではリリースページが開きます。Android 9～11 ではインストール時に確認が必要です。Android 12 以降では自動インストールに対応しています。
- **ログ収集** — Android 10 以降で利用できます。アカウントダッシュボードとフレンド管理にもログ収集が必要です。公式 JP サーバーのログ収集には root 権限が必要です。

**📖 [ユーザーマニュアルサイト](https://puruuun.github.io/FGA-Modified/ja/)** — 機能ごとの使い方をまとめています。

<details>
<summary><strong>追加・修正された機能</strong></summary>

### 便利機能

| 機能 | 説明 |
|---|---|
| [アプリ内アップデート](wiki/scripts/Modified-Features-JA.md) | 新しい正式リリースをアプリ内でダウンロードし、SHA-256・パッケージ・バージョン・署名を確認してからインストールします（Android 9+）。自動アップデートは FGA・スクリプト・ログ収集・ゲームを使っていないときだけインストールします。設定はオプション → その他 → アップデート設定にあります。 |
| [ウォークスルー](wiki/scripts/Event-Progress-JA.md) | 開催中のイベントのミッションの順番と周回数、ポイントの進み具合を表示します。ルーレットは現在の箱、残りの景品、手持ちのコインで届く合計の進みを表示します。ゲームは操作しません。 |
| [ホーム画面ウィジェット](wiki/scripts/Widgets-JA.md) | サービス開始・停止ウィジェットとアカウントごとの AP ウィジェットを置けます。初期設定ではシステムのテーマに従います。 |
| [バトル設定フォルダー](wiki/scripts/Battle-Config-Folders-JA.md) | バトル設定をフォルダー枠にまとめて、一覧やランチャーで開閉できます。 |
| [FGAスクリプト管理](wiki/scripts/Script-Management-JA.md) | バトルの設定のスクリプトとサポート画像の取り込みと、選んだスクリプトの書き出しを1つの画面で行います。 |
| [オリジナルFGAのデータを取り込む](wiki/scripts/Original-FGA-Import-JA.md) | オリジナルFGAのスクリプトとサポート画像を取り込みます。 |
| [Chaldeaリンクからコマンド入力](wiki/scripts/Chaldea-Import-JA.md) | 共有リンクの戦闘行動をコマンドに変換し、クエストのウェーブ数に応じてウェーブとターンを分割します。 |
| [サーヴァント図鑑番号での画像作成](wiki/scripts/Servant-Number-Portraits-JA.md) | 図鑑番号・名前からサポート画像を作成して保存し、選択するサーヴァント・礼装の選択画面から直接取得でき、長押しで保存した画像を削除できます。 |
| [ゲームエリア](wiki/scripts/Game-Area-Preview-JA.md) | 分割画面のゲームエリアをプレビューしながら調整し、スクリーンショットから自動調整します。 |
| [追加機能の微調整](wiki/scripts/Added-Features-Fine-Tune-JA.md) | 修正版機能の待機時間と認識の類似度を機能ごとに調整します。 |

### オートスキル・周回・強化

| 機能 | 説明 |
|---|---|
| [コマンドカード判読後の条件別コマンド分岐](wiki/scripts/Card-Count-Start-JA.md) | 条件前コマンドのあと、判定時点の前列の位置（1・2・3番）のカード枚数条件（以上・以下、AND/OR）を上から確かめ、最初に満たした条件のコマンドを実行します。条件の数に制限はなく、条件ごとにカード優先順位を持ちます。N回目にスキップするターンにガンドでスタンさせられます。 |
| [カードの優先順位の拡張](wiki/scripts/Card-Priority-JA.md) | 最大10項目、ウェーブ・ターン単位の指定、サーヴァント方式に対応し、項目ごとに方式とサーヴァントの優先順位を設定します。マイティ・色チェインを作るチェイン優先と、青子カード変化の検知をオンにできます。 |
| [攻撃順の直接指定](wiki/scripts/Direct-Cards-JA.md) | そのターンのカードと宝具の攻撃順を直接指定します。 |
| [1ターン目シャッフル](wiki/scripts/Modified-Features-JA.md#first-turn-shuffle) | 開始条件を満たしていない場合、シャッフルしてから再判定します。 |
| [ハクノシャッフル](wiki/scripts/Hakuno-Shuffle-JA.md) | NPを消費するスキル1を、カード条件を満たすまで繰り返します。 |
| [敵配置ごとのターゲット指定](wiki/scripts/Enemy-Layout-Targets-JA.md) | 6体配置・レイド配置の敵を指定します。 |
| [令呪ボタンの固定位置タップ](wiki/scripts/Command-Spell-Tap-JA.md) | 令呪ボタンを画面比率ごとの固定位置で直接タップします。 |
| [グランドサポート礼装](wiki/scripts/Support-Grand-CE-JA.md) | 優先サーヴァントなしで概念礼装だけでグランドサポートを選び、通常枠・報酬枠の概念礼装と絆礼装の効果を確認します。必須の礼装を決められます。 |
| [サポートのアペンドスキル](wiki/scripts/Support-Append-Skills-JA.md) | アペンドスキルがLv.10のサポートを選択します。 |
| [サポートのスコア判定](wiki/scripts/Support-Score-62-JA.md) | クラス +62・グランド +16のサポートを選択します。優先サーヴァントなしでも使え、読み取りが弱い +62・+16 も見逃しません。 |
| [サポートの宝具レベル](wiki/scripts/Support-NP-Level-JA.md) | 設定した最小宝具レベル以上のサポートを選択します。 |
| [再臨の区別](wiki/scripts/Ascension-Select-JA.md) | 再臨段階が異なるサーヴァントを「サーヴァント名＋宝具」画像で区別して選択します。 |
| [ウィークリーミッション自動周回](wiki/scripts/Weekly-Mission-Route-JA.md) | 選択したミッションの最小APルートを計算し、宝物庫・初級を含めて全ルートを周回します。 |
| [連続出撃前のミッションポップアップ消去](wiki/scripts/Mission-Popup-Clear-JA.md) | 溜まったミッションポップアップがウェーブ・ターン表示を隠さないよう先に消します。 |
| [ティーポット・ストームポッド](wiki/scripts/Quest-Items-JA.md) | クエスト開始前にON/OFFを設定します。 |
| [ターン制限撤退](wiki/scripts/Turn-Limit-Retreat-JA.md) | 全滅するかNターン目に到達すると撤退してやり直し、設定した連続撤退回数に達すると停止します。 |
| [絆ポイント集計・MAX停止](wiki/scripts/Bond-Tracking-JA.md) | 獲得した絆ポイントを合算し、絆MAXになると停止します。 |
| [クエスト後のフレンド申請](wiki/scripts/Modified-Features-JA.md#auto-friend-request) | フレンド以外のサポートを使用した後、フレンド申請を送ります。 |
| [概念礼装の自動強化](wiki/scripts/CE-Auto-Enhance-JA.md) | おすすめ選択フィルターで自動セットを有効にし、強化を繰り返します。 |
| [スキル・アペンドスキル自動強化](wiki/scripts/Auto-Skill-Level-JA.md) | 強化パネルと確認ダイアログのレベルを照合しながら、各枠で設定した目標レベルまで強化します。 |
| [フレンドポイント召喚・自動売却](wiki/scripts/FP-Auto-Sell-JA.md) | サーヴァント枠がいっぱいになるとロックされていないカードを売却し、設定したバナー位置に戻って召喚を続けます。 |

### ログ収集とアカウント管理

| 機能 | 説明 |
|---|---|
| [ログ収集](wiki/scripts/Gains-Tracker-JA.md) | ゲームサーバーの応答から、スクリプトごとの獲得量とスクリプト外の変化を記録します（Android 10+、KR・JP）。接続方式は FGA VPN・外部アプリのプロキシ・ルートから選びます。アカウント状態の計算はエンジンが行い、エンジンがない・止まっているときは理由を表示します。 |
| [アカウントダッシュボード](wiki/scripts/Gains-Tracker-JA.md#アカウントダッシュボード) | ホームのアカウントカードから AP・通貨・サーヴァント・アイテム・編成・クエスト記録・ショップ・過去のイベントをセクションごとに確認します。サーヴァント一覧は絆レベルとレベル内のポイント（上限なら MAX）、クラスごとの絆合計を表示します。ホームには開催中のイベントと最近の変化も表示します。 |
| [戦闘記録ログ](wiki/scripts/Battle-Log-JA.md) | 完了した戦闘とスクリプト外の変化を種類ごとに最大200件保存し、日付・入手元・資源で絞り込め、ゲーム日付ごとにまとめて見ることもできます。 |
| [フレンド管理](wiki/scripts/Friend-Manager-JA.md) | フレンドの編成サーヴァント・礼装をまとめて表示し、条件で絞り込みます。 |
| [サポート一覧フィルター](wiki/scripts/Support-List-Filter-JA.md) | ログ収集中、ゲームが受け取るサポート一覧から、条件（サーヴァントと霊基・霊衣、礼装・+62・グランド・グランド +16・グランドクラス絆合計 など）に合わないサポートを除いて表示します。 |
| [Chaldea 自動反映](wiki/scripts/Chaldea-Sync-JA.md) | 収集したアカウントデータを Shizuku・root で Chaldea に自動で書き込みます。 |

</details>

## ダウンロード・アップデート

**正式版 1.8.7** — コマンドカードを読んだあと条件ごとにコマンドを分ける機能（条件前コマンド、条件をいくつでも、以上・以下）を加え、ホームとウォークスルーを刷新しました。ホームは FGA の画面が見えているときだけアカウント記録を読みます。アプリ内でアップデートをダウンロード・確認してからインストールし、FGA を使っていないときは自動でインストールします。[変更内容（韓国語）](wiki/releases/1.8.7-KR.md)

| 配布版 | APK | Obtainium |
|---|---|---|
| **正式版 FGA(mod)** | [最新の正式版](https://github.com/puruuun/FGA-Modified/releases/latest) | [正式版を追加](https://apps.obtainium.imranr.dev/redirect?r=obtainium%3A%2F%2Fapp%2F%257B%2522id%2522%253A%2522io.github.fate_grand_automata.cardcount%2522%252C%2522url%2522%253A%2522https%253A%252F%252Fgithub.com%252Fpuruuun%252FFGA-Modified%2522%252C%2522author%2522%253A%2522puruuun%2522%252C%2522name%2522%253A%2522FGA%2528mod%2529%2522%252C%2522additionalSettings%2522%253A%2522%257B%255C%2522includePrereleases%255C%2522%253Afalse%252C%255C%2522apkFilterRegEx%255C%2522%253A%255C%2522%255EFGA-mod-.%252A-arm%255C%255C%255C%255C.apk%2524%255C%2522%257D%2522%257D) |

Obtainiumでは正式版のみ提供しています。[正式版設定ファイル](obtainium.json)をインポートして登録できます。開発ベータAPKはPCに保存するか、BlueStacksに直接インストールします。

## 支援

FGA(mod)が役に立ちましたら、[Ko-fi](https://ko-fi.com/puruuun)からご支援いただけますと幸いです。

<a href="https://ko-fi.com/puruuun"><img height="36" src="https://storage.ko-fi.com/cdn/kofi2.png?v=6" alt="Buy Me a Coffee at ko-fi.com"></a>

## オリジナルおよびライセンス

[オリジナルリポジトリ](https://github.com/Fate-Grand-Automata/FGA) · [オリジナル版ガイド](https://github.com/Fate-Grand-Automata/FGA/wiki) · [MITライセンス](LICENSE)

ベースバージョン: 公式 FGA v3094 ([基準コミット](https://github.com/Fate-Grand-Automata/FGA/commit/972ff4c3469a2122da49054bb7210c29f15aa994))。オリジナル開発チームの著作権表示を保持しています。追加・修正部分の著作権は puruuun に帰属し、同じ MIT ライセンスで配布されます。

参照: 「Chaldeaリンクからコマンド入力」の変換ルールは [Unic31/fgo-converter](https://github.com/Unic31/fgo-converter)（コミット `c4b6571`）の変換ロジックを参考に Kotlin へ移植しています。
