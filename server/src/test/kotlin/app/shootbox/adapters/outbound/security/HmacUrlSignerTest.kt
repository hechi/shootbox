// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.security

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class HmacUrlSignerTest {
    private val signer = HmacUrlSigner("0123456789abcdef0123456789abcdef".toByteArray())

    @Test
    fun `a signature verifies for its own payload only`() {
        val sig = signer.sign("asset|thumb|1|1700000000")
        signer.verify("asset|thumb|1|1700000000", sig) shouldBe true
        signer.verify("asset|thumb|1|1700000001", sig) shouldBe false
        signer.verify("asset|preview|1|1700000000", sig) shouldBe false
    }

    @Test
    fun `another key does not verify`() {
        val other = HmacUrlSigner("another-key-another-key-another-k!".toByteArray())
        other.verify("p", signer.sign("p")) shouldBe false
    }

    @Test
    fun `garbage signatures are false, not errors`() {
        listOf("", "!!!", "AAAA", "a".repeat(500), "%00").forEach { signer.verify("p", it) shouldBe false }
    }

    @Test
    fun `a short key is refused`() {
        shouldThrow<IllegalArgumentException> { HmacUrlSigner("short".toByteArray()) }
    }

    @Test
    fun `signatures are url safe`() {
        Regex("^[A-Za-z0-9_-]+$").matches(signer.sign("x|y|z")) shouldBe true
    }
}
