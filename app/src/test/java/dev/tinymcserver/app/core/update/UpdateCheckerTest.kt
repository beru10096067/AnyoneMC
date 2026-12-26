package dev.tinymcserver.app.core.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class UpdateCheckerTest {

    private fun release(tag: String, pre: Boolean, draft: Boolean = false, digest: String? = "\"sha256:ab\"") = """
        {"tag_name":"$tag","name":null,"body":"notes","published_at":"2026-12-26T00:00:00Z",
         "html_url":"https://example.com/$tag","draft":$draft,"prerelease":$pre,
         "assets":[{"name":"notes.txt","size":1,"browser_download_url":"https://example.com/x"},
                   {"name":"AnyoneMC.apk","size":9,"digest":$digest,"browser_download_url":"https://example.com/$tag.apk"}]}"""

    private fun select(current: String, vararg r: String) = UpdateChecker.select("[${r.joinToString()}]", current)

    @Test fun `versions are ordered like the releases`() {
        val order = listOf("1.0.0-beta1", "1.0.0-beta3", "1.0.0-beta10", "1.0.0-rc1", "1.0.0", "1.0.1-beta1", "v1.0.1", "1.10")
        for (i in order.indices) for (j in order.indices) {
            assertEquals("${order[i]} ${order[j]}", i > j, UpdateChecker.isNewer(order[i], order[j]))
        }
        assertFalse(UpdateChecker.isNewer("1.2.0", "1.2"))
    }

    @Test fun `beta users get newer betas and stable users do not`() {
        val list = arrayOf(release("v1.0.0-beta9", true), release("v1.0.0-beta10", true), release("v1.0.0-beta11", true, draft = true))
        val beta = select("1.0.0-beta6", *list)
        assertEquals("1.0.0-beta10", beta.latestVersion)
        assertEquals(listOf("v1.0.0-beta10", "v1.0.0-beta9"), beta.releases.map { it.tag })
        assertEquals(ApkAsset("https://example.com/v1.0.0-beta10.apk", 9, "ab"), beta.apk)
        assertEquals("https://example.com/v1.0.0-beta10", beta.pageUrl)
        assertFalse(select("0.9", *list).hasUpdate)
        assertFalse(select("1.0.0-beta10", *list).hasUpdate)
    }

    @Test fun `beta users move on to the stable release`() {
        assertEquals("1.0.0", select("1.0.0-beta6", release("v1.0.0-beta7", true), release("v1.0.0", false)).latestVersion)
    }

    @Test fun `missing digest and missing apk are tolerated`() {
        assertEquals("", select("0.9", release("v1.0.0", false, digest = null)).apk!!.sha256)
        assertNull(select("0.9", """{"tag_name":"v1.0.0","assets":[]}""").apk)
    }
}
