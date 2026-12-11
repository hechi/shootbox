// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.ApiScope
import app.shootbox.domain.Role
import app.shootbox.domain.ShootId
import app.shootbox.domain.ValidationException
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test
import java.time.Duration

class ApiKeyServiceTest {
    private val keys = FakeApiKeys()
    private val users = FakeUsers()
    private val shoots = FakeShoots()
    private val audit = RecordingAudit()
    private val clock = MutableClock()
    private val service = ApiKeyService(keys, users, shoots, audit, CountingIds(), clock)
    private val owner = Principal(testUser(Role.OWNER))

    init {
        users.create(owner.user, "h")
    }

    private fun new(
        name: String? = "cli",
        scopes: Set<ApiScope> = setOf(ApiScope.READ),
        shootIds: Set<ShootId> = emptySet(),
    ) = service.create(owner, NewApiKey(name, scopes, shootIds))

    @Test
    fun `the secret has the sbk prefix and only its hash is stored`() {
        val c = new()
        c.secret shouldStartWith "sbk_"
        c.key.prefix shouldBe c.secret.take(12)
        keys.rows.values
            .single()
            .second shouldBe TokenHash.of(c.secret)
        keys.rows.values.none { it.second == c.secret } shouldBe true
        audit.entries.single().action shouldBe "apikey.created"
    }

    @Test
    fun `authenticate resolves the secret to the owner with scopes`() {
        val c = new(scopes = setOf(ApiScope.READ, ApiScope.LABELS))
        val p = service.authenticate(c.secret)!!
        p.user.id shouldBe owner.user.id
        p.scopes shouldBe setOf(ApiScope.READ, ApiScope.LABELS)
        p.isApiKey shouldBe true
    }

    @Test
    fun `unknown, malformed and revoked secrets do not authenticate`() {
        val c = new()
        service.authenticate("sbk_nope") shouldBe null
        service.authenticate("not-a-key") shouldBe null
        service.authenticate("") shouldBe null
        service.revoke(owner, c.key.id)
        service.authenticate(c.secret) shouldBe null
    }

    @Test
    fun `a disabled owner's keys stop working`() {
        val c = new()
        users.users[owner.user.id] =
            users.users.getValue(owner.user.id).let { it.copy(user = it.user.copy(disabled = true)) }
        service.authenticate(c.secret) shouldBe null
    }

    @Test
    fun `last use is recorded at most once a minute`() {
        val c = new()
        service.authenticate(c.secret)
        val first =
            keys.rows
                .getValue(c.key.id)
                .first.lastUsedAt
        first shouldBe clock.now
        clock.advance(Duration.ofSeconds(30))
        service.authenticate(c.secret)
        keys.rows
            .getValue(c.key.id)
            .first.lastUsedAt shouldBe first
        clock.advance(Duration.ofSeconds(31))
        service.authenticate(c.secret)
        keys.rows
            .getValue(c.key.id)
            .first.lastUsedAt shouldBe clock.now
    }

    @Test
    fun `validation of name, scopes and shoots`() {
        fun codes(block: () -> Unit) = shouldThrow<ValidationException> { block() }.errors.map { it.code }.toSet()
        codes { new(name = " ") } shouldBe setOf("apikey.name.required")
        codes { new(name = "x".repeat(101)) } shouldBe setOf("apikey.name.too_long")
        codes { new(scopes = emptySet()) } shouldBe setOf("apikey.scopes.required")
        codes { new(shootIds = setOf(ShootId("missing"))) } shouldBe setOf("apikey.shoot.unknown")
    }

    @Test
    fun `a key cannot manage keys`() {
        val viaKey = Principal(owner.user, setOf(ApiScope.WRITE))
        shouldThrow<AppException> {
            service.create(
                viaKey,
                NewApiKey("x", setOf(ApiScope.READ), emptySet()),
            )
        }.code shouldBe
            "auth.session_required"
        shouldThrow<AppException> { service.list(viaKey) }.kind shouldBe FailureKind.FORBIDDEN
        shouldThrow<AppException> { service.revoke(viaKey, "x") }.kind shouldBe FailureKind.FORBIDDEN
    }

    @Test
    fun `revoking someone else's key or an unknown key is not found`() {
        val c = new()
        val other = Principal(testUser(Role.OWNER, id = "other"))
        shouldThrow<AppException> { service.revoke(other, c.key.id) }.kind shouldBe FailureKind.NOT_FOUND
        shouldThrow<AppException> { service.revoke(owner, "nope") }.kind shouldBe FailureKind.NOT_FOUND
        service.authenticate(c.secret) shouldBe service.authenticate(c.secret)
    }

    @Test
    fun `principal shoot restriction`() {
        val a = ShootId("a")
        Principal(owner.user, setOf(ApiScope.READ), setOf(a)).allowsShoot(a) shouldBe true
        Principal(owner.user, setOf(ApiScope.READ), setOf(a)).allowsShoot(ShootId("b")) shouldBe false
        Principal(owner.user, setOf(ApiScope.READ), emptySet()).allowsShoot(ShootId("b")) shouldBe true
        Principal(owner.user).allowsShoot(ShootId("b")) shouldBe true
    }
}
