// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.Asset
import app.shootbox.domain.AssetId
import app.shootbox.domain.AssetKind
import app.shootbox.domain.AssetState
import app.shootbox.domain.Author
import app.shootbox.domain.AuthorKind
import app.shootbox.domain.Comment
import app.shootbox.domain.OrgId
import app.shootbox.domain.ReviewTools
import app.shootbox.domain.RevisionRules
import app.shootbox.domain.RevisionState
import app.shootbox.domain.Role
import app.shootbox.domain.ShareRole
import app.shootbox.domain.Shoot
import app.shootbox.domain.ShootId
import app.shootbox.domain.ShootMode
import app.shootbox.domain.ShootStatus
import app.shootbox.domain.ValidationException
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Duration

class RevisionServiceTest {
    private val clock = MutableClock()
    private val assets = FakeAssets()
    private val shoots = FakeShoots()
    private val revisions = FakeRevisions()
    private val comments = FakeComments()
    private val uploadsRepo = FakeUploads()
    private val storage = InMemoryStorage()
    private val audit = RecordingAudit()
    private val ids = CountingIds()
    private val uploads =
        UploadService(
            assets,
            uploadsRepo,
            revisions,
            shoots,
            storage,
            audit,
            ids,
            clock,
            limits = UploadLimits(partSize = 100),
        )
    private val service = RevisionService(revisions, assets, shoots, comments, uploads, audit, ids, clock)
    private val shootId = ShootId("s1")
    private val org = OrgId("org-1")
    private val han = Principal(testUser(Role.OWNER, name = "Han Solo"))
    private val staff = Actor.Staff(han)
    private val asset =
        Asset(
            AssetId("a1"),
            shootId,
            AssetKind.PHOTO,
            "IMG_1.jpg",
            AssetState.READY,
            "image/jpeg",
            250,
            originalKey = "originals/s1/a1/1",
            createdBy = "Han Solo",
            createdAt = clock.now,
        )
    private val photo = UploadInit("IMG_1_v2.jpg", 250, "image/jpeg", null)

    private fun guest(
        role: ShareRole = ShareRole.CLIENT,
        id: String = "g1",
    ) = Actor.Guest(GuestPrincipal(id, "share", shootId, org, "Leia O.", role, ReviewTools(), clock.now))

    init {
        shoots.create(
            Shoot(
                shootId,
                org,
                "S",
                null,
                ShootMode.COLLABORATION,
                ShootStatus.COLLABORATING,
                null,
                createdAt = clock.now,
                updatedAt = clock.now,
            ),
        )
        assets.shootOrg[shootId] = org
        assets.create(asset)
        revisions.create(firstRevisionOf(asset, RevisionState.READY))
    }

    private fun request(
        upload: UploadInit? = photo,
        label: String? = null,
        note: String? = null,
        visible: Boolean? = null,
        resolves: List<String>? = null,
    ) = RevisionRequest(label, note, null, visible, resolves, upload)

    private fun ready(number: Int) =
        revisions.find(asset.id, number)!!.let {
            revisions.update(it.copy(state = RevisionState.READY))
        }

    private fun say(
        id: String,
        revision: Int,
        client: Boolean,
        resolved: Boolean = false,
    ) = comments.create(
        Comment(
            id,
            asset.id,
            revision,
            Author(AuthorKind.GUEST, "g", "Leia", client),
            "text",
            null,
            resolved,
            clock.now,
        ),
    )

    private fun fails(
        kind: FailureKind,
        code: String,
        block: () -> Unit,
    ) = assertThrows<AppException> { block() }.let {
        it.kind shouldBe kind
        it.code shouldBe code
    }

    @Test
    fun `starting a revision numbers it, stores label and note, creates the upload and audits`() {
        say("c1", 1, client = true)
        val started =
            service.start(
                han,
                asset.id,
                request(
                    label = " Retouched ",
                    note = " Softer skin ",
                    resolves = listOf("c1", "c1"),
                ).copy(notifyClient = false),
            )
        started.revision.let {
            it.number shouldBe 2
            it.label shouldBe "Retouched"
            it.note shouldBe "Softer skin"
            it.state shouldBe RevisionState.UPLOADING
            it.filename shouldBe "IMG_1_v2.jpg"
            it.createdBy shouldBe "Han Solo"
            it.visibleToClient shouldBe true
            it.notifyClient shouldBe false
        }
        started.upload.upload.revision shouldBe 2
        started.upload.upload.assetId shouldBe asset.id
        service.start(han, asset.id, request()).revision.number shouldBe 3
        audit.entries.first().let {
            it.action shouldBe "revision.created"
            it.data["revision"] shouldBe "2"
        }
    }

