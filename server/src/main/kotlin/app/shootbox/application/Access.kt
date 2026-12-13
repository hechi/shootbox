// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.Asset
import app.shootbox.domain.AssetId
import app.shootbox.domain.AssetState
import app.shootbox.domain.Author
import app.shootbox.domain.AuthorKind
import app.shootbox.domain.OrgId
import app.shootbox.domain.Policy
import app.shootbox.domain.ReviewTools
import app.shootbox.domain.ShareRole
import app.shootbox.domain.ShootId
import app.shootbox.domain.TEAM_ACTOR

/** Somebody with a share link, for the length of a request. [tools] are what the link and the shoot both allow. */
data class GuestPrincipal(
    val sessionId: String,
    val shareId: String,
    val shootId: ShootId,
    val orgId: OrgId,
    val displayName: String,
    val role: ShareRole,
    val tools: ReviewTools,
    /** When the session started. Guests only get news from after that. */
    val since: java.time.Instant,
    /** Who the marks and comments belong to: the account of a claimed session, else the session. */
    val actorId: String = sessionId,
    /** The account of a client that claimed this session. */
    val accountId: String? = null,
)

/** Who is asking: a signed-in user (session or API key) or a guest with a link. */
sealed interface Actor {
    data class Staff(
        val principal: Principal,
    ) : Actor

    data class Guest(
        val guest: GuestPrincipal,
    ) : Actor
}

/** What a use case needs to know once the actor may see a shoot. */
data class Access(
    val orgId: OrgId,
    /** The name written to the audit log. */
    val name: String,
    /** Whose review marks this actor reads and writes. Staff share [TEAM_ACTOR]. A guest has their own. */
    val reviewActor: String,
    val guest: GuestPrincipal?,
    /** Who texts written by this actor belong to. */
    val author: Author,
)

/** The one place that decides whether an actor may see a shoot or an asset. */
class AccessGate(
    private val assets: AssetRepository,
    private val shoots: ShootRepository,
) {
    fun shoot(
        actor: Actor,
        shootId: ShootId,
    ): Access =
        when (actor) {
            is Actor.Staff -> {
                val p = actor.principal
                if (!Policy.canViewShoots(p.user.role)) forbidden()
                if (!p.allowsShoot(shootId)) notFound("shoot.not_found")
                shoots.find(p.user.orgId, shootId) ?: notFound("shoot.not_found")
                Access(p.user.orgId, p.actor, TEAM_ACTOR, null, userAuthor(p))
            }
            is Actor.Guest -> {
                val g = actor.guest
                if (g.shootId != shootId) notFound("shoot.not_found")
                Access(g.orgId, g.displayName, g.actorId, g, guestAuthor(g))
            }
        }

    /** A guest only sees assets that are ready. */
    fun asset(
        actor: Actor,
        id: AssetId,
    ): Pair<Asset, Access> =
        when (actor) {
            is Actor.Staff -> {
                val p = actor.principal
                if (!Policy.canViewShoots(p.user.role)) forbidden()
                val a = assets.findForOrg(p.user.orgId, id) ?: notFound("asset.not_found")
                if (!p.allowsShoot(a.shootId)) notFound("asset.not_found")
                a to Access(p.user.orgId, p.actor, TEAM_ACTOR, null, userAuthor(p))
            }
            is Actor.Guest -> {
                val g = actor.guest
                val a = assets.findById(id)?.takeIf { it.shootId == g.shootId && it.state == AssetState.READY }
                a?.let { it to Access(g.orgId, g.displayName, g.actorId, g, guestAuthor(g)) }
                    ?: notFound("asset.not_found")
            }
        }
}

private fun userAuthor(p: Principal) = Author(AuthorKind.USER, p.user.id.value, p.actor, isClient = false)

private fun guestAuthor(g: GuestPrincipal) =
    Author(
        AuthorKind.GUEST,
        g.actorId,
        g.displayName,
        g.role == ShareRole.CLIENT,
    )

fun staffAccess(p: Principal) = Access(p.user.orgId, p.actor, TEAM_ACTOR, null, userAuthor(p))

/** An audit entry for something this actor did. It records who, so the activity feed can tell people apart. */
fun Access.entry(
    ids: IdGenerator,
    shootId: ShootId,
    assetId: AssetId?,
    action: String,
    data: Map<String, String>,
    at: java.time.Instant,
) = AuditEntry(
    ids.newId(),
    orgId,
    shootId,
    name,
    action,
    data,
    at,
    author.id,
    if (author.isClient) ActorKind.CLIENT else ActorKind.TEAM,
    assetId?.value,
)
