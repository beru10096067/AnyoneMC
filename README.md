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
| 対応する種類 | Vanilla / Paper / Purpur / Folia / Gale / Fabric / Forge / NeoForge |
| 対応する版 | 配布元にサーバーがある版。Vanilla は 1.2.5 以降、Forge は 1.6.1 以降、NeoForge は 1.20.1 以降 |
| 友達を呼ぶ | playit.gg に1回ログインすると、サーバーの起動に合わせて自動でつながる |
| 自動で軽くする | 待機中のCPU使用を減らす、充電中に地形を先に作る、速いコアを使う、Mob・壁・ホッパーなどの計算を軽くする（Vanilla・Fabric・Forge・NeoForge の 1.14.4〜26.4.1。Paper・Purpur の 1.17〜26.4.1 は一部） |
| 管理 | コンソール、ファイル編集、プラグインとMod、データパック、バックアップ、プレイヤー管理 |

画面の言語は日本語、英語、中国語、フランス語、スペイン語、ロシア語です。端末の言語に合わせて自動で決まり、「設定」で変えられます。

## 必要なもの

- Android 8.0 以上、CPU が `arm64-v8a` の端末
- 空き容量 300MB 以上（ワールドの分は別に必要）

## 使い方

1. [Releases](https://github.com/beru10096067/AnyoneMC/releases) から APK を入れる
2. 右下の **+** を押し、種類、バージョン、メモリを選んで作成する
3. コンソールで起動する
4. 友達と遊ぶときは、ホームの上にある「友達を呼ぶ」を開き、番号の順に進める

Android 12 以降では、OS がサーバーを途中で終了させることがあります。開発者向けオプションに「子プロセスの制限を無効化」があれば、オンにすると防げます。

## 以前のアプリからの引っ越し

AnyoneMC は別のアプリとして入るため、ワールドは自動では移りません。元のアプリは、移し終えるまで消さないでください。

元のアプリは英語、AnyoneMC は日本語のときの表示名で書いています。

1. 元のアプリでサーバーを止め、「Backup」で全体（世界だけではない方）をバックアップし、ダウンロードの形のボタンで書き出す
2. AnyoneMC で、同じ種類とバージョンのサーバーを作る
3. そのサーバーの「バックアップ」で「ファイルから取り込む」を押して書き出したファイルを選び、一覧に出たら復元ボタンを押す

## ビルド

JDK 21 と Android SDK（platform 34、build-tools 34.0.0）が必要です。

```bash
./gradlew testDebugUnitTest assembleRelease
```

署名鍵は `local.properties` の `RELEASE_STORE_FILE` / `RELEASE_STORE_PASSWORD` / `RELEASE_KEY_ALIAS` / `RELEASE_KEY_PASSWORD` で指定します。なければ仮の鍵で署名します。
GitHub で公開するときは、Secrets に `KEYSTORE_B64` と `KEYSTORE_PASSWORD` を登録し、Actions の「APKを公開」を実行します。

## ライセンス

[GNU AGPL v3.0](LICENSE)。[TinyMCServer](https://github.com/TinyMCServer/TinyMCServer) v1.4.9（starclimber ほか）を 2026-12-22 から改変した非公式版です。[変更点](CHANGELOG.md)・[同梱部品](NOTICE)
