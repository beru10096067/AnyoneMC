package tinymemo;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2DoubleMap;
import it.unimi.dsi.fastutil.objects.Object2DoubleOpenHashMap;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.NonNullList;
import net.minecraft.core.SectionPos;
//#if >=1.18
import net.minecraft.core.registries.Registries;
//#endif
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
//#if >=26.1
import net.minecraft.world.entity.EntityFluidInteraction;
//#endif
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
//#if >=1.21.5
import net.minecraft.world.entity.EntityEquipment;
//#endif
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.goal.GoalSelector;
import net.minecraft.world.entity.ai.goal.WrappedGoal;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiRecord;
import net.minecraft.world.entity.ai.village.poi.PoiSection;
import net.minecraft.world.entity.ai.village.poi.PoiType;
//#if >=1.21.2
import net.minecraft.world.entity.vehicle.AbstractMinecart;
//#endif
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.level.ChunkPos;
//#if >=1.18
import net.minecraft.world.level.CollisionGetter;
//#endif
import net.minecraft.world.level.Level;
//#if >=1.17
import net.minecraft.world.level.LevelHeightAccessor;
//#endif
//#if >=1.18
import net.minecraft.world.level.LocalMobCapCalculator;
//#endif
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.entity.Hopper;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.tags.TagKey;
//#if >=1.19.3
import net.minecraft.util.AbortableIterationConsumer;
//#endif
//#if >=1.17
import net.minecraft.world.level.entity.EntitySection;
import net.minecraft.world.level.entity.EntitySectionStorage;
//#endif
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * 書き換えたサーバーのメソッドから呼ばれる。前回の結果と「使った区画の変更番号」を覚え、番号が同じ間だけ使い回す。
 * どれも 1024 回に1回は元の計算もして比べ、食い違えばその省略を止める。
 */
public final class Memo {
    private static final boolean VERIFY = Boolean.getBoolean("tiny.memo.verify");
    private static final int SAMPLE = VERIFY ? 0 : 1023;
    static final int FLUID = 0, COLLIDE = 1, ENTITIES = 2, BLOCK_ENTITY = 3, POI = 4, SPAWN = 5,
        TICK = 6, CHUNKS = 7, BRAIN = 8, GOALS = 9, EQUIP = 10, WALL = 11,
        WALLS = 12, ATTR = 13, BOXES = 14, ITEMS = 15, INSIDE = 16, KINDS = 17;
    private static final String[] NAMES = {"fluid", "collide", "entities", "blockentity", "poi", "spawn",
        "tick", "chunks", "brain", "goals", "equip", "wall", "walls", "attr", "boxes", "items", "inside"};
    private static final long[] hits = new long[KINDS], calls = new long[KINDS];
    private static final int[] wrong = new int[KINDS];

    /** チャンクの読み込み状態が変わるたびに増える */
    private static int epoch;
    private static Thread server;

