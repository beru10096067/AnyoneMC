package terrain;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.objectweb.asm.*;

/**
 * NoiseBasedChunkGenerator の doFill の入口と出口、fillFromNoise の出口に、AnyoneTerrain の呼び出しを足す。
 * あわせて、Mod（Mixin）が地形づくりに手を入れていないかを調べ、システムプロパティで AnyoneTerrain に伝える。
 */
public final class Patcher {
    /** この版で使われうる名前。1行が1つの環境で、並びは pack/Pack.java が書く順 */
    private static List<String[]> all = List.of();
    private static String version;
    private static String[] chosen;
    /** 見張るクラス。watch.txt の1行が「部分 クラス名 メソッド…」。部分は shape（形）、chain（地表と洞窟）、beard（構造物のまわり） */
    private static final List<String[]> watched = new ArrayList<>();
    private static final Map<String, Set<String>> touched = new HashMap<>();
    /**
     * 手を入れていても、使ってよいと中身を読んで確かめた Mod。
     * fabric・modernfix: 結果は同じ。yungsapi: 構造物のまわりだけで、Beardifier に印が残る。betterend・the_bumblezone: 自分のディメンションだけ。
     * alexscaves: 値を控えるだけ。valkyrienskies: 船を置く場所のチャンクで、形の計算ごと飛ばすだけ。
     */
    private static final String[] SAFE = {"net.fabricmc.fabric.", "org.embeddedt.modernfix.", "com.yungnickyoung.minecraft.yungsapi.", "org.betterx.betterend.", "com.telepathicgrunt.the_bumblezone.",
        "com.github.alexmodguy.alexscaves.", "org.valkyrienskies."};

