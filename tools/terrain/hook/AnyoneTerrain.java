package net.minecraft.world.level.levelgen;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.ProtoChunk;
import @STATUSPKG@.ChunkStatus;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.carver.ConfiguredWorldCarver;
import @UTIL@;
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
 * オーバーワールドの地形（石・空洞・水・溶岩・鉱脈）を、libterrain.so の計算結果（GPU または C++）で埋める。
 * Mojang の公開名で書く。組み立てのときに build.py が版ごとの違い（@名前@）を埋めてコンパイルし、公式・Fabric・Forge の名前に置き換える。
 * フィールドの名前は環境で変わるので、反射では型と順番で探す。
 *
 * 地形の設定が公式と同じワールドだけで使い、最初の数チャンクは公式の計算と比べてから使う。その後もときどき比べ、違えばやめる。
 * 次の場合は元の計算に任せる: 設定を変えるデータパックやMod、オーバーワールド以外、構造物のまわり、古い版のチャンクとのつなぎ目。
 *
 * 出力は「[App] terrain: 種類,…」。文にするのは、アプリの表示言語を知っているアプリ側。
 */
final class AnyoneTerrain {
    private static final int FIRST = Integer.getInteger("anyone.terrain.first", 8), EVERY = 256, ALLOW = 16;
    /** 確認用。設定の値を出し、知らない値でも計算して全チャンクを公式と比べる（結果は使わない） */
    private static final boolean TRUST = Boolean.getBoolean("anyone.terrain.verify");
    private static final AtomicInteger differ = new AtomicInteger();
    private static final AtomicInteger matched = new AtomicInteger(), used = new AtomicInteger(), left = new AtomicInteger();
    private static volatile boolean off = Boolean.getBoolean("anyone.terrain.off"), ready;
    private static volatile RandomState world;
    private static BlockState[] states;
    /** Beardifier のうち、構造物の一覧を持つフィールド。はじめの2つが公式、残りは Mod が足したもの */
    private static List<Field> beards;
    /** 公式の overworld の設定をたどって作った値（versions.txt）。Forge は値の範囲の計算だけを変えるので、別の値も持つ */
    private static final String EXPECTED = " @EXPECTED@ ";
    private static final int GPU_OK = 1, CHAIN_OK = 2;
    private static final Map<NoiseBasedChunkGenerator, Integer> KNOWN = Collections.synchronizedMap(new WeakHashMap<>());

    /** スレッドごとの作業場所。0: ブロックの種類 [区画][y][x][z]、1: 区画ごとの「全部同じ種類」か -1、2: このチャンクを比べる番か */
    private static final ThreadLocal<byte[][]> BUF = ThreadLocal.withInitial(() -> new byte[][] {new byte[24 * 4096], new byte[24], new byte[1]});

    private static native String init(long lo, long hi);
    private static native String info();
    private static native void take(int cx, int cz, byte[] block, byte[] head);

    private static void say(String s) { System.out.println("[App] terrain: " + s); }
    private static void stop(String why) { if (!off) { off = true; say("off," + why); } }

