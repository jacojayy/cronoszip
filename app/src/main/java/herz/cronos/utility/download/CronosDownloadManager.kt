package herz.cronos.utility.download

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import herz.cronos.utility.service.DownloadNotifications
import herz.cronos.utility.service.DownloadService
import herz.cronos.utility.util.formatBytes
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.Collections
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Multi-connection download manager with pause/resume, progress persistence, range fallback
 * and a foreground service notification. All state changes are serialized through [lock].
 */
object CronosDownloadManager {
    private const val MAX_CONCURRENT_DOWNLOADS = 2
    private const val CONNECT_TIMEOUT_MS = 20_000
    private const val READ_TIMEOUT_MS = 30_000
    private const val BUFFER_SIZE = 64 * 1024
    private const val MAX_REDIRECTS = 8
    private const val MAX_ATTEMPTS = 5
    private const val PROGRESS_INTERVAL_NANOS = 150_000_000L
    private const val PERSIST_INTERVAL_NANOS = 800_000_000L
    private const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/125.0.0.0 Mobile Safari/537.36"
    private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val _state = MutableStateFlow(DownloadState())
    val state: StateFlow<DownloadState> = _state.asStateFlow()

    private val jobs = mutableMapOf<String, Job>()
    private val runtimes = mutableMapOf<String, TaskRuntime>()
    private val connections = ConcurrentHashMap<String, MutableSet<HttpURLConnection>>()

    @Volatile
    private var appContext: Context? = null
    @Volatile
    private var store: DownloadStore? = null
    @Volatile
    private var serviceRequested = false

    /** Loads persisted downloads once. Interrupted downloads come back paused and resumable. */
    fun ensureInitialized(context: Context) {
        if (appContext != null) return
        synchronized(lock) {
            if (appContext != null) return
            val ctx = context.applicationContext
            appContext = ctx
            val loadedStore = DownloadStore(ctx)
            store = loadedStore
            val loaded = loadedStore.load().map { task ->
                if (task.isActive) {
                    task.copy(status = DownloadStatus.Paused, speedBps = 0.0, error = null)
                } else {
                    task
                }
            }
            _state.value = DownloadState(loaded)
        }
    }

    /** Adds a new HTTP(S) download to the queue and returns its task id. */
    fun enqueue(
        context: Context,
        url: String,
        fileNameHint: String? = null,
        mimeType: String? = null,
        sizeHint: Long = -1L,
        userAgent: String? = null,
        referer: String? = null,
    ): Result<String> {
        ensureInitialized(context)
        val cleanedUrl = url.trim()
        if (!DownloadLogic.isHttpUrl(cleanedUrl)) {
            return Result.failure(IllegalArgumentException("Only http:// and https:// links can be downloaded."))
        }
        return runCatching {
            val ctx = requireContext()
            val dir = downloadDirectory(ctx)
            val desired = if (fileNameHint.isNullOrBlank()) {
                DownloadLogic.fileNameFromUrl(cleanedUrl)
            } else {
                DownloadLogic.sanitizeFileName(fileNameHint)
            }
            val taskId = UUID.randomUUID().toString()
            val task = synchronized(lock) {
                val reserved = buildSet {
                    addAll(dir.list()?.toList().orEmpty())
                    addAll(
                        _state.value.tasks
                            .filter { File(it.filePath).parentFile?.absolutePath == dir.absolutePath }
                            .map { it.fileName },
                    )
                }
                val unique = DownloadLogic.uniqueFileName(desired, reserved)
                val file = File(dir, unique)
                DownloadTask(
                    id = taskId,
                    url = cleanedUrl,
                    fileName = unique,
                    filePath = file.absolutePath,
                    mimeType = mimeType?.takeIf { it.isNotBlank() },
                    totalBytes = if (sizeHint > 0L) sizeHint else -1L,
                    createdAt = System.currentTimeMillis(),
                    userAgent = userAgent?.takeIf { it.isNotBlank() },
                    referer = referer?.takeIf { it.isNotBlank() },
                )
            }
            synchronized(lock) {
                _state.value = DownloadState(listOf(task) + _state.value.tasks)
                persistLocked()
            }
            pump()
            taskId
        }
    }

