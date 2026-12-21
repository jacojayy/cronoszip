package herz.cronos.utility.vpn

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject

/** Stores the WARP WireGuard private key encrypted with an Android Keystore AES-GCM key. */
object WarpCredentialStore {
    private const val PREFS = "cronos.warp"
    private const val KEY_PROFILE = "profile"
    private const val KEYSTORE = "AndroidKeyStore"
    private const val ALIAS = "cronos_warp_profile"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val TAG_BITS = 128
    private const val IV_BYTES = 12

    fun load(context: Context): WarpProfile? {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val stored = prefs.getString(KEY_PROFILE, null) ?: return null
        return runCatching {
            val combined = Base64.decode(stored, Base64.NO_WRAP)
            if (combined.size <= IV_BYTES) return@runCatching null
            val iv = combined.copyOfRange(0, IV_BYTES)
            val ciphertext = combined.copyOfRange(IV_BYTES, combined.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(TAG_BITS, iv))
            val json = JSONObject(String(cipher.doFinal(ciphertext), Charsets.UTF_8))
            WarpProfile(
                deviceId = json.optString("deviceId"),
                token = nullableString(json, "token"),
                privateKey = json.getString("privateKey"),
                publicKey = json.getString("publicKey"),
                peerPublicKey = json.getString("peerPublicKey"),
                presharedKey = nullableString(json, "presharedKey"),
                endpoint = json.getString("endpoint"),
                addressV4 = json.getString("addressV4"),
                addressV6 = nullableString(json, "addressV6"),
                clientId = nullableString(json, "clientId"),
            )
        }.getOrNull()
    }

    fun save(context: Context, profile: WarpProfile) {
        val json = JSONObject().apply {
            put("deviceId", profile.deviceId)
            put("token", profile.token ?: JSONObject.NULL)
            put("privateKey", profile.privateKey)
            put("publicKey", profile.publicKey)
            put("peerPublicKey", profile.peerPublicKey)
            put("presharedKey", profile.presharedKey ?: JSONObject.NULL)
            put("endpoint", profile.endpoint)
            put("addressV4", profile.addressV4)
            put("addressV6", profile.addressV6 ?: JSONObject.NULL)
            put("clientId", profile.clientId ?: JSONObject.NULL)
        }.toString()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val ciphertext = cipher.doFinal(json.toByteArray(Charsets.UTF_8))
        val combined = cipher.iv + ciphertext
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PROFILE, Base64.encodeToString(combined, Base64.NO_WRAP))
            .apply()
    }

    fun clear(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_PROFILE)
            .apply()
        runCatching {
            val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
            if (keyStore.containsAlias(ALIAS)) keyStore.deleteEntry(ALIAS)
        }
    }

    fun hasProfile(context: Context): Boolean = load(context) != null

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private fun nullableString(obj: JSONObject, key: String): String? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val value = obj.optString(key)
        return value.takeIf { it.isNotBlank() && it != "null" }
    }
}
