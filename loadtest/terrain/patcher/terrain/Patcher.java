package terrain;

import java.io.IOException;
import java.io.InputStream;
import org.objectweb.asm.*;

/** 公式 1.20.1 の NoiseBasedChunkGenerator の doFill の入口と出口、fillFromNoise の出口に、AnyoneTerrain の呼び出しを足す。 */
public final class Patcher {
    private static final String DESC = "(Ldim;Lcne;Ldhy;Lddx;II)Lddx;", HOOK = "AnyoneTerrain";
    private static final String FUTURE = "Ljava/util/concurrent/CompletableFuture;", EXECUTOR = "Ljava/util/concurrent/Executor;",
        FROM_NOISE = "(" + EXECUTOR + "Ldim;Ldhy;Lcne;Lddx;)" + FUTURE;

    public static byte[] hook() throws IOException {
        try (InputStream in = Patcher.class.getResourceAsStream("/hook/AnyoneTerrain.class")) { return in.readAllBytes(); }
    }

    /** 目当てのメソッドがちょうど1つずつ無ければ、別の版なので null（書き換えない） */
    public static byte[] patch(byte[] code) {
        int[] found = {0};
        ClassWriter w = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        new ClassReader(code).accept(new ClassVisitor(Opcodes.ASM9, w) {
            @Override public MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                MethodVisitor m = super.visitMethod(access, name, desc, sig, ex);
                if (name.equals("a") && desc.equals(FROM_NOISE)) {
                    found[0] += 2;
                    return new MethodVisitor(Opcodes.ASM9, m) {
                        @Override public void visitInsn(int op) {
                            if (op == Opcodes.ARETURN) {
                                for (int i : new int[] {0, 1, 3, 4, 5}) visitVarInsn(Opcodes.ALOAD, i);
                                visitMethodInsn(Opcodes.INVOKESTATIC, HOOK, "next", "(" + FUTURE + "Ldhn;" + EXECUTOR + "Ldhy;Lcne;Lddx;)" + FUTURE, false);
                            }
                            super.visitInsn(op);
                        }
                    };
                }
                if (!name.equals("a") || !desc.equals(DESC) || (access & Opcodes.ACC_STATIC) != 0) return m;
                found[0]++;
                return new MethodVisitor(Opcodes.ASM9, m) {
                    @Override public void visitCode() {
                        super.visitCode();
                        for (int i = 0; i < 5; i++) visitVarInsn(Opcodes.ALOAD, i);
                        visitVarInsn(Opcodes.ILOAD, 5);
                        visitVarInsn(Opcodes.ILOAD, 6);
                        visitMethodInsn(Opcodes.INVOKESTATIC, HOOK, "fill", "(Ldhn;Ldim;Lcne;Ldhy;Lddx;II)Z", false);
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
                            visitMethodInsn(Opcodes.INVOKESTATIC, HOOK, "check", "(Lddx;)V", false);
                        }
                        super.visitInsn(op);
                    }
                };
            }
        }, 0);
        return found[0] == 3 ? w.toByteArray() : null;
    }
}
