package tinymemo;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
//#if >=1.20.5
import it.unimi.dsi.fastutil.objects.ObjectLinkedOpenHashSet;
import it.unimi.dsi.fastutil.objects.ObjectListIterator;
//#endif
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.ai.behavior.BehaviorControl;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.GoalSelector;
import net.minecraft.world.entity.ai.goal.WrappedGoal;
import net.minecraft.world.entity.schedule.Activity;

/**
 * Mob の考える処理。行動の候補を毎tickたどり直さず、平らな配列と印で持つ。
 *
 * 行動の一覧を平らにして持つことと、記憶の有無が変わるまで「始められない」を覚えておくことは、
 * Lithium / Radium (LGPL-3.0, JellySquid, 2No2Name ほか) の ai.task と同じ考え方で、書き直したもの。
 */
@SuppressWarnings({"unchecked", "rawtypes"})
final class Minds {
    // ---- 村人など（Brain） ----

    static final class OfBrain {
        /** 記憶の「ある・ない」が変わるたびに増える */
        int memories = 1;
        boolean known;
        BehaviorControl[] all;
        Activity[] activity;
        /** 活動が今の予定に入っているか、動いているか、記憶が足りずに始められないと分かったときの番号 */
        boolean[] active, running, plain;
        int[] lacking;

//#if >=26.1
        void own(Brain b) { for (Object s : b.memories.values()) ((Slot) s).tiny$set(this); }
//#endif
        void build(Brain b) {
            List<BehaviorControl> l = new ArrayList<>();
            List<Activity> a = new ArrayList<>();
            for (Object m : b.availableBehaviorsByPriority.values()) for (Object e : ((Map) m).entrySet()) {
                Map.Entry<Activity, Set<BehaviorControl>> x = (Map.Entry) e;
                for (BehaviorControl c : x.getValue()) {
                    l.add(c);
                    a.add(x.getKey());
                }
            }
            int n = l.size();
            all = l.toArray(new BehaviorControl[0]);
            activity = a.toArray(new Activity[0]);
            active = new boolean[n];
            running = new boolean[n];
            plain = new boolean[n];
            lacking = new int[n];
            for (int i = 0; i < n; i++) {
                active[i] = b.activeActivities.contains(activity[i]);
                running[i] = all[i].getStatus() == Behavior.Status.RUNNING;
                plain[i] = all[i] instanceof Behavior && !OWN_MEMORIES.get(all[i].getClass());
            }
//#if >=26.1
            own(b);
//#endif
            known = true;
        }
    }

    private static final ClassValue<Boolean> OWN_MEMORIES = Memo.overriding(Behavior.class, "net/minecraft/world/entity/ai/behavior/Behavior#hasRequiredMemories");

    static OfBrain of(Brain b) {
        Slot s = (Slot) b;
        OfBrain o = (OfBrain) s.tiny$get();
        if (o == null) s.tiny$set(o = new OfBrain());
        return o;
    }

    static void brainChanged(Object b) {
        OfBrain o = (OfBrain) ((Slot) b).tiny$get();
        if (o != null) o.known = false;
    }

//#if >=26.1
    /** 記憶の1つが書き換わる直前 */
    static void slotSet(Object slot, Object value) {
        OfBrain o = (OfBrain) ((Slot) slot).tiny$get();
        if (o != null && ((net.minecraft.world.entity.ai.memory.MemorySlot<?>) slot).hasValue() != (value != null)) o.memories++;
    }
//#endif

    static Object remember(Map m, Object key, Object value, Object brain) {
        Object old = m.put(key, value);
        if (old == null || ((Optional) old).isPresent() != ((Optional) value).isPresent()) {
            OfBrain o = (OfBrain) ((Slot) brain).tiny$get();
            if (o != null) o.memories++;
        }
        return old;
    }

