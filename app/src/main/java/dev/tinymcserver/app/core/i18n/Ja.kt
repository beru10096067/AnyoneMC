package dev.tinymcserver.app.core.i18n

/** ログの行が失敗を表すか。行は書いたときの言語で残るので、どの言語でも見分ける */
fun isFailureLine(line: String): Boolean =
    line.contains("失败") || line.contains("失敗") || line.contains("failed", ignoreCase = true)
