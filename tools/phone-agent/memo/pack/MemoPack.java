import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;
import javax.tools.*;
import org.objectweb.asm.*;

/**
 * 組み立て用の道具。Mojang の公開名で1つだけ書いた runtime/ と guards.txt から、版ごと・サーバーの種類ごとの部品を作る。
 * 使い方: MemoPack 版の一覧 このフォルダ fetch.py の作業フォルダ 出力先
 * 出力（同じ中身は1つにまとめる）: k/ 足すクラス、r/ その一覧、n/ 名前の表、v/版/種類.txt 書き換える相手と指紋
 */
public final class MemoPack {
    /** 名前だけが変わったもの。「この版から、左を右に」 */
    static String[][] renames;
    /** Forge などが元のクラスを変えている所の指紋。「版 種類 省略 クラス メソッド」→ 指紋 */
    static final Map<String, String> loaders = new HashMap<>();
    static final Set<String> PAPER = Set.of("collide", "entities", "poi", "spawn", "tick", "chunks", "walls", "boxes", "items", "sync");
    static final Map<Path, Object> written = new ConcurrentHashMap<>();
    static Path home, out;

    public static void main(String[] a) throws Exception {
        home = Path.of(a[1]); out = Path.of(a[3]);
        renames = Files.readAllLines(home.resolve("renames.txt")).stream().filter(l -> !l.isBlank() && !l.startsWith("#")).map(l -> l.split(" ", 3)).toArray(String[][]::new);
        Map<String, Set<String>> sorts = new HashMap<>();
        for (String l : Files.readAllLines(home.resolve("loaders.txt"))) {
            if (l.isBlank() || l.startsWith("#")) continue;
            String[] f = l.split(" ");
            sorts.computeIfAbsent(f[0], k -> new TreeSet<>()).add(f[1]);
            if (f.length > 2) loaders.put(String.join(" ", f[0], f[1], f[2], f[3], f[4]), f[5]);
        }
        boolean bad = false;
        Set<String> built = new HashSet<>();
        for (String l : Files.readAllLines(Path.of(a[0]))) {
            if (l.isBlank() || l.startsWith("#")) continue;
            String v = l.split(" ")[0];
            built.add(v);
            try { System.out.println(v + ": " + one(v, Path.of(a[2], v), sorts.getOrDefault(v, Set.of()))); }
            catch (Exception e) { bad = true; System.out.println(v + ": 失敗 " + e); if (Boolean.getBoolean("trace")) e.printStackTrace(); }
        }
        // 使われなかった行は、guards.txt の書き方が変わって、Forge などで省略が黙って止まる印
        for (String k : loaders.keySet()) if (built.contains(k.split(" ")[0])) { bad = true; System.out.println("使われない行: " + k); }
        if (bad) System.exit(1);
    }

