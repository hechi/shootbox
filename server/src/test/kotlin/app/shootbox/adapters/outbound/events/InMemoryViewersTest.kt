// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.events

import app.shootbox.application.ActorKind
import app.shootbox.application.Viewer
import app.shootbox.domain.ShootId
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class InMemoryViewersTest {
    private val registry = InMemoryViewers()
    private val s1 = ShootId("s1")
    private val s2 = ShootId("s2")
    private val leia = Viewer("g1", "Leia O.", ActorKind.CLIENT)
    private val rey = Viewer("u2", "Rey", ActorKind.TEAM)

    @Test
    fun `viewers come and go per shoot`() {
        val a = registry.enter(s1, leia)
        registry.enter(s2, rey)
        registry.viewers(s1) shouldBe listOf(leia)
        a.close()
        registry.viewers(s1) shouldBe emptyList()
        registry.viewers(s2) shouldBe listOf(rey)
    }

    @Test
    fun `a person with two tabs is listed once and stays until both are closed`() {
        val tab1 = registry.enter(s1, leia)
        val tab2 = registry.enter(s1, leia)
        registry.enter(s1, rey)
        registry.viewers(s1) shouldBe listOf(leia, rey)
        tab1.close()
        registry.viewers(s1) shouldBe listOf(leia, rey)
        tab2.close()
        registry.viewers(s1) shouldBe listOf(rey)
    }
}
