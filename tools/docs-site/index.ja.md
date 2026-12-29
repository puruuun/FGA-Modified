---
hide:
  - navigation
  - toc
---

# FGA(mod) ユーザーマニュアル

このサイトは **FGA(mod)** のユーザーマニュアルです。FGA(mod) は *Fate/Grand Order* の周回を補助する Android アプリ [Fate/Grand Automata](https://github.com/Fate-Grand-Automata/FGA) の修正版です。

- 標準の自動操作はユーザー補助サービスでタップなどを行います。root 権限は不要です。
- インストールは Android 7 以降の ARM 端末、アプリ内更新は Android 9 以降、ログ収集は Android 10 以降に対応します。公式 JP のログ収集には root 権限が必要です。
- ログ収集はアカウント概要や獲得記録を端末に保存します。[サポート一覧フィルター](scripts/Support-List-Filter-JA.md)をオンにすると、ゲームに渡すサポート一覧の応答だけを絞り込みます。ゲームからサーバーへのリクエストは変更しません。

!!! note "テスト範囲"
    KR（韓国）・JP（日本）サーバーに限定してテストしています。他のサーバーでの動作は確認していません。

## インストール

[最新の正式版 (GitHub Releases)](https://github.com/puruuun/FGA-Modified/releases/latest)　·　正式版リリースノート {{stable_notes}}

- 現在の開発ベータ版は非公開テスト用です。GitHub に残っている過去のベータ版は最新のテスト版ではありません。 開発ベータ版は正式版とは**別のアプリ**（`io.github.fate_grand_automata.beta`）としてインストールされます。正式版の設定は引き継がれません。
- GitHub Releases および Obtainium 以外から入手した APK はインストールしないでください。
- 詳しいインストール手順と初期権限の設定は[インストール案内](scripts/Installation-JA.md)、ログ収集を始める設定は[ログ収集の初期設定](scripts/Log-Collection-Setup-JA.md)、オリジナル版からの移行は[オリジナルFGAのデータを取り込む](scripts/Original-FGA-Import-JA.md)をご確認ください。

## 機能ガイド

[ホームと操作モードの状態](scripts/Home-Controls-JA.md) · [コマンド開始条件](scripts/Card-Count-Start-JA.md) · [サポート一覧フィルター](scripts/Support-List-Filter-JA.md)

## お問い合わせ

不具合の報告やご要望は [GitHub Issues](https://github.com/puruuun/FGA-Modified/issues) までお寄せください。