    static String one(String version, Path in, Set<String> sorts) throws Exception {
        boolean plain = !Files.exists(in.resolve("mojang.txt"));
        Pack.Names moj = new Pack.Names();
        if (!plain) Pack.mojang(moj, Files.readAllLines(in.resolve("mojang.txt")));
        Map<String, byte[]> obf = new HashMap<>();
        try (ZipFile z = new ZipFile(in.resolve("server.jar").toFile())) {
            for (ZipEntry e : Collections.list(z.entries())) if (e.getName().endsWith(".class")) obf.put(e.getName().replace(".class", ""), z.getInputStream(e).readAllBytes());
        }
        Map<String, Pack.Node> otree = new HashMap<>(), tree = new HashMap<>();
        obf.forEach((n, b) -> otree.put(n, Pack.node(b)));
        Map<String, byte[]> named = new HashMap<>();
        Path tmp = Files.createTempDirectory("memo");
        Map<String, byte[]> runtime = new TreeMap<>();
        try {
            for (byte[] b : obf.values()) {
                byte[] c = Pack.map(b, new Pack.Mapper(moj, otree, null), false);
                String n = new ClassReader(c).getClassName();
                named.put(n, c);
                tree.put(n, Pack.node(c));
                Path f = tmp.resolve("api").resolve(n + ".class"); Files.createDirectories(f.getParent()); Files.write(f, api(c));
            }
            List<File> src = new ArrayList<>();
            try (var l = Files.list(home.resolve("runtime/tinymemo"))) {
                for (Path p : l.sorted().toList()) {
                    Path t = tmp.resolve("src").resolve(p.getFileName()); Files.createDirectories(t.getParent());
                    Files.writeString(t, fill(Files.readString(p), version));
                    src.add(t.toFile());
                }
            }
            StringBuilder cp = new StringBuilder(tmp.resolve("api").toString());
            try (var libs = Files.list(in.resolve("libs"))) { libs.forEach(l -> cp.append(File.pathSeparator).append(l)); }
            StringWriter log = new StringWriter();
            JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
            if (!javac.getTask(log, null, null, List.of("-nowarn", "-Xlint:none", "-Xmaxerrs", "1000", "--release", "17", "-proc:none", "-XDstringConcat=inline", "-encoding", "UTF-8", "-g:none", "-cp", cp.toString(), "-d", tmp.resolve("cls").toString()), null,
                javac.getStandardFileManager(null, null, null).getJavaFileObjects(src.toArray(new File[0]))).call()) throw new IOException(log.toString());
            try (var l = Files.list(tmp.resolve("cls/tinymemo"))) { for (Path p : l.toList()) runtime.put("tinymemo/" + p.getFileName().toString().replace(".class", ""), Pack.older(version, "1.17") ? Down.down(Files.readAllBytes(p)) : Files.readAllBytes(p)); }
        } finally { Pack.delete(tmp); }

        List<String[]> base = new ArrayList<>(), guards = base;
        for (String l : fill(Files.readString(home.resolve("guards.txt")), version).split("\n")) if (!l.isBlank() && !l.startsWith("#") && !l.startsWith("//")) guards.add(l.split(" "));
        for (String[] g : guards) if (!named.containsKey(g[1])) throw new IllegalStateException("クラスが無い: " + String.join(" ", g));

        // 公開名のまま一度組み込んでみて、使う名前を集める
        Record rec = new Record(tree);
        tinymemo.Patcher.use(rec);
        for (byte[] b : runtime.values()) tinymemo.Patcher.rename(b, rec);
        for (String[] g : guards) rec.cls(g[1]);
        tryAll(guards, named, new HashMap<>());

        StringBuilder list = new StringBuilder();
        List<String> order = new ArrayList<>(runtime.keySet());
        order.remove("tinymemo/Memo$Stamp"); order.add(0, "tinymemo/Memo$Stamp"); // 親クラスを先に読み込ませる
        for (String n : order) list.append(list.isEmpty() ? "" : "\n").append(n).append(' ').append(store("k", runtime.get(n)));
        String r = store("r", list.toString().getBytes(StandardCharsets.UTF_8));

        Map<String, Pack.Names> kinds = new LinkedHashMap<>();
        kinds.put("mojang", new Pack.Names());
        if (!plain) {
            Pack.Names back = Pack.reverse(moj);
            kinds.put("official", back);
            kinds.put("intermediary", Pack.then(back, Pack.tiny(Files.readAllLines(in.resolve("intermediary.tiny")))));
            if (Files.exists(in.resolve("srg.tsrg"))) kinds.put("srg", Pack.then(back, Pack.srg(Files.readAllLines(in.resolve("srg.tsrg")), moj)));
        }
        if (Files.exists(in.resolve("spigot.tiny"))) kinds.put("spigot", Pack.tiny(Files.readAllLines(in.resolve("spigot.tiny"))));
        Set<String> all = new TreeSet<>(sorts);
        all.add("vanilla"); all.add("fabric");
        for (String sort : all) {
            String kind = plain ? "mojang" : switch (sort) {
                case "vanilla" -> "official";
                case "fabric" -> "intermediary";
                case "paper", "purpur" -> Pack.older(version, "1.20.5") ? "spigot" : "mojang";
                case "forge" -> Pack.older(version, "1.20.5") ? "srg" : "mojang";
                default -> Pack.older(version, "1.20.2") ? "srg" : "mojang";
            };
            Pack.Names to = kinds.get(kind);
            tinymemo.Names names = rec.table(to);
            Pack.Mapper mapper = new Pack.Mapper(to, tree, null);
            Map<String, byte[]> real = new HashMap<>();
            for (String[] g : base) real.computeIfAbsent(g[1], c -> Pack.map(named.get(c), mapper, false));
            tinymemo.Patcher.use(names);
            // Paper が作り直している所は、Paper に任せる
            Set<String> skip = sort.equals("paper") || sort.equals("purpur") ? PAPER : Set.of();
            guards = base.stream().filter(g -> !skip.contains(g[0])).toList();
            Map<String, byte[]> patched = new HashMap<>();
            Map<String, String> prints = tryAll(guards, real, patched);
            if (sort.equals("vanilla") && Boolean.getBoolean("check")) check(obf, patched, runtime, names, in.resolve("libs"));
            StringBuilder v = new StringBuilder("n " + store("n", text(names.map)) + "\nr " + r);
            for (String[] g : guards) {
                String key = g[0] + " " + g[1] + " " + g[2], other = loaders.remove(version + " " + sort + " " + key);
                v.append("\ng ").append(key).append(' ').append(g.length > 3 ? g[3] : other != null ? other : prints.get(key));
            }
            Path f = out.resolve("v").resolve(version).resolve(sort + ".txt"); Files.createDirectories(f.getParent());
            Files.writeString(f, v);
        }
        return String.join(" ", all) + " 省略 " + new TreeSet<>(guards.stream().map(g -> g[0]).toList()).size();
    }

