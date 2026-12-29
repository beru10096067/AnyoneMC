import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 1.20.1 の地形（石・空洞・水・溶岩・鉱脈）を、libterrain.so の計算結果（GPU または C++）で埋める。
 * 名前は公式サーバーの難読化名で書き、Fabric と Forge 用には remap/Remap.java が組み立てのときに置き換える:
 * dhn=NoiseBasedChunkGenerator dim=Blender cne=StructureManager dhy=RandomState ddx=ChunkAccess dhp=NoiseGeneratorSettings
 * dgx=Beardifier dej=LevelChunkSection dhk=Heightmap des=ProtoChunk aim=WorldGenRegion dec=ChunkStatus dcb=BlockState cpo=Blocks
 * he=Holder cnk=Biome djn=ConfiguredWorldCarver。フィールドの名前は環境で変わるので、反射では型と順番で探す。
 *
 * 地形の設定が公式と同じワールドだけで使い、最初の数チャンクは公式の計算と比べてから使う。その後もときどき比べ、違えばやめる。
 * 次の場合は元の計算に任せる: 設定を変えるデータパックやMod、オーバーワールド以外、構造物のまわり、古い版のチャンクとのつなぎ目。
 *
 * 出力は「[App] terrain: 種類,…」。文にするのは、アプリの表示言語を知っているアプリ側。
 */
final class AnyoneTerrain {
    private static final int FIRST = Integer.getInteger("anyone.terrain.first", 8), EVERY = 256, ALLOW = 16;
    private static final AtomicInteger matched = new AtomicInteger(), used = new AtomicInteger(), left = new AtomicInteger();
    private static volatile boolean off = Boolean.getBoolean("anyone.terrain.off"), ready;
    private static volatile dhy world;
    private static dcb[] states;
    private static Field pieces, junctions;
    /** 公式の overworld の設定をたどって作った値。2つめは、値の範囲の計算だけを変えている Forge のもの */
    private static final long EXPECTED = 0x1f0ee313953a1427L, EXPECTED_FORGE = 0xaac9ea47ad51c666L;
    private static final int GPU_OK = 1, CHAIN_OK = 2;
    private static final Map<dhn, Integer> KNOWN = Collections.synchronizedMap(new WeakHashMap<>());

    /** スレッドごとの作業場所。0: ブロックの種類 [区画][y][x][z]、1: 区画ごとの「全部同じ種類」か -1、2: このチャンクを比べる番か */
    private static final ThreadLocal<byte[][]> BUF = ThreadLocal.withInitial(() -> new byte[][] {new byte[24 * 4096], new byte[24], new byte[1]});

    private static native String init(long lo, long hi);
    private static native String info();
    private static native void take(int cx, int cz, byte[] block, byte[] head);

    private static void say(String s) { System.out.println("[App] terrain: " + s); }
    private static void stop(String why) { if (!off) { off = true; say("off," + why); } }

    private static synchronized boolean prepare(dhy random) throws Exception {
        if (off) return false;
        if (ready) return random == world || same(random);
        if (!(root(random) instanceof dil.a r)) { stop("random"); return false; }
        long[] seed = seed(r);
        String e = init(seed[0], seed[1]);
        if (e != null) { stop(e); return false; }
        List<Field> it = fields(dgx.class, Iterator.class);
        pieces = it.get(0); junctions = it.get(1);
        dcb air = cpo.a.n(), water = cpo.G.n(), lava = cpo.H.n();
        states = new dcb[] {air, cpo.b.n(), water, lava, cpo.qN.n(), cpo.sf.n(), cpo.c.n(), cpo.Q.n(), null, null, water, lava, cpo.se.n(), cpo.qz.n()};
        world = random; ready = true;
        say("ready," + info());
        return true;
    }
    /** 指定した型の、static でないフィールドを宣言順に返す */
    private static List<Field> fields(Class<?> owner, Class<?> type) {
        List<Field> l = new ArrayList<>();
        for (Field f : owner.getDeclaredFields()) if (!Modifier.isStatic(f.getModifiers()) && type.isAssignableFrom(f.getType())) { f.setAccessible(true); l.add(f); }
        return l;
    }
    private static Object root(dhy random) throws Exception { return fields(dhy.class, dhx.class).get(0).get(random); }
    private static long[] seed(dil.a r) throws Exception { List<Field> f = fields(dil.a.class, long.class); return new long[] {f.get(0).getLong(r), f.get(1).getLong(r)}; }
    private static boolean same(dhy random) throws Exception {
        if (!(root(random) instanceof dil.a r)) return false;
        long[] s = seed(r);
        return init(s[0], s[1]) == null;
    }

