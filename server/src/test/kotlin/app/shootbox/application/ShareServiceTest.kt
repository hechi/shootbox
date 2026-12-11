// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.ReviewTools
import app.shootbox.domain.ReviewToolsPatch
import app.shootbox.domain.Role
import app.shootbox.domain.ShareRole
import app.shootbox.domain.Shoot
import app.shootbox.domain.ShootId
import app.shootbox.domain.ShootMode
import app.shootbox.domain.ShootStatus
import app.shootbox.domain.ValidationException
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Duration

class ShareServiceTest {
    private val clock = MutableClock()
    private val shares = FakeShares()
    private val shoots = FakeShoots()
    private val audit = RecordingAudit()
    private val service = ShareService(shares, shoots, PlainHasher(), CountingIds(), audit, clock)
    private val guests =
        GuestService(
            shares,
            shoots,
            PlainHasher(),
            SimpleLimiter(max = 3, maxByPrefix = mapOf("share:ip:" to 1000)),
            CountingIds(),
            audit,
            clock,
        )
    private val shootId = ShootId("s1")
    private val han = Principal(testUser(Role.OWNER))
    private val tools =
        ReviewTools(stars = true, colorLabels = false, flags = true, likes = true, comments = true, downloads = false)

    init {
        putShoot(ShootStatus.COLLABORATING)
    }

    private fun putShoot(status: ShootStatus) =
        shoots.create(
            Shoot(
                shootId,
                han.user.orgId,
                "Summer",
                null,
                ShootMode.COLLABORATION,
                status,
                null,
                tools,
                createdAt = clock.now,
                updatedAt = clock.now,
            ),
        )

    private fun create(
        role: ShareRole? = ShareRole.CLIENT,
        permissions: ReviewToolsPatch? = null,
        password: String? = null,
        expiresAt: java.time.Instant? = null,
    ) = service.create(han, shootId, ShareCreate(role, permissions, password, null, null, null, expiresAt))

    private fun fails(
        kind: FailureKind,
        code: String,
        block: () -> Unit,
    ) = assertThrows<AppException> { block() }.let {
        it.kind shouldBe kind
        it.code shouldBe code
    }

    @Test
    fun `a link starts from the shoot's tools, is stored with a secret token and is audited`() {
        val link = create()
        link.role shouldBe ShareRole.CLIENT
        link.permissions shouldBe tools
        link.token shouldNotBe ""
        link.passwordHash shouldBe null
        link.useBranding shouldBe true
        link.notifyOnActivity shouldBe true
        link.watermark shouldBe false
        audit.entries.single().action shouldBe "share.created"
        audit.entries.single().data["role"] shouldBe "client"
        shares.links.size shouldBe 1
    }

    @Test
    fun `a link may switch tools on or off and the password is stored hashed`() {
        val link = create(permissions = ReviewToolsPatch(downloads = true, likes = false), password = "secret1")
        link.permissions.downloads shouldBe true
        link.permissions.likes shouldBe false
        link.passwordHash shouldBe "plain:secret1"
        audit.entries.none { it.data.values.any { v -> v.contains("secret1") } } shouldBe true
    }

    @Test
    fun `bad input is refused with field errors`() {
        assertThrows<ValidationException> { create(role = null) }.errors.single().code shouldBe "share.role.required"
        assertThrows<ValidationException> { create(password = "12345") }.errors.single().code shouldBe
            "share.password.length"
        assertThrows<ValidationException> { create(password = "x".repeat(257)) }.errors.single().code shouldBe
            "share.password.length"
        assertThrows<ValidationException> { create(expiresAt = clock.now) }.errors.single().code shouldBe
            "share.expires_at.past"
        shares.links.size shouldBe 0
    }

    @Test
    fun `only staff of the organization manage links`() {
        fails(FailureKind.FORBIDDEN, "auth.forbidden") {
            service.create(
                Principal(testUser(Role.CLIENT)),
                shootId,
                ShareCreate(ShareRole.CLIENT, null, null, null, null, null, null),
            )
        }
        fails(FailureKind.NOT_FOUND, "shoot.not_found") {
            service.create(
                Principal(testUser(org = "org-2")),
                shootId,
                ShareCreate(ShareRole.CLIENT, null, null, null, null, null, null),
            )
        }
        val limited = Principal(testUser(), setOf(app.shootbox.domain.ApiScope.WRITE), setOf(ShootId("other")))
        fails(FailureKind.NOT_FOUND, "shoot.not_found") { service.list(limited, shootId) }
        val link = create()
        fails(FailureKind.NOT_FOUND, "shoot.not_found") {
            service.update(Principal(testUser(org = "org-2")), link.id, ShareUpdate(watermark = true))
        }
        fails(
            FailureKind.NOT_FOUND,
            "share.not_found",
        ) { service.update(han, "missing", ShareUpdate(watermark = true)) }
        service.create(
            Principal(testUser(Role.COLLABORATOR)),
            shootId,
            ShareCreate(ShareRole.CLIENT, null, null, null, null, null, null),
        )
    }

