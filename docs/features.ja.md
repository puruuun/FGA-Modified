# 追加・修正された機能

[← README](../README.ja.md) · [한국어](features.md) | [English](features.en.md) | [日本語](features.ja.md)

## 便利機能

| 機能 | 説明 |
|---|---|
| [アプリ内アップデート](https://puruuun.github.io/FGA-Modified/ja/scripts/Modified-Features-JA/#_24) | 新しい正式リリースをアプリ内でダウンロードし、SHA-256・パッケージ・バージョン・署名を確認してからインストールします（Android 9+）。自動アップデートは FGA・スクリプト・ログ収集・ゲームを使っていないときだけインストールします。設定はオプション → その他 → アップデート設定にあります。 更新設定から手動で更新を確認できます。 |
| [Shizuku とルートモード](https://puruuun.github.io/FGA-Modified/ja/scripts/Shizuku-JA/) | ホームで接続状態を確認できます。タップや画面取得に対応し、Shizuku でも週間ミッションのマップをピンチ操作できます。 |
| [ウォークスルー](https://puruuun.github.io/FGA-Modified/ja/scripts/Event-Progress-JA/) | 開催中のイベントのミッションの順番と周回数、ポイントの進み具合を表示します。ルーレットは現在の箱、残りの景品、手持ちのコインで届く合計の進みを表示します。ゲームは操作しません。 |
| [ホーム画面ウィジェット](https://puruuun.github.io/FGA-Modified/ja/scripts/Widgets-JA/) | サービス開始・停止ウィジェットとアカウントごとの AP ウィジェットを置けます。初期設定ではシステムのテーマに従います。 |
| [バトル設定フォルダー](https://puruuun.github.io/FGA-Modified/ja/scripts/Battle-Config-Folders-JA/) | バトル設定をフォルダー枠にまとめて、一覧やランチャーで開閉できます。 |
| [FGAデータ管理](https://puruuun.github.io/FGA-Modified/ja/scripts/Script-Management-JA/) | スクリプトやサポート画像の入出力に加え、機種変更時にアカウント成長記録を別途移行できます。 |
| [オリジナルFGAのデータを取り込む](https://puruuun.github.io/FGA-Modified/ja/scripts/Original-FGA-Import-JA/) | オリジナルFGAのスクリプトとサポート画像を取り込みます。 |
| [Chaldeaリンクからコマンド入力](https://puruuun.github.io/FGA-Modified/ja/scripts/Chaldea-Import-JA/) | 共有リンクの戦闘行動をコマンドに変換し、クエストのウェーブ数に応じてウェーブとターンを分割します。<br>[Unic31/fgo-converter](https://github.com/Unic31/fgo-converter)（コミット `c4b6571`）の変換ロジックを参考に Kotlin で実装しました。 |
| [サーヴァント図鑑番号での画像作成](https://puruuun.github.io/FGA-Modified/ja/scripts/Servant-Number-Portraits-JA/) | 図鑑番号・名前からサポート画像を作成して保存し、選択するサーヴァント・礼装の選択画面から直接取得でき、長押しで保存した画像を削除できます。 |
| [ゲームエリア](https://puruuun.github.io/FGA-Modified/ja/scripts/Game-Area-Preview-JA/) | 分割画面のゲームエリアをプレビューしながら調整し、スクリーンショットから自動調整します。 |
| [追加機能の微調整](https://puruuun.github.io/FGA-Modified/ja/scripts/Added-Features-Fine-Tune-JA/) | 修正版機能の待機時間と認識の類似度を機能ごとに調整します。 |

## オートスキル・周回・強化

| 機能 | 説明 |
|---|---|
| [コマンドカード判読後の条件別コマンド分岐](https://puruuun.github.io/FGA-Modified/ja/scripts/Card-Count-Start-JA/) | 条件前コマンドのあと、判定時点の前列の位置（1・2・3番）のカード枚数条件（以上・以下、AND/OR）を上から確かめ、最初に満たした条件のコマンドを実行します。条件の数に制限はなく、条件ごとにカード優先順位を持ちます。N回目にスキップするターンにガンドでスタンさせられます。 |
| [カードの優先順位の拡張](https://puruuun.github.io/FGA-Modified/ja/scripts/Card-Priority-JA/) | 最大10項目、ウェーブ・ターン単位の指定、サーヴァント方式に対応し、項目ごとに方式とサーヴァントの優先順位を設定します。マイティ・色チェインを作るチェイン優先と、青子カード変化の検知をオンにできます。 |
| [攻撃順の直接指定](https://puruuun.github.io/FGA-Modified/ja/scripts/Direct-Cards-JA/) | そのターンのカードと宝具の攻撃順を直接指定します。 |
| [1ターン目シャッフル](https://puruuun.github.io/FGA-Modified/ja/scripts/Modified-Features-JA/#first-turn-shuffle) | 開始条件を満たしていない場合、シャッフルしてから再判定します。 |
| [ハクノシャッフル](https://puruuun.github.io/FGA-Modified/ja/scripts/Hakuno-Shuffle-JA/) | NPを消費するスキル1を、カード条件を満たすまで繰り返します。 |
| [敵配置ごとのターゲット指定](https://puruuun.github.io/FGA-Modified/ja/scripts/Enemy-Layout-Targets-JA/) | 6体配置・レイド配置の敵を指定します。 |
| [令呪ボタンの固定位置タップ](https://puruuun.github.io/FGA-Modified/ja/scripts/Command-Spell-Tap-JA/) | 令呪ボタンを画面比率ごとの固定位置で直接タップします。 |
| [グランドサポート礼装](https://puruuun.github.io/FGA-Modified/ja/scripts/Support-Grand-CE-JA/) | 優先サーヴァントなしで概念礼装だけでグランドサポートを選び、通常枠・報酬枠の概念礼装と絆礼装の効果を確認します。必須の礼装を決められます。 |
| [サポートのアペンドスキル](https://puruuun.github.io/FGA-Modified/ja/scripts/Support-Append-Skills-JA/) | アペンドスキルがLv.10のサポートを選択します。 |
| [サポートのスコア判定](https://puruuun.github.io/FGA-Modified/ja/scripts/Support-Score-62-JA/) | クラス +62・グランド +16のサポートを選択します。優先サーヴァントなしでも使え、読み取りが弱い +62・+16 も見逃しません。 |
| [サポートの宝具レベル](https://puruuun.github.io/FGA-Modified/ja/scripts/Support-NP-Level-JA/) | 設定した最小宝具レベル以上のサポートを選択します。 |
| [再臨の区別](https://puruuun.github.io/FGA-Modified/ja/scripts/Ascension-Select-JA/) | 再臨段階が異なるサーヴァントを「サーヴァント名＋宝具」画像で区別して選択します。 |
| [ウィークリーミッション自動周回](https://puruuun.github.io/FGA-Modified/ja/scripts/Weekly-Mission-Route-JA/) | 選択したミッションの最小APルートを計算し、宝物庫・初級を含めて全ルートを周回します。 |
| [連続出撃前のミッションポップアップ消去](https://puruuun.github.io/FGA-Modified/ja/scripts/Mission-Popup-Clear-JA/) | 溜まったミッションポップアップがウェーブ・ターン表示を隠さないよう先に消します。 |
| [ティーポット・ストームポッド](https://puruuun.github.io/FGA-Modified/ja/scripts/Quest-Items-JA/) | クエスト開始前にON/OFFを設定します。 |
| [ターン制限撤退](https://puruuun.github.io/FGA-Modified/ja/scripts/Turn-Limit-Retreat-JA/) | 全滅するかNターン目に到達すると撤退してやり直し、設定した連続撤退回数に達すると停止します。 |
| [絆ポイント集計・MAX停止](https://puruuun.github.io/FGA-Modified/ja/scripts/Bond-Tracking-JA/) | 絆ポイント集計、MAX 停止、除外する枠を実行画面でサーバー別に設定します。同じサーバーの全クエストに適用します。 |
| [クエスト後のフレンド申請](https://puruuun.github.io/FGA-Modified/ja/scripts/Modified-Features-JA/#auto-friend-request) | フレンド以外のサポートを使用した後、フレンド申請を送ります。 |
| [概念礼装の自動強化](https://puruuun.github.io/FGA-Modified/ja/scripts/CE-Auto-Enhance-JA/) | おすすめ選択フィルターで自動セットを有効にし、強化を繰り返します。 |
| [スキル・アペンドスキル自動強化](https://puruuun.github.io/FGA-Modified/ja/scripts/Auto-Skill-Level-JA/) | 強化パネルと確認ダイアログのレベルを照合しながら、各枠で設定した目標レベルまで強化します。 |
| [フレンドポイント召喚・自動売却](https://puruuun.github.io/FGA-Modified/ja/scripts/FP-Auto-Sell-JA/) | サーヴァント枠がいっぱいになるとロックされていないカードを売却し、設定したバナー位置に戻って召喚を続けます。 |

## ログ収集とアカウント管理

| 機能 | 説明 |
|---|---|
| [ログ収集](https://puruuun.github.io/FGA-Modified/ja/scripts/Gains-Tracker-JA/) | ゲームサーバーの応答から、スクリプトごとの獲得量とスクリプト外の変化を記録します（Android 10+、KR・JP）。接続方式は FGA VPN・外部アプリのプロキシ・ルートから選びます。アカウント状態の計算はエンジンが行い、エンジンがない・止まっているときは理由を表示します。 |
| [アカウントダッシュボード](https://puruuun.github.io/FGA-Modified/ja/scripts/Gains-Tracker-JA/#_9) | ホームのアカウントカードから AP・通貨・サーヴァント・アイテム・編成・クエスト記録・ショップ・過去のイベントをセクションごとに確認します。サーヴァント一覧は絆レベルとレベル内のポイント（上限なら MAX）、クラスごとの絆合計を表示します。ホームには開催中のイベントと最近の変化も表示します。 |
| [アカウント成長記録](https://puruuun.github.io/FGA-Modified/ja/scripts/Account-Archive-JA/) | 期間を指定してアイテムの所持数や絆の変化を同じグラフで比較できます。 |
| [戦闘記録ログ](https://puruuun.github.io/FGA-Modified/ja/scripts/Battle-Log-JA/) | 完了した戦闘とスクリプト外の変化を種類ごとに最大200件保存し、日付・入手元・資源で絞り込め、ゲーム日付ごとにまとめて見ることもできます。 |
| [フレンド管理](https://puruuun.github.io/FGA-Modified/ja/scripts/Friend-Manager-JA/) | 通常・イベント・グランドの全編成を表示し、重複を除いた通常・イベント編成が6組未満のフレンドやクラス別の空き枠を検索できます。 |
| [サポート一覧フィルター](https://puruuun.github.io/FGA-Modified/ja/scripts/Support-List-Filter-JA/) | ログ収集中、ゲームが受け取るサポート一覧から、条件（サーヴァントと霊基・霊衣、礼装・+62・グランド・グランド +16・グランドクラス絆合計 など）に合わないサポートを除いて表示します。 選択したスクリプトまたは紐付けたプロファイルの条件を自動で読み込みます。日本版と韓国版の設定は別々です。 |
| [Chaldea 自動反映](https://puruuun.github.io/FGA-Modified/ja/scripts/Chaldea-Sync-JA/) | 収集したアカウントデータを Shizuku・root で Chaldea に自動で書き込みます。 |

[← README](../README.ja.md)
