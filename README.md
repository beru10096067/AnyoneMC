<img src="docs/icon.svg" width="96" align="left" alt="">

# AnyoneMC

**誰でも、自分のマイクラサーバーを。**<br>
Androidスマホ1台で Minecraft Java版のサーバーを開くアプリです。PCも、rootも、Termuxも要りません。

<br clear="left">

> NOT AN OFFICIAL MINECRAFT PRODUCT. NOT APPROVED BY OR ASSOCIATED WITH MOJANG OR MICROSOFT.

[English](README.en.md) | **日本語**

## できること

| | |
|---|---|
| サーバーを作る | 種類とバージョンを選ぶだけで、必要なファイルを配布元から取得 |
| 対応する種類 | Vanilla / Paper / Purpur / Folia / Gale / Fabric / Forge（1.17.1以降）/ NeoForge（1.20.1以降） |
| 友達を呼ぶ | playit.gg に1回ログインすると、サーバーの起動に合わせて自動でつながる |
| 自動で軽くする | 待機中のCPU使用を減らす、充電中に地形を先に作る、速いコアを選ぶ、同じ計算を省く（Forge 1.20.1） |
| 管理 | コンソール、ファイル編集、プラグインとMod、データパック、バックアップ、プレイヤー管理 |

画面の言語は中国語、英語、フランス語、スペイン語、ロシア語です（一部の新しい画面は日本語）。

## 必要なもの

- Android 8.0 以上、CPU が `arm64-v8a` の端末
- 空き容量 200MB 以上（ワールドの分は別に必要）

## 使い方

1. [Releases](https://github.com/beru10096067/AnyoneMC/releases) から APK を入れる
2. 右下の **+** を押し、種類、バージョン、メモリを選んで作成する
3. コンソールで起動する
4. 友達と遊ぶときは、一覧の上にある「友達を呼ぶ」を開く

Android 12 以降では、OS がサーバーを途中で終了させることがあります。開発者向けオプションに「子プロセスの制限を無効化」があれば、オンにすると防げます。

## 以前のアプリからの引っ越し

AnyoneMC は別のアプリとして入るため、ワールドは自動では移りません。元のアプリは、移し終えるまで消さないでください。

画面が英語のときの表示名で書いています。

1. 元のアプリでサーバーを止め、「Backup」で全体（世界だけではない方）をバックアップし、ダウンロードの形のボタンで書き出す
2. AnyoneMC で、同じ種類とバージョンのサーバーを作る
3. そのサーバーの「Backup」で「Import a backup file」を押して書き出したファイルを選び、一覧に出たら復元ボタンを押す

## ビルド

JDK 21 と Android SDK（platform 34、build-tools 34.0.0）が必要です。

```bash
./gradlew testDebugUnitTest assembleRelease
```

署名鍵は `local.properties` の `RELEASE_STORE_FILE` / `RELEASE_STORE_PASSWORD` / `RELEASE_KEY_ALIAS` / `RELEASE_KEY_PASSWORD` で指定します。なければ仮の鍵で署名します。
GitHub で公開するときは、Secrets に `KEYSTORE_B64` と `KEYSTORE_PASSWORD` を登録し、Actions の「APKを公開」を実行します。

## 元のプロジェクトとライセンス

AnyoneMC は [TinyMCServer](https://github.com/TinyMCServer/TinyMCServer) v1.4.9（コミット `e9967b6`）を、beru10096067 が 2026-12-22 から改変したものです。**TinyMCServer の公式版ではありません。** AnyoneMC の不具合を元のプロジェクトへ報告しないでください。

- ライセンスは元と同じ [GNU AGPL v3.0](LICENSE) です。
- 元の作者は starclimber ほか TinyMCServer の開発者です。変更点は [CHANGELOG.md](CHANGELOG.md) にあります。
- OpenJDK、frp、playit などの同梱部品の出どころとライセンスは [NOTICE](NOTICE) にあります。
- コードの内部のパッケージ名 `dev.tinymcserver.app` は、元の修正を取り込みやすくするために残しています。
