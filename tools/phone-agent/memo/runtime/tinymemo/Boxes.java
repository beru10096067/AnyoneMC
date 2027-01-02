//#if >=1.18
package tinymemo;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
//#if >=1.19.3
import net.minecraft.util.AbortableIterationConsumer;
//#endif
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntitySection;
import net.minecraft.world.phys.AABB;

/** 1区画にいるエンティティの当たり判定を、入った順に数値で並べたもの。箱が変わるたびに書き写す */
final class Boxes {
    private double[] at = new double[6 * 4];
    private Entity[] who = new Entity[4];
    private int n;

    void put(int i, AABB b) {
        double[] a = at;
        i *= 6;
        a[i] = b.minX; a[i + 1] = b.maxX; a[i + 2] = b.minZ; a[i + 3] = b.maxZ; a[i + 4] = b.minY; a[i + 5] = b.maxY;
    }

    void add(Entity e) {
        if (n == who.length) {
            who = Arrays.copyOf(who, n * 2);
            at = Arrays.copyOf(at, n * 12);
        }
        who[n] = e;
        Memo.OfEntity o = Memo.OfEntity.of(e);
        o.boxes = this;
        o.index = n;
        put(n++, e.bb);
    }

    void remove(Entity e) {
        Memo.OfEntity o = Memo.OfEntity.of(e);
        int i = o.index;
        if (o.boxes != this || i >= n || who[i] != e) {
            for (i = 0; i < n && who[i] != e; i++);
            if (i == n) return;
        }
        if (o.boxes == this) o.boxes = null;
        n--;
        System.arraycopy(who, i + 1, who, i, n - i);
        System.arraycopy(at, i * 6 + 6, at, i * 6, (n - i) * 6);
        who[n] = null;
        for (; i < n; i++) {
            Memo.OfEntity k = Memo.OfEntity.of(who[i]);
            if (k.boxes == this) k.index = i;
        }
    }

    boolean any(AABB q) {
        for (int i = 0, k = 0; i < n; i++, k += 6)
            if (at[k] < q.maxX && at[k + 1] > q.minX && at[k + 2] < q.maxZ && at[k + 3] > q.minZ && at[k + 4] < q.maxY && at[k + 5] > q.minY) return true;
        return false;
    }

//#if >=1.19.3
    AbortableIterationConsumer.Continuation near(AABB q, AbortableIterationConsumer<Entity> then) {
//#else
    void near(AABB q, java.util.function.Consumer<Entity> then) {
//#endif
        double x0 = q.minX, y0 = q.minY, z0 = q.minZ, x1 = q.maxX, y1 = q.maxY, z1 = q.maxZ;
        for (int i = 0, k = 0; i < n; i++, k += 6) {
            double[] a = at;
            if (a[k] < x1 && a[k + 1] > x0 && a[k + 2] < z1 && a[k + 3] > z0 && a[k + 4] < y1 && a[k + 5] > y0) {
//#if >=1.19.3
                if (then.accept(who[i]).shouldAbort()) return AbortableIterationConsumer.Continuation.ABORT;
//#else
                then.accept(who[i]);
//#endif
            }
        }
//#if >=1.19.3
        return AbortableIterationConsumer.Continuation.CONTINUE;
//#endif
    }

    /** 確認用: 元の探し方と、同じ相手が同じ順に見つかるか */
    boolean right(EntitySection<?> s, AABB q) {
        List<Object> had = new ArrayList<>(), has = new ArrayList<>();
        s.getEntities().forEach(e -> { if (((Entity) e).getBoundingBox().intersects(q)) had.add(e); });
        near(q, e -> {
            has.add(e);
//#if >=1.19.3
            return AbortableIterationConsumer.Continuation.CONTINUE;
//#endif
        });
        return had.size() == has.size() && java.util.stream.IntStream.range(0, had.size()).allMatch(i -> had.get(i) == has.get(i));
    }
}
//#endif
