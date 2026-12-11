// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.security

import app.shootbox.application.IdGenerator
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID

class SecureIds(
    private val random: SecureRandom = SecureRandom(),
) : IdGenerator {
    override fun newId(): String = UUID.randomUUID().toString()

    override fun newToken(): String {
        val bytes = ByteArray(TOKEN_BYTES).also(random::nextBytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private companion object {
        const val TOKEN_BYTES = 32
    }
}
