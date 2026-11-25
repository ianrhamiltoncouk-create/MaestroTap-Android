package com.maestrotap.app.camera

import android.content.Context
import android.net.Uri
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object StagecastSecurity {
    private const val VERSION = "SC1"
    private const val MAX_CLOCK_SKEW_MS = 30_000L
    private val seenNonces = ConcurrentHashMap<String, Long>()
    private val secureRandom = SecureRandom()

    fun getOrCreateReceiverToken(context: Context): String {
        val prefs = context.getSharedPreferences("projector_prefs", Context.MODE_PRIVATE)
        prefs.getString("stagecast_session_token", null)?.takeIf { it.isNotBlank() }?.let { return it }
        val bytes = ByteArray(32).also { secureRandom.nextBytes(it) }
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING).also {
            prefs.edit().putString("stagecast_session_token", it).apply()
        }
    }

    fun pairingUri(host: String, port: Int, token: String): String = Uri.Builder()
        .scheme("maestrotap-stagecast")
        .authority("pair")
        .appendQueryParameter("host", host)
        .appendQueryParameter("port", port.toString())
        .appendQueryParameter("token", token)
        .build().toString()

    data class Pairing(val host: String, val port: Int, val token: String)

    fun parsePairing(value: String): Pairing? = try {
        val uri = Uri.parse(value)
        val host = uri.getQueryParameter("host") ?: return null
        val port = uri.getQueryParameter("port")?.toIntOrNull() ?: return null
        val token = uri.getQueryParameter("token") ?: return null
        if (uri.scheme != "maestrotap-stagecast" || uri.authority != "pair" ||
            !isIpv4(host) || port !in 1..65535 || decodeToken(token) == null) null
        else Pairing(host, port, token)
    } catch (_: Exception) { null }

    fun sign(token: String, payload: String): String {
        val timestamp = System.currentTimeMillis()
        val nonce = UUID.randomUUID().toString()
        val body = "$timestamp|$nonce|$payload"
        return "$VERSION|$body|${hmac(token, body)}"
    }

    fun verify(token: String, envelope: String): String? {
        val parts = envelope.split('|', limit = 5)
        if (parts.size != 5 || parts[0] != VERSION) return null
        val timestamp = parts[1].toLongOrNull() ?: return null
        val nonce = parts[2]
        val payload = parts[3]
        val suppliedMac = parts[4]
        val now = System.currentTimeMillis()
        // Dedicated show routers are commonly offline, leaving phone and laptop
        // clocks out of sync. The HMAC and one-time nonce still authenticate the
        // message, so clock skew must not prevent a valid paired connection.
        val expected = hmac(token, "$timestamp|$nonce|$payload")
        if (!MessageDigest.isEqual(expected.toByteArray(), suppliedMac.toByteArray())) return null
        seenNonces.entries.removeIf { now - it.value > MAX_CLOCK_SKEW_MS }
        if (seenNonces.putIfAbsent(nonce, now) != null) return null
        return payload
    }

    fun discoveryPayload(host: String): String = "DISCOVER:$host"
    fun streamPayload(): String = "STREAM"

    private fun hmac(token: String, value: String): String {
        val key = decodeToken(token) ?: return ""
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return Base64.encodeToString(mac.doFinal(value.toByteArray(Charsets.UTF_8)), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private fun decodeToken(token: String): ByteArray? = try {
        Base64.decode(token, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING).takeIf { it.size == 32 }
    } catch (_: Exception) { null }

    private fun isIpv4(host: String): Boolean {
        val pieces = host.split('.')
        return pieces.size == 4 && pieces.all { part ->
            part.toIntOrNull()?.let { it in 0..255 } == true
        }
    }
}
