// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.Asset
import app.shootbox.domain.AssetId
import app.shootbox.domain.AssetKind
import app.shootbox.domain.AssetState
import app.shootbox.domain.AuthorKind
import app.shootbox.domain.OrgId
import app.shootbox.domain.Point
import app.shootbox.domain.ReviewTools
import app.shootbox.domain.RevisionState
import app.shootbox.domain.Role
import app.shootbox.domain.Shape
import app.shootbox.domain.ShapeType
import app.shootbox.domain.ShareRole
import app.shootbox.domain.Shoot
import app.shootbox.domain.ShootId
import app.shootbox.domain.ShootMode
import app.shootbox.domain.ShootStatus
import app.shootbox.domain.Timecode
import app.shootbox.domain.ValidationException
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Duration

class CommentServiceTest {
    private val clock = MutableClock()
    private val assets = FakeAssets()
    private val shoots = FakeShoots()
    private val commentRepo = FakeComments()
    private val annotationRepo = FakeAnnotations()
    private val revisions = FakeRevisions()
    private val audit = RecordingAudit()
    private val limiter = SimpleLimiter(max = 3)
    private val comments = CommentService(commentRepo, assets, shoots, revisions, audit, CountingIds(), clock, limiter)
    private val annotations =
        AnnotationService(annotationRepo, assets, shoots, revisions, audit, CountingIds(), clock, limiter)
    private val shootId = ShootId("s1")
    private val org = OrgId("org-1")
    private val photo = AssetId("photo")
    private val clip = AssetId("clip")
    private val pending = AssetId("pending")

    private val han = Actor.Staff(Principal(testUser(Role.OWNER, id = "user-1", name = "Han Solo")))
    private val rey = Actor.Staff(Principal(testUser(Role.COLLABORATOR, id = "user-2", name = "Rey P.")))
    private val outsider = Actor.Staff(Principal(testUser(Role.OWNER, org = "org-2", id = "user-9")))

    private fun guest(
        id: String,
        name: String,
        role: ShareRole = ShareRole.CLIENT,
        tools: ReviewTools = ReviewTools(),
        shoot: ShootId = shootId,
    ) = Actor.Guest(GuestPrincipal(id, "share-1", shoot, org, name, role, tools, clock.now))

    private val lando = guest("g1", "Lando C.")
    private val leia = guest("g2", "Leia O.")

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

        fun put(
            id: AssetId,
            kind: AssetKind,
            state: AssetState = AssetState.READY,
            duration: Long? = null,
        ) = Asset(id, shootId, kind, "${id.value}.x", state, durationMs = duration, createdAt = clock.now).also {
            assets.create(it)
            revisions.create(firstRevisionOf(it, RevisionState.READY))
        }

