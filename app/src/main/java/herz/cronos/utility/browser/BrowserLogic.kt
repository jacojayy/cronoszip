package herz.cronos.utility.browser

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

/** Search engines available from the browser address bar and start page. */
@Serializable
enum class BrowserSearchEngine(
    val label: String,
    val searchBase: String,
    val formAction: String,
    val queryParam: String,
) {
    DuckDuckGo("DuckDuckGo", "https://duckduckgo.com/?q=", "https://duckduckgo.com/", "q"),
    Google("Google", "https://www.google.com/search?q=", "https://www.google.com/search", "q"),
    Bing("Bing", "https://www.bing.com/search?q=", "https://www.bing.com/search", "q"),
    Brave("Brave", "https://search.brave.com/search?q=", "https://search.brave.com/search", "q"),
    Startpage("Startpage", "https://www.startpage.com/sp/search?query=", "https://www.startpage.com/sp/search", "query"),
    Ecosia("Ecosia", "https://www.ecosia.org/search?q=", "https://www.ecosia.org/search", "q"),
}

/** Raw item reported by the page scanner script. */
@Serializable
data class GrabCandidate(
    val url: String = "",
    val name: String = "",
    val kind: String = "",
    val download: Boolean = false,
)

enum class GrabKind(val label: String) {
    Video("Video"),
    Audio("Audio"),
    Image("Image"),
    File("File"),
}

/** A downloadable link or media file found on the current page. */
data class DetectedFile(
    val url: String,
    val name: String,
    val kind: GrabKind,
    val fileName: String,
)

/** Pure URL and MIME helpers for the in-app browser. */
object BrowserLogic {
    const val START_PAGE_URL = "https://cronos.start/"
    const val SEARCH_BASE = "https://duckduckgo.com/?q="
    const val DESKTOP_USER_AGENT =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

    const val MAX_GRABBED_FILES = 100
    private const val MAX_GRAB_CANDIDATES = 320

