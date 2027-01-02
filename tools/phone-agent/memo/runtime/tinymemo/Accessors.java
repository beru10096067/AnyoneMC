package tinymemo;

import java.util.Optional;

/** 外から呼べないメンバーを読むための窓口。Patcher が実装を足す */
public final class Accessors {
    public interface Poi {
        Optional<?> tiny$load(long section);
        Object tiny$height();
    }
    public interface Entities {
        Object tiny$entities();
        /** 体が分かれていて別に管理されるエンティティがいないか */
        boolean tiny$whole();
    }
    /** 行動が使う体の部分、または今は使えない部分（ビットごと）。Paper は EnumSet と違う型で持つ */
    public interface Flags { int tiny$flags(); }
    public interface Sections { Object tiny$sections(); }
}
