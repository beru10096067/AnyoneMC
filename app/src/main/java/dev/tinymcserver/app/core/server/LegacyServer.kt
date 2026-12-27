package dev.tinymcserver.app.core.server

import dev.tinymcserver.app.core.model.InstanceConfig
import dev.tinymcserver.app.core.model.JreVersion
import dev.tinymcserver.app.core.model.ServerType
import java.io.File

/** Java 8 で動かす古いサーバー（MC 1.16.5 以前）だけに必要な調整 */
object LegacyServer {

    private const val LOG_CONFIG = "log4j2-anyonemc.xml"

    /**
     * 1.7〜1.16.5 の Log4j には、チャットに ${jndi:…} と書くだけで外部のコードを実行される欠陥（Log4Shell）がある。
     * 該当する行を捨てる設定に差し替える。書式は元と同じ。
     * 1.11.2 以前の Paper は配布元で修正済み。標準出力をログへ流す作りで、この設定を使うと固まるため対象外にする。
     */
    private val LOG_XML = """
        <?xml version="1.0" encoding="UTF-8"?>
        <Configuration status="WARN">
          <Appenders>
            <Console name="Console" target="SYSTEM_OUT">
              <PatternLayout pattern="[%d{HH:mm:ss}] [%t/%level]: %msg%n"/>
            </Console>
            <RollingRandomAccessFile name="File" fileName="logs/latest.log" filePattern="logs/%d{yyyy-MM-dd}-%i.log.gz">
              <PatternLayout pattern="[%d{HH:mm:ss}] [%t/%level]: %msg%n"/>
              <Policies>
                <TimeBasedTriggeringPolicy/>
                <OnStartupTriggeringPolicy/>
              </Policies>
            </RollingRandomAccessFile>
          </Appenders>
          <Loggers>
            <Root level="info">
              <filters>
                <RegexFilter regex="(?s).*\$\{[^}]*\}.*" onMatch="DENY" onMismatch="NEUTRAL"/>
              </filters>
              <AppenderRef ref="Console"/>
              <AppenderRef ref="File"/>
            </Root>
          </Loggers>
        </Configuration>
    """.trimIndent()

    fun applies(cfg: InstanceConfig): Boolean = cfg.jre == JreVersion.JRE8

    /** 起動前に呼ぶ */
    fun prepare(cfg: InstanceConfig, dir: File) {
        val f = File(dir, LOG_CONFIG)
        val patched = cfg.type == ServerType.PAPER && VersionUtil.isBefore(cfg.mcVersion, "1.12")
        if (applies(cfg) && !patched) f.writeText(LOG_XML) else f.delete()
    }

    fun jvmArgs(cfg: InstanceConfig, dir: File): List<String> {
        if (!applies(cfg)) {
            // 1.17〜1.18 にも同じ欠陥がある。この版の Log4j は設定ひとつで止められる（Mojang の案内と同じ）
            return if (VersionUtil.isBefore(cfg.mcVersion, "1.18.1")) listOf("-Dlog4j2.formatMsgNoLookups=true") else emptyList()
        }
        val f = File(dir, LOG_CONFIG)
        return listOfNotNull(
            // 入出力はパイプなので、jline に端末を探させない
            "-Djline.terminal=jline.UnsupportedTerminal",
            if (f.isFile) "-Dlog4j.configurationFile=${f.absolutePath}" else null,
        )
    }

    /** 1.12 以前の `save-all flush` は、自動保存を止めた状態だと 1.8〜1.9 で無限ループになる */
    fun saveCommand(mcVersion: String): String =
        if (VersionUtil.isBefore(mcVersion, "1.13")) "save-all" else "save-all flush"

    /** forceload は 1.13.1 から */
    fun hasForceload(mcVersion: String): Boolean = !VersionUtil.isBefore(mcVersion, "1.13.1")
}
