package herz.cronos.utility.vpn

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class WarpKeyPair(
    val privateKey: String,
    val publicKey: String,
)

data class WarpProfile(
    val deviceId: String,
    val token: String?,
    val privateKey: String,
    val publicKey: String,
    val peerPublicKey: String,
    val presharedKey: String?,
    val endpoint: String,
    val addressV4: String,
    val addressV6: String?,
    val clientId: String?,
)

/** Registers an anonymous Cloudflare WARP device and returns its WireGuard configuration. */
object WarpClient {
    private const val REGISTER_URL = "https://api.cloudflareclient.com/v0a2158/reg"

    suspend fun register(keys: WarpKeyPair): WarpProfile = withContext(Dispatchers.IO) {
        val body = JSONObject().apply {
            put("key", keys.publicKey)
            put("install_id", "")
            put("fcm_token", "")
            put("tos", "2021-09-14T13:50:00.000+02:00")
            put("model", "Android")
            put("serial_number", "")
            put("locale", "en_US")
        }.toString()

        val connection = (URL(REGISTER_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 20_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json; charset=utf-8")
            setRequestProperty("CF-Client-Version", "a-6.11-2223")
            setRequestProperty("User-Agent", "okhttp/3.12.1")
        }
        try {
            connection.outputStream.use { stream ->
                stream.write(body.toByteArray(Charsets.UTF_8))
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val responseText = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw IOException("WARP registration failed (HTTP $code): ${responseText.take(160)}")
            }

            val root = JSONObject(responseText)
            val config = root.getJSONObject("config")
            val peers = config.getJSONArray("peers")
            if (peers.length() == 0) throw IOException("WARP returned no WireGuard peer.")
            val peer = peers.getJSONObject(0)
            val iface = config.getJSONObject("interface")
            val addresses = iface.getJSONObject("addresses")

            WarpProfile(
                deviceId = root.optString("id"),
                token = nullableString(root, "token"),
                privateKey = keys.privateKey,
                publicKey = keys.publicKey,
                peerPublicKey = peer.getString("public_key"),
                presharedKey = nullableString(peer, "preshared_key"),
                endpoint = pickEndpoint(peer.optJSONObject("endpoint")),
                addressV4 = addresses.getString("v4"),
                addressV6 = nullableString(addresses, "v6"),
                clientId = nullableString(config, "client_id"),
            )
        } finally {
            connection.disconnect()
        }
    }

    internal fun pickEndpoint(endpoint: JSONObject?): String {
        if (endpoint == null) return "engage.cloudflareclient.com:2408"
        val host = nullableString(endpoint, "host")
        if (host != null && !host.endsWith(":0")) return host
        val v4 = nullableString(endpoint, "v4")
        if (v4 != null) {
            val separator = v4.lastIndexOf(':')
            if (separator > 0) {
                val hostPart = v4.substring(0, separator)
                val port = v4.substring(separator + 1).toIntOrNull()
                if (port != null && port > 0) return v4
                if (hostPart.isNotBlank()) return "$hostPart:2408"
            } else if (v4.isNotBlank()) {
                return "$v4:2408"
            }
        }
        val v6 = nullableString(endpoint, "v6")
        if (v6 != null && v6.startsWith("[") && v6.contains("]:")) {
            return "${v6.substringBeforeLast(':')}:2408"
        }
        return "engage.cloudflareclient.com:2408"
    }

    private fun nullableString(obj: JSONObject, key: String): String? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val value = obj.optString(key)
        return value.takeIf { it.isNotBlank() && it != "null" }
    }
}
