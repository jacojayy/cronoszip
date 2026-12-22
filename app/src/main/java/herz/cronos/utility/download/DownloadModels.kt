package herz.cronos.utility.download

import kotlinx.serialization.Serializable

/** Lifecycle of a queued download. */
enum class DownloadStatus {
    Queued,
    Downloading,
    Paused,
    Completed,
    Failed,
}

/**
 * One byte range of a multi-connection download. [endExclusive] is exclusive so the
 * range is exactly `start until endExclusive` and every planned byte belongs to one segment.
 */
@Serializable
data class DownloadSegment(
    val start: Long,
    val endExclusive: Long,
    val downloaded: Long = 0L,
) {
    val length: Long get() = (endExclusive - start).coerceAtLeast(0L)

    val remaining: Long get() = (length - downloaded.coerceIn(0L, length)).coerceAtLeast(0L)

    val isComplete: Boolean get() = downloaded >= length
}

/** A download persisted between launches and shown in the download manager. */
@Serializable
data class DownloadTask(
    val id: String,
    val url: String,
    val fileName: String,
    val filePath: String,
    val mimeType: String? = null,
    val totalBytes: Long = -1L,
    val downloadedBytes: Long = 0L,
    val status: DownloadStatus = DownloadStatus.Queued,
    val speedBps: Double = 0.0,
    val error: String? = null,
    val createdAt: Long = 0L,
    val completedAt: Long? = null,
    val segments: List<DownloadSegment> = emptyList(),
    val userAgent: String? = null,
    val referer: String? = null,
    val connections: Int = DownloadLogic.DEFAULT_CONNECTIONS,
    val finalUrl: String = "",
) {
    val isActive: Boolean
        get() = status == DownloadStatus.Queued || status == DownloadStatus.Downloading

    val isFinished: Boolean
        get() = status == DownloadStatus.Completed || status == DownloadStatus.Failed

    val progress: Float
        get() = when {
            status == DownloadStatus.Completed -> 1f
            totalBytes > 0L -> (downloadedBytes.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
            else -> 0f
        }

    val etaSeconds: Long?
        get() {
            if (status != DownloadStatus.Downloading || speedBps <= 0.0 || totalBytes <= 0L) return null
            val remaining = (totalBytes - downloadedBytes).coerceAtLeast(0L)
            if (remaining == 0L) return 0L
            return kotlin.math.ceil(remaining / speedBps).toLong().coerceAtLeast(1L)
        }

    val percent: Int
        get() = (progress * 100f).toInt().coerceIn(0, 100)

    val partCount: Int
        get() = segments.size
}

data class DownloadState(
    val tasks: List<DownloadTask> = emptyList(),
) {
    val activeTasks: List<DownloadTask>
        get() = tasks.filter { it.isActive }

    val totalSpeedBps: Double
        get() = tasks.filter { it.status == DownloadStatus.Downloading }.sumOf { it.speedBps }

    val activeCount: Int get() = activeTasks.size
}