    /** 全部の省略を組み込んでみる。1つでも組み込めなければ止める。戻り値は指紋 */
    static Map<String, String> tryAll(List<String[]> guards, Map<String, byte[]> classes, Map<String, byte[]> done) {
        Map<String, String> prints = new HashMap<>();
        Map<String, Set<String>> uses = new LinkedHashMap<>();
        for (String[] g : guards) {
            uses.computeIfAbsent(g[1], k -> new LinkedHashSet<>()).add(g[0]);
            String p = tinymemo.Patcher.print(g[1], classes.get(g[1]), g[2]);
            if (p.equals("none")) throw new IllegalStateException("メソッドが無い: " + String.join(" ", g));
            prints.put(g[0] + " " + g[1] + " " + g[2], p);
        }
        uses.forEach((c, f) -> {
            List<String> use = new ArrayList<>(f);
            byte[] b = tinymemo.Patcher.patch(c, classes.get(c), use);
            if (b != null) done.put(new ClassReader(b).getClassName(), b);
            if (use.size() != f.size()) throw new IllegalStateException("組み込めない: " + c + " " + f + " → " + use);
        });
        return prints;
    }

    /** 確認用（-Dcheck=true）: 組み込んだクラスを実際に読み込ませ、JVM の検査に通るか */
    static void check(Map<String, byte[]> obf, Map<String, byte[]> patched, Map<String, byte[]> runtime, tinymemo.Names names, Path libs) throws Exception {
        Map<String, byte[]> all = new HashMap<>(obf);
        all.putAll(patched);
        for (byte[] b : runtime.values()) { byte[] c = tinymemo.Patcher.rename(b, names); all.put(new ClassReader(c).getClassName(), c); }
        List<java.net.URL> urls = new ArrayList<>();
        try (var l = Files.list(libs)) { for (Path p : l.toList()) urls.add(p.toUri().toURL()); }
        ClassLoader l = new java.net.URLClassLoader(urls.toArray(new java.net.URL[0]), ClassLoader.getPlatformClassLoader()) {
            @Override protected Class<?> findClass(String n) throws ClassNotFoundException {
                byte[] b = all.get(n.replace('.', '/'));
                return b == null ? super.findClass(n) : defineClass(n, b, 0, b.length);
            }
        };
        // 使っているメンバーが本当にあるかも見る
        Map<String, Pack.Node> tree = new HashMap<>();
        all.forEach((n, b) -> tree.put(n, Pack.node(b)));
        StringBuilder bad = new StringBuilder();
        List<String> ours = new ArrayList<>(patched.keySet());
        for (String n : all.keySet()) if (n.startsWith("tinymemo/")) ours.add(n);
        for (String n : ours) {
            new ClassReader(all.get(n)).accept(new ClassVisitor(Opcodes.ASM9) {
                @Override public MethodVisitor visitMethod(int x, String m, String d, String s, String[] e) {
                    return new MethodVisitor(Opcodes.ASM9) {
                        void see(String o, String k) {
                            if (!all.containsKey(o)) return;
                            List<String> up = up(tree, o);
                            for (String c : up) {
                                Integer acc = tree.get(c).members().get(k);
                                if (acc == null) continue;
                                if (n.startsWith("tinymemo/") && !c.startsWith("tinymemo/") && (acc & Opcodes.ACC_PUBLIC) == 0) bad.append("\n  公開されていない ").append(n).append(" → ").append(c).append(' ').append(k);
                                return;
                            }
                            // 親が Java やライブラリのクラスなら、そちらにある
                            if (up.stream().allMatch(c -> (tree.get(c).itf().length == 0 || all.keySet().containsAll(List.of(tree.get(c).itf()))) && (tree.get(c).sup().equals("java/lang/Object") || all.containsKey(tree.get(c).sup()))) && !k.matches("(ordinal|name|hashCode|equals|getClass|toString|values|clone)\\(.*"))
                                bad.append("\n  無い ").append(n).append(" → ").append(o).append(' ').append(k);
                        }
                        @Override public void visitFieldInsn(int op, String o, String f, String fd) { see(o, f); }
                        @Override public void visitMethodInsn(int op, String o, String f, String fd, boolean i) { see(o, f + fd); }
                    };
                }
            }, 0);
            new ClassReader(all.get(n)).accept(new org.objectweb.asm.commons.ClassRemapper(new ClassWriter(0), new org.objectweb.asm.commons.Remapper(Opcodes.ASM9) {
                @Override public String map(String c) {
                    if ((c.startsWith("net/minecraft/") || !c.contains("/")) && !all.containsKey(c)) bad.append("\n  クラスが無い ").append(n).append(" → ").append(c);
                    return c;
                }
            }), 0);
            try { Class.forName(n.replace('/', '.'), true, l); }
            catch (VerifyError | ClassFormatError | IncompatibleClassChangeError e) { bad.append("\n  ").append(n).append(' ').append(e.toString().lines().limit(6).reduce("", (x, y) -> x + y.trim() + " ")); }
            catch (Throwable e) { /* 単独では初期化できないものもある。検査は初期化の前に済んでいる */ }
        }
        if (!bad.isEmpty()) System.out.println("  検査:" + bad);
    }