    static {
        if (VERIFY) Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            // 終了時には Mod が差し替えた System.out が閉じていることがある
            PrintStream out = new PrintStream(new FileOutputStream(FileDescriptor.out), true);
            for (int i = 0; i < KINDS; i++) out.println("[App] memo: " + NAMES[i] + " 省略 " + hits[i] + "/" + calls[i] + " 食い違い " + wrong[i]);
        }));
    }

    public static void serverThread() { server = Thread.currentThread(); }
    public static void chunkLoaded() { epoch++; }

    static boolean onServer() { return Thread.currentThread() == server; }

    /** 省略できる場面で呼ぶ。true なら今回は元の計算もして比べる */
    static boolean sample(int i) { return (hits[i]++ & SAMPLE) == 0; }

    static void mismatch(int i, Object where) {
        if (!VERIFY) {
            switch (i) {
                case FLUID -> On.fluid = false;
                case COLLIDE -> On.collide = false;
                case ENTITIES -> On.entities = false;
                case BLOCK_ENTITY -> On.blockEntity = false;
                case POI -> On.poi = false;
                case SPAWN -> On.spawn = false;
                case TICK -> On.tick = false;
                case CHUNKS -> On.chunks = false;
                case BRAIN -> On.brain = false;
                case GOALS -> On.goals = false;
                case EQUIP -> On.equip = false;
                case WALL -> On.wall = false;
                case WALLS -> On.walls = false;
                case ATTR -> On.attr = false;
                case BOXES -> On.boxes = false;
                case ITEMS -> On.items = false;
                default -> On.inside = false;
            }
        }
        if (wrong[i]++ < 5) System.out.println("[App] memo: " + NAMES[i] + " が元の計算と食い違ったため" + (VERIFY ? "記録" : "停止") + " " + where);
    }

    // ---- 区画の変更番号 ----

    /** 空気しかないか。1.17 までは、空の区画そのものがない（null）こともある */
    static boolean empty(LevelChunkSection s) {
//#if <1.18
        return s == null || s.isEmpty();
//#else
        return s.hasOnlyAir();
//#endif
    }

    /** 一番下の区画の番号 */
    static int bottom(LevelChunk c) {
//#if <1.17
        return 0;
//#else
        return c.getMinSection();
//#endif
    }

    /** 条件に合うブロックがありうるか */
    static boolean has(LevelChunkSection s, Predicate<BlockState> what) {
//#if <1.16
        for (int i = 0; i < 4096; i++) if (what.test(s.getBlockState(i & 15, i >> 8, i >> 4 & 15))) return true;
        return false;
//#else
        return s.getStates().maybeHas(what);
//#endif
    }

    static int version(LevelChunkSection s) { return ((Count) s.getStates()).tiny$get(); }

    static final class OfSection {
        private int fluidAt = -1, plainAt = -1, wideAt = -1;
        private boolean fluid, plain, wide;
        /** ランダムtickの一覧（Ticks）と、その中での区画の番号 */
        Ticks ticks;
        int index;

        static OfSection of(LevelChunkSection s) {
            Slot slot = (Slot) s;
            OfSection o = (OfSection) slot.tiny$get();
            if (o == null) slot.tiny$set(o = new OfSection());
            return o;
        }
        /** 液体が1つでもありうるか */
        boolean fluid(LevelChunkSection s) {
            int v = version(s);
            if (v != fluidAt) {
                fluid = has(s, b -> !b.getFluidState().isEmpty());
                fluidAt = v;
            }
            return fluid;
        }
        /** どのブロックの当たり判定も、置かれた状態だけで決まるか */
        boolean plain(LevelChunkSection s) {
            int v = version(s);
            if (v != plainAt) {
                plain = !has(s, b -> !fixedShape(b));
                plainAt = v;
            }
            return plain;
        }
        /** 隣のマスまではみ出す形がありうるか */
        boolean wide(LevelChunkSection s) {
            int v = version(s);
            if (v != wideAt) {
                wide = has(s, Walls::wide);
                wideAt = v;
            }
            return wide;
        }
    }

    /** 確かめる条件。満たさないマスがあれば、その範囲は覚えない */
    private static final int NO_FLUID = 0, FIXED_SHAPE = 1, AIR = 2;

    private static boolean ok(int what, BlockState b) {
        return switch (what) {
            case NO_FLUID -> b.getFluidState().isEmpty();
            case FIXED_SHAPE -> fixedShape(b);
            default -> b.isAir();
        };
    }

    static class Stamp {
        private static final int MAX = 8;
        private int at = -1, n;
        /** 区画の中身（変更番号を持つもの）をじかに持ち、メモリをたどる回数を減らす */
        private final Count[] sections = new Count[MAX];
        private final int[] versions = new int[MAX];
        private int x0, y0, z0, x1, y1, z1;
        /** 触れている区画のどこでも条件を満たす。区画をまたがない限り、動いても調べ直さなくてよい */
        private boolean everywhere;

        boolean fresh() {
            if (at != epoch) return false;
            for (int i = 0; i < n; i++) if (sections[i].tiny$get() != versions[i]) return false;
            return true;
        }

        /** 前に確かめた範囲か、その区画の中なら true */
        boolean holds(int a, int b, int c, int d, int e, int f) {
            if (a == x0 && b == y0 && c == z0 && d == x1 && e == y1 && f == z1) return fresh();
            return everywhere && a >> 4 == x0 >> 4 && b >> 4 == y0 >> 4 && c >> 4 == z0 >> 4 && d >> 4 == x1 >> 4 && e >> 4 == y1 >> 4 && f >> 4 == z1 >> 4 && fresh();
        }

        /** 範囲内（両端を含む）がすべて条件 what を満たせば番号を控えて true */
        boolean record(Level l, int x0, int y0, int z0, int x1, int y1, int z1, int what) {
            at = -1;
            n = 0;
            everywhere = true;
            this.x0 = x0; this.y0 = y0; this.z0 = z0; this.x1 = x1; this.y1 = y1; this.z1 = z1;
            if (x1 - x0 > 15 || y1 - y0 > 15 || z1 - z0 > 15) return false;
            for (int cx = x0 >> 4; cx <= x1 >> 4; cx++) for (int cz = z0 >> 4; cz <= z1 >> 4; cz++) {
                LevelChunk c = l.getChunkSource().getChunkNow(cx, cz);
                if (c == null) return false;
                LevelChunkSection[] all = c.getSections();
                int min = bottom(c);
                for (int sy = y0 >> 4; sy <= y1 >> 4; sy++) {
                    if (sy < min || sy - min >= all.length) continue;
                    LevelChunkSection s = all[sy - min];
//#if <1.18
                    if (s == null) continue; // 空気だけ。区画ができると epoch が進む
//#endif
                    sections[n] = (Count) s.getStates();
                    versions[n++] = version(s);
                    OfSection known = OfSection.of(s);
                    if (what == NO_FLUID ? !known.fluid(s) : what == FIXED_SHAPE ? known.plain(s) : empty(s)) continue;
                    everywhere = false;
                    for (int y = Math.max(y0, sy << 4); y <= Math.min(y1, (sy << 4) + 15); y++)
                        for (int z = Math.max(z0, cz << 4); z <= Math.min(z1, (cz << 4) + 15); z++)
                            for (int x = Math.max(x0, cx << 4); x <= Math.min(x1, (cx << 4) + 15); x++)
                                if (!ok(what, s.getBlockState(x & 15, y & 15, z & 15))) return false;
                }
            }
            at = epoch;
            return true;
        }
    }

    static final class OfEntity {
        final Dry dry = new Dry();
        /** 目の高さの、空気しかない範囲 */
        final Stamp eyes = new Stamp();
//#if >=1.16
        final Bare bare = new Bare();
//#endif
//#if >=1.18
        /** いる区画の箱の並びと、その中での番号 */
        Boxes boxes;
        int index;
//#endif
        Move last = new Move(), older = new Move();
        /** 比べる回だけ入る、計算前の液体の高さ */
        Object2DoubleMap<?> before;
        boolean checking;
//#if >=1.21.5
        /** 体のまわりの、空気しかない範囲 */
        final Stamp body = new Stamp();
        /** 触れているブロックが無いと分かった直後。集めた効果も無い */
        boolean clean;
//#endif

        static OfEntity of(Entity e) {
            Slot slot = (Slot) e;
            OfEntity o = (OfEntity) slot.tiny$get();
            if (o == null) slot.tiny$set(o = new OfEntity());
            return o;
        }
    }

    private static int floor(double d) { return (int) Math.floor(d); }

    // ---- 水・溶岩：触れている範囲に液体が無ければ、調べ直さない ----

    static final class Dry extends Stamp {
        boolean is(Level l, AABB b) {
            // 範囲の取り方は元の計算と同じ（0.001 縮めた箱）
            int a = floor(b.minX + .001), c = floor(b.minY + .001), d = floor(b.minZ + .001);
            int e = (int) Math.ceil(b.maxX - .001) - 1, f = (int) Math.ceil(b.maxY - .001) - 1, g = (int) Math.ceil(b.maxZ - .001) - 1;
            return holds(a, c, d, e, f, g) || record(l, a, c, d, e, f, g, NO_FLUID);
        }
    }

//#if >=26.1
    /** 元の計算が、流れを調べる1マス外側まで含めて「液体がありうるか」を見る所。触れる範囲に無ければ、元の計算も何も見つけずに終わる */
    public static boolean fluidNear(Level l, int a, int b, int c, int d, int e, int f, Entity who) {
        if (On.fluid && onServer()) {
            calls[FLUID]++;
            Stamp s = OfEntity.of(who).dry;
            if (s.holds(a + 1, b, c + 1, d - 1, e, f - 1) || s.record(l, a + 1, b, c + 1, d - 1, e, f - 1, NO_FLUID)) {
                if (!sample(FLUID)) return false;
                for (BlockPos p : BlockPos.betweenClosed(a + 1, b, c + 1, d - 1, e, f - 1)) if (!l.getFluidState(p).isEmpty()) {
                    mismatch(FLUID, p);
                    break;
                }
            }
        }
        return EntityFluidInteraction.hasFluidAndLoaded(l, a, b, c, d, e, f);
    }
