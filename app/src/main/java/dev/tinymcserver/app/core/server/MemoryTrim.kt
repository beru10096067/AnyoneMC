package dev.tinymcserver.app.core.server

import java.io.File

/**
 * 誰も遊んでいない時間が続いたら、使っていないメモリを端末へ返すよう頼む。
 * 実際に返すのは tools/phone-agent/trim.c。片付けの間はサーバーが一瞬止まるので、人がいるときは頼まない。
 */
class MemoryTrim(private val request: File) {

    private var idleSince = 0L
    private var askedAt = 0L
    /** 返した後のメモリ（MB）。0 = まだ測っていない */
    private var floorMb = 0L

    /** 前回の起動の頼みが残っていると、起動中に片付けが始まってしまう */
    fun reset() {
        request.delete()
        idleSince = 0L
        askedAt = 0L
        floorMb = 0L
    }

    /** 数秒ごとに呼ぶ。[busy] = 起動中、地形の作り置き中、バックアップ中など */
    fun tick(players: Int, busy: Boolean, usedMb: Long, nowMs: Long = System.currentTimeMillis()) {
        if (players > 0 || busy) {
            // 人が来たら、まだ始まっていない片付けは取りやめる
            if (askedAt != 0L) request.delete()
            idleSince = 0L
            askedAt = 0L
            floorMb = 0L
            return
        }
        if (idleSince == 0L) idleSince = nowMs
        if (nowMs - idleSince < IDLE_MS || usedMb <= 0) return
        if (askedAt != 0L) {
            if (floorMb == 0L) {
                if (nowMs - askedAt >= SETTLE_MS) floorMb = usedMb
                return
            }
            // 無人のままでも少しずつ増える。はっきり増えたときだけ、もう一度返す
            if (nowMs - askedAt < AGAIN_MS || usedMb * 10 < floorMb * 13) return
        }
        askedAt = nowMs
        floorMb = 0L
        runCatching { request.writeText("") }
    }

    companion object {
        /** trim.c の REQUEST と同じ場所 */
        fun file(instanceDir: File) = File(instanceDir, "tmp/anyonemc-trim")

        const val IDLE_MS = 120_000L
        const val SETTLE_MS = 30_000L
        const val AGAIN_MS = 1_800_000L
    }
}