    /** 聞かれた名前を覚える。答えは公開名のまま */
    static final class Record extends tinymemo.Names {
        final Map<String, Pack.Node> tree;
        final Set<String> classes = new TreeSet<>(), members = new TreeSet<>();
        /** 「クラス 探した名前」→ 公開名+型 */
        final Map<String, String> loose = new TreeMap<>();
        Record(Map<String, Pack.Node> tree) { this.tree = tree; }
        @Override public boolean recording() { return true; }
        @Override public String cls(String c) { if (tree.containsKey(c)) classes.add(c); return c; }
        @Override public String field(String o, String n) { if (tree.containsKey(o)) members.add(o + " " + n); return n; }
        @Override public String method(String o, String n, String d) { if (tree.containsKey(o)) members.add(o + " " + n + d); desc(d); return n; }
        @Override public String[] find(String o, String name) {
            int q = name.indexOf('(');
            if (q >= 0) { if (tree.containsKey(o)) members.add(o + " " + name); return new String[] {name.substring(0, q), desc(name.substring(q))}; }
            String[] w = name.split("~");
            for (String c : up(tree, o)) {
                List<String> found = new ArrayList<>();
                for (var m : tree.get(c).members().entrySet()) if (m.getKey().startsWith(w[0] + "(") && (m.getValue() & Opcodes.ACC_BRIDGE) == 0) {
                    String d = m.getKey().substring(w[0].length());
                    if (w.length == 1 || simple(d).equals(w[1])) found.add(d);
                }
                if (found.size() > 1) throw new IllegalStateException("同じ名前が複数: " + o + " " + name + " " + found.stream().map(Record::simple).toList());
                if (found.isEmpty()) continue;
                loose.put(o + " " + name, w[0] + found.get(0));
                desc(found.get(0));
                return new String[] {w[0], found.get(0)};
            }
            return new String[] {name, null};
        }

        /** 引数の型の名前だけを並べたもの */
        static String simple(String d) {
            return String.join(",", Arrays.stream(Type.getArgumentTypes(d)).map(t -> t.getClassName().replaceFirst(".*[.$]", "")).toList());
        }

