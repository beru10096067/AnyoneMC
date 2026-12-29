package terrain;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.objectweb.asm.*;

/** NoiseBasedChunkGenerator の doFill の入口と出口、fillFromNoise の出口に、AnyoneTerrain の呼び出しを足す。 */
public final class Patcher {
    /** この版で使われうる名前。1行が1つの環境で、並びは pack/Pack.java が書く順 */
    private static List<String[]> all = List.of();
    private static String version;
    private static String[] chosen;

    /** 書き換える相手のクラス名を「,」でつなげて返す。知らない版なら null */
    public static String targets(String v) throws IOException {
        InputStream in = Patcher.class.getResourceAsStream("/" + v + "/targets.txt");
        if (in == null) return null;
        List<String[]> l = new ArrayList<>(); Set<String> names = new LinkedHashSet<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            for (String s; (s = r.readLine()) != null; ) { String[] t = s.split(" "); l.add(t); names.add(t[1]); }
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
        for (String[] t : all) if (t[1].equals(target)) { byte[] b = patch(t, code); if (b != null) { chosen = t; return b; } }
        return null;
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
