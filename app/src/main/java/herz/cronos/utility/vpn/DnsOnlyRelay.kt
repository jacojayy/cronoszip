package herz.cronos.utility.vpn

import android.net.VpnService
import android.os.ParcelFileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Minimal DNS-only relay. The VPN route only captures 1.1.1.1/1.0.0.1 DNS traffic;
 * every DNS query is forwarded over a protected UDP socket and all other traffic is untouched.
 */
class DnsOnlyRelay(
    private val vpn: VpnService,
    private val tun: ParcelFileDescriptor,
) {
    private val active = AtomicBoolean(false)
    private val workers = Executors.newFixedThreadPool(4) { runnable ->
        Thread(runnable, "cronos-dns-relay").apply { isDaemon = true }
    }
    private val input = FileInputStream(tun.fileDescriptor)
    private val output = FileOutputStream(tun.fileDescriptor)
    private val writeLock = Any()
    private var readerThread: Thread? = null

    fun start() {
        if (!active.compareAndSet(false, true)) return
        readerThread = Thread({ readLoop() }, "cronos-dns-tun").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        active.set(false)
        runCatching { input.close() }
        runCatching { output.close() }
        runCatching { tun.close() }
        workers.shutdownNow()
        readerThread = null
    }

    private fun readLoop() {
        val buffer = ByteArray(32767)
        while (active.get()) {
            val read = try {
                input.read(buffer)
            } catch (_: Throwable) {
                -1
            }
            if (read <= 0) break
            if (read < 28) continue
            val packet = buffer.copyOf(read)
            val version = (packet[0].toInt() ushr 4) and 0xF
            if (version != 4) continue
            val ihl = (packet[0].toInt() and 0xF) * 4
            if (ihl < 20 || read < ihl + 8) continue
            if ((packet[9].toInt() and 0xFF) != 17) continue
            val destination = ipv4(packet, 16)
            if (destination != "1.1.1.1" && destination != "1.0.0.1") continue
            val sourcePort = u16(packet, ihl)
            val destinationPort = u16(packet, ihl + 2)
            if (destinationPort != 53) continue
            val totalLength = u16(packet, 2).coerceAtMost(read)
            val udpLength = u16(packet, ihl + 4)
            val payloadLength = (udpLength - 8).coerceAtLeast(0)
            val payloadStart = ihl + 8
            if (payloadLength <= 0 || payloadStart + payloadLength > totalLength) continue
            val query = packet.copyOfRange(payloadStart, payloadStart + payloadLength)
            val clientIp = packet.copyOfRange(12, 16)
            workers.execute {
                relay(clientIp, sourcePort, destination, query)
            }
        }
    }

    private fun relay(clientIp: ByteArray, clientPort: Int, upstreamIp: String, query: ByteArray) {
        var socket: DatagramSocket? = null
        try {
            socket = DatagramSocket()
            if (!vpn.protect(socket)) return
            socket.soTimeout = 4_000
            val upstream = InetAddress.getByName(upstreamIp)
            socket.send(DatagramPacket(query, query.size, upstream, 53))
            val responseBuffer = ByteArray(4096)
            val response = DatagramPacket(responseBuffer, responseBuffer.size)
            socket.receive(response)
            val dns = response.data.copyOfRange(response.offset, response.offset + response.length)
            val reply = buildReply(clientIp, clientPort, upstreamIp, dns)
            synchronized(writeLock) {
                if (active.get()) runCatching { output.write(reply) }
            }
        } catch (_: Throwable) {
            // Drop failed DNS queries; the resolver will retry.
        } finally {
            runCatching { socket?.close() }
        }
    }

    companion object {
        internal fun buildReply(clientIp: ByteArray, clientPort: Int, serverIp: String, dns: ByteArray): ByteArray {
            val total = 20 + 8 + dns.size
            val packet = ByteArray(total)
            packet[0] = 0x45
            putU16(packet, 2, total)
            putU16(packet, 4, 0)
            putU16(packet, 6, 0x4000)
            packet[8] = 64
            packet[9] = 17
            val octets = serverIp.split(".").mapNotNull { it.toIntOrNull() }
            if (octets.size == 4) {
                for (i in 0..3) packet[12 + i] = octets[i].toByte()
            }
            System.arraycopy(clientIp, 0, packet, 16, 4)
            putU16(packet, 10, ipv4Checksum(packet, 0, 20))
            putU16(packet, 20, 53)
            putU16(packet, 22, clientPort)
            putU16(packet, 24, 8 + dns.size)
            putU16(packet, 26, 0)
            System.arraycopy(dns, 0, packet, 28, dns.size)
            return packet
        }

        private fun ipv4(packet: ByteArray, offset: Int): String =
            "${packet[offset].toInt() and 0xFF}.${packet[offset + 1].toInt() and 0xFF}." +
                "${packet[offset + 2].toInt() and 0xFF}.${packet[offset + 3].toInt() and 0xFF}"

        private fun u16(packet: ByteArray, offset: Int): Int =
            ((packet[offset].toInt() and 0xFF) shl 8) or (packet[offset + 1].toInt() and 0xFF)

        private fun putU16(packet: ByteArray, offset: Int, value: Int) {
            packet[offset] = ((value ushr 8) and 0xFF).toByte()
            packet[offset + 1] = (value and 0xFF).toByte()
        }

        private fun ipv4Checksum(packet: ByteArray, offset: Int, length: Int): Int {
            var sum = 0L
            var index = offset
            while (index + 1 < offset + length) {
                sum += ((packet[index].toInt() and 0xFF) shl 8) or (packet[index + 1].toInt() and 0xFF)
                index += 2
            }
            if (index < offset + length) sum += (packet[index].toInt() and 0xFF) shl 8
            while ((sum shr 16) != 0L) sum = (sum and 0xFFFF) + (sum shr 16)
            return (sum.inv() and 0xFFFF).toInt()
        }
    }
}