//#else
    public static boolean dry(Entity e, Object2DoubleMap<?> heights) {
        if (!On.fluid || !onServer()) return false;
        calls[FLUID]++;
        OfEntity o = OfEntity.of(e);
        o.before = null;
        if (!o.dry.is(e.level(), e.getBoundingBox())) return false;
        if (!sample(FLUID)) return true;
        o.before = copy(heights);
        return false;
    }

    /** Vanilla と Fabric。水と溶岩で1回ずつ呼ばれ、元の計算は、液体が無ければ高さ 0 を入れて false を返す */
    public static boolean dry(Entity e, Object tag) {
        if (!On.fluid || !onServer()) return false;
        calls[FLUID]++;
        OfEntity o = OfEntity.of(e);
        o.checking = false;
        if (!o.dry.is(e.level(), e.getBoundingBox())) return false;
        if (sample(FLUID)) {
            o.checking = true;
            return false;
        }
//#if <1.16
        e.waterHeight = 0;
//#else
        e.fluidHeight.put((TagKey<Fluid>) tag, 0.0);
//#endif
        return true;
    }

    public static void dryCheck(boolean in, Entity e) {
        if (!On.fluid || !onServer()) return;
        OfEntity o = OfEntity.of(e);
        if (o.checking && in) mismatch(FLUID, e);
        o.checking = false;
    }

    private static <K> Object2DoubleMap<K> copy(Object2DoubleMap<K> m) { return new Object2DoubleOpenHashMap<>(m); }

    public static void dryCheck(Entity e, Object2DoubleMap<?> heights) {
        if (!On.fluid || !onServer()) return;
        OfEntity o = OfEntity.of(e);
        if (o.before != null && !o.before.equals(heights)) mismatch(FLUID, e);
        o.before = null;
    }
//#endif

    // ---- 壁や床：同じ場所から同じ向きに動こうとして、まわりのブロックも同じなら、前回の結果を使う ----

    static final class Move extends Stamp {
        double x, y, z;
        AABB box;
        Vec3 result;
//#if <1.18
        /** 登れる段差。地面にいなければ -1 */
        float up;
//#endif

        boolean same(Vec3 m, AABB b) { return box != null && m.x == x && m.y == y && m.z == z && (b == box || b.equals(box)); }

        void start(Vec3 m, AABB b) {
            result = null;
            x = m.x; y = m.y; z = m.z;
            box = b;
        }

        boolean record(Level l) {
            result = null;
            AABB b = box.expandTowards(x, y, z);
//#if <1.18
            if (up != 0) b = b.expandTowards(0, Math.abs(up), 0);
//#endif
            return record(l, floor(b.minX - 1e-7) - 1, floor(b.minY - 1e-7) - 1, floor(b.minZ - 1e-7) - 1,
                floor(b.maxX + 1e-7) + 1, floor(b.maxY + 1e-7) + 1, floor(b.maxZ + 1e-7) + 1, FIXED_SHAPE);
        }
    }

    private static Move recording;
    private static Vec3 expected;
    private static int expectedBy;

//#if <1.18
    /** Entity.collide の代わり。近くに当たり判定のあるエンティティがいたり、ワールドの端に近ければ null（元の計算に任せる） */
    public static Vec3 collide(Entity e, Vec3 m) {
        if (!On.collide || !On.entities || !onServer()) return null;
        recording = null;
        expected = null;
        calls[COLLIDE]++;
        if (m.lengthSqr() == 0.0) return m;
        Level l = e.level();
        AABB box = e.getBoundingBox(), all = box.expandTowards(m);
        if (!inBorder(l, all) || PICKY.get(e.getClass()) || !noneSolid(l, all)) return null;
        float up = e.onGround || m.y < 0 ? e.maxUpStep : 0;
        OfEntity o = OfEntity.of(e);
        boolean ground = e.onGround;
        Move t = o.last.same(m, box) && o.last.up == (ground ? up : -up) ? o.last : o.older.same(m, box) && o.older.up == (ground ? up : -up) ? o.older : null;
        if (t == null) {
            t = o.older;
            o.older = o.last;
            o.last = t;
            t.start(m, box);
            t.up = ground ? up : -up;
            return walk(e, m, box, l, up);
        }
        if (t.result != null && t.fresh()) {
            if (!sample(COLLIDE)) return t.result;
            expected = t.result;
            expectedBy = COLLIDE;
            return null;
        }
        if (!special(e) && t.record(l)) recording = t;
        return walk(e, m, box, l, up);
    }

    private static Vec3 walk(Entity e, Vec3 m, AABB box, Level l, float up) {
        Vec3 r = Walls.walk(l, e, m, box, up);
        if (r == null) return null;
        if (sample(COLLIDE)) {
            expected = r;
            expectedBy = COLLIDE;
            return null;
        }
        if (recording != null) recording.result = r;
        recording = null;
        return r;
    }

    /** ワールドの端から1マス以上内側か */
    private static boolean inBorder(Level l, AABB b) {
        net.minecraft.world.level.border.WorldBorder w = l.getWorldBorder();
        return b.minX - 2 > w.getMinX() && b.maxX + 2 < w.getMaxX() && b.minZ - 2 > w.getMinZ() && b.maxZ + 2 < w.getMaxZ();
    }

    private static boolean freeAnswer, freeChecking, freeExpected;

    /** そこに何もないかが、元の計算をしなくても分かるか。答えは freeAnswer */
    public static boolean freeKnown(Object g, Entity e, AABB box) {
        if (!On.walls || !On.entities || !(g instanceof Level l) || !onServer()) return false;
        calls[WALLS]++;
        if (e != null && !inBorder(l, e.getBoundingBox())) return false;
        int any = Walls.any(l, e, box);
        if (any < 0 || any == 0 && (e != null && PICKY.get(e.getClass()) || !noneSolid(l, box))) return false;
        freeAnswer = any == 0;
        if (!sample(WALLS)) return true;
        freeChecking = true;
        freeExpected = freeAnswer;
        return false;
    }

    public static boolean freeAnswer() { return freeAnswer; }

    public static void freeCheck(boolean r) {
        if (!freeChecking || !onServer()) return;
        freeChecking = false;
        if (r != freeExpected) mismatch(WALLS, r);
    }
