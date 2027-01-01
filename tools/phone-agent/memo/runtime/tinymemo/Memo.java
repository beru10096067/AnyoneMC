package tinymemo;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2DoubleMap;
import it.unimi.dsi.fastutil.objects.Object2DoubleOpenHashMap;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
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
import net.minecraft.core.registries.Registries;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.goal.GoalSelector;
import net.minecraft.world.entity.ai.goal.WrappedGoal;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiRecord;
import net.minecraft.world.entity.ai.village.poi.PoiSection;
import net.minecraft.world.entity.ai.village.poi.PoiType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.CollisionGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.LocalMobCapCalculator;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.entity.Hopper;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.util.AbortableIterationConsumer;
import net.minecraft.world.level.entity.EntitySection;
import net.minecraft.world.level.entity.EntitySectionStorage;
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
        WALLS = 12, ATTR = 13, BOXES = 14, ITEMS = 15, KINDS = 16;
    private static final String[] NAMES = {"fluid", "collide", "entities", "blockentity", "poi", "spawn",
        "tick", "chunks", "brain", "goals", "equip", "wall", "walls", "attr", "boxes", "items"};
    private static final long[] hits = new long[KINDS], calls = new long[KINDS];
    private static final int[] wrong = new int[KINDS];

    /** チャンクの読み込み状態が変わるたびに増える */
    private static int epoch;
    private static Thread server;

    static {
        if (VERIFY) Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            // 終了時には Mod が差し替えた System.out が閉じていることがある
            var out = new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8);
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
                default -> On.items = false;
            }
        }
        if (wrong[i]++ < 5) System.out.println("[App] memo: " + NAMES[i] + " が元の計算と食い違ったため" + (VERIFY ? "記録" : "停止") + " " + where);
    }

    // ---- 区画の変更番号 ----

    static int version(LevelChunkSection s) { return ((Count) s.m_63019_()).tiny$get(); }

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
                fluid = s.m_63019_().m_63109_(b -> !b.m_60819_().m_76178_());
                fluidAt = v;
            }
            return fluid;
        }
        /** どのブロックの当たり判定も、置かれた状態だけで決まるか */
        boolean plain(LevelChunkSection s) {
            int v = version(s);
            if (v != plainAt) {
                plain = !s.m_63019_().m_63109_(b -> !fixedShape(b));
                plainAt = v;
            }
            return plain;
        }
        /** 隣のマスまではみ出す形がありうるか */
        boolean wide(LevelChunkSection s) {
            int v = version(s);
            if (v != wideAt) {
                wide = s.m_63019_().m_63109_(Walls::wide);
                wideAt = v;
            }
            return wide;
        }
    }

    /** 確かめる条件。満たさないマスがあれば、その範囲は覚えない */
    private static final int NO_FLUID = 0, FIXED_SHAPE = 1, AIR = 2;

    private static boolean ok(int what, BlockState b) {
        return switch (what) {
            case NO_FLUID -> b.m_60819_().m_76178_();
            case FIXED_SHAPE -> fixedShape(b);
            default -> b.m_60795_();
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
                LevelChunk c = l.m_7726_().m_7131_(cx, cz);
                if (c == null) return false;
                LevelChunkSection[] all = c.m_7103_();
                int min = c.m_151560_();
                for (int sy = y0 >> 4; sy <= y1 >> 4; sy++) {
                    if (sy < min || sy - min >= all.length) continue;
                    LevelChunkSection s = all[sy - min];
                    sections[n] = (Count) s.m_63019_();
                    versions[n++] = version(s);
                    OfSection known = OfSection.of(s);
                    if (what == NO_FLUID ? !known.fluid(s) : what == FIXED_SHAPE ? known.plain(s) : s.m_188008_()) continue;
                    everywhere = false;
                    for (int y = Math.max(y0, sy << 4); y <= Math.min(y1, (sy << 4) + 15); y++)
                        for (int z = Math.max(z0, cz << 4); z <= Math.min(z1, (cz << 4) + 15); z++)
                            for (int x = Math.max(x0, cx << 4); x <= Math.min(x1, (cx << 4) + 15); x++)
                                if (!ok(what, s.m_62982_(x & 15, y & 15, z & 15))) return false;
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
        final Bare bare = new Bare();
        /** いる区画の箱の並びと、その中での番号 */
        Boxes boxes;
        int index;
        Move last = new Move(), older = new Move();
        /** 比べる回だけ入る、計算前の液体の高さ */
        Object2DoubleMap<?> before;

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
            int a = floor(b.f_82288_ + .001), c = floor(b.f_82289_ + .001), d = floor(b.f_82290_ + .001);
            int e = (int) Math.ceil(b.f_82291_ - .001) - 1, f = (int) Math.ceil(b.f_82292_ - .001) - 1, g = (int) Math.ceil(b.f_82293_ - .001) - 1;
            return holds(a, c, d, e, f, g) || record(l, a, c, d, e, f, g, NO_FLUID);
        }
    }

    public static boolean dry(Entity e, Level l, AABB box, Object2DoubleMap<?> heights) {
        if (!On.fluid || !onServer()) return false;
        calls[FLUID]++;
        OfEntity o = OfEntity.of(e);
        o.before = null;
        if (!o.dry.is(l, box)) return false;
        if (!sample(FLUID)) return true;
        o.before = copy(heights);
        return false;
    }

    private static <K> Object2DoubleMap<K> copy(Object2DoubleMap<K> m) { return new Object2DoubleOpenHashMap<>(m); }

    public static void dryCheck(Entity e, Object2DoubleMap<?> heights) {
        if (!On.fluid || !onServer()) return;
        OfEntity o = OfEntity.of(e);
        if (o.before != null && !o.before.equals(heights)) mismatch(FLUID, e);
        o.before = null;
    }

    // ---- 壁や床：同じ場所から同じ向きに動こうとして、まわりのブロックも同じなら、前回の結果を使う ----

    static final class Move extends Stamp {
        double x, y, z;
        AABB box;
        Vec3 result;

        boolean same(Vec3 m, AABB b) { return box != null && m.f_82479_ == x && m.f_82480_ == y && m.f_82481_ == z && (b == box || b.equals(box)); }

        void start(Vec3 m, AABB b) {
            result = null;
            x = m.f_82479_; y = m.f_82480_; z = m.f_82481_;
            box = b;
        }

        boolean record(Level l) {
            result = null;
            AABB b = box.m_82363_(x, y, z);
            return record(l, floor(b.f_82288_ - 1e-7) - 1, floor(b.f_82289_ - 1e-7) - 1, floor(b.f_82290_ - 1e-7) - 1,
                floor(b.f_82291_ + 1e-7) + 1, floor(b.f_82292_ + 1e-7) + 1, floor(b.f_82293_ + 1e-7) + 1, FIXED_SHAPE);
        }
    }

    private static Move recording;
    private static Vec3 expected;
    private static int expectedBy;

    public static Vec3 move(Entity e, Vec3 m, AABB box, Level l, List<VoxelShape> others) {
        if (!On.collide || !onServer()) return null;
        recording = null;
        expected = null;
        if (e == null || !others.isEmpty()) return null;
        calls[COLLIDE]++;
        if (l.m_6857_().m_187566_(e, box.m_82369_(m))) return null;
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
        if (!STANDS_ON_FLUID.get(e.getClass()) && t.record(l)) recording = t;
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
        if (!On.walls || !(g instanceof Level l) || !onServer()) return g.m_186434_(e, box);
        calls[WALLS]++;
        int any = Walls.any(l, e, box);
        if (any < 0) return g.m_186434_(e, box);
        if (sample(WALLS)) {
            var original = g.m_186434_(e, box);
            if (original.iterator().hasNext() != any > 0) mismatch(WALLS, box);
            return original;
        }
        return any > 0 ? List.of(Shapes.m_83144_()) : List.of();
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

    static boolean standsOnFluid(Entity e) { return STANDS_ON_FLUID.get(e.getClass()); }

    public static void moved(Vec3 result) {
        if (!On.collide || !onServer()) return;
        if (expected != null && !expected.equals(result)) mismatch(expectedBy, expected + " / " + result);
        if (recording != null) recording.result = result;
        recording = null;
        expected = null;
    }

    static boolean fixedShape(BlockState s) {
        Block b = s.m_60734_();
        return !b.m_49967_() && VANILLA_SHAPE.get(b.getClass());
    }

    // ---- 押し合い：近くに当たり判定のあるエンティティ（ボートなど）がいなければ、探さない ----

    public static List<VoxelShape> noneSolid(Level l, Entity e, AABB box) {
        if (!On.entities || !onServer()) return l.m_183134_(e, box);
        calls[ENTITIES]++;
        if (PICKY.get(e.getClass()) || !l.getPartEntities().isEmpty() || !noneSolid(l, box)) return l.m_183134_(e, box);
        if (!sample(ENTITIES)) return List.of();
        List<VoxelShape> r = l.m_183134_(e, box);
        if (!r.isEmpty()) mismatch(ENTITIES, e);
        return r;
    }

    private static boolean noneSolid(Level l, AABB b) {
        if (!(((Accessors.Entities) l).tiny$entities() instanceof Accessors.Sections g)) return false;
        EntitySectionStorage<?> all = (EntitySectionStorage<?>) g.tiny$sections();
        // 元の検索と同じく、区画をまたいではみ出す分（横2・下4）まで見る
        int x0 = floor(b.f_82288_ - 2.1) >> 4, x1 = floor(b.f_82291_ + 2.1) >> 4, z0 = floor(b.f_82290_ - 2.1) >> 4, z1 = floor(b.f_82293_ + 2.1) >> 4;
        int y0 = floor(b.f_82289_ - 4.1) >> 4, y1 = floor(b.f_82292_ + .1) >> 4;
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) for (int y = y0; y <= y1; y++) {
            EntitySection<?> s = all.m_156895_(SectionPos.m_123209_(x, y, z));
            if (s != null && ((Count) s).tiny$get() > 0) return false;
        }
        return true;
    }

    public static void added(Count section, Object e) { if (SOLID.get(e.getClass())) section.tiny$set(section.tiny$get() + 1); }
    public static void removed(boolean done, Count section, Object e) { if (done && SOLID.get(e.getClass())) section.tiny$set(section.tiny$get() - 1); }

    // ---- 近くのエンティティ探し：区画ごとに当たり判定の箱を並べて持ち、重ならない相手のデータには触らない ----

    public static void boxed(Entity e) {
        OfEntity o = (OfEntity) ((Slot) e).tiny$get();
        if (o != null && o.boxes != null) o.boxes.put(o.index, e.f_19828_);
    }

    private static Boxes boxes(EntitySection<?> s) {
        Slot slot = (Slot) s;
        Boxes b = (Boxes) slot.tiny$get();
        if (b == null) slot.tiny$set(b = new Boxes());
        return b;
    }

    public static void boxAdded(EntitySection<?> s, Object e) { boxes(s).add((Entity) e); }
    public static void boxRemoved(boolean done, EntitySection<?> s, Object e) { if (done) boxes(s).remove((Entity) e); }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static AbortableIterationConsumer.Continuation near(EntitySection<?> s, AABB q, AbortableIterationConsumer then) {
        if (!On.boxes || !onServer()) return null;
        Boxes b = boxes(s);
        if (sample(BOXES) && !b.right(s, q)) {
            mismatch(BOXES, q);
            return null;
        }
        return b.near(q, then);
    }

    // ---- ホッパー：吸い込む範囲に何もいなければ、アイテムを探さない ----

    private static AABB suck;
    private static boolean itemsChecking;

    public static boolean noItems(Level l, Hopper h) {
        if (!On.items || !onServer() || h.m_59300_() != Hopper.f_59298_ || !(((Accessors.Entities) l).tiny$entities() instanceof Accessors.Sections g)) return false;
        calls[ITEMS]++;
        if (suck == null) suck = Hopper.f_59298_.m_83215_();
        double x = h.m_6343_() - .5, y = h.m_6358_() - .5, z = h.m_6446_() - .5;
        AABB q = suck.m_82386_(x, y, z);
        EntitySectionStorage<?> all = (EntitySectionStorage<?>) g.tiny$sections();
        int x0 = floor(q.f_82288_ - 2.1) >> 4, x1 = floor(q.f_82291_ + 2.1) >> 4, z0 = floor(q.f_82290_ - 2.1) >> 4, z1 = floor(q.f_82293_ + 2.1) >> 4;
        int y0 = floor(q.f_82289_ - 4.1) >> 4, y1 = floor(q.f_82292_ + .1) >> 4;
        for (int a = x0; a <= x1; a++) for (int c = z0; c <= z1; c++) for (int b = y0; b <= y1; b++) {
            EntitySection<?> s = all.m_156895_(SectionPos.m_123209_(a, b, c));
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

    // ---- かまどなど：足元のブロックが変わっていなければ、確認し直さない ----

    static final class OfBlockEntity {
        LevelChunkSection section;
        int version;
        BlockState state, valid;
    }

    public static boolean tickerValid(BlockEntityType<?> type, BlockState s, Object ticker) {
        if (!On.blockEntity || !onServer()) return type.m_155262_(s);
        OfBlockEntity o = (OfBlockEntity) ((Slot) ticker).tiny$get();
        if (o != null && o.valid == s) return true;
        boolean r = type.m_155262_(s);
        if (o != null) o.valid = r ? s : null;
        return r;
    }

    public static BlockState tickerState(LevelChunk c, BlockPos p, Object ticker) {
        if (!On.blockEntity || !onServer()) return c.m_8055_(p);
        calls[BLOCK_ENTITY]++;
        OfBlockEntity o = (OfBlockEntity) ((Slot) ticker).tiny$get();
        if (o != null && version(o.section) == o.version) {
            if (sample(BLOCK_ENTITY) && c.m_8055_(p) != o.state) {
                mismatch(BLOCK_ENTITY, p);
                return c.m_8055_(p);
            }
            return o.state;
        }
        BlockState s = c.m_8055_(p);
        int i = c.m_151564_(p.m_123342_());
        LevelChunkSection[] all = c.m_7103_();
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
        columns(storage).remove(ChunkPos.m_45589_(SectionPos.m_123213_(section), SectionPos.m_123230_(section)));
        return old;
    }

    private static Object[] column(Accessors.Poi s, ChunkPos c) {
        LevelHeightAccessor h = (LevelHeightAccessor) s.tiny$height();
        List<Object> l = new ArrayList<>();
        for (int y = h.m_151560_(); y < h.m_151561_(); y++) s.tiny$load(SectionPos.m_123209_(c.f_45578_, y, c.f_45579_)).ifPresent(l::add);
        return l.toArray();
    }

    public static Stream<PoiRecord> poiInChunk(PoiManager manager, Predicate<Holder<PoiType>> type, ChunkPos c, PoiManager.Occupancy occupancy) {
        if (!On.poi || !onServer()) return null;
        calls[POI]++;
        var columns = columns(manager);
        long key = c.m_45588_();
        Object[] known = columns.get(key);
        if (known == null) columns.put(key, known = column((Accessors.Poi) manager, c));
        else if (sample(POI) && !Arrays.equals(known, column((Accessors.Poi) manager, c))) {
            mismatch(POI, c);
            return null;
        }
        return known.length == 0 ? Stream.empty() : Arrays.stream(known).flatMap(s -> ((PoiSection) s).m_27304_(type, occupancy));
    }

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
        Slot level = (Slot) calculator.f_186499_;
        spawning = (OfSpawn) level.tiny$get();
        if (spawning == null) level.tiny$set(spawning = new OfSpawn());
        if (spawning.at != holders) Arrays.fill(spawning.chunks, null);
        spawning.at = holders;
    }

    private static int place(long key) { return (int) (key & 31 | (key >> 32 & 31) << 5); }

    public static void spawnChunk(NaturalSpawner.ChunkGetter g, long key, Consumer<LevelChunk> then) {
        if (!On.spawn || !onServer()) {
            g.m_47103_(key, then);
            return;
        }
        calls[SPAWN]++;
        int i = place(key);
        OfSpawn s = spawning;
        LevelChunk c = s.chunks[i];
        if (c != null && s.keys[i] == key) {
            if (sample(SPAWN)) {
                LevelChunk[] found = new LevelChunk[1];
                g.m_47103_(key, x -> found[0] = x);
                if (found[0] != c) mismatch(SPAWN, key);
            }
            then.accept(c);
            return;
        }
        g.m_47103_(key, x -> {
            s.chunks[i] = x;
            s.keys[i] = key;
            then.accept(x);
        });
    }

    /** 湧く数を費用で抑える種類（ソウルサンドの谷のガストなど）。ほかの種類では、足元のバイオームを調べても使わない */
    private static Object costsOf;
    private static final Set<EntityType<?>> costly = new HashSet<>();
    private static Biome free;

    public static Biome spawnBiome(BlockPos p, ChunkAccess c, Entity e) {
        if (On.spawn && onServer()) {
            var all = e.m_9236_().m_9598_();
            if (all != costsOf) {
                costsOf = all;
                costly.clear();
                free = null;
                for (Biome b : all.m_175515_(Registries.f_256952_)) {
                    var costs = b.m_47518_().getEntityTypes();
                    costly.addAll(costs);
                    if (costs.isEmpty()) free = b;
                }
            }
            if (free != null && !costly.contains(e.m_6095_())) return free;
        }
        return NaturalSpawner.m_47095_(p, c);
    }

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
        if (status != ChunkStatus.f_62326_ || !On.chunks || Thread.currentThread() != source.f_8330_) return null;
        OfChunks o = (OfChunks) ((Slot) source).tiny$get();
        if (o == null) return null;
        long key = ChunkPos.m_45589_(x, z);
        int i = place(key);
        if (o.keys[i] != key || o.at[i] != o.now) return null;
        if (!sample(CHUNKS)) return o.chunks[i];
        o.expected = o.chunks[i];
        return null;
    }

    private static boolean loadedChecking;

    /** 読み込み済みと分かっているチャンクなら true */
    public static boolean loaded(ServerChunkCache source, int x, int z) {
        if (loadedChecking || !On.chunks || Thread.currentThread() != source.f_8330_) return false;
        OfChunks o = (OfChunks) ((Slot) source).tiny$get();
        if (o == null) return false;
        long key = ChunkPos.m_45589_(x, z);
        int i = place(key);
        if (o.keys[i] != key || o.at[i] != o.now) return false;
        if (sample(CHUNKS)) {
            loadedChecking = true;
            boolean r = source.m_5563_(x, z);
            loadedChecking = false;
            if (!r) mismatch(CHUNKS, key);
            return r;
        }
        return true;
    }

    public static void chunkFound(ChunkAccess c, ServerChunkCache source, int x, int z, ChunkStatus status) {
        if (status != ChunkStatus.f_62326_ || !On.chunks || !(c instanceof LevelChunk l) || Thread.currentThread() != source.f_8330_) return;
        OfChunks o = (OfChunks) ((Slot) source).tiny$get();
        if (o == null) return;
        long key = ChunkPos.m_45589_(x, z);
        if (o.expected != null) {
            if (o.expected != c && o.expected.m_7697_().m_45588_() == key) mismatch(CHUNKS, key);
            o.expected = null;
        }
        int i = place(key);
        o.keys[i] = key;
        o.at[i] = o.now;
        o.chunks[i] = l;
    }

    // ---- ランダムtick・考える処理（中身は Ticks と Minds） ----

    public static LevelChunkSection[] randomTicks(LevelChunk c, ServerLevel level, int speed) {
        return On.tick && onServer() ? Ticks.run(c, level, speed) : c.m_7103_();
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
    public static boolean goals(GoalSelector g) { return Minds.goals(g); }
    public static boolean goalsRun(GoalSelector g, boolean every) { return Minds.goalsRun(g, every); }
    public static void goalRan(WrappedGoal g) { Minds.goalRan(g); }
    public static void flagsChanged() { Minds.flagsChanged(); }
    public static Set<WrappedGoal> goalSet(Set<WrappedGoal> s) { return Minds.goalSet(s); }

    // ---- 装備：何も持っていない Mob は、6か所を見て回らない ----

    static final class Bare {
        private final NonNullList<?>[] lists = new NonNullList<?>[4];
        private final int[] versions = new int[4];
        private boolean now, sent;

        private boolean same(int i, NonNullList<?> l) { return lists[i] == l && versions[i] == ((Count) l).tiny$get(); }

        private boolean look(int i, NonNullList<?> l) {
            lists[i] = l;
            versions[i] = ((Count) l).tiny$get();
            if (l.getClass() != NonNullList.class) return false;
            for (int k = 0; k < l.size(); k++) if (l.get(k) != ItemStack.f_41583_) return false;
            return true;
        }

        /** 手にも体にも何も無いか */
        boolean now(Mob m) {
            if (!same(0, m.f_21350_) || !same(1, m.f_21351_)) now = look(0, m.f_21350_) & look(1, m.f_21351_);
            return now;
        }

        /** 前回プレイヤーに知らせた内容も、何も無いか */
        boolean sent(Mob m) {
            if (!same(2, m.f_20946_) || !same(3, m.f_20947_)) sent = look(2, m.f_20946_) & look(3, m.f_20947_);
            return sent;
        }
    }

    private static boolean equipChecking;

    public static boolean equipmentSame(LivingEntity e) {
        if (!On.equip || !(e instanceof Mob m) || OWN_ITEMS.get(e.getClass()) || !onServer()) return false;
        Bare b = OfEntity.of(e).bare;
        if (!b.now(m) || !b.sent(m)) return false;
        if (!sample(EQUIP)) return true;
        equipChecking = true;
        return false;
    }

    public static void equipmentChanges(Object changes) {
        if (equipChecking && onServer()) {
            equipChecking = false;
            if (changes != null) mismatch(EQUIP, changes);
        }
    }

    public static boolean noEnchantment(Enchantment x, LivingEntity e) {
        if (!On.equip || !(e instanceof Mob m) || OWN_ITEMS.get(e.getClass()) || OWN_SLOTS.get(x.getClass()) || !onServer()) return false;
        if (!OfEntity.of(e).bare.now(m)) return false;
        if (sample(EQUIP) && !x.m_44684_(e).isEmpty()) {
            mismatch(EQUIP, x);
            return false;
        }
        return true;
    }

    // ---- 壁の中にいるか：目のまわりが空気だけなら、調べ直さない ----

    private static boolean wallChecking;

    public static boolean notInWall(Entity e) {
        if (!On.wall || e.f_19794_ || !onServer()) return false;
        double w = e.f_19815_.f_20377_ * .8f / 2.0, x = e.m_20185_(), y = e.m_20188_(), z = e.m_20189_();
        int a = floor(x - w), b = floor(y - 1e-6 / 2.0), c = floor(z - w), d = floor(x + w), f = floor(y + 1e-6 / 2.0), g = floor(z + w);
        Stamp s = OfEntity.of(e).eyes;
        if (!s.holds(a, b, c, d, f, g) && !s.record(e.m_9236_(), a, b, c, d, f, g, AIR)) return false;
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

    // ---- 同期データ：番号で引ける配列に写しておく ----

    public static Object item(Object[] known, SynchedEntityData d, EntityDataAccessor<?> a) {
        Object o = d.f_135345_.get(a.m_135015_());
        if (o == null) return null;
        int i = a.m_135015_();
        if (known == null || known.length <= i) known = known == null ? new Object[(i | 7) + 1] : Arrays.copyOf(known, (i | 7) + 1);
        known[i] = o;
        ((Slot) d).tiny$set(known);
        return o;
    }

    // ---- Mod のクラスが、元の計算の前提を変えているか ----

    /** c から base の手前までのどこかで、そのメソッドを作り直しているか。調べられないクラスは「作り直している」とみなす */
    private static boolean overrides(Class<?> c, Class<?> base, String... names) {
        try {
            for (Class<?> k = c; k != null && k != base; k = k.getSuperclass())
                for (var m : k.getDeclaredMethods()) if (Arrays.asList(names).contains(m.getName())) return true;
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

    private static final ClassValue<Boolean> SOLID = overriding(Entity.class, "m_5829_");
    private static final ClassValue<Boolean> PICKY = overriding(Entity.class, "m_7337_");
    private static final ClassValue<Boolean> OWN_ITEMS = overriding(Mob.class, "m_6844_", "m_246525_");
    private static final ClassValue<Boolean> OWN_SLOTS = overriding(Enchantment.class, "m_44684_");
    private static final ClassValue<Boolean> STANDS_ON_FLUID = overriding(LivingEntity.class, "m_203441_");

    /** Mod のブロックは、当たり判定を計算するメソッドを持たないときだけ対象にする */
    private static final ClassValue<Boolean> VANILLA_SHAPE = new ClassValue<>() {
        @Override protected Boolean computeValue(Class<?> c) {
            try {
                for (Class<?> k = c; k != null && !k.getName().startsWith("net.minecraft."); k = k.getSuperclass())
                    for (var m : k.getDeclaredMethods()) if (m.getName().equals("m_5939_") || m.getName().equals("m_5940_")) return false;
                return true;
            } catch (Throwable t) {
                return false;
            }
        }
    };
}