    /** Records a file the browser already saved itself (blob/data downloads) as completed. */
    fun recordSavedFile(
        context: Context,
        file: File,
        mimeType: String? = null,
        sourceUrl: String? = null,
    ): Result<String> {
        ensureInitialized(context)
        return runCatching {
            val ctx = requireContext()
            val taskId = UUID.randomUUID().toString()
            val createdAt = System.currentTimeMillis()
            val size = if (file.isFile) file.length() else 0L
            val task = DownloadTask(
                id = taskId,
                url = sourceUrl?.takeIf { it.isNotBlank() } ?: file.toURI().toString(),
                fileName = file.name,
                filePath = file.absolutePath,
                mimeType = mimeType?.takeIf { it.isNotBlank() },
                totalBytes = size,
                downloadedBytes = size,
                status = DownloadStatus.Completed,
                createdAt = createdAt,
                completedAt = createdAt,
            )
            synchronized(lock) {
                _state.value = DownloadState(listOf(task) + _state.value.tasks)
                persistLocked()
            }
            DownloadNotifications.postResult(
                ctx,
                "Download complete",
                "${task.fileName} · ${formatBytes(task.downloadedBytes)}",
            )
            taskId
        }
    }

    fun pause(id: String) {
        if (appContext == null) return
        synchronized(lock) {
            val task = taskLocked(id) ?: return
            when (task.status) {
                DownloadStatus.Queued -> {
                    updateTaskLocked(id) {
                        it.copy(status = DownloadStatus.Paused, speedBps = 0.0, error = null)
                    }
                    persistLocked()
                }
                DownloadStatus.Downloading -> {
                    val runtime = runtimes.remove(id)
                    val snapshot = if (runtime != null) snapshotFromRuntime(task, runtime) else task
                    updateTaskLocked(id) {
                        snapshot.copy(status = DownloadStatus.Paused, speedBps = 0.0, error = null)
                    }
                    persistLocked()
                    jobs.remove(id)?.cancel()
                    disconnectTask(id)
                }
                else -> return
            }
        }
        pump()
    }

    /** Pauses every queued or running task (used by service timeout handling). */
    fun pauseAll() {
        if (appContext == null) return
        synchronized(lock) {
            val active = _state.value.tasks.filter { it.isActive }
            if (active.isEmpty()) return
            active.forEach { task ->
                when (task.status) {
                    DownloadStatus.Queued -> updateTaskLocked(task.id) {
                        it.copy(status = DownloadStatus.Paused, speedBps = 0.0, error = null)
                    }
                    DownloadStatus.Downloading -> {
                        val runtime = runtimes.remove(task.id)
                        val snapshot = if (runtime != null) snapshotFromRuntime(task, runtime) else task
                        updateTaskLocked(task.id) {
                            snapshot.copy(status = DownloadStatus.Paused, speedBps = 0.0, error = null)
                        }
                        jobs.remove(task.id)?.cancel()
                        disconnectTask(task.id)
                    }
                    else -> Unit
                }
            }
            persistLocked()
        }
        pump()
    }

    fun resume(id: String) {
        if (appContext == null) return
        synchronized(lock) {
            val task = taskLocked(id) ?: return
            if (task.status != DownloadStatus.Paused && task.status != DownloadStatus.Failed) return
            updateTaskLocked(id) {
                it.copy(status = DownloadStatus.Queued, speedBps = 0.0, error = null)
            }
            persistLocked()
        }
        pump()
    }

    /**
     * Removes a task. Active downloads are cancelled and partial files are deleted.
     * Completed files stay on disk; only their row leaves the management list.
     */
    fun remove(id: String) {
        if (appContext == null) return
        synchronized(lock) {
            val task = taskLocked(id) ?: return
            jobs.remove(id)?.cancel()
            runtimes.remove(id)
            disconnectTask(id)
            _state.value = DownloadState(_state.value.tasks.filterNot { it.id == id })
            if (task.status != DownloadStatus.Completed) {
                runCatching { File(task.filePath).delete() }
            }
            persistLocked()
        }
        pump()
    }

    /** Removes completed and failed rows. Completed files are kept; failed partial files are deleted. */
    fun clearFinished() {
        if (appContext == null) return
        synchronized(lock) {
            val finished = _state.value.tasks.filter { it.isFinished }
            if (finished.isEmpty()) return
            finished.filter { it.status == DownloadStatus.Failed }.forEach { task ->
                runCatching { File(task.filePath).delete() }
            }
            _state.value = DownloadState(_state.value.tasks.filterNot { it.isFinished })
            persistLocked()
        }
        pump()
    }

    private fun pump() {
        synchronized(lock) {
            val running = _state.value.tasks.count { it.status == DownloadStatus.Downloading }
            var slots = (MAX_CONCURRENT_DOWNLOADS - running).coerceAtLeast(0)
            if (slots > 0) {
                val queued = _state.value.tasks
                    .filter { it.status == DownloadStatus.Queued }
                    .sortedBy { it.createdAt }
                for (task in queued) {
                    if (slots <= 0) break
                    if (jobs[task.id]?.isActive == true) continue
                    updateTaskLocked(task.id) {
                        it.copy(status = DownloadStatus.Downloading, speedBps = 0.0, error = null)
                    }
                    jobs[task.id] = scope.launch { executeTask(task.id) }
                    slots -= 1
                }
                persistLocked()
            }
        }
        syncService()
    }

