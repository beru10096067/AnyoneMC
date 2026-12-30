package dev.tinymcserver.app.core.server

import dev.tinymcserver.app.core.i18n.ja

/** tools/phone-agent と tools/terrain の部品が出す行を、アプリの表示言語の文にする */
object TuningLog {

    private const val TERRAIN = "[App] terrain: "
    private val added = Regex("""\[App] 使えるコアを追加:(.*)""")
    private val cores = Regex("""\[App] phone-agent: コア構成 最速(\d+)個（性能 (\d+)、次点 (\d+)）""")
    private val compared = Regex("""\[App] phone-agent: コアの比較(.*) → (.+)""")
    private val trimmed = Regex("""\[App] phone-agent: メモリ返却 (\d+) (\d+)""")

    /** 部品の行でなければそのまま返す。Forge はログの書式の後ろに付けるので、途中からでも見つける */
    fun localize(line: String): String {
        if ("[App] " !in line) return line
        val at = line.indexOf(TERRAIN)
        if (at >= 0) return terrain(line.substring(at + TERRAIN.length).trim().split(','))?.let { "[App] $it" } ?: line
        added.find(line)?.let { return "[App] " + ja("使えるコアを追加:", "CPU cores available to the server:", "服务器可用的 CPU 核心：") + it.groupValues[1] }
        cores.find(line)?.let {
            val (n, best, second) = it.destructured
            return "[App] " + ja("コア構成: 最速${n}個（性能 $best、次点 $second）", "CPU layout: $n fastest core(s) (capacity $best, next $second)", "核心构成：最快核心 $n 个（性能 $best，其次 $second）")
        }
        trimmed.find(line)?.let {
            val (before, after) = it.destructured
            return "[App] " + ja("誰も遊んでいないので、使っていないメモリを端末へ返しました: $before → $after MB", "Nobody is playing, so unused memory was returned to the phone: $before → $after MB", "没有玩家在线，已将闲置内存归还手机：$before → $after MB")
        }
        compared.find(line)?.let {
            return "[App] " + ja("コアの比較", "CPU core comparison", "核心对比") + arms(it.groupValues[1]) + " → " + arms(it.groupValues[2])
        }
        return line
    }

    private fun arms(s: String): String = s
        .replace("OS任せ", ja("OS任せ", "system default", "系统默认"))
        .replace("最速コア", ja("最速コア", "fastest core", "最快核心"))
        .replace("速いコア群", ja("速いコア群", "fast cores", "高速核心组"))

    private fun terrain(f: List<String>): String? {
        val by = if (f.getOrNull(1) == "gpu") "GPU (${f.getOrNull(2)})" else "CPU (C++)"
        return when (f[0]) {
            "ready" -> ja("地形の計算: $by で準備しました。公式の計算と比べてから使います", "Terrain: $by is ready. It is compared with the original calculation before use", "地形计算：已用 $by 准备好，将先与官方计算比对再使用")
            "on" -> ja("地形の計算: 公式と一致したので、$by で計算します", "Terrain: matches the original, now using $by", "地形计算：与官方结果一致，开始使用 $by")
            "count" -> ja("地形の計算: $by で ${f.getOrNull(6)} チャンク", "Terrain: ${f.getOrNull(6)} chunks with $by", "地形计算：$by 已计算 ${f.getOrNull(6)} 个区块")
            "diff" -> ja("地形の計算: 比べたチャンク（${f.getOrNull(2)}, ${f.getOrNull(3)}）で公式と ${f.getOrNull(1)} ブロック違い（許容範囲を超えたときだけ止めます）", "Terrain: ${f.getOrNull(1)} block(s) differ from the original in checked chunk (${f.getOrNull(2)}, ${f.getOrNull(3)}); it stops only beyond the limit", "地形计算：抽查区块（${f.getOrNull(2)}, ${f.getOrNull(3)}）与官方相差 ${f.getOrNull(1)} 个方块（仅超出允许范围时停用）")
            "custom" -> ja("地形の計算: 地形の設定が公式と違うので、元の計算を使います", "Terrain: this world uses custom terrain settings, so the original calculation is used", "地形计算：地形设置与官方不同，使用原来的计算")
            "mod" -> {
                val names = f.drop(2).joinToString(" ").split(' ').mapNotNull(::modName).distinct().joinToString(", ")
                if (f.getOrNull(1) == "shape") ja("地形の計算: Mod（$names）が地形の形を変えるので、元の計算を使います", "Terrain: a mod ($names) changes the terrain shape, so the original calculation is used", "地形计算：模组（$names）会改变地形形状，使用原来的计算")
                else ja("地形の計算: Mod（$names）に合わせて、地表と洞窟は元の順番で作ります", "Terrain: surface and caves are made in the original order for a mod ($names)", "地形计算：为配合模组（$names），地表和洞穴按原来的顺序生成")
            }
            "off" -> ja("地形の計算: 元の計算に戻しました", "Terrain: switched back to the original calculation", "地形计算：已恢复为原来的计算") + "（${f.drop(1).joinToString(",")}）"
            else -> null
        }
    }

    /** Mod の部品のクラス名から、Mod の名前にあたるところを取り出す。例: com.example.somemod.core.mixin.FooMixin → somemod */
    private fun modName(mixin: String): String? = mixin.split('.').dropLast(1)
        .let { p -> p.indexOfFirst { it == "mixin" || it == "mixins" }.let { if (it > 0) p.take(it) else p } }
        .lastOrNull { it !in setOf("core", "common", "impl", "main", "fabric", "forge", "neoforge", "") }
}
