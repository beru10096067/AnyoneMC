package dev.tinymcserver.app.core.storage

import java.io.File

/** 起動のたびに、古いログと落ちたときの記録を片付ける。書いている途中のもの（latest.log など）には触らない */
object OldLogs {

    private const val KEEP_MS = 30L * 24 * 3600 * 1000
    private const val KEEP_BYTES = 50L shl 20
    private const val NOISE_BYTES = 1L shl 20

    fun clean(dir: File, nowMs: Long = System.currentTimeMillis()) {
        File(dir, "logs/android-noise.log").let { if (it.length() > NOISE_BYTES) it.delete() }
        val files = File(dir, "logs").listFiles().orEmpty().filter { it.name.endsWith(".gz") } +
            File(dir, "crash-reports").listFiles().orEmpty() +
            dir.listFiles().orEmpty().filter { it.name.startsWith("hs_err_") && it.name.endsWith(".log") }
        var total = 0L
        files.filter { it.isFile }.sortedByDescending { it.lastModified() }.forEach { f ->
            total += f.length()
            if (nowMs - f.lastModified() > KEEP_MS || total > KEEP_BYTES) f.delete()
        }
    }
}
