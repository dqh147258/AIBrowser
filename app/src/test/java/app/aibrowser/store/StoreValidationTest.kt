package app.aibrowser.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class StoreValidationTest {
    @Test
    fun trimsNamesAndCountsUnicodeCodePoints() {
        val name = "😀".repeat(80)
        assertEquals(name, displayName("  $name  "))
        assertEquals("INVALID_INPUT", assertThrows(StoreException::class.java) {
            displayName(name + "a")
        }.code)
        assertThrows(StoreException::class.java) { displayName(" ") }
    }

    @Test
    fun acceptsHttpAndHttpsUrlsWithExplicitHosts() {
        assertEquals("https://gemini.google.com/", webUrl(" https://gemini.google.com/ "))
        assertEquals("HTTP://127.0.0.1:8080/", webUrl("HTTP://127.0.0.1:8080/"))
        assertEquals("http://[::1]:8080/", webUrl("http://[::1]:8080/"))
        assertEquals("https://例子.测试/页面", webUrl("https://例子.测试/页面"))
    }

    @Test
    fun rejectsDangerousOrAmbiguousUrls() {
        for (url in listOf(
            "javascript:alert(1)",
            "content://site.test",
            "//site.test/",
            "https:///page",
            "https:site.test/",
            "https://user:pass@site.test/",
            "https://site.test:65536/",
            "https://site.test/\r\n",
        )) {
            assertEquals("INVALID_INPUT", assertThrows(StoreException::class.java) { webUrl(url) }.code)
        }
    }
}
