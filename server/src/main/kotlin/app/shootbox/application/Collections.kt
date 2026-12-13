// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.AssetId
import app.shootbox.domain.AssetKind
import app.shootbox.domain.OrgId
import app.shootbox.domain.Policy
import app.shootbox.domain.ShootId
import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit

/** A named set of photos picked from different shoots. */
data class PhotoCollection(
    val id: String,
    val orgId: OrgId,
    val name: String,
    val createdBy: String,
    val createdAt: Instant,
    val updatedAt: Instant,
)

data class CollectionSummary(
    val collection: PhotoCollection,
    val photoCount: Int,
    val shootCount: Int,
    /** The newest photos that are ready. */
    val coverAssetIds: List<AssetId>,
)

data class CollectionPhoto(
    val assetId: AssetId,
    val filename: String,
    val kind: AssetKind,
    val shootId: ShootId,
    val shootName: String,
    val addedAt: Instant,
)

data class CollectionPhotoKey(
    val addedAt: Instant,
    val assetId: String,
)

/** A file of a collection ZIP: the proofing version of a photo or clip that is ready. */
data class ProofFile(
    val filename: String,
    val kind: AssetKind,
    val key: String,
)

interface CollectionRepository {
    fun create(collection: PhotoCollection)

    fun find(
        orgId: OrgId,
        id: String,
    ): PhotoCollection?

    /** A name is taken when another collection of the organization has it, whatever the case. */
    fun nameTaken(
        orgId: OrgId,
        name: String,
        exceptId: String? = null,
    ): Boolean

    fun rename(collection: PhotoCollection)

    /** Takes the collection and its items away. The files stay. */
    fun delete(
        orgId: OrgId,
        id: String,
    )

    /** Most recently changed first. */
    fun list(orgId: OrgId): List<CollectionSummary>

    fun summary(
        orgId: OrgId,
        id: String,
    ): CollectionSummary?
}

interface CollectionItemRepository {
    /** Most recently added first. */
    fun photos(
        id: String,
        after: CollectionPhotoKey?,
        limit: Int,
    ): List<CollectionPhoto>

    /** Of [assetIds], the ones that are files of the organization. */
    fun existing(
        orgId: OrgId,
        assetIds: Collection<String>,
    ): Set<String>

    /** Adds the files that are not in the collection yet, and returns how many. Touches the collection. */
    fun addPhotos(
        id: String,
        assetIds: Collection<String>,
        at: Instant,
    ): Int

    fun removePhoto(
        id: String,
        assetId: String,
        at: Instant,
    ): Boolean

    fun containing(
        orgId: OrgId,
        assetId: String,
    ): List<PhotoCollection>

    /** The proofing files of the collection, newest added first. */
    fun proofFiles(id: String): List<ProofFile>
}

/** The collection of a ZIP: its name and what goes in it. */
data class CollectionArchive(
    val name: String,
    val entries: List<ArchiveEntry>,
)

data class CollectionPage(
    val items: List<CollectionPhoto>,
    val next: CollectionPhotoKey?,
)

/**
 * Collections belong to the organization and are for team members who see every shoot. A collaborator who is on
 * single shoots has none, since the files come from other shoots.
 */
