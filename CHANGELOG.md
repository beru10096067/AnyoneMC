# 更新日志
# Changelog

本项目的版本变更记录。 / Release notes for this project.

---

## [1.0.0-beta17] — 2027-01-02（AnyoneMC）

- beta16 で Forge 1.20.1 だけに入れた「遊んでいる間の処理を軽くする仕組み」を、公式・Fabric・Forge・NeoForge の 1.18〜26.4.1（34版、配布されている125通りの組み合わせ）に広げた。設定も Mod の導入も要らない。
- 125通りに、下の 1.14.4〜1.17.1 の34通りと Paper・Purpur の64通りを足したすべてで、省いた計算を1つずつ元の計算と比べ、違いは0件だった。Create などの Mod を入れた9つの構成と、地形の高速化を同時に使う5つの構成でも0件だった。
- PCの測定（2コア、2回平均、7つの構成）で、サーバーの主な処理にかかるCPU時間は、この仕組みなしより Mob 400体で22〜42%、牧場で35〜42%短い。ふつうの世界はプレイヤーが入れる4構成で5〜21%短い。
- ホッパー960個は、公式 1.18.2・1.21.11、Fabric 1.21.1、Forge 1.19.2 で16〜27%短い。NeoForge 1.21.1 は差がなく、公式 26.4.1 では1回の処理あたり0.2〜0.5ミリ秒長くなった。
- 軽量化Mod の Lithium と比べると、Fabric 1.21.1 では牧場が約15%短く、ほかの3場面は差が5%以内。Fabric 26.4.1 では Mob と牧場は同じくらいで、ホッパーは Lithium のほうが短い（0.96 対 1.45 ミリ秒）。
- Lithium などの Mod が同じ場所を変えているときは、その部分だけ自動で使わない。Lithium を入れた構成では、ほとんどの部分が Lithium に任せる形になる。
- 分割された体を持つ Mob（エンダードラゴンのような作り）を Mod が足したとき、ぶつかる相手の記録から漏れることがある点を直した。
- 1.14.4〜1.17.1 の公式・Fabric・Forge にも広げた（12版）。公式 1.14.4・1.16.5・1.17.1 と Forge 1.16.5 の測定（2コア、2回平均）では、CPU時間が Mob 400体で43〜47%、牧場で41〜46%、ふつうの世界で26〜31%、ホッパー960個で4〜10%短い。
- Paper と Purpur の 1.17〜26.4.1 でも使えるようにした。Paper が自分で作り直している所は Paper に任せ、残りの所だけを軽くする。
- Paper 1.21.11 の測定（2コア、2回平均）では、CPU時間が Mob 400体で約13%、牧場で約7%、ふつうの世界で約12%短い。ホッパー960個は約7%長く、2回の差と同じくらいで、効果は確かめられなかった。Purpur 1.21.11 は順に約16%、約10%、約5%短く、ホッパーは約25%短い。
- 同じ条件で、Paper に軽量化プラグインを入れた場合とも比べた。LagFixer 1.7.2 は、牧場が落ちている物を減らす（358→219）ぶん約42%短く、Mob 400体は Paper そのままと同じくらい。ClearLag++ 2.0.5 は、Mob を400体から279体に、牧場の数を358から179に減らして、約11%と約47%短い。この仕組みは、Mob も物も減らさない。
- 体が触れているブロックの確認を、まわりが空気だけのときは省くようにした（1.21.5 以降）。
- Forge 1.16.3・1.16.4 が、Java 8 の新しい版では起動しなかった不具合を直した。
- Paper・Purpur の 1.17 が「Java 16 まで」と表示して起動しなかった不具合を直した。
- 1.14〜1.16.5 のサーバーでも、待機中のCPU使用を減らす仕組みが働くようにした（公式 1.14.4 の測定で、1秒あたり82ミリ秒から27ミリ秒）。速いコアの自動選択は、1.16.5 以前のすべての版で働くようにしたが、効果は確かめていない。
- 1.14.3 以前、Paper の 1.16.5 以前、Folia、Gale は対象外。
- スマホの実機での動きと速さは未確認。

---

## [1.0.0-beta16] — 2027-01-02（AnyoneMC）

- Forge 1.20.1 で、遊んでいる間の処理を軽くした。Mob の行動選び、壁や床の計算、近くの相手探し、ホッパー、自然発生、作物などの成長、装備の確認を対象に加えた。設定も Mod の導入も要らない。
- PCの測定（2コア、2回平均）で、サーバーの主な処理にかかるCPU時間は beta15 より、ふつうの世界で約21%、Mob 400体で約25%、牧場で約31%、ホッパー960個で約27%短い。
- 軽量化Mod の Radium 0.12.4 と同じ条件で比べても、4つの場面すべてで短かった（3回平均で約6〜21%）。
- 省いた計算をすべて元の計算と比べ、違いは0件だった。ブロックを次々に変える試験と、Create など10個の Mod、ModernFix と FerriteCore、Valkyrien Skies、Radium をそれぞれ入れた構成でも確かめた。Mod が同じ場所を変えているときは、その部分だけ自動で使わない。
- Mob を減らす、描画距離を下げるなど、遊び方が変わることはしていない。
- 手法は Lithium と Radium を参考にした（NOTICE に記載）。
- スマホの実機での動きと速さは未確認。

---

## [1.0.0-beta15] — 2026-12-30（AnyoneMC）

- 同じ版のサーバーを2つ以上作るとき、サーバー本体を1つだけ持つようにした。2つ目からは本体のダウンロードがなく、公式サーバーなら1つあたり約110MBの空きが増える。この版より前に作ったサーバーは、本体を入れ直すと切り替わる。Fabric・Forge・NeoForge は対象外。
- 古いログと、落ちたときの記録を、サーバーの起動時に自動で片付ける（30日より前のもの。または合計50MBを超えた古い分）。
- ダウンロードの途中で電波が切れても、続きから取り直す。
- ダウンロード中の、細かすぎる進み具合の更新をやめた。ダウンロードと展開が、通知の更新を待って遅くなることがあった。
- スマホの実機での動きは未確認。

---

## [1.0.0-beta14] — 2026-12-30（AnyoneMC）

- バックアップを、前の回から変わった部分（チャンク）だけ保存する形にした。PCの公式1.21.1で5回続けて作ると、合計は1つずつ zip にした場合の約3分の1だった。
- ワールドを自動でバックアップするようにした。サーバーが正常に止まった直後と、動いていて全員が抜けた後（1時間に1回まで）に作る。空き容量が少ないとき（残り1GBを切るとき）は作らない。
- 古い自動バックアップは、新しい3回、最近の5日分、最近の3週分を残して自動で消す。手動で作ったものは自動では消さない。
- 自動バックアップの途中でもサーバーを起動できる（バックアップの方を取りやめる）。
- 書き出しは今までどおり1つの普通の zip。前の版で作った zip もそのまま戻せる。
- スマホの実機での動きは未確認。

---

## [1.0.0-beta13] — 2026-12-30（AnyoneMC）

