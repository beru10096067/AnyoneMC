package dev.tinymcserver.app.core.server

import dev.tinymcserver.app.core.i18n.AppLanguage
import dev.tinymcserver.app.core.i18n.I18n
import dev.tinymcserver.app.core.model.InstanceConfig
import dev.tinymcserver.app.core.model.InstanceState
import dev.tinymcserver.app.core.model.ServerType
import dev.tinymcserver.app.core.util.HeapAdvisor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ServerRulesTest {

    @get:Rule val tmp = TemporaryFolder()

    @Test fun `java の前に付けるコマンドは、動くと確かめてから使う`() {
        val jre = File(System.getProperty("java.home")!!)
        assertTrue(PhoneAgent.runs(listOf("/usr/bin/env"), jre, tmp.root))
        assertFalse(PhoneAgent.runs(listOf("/bin/false"), jre, tmp.root))
    }

    @Test
    fun `計算の使い回しは、部品に表がある版と種類だけに付ける`() {
        val jar = File(tmp.root, "m.jar")
        ZipOutputStream(jar.outputStream()).use { it.putNextEntry(ZipEntry("v/1.21.1/fabric.txt")) }
        val cfg = InstanceConfig("a", "fabric", "1.21.1")
        assertTrue(PhoneAgent.knowsMemo(jar, cfg))
        assertFalse(PhoneAgent.knowsMemo(jar, cfg.copy(typeKey = "forge")))
        assertFalse(PhoneAgent.knowsMemo(jar, cfg.copy(mcVersion = "1.21")))
        assertEquals(listOf("-agentpath:/a/p.so=/a/m.jar", "-Danyone.memo=1.21.1,fabric"), PhoneAgent.memoArgs(File("/a/p.so"), File("/a/m.jar"), cfg))
    }

    @Test fun `版ごとの部品は対応する種類と版だけに付ける`() {
        for (type in listOf("vanilla", "fabric", "forge", "neoforge")) {
            assertTrue(PhoneAgent.usesTerrain(InstanceConfig("a", type, "1.20.1"), 17))
            assertTrue(PhoneAgent.usesMemo(InstanceConfig("a", type, "1.16.5")))
        }
        for (type in listOf("paper", "purpur", "folia", "gale")) {
            assertFalse(PhoneAgent.usesTerrain(InstanceConfig("a", type, "1.20.1"), 17))
            assertEquals(type == "paper" || type == "purpur", PhoneAgent.usesMemo(InstanceConfig("a", type, "1.20.1")))
        }
        assertFalse(PhoneAgent.usesTerrain(InstanceConfig("a", "vanilla", "1.16.5"), 11))
        val jar = File(tmp.root, "t.jar")
        ZipOutputStream(jar.outputStream()).use { it.putNextEntry(ZipEntry("1.21.1/targets.txt")) }
        assertTrue(PhoneAgent.knows(jar, "1.21.1"))
        assertFalse(PhoneAgent.knows(jar, "1.21"))
        assertEquals("-agentpath:/a/t.so=/a/t.jar,1.21.1,cpu", PhoneAgent.terrainArg(File("/a/t.so"), File("/a/t.jar"), "1.21.1", false))
    }

    @Test fun `GPUは1回だけ試し、途中で止まった端末では使わない`() {
        val f = File(tmp.root, "gpu.txt")
        assertTrue(PhoneAgent.decideGpu(f, "os1") { "gpu 99/689ms Mali" })
        assertTrue(PhoneAgent.decideGpu(f, "os1") { error("2回目は試さない") })
        assertFalse(PhoneAgent.decideGpu(f, "os2") { "cpu slow" })
        runCatching { PhoneAgent.decideGpu(f, "os3") { error("途中で止まった") } }
        assertFalse(PhoneAgent.decideGpu(f, "os3") { "gpu" })
    }

    @Test fun `部品の行はアプリの言語で出る`() {
        val before = I18n.current
        try {
            val on = "[12:00:00] [main/INFO] [STDOUT/]: [App] terrain: on,gpu,Mali-G925,1,20.0,"
            I18n.current = AppLanguage.JA
            assertEquals("[App] 地形の計算: 公式と一致したので、GPU (Mali-G925) で計算します", TuningLog.localize(on))
            assertEquals("[App] 地形の計算: Mod（yungscavebiomes）が地形の形を変えるので、元の計算を使います",
                TuningLog.localize("[App] terrain: mod,shape,com.yungnickyoung.minecraft.yungscavebiomes.mixin.frosted_caves.AquiferMixin"))
            assertEquals("[App] 地形の計算: Mod（environmental, moonrise）に合わせて、地表と洞窟は元の順番で作ります",
                TuningLog.localize("[App] terrain: mod,chain,com.teamabnormals.environmental.core.mixin.SurfaceSystemMixin ca.spottedleaf.moonrise.mixin.chunk_system.ChunkStatusMixin ca.spottedleaf.moonrise.mixin.chunk_system.ChunkStepMixin"))
            I18n.current = AppLanguage.EN
            assertEquals("[App] Terrain: matches the original, now using GPU (Mali-G925)", TuningLog.localize(on))
            assertEquals("[App] CPU core comparison  system default 5.0ms  fastest core 4.0ms  fast cores 4.5ms → fastest core",
                TuningLog.localize("[App] phone-agent: コアの比較  OS任せ 5.0ms  最速コア 4.0ms  速いコア群 4.5ms → 最速コア"))
            assertEquals("[App] Nobody is playing, so unused memory was returned to the phone: 2111 → 649 MB",
                TuningLog.localize("[App] phone-agent: メモリ返却 2111 649"))
            I18n.current = AppLanguage.ZH
            assertEquals("[App] 服务器可用的 CPU 核心： 4 5 6 → 4 5 6 7", TuningLog.localize("[App] 使えるコアを追加: 4 5 6 → 4 5 6 7"))
            assertEquals("[App] 核心构成：最快核心 1 个（性能 1024，其次 900）", TuningLog.localize("[App] phone-agent: コア構成 最速1個（性能 1024、次点 900）"))
            assertEquals("[App] terrain: later,x", TuningLog.localize("[App] terrain: later,x"))
        } finally {
            I18n.current = before
        }
    }

    @Test fun `exit state`() {
        assertEquals(InstanceState.STOPPED, LifecyclePolicy.finalState(true, 143, true))
        assertEquals(InstanceState.STOPPED, LifecyclePolicy.finalState(false, 0, true))
        assertEquals(InstanceState.CRASHED, LifecyclePolicy.finalState(false, 0, false))
        assertEquals(InstanceState.CRASHED, LifecyclePolicy.finalState(false, 134, true))
    }

    @Test fun `restart counter resets after a stable run`() {
        assertEquals(1, LifecyclePolicy.nextRestart(0, 1000))
        assertNull(LifecyclePolicy.nextRestart(5, 1000))
        assertEquals(1, LifecyclePolicy.nextRestart(5, LifecyclePolicy.STABLE_MS))
    }

    @Test fun `save confirmation lines`() {
        assertEquals(true, LogParser.saveResult("[12:00:00] [Server thread/INFO]: Saved the game"))
        assertNull(LogParser.saveResult("[12:00:00] [Server thread/INFO]: <Steve> Saved the game"))
        assertNull(LogParser.saveResult("[12:00:00] [Server thread/INFO]: Automatic saving is now disabled"))
        assertEquals(false, LogParser.saveResult("[12:00:00] [Server thread/INFO]: Unknown or incomplete command, see below for error"))
    }

    @Test fun `crash report name matches what the JVM writes`() {
        assertTrue(CrashDiagnostics.isReport("hs_err_985.log"))
        assertTrue(CrashDiagnostics.isReport("hs_err_pid985.log"))
        val f = File(tmp.root, "hs_err_1.log").apply { writeText("# SIGSEGV\n"); setLastModified(1_000_000) }
        assertEquals(f, CrashDiagnostics.readHsErr(tmp.root)!!.first)
        assertNull(CrashDiagnostics.readHsErr(tmp.root, since = 2_000_000))
    }

    @Test fun `xms never exceeds xmx`() {
        fun args(java: Int, xmx: Int) = LaunchArgs.build(
            File("/jre"), InstanceConfig("a", jreMajor = java, xmsMb = 4096, xmxMb = xmx), tmp.root, File("server.jar"),
        )
        assertTrue(args(8, 2048).containsAll(listOf("-Xms2048M", "-Xmx2048M")))
        assertTrue(args(21, 2048).containsAll(listOf("-XX:InitialHeapSize=2048M", "-XX:MinHeapSize=256M", "-Xmx2048M")))
        assertTrue("-XX:MinHeapSize=128M" in args(17, 128))
    }

    @Test fun `使っていないメモリは、無人が続いたときだけ返す`() {
        val f = MemoryTrim.file(tmp.root).apply { parentFile!!.mkdirs(); writeText("") }
        val t = MemoryTrim(f)
        t.reset()
        assertFalse(f.exists())
        var now = 1_000_000L
        /** この時間だけ進め、頼みが出たら受け取る（部品の代わりに消す） */
        fun after(ms: Long, players: Int = 0, busy: Boolean = false, used: Long = 2000): Boolean {
            now += ms
            t.tick(players, busy, used, now)
            return f.delete()
        }
        assertFalse(after(0))
        assertFalse(after(MemoryTrim.IDLE_MS - 1))
        assertTrue(after(1))
        // 返した直後の大きさを覚え、はっきり増えるまでは頼まない
        assertFalse(after(MemoryTrim.SETTLE_MS, used = 600))
        assertFalse(after(MemoryTrim.AGAIN_MS, used = 700))
        assertTrue(after(5_000, used = 800))
        // 人がいる間、地形を作っている間は頼まない
        assertFalse(after(MemoryTrim.AGAIN_MS, players = 1))
        assertFalse(after(MemoryTrim.AGAIN_MS, busy = true))
        assertFalse(after(MemoryTrim.IDLE_MS))
        assertTrue(after(MemoryTrim.IDLE_MS))
        // 部品が受け取る前に人が来たら取りやめる
        f.writeText("")
        t.tick(1, false, 2000, now)
        assertFalse(f.exists())
    }

    @Test fun `heap suggestion for common phones`() {
        assertEquals(4096, HeapAdvisor.defaultXmx(11_300))
        assertEquals(3072, HeapAdvisor.defaultXmx(7_400))
        assertEquals(8192, HeapAdvisor.maxXmx(11_300))
    }

    @Test fun `mods folder only for mod loaders`() {
        assertEquals("mods", ServerType.FABRIC.contentDirName)
        assertEquals("mods", ServerType.FORGE.contentDirName)
        assertEquals("mods", ServerType.NEOFORGE.contentDirName)
        assertEquals("plugins", ServerType.PAPER.contentDirName)
    }

    @Test fun `forge versions and builds`() {
        val promos = """{"promos":{"1.16.5-recommended":"36.2.34","1.7.10_pre4-latest":"10.12.2.1149",
            "1.20.1-latest":"47.4.9","1.20.1-recommended":"47.4.0","1.21-latest":"51.0.33","1.21.10-latest":"60.1.18","26.2-latest":"65.1.10"}}"""
        val none = { error("この版では一覧を取りに行かない") }
        assertEquals(listOf("26.2", "1.21.10", "1.21", "1.20.1", "1.16.5"), ServerProvider.parseForgeVersions(promos))
        val b = ServerProvider.parseForgeBuild(promos, "1.20.1", none)!!
        assertEquals("1.20.1-47.4.0", b.version)
        assertEquals(
            "https://maven.minecraftforge.net/net/minecraftforge/forge/1.20.1-47.4.0/forge-1.20.1-47.4.0-installer.jar",
            b.installerUrl,
        )
        assertEquals("1.21-51.0.33", ServerProvider.parseForgeBuild(promos, "1.21", none)!!.version)
        assertNull(ServerProvider.parseForgeBuild(promos, "1.18", none))
    }

    @Test fun `古い Forge は配布元の一覧から正しい番号を探す`() {
        val promos = """{"promos":{"1.7.10-recommended":"10.13.4.1614","1.8.9-recommended":"11.15.1.2318",
            "1.6.4-recommended":"9.11.1.1345","1.5.2-recommended":"7.8.1.738","1.10-latest":"12.18.0.2000"}}"""
        val meta = {
            listOf("1.7.10-10.13.4.1614-1.7.10", "1.8.9-11.15.1.2318-1.8.9", "1.6.4-9.11.1.1345", "1.10-12.18.0.2000-1.10.0")
                .joinToString("") { "<version>$it</version>" }
        }
        fun build(mc: String) = ServerProvider.parseForgeBuild(promos, mc, meta)?.version
        // 1.5.2 は導入に必要なファイルが配布元から消えているので出さない
        assertEquals(listOf("1.10", "1.8.9", "1.7.10", "1.6.4"), ServerProvider.parseForgeVersions(promos))
        assertEquals("1.7.10-10.13.4.1614-1.7.10", build("1.7.10"))
        assertEquals("1.6.4-9.11.1.1345", build("1.6.4"))
        assertEquals("1.10-12.18.0.2000-1.10.0", build("1.10"))
    }

    @Test fun `版ごとの Java`() {
        // 右は Mojang の公式の一覧にある javaVersion（5〜8 は 8、16 は 17 にまとめる）
        mapOf(
            "1.2.5" to 8, "1.7.10" to 8, "1.12.2" to 8, "1.16.5" to 8, "1.14_combat-0" to 8, "3D Shareware v1.34" to 8,
            "13w16a" to 8, "20w45a" to 8, "21w18a" to 8, "21w19a" to 17, "1.17" to 17, "1.20.4" to 17, "24w13a" to 17,
            "24w14potato" to 17, "24w14a" to 21, "1.20.5" to 21, "25w46a" to 21, "1.21.11" to 21, "26.1" to 25,
        ).forEach { (mc, java) -> assertEquals(mc, java, VersionUtil.recommendJre(mc).major) }
    }

    @Test fun `週次の版も前後を比べられる`() {
        assertTrue(VersionUtil.isBefore("1.12.2", "1.13"))
        assertFalse(VersionUtil.isBefore("1.13", "1.13"))
        assertTrue(VersionUtil.isBefore("17w31a", "1.13"))
        assertFalse(VersionUtil.isBefore("18w50a", "1.14"))
        assertFalse(VersionUtil.isBefore("21w19a", "1.17"))
        assertFalse(VersionUtil.isBefore("26.1", "1.13"))
        assertFalse(LegacyServer.hasForceload("1.13"))
        assertTrue(LegacyServer.hasForceload("1.13.1"))
        assertEquals("save-all", LegacyServer.saveCommand("1.8.8"))
        assertEquals("save-all flush", LegacyServer.saveCommand("1.13"))
    }

    @Test fun `Java 8 の起動コマンド`() {
        val args = File(tmp.root, "forge-args.txt").apply { writeText("-jar forge-1.12.2.jar\n") }
        val cfg = InstanceConfig("a", "forge", "1.12.2", jreMajor = 8)
        LegacyServer.prepare(cfg, tmp.root)
        val cmd = LaunchArgs.build(File("/jre"), cfg, tmp.root, args)
        assertEquals(listOf("-jar", "forge-1.12.2.jar", "nogui"), cmd.takeLast(3))
        assertTrue(cmd.none { it.startsWith("@") })
        assertTrue("-Dlog4j.configurationFile=${File(tmp.root, "log4j2-anyonemc.xml").absolutePath}" in cmd)
    }

    @Test fun `Log4j の欠陥をふさぐ設定を付ける版`() {
        fun args(type: String, mc: String): List<String> {
            val cfg = InstanceConfig("a", type, mc, jreMajor = VersionUtil.recommendJre(mc).major)
            LegacyServer.prepare(cfg, tmp.root)
            return LegacyServer.jvmArgs(cfg, tmp.root)
        }
        fun replaced(type: String, mc: String) = args(type, mc).any { it.startsWith("-Dlog4j.configurationFile=") }
        assertTrue(replaced("vanilla", "1.7.10") && replaced("purpur", "1.16.5") && replaced("paper", "1.12.2"))
        // 1.11.2 以前の Paper はこの設定で固まる
        assertFalse(replaced("paper", "1.8.8"))
        assertEquals(listOf("-Dlog4j2.formatMsgNoLookups=true"), args("vanilla", "1.18"))
        assertEquals(emptyList<String>(), args("vanilla", "1.18.1"))
    }

    @Test fun `古い版のログ`() {
        assertEquals("Steve", LogParser.join("2013-07-05 12:00:00 [INFO] Steve[/192.168.0.2:50000] logged in with entity id 1 at ([world] 1.5, 64.0, 2.5)"))
        assertEquals("Steve", LogParser.leave("2013-07-05 12:00:00 [INFO] Steve lost connection: disconnect.quitting"))
        assertNull(LogParser.leave("2013-07-05 12:00:00 [INFO] <Alex> Steve lost connection: x"))
        assertEquals(true, LogParser.saveResult("[12:00:00] [Server thread/INFO]: Saved the world"))
        assertEquals(true, LogParser.saveResult(LogParser.stripStyle("[12:00:00] [Server thread/INFO]: Saved the world§r")))
        assertEquals("Steve", LogParser.join(LogParser.stripStyle("[12:00:00] [Server thread/INFO]: §eSteve joined the game§r")))
        assertEquals(true, LogParser.saveResult("2013-07-05 12:00:00 [INFO] CONSOLE: Save complete."))
    }

    @Test fun `neoforge versions map to minecraft versions`() {
        fun xml(vararg v: String) = v.joinToString("") { "<version>$it</version>" }
        val m = ServerProvider.parseNeoForge(
            xml(
                "26.1.0.0-alpha.1+snapshot-1", "26.1.0.19-beta", "26.1.2.9", "26.1.2.130", "26.1.2.131-beta", "26.2.0.95",
                "20.4.253", "20.4.90", "21.0.167", "21.10.64", "0.25w14craftmine.3-beta",
            ),
            xml("1.20.1-47.1.99", "1.20.1-47.1.106", "47.1.82"),
        ).mapValues { it.value.version }
        assertEquals(
            mapOf(
                "26.1" to "26.1.0.19-beta", "26.1.2" to "26.1.2.130", "26.2" to "26.2.0.95", "1.20.4" to "20.4.253",
                "1.21" to "21.0.167", "1.21.10" to "21.10.64", "1.20.1" to "1.20.1-47.1.106",
            ),
            m,
        )
    }

    @Test fun `only forge starts from an args file`() {
        val jar = File(tmp.root, "x")
        val forge = LaunchArgs.build(File("/jre"), InstanceConfig("a", "forge", "1.20.1"), tmp.root, jar)
        assertEquals(listOf("@${jar.absolutePath}", "nogui"), forge.takeLast(2))
        assertTrue("-jar" !in forge)
        val paper = LaunchArgs.build(File("/jre"), InstanceConfig("a", "paper", "1.20.1"), tmp.root, jar)
        val agent = LaunchArgs.build(File("/jre"), InstanceConfig("a", "paper", "1.20.1"), tmp.root, jar, listOf(LaunchArgs.agent(File("/a/lib.so"), File("/a/memo.jar"))))
        assertTrue(agent.indexOf("-agentpath:/a/lib.so=/a/memo.jar") in 1 until agent.indexOf("-jar"))
        assertEquals(listOf("-jar", jar.absolutePath, "nogui"), paper.takeLast(3))
        for ((type, version, skips) in listOf(Triple("paper", "1.17", true), Triple("purpur", "1.17", true), Triple("paper", "1.17.1", false), Triple("vanilla", "1.17", false)))
            assertEquals(skips, "-DPaper.IgnoreJavaVersion=true" in LaunchArgs.build(File("/jre"), InstanceConfig("a", type, version), tmp.root, jar))
    }

    @Test fun `forge log lines are understood`() {
        assertEquals("Steve", LogParser.join("[12:00:00] [Server thread/INFO] [minecraft/MinecraftServer]: Steve joined the game"))
        assertEquals(true, LogParser.saveResult("[12:00:00] [Server thread/INFO] [minecraft/MinecraftServer]: Saved the game"))
        assertTrue(LogParser.isReady("[12:00:00] [Server thread/INFO] [minecraft/DedicatedServer]: Done (9.1s)! For help, type \"help\""))
    }
}
