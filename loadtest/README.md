# 負荷テストアプリ

1回押すだけで、サーバーに関係する負荷を全部測るアプリです。本体とは別のアプリとして入ります。

APK: https://github.com/beru10096067/AnyoneMC/releases/tag/loadtest （新しい版も同じ場所に置き換え、アプリが知らせます）

| 測るもの | 内容 |
|---|---|
| 地形計算 | 1.20.1と同じ地形を CPU 1コア / 全コア / GPU（Vulkan 1.0） / 同時 で計算。GPUとCPUの結果も照合 |
| メモリ・保存 | 転送速度と待ち時間、読み書きの速さ、小さな保存の回数 |
| 本物のサーバー | 公式 1.20.1 を本体と同じ Java 17 で動かし、起動・待機・生成・Mob 300体 を測る。使えるコアが今のままの場合と、速いコアだけ、全コアに広げた場合を比べる |

## 新しいテストを足すとき

1. `native/bench.cpp` か `ServerTest.java` に足し、`MainActivity.java` の `STEPS` と `work()` に並べる
2. `AndroidManifest.xml` の `versionCode` と `versionName` を1つ上げる
3. main に入れて、Actions の「[負荷テストアプリを公開](https://github.com/beru10096067/AnyoneMC/actions/workflows/loadtest.yml)」で Run workflow を押す

手元で作るときは `ANDROID_HOME=… NDK=… KS=… KSP=… loadtest/build.sh 出力.apk` です。

署名鍵、Mojangのファイル、そこから作るコード（`loadtest/build/`）はコミットしません。
計算が公式と同じかは、`verify/VanillaDump.java` と `verify/cmp.py` で突き合わせます。
