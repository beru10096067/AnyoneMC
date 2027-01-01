import java.nio.file.*;
import java.util.zip.*;
import org.objectweb.asm.*;

/** 引数の jar（前にあるものを優先）のクラスを、すべて公開にしてフォルダに書き出す。コンパイルの参照用 */
public class Open {
    public static void main(String[] a) throws Exception {
        Path out = Path.of(a[1]);
        for (String jar : a[0].split(":")) try (ZipFile z = new ZipFile(jar)) {
            for (ZipEntry e : (Iterable<ZipEntry>) z.stream().map(x -> (ZipEntry) x)::iterator) {
                if (!e.getName().endsWith(".class") || e.getName().startsWith("META-INF")) continue;
                Path p = out.resolve(e.getName());
                if (Files.exists(p)) continue;
                Files.createDirectories(p.getParent());
                ClassReader r = new ClassReader(z.getInputStream(e).readAllBytes());
                ClassWriter w = new ClassWriter(0);
                r.accept(new ClassVisitor(Opcodes.ASM9, w) {
                    int open(int f) { return f & ~(Opcodes.ACC_PRIVATE | Opcodes.ACC_PROTECTED) | Opcodes.ACC_PUBLIC; }
                    @Override public void visit(int v, int f, String n, String s, String u, String[] i) { super.visit(v, open(f), n, s, u, i); }
                    @Override public void visitInnerClass(String n, String o, String i, int f) { super.visitInnerClass(n, o, i, open(f)); }
                    @Override public FieldVisitor visitField(int f, String n, String d, String s, Object v) { return super.visitField(open(f) & ~Opcodes.ACC_FINAL, n, d, s, null); }
                    @Override public MethodVisitor visitMethod(int f, String n, String d, String s, String[] x) { return super.visitMethod(open(f), n, d, s, x); }
                }, ClassReader.SKIP_CODE);
                Files.write(p, w.toByteArray());
            }
        }
    }
}
