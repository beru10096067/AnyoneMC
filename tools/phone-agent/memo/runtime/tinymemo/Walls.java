package tinymemo;

import java.util.Arrays;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * 壁や床の計算。見る順番と比べ方は元のまま、形のオブジェクトを作らずに数値の配列だけで済ませる。
 * 四角い箱1つで表せない形（柵や階段など）は、元の計算をそのまま使う。サーバースレッド専用。
 */
final class Walls {
    private static final Object EMPTY = new Object(), CUBE = new Object(), VARIES = new Object();
    private static final Direction.Axis[] AXES = {Direction.Axis.X, Direction.Axis.Y, Direction.Axis.Z};
    private static final double TINY = 1e-7;
    private static final int SPAN = 3;

    /** 置かれた状態だけで決まる形と、その端 */
    private static final class Fixed {
        final VoxelShape shape;
        final boolean box;
        final double[] at = new double[6];

        Fixed(VoxelShape s) {
            shape = s;
            box = s.shape.getXSize() == 1 && s.shape.getYSize() == 1 && s.shape.getZSize() == 1;
            for (int a = 0; a < 3; a++) {
                at[a] = s.min(AXES[a]);
                at[a + 3] = s.max(AXES[a]);
            }
        }
    }

    // 見つかった壁。box は 6 つで 1 組（小さい側 x y z、大きい側 x y z）、other は箱で表せない形
    private static double[] box = new double[6 * 32];
    private static VoxelShape[] other = new VoxelShape[32];
    private static int[] where = new int[3 * 32];
    private static int n;
    private static boolean busy;
    private static final LevelChunkSection[] sections = new LevelChunkSection[SPAN * SPAN * SPAN];
    private static final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

    private static Object kind(BlockState b) {
        Slot slot = (Slot) b;
        Object k = slot.tiny$get();
        if (k == null) {
            k = VARIES;
            if (Memo.fixedShape(b)) {
                VoxelShape s = b.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
                k = s == Shapes.block() ? CUBE : s.isEmpty() ? EMPTY : new Fixed(s);
            }
            slot.tiny$set(k);
        }
        return k;
    }

    /** 隣のマスまではみ出す形か、動いているピストン。1つもない区画では、外側1マスを見なくてよい */
    static boolean wide(BlockState b) { return b.hasLargeCollisionShape() || b.is(Blocks.MOVING_PISTON); }

    private static int floor(double d) { return (int) Math.floor(d); }

    private static void add(int x, int y, int z, VoxelShape s, double a, double b, double c, double d, double e, double f) {
        if (n == other.length) {
            box = Arrays.copyOf(box, box.length * 2);
            other = Arrays.copyOf(other, n * 2);
            where = Arrays.copyOf(where, where.length * 2);
        }
        int i = n * 6;
        box[i] = a; box[i + 1] = b; box[i + 2] = c; box[i + 3] = d; box[i + 4] = e; box[i + 5] = f;
        i = n * 3;
        where[i] = x; where[i + 1] = y; where[i + 2] = z;
        other[n++] = s;
    }

    /** q に重なる壁を、元の計算と同じ順に集める。元の計算に任せるべきなら false */
    private static boolean find(Level l, Entity e, AABB q, boolean first) {
        n = 0;
        if (e != null && Memo.special(e) || l.isDebug()) return false;
        double a = q.minX, b = q.minY, c = q.minZ, d = q.maxX, f = q.maxY, g = q.maxZ;
        if (!(d - a > 2 * TINY && f - b > 2 * TINY && g - c > 2 * TINY)) return false;
        int x0 = floor(a - TINY) - 1, y0 = floor(b - TINY) - 1, z0 = floor(c - TINY) - 1, x1 = floor(d + TINY) + 1, y1 = floor(f + TINY) + 1, z1 = floor(g + TINY) + 1;
        int cx = x0 >> 4, cy = y0 >> 4, cz = z0 >> 4, w = (x1 >> 4) - cx, h = (y1 >> 4) - cy, t = (z1 >> 4) - cz;
        if (w >= SPAN || h >= SPAN || t >= SPAN) return false;
        boolean any = false, wide = false;
        for (int i = 0; i <= w; i++) for (int k = 0; k <= t; k++) {
            LevelChunk chunk = l.getChunkSource().getChunkNow(cx + i, cz + k);
            if (chunk == null) return false;
            LevelChunkSection[] all = chunk.getSections();
            int min = chunk.getMinSection();
            for (int j = 0; j <= h; j++) {
                int s = cy + j - min;
                LevelChunkSection found = s < 0 || s >= all.length || all[s].hasOnlyAir() ? null : all[s];
                sections[(j * SPAN + k) * SPAN + i] = found;
                if (found == null) continue;
                any = true;
                wide = wide || Memo.OfSection.of(found).wide(found);
            }
        }
        if (!any) return true;
        CollisionContext context = null;
        VoxelShape self = null;
        int skip = wide ? 0 : 1;
        for (int z = z0 + skip; z <= z1 - skip; z++) for (int y = y0 + skip; y <= y1 - skip; y++) {
            int row = (((y >> 4) - cy) * SPAN + (z >> 4) - cz) * SPAN - cx;
            int edge = (z == z0 || z == z1 ? 1 : 0) + (y == y0 || y == y1 ? 1 : 0);
            for (int x = x0 + skip; x <= x1 - skip; x++) {
                int type = x == x0 || x == x1 ? edge + 1 : edge;
                if (type == 3) continue;
                LevelChunkSection s = sections[row + (x >> 4)];
                if (s == null) continue;
                BlockState state = s.getBlockState(x & 15, y & 15, z & 15);
                Object kind = kind(state);
                if (kind == EMPTY || type == 1 && !state.hasLargeCollisionShape() || type == 2 && !state.is(Blocks.MOVING_PISTON)) continue;
                VoxelShape shape;
                if (kind == CUBE) shape = Shapes.block();
                else if (kind instanceof Fixed k) {
                    double[] r = k.at;
                    double ga = Math.min(d - (x + r[0]), x + r[3] - a), gb = Math.min(f - (y + r[1]), y + r[4] - b), gc = Math.min(g - (z + r[2]), z + r[5] - c);
                    double least = Math.min(ga, Math.min(gb, gc));
                    if (least < -1e-6) continue;
                    if (k.box && least > 1e-6) {
                        add(x, y, z, null, x + r[0], y + r[1], z + r[2], x + r[3], y + r[4], z + r[5]);
                        if (first) return true;
                        continue;
                    }
                    shape = k.shape;
                } else {
                    if (context == null) context = e == null ? CollisionContext.empty() : CollisionContext.of(e);
                    shape = state.getCollisionShape(l, pos.set(x, y, z), context);
                }
                if (shape == Shapes.block()) {
                    if (!q.intersects(x, y, z, x + 1.0, y + 1.0, z + 1.0)) continue;
                    add(x, y, z, null, x, y, z, x + 1.0, y + 1.0, z + 1.0);
                } else {
                    if (shape.isEmpty()) continue;
                    shape = shape.move(x, y, z);
                    if (self == null) self = Shapes.create(q);
                    if (!Shapes.joinIsNotEmpty(shape, self, BooleanOp.AND)) continue;
                    add(x, y, z, shape, 0, 0, 0, 0, 0, 0);
                }
                if (first) return true;
            }
        }
        return true;
    }

