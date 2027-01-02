package dev.tinymcserver.app.core.server

import android.content.Context
import android.os.Build
import dev.tinymcserver.app.core.model.InstanceConfig
import dev.tinymcserver.app.core.model.ServerType
import dev.tinymcserver.app.core.storage.Paths
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile

/**
 * 启动服务端时附加的原生代理（源码在 tools/phone-agent）：在类加载时改掉服务端空转等待的间隔，
 * 使空闲时的 CPU 唤醒次数从每秒数千次降到约一千次；并在游玩中自动比较大小核的分配，选用本机最快的一种。
 * 対応する版（tools/terrain/versions.txt）では tools/terrain も付け、地形を GPU か C++ で計算する。
 * tools/phone-agent/memo（版の一覧は versions.txt）も付け、まわりが変わっていない間は前の計算の結果を使い回す。
 * 不改动任何服务端文件，也不需要模组。
 */
object PhoneAgent {

    private const val LIB = "agent/libphone-agent.so"
    private const val MEMO = "agent/phone-memo.jar"
    private const val LAUNCHER = "agent/core-launcher"

    private const val TERRAIN = "agent/libterrain.so"
    private const val TERRAIN_JAR = "agent/terrain.jar"
    private const val TERRAIN_PROBE = "agent/terrain-probe"

    /** 启动参数 → 本次运行期间在各 JRE 大版本上试过的结果 */
    private val usable = ConcurrentHashMap<Pair<Int, String>, Boolean>()

    /** 返回要附加的 JVM 参数；这台设备或这个 JRE 上加载不了的不会附加，服务端照常启动 */
    fun prepare(ctx: Context, cfg: InstanceConfig, major: Int, instanceDir: File): List<String> =
        phone(ctx, cfg, major, instanceDir) + listOfNotNull(terrain(ctx, cfg, major, instanceDir))

    private fun phone(ctx: Context, cfg: InstanceConfig, major: Int, instanceDir: File): List<String> = runCatching {
        val lib = install(ctx, LIB)
        val memo = if (usesMemo(cfg)) runCatching { install(ctx, MEMO).takeIf { knowsMemo(it, cfg) } }.getOrNull() else null
        listOfNotNull(memo?.let { memoArgs(lib, it, cfg) }, listOf(LaunchArgs.agent(lib))).firstOrNull { args ->
            usable.getOrPut(major to args.joinToString(" ")) { runs(emptyList(), Paths.jreHome(ctx, major), instanceDir, *args.toTypedArray()) }
        }
    }.getOrNull().orEmpty()

    /** 部品には、対応する版と種類ごとの表が入っている */
    internal fun knowsMemo(jar: File, cfg: InstanceConfig): Boolean =
        ZipFile(jar).use { it.getEntry("v/${cfg.mcVersion}/${cfg.typeKey}.txt") != null }

    internal fun memoArgs(lib: File, jar: File, cfg: InstanceConfig): List<String> =
        listOf(LaunchArgs.agent(lib, jar), "-Danyone.memo=${cfg.mcVersion},${cfg.typeKey}")

    /** 地形の計算を速くする部品。GPUが使えない端末では、同じ計算をCPUで行う */
    private fun terrain(ctx: Context, cfg: InstanceConfig, major: Int, instanceDir: File): String? = runCatching {
        if (!usesTerrain(cfg, major)) return null
        val lib = install(ctx, TERRAIN)
        val jar = install(ctx, TERRAIN_JAR)
        if (!knows(jar, cfg.mcVersion)) return null
        val arg = terrainArg(lib, jar, cfg.mcVersion, gpuUsable(ctx))
        arg.takeIf { usable.getOrPut(major to arg) { loads(Paths.jreHome(ctx, major), arg, instanceDir) } }
    }.getOrNull()

    private val STANDARD = setOf(ServerType.VANILLA, ServerType.FABRIC, ServerType.FORGE, ServerType.NEOFORGE)

    /** 地形の部品のクラスは Java 17 用。Paper 系は地形の作りが違うので付けない */
    internal fun usesTerrain(cfg: InstanceConfig, major: Int): Boolean = major >= 17 && cfg.type in STANDARD

    /** 計算の使い回しは、Paper が作り直していない所だけなら Paper と Purpur でも使える */
    internal fun usesMemo(cfg: InstanceConfig): Boolean = cfg.type in STANDARD || cfg.type in setOf(ServerType.PAPER, ServerType.PURPUR)

    /** 対応する版は部品の中に入っている。版が増えても、アプリ側に一覧を持たなくてよい */
    internal fun knows(jar: File, version: String): Boolean = ZipFile(jar).use { it.getEntry("$version/targets.txt") != null }

    internal fun terrainArg(lib: File, jar: File, version: String, gpu: Boolean): String =
        LaunchArgs.agent(lib, jar) + "," + version + if (gpu) "" else ",cpu"

    /**
     * この端末のGPUで地形を正しく速く計算できるか。別のプロセスで1回だけ試して覚えておき、
     * OSかアプリが新しくなったら試し直す。
     */
    @Synchronized
    private fun gpuUsable(ctx: Context): Boolean = runCatching {
        val probe = install(ctx, TERRAIN_PROBE)
        check(probe.setExecutable(true, true))
        decideGpu(gpuFile(ctx), gpuKey(ctx)) {
            val out = File(ctx.cacheDir, "terrain-probe.txt")
            val p = ProcessBuilder(probe.absolutePath).redirectErrorStream(true).redirectOutput(out).start()
            try {
                if (p.waitFor(60, TimeUnit.SECONDS)) "${if (p.exitValue() == 0) "gpu" else "cpu"} ${out.readText().trim()}" else "cpu timeout"
            } finally {
                p.destroyForcibly()
            }
        }
    }.getOrDefault(false)

    /** 試している途中で端末ごと止まったときに繰り返さないよう、先に「使わない」と書いてから試す */
    internal fun decideGpu(file: File, key: String, probe: () -> String): Boolean {
        val known = runCatching { file.readLines() }.getOrDefault(emptyList())
        val result = if (known.size == 2 && known[0] == key) known[1] else {
            file.writeText("$key\ncpu unfinished")
            probe().replace('\n', ' ').also { file.writeText("$key\n$it") }
        }
        return result.startsWith("gpu")
    }

    /** GPUを使っていたサーバーがネイティブ層で落ちたら、次からこの端末ではGPUを使わない。変えたときだけ true */
    fun serverCrashed(ctx: Context, exitCode: Int): Boolean = runCatching {
        if (exitCode !in NATIVE_CRASH || !gpuUsable(ctx)) return false
        gpuFile(ctx).writeText("${gpuKey(ctx)}\ncpu crashed $exitCode")
        true
    }.getOrDefault(false)

    /** SIGILL、SIGABRT、SIGBUS、SIGSEGV。メモリ不足や終了の操作（SIGKILL、SIGTERM）は含めない */
    private val NATIVE_CRASH = setOf(132, 134, 135, 139)
    private fun gpuFile(ctx: Context) = File(ctx.filesDir, "agent/terrain-gpu.txt")
    private fun gpuKey(ctx: Context): String =
        Build.FINGERPRINT + " " + ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime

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
