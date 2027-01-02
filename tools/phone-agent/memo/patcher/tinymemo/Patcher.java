package tinymemo;

import java.io.IOException;
import java.io.InputStream;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.util.function.Supplier;
import org.objectweb.asm.*;
import org.objectweb.asm.commons.*;
import org.objectweb.asm.tree.*;

/**
 * 「まわりが変わっていなければ、同じ計算を繰り返さない」ための書き換え。
 *
 * サーバーのクラスが読み込まれるとき（Mixin 適用後）に呼ばれ、決まったメソッドの入口と出口に {@link Memo} の呼び出しを足す。
 * 省略が正しいのは元の処理が分かっている場合だけなので、結果に関わるメソッドの指紋を guards.txt と比べ、
 * 1つでも違えば（Mod が手を加えていれば）その省略は使わない。
 */
public final class Patcher {
    private static final String M = "tinymemo/Memo", COUNT = "tinymemo/Count", SLOT = "tinymemo/Slot";

    /** 省略の名前 → 前提になる省略（ver は区画の変更番号） */
    private static final Map<String, List<String>> FEATURES = new LinkedHashMap<>();
    static {
        FEATURES.put("ver", Collections.emptyList());
        FEATURES.put("fluid", Arrays.asList("ver"));
        FEATURES.put("collide", Arrays.asList("ver"));
        FEATURES.put("blockentity", Arrays.asList("ver"));
        FEATURES.put("entities", Arrays.asList("ver"));
        FEATURES.put("poi", Arrays.asList("ver"));
        FEATURES.put("spawn", Arrays.asList("ver"));
        FEATURES.put("sync", Collections.emptyList());
        FEATURES.put("tick", Arrays.asList("ver"));
        FEATURES.put("chunks", Arrays.asList("ver"));
        FEATURES.put("brain", Arrays.asList("ver"));
        FEATURES.put("goals", Arrays.asList("ver"));
        FEATURES.put("equip", Arrays.asList("ver"));
        FEATURES.put("wall", Arrays.asList("ver"));
        FEATURES.put("walls", Arrays.asList("ver", "collide"));
        FEATURES.put("attr", Collections.emptyList());
        FEATURES.put("boxes", Arrays.asList("ver", "collide"));
        FEATURES.put("items", Arrays.asList("boxes", "entities"));
        FEATURES.put("inside", Arrays.asList("ver"));
    }

    /** この版・この種類のサーバーでの名前。Patcher は Mojang の公開名で書き、ここで置き換える */
    static Names names = new Names();

    /** クラス（公開名） → 省略 → メソッド → 指紋。組み立てのときに、公式の中身から作る */
    private static final Map<String, Map<String, Map<String, String>>> GUARDS = new LinkedHashMap<>();
    /** 実際の名前 → 公開名 */
    private static final Map<String, String> TARGETS = new LinkedHashMap<>();
    private static final Map<String, Integer> missing = new HashMap<>();
    private static final Set<String> broken = new HashSet<>(), passed = new HashSet<>(), enabled = new HashSet<>();
    private static final boolean PRINT = Boolean.getBoolean("tiny.memo.print");
    private static List<String> runtime = Collections.emptyList();
    private static Class<?> on;
    private static ClassLoader game;
    /** 書き換え中のクラスの公開名 */
    private static String self;

    private static native Class<?> define(ClassLoader loader, String name, byte[] code);
    /** loader の Minecraft モジュールから、後から足したクラスを見えるようにする */
    private static native boolean link(ClassLoader loader, String pkg, Class<?> to);

    /** 書き換え対象のクラス名（改行区切り）。アプリが -Danyone.memo=版,種類 で伝えた組に対応していなければ null */
    public static String targets() throws IOException {
        String[] env = System.getProperty("anyone.memo", "").split(",");
        InputStream in = env.length < 2 ? null : Patcher.class.getResourceAsStream("/v/" + env[0] + "/" + env[1] + ".txt");
        if (in == null) return null;
        load(new String(all(in), StandardCharsets.UTF_8).split("\n"));
        return String.join("\n", TARGETS.keySet());
    }

    /** 行の種類: n 名前の表、r 足すクラスの一覧、g 省略 クラス メソッド 指紋 */
    static void load(String[] lines) throws IOException {
        for (String l : lines) {
            String[] f = l.split(" ");
            switch (f[0]) {
                case "n" -> names.read(new String(read("/n/" + f[1]), StandardCharsets.UTF_8).split("\n"));
                case "r" -> runtime = Arrays.asList(new String(read("/r/" + f[1]), StandardCharsets.UTF_8).split("\n"));
                case "g" -> GUARDS.computeIfAbsent(f[2], k -> new LinkedHashMap<>()).computeIfAbsent(f[1], k -> new LinkedHashMap<>()).put(f[3], f[4]);
                default -> { }
            }
        }
        GUARDS.forEach((c, g) -> {
            TARGETS.put(names.cls(c), c);
            g.keySet().forEach(f -> missing.merge(f, 1, Integer::sum));
        });
        if (System.getProperty("java.version").startsWith("1.8")) TARGETS.put(JAR_HANDLER, "");
    }

    private static byte[] read(String path) throws IOException {
        try (InputStream in = Patcher.class.getResourceAsStream(path)) {
            return all(in);
        }
    }

    /** readAllBytes は Java 8 にない */
    private static byte[] all(InputStream in) throws IOException {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        byte[] b = new byte[8192];
        for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
        return o.toByteArray();
    }

    /** Forge 1.16.3・1.16.4 は、8u321 でなくなった Java 内部のコンストラクターを呼ぶため、新しい Java 8 では起動しない。今ある方を呼ばせる */
    private static final String JAR_HANDLER = "cpw/mods/modlauncher/SecureJarHandler";

    private static byte[] jarHandler(byte[] code) {
        String k = "sun/security/util/ManifestEntryVerifier", old = "(Ljava/util/jar/Manifest;)V", now = "(Ljava/util/jar/Manifest;Ljava/lang/String;)V";
        try {
            boolean has = false;
            for (java.lang.reflect.Constructor<?> x : Class.forName(k.replace('/', '.')).getDeclaredConstructors()) {
                if (Type.getConstructorDescriptor(x).equals(old)) return null;
                has |= Type.getConstructorDescriptor(x).equals(now);
            }
            if (!has) return null;
        } catch (ClassNotFoundException e) { return null; }
        ClassReader r = new ClassReader(code);
        ClassWriter w = new ClassWriter(r, ClassWriter.COMPUTE_MAXS);
        r.accept(new ClassVisitor(Opcodes.ASM9, w) {
            @Override public MethodVisitor visitMethod(int a, String n, String d, String s, String[] e) {
                return new MethodVisitor(Opcodes.ASM9, super.visitMethod(a, n, d, s, e)) {
                    @Override public void visitMethodInsn(int op, String o, String n, String d, boolean i) {
                        if (o.equals(k) && d.equals(old)) { super.visitInsn(Opcodes.ACONST_NULL); d = now; }
                        super.visitMethodInsn(op, o, n, d, i);
                    }
                };
            }
        }, 0);
        return w.toByteArray();
    }

    /** 書き換えたクラスを返す。書き換えないなら null */
    public static synchronized byte[] transform(ClassLoader loader, String name, byte[] code) throws Exception {
        if (name.equals(JAR_HANDLER)) return jarHandler(code);
        String moj = TARGETS.get(name);
        Map<String, Map<String, String>> guards = moj == null ? null : GUARDS.remove(moj);
        if (guards == null) return null;
        if (PRINT) {
            java.nio.file.Path dump = java.nio.file.Paths.get("memo-dump", moj + ".class");
            java.nio.file.Files.createDirectories(dump.getParent());
            java.nio.file.Files.write(dump, code);
        }
        if (game == null) prepare(loader);
        if (loader != game) {
            guards.keySet().forEach(f -> reject(f, moj + " が別の所にもある"));
            return null;
        }
        List<String> use = new ArrayList<>();
        ClassNode c = parse(code);
        for (var e : guards.entrySet()) {
            String diff = differs(c, moj, e.getKey(), e.getValue());
            if (diff == null) use.add(e.getKey());
            else reject(e.getKey(), simple(moj) + "." + diff + " が既知の内容と違う");
        }
        byte[] out = patch(moj, code, use);
        for (String f : use) if (missing.merge(f, -1, Integer::sum) == 0) passed.add(f);
        enable();
        return out;
    }

