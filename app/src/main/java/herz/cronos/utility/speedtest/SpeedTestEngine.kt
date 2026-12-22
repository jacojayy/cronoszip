package herz.cronos.utility.speedtest

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Lightweight Cloudflare edge speedtest: HTTP latency + jitter, download and upload throughput.
 *
 * Download and upload use several parallel connections (like desktop speedtests) over short,
 * fixed-time windows so high-bandwidth links are saturated without making the test feel slow.
 * Use one instance per run; call [cancel] from another thread to abort blocking transfers.
 */
class SpeedTestEngine {
    private val activeConnections = ConcurrentHashMap.newKeySet<HttpURLConnection>()

    @Volatile
    private var cancelled = false

    fun cancel() {
        cancelled = true
        val snapshot = activeConnections.toList()
        activeConnections.clear()
        snapshot.forEach { connection ->
            runCatching { connection.disconnect() }
        }
    }

    suspend fun run(onProgress: (SpeedTestProgress) -> Unit): SpeedTestResult {
        ensureRunning()
        val server = fetchServerLabel()
        ensureRunning()

        onProgress(SpeedTestProgress(stage = SpeedTestStage.Ping))
        val pingSamples = measureLatencySamples()
        val (ping, jitter) = SpeedMath.latencyStats(pingSamples)
        ensureRunning()

        onProgress(
            SpeedTestProgress(
                stage = SpeedTestStage.Download,
                pingMs = ping,
                jitterMs = jitter,
            ),
        )
        val downloadBps = measureDownload { live ->
            onProgress(
                SpeedTestProgress(
                    stage = SpeedTestStage.Download,
                    liveBps = live,
                    downloadBps = live,
                    pingMs = ping,
                    jitterMs = jitter,
                ),
            )
        }
        ensureRunning()

        onProgress(
            SpeedTestProgress(
                stage = SpeedTestStage.Upload,
                liveBps = 0.0,
                downloadBps = downloadBps,
                pingMs = ping,
                jitterMs = jitter,
            ),
        )
        val uploadBps = measureUpload { live ->
            onProgress(
                SpeedTestProgress(
                    stage = SpeedTestStage.Upload,
                    liveBps = live,
                    downloadBps = downloadBps,
                    uploadBps = live,
                    pingMs = ping,
                    jitterMs = jitter,
                ),
            )
        }
        ensureRunning()

        val result = SpeedTestResult(
            pingMs = ping,
            jitterMs = jitter,
            downloadBps = downloadBps,
            uploadBps = uploadBps,
            server = server,
            completedAt = System.currentTimeMillis(),
        )
        onProgress(
            SpeedTestProgress(
                stage = SpeedTestStage.Done,
                liveBps = downloadBps,
                downloadBps = downloadBps,
                uploadBps = uploadBps,
                pingMs = ping,
                jitterMs = jitter,
            ),
        )
        return result
    }

    private suspend fun measureLatencySamples(): List<Double> {
        val samples = ArrayList<Double>(PING_SAMPLES)
        // Warm up DNS/TLS so the first measured sample is not inflated by setup costs.
        try {
            pingOnce()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            ensureRunning()
        }
        repeat(PING_SAMPLES) {
            ensureRunning()
            samples.add(pingOnce())
        }
        if (samples.isEmpty()) throw IOException("Latency test returned no samples.")
        return samples
    }