    private static synchronized boolean prepare(RandomState random) throws Exception {
        if (off) return false;
        if (ready) return random == world || same(random);
        if (!(root(random) instanceof XoroshiroRandomSource.XoroshiroPositionalRandomFactory r)) { stop("random"); return false; }
        long[] seed = seed(r);
        String e = init(seed[0], seed[1]);
        if (e != null) { stop(e); return false; }
        beards = new ArrayList<>(fields(Beardifier.class, Iterable.class));
        beards.addAll(fields(Beardifier.class, Iterator.class));
        BlockState air = Blocks.AIR.defaultBlockState(), water = Blocks.WATER.defaultBlockState(), lava = Blocks.LAVA.defaultBlockState();
        states = new BlockState[] {air, Blocks.STONE.defaultBlockState(), water, lava, Blocks.COPPER_ORE.defaultBlockState(), Blocks.RAW_COPPER_BLOCK.defaultBlockState(), Blocks.GRANITE.defaultBlockState(),
            Blocks.DEEPSLATE_IRON_ORE.defaultBlockState(), null, null, water, lava, Blocks.RAW_IRON_BLOCK.defaultBlockState(), Blocks.TUFF.defaultBlockState()};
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
    /** 地形が構造物に合わせて変わる場所か。YUNG's API などの Mod は、公式とは別の一覧をここに足す */
    private static boolean structured(Beardifier beard) throws Exception {
        for (Field f : beards) { Object v = f.get(beard); if (v instanceof Iterator<?> i ? i.hasNext() : v instanceof Iterable<?> l && l.iterator().hasNext()) return true; }
        return false;
    }
    private static Object root(RandomState random) throws Exception { return fields(RandomState.class, PositionalRandomFactory.class).get(0).get(random); }
    private static long[] seed(XoroshiroRandomSource.XoroshiroPositionalRandomFactory r) throws Exception { List<Field> f = fields(XoroshiroRandomSource.XoroshiroPositionalRandomFactory.class, long.class); return new long[] {f.get(0).getLong(r), f.get(1).getLong(r)}; }
    private static boolean same(RandomState random) throws Exception {
        if (!(root(random) instanceof XoroshiroRandomSource.XoroshiroPositionalRandomFactory r)) return false;
        long[] s = seed(r);
        return init(s[0], s[1]) == null;
    }

    /** この生成器で何を使ってよいか。1つの生成器につき1回だけ調べる */
    private static int allowed(NoiseBasedChunkGenerator generator) {
        Integer known = KNOWN.get(generator);
        return known != null ? known : examine(generator);
    }
    private static synchronized int examine(NoiseBasedChunkGenerator generator) {
        Integer known = KNOWN.get(generator);
        if (known != null) return known;
        int r = 0;
        try {
            // 見張るクラスを先に読み込ませて、Mod が手を入れていないかを Patcher に調べさせる
            for (String n : System.getProperty("anyone.terrain.watch", "").split(",")) try { Class.forName(n, false, AnyoneTerrain.class.getClassLoader()); } catch (ClassNotFoundException | LinkageError e) { }
            String shape = touched("shape"), chain = touched("chain");
            // 一覧を足さずに計算だけを変える Mod は、使う場所を見分けられない
            if (shape == null && fields(Beardifier.class, Iterable.class).size() + fields(Beardifier.class, Iterator.class).size() == 2) shape = touched("beard");
            if (generator.getClass() == NoiseBasedChunkGenerator.class && !modLoaded("c2me")) {
                NoiseGeneratorSettings s = generator.generatorSettings().value();
                if (generator.stable(NoiseGeneratorSettings.OVERWORLD)) {
                    if (shape != null) say("mod,shape," + shape);
                    if (CHAIN && chain != null) say("mod,chain," + chain);
                    long h = new Walk().hash(new Object[] {s.noiseSettings(), s.defaultBlock(), s.defaultFluid(), s.noiseRouter(), s.seaLevel(), s.@AQUIFERS@(), s.@VEINS@(), s.getRandomSource()});
                    if (TRUST) say("settings," + Long.toHexString(h));
                    if (TRUST || EXPECTED.contains(" " + Long.toHexString(h) + " ")) { if (shape == null) r |= GPU_OK; } else say("custom," + Long.toHexString(h));
                }
                // Moonrise は段階の進め方が独自で、済ませた地表と洞窟をもう一度作ってしまう
                if (CHAIN && chain == null && !modLoaded("moonrise") && plain(generator, s)) r |= CHAIN_OK;
            }
        } catch (Throwable e) {
            say("custom," + e.toString().replace(',', ' '));
        }
        KNOWN.put(generator, r);
        return r;
    }
    /** 地表と洞窟を作る部品がすべて公式のものか。Mod の部品は、同時に動かしてよいか分からない */
    private static boolean plain(NoiseBasedChunkGenerator generator, NoiseGeneratorSettings s) {
        try {
            new Walk().hash(s.surfaceRule());
            for (Holder<Biome> biome : generator.getBiomeSource().possibleBiomes()) for (Holder<ConfiguredWorldCarver<?>> carver : generator.getBiomeGenerationSettings(biome).getCarvers(@CARVING@)) if (!ours(carver.value().worldCarver().getClass())) return false;
            return true;
        } catch (Walk.Foreign e) { return false; }
    }
    private static boolean ours(Class<?> c) {
        String n = c.getName();
        return n.indexOf('.') < 0 || n.startsWith("net.minecraft.");
    }
    /** その部分に手を入れている Mod の部品の名前。無ければ null。Patcher が書く */
    private static String touched(String part) { return System.getProperty("anyone.terrain.mod." + part); }
    private static boolean modLoaded(String id) {
        for (String[] api : new String[][] {{"net.fabricmc.loader.api.FabricLoader", "getInstance", "isModLoaded"}, {"net.minecraftforge.fml.ModList", "get", "isLoaded"}, {"net.neoforged.fml.ModList", "get", "isLoaded"}}) try {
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
            if (o instanceof Number || o instanceof Boolean || o instanceof String || o instanceof Character || o instanceof BlockState) return o.toString().hashCode();
            if (o instanceof Enum<?> e) return e.name().hashCode() * 31L + 3;
            Long known = seen.get(o);
            if (known != null) return known;
            seen.put(o, 11L);
            long h = 17;
            Class<?> c = o.getClass();
            if (o instanceof Holder<?> holder) h = hash(holder.value());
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
    static boolean fill(NoiseBasedChunkGenerator generator, Blender blender, StructureManager structures, RandomState random, ChunkAccess chunk, int minCell, int cells) {
        if (off) return false;
        try {
            if (minCell != -8 || cells != 48 || chunk.@MINY@() != -64 || chunk.getHeight() != 384 || blender != Blender.empty() || !generator.stable(NoiseGeneratorSettings.OVERWORLD) || (allowed(generator) & GPU_OK) == 0) return false;
            if (chunk instanceof ProtoChunk p && p.getBelowZeroRetrogen() != null) return false;
            if ((!ready || random != world) && !prepare(random)) return false;
            ChunkPos pos = chunk.getPos();
            Beardifier beard = Beardifier.forStructuresInChunk(structures, pos);
            if (structured(beard)) { left.incrementAndGet(); return false; }
            byte[][] b = BUF.get();
            take(@POSX@, @POSZ@, b[0], b[1]);
            int n = used.incrementAndGet();
            if (TRUST || matched.get() < FIRST || n % EVERY == 0) { b[2][0] = 1; return false; }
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
    static CompletableFuture<ChunkAccess> next(CompletableFuture<ChunkAccess> noise, NoiseBasedChunkGenerator generator, RandomState random, StructureManager structures, ChunkAccess chunk) {
        if (!(chunk instanceof ProtoChunk proto) || (allowed(generator) & CHAIN_OK) == 0 || proto.getBelowZeroRetrogen() != null || !(region(structures) instanceof WorldGenRegion region)) return noise;
        return noise.thenApplyAsync(done -> {
            generator.buildSurface(region, structures, random, done);
            proto.@SETSTATUS@(ChunkStatus.SURFACE);
            Blender.addAroundOldChunksCarvingMaskFilter(region, proto);
            generator.applyCarvers(region, region.getSeed(), random, region.getBiomeManager(), structures, done@CARVEARG@);
            proto.@SETSTATUS@(ChunkStatus.CARVERS);
            //@1.19 AHEAD.add(done);
            return done;
        }, Util.backgroundExecutor());
    }
    // 1.19 系は、地形の段階が終わると段階を必ず「地形まで」に書き戻すので、済ませた地表と洞窟をもう一度作ってしまう。2回目を飛ばす
    //@1.19 private static final java.util.Set<ChunkAccess> AHEAD = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    //@1.19 static boolean skipSurface(ChunkAccess chunk) { return AHEAD.contains(chunk); }
    //@1.19 static boolean skipCarvers(ChunkAccess chunk, GenerationStep.Carving step) { return step == GenerationStep.Carving.AIR && AHEAD.remove(chunk); }
    private static final boolean CHAIN = !Boolean.getBoolean("anyone.terrain.nochain");
    private static Object region(StructureManager structures) {
        try { return fields(StructureManager.class, LevelAccessor.class).get(0).get(structures); } catch (Throwable e) { return null; }
    }

    private static void write(ChunkAccess chunk, ChunkPos pos, byte[][] b) {
        Heightmap floor = chunk.getOrCreateHeightmapUnprimed(Heightmap.Types.OCEAN_FLOOR_WG), surface = chunk.getOrCreateHeightmapUnprimed(Heightmap.Types.WORLD_SURFACE_WG);
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        byte[] block = b[0];
        int bx = pos.getMinBlockX(), bz = pos.getMinBlockZ();
        for (int s = 23; s >= 0; s--) {
            int one = b[1][s];
            if (one == 0) continue;
            LevelChunkSection section = chunk.getSection(s);
            /* 公式と同じ順番で置く（鉱石などの登録順と、液体の更新順が同じになる） */
            for (int cx = 0; cx < 16; cx += 4) for (int cz = 0; cz < 16; cz += 4) for (int y = 15; y >= 0; y--) {
                int wy = s * 16 + y - 64;
                for (int x = cx; x < cx + 4; x++) for (int z = cz, i = s << 12 | y << 8 | x << 4 | cz; z < cz + 4; z++, i++) {
                    int v = one > 0 ? one : block[i];
                    if (v == 0) continue;
                    BlockState state = states[v];
                    section.setBlockState(x, y, z, state, false);
                    floor.update(x, wy, z, state);
                    surface.update(x, wy, z, state);
                    //@1.19 if ((v & 7) == 3) ((ProtoChunk) chunk).addLight(at.set(bx + x, wy, bz + z)); // 1.19 系は、光る物（溶岩）の場所を置く側が登録する
                    if ((v & 14) == 10) chunk.@MARK@(at.set(bx + x, wy, bz + z));
                }
            }
        }
    }

    /** 公式の計算が終わったところで呼ばれる。比べる番のチャンクなら、GPU の結果と突き合わせる */
    static void check(ChunkAccess chunk) {
        byte[][] b = BUF.get();
        if (b[2][0] == 0) return;
        b[2][0] = 0;
        int bad = 0;
        StringBuilder where = TRUST ? new StringBuilder() : null;
        for (int s = 0; s < 24; s++) {
            LevelChunkSection section = chunk.getSection(s);
            int one = b[1][s];
            for (int i = 0; i < 4096; i++) if (section.getBlockState(i >> 4 & 15, i >> 8, i & 15) != states[one >= 0 ? one : b[0][s << 12 | i]]) {
                bad++;
                if (TRUST && bad < 4) where.append(" y=").append(s * 16 - 64 + (i >> 8)).append(" i=").append(i & 255).append(' ').append(section.getBlockState(i >> 4 & 15, i >> 8, i & 15)).append("/").append(states[one >= 0 ? one : b[0][s << 12 | i]]);
            }
        }
        if (TRUST) {
            int n = matched.incrementAndGet(), all = differ.addAndGet(bad);
            if (bad > 0) say("where" + where);
            if (n % 100 == 0) say("checked," + n + "," + all);
        } else if (bad > ALLOW) stop("mismatch " + chunk.getPos().toString().replace(',', ' ') + " " + bad);
        else if (matched.incrementAndGet() == FIRST) say("on," + info());
        if (bad > 0) say("diff," + bad + "," + @BADX@ + "," + @BADZ@);
    }
}
