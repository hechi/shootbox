// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.OrgId
import app.shootbox.domain.Policy
import app.shootbox.domain.ReviewTools
import app.shootbox.domain.ReviewToolsPatch
import app.shootbox.domain.Shoot
import app.shootbox.domain.ShootId
import app.shootbox.domain.ShootMode
import app.shootbox.domain.ShootStatus
import app.shootbox.domain.merge
import java.time.Clock
import java.time.temporal.ChronoUnit

data class NewShoot(
    val name: String,
    val clientName: String?,
    val mode: ShootMode,
    val tools: ReviewToolsPatch?,
    val tags: List<String>,
)

/** Fields that are null stay as they are. */
data class ShootChanges(
    val name: String? = null,
    val clientName: String? = null,
    val mode: ShootMode? = null,
    val status: ShootStatus? = null,
    val coverAssetId: String? = null,
    val tools: ReviewToolsPatch? = null,
    val tags: List<String>? = null,
)

class ShootService(
    private val shoots: ShootRepository,
    private val audit: AuditLog,
    private val ids: IdGenerator,
    private val clock: Clock,
    private val storage: ObjectStorage? = null,
    private val presence: Presence? = null,
) {
    private fun withPresence(
        orgId: OrgId,
        views: List<ShootView>,
    ): List<ShootView> {
        val live = presence?.liveShoots(orgId, views.map { it.shoot.id }) ?: return views
        return views.map { v -> if (v.shoot.id in live) v.copy(stats = v.stats.copy(live = true)) else v }
    }

    private fun record(
        p: Principal,
        shootId: ShootId?,
        action: String,
        data: Map<String, String> = emptyMap(),
    ) = audit.record(
        AuditEntry(
            ids.newId(),
            p.user.orgId,
            shootId,
            p.actor,
            action,
            data,
            clock.instant().truncatedTo(ChronoUnit.MILLIS),
        ),
    )

    fun create(
        p: Principal,
        input: NewShoot,
    ): ShootView {
        if (!Policy.canManageShoots(p.user.role) || p.isShootRestricted) forbidden()
        val now = clock.instant().truncatedTo(ChronoUnit.MILLIS)
        val shoot =
            Shoot(
                id = ShootId(ids.newId()),
                orgId = p.user.orgId,
                name = Shoot.cleanName(input.name),
                clientName = Shoot.cleanClient(input.clientName),
                mode = input.mode,
                status = ShootStatus.DRAFT,
                tools = ReviewTools().merge(input.tools),
                tags = Shoot.cleanTags(input.tags),
                createdAt = now,
                updatedAt = now,
            )
        shoots.create(shoot)
        record(p, shoot.id, "shoot.created", mapOf("name" to shoot.name))
        return ShootView(shoot, 0)
    }

    fun list(
        p: Principal,
        filter: ShootFilter,
        after: PageKey?,
        limit: Int,
    ): Page<ShootView> {
        if (!Policy.canViewShoots(p.user.role)) forbidden()
        val scoped = if (p.isShootRestricted) filter.copy(ids = p.shootIds!!.map { it.value }.toSet()) else filter
        val page = shoots.list(p.user.orgId, scoped, after, limit.coerceIn(1, MAX_LIMIT))
        return page.copy(items = withPresence(p.user.orgId, page.items))
    }

    /** Numbers for the filters of the list. They do not depend on the filters that are set. */
    fun counts(p: Principal): ShootCounts {
        if (!Policy.canViewShoots(p.user.role)) forbidden()
        return shoots.counts(p.user.orgId, if (p.isShootRestricted) p.shootIds!!.map { it.value }.toSet() else null)
    }

    fun get(
        p: Principal,
        id: ShootId,
    ): ShootView {
        if (!Policy.canViewShoots(p.user.role)) forbidden()
        if (!p.allowsShoot(id)) notFound("shoot.not_found")
        val view = shoots.find(p.user.orgId, id) ?: notFound("shoot.not_found")
        return withPresence(p.user.orgId, listOf(view)).single()
    }

    fun update(
        p: Principal,
        id: ShootId,
        c: ShootChanges,
    ): ShootView {
        if (!Policy.canManageShoots(p.user.role)) forbidden()
        if (!p.allowsShoot(id)) notFound("shoot.not_found")
        val current = shoots.find(p.user.orgId, id) ?: notFound("shoot.not_found")
        requireMayChangeStatus(p, current.shoot.status, c.status)
        val next =
            current.shoot.copy(
                name = c.name?.let(Shoot::cleanName) ?: current.shoot.name,
                clientName = if (c.clientName != null) Shoot.cleanClient(c.clientName) else current.shoot.clientName,
                mode = c.mode ?: current.shoot.mode,
                status = c.status ?: current.shoot.status,
                coverAssetId = c.coverAssetId ?: current.shoot.coverAssetId,
                tools = current.shoot.tools.merge(c.tools),
                tags = c.tags?.let(Shoot::cleanTags) ?: current.shoot.tags,
                updatedAt = clock.instant().truncatedTo(ChronoUnit.MILLIS),
            )
        if (next.copy(updatedAt = current.shoot.updatedAt) == current.shoot) return current
        shoots.update(next)
        record(p, id, "shoot.updated", changedFields(current.shoot, next))
        return ShootView(next, current.assetCount)
    }

    /** Archiving a shoot and bringing it back are the same decision. */
    private fun requireMayChangeStatus(
        p: Principal,
        from: ShootStatus,
        to: ShootStatus?,
    ) {
        val leavesArchive = from == ShootStatus.ARCHIVED && to != null && to != ShootStatus.ARCHIVED
        if ((to == ShootStatus.ARCHIVED || leavesArchive) && !Policy.canArchiveShoots(p.user.role)) forbidden()
    }

    fun archive(
        p: Principal,
        id: ShootId,
        purge: Boolean,
    ) {
        if (!p.allowsShoot(id)) notFound("shoot.not_found")
        val current = shoots.find(p.user.orgId, id) ?: notFound("shoot.not_found")
        if (purge) {
            if (!Policy.canPurgeShoots(p.user.role)) forbidden()
            shoots.purge(p.user.orgId, id)
            storage?.let {
                it.deletePrefix("originals/${id.value}")
                it.deletePrefix("renditions/${id.value}")
            }
            record(p, null, "shoot.purged", mapOf("shootId" to id.value, "name" to current.shoot.name))
        } else {
            if (!Policy.canArchiveShoots(p.user.role)) forbidden()
            if (current.shoot.status == ShootStatus.ARCHIVED) return
            shoots.update(
                current.shoot.copy(
                    status = ShootStatus.ARCHIVED,
                    updatedAt = clock.instant().truncatedTo(ChronoUnit.MILLIS),
                ),
            )
            record(p, id, "shoot.archived")
        }
    }

    private fun changedFields(
        a: Shoot,
        b: Shoot,
    ): Map<String, String> =
        buildMap {
            if (a.name != b.name) put("name", b.name)
            if (a.clientName != b.clientName) put("clientName", b.clientName.orEmpty())
            if (a.mode != b.mode) put("mode", b.mode.name.lowercase())
            if (a.status != b.status) put("status", b.status.name.lowercase())
            if (a.tools != b.tools) put("tools", "changed")
            if (a.tags != b.tags) put("tags", b.tags.joinToString(","))
        }

    companion object {
        const val MAX_LIMIT = 200
    }
}