    /** 組み立て用 */
    public static void use(Names n) { names = n; }
    public static String print(String moj, byte[] code, String method) {
        self = moj;
        return fingerprint(parse(code), method);
    }

    private static ClassNode parse(byte[] code) {
        ClassNode c = new ClassNode();
        new ClassReader(code).accept(c, 0);
        return c;
    }

    /** use の省略を組み込む。うまくいかない省略は use から外し、元のクラスからやり直す */
    public static byte[] patch(String moj, byte[] code, List<String> use) {
        again:
        while (!use.isEmpty()) {
            ClassNode c = parse(code);
            self = moj;
            boolean changed = false;
            for (String f : FEATURES.keySet()) if (use.contains(f)) {
                try {
                    changed |= patch(c, f);
                } catch (RuntimeException e) {
                    reject(f, simple(moj) + " " + e);
                    use.remove(f);
                    continue again;
                }
            }
            if (!changed) return null;
            ClassWriter w = new ClassWriter(ClassWriter.COMPUTE_MAXS);
            c.accept(w);
            return w.toByteArray();
        }
        return null;
    }

    private static void prepare(ClassLoader loader) throws Exception {
        for (String line : runtime) {
            String[] n = line.split(" ");
            Class<?> k = define(loader, n[0], rename(read("/k/" + n[1]), names));
            if (n[0].endsWith("/On")) on = k;
        }
        if (!link(loader, "net/minecraft/world/level", on)) throw new IllegalStateException("module");
        game = loader;
    }

    /** 実際の名前から、公開名 */
    private static String publicName(String real) {
        for (String c : Arrays.asList("net/minecraft/world/level/chunk/status/ChunkStatus", "net/minecraft/world/level/chunk/ChunkStatus")) if (names.cls(c).equals(real)) return c;
        throw new NoSuchElementException(real);
    }

    private static String simple(String c) { return c.substring(c.lastIndexOf('/') + 1); }

    private static void reject(String feature, String why) {
        if (broken.add(feature)) say(feature + " は使わない（" + why + "）");
    }

    private static void enable() throws Exception {
        for (var f : FEATURES.entrySet()) {
            if (!passed.contains(f.getKey()) || broken.contains(f.getKey()) || !enabled.containsAll(f.getValue())) continue;
            passed.remove(f.getKey());
            var field = on.getDeclaredField(f.getKey().replace("blockentity", "blockEntity"));
            field.setAccessible(true);
            field.setBoolean(null, true);
            enabled.add(f.getKey());
            if (!f.getKey().equals("ver")) say(f.getKey() + " を使う");
        }
    }

    private static void say(String s) {
        System.out.println("[App] memo: " + s);
    }

    /** 公開名で書かれた足すクラスを、このサーバーの名前に置き換える */
    public static byte[] rename(byte[] code, Names n) {
        if (n.plain() && !n.recording()) return code;
        ClassNode c = parse(code);
        for (MethodNode m : c.methods) for (AbstractInsnNode i : m.instructions) {
            if (i instanceof InvokeDynamicInsnNode v && v.bsmArgs.length > 0 && v.bsmArgs[0] instanceof Type t && t.getSort() == Type.METHOD)
                v.name = n.method(Type.getReturnType(v.desc).getInternalName(), v.name, t.getDescriptor());
            // 「クラス#メソッド」と書いた文字列は、実際の「名前+型」にする
            if (i instanceof LdcInsnNode v && v.cst instanceof String s && s.startsWith("net/minecraft/") && s.indexOf('#') > 0) {
                String[] f = s.split("#"), r = n.find(f[0], f[1]);
                v.cst = r[0] + (r[1] == null ? "" : r[1]);
            }
        }
        ClassWriter w = new ClassWriter(0);
        c.accept(new ClassRemapper(w, new Remapper() {
            @Override public String map(String k) { return n.cls(k); }
            @Override public String mapFieldName(String o, String f, String d) { return n.field(o, f); }
            @Override public String mapMethodName(String o, String m, String d) { return m.startsWith("<") || o.startsWith("[") ? m : n.method(o, m, d); }
            @Override public String mapInvokeDynamicMethodName(String m, String d) { return m; }
        }));
        return w.toByteArray();
    }

    // ---- 指紋 ----

    private static String differs(ClassNode c, String moj, String feature, Map<String, String> want) {
        self = moj;
        String bad = null;
        for (var e : want.entrySet()) {
            String has = fingerprint(c, e.getKey());
            if (PRINT) say("guard " + feature + " " + moj + " " + e.getKey() + " " + has);
            boolean ok = e.getValue().equals("-") ? !has.equals("none") : Arrays.asList(e.getValue().split(",")).contains(has);
            if (!ok && bad == null) bad = e.getKey();
        }
        return PRINT ? null : bad;
    }

    static String fingerprint(ClassNode c, String method) {
        if (method.equals("writers")) return writers(c) == null ? "none" : "ok";
        List<String> all = new ArrayList<>();
        if (method.equals("*")) for (MethodNode m : c.methods) all.add(text(m));
        else for (String n : method.split("\\|")) if (all.isEmpty()) {
            // 「@名前」は、それを呼んでいるメソッド（名前の決まらないラムダ）
            if (n.startsWith("@")) for (MethodNode m : c.methods) { if (calls(m, n.substring(1))) all.add(text(m)); }
            else {
                String[] f = names.find(self, n);
                for (MethodNode m : c.methods) if (f[0].equals(m.name) && (f[1] == null ? (m.access & Opcodes.ACC_BRIDGE) == 0 : f[1].equals(m.desc))) all.add(text(m));
            }
        }
        if (all.isEmpty()) return "none";
        Collections.sort(all);
        long h = 0xcbf29ce484222325L;
        for (String s : all) for (int i = 0; i < s.length(); i++) h = (h ^ s.charAt(i)) * 0x100000001b3L;
        return Long.toHexString(h);
    }

    private static boolean calls(MethodNode m, String n) {
        String name = names.find(self, n)[0];
        for (AbstractInsnNode i : m.instructions) if (i instanceof MethodInsnNode v && v.name.equals(name)) return true;
        return false;
    }

    /** 行番号やフレームを除いた、命令の並び */
    private static String text(MethodNode m) {
        StringBuilder b = new StringBuilder(m.name).append(m.desc);
        Map<LabelNode, Integer> labels = new HashMap<>();
        for (AbstractInsnNode i : m.instructions) if (i instanceof LabelNode l) {
            AbstractInsnNode n = i;
            while (n != null && n.getOpcode() < 0) n = n.getNext();
            labels.put(l, n == null ? -1 : at(m, n));
        }
        for (AbstractInsnNode i : m.instructions) {
            if (i.getOpcode() < 0) continue;
            b.append('\n').append(i.getOpcode());
            if (i instanceof VarInsnNode v) b.append(' ').append(v.var);
            else if (i instanceof IntInsnNode v) b.append(' ').append(v.operand);
            else if (i instanceof IincInsnNode v) b.append(' ').append(v.var).append(' ').append(v.incr);
            else if (i instanceof TypeInsnNode v) b.append(' ').append(v.desc);
            else if (i instanceof LdcInsnNode v) b.append(' ').append(v.cst);
            else if (i instanceof FieldInsnNode v) b.append(' ').append(v.owner).append('.').append(v.name).append(v.desc);
            else if (i instanceof MethodInsnNode v) b.append(' ').append(v.owner).append('.').append(v.name).append(v.desc);
            else if (i instanceof InvokeDynamicInsnNode v) b.append(' ').append(v.name).append(v.desc).append(v.bsm).append(Arrays.toString(v.bsmArgs));
            else if (i instanceof JumpInsnNode v) b.append(' ').append(labels.get(v.label));
            else if (i instanceof MultiANewArrayInsnNode v) b.append(' ').append(v.desc).append(v.dims);
            else if (i instanceof TableSwitchInsnNode v) { b.append(v.min).append(labels.get(v.dflt)); v.labels.forEach(l -> b.append(' ').append(labels.get(l))); }
            else if (i instanceof LookupSwitchInsnNode v) { b.append(v.keys).append(labels.get(v.dflt)); v.labels.forEach(l -> b.append(' ').append(labels.get(l))); }
        }
        for (TryCatchBlockNode t : m.tryCatchBlocks) b.append("\ntry ").append(labels.get(t.start)).append(' ').append(labels.get(t.end)).append(' ').append(labels.get(t.handler)).append(t.type);
        // Mixin が付ける通し番号は、一緒に入れた Mod によって変わる
        return b.toString().replaceAll("\\$[a-z]{3}\\d{3}\\$", "\\$");
    }

