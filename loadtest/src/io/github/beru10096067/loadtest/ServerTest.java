package io.github.beru10096067.loadtest;

import java.io.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.*;

/** 公式サーバー 1.20.1 を実際に動かして、起動・地形生成・Mobの処理を測る。Android の部品は使わない（PCでもそのまま動く）。 */
final class ServerTest {
    static final String JAR_URL = "https://piston-data.mojang.com/v1/objects/84194a2f286ef7c14ed7ce0090dba59902951553/server.jar";
    static final String JAR_SHA1 = "84194a2f286ef7c14ed7ce0090dba59902951553";
    static final int MOBS = 300, AREA = 23 * 23;

    static final class Result {
        double startSec, idleCpu, genCps, genCpuMs, mobTickMs, mobTps;
        int genChunks;
        String error, cores = "", threads = "", tuner = "", gpu = "";
        /** GPUで作った地形が公式と同じだと確かめ、使い続けた */
        boolean gpuUsed;
    }

    private final File dir;
    private final ProcessBuilder pb;
    private final Consumer<String> progress;
    private final List<String> log = new ArrayList<>();
    private final long hz;
    private Process p;
    private Writer in;
    private String pid;

    ServerTest(File dir, ProcessBuilder pb, long hz, Consumer<String> progress) {
        this.dir = dir; this.pb = pb; this.hz = hz; this.progress = progress;
    }

    /** 失敗したときに原因を追えるよう、最後の数行を返す */
    String tail() { synchronized (log) { return String.join("\n", log.subList(Math.max(0, log.size() - 15), log.size())); } }

    /** mobSec が 0 なら、待機中と Mob は測らない */
    Result run(double genSec, double mobSec) {
        Result r = new Result();
        try {
            delete(new File(dir, "world"));
            write("eula.txt", "eula=true\n");
            write("server.properties", "server-port=25599\nserver-ip=127.0.0.1\nonline-mode=false\nlevel-seed=42\nmax-tick-time=-1\nspawn-monsters=false\nsync-chunk-writes=false\n");
            long t0 = System.nanoTime();
            p = pb.directory(dir).redirectErrorStream(true).start();
            in = new OutputStreamWriter(p.getOutputStream());
            Thread rd = new Thread(this::read); rd.setDaemon(true); rd.start();
            await("Done \\(", 0, 300);
            r.startSec = sec(t0);
            pid = findPid();
            if (pid == null) throw new IOException("サーバーのプロセスが見つかりません");
            r.cores = cores("Server thread");
            double c0;
            if (mobSec > 0) {
                progress.accept("待機中のCPU"); Thread.sleep(20000);
                c0 = cpu(null); t0 = System.nanoTime(); Thread.sleep(8000);
                r.idleCpu = (cpu(null) - c0) / sec(t0) * 100;
            }

            progress.accept("地形の生成（慣らし）");
            area(0);
            Map<String, Double> g0 = groups(); c0 = cpu(null); t0 = System.nanoTime();
            for (int n = 1; n == 1 || sec(t0) < genSec; n++) {
                area(n); r.genChunks = n * AREA;
                progress.accept(String.format(Locale.US, "地形の生成 毎秒%.0fチャンク", r.genChunks / sec(t0)));
            }
            double w = sec(t0); r.genCps = r.genChunks / w; r.genCpuMs = (cpu(null) - c0) * 1000 / r.genChunks;
            Map<String, Double> g1 = groups(); StringBuilder g = new StringBuilder();
            for (Map.Entry<String, Double> e : g1.entrySet()) { double v = (e.getValue() - g0.getOrDefault(e.getKey(), 0.0)) * 1000 / r.genChunks; if (v >= 1) g.append(String.format(Locale.US, "%s=%.0f ", e.getKey(), v)); }
            r.threads = g.toString().trim() + " / 作業役のコア " + cores("Worker-Main-");
            if (mobSec <= 0) return r;

            progress.accept("Mob" + MOBS + "体を配置");
            cmd("gamerule doDaylightCycle false", "Gamerule"); cmd("gamerule doMobSpawning false", "Gamerule");
            cmd("forceload add 4000 0 4127 127", "arked");
            Thread.sleep(3000);
            for (int i = 0; i < MOBS; i++) {
                int x = 4004 + i % 15 * 8, z = 4 + i / 15 * 6;
                cmd("execute positioned " + x + " 0 " + z + " positioned over motion_blocking run summon " + (i % 3 == 0 ? "villager" : "cow") + " ~ ~ ~ {PersistenceRequired:1b}", "Summoned|Unable");
            }
            Thread.sleep(8000);
            progress.accept("Mob" + MOBS + "体の処理");
            long k0 = ticks(); c0 = cpu("Server thread"); t0 = System.nanoTime();
            Thread.sleep((long) (mobSec * 1000));
            long k = ticks() - k0; w = sec(t0);
            r.mobTickMs = (cpu("Server thread") - c0) * 1000 / Math.max(1, k); r.mobTps = k / w;
            String end = cores("Server thread"); if (!end.equals(r.cores)) r.cores += "→" + end;
        } catch (Exception e) {
            r.error = String.valueOf(e.getMessage());
        } finally {
            synchronized (log) { for (String l : log) { if (l.contains("phone-agent")) r.tuner += l + "\n"; int t = l.indexOf("] terrain: "); if (t >= 0) { t += 11; r.gpu += l.substring(t) + "\n"; if (l.startsWith("on,gpu", t)) r.gpuUsed = true; else if (l.startsWith("off,", t) || l.startsWith("count,cpu", t)) r.gpuUsed = false; } } }
            stop();
            delete(new File(dir, "world"));
        }
        return r;
    }

