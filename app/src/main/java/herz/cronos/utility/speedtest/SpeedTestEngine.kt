package herz.cronos.utility.speedtest

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive

/**
 * Lightweight Cloudflare edge speedtest: HTTP latency + jitter, download and upload throughput.
 * Use one instance per run; call [cancel] from another thread to abort a blocking transfer.
 */
class SpeedTestEngine {
    private val activeConnection = AtomicReference<HttpURLConnection?>(null)

    @Volatile
    private var cancelled = false

    fun cancel() {
        cancelled = true
        activeConnection.getAndSet(null)?.let { connection ->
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
        val deadline = started + TRANSFER_DURATION_NANOS
        var totalBytes = 0L
        var rounds = 0
        var lastReport = 0L
        val buffer = ByteArray(BUFFER_SIZE)

        while (currentCoroutineContext().isActive && !cancelled && rounds < MAX_ROUNDS && totalBytes < MAX_TRANSFER_BYTES) {
            if (System.nanoTime() >= deadline) break
            val connection = open(
                "$BASE_URL/__down?bytes=$DOWNLOAD_CHUNK_BYTES&t=${System.nanoTime()}",
                "GET",
            )
            try {
                val code = connection.responseCode
                if (code !in 200..299) throw IOException("Download test failed (HTTP $code).")
                val input = connection.inputStream
                while (true) {
                    ensureRunning()
                    if (System.nanoTime() >= deadline || totalBytes >= MAX_TRANSFER_BYTES) break
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (read > 0) {
                        totalBytes += read
                        val now = System.nanoTime()
                        if (now - lastReport >= REPORT_INTERVAL_NANOS) {
                            val elapsed = (now - started).coerceAtLeast(1L) / 1_000_000_000.0
                            onProgress(totalBytes * 8.0 / elapsed)
                            lastReport = now
                        }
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
            rounds += 1
        }
        ensureRunning()
        if (totalBytes <= 0L) throw IOException("Download test returned no data.")
        val elapsed = (System.nanoTime() - started).coerceAtLeast(1L) / 1_000_000_000.0
        val bps = totalBytes * 8.0 / elapsed
        onProgress(bps)
        return bps
    }

    private suspend fun measureUpload(onProgress: (Double) -> Unit): Double {
        val started = System.nanoTime()
        val deadline = started + TRANSFER_DURATION_NANOS
        var totalBytes = 0L
        var rounds = 0
        var lastReport = 0L
        val buffer = ByteArray(UPLOAD_BUFFER_SIZE)

        while (currentCoroutineContext().isActive && !cancelled && rounds < MAX_ROUNDS && totalBytes < MAX_TRANSFER_BYTES) {
            if (System.nanoTime() >= deadline) break
            val connection = open("$BASE_URL/__up?t=${System.nanoTime()}", "POST")
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/octet-stream")
            connection.setFixedLengthStreamingMode(UPLOAD_CHUNK_BYTES)
            var timedOut = false
            try {
                val output = connection.outputStream
                var sent = 0
                while (sent < UPLOAD_CHUNK_BYTES) {
                    ensureRunning()
                    if (System.nanoTime() >= deadline || totalBytes >= MAX_TRANSFER_BYTES) {
                        timedOut = true
                        break
                    }
                    val chunk = minOf(buffer.size, UPLOAD_CHUNK_BYTES - sent)
                    output.write(buffer, 0, chunk)
                    output.flush()
                    sent += chunk
                    totalBytes += chunk
                    val now = System.nanoTime()
                    if (now - lastReport >= REPORT_INTERVAL_NANOS) {
                        val elapsed = (now - started).coerceAtLeast(1L) / 1_000_000_000.0
                        onProgress(totalBytes * 8.0 / elapsed)
                        lastReport = now
                    }
                }
                if (!timedOut) {
                    output.close()
                    val code = connection.responseCode
                    if (code !in 200..299) throw IOException("Upload test failed (HTTP $code).")
                    connection.inputStream.use { input ->
                        while (true) {
                            ensureRunning()
                            if (input.read(buffer) < 0) break
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: IOException) {
                ensureRunning()
                if (!timedOut) throw error
            } finally {
                release(connection)
            }
            rounds += 1
        }
        ensureRunning()
        if (totalBytes <= 0L) throw IOException("Upload test sent no data.")
        val elapsed = (System.nanoTime() - started).coerceAtLeast(1L) / 1_000_000_000.0
        val bps = totalBytes * 8.0 / elapsed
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
        activeConnection.set(connection)
        if (cancelled) {
            release(connection)
            throw CancellationException("Speed test cancelled.")
        }
        return connection
    }

    private fun release(connection: HttpURLConnection) {
        activeConnection.compareAndSet(connection, null)
        runCatching { connection.disconnect() }
    }

    private suspend fun ensureRunning() {
        currentCoroutineContext().ensureActive()
        if (cancelled) throw CancellationException("Speed test cancelled.")
    }

    private companion object {
        const val BASE_URL = "https://speed.cloudflare.com"
        const val CONNECT_TIMEOUT_MS = 10_000
        const val READ_TIMEOUT_MS = 10_000
        const val PING_SAMPLES = 6
        const val BUFFER_SIZE = 64 * 1024
        const val UPLOAD_BUFFER_SIZE = 64 * 1024
        const val DOWNLOAD_CHUNK_BYTES = 25_000_000
        const val UPLOAD_CHUNK_BYTES = 8 * 1024 * 1024
        const val TRANSFER_DURATION_NANOS = 8_000_000_000L
        const val MAX_TRANSFER_BYTES = 750_000_000L
        const val MAX_ROUNDS = 120
        const val REPORT_INTERVAL_NANOS = 150_000_000L
    }
}
