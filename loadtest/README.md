# 負荷テストアプリ

1回押すだけで、サーバーに関係する負荷を全部測るアプリです。本体とは別のアプリとして入ります。

APK: https://github.com/beru10096067/AnyoneMC/releases/tag/loadtest （新しい版も同じ場所に置き換え、アプリが知らせます）

| 測るもの | 内容 |
|---|---|
| 地形計算 | 1.20.1と同じ地形を CPU 1コア / 全コア / GPU（Vulkan 1.0） / 同時 で計算。GPUとCPUの結果も照合 |
| メモリ・保存 | 転送速度と待ち時間、読み書きの速さ、小さな保存の回数 |
| 本物のサーバー | 公式 1.20.1 を本体と同じ Java 17 で動かし、起動・待機・生成・Mob 300体 を測る。今のアプリと同じ動かし方、地表と洞窟を並列に作る場合、さらに地形をGPUで計算する場合を比べる |

## GPUを使ったサーバー

部品は本体と同じ `tools/terrain` です。テストでは公式サーバー 1.20.1 を使います。サーバーのファイルは書き換えず、動かすときにメモリの中で差し替えます。

| 部品 | 役割 |
|---|---|
| `tools/terrain/native/agent.cpp` → `libterrain.so` | Javaに読み込まれ、地形をGPUで8×8チャンクずつ計算して渡す |
| `tools/terrain/patcher` | 地形を作る処理の入口と出口に呼び出しを足す（ASM 9.6、BSD 3-Clause） |
| `tools/terrain/hook` | 計算結果をチャンクに書く。最初の8チャンクと、その後256チャンクごとに公式の計算と比べる |

次の場合は、公式の計算に自動で任せます: GPUが使えない、公式の地形と合わない、村などの構造物のまわり、オーバーワールド以外、高さが違うワールド、古い版のチャンクとのつなぎ目。

## 新しいテストを足すとき

1. `native/bench.cpp` か `ServerTest.java` に足し、`MainActivity.java` の `STEPS` と `work()` に並べる
2. `AndroidManifest.xml` の `versionCode` と `versionName` を1つ上げる
3. main に入れて、Actions の「[負荷テストアプリを公開](https://github.com/beru10096067/AnyoneMC/actions/workflows/loadtest.yml)」で Run workflow を押す

手元で作るときは `ANDROID_HOME=… NDK=… KS=… KSP=… loadtest/build.sh 出力.apk` です。

署名鍵、Mojangのファイル、そこから作るコード（`loadtest/build/`）はコミットしません。
計算が公式と同じかは、`verify/VanillaDump.java` と `verify/cmp.py` で突き合わせます。