//#else
    public static Vec3 move(Entity e, Vec3 m, AABB box, Level l, List<VoxelShape> others) {
        if (!On.collide || !onServer()) return null;
        recording = null;
        expected = null;
        if (e == null || !others.isEmpty()) return null;
        calls[COLLIDE]++;
        if (l.getWorldBorder().isInsideCloseToBorder(e, box.expandTowards(m))) return null;
        OfEntity o = OfEntity.of(e);
        Move t = o.last.same(m, box) ? o.last : o.older.same(m, box) ? o.older : null;
        if (t == null) {
            // 2回続けて同じ動きになってから控える。動き回るものには余計な仕事をしない
            t = o.older;
            o.older = o.last;
            o.last = t;
            t.start(m, box);
            return walls(e, m, box, l);
        }
        if (t.result != null && t.fresh()) {
            if (!sample(COLLIDE)) return t.result;
            expected = t.result;
            expectedBy = COLLIDE;
            return null;
        }
        if (!special(e) && t.record(l)) recording = t;
        return walls(e, m, box, l);
    }

    private static Vec3 walls(Entity e, Vec3 m, AABB box, Level l) {
        if (!On.walls) return null;
        calls[WALLS]++;
        Vec3 r = Walls.move(l, e, m, box);
        if (r == null) return null;
        if (sample(WALLS)) {
            expected = r;
            expectedBy = WALLS;
            return null;
        }
        if (recording != null) recording.result = r;
        recording = null;
        return r;
    }

    public static Iterable<VoxelShape> blocks(CollisionGetter g, Entity e, AABB box) {
        if (!On.walls || !(g instanceof Level l) || !onServer()) return g.getBlockCollisions(e, box);
        calls[WALLS]++;
        int any = Walls.any(l, e, box);
        if (any < 0) return g.getBlockCollisions(e, box);
        if (sample(WALLS)) {
            var original = g.getBlockCollisions(e, box);
            if (original.iterator().hasNext() != any > 0) mismatch(WALLS, box);
            return original;
        }
        return any > 0 ? Arrays.asList(Shapes.block()) : java.util.Collections.emptyList();
    }

    private static Optional<BlockPos> expectedSupport;

    public static Optional<BlockPos> support(CollisionGetter g, Entity e, AABB box) {
        if (!On.walls || !(g instanceof Level l) || !onServer()) return null;
        calls[WALLS]++;
        Optional<BlockPos> r = Walls.support(l, e, box);
        if (r == null || !sample(WALLS)) return r;
        expectedSupport = r;
        return null;
    }

    public static void supported(Optional<BlockPos> r) {
        if (expectedSupport == null || !onServer()) return;
        if (!expectedSupport.equals(r)) mismatch(WALLS, expectedSupport + " / " + r);
        expectedSupport = null;
    }
//#endif

    /** 当たり判定の見え方が、ほかと違うエンティティ（液体の上を歩くもの、坂のレールを避けるトロッコ） */
    static boolean special(Entity e) {
//#if >=1.21.2
        if (e instanceof AbstractMinecart) return true;
//#endif
//#if <1.16
        return false;
//#else
        return STANDS_ON_FLUID.get(e.getClass());
//#endif
    }

    public static void moved(Vec3 result) {
        if (!On.collide || !onServer()) return;
        if (expected != null && !expected.equals(result)) mismatch(expectedBy, expected + " / " + result);
        if (recording != null) recording.result = result;
        recording = null;
        expected = null;
    }

    static boolean fixedShape(BlockState s) {
        Block b = s.getBlock();
//#if <1.17
        // 竹のように、場所ごとに少しずれて立つもの。1.17 からは hasDynamicShape で分かる
        if (b.getOffsetType() != Block.OffsetType.NONE && !s.getCollisionShape(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty()) return false;
//#endif
        return !b.hasDynamicShape() && VANILLA_SHAPE.get(b.getClass());
    }

    // ---- 押し合い：近くに当たり判定のあるエンティティ（ボートなど）がいなければ、探さない ----

//#if >=1.18
    public static List<VoxelShape> noneSolid(Level l, Entity e, AABB box) {
        if (!On.entities || !onServer()) return l.getEntityCollisions(e, box);
        calls[ENTITIES]++;
        if (PICKY.get(e.getClass()) || !((Accessors.Entities) l).tiny$whole() || !noneSolid(l, box)) return l.getEntityCollisions(e, box);
        if (!sample(ENTITIES)) return java.util.Collections.emptyList();
        List<VoxelShape> r = l.getEntityCollisions(e, box);
        if (!r.isEmpty()) mismatch(ENTITIES, e);
        return r;
    }

//#endif
//#if <1.17
    private static boolean noneSolid(Level l, AABB b) {
        // 元の検索は、区画を2つ分はみ出す所まで見る
        int x0 = floor(b.minX - 2.1) >> 4, x1 = floor(b.maxX + 2.1) >> 4, z0 = floor(b.minZ - 2.1) >> 4, z1 = floor(b.maxZ + 2.1) >> 4;
        int y0 = Math.min(Math.max(floor(b.minY - 2.1) >> 4, 0), 15), y1 = Math.min(Math.max(floor(b.maxY + 2.1) >> 4, 0), 15);
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) {
            LevelChunk c = l.getChunkSource().getChunkNow(x, z);
            if (c == null) return false;
            Object[] all = c.getEntitySections();
            for (int y = y0; y <= y1; y++) if (((Count) all[y]).tiny$get() > 0) return false;
        }
        return true;
    }

//#else
    private static boolean noneSolid(Level l, AABB b) {
        if (!(((Accessors.Entities) l).tiny$entities() instanceof Accessors.Sections g)) return false;
        EntitySectionStorage<?> all = (EntitySectionStorage<?>) g.tiny$sections();
        // 元の検索と同じく、区画をまたいではみ出す分（横2・下4）まで見る
        int x0 = floor(b.minX - 2.1) >> 4, x1 = floor(b.maxX + 2.1) >> 4, z0 = floor(b.minZ - 2.1) >> 4, z1 = floor(b.maxZ + 2.1) >> 4;
        int y0 = floor(b.minY - 4.1) >> 4, y1 = floor(b.maxY + .1) >> 4;
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) for (int y = y0; y <= y1; y++) {
            EntitySection<?> s = all.getSection(SectionPos.asLong(x, y, z));
            if (s != null && ((Count) s).tiny$get() > 0) return false;
        }
        return true;
    }

//#endif
    public static void added(Count section, Object e) { if (SOLID.get(e.getClass())) section.tiny$set(section.tiny$get() + 1); }
    public static void removed(boolean done, Count section, Object e) { if (done && SOLID.get(e.getClass())) section.tiny$set(section.tiny$get() - 1); }

//#if >=1.18
    // ---- 近くのエンティティ探し：区画ごとに当たり判定の箱を並べて持ち、重ならない相手のデータには触らない ----

    public static void boxed(Entity e) {
        OfEntity o = (OfEntity) ((Slot) e).tiny$get();
        if (o != null && o.boxes != null) o.boxes.put(o.index, e.bb);
    }

    private static Boxes boxes(EntitySection<?> s) {
        Slot slot = (Slot) s;
        Boxes b = (Boxes) slot.tiny$get();
        if (b == null) slot.tiny$set(b = new Boxes());
        return b;
    }

    public static void boxAdded(EntitySection<?> s, Object e) { boxes(s).add((Entity) e); }
    public static void boxRemoved(boolean done, EntitySection<?> s, Object e) { if (done) boxes(s).remove((Entity) e); }

    private static Boxes near(EntitySection<?> s, AABB q) {
        if (!On.boxes || !onServer()) return null;
        Boxes b = boxes(s);
        if (sample(BOXES) && !b.right(s, q)) {
            mismatch(BOXES, q);
            return null;
        }
        return b;
    }

//#if >=1.19.3
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static AbortableIterationConsumer.Continuation near(EntitySection<?> s, AABB q, AbortableIterationConsumer then) {
        Boxes b = near(s, q);
        return b == null ? null : b.near(q, then);
    }
