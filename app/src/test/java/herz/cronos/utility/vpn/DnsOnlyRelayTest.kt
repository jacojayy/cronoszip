package herz.cronos.utility.vpn

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsOnlyRelayTest {
    @Test
    fun buildsValidIpv4UdpDnsReply() {
        val clientIp = byteArrayOf(10, 111, 222.toByte(), 1)
        val dnsPayload = byteArrayOf(1, 2, 3, 4, 5)
        val reply = DnsOnlyRelay.buildReply(clientIp, 54321, "1.1.1.1", dnsPayload)

        assertEquals(20 + 8 + dnsPayload.size, reply.size)
        assertEquals(0x45, reply[0].toInt() and 0xFF)
        assertEquals(reply.size, u16(reply, 2))
        assertEquals(17, reply[9].toInt() and 0xFF)

        assertEquals(1, reply[12].toInt() and 0xFF)
        assertEquals(1, reply[13].toInt() and 0xFF)
        assertEquals(1, reply[14].toInt() and 0xFF)
        assertEquals(1, reply[15].toInt() and 0xFF)
        assertEquals(10, reply[16].toInt() and 0xFF)
        assertEquals(111, reply[17].toInt() and 0xFF)
        assertEquals(222, reply[18].toInt() and 0xFF)
        assertEquals(1, reply[19].toInt() and 0xFF)

        assertEquals(53, u16(reply, 20))
        assertEquals(54321, u16(reply, 22))
        assertEquals(8 + dnsPayload.size, u16(reply, 24))
        assertArrayEquals(dnsPayload, reply.copyOfRange(28, reply.size))
        assertTrue(headerChecksumIsValid(reply))
    }

    private fun u16(packet: ByteArray, offset: Int): Int =
        ((packet[offset].toInt() and 0xFF) shl 8) or (packet[offset + 1].toInt() and 0xFF)

    private fun headerChecksumIsValid(packet: ByteArray): Boolean {
        var sum = 0
        var index = 0
        while (index < 20) {
            sum += u16(packet, index)
            index += 2
        }
        while ((sum shr 16) != 0) sum = (sum and 0xFFFF) + (sum shr 16)
        return sum == 0xFFFF
    }
}