    internal fun onServiceDestroyed() {
        serviceRequested = false
        if (_state.value.tasks.any { it.isActive }) {
            android.os.Handler(android.os.Looper.getMainLooper()).post { syncService() }
        }
    }

    private fun syncService() {
        val ctx = appContext ?: return
        val active = _state.value.tasks.any { it.isActive }
        if (active) {
            if (!serviceRequested) {
                runCatching {
                    ContextCompat.startForegroundService(ctx, Intent(ctx, DownloadService::class.java))
                }.onSuccess {
                    serviceRequested = true
                }
            }
        } else if (serviceRequested) {
            serviceRequested = false
            runCatching { ctx.stopService(Intent(ctx, DownloadService::class.java)) }
        }
    }

    private suspend fun executeTask(taskId: String) {
        var runtime: TaskRuntime? = null
        try {
            val initial = synchronized(lock) {
                taskLocked(taskId)?.takeIf { it.status == DownloadStatus.Downloading }
            } ?: return
            runtime = prepareRuntime(taskId, initial) ?: return
            if (runtime.segments != null) {
                downloadMulti(taskId, runtime)
            } else {
                downloadSingle(taskId, runtime)
            }
            completeTask(taskId, runtime)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (throwable: Throwable) {
            currentCoroutineContext().ensureActive()
            failTask(taskId, throwable)
        } finally {
            val rt = runtime
            if (rt != null) {
                closeRuntime(rt)
                val wasCurrent = synchronized(lock) {
                    if (runtimes[taskId] === rt) {
                        runtimes.remove(taskId)
                        true
                    } else {
                        false
                    }
                }
                if (wasCurrent) {
                    disconnectTask(taskId)
                    connections.remove(taskId)
                }
            }
            val myJob = currentCoroutineContext()[Job]
            val stillOwner = synchronized(lock) {
                if (myJob != null && jobs[taskId] === myJob) {
                    jobs.remove(taskId)
                    true
                } else {
                    false
                }
            }
            if (rt == null && stillOwner) {
                disconnectTask(taskId)
                connections.remove(taskId)
            }
            pump()
        }
    }

    private suspend fun prepareRuntime(taskId: String, initial: DownloadTask): TaskRuntime? {
        val probe = probeUrl(taskId, initial)
        currentCoroutineContext().ensureActive()

        val latest = synchronized(lock) { taskLocked(taskId) } ?: return null
        if (latest.status != DownloadStatus.Downloading) {
            throw CancellationException("Download is no longer active.")
        }

        var fileName = latest.fileName
        var filePath = latest.filePath
        var targetFile = File(filePath)
        val fresh = latest.segments.isEmpty() &&
            latest.downloadedBytes <= 0L &&
            !targetFile.exists()
        val suggested = probe.suggestedName?.let { DownloadLogic.sanitizeFileName(it) }
        if (fresh && suggested != null && suggested != latest.fileName) {
            val dir = targetFile.parentFile ?: downloadDirectory(requireContext())
            dir.mkdirs()
            val reserved = buildSet {
                addAll(dir.list()?.toList().orEmpty())
                addAll(
                    _state.value.tasks
                        .filter {
                            it.id != latest.id &&
                                File(it.filePath).parentFile?.absolutePath == dir.absolutePath
                        }
                        .map { it.fileName },
                )
            }
            val unique = DownloadLogic.uniqueFileName(suggested, reserved)
            fileName = unique
            filePath = File(dir, unique).absolutePath
            targetFile = File(filePath)
        }

        val mime = probe.mimeType
            ?.takeIf { it.isNotBlank() && it != "application/octet-stream" }
            ?: latest.mimeType?.takeIf { it.isNotBlank() }
            ?: probe.mimeType
        val total = probe.totalBytes

        if (total == 0L) {
            targetFile.parentFile?.mkdirs()
            try {
                targetFile.writeBytes(ByteArray(0))
            } catch (error: Throwable) {
                throw IOException("Could not create file: ${error.message}", error)
            }
            completeDirect(
                taskId = taskId,
                fileName = fileName,
                filePath = filePath,
                mimeType = mime,
                totalBytes = 0L,
                downloadedBytes = 0L,
                segments = emptyList(),
                finalUrl = probe.finalUrl,
            )
            return null
        }

        val existingSegments = latest.segments
        val canResumeSegments = existingSegments.isNotEmpty() &&
            probe.acceptsRanges &&
            total > 0L &&
            existingSegments.sumOf { it.length } == total &&
            targetFile.isFile &&
            targetFile.length() == total
        if (canResumeSegments) {
            val cleaned = existingSegments.map {
                it.copy(downloaded = it.downloaded.coerceIn(0L, it.length))
            }
            if (cleaned.all { it.isComplete }) {
                completeDirect(
                    taskId = taskId,
                    fileName = fileName,
                    filePath = filePath,
                    mimeType = mime,
                    totalBytes = total,
                    downloadedBytes = total,
                    segments = cleaned,
                    finalUrl = probe.finalUrl,
                )
                return null
            }
            val raf = RandomAccessFile(targetFile, "rw")
            raf.setLength(total)
            val runtime = TaskRuntime(
                id = taskId,
                file = targetFile,
                finalUrl = probe.finalUrl,
                totalBytes = total,
                segments = cleaned,
                singleStartOffset = 0L,
                raf = raf,
                userAgent = latest.userAgent,
                referer = latest.referer,
            )
            return beginRuntime(taskId, fileName, filePath, mime, total, cleaned, cleaned.sumOf { it.downloaded }, probe.finalUrl, runtime)
        }

        // A task without segment records is a single stream that may already have partial bytes.
        val existingSingle = latest.segments.isEmpty() && targetFile.isFile
        val existingLength = if (existingSingle) targetFile.length() else 0L
        if (existingSingle && total > 0L && existingLength == total) {
            completeDirect(
                taskId = taskId,
                fileName = fileName,
                filePath = filePath,
                mimeType = mime,
                totalBytes = total,
                downloadedBytes = total,
                segments = emptyList(),
                finalUrl = probe.finalUrl,
            )
            return null
        }

        val hasSinglePartial = existingSingle && existingLength > 0L &&
            (total <= 0L || existingLength < total)
        if (probe.acceptsRanges && total > 0L && !hasSinglePartial) {
            val planned = DownloadLogic.planSegments(total, latest.connections)
            if (planned.size > 1) {
                targetFile.parentFile?.mkdirs()
                val raf = RandomAccessFile(targetFile, "rw")
                raf.setLength(total)
                val runtime = TaskRuntime(
                    id = taskId,
                    file = targetFile,
                    finalUrl = probe.finalUrl,
                    totalBytes = total,
                    segments = planned,
                    singleStartOffset = 0L,
                    raf = raf,
                    userAgent = latest.userAgent,
                    referer = latest.referer,
                )
                return beginRuntime(taskId, fileName, filePath, mime, total, planned, 0L, probe.finalUrl, runtime)
            }
        }

        var offset = 0L
        if (hasSinglePartial && probe.acceptsRanges) {
            offset = existingLength
        }
        targetFile.parentFile?.mkdirs()
        val raf = RandomAccessFile(targetFile, "rw")
        raf.setLength(offset)
        val runtime = TaskRuntime(
            id = taskId,
            file = targetFile,
            finalUrl = probe.finalUrl,
            totalBytes = total,
            segments = null,
            singleStartOffset = offset,
            raf = raf,
            userAgent = latest.userAgent,
            referer = latest.referer,
        )
        return beginRuntime(taskId, fileName, filePath, mime, total, emptyList(), offset, probe.finalUrl, runtime)
    }

    private fun beginRuntime(
        taskId: String,
        fileName: String,
        filePath: String,
        mimeType: String?,
        totalBytes: Long,
        segments: List<DownloadSegment>,
        downloadedBytes: Long,
        finalUrl: String,
        runtime: TaskRuntime,
    ): TaskRuntime {
        try {
            synchronized(lock) {
                val current = taskLocked(taskId) ?: throw CancellationException("Download was removed.")
                if (current.status != DownloadStatus.Downloading) {
                    throw CancellationException("Download is no longer active.")
                }
                updateTaskLocked(taskId) {
                    it.copy(
                        fileName = fileName,
                        filePath = filePath,
                        mimeType = mimeType,
                        totalBytes = totalBytes,
                        downloadedBytes = downloadedBytes,
                        segments = segments,
                        finalUrl = finalUrl,
                        speedBps = 0.0,
                        error = null,
                    )
                }
                runtimes[taskId] = runtime
                persistLocked()
            }
            return runtime
        } catch (cancelled: CancellationException) {
            closeRuntime(runtime)
            throw cancelled
        }
    }

    private suspend fun probeUrl(taskId: String, task: DownloadTask): ProbeResult {
        val headers = buildHeaders(task.userAgent, task.referer, "bytes=0-0")
        val opened = openFollowRedirects(taskId, task.url, "GET", headers)
        val connection = opened.connection
        try {
            currentCoroutineContext().ensureActive()
            val code = connection.responseCode
            val contentRange = connection.getHeaderField("Content-Range")
            val totalFromRange = DownloadLogic.contentRangeTotal(contentRange)
            val contentLength = connection.contentLengthLong
            val mime = connection.contentType
                ?.substringBefore(';')
                ?.trim()
                ?.takeIf { it.isNotBlank() }
            val suggested = DownloadLogic.parseContentDisposition(connection.getHeaderField("Content-Disposition"))
            return when {
                code == HttpURLConnection.HTTP_PARTIAL -> {
                    val total = totalFromRange ?: -1L
                    ProbeResult(opened.finalUrl, total, total >= 0L, mime, suggested)
                }
                code == 416 -> {
                    val total = totalFromRange ?: 0L
                    ProbeResult(opened.finalUrl, total, total > 0L, mime, suggested)
                }
                code in 200..299 -> {
                    val total = if (contentLength >= 0L) contentLength else -1L
                    ProbeResult(opened.finalUrl, total, false, mime, suggested)
                }
                else -> {
                    runCatching { connection.errorStream?.close() }
                    throw IOException("Server returned HTTP $code.")
                }
            }
        } finally {
            untrackConnection(taskId, connection)
        }
    }

    private suspend fun downloadMulti(taskId: String, runtime: TaskRuntime) {
        val segments = runtime.segments ?: return
        coroutineScope {
            segments.indices.map { index ->
                async(Dispatchers.IO) {
                    try {
                        downloadSegment(taskId, runtime, index)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (throwable: Throwable) {
                        currentCoroutineContext().ensureActive()
                        disconnectTask(taskId)
                        throw throwable
                    }
                }
            }.awaitAll()
        }
    }

    private suspend fun downloadSegment(taskId: String, runtime: TaskRuntime, index: Int) {
        val segments = runtime.segments ?: return
        val segment = segments[index]
        var failures = 0
        while (runtime.segmentProgress[index].get() < segment.length) {
            currentCoroutineContext().ensureActive()
            val already = runtime.segmentProgress[index].get()
            val rangeStart = segment.start + already
            val rangeEnd = segment.endExclusive - 1L
            val headers = buildHeaders(runtime.userAgent, runtime.referer, "bytes=$rangeStart-$rangeEnd")
            var connection: HttpURLConnection? = null
            var failure: IOException? = null
            try {
                val opened = openFollowRedirects(taskId, runtime.finalUrl, "GET", headers)
                connection = opened.connection
                val code = connection.responseCode
                if (code != HttpURLConnection.HTTP_PARTIAL) {
                    if (code == HttpURLConnection.HTTP_OK) {
                        throw IOException("Server stopped supporting partial downloads.")
                    }
                    throw IOException("Server returned HTTP $code for part ${index + 1}.")
                }
                val returnedStart = DownloadLogic.contentRangeStart(connection.getHeaderField("Content-Range"))
                if (returnedStart != null && returnedStart != rangeStart) {
                    throw IOException("Server returned an unexpected byte range for part ${index + 1}.")
                }
                val input = connection.inputStream
                val buffer = ByteArray(BUFFER_SIZE)
                var downloaded = already
                while (downloaded < segment.length) {
                    currentCoroutineContext().ensureActive()
                    val wanted = minOf(buffer.size.toLong(), segment.length - downloaded).toInt()
                    val read = input.read(buffer, 0, wanted)
                    if (read < 0) break
                    if (read > 0) {
                        synchronized(runtime.fileLock) {
                            val raf = runtime.raf ?: throw IOException("Download file is not open.")
                            raf.seek(segment.start + downloaded)
                            raf.write(buffer, 0, read)
                        }
                        downloaded += read
                        runtime.segmentProgress[index].set(downloaded)
                        failures = 0
                        publishThrottled(taskId, runtime)
                    }
                }
                if (downloaded < segment.length) {
                    throw IOException("Connection closed before part ${index + 1} finished.")
                }
                return
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (throwable: Throwable) {
                currentCoroutineContext().ensureActive()
                failure = throwable as? IOException
                    ?: IOException(throwable.message ?: "Part ${index + 1} failed.", throwable)
            } finally {
                connection?.let { untrackConnection(taskId, it) }
            }
            val error = failure ?: continue
            failures += 1
            if (failures >= MAX_ATTEMPTS) throw error
            delay(350L * failures)
        }
    }

    private suspend fun downloadSingle(taskId: String, runtime: TaskRuntime) {
        val raf = runtime.raf ?: throw IOException("Download file is not open.")
        var failures = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            var offset = runtime.singleDownloaded.get()
            val range = if (offset > 0L) "bytes=$offset-" else null
            val headers = buildHeaders(runtime.userAgent, runtime.referer, range)
            var connection: HttpURLConnection? = null
            var failure: IOException? = null
            try {
                val opened = openFollowRedirects(taskId, runtime.finalUrl, "GET", headers)
                connection = opened.connection
                val code = connection.responseCode
                if (offset > 0L) {
                    when (code) {
                        HttpURLConnection.HTTP_PARTIAL -> {
                            val start = DownloadLogic.contentRangeStart(connection.getHeaderField("Content-Range"))
                            if (start != null && start != offset) {
                                throw IOException("Server returned an unexpected byte range.")
                            }
                        }
                        HttpURLConnection.HTTP_OK -> {
                            // The server ignored our Range header; restart with this full response.
                            offset = 0L
                            runtime.singleDownloaded.set(0L)
                            synchronized(runtime.fileLock) { raf.setLength(0L) }
                        }
                        416 -> {
                            if (runtime.totalBytes > 0L && offset >= runtime.totalBytes) return
                            throw IOException("Server rejected the resume request (HTTP 416).")
                        }
                        else -> throw IOException("Server returned HTTP $code.")
                    }
                } else if (code !in 200..299) {
                    throw IOException("Server returned HTTP $code.")
                }
                if (code == HttpURLConnection.HTTP_PARTIAL) {
                    DownloadLogic.contentRangeTotal(connection.getHeaderField("Content-Range"))
                        ?.takeIf { it > 0L }
                        ?.let { runtime.totalBytes = it }
                } else {
                    val len = connection.contentLengthLong
                    if (len >= 0L) runtime.totalBytes = offset + len
                }
                val input = connection.inputStream
                val buffer = ByteArray(BUFFER_SIZE)
                var downloaded = offset
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (read > 0) {
                        val room = if (runtime.totalBytes > 0L) runtime.totalBytes - downloaded else Long.MAX_VALUE
                        if (room <= 0L) break
                        val toWrite = minOf(read.toLong(), room).toInt()
                        synchronized(runtime.fileLock) {
                            raf.seek(downloaded)
                            raf.write(buffer, 0, toWrite)
                        }
                        downloaded += toWrite
                        runtime.singleDownloaded.set(downloaded)
                        failures = 0
                        publishThrottled(taskId, runtime)
                        if (runtime.totalBytes > 0L && downloaded >= runtime.totalBytes) break
                    }
                }
                if (runtime.totalBytes > 0L && downloaded < runtime.totalBytes) {
                    throw IOException("Download ended early (${downloaded}/${runtime.totalBytes} bytes).")
                }
                runtime.singleDownloaded.set(downloaded)
                return
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (throwable: Throwable) {
                currentCoroutineContext().ensureActive()
                failure = throwable as? IOException
                    ?: IOException(throwable.message ?: "Download failed.", throwable)
            } finally {
                connection?.let { untrackConnection(taskId, it) }
            }
            val error = failure ?: continue
            failures += 1
            if (failures >= MAX_ATTEMPTS) throw error
            delay(400L * failures)
        }
    }

    private fun completeTask(taskId: String, runtime: TaskRuntime) {
        val segments = runtime.updatedSegments()
        val downloaded = runtime.totalDownloaded()
        val total = if (runtime.totalBytes > 0L) runtime.totalBytes else downloaded
        val completedAt = System.currentTimeMillis()
        var updated: DownloadTask? = null
        synchronized(lock) {
            val current = taskLocked(taskId) ?: return
            if (current.status != DownloadStatus.Downloading) return
            updated = updateTaskLocked(taskId) {
                it.copy(
                    status = DownloadStatus.Completed,
                    totalBytes = total,
                    downloadedBytes = downloaded,
                    segments = segments ?: emptyList(),
                    speedBps = 0.0,
                    error = null,
                    completedAt = completedAt,
                )
            }
            persistLocked()
        }
        updated?.let { task ->
            DownloadNotifications.postResult(
                requireContext(),
                "Download complete",
                "${task.fileName} · ${formatBytes(task.downloadedBytes)}",
            )
        }
    }

    private fun completeDirect(
        taskId: String,
        fileName: String,
        filePath: String,
        mimeType: String?,
        totalBytes: Long,
        downloadedBytes: Long,
        segments: List<DownloadSegment>,
        finalUrl: String,
    ) {
        val completedAt = System.currentTimeMillis()
        var updated: DownloadTask? = null
        synchronized(lock) {
            val current = taskLocked(taskId) ?: return
            if (current.status != DownloadStatus.Downloading) return
            updated = updateTaskLocked(taskId) {
                it.copy(
                    fileName = fileName,
                    filePath = filePath,
                    mimeType = mimeType,
                    finalUrl = finalUrl,
                    status = DownloadStatus.Completed,
                    totalBytes = totalBytes,
                    downloadedBytes = downloadedBytes,
                    segments = segments,
                    speedBps = 0.0,
                    error = null,
                    completedAt = completedAt,
                )
            }
            persistLocked()
        }
        updated?.let { task ->
            DownloadNotifications.postResult(
                requireContext(),
                "Download complete",
                "${task.fileName} · ${formatBytes(task.downloadedBytes)}",
            )
        }
    }

    private fun failTask(taskId: String, throwable: Throwable) {
        val message = when (throwable) {
            is java.net.UnknownHostException -> "No internet connection or host not found."
            is java.net.SocketTimeoutException -> "Connection timed out."
            is javax.net.ssl.SSLException -> "Secure connection failed."
            else -> throwable.message?.takeIf { it.isNotBlank() } ?: "Download failed."
        }
        var updated: DownloadTask? = null
        synchronized(lock) {
            val current = taskLocked(taskId) ?: return
            if (current.status != DownloadStatus.Downloading) return
            val runtime = runtimes[taskId]
            val snapshot = if (runtime != null) snapshotFromRuntime(current, runtime) else current
            updated = updateTaskLocked(taskId) {
                snapshot.copy(status = DownloadStatus.Failed, speedBps = 0.0, error = message)
            }
            persistLocked()
        }
        updated?.let { task ->
            DownloadNotifications.postResult(
                requireContext(),
                "Download failed",
                "${task.fileName} · $message",
            )
        }
    }

    private fun publishThrottled(taskId: String, runtime: TaskRuntime) {
        val now = System.nanoTime()
        val last = runtime.lastPublishNanos.get()
        if (now - last < PROGRESS_INTERVAL_NANOS) return
        if (!runtime.lastPublishNanos.compareAndSet(last, now)) return
        synchronized(lock) {
            if (runtimes[taskId] !== runtime) return
            val current = taskLocked(taskId) ?: return
            if (current.status != DownloadStatus.Downloading) return

            val downloaded = runtime.totalDownloaded()
            val sampleNanos = runtime.lastSampleNanos.get()
            val elapsed = (now - sampleNanos) / 1_000_000_000.0
            if (elapsed >= 0.08) {
                val sampleBytes = runtime.lastSampleBytes.getAndSet(downloaded)
                val instant = ((downloaded - sampleBytes).coerceAtLeast(0L)) / elapsed
                runtime.speedBps = if (runtime.speedBps <= 0.0) {
                    instant
                } else {
                    runtime.speedBps * 0.65 + instant * 0.35
                }
                runtime.lastSampleNanos.set(now)
            }
            val total = if (runtime.totalBytes > 0L) runtime.totalBytes else current.totalBytes
            val segments = runtime.updatedSegments() ?: current.segments
            updateTaskLocked(taskId) {
                it.copy(
                    totalBytes = total,
                    downloadedBytes = downloaded,
                    segments = segments,
                    speedBps = runtime.speedBps,
                )
            }
            if (now - runtime.lastPersistNanos.get() >= PERSIST_INTERVAL_NANOS) {
                runtime.lastPersistNanos.set(now)
                persistLocked()
            }
        }
    }

    private fun snapshotFromRuntime(task: DownloadTask, runtime: TaskRuntime): DownloadTask {
        val total = if (runtime.totalBytes > 0L) runtime.totalBytes else task.totalBytes
        return task.copy(
            totalBytes = total,
            downloadedBytes = runtime.totalDownloaded(),
            segments = runtime.updatedSegments() ?: task.segments,
        )
    }

    private fun buildHeaders(userAgent: String?, referer: String?, range: String? = null): Map<String, String> =
        buildMap {
            put("User-Agent", userAgent?.takeIf { it.isNotBlank() } ?: USER_AGENT)
            put("Accept", "*/*")
            put("Accept-Encoding", "identity")
            put("Cache-Control", "no-cache")
            referer?.takeIf { it.isNotBlank() }?.let { put("Referer", it) }
            range?.let { put("Range", it) }
        }

    private suspend fun openFollowRedirects(
        taskId: String,
        url: String,
        method: String,
        headers: Map<String, String>,
    ): OpenedConnection {
        var current = url
        repeat(MAX_REDIRECTS + 1) {
            currentCoroutineContext().ensureActive()
            val connection = try {
                URL(current).openConnection() as HttpURLConnection
            } catch (error: Throwable) {
                throw IOException("Invalid download address: ${error.message}", error)
            }
            connection.requestMethod = method
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            headers.forEach { (key, value) -> connection.setRequestProperty(key, value) }
            trackConnection(taskId, connection)
            val code = try {
                connection.responseCode
            } catch (error: IOException) {
                untrackConnection(taskId, connection)
                throw error
            }
            if (code in REDIRECT_CODES) {
                val location = connection.getHeaderField("Location")
                untrackConnection(taskId, connection)
                if (location.isNullOrBlank()) throw IOException("Server redirected without a location.")
                val next = resolveUrl(current, location)
                if (!DownloadLogic.isHttpUrl(next)) throw IOException("Redirected to an unsupported address.")
                current = next
            } else {
                return OpenedConnection(connection, current)
            }
        }
        throw IOException("Too many redirects.")
    }

    private fun resolveUrl(current: String, location: String): String =
        runCatching { URI(current).resolve(location).toString() }
            .getOrElse { URL(URL(current), location).toString() }

    private fun trackConnection(taskId: String, connection: HttpURLConnection) {
        val set = connections.computeIfAbsent(taskId) {
            Collections.newSetFromMap(ConcurrentHashMap<HttpURLConnection, Boolean>())
        }
        set.add(connection)
    }

    private fun untrackConnection(taskId: String, connection: HttpURLConnection) {
        connections[taskId]?.remove(connection)
        runCatching { connection.disconnect() }
    }

    private fun disconnectTask(taskId: String) {
        connections[taskId]?.toList()?.forEach { connection ->
            runCatching { connection.disconnect() }
        }
    }

    private fun closeRuntime(runtime: TaskRuntime) {
        runCatching { runtime.raf?.close() }
    }

    private fun taskLocked(id: String): DownloadTask? = _state.value.tasks.firstOrNull { it.id == id }

    private fun updateTaskLocked(id: String, transform: (DownloadTask) -> DownloadTask): DownloadTask? {
        val tasks = _state.value.tasks
        val index = tasks.indexOfFirst { it.id == id }
        if (index < 0) return null
        val updated = transform(tasks[index])
        if (updated == tasks[index]) return updated
        val updatedList = tasks.toMutableList().also { it[index] = updated }
        _state.value = DownloadState(updatedList)
        return updated
    }

    private fun persistLocked() {
        store?.save(_state.value.tasks)
    }

    private fun requireContext(): Context =
        appContext ?: error("Download manager is not initialized.")

    private data class ProbeResult(
        val finalUrl: String,
        val totalBytes: Long,
        val acceptsRanges: Boolean,
        val mimeType: String?,
        val suggestedName: String?,
    )

    private data class OpenedConnection(
        val connection: HttpURLConnection,
        val finalUrl: String,
    )

    private class TaskRuntime(
        val id: String,
        val file: File,
        val finalUrl: String,
        @Volatile var totalBytes: Long,
        val segments: List<DownloadSegment>?,
        singleStartOffset: Long,
        val raf: RandomAccessFile?,
        val userAgent: String?,
        val referer: String?,
    ) {
        val segmentProgress: Array<AtomicLong> = segments
            ?.map { AtomicLong(it.downloaded.coerceIn(0L, it.length)) }
            ?.toTypedArray()
            ?: emptyArray()
        val singleDownloaded = AtomicLong(singleStartOffset)
        val fileLock = Any()
        val startedAtNanos: Long = System.nanoTime()
        val lastSampleNanos = AtomicLong(startedAtNanos)
        val lastSampleBytes = AtomicLong(
            if (segments != null) segmentProgress.sumOf { it.get() } else singleStartOffset,
        )
        @Volatile var speedBps: Double = 0.0
        val lastPublishNanos = AtomicLong(0L)
        val lastPersistNanos = AtomicLong(0L)

        fun totalDownloaded(): Long {
            if (segments == null) return singleDownloaded.get()
            var sum = 0L
            for (progress in segmentProgress) sum += progress.get()
            return sum
        }

        fun updatedSegments(): List<DownloadSegment>? =
            segments?.mapIndexed { index, segment ->
                segment.copy(downloaded = segmentProgress[index].get().coerceIn(0L, segment.length))
            }
    }
}