//#else
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static boolean near(EntitySection<?> s, AABB q, Consumer then) {
        Boxes b = near(s, q);
        if (b != null) b.near(q, then);
        return b != null;
    }
//#endif

    // ---- ホッパー：吸い込む範囲に何もいなければ、アイテムを探さない ----

//#if <1.20.5
    private static final AABB suck = Hopper.SUCK.bounds();
    private static boolean otherSuck(Hopper h) { return h.getSuckShape() != Hopper.SUCK; }
//#else
    private static final AABB suck = Hopper.SUCK_AABB;
    private static boolean otherSuck(Hopper h) { return h.getSuckAabb() != Hopper.SUCK_AABB; }
//#endif
    private static boolean itemsChecking;

    public static boolean noItems(Level l, Hopper h) {
        if (!On.items || !onServer() || otherSuck(h) || !(((Accessors.Entities) l).tiny$entities() instanceof Accessors.Sections g)) return false;
        calls[ITEMS]++;
        double x = h.getLevelX() - .5, y = h.getLevelY() - .5, z = h.getLevelZ() - .5;
        AABB q = suck.move(x, y, z);
        EntitySectionStorage<?> all = (EntitySectionStorage<?>) g.tiny$sections();
        int x0 = floor(q.minX - 2.1) >> 4, x1 = floor(q.maxX + 2.1) >> 4, z0 = floor(q.minZ - 2.1) >> 4, z1 = floor(q.maxZ + 2.1) >> 4;
        int y0 = floor(q.minY - 4.1) >> 4, y1 = floor(q.maxY + .1) >> 4;
        for (int a = x0; a <= x1; a++) for (int c = z0; c <= z1; c++) for (int b = y0; b <= y1; b++) {
            EntitySection<?> s = all.getSection(SectionPos.asLong(a, b, c));
            if (s != null && boxes(s).any(q)) return false;
        }
        if (!sample(ITEMS)) return true;
        itemsChecking = true;
        return false;
    }

    public static void items(List<?> found) {
        if (!itemsChecking || !onServer()) return;
        itemsChecking = false;
        if (!found.isEmpty()) mismatch(ITEMS, found);
    }

//#endif
//#if >=1.17
    // ---- かまどなど：足元のブロックが変わっていなければ、確認し直さない ----

    static final class OfBlockEntity {
        LevelChunkSection section;
        int version;
        BlockState state, valid;
    }

    public static boolean tickerValid(BlockEntityType<?> type, BlockState s, Object ticker) {
        if (!On.blockEntity || !onServer()) return type.isValid(s);
        OfBlockEntity o = (OfBlockEntity) ((Slot) ticker).tiny$get();
        if (o != null && o.valid == s) return true;
        boolean r = type.isValid(s);
        if (o != null) o.valid = r ? s : null;
        return r;
    }

    public static BlockState tickerState(LevelChunk c, BlockPos p, Object ticker) {
        if (!On.blockEntity || !onServer()) return c.getBlockState(p);
        calls[BLOCK_ENTITY]++;
        OfBlockEntity o = (OfBlockEntity) ((Slot) ticker).tiny$get();
        if (o != null && version(o.section) == o.version) {
            if (sample(BLOCK_ENTITY) && c.getBlockState(p) != o.state) {
                mismatch(BLOCK_ENTITY, p);
                return c.getBlockState(p);
            }
            return o.state;
        }
        BlockState s = c.getBlockState(p);
        int i = c.getSectionIndex(p.getY());
        LevelChunkSection[] all = c.getSections();
        if (i >= 0 && i < all.length) {
            if (o == null) ((Slot) ticker).tiny$set(o = new OfBlockEntity());
            o.section = all[i];
            o.version = version(all[i]);
            o.state = s;
        }
        return s;
    }

    // ---- 村人の探し物：チャンクごとの空でない区画の一覧を覚える ----

    @SuppressWarnings("unchecked")
    private static Long2ObjectOpenHashMap<Object[]> columns(Object storage) {
        Slot slot = (Slot) storage;
        var m = (Long2ObjectOpenHashMap<Object[]>) slot.tiny$get();
        if (m == null) slot.tiny$set(m = new Long2ObjectOpenHashMap<>());
        return m;
    }

    public static Object poiPut(Long2ObjectMap<Object> m, long section, Object v, Object storage) {
        Object old = m.put(section, v);
        columns(storage).remove(ChunkPos.asLong(SectionPos.x(section), SectionPos.z(section)));
        return old;
    }

    public static Object poiRemove(Long2ObjectMap<Object> m, long section, Object storage) {
        columns(storage).remove(ChunkPos.asLong(SectionPos.x(section), SectionPos.z(section)));
        return m.remove(section);
    }

    private static Object[] column(Accessors.Poi s, ChunkPos c) {
        LevelHeightAccessor h = (LevelHeightAccessor) s.tiny$height();
        List<Object> l = new ArrayList<>();
        for (int y = h.getMinSection(); y < h.getMaxSection(); y++) s.tiny$load(SectionPos.asLong(c.x, y, c.z)).ifPresent(l::add);
        return l.toArray();
    }

    public static Stream<PoiRecord> poiInChunk(PoiManager manager, Predicate<Holder<PoiType>> type, ChunkPos c, PoiManager.Occupancy occupancy) {
        if (!On.poi || !onServer()) return null;
        calls[POI]++;
        var columns = columns(manager);
        long key = c.toLong();
        Object[] known = columns.get(key);
        if (known == null) columns.put(key, known = column((Accessors.Poi) manager, c));
        else if (sample(POI) && !Arrays.equals(known, column((Accessors.Poi) manager, c))) {
            mismatch(POI, c);
            return null;
        }
        return known.length == 0 ? Stream.empty() : Arrays.stream(known).flatMap(s -> ((PoiSection) s).getRecords(type, occupancy));
    }

//#endif
//#if >=1.18
    // ---- 自然発生の数え上げ：1回の数え上げの中で、同じチャンクを探し直さない ----

    /** 読み込み済みのチャンク。読み込みの段階が変わるまで（holdersChanged）、tick をまたいで使える */
    private static final class OfSpawn {
        final long[] keys = new long[1024];
        final LevelChunk[] chunks = new LevelChunk[1024];
        int at;
    }

    private static int holders;
    private static OfSpawn spawning;

    public static void holdersChanged() { holders++; }

    public static void spawnReset(LocalMobCapCalculator calculator) {
        if (!onServer()) return;
        Slot level = (Slot) calculator.chunkMap;
        spawning = (OfSpawn) level.tiny$get();
        if (spawning == null) level.tiny$set(spawning = new OfSpawn());
        if (spawning.at != holders) Arrays.fill(spawning.chunks, null);
        spawning.at = holders;
    }

