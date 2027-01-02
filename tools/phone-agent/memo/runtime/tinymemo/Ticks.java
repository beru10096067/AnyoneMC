package tinymemo;

import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.material.FluidState;

/**
 * 草や作物の成長（ランダムtick）の抽選。元の処理は、区画ごとに3か所を選んで毎回ブロックを読む。
 * ほとんどが外れなのに、読むたびに遠いメモリを待つので、キャッシュの小さいスマホでは特に重い。
 * ここでは「成長するブロックの一覧」を区画ごとに持ち、4096 通りのくじが一覧の長さより小さいときだけ読む。
 * どのブロックが選ばれる確率も、元と同じ 1/4096 のまま。
 *
 * 一覧からくじを引く考え方は、Paper / Moonrise の最適化として知られるもの（コードは独自）。
 */
final class Ticks {
    private static final LevelChunkSection[] NONE = {};
    private static final int UNKNOWN = -1, REBUILD = 4096, BUDGET = 48;

    private final LevelChunkSection[] sections;
    private final short[][] at;
    /** 一覧の長さ。UNKNOWN なら、まだ作っていない */
    private final int[] n;
    private int age;

    private static long seed = System.nanoTime() | 1, now = Long.MIN_VALUE;
    private static int budget;

    private Ticks(LevelChunkSection[] s, int age) {
        sections = s.clone();
        at = new short[s.length][];
        n = new int[s.length];
        Arrays.fill(n, UNKNOWN);
        this.age = age;
    }

    static boolean grows(BlockState b) { return b.isRandomlyTicking() || b.getFluidState().isRandomlyTicking(); }

    private static long next() {
        long x = seed;
        x ^= x << 13; x ^= x >>> 7; x ^= x << 17;
        seed = x;
        return x * 0x2545F4914F6CDD1DL;
    }

    /** chunk.getSections() の代わりに呼ばれる。ここで済ませたら空を返し、元のくり返しを何もせず終わらせる */
    static LevelChunkSection[] run(LevelChunk c, ServerLevel level, int speed) {
        LevelChunkSection[] all = c.getSections();
        Slot slot = (Slot) c;
        Ticks t = (Ticks) slot.tiny$get();
        // 区画を直接書き換える Mod があっても、いずれ正しくなるように、ときどき作り直す
        if (t == null || --t.age < 0 || t.sections.length != all.length)
            slot.tiny$set(t = new Ticks(all, t == null ? (int) (next() >>> 52) : REBUILD));
        long time = level.getGameTime();
        if (time != now) { now = time; budget = BUDGET; }
        int[] n = t.n;
        long bits = 0;
        int left = 0;
        for (int i = 0; i < n.length; i++) {
//#if <1.18
            if (t.sections[i] != all[i]) { // 空だった所に区画ができた
                t.sections[i] = all[i];
                n[i] = UNKNOWN;
            }
//#endif
            if (n[i] == 0) continue;
            if (n[i] < 0 && !t.build(i)) {
                direct(c, level, all[i], i, speed);
                continue;
            }
            for (int k = 0; k < speed; k++) {
                if (left == 0) { bits = next(); left = 5; }
                // xorshift* は上の桁ほど質がよいので、上から使う
                int r = (int) (bits >>> 52);
                bits <<= 12;
                left--;
                if (r < n[i]) {
                    if (Memo.sample(Memo.TICK) && !t.right(i)) Memo.mismatch(Memo.TICK, c.getPos());
                    if (r < n[i]) t.hit(c, level, i, t.at[i][r]);
                }
            }
        }
        return NONE;
    }

    private void hit(LevelChunk c, ServerLevel level, int i, int p) {
        tick(c, level, sections[i], i, p & 15, p >> 8 & 15, p >> 4 & 15);
    }

    private static void tick(LevelChunk c, ServerLevel level, LevelChunkSection s, int i, int x, int y, int z) {
        BlockState b = s.getBlockState(x, y, z);
        FluidState f = b.getFluidState();
        if (!b.isRandomlyTicking() && !f.isRandomlyTicking()) return;
        ChunkPos at = c.getPos();
        BlockPos pos = new BlockPos((at.x << 4) + x, ((i + Memo.bottom(c)) << 4) + y, (at.z << 4) + z);
        if (b.isRandomlyTicking()) b.randomTick(level, pos, level.getRandom());
        if (f.isRandomlyTicking()) f.randomTick(level, pos, level.getRandom());
    }

    /** 一覧がまだない区画は、元と同じように直接読む */
    private static void direct(LevelChunk c, ServerLevel level, LevelChunkSection s, int i, int speed) {
//#if <1.18
        if (s == null) return;
//#endif
        if (!s.isRandomlyTicking()) return;
        for (int k = 0; k < speed; k++) {
            int p = (int) (next() >>> 52);
            tick(c, level, s, i, p & 15, p >> 8, p >> 4 & 15);
        }
    }

    /** 参加直後に重くならないよう、1tickに作る数を限る */
    private boolean build(int i) {
        if (budget <= 0) return false;
        LevelChunkSection s = sections[i];
//#if <1.18
        if (s == null) {
            n[i] = 0;
            return true;
        }
//#endif
        if (s.isRandomlyTicking() && Memo.has(s, Ticks::grows)) {
            budget--;
            scan(i);
        } else {
            n[i] = 0;
        }
        Memo.OfSection o = Memo.OfSection.of(s);
        o.ticks = this;
        o.index = i;
        return true;
    }

    private void scan(int i) {
        LevelChunkSection s = sections[i];
        short[] l = new short[64];
        int k = 0;
        for (int p = 0; p < 4096; p++) if (grows(s.getBlockState(p & 15, p >> 8, p >> 4 & 15))) {
            if (k == l.length) l = Arrays.copyOf(l, k * 2);
            l[k++] = (short) p;
        }
        at[i] = l;
        n[i] = k;
    }

    void changed(int i, int p, BlockState old, BlockState b) {
        if (n[i] < 0) return;
        boolean was = grows(old), is = grows(b);
        if (was == is) return;
        short[] l = at[i];
        int k = n[i];
        if (is) {
            if (l == null) at[i] = l = new short[16];
            else if (k == l.length) at[i] = l = Arrays.copyOf(l, k * 2);
            l[k] = (short) p;
            n[i] = k + 1;
            return;
        }
        for (int j = 0; j < k; j++) if (l[j] == p) {
            l[j] = l[k - 1];
            n[i] = k - 1;
            return;
        }
        n[i] = UNKNOWN;
    }

    /** 確認用: 一覧が、いまのブロックと合っているか */
    boolean right(int i) {
        if (n[i] < 0) return true;
        short[] had = n[i] == 0 ? new short[0] : Arrays.copyOf(at[i], n[i]);
        scan(i);
        short[] has = Arrays.copyOf(at[i], n[i]);
        Arrays.sort(had);
        Arrays.sort(has);
        return Arrays.equals(had, has);
    }
}
