// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.Asset
import app.shootbox.domain.AssetId
import app.shootbox.domain.AssetKind
import app.shootbox.domain.AssetState
import app.shootbox.domain.FieldError
import app.shootbox.domain.Optional
import app.shootbox.domain.OrgId
import app.shootbox.domain.Role
import app.shootbox.domain.Shoot
import app.shootbox.domain.ShootId
import app.shootbox.domain.ShootMode
import app.shootbox.domain.ShootStatus
import app.shootbox.domain.ValidationException
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class AssetUpdateTest {
    private val clock = MutableClock()
    private val assets = FakeAssets()
    private val shoots = FakeShoots()
    private val audit = RecordingAudit()
    private val service =
        AssetService(
            assets,
            shoots,
            InMemoryStorage(),
            audit,
            CountingIds(),
            clock,
            FakeReviews(assets),
            FakeComments(),
            FakeRevisions(),
        )
    private val shootId = ShootId("s1")
    private val otherShoot = ShootId("s2")
    private val org = OrgId("org-1")
    private val han = Principal(testUser(Role.OWNER))
    private val a1 = AssetId("a1")
    private val a2 = AssetId("a2")
    private val other = AssetId("a3")

    init {
        listOf(shootId, otherShoot).forEach { id ->
            shoots.create(
                Shoot(
                    id,
                    org,
                    "S",
                    null,
                    ShootMode.COLLABORATION,
                    ShootStatus.DRAFT,
                    null,
                    createdAt = clock.now,
                    updatedAt = clock.now,
                ),
            )
            assets.shootOrg[id] = org
        }
        listOf(
            Triple(a1, shootId, "IMG_1.jpg"),
            Triple(a2, shootId, "IMG_2.JPG"),
            Triple(other, otherShoot, "Beach.jpg"),
        ).forEach { (id, shoot, name) ->
            assets.create(Asset(id, shoot, AssetKind.PHOTO, name, AssetState.READY, createdAt = clock.now))
        }
    }

    private fun errors(block: () -> Unit) = assertThrows<ValidationException> { block() }.errors

    @Test
    fun `a rename is stored and audited with the old and the new name`() {
        val view = service.update(han, a1, AssetChange(filename = " Beach.jpg "))
        view.asset.filename shouldBe "Beach.jpg"
        assets.rows.getValue(a1).filename shouldBe "Beach.jpg"
        val e = audit.entries.single()
        e.action shouldBe "asset.updated"
        e.assetId shouldBe "a1"
        e.data["filename"] shouldBe "Beach.jpg"
        e.data["previousFilename"] shouldBe "IMG_1.jpg"
        e.data["changed"] shouldBe "filename"
    }

    @Test
    fun `only the case of the name, or the same name, may be taken by the file itself`() {
        service.update(han, a1, AssetChange(filename = "img_1.JPG")).asset.filename shouldBe "img_1.JPG"
        audit.entries.size shouldBe 1
        service.update(han, a1, AssetChange(filename = "img_1.JPG"))
        audit.entries.size shouldBe 1
    }

    @Test
    fun `a name of another file of the shoot is taken, whatever the case, but not one of another shoot`() {
        errors { service.update(han, a1, AssetChange(filename = "img_2.jpg")) } shouldContainExactly
            listOf(FieldError("filename", "asset.filename.taken"))
        assets.rows.getValue(a1).filename shouldBe "IMG_1.jpg"
        audit.entries.size shouldBe 0
        service.update(han, a1, AssetChange(filename = "Beach.jpg")).asset.filename shouldBe "Beach.jpg"
    }

    @Test
    fun `the extension has to stay and the name has to be usable`() {
        errors { service.update(han, a1, AssetChange(filename = "IMG_1.png")) } shouldContainExactly
            listOf(FieldError("filename", "asset.filename.extension"))
        errors { service.update(han, a1, AssetChange(filename = "  ")) } shouldContainExactly
            listOf(FieldError("filename", "asset.filename.invalid"))
        service.update(han, a1, AssetChange(filename = "IMG_1.JPG")).asset.filename shouldBe "IMG_1.JPG"
    }

    @Test
    fun `caption and tags are cleaned, stored and cleared`() {
        val r =
            service.update(
                han,
                a1,
                AssetChange(caption = Optional.Set("  Golden hour "), tags = listOf(" sky", "Sky", "", "sea")),
            )
        r.asset.caption shouldBe "Golden hour"
        r.asset.tags shouldContainExactly listOf("sky", "sea")
        audit.entries.single().data["changed"] shouldBe "caption,tags"
        audit.entries
            .single()
            .data
            .containsKey("previousFilename") shouldBe false
        // a caption is not written to the audit log, only that it changed
        audit.entries.single().data["caption"] shouldBe "changed"

        service.update(han, a1, AssetChange(caption = Optional.Set(null), tags = emptyList()))
        assets.rows.getValue(a1).caption shouldBe null
        assets.rows.getValue(a1).tags shouldBe emptyList()
        audit.entries.size shouldBe 2
        // blank is the same as none
        service.update(han, a1, AssetChange(caption = Optional.Set("   ")))
        audit.entries.size shouldBe 2
    }

    @Test
    fun `fields that are left out stay as they are`() {
        service.update(han, a1, AssetChange(caption = Optional.Set("Hi"), tags = listOf("a")))
        service.update(han, a1, AssetChange(earlierVersionsVisible = false))
        val a = assets.rows.getValue(a1)
        a.caption shouldBe "Hi"
        a.tags shouldBe listOf("a")
        a.earlierVersionsVisible shouldBe false
        audit.entries.last().data["earlierVersionsVisible"] shouldBe "false"
    }

    @Test
    fun `all errors of one request come back together and nothing is written`() {
        val e =
            errors {
                service.update(
                    han,
                    a1,
                    AssetChange(
                        filename = "IMG_2.JPG",
                        caption = Optional.Set("c".repeat(1001)),
                        tags = (1..21).map { "t$it" },
                    ),
                )
            }
        e.map { it.code } shouldContainExactly
            listOf("asset.filename.taken", "asset.caption.too_long", "asset.tags.too_many")
        assets.rows.getValue(a1).filename shouldBe "IMG_1.jpg"
        audit.entries.size shouldBe 0
    }

    @Test
    fun `a change that changes nothing writes nothing and no audit entry`() {
        service.update(han, a1, AssetChange(earlierVersionsVisible = true, filename = "IMG_1.jpg", tags = emptyList()))
        service.update(han, a1, AssetChange(caption = Optional.Set(null)))
        audit.entries.size shouldBe 0
    }

    @Test
    fun `clients cannot change a file, and nobody reaches another organization`() {
        assertThrows<AppException> {
            service.update(Principal(testUser(Role.CLIENT)), a1, AssetChange(filename = "x.jpg"))
        }.kind shouldBe FailureKind.FORBIDDEN
        assertThrows<AppException> {
            service.update(Principal(testUser(org = "org-2")), a1, AssetChange(filename = "x.jpg"))
        }.kind shouldBe FailureKind.NOT_FOUND
        assets.rows.getValue(a1).filename shouldBe "IMG_1.jpg"
        audit.entries.size shouldBe 0
    }

    @Test
    fun `a collaborator may change a file`() {
        service.update(Principal(testUser(Role.COLLABORATOR)), a1, AssetChange(filename = "Beach.jpg"))
        audit.entries.single().data["filename"] shouldBe "Beach.jpg"
    }
}