    static boolean startBehaviors(Brain b, ServerLevel level, LivingEntity e) {
        if (!On.brain || !Memo.onServer() || b.getClass() != Brain.class) return false;
        OfBrain o = of(b);
        if (!o.known) o.build(b);
        else if (Memo.sample(Memo.BRAIN) && !same(o, b)) {
            Memo.mismatch(Memo.BRAIN, e);
            o.build(b);
        }
        long time = level.getGameTime();
        BehaviorControl[] all = o.all;
        for (int i = 0; i < all.length; i++) {
            // 途中で予定が変わったら、元と同じく、残りは新しい予定で判断する
            if (!o.known && !restart(o, b, all)) return true;
            if (!o.active[i] || o.running[i] && all[i].getStatus() != Behavior.Status.STOPPED) continue;
            if (o.lacking[i] == o.memories) {
                if (Memo.sample(Memo.BRAIN) && (all[i].getStatus() != Behavior.Status.STOPPED || ((Behavior) all[i]).hasRequiredMemories(e))) Memo.mismatch(Memo.BRAIN, all[i]);
                continue;
            }
            BehaviorControl c = all[i];
            if (c.getStatus() != Behavior.Status.STOPPED) { o.running[i] = true; continue; }
            if (o.plain[i]) {
                int v = o.memories;
                if (!((Behavior) c).hasRequiredMemories(e)) {
                    o.lacking[i] = v;
                    continue;
                }
            }
            c.tryStart(level, e, time);
            if (o.known) o.running[i] = c.getStatus() == Behavior.Status.RUNNING;
        }
        return true;
    }

    /** 行動の並びが同じなら続けられる。並びまで変わったら（行動の入れ替え）、この回はここまでにする */
    private static boolean restart(OfBrain o, Brain b, BehaviorControl[] was) {
        o.build(b);
        return Arrays.equals(was, o.all);
    }

    private static boolean same(OfBrain o, Brain b) {
        OfBrain x = new OfBrain();
        x.build(b);
//#if >=26.1
        o.own(b);
//#endif
        if (!Arrays.equals(x.all, o.all) || !Arrays.equals(x.active, o.active)) return false;
        // 止まったものに「動いている」の印が残るのは構わない（使う前に確かめる）。逆は困る
        for (int i = 0; i < x.running.length; i++) if (x.running[i] && !o.running[i]) return false;
        return true;
    }

    static boolean tickBehaviors(Brain b, ServerLevel level, LivingEntity e) {
        if (!On.brain || !Memo.onServer() || b.getClass() != Brain.class) return false;
        OfBrain o = of(b);
        if (!o.known) o.build(b);
        boolean[] running = o.running;
        BehaviorControl[] all = o.all;
        // 元の処理は、動かす前に一覧を作り終えている
        BehaviorControl first = null;
        int at = -1;
        ObjectArrayList<BehaviorControl> more = null;
        for (int i = 0; i < running.length; i++) if (running[i]) {
            if (all[i].getStatus() != Behavior.Status.RUNNING) { running[i] = false; continue; }
            if (first == null) { first = all[i]; at = i; }
            else {
                if (more == null) more = new ObjectArrayList<>();
                more.add(all[i]);
            }
        }
        if (first == null) return true;
        long time = level.getGameTime();
        first.tickOrStop(level, e, time);
        if (first.getStatus() != Behavior.Status.RUNNING) running[at] = false;
        // 残りの「止まった」は、次の回の上の確認で消える
        if (more != null) for (int i = 0; i < more.size(); i++) more.get(i).tickOrStop(level, e, time);
        return true;
    }

    // ---- ゾンビや動物など（GoalSelector） ----

    /** 中身が変わったことが分かる、行動の一覧 */
//#if <1.20.5
    static final class Goals extends LinkedHashSet<WrappedGoal> {
//#else
    static final class Goals extends ObjectLinkedOpenHashSet<WrappedGoal> {
//#endif
        transient int version;
        transient OfGoals known;

