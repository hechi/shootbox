// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.security

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test

class Argon2idHasherTest {
    private val hasher = Argon2idHasher()

    @Test
    fun `hash is a PHC string with argon2id and the OWASP parameters`() {
        hasher.hash("correct horse battery staple") shouldStartWith "\$argon2id\$v=19\$m=19456,t=2,p=1\$"
    }

    @Test
    fun `the right password verifies and a wrong one does not`() {
        val h = hasher.hash("s3cret-passphrase")
        hasher.verify("s3cret-passphrase", h) shouldBe true
        hasher.verify("s3cret-passphrasE", h) shouldBe false
        hasher.verify("", h) shouldBe false
    }

    @Test
    fun `every hash has its own salt`() {
        (hasher.hash("same") == hasher.hash("same")) shouldBe false
    }

    @Test
    fun `garbage hashes never verify and never throw`() {
        listOf(
            "",
            "plain",
            "\$argon2id\$",
            "\$argon2id\$v=19\$m=x,t=2,p=1\$AAAA\$AAAA",
            "\$bcrypt\$v=19\$m=1,t=1,p=1\$AAAA\$AAAA",
        ).forEach { hasher.verify("x", it) shouldBe false }
    }

    @Test
    fun `hashes made with other parameters still verify`() {
        val old = Argon2idHasher(memoryKiB = 8, iterations = 1).hash("pw")
        hasher.verify("pw", old) shouldBe true
    }
}
