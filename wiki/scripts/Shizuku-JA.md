# Shizukuでタップ・スクリーンショット

<div class="manual-example" markdown="1">

[![Shizukuでタップ・スクリーンショット · 使用例](../img/guide/advanced-JA.png){ width="320" }](../img/guide/advanced-JA.png)

<div markdown="1">

**使用例**

詳細設定で操作方法を選び、ホームで接続状態を確認します。

</div>

</div>

[Shizuku](https://shizuku.rikka.app)を使うと、FGAは**ユーザー補助サービスと画面キャプチャの許可なしで**タップ・スワイプとスクリーンショットを行います。オリジナル版FGA（upstream）から取り込んだ機能で、設定は初期状態でオフです。オフの間は、これまでどおりユーザー補助サービスと画面キャプチャ（またはRoot権限のスクリーンショット）を使います。

次のような場合に便利です。

- AndroidがFGAのユーザー補助サービスを何度もオフにする、またはGoogle Play以外からインストールしたアプリのためユーザー補助サービスをオンにできない。
- サービスを開始するたびに画面キャプチャを許可したくない（Android 14以降は毎回確認されます）。
- Root化した端末を使っている。Rootで起動したShizukuは **Root権限でスクリーンショットを撮影する** の代わりになり、スクリーンショットがずっと速くなります。

[Chaldea自動反映](Chaldea-Sync-JA.md)もShizukuを使います。1つのShizukuアプリで両方の機能を使えます。

以下の手順は[動画ガイド](https://youtu.be/X3xHAr5Lg8Y)（英語）でも説明されています。

このガイドはShizukuのフォークである[Shizuku-Next](https://github.com/rushiranpise/Shizuku-Next/)を使います。ワイヤレスデバッグのペア設定を自動で行い、Android 17でより安定して動きます。Google Playの元の[Shizukuアプリ](https://shizuku.rikka.app/download/)もFGAで使えます。設定方法は[Shizukuガイド](https://shizuku.rikka.app/guide/setup/)にあります。

## 手順1: Shizuku-Nextをインストール

1. 元のShizukuアプリが入っている場合はアンインストールします。Shizuku-Nextは元のアプリの代わりになるため、同時にはインストールできません。
2. [Shizuku-Nextの最新リリース](https://github.com/rushiranpise/Shizuku-Next/releases/latest)を開きます。
3. **Assets** の下の `shizuku-next.apk` をタップしてダウンロードします。
4. ダウンロードしたファイルを開き、**インストール** をタップします。確認されたら、ブラウザからのアプリのインストールを許可します。
5. Shizuku-Nextを開き、**Continue** をタップします。
6. **Wireless debugging**（ワイヤレスデバッグ）を、Root化した端末なら **Root** を選び、**Continue** をタップします。

   ![Shizukuの起動方法を選ぶ画面: RootまたはWireless debugging](https://raw.githubusercontent.com/Fate-Grand-Automata/FGA/0fb6f094ba12990ab494734f7ced1f003767df02/wiki/img/shizuku/start-method.png)

7. 各権限の横の **Allow** をタップします。
   - **Notifications**（通知）
   - **Battery optimization**（バッテリーの最適化）: アプリを常にバックグラウンドで実行してよいか確認されます。**許可** をタップします。
   - **Pairing service**（ペア設定サービス）: ユーザー補助の設定が開きます。**Use Shizuku-Next** をオンにして **許可** をタップし、戻ります。

   ![任意の権限: Notifications、Battery optimization、Pairing service](https://raw.githubusercontent.com/Fate-Grand-Automata/FGA/0fb6f094ba12990ab494734f7ced1f003767df02/wiki/img/shizuku/permissions.png)

8. **Done** をタップします。

ペア設定サービスがあると、Shizuku-Nextがワイヤレスデバッグのペア設定を自動で行います。ない場合はペア設定コードを自分で入力する必要があります。

## 手順2: Shizukuを起動

起動方法は端末によって異なります。

- **Root化した端末:** Shizuku-Nextで **Start** をタップし、Root管理アプリで許可します。手順3へ進みます。
- **Android 7〜10:** `adb` が使えるパソコンが必要です。[Shizukuガイド](https://shizuku.rikka.app/guide/setup/)に従ってから手順3へ進みます。
- **Android 11以降:** 下の説明どおりワイヤレスデバッグを使います。

### 開発者向けオプションをオンにする

1. Androidの設定で **デバイス情報** を開きます。
2. **ビルド番号** を7回タップし、**これでデベロッパーになりました** と表示されるまで続けます。

**ビルド番号** が見つからない場合は、**ソフトウェア情報** などのサブメニューにあることがあります。設定内の検索でも探せます。

### ワイヤレスデバッグをオンにする

自宅など信頼できるWi-Fiでのみ行ってください。公共のWi-Fiでは、他人が端末を操作しようとする可能性があります。

1. Androidの設定で **開発者向けオプション** を開きます。多くの端末では **システム** の中にあります。
2. **デバッグ** の項目で、スイッチではなく **ワイヤレスデバッグ** の文字をタップします。

   ![開発者向けオプションのデバッグ項目にあるワイヤレスデバッグ](https://raw.githubusercontent.com/Fate-Grand-Automata/FGA/0fb6f094ba12990ab494734f7ced1f003767df02/wiki/img/shizuku/developer-options.png)

3. **ワイヤレスデバッグを使用** をオンにします。
4. **このネットワークで常に許可する** にチェックを入れ、**許可** をタップします。

   ![このネットワークでワイヤレスデバッグを許可するか確認する画面](https://raw.githubusercontent.com/Fate-Grand-Automata/FGA/0fb6f094ba12990ab494734f7ced1f003767df02/wiki/img/shizuku/allow-network.png)

これでShizuku-Nextが自動でペア設定して起動します。メイン画面に **Running** と表示されます。**Stopped** のままなら **Start** をタップします。

![Runningと表示したShizuku-Next](https://raw.githubusercontent.com/Fate-Grand-Automata/FGA/0fb6f094ba12990ab494734f7ced1f003767df02/wiki/img/shizuku/running.png)

**USBデバッグ** をオンにする必要はありません。

### ワイヤレスデバッグがうまくいかない場合

一部の端末はワイヤレスデバッグを制限しています。その場合、Shizukuが起動しないか、起動してもFGAがタップやスクリーンショットをできません。端末に合った設定を確認してください。特に記載がなければ開発者向けオプションにあります。

| 端末 | 設定 |
|---|---|
| Xiaomi、POCO（MIUI） | **USBデバッグ（セキュリティ設定）** をオンにします。「USBデバッグ」とは別のスイッチです。 |
| OPPO、OnePlus（ColorOS） | **権限の監視** をオフにします。ColorOS 17（Android 17）では **システム最適化を無効化** という名前で、これをオンにします。 |
| Meizu（Flyme） | **Flyme決済保護** をオフにします。 |
| GrapheneOS | 設定 → セキュリティの **Secure app spawning** をオフにする必要がある場合があります。 |

## 手順3: FGAでオンにする

1. FGAのサービスが動いている場合は停止します。
2. **オプション → その他** で **ユーザー補助と画面キャプチャの代わりにShizukuを使う** をオンにします。
3. ShizukuがFGAに使用を許可するか確認します。**Always allow**（元のShizukuアプリでは **常に許可**）をタップします。

   ![FGAのShizukuへのアクセスを許可するか確認する画面](https://raw.githubusercontent.com/Fate-Grand-Automata/FGA/0fb6f094ba12990ab494734f7ced1f003767df02/wiki/img/shizuku/allow-fga.png)

4. Shizuku-Nextの下部の2番目のアイコン（アプリタブ）を開き、FGA(mod)がオンになっているか確認します。画像はオリジナル版FGAのもので、FGA(mod)は **FGA(mod)**、パッケージは正式版が `io.github.fate_grand_automata.cardcount`、ベータ版が `io.github.fate_grand_automata.beta` と表示されます。

   ![Shizuku-Nextのアプリタブでオンになっている FGA](https://raw.githubusercontent.com/Fate-Grand-Automata/FGA/0fb6f094ba12990ab494734f7ced1f003767df02/wiki/img/shizuku/apps-tab.png)

5. FGAのサービスを開始します。ユーザー補助や画面キャプチャは確認されなくなります。

スイッチがオンにならない場合は、スイッチの下に理由が表示されます。

- **Shizukuサービスが実行されていません。先にShizukuアプリで開始してください。** 手順2でShizukuを先に起動します。
- **Shizukuの権限が拒否されました** ShizukuアプリでFGA(mod)を許可してから、もう一度オンにします。

## 端末を再起動した後

Rootがない場合、端末を再起動するとShizukuは停止します。FGAを使う前にもう一度起動します。

1. 前と同じWi-Fiに接続します。
2. 開発者向けオプションで **ワイヤレスデバッグを使用** をオンにします。
3. Shizuku-Nextが自動で起動します。**Stopped** なら **Start** をタップします。

## オンにすると変わること

- タップ、スワイプ、スクロール、2本指のピンチとスクリーンショットをShizukuで行います。そのため[ウィークリーミッション周回](Weekly-Mission-Route-JA.md)もShizukuモードで使えます。**Root権限でスクリーンショットを撮影する** がオンでもShizukuを使います。
- **ゲームサーバー: 自動検出** は、いま開いているFGOアプリをShizukuに問い合わせます。
- **画面録画** をすべてのAndroidバージョンで使えます。
- ホーム上部に **Shizuku モード** と表示されていれば、Shizuku が使えます。**Shizuku モード: 未接続** をタップすると、接続と権限を再確認します。

## FGA(mod)でまだできないこと

- [ゲームエリアのプレビュー](Game-Area-Preview-JA.md)の枠の表示には、ユーザー補助サービスが必要です。

## トラブルシューティング

サービスの開始時に **「Shizukuを使用できません」** と表示される場合: Shizukuが起動していないか、FGA(mod)に権限がありません。Shizukuアプリを開いて起動し、許可済みアプリの一覧にFGA(mod)があるか確認してください。

スクリプトの開始時や実行中にShizukuを使えない場合は、次のどちらかが表示されます。

- **「Shizukuサービスが実行されていません」**: Shizukuが停止しました。Shizukuアプリでサービスを開始してください。
- **「FGAとShizukuサービスの接続が切れました」**: Shizukuは起動していますが、FGA(mod)との接続が切れたか、FGA(mod)に権限がありません。Shizukuアプリでサービスを再起動し、許可済みアプリの一覧にFGA(mod)があるか確認してから、もう一度お試しください。

**Shizukuが勝手に停止する場合:**

- Shizukuがバックグラウンドで動けるようにします。[dontkillmyapp.com](https://dontkillmyapp.com)を参照してください。
- 開発者向けオプションとUSBデバッグをオンのままにします。
- Android 11以降では、開発者向けオプションの **adb 認証の自動取り消しを無効化** をオンにします。
- 開発者向けオプションの **デフォルトのUSB設定** を **データ転送なし** にします。

Shizuku自体の起動の問題は、[Shizukuガイド](https://shizuku.rikka.app/guide/setup/)のFAQを参照してください。

ユーザー補助サービスと画面キャプチャに戻すには、設定をオフにしてFGAのサービスを再起動します。

## Root権限で直接実行する（Shizukuアプリなし）

ホーム上部に **Root モード** と表示されていれば、Root 権限が使えます。**Root モード: 権限なし** をタップすると、権限を再確認します。

Root化端末やエミュレーターでは、Shizukuをインストールせずに **オプション → その他 → ユーザー補助と画面キャプチャの代わりにRootを使う** をオンにすることで、同じタップ・キャプチャ・サーバー自動判定サービスをRoot権限（`RootService`）で実行できます。**Shizukuを使う** とは同時にオンにできず、サービスを停止すると接続とすべてのミラーを解放します。