    /** 動く箱 */
    private static final double[] me = new double[6];
    private static AABB mine;

    private static void shift(int axis, double by) {
        me[axis] += by;
        me[axis + 3] += by;
        mine = null;
    }

    private static double collide(int a, double by) {
        int b = a == 0 ? 1 : 0, c = a == 2 ? 1 : 2;
        for (int i = 0, k = 0; i < n; i++, k += 6) {
            if (Math.abs(by) < TINY) return 0;
            VoxelShape s = other[i];
            if (s != null) {
                if (mine == null) mine = new AABB(me[0], me[1], me[2], me[3], me[4], me[5]);
                by = s.collide(AXES[a], mine, by);
                continue;
            }
            if (!(me[b] + TINY < box[k + b + 3] && me[b + 3] - TINY >= box[k + b] && me[c] + TINY < box[k + c + 3] && me[c + 3] - TINY >= box[k + c])) continue;
            if (by > 0) {
                if (me[a + 3] - TINY < box[k + a]) {
                    double gap = box[k + a] - me[a + 3];
                    if (gap >= -TINY) by = Math.min(by, gap);
                }
            } else if (me[a] + TINY >= box[k + a + 3]) {
                double gap = box[k + a + 3] - me[a];
                if (gap <= TINY) by = Math.max(by, gap);
            }
        }
        return by;
    }

    /** 動ける量。元の計算に任せるべきなら null */
    static Vec3 move(Level l, Entity e, Vec3 m, AABB b) {
        if (busy) return null;
        busy = true;
        try {
            if (!find(l, e, b.expandTowards(m), false)) return null;
            if (n == 0) return m;
            me[0] = b.minX; me[1] = b.minY; me[2] = b.minZ; me[3] = b.maxX; me[4] = b.maxY; me[5] = b.maxZ;
            mine = null;
            double x = m.x, y = m.y, z = m.z;
//#if >=1.21.5
            // 動かない向きは、-0.0 でも 0.0 になる
            if (x == 0) x = 0;
            if (y == 0) y = 0;
            if (z == 0) z = 0;
//#endif
            if (y != 0 && (y = collide(1, y)) != 0) shift(1, y);
            boolean zFirst = Math.abs(x) < Math.abs(z);
            if (zFirst && z != 0 && (z = collide(2, z)) != 0) shift(2, z);
            if (x != 0) {
                x = collide(0, x);
                if (!zFirst && x != 0) shift(0, x);
            }
            if (!zFirst && z != 0) z = collide(2, z);
            return new Vec3(x, y, z);
        } finally {
            done();
        }
    }

    /** 箱に触れる壁があれば 1、なければ 0、元の計算に任せるべきなら -1 */
    static int any(Level l, Entity e, AABB b) {
        if (busy) return -1;
        busy = true;
        try {
            return !find(l, e, b, true) ? -1 : n > 0 ? 1 : 0;
        } finally {
            done();
        }
    }

    /** 足元で一番近いブロック。元の計算に任せるべきなら null */
    static Optional<BlockPos> support(Level l, Entity e, AABB b) {
        if (busy) return null;
        busy = true;
        try {
            if (!find(l, e, b, false)) return null;
            int best = -1;
            double least = Double.MAX_VALUE;
            for (int i = 0; i < n; i++) {
                double d = pos.set(where[i * 3], where[i * 3 + 1], where[i * 3 + 2]).distToCenterSqr(e.position());
                if (d < least || d == least && (best < 0 || order(best, i) < 0)) {
                    best = i;
                    least = d;
                }
            }
            return best < 0 ? Optional.empty() : Optional.of(new BlockPos(where[best * 3], where[best * 3 + 1], where[best * 3 + 2]));
        } finally {
            done();
        }
    }

    private static int order(int a, int b) {
        for (int k : new int[]{1, 2, 0}) if (where[a * 3 + k] != where[b * 3 + k]) return where[a * 3 + k] - where[b * 3 + k];
        return 0;
    }

    private static void done() {
        for (int i = 0; i < n; i++) other[i] = null;
        mine = null;
        busy = false;
    }
}