    void stop() {
        Process q = p; if (q == null) return;
        try { synchronized (this) { in.write("stop\n"); in.flush(); } if (q.waitFor(40, TimeUnit.SECONDS)) return; } catch (Exception ignored) { }
        q.destroy(); try { if (!q.waitFor(5, TimeUnit.SECONDS)) q.destroyForcibly(); } catch (InterruptedException ignored) { }
    }
    void kill() { Process q = p; if (q != null) q.destroy(); }

    /**
     * 23×23チャンクを一度に頼んで、全部できるまで待つ。
     * forceload は1チャンクずつ完成を待つので、並列に作る速さを測れない。初期スポーンを移すと、
     * プレイヤーが近づいたときと同じく、周りのチャンクがまとめて頼まれる。
     */
    private void area(int i) throws Exception {
        int x = 20008 + i * 480, z = 8;
        cmd("setworldspawn " + x + " 100 " + z, "Set the world spawn");
        for (long t = System.nanoTime(); !ready(x, z); Thread.sleep(100)) if (sec(t) > 200) throw new IOException("時間切れ: 地形の生成");
    }
    /** 中心から9チャンクの所が動ける状態になるのは、11チャンク先まで完成したとき */
    private boolean ready(int x, int z) throws Exception {
        int[] d = {-9, 0, 9}; int from; synchronized (log) { from = log.size(); }
        StringBuilder q = new StringBuilder(); for (int a : d) for (int b : d) q.append("execute if loaded ").append(x + a * 16).append(" 100 ").append(z + b * 16).append('\n');
        synchronized (this) { in.write(q.toString()); in.flush(); }
        for (long t = System.nanoTime(); sec(t) < 120; ) synchronized (log) {
            int n = 0, ok = 0; for (int k = from; k < log.size(); k++) if (log.get(k).contains("Test passed")) { n++; ok++; } else if (log.get(k).contains("Test failed")) n++;
            if (n >= 9) return ok == 9;
            if (!p.isAlive()) throw new IOException("サーバーが終了しました (" + p.exitValue() + ")");
            log.wait(200);
        }
        throw new IOException("時間切れ: 地形の確認");
    }
    private long ticks() throws Exception {
        Matcher m = Pattern.compile("The time is (\\d+)").matcher(cmd("time query gametime", "The time is")); m.find(); return Long.parseLong(m.group(1));
    }
    private String cmd(String c, String rx) throws Exception {
        int from; synchronized (log) { from = log.size(); }
        synchronized (this) { in.write(c + "\n"); in.flush(); }
        return await(rx, from, 120);
    }
    private String await(String rx, int from, double limit) throws Exception {
        Pattern q = Pattern.compile(rx); long t = System.nanoTime();
        for (;;) {
            synchronized (log) {
                for (; from < log.size(); from++) if (q.matcher(log.get(from)).find()) return log.get(from);
                if (!p.isAlive()) throw new IOException("サーバーが終了しました (" + p.exitValue() + ")");
                log.wait(200);
            }
            if (sec(t) > limit) throw new IOException("時間切れ: " + rx);
        }
    }
    private void read() {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            String l; while ((l = r.readLine()) != null) synchronized (log) { log.add(l); log.notifyAll(); }
        } catch (IOException ignored) { }
    }
    private static double sec(long t0) { return (System.nanoTime() - t0) / 1e9; }

    /** このフォルダを一時フォルダに指定したjavaを探す */
    private String findPid() {
        String mark = "-Djava.io.tmpdir=" + new File(dir, "tmp").getAbsolutePath(); String[] l = new File("/proc").list();
        if (l != null) for (String s : l) if (Character.isDigit(s.charAt(0))) try { if (text(new File("/proc/" + s + "/cmdline")).contains(mark)) return s; } catch (IOException ignored) { }
        return null;
    }
    /** ゲーム本体のスレッドが使えるコアの番号。途中で端末に変えられることがある */
    private String cores(String name) throws IOException {
        File[] ts = new File("/proc/" + pid + "/task").listFiles();
        if (ts != null) for (File t : ts) if (text(new File(t, "comm")).startsWith(name))
            for (String l : text(new File(t, "status")).split("\n")) if (l.startsWith("Cpus_allowed_list:")) return l.substring(18).trim();
        return "?";
    }
    /** スレッドの種類（番号を除いた名前）ごとのCPU時間（秒） */
    private Map<String, Double> groups() {
        Map<String, Double> m = new TreeMap<>(); File[] ts = new File("/proc/" + pid + "/task").listFiles();
        if (ts != null) for (File t : ts) try { m.merge(text(new File(t, "comm")).trim().replaceAll("[-# ]*\\d+$", ""), stat(new File(t, "stat")), Double::sum); } catch (IOException ignored) { }
        return m;
    }
    /** 使ったCPU時間（秒）。thread を渡すと、その名前のスレッドだけ */
    private double cpu(String thread) throws IOException {
        if (thread == null) return stat(new File("/proc/" + pid + "/stat"));
        File[] ts = new File("/proc/" + pid + "/task").listFiles(); double s = 0;
        if (ts != null) for (File t : ts) if (text(new File(t, "comm")).trim().equals(thread)) s += stat(new File(t, "stat"));
        return s;
    }
    private double stat(File f) throws IOException { String s = text(f); String[] a = s.substring(s.lastIndexOf(')') + 2).split(" "); return (Long.parseLong(a[11]) + Long.parseLong(a[12])) / (double) hz; }
    static String text(File f) throws IOException {
        try (InputStream i = new FileInputStream(f)) { ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] b = new byte[8192]; int n; while ((n = i.read(b)) > 0) o.write(b, 0, n); return o.toString(); }
    }
    private void write(String n, String s) throws IOException { try (Writer w = new FileWriter(new File(dir, n))) { w.write(s); } }
    static void delete(File f) { if (!java.nio.file.Files.isSymbolicLink(f.toPath())) { File[] l = f.listFiles(); if (l != null) for (File c : l) delete(c); } f.delete(); }
}