    private val SCHEME_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
    private val IPV4_REGEX = Regex("^\\d{1,3}(\\.\\d{1,3}){3}(:\\d+)?(/.*)?$")
    private val GRAB_JSON = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val VIDEO_EXTS = setOf("mp4", "mkv", "webm", "avi", "mov", "m4v", "flv", "3gp", "mpg", "mpeg", "wmv")
    private val AUDIO_EXTS = setOf("mp3", "m4a", "wav", "ogg", "oga", "opus", "flac", "aac", "wma")
    private val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "svg", "heic", "avif")
    private val DOCUMENT_EXTS = setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv", "epub", "json", "xml")
    private val ARCHIVE_EXTS = setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz", "iso", "apk", "img")
    private val DOWNLOADABLE_EXTS = VIDEO_EXTS + AUDIO_EXTS + IMAGE_EXTS + DOCUMENT_EXTS + ARCHIVE_EXTS

    fun isStartPage(url: String?): Boolean = url != null && url.startsWith(START_PAGE_URL)

    fun displayAddress(url: String?): String = when {
        url.isNullOrBlank() -> ""
        isStartPage(url) -> ""
        else -> url
    }

    fun isHttpUrl(url: String): Boolean {
        val trimmed = url.trim()
        return trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("http://", ignoreCase = true)
    }

    fun searchUrl(
        query: String,
        engine: BrowserSearchEngine = BrowserSearchEngine.DuckDuckGo,
    ): String {
        val encoded = runCatching { URLEncoder.encode(query.trim(), "UTF-8").replace("+", "%20") }
            .getOrElse { query.trim() }
        return engine.searchBase + encoded
    }

    /** Start page HTML with the selected search engine wired into its search box. */
    fun startPageHtml(engine: BrowserSearchEngine = BrowserSearchEngine.DuckDuckGo): String {
        if (engine == BrowserSearchEngine.DuckDuckGo) return START_PAGE_HTML
        return START_PAGE_HTML
            .replace("action=\"https://duckduckgo.com/\"", "action=\"${engine.formAction}\"")
            .replace("name=\"q\"", "name=\"${engine.queryParam}\"")
    }

    /**
     * Turns whatever the user typed in the address bar into a URL.
     * - full http(s) URLs are kept
     * - scheme-less hosts become https:// (local/private hosts use http://)
     * - anything with spaces or without a host is sent to web search
     * - dangerous schemes (javascript:, data:, file:) are never returned
     */
    fun normalizeInput(
        raw: String,
        engine: BrowserSearchEngine = BrowserSearchEngine.DuckDuckGo,
    ): String? {
        val input = raw.trim()
        if (input.isEmpty()) return null

        val schemeMatch = SCHEME_REGEX.find(input)
        if (schemeMatch != null) {
            val scheme = input.substringBefore(':').lowercase(Locale.ROOT)
            val afterColon = input.substringAfter(':')
            // "localhost:8080" or "example.com:3000" are host:port inputs, not custom schemes.
            val hostWithPort = afterColon.isNotEmpty() &&
                afterColon.first().isDigit() &&
                (scheme == "localhost" || scheme.contains('.') || IPV4_REGEX.matches(input))
            if (!hostWithPort) {
                return when (scheme) {
                    "http", "https" -> input
                    "javascript", "data", "file", "blob" -> null
                    else -> input
                }
            }
        }

        if (input.any { it.isWhitespace() }) return searchUrl(input, engine)

        val hostPart = input.substringBefore('/').substringBefore('?').substringBefore('#')
        val hostOnly = hostPart.substringBefore(':').removePrefix("[").removeSuffix("]")
        val isLocal = isLocalHost(hostOnly)
        val looksLikeHost = hostPart.contains('.') ||
            isLocal ||
            IPV4_REGEX.matches(input)
        if (!looksLikeHost) return searchUrl(input, engine)

        val scheme = if (isLocal) "http://" else "https://"
        return scheme + input
    }

    private fun isLocalHost(host: String): Boolean {
        val lower = host.lowercase(Locale.ROOT)
        if (lower == "localhost" || lower.endsWith(".local") || lower == "::1") return true
        val parts = lower.split('.')
        if (parts.size != 4) return false
        val octets = parts.map { it.toIntOrNull() ?: return false }
        if (octets.any { it !in 0..255 }) return false
        return when (octets[0]) {
            10 -> true
            127 -> true
            192 -> octets[1] == 168
            172 -> octets[1] in 16..31
            else -> false
        }
    }

    fun isExternalScheme(url: String): Boolean {
        val scheme = url.substringBefore(':', "").lowercase(Locale.ROOT)
        return scheme.isNotEmpty() && scheme !in setOf("http", "https", "javascript", "data", "blob", "file", "about")
    }

    // ---- Downloadable file grabber (1DM-style page scanner) ----

    /** Returns the lowercase extension of the URL path, or an empty string. */
    fun extensionFromUrl(url: String): String {
        val path = runCatching { URI(url).rawPath }.getOrNull()
            ?: url.substringBefore('#').substringBefore('?')
        return extensionFromName(path)
    }

    private fun extensionFromName(name: String?): String {
        val leaf = name?.trim().orEmpty().substringAfterLast('/').substringAfterLast('\\')
        val dot = leaf.lastIndexOf('.')
        if (dot <= 0 || dot == leaf.length - 1) return ""
        val ext = leaf.substring(dot + 1).lowercase(Locale.ROOT)
        return if (ext.length in 1..8 && ext.all { it.isLetterOrDigit() }) ext else ""
    }

    private fun kindForExtension(extension: String): GrabKind = when (extension) {
        in VIDEO_EXTS -> GrabKind.Video
        in AUDIO_EXTS -> GrabKind.Audio
        in IMAGE_EXTS -> GrabKind.Image
        else -> GrabKind.File
    }

    private fun defaultExtension(kind: GrabKind): String = when (kind) {
        GrabKind.Video -> "mp4"
        GrabKind.Audio -> "mp3"
        GrabKind.Image -> "jpg"
        GrabKind.File -> ""
    }

    /** True when the URL itself points to a file the download manager can fetch. */
    fun looksLikeDownloadableUrl(url: String): Boolean =
        isHttpUrl(url) && extensionFromUrl(url) in DOWNLOADABLE_EXTS

    /** True when both URLs point at the same document (fragments ignored). */
    fun sameDocument(first: String?, second: String?): Boolean {
        if (first.isNullOrBlank() || second.isNullOrBlank()) return false
        return first.substringBefore('#') == second.substringBefore('#')
    }

    private fun resolveUrl(raw: String, pageUrl: String): String? {
        val value = raw.trim()
        if (value.isEmpty() || value.startsWith("#")) return null
        if (value.startsWith("http://", true) || value.startsWith("https://", true)) return value
        if (value.startsWith("//")) return "https:$value"
        if (value.startsWith("data:", true) ||
            value.startsWith("blob:", true) ||
            value.startsWith("javascript:", true) ||
            value.startsWith("mailto:", true) ||
            value.startsWith("tel:", true)
        ) {
            return null
        }
        if (pageUrl.isBlank()) return null
        val resolved = runCatching { URI(pageUrl).resolve(value).toString() }.getOrNull() ?: return null
        return resolved.takeIf { isHttpUrl(it) }
    }

    private fun urlFileName(url: String): String {
        val path = runCatching { URI(url).rawPath }.getOrNull()
            ?: url.substringBefore('#').substringBefore('?')
        val leaf = path.substringAfterLast('/').trim()
        if (leaf.isEmpty()) return ""
        return runCatching { URLDecoder.decode(leaf, "UTF-8") }.getOrDefault(leaf)
    }

    private fun cleanFileStem(raw: String): String =
        raw.trim()
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
            .trim()
            .trim('.')
            .take(80)
            .trim()

    private fun buildFileName(
        leaf: String,
        label: String,
        effectiveExt: String,
        kind: GrabKind,
    ): String {
        if (leaf.isNotBlank() && extensionFromName(leaf).isNotEmpty()) return leaf
        val baseRaw = when {
            label.isNotEmpty() -> label
            leaf.isNotBlank() -> leaf
            else -> kind.label
        }
        var base = cleanFileStem(baseRaw)
        if (base.isEmpty()) base = kind.label.lowercase(Locale.ROOT)
        if (extensionFromName(base).isNotEmpty()) return base
        val extension = effectiveExt.ifEmpty { defaultExtension(kind) }
        return if (extension.isNotEmpty()) "$base.$extension" else base
    }

    private fun candidateToFile(
        url: String,
        label: String?,
        kindHint: String,
        downloadFlag: Boolean,
        pageUrl: String,
    ): DetectedFile? {
        val resolved = resolveUrl(url, pageUrl) ?: return null
        val hint = kindHint.lowercase(Locale.ROOT)
        val mediaKind = when (hint) {
            "video" -> GrabKind.Video
            "audio" -> GrabKind.Audio
            "img", "image" -> GrabKind.Image
            else -> null
        }
        val cleanLabel = label?.replace(Regex("\\s+"), " ")?.trim().orEmpty().take(120)
        val urlExt = extensionFromUrl(resolved)
        val labelExt = extensionFromName(cleanLabel)
        val effectiveExt = urlExt.ifEmpty { labelExt }
        val kind = mediaKind ?: run {
            if (!downloadFlag && effectiveExt !in DOWNLOADABLE_EXTS) return null
            kindForExtension(effectiveExt)
        }
        val leaf = urlFileName(resolved)
        val leafHasExt = extensionFromName(leaf).isNotEmpty()
        val displayName = when {
            leaf.isNotBlank() && leafHasExt -> leaf
            cleanLabel.isNotEmpty() -> cleanLabel
            leaf.isNotBlank() -> leaf
            else -> kind.label
        }
        return DetectedFile(
            url = resolved,
            name = displayName,
            kind = kind,
            fileName = buildFileName(leaf, cleanLabel, effectiveExt, kind),
        )
    }

    /** Filters raw page scanner output down to usable HTTP(S) files, deduplicated by URL. */
    fun parseGrabberJson(rawJson: String?, pageUrl: String?): List<DetectedFile> {
        val page = pageUrl?.trim().orEmpty()
        val source = rawJson?.trim().orEmpty()
        val result = LinkedHashMap<String, DetectedFile>()
        if (source.startsWith("[")) {
            val candidates = runCatching { GRAB_JSON.decodeFromString<List<GrabCandidate>>(source) }
                .getOrDefault(emptyList())
                .take(MAX_GRAB_CANDIDATES)
            for (candidate in candidates) {
                if (result.size >= MAX_GRABBED_FILES) break
                val file = candidateToFile(
                    url = candidate.url,
                    label = candidate.name,
                    kindHint = candidate.kind,
                    downloadFlag = candidate.download,
                    pageUrl = page,
                ) ?: continue
                result.putIfAbsent(file.url, file)
            }
        }
        if (page.isNotEmpty() && looksLikeDownloadableUrl(page) && !result.containsKey(page)) {
            val pageFile = candidateToFile(page, null, "page", true, page)
            if (pageFile != null) {
                val updated = LinkedHashMap<String, DetectedFile>(result.size + 1)
                updated[pageFile.url] = pageFile
                updated.putAll(result)
                return updated.values.take(MAX_GRABBED_FILES).toList()
            }
        }
        return result.values.toList()
    }

    /** JavaScript injected into the page to list links and media for the download manager. */
    fun grabberScript(): String = """
        (function(){
          try {
            var out = [];
            var extRe = /\.(mp4|m4v|mkv|webm|mov|avi|flv|3gp|mpg|mpeg|wmv|mp3|m4a|wav|ogg|oga|opus|flac|aac|zip|rar|7z|tar|gz|bz2|xz|iso|apk|img|pdf|doc|docx|xls|xlsx|ppt|pptx|txt|csv|epub|json|xml|jpg|jpeg|png|gif|webp|bmp|svg|heic|avif)(?:[?#]|${'$'})/i;
            var links = document.querySelectorAll('a[href]');
            for (var i = 0; i < links.length && out.length < 280; i++) {
              var a = links[i];
              var raw = a.getAttribute('href') || '';
              if (!raw || /^(javascript|data|blob|mailto|tel):/i.test(raw) || raw.charAt(0) === '#') continue;
              var hasDownload = a.hasAttribute('download');
              if (!hasDownload) {
                var abs = String(a.href || raw).split('#')[0].split('?')[0];
                if (!extRe.test(abs)) continue;
              }
              var text = (a.getAttribute('download') || a.getAttribute('title') || a.textContent || '')
                .replace(/\s+/g, ' ').trim().slice(0, 120);
              out.push({ url: a.href || raw, name: text, kind: 'link', download: hasDownload });
            }
            var media = document.querySelectorAll('video, audio, source, img');
            for (var j = 0; j < media.length && out.length < 340; j++) {
              var el = media[j];
              var tag = el.tagName.toLowerCase();
              var src = '';
              if (tag === 'video' || tag === 'audio') {
                src = el.currentSrc || el.src || el.getAttribute('src') || '';
              } else if (tag === 'source') {
                var parent = el.parentElement;
                var ptag = parent ? parent.tagName.toLowerCase() : '';
                src = el.src || el.getAttribute('src') || '';
                tag = ptag === 'audio' ? 'audio' : 'video';
              } else {
                src = el.currentSrc || el.src || '';
                if (!src) continue;
                var w = el.naturalWidth || 0;
                var h = el.naturalHeight || 0;
                if (w < 200 && h < 200) continue;
              }
              if (!src) continue;
              var name = (el.getAttribute('title') || el.getAttribute('alt') || '').trim().slice(0, 120);
              out.push({ url: src, name: name, kind: tag, download: true });
            }
            window.CronosGrabber.onFiles(JSON.stringify(out), String(location.href));
          } catch (e) {
            try { window.CronosGrabber.onFiles('[]', String(location.href)); } catch (_) {}
          }
        })();
    """.trimIndent()

    fun hostOf(url: String?): String {
        if (url.isNullOrBlank() || isStartPage(url)) return ""
        val host = runCatching { URI(url).host }.getOrNull()
        if (!host.isNullOrBlank()) return host.removePrefix("www.")
        return url.substringAfter("://", url).substringBefore('/').removePrefix("www.")
    }

    fun extensionForMime(mimeType: String?): String {
        val mime = mimeType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return when (mime) {
            "application/pdf" -> "pdf"
            "application/zip", "application/x-zip-compressed" -> "zip"
            "application/x-rar-compressed", "application/vnd.rar" -> "rar"
            "application/x-7z-compressed" -> "7z"
            "application/x-tar" -> "tar"
            "application/gzip", "application/x-gzip" -> "gz"
            "application/json" -> "json"
            "application/xml", "text/xml" -> "xml"
            "text/html" -> "html"
            "text/plain", "text/csv" -> "txt"
            "image/png" -> "png"
            "image/jpeg", "image/jpg" -> "jpg"
            "image/gif" -> "gif"
            "image/webp" -> "webp"
            "image/svg+xml" -> "svg"
            "video/mp4" -> "mp4"
            "video/webm" -> "webm"
            "audio/mpeg" -> "mp3"
            "audio/mp4", "audio/x-m4a" -> "m4a"
            "audio/ogg" -> "ogg"
            "audio/wav", "audio/x-wav" -> "wav"
            "application/vnd.android.package-archive" -> "apk"
            else -> "bin"
        }
    }

    fun blobFileName(mimeType: String?, timestamp: Long): String =
        "download-$timestamp.${extensionForMime(mimeType)}"

    /** Lightweight custom start page rendered with loadDataWithBaseURL. */
    val START_PAGE_HTML: String = """
        <!doctype html>
        <html>
        <head>
          <meta name="viewport" content="width=device-width, initial-scale=1">
          <style>
            :root { color-scheme: dark; }
            * { box-sizing: border-box; }
            body { margin: 0; min-height: 100vh; display: flex; align-items: center; justify-content: center;
              background: radial-gradient(circle at 20% 0%, #172554 0%, #061529 45%, #02060d 100%);
              color: #f2f7ff; font-family: system-ui, -apple-system, Segoe UI, Roboto, sans-serif; padding: 24px; }
            .wrap { width: 100%; max-width: 560px; }
            .logo { font-size: 44px; font-weight: 800; letter-spacing: -1px;
              background: linear-gradient(90deg, #2f7cff, #35d6ff); -webkit-background-clip: text; -webkit-text-fill-color: transparent; }
            .tag { color: #a9bedb; margin: 4px 0 26px; font-size: 15px; }
            form { display: flex; gap: 10px; }
            input { flex: 1; min-width: 0; padding: 15px 17px; border-radius: 16px; border: 1px solid rgba(255,255,255,.16);
              background: rgba(255,255,255,.07); color: #f2f7ff; font-size: 16px; outline: none; }
            input:focus { border-color: #35d6ff; }
            button { padding: 0 20px; border: 0; border-radius: 16px; font-weight: 700; font-size: 15px; color: #02060d;
              background: linear-gradient(135deg, #2f7cff, #35d6ff); }
            .links { display: grid; grid-template-columns: repeat(3, 1fr); gap: 10px; margin-top: 26px; }
            a { display: block; text-align: center; padding: 13px 8px; border-radius: 14px; text-decoration: none;
              color: #f2f7ff; background: rgba(255,255,255,.06); border: 1px solid rgba(255,255,255,.09); font-size: 14px; }
            .hint { margin-top: 22px; color: #7189a8; font-size: 12px; text-align: center; }
          </style>
        </head>
        <body>
          <div class="wrap">
            <div class="logo">Cronos</div>
            <div class="tag">Private enough. Fast enough. Your web, in-app.</div>
            <form action="https://duckduckgo.com/" method="get">
              <input name="q" type="search" placeholder="Search the web or type a URL" autocomplete="off" autofocus>
              <button type="submit">Search</button>
            </form>
            <div class="links">
              <a href="https://www.wikipedia.org/">Wikipedia</a>
              <a href="https://github.com/">GitHub</a>
              <a href="https://www.cloudflare.com/">Cloudflare</a>
              <a href="https://news.ycombinator.com/">Hacker News</a>
              <a href="https://www.reddit.com/">Reddit</a>
              <a href="https://developer.android.com/">Android Dev</a>
            </div>
            <div class="hint">Tip: tap the download icon to manage your downloads.</div>
          </div>
        </body>
        </html>
    """.trimIndent()
}