    private static final String COLLECTOR = "net/minecraft/world/entity/InsideBlockEffectApplier$StepBasedCollector",
        INSIDE = "checkInsideBlocks~List,StepBasedCollector";
    private static final String BIT = "net/minecraft/util/BitStorage", CONTAINER = "net/minecraft/world/level/chunk/PalettedContainer";

    /** 区画の中身を書き換えるメソッド（Mod が足したものも含む）。中身を外に渡すメソッドが足されていれば、追い切れないので null */
    private static List<MethodNode> writers(ClassNode c) {
        String bits = names.cls(BIT), data = names.desc("L" + CONTAINER + "$Data;");
        List<MethodNode> all = new ArrayList<>();
        for (MethodNode m : c.methods) {
            boolean leaks = m.desc.endsWith(")" + data) || m.desc.endsWith(")L" + bits + ";");
            if (leaks && !is(m, CONTAINER, "createOrReuseData")) return null;
            if ((m.access & Opcodes.ACC_STATIC) != 0 || m.name.equals("<init>")) continue;
            if (is(m, CONTAINER, "read~FriendlyByteBuf") || is(m, CONTAINER, "read~ListTag,long[]")) {
                all.add(m);
                continue;
            }
            for (AbstractInsnNode i : m.instructions) {
                // 1.17 までは、Data にまとまっておらず、storage をじかに持つ
                if (i instanceof FieldInsnNode f && f.getOpcode() == Opcodes.PUTFIELD && (f.desc.equals(data) || f.desc.equals("L" + bits + ";")) || is(i, BIT, "set") || is(i, BIT, "getAndSet")) {
                    all.add(m);
                    break;
                }
            }
        }
        for (String n : Arrays.asList("getAndSet(ILjava/lang/Object;)Ljava/lang/Object;", "set(ILjava/lang/Object;)V", "read~FriendlyByteBuf|read~ListTag,long[]"))
            if (all.stream().noneMatch(m -> Arrays.stream(n.split("\\|")).anyMatch(k -> is(m, CONTAINER, k)))) return null;
        return all;
    }

    private static boolean is(MethodNode m, String owner, String name) {
        String[] f = names.find(owner, name);
        return f[0].equals(m.name) && (f[1] == null || f[1].equals(m.desc));
    }

    /** owner.name の呼び出しか */
    private static boolean is(AbstractInsnNode i, String owner, String name) {
        if (!(i instanceof MethodInsnNode v) || !v.owner.equals(names.cls(owner))) return false;
        String[] f = names.find(owner, name);
        return f[0].equals(v.name) && (f[1] == null || f[1].equals(v.desc));
    }

    private static int at(MethodNode m, AbstractInsnNode to) {
        int n = 0;
        for (AbstractInsnNode i = m.instructions.getFirst(); i != to; i = i.getNext()) if (i.getOpcode() >= 0) n++;
        return n;
    }

    // ---- 書き換え ----

    private static final String LIVING = "net/minecraft/world/entity/LivingEntity", ENTITY = "net/minecraft/world/entity/Entity", LEVEL = "net/minecraft/world/level/Level",
        AABB = "net/minecraft/world/phys/AABB", VEC = "net/minecraft/world/phys/Vec3", CHUNK = "net/minecraft/world/level/chunk/LevelChunk",
        POS = "net/minecraft/core/BlockPos", STATE = "net/minecraft/world/level/block/state/BlockState";
    private static final String CHUNK_AT = "getChunk~int,int,ChunkStatus,boolean", FLUID_FORGE = "updateFluidHeightAndDoFluidPushing(Ljava/util/function/Predicate;)V|updateFluidHeightAndDoFluidPushing()V|updateFluidHeightAndDoFluidPushing(Z)V", FLUID = "updateFluidHeightAndDoFluidPushing|checkAndHandleWater";

