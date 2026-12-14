// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ShootTest {
    private fun codes(block: () -> Unit) = shouldThrow<ValidationException> { block() }.errors.map { it.code }

    @Test
    fun `name is trimmed and required`() {
        Shoot.cleanName("  Summer campaign ") shouldBe "Summer campaign"
        codes { Shoot.cleanName("   ") } shouldContainExactly listOf("shoot.name.required")
    }

    @Test
    fun `name has a maximum length`() {
        Shoot.cleanName("a".repeat(200)).length shouldBe 200
        codes { Shoot.cleanName("a".repeat(201)) } shouldContainExactly listOf("shoot.name.too_long")
    }

    @Test
    fun `blank client becomes null`() {
        Shoot.cleanClient("  ") shouldBe null
        Shoot.cleanClient(null) shouldBe null
        Shoot.cleanClient(" Naboo Couture ") shouldBe "Naboo Couture"
    }

    @Test
    fun `tags are trimmed, de-duplicated and limited`() {
        Shoot.cleanTags(listOf(" a ", "a", "", "b")) shouldContainExactly listOf("a", "b")
        codes { Shoot.cleanTags((1..21).map { "t$it" }) } shouldContainExactly listOf("shoot.tags.too_many")
        codes { Shoot.cleanTags(listOf("x".repeat(41))) } shouldContainExactly listOf("shoot.tags.too_long")
    }

    @Test
    fun `defaults enable review tools but not client uploads or downloads`() {
        val t = ReviewTools()
        listOf(t.stars, t.colorLabels, t.flags, t.likes, t.comments, t.annotations).all { it } shouldBe true
        t.clientUploads shouldBe false
        t.downloads shouldBe false
    }

    @Test
    fun `colored flags are on by default, can be switched off, and a link can only narrow them`() {
        ReviewTools().coloredFlags shouldBe true
        val off = ReviewTools().merge(ReviewToolsPatch(coloredFlags = false))
        off.coloredFlags shouldBe false
        off.merge(ReviewToolsPatch(stars = false)).coloredFlags shouldBe false // another change leaves it
        off.merge(ReviewToolsPatch(coloredFlags = true)).coloredFlags shouldBe true
        ReviewTools().limitedBy(off).coloredFlags shouldBe false
        off.limitedBy(ReviewTools()).coloredFlags shouldBe false
        ReviewTools().limitedBy(ReviewTools()).coloredFlags shouldBe true
    }

    @Test
    fun `policy by role`() {
        Policy.canManageShoots(Role.COLLABORATOR) shouldBe true
        Policy.canManageShoots(Role.CLIENT) shouldBe false
        Policy.canArchiveShoots(Role.COLLABORATOR) shouldBe false
        Policy.canArchiveShoots(Role.ADMIN) shouldBe true
        Policy.canPurgeShoots(Role.OWNER) shouldBe true
        Policy.canViewShoots(Role.CLIENT) shouldBe false
    }

    @Test
    fun `email normalizing and validation`() {
        Email.normalize("  Han@Rebels.Example ") shouldBe "han@rebels.example"
        Email.isValid("han@rebels.example") shouldBe true
        Email.isValid("han@") shouldBe false
        Email.isValid("no at sign") shouldBe false
        Email.isValid("a@b c") shouldBe false
    }
}
