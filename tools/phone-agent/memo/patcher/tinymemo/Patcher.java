package tinymemo;

import java.io.IOException;
import java.io.InputStream;
import java.util.*;
import java.util.function.Supplier;
import org.objectweb.asm.*;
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
        FEATURES.put("ver", List.of());
        FEATURES.put("fluid", List.of("ver"));
        FEATURES.put("collide", List.of("ver"));
        FEATURES.put("blockentity", List.of("ver"));
        FEATURES.put("entities", List.of("ver"));
        FEATURES.put("poi", List.of("ver"));
        FEATURES.put("spawn", List.of("ver"));
        FEATURES.put("sync", List.of());
        FEATURES.put("tick", List.of("ver"));
        FEATURES.put("chunks", List.of("ver"));
        FEATURES.put("brain", List.of("ver"));
        FEATURES.put("goals", List.of("ver"));
        FEATURES.put("equip", List.of("ver"));
        FEATURES.put("wall", List.of("ver"));
        FEATURES.put("walls", List.of("ver", "collide"));
        FEATURES.put("attr", List.of());
        FEATURES.put("boxes", List.of("ver", "collide"));
        FEATURES.put("items", List.of("boxes", "entities"));
    }

    /** クラス → 省略 → メソッド（"*" はクラス全体） → 指紋 */
    private static final Map<String, Map<String, Map<String, String>>> GUARDS = new HashMap<>();
    private static final Map<String, Integer> missing = new HashMap<>();
    private static final Set<String> broken = new HashSet<>(), passed = new HashSet<>(), enabled = new HashSet<>();
    private static final boolean PRINT = Boolean.getBoolean("tiny.memo.print");
    private static Class<?> on;
    private static ClassLoader game;

    private static native Class<?> define(ClassLoader loader, String name, byte[] code);
    /** loader の Minecraft モジュールから、後から足したクラスを見えるようにする */
    private static native boolean link(ClassLoader loader, String pkg, Module to);

    /** 書き換え対象のクラス名（改行区切り） */
    public static String targets() throws IOException {
        for (String line : new String(read("/guards.txt")).split("\n")) {
            if (line.isBlank() || line.startsWith("#")) continue;
            String[] f = line.trim().split(" ");
            GUARDS.computeIfAbsent(f[1], k -> new LinkedHashMap<>()).computeIfAbsent(f[0], k -> new LinkedHashMap<>())
                .put(f[2], f.length > 3 ? f[3] : "");
        }
        GUARDS.values().forEach(g -> g.keySet().forEach(f -> missing.merge(f, 1, Integer::sum)));
        return String.join("\n", GUARDS.keySet());
    }

    private static byte[] read(String path) throws IOException {
        try (InputStream in = Patcher.class.getResourceAsStream(path)) {
            return in.readAllBytes();
        }
    }

    /** 書き換えたクラスを返す。書き換えないなら null */
    public static synchronized byte[] transform(ClassLoader loader, String name, byte[] code) throws Exception {
        Map<String, Map<String, String>> guards = GUARDS.remove(name);
        if (guards == null) return null;
        ClassNode c = new ClassNode();
        new ClassReader(code).accept(c, 0);
        if (game == null) prepare(loader);
        if (loader != game) {
            guards.keySet().forEach(f -> reject(f, name));
            return null;
        }
        boolean changed = false;
        for (var e : guards.entrySet()) {
            String feature = e.getKey(), diff = differs(c, feature, e.getValue());
            if (diff != null) {
                reject(feature, name + "." + diff);
                continue;
            }
            changed |= patch(c, feature);
            if (missing.merge(feature, -1, Integer::sum) == 0) passed.add(feature);
        }
        byte[] out = null;
        if (changed) {
            ClassWriter w = new ClassWriter(ClassWriter.COMPUTE_MAXS);
            c.accept(w);
            out = w.toByteArray();
        }
        enable();
        return out;
    }

    private static void prepare(ClassLoader loader) throws Exception {
        for (String n : new String(read("/runtime.txt")).split("\n")) {
            Class<?> k = define(loader, n, read("/runtime/" + n + ".class"));
            if (n.endsWith("/On")) on = k;
        }
        if (!link(loader, "net/minecraft/world/level", on.getModule())) throw new IllegalStateException("module");
        game = loader;
    }

    private static void reject(String feature, String why) {
        if (broken.add(feature)) say(feature + " は使わない（" + why + " が既知の内容と違う）");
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

    // ---- 指紋 ----

    private static String differs(ClassNode c, String feature, Map<String, String> want) {
        String bad = null;
        for (var e : want.entrySet()) {
            String has = fingerprint(c, e.getKey());
            if (PRINT) say("guard " + feature + " " + c.name + " " + e.getKey() + " " + has);
            boolean ok = e.getValue().equals("-") ? !has.equals("none") : List.of(e.getValue().split(",")).contains(has);
            if (!ok && bad == null) bad = e.getKey() + " " + has;
        }
        return PRINT ? null : bad;
    }

    private static String fingerprint(ClassNode c, String method) {
        if (method.equals("writers")) return writers(c) == null ? "none" : "ok";
        List<String> all = new ArrayList<>();
        for (MethodNode m : c.methods) if (method.equals("*") || method.equals(m.name) || method.equals(m.name + m.desc)) all.add(text(m));
        if (all.isEmpty()) return "none";
        Collections.sort(all);
        long h = 0xcbf29ce484222325L;
        for (String s : all) for (int i = 0; i < s.length(); i++) h = (h ^ s.charAt(i)) * 0x100000001b3L;
        return Long.toHexString(h);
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

    private static final String BITS = "net/minecraft/util/BitStorage", DATA = "Lnet/minecraft/world/level/chunk/PalettedContainer$Data;";

    /** 区画の中身を書き換えるメソッド（Mod が足したものも含む）。中身を外に渡すメソッドが足されていれば、追い切れないので null */
    private static List<MethodNode> writers(ClassNode c) {
        List<MethodNode> all = new ArrayList<>();
        for (MethodNode m : c.methods) {
            boolean leaks = m.desc.endsWith(")" + DATA) || m.desc.endsWith(")L" + BITS + ";");
            if (leaks && !m.name.equals("m_188051_")) return null;
            if ((m.access & Opcodes.ACC_STATIC) != 0 || m.name.equals("<init>")) continue;
            for (AbstractInsnNode i : m.instructions) {
                if (i instanceof FieldInsnNode f && f.getOpcode() == Opcodes.PUTFIELD && f.desc.equals(DATA)
                    || i instanceof MethodInsnNode v && v.owner.equals(BITS) && (v.name.equals("m_13516_") || v.name.equals("m_13524_"))) {
                    all.add(m);
                    break;
                }
            }
        }
        return all.stream().map(m -> m.name).toList().containsAll(List.of("m_63096_", "m_63132_", "m_63118_")) ? all : null;
    }

    private static int at(MethodNode m, AbstractInsnNode to) {
        int n = 0;
        for (AbstractInsnNode i = m.instructions.getFirst(); i != to; i = i.getNext()) if (i.getOpcode() >= 0) n++;
        return n;
    }

    // ---- 書き換え ----

    private static final String ENTITY = "net/minecraft/world/entity/Entity", LEVEL = "net/minecraft/world/level/Level",
        AABB = "net/minecraft/world/phys/AABB", VEC = "net/minecraft/world/phys/Vec3", CHUNK = "net/minecraft/world/level/chunk/LevelChunk",
        POS = "net/minecraft/core/BlockPos", STATE = "net/minecraft/world/level/block/state/BlockState";
    private static final String FLUID = "updateFluidHeightAndDoFluidPushing(Ljava/util/function/Predicate;)V";

    private static boolean patch(ClassNode c, String feature) {
        String simple = c.name.substring(c.name.lastIndexOf('/') + 1);
        switch (feature + " " + simple) {
            case "ver PalettedContainer" -> {
                count(c);
                for (MethodNode m : writers(c)) m.instructions.insert(bump(c));
            }
            case "ver LevelChunkSection" -> slot(c);
            case "ver LevelChunk" -> method(c, "m_62913_").instructions.insert(call("chunkLoaded", "()V"));
            case "ver MinecraftServer" -> method(c, "m_130011_").instructions.insert(call("serverThread", "()V"));
            case "fluid Entity" -> {
                slot(c);
                MethodNode m = method(c, FLUID);
                LabelNode go = new LabelNode();
                String map = "Lit/unimi/dsi/fastutil/objects/Object2DoubleMap;";
                InsnList i = self(c, "f_19853_", "L" + LEVEL + ";", "f_19828_", "L" + AABB + ";", "forgeFluidTypeHeight", map);
                i.add(call("dry", "(L" + ENTITY + ";L" + LEVEL + ";L" + AABB + ";" + map + ")Z"));
                i.add(new JumpInsnNode(Opcodes.IFEQ, go));
                i.add(new InsnNode(Opcodes.RETURN));
                i.add(go);
                i.add(new FrameNode(Opcodes.F_SAME, 0, null, 0, null));
                before(m, Opcodes.RETURN, () -> {
                    InsnList r = self(c, "forgeFluidTypeHeight", map);
                    r.add(call("dryCheck", "(L" + ENTITY + ";" + map + ")V"));
                    return r;
                });
                m.instructions.insert(i);
            }
            case "collide Entity" -> {
                slot(c);
                MethodNode m = method(c, "m_198894_");
                LabelNode go = new LabelNode();
                InsnList i = new InsnList();
                for (int a = 0; a < 5; a++) i.add(new VarInsnNode(Opcodes.ALOAD, a));
                i.add(call("move", m.desc));
                i.add(new InsnNode(Opcodes.DUP));
                i.add(new JumpInsnNode(Opcodes.IFNULL, go));
                i.add(new InsnNode(Opcodes.ARETURN));
                i.add(go);
                i.add(new FrameNode(Opcodes.F_SAME1, 0, null, 1, new Object[]{VEC}));
                i.add(new InsnNode(Opcodes.POP));
                before(m, Opcodes.ARETURN, () -> {
                    InsnList r = new InsnList();
                    r.add(new InsnNode(Opcodes.DUP));
                    r.add(call("moved", "(L" + VEC + ";)V"));
                    return r;
                });
                m.instructions.insert(i);
            }
            case "entities Entity" -> redirect(method(c, "m_20272_"), LEVEL, "m_183134_", "noneSolid", false);
            case "entities EntitySection" -> {
                count(c);
                String arg = "(L" + COUNT + ";Ljava/lang/Object;";
                InsnList i = new InsnList();
                i.add(new VarInsnNode(Opcodes.ALOAD, 0));
                i.add(new VarInsnNode(Opcodes.ALOAD, 1));
                i.add(call("added", arg + ")V"));
                method(c, "m_188346_").instructions.insert(i);
                before(method(c, "m_188355_"), Opcodes.IRETURN, () -> {
                    InsnList r = new InsnList();
                    r.add(new InsnNode(Opcodes.DUP));
                    r.add(new VarInsnNode(Opcodes.ALOAD, 0));
                    r.add(new VarInsnNode(Opcodes.ALOAD, 1));
                    r.add(call("removed", "(ZL" + COUNT + ";Ljava/lang/Object;)V"));
                    return r;
                });
            }
            case "entities Level" -> {
                MethodNode m = accessor(c, "tinymemo/Accessors$Entities", "tiny$entities", "()Ljava/lang/Object;");
                m.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
                m.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, c.name, "m_142646_", "()Lnet/minecraft/world/level/entity/LevelEntityGetter;", false));
                m.instructions.add(new InsnNode(Opcodes.ARETURN));
            }
            case "entities LevelEntityGetterAdapter" -> {
                MethodNode m = accessor(c, "tinymemo/Accessors$Sections", "tiny$sections", "()Ljava/lang/Object;");
                m.instructions.add(own(c, "f_156941_", "Lnet/minecraft/world/level/entity/EntitySectionStorage;"));
                m.instructions.add(new InsnNode(Opcodes.ARETURN));
            }
            case "blockentity LevelChunk$BoundTickingBlockEntity" -> {
                slot(c);
                redirect(method(c, "m_142224_"), CHUNK, "m_8055_", "tickerState", true);
                redirect(method(c, "m_142224_"), "net/minecraft/world/level/block/entity/BlockEntityType", "m_155262_", "tickerValid", true);
            }
            case "poi SectionStorage" -> {
                slot(c);
                for (String n : List.of("m_63827_", "m_63801_"))
                    redirect(method(c, n), "it/unimi/dsi/fastutil/longs/Long2ObjectMap", "put", "poiPut", true);
                MethodNode m = accessor(c, "tinymemo/Accessors$Poi", "tiny$load", "(J)Ljava/util/Optional;");
                m.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
                m.instructions.add(new VarInsnNode(Opcodes.LLOAD, 1));
                m.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, c.name, "m_63823_", "(J)Ljava/util/Optional;", false));
                m.instructions.add(new InsnNode(Opcodes.ARETURN));
                m = accessor(c, "tinymemo/Accessors$Poi", "tiny$height", "()Ljava/lang/Object;");
                m.instructions.add(own(c, "f_156618_", "Lnet/minecraft/world/level/LevelHeightAccessor;"));
                m.instructions.add(new InsnNode(Opcodes.ARETURN));
            }
            case "poi PoiManager" -> {
                MethodNode m = method(c, "m_27117_");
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
            case "spawn LocalMobCapCalculator" -> open(c);
            case "spawn ChunkMap" -> slot(c);
            case "spawn ChunkHolder" -> method(c, "m_143003_").instructions.insert(call("holdersChanged", "()V"));
            case "spawn NaturalSpawner" -> {
                MethodNode m = method(c, "m_186524_");
                redirect(m, "net/minecraft/world/level/NaturalSpawner$ChunkGetter", "m_47103_", "spawnChunk", false);
                InsnList start = vars(Opcodes.ALOAD, 3);
                start.add(call("spawnReset", "(Lnet/minecraft/world/level/LocalMobCapCalculator;)V"));
                m.instructions.insert(start);
                MethodNode each = method(c, "m_274265_");
                for (AbstractInsnNode i : each.instructions.toArray()) if (i instanceof MethodInsnNode v && v.name.equals("m_47095_")) {
                    each.instructions.insertBefore(v, new VarInsnNode(Opcodes.ALOAD, 1));
                    each.instructions.set(v, call("spawnBiome", v.desc.replace(")", "L" + ENTITY + ";)")));
                }
                open(c, "m_47095_");
            }
            case "sync SynchedEntityData" -> {
                // 項目の表はコンストラクタ内の define でしか増えないので、読むたびの鍵は要らない。一度引いたものは配列から返す
                open(c);
                slot(c);
                String item = c.name + "$DataItem";
                MethodNode m = method(c, "m_135379_");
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
                // return の所では this や引数がもう使えないことがあるので、元の処理を別の名前にして外から包む
                MethodNode m = method(c, "m_62991_"), w = new MethodNode(m.access, m.name, m.desc, null, null);
                m.name = "tiny$" + m.name;
                m.access = Opcodes.ACC_PRIVATE;
                InsnList i = w.instructions;
                i.add(vars(Opcodes.ALOAD, 0, Opcodes.ILOAD, 1, Opcodes.ILOAD, 2, Opcodes.ILOAD, 3, Opcodes.ALOAD, 4, Opcodes.ILOAD, 5));
                i.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, c.name, m.name, m.desc, false));
                i.add(new InsnNode(Opcodes.DUP));
                i.add(vars(Opcodes.ALOAD, 0, Opcodes.ILOAD, 1, Opcodes.ILOAD, 2, Opcodes.ILOAD, 3, Opcodes.ALOAD, 4));
                i.add(call("blockSet", "(L" + STATE + ";L" + c.name + ";IIIL" + STATE + ";)V"));
                i.add(new InsnNode(Opcodes.ARETURN));
                c.methods.add(w);
            }
            case "tick ServerLevel" -> {
                int n = 0;
                MethodNode m = method(c, "m_8714_");
                for (AbstractInsnNode i : m.instructions.toArray()) if (i instanceof MethodInsnNode v && v.name.equals("m_7103_")) {
                    m.instructions.insertBefore(v, vars(Opcodes.ALOAD, 0, Opcodes.ILOAD, 2));
                    m.instructions.set(v, call("randomTicks", "(L" + CHUNK + ";L" + c.name + ";I)[Lnet/minecraft/world/level/chunk/LevelChunkSection;"));
                    n++;
                }
                if (n != 1) throw new NoSuchElementException("getSections " + n);
            }
            case "chunks ServerChunkCache" -> {
                open(c);
                slot(c);
                method(c, "m_8488_").instructions.insert(on0("chunksCleared", "Ljava/lang/Object;"));
                InsnList has = vars(Opcodes.ALOAD, 0, Opcodes.ILOAD, 1, Opcodes.ILOAD, 2);
                has.add(call("loaded", "(L" + c.name + ";II)Z"));
                method(c, "m_5563_").instructions.insert(ifTrue(has, new InsnNode(Opcodes.ICONST_1), new InsnNode(Opcodes.IRETURN)));
                String status = "net/minecraft/world/level/chunk/ChunkStatus";
                for (String n : List.of("m_7587_", "m_7131_")) {
                    MethodNode m = method(c, n);
                    Supplier<InsnList> args = () -> {
                        InsnList r = vars(Opcodes.ALOAD, 0, Opcodes.ILOAD, 1, Opcodes.ILOAD, 2);
                        r.add(n.equals("m_7587_") ? new VarInsnNode(Opcodes.ALOAD, 3) : new FieldInsnNode(Opcodes.GETSTATIC, status, "f_62326_", "L" + status + ";"));
                        return r;
                    };
                    before(m, Opcodes.ARETURN, () -> {
                        InsnList r = new InsnList();
                        r.add(new InsnNode(Opcodes.DUP));
                        r.add(args.get());
                        r.add(call("chunkFound", "(Lnet/minecraft/world/level/chunk/ChunkAccess;L" + c.name + ";IIL" + status + ";)V"));
                        return r;
                    });
                    InsnList i = args.get();
                    i.add(call("chunk", "(L" + c.name + ";IIL" + status + ";)L" + CHUNK + ";"));
                    m.instructions.insert(orElse(i, CHUNK));
                }
            }
            case "brain Brain" -> {
                open(c);
                slot(c);
                for (MethodNode m : c.methods) for (AbstractInsnNode i : m.instructions.toArray()) {
                    if (!(i instanceof MethodInsnNode v) || (m.access & Opcodes.ACC_STATIC) != 0) continue;
                    boolean init = m.name.equals("<init>");
                    String call = v.owner + "." + v.name;
                    if (call.equals("java/util/Map.put") && !init) {
                        // 変わるのが memories のときだけ数える（ほかの表は型で見分けられないので、多めに数える。害はない）
                        m.instructions.insertBefore(v, new VarInsnNode(Opcodes.ALOAD, 0));
                        m.instructions.set(v, call("remember", "(Ljava/util/Map;Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;"));
                    } else if (List.of("java/util/Set.clear", "java/util/Set.addAll", "java/util/Map.clear", "java/util/Map.computeIfAbsent").contains(call) && !init) {
                        m.instructions.insertBefore(v, on0("brainChanged", "Ljava/lang/Object;"));
                    }
                }
                String args = "(L" + c.name + ";Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/LivingEntity;)Z";
                for (var e : Map.of("m_21957_", "startBehaviors", "m_21963_", "tickBehaviors").entrySet()) {
                    InsnList i = vars(Opcodes.ALOAD, 0, Opcodes.ALOAD, 1, Opcodes.ALOAD, 2);
                    i.add(call(e.getValue(), args));
                    MethodNode m = method(c, e.getKey());
                    m.instructions.insert(orReturn(i));
                }
            }
            case "brain Behavior" -> open(c, "m_22543_");
            case "goals GoalSelector" -> {
                open(c);
                MethodNode m = method(c, "m_25373_");
                InsnList i = vars(Opcodes.ALOAD, 0);
                i.add(call("goals", "(L" + c.name + ";)Z"));
                m.instructions.insert(orReturn(i));
                i = vars(Opcodes.ALOAD, 0, Opcodes.ILOAD, 1);
                i.add(call("goalsRun", "(L" + c.name + ";Z)Z"));
                method(c, "m_186081_").instructions.insert(orReturn(i));
                before(method(c, "<init>"), Opcodes.RETURN, () -> {
                    InsnList r = vars(Opcodes.ALOAD, 0);
                    r.add(own(c, "f_25345_", "Ljava/util/Set;"));
                    r.add(call("goalSet", "(Ljava/util/Set;)Ljava/util/Set;"));
                    r.add(new FieldInsnNode(Opcodes.PUTFIELD, c.name, "f_25345_", "Ljava/util/Set;"));
                    return r;
                });
            }
            case "goals WrappedGoal" -> {
                slot(c);
                // goal.start() / stop() より前に印を変える
                for (String n : List.of("m_8056_", "m_8041_")) {
                    MethodNode m = method(c, n);
                    for (AbstractInsnNode i : m.instructions.toArray())
                        if (i.getOpcode() == Opcodes.PUTFIELD) m.instructions.insert(i, on0("goalRan", "L" + c.name + ";"));
                }
            }
            case "goals Goal" -> before(method(c, "m_7021_"), Opcodes.RETURN, () -> {
                InsnList r = new InsnList();
                r.add(call("flagsChanged", "()V"));
                return r;
            });
            case "equip NonNullList" -> {
                count(c);
                for (MethodNode m : c.methods) if (List.of("set", "add", "remove", "clear").contains(m.name) && (m.access & Opcodes.ACC_BRIDGE) == 0) m.instructions.insert(bump(c));
            }
            case "equip Entity" -> slot(c);
            case "equip Mob" -> open(c);
            case "equip LivingEntity" -> {
                open(c);
                MethodNode m = method(c, "m_21319_");
                before(m, Opcodes.ARETURN, () -> {
                    InsnList r = new InsnList();
                    r.add(new InsnNode(Opcodes.DUP));
                    r.add(call("equipmentChanges", "(Ljava/lang/Object;)V"));
                    return r;
                });
                InsnList i = vars(Opcodes.ALOAD, 0);
                i.add(call("equipmentSame", "(L" + c.name + ";)Z"));
                m.instructions.insert(ifTrue(i, new InsnNode(Opcodes.ACONST_NULL), new InsnNode(Opcodes.ARETURN)));
            }
            case "equip EnchantmentHelper" -> {
                InsnList i = vars(Opcodes.ALOAD, 0, Opcodes.ALOAD, 1);
                i.add(call("noEnchantment", "(Lnet/minecraft/world/item/enchantment/Enchantment;Lnet/minecraft/world/entity/LivingEntity;)Z"));
                method(c, "m_44836_").instructions.insert(ifTrue(i, new InsnNode(Opcodes.ICONST_0), new InsnNode(Opcodes.IRETURN)));
            }
            case "wall Entity" -> {
                open(c);
                slot(c);
                MethodNode m = method(c, "m_5830_");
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
            case "walls BlockBehaviour$BlockStateBase" -> {
                slot(c);
                InsnList i = vars(Opcodes.ALOAD, 0);
                i.add(new InsnNode(Opcodes.ACONST_NULL));
                i.add(new FieldInsnNode(Opcodes.PUTFIELD, c.name, "tiny$n", "Ljava/lang/Object;"));
                method(c, "m_60611_").instructions.insert(i);
            }
            case "walls VoxelShape" -> open(c);
            case "walls CollisionGetter" -> {
                redirect(method(c, "m_45756_"), c.name, "m_186434_", "blocks", false);
                MethodNode m = method(c, "m_285750_");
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
                    if (i instanceof FieldInsnNode f && f.getOpcode() == Opcodes.PUTFIELD && f.name.equals("f_19828_") && f.owner.equals(c.name) && (m.access & Opcodes.ACC_STATIC) == 0)
                        m.instructions.insert(i, on0("boxed", "L" + c.name + ";"));
            }
            case "boxes EntitySection" -> {
                slot(c);
                String arg = "L" + c.name + ";Ljava/lang/Object;)V";
                InsnList i = vars(Opcodes.ALOAD, 0, Opcodes.ALOAD, 1);
                i.add(call("boxAdded", "(" + arg));
                method(c, "m_188346_").instructions.insert(i);
                before(method(c, "m_188355_"), Opcodes.IRETURN, () -> {
                    InsnList r = new InsnList();
                    r.add(new InsnNode(Opcodes.DUP));
                    r.add(vars(Opcodes.ALOAD, 0, Opcodes.ALOAD, 1));
                    r.add(call("boxRemoved", "(Z" + arg));
                    return r;
                });
                MethodNode m = method(c, "m_260830_");
                i = vars(Opcodes.ALOAD, 0, Opcodes.ALOAD, 1, Opcodes.ALOAD, 2);
                i.add(call("near", "(L" + c.name + ";" + m.desc.substring(1)));
                m.instructions.insert(orElse(i, "net/minecraft/util/AbortableIterationConsumer$Continuation"));
            }
            case "items HopperBlockEntity" -> {
                MethodNode m = method(c, "m_155589_");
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
                redirect(method(c, "m_22146_"), "java/util/Map", "computeIfAbsent", "attributeOr", true);
                for (String n : List.of("m_22181_", "m_22185_")) redirect(method(c, n), "java/util/Map", "get", "attributeGet", true);
            }
            default -> { return false; }
        }
        return true;
    }

    private static MethodNode method(ClassNode c, String n) {
        for (MethodNode m : c.methods) if ((m.access & Opcodes.ACC_BRIDGE) == 0 && (n.equals(m.name) || n.equals(m.name + m.desc))) return m;
        throw new NoSuchElementException(c.name + "." + n);
    }

    private static MethodInsnNode call(String name, String desc) {
        return new MethodInsnNode(Opcodes.INVOKESTATIC, M, name, desc, false);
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
        l.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "net/minecraft/network/syncher/EntityDataAccessor", "m_135015_", "()I", false));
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
        get.add(new FrameNode(Opcodes.F_SAME1, 0, null, 1, new Object[]{type}));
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
        l.add(new FieldInsnNode(Opcodes.GETFIELD, c.name, field, desc));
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
        for (AbstractInsnNode i : m.instructions.toArray()) if (i instanceof MethodInsnNode v && v.owner.equals(owner) && v.name.equals(name)) {
            String desc = "(L" + owner + ";" + v.desc.substring(1);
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
