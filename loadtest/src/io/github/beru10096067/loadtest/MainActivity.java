package io.github.beru10096067.loadtest;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.system.Os;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.lang.Process;
import java.net.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.*;
import org.json.*;
import org.tukaani.xz.XZInputStream;

/** ボタン1つで、サーバーに関係する負荷テストを全部順番に行う。 */
public class MainActivity extends Activity {
    // PCでの実測: 地形計算のうちGPUへ移せる分が生成CPU時間に占める割合と、公式の計算(Java)/この計測用CPU版の時間比
    static final double SHARE = 0.52, JAVA_RATIO = 2.5;
    static final String API = "https://api.github.com/repos/beru10096067/AnyoneMC/releases/tags/loadtest";
    static final int INK = 0xFF1B211A, SUB = 0xFF5C665A, GREEN = 0xFF2E7D32, GREY = 0xFFB4BCB0, BG = 0xFFF4F6F2, RED = 0xFFB3261E;
    static final String[] STEPS = {"準備（初回はサーバーを取得、約50MB）", "GPUの確認", "CPU 1コア", "CPU全コア", "CPU全コア（使えるコアを広げる）", "GPU", "CPUとGPUを同時に使う", "メモリ", "保存", "本物のサーバー（全コア）", "本物のサーバー（速いコアだけ）", "本物のサーバー（今のまま）"};

    final Handler ui = new Handler(Looper.getMainLooper());
    LinearLayout steps, result, top;
    Button start;
    final List<TextView> stepViews = new ArrayList<>();
    volatile Process proc;
    volatile ServerTest server;
    volatile boolean dead;
    final StringBuilder raw = new StringBuilder();
    /** 種類ごとの結果。同じ種類を別の条件で測るので「手順名.種類」で入れる */
    final Map<String, JSONObject> data = Collections.synchronizedMap(new HashMap<>());