- アプリを小さくした。APK は約7.5MB（beta12 は約141MB）。サーバーを動かす Java は、作るサーバーに要る版だけを最初の1回にダウンロードする（1つ約23〜27MB）。使わないコードと画像も外した。
- Java から、サーバーが使わない開発用の部品（コンパイラやデバッガなど）を外した。入れた後の大きさは1つ約30MB小さい。残した部品の中身は変えていない。
- 前の版で入れた Java はそのまま使う。小さい方に替えたいときは「設定 → JREの管理」の「再インストール」を押す。
- 「再インストール」は、新しい方の準備が終わるまで今の Java を消さないようにした。ダウンロードは途中で取り消せる。
- スマホの実機での動きは未確認。

---

## [1.0.0-beta12] — 2026-12-30（AnyoneMC）

- 誰も遊んでいない時間が2分続いたら、使っていないメモリを自動で端末へ返す。PCの公式1.21.1で、2,042 → 664MB。戻ってきた後の地形生成のCPU時間は変わらなかった。遊んでいる間の動きは変えない。人が増えればまた必要な分だけ使う。
- 地形の作り置き中とバックアップ中は返さない。Java 8 で動く 1.16.5 以前は対象外。
- 直した不具合: Android 11 以降の仕組み（メモリの番地に付く印）と Java 17・21 の相性で、サーバーがまれに突然落ちることがある。スマホ用の Java を Android 12 の部品で動かした確認では、起動を繰り返すと何度か落ちたものが、直した後は20回続けて落ちなかった。
- スマホの実機での動きは未確認。

---

## [1.0.0-beta11] — 2026-12-30（AnyoneMC）

- Mod との競合を減らした。Mod が地形づくりのどこに手を入れているかを起動時に中身から調べ、ぶつかる部分だけ元の計算に戻す。Mod の名前の一覧に頼らないので、知らない Mod でも働く（Mixin という一般的な方法で手を入れる Mod が対象）。
- 直した不具合: YUNG's Better Strongholds など、構造物のまわりの地形を整える Mod を入れると、beta10 ではその整えが抜け、要塞のまわりに穴が残った（Fabric 1.21.1 で確認。beta9 も同じ作り）。
- どの Mod に合わせて元の計算に戻したかを、サーバーのログに日本語・英語・中国語で出す。
- PCで、20個以上の Mod をまとめて入れた構成3つを含めて確かめた。スマホの実機での動きは未確認。

---

## [1.0.0-beta10] — 2026-12-29（AnyoneMC）

- 新しい地形を速く作る仕組みを、1.20.1 だけから 1.19〜26.2 の28の版へ広げた。対象は Vanilla・Fabric・Forge・NeoForge。設定も Mod も要らない。
- 28の版すべてで、地形の計算とできあがった世界（ブロック、光、高さの表、液体の更新予定）を、PCで公式と比べて確かめた。地形の計算の違いは約25億ブロックで3ブロック。1.21.8 以降の NeoForge だけ、約2チャンクに1ブロック違う。
- Mod と一緒の動きも、PCで確かめた（Forge 1.20.1、Fabric 1.21.1、NeoForge 1.21.1。Create、Mekanism、Biomes O' Plenty、Lithium、Moonrise など34個）。地形の設定や計算を変える Mod（Terralith、Tectonic、C2ME、Noisium）があると、地形の形は元の計算で作る。
- まだ対象でないもの: 1.18.2 以前と 26.3 以降（地形の作り方が違う）、Paper 系。今までどおり動く。
- スマホの実機での動きは未確認。

---

## [1.0.0-beta9] — 2026-12-29（AnyoneMC）

- 1.20.1 の Vanilla・Fabric・Forge・NeoForge で、新しい地形を作るのを速くした。地形の形をスマホのGPUで計算し、地表と洞窟を複数のコアで並べて作る。サーバーのファイルは書き換えず、Mod も要らない。
- GPUで正しく速く計算できるかを、最初の起動時に別のプロセスで1回だけ試す。使えない端末では同じ計算をCPU（C++）で行い、それも合わなければ元の計算に戻す。機種名では分けない。
- Xiaomi 15T Pro の公式サーバーでは、毎秒 24.4 → 44.8 チャンク、1チャンクのCPU時間は 106 → 67 ミリ秒（テスト用アプリで各1回）。本体での動きと、ほかの機種、Fabric・Forge・NeoForge の実機での動きは未確認。
- 公式の計算と比べた約6億8,800万ブロックのうち、GPUの計算で違ったのは71ブロック。CPU（C++）では違いなし。
- 地形の設定を変えるデータパックや Mod を入れた世界では、地形の形は元の計算を使う。
- 「友達を呼ぶ」の画面と、起動時の動作のお知らせを、日本語・英語・中国語でそろえた。

---

## [1.0.0-beta8] — 2026-12-27（AnyoneMC）

- 端末がアプリに使わせていない速いコアを、サーバーの起動時に自動で足す。サーバーの種類と版を問わない。使えるコアは減らさず、足せない端末では今までどおり起動する。
- Xiaomi 15T Pro の公式サーバー 1.20.1 では、使えるコアが3個から速い4個になり、地形の生成が毎秒 12.8 → 16.9 チャンク、起動が 44 → 37 秒、1チャンクの CPU 時間が 150 → 137 ミリ秒になった（テスト用アプリで各1回）。
- 本体に組み込んだ状態と、アプリが裏に回ったときや画面を消したときの動きは、実機では未確認。

---

## [1.0.0-beta7] — 2026-12-26（AnyoneMC）

- 1.16.5 以前のサーバーに対応した。Java 8 を同梱し、版に合わせて自動で選ぶ。Vanilla は 1.2.5 から、Forge は 1.6.1 から、Paper・Purpur・Fabric は配布元にあるすべての版。
- 版の選択を、数字で絞り込める一覧にした。
- 古い版に合わせて、難易度の書き方、保存の命令、参加と退出の検出、名簿の読み方を切り替える。
- チャットからサーバーを乗っ取れる Log4j の欠陥（Log4Shell）を、1.18 以前でふさぐ。
- JIT の「コンパイル用スレッド1本」を選ぶとサーバーが起動しなかったのを直した。
- 1.16.5 以前では、待機中のCPU使用を減らす機能と速いコアを選ぶ機能は働かない。充電中に地形を先に作る機能は 1.13.1 から。
- 対応できない版: 配布元にサーバーが無い Vanilla 1.2.4 以前、導入に必要なファイルが消えている Forge 1.5.2 以前。
- スマホの実機では未確認。

---

## [1.0.0-beta6] — 2026-12-26（AnyoneMC）

- 新しい版が GitHub に公開されると、アプリを開いたときに知らせる。実験版を使っている人には実験版も知らせる。以前は安定版だけを見ていて、beta の更新に気づけなかった。
- ダウンロードからインストール画面を開くところまで、アプリの中で進められるようにした。手順は画面に順番で出る。ワールドと設定はそのまま残る。
- ダウンロードしたファイルは、GitHub が公開している SHA-256 と照合してから使う。
- サーバーの稼働中は、更新でアプリが閉じてしまわないようにインストールを止める。
- 自動の確認は最初から入。「設定 → 起動時に新しい版を確認」で切れる。

