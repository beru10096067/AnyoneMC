import java.nio.file.*;
import org.objectweb.asm.*;

/**
 * Java 17 で書いたクラスを、Java 8 でも読める形にする。使い方: Down フォルダ
 * 変わるのは、形式の版と、内側のクラスどうしで private を直接読む仕組み（Java 11 から）だけ。private を外して代わりにする。
 * Java 9 以降にしかない API は直せないので、元のコードで使わない。
 */
final class Down {
    public static void main(String[] a) throws Exception {
        try (var l = Files.walk(Path.of(a[0]))) {
            for (Path p : l.filter(f -> f.toString().endsWith(".class")).toList()) Files.write(p, down(Files.readAllBytes(p)));
        }
    }

    static byte[] down(byte[] b) {
        ClassReader r = new ClassReader(b);
        String self = r.getClassName(), pack = self.substring(0, self.lastIndexOf('/') + 1);
        ClassWriter w = new ClassWriter(0);
        r.accept(new ClassVisitor(Opcodes.ASM9, w) {
            @Override public void visit(int v, int x, String n, String s, String p, String[] i) { super.visit(Opcodes.V1_8, x, n, s, p, i); }
            @Override public void visitNestHost(String h) { }
            @Override public void visitNestMember(String m) { }
            @Override public FieldVisitor visitField(int x, String n, String d, String s, Object v) { return super.visitField(x & ~Opcodes.ACC_PRIVATE, n, d, s, v); }
            @Override public MethodVisitor visitMethod(int x, String n, String d, String s, String[] e) {
                return new MethodVisitor(Opcodes.ASM9, super.visitMethod(x & ~Opcodes.ACC_PRIVATE, n, d, s, e)) {
                    @Override public void visitInvokeDynamicInsn(String n, String d, Handle h, Object... a) {
                        if (!h.getOwner().equals("java/lang/invoke/LambdaMetafactory")) throw new IllegalStateException("Java 8 にない: " + self + " " + h);
                        for (int i = 0; i < a.length; i++) if (a[i] instanceof Handle k && k.getTag() == Opcodes.H_INVOKESPECIAL && k.getOwner().startsWith(pack))
                            a[i] = new Handle(Opcodes.H_INVOKEVIRTUAL, k.getOwner(), k.getName(), k.getDesc(), false);
                        super.visitInvokeDynamicInsn(n, d, h, a);
                    }
                };
            }
        }, 0);
        return w.toByteArray();
    }
}
