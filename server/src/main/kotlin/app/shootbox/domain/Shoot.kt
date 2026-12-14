// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.domain

import java.time.Instant

@JvmInline
value class ShootId(
    val value: String,
)

enum class ShootMode { COLLABORATION, PRESENTATION }

enum class ShootStatus { DRAFT, COLLABORATING, PRESENTING, DELIVERED, ARCHIVED }

/**
 * Review tools clients may use on a shoot. Color labels can be enabled per shoot. [coloredFlags] is not a tool but
 * the look of the flags, kept with them: a chosen Yes is green, Maybe yellow and No red. Off, all three are green.
 */
data class ReviewTools(
    val stars: Boolean = true,
    val colorLabels: Boolean = true,
    val flags: Boolean = true,
    val likes: Boolean = true,
    val comments: Boolean = true,
    val annotations: Boolean = true,
    val clientUploads: Boolean = false,
    val downloads: Boolean = false,
    /** Clients may approve a revision. */
    val approvals: Boolean = true,
    val coloredFlags: Boolean = true,
)

/** A partial change to [ReviewTools]. Null means keep the current value. */
data class ReviewToolsPatch(
    val stars: Boolean? = null,
    val colorLabels: Boolean? = null,
    val flags: Boolean? = null,
    val likes: Boolean? = null,
    val comments: Boolean? = null,
    val annotations: Boolean? = null,
    val clientUploads: Boolean? = null,
    val downloads: Boolean? = null,
    val approvals: Boolean? = null,
    val coloredFlags: Boolean? = null,
)

fun ReviewTools.merge(patch: ReviewToolsPatch?): ReviewTools =
    if (patch == null) {
        this
    } else {
        ReviewTools(
            stars = patch.stars ?: stars,
            colorLabels = patch.colorLabels ?: colorLabels,
            flags = patch.flags ?: flags,
            likes = patch.likes ?: likes,
            comments = patch.comments ?: comments,
            annotations = patch.annotations ?: annotations,
            clientUploads = patch.clientUploads ?: clientUploads,
            downloads = patch.downloads ?: downloads,
            approvals = patch.approvals ?: approvals,
            coloredFlags = patch.coloredFlags ?: coloredFlags,
        )
    }

data class Shoot(
    val id: ShootId,
    val orgId: OrgId,
    val name: String,
    val clientName: String? = null,
    val mode: ShootMode,
    val status: ShootStatus,
    val coverAssetId: String? = null,
    val tools: ReviewTools = ReviewTools(),
    val tags: List<String> = emptyList(),
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    companion object {
        const val MAX_NAME = 200
        const val MAX_TAGS = 20
        const val MAX_TAG_LENGTH = 40

        fun cleanName(raw: String): String {
            val name = raw.trim()
            val errors =
                buildList {
                    if (name.isEmpty()) add(FieldError("name", "shoot.name.required"))
                    if (name.length > MAX_NAME) add(FieldError("name", "shoot.name.too_long"))
                }
            if (errors.isNotEmpty()) throw ValidationException(errors)
            return name
        }

        fun cleanClient(raw: String?): String? {
            val c = raw?.trim().orEmpty()
            if (c.length >
                MAX_NAME
            ) {
                throw ValidationException(listOf(FieldError("clientName", "shoot.client.too_long")))
            }
            return c.ifEmpty { null }
        }

        fun cleanTags(raw: List<String>): List<String> {
            val tags = raw.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            val errors =
                buildList {
                    if (tags.size > MAX_TAGS) add(FieldError("tags", "shoot.tags.too_many"))
                    if (tags.any { it.length > MAX_TAG_LENGTH }) add(FieldError("tags", "shoot.tags.too_long"))
                }
            if (errors.isNotEmpty()) throw ValidationException(errors)
            return tags
        }
    }
}

/** Who may do what. Kept in the domain so every adapter and use case applies the same rules. */
object Policy {
    fun canManageShoots(role: Role) = role == Role.OWNER || role == Role.ADMIN || role == Role.COLLABORATOR

    fun canArchiveShoots(role: Role) = role == Role.OWNER || role == Role.ADMIN

    fun canPurgeShoots(role: Role) = role == Role.OWNER || role == Role.ADMIN

    fun canViewShoots(role: Role) = role != Role.CLIENT

    fun canManageOrganization(role: Role) = role == Role.OWNER || role == Role.ADMIN
}

/** What both [this] and [other] allow. A link can only narrow what the shoot allows. */
fun ReviewTools.limitedBy(other: ReviewTools) =
    ReviewTools(
        stars = stars && other.stars,
        colorLabels = colorLabels && other.colorLabels,
        flags = flags && other.flags,
        likes = likes && other.likes,
        comments = comments && other.comments,
        annotations = annotations && other.annotations,
        clientUploads = clientUploads && other.clientUploads,
        downloads = downloads && other.downloads,
        approvals = approvals && other.approvals,
        coloredFlags = coloredFlags && other.coloredFlags,
    )
