// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.OrgId
import app.shootbox.domain.Role
import app.shootbox.domain.ShootId
import app.shootbox.domain.User
import app.shootbox.domain.UserId
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Instant

class PrincipalTest {
    private val user =
        User(
            UserId("u"),
            OrgId("o"),
            "ren@example.org",
            "Ren K.",
            Role.COLLABORATOR,
            createdAt = Instant.EPOCH,
            scoped = true,
        )
    private val one = ShootId("00000000-0000-4000-8000-000000000001")
    private val two = ShootId("00000000-0000-4000-8000-000000000002")

    @Test
    fun `a person on some shoots reaches those and no others`() {
        val p = Principal.scopedTo(user, setOf(one))
        p.allowsShoot(one) shouldBe true
        p.allowsShoot(two) shouldBe false
        p.isShootRestricted shouldBe true
        p.isApiKey shouldBe false
    }

    @Test
    fun `a person on no shoot reaches none, not all`() {
        val p = Principal.scopedTo(user, emptySet())
        p.allowsShoot(one) shouldBe false
        p.allowsShoot(two) shouldBe false
        p.isShootRestricted shouldBe true
    }

    @Test
    fun `a normal session reaches every shoot`() {
        val p = Principal(user.copy(scoped = false, role = Role.OWNER))
        p.allowsShoot(one) shouldBe true
        p.isShootRestricted shouldBe false
    }
}
