import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.objectweb.asm.*;
import org.objectweb.asm.commons.*;

/**
 * 組み立て用の道具。難読化名で書いた AnyoneTerrain を、公式・Fabric・Forge それぞれの名前に置き換えて terrain.jar の中身を作る。
 * 使い方: Remap <server-1.20.1.jar> <server_mappings.txt> <intermediary の mappings.tiny> <mcp_config の joined.tsrg> <hook のクラスのフォルダ> <出力先>
 */
public final class Remap {
    record Node(int access, String sup, String[] itf, Map<String, Integer> fields, Map<String, Integer> methods) { }
    static final Map<String, Node> server = new HashMap<>();
    static final String GEN = "dhn", HOOK = "AnyoneTerrain";

    public static void main(String[] a) throws Exception {
        try (ZipFile z = new ZipFile(a[0])) {
            for (ZipEntry e : Collections.list(z.entries())) if (e.getName().endsWith(".class")) read(z.getInputStream(e).readAllBytes());
        }
        // Fabric: official → intermediary
        Map<String, String> fc = new HashMap<>(), fm = new HashMap<>();
        String cur = null;
        for (String l : Files.readAllLines(Path.of(a[2]))) {
            String[] p = l.split("\t");
            if (p[0].equals("c")) { cur = p[1]; fc.put(cur, p[2]); }
            else if (l.startsWith("\tf\t") || l.startsWith("\tm\t")) fm.put(cur + " " + p[3] + (p[1].equals("m") ? p[2] : ""), p[4]);
        }
        // Forge: クラスは Mojang の名前、中身は SRG の名前
        Map<String, String> mc = new HashMap<>(), sm = new HashMap<>();
        for (String l : Files.readAllLines(Path.of(a[1]))) if (!l.startsWith("#") && !l.startsWith(" ")) { String[] p = l.split(" -> "); mc.put(p[1].substring(0, p[1].length() - 1), p[0].replace('.', '/')); }
        for (String l : Files.readAllLines(Path.of(a[3]))) {
            if (l.startsWith("tsrg2") || l.startsWith("\t\t")) continue;
            String[] p = l.trim().split(" ");
            if (!l.startsWith("\t")) cur = p[0]; else if (p[1].startsWith("(")) sm.put(cur + " " + p[0] + p[1], p[2]); else sm.put(cur + " " + p[0], p[1]);
        }
        Path out = Path.of(a[5]);
        StringBuilder targets = new StringBuilder();
        for (Remapper r : new Remapper[] {new Names(Map.of(), Map.of(), ""), new Names(fc, fm, "net/minecraft/"), new Names(mc, sm, "net/minecraft/world/level/levelgen/")}) {
            for (File f : new File(a[4]).listFiles()) write(Files.readAllBytes(f.toPath()), r, out);
            String fill = "(Ldim;Lcne;Ldhy;Lddx;II)", noise = "(Ljava/util/concurrent/Executor;Ldim;Ldhy;Lcne;Lddx;)Ljava/util/concurrent/CompletableFuture;";
            targets.append(String.join(" ", r.map(GEN), r.map(HOOK),
                r.mapMethodName(GEN, "a", fill + "Lddx;") + r.mapMethodDesc(fill + "Lddx;"), r.mapMethodName(GEN, "a", noise) + r.mapMethodDesc(noise),
                r.mapMethodDesc("(Ldhn;Ldim;Lcne;Ldhy;Lddx;II)Z"), r.mapMethodDesc("(Lddx;)V"),
                r.mapMethodDesc("(Ljava/util/concurrent/CompletableFuture;Ldhn;Ldhy;Lcne;Lddx;)Ljava/util/concurrent/CompletableFuture;"))).append('\n');
        }
        Files.writeString(out.resolve("targets.txt"), targets, StandardCharsets.UTF_8);
    }

    static void read(byte[] b) {
        Map<String, Integer> f = new HashMap<>(), m = new HashMap<>();
        ClassReader r = new ClassReader(b);
        int[] acc = {r.getAccess()};
        r.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override public void visitInnerClass(String n, String o, String i, int x) { if (n.equals(r.getClassName())) acc[0] = x; }
            @Override public FieldVisitor visitField(int x, String n, String d, String s, Object v) { f.put(n, x); return null; }
            @Override public MethodVisitor visitMethod(int x, String n, String d, String s, String[] e) { m.put(n + d, x); return null; }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG);
        server.put(r.getClassName(), new Node(acc[0], r.getSuperName(), r.getInterfaces(), f, m));
    }

    static final class Names extends Remapper {
        final Map<String, String> classes, members; final String pack;
        Names(Map<String, String> c, Map<String, String> m, String pack) { classes = c; members = m; this.pack = pack; }
        @Override public String map(String n) {
            if (n.startsWith(HOOK)) return pack + n;
            if (classes.isEmpty() || !server.containsKey(n)) return n;
            String r = classes.get(n);
            if (r == null) throw new IllegalStateException("名前が無い: " + n);
            return r;
        }
        @Override public String mapFieldName(String o, String n, String d) { return member(o, n, true); }
        @Override public String mapMethodName(String o, String n, String d) { return n.startsWith("<") ? n : member(o, n + d, false); }
        @Override public String mapInvokeDynamicMethodName(String n, String d) { return n; }

        /** 定義しているクラスまでたどって名前を引く。パッケージが分かれると使えなくなるものは、ここで止める */
        private String member(String owner, String key, boolean field) {
            String plain = field ? key : key.substring(0, key.indexOf('('));
            if (!server.containsKey(owner)) return plain;
            Deque<String> todo = new ArrayDeque<>(List.of(owner));
            boolean declared = false;
            while (!todo.isEmpty()) {
                String c = todo.poll();
                Node n = server.get(c);
                if (n == null) continue;
                Integer acc = (field ? n.fields : n.methods).get(key);
                if (acc != null) {
                    if ((acc & Opcodes.ACC_PUBLIC) == 0 && !owner.equals(GEN)) throw new IllegalStateException("公開されていない: " + c + " " + key);
                    declared = true;
                    String r = members.get(c + " " + key);
                    if (r != null) return r;
                }
                if (n.sup != null) todo.add(n.sup);
                todo.addAll(List.of(n.itf));
            }
            // record の値を返すメソッドなど、置き換え表に載らないもの
            if (!declared) throw new IllegalStateException("見つからない: " + owner + " " + key);
            if (!classes.isEmpty()) System.err.println("名前そのまま: " + owner + " " + key);
            return plain;
        }
    }

    static void write(byte[] b, Remapper r, Path out) throws IOException {
        ClassWriter w = new ClassWriter(0);
        ClassReader c = new ClassReader(b);
        c.accept(new ClassRemapper(w, r), 0);
        Path p = out.resolve("hook/" + r.map(c.getClassName()) + ".bin");
        Files.createDirectories(p.getParent());
        Files.write(p, w.toByteArray());
    }
}