        @Override public boolean add(WrappedGoal g) { version++; return super.add(g); }
        @Override public boolean remove(Object g) { version++; return super.remove(g); }
        @Override public void clear() { version++; super.clear(); }
//#if <1.20.5
        @Override public Iterator<WrappedGoal> iterator() {
            Iterator<WrappedGoal> i = super.iterator();
            return new Iterator<>() {
                @Override public boolean hasNext() { return i.hasNext(); }
                @Override public WrappedGoal next() { return i.next(); }
                @Override public void remove() { version++; i.remove(); }
            };
        }
//#else
        @Override public boolean addAndMoveToFirst(WrappedGoal g) { version++; return super.addAndMoveToFirst(g); }
        @Override public boolean addAndMoveToLast(WrappedGoal g) { version++; return super.addAndMoveToLast(g); }
        @Override public WrappedGoal removeFirst() { version++; return super.removeFirst(); }
        @Override public WrappedGoal removeLast() { version++; return super.removeLast(); }
        @Override public ObjectListIterator<WrappedGoal> iterator() { return watch(super.iterator()); }
        @Override public ObjectListIterator<WrappedGoal> iterator(WrappedGoal from) { return watch(super.iterator(from)); }
        private ObjectListIterator<WrappedGoal> watch(ObjectListIterator<WrappedGoal> i) {
            return new ObjectListIterator<>() {
                @Override public boolean hasNext() { return i.hasNext(); }
                @Override public WrappedGoal next() { return i.next(); }
                @Override public boolean hasPrevious() { return i.hasPrevious(); }
                @Override public WrappedGoal previous() { return i.previous(); }
                @Override public int nextIndex() { return i.nextIndex(); }
                @Override public int previousIndex() { return i.previousIndex(); }
                @Override public void remove() { version++; i.remove(); }
            };
        }
//#endif
    }

    static final class OfGoals {
        int version, flagsAt;
        WrappedGoal[] all;
        /** 動いているもの（ビットごと） */
        long running;
        /** 使う体の部分。DYNAMIC なら毎回たずねる */
        byte[] flags;
    }

    static final class Link {
        final OfGoals of;
        final long bit;
        Link(OfGoals of, long bit) { this.of = of; this.bit = bit; }
    }

    private static final byte DYNAMIC = (byte) 0x80;
    private static final Goal.Flag[] FLAGS = Goal.Flag.values();
    private static final ClassValue<Boolean> OWN_FLAGS = Memo.overriding(Goal.class, "net/minecraft/world/entity/ai/goal/Goal#getFlags");
    private static final ClassValue<Boolean> OWN_WRAPPER = new ClassValue<>() {
        @Override protected Boolean computeValue(Class<?> c) { return c != WrappedGoal.class; }
    };
    /** どれかの行動の「使う体の部分」が後から変わるたびに増える */
    private static int flagsVersion;

    static void flagsChanged() { flagsVersion++; }

    static Set<WrappedGoal> goalSet(Set<WrappedGoal> s) {
//#if <1.20.5
        if (s.getClass() != LinkedHashSet.class) return s;
//#else
        if (s.getClass() != ObjectLinkedOpenHashSet.class) return s;
//#endif
        Goals g = new Goals();
        g.addAll(s);
        return g;
    }

    static void goalRan(WrappedGoal g) {
        Link l = (Link) ((Slot) g).tiny$get();
        if (l == null) return;
        if (g.isRunning()) l.of.running |= l.bit;
        else l.of.running &= ~l.bit;
    }

    static int mask(EnumSet<Goal.Flag> s) {
        int m = 0;
        for (Goal.Flag f : s) m |= 1 << f.ordinal();
        return m;
    }

    private static int mask(WrappedGoal g) { return ((Accessors.Flags) g).tiny$flags(); }

    private static OfGoals of(GoalSelector g) {
        if (!(g.availableGoals instanceof Goals s)) return null;
        OfGoals o = s.known;
        if (o != null && o.version == s.version && o.flagsAt == flagsVersion) return o.all == null ? null : o;
        o = new OfGoals();
        o.version = s.version;
        o.flagsAt = flagsVersion;
        s.known = o;
        if (s.size() > 64 || FLAGS.length > 7) return null;
        WrappedGoal[] all = s.toArray(new WrappedGoal[0]);
        o.flags = new byte[all.length];
        for (int i = 0; i < all.length; i++) {
            if (OWN_WRAPPER.get(all[i].getClass())) return null;
            ((Slot) all[i]).tiny$set(new Link(o, 1L << i));
            if (all[i].isRunning()) o.running |= 1L << i;
            o.flags[i] = OWN_FLAGS.get(all[i].getGoal().getClass()) ? DYNAMIC : (byte) mask(all[i]);
        }
        o.all = all;
        return o;
    }