//#endif
    private static int place(long key) { return (int) (key & 31 | (key >> 32 & 31) << 5); }
//#if >=1.18

    public static void spawnChunk(NaturalSpawner.ChunkGetter g, long key, Consumer<LevelChunk> then) {
        if (!On.spawn || !onServer()) {
            g.query(key, then);
            return;
        }
        calls[SPAWN]++;
        int i = place(key);
        OfSpawn s = spawning;
        LevelChunk c = s.chunks[i];
        if (c != null && s.keys[i] == key) {
            if (sample(SPAWN)) {
                LevelChunk[] found = new LevelChunk[1];
                g.query(key, x -> found[0] = x);
                if (found[0] != c) mismatch(SPAWN, key);
            }
            then.accept(c);
            return;
        }
        g.query(key, x -> {
            s.chunks[i] = x;
            s.keys[i] = key;
            then.accept(x);
        });
    }

//#if <26.3
    /** 湧く数を費用で抑える種類（ソウルサンドの谷のガストなど）。ほかの種類では、足元のバイオームを調べても使わない */
    private static Object costsOf;
    private static final Set<EntityType<?>> costly = new HashSet<>();
    private static Biome free;

    public static Biome spawnBiome(BlockPos p, ChunkAccess c, Entity e) {
        if (On.spawn && onServer()) {
            var all = e.level().registryAccess();
            if (all != costsOf) {
                costsOf = all;
                costly.clear();
                free = null;
                for (Biome b : all.registryOrThrow(Registries.BIOME)) {
                    var costs = b.getMobSettings().mobSpawnCosts.keySet();
                    costly.addAll(costs);
                    if (costs.isEmpty()) free = b;
                }
            }
            if (free != null && !costly.contains(e.getType())) return free;
        }
        return NaturalSpawner.getRoughBiome(p, c);
    }
//#endif

//#endif
    // ---- チャンク探し：元の4つ分の覚えを、広げて使う。忘れる時も元と同じ ----

    static final class OfChunks {
        final long[] keys = new long[1024];
        final int[] at = new int[1024];
        final LevelChunk[] chunks = new LevelChunk[1024];
        int now = 1;
        LevelChunk expected;
    }

    public static void chunksCleared(Object source) {
        OfChunks o = (OfChunks) ((Slot) source).tiny$get();
        if (o == null) ((Slot) source).tiny$set(new OfChunks());
        else o.now++;
    }

    public static LevelChunk chunk(ServerChunkCache source, int x, int z, ChunkStatus status) {
        if (status != ChunkStatus.FULL || !On.chunks || Thread.currentThread() != source.mainThread) return null;
        OfChunks o = (OfChunks) ((Slot) source).tiny$get();
        if (o == null) return null;
        long key = ChunkPos.asLong(x, z);
        int i = place(key);
        if (o.keys[i] != key || o.at[i] != o.now) return null;
        if (!sample(CHUNKS)) return o.chunks[i];
        o.expected = o.chunks[i];
        return null;
    }

    private static boolean loadedChecking;

    /** 読み込み済みと分かっているチャンクなら true */
    public static boolean loaded(ServerChunkCache source, int x, int z) {
        if (loadedChecking || !On.chunks || Thread.currentThread() != source.mainThread) return false;
        OfChunks o = (OfChunks) ((Slot) source).tiny$get();
        if (o == null) return false;
        long key = ChunkPos.asLong(x, z);
        int i = place(key);
        if (o.keys[i] != key || o.at[i] != o.now) return false;
        if (sample(CHUNKS)) {
            loadedChecking = true;
            boolean r = source.hasChunk(x, z);
            loadedChecking = false;
            if (!r) mismatch(CHUNKS, key);
            return r;
        }
        return true;
    }

    public static void chunkFound(ChunkAccess c, ServerChunkCache source, int x, int z, ChunkStatus status) {
        if (status != ChunkStatus.FULL || !On.chunks || !(c instanceof LevelChunk l) || Thread.currentThread() != source.mainThread) return;
        OfChunks o = (OfChunks) ((Slot) source).tiny$get();
        if (o == null) return;
        long key = ChunkPos.asLong(x, z);
        if (o.expected != null) {
            if (o.expected != c && o.expected.getPos().toLong() == key) mismatch(CHUNKS, key);
            o.expected = null;
        }
        int i = place(key);
        o.keys[i] = key;
        o.at[i] = o.now;
        o.chunks[i] = l;
    }

    // ---- ランダムtick・考える処理（中身は Ticks と Minds） ----

    public static LevelChunkSection[] randomTicks(LevelChunk c, ServerLevel level, int speed) {
        return On.tick && onServer() ? Ticks.run(c, level, speed) : c.getSections();
    }

    public static void blockSet(BlockState old, LevelChunkSection s, int x, int y, int z, BlockState b) {
        if (old == b) return;
        OfSection o = (OfSection) ((Slot) s).tiny$get();
        if (o != null && o.ticks != null) o.ticks.changed(o.index, x | z << 4 | y << 8, old, b);
    }

    public static boolean startBehaviors(Brain<?> b, ServerLevel l, LivingEntity e) { return Minds.startBehaviors(b, l, e); }
    public static boolean tickBehaviors(Brain<?> b, ServerLevel l, LivingEntity e) { return Minds.tickBehaviors(b, l, e); }
    public static void brainChanged(Object b) { Minds.brainChanged(b); }
    public static Object remember(Map<?, ?> m, Object k, Object v, Object brain) { return Minds.remember(m, k, v, brain); }
//#if >=26.1
    public static void slotSet(Object slot, Object value) { Minds.slotSet(slot, value); }
//#endif
    public static boolean goals(GoalSelector g) { return Minds.goals(g); }
    public static boolean goalsRun(GoalSelector g, boolean every) { return Minds.goalsRun(g, every); }
    public static void goalRan(WrappedGoal g) { Minds.goalRan(g); }
    public static void flagsChanged() { Minds.flagsChanged(); }
    public static Set<WrappedGoal> goalSet(Set<WrappedGoal> s) { return Minds.goalSet(s); }

//#if >=1.16
    // ---- 装備：何も持っていない Mob は、6か所を見て回らない ----

//#if <1.21.5
    static final class Bare {
        private final NonNullList<?>[] lists = new NonNullList<?>[4];
        private final int[] versions = new int[4];
        private boolean now, sent;

        private boolean same(int i, NonNullList<?> l) { return lists[i] == l && versions[i] == ((Count) l).tiny$get(); }

        private boolean look(int i, NonNullList<?> l) {
            lists[i] = l;
            versions[i] = ((Count) l).tiny$get();
            if (l.getClass() != NonNullList.class) return false;
            for (int k = 0; k < l.size(); k++) if (l.get(k) != ItemStack.EMPTY) return false;
            return true;
        }

        /** 手にも体にも何も無いか */
        boolean now(Mob m) {
            if (!same(0, m.handItems) || !same(1, m.armorItems)) now = look(0, m.handItems) & look(1, m.armorItems);
            //#if >=1.20.5
            return now && m.bodyArmorItem == ItemStack.EMPTY;
//#else
            return now;
//#endif
        }

        /** 前回プレイヤーに知らせた内容も、何も無いか */
        boolean sent(Mob m) {
            if (!same(2, m.lastHandItemStacks) || !same(3, m.lastArmorItemStacks)) sent = look(2, m.lastHandItemStacks) & look(3, m.lastArmorItemStacks);
            //#if >=1.20.5
            return sent && m.lastBodyItemStack == ItemStack.EMPTY;
//#else
            return sent;
//#endif
        }
    }
