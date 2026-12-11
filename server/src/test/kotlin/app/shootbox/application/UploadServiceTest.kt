// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.Asset
import app.shootbox.domain.AssetKind
import app.shootbox.domain.AssetState
import app.shootbox.domain.OrgId
import app.shootbox.domain.Role
import app.shootbox.domain.Shoot
import app.shootbox.domain.ShootId
import app.shootbox.domain.ShootMode
import app.shootbox.domain.ShootStatus
import app.shootbox.domain.ValidationException
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class UploadServiceTest {
    private val assets = FakeAssets()
    private val uploads = FakeUploads()
    private val shoots = FakeShoots()
    private val storage = InMemoryStorage()
    private val audit = RecordingAudit()
    private val clock = MutableClock()
    private val processed = mutableListOf<Asset>()
    private val limits = UploadLimits(maxFileBytes = 10_000, partSize = 100)
    private val service =
        UploadService(assets, uploads, shoots, storage, audit, CountingIds(), clock, { processed += it }, limits)
    private val owner = Principal(testUser(Role.OWNER))
    private val shootId = ShootId("shoot-1")
    private val jpeg =
        byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(246) { it.toByte() }

    init {
        shoots.create(
            Shoot(
                shootId,
                OrgId("org-1"),
                "S",
                null,
                ShootMode.COLLABORATION,
                ShootStatus.DRAFT,
                null,
                createdAt = clock.now,
                updatedAt = clock.now,
            ),
        )
        assets.shootOrg[shootId] = OrgId("org-1")
    }

    private fun init(
        name: String? = "IMG_1.jpg",
        size: Long? = jpeg.size.toLong(),
        type: String? = "image/jpeg",
        sha: String? = null,
        p: Principal = owner,
    ) = service.initiate(p, shootId, UploadInit(name, size, type, sha))

    private fun send(
        u: Upload,
        data: ByteArray,
    ) {
        data.toList().chunked(u.partSize.toInt()).forEachIndexed {
            i,
            c,
            ->
            service.putPart(owner, u.id, i + 1, c.toByteArray().inputStream())
        }
    }

    private fun kind(block: () -> Unit) = shouldThrow<AppException> { block() }

    @Test
    fun `initiate creates an uploading asset and an open upload`() {
        val v = init()
        v.upload.partSize shouldBe 100
        v.receivedParts shouldBe emptyList()
        assets.rows.values
            .single()
            .state shouldBe AssetState.UPLOADING
        audit.entries.single().action shouldBe "asset.upload_started"
    }

    @Test
    fun `initiate validates its input`() {
        fun codes(block: () -> Unit) = shouldThrow<ValidationException> { block() }.errors.map { it.code }.toSet()
        codes { init(name = "../") } shouldBe setOf("upload.filename.invalid")
        codes { init(size = 0) } shouldBe setOf("upload.size.invalid")
        codes { init(size = 10_001) } shouldBe setOf("upload.size.too_large")
        codes { init(type = " ") } shouldBe setOf("upload.content_type.required")
        codes { init(sha = "nothex") } shouldBe setOf("upload.sha256.invalid")
        assets.rows.size shouldBe 0
    }

    @Test
    fun `an unsupported declared type is 415 but raw files may come as octet-stream`() {
        kind { init(type = "application/x-msdownload", name = "a.exe") }.kind shouldBe FailureKind.UNSUPPORTED_MEDIA
        kind { init(type = "text/html", name = "a.jpg") }.kind shouldBe FailureKind.UNSUPPORTED_MEDIA
        init(type = "application/octet-stream", name = "IMG_1.CR2")
    }

    @Test
    fun `only owners, admins and collaborators upload, and only to their own shoots`() {
        kind { init(p = Principal(testUser(Role.CLIENT, id = "c"))) }.kind shouldBe FailureKind.FORBIDDEN
        kind { init(p = Principal(testUser(Role.OWNER, org = "org-2", id = "o2"))) }.kind shouldBe FailureKind.NOT_FOUND
        init(p = Principal(testUser(Role.COLLABORATOR, id = "col")))
    }

    @Test
    fun `parts can arrive in any order and be re-sent, and status lists them for resuming`() {
        val u = init().upload
        service.putPart(owner, u.id, 3, jpeg.copyOfRange(200, 250).inputStream())
        service.putPart(owner, u.id, 1, jpeg.copyOfRange(0, 100).inputStream())
        service.putPart(owner, u.id, 1, jpeg.copyOfRange(0, 100).inputStream())
        service.status(owner, u.id).receivedParts.sorted() shouldContainExactly listOf(1, 3)
    }

    @Test
    fun `part number and size are checked`() {
        val u = init().upload
        shouldThrow<ValidationException> { service.putPart(owner, u.id, 0, ByteArray(100).inputStream()) }
        shouldThrow<ValidationException> { service.putPart(owner, u.id, 4, ByteArray(10).inputStream()) }
        kind { service.putPart(owner, u.id, 1, ByteArray(101).inputStream()) }.kind shouldBe
            FailureKind.PAYLOAD_TOO_LARGE
        shouldThrow<ValidationException> {
            service.putPart(owner, u.id, 1, ByteArray(99).inputStream())
        } // not the last part, must be full
        shouldThrow<ValidationException> {
            service.putPart(owner, u.id, 3, ByteArray(49).inputStream())
        } // last part must be exact
        storage.files.keys.none { it.startsWith("uploads/") } shouldBe true
    }

    @Test
    fun `complete stores the original, sniffs the type and hands the asset to processing`() {
        val u = init().upload
        send(u, jpeg)
        val a = service.complete(owner, u.id)
        a.state shouldBe AssetState.PROCESSING
        a.kind shouldBe AssetKind.PHOTO
        a.mimeType shouldBe "image/jpeg"
        a.size shouldBe 250
        a.originalKey shouldBe "originals/shoot-1/${a.id.value}/1"
        storage.files.getValue(a.originalKey!!).contentEquals(jpeg) shouldBe true
        storage.files.keys.none { it.startsWith("uploads/") } shouldBe true
        uploads.rows.getValue(u.id).state shouldBe UploadState.COMPLETED
        processed.single().id shouldBe a.id
        audit.entries.last().action shouldBe "asset.uploaded"
    }

    @Test
    fun `complete refuses missing parts and keeps the upload open`() {
        val u = init().upload
        service.putPart(owner, u.id, 1, jpeg.copyOfRange(0, 100).inputStream())
        kind { service.complete(owner, u.id) }.code shouldBe "upload.incomplete"
        uploads.rows.getValue(u.id).state shouldBe UploadState.OPEN
        send(u, jpeg)
        service.complete(owner, u.id)
    }

    @Test
    fun `content that is not an allowed type is refused and removed, whatever the name says`() {
        val html = "<html><script>alert(1)</script></html>".toByteArray().let { it + ByteArray(250 - it.size) }
        val u = init(name = "photo.jpg", type = "image/jpeg").upload
        send(u, html)
        kind { service.complete(owner, u.id) }.kind shouldBe FailureKind.UNSUPPORTED_MEDIA
        assets.rows.size shouldBe 0
        storage.files.size shouldBe 0
        uploads.rows.getValue(u.id).state shouldBe UploadState.ABORTED
    }

    @Test
    fun `a video declared as a photo is a type mismatch`() {
        val mp4 =
            ByteArray(250).also {
                "ftyp".toByteArray().copyInto(it, 4)
                "isom".toByteArray().copyInto(it, 8)
            }
        val u = init(name = "x.jpg", type = "image/jpeg", size = 250).upload
        send(u, mp4)
        kind { service.complete(owner, u.id) }.code shouldBe "upload.type_mismatch"
    }

    @Test
    fun `a wrong checksum is refused`() {
        val u = init(sha = "0".repeat(64)).upload
        send(u, jpeg)
        kind { service.complete(owner, u.id) }.code shouldBe "upload.checksum_mismatch"
        assets.rows.size shouldBe 0
    }

    @Test
    fun `a right checksum is accepted`() {
        val sha =
            java.security.MessageDigest
                .getInstance("SHA-256")
                .digest(jpeg)
                .joinToString("") { "%02x".format(it) }
        val u = init(sha = sha.uppercase()).upload
        send(u, jpeg)
        service.complete(owner, u.id).sha256 shouldBe sha
    }

    @Test
    fun `a finished upload cannot take more parts or complete again`() {
        val u = init().upload
        send(u, jpeg)
        service.complete(owner, u.id)
        kind { service.complete(owner, u.id) }.kind shouldBe FailureKind.CONFLICT
        kind { service.putPart(owner, u.id, 1, ByteArray(100).inputStream()) }.code shouldBe "upload.not_open"
    }

    @Test
    fun `unknown upload is not found`() {
        kind { service.status(owner, "nope") }.kind shouldBe FailureKind.NOT_FOUND
    }
}