---

## [1.0.0-beta5] — 2026-12-26（AnyoneMC）

- 「友達を呼ぶ」を番号付きの手順にした。最初の準備（playit.gg を開く → 承認する → アドレスを受け取る）と、遊ぶときの手順（起動する → アドレスを送る → 友達が入る）を分け、いまの番の手順に説明とボタンを出す。
- 入口を見つけやすくした。サーバーがまだ無くてもホームの上に出し、ホーム右上の frp のボタンも「友達を呼ぶ」に変えた。サーバー画面の上には、友達用アドレスと送るボタンを出す。
- frp の機能を外した。以前の版で入れた frp の設定は、更新後の最初の起動で消える。
- beta4 は公開していない番号。

---

## [1.0.0-beta3] — 2026-12-26（AnyoneMC）

- 画面を日本語にした。端末の言語が日本語なら、自動で日本語になる。以前の版で英語になっていた日本語の端末も、更新後に一度だけ日本語へ切り替わる。言語は「設定 → 言語」で変えられる。
- 英語などの画面で中国語のまま出ていた文字（設定、診断、frp など）を直した。

---

## [1.0.0-beta2] — 2026-12-24（AnyoneMC）

- 最初の案内画面の題名とボタン、画面下の通知が、時刻やナビゲーションバーと重ならないようにした。

---

## [1.0.0-beta1] — 2026-12-24（AnyoneMC）

TinyMC Personal 1.6.0-p5 までの内容をすべて引き継ぎ、AnyoneMC として独立した最初の版。

- 名前、アイコン、説明文、リンク、更新確認の接続先を AnyoneMC のものに変えた。
- アプリのIDを `io.github.beru10096067.anyonemc` に変えた。以前のアプリとは別に入り、データは自動では引き継がない。
- バックアップ画面に「ファイルから取り込む」を追加。以前のアプリや別の端末で書き出したバックアップを復元できる。
- 元の TinyMCServer のサイト用ファイルと Issue テンプレートを外した。
- スマホの実機では未確認。

---

## [1.6.0-p5] — 2026-12-24（個人用フォーク、試作）

- 「友達を呼ぶ」を追加。最初に1回だけブラウザで playit.gg にログインして承認すると、トンネルの作成からアドレスの受け取りまでアプリが行う。ルーターの設定も Termux も要らない。
- 次からは、サーバーの起動と停止に合わせて自動でつなぐ。アドレスは変わらず、共有ボタンで友達に送れる。サーバーごとにポートが違っても、動いているサーバーへ自動で向け直す（複数動いていれば、先に起動した方）。
- playit.gg の公式の接続ソフト playitd 2.1.1 を、無改変のソースから Android 向けにビルドして同梱（`tools/playit`）。連携の鍵は端末の中だけに置き、クラウドバックアップの対象から外す。
- 連携しなければ、playit.gg とは一切通信しない。
- スマホの実機と、実際のアカウントでのトンネル作成は未確認。

---

## [1.6.0-p4] — 2026-12-24（個人用フォーク、試作）

- まわりが変わっていなければ、同じ計算を繰り返さない（Forge 1.20.1）。Mob の水・壁・押し合いの判定、村人の探し物、自然発生の数え上げ、かまどなどの確認で、使ったブロックが前回から変わっていないときだけ結果を使い回す。Mod としては入れず、起動時にサーバーの処理へ入口を足す。ファイルは書き換えない。
- Mod が同じ処理に手を加えていれば、その部分の省略だけを自動で使わない。遊んでいる間も約1000回に1回は元の計算と比べ、食い違えばその省略を止める。コンソールに `memo:` で始まる行が出る。
- PC（Forge 1.20.1、Mob 400体）で1 tick が平均25.0msから21.8ms。Mob が少ない場面ではほぼ変わらない。スマホでは未計測。

---

## [1.6.0-p3] — 2026-12-24（個人用フォーク、試作）

- コアの割り当てを自動で選ぶ。スマホには速いコアと遅いコアが混ざっているため、遊んでいる最中に「OS任せ」「最速コア」「速いコア群」を数秒ずつ交互に試し、1 tick の重さが8%以上軽くなるものがあれば使い続ける。無ければ OS に任せる。約10分後に比べ直す。結果はコンソールに `コアの比較` として出る。
- 参加直後の重い時間は比べない。明らかに遅い割り当ては2回で打ち切る。

---

## [1.6.0-p2] — 2026-12-24（個人用フォーク、試作）

サーバーを軽くする処理を、Mod もプレイヤーの設定も使わず、アプリが自動で行う。描画距離、移動できる範囲、Mob の動きは変えない。

- 待機中の無駄な CPU 起床を減らす。起動時に小さな部品（`tools/phone-agent`）を読み込ませ、サーバー本体の待ち時間の定数だけを差し替える。ファイルは書き換えない。端末で読み込めない場合は使わずに起動する。
- 地形の作り置き。充電中でプレイヤーがいない間に、標準の `forceload` コマンドだけでスポーン地点から外側へオーバーワールドを生成する。範囲は空き容量から決める（8GB以上で半径1000ブロック、約280MB。それ未満で半径500ブロック、約70MB。空きが2GBを切ったら止める）。
- プレイヤーの参加、バックアップ、発熱（電池43℃以上、または Android の温度余裕 0.85 以上）で一時停止し、条件が戻ると再開する。強制終了しても続きから進む。ユーザーが自分で設定した forceload は残す。
- 1.6.0-p1 の Mod 自動導入、ワールドボーダー、描画距離の自動変更、設定項目を廃止した。1.6.0-p1 が設定したボーダーは次の起動時に元へ戻す。
- 対象外: Folia の作り置き（`forceload` が無い）、ネザーとエンドの作り置き。

---

## [1.5.0-p2] — 2026-12-22（個人用フォーク）

- Forge を 1.17.1 以降の各版に対応。推奨版を優先し、なければ最新版を使う。1.16 以前は Java 8 が必要なため、一覧に出さない。
- サーバーの種類に NeoForge（1.20.1 以降）を追加。正式版を優先し、なければ beta 版を使う。
- 引数ファイルを作らない Forge 1.20.3 は、起動用 jar から起動する。
- 既知の問題: Forge 1.21.9 (59.0.5) は、ワールドの保存後にプロセスが終わらないことがある（Forge 側の問題）。「停止」ボタンを使えば、約60秒後にアプリが終了させる。

---

## [1.5.0-p1] — 2026-12-22（個人用フォーク）

### Forge 1.20.1
- サーバーの種類に Forge（1.20.1 のみ）を追加。作成時に公式インストーラーの推奨版を取得し、内蔵 JRE で `--installServer` を実行する。
- 起動は `-jar` ではなく、インストーラーが作る `unix_args.txt`（実例フォルダの `forge-args.txt` にコピー）を使う。
- インストーラーは、サーバーと同じ GC・JIT 設定で動く。導入中はサーバーの起動・バックアップ・復元を止め、前景サービスで保護する。
- インストーラーが何も入れずに正常終了した場合も、失敗として扱う。
- 「Mod」画面の Modrinth 検索と保存先が Forge に対応。前提 Mod は自動では入らない。