    /** この生成器で何を使ってよいか。1つの生成器につき1回だけ調べる */
    private static int allowed(dhn generator) {
        Integer known = KNOWN.get(generator);
        return known != null ? known : examine(generator);
    }
    private static synchronized int examine(dhn generator) {
        Integer known = KNOWN.get(generator);
        if (known != null) return known;
        int r = 0;
        try {
            if (generator.getClass() == dhn.class && !modLoaded("c2me")) {
                dhp s = generator.g().a();
                if (generator.a(dhp.c)) {
                    long h = new Walk().hash(new Object[] {s.f(), s.g(), s.h(), s.i(), s.l(), s.b(), s.c(), s.d()});
                    if (h == EXPECTED || h == EXPECTED_FORGE) r |= GPU_OK; else say("custom," + Long.toHexString(h));
                }
                if (CHAIN && plain(generator, s)) r |= CHAIN_OK;
            }
        } catch (Throwable e) {
            say("custom," + e.toString().replace(',', ' '));
        }
        KNOWN.put(generator, r);
        return r;
    }
    /** 地表と洞窟を作る部品がすべて公式のものか。Mod の部品は、同時に動かしてよいか分からない */
    private static boolean plain(dhn generator, dhp s) {
        try {
            new Walk().hash(s.j());
            for (he<cnk> biome : generator.c().c()) for (he<djn<?>> carver : generator.a(biome).a(dhg.a.a)) if (!ours(carver.a().a().getClass())) return false;
            return true;
        } catch (Walk.Foreign e) { return false; }
    }
    private static boolean ours(Class<?> c) {
        String n = c.getName();
        return n.indexOf('.') < 0 || n.startsWith("net.minecraft.");
    }
    private static boolean modLoaded(String id) {
        for (String[] api : new String[][] {{"net.fabricmc.loader.api.FabricLoader", "getInstance", "isModLoaded"}, {"net.minecraftforge.fml.ModList", "get", "isLoaded"}}) try {
            Class<?> c = Class.forName(api[0], false, AnyoneTerrain.class.getClassLoader());
            return (Boolean) c.getMethod(api[2], String.class).invoke(c.getMethod(api[1]).invoke(null), id);
        } catch (Throwable ignored) { }
        return false;
    }

    /** 設定の中身をたどって1つの値にする。クラスとフィールドの名前、フィールドの並びは環境で違うので使わない */
    static final class Walk {
        static final class Foreign extends RuntimeException { Foreign(String s) { super(s, null, false, false); } }
        private final Map<Object, Long> seen = new IdentityHashMap<>();

