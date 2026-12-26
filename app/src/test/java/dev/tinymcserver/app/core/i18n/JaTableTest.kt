package dev.tinymcserver.app.core.i18n

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JaTableTest {

    private fun count(s: String, part: String) = s.windowed(part.length).count { it == part }

    @Test
    fun placeholdersAndLineBreaksMatchTheOriginal() {
        val wrong = JA_TABLE.filter { (zh, ja) ->
            count(zh, "%s") != count(ja, "%s") || count(zh, "\n") != count(ja, "\n")
        }
        assertEquals(emptyMap<String, String>(), wrong)
    }

    /** 画面の文字を足したときに、日本語の訳を忘れないようにする */
    @Test
    fun everyTranslatedStringInTheSourceHasJapanese() {
        val call = Regex("""\bt\(\s*"((?:\\.|[^"\\$])*)"""")
        val keys = File("src/main/java").walk().filter { it.extension == "kt" }
            .flatMap { f -> call.findAll(f.readText()).map { it.groupValues[1].replace("\\n", "\n") } }
            .toSet()
        assertTrue(keys.size > 500)
        assertEquals(emptyList<String>(), keys.filter { it !in JA_TABLE }.sorted())
    }
}
