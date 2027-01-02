import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;
import javax.tools.*;
import org.objectweb.asm.*;
import org.objectweb.asm.commons.*;

/**
 * 組み立て用の道具。Mojang の公開名で書いた AnyoneTerrain を版ごとにコンパイルし、その版の公式・Fabric・Forge で使われる名前に置き換える。
 * 使い方: Pack versions.txt AnyoneTerrain.java fetch.py の作業フォルダ 出力先
 * 出力: <版>/targets.txt と <版>/<名前の種類>/*.bin。書き換え側（terrain.Patcher）が読む。
 */
public final class Pack {
    static final String PKG = "net/minecraft/world/level/levelgen/", GEN = PKG + "NoiseBasedChunkGenerator", HOOK = PKG + "AnyoneTerrain";
    static final String[] INNER = {"$Walk$Foreign", "$Walk", ""};
    /** Mod が手を入れていないかを見張る場所。「部分、クラス、メソッド名」で、名前が無ければ全部。1.20.4 までの ChunkStatus は、ラムダの名前から段階を見分けられないので全部見る */
    static final String[][] WATCH = {
        {"shape", GEN, "doFill|createNoiseChunk|createFluidPicker"}, {"shape", PKG + "NoiseChunk"}, {"shape", PKG + "Aquifer$NoiseBasedAquifer"}, {"shape", PKG + "OreVeinifier"},
        {"beard", PKG + "Beardifier", "compute|fillArray"},
        {"chain", GEN, "buildSurface|applyCarvers"}, {"chain", PKG + "SurfaceSystem"}, {"chain", PKG + "SurfaceRules$Context"},
        {"chain", PKG + "carver/WorldCarver"}, {"chain", PKG + "carver/CaveWorldCarver"}, {"chain", PKG + "carver/CanyonWorldCarver"},
        {"chain", "net/minecraft/world/level/chunk/ChunkStatus"}, {"chain", "net/minecraft/world/level/chunk/status/ChunkStatus"}, {"chain", "net/minecraft/world/level/chunk/status/ChunkStep"},
        {"chain", "net/minecraft/world/level/chunk/status/ChunkStatusTasks", "generateNoise|generateSurface|generateCarvers"}};
    record Node(String sup, String[] itf, Map<String, Integer> members) { }
    /** 名前の置き換え表。クラスは内部名、メンバーは「クラス 名前+型」（フィールドは「クラス 名前」） */
    static final class Names { final Map<String, String> c = new HashMap<>(), m = new HashMap<>(); /** 難読化されているのに、行き先の表に無いもの → 元の（難読化された）名前 */ final Map<String, String> lost = new HashMap<>(); }