        /** 集めた名前の、行き先での名前 */
        tinymemo.Names table(Pack.Names to) {
            tinymemo.Names r = new tinymemo.Names();
            for (String c : classes) { String x = to.c.getOrDefault(c, c); if (!x.equals(c)) r.map.put(c, x); }
            for (String m : members) { String x = look(to, m), n = m.substring(m.indexOf(' ') + 1).replaceFirst("\\(.*", ""); if (x != null && !x.equals(n)) r.map.put(m, x); }
            loose.forEach((m, real) -> {
                String o = m.substring(0, m.indexOf(' ')), x = look(to, o + " " + real);
                int q = real.indexOf('(');
                r.map.put(m + "()", (x == null ? real.substring(0, q) : x) + r.desc(real.substring(q)));
            });
            return r;
        }
        private String look(Pack.Names to, String m) {
            String o = m.substring(0, m.indexOf(' ')), k = m.substring(o.length() + 1);
            boolean lost = false;
            for (String c : up(tree, o)) if (tree.get(c).members().containsKey(k)) {
                String x = to.m.get(c + " " + k);
                if (x != null) return x;
                lost |= to.lost.containsKey(c + " " + k);
            }
            if (lost) throw new IllegalStateException("対応表に無い: " + m);
            return null;
        }
    }

    static List<String> up(Map<String, Pack.Node> tree, String c) {
        List<String> r = new ArrayList<>(), todo = new ArrayList<>(List.of(c));
        for (int i = 0; i < todo.size(); i++) {
            Pack.Node n = tree.get(todo.get(i));
            if (n == null) continue;
            r.add(todo.get(i));
            if (n.sup() != null) todo.add(n.sup());
            todo.addAll(List.of(n.itf()));
        }
        return r;
    }

    static byte[] text(Map<String, String> m) {
        StringBuilder b = new StringBuilder();
        new TreeMap<>(m).forEach((k, v) -> b.append(b.isEmpty() ? "" : "\n").append(k).append('\t').append(v));
        return b.toString().getBytes(StandardCharsets.UTF_8);
    }

    static String store(String dir, byte[] b) throws Exception {
        String n = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b), 0, 6);
        Path f = out.resolve(dir).resolve(n);
        if (written.putIfAbsent(f, f) == null) { Files.createDirectories(f.getParent()); Files.write(f, b); }
        return n;
    }

    /** コンパイルの相手。起動時に公開に変えるものもあるので、全部見えるようにする */
    static byte[] api(byte[] b) {
        ClassWriter w = new ClassWriter(0);
        new ClassReader(b).accept(new ClassVisitor(Opcodes.ASM9, w) {
            int open(int x) { return x & ~(Opcodes.ACC_PRIVATE | Opcodes.ACC_PROTECTED) | Opcodes.ACC_PUBLIC; }
            @Override public void visit(int v, int x, String n, String s, String p, String[] i) { super.visit(Math.min(v & 0xffff, Opcodes.V17), open(x), n, s, p, i); }
            @Override public void visitInnerClass(String n, String o, String i, int x) { super.visitInnerClass(n, o, i, open(x)); }
            @Override public FieldVisitor visitField(int x, String n, String d, String s, Object v) { return super.visitField(open(x), n, d, s, v); }
            @Override public MethodVisitor visitMethod(int x, String n, String d, String s, String[] e) { return super.visitMethod(open(x), n, d, s, e); }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG);
        return w.toByteArray();
    }

    /** 「//#if >=1.20.5 && <1.21」「//#else」「//#endif」で版ごとの違いを選び、名前の変更を当てる */
    static String fill(String s, String v) {
        StringBuilder b = new StringBuilder();
        Deque<Boolean> on = new ArrayDeque<>();
        for (String l : s.split("\n", -1)) {
            String t = l.trim();
            if (t.startsWith("//#if ")) on.push(holds(t.substring(6), v));
            else if (t.equals("//#else")) on.push(!on.pop());
            else if (t.equals("//#endif")) on.pop();
            else b.append(on.contains(false) ? "" : l).append('\n');
        }
        if (!on.isEmpty()) throw new IllegalStateException("#endif が無い");
        s = b.toString();
        for (String[] r : renames) if (holds(r[0].startsWith("<") ? r[0] : ">=" + r[0], v)) s = s.replace(r[1], r[2]);
        return s;
    }

    static boolean holds(String when, String v) {
        for (String c : when.split("&&")) {
            c = c.trim();
            boolean ok = c.startsWith(">=") ? !Pack.older(v, c.substring(2)) : c.startsWith("<") && Pack.older(v, c.substring(1));
            if (!ok) return false;
        }
        return true;
    }
}