    @Test
    fun `a request with a bad file leaves no revision behind and prefixes the field names`() {
        val e =
            assertThrows<ValidationException> {
                service.start(
                    han,
                    asset.id,
                    request(upload = UploadInit("", 0, "", null)),
                )
            }
        e.errors.map { it.field } shouldBe listOf("upload.filename", "upload.size", "upload.contentType")
        revisions.listForAsset(asset.id).size shouldBe 1
        fails(FailureKind.UNSUPPORTED_MEDIA, "upload.type_mismatch") {
            service.start(han, asset.id, request(upload = UploadInit("c.mp4", 10, "video/mp4", null)))
        }
        revisions.listForAsset(asset.id).size shouldBe 1
        assertThrows<ValidationException> {
            service.start(
                han,
                asset.id,
                request(upload = null),
            )
        }.errors.single().code shouldBe
            "revision.upload.required"
    }

    @Test
    fun `label, note and the comments to resolve are checked together`() {
        say("c1", 1, true)
        val other = Asset(AssetId("a2"), shootId, AssetKind.PHOTO, "B.jpg", AssetState.READY, createdAt = clock.now)
        assets.create(other)
        comments.create(
            Comment("foreign", other.id, 1, Author(AuthorKind.USER, "u", "Han", false), "x", null, false, clock.now),
        )
        val e =
            assertThrows<ValidationException> {
                service.start(
                    han,
                    asset.id,
                    request(
                        label = "x".repeat(101),
                        note = "y".repeat(1001),
                        resolves = listOf("c1", "foreign", "missing"),
                    ),
                )
            }
        e.errors.map { it.field to it.code } shouldBe
            listOf(
                "label" to "revision.label.too_long",
                "note" to "revision.note.too_long",
                "resolvesCommentIds[1]" to "revision.resolves.unknown",
                "resolvesCommentIds[2]" to "revision.resolves.unknown",
            )
        assertThrows<ValidationException> {
            service.start(han, asset.id, request(resolves = List(RevisionRules.MAX_RESOLVES + 1) { "c$it" }))
        }.errors.single().code shouldBe "revision.resolves.too_many"
        revisions.listForAsset(asset.id).size shouldBe 1
    }

    @Test
    fun `only ready assets get revisions, the number is limited and the rules for people hold`() {
        assets.update(asset.copy(state = AssetState.PROCESSING))
        fails(FailureKind.CONFLICT, "asset.not_ready") { service.start(han, asset.id, request()) }
        assets.update(asset)
        fails(FailureKind.FORBIDDEN, "auth.forbidden") {
            service.start(Principal(testUser(Role.CLIENT, id = "c")), asset.id, request())
        }
        fails(FailureKind.NOT_FOUND, "asset.not_found") {
            service.start(Principal(testUser(Role.OWNER, org = "org-2", id = "o")), asset.id, request())
        }
        service.start(Principal(testUser(Role.COLLABORATOR, id = "col")), asset.id, request())
        repeat(RevisionRules.MAX_REVISIONS - 2) { service.start(han, asset.id, request()) }
        fails(FailureKind.CONFLICT, "revision.limit_reached") { service.start(han, asset.id, request()) }
    }

    @Test
    fun `a failed revision does not take its number away from later ones`() {
        service.start(han, asset.id, request())
        revisions.update(revisions.find(asset.id, 2)!!.copy(state = RevisionState.FAILED))
        service.start(han, asset.id, request()).revision.number shouldBe 3
    }

    @Test
    fun `status follows approval and open client comments`() {
        service.start(han, asset.id, request())
        ready(2)
        say("c1", 2, client = true)
        say("c2", 2, client = false)
        say("c3", 1, client = true, resolved = true)
        service.list(staff, asset.id).map { it.revision.number to it.status } shouldBe
            listOf(2 to RevisionStatus.CHANGES_REQUESTED, 1 to RevisionStatus.AWAITING_APPROVAL)
        service.list(staff, asset.id).first().let {
            it.commentCount shouldBe 2
            it.openCommentCount shouldBe 2
        }
        comments.update(comments.rows.getValue("c1").copy(resolved = true))
        service.list(staff, asset.id).first().status shouldBe RevisionStatus.AWAITING_APPROVAL
        say("c4", 2, client = true)
        service.approve(han, asset.id, 2).status shouldBe RevisionStatus.APPROVED
        service.list(staff, asset.id).first().status shouldBe RevisionStatus.APPROVED
    }

    @Test
    fun `approving needs a ready revision, is repeatable and is audited once`() {
        service.start(han, asset.id, request())
        fails(FailureKind.CONFLICT, "revision.not_ready") { service.approve(han, asset.id, 2) }
        fails(FailureKind.NOT_FOUND, "revision.not_found") { service.approve(han, asset.id, 9) }
        ready(2)
        clock.advance(Duration.ofMinutes(1))
        val first = service.approve(han, asset.id, 2).revision
        first.approvedAt shouldBe clock.now
        first.approvedBy shouldBe "Han Solo"
        clock.advance(Duration.ofMinutes(1))
        service.approve(han, asset.id, 2).revision.approvedAt shouldBe first.approvedAt
        audit.entries.count { it.action == "revision.approved" } shouldBe 1
        fails(FailureKind.FORBIDDEN, "auth.forbidden") {
            service.approve(Principal(testUser(Role.CLIENT, id = "c")), asset.id, 2)
        }
    }