    @Test
    fun `update changes only what is sent, and password and expiry can be cleared`() {
        val link = create(password = "secret1", expiresAt = clock.now.plus(Duration.ofDays(1)))
        val same = service.update(han, link.id, ShareUpdate())
        same shouldBe link
        audit.entries.size shouldBe 1

        val changed =
            service.update(
                han,
                link.id,
                ShareUpdate(watermark = true, permissions = ReviewToolsPatch(flags = false)),
            )
        changed.watermark shouldBe true
        changed.permissions.flags shouldBe false
        changed.passwordHash shouldBe "plain:secret1"
        changed.expiresAt shouldBe link.expiresAt

        val cleared =
            service.update(
                han,
                link.id,
                ShareUpdate(password = Change.Value(null), expiresAt = Change.Value(null)),
            )
        cleared.passwordHash shouldBe null
        cleared.expiresAt shouldBe null
        service.update(han, link.id, ShareUpdate(password = Change.Value("another1"))).passwordHash shouldBe
            "plain:another1"
        audit.entries.map { it.action } shouldBe
            listOf("share.created", "share.updated", "share.updated", "share.updated")
    }

    @Test
    fun `revoking is audited once and can be undone`() {
        val link = create()
        service.revoke(han, link.id)
        val revokedAt = shares.links.getValue(link.id).revokedAt
        revokedAt shouldBe clock.now
        clock.advance(Duration.ofMinutes(5))
        service.revoke(han, link.id)
        shares.links.getValue(link.id).revokedAt shouldBe revokedAt
        audit.entries.map { it.action } shouldBe listOf("share.created", "share.revoked")
        service.update(han, link.id, ShareUpdate(revoked = false)).revokedAt shouldBe null
    }

    @Test
    fun `list returns the links of a shoot, newest first`() {
        val a = create()
        clock.advance(Duration.ofMinutes(1))
        val b = create(role = ShareRole.COLLABORATOR)
        service.list(han, shootId).map { it.id } shouldBe listOf(b.id, a.id)
    }

    // ---- guests ----

    @Test
    fun `public info says whether a password is needed and reveals no assets`() {
        val open = create()
        val locked = create(password = "secret1")
        guests.publicInfo(open.token, "1.1.1.1").let {
            it.shootName shouldBe "Summer"
            it.passwordRequired shouldBe false
        }
        guests.publicInfo(locked.token, "1.1.1.1").passwordRequired shouldBe true
        fails(FailureKind.NOT_FOUND, "share.not_found") { guests.publicInfo("nope", "1.1.1.1") }
    }

    @Test
    fun `a guest session is opened with a name, authenticates, and carries the tools both allow`() {
        val link = create(permissions = ReviewToolsPatch(colorLabels = true, downloads = true))
        val r = guests.openSession(link.token, "1.1.1.1", "  Lando C.  ", null)
        r.session.displayName shouldBe "Lando C."
        r.session.expiresAt shouldBe clock.now.plus(Duration.ofDays(GuestService.SESSION_DAYS))
        // the shoot has labels and downloads switched off, so the link cannot grant them
        r.principal.tools shouldBe tools.copy(colorLabels = false, downloads = false)
        shares.sessions.keys.single() shouldBe TokenHash.of(r.token)
        audit.entries.last().let {
            it.action shouldBe "guest.joined"
            it.actor shouldBe "Lando C."
        }
        val again = guests.authenticate(r.token)!!
        again.displayName shouldBe "Lando C."
        again.shootId shouldBe shootId
        again.role shouldBe ShareRole.CLIENT
        again.orgId shouldBe han.user.orgId
        guests.authenticate("wrong") shouldBe null
    }

    @Test
    fun `a changed shoot setting reaches existing guests at once`() {
        val link = create()
        val r = guests.openSession(link.token, "1.1.1.1", "Rey", null)
        guests.authenticate(r.token)!!.tools.stars shouldBe true
        shoots.update(shoots.rows.getValue(shootId).copy(tools = tools.copy(stars = false)))
        guests.authenticate(r.token)!!.tools.stars shouldBe false
    }