class CollectionService(
    private val collections: CollectionRepository,
    private val items: CollectionItemRepository,
    private val audit: AuditLog,
    private val ids: IdGenerator,
    private val clock: Clock,
) {
    private fun now() = clock.instant().truncatedTo(ChronoUnit.MILLIS)

    private fun team(p: Principal): OrgId {
        if (!Policy.canViewShoots(p.user.role) || p.isShootRestricted) forbidden()
        return p.user.orgId
    }

    private fun cleanName(raw: String?): String {
        val name = raw?.trim().orEmpty()
        if (name.isEmpty() || name.length > MAX_NAME || name.any { it.isISOControl() }) {
            invalidField("name", "collection.name.invalid")
        }
        return name
    }

    private fun record(
        p: Principal,
        action: String,
        data: Map<String, String>,
    ) = audit.record(
        AuditEntry(ids.newId(), p.user.orgId, null, p.actor, action, data, now(), p.user.id.value, ActorKind.TEAM),
    )

    fun list(p: Principal): List<CollectionSummary> = collections.list(team(p))

    fun get(
        p: Principal,
        id: String,
    ): CollectionSummary = collections.summary(team(p), id) ?: notFound("collection.not_found")

    fun create(
        p: Principal,
        rawName: String?,
    ): CollectionSummary {
        val org = team(p)
        val name = cleanName(rawName)
        if (collections.nameTaken(org, name)) conflict("collection.name_taken")
        val at = now()
        val c = PhotoCollection(ids.newId(), org, name, p.user.id.value, at, at)
        collections.create(c)
        record(p, "collection.created", mapOf("collection" to c.id, "name" to name))
        return CollectionSummary(c, 0, 0, emptyList())
    }

    fun rename(
        p: Principal,
        id: String,
        rawName: String?,
    ): CollectionSummary {
        val org = team(p)
        val current = collections.find(org, id) ?: notFound("collection.not_found")
        val name = cleanName(rawName)
        if (collections.nameTaken(org, name, exceptId = id)) conflict("collection.name_taken")
        if (name != current.name) {
            collections.rename(current.copy(name = name, updatedAt = now()))
            record(p, "collection.renamed", mapOf("collection" to id, "name" to name))
        }
        return collections.summary(org, id) ?: notFound("collection.not_found")
    }

    fun delete(
        p: Principal,
        id: String,
    ) {
        val org = team(p)
        val current = collections.find(org, id) ?: notFound("collection.not_found")
        collections.delete(org, id)
        record(p, "collection.deleted", mapOf("collection" to id, "name" to current.name))
    }

    fun photos(
        p: Principal,
        id: String,
        after: CollectionPhotoKey?,
        limit: Int,
    ): CollectionPage {
        val org = team(p)
        collections.find(org, id) ?: notFound("collection.not_found")
        val max = limit.coerceIn(1, MAX_PAGE)
        val rows = items.photos(id, after, max + 1)
        val shown = rows.take(max)
        val next = if (rows.size > max) shown.last().let { CollectionPhotoKey(it.addedAt, it.assetId.value) } else null
        return CollectionPage(shown, next)
    }

    fun add(
        p: Principal,
        id: String,
        assetIds: List<String>,
    ): Int {
        val org = team(p)
        collections.find(org, id) ?: notFound("collection.not_found")
        val wanted = assetIds.distinct()
        if (wanted.isEmpty() || wanted.size > MAX_ADD) invalidField("assetIds", "collection.assets.invalid")
        if (items.existing(org, wanted).size != wanted.size) notFound("asset.not_found")
        val added = items.addPhotos(id, wanted, now())
        if (added > 0) record(p, "collection.photos_added", mapOf("collection" to id, "count" to added.toString()))
        return added
    }

    fun remove(
        p: Principal,
        id: String,
        assetId: String,
    ) {
        val org = team(p)
        collections.find(org, id) ?: notFound("collection.not_found")
        if (items.removePhoto(id, assetId, now())) {
            record(p, "collection.photo_removed", mapOf("collection" to id, "asset" to assetId))
        }
    }

    fun containing(
        p: Principal,
        assetId: String,
    ): List<PhotoCollection> = items.containing(team(p), assetId)

    /** The proofing files for one ZIP. Writing the audit entry records who asked for them. */
    fun archive(
        p: Principal,
        id: String,
    ): CollectionArchive {
        val org = team(p)
        val c = collections.find(org, id) ?: notFound("collection.not_found")
        val names = mutableSetOf<String>()
        val entries =
            items.proofFiles(id).map {
                val base = it.filename.substringBeforeLast('.', it.filename)
                val ext = if (it.kind == AssetKind.VIDEO) "mp4" else "jpg"
                ArchiveEntry(uniqueName("$base.$ext", names), it.key)
            }
        if (entries.isEmpty()) notFound("collection.no_files")
        record(p, "collection.downloaded", mapOf("collection" to id, "files" to entries.size.toString()))
        return CollectionArchive(c.name, entries)
    }

    companion object {
        const val MAX_NAME = 100
        const val MAX_PAGE = 200
        const val MAX_ADD = 100
    }
}
