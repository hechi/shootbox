// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.security

import app.shootbox.application.PasswordHasher
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Argon2id with the OWASP minimum (19 MiB, 2 passes, 1 lane). Stored as the standard PHC string
 * `$argon2id$v=19$m=19456,t=2,p=1$salt$hash`, so parameters can be raised later and old hashes still verify.
 */
class Argon2idHasher(
    private val memoryKiB: Int = DEFAULT_MEMORY_KIB,
    private val iterations: Int = DEFAULT_ITERATIONS,
    private val parallelism: Int = 1,
    private val random: SecureRandom = SecureRandom(),
) : PasswordHasher {
    private val encoder = Base64.getEncoder().withoutPadding()
    private val decoder = Base64.getDecoder()

    override fun hash(password: String): String {
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val out = derive(password, salt, memoryKiB, iterations, parallelism)
        return "\$argon2id\$v=19\$m=$memoryKiB,t=$iterations,p=$parallelism\$${encoder.encodeToString(
            salt,
        )}\$${encoder.encodeToString(out)}"
    }

    override fun verify(
        password: String,
        hash: String,
    ): Boolean {
        val parts = hash.split('$')
        // "", "argon2id", "v=19", "m=..,t=..,p=..", salt, hash
        if (parts.size != PHC_PARTS || parts[1] != "argon2id") return false
        val params = parts[3].split(',').associate { it.substringBefore('=') to it.substringAfter('=').toIntOrNull() }
        val m = params["m"] ?: return false
        val t = params["t"] ?: return false
        val p = params["p"] ?: return false
        val expected = runCatching { decoder.decode(parts[5]) }.getOrNull() ?: return false
        val salt = runCatching { decoder.decode(parts[4]) }.getOrNull() ?: return false
        val actual = derive(password, salt, m, t, p, expected.size)
        return MessageDigest.isEqual(expected, actual)
    }

    private fun derive(
        password: String,
        salt: ByteArray,
        memory: Int,
        iterations: Int,
        lanes: Int,
        length: Int = HASH_BYTES,
    ): ByteArray {
        val params =
            Argon2Parameters
                .Builder(Argon2Parameters.ARGON2_id)
                .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                .withSalt(salt)
                .withMemoryAsKB(memory)
                .withIterations(iterations)
                .withParallelism(lanes)
                .build()
        val out = ByteArray(length)
        Argon2BytesGenerator().apply { init(params) }.generateBytes(password.toByteArray(Charsets.UTF_8), out)
        return out
    }

    companion object {
        const val DEFAULT_MEMORY_KIB = 19_456
        const val DEFAULT_ITERATIONS = 2
        private const val SALT_BYTES = 16
        private const val HASH_BYTES = 32
        private const val PHC_PARTS = 6
    }
}