### 共通
- サーバーのプロセスを jar のパスではなく、実例フォルダのパスで探す。

---

## [1.4.9-p2] — 2026-12-22（個人用フォーク）

- JRE 自検の④と深度探測が、JRE 17 と 21 で必ず失敗していた問題を修正。検査用の `selftest.jar` が Java 25 向けにビルドされていたため、Java 17 向けに作り直した。
- 検査用 jar を内容で比較し、アプリの更新後に古い jar が使われ続けないようにした。

---

## [1.4.9-p1] — 2026-12-22（個人用フォーク）

### 停止・再起動
- 停止後すぐに起動し直しても、前回の停止タイマーが新しいサーバーを止めない。
- コンソールやゲーム内の `stop` による正常終了を、クラッシュ扱いにしない（自動再起動もしない）。
- 停止中と自動再起動の待機中も、前景サービスと WakeLock を維持する。
- 10分以上安定して動いたら、自動再起動の回数を 0 に戻す。
- 応答しないプロセスは、SIGTERM（終了の依頼）の後に SIGKILL（強制終了）で止める。前回から残ったサーバーがあれば、終わらせてから起動する。
- 終了時の後始末（メモリ監視・トリガー・frp）を、異常終了でも必ず行う。

### データ保護
- 稼働中のバックアップは `save-off` → `save-all flush` → 圧縮 → `save-on` の順で行う。
- `level-name` を変えたワールドもバックアップする。対象がなければエラーにする。
- 復元は停止中だけ、確認のうえで行う。全部展開できてから置き換え、失敗したら元に戻す。
- ダウンロードは検証に通ってから置き換える。失敗しても既存の jar は残る。
- 実例一覧と `server.properties` を、書き込み途中で壊れない方法で保存する。

### 設定
- `server.properties` の変更が、次の起動で作成時の値に戻らない。
- 編集画面で保存しても、GC・JIT・追加 JVM 引数が初期値に戻らない。
- 起動引数の変更を、画面を開き直さなくても次の起動に反映する。
- 種類や MC バージョンを変えたら、サーバー jar を取り直す。
- ヒープの初期値と上限を端末の RAM に合わせ、Xms が Xmx を超えないようにする。

### Fabric・診断・性能
- Modrinth から入れた Mod を `mods/` に保存する。
- JVM のクラッシュログ（`hs_err_<pid>.log`）を正しく見つける。
- クラッシュ時の案内に JIT 設定を加える。
- コンソールの更新を 100ms ごとにまとめる。IP アドレスの取得と実例の削除は、画面とは別のスレッドで行う。

### ビルド
- Gradle Wrapper、自動テスト、GitHub Actions でのビルドを追加。本家用のミラー処理は削除。
- 更新の自動確認は初期状態でオフ（本家の APK は別アプリとして入るため）。

---

## [1.4.9] — 2026-12-19

### 新增 / Added

- **新增 Fabric 服务端**：创建实例时可选的第六种服务端。版本列表、loader 与 installer 版本取自 Fabric 官方 Meta 接口，下载的是可直接运行的服务端启动器 jar，首次启动会自动下载原版服务端与依赖库。Fabric 实例的「插件」页会自动切成「模组」：本地导入、链接下载、Modrinth 在线搜索都按模组处理（`mods/` 目录，搜的是 mod 而不是插件），控制台上的按钮也变成「导入模组」。
  **New server flavor: Fabric**: a sixth server flavor when creating an instance. The version list, loader and installer versions come from Fabric's official Meta API; the downloaded jar is a ready-to-run server launcher that fetches the vanilla server and its libraries on first start. For Fabric instances the Plugins page turns into Mods — local import, direct link and Modrinth search all work on mods (the `mods/` folder, searching for mods instead of plugins), and the console button reads "Import mod".

### 变更 / Changed

- 版本号 `1.4.8` → `1.4.9`（versionCode 24）。

---

## [1.4.8] — 2026-12-15

### 新增 / Added

- **首次启动提示「开始之前」**：第一次打开应用会看到一个可滚动的全屏提示页，内容包括应用简介、三个官方发布地址、问题反馈渠道、Android 12 及以上的子进程限制提醒，以及首次使用的下载大小提示与官网、更新日志链接。右下角按钮 5 秒倒计时（显示「请稍候 5s」）之后才变成「确定」，点左下角「取消」会直接退出应用；确认一次后不再出现。涉及链接用蓝色显示，安全与限制类提示用红色显示。
  **First-run notice "Before you start"**: the first launch shows a scrollable full-screen notice covering a short description, the three official download locations, where to get help, the Android 12+ child-process limit reminder, and first-run download size along with website and changelog links. The bottom-right button counts down for 5 seconds ("Please wait 5s") before turning into "OK"; the bottom-left "Cancel" exits the app. It appears only once. Links are shown in blue and safety / limitation warnings in red.

### 变更 / Changed

- 版本号 `1.4.7` → `1.4.8`（versionCode 23）。

---

## [1.4.7] — 2026-12-13

### 变更 / Changed

- **项目地址迁到组织**：仓库由 `starclimber/TinyMCServer` 迁至 `TinyMCServer/TinyMCServer`，应用内更新检查、Release 下载、关于页与文档里的地址一并更新。旧地址仍会自动跳转到新地址。
  **Repository moved to an organization**: the project now lives at `TinyMCServer/TinyMCServer` instead of `starclimber/TinyMCServer`; the in-app update check, release downloads, the About page and the docs all point to the new location. The old URLs still redirect.

- 版本号 `1.4.6` → `1.4.7`（versionCode 22）。

---

## [1.4.6] — 2026-12-05

### 新增 / Added

- **卸载时可保留数据**：Android 10 及以上在卸载本应用时，对话框里会多出「保留应用数据」。勾选后实例列表、世界存档、插件、数据包与备份都留在设备上，重新安装直接接着用，不用重新下载服务端与 JRE。
  **Keep data when uninstalling**: on Android 10 and later the uninstall dialog now offers "Keep app data". With it checked, the instance list, worlds, plugins, datapacks and backups stay on the device, so a reinstall picks up where you left off — no re-downloading the server jar or the JRE.

### 变更 / Changed

- 版本号 `1.4.5` → `1.4.6`（versionCode 21）。

---

## [1.4.5] — 2026-12-03

### 新增 / Added

