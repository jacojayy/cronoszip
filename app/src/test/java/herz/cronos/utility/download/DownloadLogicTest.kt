package herz.cronos.utility.download

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadLogicTest {

    @Test
    fun plansBalancedSegmentsThatCoverEveryByteExactlyOnce() {
        val total = 10_485_760L
        val segments = DownloadLogic.planSegments(total, connections = 4)
        assertEquals(4, segments.size)
        assertEquals(0L, segments.first().start)
        assertEquals(total, segments.last().endExclusive)
        assertEquals(total, segments.sumOf { it.length })
        for (index in 1 until segments.size) {
            assertEquals(segments[index - 1].endExclusive, segments[index].start)
        }
        assertTrue(segments.all { it.length == 2_621_440L && it.downloaded == 0L })
        assertEquals(4, segments.map { it.start }.distinct().size)
    }

    @Test
    fun distributesRemainderBytesAcrossFirstSegments() {
        val segments = DownloadLogic.planSegments(10_000_003L, connections = 4)
        assertEquals(listOf(2_500_001L, 2_500_001L, 2_500_001L, 2_500_000L), segments.map { it.length })
        assertEquals(10_000_003L, segments.sumOf { it.length })
    }

    @Test
    fun smallOrEmptyFilesUseOneOrNoSegment() {
        assertTrue(DownloadLogic.planSegments(0L).isEmpty())
        assertTrue(DownloadLogic.planSegments(-5L).isEmpty())
        val small = DownloadLogic.planSegments(1_500_000L, connections = 4)
        assertEquals(1, small.size)
        assertEquals(1_500_000L, small.single().length)
        val capped = DownloadLogic.planSegments(200L * 1024L * 1024L, connections = 99)
        assertEquals(DownloadLogic.MAX_CONNECTIONS, capped.size)
    }

    @Test
    fun segmentsReportProgressAndRemainingBytes() {
        val segment = DownloadSegment(start = 100L, endExclusive = 200L, downloaded = 40L)
        assertEquals(100L, segment.length)
        assertEquals(60L, segment.remaining)
        assertFalse(segment.isComplete)
        assertTrue(segment.copy(downloaded = 100L).isComplete)
        assertTrue(segment.copy(downloaded = 999L).isComplete)
        assertEquals(0L, segment.copy(downloaded = 999L).remaining)
    }

    @Test
    fun sanitizesUnsafeFileNamesAndPaths() {
        assertEquals("evil_.zip", DownloadLogic.sanitizeFileName("../evil?.zip"))
        assertEquals("c_d.txt", DownloadLogic.sanitizeFileName("a/b\\c:d.txt"))
        assertEquals("download.bin", DownloadLogic.sanitizeFileName(null))
        assertEquals("download.bin", DownloadLogic.sanitizeFileName("   "))
        assertEquals("download.bin", DownloadLogic.sanitizeFileName(".."))
        assertEquals("simple_name.bin", DownloadLogic.sanitizeFileName("simple\u0000name.bin"))
        assertEquals("trailing", DownloadLogic.sanitizeFileName("trailing..."))
        assertEquals("photo.jpg", DownloadLogic.sanitizeFileName("photo.jpg"))
        val long = DownloadLogic.sanitizeFileName("a".repeat(300) + ".mp4")
        assertTrue(long.length <= 180)
        assertTrue(long.endsWith(".mp4"))
    }

    @Test
    fun generatesUniqueFileNamesCaseInsensitively() {
        assertEquals("photo.jpg", DownloadLogic.uniqueFileName("photo.jpg", emptySet()))
        assertEquals("photo (1).jpg", DownloadLogic.uniqueFileName("photo.jpg", setOf("PHOTO.JPG")))
        assertEquals(
            "photo (2).jpg",
            DownloadLogic.uniqueFileName("photo.jpg", setOf("photo.jpg", "photo (1).jpg")),
        )
        assertEquals("archive.tar (1).gz", DownloadLogic.uniqueFileName("archive.tar.gz", setOf("archive.tar.gz")))
        assertEquals("readme (1)", DownloadLogic.uniqueFileName("readme", setOf("readme")))

        val dir = Files.createTempDirectory("cronos-dl-name").toFile()
        try {
            java.io.File(dir, "clip.mp4").writeText("x")
            assertEquals("clip (1).mp4", DownloadLogic.uniqueFileName("clip.mp4", dir))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun derivesFileNamesFromUrls() {
        assertEquals("My File.pdf", DownloadLogic.fileNameFromUrl("https://example.com/files/My%20File.pdf?token=1#page=2"))
        assertEquals("download.bin", DownloadLogic.fileNameFromUrl("https://example.com/"))
        assertEquals("download.bin", DownloadLogic.fileNameFromUrl("https://example.com"))
        assertEquals("data.tar.gz", DownloadLogic.fileNameFromUrl("https://example.com/a/data.tar.gz"))
        assertEquals("a b.txt", DownloadLogic.fileNameFromUrl("https://example.com/a%20b.txt"))
    }

    @Test
    fun parsesContentDispositionVariants() {
        assertEquals(
            "report final.pdf",
            DownloadLogic.parseContentDisposition("attachment; filename=\"report final.pdf\""),
        )
        assertEquals(
            "naïve menu.txt",
            DownloadLogic.parseContentDisposition("attachment; filename*=UTF-8''na%C3%AFve%20menu.txt"),
        )
        assertEquals(
            "naïve menu.txt",
            DownloadLogic.parseContentDisposition(
                "attachment; filename=\"fallback.txt\"; filename*=UTF-8''na%C3%AFve%20menu.txt",
            ),
        )
        assertEquals(
            "a;b.txt",
            DownloadLogic.parseContentDisposition("attachment; filename=\"a;b.txt\"; size=10"),
        )
        assertEquals(
            "a\"b.txt",
            DownloadLogic.parseContentDisposition("attachment; filename=\"a\\\"b.txt\""),
        )
        assertEquals(
            "plain.bin",
            DownloadLogic.parseContentDisposition("attachment; filename=plain.bin"),
        )
        assertNull(DownloadLogic.parseContentDisposition(null))
        assertNull(DownloadLogic.parseContentDisposition("attachment"))
        assertNull(DownloadLogic.parseContentDisposition("attachment; filename=\"\""))
    }

    @Test
    fun parsesContentRangeHeaders() {
        assertEquals(12_345L, DownloadLogic.contentRangeTotal("bytes 0-0/12345"))
        assertNull(DownloadLogic.contentRangeTotal("bytes 0-0/*"))
        assertNull(DownloadLogic.contentRangeTotal(null))
        assertNull(DownloadLogic.contentRangeTotal("bytes 0-0/"))
        assertEquals(0L, DownloadLogic.contentRangeTotal("bytes */0"))
        assertEquals(100L, DownloadLogic.contentRangeStart("bytes 100-199/500"))
        assertEquals(0L, DownloadLogic.contentRangeStart("bytes 0-0/500"))
        assertNull(DownloadLogic.contentRangeStart("bytes */0"))
        assertNull(DownloadLogic.contentRangeStart(null))
    }

    @Test
    fun computesTaskProgressEtaAndStateTotals() {
        val task = DownloadTask(
            id = "a",
            url = "https://example.com/file.zip",
            fileName = "file.zip",
            filePath = "/tmp/file.zip",
            totalBytes = 1000L,
            downloadedBytes = 250L,
            status = DownloadStatus.Downloading,
            speedBps = 100.0,
        )
        assertEquals(0.25f, task.progress, 0.0001f)
        assertEquals(25, task.percent)
        assertEquals(8L, task.etaSeconds)
        assertTrue(task.isActive)
        assertFalse(task.isFinished)

        val completed = task.copy(status = DownloadStatus.Completed, downloadedBytes = 1000L, speedBps = 0.0)
        assertEquals(1f, completed.progress, 0.0001f)
        assertNull(completed.etaSeconds)
        assertTrue(completed.isFinished)

        val unknown = task.copy(totalBytes = -1L)
        assertEquals(0f, unknown.progress, 0.0001f)
        assertNull(unknown.etaSeconds)

        val queued = task.copy(status = DownloadStatus.Queued, speedBps = 50.0)
        assertNull(queued.etaSeconds)

        val state = DownloadState(listOf(task, queued, completed))
        assertEquals(2, state.activeCount)
        assertEquals(100.0, state.totalSpeedBps, 0.0001)
    }

    @Test
    fun syncsDownloadedTotalFromSegments() {
        val task = DownloadTask(
            id = "b",
            url = "https://example.com/x",
            fileName = "x",
            filePath = "/tmp/x",
            totalBytes = 300L,
            segments = DownloadLogic.planSegments(300L, connections = 3, minSegmentBytes = 1L),
        )
        val segments = task.segments.mapIndexed { index, segment ->
            segment.copy(downloaded = if (index == 0) 100L else 50L)
        }
        val updated = DownloadLogic.withSegmentProgress(task, segments)
        assertEquals(200L, updated.downloadedBytes)
        assertEquals(3, updated.segments.size)
    }

    @Test
    fun formatsDownloadEta() {
        assertEquals("--", DownloadLogic.formatEta(null))
        assertEquals("done", DownloadLogic.formatEta(0L))
        assertEquals("42s left", DownloadLogic.formatEta(42L))
        assertEquals("2m 5s left", DownloadLogic.formatEta(125L))
        assertEquals("1h 1m left", DownloadLogic.formatEta(3660L))
    }

    @Test
    fun validatesHostsAndFormatsEta() {
        assertTrue(DownloadLogic.isHttpUrl("https://example.com/a"))
        assertTrue(DownloadLogic.isHttpUrl("HTTP://example.com"))
        assertFalse(DownloadLogic.isHttpUrl("ftp://example.com/a"))
        assertFalse(DownloadLogic.isHttpUrl("javascript:alert(1)"))
        assertEquals("example.com", DownloadLogic.hostOf("https://www.example.com/path"))
        assertNotNull(DownloadLogic.sanitizeFileName("x"))
    }
}
