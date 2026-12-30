package dev.tinymcserver.app.core.runtime

import java.io.File
import dev.tinymcserver.app.core.update.UpdateChecker
import dev.tinymcserver.app.core.util.HashUtil
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class JreManagerTest {

    @get:Rule val tmp = TemporaryFolder()

    private fun file(a: JreManager.Archive) = File("../jre/${JreManager.SET}/${a.name}")

    /** アプリが覚えている大きさと SHA-256 が、配るファイルと同じか */
    @Test fun `archives match the files in the repository`() {
        JreManager.ARCHIVES.forEach {
            assertEquals(it.size, file(it).length())
            assertEquals(true, HashUtil.verify(file(it), it.sha256, "SHA-256"))
        }
    }

    @Test fun `an archive unpacks into a runnable home`() {
        var last = 0f
        JreManager.extract(file(JreManager.ARCHIVES.first { it.major == 17 }), tmp.root, { false }) {
            assertTrue(it in last..1f)
            last = it
        }
        assertTrue(last > 0.9f)
        listOf("bin/java", "lib/modules", "lib/server/libjvm.so", "release").forEach {
            assertTrue(it, File(tmp.root, it).length() > 0)
        }
    }

    @Test fun `unpacking can be cancelled`() {
        assertThrows(CancellationException::class.java) {
            JreManager.extract(file(JreManager.ARCHIVES.first()), tmp.root, { true }) {}
        }
    }

    /** Java を置く Release を、アプリの新しい版と間違えない */
    @Test fun `the Java release is not an app update`() {
        assertFalse(UpdateChecker.isNewer(JreManager.SET, "1.0.0-beta13"))
    }
}
