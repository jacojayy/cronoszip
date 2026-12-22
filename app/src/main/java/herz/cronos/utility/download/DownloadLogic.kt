package herz.cronos.utility.download

import java.io.File
import java.net.URI
import java.net.URLDecoder
import java.util.Locale

/** Pure parsing, planning and naming helpers used by the download engine. */
object DownloadLogic {
    const val DEFAULT_CONNECTIONS = 4
    const val MAX_CONNECTIONS = 8
    const val MIN_SEGMENT_BYTES = 1024L * 1024L
    const val FALLBACK_FILE_NAME = "download.bin"

    /**
     * Splits [totalBytes] into balanced, non-overlapping byte ranges. Small files stay on a
     * single connection so the extra request overhead is not paid for tiny assets.
     */
    fun planSegments(
        totalBytes: Long,
        connections: Int = DEFAULT_CONNECTIONS,
        minSegmentBytes: Long = MIN_SEGMENT_BYTES,
    ): List<DownloadSegment> {
        if (totalBytes <= 0L) return emptyList()
        val safeMin = minSegmentBytes.coerceAtLeast(1L)
        val maxBySize = (totalBytes / safeMin).coerceAtLeast(1L)
        val count = connections.coerceIn(1, MAX_CONNECTIONS).toLong().coerceAtMost(maxBySize).toInt()
        if (count <= 1) return listOf(DownloadSegment(0L, totalBytes))

        val base = totalBytes / count
        val extra = totalBytes % count
        val segments = ArrayList<DownloadSegment>(count)
        var cursor = 0L
        for (index in 0 until count) {
            val length = base + if (index < extra) 1L else 0L
            val end = cursor + length
            segments.add(DownloadSegment(cursor, end))
            cursor = end
        }
        return segments
    }

    /** Restores progress totals from segments so a resumed task is consistent. */
    fun withSegmentProgress(task: DownloadTask, segments: List<DownloadSegment>): DownloadTask {
        val downloaded = segments.sumOf { it.downloaded.coerceIn(0L, it.length) }
        return task.copy(segments = segments, downloadedBytes = downloaded)
    }

    /** Trims and replaces characters that are unsafe in a file name. Never returns a path. */
    fun sanitizeFileName(raw: String?): String {
        val leaf = raw
            ?.substringAfterLast('/')
            ?.substringAfterLast('\\')
            ?.trim()
            .orEmpty()
        if (leaf.isEmpty()) return FALLBACK_FILE_NAME
        val cleaned = buildString(leaf.length) {
            for (ch in leaf) {
                val unsafe = ch.code < 32 || ch.code == 127 || ch in "<>:\"/\\|?*"
                append(if (unsafe) '_' else ch)
            }
        }
            .trim()
            .trimEnd('.')
            .trim()
        if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") return FALLBACK_FILE_NAME

        val maxLength = 180
        if (cleaned.length <= maxLength) return cleaned
        val dot = cleaned.lastIndexOf('.')
        val extension = if (dot > 0 && cleaned.length - dot in 2..16) cleaned.substring(dot) else ""
        val stem = if (extension.isEmpty()) cleaned else cleaned.substring(0, dot)
        val room = (maxLength - extension.length).coerceAtLeast(1)
        return stem.take(room).trimEnd('.', ' ') + extension
    }

    /**
     * Returns a unique file name inside a folder. Existing names are compared case-insensitively
     * so downloads also behave on case-insensitive storage.
     */
    fun uniqueFileName(desired: String, existingNames: Set<String>): String {
        val safe = sanitizeFileName(desired)
        val taken = existingNames.map { it.lowercase(Locale.ROOT) }.toSet()
        if (safe.lowercase(Locale.ROOT) !in taken) return safe

        val dot = safe.lastIndexOf('.')
        val hasExtension = dot > 0
        val stem = if (hasExtension) safe.substring(0, dot) else safe
        val extension = if (hasExtension) safe.substring(dot) else ""
        for (index in 1..9999) {
            val candidate = "$stem ($index)$extension"
            if (candidate.lowercase(Locale.ROOT) !in taken) return candidate
        }
        return "$stem (${System.currentTimeMillis()})$extension"
    }

    fun uniqueFileName(desired: String, directory: File): String {
        val existing = runCatching { directory.list()?.toSet() }.getOrNull().orEmpty()
        return uniqueFileName(desired, existing)
    }

