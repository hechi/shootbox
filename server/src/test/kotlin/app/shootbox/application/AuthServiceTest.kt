// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.Role
import app.shootbox.domain.ValidationException
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.maps.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Test
import java.time.Duration

class AuthServiceTest {
    private val users = FakeUsers()
    private val sessions = FakeSessions()
    private val audit = RecordingAudit()
    private val clock = MutableClock()
    private val hasher = PlainHasher()
    private val ids = CountingIds()
    private val limiter = SimpleLimiter(max = 3)
    private val auth = AuthService(users, sessions, hasher, limiter, ids, audit, clock, Duration.ofDays(1))

    init {
        users.create(testUser(), hasher.hash("correct-password"))
    }

    private fun fail(block: () -> Unit) = shouldThrow<AppException> { block() }

    @Test
    fun `login with the right password creates a session and an audit entry`() {
        val r = auth.login("USER-1@rebels.example", "correct-password", "10.0.0.1")
        r.user.displayName shouldBe "Han Solo"
        r.expiresAt shouldBe clock.now.plus(Duration.ofDays(1))
        sessions.rows shouldHaveSize 1
        audit.entries.single().action shouldBe "auth.login"
    }

    @Test
    fun `the raw token is never stored, only its hash`() {
        val r = auth.login("user-1@rebels.example", "correct-password", "ip")
        sessions.rows.keys.contains(r.token) shouldBe false
        sessions.rows.keys.contains(TokenHash.of(r.token)) shouldBe true
    }

    @Test
    fun `wrong password and unknown email give the same error`() {
        val a = fail { auth.login("user-1@rebels.example", "nope", "ip") }
        val b = fail { auth.login("ghost@rebels.example", "nope", "ip2") }
        a.kind shouldBe FailureKind.UNAUTHORIZED
        a.code shouldBe "auth.invalid_credentials"
        b.code shouldBe a.code
    }

    @Test
    fun `a disabled user cannot sign in`() {
        users.users.values
            .first()
            .let { users.users[it.user.id] = it.copy(user = it.user.copy(disabled = true)) }
        fail { auth.login("user-1@rebels.example", "correct-password", "ip") }.kind shouldBe FailureKind.UNAUTHORIZED
    }

    @Test
    fun `a user without a password cannot sign in`() {
        users.create(testUser(id = "guest", name = "Guest"), null)
        fail { auth.login("guest@rebels.example", "", "ip") }.kind shouldBe FailureKind.UNAUTHORIZED
    }

    @Test
    fun `too many attempts for one email are refused even with the right password`() {
        repeat(3) { runCatching { auth.login("user-1@rebels.example", "bad", "ip-$it") } }
        fail { auth.login("user-1@rebels.example", "correct-password", "ip-9") }.kind shouldBe
            FailureKind.TOO_MANY_REQUESTS
    }

    @Test
    fun `too many attempts from one address are refused`() {
        repeat(3) { runCatching { auth.login("user-$it@rebels.example", "bad", "same-ip") } }
        fail { auth.login("user-1@rebels.example", "correct-password", "same-ip") }.kind shouldBe
            FailureKind.TOO_MANY_REQUESTS
    }

    @Test
    fun `a successful login resets the email counter`() {
        repeat(2) { runCatching { auth.login("user-1@rebels.example", "bad", "ip-$it") } }
        auth.login("user-1@rebels.example", "correct-password", "ip-x")
        auth.login("user-1@rebels.example", "correct-password", "ip-y") shouldNotBe null
    }

    @Test
    fun `authenticate resolves a valid token and rejects unknown ones`() {
        val r = auth.login("user-1@rebels.example", "correct-password", "ip")
        auth.authenticate(r.token)?.user?.id shouldBe r.user.id
        auth.authenticate("unknown") shouldBe null
    }

    @Test
    fun `expired sessions are rejected and removed`() {
        val r = auth.login("user-1@rebels.example", "correct-password", "ip")
        clock.advance(Duration.ofDays(1))
        auth.authenticate(r.token) shouldBe null
        sessions.rows shouldHaveSize 0
    }

    @Test
    fun `logout ends the session`() {
        val r = auth.login("user-1@rebels.example", "correct-password", "ip")
        auth.logout(r.token)
        auth.authenticate(r.token) shouldBe null
    }

    @Test
    fun `bootstrap creates an owner once`() {
        val empty = FakeUsers()
        val boot = BootstrapOwner(empty, hasher, ids, clock)
        boot.run("Han@Rebels.example", "a-long-enough-password", "Han Solo", "Rebel Photo") shouldBe true
        empty.users.values.single().user.apply {
            role shouldBe Role.OWNER
            email shouldBe "han@rebels.example"
        }
        boot.run("other@rebels.example", "a-long-enough-password", "X", "Y") shouldBe false
    }

    @Test
    fun `bootstrap rejects a short password and a bad email`() {
        val boot = BootstrapOwner(FakeUsers(), hasher, ids, clock)
        shouldThrow<ValidationException> { boot.run("x", "short", "A", "B") }
            .errors
            .map { it.code }
            .toSet() shouldBe setOf("user.email.invalid", "user.password.too_short")
    }
}