    public static void main(String[] a) throws Exception {
        String source = Files.readString(Path.of(a[1]));
        ExecutorService pool = Executors.newFixedThreadPool(Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors())));
        Map<String, Future<String>> all = new LinkedHashMap<>();
        for (String l : Files.readAllLines(Path.of(a[0]))) {
            if (l.isBlank() || l.startsWith("#")) continue;
            String[] p = l.split(" ", 2);
            all.put(p[0], pool.submit(() -> one(p[0], p[1], source, Path.of(a[2], p[0]), Path.of(a[3], p[0]))));
        }
        pool.shutdown();
        boolean bad = false;
        for (Map.Entry<String, Future<String>> e : all.entrySet()) try { System.out.println(e.getKey() + ": " + e.getValue().get()); }
        catch (ExecutionException x) { bad = true; System.out.println(e.getKey() + ": 失敗 " + x.getCause()); }
        if (bad) System.exit(1);
    }

    static String one(String version, String expected, String source, Path in, Path out) throws Exception {
        boolean plain = !Files.exists(in.resolve("mojang.txt"));
        Names moj = new Names();
        if (!plain) mojang(moj, Files.readAllLines(in.resolve("mojang.txt")));
        // 公式のクラスを公開名にして、コンパイルの相手にする
        Map<String, byte[]> obf = new HashMap<>();
        try (ZipFile z = new ZipFile(in.resolve("server.jar").toFile())) {
            for (ZipEntry e : Collections.list(z.entries())) if (e.getName().endsWith(".class")) obf.put(e.getName().replace(".class", ""), z.getInputStream(e).readAllBytes());
        }
        Map<String, Node> tree = new HashMap<>();
        obf.forEach((n, b) -> tree.put(n, node(b)));
        Path api = Files.createTempDirectory("terrain-api"), classes = Files.createTempDirectory("terrain-cls");
        try {
            Map<String, byte[]> named = new HashMap<>();
            for (Map.Entry<String, byte[]> e : obf.entrySet()) {
                byte[] b = map(e.getValue(), new Mapper(moj, tree, null), true);
                String n = new ClassReader(b).getClassName();
                named.put(n, b);
                Path f = api.resolve(n + ".class"); Files.createDirectories(f.getParent()); Files.write(f, b);
            }
            Path src = classes.resolve("AnyoneTerrain.java");
            Files.writeString(src, fill(source, version, expected.equals("-") ? "" : expected));
            StringBuilder cp = new StringBuilder(api.toString());
            try (var libs = Files.list(in.resolve("libs"))) { libs.forEach(l -> cp.append(File.pathSeparator).append(l)); }
            StringWriter log = new StringWriter();
            JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
            if (!javac.getTask(log, null, null, List.of("-nowarn", "-Xlint:none", "--release", "17", "-proc:none", "-cp", cp.toString(), "-d", classes.toString()), null, javac.getStandardFileManager(null, null, null).getJavaFileObjects(src.toFile())).call())
                throw new IOException(log.toString());

            Map<String, Node> ntree = new HashMap<>();
            named.forEach((n, b) -> ntree.put(n, node(b)));
            Map<String, Names> kinds = new LinkedHashMap<>();
            kinds.put("mojang", new Names());
            if (!plain) {
                Names back = reverse(moj);
                kinds.put("official", back);
                kinds.put("intermediary", then(back, tiny(Files.readAllLines(in.resolve("intermediary.tiny")))));
                if (Files.exists(in.resolve("srg.tsrg"))) kinds.put("srg", then(back, srg(Files.readAllLines(in.resolve("srg.tsrg")), moj)));
            }
            StringBuilder targets = new StringBuilder(), watch = new StringBuilder();
            String exec = older(version, "1.21") ? "Ljava/util/concurrent/Executor;" : "", L = "Lnet/minecraft/world/level/";
            String CA = L + "chunk/ChunkAccess;", BL = L + "levelgen/blending/Blender;", SM = L + "StructureManager;", RS = L + "levelgen/RandomState;", CF = "Ljava/util/concurrent/CompletableFuture;";
            for (Map.Entry<String, Names> k : kinds.entrySet()) {
                Mapper r = new Mapper(k.getValue(), ntree, k.getKey());
                for (String i : INNER) {
                    byte[] b = map(Files.readAllBytes(classes.resolve(HOOK + i + ".class")), r, false);
                    Path f = out.resolve(k.getKey()).resolve("AnyoneTerrain" + i + ".bin"); Files.createDirectories(f.getParent()); Files.write(f, b);
                }
                String doFill = "(" + BL + SM + RS + CA + "II)" + CA, noise = "(" + exec + BL + RS + SM + CA + ")" + CF;
                targets.append(String.join(" ", k.getKey(), r.map(GEN), r.map(HOOK),
                    r.mapMethodName(GEN, "doFill", doFill) + r.mapMethodDesc(doFill), r.mapMethodName(GEN, "fillFromNoise", noise) + r.mapMethodDesc(noise),
                    r.mapMethodDesc("(L" + GEN + ";" + BL + SM + RS + CA + "II)Z"), r.mapMethodDesc("(" + CA + ")V"), r.mapMethodDesc("(" + CF + "L" + GEN + ";" + RS + SM + CA + ")" + CF)));
                if (older(version, "1.20")) {
                    String WR = "Lnet/minecraft/server/level/WorldGenRegion;", GS = L + "levelgen/GenerationStep$Carving;";
                    String surface = "(" + WR + SM + RS + CA + ")V", carve = "(" + WR + "J" + RS + L + "biome/BiomeManager;" + SM + CA + GS + ")V";
                    targets.append(' ').append(String.join(" ", r.mapMethodName(GEN, "buildSurface", surface) + r.mapMethodDesc(surface), r.mapMethodDesc("(" + CA + ")Z"),
                        r.mapMethodName(GEN, "applyCarvers", carve) + r.mapMethodDesc(carve), r.mapMethodDesc("(" + CA + GS + ")Z")));
                }
                targets.append('\n');
                for (String[] w : WATCH) if (ntree.containsKey(w[1])) {
                    List<String> l = new ArrayList<>();
                    for (String m : new TreeSet<>(ntree.get(w[1]).members.keySet())) {
                        int q = m.indexOf('(');
                        if (q < 0 || w.length > 2 && !m.substring(0, q).replaceAll("^lambda\\$|\\$\\d+$", "").matches(w[2])) continue;
                        l.add((m.startsWith("<") ? m.substring(0, q) : k.getValue().m.getOrDefault(w[1] + " " + m, m.substring(0, q))) + r.mapMethodDesc(m.substring(q)));
                    }
                    if (l.isEmpty()) throw new IllegalStateException("見張るメソッドが無い: " + w[1]);
                    String line = w[0] + " " + r.map(w[1]) + " " + String.join(" ", l) + "\n";
                    if (watch.indexOf(line) < 0) watch.append(line);
                }
            }
            Files.writeString(out.resolve("watch.txt"), watch);
            Files.writeString(out.resolve("targets.txt"), targets);
            return String.join(" ", kinds.keySet());
        } finally { delete(api); delete(classes); }
    }

    /** 版ごとに違う呼び方を埋める */
    static String fill(String s, String v, String expected) {
        Map<String, String> t = new HashMap<>();
        boolean old2 = older(v, "1.21.2"), plain = !older(v, "26.1");
        t.put("EXPECTED", expected);
        t.put("STATUSPKG", older(v, "1.20.5") ? "net.minecraft.world.level.chunk" : "net.minecraft.world.level.chunk.status");
        t.put("UTIL", older(v, "1.21.11") ? "net.minecraft.Util" : "net.minecraft.util.Util");
        t.put("CARVING", old2 ? "GenerationStep.Carving.AIR" : "");
        t.put("CARVEARG", old2 ? ", GenerationStep.Carving.AIR" : "");
        t.put("SETSTATUS", older(v, "1.21") ? "setStatus" : "setPersistedStatus");
        t.put("MINY", old2 ? "getMinBuildHeight" : "getMinY");
        t.put("MARK", older(v, "26.2") ? "markPosForPostprocessing" : "markPosForPostProcessing");
        t.put("AQUIFERS", "isAquifersEnabled"); t.put("VEINS", "oreVeinsEnabled");
        String x = plain ? "x()" : "x", z = plain ? "z()" : "z";
        t.put("POSX", "pos." + x); t.put("POSZ", "pos." + z); t.put("BADX", "chunk.getPos()." + x); t.put("BADZ", "chunk.getPos()." + z);
        if (older(v, "1.20")) s = s.replace("//@1.19 ", "");
        for (Map.Entry<String, String> e : t.entrySet()) s = s.replace("@" + e.getKey() + "@", e.getValue());
        return s;
    }
    static boolean older(String a, String b) {
        int[] x = nums(a), y = nums(b);
        for (int i = 0; i < 3; i++) if (x[i] != y[i]) return x[i] < y[i];
        return false;
    }
    static int[] nums(String v) { int[] r = new int[3]; String[] p = v.split("\\."); for (int i = 0; i < p.length; i++) r[i] = Integer.parseInt(p[i]); return r; }

    // ---------------- 対応表 ----------------
    static void mojang(Names n, List<String> lines) {
        for (String l : lines) if (l.charAt(0) != '#' && l.charAt(0) != ' ') { int i = l.indexOf(" -> "); n.c.put(l.substring(i + 4, l.length() - 1).replace('.', '/'), l.substring(0, i).replace('.', '/')); }
        Map<String, String> back = new HashMap<>(); n.c.forEach((k, v) -> back.put(v, k));
        String cur = null;
        for (String l : lines) {
            if (l.charAt(0) == '#') continue;
            if (l.charAt(0) != ' ') { cur = l.substring(l.indexOf(" -> ") + 4, l.length() - 1).replace('.', '/'); continue; }
            String[] p = l.trim().split(" -> "); String d = p[0].replaceFirst("^\\d+:\\d+:", ""); int sp = d.indexOf(' '), q = d.indexOf('(');
            if (q < 0) n.m.put(cur + " " + p[1], d.substring(sp + 1));
            else {
                StringBuilder s = new StringBuilder("(");
                for (String x : d.substring(q + 1, d.length() - 1).split(",")) if (!x.isEmpty()) s.append(desc(x, back));
                n.m.put(cur + " " + p[1] + s + ")" + desc(d.substring(0, sp), back), d.substring(sp + 1, q));
            }
        }
    }
    static final Map<String, String> PRIM = Map.of("void", "V", "int", "I", "long", "J", "boolean", "Z", "byte", "B", "char", "C", "short", "S", "float", "F", "double", "D");
    static String desc(String t, Map<String, String> back) {
        if (t.endsWith("[]")) return "[" + desc(t.substring(0, t.length() - 2), back);
        if (PRIM.containsKey(t)) return PRIM.get(t);
        t = t.replace('.', '/'); return "L" + back.getOrDefault(t, t) + ";";
    }
    static Remapper classes(Map<String, String> c) { return new Remapper(Opcodes.ASM9) { @Override public String map(String n) { return c.get(n); } }; }
    static Names reverse(Names n) {
        Names r = new Names(); Remapper to = classes(n.c);
        n.c.forEach((k, v) -> r.c.put(v, k));
        n.m.forEach((k, v) -> { int sp = k.indexOf(' '), q = k.indexOf('('); String o = to.mapType(k.substring(0, sp)); r.m.put(o + " " + v + (q < 0 ? "" : to.mapMethodDesc(k.substring(q))), k.substring(sp + 1, q < 0 ? k.length() : q)); });
        return r;
    }
    /** 公開名 → 難読化名 → その環境の名前 */
    static Names then(Names back, Names next) {
        Names r = new Names(); Remapper to = classes(back.c);
        back.c.forEach((k, v) -> r.c.put(k, next.c.getOrDefault(v, v)));
        back.m.forEach((k, v) -> { 
            int sp = k.indexOf(' '), q = k.indexOf('(');
            String x = next.m.get(to.mapType(k.substring(0, sp)) + " " + v + (q < 0 ? "" : to.mapMethodDesc(k.substring(q))));
            if (x != null) r.m.put(k, x); else if (!v.equals(k.substring(sp + 1, q < 0 ? k.length() : q))) r.lost.put(k, v);
        });
        return r;
    }
    static Names tiny(List<String> lines) {
        Names n = new Names(); String cur = null;
        for (String l : lines) {
            String[] p = l.split("\t");
            if (p[0].equals("c")) { cur = p[1]; n.c.put(cur, p[2]); }
            else if (l.startsWith("\tf\t") || l.startsWith("\tm\t")) n.m.put(cur + " " + p[3] + (p[1].equals("m") ? p[2] : ""), p[4]);
        }
        return n;
    }
    /** Forge: クラスは公開名、中身は SRG の名前 */
    static Names srg(List<String> lines, Names moj) {
        // クラスの名前は、1.17 からは Mojang と同じ。それより前は、この表にある MCP の名前
        boolean own = !lines.get(0).startsWith("tsrg2");
        Names n = new Names(); n.c.putAll(moj.c); String cur = null;
        for (String l : lines) {
            if (l.startsWith("tsrg2") || l.startsWith("\t\t")) continue;
            String[] p = l.trim().split(" ");
            if (!l.startsWith("\t")) { cur = p[0]; if (own) n.c.put(cur, p[1]); } else if (p[1].startsWith("(")) n.m.put(cur + " " + p[0] + p[1], p[2]); else n.m.put(cur + " " + p[0], p[1]);
        }
        return n;
    }

    // ---------------- クラスの書き換え ----------------
    static Node node(byte[] b) {
        Map<String, Integer> m = new HashMap<>(); ClassReader r = new ClassReader(b);
        r.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override public FieldVisitor visitField(int x, String n, String d, String s, Object v) { m.put(n, x); return null; }
            @Override public MethodVisitor visitMethod(int x, String n, String d, String s, String[] e) { m.put(n + d, x); return null; }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG);
        return new Node(r.getSuperName(), r.getInterfaces(), m);
    }
    static byte[] map(byte[] b, Remapper r, boolean api) {
        ClassWriter w = new ClassWriter(0);
        ClassVisitor v = new ClassRemapper(w, r);
        // コンパイルの相手は形だけあればよい。新しい Java のクラスも、今の javac が読める版の番号にする
        if (api) v = new ClassVisitor(Opcodes.ASM9, v) { @Override public void visit(int x, int acc, String n, String s, String p, String[] i) { super.visit(Math.min(x & 0xffff, Opcodes.V17), acc, n, s, p, i); } };
        new ClassReader(b).accept(v, api ? ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG : 0);
        return w.toByteArray();
    }
    static final class Mapper extends Remapper {
        final Names n; final Map<String, Node> tree; final String kind;
        Mapper(Names n, Map<String, Node> tree, String kind) { super(Opcodes.ASM9); this.n = n; this.tree = tree; this.kind = kind; }
        @Override public String map(String c) {
            if (c.startsWith(HOOK)) return n.c.isEmpty() ? c : n.c.get(GEN).replaceFirst("[^/]*$", "") + c.substring(PKG.length());
            String r = n.c.get(c);
            if (r == null && kind != null && !n.c.isEmpty() && c.startsWith("net/minecraft/")) throw new IllegalStateException("名前が無い: " + c);
            return r == null ? c : r;
        }
        @Override public String mapFieldName(String o, String f, String d) { return member(o, f, f); }
        @Override public String mapMethodName(String o, String m, String d) { return m.startsWith("<") ? m : member(o, m + d, m); }
        @Override public String mapInvokeDynamicMethodName(String m, String d) { return m; }
        @Override public String mapRecordComponentName(String o, String c, String d) { return member(o, c, c); }
        /** 定義しているクラスまでたどって名前を引く。書き換えた後に使えなくなる公開でないものは、ここで止める */
        private String member(String owner, String key, String name) {
            if (!tree.containsKey(owner)) return name;
            Deque<String> todo = new ArrayDeque<>(List.of(owner)); boolean found = false; String lost = null;
            while (!todo.isEmpty()) {
                String c = todo.poll(); Node x = tree.get(c);
                if (x == null) continue;
                Integer acc = x.members.get(key);
                if (acc != null) {
                    if (kind != null && (acc & Opcodes.ACC_PUBLIC) == 0 && !owner.equals(GEN)) throw new IllegalStateException("公開されていない: " + c + " " + key);
                    found = true; String r = n.m.get(c + " " + key);
                    if (r != null) return r;
                    if (lost == null) lost = n.lost.get(c + " " + key); // 上書きしているメソッドは、親の側にだけ載っていることがある
                }
                if (x.sup != null) todo.add(x.sup);
                todo.addAll(List.of(x.itf));
            }
            if (lost != null) {
                if (kind != null) throw new IllegalStateException("対応表に無い: " + owner + " " + key);
                return lost; // そのサーバーでも、難読化された名前のまま
            }
            if (kind != null && !found) throw new IllegalStateException("見つからない: " + owner + " " + key);
            return name;
        }
    }
    static void delete(Path p) throws IOException { try (var s = Files.walk(p)) { for (Path f : s.sorted(Comparator.reverseOrder()).toList()) Files.delete(f); } }
}