- **存储用量**：控制台「备份」左边新增「存储用量」，只统计当前实例自己的磁盘占用。顶部是一个彩色占用条，下面是对应的类别列表：世界、数据包、插件、备份、日志、服务端与其他；点占用条上的色块或列表里任何一类，都会显示这一类的大小和占实例的比例。备份与日志标着「可清理」——旧备份可以一键只保留最近 3 个，也能逐个删除；日志可以整体清空，正在运行的服务端不受影响、新日志继续写入。清理完立刻告诉你释放了多少空间。
  **Storage usage**: a new "Storage usage" entry left of "Backup" in the console, measured for the current instance only. A coloured usage bar sits on top of a matching category list — World, Datapacks, Plugins, Backups, Logs, Server and other; tap a band on the bar or any row in the list to see that category's size and share of the instance. Backups and logs are marked "Cleanable": trim old backups to the newest 3 in one tap or delete them one by one, and clear all logs without affecting a running server — new logs keep being written. The freed space is reported as soon as the cleanup finishes.

### 变更 / Changed

- 版本号 `1.4.4` → `1.4.5`（versionCode 20）。

---

## [1.4.4] — 2026-11-29

### 新增 / Added

- **新增 Gale 服务端**：创建实例时可选的第四种高性能服务端（Paper 的分支，行为不变、专注性能）。版本列表与下载信息取自 Gale 官方接口 `galemc.org/api/v2/builds`，同一 MC 版本自动取最新构建；插件搜索按 Paper 生态过滤，Gale 上可用的插件同样能装。
  **Gale server support**: a fourth high-performance option when creating an instance (a Paper fork focused on performance, no behaviour changes). Versions and download URLs come from Gale's official `galemc.org/api/v2/builds` endpoint, always picking the newest build per Minecraft version; plugin search filters by the Paper ecosystem, so Paper-compatible plugins work here too.
- **GitHub 代理**：Gale 的 jar 只发布在 GitHub Releases 上，国内直连常常很慢甚至失败。高级设置里新增「GitHub 代理前缀」（例如 `https://gh-proxy.com/`），填好后所有 GitHub 下载地址会自动套上代理；创建 Gale 实例时也会直接提示这一点，并建议改选 Paper / Purpur / Folia。
  **GitHub proxy**: Gale publishes its jar only on GitHub Releases, which is often slow or unreachable from mainland China. Advanced settings now has a "GitHub proxy prefix" field (e.g. `https://gh-proxy.com/`); once set, every GitHub download URL is routed through it. The create wizard also shows a warning when Gale is selected, suggesting Paper / Purpur / Folia as alternatives.

### 变更 / Changed

- 版本号 `1.4.3` → `1.4.4`（versionCode 19）。

---

## [1.4.3] — 2026-11-25

### 新增 / Added

- **导入数据包**：控制台按钮行在「导入插件」右边新增「导入数据包」，页面与插件页一一对应，分「本地导入 / 链接下载 / 在线搜索 / 已安装」四个页签——可以从手机里选 `.zip`（单个 `.mcfunction` 也行）、填直链下载、或直接在 Modrinth 搜数据包安装。文件落在当前世界的 `datapacks/` 目录（跟着 `level-name` 走），「已安装」页能看到已装内容、大小与目录路径，也能删除。数据包需要**重启服务端**才能生效，和插件一致；不要用 `/reload`——它会就地重载数据包，遇到不兼容的包会让服务端直接崩在加载阶段。
  **Import datapacks**: a new "Import datapack" button next to "Import plugin" in the console opens a page laid out just like the plugin page — local import, download by link, online search (Modrinth) and installed. Files go into the current world's `datapacks/` folder (following `level-name`); the installed tab lists them with size and directory path and allows deletion. Datapacks take effect after a **server restart**, same as plugins; avoid `/reload` — it reloads datapacks in place and an incompatible pack will crash the server during loading.

### 变更 / Changed

- 版本号 `1.4.2` → `1.4.3`（versionCode 18）。

---

## [1.4.2] — 2026-11-20

### 新增 / Added

- **关服命令二次确认**：控制台快捷命令里凡是 `stop`（含 `/stop`、`stop <参数>`，自己新增的也算）点一下不再直接执行，而是先弹「是否要关闭服务器？」，「是」才发送、「否」取消。手滑一次不会再直接把服关了。
  **Stop confirmation**: quick commands that shut the server down (`stop`, `/stop`, `stop <args>` — including your own additions) no longer fire on tap; a "Do you want to shut down the server?" dialog appears and only "Yes" sends it.

### 变更 / Changed

- 版本号 `1.4.1` → `1.4.2`（versionCode 17）。

---

## [1.4.1] — 2026-11-16

### 新增 / Added

- **快捷命令可自定义**：控制台命令行上方那排快捷命令，点一下照旧发送；**长按**其中任意一条可以改内容或删除，最右边的「+ 新增」用来加一条自己的命令（比如想一键开白名单，就写 `whitelist on`）。改动即时保存；快捷命令按实例各自保存，不同实例互不影响。
  **Configurable quick commands**: the shortcuts above the console command line still send on tap; **long-press** one to edit or delete it, and "+ Add" at the right end appends a command of your own (e.g. `whitelist on`). Changes are saved immediately and stored per instance, so instances don't affect each other.

### 变更 / Changed

- 版本号 `1.4.0` → `1.4.1`（versionCode 16）。

---

## [1.4.0] — 2026-11-12

