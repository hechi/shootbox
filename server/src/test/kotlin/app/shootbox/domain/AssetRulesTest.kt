// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class AssetRulesTest {
    private fun codes(block: () -> Unit) = shouldThrow<ValidationException> { block() }.errors.map { it.code }

    @Test
    fun `a caption is trimmed and an empty one is none`() {
        AssetRules.cleanCaption("  Golden hour ") shouldBe "Golden hour"
        AssetRules.cleanCaption("   ") shouldBe null
        AssetRules.cleanCaption(null) shouldBe null
    }

    @Test
    fun `a caption has a maximum length counted after trimming`() {
        AssetRules.cleanCaption(" " + "a".repeat(1000) + " ")!!.length shouldBe 1000
        val error = shouldThrow<ValidationException> { AssetRules.cleanCaption("a".repeat(1001)) }.errors.single()
        error shouldBe FieldError("caption", "asset.caption.too_long")
    }

    @Test
    fun `tags are trimmed, empty ones dropped and repeats dropped whatever the case, the first one stays`() {
        AssetRules.cleanTags(listOf(" Sky ", "", "sky", "SKY", "sea", "  ")) shouldContainExactly listOf("Sky", "sea")
        AssetRules.cleanTags(emptyList()) shouldBe emptyList()
    }

    @Test
    fun `tags are limited in number and length`() {
        AssetRules.cleanTags((1..20).map { "t$it" }).size shouldBe 20
        val many = shouldThrow<ValidationException> { AssetRules.cleanTags((1..21).map { "t$it" }) }.errors.single()
        many shouldBe FieldError("tags", "asset.tags.too_many")
        AssetRules.cleanTags(listOf("x".repeat(40))).single().length shouldBe 40
        codes { AssetRules.cleanTags(listOf("x".repeat(41))) } shouldContainExactly listOf("asset.tags.too_long")
        // repeats do not count against the limit
        AssetRules.cleanTags((1..30).map { "t${it % 2}" }) shouldContainExactly listOf("t1", "t0")
    }

    @Test
    fun `a new file name is cleaned and keeps the extension`() {
        AssetRules.cleanFilename("  Beach.jpg ", "IMG_1.jpg") shouldBe "Beach.jpg"
        AssetRules.cleanFilename("folder/Beach.JPG", "IMG_1.jpg") shouldBe "Beach.JPG"
        AssetRules.cleanFilename("img_1.jpg", "IMG_1.JPG") shouldBe "img_1.jpg"
        AssetRules.cleanFilename("notes", "readme") shouldBe "notes"
    }

    @Test
    fun `a file name that cannot be used or changes the extension is refused`() {
        codes { AssetRules.cleanFilename("   ", "a.jpg") } shouldContainExactly listOf("asset.filename.invalid")
        codes { AssetRules.cleanFilename("a/", "a.jpg") } shouldContainExactly listOf("asset.filename.invalid")
        codes { AssetRules.cleanFilename("a".repeat(256) + ".jpg", "a.jpg") } shouldContainExactly
            listOf("asset.filename.invalid")
        codes { AssetRules.cleanFilename("a.png", "a.jpg") } shouldContainExactly listOf("asset.filename.extension")
        codes { AssetRules.cleanFilename("a", "a.jpg") } shouldContainExactly listOf("asset.filename.extension")
        codes { AssetRules.cleanFilename("a.jpg", "a") } shouldContainExactly listOf("asset.filename.extension")
        shouldThrow<ValidationException> { AssetRules.cleanFilename("a.png", "a.jpg") }.errors.single().field shouldBe
            "filename"
    }

    @Test
    fun `a download keeps the name of the file and the extension of the version`() {
        Filenames.downloadName("Beach.jpg", "IMG_1_retouched.jpg") shouldBe "Beach.jpg"
        Filenames.downloadName("Beach.jpg", "x.JPG") shouldBe "Beach.jpg"
        Filenames.downloadName("Beach.jpg", "x.png") shouldBe "Beach.png"
        Filenames.downloadName("Beach.final.jpg", "x.tif") shouldBe "Beach.final.tif"
        Filenames.downloadName("Beach", "x.png") shouldBe "Beach.png"
        Filenames.downloadName("Beach.jpg", "x") shouldBe "Beach.jpg"
    }
}