//#else
    static final class Bare {
        private EntityEquipment had;
        private int version;
        /** sentKnown: 前回知らせた内容を調べたか。内容が変わるのは、変化が見つかった直後だけ */
        private boolean now, sent, sentKnown;

        boolean now(LivingEntity m) {
            EntityEquipment q = m.equipment;
            if (q != had || version != ((Count) q).tiny$get()) {
                had = q;
                version = ((Count) q).tiny$get();
                now = q.getClass() == EntityEquipment.class && empty(q.items.values());
            }
            return now;
        }

        boolean sent(LivingEntity m) {
            if (!sentKnown) {
                sent = empty(m.lastEquipmentItems.values());
                sentKnown = true;
            }
            return sent;
        }

        private static boolean empty(Iterable<ItemStack> all) {
            for (ItemStack i : all) if (i != ItemStack.EMPTY) return false;
            return true;
        }
    }
//#endif

    private static boolean equipChecking;

    /** 何も身につけていないと分かっているか */
    private static boolean bare(LivingEntity e) {
//#if <1.21.5
        return e instanceof Mob m && !OWN_ITEMS.get(e.getClass()) && OfEntity.of(e).bare.now(m);
//#else
        return !OWN_ITEMS.get(e.getClass()) && OfEntity.of(e).bare.now(e);
//#endif
    }

    public static boolean equipmentSame(LivingEntity e) {
        if (!On.equip || !onServer() || !bare(e)) return false;
//#if <1.21.5
        if (!OfEntity.of(e).bare.sent((Mob) e)) return false;
//#else
        if (!OfEntity.of(e).bare.sent(e)) return false;
//#endif
        if (!sample(EQUIP)) return true;
        equipChecking = true;
        return false;
    }

    public static void equipmentChanges(Object changes, LivingEntity e) {
        if (!onServer()) return;
//#if >=1.21.5
        if (changes != null) OfEntity.of(e).bare.sentKnown = false;
//#endif
        if (equipChecking) {
            equipChecking = false;
            if (changes != null) mismatch(EQUIP, changes);
        }
    }

    /** 確認用: 全部の場所が本当に空か */
    private static boolean reallyBare(LivingEntity e) {
        for (EquipmentSlot s : EquipmentSlot.values()) if (!e.getItemBySlot(s).isEmpty()) return false;
        return true;
    }

    public static boolean nothingOn(LivingEntity e) {
        if (!On.equip || !onServer() || !bare(e)) return false;
        if (sample(EQUIP) && !reallyBare(e)) {
            mismatch(EQUIP, e);
            return false;
        }
        return true;
    }

    public static boolean noEnchantment(Object x, LivingEntity e) {
//#if <1.21
        if (!On.equip || OWN_SLOTS.get(x.getClass())) return false;
//#endif
        return nothingOn(e);
    }

    // ---- 壁の中にいるか：目のまわりが空気だけなら、調べ直さない ----

    private static boolean wallChecking;

    public static boolean notInWall(Entity e) {
        if (!On.wall || e.noPhysics || !onServer()) return false;
        double w = e.dimensions.width() * .8f / 2.0, x = e.getX(), y = e.getEyeY(), z = e.getZ();
//#if <1.17
        double h = .1 / 2.0;
//#else
        double h = 1e-6 / 2.0;
//#endif
//#if <1.18
        // 元の計算は、ワールドの端の壁も見る。丸め方の違いがあっても外れないように、少し広く見る
        if (!inBorder(e.level(), e.getBoundingBox())) return false;
        w += 1e-6;
        h += 1e-6;
//#endif
        int a = floor(x - w), b = floor(y - h), c = floor(z - w), d = floor(x + w), f = floor(y + h), g = floor(z + w);
        Stamp s = OfEntity.of(e).eyes;
        if (!s.holds(a, b, c, d, f, g) && !s.record(e.level(), a, b, c, d, f, g, AIR)) return false;
        if (!sample(WALL)) return true;
        wallChecking = true;
        return false;
    }

    public static void wall(boolean in) {
        if (wallChecking && onServer()) {
            wallChecking = false;
            if (in) mismatch(WALL, "");
        }
    }

//#endif
//#if >=1.21.5
    // ---- 触れているブロック：まわりが空気だけなら、調べ直さない ----

    private static boolean insideChecking;

    /** 元の計算は空気のマスを飛ばすだけなので、通ったマスがすべて空気なら何も起きない。同じマスの中で動いた場合だけを扱う（通るマスが箱の範囲と一致する） */
    public static boolean nothingInside(Entity e, List<?> moves) {
        if (!On.inside || !onServer()) return false;
        calls[INSIDE]++;
        insideChecking = false;
        OfEntity o = OfEntity.of(e);
        o.clean = false;
        Level l = e.level();
//#if >=1.21.9
        if (((ServerLevel) l).getServer().debugSubscribers().hasAnySubscriberFor(net.minecraft.util.debug.DebugSubscriptions.ENTITY_BLOCK_INTERSECTIONS)) return false;
//#endif
        int a = 0, b = 0, c = 0, d = 0, f = 0, g = 0, n = moves.size();
        for (int i = 0; i < n; i++) {
            Entity.Movement m = (Entity.Movement) moves.get(i);
            Vec3 from = m.from(), to = m.to();
            AABB x = e.makeBoundingBox(to).deflate(1e-5f);
            double dx = to.x - from.x, dy = to.y - from.y, dz = to.z - from.z;
            int a1 = floor(x.minX), b1 = floor(x.minY), c1 = floor(x.minZ), d1 = floor(x.maxX), f1 = floor(x.maxY), g1 = floor(x.maxZ);
            if (a1 != floor(x.minX - dx) || b1 != floor(x.minY - dy) || c1 != floor(x.minZ - dz)
                || d1 != floor(x.maxX - dx) || f1 != floor(x.maxY - dy) || g1 != floor(x.maxZ - dz)) return false;
            if (i == 0) {
                a = a1; b = b1; c = c1; d = d1; f = f1; g = g1;
            } else if (a != a1 || b != b1 || c != c1 || d != d1 || f != f1 || g != g1) return false;
        }
        if (n == 0 || !o.body.holds(a, b, c, d, f, g) && !o.body.record(l, a, b, c, d, f, g, AIR)) return false;
        if (sample(INSIDE)) {
            insideChecking = true;
            return false;
        }
        return o.clean = true;
    }

    /** 元の計算が、触れているブロックを見つけた */
    public static void insideFound() {
        if (insideChecking && onServer()) {
            insideChecking = false;
            mismatch(INSIDE, "");
        }
    }

    public static void insideApply(net.minecraft.world.entity.InsideBlockEffectApplier.StepBasedCollector all, Entity e) {
        if (On.inside && onServer()) {
            insideChecking = false;
            OfEntity o = OfEntity.of(e);
            if (o.clean) {
                o.clean = false;
                return;
            }
        }
        all.applyAndClear(e);
    }