    private static int flags(OfGoals o, int i) { return o.flags[i] == DYNAMIC ? mask(o.all[i]) : o.flags[i]; }

    private static boolean right(OfGoals o) {
        for (int i = 0; i < o.all.length; i++) {
            if (o.all[i].isRunning() != ((o.running >>> i & 1) != 0)) return false;
            if (o.flags[i] != DYNAMIC && o.flags[i] != mask(o.all[i])) return false;
        }
        return true;
    }

    static boolean goals(GoalSelector g) {
        if (!On.goals || !Memo.onServer()) return false;
        OfGoals o = of(g);
        if (o == null) return false;
        if (Memo.sample(Memo.GOALS) && !right(o)) {
            Memo.mismatch(Memo.GOALS, g);
            ((Goals) g.availableGoals).version++;
            return false;
        }
        WrappedGoal[] all = o.all;
        int off = ((Accessors.Flags) g).tiny$flags();
        for (long left = o.running; left != 0; left &= left - 1) {
            int i = Long.numberOfTrailingZeros(left);
            if ((o.running >>> i & 1) != 0 && ((off != 0 && (flags(o, i) & off) != 0) || !all[i].canContinueToUse())) all[i].stop();
        }
        Map<Goal.Flag, WrappedGoal> locks = g.lockedFlags;
        int locked = 0;
        if (!locks.isEmpty()) for (Goal.Flag f : FLAGS) {
            WrappedGoal x = locks.get(f);
            if (x == null) continue;
            if (x.isRunning()) locked |= 1 << f.ordinal();
            else locks.remove(f);
        }
        WrappedGoal last = null;
        next:
        for (int i = 0; ; i++) {
            if (o.version != ((Goals) g.availableGoals).version) {
                // 途中で行動が足されたり消されたりした。元の処理と同じく、いまの並びの続きから見る
                o = of(g);
                if (o == null) {
//#if <1.18
                    g.getRunningGoals().forEach(WrappedGoal::tick);
//#else
                    g.tickRunningGoals(true);
//#endif
                    return true;
                }
                all = o.all;
                int k = last == null ? -1 : Arrays.asList(all).indexOf(last);
                if (k >= 0) i = k + 1;
            }
            if (i >= all.length) break;
            last = all[i];
            if ((o.running >>> i & 1) != 0) continue;
            int mine = flags(o, i);
            if ((mine & off) != 0) continue;
            for (int m = mine & locked; m != 0; m &= m - 1)
                if (!locks.get(FLAGS[Integer.numberOfTrailingZeros(m)]).canBeReplacedBy(all[i])) continue next;
            if (!all[i].canUse()) continue;
            for (int m = mine; m != 0; m &= m - 1) {
                Goal.Flag f = FLAGS[Integer.numberOfTrailingZeros(m)];
                WrappedGoal x = locks.put(f, all[i]);
                if (x != null) x.stop();
            }
            locked |= mine;
            all[i].start();
        }
        run(o, true);
        return true;
    }

    static boolean goalsRun(GoalSelector g, boolean every) {
        if (!On.goals || !Memo.onServer()) return false;
        OfGoals o = of(g);
        if (o == null) return false;
        run(o, every);
        return true;
    }

    private static void run(OfGoals o, boolean every) {
        int i = 0;
        for (long left; i < 64 && (left = o.running >>> i) != 0; i++) {
            i += Long.numberOfTrailingZeros(left);
            WrappedGoal g = o.all[i];
//#if <1.18
            g.tick();
//#else
            if (every || g.requiresUpdateEveryTick()) g.tick();
//#endif
        }
    }
}
