package dev.tinymcserver.app.core.server

import dev.tinymcserver.app.core.model.JreVersion

/** MC 版本比较与 JRE 匹配 */
object VersionUtil {

    /** 将形如 "1.21.4" / "26.2" 的版本解析为可比较的数字串 */
    fun parse(v: String): List<Int> {
        val core = v.substringBefore('-').substringBefore('+')
        return core.split('.').mapNotNull { it.toIntOrNull() }
    }

    /** a > b 返回正；相等 0；小于 负数 */
    fun compare(a: String, b: String): Int {
        val x = parse(a)
        val y = parse(b)
        val n = maxOf(x.size, y.size)
        for (i in 0 until n) {
            val xi = x.getOrElse(i) { 0 }
            val yi = y.getOrElse(i) { 0 }
            if (xi != yi) return xi - yi
        }
        return 0
    }

    /** 是否稳定发行版（排除快照/预发布） */
    fun isStable(v: String): Boolean =
        !v.contains("-pre") && !v.contains("-rc") && !v.contains("snapshot") &&
            !v.startsWith("b") && v.firstOrNull()?.isDigit() == true

    private val weeklyRe = Regex("""^(\d{2})w(\d{2}).*""")

    /** [mcVersion] が [target] より前か。番号の無い週次スナップショット（17w43a など）は、開発していた版とみなす */
    fun isBefore(mcVersion: String, target: String): Boolean {
        val weekly = weeklyRe.find(mcVersion)
        val number = when {
            weekly != null -> (weekly.groupValues[1] + weekly.groupValues[2]).toInt().let {
                when {
                    it < 1743 -> "1.12"
                    it < 1843 -> "1.13"
                    it < 2119 -> "1.16"
                    else -> return false
                }
            }
            mcVersion.startsWith("3D Shareware") -> "1.14"
            else -> mcVersion
        }
        return compare(number, target) < 0
    }

    /**
     * 按 MC 版本推荐 JRE：
     *  - 26.x 及以后（新编号） -> 25
     *  - 1.20.5 ~ 1.21.x        -> 21
     *  - 1.17 ~ 1.20.4          -> 17
     *  - 1.16 及更早            -> 8
     */
    fun recommendJre(mcVersion: String): JreVersion {
        // 周快照命名（25w14a）：Mojang 从 21w19a 起要求 Java 16+，从 24w14a 起要求 Java 21
        weeklyRe.find(mcVersion)?.let { m ->
            val week = m.groupValues[1].toInt() * 100 + m.groupValues[2].toInt()
            return when {
                week < 2119 -> JreVersion.JRE8
                week < 2414 || mcVersion == "24w14potato" -> JreVersion.JRE17
                week < 2600 -> JreVersion.JRE21
                else -> JreVersion.JRE25
            }
        }
        if (mcVersion.startsWith("3D Shareware")) return JreVersion.JRE8
        val p = parse(mcVersion)
        if (p.isEmpty()) return JreVersion.JRE21
        val major = p[0]
        if (major >= 26) return JreVersion.JRE25
        val minor = p.getOrElse(1) { 0 }
        val patch = p.getOrElse(2) { 0 }
        return when {
            major > 1 -> JreVersion.JRE25
            minor >= 21 -> JreVersion.JRE21
            minor == 20 && patch >= 5 -> JreVersion.JRE21
            minor >= 17 -> JreVersion.JRE17
            else -> JreVersion.JRE8
        }
    }
}