//#endif
    // ---- 能力値：少ししかないので、表を引かずに並びから探す。一度入った項目は消えない ----

    static final class OfAttributes {
        Object[] keys = new Object[8], values = new Object[8];
        int n;
    }

    private static Object attribute(Object map, Object k) {
        OfAttributes o = (OfAttributes) ((Slot) map).tiny$get();
        if (o != null) for (int i = 0; i < o.n; i++) if (o.keys[i] == k) return o.values[i];
        return null;
    }

    private static void attribute(Object map, Object k, Object v) {
        if (v == null) return;
        OfAttributes o = (OfAttributes) ((Slot) map).tiny$get();
        if (o == null) ((Slot) map).tiny$set(o = new OfAttributes());
        if (o.n == 8) return;
        o.keys[o.n] = k;
        o.values[o.n++] = v;
    }

    private static boolean known(Map<?, ?> m, Object k, Object v) {
        if (v == null) return false;
        if (sample(ATTR) && m.get(k) != v) {
            mismatch(ATTR, k);
            return false;
        }
        return true;
    }

    public static Object attributeOr(Map<Object, Object> m, Object k, Function<Object, Object> make, Object map) {
        if (!On.attr || !onServer()) return m.computeIfAbsent(k, make);
        calls[ATTR]++;
        Object v = attribute(map, k);
        if (!known(m, k, v)) attribute(map, k, v = m.computeIfAbsent(k, make));
        return v;
    }

    public static Object attributeGet(Map<Object, Object> m, Object k, Object map) {
        if (!On.attr || !onServer()) return m.get(k);
        calls[ATTR]++;
        Object v = attribute(map, k);
        if (!known(m, k, v)) attribute(map, k, v = m.get(k));
        return v;
    }

//#if <1.20.5
    // ---- 同期データ：番号で引ける配列に写しておく ----

    public static Object item(Object[] known, SynchedEntityData d, EntityDataAccessor<?> a) {
        Object o = d.itemsById.get(a.getId());
        if (o == null) return null;
        int i = a.getId();
        if (known == null || known.length <= i) known = known == null ? new Object[(i | 7) + 1] : Arrays.copyOf(known, (i | 7) + 1);
        known[i] = o;
        ((Slot) d).tiny$set(known);
        return o;
    }

//#endif
    public static int flags(Object s) { return Minds.mask((java.util.EnumSet<net.minecraft.world.entity.ai.goal.Goal.Flag>) s); }

    // ---- Mod のクラスが、元の計算の前提を変えているか ----

    /** 「クラス#メソッド」と書いた文字列は、読み込むときに、そのサーバーでの「名前+型」になる（Patcher.rename） */
    private static boolean is(java.lang.reflect.Method m, String... names) {
        for (String n : names)
            if (n.startsWith(m.getName() + "(") && n.startsWith(java.lang.invoke.MethodType.methodType(void.class, m.getParameterTypes()).toMethodDescriptorString().replaceFirst("V$", ""), m.getName().length())) return true;
        return false;
    }

    /** c から base の手前までのどこかで、そのメソッドを作り直しているか。調べられないクラスは「作り直している」とみなす */
    private static boolean overrides(Class<?> c, Class<?> base, String... names) {
        try {
            for (Class<?> k = c; k != null && k != base; k = k.getSuperclass())
                for (var m : k.getDeclaredMethods()) if (is(m, names)) return true;
            return false;
        } catch (Throwable t) {
            return true;
        }
    }

    static ClassValue<Boolean> overriding(Class<?> base, String... names) {
        return new ClassValue<>() {
            @Override protected Boolean computeValue(Class<?> c) { return overrides(c, base, names); }
        };
    }

//#if <1.17
    /** 体の一部に当たり判定を持てるもの（Forge の isMultipartEntity）も含める */
    private static final ClassValue<Boolean> SOLID = overriding(Entity.class, "net/minecraft/world/entity/Entity#canBeCollidedWith", "isMultipartEntity()");
//#else
    private static final ClassValue<Boolean> SOLID = overriding(Entity.class, "net/minecraft/world/entity/Entity#canBeCollidedWith");
//#endif
    private static final ClassValue<Boolean> PICKY = overriding(Entity.class, "net/minecraft/world/entity/Entity#canCollideWith");
//#if <1.21
    private static final ClassValue<Boolean> OWN_SLOTS = overriding(Enchantment.class, "net/minecraft/world/item/enchantment/Enchantment#getSlotItems");
//#endif
//#if <1.21.5
    private static final ClassValue<Boolean> OWN_ITEMS = overriding(Mob.class, "net/minecraft/world/entity/Mob#getItemBySlot", "net/minecraft/world/entity/LivingEntity#equipmentHasChanged");
//#else
    private static final ClassValue<Boolean> OWN_ITEMS = overriding(LivingEntity.class, "net/minecraft/world/entity/LivingEntity#getItemBySlot", "net/minecraft/world/entity/LivingEntity#equipmentHasChanged");
//#endif
//#if >=1.16
    private static final ClassValue<Boolean> STANDS_ON_FLUID = overriding(LivingEntity.class, "net/minecraft/world/entity/LivingEntity#canStandOnFluid");
//#endif

    /** 公式のクラスか。Vanilla の難読化されたクラスには「.」が無い */
    private static boolean official(Class<?> c) { return c.getName().indexOf('.') < 0 || c.getName().startsWith("net.minecraft."); }

    /** Mod のブロックは、当たり判定を計算するメソッドを持たないときだけ対象にする */
    private static final ClassValue<Boolean> VANILLA_SHAPE = new ClassValue<>() {
        @Override protected Boolean computeValue(Class<?> c) {
            try {
                for (Class<?> k = c; k != null && !official(k); k = k.getSuperclass())
                    for (var m : k.getDeclaredMethods()) if (is(m, "net/minecraft/world/level/block/state/BlockBehaviour#getCollisionShape", "net/minecraft/world/level/block/state/BlockBehaviour#getShape")) return false;
                return true;
            } catch (Throwable t) {
                return false;
            }
        }
    };
}