    private static boolean patch(ClassNode c, String feature) {
        switch (feature + " " + simple(self)) {
            case "ver PalettedContainer" -> {
                count(c);
                for (MethodNode m : writers(c)) m.instructions.insert(bump(c));
            }
            case "ver LevelChunkSection" -> slot(c);
            case "ver LevelChunk" -> {
                method(c, "setLoaded").instructions.insert(call("chunkLoaded", "()V"));
                // 1.17 までは、空の区画がなく（null）、最初の1つを置いたときに作る
                MethodNode m = method(c, "setBlockState");
                for (AbstractInsnNode i : m.instructions.toArray()) if (i.getOpcode() == Opcodes.AASTORE) m.instructions.insert(i, call("chunkLoaded", "()V"));
            }
            case "ver MinecraftServer" -> method(c, "runServer|run").instructions.insert(call("serverThread", "()V"));
            case "fluid Entity" -> {
                slot(c);
                open(c);
                if (find(c, "updateFluidInteraction") != null) break; // 26.1 から。EntityFluidInteraction の方に足す
                MethodNode m = find(c, FLUID_FORGE);
                String map = "Lit/unimi/dsi/fastutil/objects/Object2DoubleMap;";
                if (m == null) {
                    MethodNode w = wrap(c, method(c, FLUID), "tiny$fluid");
                    w.instructions.add(new InsnNode(Opcodes.DUP));
                    w.instructions.add(vars(Opcodes.ALOAD, 0));
                    w.instructions.add(call("dryCheck", "(ZL" + ENTITY + ";)V"));
                    w.instructions.add(new InsnNode(Opcodes.IRETURN));
                    InsnList i = vars(Opcodes.ALOAD, 0, Opcodes.ALOAD, 1);
                    i.add(call("dry", "(L" + ENTITY + ";Ljava/lang/Object;)Z"));
                    w.instructions.insert(ifTrue(i, new InsnNode(Opcodes.ICONST_0), new InsnNode(Opcodes.IRETURN)));
                    break;
                }
                // Forge が足したフィールドなので、名前は変わらない
                Supplier<InsnList> heights = () -> {
                    InsnList r = vars(Opcodes.ALOAD, 0, Opcodes.ALOAD, 0);
                    r.add(new FieldInsnNode(Opcodes.GETFIELD, c.name, "forgeFluidTypeHeight", map));
                    return r;
                };
                m = wrap(c, m, "tiny$fluid");
                m.instructions.add(heights.get());
                m.instructions.add(call("dryCheck", "(L" + ENTITY + ";" + map + ")V"));
                m.instructions.add(new InsnNode(Opcodes.RETURN));
                InsnList i = heights.get();
                i.add(call("dry", "(L" + ENTITY + ";" + map + ")Z"));
                m.instructions.insert(orReturn(i));
            }
            case "fluid EntityFluidInteraction" -> {
                int n = 0; // NeoForge は update が2つあり、片方がもう片方を呼ぶだけ
                for (MethodNode m : c.methods) if (m.name.equals("update")) for (AbstractInsnNode i : m.instructions.toArray()) if (is(i, self, "hasFluidAndLoaded")) {
                    method(c, "hasFluidAndLoaded").access = Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC;
                    c.access |= Opcodes.ACC_PUBLIC;
                    m.instructions.insertBefore(i, new VarInsnNode(Opcodes.ALOAD, 1));
                    m.instructions.set(i, call("fluidNear", "(L" + LEVEL + ";IIIIIIL" + ENTITY + ";)Z"));
                    n++;
                }
                if (n != 1) throw new NoSuchElementException("hasFluidAndLoaded " + n);
            }
            case "collide Entity" -> {
                slot(c);
                if (find(c, "collideBoundingBoxHeuristically") != null) { // 1.17 まで
                    open(c);
                    MethodNode m = method(c, "collide");
                    before(m, Opcodes.ARETURN, () -> {
                        InsnList r = new InsnList();
                        r.add(new InsnNode(Opcodes.DUP));
                        r.add(call("moved", "(L" + VEC + ";)V"));
                        return r;
                    });
                    InsnList i = vars(Opcodes.ALOAD, 0, Opcodes.ALOAD, 1);
                    i.add(call("collide", "(L" + ENTITY + ";L" + VEC + ";)L" + VEC + ";"));
                    m.instructions.insert(orElse(i, VEC));
                    break;
                }
                MethodNode m = method(c, "collideBoundingBox~Entity,Vec3,AABB,Level,List");
                LabelNode go = new LabelNode();
                InsnList i = new InsnList();
                for (int a = 0; a < 5; a++) i.add(new VarInsnNode(Opcodes.ALOAD, a));
                i.add(call("move", m.desc));
                i.add(new InsnNode(Opcodes.DUP));
                i.add(new JumpInsnNode(Opcodes.IFNULL, go));
                i.add(new InsnNode(Opcodes.ARETURN));
                i.add(go);
                i.add(new FrameNode(Opcodes.F_SAME1, 0, null, 1, new Object[]{names.cls(VEC)}));
                i.add(new InsnNode(Opcodes.POP));
                before(m, Opcodes.ARETURN, () -> {
                    InsnList r = new InsnList();
                    r.add(new InsnNode(Opcodes.DUP));
                    r.add(call("moved", "(L" + VEC + ";)V"));
                    return r;
                });
                m.instructions.insert(i);
            }
            case "entities Entity" -> {
                if (find(c, "collideBoundingBoxHeuristically") != null) return false; // 1.17 までは、collide の中で見る
                redirect(method(c, "collide"), LEVEL, "getEntityCollisions", "noneSolid", false);
            }
            case "entities EntitySection", "entities ClassInstanceMultiMap" -> {
                count(c);
                String arg = "(L" + COUNT + ";Ljava/lang/Object;";
                InsnList i = new InsnList();
                i.add(new VarInsnNode(Opcodes.ALOAD, 0));
                i.add(new VarInsnNode(Opcodes.ALOAD, 1));
                i.add(call("added", arg + ")V"));
                method(c, "add").instructions.insert(i);
                i = wrap(c, method(c, "remove"), "tiny$removeSolid").instructions;
                i.add(new InsnNode(Opcodes.DUP));
                i.add(vars(Opcodes.ALOAD, 0, Opcodes.ALOAD, 1));
                i.add(call("removed", "(ZL" + COUNT + ";Ljava/lang/Object;)V"));
                i.add(new InsnNode(Opcodes.IRETURN));
            }
            case "entities Level" -> {
                if (find(c, "getEntities()Lnet/minecraft/world/level/entity/LevelEntityGetter;") == null) return false; // 1.16 までは、チャンクが持つ
                MethodNode m = accessor(c, "tinymemo/Accessors$Entities", "tiny$entities", "()Ljava/lang/Object;");
                m.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
                m.instructions.add(invoke(Opcodes.INVOKEVIRTUAL, self, "getEntities", "()Lnet/minecraft/world/level/entity/LevelEntityGetter;"));
                m.instructions.add(new InsnNode(Opcodes.ARETURN));
                // 分かれた体（エンダードラゴンや、Mod の大きな敵）は、Forge と NeoForge では別に管理される。1つでもいれば元の検索に任せる
                MethodInsnNode parts = null;
                for (MethodNode x : c.methods) for (AbstractInsnNode i : x.instructions.toArray())
                    if (i instanceof MethodInsnNode v && (v.name.equals("getPartEntities") || v.name.equals("dragonParts")) && v.desc.equals("()Ljava/util/Collection;") && v.owner.equals(c.name)) parts = v;
                m = accessor(c, "tinymemo/Accessors$Entities", "tiny$whole", "()Z");
                if (parts == null) m.instructions.add(new InsnNode(Opcodes.ICONST_1));
                else {
                    m.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
                    m.instructions.add(new MethodInsnNode(parts.getOpcode(), parts.owner, parts.name, parts.desc, parts.itf));
                    m.instructions.add(new MethodInsnNode(Opcodes.INVOKEINTERFACE, "java/util/Collection", "isEmpty", "()Z", true));
                }
                m.instructions.add(new InsnNode(Opcodes.IRETURN));
            }
            case "entities LevelEntityGetterAdapter" -> {
                MethodNode m = accessor(c, "tinymemo/Accessors$Sections", "tiny$sections", "()Ljava/lang/Object;");
                m.instructions.add(own(c, "sectionStorage", "Lnet/minecraft/world/level/entity/EntitySectionStorage;"));
                m.instructions.add(new InsnNode(Opcodes.ARETURN));
            }
            case "blockentity LevelChunk$BoundTickingBlockEntity" -> {
                slot(c);
                redirect(method(c, "tick"), CHUNK, "getBlockState", "tickerState", true);
                redirect(method(c, "tick"), "net/minecraft/world/level/block/entity/BlockEntityType", "isValid", "tickerValid", true);
            }
            case "poi SectionStorage" -> {
                slot(c);
                for (String n : Arrays.asList("getOrCreate", "unpackChunk~ChunkPos,PackedChunk|readColumn~ChunkPos,RegistryOps,CompoundTag|readColumn~ChunkPos,DynamicOps,Object"))
                    redirect(method(c, n), "it/unimi/dsi/fastutil/longs/Long2ObjectMap", "put", "poiPut", true);
                // NeoForge は、使い終わったチャンクの分を捨てる
                for (MethodNode x : c.methods) for (AbstractInsnNode i : x.instructions.toArray())
                    if (i instanceof MethodInsnNode v && (v.owner + "." + v.name + v.desc).equals("it/unimi/dsi/fastutil/longs/Long2ObjectMap.remove(J)Ljava/lang/Object;") && (x.access & Opcodes.ACC_STATIC) == 0) {
                        x.instructions.insertBefore(v, new VarInsnNode(Opcodes.ALOAD, 0));
                        x.instructions.set(v, call("poiRemove", "(Lit/unimi/dsi/fastutil/longs/Long2ObjectMap;JLjava/lang/Object;)Ljava/lang/Object;"));
                    }
                MethodNode m = accessor(c, "tinymemo/Accessors$Poi", "tiny$load", "(J)Ljava/util/Optional;");
                m.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
                m.instructions.add(new VarInsnNode(Opcodes.LLOAD, 1));
                m.instructions.add(invoke(Opcodes.INVOKEVIRTUAL, self, "getOrLoad", "(J)Ljava/util/Optional;"));
                m.instructions.add(new InsnNode(Opcodes.ARETURN));
                m = accessor(c, "tinymemo/Accessors$Poi", "tiny$height", "()Ljava/lang/Object;");
                m.instructions.add(own(c, "levelHeightAccessor", "Lnet/minecraft/world/level/LevelHeightAccessor;"));
                m.instructions.add(new InsnNode(Opcodes.ARETURN));
            }
            case "poi PoiManager" -> {
                MethodNode m = method(c, "getInChunk");
                LabelNode go = new LabelNode();
                InsnList i = new InsnList();
                for (int a = 0; a < 4; a++) i.add(new VarInsnNode(Opcodes.ALOAD, a));
                i.add(call("poiInChunk", "(L" + c.name + ";" + m.desc.substring(1)));
                i.add(new InsnNode(Opcodes.DUP));
                i.add(new JumpInsnNode(Opcodes.IFNULL, go));
                i.add(new InsnNode(Opcodes.ARETURN));
                i.add(go);
                i.add(new FrameNode(Opcodes.F_SAME1, 0, null, 1, new Object[]{"java/util/stream/Stream"}));
                i.add(new InsnNode(Opcodes.POP));
                m.instructions.insert(i);
            }
            case "spawn LocalMobCapCalculator", "spawn MobSpawnSettings" -> open(c);
            case "spawn ChunkMap" -> slot(c);
            case "spawn ChunkHolder" -> method(c, "updateFutures").instructions.insert(call("holdersChanged", "()V"));
            case "spawn NaturalSpawner" -> {
                MethodNode m = method(c, "createState");
                redirect(m, "net/minecraft/world/level/NaturalSpawner$ChunkGetter", "query", "spawnChunk", false);
                InsnList start = vars(Opcodes.ALOAD, 3);
                start.add(call("spawnReset", "(Lnet/minecraft/world/level/LocalMobCapCalculator;)V"));
                m.instructions.insert(start);
                if (find(c, "getRoughBiome") == null) break; // 26.3 からは、湧く種類がバイオームだけで決まらない
                // 足元のバイオームを調べるラムダ（名前は決まっていない）。どの種類のエンティティかも渡す
                String entity = names.cls(ENTITY);
                for (MethodNode each : c.methods) {
                    int at = (each.access & Opcodes.ACC_STATIC) != 0 ? 0 : 1, who = -1;
                    for (Type t : Type.getArgumentTypes(each.desc)) {
                        if (t.getSort() == Type.OBJECT && t.getInternalName().equals(entity)) who = at;
                        at += t.getSize();
                    }
                    if (who >= 0) for (AbstractInsnNode i : each.instructions.toArray()) if (is(i, self, "getRoughBiome")) {
                        each.instructions.insertBefore(i, new VarInsnNode(Opcodes.ALOAD, who));
                        each.instructions.set(i, call("spawnBiome", ((MethodInsnNode) i).desc.replace(")", "L" + ENTITY + ";)")));
                    }
                }
                open(c, "getRoughBiome");
            }
            case "sync SynchedEntityData" -> {
                // 項目の表はコンストラクタ内の define でしか増えないので、読むたびの鍵は要らない。一度引いたものは配列から返す
                open(c);
                slot(c);
                String item = names.cls(self + "$DataItem");
                MethodNode m = method(c, "getItem");
                m.tryCatchBlocks.clear();
                if (m.localVariables != null) m.localVariables.clear();
                InsnList i = m.instructions;
                i.clear();
                LabelNode slow = new LabelNode();
                i.add(own(c, "tiny$n", "Ljava/lang/Object;"));
                i.add(new TypeInsnNode(Opcodes.CHECKCAST, "[Ljava/lang/Object;"));
                i.add(new VarInsnNode(Opcodes.ASTORE, 2));
                i.add(new VarInsnNode(Opcodes.ALOAD, 2));
                i.add(new JumpInsnNode(Opcodes.IFNULL, slow));
                i.add(id());
                i.add(new VarInsnNode(Opcodes.ALOAD, 2));
                i.add(new InsnNode(Opcodes.ARRAYLENGTH));
                i.add(new JumpInsnNode(Opcodes.IF_ICMPGE, slow));
                i.add(new VarInsnNode(Opcodes.ALOAD, 2));
                i.add(id());
                i.add(new InsnNode(Opcodes.AALOAD));
                i.add(new JumpInsnNode(Opcodes.IFNULL, slow));
                i.add(new VarInsnNode(Opcodes.ALOAD, 2));
                i.add(id());
                i.add(new InsnNode(Opcodes.AALOAD));
                i.add(new TypeInsnNode(Opcodes.CHECKCAST, item));
                i.add(new InsnNode(Opcodes.ARETURN));
                i.add(slow);
                i.add(new FrameNode(Opcodes.F_APPEND, 1, new Object[]{"[Ljava/lang/Object;"}, 0, null));
                i.add(new VarInsnNode(Opcodes.ALOAD, 2));
                i.add(new VarInsnNode(Opcodes.ALOAD, 0));
                i.add(new VarInsnNode(Opcodes.ALOAD, 1));
                i.add(call("item", "([Ljava/lang/Object;L" + c.name + ";Lnet/minecraft/network/syncher/EntityDataAccessor;)Ljava/lang/Object;"));
                i.add(new TypeInsnNode(Opcodes.CHECKCAST, item));
                i.add(new InsnNode(Opcodes.ARETURN));
            }
            case "tick LevelChunk" -> slot(c);
            case "tick LevelChunkSection" -> {
                slot(c);
                InsnList i = wrap(c, method(c, "setBlockState~int,int,int,BlockState,boolean"), "tiny$put").instructions;
                i.add(new InsnNode(Opcodes.DUP));
                i.add(vars(Opcodes.ALOAD, 0, Opcodes.ILOAD, 1, Opcodes.ILOAD, 2, Opcodes.ILOAD, 3, Opcodes.ALOAD, 4));
                i.add(call("blockSet", "(L" + STATE + ";L" + c.name + ";IIIL" + STATE + ";)V"));
                i.add(new InsnNode(Opcodes.ARETURN));
            }
            case "tick ServerLevel" -> {
                int n = 0;
                MethodNode m = method(c, "tickChunk");
                for (AbstractInsnNode i : m.instructions.toArray()) if (is(i, CHUNK, "getSections")) {
                    MethodInsnNode v = (MethodInsnNode) i;
                    m.instructions.insertBefore(v, vars(Opcodes.ALOAD, 0, Opcodes.ILOAD, 2));
                    m.instructions.set(v, call("randomTicks", "(L" + CHUNK + ";L" + c.name + ";I)[Lnet/minecraft/world/level/chunk/LevelChunkSection;"));
                    n++;
                }
                if (n != 1) throw new NoSuchElementException("getSections " + n);
            }
            case "chunks ServerChunkCache" -> {
                open(c);
                slot(c);
                method(c, "clearCache").instructions.insert(on0("chunksCleared", "Ljava/lang/Object;"));
                InsnList has = vars(Opcodes.ALOAD, 0, Opcodes.ILOAD, 1, Opcodes.ILOAD, 2);
                has.add(call("loaded", "(L" + c.name + ";II)Z"));
                method(c, "hasChunk").instructions.insert(ifTrue(has, new InsnNode(Opcodes.ICONST_1), new InsnNode(Opcodes.IRETURN)));
                String at = names.find(self, CHUNK_AT)[1];
                String status = publicName(Type.getArgumentTypes(at)[2].getInternalName());
                for (String n : Arrays.asList(CHUNK_AT, "getChunkNow")) {
                    MethodNode m = wrap(c, method(c, n), n.equals(CHUNK_AT) ? "tiny$getChunk" : "tiny$getChunkNow");
                    Supplier<InsnList> args = () -> {
                        InsnList r = vars(Opcodes.ALOAD, 0, Opcodes.ILOAD, 1, Opcodes.ILOAD, 2);
                        r.add(n.equals(CHUNK_AT) ? new VarInsnNode(Opcodes.ALOAD, 3) : new FieldInsnNode(Opcodes.GETSTATIC, names.cls(status), names.field(status, "FULL"), names.desc("L" + status + ";")));
                        return r;
                    };
                    m.instructions.add(new InsnNode(Opcodes.DUP));
                    m.instructions.add(args.get());
                    m.instructions.add(call("chunkFound", "(Lnet/minecraft/world/level/chunk/ChunkAccess;L" + c.name + ";IIL" + status + ";)V"));
                    m.instructions.add(new InsnNode(Opcodes.ARETURN));
                    InsnList i = args.get();
                    i.add(call("chunk", "(L" + c.name + ";IIL" + status + ";)L" + CHUNK + ";"));
                    m.instructions.insert(orElse(i, CHUNK));
                }
            }
            case "brain Brain" -> {
                open(c);
                slot(c);
                // 26.1 からは、記憶の1つ1つが MemorySlot を持つ
                boolean slots = c.methods.stream().anyMatch(m -> is(m, self, "registerMemory"));
                for (MethodNode m : c.methods) for (AbstractInsnNode i : m.instructions.toArray()) {
                    // 自分を返すメソッド（copyWithoutBehaviors）は、新しく作った方に書いている
                    if (!(i instanceof MethodInsnNode v) || (m.access & Opcodes.ACC_STATIC) != 0 || m.desc.endsWith(")L" + c.name + ";")) continue;
                    boolean init = m.name.equals("<init>");
                    String call = v.owner + "." + v.name;
                    if (call.equals("java/util/Map.put") && !init && !slots) {
                        // 変わるのが memories のときだけ数える（ほかの表は型で見分けられないので、多めに数える。害はない）
                        m.instructions.insertBefore(v, new VarInsnNode(Opcodes.ALOAD, 0));
                        m.instructions.set(v, call("remember", "(Ljava/util/Map;Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;"));
                    } else if (Arrays.asList("java/util/Set.clear", "java/util/Set.addAll", "java/util/Map.clear", "java/util/Map.computeIfAbsent").contains(call) && !init) {
                        m.instructions.insertBefore(v, on0("brainChanged", "Ljava/lang/Object;"));
                    }
                }
                String args = "(L" + c.name + ";Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/LivingEntity;)Z";
                for (String[] e : new String[][] {{"startEachNonRunningBehavior", "startBehaviors"}, {"tickEachRunningBehavior", "tickBehaviors"}}) {
                    InsnList i = vars(Opcodes.ALOAD, 0, Opcodes.ALOAD, 1, Opcodes.ALOAD, 2);
                    i.add(call(e[1], args));
                    MethodNode m = method(c, e[0]);
                    m.instructions.insert(orReturn(i));
                }
            }
            case "brain MemorySlot" -> {
                slot(c);
                InsnList i = vars(Opcodes.ALOAD, 0, Opcodes.ALOAD, 1);
                i.add(call("slotSet", "(Ljava/lang/Object;Ljava/lang/Object;)V"));
                method(c, "set~Object,long").instructions.insert(i);
                i = vars(Opcodes.ALOAD, 0);
                i.add(new InsnNode(Opcodes.ACONST_NULL));
                i.add(call("slotSet", "(Ljava/lang/Object;Ljava/lang/Object;)V"));
                method(c, "clear").instructions.insert(i);
            }
            case "brain Behavior" -> open(c, "hasRequiredMemories");
            case "goals GoalSelector" -> {
                open(c);
                MethodNode m = method(c, "tick");
                InsnList i = vars(Opcodes.ALOAD, 0);
                i.add(call("goals", "(L" + c.name + ";)Z"));
                m.instructions.insert(orReturn(i));
                i = vars(Opcodes.ALOAD, 0, Opcodes.ILOAD, 1);
                i.add(call("goalsRun", "(L" + c.name + ";Z)Z"));
                MethodNode run = find(c, "tickRunningGoals"); // 1.17 までは、毎tick 全部を見る
                if (run != null) run.instructions.insert(orReturn(i));
                FieldNode off = null;
                for (FieldNode f : c.fields) if (f.name.equals(names.field(self, "disabledFlags")) || f.desc.endsWith("/OptimizedSmallEnumSet;")) off = f;
                flags(c, new FieldInsnNode(Opcodes.GETFIELD, c.name, off.name, off.desc), off.desc);
                for (MethodNode k : c.methods) if (k.name.equals("<init>")) for (AbstractInsnNode x : k.instructions.toArray())
                    if (x instanceof FieldInsnNode f && f.getOpcode() == Opcodes.PUTFIELD && f.name.equals(names.field(self, "availableGoals")))
                        k.instructions.insertBefore(x, call("goalSet", "(Ljava/util/Set;)Ljava/util/Set;"));
            }
            case "goals WrappedGoal" -> {
                slot(c);
                MethodNode of = null;
                for (MethodNode m : c.methods) if (is(m, self, "getFlags") || m.desc.startsWith("()") && m.desc.endsWith("/OptimizedSmallEnumSet;")) of = m;
                flags(c, new MethodInsnNode(Opcodes.INVOKEVIRTUAL, c.name, of.name, of.desc, false), of.desc.substring(2));
                // goal.start() / stop() より前に印を変える
                for (String n : Arrays.asList("start", "stop")) {
                    MethodNode m = method(c, n);
                    for (AbstractInsnNode i : m.instructions.toArray())
                        if (i.getOpcode() == Opcodes.PUTFIELD) m.instructions.insert(i, on0("goalRan", "L" + c.name + ";"));
                }
            }
            case "goals Goal" -> {
                method(c, "setFlags");
                // Paper には、1つだけ足す addFlag もある
                for (MethodNode m : c.methods) if (is(m, self, "setFlags") || m.name.startsWith("addFlag")) before(m, Opcodes.RETURN, () -> {
                    InsnList r = new InsnList();
                    r.add(call("flagsChanged", "()V"));
                    return r;
                });
            }
            case "equip NonNullList" -> {
                count(c);
                for (MethodNode m : c.methods) if (Arrays.asList("set", "add", "remove", "clear").contains(m.name) && (m.access & Opcodes.ACC_BRIDGE) == 0) m.instructions.insert(bump(c));
            }
            case "equip Entity" -> slot(c);
            case "equip Mob" -> open(c);
            case "equip LivingEntity" -> {
                open(c);
                MethodNode m = wrap(c, method(c, "collectEquipmentChanges"), "tiny$equipment");
                m.instructions.add(new InsnNode(Opcodes.DUP));
                m.instructions.add(vars(Opcodes.ALOAD, 0));
                m.instructions.add(call("equipmentChanges", "(Ljava/lang/Object;L" + LIVING + ";)V"));
                m.instructions.add(new InsnNode(Opcodes.ARETURN));
                InsnList i = vars(Opcodes.ALOAD, 0);
                i.add(call("equipmentSame", "(L" + c.name + ";)Z"));
                m.instructions.insert(ifTrue(i, new InsnNode(Opcodes.ACONST_NULL), new InsnNode(Opcodes.ARETURN)));
            }
            case "equip EnchantmentHelper" -> {
                InsnList i = vars(Opcodes.ALOAD, 0, Opcodes.ALOAD, 1);
                i.add(call("noEnchantment", "(Ljava/lang/Object;Lnet/minecraft/world/entity/LivingEntity;)Z"));
                method(c, "getEnchantmentLevel~Enchantment,LivingEntity|getEnchantmentLevel~Holder,LivingEntity").instructions.insert(ifTrue(i, new InsnNode(Opcodes.ICONST_0), new InsnNode(Opcodes.IRETURN)));
                MethodNode all = find(c, "runIterationOnEquipment");
                if (all != null) {
                    i = vars(Opcodes.ALOAD, 0);
                    i.add(call("nothingOn", "(Lnet/minecraft/world/entity/LivingEntity;)Z"));
                    all.instructions.insert(orReturn(i));
                }
            }
            case "equip EntityEquipment" -> {
                open(c);
                count(c);
                for (String n : Arrays.asList("set", "setAll", "clear", "dropAll")) method(c, n).instructions.insert(bump(c));
            }
            case "wall Entity" -> {
                open(c);
                slot(c);
                MethodNode m = method(c, "isInWall");
                before(m, Opcodes.IRETURN, () -> {
                    InsnList r = new InsnList();
                    r.add(new InsnNode(Opcodes.DUP));
                    r.add(call("wall", "(Z)V"));
                    return r;
                });
                InsnList i = vars(Opcodes.ALOAD, 0);
                i.add(call("notInWall", "(L" + c.name + ";)Z"));
                m.instructions.insert(ifTrue(i, new InsnNode(Opcodes.ICONST_0), new InsnNode(Opcodes.IRETURN)));
            }
            case "inside Entity" -> {
                open(c, "makeBoundingBox~Vec3");
                slot(c);
                InsnList i = vars(Opcodes.ALOAD, 0, Opcodes.ALOAD, 1);
                i.add(call("nothingInside", "(L" + c.name + ";Ljava/util/List;)Z"));
                method(c, INSIDE).instructions.insert(orReturn(i));
                redirect(method(c, "applyEffectsFromBlocks~List|applyEffectsFromBlocks~List,boolean"), COLLECTOR, "applyAndClear", "insideApply", false);
            }
            case "inside Entity$Movement" -> open(c);
            case "inside InsideBlockEffectApplier$StepBasedCollector" -> {
                int n = 0; // Paper では引数が1つ多い
                for (MethodNode m : c.methods) if (m.name.equals(names.find(self, "advanceStep")[0]) && m.desc.startsWith("(I")) {
                    m.instructions.insert(call("insideFound", "()V"));
                    n++;
                }
                if (n != 1) throw new NoSuchElementException("advanceStep");
            }
            case "walls BlockBehaviour$BlockStateBase", "collide BlockBehaviour$BlockStateBase", "collide BlockState" -> {

                slot(c);
                MethodNode m = method(c, "initCache");
                if (m.instructions.getFirst() instanceof VarInsnNode && m.instructions.getFirst().getNext().getOpcode() == Opcodes.ACONST_NULL) break; // 両方の省略で使う
                InsnList i = vars(Opcodes.ALOAD, 0);
                i.add(new InsnNode(Opcodes.ACONST_NULL));
                i.add(new FieldInsnNode(Opcodes.PUTFIELD, c.name, "tiny$n", "Ljava/lang/Object;"));
                m.instructions.insert(i);
            }
            case "walls VoxelShape", "collide VoxelShape" -> open(c);
            case "walls CollisionGetter", "walls LevelReader" -> {
                MethodNode free = find(c, "noCollision~Entity,AABB,Predicate|noCollision~Entity,AABB,Set");
                if (free != null) { // 1.17 まで
                    before(free, Opcodes.IRETURN, () -> {
                        InsnList r = new InsnList();
                        r.add(new InsnNode(Opcodes.DUP));
                        r.add(call("freeCheck", "(Z)V"));
                        return r;
                    });
                    InsnList i = vars(Opcodes.ALOAD, 0, Opcodes.ALOAD, 1, Opcodes.ALOAD, 2);
                    i.add(call("freeKnown", "(Ljava/lang/Object;L" + ENTITY + ";L" + AABB + ";)Z"));
                    free.instructions.insert(ifTrue(i, call("freeAnswer", "()Z"), new InsnNode(Opcodes.IRETURN)));
                    break;
                }
                redirect(method(c, "noBlockCollision~Entity,AABB,boolean|noCollision~Entity,AABB,boolean|noCollision~Entity,AABB"), self, "getBlockCollisions", "blocks", false);
                MethodNode m = find(c, "findSupportingBlock");
                if (m == null) break; // 1.19 にはない
                before(m, Opcodes.ARETURN, () -> {
                    InsnList r = new InsnList();
                    r.add(new InsnNode(Opcodes.DUP));
                    r.add(call("supported", "(Ljava/util/Optional;)V"));
                    return r;
                });
                InsnList i = vars(Opcodes.ALOAD, 0, Opcodes.ALOAD, 1, Opcodes.ALOAD, 2);
                i.add(call("support", "(L" + c.name + ";" + m.desc.substring(1)));
                m.instructions.insert(orElse(i, "java/util/Optional"));
            }
            case "boxes Entity" -> {
                open(c);
                slot(c);
                for (MethodNode m : c.methods) if (!m.name.equals("<init>")) for (AbstractInsnNode i : m.instructions.toArray())
                    if (i instanceof FieldInsnNode f && f.getOpcode() == Opcodes.PUTFIELD && f.name.equals(names.field(self, "bb")) && f.owner.equals(c.name) && (m.access & Opcodes.ACC_STATIC) == 0)
                        m.instructions.insert(i, on0("boxed", "L" + c.name + ";"));
            }
            case "boxes EntitySection" -> {
                slot(c);
                String arg = "L" + c.name + ";Ljava/lang/Object;)V";
                InsnList i = vars(Opcodes.ALOAD, 0, Opcodes.ALOAD, 1);
                i.add(call("boxAdded", "(" + arg));
                method(c, "add").instructions.insert(i);
                i = wrap(c, method(c, "remove"), "tiny$removeBox").instructions;
                i.add(new InsnNode(Opcodes.DUP));
                i.add(vars(Opcodes.ALOAD, 0, Opcodes.ALOAD, 1));
                i.add(call("boxRemoved", "(Z" + arg));
                i.add(new InsnNode(Opcodes.IRETURN));
                MethodNode m = method(c, "getEntities~AABB,AbortableIterationConsumer|getEntities~AABB,Consumer");
                boolean plain = m.desc.endsWith("V");
                i = vars(Opcodes.ALOAD, 0, Opcodes.ALOAD, 1, Opcodes.ALOAD, 2);
                i.add(call("near", "(L" + c.name + ";" + m.desc.substring(1).replace(")V", ")Z")));
                m.instructions.insert(plain ? orReturn(i) : orElse(i, Type.getReturnType(m.desc).getInternalName()));
            }
            case "items HopperBlockEntity" -> {
                MethodNode m = method(c, "getItemsAtAndAbove");
                before(m, Opcodes.ARETURN, () -> {
                    InsnList r = new InsnList();
                    r.add(new InsnNode(Opcodes.DUP));
                    r.add(call("items", "(Ljava/util/List;)V"));
                    return r;
                });
                InsnList i = vars(Opcodes.ALOAD, 0, Opcodes.ALOAD, 1);
                i.add(call("noItems", "(L" + LEVEL + ";Lnet/minecraft/world/level/block/entity/Hopper;)Z"));
                m.instructions.insert(ifTrue(i, new TypeInsnNode(Opcodes.NEW, "java/util/ArrayList"), new InsnNode(Opcodes.DUP), new InsnNode(Opcodes.ICONST_0),
                    new MethodInsnNode(Opcodes.INVOKESPECIAL, "java/util/ArrayList", "<init>", "(I)V", false), new InsnNode(Opcodes.ARETURN)));
            }
            case "attr AttributeMap" -> {
                slot(c);
                redirect(method(c, "getInstance~Attribute|getInstance"), "java/util/Map", "computeIfAbsent", "attributeOr", true);
                for (String n : Arrays.asList("getValue~Attribute|getValue", "getBaseValue~Attribute|getBaseValue")) redirect(method(c, n), "java/util/Map", "get", "attributeGet", true);
                MethodNode put = find(c, "registerAttribute"); // Paper だけ。入れ替えるので、控えを捨てる
                if (put != null) {
                    InsnList i = vars(Opcodes.ALOAD, 0);
                    i.add(new InsnNode(Opcodes.ACONST_NULL));
                    i.add(new MethodInsnNode(Opcodes.INVOKEINTERFACE, SLOT, "tiny$set", "(Ljava/lang/Object;)V", true));
                    put.instructions.insert(i);
                }
            }
            default -> { return false; }
        }
        return true;
    }

