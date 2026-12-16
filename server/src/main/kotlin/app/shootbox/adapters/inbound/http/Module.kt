// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import app.shootbox.application.ActivityService
import app.shootbox.application.AnnotationService
import app.shootbox.application.ApiKeyService
import app.shootbox.application.AssetService
import app.shootbox.application.AuthService
import app.shootbox.application.BrandingService
import app.shootbox.application.CheckHealth
import app.shootbox.application.CollectionService
import app.shootbox.application.CommentService
import app.shootbox.application.GuestAccountService
import app.shootbox.application.GuestService
import app.shootbox.application.InboxService
import app.shootbox.application.InvitationService
import app.shootbox.application.LiveService
import app.shootbox.application.MediaAccess
import app.shootbox.application.MembershipService
import app.shootbox.application.ObjectStorage
import app.shootbox.application.ReviewService
import app.shootbox.application.RevisionService
import app.shootbox.application.ShareService
import app.shootbox.application.ShootLookService
import app.shootbox.application.ShootService
import app.shootbox.application.StorageUsageService
import app.shootbox.application.TeamInvitationService
import app.shootbox.application.TeamService
import app.shootbox.application.UploadService
import app.shootbox.application.UserAppearanceService
import app.shootbox.application.ViewerService
import app.shootbox.domain.OrgId
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.response.header
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import kotlinx.serialization.json.Json

val apiJson =
    Json {
        explicitNulls = false
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

/** Everything the HTTP adapter calls. Built once in the composition root. */
class Dependencies(
    val health: CheckHealth,
    val auth: AuthService,
    val shoots: ShootService,
    val apiKeys: ApiKeyService,
    val uploads: UploadService,
    val assets: AssetService,
    val media: MediaAccess,
    val reviews: ReviewService,
    val comments: CommentService,
    val annotations: AnnotationService,
    val revisions: RevisionService,
    val activity: ActivityService,
    val inbox: InboxService,
    val collections: CollectionService,
    val live: LiveService,
    val viewers: ViewerService,
    val storageUsage: StorageUsageService,
    val shares: ShareService,
    val guests: GuestService,
    val guestAccounts: GuestAccountService,
    val members: MembershipService,
    val invitations: InvitationService,
    val team: TeamService,
    val teamInvitations: TeamInvitationService,
    val branding: BrandingService,
    val looks: ShootLookService,
    val appearance: UserAppearanceService,
    val storage: ObjectStorage,
    val version: String,
    val settings: HttpSettings = HttpSettings(),
    /** The name of an organization, the studio name of its galleries until it sets its own. */
    val organizationName: (OrgId) -> String? = { null },
)

/** The HTTP adapter. All routes live under /v1, as declared in api/openapi.yaml. */
fun Application.shootboxModule(deps: Dependencies) {
    install(ContentNegotiation) { json(apiJson) }
    installErrorHandling()
    routing {
        route("/v1") {
            intercept(ApplicationCallPipeline.Plugins) {
                call.response.header("X-Content-Type-Options", "nosniff")
                call.response.header("Referrer-Policy", "no-referrer")
                if (call.isCrossOriginWrite()) {
                    call.respondProblem(HttpStatusCode.Forbidden, "Forbidden", "auth.cross_origin")
                    finish()
                }
            }
            healthRoutes(deps.health, deps.version)
            val authn = Authn(deps.auth, deps.apiKeys, deps.guests)
            authRoutes(deps.auth, authn, deps.settings)
            apiKeyRoutes(authn, deps.apiKeys)
            shootRoutes(authn, deps.shoots)
            assetRoutes(authn, deps.uploads, deps.assets)
            mediaRoutes(authn, deps.media, deps.storage, deps.settings)
            reviewRoutes(authn, deps.reviews)
            commentRoutes(authn, deps.comments, deps.annotations)
            revisionRoutes(authn, deps.revisions)
            activityRoutes(authn, deps.activity)
            inboxRoutes(authn, deps.inbox)
            collectionRoutes(authn, deps.collections, deps.storage)
            eventRoutes(authn, deps.live, deps.viewers)
            orgRoutes(authn, deps.storageUsage)
            brandingRoutes(authn, deps.branding, deps.organizationName)
            shootLookRoutes(authn, deps.looks)
            userAppearanceRoutes(authn, deps.appearance)
            shareRoutes(authn, deps.shares, deps.guests, deps.guestAccounts, deps.settings)
            memberRoutes(authn, deps.members, deps.invitations, deps.settings)
            teamRoutes(authn, deps.team, deps.teamInvitations, deps.settings)
        }
    }
}