    /** Extracts a file name from a URL path, ignoring query strings and fragments. */
    fun fileNameFromUrl(url: String): String {
        val rawPath = runCatching { URI(url).rawPath }.getOrNull()
            ?: url.substringBefore('?').substringBefore('#').substringAfter("://", url)
                .substringAfter('/', "")
        val leaf = rawPath.substringAfterLast('/').ifEmpty { FALLBACK_FILE_NAME }
        val decoded = percentDecode(leaf)
        return sanitizeFileName(decoded)
    }

    /**
     * Parses `Content-Disposition` including RFC 5987 `filename*=` values with percent escapes.
     * Quoted semicolons and escaped quotes are handled instead of naively splitting on `;`.
     */
    fun parseContentDisposition(header: String?): String? {
        if (header.isNullOrBlank()) return null
        val params = splitHeaderParameters(header)
        val extended = params["filename*"]
        if (!extended.isNullOrBlank()) {
            val value = unquote(extended)
            val firstQuote = value.indexOf('\'')
            val secondQuote = if (firstQuote >= 0) value.indexOf('\'', firstQuote + 1) else -1
            val encoded = if (secondQuote > firstQuote) value.substring(secondQuote + 1) else value
            val decoded = percentDecode(encoded).trim()
            if (decoded.isNotEmpty()) return decoded
        }
        val plain = params["filename"] ?: params["filename*"]
        val unquoted = unquote(plain.orEmpty()).trim()
        return unquoted.ifEmpty { null }
    }

    /** Reads the total length from a `Content-Range` header such as `bytes 0-0/1234`. */
    fun contentRangeTotal(header: String?): Long? {
        val slash = header?.lastIndexOf('/') ?: return null
        if (slash < 0 || slash == header.lastIndex) return null
        val total = header.substring(slash + 1).trim()
        return total.toLongOrNull()?.takeIf { it >= 0L }
    }

    /** Reads the first byte offset from a `Content-Range` header such as `bytes 100-199/500`. */
    fun contentRangeStart(header: String?): Long? {
        val value = header?.trim() ?: return null
        if (!value.startsWith("bytes ", ignoreCase = true)) return null
        val range = value.substring(6).substringBefore('/')
        val start = range.substringBefore('-').trim()
        return start.toLongOrNull()?.takeIf { it >= 0L }
    }

    fun isHttpUrl(url: String): Boolean {
        val trimmed = url.trim()
        return trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("http://", ignoreCase = true)
    }

    fun hostOf(url: String): String {
        val host = runCatching { URI(url).host }.getOrNull()
        if (!host.isNullOrBlank()) return host.removePrefix("www.")
        return url.substringAfter("://", url).substringBefore('/').removePrefix("www.")
    }

    fun formatEta(seconds: Long?): String {
        if (seconds == null) return "--"
        if (seconds <= 0L) return "done"
        return when {
            seconds < 60L -> "${seconds}s left"
            seconds < 3600L -> "${seconds / 60L}m ${seconds % 60L}s left"
            else -> "${seconds / 3600L}h ${(seconds % 3600L) / 60L}m left"
        }
    }

    private fun splitHeaderParameters(header: String): Map<String, String> {
        val parts = ArrayList<String>()
        val current = StringBuilder()
        var inQuotes = false
        var escaped = false
        for (ch in header) {
            when {
                escaped -> {
                    current.append(ch)
                    escaped = false
                }
                ch == '\\' && inQuotes -> {
                    current.append(ch)
                    escaped = true
                }
                ch == '"' -> {
                    inQuotes = !inQuotes
                    current.append(ch)
                }
                ch == ';' && !inQuotes -> {
                    parts.add(current.toString())
                    current.clear()
                }
                else -> current.append(ch)
            }
        }
        parts.add(current.toString())

        val result = LinkedHashMap<String, String>()
        parts.drop(1).forEach { part ->
            val equals = part.indexOf('=')
            if (equals <= 0) return@forEach
            val key = part.substring(0, equals).trim().lowercase(Locale.ROOT)
            val value = part.substring(equals + 1).trim()
            if (key.isNotEmpty() && key !in result) result[key] = value
        }
        return result
    }

    private fun unquote(value: String): String {
        var result = value.trim()
        if (result.length >= 2 && result.first() == '"' && result.last() == '"') {
            result = result.substring(1, result.length - 1)
        }
        val out = StringBuilder(result.length)
        var index = 0
        while (index < result.length) {
            val ch = result[index]
            if (ch == '\\' && index + 1 < result.length) {
                out.append(result[index + 1])
                index += 2
            } else {
                out.append(ch)
                index++
            }
        }
        return out.toString()
    }

    private fun percentDecode(value: String): String {
        if ('%' !in value) return value
        return runCatching { URLDecoder.decode(value.replace("+", "%2B"), "UTF-8") }
            .getOrElse { value }
    }
}
