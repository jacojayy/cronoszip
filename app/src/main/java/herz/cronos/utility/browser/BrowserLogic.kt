package herz.cronos.utility.browser

import java.net.URI
import java.net.URLEncoder
import java.util.Locale

/** Pure URL and MIME helpers for the in-app browser. */
object BrowserLogic {
    const val START_PAGE_URL = "https://cronos.start/"
    const val SEARCH_BASE = "https://duckduckgo.com/?q="

    private val SCHEME_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
    private val IPV4_REGEX = Regex("^\\d{1,3}(\\.\\d{1,3}){3}(:\\d+)?(/.*)?$")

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

    fun searchUrl(query: String): String {
        val encoded = runCatching { URLEncoder.encode(query.trim(), "UTF-8").replace("+", "%20") }
            .getOrElse { query.trim() }
        return SEARCH_BASE + encoded
    }

    /**
     * Turns whatever the user typed in the address bar into a URL.
     * - full http(s) URLs are kept
     * - scheme-less hosts become https:// (local/private hosts use http://)
     * - anything with spaces or without a host is sent to web search
     * - dangerous schemes (javascript:, data:, file:) are never returned
     */
    fun normalizeInput(raw: String): String? {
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

        if (input.any { it.isWhitespace() }) return searchUrl(input)

        val hostPart = input.substringBefore('/').substringBefore('?').substringBefore('#')
        val hostOnly = hostPart.substringBefore(':').removePrefix("[").removeSuffix("]")
        val isLocal = isLocalHost(hostOnly)
        val looksLikeHost = hostPart.contains('.') ||
            isLocal ||
            IPV4_REGEX.matches(input)
        if (!looksLikeHost) return searchUrl(input)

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
