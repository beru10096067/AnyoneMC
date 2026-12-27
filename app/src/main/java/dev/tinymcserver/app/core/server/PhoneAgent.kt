package dev.tinymcserver.app.core.server

import android.content.Context
import dev.tinymcserver.app.core.model.InstanceConfig
import dev.tinymcserver.app.core.model.ServerType
import dev.tinymcserver.app.core.storage.Paths
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * 启动服务端时附加的原生代理（源码在 tools/phone-agent）：在类加载时改掉服务端空转等待的间隔，
 * 使空闲时的 CPU 唤醒次数从每秒数千次降到约一千次；并在游玩中自动比较大小核的分配，选用本机最快的一种。
 * Forge 1.20.1 还会附加 tools/phone-agent/memo：周围没有变化时沿用上次的计算结果。不改动任何服务端文件，也不需要模组。
 */
object PhoneAgent {

    private const val LIB = "agent/libphone-agent.so"
    private const val MEMO = "agent/phone-memo.jar"
    private const val LAUNCHER = "agent/core-launcher"

    /** 启动参数 → 本次运行期间在各 JRE 大版本上试过的结果 */
    private val usable = ConcurrentHashMap<Pair<Int, String>, Boolean>()

    /** 返回要附加的 JVM 参数；这台设备或这个 JRE 上加载不了时返回 null，服务端照常启动 */
    fun prepare(ctx: Context, cfg: InstanceConfig, major: Int, instanceDir: File): String? = runCatching {
        // エージェントは JVMTI 11 以降が前提。Java 8 では何もしないので付けない
        if (major < 11) return null
        val lib = install(ctx, LIB)
        val memo = if (usesMemo(cfg)) runCatching { install(ctx, MEMO) }.getOrNull() else null
        listOfNotNull(memo?.let { LaunchArgs.agent(lib, it) }, LaunchArgs.agent(lib)).firstOrNull { arg ->
            usable.getOrPut(major to arg) { loads(Paths.jreHome(ctx, major), arg, instanceDir) }
        }
    }.getOrNull()

    /**
     * java の前に付けるコマンド。端末が外している速いコアを足してから java に置き換わる。
     * Java の版もサーバーの種類も問わない。この端末で動かなければ空で、今までどおり起動する
     */
    fun launcher(ctx: Context, major: Int, instanceDir: File): List<String> = runCatching {
        val file = install(ctx, LAUNCHER)
        check(file.setExecutable(true, true))
        val prefix = listOf(file.absolutePath)
        prefix.takeIf { usable.getOrPut(major to file.path) { runs(prefix, Paths.jreHome(ctx, major), instanceDir) } }
    }.getOrNull().orEmpty()

    /** 改写器按 Forge 1.20.1 的方法名编写；即使版本不符，它也会因内容对不上而自行停用 */
    internal fun usesMemo(cfg: InstanceConfig): Boolean = cfg.type == ServerType.FORGE && cfg.mcVersion == "1.20.1"

    private fun install(ctx: Context, asset: String): File {
        val file = File(ctx.filesDir, asset)
        val bytes = ctx.assets.open(asset).use { it.readBytes() }
        if (!file.isFile || !file.readBytes().contentEquals(bytes)) {
            file.parentFile?.mkdirs()
            // 旧文件可能正被运行中的服务端映射，不能原地改写
            val tmp = File(file.path + ".tmp")
            tmp.writeBytes(bytes)
            check(tmp.renameTo(file))
        }
        return file
    }

    /** 代理一旦加载失败，JVM 会直接退出，所以先用 java -version 试一次 */
    internal fun loads(jreHome: File, agent: String, instanceDir: File): Boolean =
        runs(emptyList(), jreHome, instanceDir, agent)

    internal fun runs(prefix: List<String>, jreHome: File, instanceDir: File, vararg jvmArgs: String): Boolean {
        val args = prefix + File(jreHome, "bin/java").path + "-Xmx64M" + jvmArgs + "-version"
        val p = LaunchArgs.process(args, jreHome, instanceDir).start()
        return try {
            p.waitFor(20, TimeUnit.SECONDS) && p.exitValue() == 0
        } finally {
            p.destroyForcibly()
        }
    }
}