        put(photo, AssetKind.PHOTO)
        put(clip, AssetKind.VIDEO, duration = 10_000)
        put(pending, AssetKind.PHOTO, AssetState.PROCESSING)
    }

    private fun say(
        actor: Actor,
        text: String = "Nice",
        asset: AssetId = photo,
    ) = comments.create(actor, asset, CommentInput(text, null, null))

    private fun fails(
        kind: FailureKind,
        code: String,
        block: () -> Unit,
    ) = assertThrows<AppException> { block() }.let {
        it.kind shouldBe kind
        it.code shouldBe code
    }

    private val pin = Shape(ShapeType.PIN, listOf(Point(0.2, 0.3)), "#FF0000")

    // ---- comments ----

    @Test
    fun `a comment keeps its author, time and revision, and is audited without its text`() {
        val c = say(han, "  Lovely light  ")
        c.body shouldBe "Lovely light"
        c.author.name shouldBe "Han Solo"
        c.author.kind shouldBe AuthorKind.USER
        c.author.isClient shouldBe false
        c.revision shouldBe 1
        c.resolved shouldBe false
        c.createdAt shouldBe clock.now
        audit.entries.single().action shouldBe "comment.created"
        audit.entries
            .single()
            .data.values
            .none { it.contains("Lovely") } shouldBe true
    }

    @Test
    fun `a guest comment is marked as a client comment only on a client link`() {
        say(lando).author.let {
            it.kind shouldBe AuthorKind.GUEST
            it.id shouldBe "g1"
            it.isClient shouldBe true
        }
        say(guest("g3", "Rey", ShareRole.COLLABORATOR)).author.isClient shouldBe false
    }

    @Test
    fun `comments are listed oldest first for the team and for guests`() {
        say(han, "one")
        clock.advance(Duration.ofSeconds(1))
        say(lando, "two")
        comments.list(han, photo).map { it.body } shouldBe listOf("one", "two")
        comments.list(leia, photo).map { it.body } shouldBe listOf("one", "two")
        comments.list(han, clip) shouldBe emptyList()
    }

    @Test
    fun `bad comments are refused with all errors at once`() {
        assertThrows<ValidationException> { say(han, " ") }.errors.single().code shouldBe "comment.body.required"
        assertThrows<ValidationException> { say(han, "x".repeat(4001)) }.errors.single().code shouldBe
            "comment.body.too_long"
        val e = assertThrows<ValidationException> { comments.create(han, photo, CommentInput("", 7, Timecode(1))) }
        e.errors.map { it.field to it.code } shouldBe
            listOf(
                "body" to "comment.body.required",
                "revision" to "revision.invalid",
                "timecode" to "timecode.not_video",
            )
        assertThrows<ValidationException> {
            comments.create(han, photo, CommentInput("x", 0, null))
        }.errors.single().field shouldBe
            "revision"
        commentRepo.rows.size shouldBe 0
    }

    @Test
    fun `a clip comment may carry a timecode`() {
        val c = comments.create(han, clip, CommentInput("Cut here", 1, Timecode(1500, 2500)))
        c.timecode shouldBe Timecode(1500, 2500)
        assertThrows<ValidationException> { comments.create(han, clip, CommentInput("late", null, Timecode(10_001))) }
            .errors
            .single()
            .code shouldBe "timecode.out_of_range"
    }

    @Test
    fun `only the author edits the text, and an edit is marked`() {
        val c = say(lando, "first")
        clock.advance(Duration.ofMinutes(1))
        val edited = comments.update(lando, c.id, CommentPatch(body = " second "))
        edited.body shouldBe "second"
        edited.editedAt shouldBe clock.now
        fails(
            FailureKind.FORBIDDEN,
            "comment.not_author",
        ) { comments.update(leia, c.id, CommentPatch(body = "mine now")) }
        fails(
            FailureKind.FORBIDDEN,
            "comment.not_author",
        ) { comments.update(han, c.id, CommentPatch(body = "mine now")) }
        // the same text again changes nothing
        comments.update(lando, c.id, CommentPatch(body = "second")).editedAt shouldBe edited.editedAt
        assertThrows<ValidationException> {
            comments.update(lando, c.id, CommentPatch(body = " "))
        }.errors.single().code shouldBe
            "comment.body.required"
        assertThrows<ValidationException> { comments.update(lando, c.id, CommentPatch()) }.errors.single().code shouldBe
            "comment.update.empty"
    }

    @Test
    fun `the author and the team resolve, other guests do not`() {
        val c = say(lando)
        comments.update(han, c.id, CommentPatch(resolved = true)).resolved shouldBe true
        comments.update(rey, c.id, CommentPatch(resolved = false)).resolved shouldBe false
        comments.update(lando, c.id, CommentPatch(resolved = true)).resolved shouldBe true
        fails(
            FailureKind.FORBIDDEN,
            "comment.not_author",
        ) { comments.update(leia, c.id, CommentPatch(resolved = false)) }
        audit.entries.map { it.action } shouldBe
            listOf("comment.created", "comment.resolved", "comment.reopened", "comment.resolved")
        comments.update(han, c.id, CommentPatch(resolved = true)).resolved shouldBe true
        audit.entries.size shouldBe 4 // resolving twice writes nothing
    }

    @Test
    fun `the author and the team delete, other guests do not`() {
        val a = say(lando)
        val b = say(lando)
        val c = say(han)
        fails(FailureKind.FORBIDDEN, "comment.not_author") { comments.delete(leia, a.id) }
        comments.delete(lando, a.id)
        comments.delete(han, b.id)
        fails(FailureKind.FORBIDDEN, "comment.not_author") { comments.delete(lando, c.id) }
        comments.delete(rey, c.id)
        commentRepo.rows.size shouldBe 0
        fails(FailureKind.NOT_FOUND, "comment.not_found") { comments.delete(han, a.id) }
        audit.entries.count { it.action == "comment.deleted" } shouldBe 3
    }

    @Test
    fun `nobody reaches comments of another organization, another shoot or an unfinished asset`() {
        val c = say(han)
        fails(FailureKind.NOT_FOUND, "asset.not_found") { comments.list(outsider, photo) }
        fails(
            FailureKind.NOT_FOUND,
            "comment.not_found",
        ) { comments.update(outsider, c.id, CommentPatch(resolved = true)) }
        fails(FailureKind.NOT_FOUND, "comment.not_found") { comments.delete(outsider, c.id) }
        val elsewhere = guest("g5", "Boba", shoot = ShootId("other"))
        fails(FailureKind.NOT_FOUND, "asset.not_found") { comments.list(elsewhere, photo) }
        fails(FailureKind.NOT_FOUND, "comment.not_found") { comments.delete(elsewhere, c.id) }
        fails(FailureKind.NOT_FOUND, "asset.not_found") { say(lando, "x", pending) }
        say(han, "x", pending) // staff may comment on files that are still processing
        fails(
            FailureKind.NOT_FOUND,
            "comment.not_found",
        ) { comments.update(han, "missing", CommentPatch(resolved = true)) }
    }

    @Test
    fun `a guest needs the comments tool`() {
        val off = guest("g7", "Boba", tools = ReviewTools(comments = false))
        fails(FailureKind.FORBIDDEN, "share.tool_disabled") { comments.list(off, photo) }
        fails(FailureKind.FORBIDDEN, "share.tool_disabled") { say(off) }
        val c = say(han)
        fails(
            FailureKind.FORBIDDEN,
            "share.tool_disabled",
        ) { comments.update(off, c.id, CommentPatch(resolved = true)) }
        fails(FailureKind.FORBIDDEN, "share.tool_disabled") { comments.delete(off, c.id) }
    }

    @Test
    fun `guests are limited, the team is not, and an asset holds a bounded number`() {
        repeat(3) { say(lando) }
        fails(FailureKind.TOO_MANY_REQUESTS, "comment.too_many") { say(lando) }
        say(leia) // another guest has their own allowance
        repeat(10) { say(han) }
        val busy = AssetId("busy")
        assets.create(Asset(busy, shootId, AssetKind.PHOTO, "busy.jpg", AssetState.READY, createdAt = clock.now))
        val author = say(han).author
        repeat(app.shootbox.domain.CommentRules.MAX_COMMENTS_PER_ASSET) {
            commentRepo.create(app.shootbox.domain.Comment("c$it", busy, 1, author, "x", null, false, clock.now))
        }
        fails(FailureKind.CONFLICT, "comment.limit_reached") { say(han, "one too many", busy) }
    }

    // ---- annotations ----

    @Test
    fun `an annotation keeps its shape, note and author`() {
        val a = annotations.create(lando, photo, AnnotationInput(pin, " remove this ", null, null))
        a.shape shouldBe pin
        a.note shouldBe "remove this"
        a.author.name shouldBe "Lando C."
        a.author.isClient shouldBe true
        a.revision shouldBe 1
        annotations.list(han, photo).single().id shouldBe a.id
        annotations.list(leia, photo).single().id shouldBe a.id
        audit.entries.single().action shouldBe "annotation.created"
        annotations.create(han, photo, AnnotationInput(pin, "  ", null, null)).note shouldBe null
    }

    @Test
    fun `the caller is told which drawings are their own`() {
        val a = annotations.create(lando, photo, AnnotationInput(pin, null, null, null))
        val b = annotations.create(han, photo, AnnotationInput(pin, null, null, null))
        val all = annotations.list(han, photo)
        annotations.authoredBy(lando, photo, all) shouldBe setOf(a.id)
        annotations.authoredBy(leia, photo, all) shouldBe emptySet()
        annotations.authoredBy(han, photo, all) shouldBe setOf(b.id)
        // another member of the team did not draw it
        annotations.authoredBy(rey, photo, all) shouldBe emptySet()
    }

    @Test
    fun `an annotation on a clip may carry a timecode and bad shapes are refused`() {
        annotations.create(han, clip, AnnotationInput(pin, null, null, Timecode(500))).timecode shouldBe Timecode(500)
        val bad = Shape(ShapeType.RECT, listOf(Point(0.1, 0.1), Point(1.5, 0.2)), "red")
        val e =
            assertThrows<ValidationException> {
                annotations.create(han, photo, AnnotationInput(bad, "x".repeat(1001), 3, Timecode(1)))
            }
        e.errors.map { it.code } shouldBe
            listOf(
                "annotation.points.range",
                "annotation.color.invalid",
                "annotation.note.too_long",
                "revision.invalid",
                "timecode.not_video",
            )
        annotationRepo.rows.size shouldBe 1
    }

    @Test
    fun `the author and the team delete annotations and guests need the tool`() {
        val a = annotations.create(lando, photo, AnnotationInput(pin, null, null, null))
        fails(FailureKind.FORBIDDEN, "annotation.not_author") { annotations.delete(leia, a.id) }
        annotations.delete(lando, a.id)
        fails(FailureKind.NOT_FOUND, "annotation.not_found") { annotations.delete(lando, a.id) }
        val b = annotations.create(han, photo, AnnotationInput(pin, null, null, null))
        fails(FailureKind.FORBIDDEN, "annotation.not_author") { annotations.delete(lando, b.id) }
        fails(FailureKind.NOT_FOUND, "annotation.not_found") { annotations.delete(outsider, b.id) }
        annotations.delete(rey, b.id)
        val off = guest("g7", "Boba", tools = ReviewTools(annotations = false))
        fails(FailureKind.FORBIDDEN, "share.tool_disabled") { annotations.list(off, photo) }
        fails(FailureKind.FORBIDDEN, "share.tool_disabled") {
            annotations.create(off, photo, AnnotationInput(pin, null, null, null))
        }
        audit.entries.map { it.action } shouldBe
            listOf("annotation.created", "annotation.deleted", "annotation.created", "annotation.deleted")
    }
}