    private suspend fun pingOnce(): Double {
        val started = System.nanoTime()
        val connection = open("$BASE_URL/__down?bytes=0&t=${System.nanoTime()}", "GET")
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("Latency test failed (HTTP $code).")
            connection.inputStream.use { input ->
                val buffer = ByteArray(1024)
                while (true) {
                    ensureRunning()
                    if (input.read(buffer) < 0) break
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: IOException) {
            ensureRunning()
            throw error
        } finally {
            release(connection)
        }
        return (System.nanoTime() - started) / 1_000_000.0
    }

    private suspend fun fetchServerLabel(): String {
        val connection = try {
            open("$BASE_URL/meta", "GET")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            ensureRunning()
            return "Cloudflare"
        }
        return try {
            val code = connection.responseCode
            if (code !in 200..299) return "Cloudflare"
            val text = connection.inputStream.use { input ->
                val buffer = ByteArray(16 * 1024)
                var total = 0
                while (total < buffer.size) {
                    ensureRunning()
                    val read = input.read(buffer, total, buffer.size - total)
                    if (read < 0) break
                    total += read
                }
                String(buffer, 0, total, Charsets.UTF_8)
            }
            SpeedMath.parseServerLabel(text)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            ensureRunning()
            "Cloudflare"
        } finally {
            release(connection)
        }
    }

    private suspend fun measureDownload(onProgress: (Double) -> Unit): Double {
        val started = System.nanoTime()
        val deadline = started + DOWNLOAD_DURATION_NANOS
        val totalBytes = AtomicLong(0L)
        val lastReport = AtomicLong(0L)
        val lastError = AtomicReference<Throwable?>(null)

        coroutineScope {
            repeat(DOWNLOAD_STREAMS) {
                launch(Dispatchers.IO) {
                    val buffer = ByteArray(DOWNLOAD_BUFFER_SIZE)
                    try {
                        while (isActive && !cancelled &&
                            System.nanoTime() < deadline &&
                            totalBytes.get() < MAX_DOWNLOAD_BYTES
                        ) {
                            val connection = open(
                                "$BASE_URL/__down?bytes=$DOWNLOAD_CHUNK_BYTES&t=${System.nanoTime()}",
                                "GET",
                            )
                            try {
                                val code = connection.responseCode
                                if (code !in 200..299) throw IOException("Download test failed (HTTP $code).")
                                val input = connection.inputStream
                                while (isActive && !cancelled) {
                                    if (System.nanoTime() >= deadline || totalBytes.get() >= MAX_DOWNLOAD_BYTES) break
                                    val read = input.read(buffer)
                                    if (read < 0) break
                                    if (read > 0) {
                                        val total = totalBytes.addAndGet(read.toLong())
                                        val now = System.nanoTime()
                                        val previousReport = lastReport.get()
                                        if (now - previousReport >= REPORT_INTERVAL_NANOS &&
                                            lastReport.compareAndSet(previousReport, now)
                                        ) {
                                            val elapsed = (now - started).coerceAtLeast(1L) / 1_000_000_000.0
                                            onProgress(total * 8.0 / elapsed)
                                        }
                                    }
                                }
                            } catch (cancelledError: CancellationException) {
                                throw cancelledError
                            } catch (error: IOException) {
                                ensureRunning()
                                lastError.compareAndSet(null, error)
                                return@launch
                            } finally {
                                release(connection)
                            }
                        }
                    } catch (cancelledError: CancellationException) {
                        throw cancelledError
                    }
                }
            }
        }
        ensureRunning()
        val total = totalBytes.get()
        if (total <= 0L) {
            throw (lastError.get() as? IOException ?: IOException("Download test returned no data."))
        }
        val elapsed = (System.nanoTime() - started).coerceAtLeast(1L) / 1_000_000_000.0
        val bps = total * 8.0 / elapsed
        onProgress(bps)
        return bps
    }

    private suspend fun measureUpload(onProgress: (Double) -> Unit): Double {
        val started = System.nanoTime()
        val deadline = started + UPLOAD_DURATION_NANOS
        val totalBytes = AtomicLong(0L)
        val lastReport = AtomicLong(0L)
        val lastError = AtomicReference<Throwable?>(null)

        coroutineScope {
            repeat(UPLOAD_STREAMS) {
                launch(Dispatchers.IO) {
                    val buffer = ByteArray(UPLOAD_BUFFER_SIZE)
                    try {
                        while (isActive && !cancelled &&
                            System.nanoTime() < deadline &&
                            totalBytes.get() < MAX_UPLOAD_BYTES
                        ) {
                            val connection = open("$BASE_URL/__up?t=${System.nanoTime()}", "POST")
                            connection.doOutput = true
                            connection.setRequestProperty("Content-Type", "application/octet-stream")
                            connection.setFixedLengthStreamingMode(UPLOAD_CHUNK_BYTES)
                            var aborted = false
                            try {
                                val output = connection.outputStream
                                var sent = 0
                                while (sent < UPLOAD_CHUNK_BYTES) {
                                    ensureRunning()
                                    if (System.nanoTime() >= deadline || totalBytes.get() >= MAX_UPLOAD_BYTES) {
                                        aborted = true
                                        break
                                    }
                                    val chunk = minOf(buffer.size, UPLOAD_CHUNK_BYTES - sent)
                                    output.write(buffer, 0, chunk)
                                    sent += chunk
                                    val total = totalBytes.addAndGet(chunk.toLong())
                                    val now = System.nanoTime()
                                    val previousReport = lastReport.get()
                                    if (now - previousReport >= REPORT_INTERVAL_NANOS &&
                                        lastReport.compareAndSet(previousReport, now)
                                    ) {
                                        val elapsed = (now - started).coerceAtLeast(1L) / 1_000_000_000.0
                                        onProgress(total * 8.0 / elapsed)
                                    }
                                }
                                if (!aborted) {
                                    output.close()
                                    val code = connection.responseCode
                                    if (code !in 200..299) throw IOException("Upload test failed (HTTP $code).")
                                    connection.inputStream.use { input ->
                                        while (isActive && !cancelled) {
                                            if (input.read(buffer) < 0) break
                                        }
                                    }
                                }
                            } catch (cancelledError: CancellationException) {
                                throw cancelledError
                            } catch (error: IOException) {
                                ensureRunning()
                                lastError.compareAndSet(null, error)
                                return@launch
                            } finally {
                                if (aborted) runCatching { connection.disconnect() }
                                release(connection)
                            }
                        }
                    } catch (cancelledError: CancellationException) {
                        throw cancelledError
                    }
                }
            }
        }
        ensureRunning()
        val total = totalBytes.get()
        if (total <= 0L) {
            throw (lastError.get() as? IOException ?: IOException("Upload test sent no data."))
        }
        val elapsed = (System.nanoTime() - started).coerceAtLeast(1L) / 1_000_000_000.0
        val bps = total * 8.0 / elapsed
        onProgress(bps)
        return bps
    }

    private fun open(url: String, method: String): HttpURLConnection {
        if (cancelled) throw CancellationException("Speed test cancelled.")
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = READ_TIMEOUT_MS
        connection.instanceFollowRedirects = true
        connection.useCaches = false
        connection.setRequestProperty("User-Agent", "CronosSpeedtest/1.0")
        connection.setRequestProperty("Cache-Control", "no-cache")
        connection.setRequestProperty("Pragma", "no-cache")
        connection.setRequestProperty("Accept-Encoding", "identity")
        activeConnections.add(connection)
        if (cancelled) {
            release(connection)
            throw CancellationException("Speed test cancelled.")
        }
        return connection
    }

    private fun release(connection: HttpURLConnection) {
        activeConnections.remove(connection)
        runCatching { connection.disconnect() }
    }

    private suspend fun ensureRunning() {
        currentCoroutineContext().ensureActive()
        if (cancelled) throw CancellationException("Speed test cancelled.")
    }

    private companion object {
        const val BASE_URL = "https://speed.cloudflare.com"
        const val CONNECT_TIMEOUT_MS = 8_000
        const val READ_TIMEOUT_MS = 8_000
        const val PING_SAMPLES = 4
        const val DOWNLOAD_STREAMS = 4
        const val UPLOAD_STREAMS = 4
        const val DOWNLOAD_BUFFER_SIZE = 64 * 1024
        const val UPLOAD_BUFFER_SIZE = 128 * 1024
        const val DOWNLOAD_CHUNK_BYTES = 25_000_000
        const val UPLOAD_CHUNK_BYTES = 4 * 1024 * 1024
        const val DOWNLOAD_DURATION_NANOS = 5_000_000_000L
        const val UPLOAD_DURATION_NANOS = 5_000_000_000L
        const val MAX_DOWNLOAD_BYTES = 600_000_000L
        const val MAX_UPLOAD_BYTES = 600_000_000L
        const val REPORT_INTERVAL_NANOS = 150_000_000L
    }
}
