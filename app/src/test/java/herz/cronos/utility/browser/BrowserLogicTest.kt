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

    @Test
    fun supportsCustomSearchEnginesAndStartPage() {
        assertEquals("https://www.google.com/search?q=hello%20world", BrowserLogic.searchUrl("hello world", BrowserSearchEngine.Google))
        assertEquals("https://www.bing.com/search?q=hi%20there", BrowserLogic.normalizeInput("hi there", BrowserSearchEngine.Bing))
        assertEquals("https://duckduckgo.com/?q=kotlin", BrowserLogic.searchUrl("kotlin"))
        assertEquals("https://example.com", BrowserLogic.normalizeInput("example.com", BrowserSearchEngine.Ecosia))
        val startpage = BrowserLogic.startPageHtml(BrowserSearchEngine.Startpage)
        assertTrue(startpage.contains("action=\"https://www.startpage.com/sp/search\""))
        assertTrue(startpage.contains("name=\"query\""))
        assertTrue(BrowserLogic.startPageHtml(BrowserSearchEngine.Brave).contains("https://search.brave.com/search"))
        assertEquals(BrowserLogic.START_PAGE_HTML, BrowserLogic.startPageHtml(BrowserSearchEngine.DuckDuckGo))
    }

    @Test
    fun recognizesDownloadableUrlsAndDocuments() {
        assertTrue(BrowserLogic.looksLikeDownloadableUrl("https://cdn.example.com/app.apk"))
        assertTrue(BrowserLogic.looksLikeDownloadableUrl("https://cdn.example.com/movie.MP4?token=1"))
        assertTrue(BrowserLogic.looksLikeDownloadableUrl("https://cdn.example.com/files/manual.pdf#page=2"))
        assertFalse(BrowserLogic.looksLikeDownloadableUrl("https://example.com/article.html"))
        assertFalse(BrowserLogic.looksLikeDownloadableUrl("https://example.com/stream"))
        assertFalse(BrowserLogic.looksLikeDownloadableUrl("ftp://example.com/file.zip"))
        assertEquals("mp4", BrowserLogic.extensionFromUrl("https://cdn.example.com/a/b/watch.mp4?x=1"))
        assertTrue(BrowserLogic.sameDocument("https://example.com/a#one", "https://example.com/a#two"))
        assertFalse(BrowserLogic.sameDocument("https://example.com/a", "https://example.com/b"))
        assertTrue(BrowserLogic.grabberScript().contains("CronosGrabber.onFiles"))
    }

    @Test
    fun parsesAndDeduplicatesGrabbedPageFiles() {
        val payload = """
            [
              {"url":"/files/archive.zip","name":"Archive","kind":"link","download":false},
              {"url":"https://cdn.example.com/movie.mp4?token=1","name":"","kind":"link","download":false},
              {"url":"/page.html","name":"Page","kind":"link","download":false},
              {"url":"/download?id=7","name":"Manual guide.pdf","kind":"link","download":true},
              {"url":"/download?id=8","name":"Get app","kind":"link","download":true},
              {"url":"https://cdn.example.com/stream","name":"Clip","kind":"video","download":true},
              {"url":"https://cdn.example.com/poster.png","name":"Poster","kind":"img","download":true},
              {"url":"javascript:alert(1)","name":"x","kind":"link","download":true},
              {"url":"blob:https://example.com/abc","name":"blob","kind":"video","download":true},
              {"url":"/files/archive.zip","name":"Duplicate","kind":"link","download":true}
            ]
        """.trimIndent()
        val files = BrowserLogic.parseGrabberJson(payload, "https://example.com/articles/1")
        assertEquals(6, files.size)
        val archive = files[0]
        assertEquals("https://example.com/files/archive.zip", archive.url)
        assertEquals("archive.zip", archive.name)
        assertEquals("archive.zip", archive.fileName)
        assertEquals(GrabKind.File, archive.kind)
        val movie = files[1]
        assertEquals("movie.mp4", movie.name)
        assertEquals(GrabKind.Video, movie.kind)
        val guide = files[2]
        assertEquals("https://example.com/download?id=7", guide.url)
        assertEquals("Manual guide.pdf", guide.fileName)
        val app = files[3]
        assertEquals("Get app", app.fileName)
        assertEquals(GrabKind.File, app.kind)
        val clip = files[4]
        assertEquals("Clip", clip.name)
        assertEquals("Clip.mp4", clip.fileName)
        assertEquals(GrabKind.Video, clip.kind)
        val poster = files[5]
        assertEquals("poster.png", poster.fileName)
        assertEquals(GrabKind.Image, poster.kind)

        // A page that is itself a direct file link is offered at the top of the list.
        val direct = BrowserLogic.parseGrabberJson(
            """[{"url":"/other.zip","name":"Other","kind":"link","download":false}]""",
            "https://cdn.example.com/data/manual.pdf?dl=1",
        )
        assertEquals(2, direct.size)
        assertEquals("https://cdn.example.com/data/manual.pdf?dl=1", direct[0].url)
        assertEquals("manual.pdf", direct[0].fileName)
        assertEquals("other.zip", direct[1].fileName)
    }

    @Test
    fun grabberHandlesEmptyAndMalformedPayloads() {
        assertTrue(BrowserLogic.parseGrabberJson(null, "https://example.com/page").isEmpty())
        assertTrue(BrowserLogic.parseGrabberJson("", "https://example.com/page").isEmpty())
        assertTrue(BrowserLogic.parseGrabberJson("[not json", "https://example.com/page").isEmpty())
        val fromArray = BrowserLogic.parseGrabberJson("[]", "https://example.com/page")
        assertTrue(fromArray.isEmpty())
    }
}