        long hash(Object o) {
            if (o == null) return 7;
            if (o instanceof Number || o instanceof Boolean || o instanceof String || o instanceof Character || o instanceof dcb) return o.toString().hashCode();
            if (o instanceof Enum<?> e) return e.name().hashCode() * 31L + 3;
            Long known = seen.get(o);
            if (known != null) return known;
            seen.put(o, 11L);
            long h = 17;
            Class<?> c = o.getClass();
            if (o instanceof he<?> holder) h = hash(holder.a());
            else if (c.isArray()) for (int i = 0, n = Array.getLength(o); i < n; i++) h = mix(h, hash(Array.get(o, i)));
            else if (o instanceof Map<?, ?> m) for (Map.Entry<?, ?> e : m.entrySet()) h += mix(hash(e.getKey()), hash(e.getValue()));
            else if (o instanceof Iterable<?> l && !ours(c)) for (Object x : l) h = mix(h, hash(x));
            else if (!ours(c)) throw new Foreign(c.getName());
            else if (!c.isHidden() && !c.isSynthetic()) for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass()) for (Field f : k.getDeclaredFields()) {
                if ((f.getModifiers() & (Modifier.STATIC | Modifier.TRANSIENT)) != 0) continue;
                try { f.setAccessible(true); h += mix(5, hash(f.get(o))); } catch (IllegalAccessException e) { throw new Foreign(f.toString()); }
            }
            seen.put(o, h);
            return h;
        }
        private static long mix(long a, long b) { a = (a ^ b) * 0x9E3779B97F4A7C15L; return a ^ a >>> 29; }
    }

    /** 埋めたら true。false なら公式の計算がそのまま続く */
    static boolean fill(dhn generator, dim blender, cne structures, dhy random, ddx chunk, int minCell, int cells) {
        if (off) return false;
        try {
            if (minCell != -8 || cells != 48 || chunk.C_() != -64 || chunk.D_() != 384 || blender != dim.a() || !generator.a(dhp.c) || (allowed(generator) & GPU_OK) == 0) return false;
            if (chunk instanceof des p && p.x() != null) return false;
            if ((!ready || random != world) && !prepare(random)) return false;
            clt pos = chunk.f();
            dgx beard = dgx.a(structures, pos);
            if (((Iterator<?>) pieces.get(beard)).hasNext() || ((Iterator<?>) junctions.get(beard)).hasNext()) { left.incrementAndGet(); return false; }
            byte[][] b = BUF.get();
            take(pos.e, pos.f, b[0], b[1]);
            int n = used.incrementAndGet();
            if (matched.get() < FIRST || n % EVERY == 0) { b[2][0] = 1; return false; }
            if (n % 2000 == 0) say("count," + info() + "," + n + "," + left.get());
            write(chunk, pos, b);
            return true;
        } catch (Throwable e) {
            stop(e.toString().replace(',', ' '));
            return false;
        }
    }

    /**
     * 地形ができたら、並列の作業役でそのまま地表と洞窟も作り、段階を「洞窟まで済み」にする。
     * 渡される Executor は1本の順番待ちなので使わない。
     * 公式はこの2つを1本の順番待ちで1チャンクずつ処理するので、地形が速くなるとここで詰まる。
     * 必要とする周りのチャンクの条件は、地形・地表・洞窟の3段階とも同じ（隣8チャンクのバイオームまで）。
     */
    static CompletableFuture<ddx> next(CompletableFuture<ddx> noise, dhn generator, dhy random, cne structures, ddx chunk) {
        if (!(chunk instanceof des proto) || (allowed(generator) & CHAIN_OK) == 0 || proto.x() != null || !(region(structures) instanceof aim region)) return noise;
        return noise.thenApplyAsync(done -> {
            generator.a(region, structures, random, done);
            proto.a(dec.h);
            dim.a((cng) region, proto);
            generator.a(region, region.A(), random, region.z_(), structures, done, dhg.a.a);
            proto.a(dec.i);
            return done;
        }, ac.f());
    }
    private static final boolean CHAIN = !Boolean.getBoolean("anyone.terrain.nochain");
    private static Object region(cne structures) {
        try { return fields(cne.class, cmn.class).get(0).get(structures); } catch (Throwable e) { return null; }
    }

    private static void write(ddx chunk, clt pos, byte[][] b) {
        dhk floor = chunk.a(dhk.a.c), surface = chunk.a(dhk.a.a);
        gu.a at = new gu.a();
        byte[] block = b[0];
        int bx = pos.d(), bz = pos.e();
        for (int s = 23; s >= 0; s--) {
            int one = b[1][s];
            if (one == 0) continue;
            dej section = chunk.b(s);
            /* 公式と同じ順番で置く（鉱石などの登録順と、液体の更新順が同じになる） */
            for (int cx = 0; cx < 16; cx += 4) for (int cz = 0; cz < 16; cz += 4) for (int y = 15; y >= 0; y--) {
                int wy = s * 16 + y - 64;
                for (int x = cx; x < cx + 4; x++) for (int z = cz, i = s << 12 | y << 8 | x << 4 | cz; z < cz + 4; z++, i++) {
                    int v = one > 0 ? one : block[i];
                    if (v == 0) continue;
                    dcb state = states[v];
                    section.a(x, y, z, state, false);
                    floor.a(x, wy, z, state);
                    surface.a(x, wy, z, state);
                    if ((v & 14) == 10) chunk.e(at.d(bx + x, wy, bz + z));
                }
            }
        }
    }

    /** 公式の計算が終わったところで呼ばれる。比べる番のチャンクなら、GPU の結果と突き合わせる */
    static void check(ddx chunk) {
        byte[][] b = BUF.get();
        if (b[2][0] == 0) return;
        b[2][0] = 0;
        int bad = 0;
        for (int s = 0; s < 24; s++) {
            dej section = chunk.b(s);
            int one = b[1][s];
            for (int i = 0; i < 4096; i++) if (section.a(i >> 4 & 15, i >> 8, i & 15) != states[one >= 0 ? one : b[0][s << 12 | i]]) bad++;
        }
        if (bad > ALLOW) stop("mismatch " + chunk.f().toString().replace(',', ' ') + " " + bad);
        else if (matched.incrementAndGet() == FIRST) say("on," + info());
        if (bad > 0) say("diff," + bad + "," + chunk.f().e + "," + chunk.f().f);
    }
}