    @Test
    fun `guests get the ready revisions that are shown to them`() {
        service.start(han, asset.id, request())
        service.start(han, asset.id, request(visible = false))
        service.start(han, asset.id, request())
        ready(3)
        ready(4)
        service.list(guest(), asset.id).map { it.revision.number } shouldBe listOf(4, 1)
        service.list(staff, asset.id).map { it.revision.number } shouldBe listOf(4, 3, 2, 1)
        fails(FailureKind.NOT_FOUND, "asset.not_found") {
            service.list(guest(id = "g2").let { Actor.Guest(it.guest.copy(shootId = ShootId("other"))) }, asset.id)
        }
    }

    @Test
    fun `the changelog lists what happened, newest first, and hides revisions guests may not see`() {
        service.start(han, asset.id, request(label = "Cropped"))
        ready(2)
        clock.advance(Duration.ofMinutes(5))
        service.approve(han, asset.id, 2)
        clock.advance(Duration.ofMinutes(5))
        service.start(han, asset.id, request(visible = false))
        ready(3)
        service.changelog(staff, asset.id).map { it.code to it.revision } shouldBe
            listOf(
                "changelog.revision_added" to 3,
                "changelog.revision_approved" to 2,
                "changelog.revision_added" to 2,
                "changelog.original_uploaded" to 1,
            )
        service.changelog(staff, asset.id)[2].summary shouldBe "Revision 2 added: Cropped"
        service.changelog(guest(), asset.id).map { it.revision } shouldBe listOf(2, 2, 1)
    }

    // ---- approving by clients and taking it back ----

    private fun guestOf(
        id: String,
        tools: ReviewTools = ReviewTools(),
        name: String = "Leia O.",
    ) = Actor.Guest(GuestPrincipal(id, "share", shootId, org, name, ShareRole.CLIENT, tools, clock.now))

    @Test
    fun `a client approves what they see and their name and id are kept`() {
        service.start(han, asset.id, request(visible = false))
        service.start(han, asset.id, request())
        ready(2)
        ready(3)
        val leia = guestOf("g1")
        val done = service.approve(leia, asset.id, 3)
        done.revision.approvedBy shouldBe "Leia O."
        done.revision.approvedById shouldBe "g1"
        done.status shouldBe RevisionStatus.APPROVED
        fails(FailureKind.NOT_FOUND, "revision.not_found") { service.approve(leia, asset.id, 2) } // hidden from clients
        fails(FailureKind.NOT_FOUND, "revision.not_found") { service.approve(leia, asset.id, 9) }
        audit.entries.last().let {
            it.action shouldBe "revision.approved"
            it.actor shouldBe "Leia O."
            it.actorKind shouldBe ActorKind.CLIENT
            it.actorId shouldBe "g1"
            it.assetId shouldBe asset.id.value
        }
    }

    @Test
    fun `a client needs the approvals tool, and a revision that is ready`() {
        service.start(han, asset.id, request())
        // still uploading, so not shown yet
        fails(FailureKind.NOT_FOUND, "revision.not_found") { service.approve(guestOf("g1"), asset.id, 2) }
        ready(2)
        val off = guestOf("g2", ReviewTools(approvals = false))
        fails(FailureKind.FORBIDDEN, "share.tool_disabled") { service.approve(off, asset.id, 2) }
        fails(FailureKind.FORBIDDEN, "share.tool_disabled") { service.withdraw(off, asset.id, 2) }
    }

    @Test
    fun `an approval is taken back by the team or by the client who gave it`() {
        service.start(han, asset.id, request())
        ready(2)
        val leia = guestOf("g1")
        val lando = guestOf("g2", name = "Lando C.")
        service.approve(leia, asset.id, 2)
        fails(FailureKind.FORBIDDEN, "revision.not_approver") { service.withdraw(lando, asset.id, 2) }
        revisions.find(asset.id, 2)!!.approved shouldBe true

        clock.advance(Duration.ofMinutes(1))
        val back = service.withdraw(leia, asset.id, 2)
        back.status shouldBe RevisionStatus.AWAITING_APPROVAL
        back.revision.let {
            it.approved shouldBe false
            it.approvedAt shouldBe null
            it.approvedBy shouldBe null
            it.approvedById shouldBe null
        }
        audit.entries.last().action shouldBe "revision.approval_withdrawn"
        audit.entries.last().actorKind shouldBe ActorKind.CLIENT
        service.withdraw(leia, asset.id, 2) // repeating changes nothing
        audit.entries.count { it.action == "revision.approval_withdrawn" } shouldBe 1

        service.approve(leia, asset.id, 2)
        service.withdraw(staff, asset.id, 2).revision.approved shouldBe false // the team may withdraw anybody's
        service.approve(han, asset.id, 2)
        fails(FailureKind.FORBIDDEN, "revision.not_approver") { service.withdraw(leia, asset.id, 2) } // not hers
        fails(FailureKind.FORBIDDEN, "auth.forbidden") {
            service.withdraw(Actor.Staff(Principal(testUser(Role.CLIENT, id = "c"))), asset.id, 2)
        }
    }
}
