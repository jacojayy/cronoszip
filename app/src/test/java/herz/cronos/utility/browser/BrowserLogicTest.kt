package herz.cronos.utility.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserLogicTest {

    @Test
    fun normalizesUrlsHostsAndLocalAddresses() {
        assertEquals("https://example.com", BrowserLogic.normalizeInput("example.com"))
        assertEquals("https://example.com/path?q=1", BrowserLogic.normalizeInput("https://example.com/path?q=1"))
        assertEquals("http://localhost:8080", BrowserLogic.normalizeInput("localhost:8080"))
        assertEquals("http://127.0.0.1:8000/test", BrowserLogic.normalizeInput("127.0.0.1:8000/test"))
        assertEquals("http://192.168.1.20", BrowserLogic.normalizeInput("192.168.1.20"))
        assertEquals("http://172.20.1.5/admin", BrowserLogic.normalizeInput("172.20.1.5/admin"))
        assertEquals("http://printer.local", BrowserLogic.normalizeInput("printer.local"))
        assertEquals("https://8.8.8.8", BrowserLogic.normalizeInput("8.8.8.8"))
        assertEquals("https://sub.domain.co.uk/a", BrowserLogic.normalizeInput("sub.domain.co.uk/a"))
    }

    @Test
    fun turnsSearchWordsIntoDuckDuckGoQueries() {
        assertEquals(
            "https://duckduckgo.com/?q=cronos%20manager",
            BrowserLogic.normalizeInput("cronos manager"),
        )
        assertEquals(
            "https://duckduckgo.com/?q=kotlin",
            BrowserLogic.normalizeInput("kotlin"),
        )
        assertEquals(
            "https://duckduckgo.com/?q=a%20b%26c",
            BrowserLogic.searchUrl("a b&c"),
        )
        assertNull(BrowserLogic.normalizeInput("   "))
    }

    @Test
    fun blocksDangerousSchemesAndKeepsExternalHandlers() {
        assertNull(BrowserLogic.normalizeInput("javascript:alert(1)"))
        assertNull(BrowserLogic.normalizeInput("data:text/html,hello"))
        assertNull(BrowserLogic.normalizeInput("file:///sdcard/secret.txt"))
        assertEquals("mailto:test@example.com", BrowserLogic.normalizeInput("mailto:test@example.com"))
        assertEquals("intent://scan/#Intent;scheme=zxing;end", BrowserLogic.normalizeInput("intent://scan/#Intent;scheme=zxing;end"))
        assertTrue(BrowserLogic.isExternalScheme("mailto:test@example.com"))
        assertTrue(BrowserLogic.isExternalScheme("tel:+123"))
        assertFalse(BrowserLogic.isExternalScheme("https://example.com"))
        assertFalse(BrowserLogic.isExternalScheme("javascript:void(0)"))
    }

    @Test
    fun handlesStartPageAndAddressDisplay() {
        assertTrue(BrowserLogic.isStartPage(BrowserLogic.START_PAGE_URL + "home"))
        assertFalse(BrowserLogic.isStartPage("https://example.com"))
        assertFalse(BrowserLogic.isStartPage(null))
        assertEquals("", BrowserLogic.displayAddress(BrowserLogic.START_PAGE_URL))
        assertEquals("", BrowserLogic.displayAddress(null))
        assertEquals("https://example.com/x", BrowserLogic.displayAddress("https://example.com/x"))
        assertEquals("example.com", BrowserLogic.hostOf("https://www.example.com/x"))
        assertEquals("", BrowserLogic.hostOf(BrowserLogic.START_PAGE_URL))
        assertTrue(BrowserLogic.isHttpUrl("https://example.com"))
        assertFalse(BrowserLogic.isHttpUrl("ftp://example.com"))
        assertTrue(BrowserLogic.START_PAGE_HTML.contains("https://duckduckgo.com/"))
    }

    @Test
    fun mapsMimeTypesToSafeBlobFileNames() {
        assertEquals("pdf", BrowserLogic.extensionForMime("application/pdf"))
        assertEquals("png", BrowserLogic.extensionForMime("IMAGE/PNG; charset=binary"))
        assertEquals("zip", BrowserLogic.extensionForMime("application/zip"))
        assertEquals("apk", BrowserLogic.extensionForMime("application/vnd.android.package-archive"))
        assertEquals("bin", BrowserLogic.extensionForMime(null))
        assertEquals("bin", BrowserLogic.extensionForMime("application/x-unknown"))
        assertEquals("download-42.png", BrowserLogic.blobFileName("image/png", 42L))
        assertEquals("download-7.bin", BrowserLogic.blobFileName(null, 7L))
    }
}