    /** 書き換える相手のクラス名を「,」でつなげて返す。知らない版なら null */
    public static String targets(String v) throws IOException {
        InputStream in = Patcher.class.getResourceAsStream("/" + v + "/targets.txt");
        if (in == null) return null;
        List<String[]> l = new ArrayList<>(); Set<String> names = new LinkedHashSet<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            for (String s; (s = r.readLine()) != null; ) { String[] t = s.split(" "); l.add(t); names.add(t[1]); }
        }
        try (BufferedReader r = new BufferedReader(new InputStreamReader(Patcher.class.getResourceAsStream("/" + v + "/watch.txt"), StandardCharsets.UTF_8))) {
            Set<String> w = new LinkedHashSet<>();
            for (String s; (s = r.readLine()) != null; ) { String[] t = s.split(" "); watched.add(t); names.add(t[1]); w.add(t[1].replace('/', '.')); }
            System.setProperty("anyone.terrain.watch", String.join(",", w));
        }
        version = v; all = l;
        return String.join(",", names);
    }

    /** この環境用の差し替えクラス。内側のクラスから順に、最後が本体 */
    public static byte[][] hook() throws IOException {
        String[] inner = {"$Walk$Foreign", "$Walk", ""};
        byte[][] out = new byte[inner.length][];
        for (int i = 0; i < out.length; i++) try (InputStream in = Patcher.class.getResourceAsStream("/" + version + "/" + chosen[0] + "/AnyoneTerrain" + inner[i] + ".bin")) { out[i] = in.readAllBytes(); }
        return out;
    }

    /** 同じクラス名でも、Forge と NeoForge のように中身の名前が違うことがある。目当てのメソッドがちょうど1つずつある環境を選ぶ。無ければ null（書き換えない） */
    public static byte[] patch(String target, byte[] code) {
        inspect(target, code);
        for (String[] t : all) if (t[1].equals(target)) { byte[] b = patch(t, code); if (b != null) { chosen = t; return b; } }
        return null;
    }

    /**
     * Mixin が足したメソッドには MixinMerged という印が付く。見張るメソッドがそれを呼んでいるか、それ自体に印があれば、Mod が手を入れている。
     * Mod の名前の一覧は要らないので、知らない Mod でも見つかる。
     */
    private static synchronized void inspect(String target, byte[] code) {
        for (String[] w : watched) if (w[1].equals(target)) {
            Set<String> mine = new HashSet<>(Arrays.asList(w).subList(2, w.length));
            Map<String, String> merged = new HashMap<>(); Map<String, Set<String>> calls = new HashMap<>();
            new ClassReader(code).accept(new ClassVisitor(Opcodes.ASM9) {
                @Override public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                    String self = name + desc;
                    return new MethodVisitor(Opcodes.ASM9) {
                        @Override public AnnotationVisitor visitAnnotation(String d, boolean visible) {
                            return !d.endsWith("/MixinMerged;") ? null : new AnnotationVisitor(Opcodes.ASM9) { @Override public void visit(String k, Object v) { if (k.equals("mixin")) merged.put(self, v.toString()); } };
                        }
                        private void call(String owner, String n, String d) { if (owner.equals(target)) calls.computeIfAbsent(self, k -> new HashSet<>()).add(n + d); }
                        @Override public void visitMethodInsn(int op, String owner, String n, String d, boolean itf) { call(owner, n, d); }
                        @Override public void visitInvokeDynamicInsn(String n, String d, Handle b, Object... args) { for (Object a : args) if (a instanceof Handle) call(((Handle) a).getOwner(), ((Handle) a).getName(), ((Handle) a).getDesc()); }
                    };
                }
            }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            Set<String> found = touched.computeIfAbsent(w[0], k -> new TreeSet<>());
            for (String m : mine) {
                note(found, merged.get(m));
                for (String c : calls.getOrDefault(m, Set.of())) if (!mine.contains(c)) note(found, merged.get(c));
            }
            if (!found.isEmpty()) System.setProperty("anyone.terrain.mod." + w[0], String.join(" ", found));
        }
    }
    private static void note(Set<String> found, String mixin) {
        if (mixin == null) return;
        for (String s : SAFE) if (mixin.startsWith(s)) return;
        found.add(mixin.replace(',', ' '));
    }

    private static byte[] patch(String[] t, byte[] code) {
        String hook = t[2], doFill = t[3], fromNoise = t[4], fill = t[5], check = t[6], next = t[7];
        // 1.20.6 までは、最初の引数が Executor
        int first = Type.getArgumentTypes(fromNoise.substring(fromNoise.indexOf('('))).length - 2;
        int[] found = {0};
        ClassWriter w = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        new ClassReader(code).accept(new ClassVisitor(Opcodes.ASM9, w) {
            @Override public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                MethodVisitor m = super.visitMethod(access, name, desc, sig, ex);
                if ((access & Opcodes.ACC_STATIC) != 0) return m;
                // 1.19 系だけ: 済ませた地表と洞窟の2回目を、入口で飛ばす
                boolean surface = t.length > 8 && (name + desc).equals(t[8]), carve = t.length > 8 && (name + desc).equals(t[10]);
                if (surface || carve) {
                    found[0] += 4;
                    return new MethodVisitor(Opcodes.ASM9, m) {
                        @Override public void visitCode() {
                            super.visitCode();
                            visitVarInsn(Opcodes.ALOAD, surface ? 4 : 7);
                            if (carve) visitVarInsn(Opcodes.ALOAD, 8);
                            visitMethodInsn(Opcodes.INVOKESTATIC, hook, surface ? "skipSurface" : "skipCarvers", surface ? t[9] : t[11], false);
                            Label go = new Label();
                            visitJumpInsn(Opcodes.IFEQ, go);
                            visitInsn(Opcodes.RETURN);
                            visitLabel(go);
                            visitFrame(Opcodes.F_SAME, 0, null, 0, null);
                        }
                    };
                }
                if ((name + desc).equals(fromNoise)) {
                    found[0] += 2;
                    return new MethodVisitor(Opcodes.ASM9, m) {
                        @Override public void visitInsn(int op) {
                            if (op == Opcodes.ARETURN) {
                                for (int i : new int[] {0, first, first + 1, first + 2}) visitVarInsn(Opcodes.ALOAD, i);
                                visitMethodInsn(Opcodes.INVOKESTATIC, hook, "next", next, false);
                            }
                            super.visitInsn(op);
                        }
                    };
                }
                if (!(name + desc).equals(doFill)) return m;
                found[0]++;
                return new MethodVisitor(Opcodes.ASM9, m) {
                    @Override public void visitCode() {
                        super.visitCode();
                        for (int i = 0; i < 5; i++) visitVarInsn(Opcodes.ALOAD, i);
                        visitVarInsn(Opcodes.ILOAD, 5);
                        visitVarInsn(Opcodes.ILOAD, 6);
                        visitMethodInsn(Opcodes.INVOKESTATIC, hook, "fill", fill, false);
                        Label go = new Label();
                        visitJumpInsn(Opcodes.IFEQ, go);
                        visitVarInsn(Opcodes.ALOAD, 4);
                        mv.visitInsn(Opcodes.ARETURN);
                        visitLabel(go);
                        visitFrame(Opcodes.F_SAME, 0, null, 0, null);
                    }
                    @Override public void visitInsn(int op) {
                        if (op == Opcodes.ARETURN) {
                            mv.visitInsn(Opcodes.DUP);
                            visitMethodInsn(Opcodes.INVOKESTATIC, hook, "check", check, false);
                        }
                        super.visitInsn(op);
                    }
                };
            }
        }, 0);
        return found[0] == (t.length > 8 ? 11 : 3) ? w.toByteArray() : null;
    }
}
