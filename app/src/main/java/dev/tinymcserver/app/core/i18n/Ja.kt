package dev.tinymcserver.app.core.i18n

/** 翻訳表を使わない画面用。アプリの言語が日本語・中国語ならその文、それ以外は英語で出す */
fun ja(japanese: String, english: String, chinese: String): String {
    I18n.revision
    return when (I18n.current) {
        AppLanguage.JA -> japanese
        AppLanguage.ZH -> chinese
        else -> english
    }
}

/** ログの行が失敗を表すか。行は書いたときの言語で残るので、どの言語でも見分ける */
fun isFailureLine(line: String): Boolean =
    line.contains("失败") || line.contains("失敗") || line.contains("failed", ignoreCase = true)