    int dp(double v) { return (int) (v * getResources().getDisplayMetrics().density + .5); }
    static String f(String p, Object... a) { return String.format(Locale.US, p, a); }
    TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this); t.setText(s); t.setTextSize(sp); t.setTextColor(color); t.setLineSpacing(0, 1.25f);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD); return t;
    }
    LinearLayout card(ViewGroup parent, String title) {
        LinearLayout c = new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL); c.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable d = new GradientDrawable(); d.setColor(Color.WHITE); d.setCornerRadius(dp(12)); c.setBackground(d);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2); p.topMargin = dp(12); parent.addView(c, p);
        if (title != null) c.addView(text(title, 16, INK, true)); return c;
    }
    void add(LinearLayout c, View v, int gap) { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2); p.topMargin = dp(gap); c.addView(v, p); }
    Button button(ViewGroup parent, String s, boolean filled) {
        Button b = new Button(this); b.setText(s); b.setTextSize(16); b.setAllCaps(false); b.setTextColor(filled ? Color.WHITE : GREEN);
        GradientDrawable g = new GradientDrawable(); g.setColor(filled ? GREEN : Color.WHITE); if (!filled) g.setStroke(dp(1.5), GREEN); g.setCornerRadius(dp(12)); b.setBackground(g);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(52)); p.topMargin = dp(12); parent.addView(b, p); return b;
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView sv = new ScrollView(this); sv.setBackgroundColor(BG); sv.setFitsSystemWindows(true);
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(dp(16), dp(20), dp(16), dp(32)); sv.addView(root);
        root.addView(text("サーバー負荷テスト", 24, INK, true));
        add(root, text("このスマホで Minecraft サーバーがどれだけ動くかを、まとめて測ります。", 15, SUB, false), 6);
        top = new LinearLayout(this); top.setOrientation(LinearLayout.VERTICAL); root.addView(top);
        LinearLayout c = card(root, "測る前に");
        add(c, text("1. ゲームとサーバーを終了する\n2. 充電器を外す\n3. 終わるまで画面を開いたままにする（約12分）", 15, INK, false), 4);
        start = button(root, "すべてテストする", true); start.setOnClickListener(v -> begin());
        TextView e = text("Minecraft公式サーバーをMojangから取得して動かします。押すと Minecraft EULA に同意したことになります。（EULAを読む）", 12, SUB, false);
        e.setOnClickListener(v -> open("https://www.minecraft.net/ja-jp/eula")); add(root, e, 8);
        steps = card(root, null); for (String s : STEPS) { TextView t = text("○ " + s, 15, SUB, false); t.setPadding(0, dp(3), 0, dp(3)); steps.addView(t); stepViews.add(t); }
        steps.setVisibility(View.GONE);
        result = new LinearLayout(this); result.setOrientation(LinearLayout.VERTICAL); root.addView(result);
        String last = getPreferences(0).getString("last", null); if (last != null) copyButton(last, "前回の結果をコピー");
        setContentView(sv);
        new Thread(this::checkUpdate).start();
    }
    @Override protected void onDestroy() { super.onDestroy(); dead = true; Process p = proc; if (p != null) p.destroy(); ServerTest s = server; if (s != null) s.kill(); }
    void open(String u) { try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(u))); } catch (Exception ignored) { } }

    /** 新しいテストが公開されていたら、画面の上に出す */
    void checkUpdate() {
        try {
            HttpURLConnection h = (HttpURLConnection) new URL(API).openConnection(); h.setConnectTimeout(8000); h.setReadTimeout(8000);
            if (h.getResponseCode() != 200) return;
            ByteArrayOutputStream o = new ByteArrayOutputStream(); copy(h.getInputStream(), o, null);
            JSONArray a = new JSONObject(o.toString("UTF-8")).getJSONArray("assets"); int own = getPackageManager().getPackageInfo(getPackageName(), 0).versionCode;
            for (int i = 0; i < a.length(); i++) {
                Matcher m = Pattern.compile("LoadTest-(\\d+)\\.apk").matcher(a.getJSONObject(i).getString("name"));
                if (m.find() && Integer.parseInt(m.group(1)) > own) { own = Integer.parseInt(m.group(1)); String u = a.getJSONObject(i).getString("browser_download_url"); int n = own;
                    ui.post(() -> { top.removeAllViews(); button(top, "新しいテスト（版" + n + "）を入れる", false).setOnClickListener(v -> open(u)); }); }
            }
        } catch (Exception ignored) { }
    }

    void step(int i, String mark, String extra) {
        ui.post(() -> { TextView t = stepViews.get(i); t.setText(mark + " " + STEPS[i] + (extra.isEmpty() ? "" : "\n　 " + extra)); t.setTextColor(mark.equals("○") ? SUB : mark.equals("×") ? RED : INK); t.setTypeface(mark.equals("▶") ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT); });
    }
    void begin() {
        start.setEnabled(false); start.setAlpha(.45f); start.setText("テスト中…"); result.removeAllViews(); steps.setVisibility(View.VISIBLE);
        for (int i = 0; i < STEPS.length; i++) step(i, "○", "");
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); data.clear(); synchronized (raw) { raw.setLength(0); }
        new Thread(this::work).start();
    }
    void note(String s) { synchronized (raw) { raw.append(s).append('\n'); } }
    double temp() { Intent i = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED)); return i == null ? 0 : i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0; }
    int thermal() { return Build.VERSION.SDK_INT >= 29 ? ((PowerManager) getSystemService(POWER_SERVICE)).getCurrentThermalStatus() : -1; }

    /** 本体のサーバーと同じく、アプリの子プロセスとして実行する。結果は data に「key.種類」で入る */
    boolean bench(int i, String key, String need, String... args) {
        if (dead) return false;
        step(i, "▶", ""); double t0 = temp(); boolean ok = false;
        try {
            List<String> a = new ArrayList<>(); a.add(getApplicationInfo().nativeLibraryDir + "/libbench_exec.so"); a.addAll(Arrays.asList(args));
            Process p = new ProcessBuilder(a).redirectErrorStream(true).start(); proc = p;
            Thread wd = new Thread(() -> { try { if (!p.waitFor(200, TimeUnit.SECONDS)) p.destroyForcibly(); } catch (InterruptedException ignored) { } }); wd.start();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String l; while ((l = r.readLine()) != null) {
                    note(key + " " + l);
                    if (l.startsWith("{")) try { JSONObject j = new JSONObject(l); String k = j.getString("r"); data.put(key + "." + k, j); if (k.equals("seg") && !key.equals("mix")) step(i, "▶", f("毎秒%.0fチャンク", j.optDouble("cps"))); } catch (JSONException ignored) { }
                }
            }
            int code = p.waitFor(); wd.interrupt(); if (code != 0) note(key + " exit " + code); ok = data.containsKey(key + "." + need);
        } catch (Exception e) { note(key + " " + e); }
        note(f("%s temp %.1f->%.1f thermal %d", key, t0, temp(), thermal())); step(i, ok ? "✓" : "×", ok ? "" : "動きませんでした"); return ok;
    }

    void work() {
        double t0 = temp(); String prep = null;
        step(0, "▶", "");
        try { prepare(); step(0, "✓", ""); } catch (Exception e) { prep = String.valueOf(e.getMessage()); note("prepare " + e); step(0, "×", "取得できませんでした。通信を確認してください"); }
        bench(0, "info", "info", "info"); if (prep == null) step(0, "✓", ""); else step(0, "×", "サーバーの準備に失敗しました（通信と空き容量を確認）");
        boolean gpu = bench(1, "chk", "cmp", "gpu", "0", "cmp");
        bench(2, "one", "cpu", "cpu", "10", "1"); bench(3, "all", "cpu", "cpu", "30", "0"); bench(4, "wide", "cpu", "wide", "15");
        if (gpu) { bench(5, "gpu", "gpu", "gpu", "30"); bench(6, "mix", "gpu", "mix", "20"); } else { step(5, "×", "GPUを使えないため省略"); step(6, "×", "省略"); }
        bench(7, "mem", "mem", "mem"); bench(8, "io", "io", "io", new File(getFilesDir(), "io.bin").getPath());
        // 後に測るほどファイルの読み込みで有利になるので、比べる基準の「今のまま」を最後にする
        ServerTest.Result[] r = new ServerTest.Result[3]; String[] mode = {"all", "fast", null};
        for (int i = 0; i < 3; i++) if (prep != null || dead) step(9 + i, "×", "省略"); else r[i] = server(9 + i, mode[i]);
        double t1 = temp(); if (!dead) ui.post(() -> show(r[2], r[1], r[0], t0, t1));
    }
    ServerTest.Result server(int i, String mode) {
        step(i, "▶", "起動中"); double t = temp(); ServerTest.Result r;
        try { server = serverTest(i, mode); r = server.run(30, "all".equals(mode) ? 0 : 20); if (r.error != null) note("server error " + r.error + "\n" + server.tail()); }
        catch (Exception e) { note("server " + e); r = new ServerTest.Result(); r.error = String.valueOf(e.getMessage()); }
        note(f("server%s cores %s start %.1fs idle %.1f%% gen %.2f cps %.1f cpu_ms (%d) mob %.2f ms %.2f tps temp %.1f->%.1f thermal %d", mode == null ? "" : "-" + mode, r.cores, r.startSec, r.idleCpu, r.genCps, r.genCpuMs, r.genChunks, r.mobTickMs, r.mobTps, t, temp(), thermal()));
        note("  cpu_ms/chunk " + r.threads + (r.tuner.isEmpty() ? "" : "\n" + r.tuner.trim()));
        step(i, r.error == null ? "✓" : "×", r.error == null ? "" : r.error); return r;
    }

    File home() { return new File(getFilesDir(), "jre17"); }
    File srv() { return new File(getFilesDir(), "server"); }
    void prepare() throws Exception {
        File java = new File(home(), "bin/java"), ok = new File(home(), ".ok");
        if (!ok.exists()) { step(0, "▶", "Javaを展開中"); ServerTest.delete(home()); try (InputStream i = getAssets().open("jre17.tar.xz")) { untar(new XZInputStream(new BufferedInputStream(i, 1 << 16)), home()); } Os.chmod(java.getPath(), 0755); for (File b : new File(home(), "bin").listFiles()) Os.chmod(b.getPath(), 0755); File sh = new File(home(), "lib/jspawnhelper"); if (sh.exists()) Os.chmod(sh.getPath(), 0755); if (!ok.createNewFile()) throw new IOException("ok"); }
        File jar = new File(srv(), "server.jar"); new File(srv(), "tmp").mkdirs();
        if (jar.exists()) return;
        File part = new File(srv(), "server.part"); MessageDigest md = MessageDigest.getInstance("SHA-1");
        HttpURLConnection h = (HttpURLConnection) new URL(ServerTest.JAR_URL).openConnection(); h.setConnectTimeout(15000); h.setReadTimeout(30000);
        try (InputStream i = h.getInputStream(); OutputStream o = new FileOutputStream(part)) { long total = h.getContentLengthLong(), n = 0, shown = -1; byte[] b = new byte[1 << 16]; int k; while ((k = i.read(b)) > 0) { md.update(b, 0, k); o.write(b, 0, k); n += k; long pc = total > 0 ? n * 100 / total : 0; if (pc / 5 != shown) { shown = pc / 5; step(0, "▶", "サーバーを取得中 " + pc + "%"); } } }
        StringBuilder s = new StringBuilder(); for (byte x : md.digest()) s.append(f("%02x", x));
        if (!s.toString().equals(ServerTest.JAR_SHA1)) { part.delete(); throw new IOException("取得したファイルが壊れています"); }
        if (!part.renameTo(jar)) throw new IOException("保存できません");
    }
    static void copy(InputStream i, OutputStream o, byte[] b) throws IOException { if (b == null) b = new byte[1 << 16]; int k; while ((k = i.read(b)) > 0) o.write(b, 0, k); }
    /** 同梱のJavaの書庫（通常のファイル・フォルダ・リンクだけを含む）を展開する */
    static void untar(InputStream in, File dest) throws Exception {
        DataInputStream d = new DataInputStream(in); byte[] h = new byte[512], b = new byte[1 << 16]; String root = dest.getCanonicalPath();
        for (;;) {
            d.readFully(h); if (h[0] == 0) return;
            String n = str(h, 345, 155), name = (n.isEmpty() ? "" : n + "/") + str(h, 0, 100); long size = Long.parseLong(str(h, 124, 12).trim(), 8); File f = new File(dest, name);
            String par = f.getParentFile().getCanonicalPath(); if (!par.equals(root) && !par.startsWith(root + "/") && !f.getCanonicalPath().equals(root)) throw new IOException("bad path " + name);
            char t = (char) h[156];
            if (t == '5') f.mkdirs();
            else if (t == '2') { f.getParentFile().mkdirs(); Os.symlink(str(h, 157, 100), f.getPath()); }
            else { f.getParentFile().mkdirs(); long left = size; try (OutputStream o = new FileOutputStream(f)) { while (left > 0) { int k = d.read(b, 0, (int) Math.min(b.length, left)); if (k < 0) throw new EOFException(); o.write(b, 0, k); left -= k; } } d.readFully(b, 0, (int) ((512 - size % 512) % 512)); }
        }
    }
    static String str(byte[] h, int o, int n) { int e = o; while (e < o + n && h[e] != 0) e++; return new String(h, o, e - o, java.nio.charset.StandardCharsets.UTF_8); }

    long ramMb() { ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo(); ((ActivityManager) getSystemService(ACTIVITY_SERVICE)).getMemoryInfo(m); return m.totalMem >> 20; }
    static ProcessBuilder env(ProcessBuilder pb, String h, String d) {
        Map<String, String> e = pb.environment(); e.put("JAVA_HOME", h); e.put("LD_LIBRARY_PATH", h + "/lib:" + h + "/lib/jli:" + h + "/lib/server"); e.put("HOME", d); e.put("TMPDIR", d + "/tmp");
        return pb.directory(new File(d)).redirectErrorStream(true);
    }
    /** 部品を読み込めないとJavaごと終わるので、先に試す。だめなら部品なしで測る */
    boolean loads(ProcessBuilder pb) {
        try {
            Process p = pb.start(); ByteArrayOutputStream o = new ByteArrayOutputStream(); copy(p.getInputStream(), o, null);
            boolean ok = p.waitFor(20, TimeUnit.SECONDS) && p.exitValue() == 0; note("agent " + (ok ? "ok" : "failed\n" + o)); return ok;
        } catch (Exception e) { note("agent " + e); return false; }
    }
    /** 本体アプリの既定と同じ起動の仕方 */
    ServerTest serverTest(int step, String mode) throws Exception {
        String h = home().getPath(), d = srv().getPath(); long mx = Math.min(2048, Math.max(1024, ramMb() / 4));
        // 導入先のパスには「=」が入り、-agentpath ではそこから後ろがオプションと読まれるので、「=」の無い場所に置く
        File lib = new File(getFilesDir(), "libphone-agent.so");
        try (InputStream i = new FileInputStream(getApplicationInfo().nativeLibraryDir + "/libphone-agent.so"); OutputStream o = new FileOutputStream(lib)) { copy(i, o, null); }
        List<String> cmd = new ArrayList<>(); if (mode != null) cmd.addAll(Arrays.asList(getApplicationInfo().nativeLibraryDir + "/libbench_exec.so", "exec", mode));
        cmd.addAll(Arrays.asList(h + "/bin/java", "-Xms512M", "-Xmx" + mx + "M", "-Dfile.encoding=UTF-8", "-Djava.awt.headless=true", "-Djava.io.tmpdir=" + d + "/tmp", "-Duser.home=" + d, "-XX:+PerfDisableSharedMem", "-XX:ErrorFile=" + d + "/hs_err.log", "-XX:+UseG1GC", "-XX:MaxGCPauseMillis=200", "-XX:+DisableExplicitGC"));
        if (loads(env(new ProcessBuilder(h + "/bin/java", "-Xmx64M", "-agentpath:" + lib, "-version"), h, d))) cmd.add("-agentpath:" + lib);
        cmd.addAll(Arrays.asList("-jar", d + "/server.jar", "nogui"));
        ProcessBuilder pb = env(new ProcessBuilder(cmd), h, d);
        JSONObject i = data.get("info.info"); long hz = i == null ? 100 : i.optLong("hz", 100);
        return new ServerTest(srv(), pb, hz, s -> step(step, "▶", s));
    }

    void bar(LinearLayout c, String label, double v, double max, String val, int color) {
        add(c, text(label, 14, INK, false), 10); LinearLayout r = new LinearLayout(this); r.setGravity(Gravity.CENTER_VERTICAL); c.addView(r);
        View b = new View(this); GradientDrawable d = new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(3)); b.setBackground(d);
        float w = (float) Math.max(.01, Math.min(1, v / max)) * .62f; r.addView(b, new LinearLayout.LayoutParams(0, dp(16), w));
        TextView n = text(val, 14, INK, true); n.setPadding(dp(8), 0, 0, 0); r.addView(n, new LinearLayout.LayoutParams(0, -2, 1 - w));
    }
    void row(LinearLayout c, StringBuilder sum, String k, String v) {
        LinearLayout r = new LinearLayout(this); TextView a = text(k, 14, SUB, false), b = text(v, 14, INK, true); b.setGravity(Gravity.END);
        r.addView(a, new LinearLayout.LayoutParams(0, -2, 1)); r.addView(b, new LinearLayout.LayoutParams(-2, -2)); add(c, r, 8); sum.append(k).append(": ").append(v).append('\n');
    }
    double num(String k, String n) { JSONObject j = data.get(k); return j == null ? 0 : j.optDouble(n, 0); }

    void show(ServerTest.Result s, ServerTest.Result w, ServerTest.Result all8, double t0, double t1) {
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); start.setEnabled(true); start.setAlpha(1); start.setText("もう一度テストする");
        StringBuilder sum = new StringBuilder(); boolean sv = s != null && s.error == null; String title, sub; int col = INK;
        if (!sv) { title = "サーバーのテストは完了しませんでした"; sub = "ほかの結果は下に出ています。「結果をコピー」で原因を調べられます。"; col = RED; }
        else {
            double u = s.mobTickMs / 50 * 100;
            title = u < 50 ? "サーバーは余裕をもって動きます" : u < 100 ? "サーバーは動きますが、余裕は少なめです" : "この負荷ではサーバーが遅れます"; col = u < 50 ? GREEN : u < 100 ? INK : RED;
            sub = f("Mob %d体で、1回の処理に%.1fミリ秒（50ミリ秒を超えると遅れます）。", ServerTest.MOBS, s.mobTickMs);
        }
        LinearLayout c = card(result, null); c.addView(text(title, 20, col, true)); add(c, text(sub, 15, INK, false), 4); sum.append(title).append('\n');
        if (sv) {
            c = card(result, "本物のサーバー（1.20.1、今のまま）"); row(c, sum, "起動にかかった時間", f("%.0f秒", s.startSec)); row(c, sum, "地形の生成", f("毎秒 %.0fチャンク", s.genCps));
            row(c, sum, f("Mob %d体の処理", ServerTest.MOBS), f("%.1fミリ秒 / 50", s.mobTickMs)); row(c, sum, "1秒あたりの処理回数", f("%.1f / 20", s.mobTps)); row(c, sum, "待機中のCPU（1コア=100%）", f("%.0f%%", s.idleCpu));
        }
        if (sv && w != null && w.error == null) {
            c = card(result, "コアを広げたときのサーバー"); boolean al = all8 != null && all8.error == null; double mx = Math.max(Math.max(s.genCps, w.genCps), al ? all8.genCps : 0);
            bar(c, "地形の生成（今のまま）", s.genCps, mx, f("毎秒%.0f", s.genCps), GREY); bar(c, "地形の生成（速いコアだけ）", w.genCps, mx, f("毎秒%.0f", w.genCps), GREEN); if (al) bar(c, "地形の生成（全コア）", all8.genCps, mx, f("毎秒%.0f", all8.genCps), GREY);
            add(c, text("今のまま → 速いコアだけ" + (al ? " → 全コア" : ""), 13, SUB, false), 10);
            row(c, sum, "生成（毎秒）", f("%.1f → %.1f", s.genCps, w.genCps) + (al ? f(" → %.1f", all8.genCps) : "")); row(c, sum, "1チャンクのCPU（ミリ秒）", f("%.0f → %.0f", s.genCpuMs, w.genCpuMs) + (al ? f(" → %.0f", all8.genCpuMs) : ""));
            row(c, sum, "Mobの処理（ミリ秒）", f("%.1f → %.1f", s.mobTickMs, w.mobTickMs)); row(c, sum, "起動（秒）", f("%.0f → %.0f", s.startSec, w.startSec) + (al ? f(" → %.0f", all8.startSec) : ""));
        }
        double one = num("one.cpu", "cps"), all = num("all.cpu", "last"), g = num("gpu.gpu", "last"), ma = num("mix.cpu", "cps"), mg = num("mix.gpu", "cps");
        if (one > 0 && all > 0) {
            c = card(result, "地形計算の速さ（毎秒チャンク数）"); double mx = Math.max(Math.max(all, g), one); int cores = (int) num("info.info", "cores");
            bar(c, "CPU 1コア", one, mx, f("%.0f", one), GREY); bar(c, "CPU全コア", all, mx, f("%.0f", all), GREY); if (g > 0) bar(c, "GPU", g, mx, f("%.0f", g), GREEN);
            row(c, sum, "CPU 1コア / 全コア / GPU", f("%.0f / %.0f / %.0f", one, all, g));
            row(c, sum, "全コアで使えたCPU", f("%.1f / %dコア分", num("all.cpu", "cpu") / Math.max(1, num("all.cpu", "wall")), cores));
            if (data.containsKey("wide.wide")) { String a = data.get("wide.wide").optString("before").trim(), b2 = data.get("wide.wide").optString("after").trim(); row(c, sum, "使えるコアの番号", a.equals(b2) ? a : a + " → " + b2); row(c, sum, "コアを広げたとき", f("毎秒 %.0f（%.1fコア分）", num("wide.cpu", "cps"), num("wide.cpu", "cpu") / Math.max(1, num("wide.cpu", "wall")))); }
            if (ma > 0 && mg > 0) row(c, sum, "同時に使ったとき", f("CPU %+.0f%% / GPU %+.0f%%", (ma / num("all.cpu", "cps") - 1) * 100, (mg / num("gpu.gpu", "cps") - 1) * 100));
            if (data.containsKey("chk.cmp")) row(c, sum, "GPUの地形のずれ", f("%.0f / %,.0f", num("chk.cmp", "diff"), num("chk.cmp", "blocks")));
            c = card(result, "生成を速くする方法の見込み（推定）"); double red = SHARE * (1 - num("gpu.gpu", "cpu_ms") / (num("one.cpu", "cpu_ms") * JAVA_RATIO)), sp = g > 0 ? Math.min(1 / (1 - red), g / (SHARE * all / JAVA_RATIO)) : 0, rw = 1 / (1 - SHARE * (1 - 1 / JAVA_RATIO)), m = Math.max(1, Math.max(sp, rw));
            bar(c, "今のサーバー", 1, m, "1.0倍", GREY); if (g > 0) bar(c, "地形計算をGPUに移す", sp, m, f("%.1f倍", sp), GREEN); bar(c, "CPUのまま計算を書き直す", rw, m, f("%.1f倍", rw), GREY);
            add(c, text("PCで測った処理の割合を使った推定です。", 13, SUB, false), 8); sum.append(f("推定: GPU %.2f倍 / 書き直し %.2f倍\n", sp, rw));
        }
        c = card(result, "メモリ・保存・温度");
        if (data.containsKey("mem.mem")) row(c, sum, "メモリの速さ", f("%.1f GB/秒（待ち %.0fナノ秒）", num("mem.mem", "gbs"), num("mem.mem", "ns")));
        if (data.containsKey("io.io")) { row(c, sum, "書き込み / 読み込み", f("%.0f / %.0f MB/秒", num("io.io", "write"), num("io.io", "read"))); row(c, sum, "小さな保存", f("毎秒 %.0f回", num("io.io", "sync"))); }
        row(c, sum, "電池の温度", f("%.1f → %.1f℃", t0, t1));
        if (data.containsKey("chk.gpu_info")) row(c, sum, "GPU", data.get("chk.gpu_info").optString("name"));
        String soc = Build.VERSION.SDK_INT >= 31 ? Build.SOC_MANUFACTURER + " " + Build.SOC_MODEL : Build.HARDWARE, all2; int v = 0; try { v = getPackageManager().getPackageInfo(getPackageName(), 0).versionCode; } catch (Exception ignored) { }
        synchronized (raw) { all2 = f("AnyoneMC テスト 版%d\n%s %s / %s / Android %s / RAM %dMB\n", v, Build.MANUFACTURER, Build.MODEL, soc, Build.VERSION.RELEASE, ramMb()) + sum + "---\n" + raw; }
        getPreferences(0).edit().putString("last", all2).apply(); copyButton(all2, "結果をコピー");
    }
    void copyButton(String all, String label) {
        Button cp = button(result, label, false); cp.setOnClickListener(v -> { ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("result", all)); cp.setText("コピーしました"); });
    }
}
