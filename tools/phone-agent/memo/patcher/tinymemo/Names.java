package tinymemo;

import java.util.HashMap;
import java.util.Map;

/** Mojang の公開名 → そのサーバーで実際に使われている名前。表が空なら、公開名のまま動いているサーバー */
public class Names {
    /** クラスは「名前」、フィールドは「クラス 名前」、メソッドは「クラス 名前+型」と、型を省いた「クラス 名前()」 */
    public final Map<String, String> map = new HashMap<>();

    void read(String[] lines) {
        for (String l : lines) {
            int i = l.lastIndexOf('\t');
            map.put(l.substring(0, i), l.substring(i + 1));
        }
    }

    public boolean plain() { return map.isEmpty(); }
    public boolean recording() { return false; }

    public String cls(String c) { return map.getOrDefault(c, c); }
    public String field(String owner, String name) { return map.getOrDefault(owner + " " + name, name); }
    public String method(String owner, String name, String desc) { return map.getOrDefault(owner + " " + name + desc, name); }

    /** 名前（型は付けても付けなくてもよい）から、実際の名前と型。型が分からなければ null */
    public String[] find(String owner, String name) {
        int i = name.indexOf('(');
        String r = map.get(owner + " " + name + (i < 0 ? "()" : ""));
        if (i >= 0) return new String[] {r == null ? name.substring(0, i) : r, desc(name.substring(i))};
        if (r == null) return new String[] {name, null};
        i = r.indexOf('(');
        return new String[] {r.substring(0, i), r.substring(i)};
    }

    public String desc(String d) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < d.length(); i++) {
            char c = d.charAt(i);
            b.append(c);
            if (c == 'L') {
                int e = d.indexOf(';', i);
                b.append(cls(d.substring(i + 1, e))).append(';');
                i = e;
            }
        }
        return b.toString();
    }
}
