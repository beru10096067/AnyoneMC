package terrain;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import org.objectweb.asm.*;

/** 1.20.1 の NoiseBasedChunkGenerator の doFill の入口と出口、fillFromNoise の出口に、AnyoneTerrain の呼び出しを足す。 */
public final class Patcher {
    /** 環境ごとの名前。targets.txt の1行で、並びは remap/Remap.java が書く順 */
    private static String[] find(String target) throws IOException {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(Patcher.class.getResourceAsStream("/targets.txt"), StandardCharsets.UTF_8))) {
            for (String l; (l = r.readLine()) != null; ) if (l.startsWith(target + " ")) return l.split(" ");
        }
        return null;
    }

    /** この環境用の差し替えクラス。内側のクラスから順に、最後が本体 */
    public static byte[][] hook(String target) throws IOException {
        String[] t = find(target);
        String[] inner = {"$Walk$Foreign", "$Walk", ""};
        byte[][] all = new byte[inner.length][];
        for (int i = 0; i < all.length; i++) try (InputStream in = Patcher.class.getResourceAsStream("/hook/" + t[1] + inner[i] + ".bin")) { all[i] = in.readAllBytes(); }
        return all;
    }

    /** 目当てのメソッドがちょうど1つずつ無ければ、別の版なので null（書き換えない） */
    public static byte[] patch(String target, byte[] code) throws IOException {
        String[] t = find(target);
        if (t == null) return null;
        String hook = t[1], doFill = t[2], fromNoise = t[3], fill = t[4], check = t[5], next = t[6];
        int[] found = {0};
        ClassWriter w = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        new ClassReader(code).accept(new ClassVisitor(Opcodes.ASM9, w) {
            @Override public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                MethodVisitor m = super.visitMethod(access, name, desc, sig, ex);
                if ((access & Opcodes.ACC_STATIC) != 0) return m;
                if ((name + desc).equals(fromNoise)) {
                    found[0] += 2;
                    return new MethodVisitor(Opcodes.ASM9, m) {
                        @Override public void visitInsn(int op) {
                            if (op == Opcodes.ARETURN) {
                                for (int i : new int[] {0, 3, 4, 5}) visitVarInsn(Opcodes.ALOAD, i);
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
        return found[0] == 3 ? w.toByteArray() : null;
    }
}
