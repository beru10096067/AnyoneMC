import java.lang.reflect.Field;
import java.util.Iterator;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 公式 1.20.1 の地形（石・空洞・水・溶岩・鉱脈）を、GPU の計算結果で埋める。
 * 名前は公式サーバーの難読化名: dhn=NoiseBasedChunkGenerator dim=Blender cne=StructureManager dhy=RandomState ddx=ChunkAccess
 * dhp=NoiseGeneratorSettings dgx=Beardifier dej=LevelChunkSection dhk=Heightmap des=ProtoChunk aim=WorldGenRegion dec=ChunkStatus dcb=BlockState cpo=Blocks
 *
 * 最初の数チャンクは公式の計算と比べ、同じだと確かめてから使う。その後もときどき比べ、違えば使うのをやめる。
 * 次の場合は公式の計算に任せる: オーバーワールド以外、構造物のまわり、古い版のチャンクとのつなぎ目、高さが標準と違うワールド。
 */
final class AnyoneTerrain {
    private static final int FIRST = Integer.getInteger("anyone.terrain.first", 8), EVERY = 256, ALLOW = 16;
    private static final AtomicInteger matched = new AtomicInteger(), used = new AtomicInteger(), left = new AtomicInteger();
    private static volatile boolean off = Boolean.getBoolean("anyone.terrain.off"), ready;
    private static volatile dhy world;
    private static dcb[] states;
    private static Field pieces, junctions;

    /** スレッドごとの作業場所。0: ブロックの種類 [区画][y][x][z]、1: 区画ごとの「全部同じ種類」か -1、2: このチャンクを比べる番か */
    private static final ThreadLocal<byte[][]> BUF = ThreadLocal.withInitial(() -> new byte[][] {new byte[24 * 4096], new byte[24], new byte[1]});

    private static native String init(long lo, long hi);
    private static native String info();
    private static native boolean take(int cx, int cz, byte[] block, byte[] head);

    private static void say(String s) { System.out.println("[App] GPU地形: " + s); }
    private static void stop(String why) { if (!off) { off = true; say("NG 使わない（" + why + "）"); } }

    private static synchronized boolean prepare(dhy random) throws Exception {
        if (off) return false;
        if (ready) return random == world || same(random);
        if (!(root(random) instanceof dil.a r)) { stop("乱数の方式が違う"); return false; }
        String e = init(field(r, "a").getLong(r), field(r, "b").getLong(r));
        if (e != null) { stop(e); return false; }
        pieces = dgx.class.getDeclaredField("h"); junctions = dgx.class.getDeclaredField("i");
        pieces.setAccessible(true); junctions.setAccessible(true);
        dcb air = cpo.a.n(), water = cpo.G.n(), lava = cpo.H.n();
        states = new dcb[] {air, cpo.b.n(), water, lava, cpo.qN.n(), cpo.sf.n(), cpo.c.n(), cpo.Q.n(), null, null, water, lava, cpo.se.n(), cpo.qz.n()};
        world = random; ready = true;
        say("準備完了 " + info());
        return true;
    }
    private static Field field(Object o, String name) throws Exception { Field f = o.getClass().getDeclaredField(name); f.setAccessible(true); return f; }
    private static Object root(dhy random) throws Exception { return field(random, "a").get(random); }
    private static boolean same(dhy random) throws Exception {
        return root(random) instanceof dil.a r && init(field(r, "a").getLong(r), field(r, "b").getLong(r)) == null;
    }

    /** 埋めたら true。false なら公式の計算がそのまま続く */
    static boolean fill(dhn generator, dim blender, cne structures, dhy random, ddx chunk, int minCell, int cells) {
        if (off) return false;
        try {
            if (minCell != -8 || cells != 48 || chunk.C_() != -64 || chunk.D_() != 384 || blender != dim.a() || !generator.a(dhp.c)) return false;
            if ((!ready || random != world) && !prepare(random)) return false;
            clt pos = chunk.f();
            dgx beard = dgx.a(structures, pos);
            if (((Iterator<?>) pieces.get(beard)).hasNext() || ((Iterator<?>) junctions.get(beard)).hasNext()) { left.incrementAndGet(); return false; }
            byte[][] b = BUF.get();
            if (!take(pos.e, pos.f, b[0], b[1])) { stop("GPUの計算が失敗 " + info()); return false; }
            int n = used.incrementAndGet();
            if (matched.get() < FIRST || n % EVERY == 0) { b[2][0] = 1; return false; }
            if (n % 2000 == 0) say(n + "チャンク（構造物のまわり " + left.get() + "） " + info());
            write(chunk, pos, b);
            return true;
        } catch (Throwable e) {
            stop(e.toString());
            return false;
        }
    }

    /**
     * 地形ができたら、同じスレッドでそのまま地表と洞窟も作り、段階を「洞窟まで済み」にする。
     * 公式はこの2つを1本の順番待ちで1チャンクずつ処理するので、地形が速くなるとここで詰まる。
     * 必要とする周りのチャンクの条件は、地形・地表・洞窟の3段階とも同じ（隣8チャンクのバイオームまで）。
     */
    static CompletableFuture<ddx> next(CompletableFuture<ddx> noise, dhn generator, Executor workers, dhy random, cne structures, ddx chunk) {
        if (!CHAIN || !(chunk instanceof des proto) || proto.x() != null || !(region(structures) instanceof aim region)) return noise;
        return noise.thenApplyAsync(done -> {
            generator.a(region, structures, random, done);
            proto.a(dec.h);
            dim.a((cng) region, proto);
            generator.a(region, region.A(), random, region.z_(), structures, done, dhg.a.a);
            proto.a(dec.i);
            return done;
        }, workers);
    }
    private static final boolean CHAIN = !Boolean.getBoolean("anyone.terrain.nochain");
    private static final Field REGION = regionField();
    private static Field regionField() {
        try { Field f = cne.class.getDeclaredField("a"); f.setAccessible(true); return f; } catch (Throwable e) { return null; }
    }
    private static Object region(cne structures) {
        try { return REGION.get(structures); } catch (Throwable e) { return null; }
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
        if (bad > ALLOW) stop("公式の地形と違う " + chunk.f() + " " + bad + "ブロック");
        else if (matched.incrementAndGet() == FIRST) say("OK 公式と同じ地形になることを確認。GPUを使う");
        if (bad > 0) say("公式との違い " + bad + "ブロック " + chunk.f());
    }
}