> **注**：本版新增的「触发器（好玩的）」属于前期实验功能，可能会有一些小问题；遇到问题请到 [Issues](https://github.com/TinyMCServer/TinyMCServer/issues) 反馈。
>
> **Note**: the new "Triggers (Playground)" feature is experimental and may still have rough edges; please report any problem in [Issues](https://github.com/TinyMCServer/TinyMCServer/issues).

### 新增 / Added

- **好玩的（触发器）**：控制台新增「好玩的」入口，可以给服务器配一套「发生了什么 → 就做什么」的自动化规则。每条触发器由四段组成：**当**（玩家进入 / 退出 / 人数变化 / 聊天 / 死亡 / 获得成就 / 服务器就绪 / 定时）、**如果**（玩家名、白名单、OP、封禁、在线人数、时间范围、星期、随机概率、距上次触发、服务器状态，可全部满足或任一满足，也可以不加条件）、**就**、**否则**。动作包括执行任意命令、广播、私聊、主副标题与物品栏提示、音效、粒子、给物品、传送、游戏模式、药水、回血、饱食度、踢出、改时间天气、延迟、变量等，支持 `{player}` `{online}` `{max}` `{count}` `{time}` 变量。每个动作还能单独配「成功后」「失败后」两个分支——命令写错（服务端回 `Unknown command` 等）会走失败分支。列表页每条触发器带独立开关，卡片底部一排按钮分别是查看日志、编辑、删除；触发器日志按时间记录每次命中的事件、实际发送的命令与失败原因，支持只看失败与清空。触发器动作执行时，控制台会同步显示 `[触发器] <名称>：<命令>`，方便对照服务端回显。
  **Triggers**: a new "Playground" entry in the console lets you automate the server with "when → then" rules. Each trigger has four parts: **when** (player joins / leaves / player count / chat / death / advancement / server ready / timer), **if** (name, whitelist, OP, banned, online count, time range, weekday, random chance, time since last run, server state; all or any, or no condition at all), **then** and **else**. Actions cover commands, broadcasts, private messages, title/subtitle/actionbar, sounds, particles, items, teleport, gamemode, potion effects, heal, feed, kick, time/weather, delays and variables, with `{player}` `{online}` `{max}` `{count}` `{time}` placeholders. Every action can carry its own "on success" / "on failure" branch — a bad command (server replies `Unknown command`) runs the failure branch. Each trigger has its own switch, and a row of buttons at the bottom of every card opens its log, opens the editor or deletes it. The log records, in order, the event that matched, the command actually sent and any failure reason, with a failures-only filter and a clear action. When a trigger acts, the console also prints `[Trigger] <name>: <command>` so you can compare it with the server output.

### 变更 / Changed

- 版本号 `1.3.6` → `1.4.0`（versionCode 15）。

---

## [1.3.6] — 2026-11-10

### 新增 / Added

- **玩家管理页改为在线玩家列表**：页面只列出当前在服务器的玩家，每人一行，右侧直接给出「白名单」「OP」「封禁」三个按钮 —— 已经在对应名单里的玩家，按钮是实心的，点一下移出；不在名单里的按钮是描边的，点一下加入。输入名字后点放大镜或键盘上的搜索键才过滤列表。服务端没有运行、或当前没人在线时，页面正中分别提示「请启动服务器后再试」「当前暂无玩家」。
  **Player management is now an online-player list**: only the players currently on the server are listed, one per row, with "Whitelist", "OP" and "Ban" buttons on the right — a filled button means the player is already in that list and tapping removes them, an outlined one adds them. Type a name and tap the magnifier or the keyboard search key to filter. When the server isn't running, or nobody is online, the page shows "Start the server first" / "No players online" in the centre.

### 修复 / Fixed

- **在线人数实时更新**：有人加入或退出时，控制台顶部显示的人数立刻跟着变，不用再手动执行 `list`。服务端启动时人数归零。
  **Live player count**: the counter in the console header changes the moment someone joins or leaves — no more running `list` by hand. It resets when the server starts.

- **原版不再要求勾选 EULA**：选择「Vanilla」或「Vanilla（预览与测试版）」时不再显示 EULA 勾选项，创建服务器时会自动写好启动所需的 `eula.txt`；Paper / Purpur / Folia 仍然需要勾选。
  **Vanilla no longer asks for the EULA checkbox**: choosing "Vanilla" or "Vanilla (preview and test builds)" skips the checkbox and writes the required `eula.txt` when the server is created; Paper / Purpur / Folia still ask.

### 变更 / Changed

- **TPS 快捷命令**：控制台快捷命令里的 `spark tps` 改为 `tps`。新版服务端没有内置 spark，`spark tps` 会报未知命令，而 `tps` 是 Paper / Purpur / Folia 自带的。
  **TPS shortcut**: the console shortcut `spark tps` is now `tps` — newer servers don't bundle spark, so `spark tps` failed with an unknown-command error, while `tps` is built into Paper / Purpur / Folia.

- 版本号 `1.3.5` → `1.3.6`（versionCode 14）。

---

## [1.3.5] — 2026-11-07

### 新增 / Added

- **一键重新生成地图**：控制台底部按钮区新增「重新生成地图」（在「备份」左边）。点击确认后会自动完成整套流程：服务端正在运行时先 `save-all` 再正常停止，删除 `level-name` 对应的主世界 / 下界 / 末地三个目录，随后重新启动，由服务端自己生成一张全新地图。只删世界数据，插件、配置与其他文件不动，也不自动备份。
  **One-tap world regeneration**: a new "Regenerate world" button in the console action row (left of "Backup"). After confirming, the app saves and stops the running server, deletes the three world folders that belong to `level-name` (overworld / Nether / End), and starts the server again so it generates a brand-new map. Only world data is removed — plugins, configs and other files are untouched, and no backup is created.

### 变更 / Changed

- 版本号 `1.3.4` → `1.3.5`（versionCode 13）。

---

## [1.3.4] — 2026-11-05

### 新增 / Added

- **Vanilla 预览与测试版**：服务端类型里新增一个独立选项「Vanilla（预览与测试版）」，选中后版本列表会包含除正式版以外的全部版本——快照（如 `26.4-snapshot-7`）、预发布 / RC（`-pre`、`-rc`），以及远古的 `old_beta` / `old_alpha`。默认的「Vanilla」仍然只列正式版；Paper / Purpur / Folia 没有对应的 MC 快照服务端，不受影响。
  **Vanilla previews and test builds**: a new standalone option "Vanilla (preview and test builds)" in the server type list. Selecting it makes the version list include everything except releases — snapshots such as `26.4-snapshot-7`, pre-releases / RCs (`-pre`, `-rc`), and the legacy `old_beta` / `old_alpha` builds. Plain "Vanilla" still lists releases only; Paper / Purpur / Folia are unaffected since no snapshot servers exist for them.

### 变更 / Changed

- 版本号 `1.3.3` → `1.3.4`（versionCode 12）。

---

## [1.3.3] — 2026-11-02

### 新增 / Added

- **服务器图标**：在「新建服务器」向导里就能选一张图，创建时自动居中裁成 64×64 的 PNG 写到实例根目录的 `server-icon.png` —— 玩家在客户端服务器列表里看到的就是它，不用再自己去文件管理里放图。已建好的实例可以在「配置」页顶部随时更换或移除图标；实例列表里每台服务器也会显示自己的图标。图标在服务端启动时读入，更换后需要重启服务端才会在客户端生效。
  **Server icon**: pick an image right in the "New server" wizard; it is centre-cropped to a 64×64 PNG and written to `server-icon.png` in the instance folder — exactly what players see in their client's server list, no manual file handling needed. Existing instances can change or remove the icon at the top of the "Config" screen, and the instance list now shows each server's own icon. The icon is read when the server starts, so restart it after a change for clients to pick it up.

### 变更 / Changed

- 版本号 `1.3.2` → `1.3.3`（versionCode 11）。

---

## [1.3.2] — 2026-11-01

### 修复 / Fixed

- **「配置 → 服务器属性」里的值改不动**：清空某一项或改掉原有内容时，输入框会立刻弹回原来的值，删不掉也写不进去，改完点保存等于没改。现在每一项的输入会即时生效，改完点「保存 server.properties」即写入文件。
  **Values in "Config → Server properties" could not be edited**: clearing an item or typing over the existing content made the field snap back to the old value — edits could not be made or saved. Typing now takes effect immediately, and "Save server.properties" writes the result to the file.

### 变更 / Changed

- 版本号 `1.3.1` → `1.3.2`（versionCode 10）。

---

## [1.3.1] — 2026-11-01

### 修复 / Fixed

- **启动时那串 JNA / oshi 红字不再出现**：Paper / Purpur / Folia 等服务端会通过 oshi 采集硬件信息，而它们自带的 JNA 原生库是桌面 Linux（glibc）版本，在 Android 上找不到 `libc.so.6`，控制台因此刷出 `Did not JNA classes…`、`dlopen failed: library "libc.so.6" not found`、`Could not initialize class com.sun.jna.Native` 等一大段红色报错。现在启动前会为实例准备好 Android 版本的 JNA 原生库，并让服务端优先加载它，oshi 能正常初始化，这段报错随之消失，硬件信息也恢复可用。
  **No more JNA / oshi error spam at startup**: Paper / Purpur / Folia collect hardware info through oshi, whose bundled JNA native library is built for desktop Linux (glibc) and fails to load on Android (`libc.so.6` not found) — producing a wall of red errors. The Android build of the JNA native library is now prepared for each instance and loaded first, so oshi initialises normally, the errors are gone and hardware info works again.
- **日志时间戳改为设备本地时区**：Android 上没有 `/etc/localtime`，服务端进程和 frp 客户端都取不到系统时区，日志时间一律按 UTC 打印——中国差 8 小时、欧美差 1~2 小时，看日志判断「什么时候出的问题」很容易看错。现在服务端控制台与 frp 控制台显示的都是设备本地时间，换到其他时区的设备、或遇到夏令时切换都自动跟随，不需要任何设置。
  **Log timestamps follow the device time zone**: Android has no `/etc/localtime`, so both the server process and the frp client fell back to UTC — 8 hours off in China, 1–2 hours off in Europe/US, making it easy to misread when something happened. The server console and the frp console now show the device's local time, following the local zone automatically on devices elsewhere and across daylight-saving switches, with no configuration needed.
- **其余环境告警同样不再刷屏**：Android 上还有一些绕不开的系统限制 —— oshi 读不到 `/proc/stat`、`/etc/os-release` 这类被 SELinux 限制或根本不存在的文件，jline 也会提示终端能力不可用。这些告警会和 JNA 相关的告警一起，在服务器就绪时汇总成一行提示，原文仍保存在实例目录的 `logs/android-noise.log` 里，不再用红色盖住真正需要关注的错误。
  **Other environment warnings no longer flood the console**: some limits cannot be worked around on Android — oshi cannot read files such as `/proc/stat` or `/etc/os-release` (blocked by SELinux or simply absent), and jline reports that advanced terminal features are unavailable. These warnings, along with the JNA ones, are summarised into a single line once the server is ready, while the original text is kept in `logs/android-noise.log`, so real errors are no longer buried in red.

### 变更 / Changed

- 版本号 `1.3.0` → `1.3.1`（versionCode 9）。

---

## [1.3.0] — 2026-10-27

### 新增 / Added

- **frp 内网穿透**：内置 frp 客户端（frpc 0.71.1 arm64），把手机上运行的服务端映射到公网，朋友可以从外网直连。
  支持**三种配置方式**：图形表单、直接粘贴 TOML、直接粘贴老式 INI。
  **FRP tunneling**: bundles the frp client (frpc 0.71.1 arm64) so a phone-hosted server can be reached from the internet. Three ways to configure it: a form, raw TOML, or legacy INI.
- **关联启动**：隧道绑定服务器实例后，该实例进入 RUNNING 时自动拉起 frp，服务器停止或崩溃时自动收尾；未绑定时开关置灰不可用。
  **Auto-start with the server**: once a tunnel is bound to an instance, frp launches when that instance reaches RUNNING and is torn down when it stops or crashes; the switch stays greyed out until then.
- **frp 控制台**：点隧道卡片进入，实时显示 frpc 日志（已剥离 ANSI 颜色码），支持启动 / 停止 / 清屏 / 编辑。首页右上角新增入口（设置左边）。
  **FRP console**: tap a tunnel card for live frpc logs (ANSI color codes stripped), with start / stop / clear / edit. A new entry icon sits at the top-right of the home screen.
- **只映射本机**：三种配置方式的本地目标地址一律限制为 `127.0.0.1`。图形模式锁定该值；TOML / INI 在保存与启动时校验，不是 `127.0.0.1` 直接拒绝并提示，不静默改写用户配置。
  **Loopback only**: in all three modes the local target is restricted to `127.0.0.1`. The form locks it; TOML / INI are validated on save and on start and rejected with a hint otherwise — user config is never silently rewritten.

### 变更 / Changed

- 版本号 `1.2.4` → `1.3.0`（versionCode 8）。
- NOTICE、README、README.en 补充 frp 组件说明与 MIT 许可声明。
- 官网首页新增官方仓库声明，版本信息同步至 1.3.0。

---

## [1.2.4] — 2026-10-22

### 安全 / Security

- **下载文件现在会校验摘要**：服务端 jar 与插件 jar 下载完成后，都会与上游公布的哈希比对，不一致立即删除并提示重试，避免半截或被篡改的文件被当成可用资源。
  各发行版公布的算法不同，按源使用对应算法：**Paper / Folia → SHA-256**、**Mojang Vanilla → SHA-1**、**Purpur → MD5**、**Modrinth 插件 → SHA-512（回退 SHA-1）**。
  **Downloads are now verified**: after a server jar or plugin jar finishes downloading, its digest is compared against the hash published upstream; on mismatch the file is deleted and a retry is suggested — no more half-written or tampered jars being treated as usable.
  Each publisher uses a different algorithm, so the matching one is applied: **Paper / Folia → SHA-256**, **Mojang Vanilla → SHA-1**, **Purpur → MD5**, **Modrinth plugins → SHA-512 (SHA-1 fallback)**.

### 变更 / Changed

- 版本号 `1.2.3` → `1.2.4`（versionCode 7）。

---

## [1.2.3] — 2026-10-12

### 优化 / Improved

- **更新检查快多了**：改用自建镜像源，并按 **HTTPS → HTTP → GitHub 官方** 的顺序自动回退。
  同时支持 **ETag 条件请求** —— 内容没变时服务端直接返回 304，几乎零流量；实测检查耗时从数秒降到 1~2 秒。
  **Faster update check**: it now uses a self-hosted mirror, falling back automatically in the order **HTTPS → HTTP → GitHub official**.
  It also supports **ETag conditional requests** — when nothing changed the server returns 304 with almost no traffic; a check dropped from several seconds to 1–2 seconds.

### 变更 / Changed

- 镜像源请求超时收紧到 12 秒，避免某个源不可用时长时间卡住。
- 版本号 `1.2.2` → `1.2.3`（versionCode 6）。

---

## [1.2.2] — 2026-10-05

### 新增 / Added

- **应用内更新检查**：「设置 → 关于 → 检查更新」进入**独立页面**，显示当前版本、检查状态、最新版本与**完整更新日志**（落后的每个版本一次性列全），并可「前往下载」直达 APK。
  启动时也会静默检查一次（可在「设置 → 关于」关闭）；发现新版本会弹窗提示，点「前往下载」即可，无需前往仓库手动查看。
  **In-app update check**: "Settings → About → Check for updates" opens a **dedicated screen** showing the current version, the check status, the latest version and the **full release notes** (every version behind the current one, in one list), with a "Download" button that goes straight to the APK.
  The app also checks silently on launch (can be disabled under Settings → About); when a new version is found it shows a dialog, so there is no need to browse the repo yourself.

### 变更 / Changed

- 版本号 `1.2.1` → `1.2.2`（versionCode 5）。
- 启动时自动检查新版本，默认开启；静默检查失败不打扰用户。
- 只统计正式版（跳过 draft 与 prerelease）。

---

## [1.2.1] — 2026-10-03

### 新增 / Added

- **日志分享脱敏**（设置 → 通用，**默认开启**）：复制日志（诊断 / 错误摘要 / JRE 自检 / 深度探测）时自动处理隐私信息 ——
  玩家 **IP** → `x.x.x.x`；**UUID** 只保留前 8 位与后 4 位，中段以 `*` 覆盖；**玩家名** → `Player1` / `Player2`…（`/op`、`/ban` 等命令里的名字一并处理）。
  复制出来的内容可以直接贴进公开的 issue，不必手动删。可在设置中关闭。
  **Log-sharing sanitization** (Settings → General, **on by default**): when copying a log (diagnose / error summary / JRE self-test / deep probe), sensitive data is handled automatically —
  player **IPs** → `x.x.x.x`; **UUIDs** keep only the first 8 and last 4 characters with the middle masked by `*`; **player names** → `Player1` / `Player2`… (names inside `/op`, `/ban`, etc. are handled too).
  The copied output can be pasted straight into a public issue — no manual redaction. It can be turned off in Settings.

### 变更 / Changed

- 版本号 `1.2.0` → `1.2.1`（versionCode 4）。
- 更新日志的「修复」条目改为以**症状**描述（例如「灭屏后掉线（Android 14+）」而不是「WiFi 锁失效」），方便按现象检索。
  Changelog "Fixed" entries are now phrased as **symptoms** (e.g. "drops off after screen-off (Android 14+)" instead of "Wi-Fi lock broken"), matching how people search.

---

## [1.2.0] — 2026-10-03

### 界面 / Interface

- 状态栏改为**透明**并让内容延伸其后（edge-to-edge）；挖孔屏下标题不再被摄像头遮挡。
  The status bar is now **transparent** with content extending behind it (edge-to-edge); titles are no longer hidden by a punch-hole camera.
- 底部**手势导航条（小横条）**区域不再是一条黑带，内容自动避让。
  The bottom **gesture bar** area is no longer a black strip; content avoids it automatically.
- 关闭系统栏的自动对比度底衬。
  Disabled the system's automatic system-bar contrast scrim.

### 页面结构 / Page structure

- 「文件」与「配置」拆分为**两个独立页面**，实例卡片与控制台底部各有入口（原先是同一页面的多个 Tab）。
  Split **Files** and **Config** into two separate pages, reachable from both the instance card and the console toolbar (previously tabs of one page).
- 「插件」页整合为 **4 个 Tab**：本地导入 / 链接下载 / 在线搜索 / 已安装。
  Consolidated **Plugins** into **4 tabs**: local import / download from link / online search / installed.
- 诊断相关入口精简为 **「诊断」+「错误摘要」**（JRE 自检与深度探测收进诊断对话框）。
  Reduced diagnostics to **Diagnose + Error summary** (JRE self-test and deep probe moved inside the diagnose dialog).

### 新增 / Added

- **导入插件**：从手机选择 `.jar`，或粘贴直链下载到 `plugins/`；可查看并删除已安装插件。
  **Import plugins**: pick a local `.jar`, or download from a direct link into `plugins/`; browse and delete installed plugins.
- 关于页新增项目仓库链接。
  Added a repository link on the About screen.

### 修复 / Fixed

- **手机灭屏几分钟后，服务器掉线 —— 同一局域网也连不上**（Android 14 及以上）。
  **A few minutes after the phone's screen turns off, the server drops off — unreachable even on the same LAN** (Android 14+).
- **放在后台跑约 6 小时后，服务器被系统停掉**（Android 15 及以上）。
  **After roughly 6 hours in the background, the server is stopped by the system** (Android 15+).
- **从控制台返回后偶发白屏**。
  **Occasional blank screen right after returning from the console.**
- **「下载服务端」的版本列表偶发空白**（Paper / Folia）：现已自动重试，失败会说明原因并可再试。
  **The version list under "Download server" sometimes came up empty** (Paper / Folia): it now retries automatically, and on failure shows the reason with a Retry button.
- **英文界面下 `server.properties` 标签的括号里又重复了一遍英文**。
  **In the English UI the raw key was repeated inside the parentheses of `server.properties` labels.**

### 变更 / Changed

- 版本号 `1.1.0` → `1.2.0`（versionCode 3）。

---

## [1.1.0] — 2026-09-30

### 新增 / Added

- **多语言支持**：界面与 `server.properties` 标签现支持 **中文 / English / Français / Español / Русский**（共 5 种）。
  首次启动按系统语言自动选择并记住；可在「设置 → 语言」中随时切换，切换即时生效、不重建界面，无闪烁。
  **Multilingual support**: the UI and `server.properties` labels now support **Chinese / English / Français / Español / Русский** (5 languages).
  The language is auto-detected on first launch and remembered; it can be changed anytime in Settings, taking effect instantly without recreating the UI.
- **隐藏最近任务**：设置中新增开关（默认关闭），开启后本应用不出现在系统「最近任务」列表中。
  **Hide from recents**: a new setting (off by default) that removes the app from the system's recents list.
- 多语言覆盖**全部文案**，包括运行日志、崩溃诊断与自检输出。
  The translation covers **all strings**, including runtime logs, crash diagnostics and self-test output.

### 修复 / Fixed

- 首页空状态提示文案换行后未居中（现按行居中）。
  The home empty-state text was not centered when wrapped across lines (now centered per line).

### 变更 / Changed

- 版本号 `1.0.0` → `1.1.0`（versionCode 2）。

---

## [1.0.0] — 2026-09-28

### 首发 / Initial release

- 创建并运行 **Vanilla / Paper / Purpur / Folia** 服务端
  Create and run **Vanilla / Paper / Purpur / Folia** servers on-device.
- 控制台：实时日志、发送命令、就绪检查、崩溃诊断
  Console: live logs, command input, readiness checks, crash diagnostics.
- 文件浏览与 `server.properties` 标签化编辑
  File browser and labeled editing of `server.properties`.
- 从 Modrinth 搜索并安装插件（带完整性校验）
  Search and install plugins from Modrinth (with integrity checks).
- 实例备份 / 还原、玩家管理（白名单 / OP / 封禁）
  Instance backup / restore and player management (whitelist / OP / ban).
- 皮肤工坊：以「种子 + 风格」确定性生成 64×64 皮肤
  Skin Forge: deterministically generate 64×64 skins from a seed + style.
- 前台服务保活（WakeLock / WifiLock）
  Background reliability via a foreground service (WakeLock / WifiLock).
- 内置精简 **JRE 17 / 21 / 25**，含自研 `libandroid-shmem`、`libandroid-spawn`
  Bundled trimmed **JRE 17 / 21 / 25**, including the self-implemented `libandroid-shmem` and `libandroid-spawn`.
