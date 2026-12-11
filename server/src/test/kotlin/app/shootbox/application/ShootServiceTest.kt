// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.ReviewTools
import app.shootbox.domain.Role
import app.shootbox.domain.ShootId
import app.shootbox.domain.ShootMode
import app.shootbox.domain.ShootStatus
import app.shootbox.domain.ValidationException
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.maps.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ShootServiceTest {
    private val repo = FakeShoots()
    private val audit = RecordingAudit()
    private val clock = MutableClock()
    private val service = ShootService(repo, audit, CountingIds(), clock)
    private val owner = Principal(testUser(Role.OWNER))
    private val collaborator = Principal(testUser(Role.COLLABORATOR, id = "c1", name = "Rey P."))
    private val client = Principal(testUser(Role.CLIENT, id = "cl1", name = "Leia O."))
    private val otherOrg = Principal(testUser(Role.OWNER, org = "org-2", id = "o2"))

    private fun new(
        name: String = "Summer campaign",
        p: Principal = owner,
    ) = service.create(p, NewShoot(name, " Tatooine Sports ", ShootMode.COLLABORATION, null, listOf("summer")))

    private fun kind(block: () -> Unit) = shouldThrow<AppException> { block() }.kind

    @Test
    fun `create stores a draft with defaults and writes an audit entry`() {
        val v = new()
        v.shoot.status shouldBe ShootStatus.DRAFT
        v.shoot.clientName shouldBe "Tatooine Sports"
        v.shoot.tools shouldBe ReviewTools()
        v.assetCount shouldBe 0
        audit.entries.single().action shouldBe "shoot.created"
        audit.entries.single().actor shouldBe "Han Solo"
    }

    @Test
    fun `create validates the name`() {
        shouldThrow<ValidationException> { new("  ") }
        repo.rows shouldHaveSize 0
    }

    @Test
    fun `a client user cannot create or list shoots`() {
        kind { new(p = client) } shouldBe FailureKind.FORBIDDEN
        kind { service.list(client, ShootFilter(), null, 10) } shouldBe FailureKind.FORBIDDEN
    }

    @Test
    fun `a shoot of another organization is not found`() {
        val v = new()
        kind { service.get(otherOrg, v.shoot.id) } shouldBe FailureKind.NOT_FOUND
        kind { service.update(otherOrg, v.shoot.id, ShootChanges(name = "x")) } shouldBe FailureKind.NOT_FOUND
        kind { service.archive(otherOrg, v.shoot.id, purge = false) } shouldBe FailureKind.NOT_FOUND
    }

    @Test
    fun `an unknown id is not found`() {
        kind { service.get(owner, ShootId("nope")) } shouldBe FailureKind.NOT_FOUND
    }

    @Test
    fun `update changes only the given fields and audits what changed`() {
        val v = new()
        clock.advance(java.time.Duration.ofMinutes(5))
        val u = service.update(owner, v.shoot.id, ShootChanges(name = "Autumn", status = ShootStatus.COLLABORATING))
        u.shoot.name shouldBe "Autumn"
        u.shoot.status shouldBe ShootStatus.COLLABORATING
        u.shoot.clientName shouldBe "Tatooine Sports"
        u.shoot.updatedAt shouldBe clock.now
        audit.entries.last().data shouldBe mapOf("name" to "Autumn", "status" to "collaborating")
    }

    @Test
    fun `update with the same values changes nothing and writes no audit entry`() {
        val v = new()
        val before = audit.entries.size
        service.update(owner, v.shoot.id, ShootChanges(name = v.shoot.name))
        audit.entries.size shouldBe before
    }

    @Test
    fun `a collaborator may edit but not archive`() {
        val v = new()
        service.update(collaborator, v.shoot.id, ShootChanges(name = "Edited")).shoot.name shouldBe "Edited"
        kind { service.update(collaborator, v.shoot.id, ShootChanges(status = ShootStatus.ARCHIVED)) } shouldBe
            FailureKind.FORBIDDEN
        kind { service.archive(collaborator, v.shoot.id, purge = false) } shouldBe FailureKind.FORBIDDEN
    }

    @Test
    fun `archive keeps the shoot and is idempotent`() {
        val v = new()
        service.archive(owner, v.shoot.id, purge = false)
        service.archive(owner, v.shoot.id, purge = false)
        repo.rows[v.shoot.id]?.status shouldBe ShootStatus.ARCHIVED
        audit.entries.count { it.action == "shoot.archived" } shouldBe 1
    }

    @Test
    fun `purge removes the shoot and is for owners and admins only`() {
        val v = new()
        kind { service.archive(collaborator, v.shoot.id, purge = true) } shouldBe FailureKind.FORBIDDEN
        service.archive(owner, v.shoot.id, purge = true)
        repo.rows shouldHaveSize 0
        audit.entries.last().action shouldBe "shoot.purged"
    }

    @Test
    fun `a key limited to some shoots only reaches those and cannot create`() {
        val a = new("A")
        val b = new("B")
        val key = Principal(owner.user, setOf(app.shootbox.domain.ApiScope.WRITE), setOf(a.shoot.id))
        service.get(key, a.shoot.id).shoot.name shouldBe "A"
        kind { service.get(key, b.shoot.id) } shouldBe FailureKind.NOT_FOUND
        kind { service.update(key, b.shoot.id, ShootChanges(name = "x")) } shouldBe FailureKind.NOT_FOUND
        kind { service.archive(key, b.shoot.id, purge = false) } shouldBe FailureKind.NOT_FOUND
        kind { service.archive(key, b.shoot.id, purge = true) } shouldBe FailureKind.NOT_FOUND
        kind { new("C", key) } shouldBe FailureKind.FORBIDDEN
        repo.rows.containsKey(b.shoot.id) shouldBe true
    }
}