    @Test
    fun `display names are checked`() {
        val link = create()
        for (bad in listOf(null, "", "   ", "x".repeat(81), "a\nb", "a\u0000b")) {
            assertThrows<ValidationException> { guests.openSession(link.token, "1.1.1.1", bad, null) }
                .errors
                .single()
                .code shouldBe "share.display_name.invalid"
        }
        guests.openSession(link.token, "1.1.1.1", "x".repeat(80), null)
    }

    @Test
    fun `a password is required, wrong ones are throttled per link and the right one resets it`() {
        val link = create(password = "secret1")
        fails(FailureKind.UNAUTHORIZED, "share.password_required") { guests.openSession(link.token, "a", "Rey", null) }
        fails(FailureKind.UNAUTHORIZED, "share.password_required") { guests.openSession(link.token, "a", "Rey", "") }
        fails(
            FailureKind.UNAUTHORIZED,
            "share.password_invalid",
        ) { guests.openSession(link.token, "a", "Rey", "nope") }
        guests.openSession(link.token, "b", "Rey", "secret1")
        fails(
            FailureKind.UNAUTHORIZED,
            "share.password_invalid",
        ) { guests.openSession(link.token, "c", "Rey", "nope") }
        fails(
            FailureKind.UNAUTHORIZED,
            "share.password_invalid",
        ) { guests.openSession(link.token, "d", "Rey", "nope") }
        fails(
            FailureKind.UNAUTHORIZED,
            "share.password_invalid",
        ) { guests.openSession(link.token, "e", "Rey", "nope") }
        fails(
            FailureKind.TOO_MANY_REQUESTS,
            "share.too_many_attempts",
        ) { guests.openSession(link.token, "f", "Rey", "nope") }
        // even the right password waits while the limit holds
        fails(FailureKind.TOO_MANY_REQUESTS, "share.too_many_attempts") {
            guests.openSession(link.token, "g", "Rey", "secret1")
        }
    }

    @Test
    fun `the request limit per address stops token guessing`() {
        val limited = GuestService(shares, shoots, PlainHasher(), SimpleLimiter(max = 2), CountingIds(), audit, clock)
        repeat(2) { fails(FailureKind.NOT_FOUND, "share.not_found") { limited.publicInfo("guess$it", "9.9.9.9") } }
        fails(FailureKind.TOO_MANY_REQUESTS, "share.too_many_attempts") { limited.publicInfo("guess3", "9.9.9.9") }
    }

    @Test
    fun `revoked, expired and archived links are gone and sessions stop working`() {
        val link = create(expiresAt = clock.now.plus(Duration.ofHours(2)))
        val r = guests.openSession(link.token, "1.1.1.1", "Rey", null)
        r.session.expiresAt shouldBe link.expiresAt // a session never outlives its link

        clock.advance(Duration.ofHours(3))
        fails(FailureKind.GONE, "share.expired") { guests.publicInfo(link.token, "1.1.1.1") }
        fails(FailureKind.GONE, "share.expired") { guests.openSession(link.token, "1.1.1.1", "Rey", null) }
        guests.authenticate(r.token) shouldBe null

        val second = create()
        val s = guests.openSession(second.token, "1.1.1.1", "Rey", null)
        service.revoke(han, second.id)
        fails(FailureKind.GONE, "share.revoked") { guests.publicInfo(second.token, "1.1.1.1") }
        guests.authenticate(s.token) shouldBe null
        service.update(han, second.id, ShareUpdate(revoked = false))
        guests.authenticate(s.token)!!.displayName shouldBe "Rey"

        shoots.update(shoots.rows.getValue(shootId).copy(status = ShootStatus.ARCHIVED))
        fails(FailureKind.GONE, "share.unavailable") { guests.publicInfo(second.token, "1.1.1.1") }
        guests.authenticate(s.token) shouldBe null
    }

    @Test
    fun `a session expires after its lifetime and sweep removes it`() {
        val link = create()
        val r = guests.openSession(link.token, "1.1.1.1", "Rey", null)
        clock.advance(Duration.ofDays(GuestService.SESSION_DAYS).plusSeconds(1))
        guests.authenticate(r.token) shouldBe null
        guests.sweep() shouldBe 1
        shares.sessions.size shouldBe 0
    }
}