    /** 元の処理を別の名前にして、外から包む。戻り値は、元を呼び終えた所までの新しいメソッド。
     * return の所では this や引数がもう使えないことがあるので、そこで必要ならこちらを使う */
    private static MethodNode wrap(ClassNode c, MethodNode m, String to) {
        MethodNode w = new MethodNode(m.access, m.name, m.desc, null, m.exceptions.toArray(new String[0]));
        m.name = to;
        m.access = Opcodes.ACC_PRIVATE;
        w.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        int at = 1;
        for (Type t : Type.getArgumentTypes(m.desc)) {
            w.instructions.add(new VarInsnNode(t.getOpcode(Opcodes.ILOAD), at));
            at += t.getSize();
        }
        w.instructions.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, c.name, m.name, m.desc, false));
        c.methods.add(w);
        return w;
    }

    private static MethodNode method(ClassNode c, String n) {
        MethodNode m = find(c, n);
        if (m == null) throw new NoSuchElementException(n);
        return m;
    }

    private static MethodNode find(ClassNode c, String n) {
        for (String k : n.split("\\|")) for (MethodNode m : c.methods) if ((m.access & Opcodes.ACC_BRIDGE) == 0 && is(m, self, k)) return m;
        return null;
    }

    private static MethodInsnNode call(String name, String desc) {
        return new MethodInsnNode(Opcodes.INVOKESTATIC, M, name, names.desc(desc), false);
    }

    private static MethodInsnNode invoke(int op, String owner, String name, String desc) {
        return new MethodInsnNode(op, names.cls(owner), names.method(owner, name, desc), names.desc(desc), false);
    }

    /** this の番号を1つ進める */
    private static InsnList bump(ClassNode c) {
        InsnList i = vars(Opcodes.ALOAD, 0);
        i.add(new InsnNode(Opcodes.DUP));
        i.add(new FieldInsnNode(Opcodes.GETFIELD, c.name, "tiny$n", "I"));
        i.add(new InsnNode(Opcodes.ICONST_1));
        i.add(new InsnNode(Opcodes.IADD));
        i.add(new FieldInsnNode(Opcodes.PUTFIELD, c.name, "tiny$n", "I"));
        return i;
    }

    /** 命令と変数の番号の組を並べる */
    private static InsnList vars(int... all) {
        InsnList l = new InsnList();
        for (int i = 0; i < all.length; i += 2) l.add(new VarInsnNode(all[i], all[i + 1]));
        return l;
    }

    /** this だけを渡す呼び出し */
    private static InsnList on0(String name, String type) {
        InsnList l = vars(Opcodes.ALOAD, 0);
        l.add(call(name, "(" + type + ")V"));
        return l;
    }

    /** 同期データの番号 */
    private static InsnList id() {
        InsnList l = vars(Opcodes.ALOAD, 1);
        l.add(invoke(Opcodes.INVOKEVIRTUAL, "net/minecraft/network/syncher/EntityDataAccessor", "getId", "()I"));
        return l;
    }

    /** メソッドの先頭に置く。when が true なら then を行う（最後は return であること） */
    private static InsnList ifTrue(InsnList when, AbstractInsnNode... then) {
        LabelNode go = new LabelNode();
        when.add(new JumpInsnNode(Opcodes.IFEQ, go));
        for (AbstractInsnNode i : then) when.add(i);
        when.add(go);
        when.add(new FrameNode(Opcodes.F_SAME, 0, null, 0, null));
        return when;
    }

    private static InsnList orReturn(InsnList when) { return ifTrue(when, new InsnNode(Opcodes.RETURN)); }

    /** メソッドの先頭に置く。get が null でなければ、それを返す */
    private static InsnList orElse(InsnList get, String type) {
        LabelNode go = new LabelNode();
        get.add(new InsnNode(Opcodes.DUP));
        get.add(new JumpInsnNode(Opcodes.IFNULL, go));
        get.add(new InsnNode(Opcodes.ARETURN));
        get.add(go);
        get.add(new FrameNode(Opcodes.F_SAME1, 0, null, 1, new Object[]{names.cls(type)}));
        get.add(new InsnNode(Opcodes.POP));
        return get;
    }

    /** Memo から直接読めるように、フィールドと、名前を挙げたメソッドを公開する */
    private static void open(ClassNode c, String... methods) {
        int hidden = Opcodes.ACC_PRIVATE | Opcodes.ACC_PROTECTED;
        c.access |= Opcodes.ACC_PUBLIC;
        for (FieldNode f : c.fields) {
            f.access = f.access & ~hidden | Opcodes.ACC_PUBLIC;
            if ((f.access & Opcodes.ACC_STATIC) == 0) f.access &= ~Opcodes.ACC_FINAL;
        }
        for (String n : methods) {
            MethodNode m = method(c, n);
            m.access = m.access & ~hidden | Opcodes.ACC_PUBLIC;
        }
    }

    /** this と、this の各フィールド（名前と型の組）を積む */
    private static InsnList self(ClassNode c, String... fields) {
        InsnList l = new InsnList();
        l.add(new VarInsnNode(Opcodes.ALOAD, 0));
        for (int i = 0; i < fields.length; i += 2) l.add(own(c, fields[i], fields[i + 1]));
        return l;
    }

    private static InsnList own(ClassNode c, String field, String desc) {
        InsnList l = new InsnList();
        l.add(new VarInsnNode(Opcodes.ALOAD, 0));
        l.add(new FieldInsnNode(Opcodes.GETFIELD, c.name, names.field(self, field), names.desc(desc)));
        return l;
    }

    /** opcode の命令（return）の直前すべてに差し込む */
    private static void before(MethodNode m, int opcode, Supplier<InsnList> what) {
        for (AbstractInsnNode i : m.instructions.toArray()) if (i.getOpcode() == opcode) m.instructions.insertBefore(i, what.get());
    }

    private static MethodNode accessor(ClassNode c, String itf, String name, String desc) {
        if (!c.interfaces.contains(itf)) c.interfaces.add(itf);
        MethodNode m = new MethodNode(Opcodes.ACC_PUBLIC, name, desc, null, null);
        c.methods.add(m);
        return m;
    }

    /** EnumSet か、Paper の OptimizedSmallEnumSet を、ビットの並びにして返す */
    private static void flags(ClassNode c, AbstractInsnNode get, String type) {
        MethodNode m = accessor(c, "tinymemo/Accessors$Flags", "tiny$flags", "()I");
        m.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        m.instructions.add(get);
        if (type.equals("Ljava/util/EnumSet;")) m.instructions.add(call("flags", "(Ljava/lang/Object;)I"));
        else {
            m.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, type.substring(1, type.length() - 1), "getBackingSet", "()J", false));
            m.instructions.add(new InsnNode(Opcodes.L2I));
        }
        m.instructions.add(new InsnNode(Opcodes.IRETURN));
    }

    private static void field(ClassNode c, String itf, String desc, int load, int ret) {
        if (c.interfaces.contains(itf)) return;
        c.fields.add(new FieldNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_TRANSIENT, "tiny$n", desc, null, null));
        MethodNode g = accessor(c, itf, "tiny$get", "()" + desc);
        g.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        g.instructions.add(new FieldInsnNode(Opcodes.GETFIELD, c.name, "tiny$n", desc));
        g.instructions.add(new InsnNode(ret));
        MethodNode s = accessor(c, itf, "tiny$set", "(" + desc + ")V");
        s.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        s.instructions.add(new VarInsnNode(load, 1));
        s.instructions.add(new FieldInsnNode(Opcodes.PUTFIELD, c.name, "tiny$n", desc));
        s.instructions.add(new InsnNode(Opcodes.RETURN));
    }

    private static void count(ClassNode c) { field(c, COUNT, "I", Opcodes.ILOAD, Opcodes.IRETURN); }
    private static void slot(ClassNode c) { field(c, SLOT, "Ljava/lang/Object;", Opcodes.ALOAD, Opcodes.ARETURN); }

    /** owner.name の呼び出しを、同じ引数（self なら最後に this も）を取る Memo の静的メソッドに替える */
    private static void redirect(MethodNode m, String owner, String name, String to, boolean self) {
        int n = 0;
        for (AbstractInsnNode i : m.instructions.toArray()) if (is(i, owner, name)) {
            MethodInsnNode v = (MethodInsnNode) i;
            String desc = "(L" + v.owner + ";" + v.desc.substring(1);
            if (self) {
                desc = desc.replace(")", "Ljava/lang/Object;)");
                m.instructions.insertBefore(v, new VarInsnNode(Opcodes.ALOAD, 0));
            }
            m.instructions.set(v, call(to, desc));
            n++;
        }
        if (n == 0) throw new NoSuchElementException(m.name + " → " + name);
    }
}
