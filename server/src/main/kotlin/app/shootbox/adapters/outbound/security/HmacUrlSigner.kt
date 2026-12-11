// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.security

import app.shootbox.application.UrlSigner
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** HMAC-SHA256 over the payload. The key stays on the server. */
class HmacUrlSigner(
    private val key: ByteArray,
) : UrlSigner {
    init {
        require(key.size >= MIN_KEY) { "signing key must be at least $MIN_KEY bytes" }
    }

    private val encoder = Base64.getUrlEncoder().withoutPadding()

    override fun sign(payload: String): String = encoder.encodeToString(mac(payload))

    override fun verify(
        payload: String,
        signature: String,
    ): Boolean {
        val given = decode(signature) ?: return false
        return MessageDigest.isEqual(mac(payload), given)
    }

    private fun decode(s: String): ByteArray? = runCatching { Base64.getUrlDecoder().decode(s) }.getOrNull()

    private fun mac(payload: String): ByteArray =
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(payload.toByteArray())

    companion object {
        const val MIN_KEY = 32
    }
}
