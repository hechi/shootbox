// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import app.shootbox.application.ApiKey
import app.shootbox.application.AssetCounts
import app.shootbox.application.AssetView
import app.shootbox.application.CreatedApiKey
import app.shootbox.application.NewApiKey
import app.shootbox.application.NewShoot
import app.shootbox.application.ShootChanges
import app.shootbox.application.ShootCounts
import app.shootbox.application.ShootView
import app.shootbox.application.UploadView
import app.shootbox.domain.ApiScope
import app.shootbox.domain.Asset
import app.shootbox.domain.ClientFeedback
import app.shootbox.domain.FieldError
import app.shootbox.domain.ReviewTools
import app.shootbox.domain.ReviewToolsPatch
import app.shootbox.domain.Role
import app.shootbox.domain.ShootId
import app.shootbox.domain.ShootMode
import app.shootbox.domain.ShootStatus
import app.shootbox.domain.User
import app.shootbox.domain.ValidationException
import kotlinx.serialization.Serializable
import java.util.UUID

// Request DTOs use nullable fields so a missing field becomes a 422 with a field code, not a parse error.

@Serializable
data class LoginRequest(
    val email: String? = null,
    val password: String? = null,
    val totp: String? = null,
)

@Serializable
data class UserDto(
    val id: String,
    val email: String,
    val displayName: String,
    val role: String,
    val locale: String,
)

fun User.toDto() = UserDto(id.value, email, displayName, role.name.lowercase(), locale)

@Serializable
data class ReviewToolsDto(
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

fun ReviewToolsDto.toPatch() =
    ReviewToolsPatch(
        stars,
        colorLabels,
        flags,
        likes,
        comments,
        annotations,
        clientUploads,
        downloads,
        approvals,
        coloredFlags,
    )

fun ReviewTools.toDto() =
    ReviewToolsDto(
        stars,
        colorLabels,
        flags,
        likes,
        comments,
        annotations,
        clientUploads,
        downloads,
        approvals,
        coloredFlags,
    )

@Serializable
data class ShootStatsDto(
    val likes: Long = 0,
    val selected: Long = 0,
    val comments: Long = 0,
    val downloads: Long = 0,
    val uploadProgress: Double? = null,
    val passwordProtected: Boolean = false,
    val live: Boolean = false,
)

@Serializable
data class ShootDto(
    val id: String,
    val name: String,
    val clientName: String? = null,
    val mode: String,
    val status: String,
    val coverAssetId: String? = null,
    val assetCount: Long,
    val stats: ShootStatsDto = ShootStatsDto(),
    val enabledTools: ReviewToolsDto,
    val tags: List<String>,
    val createdAt: String,
    val updatedAt: String,
)

fun ShootView.toDto() =
    ShootDto(
        id = shoot.id.value,
        name = shoot.name,
        clientName = shoot.clientName,
        mode = shoot.mode.name.lowercase(),
        status = shoot.status.name.lowercase(),
        coverAssetId = shoot.coverAssetId,
        assetCount = assetCount,
        stats =
            ShootStatsDto(
                stats.likes,
                stats.selected,
                stats.comments,
                stats.downloads,
                stats.uploadProgress,
                stats.passwordProtected,
                stats.live,
            ),
        enabledTools = shoot.tools.toDto(),
        tags = shoot.tags,
        createdAt = shoot.createdAt.toString(),
        updatedAt = shoot.updatedAt.toString(),
    )

@Serializable
data class ShootPageDto(
    val items: List<ShootDto>,
    val nextCursor: String? = null,
    val counts: ShootCountsDto? = null,
)

@Serializable
data class ShootCountsDto(
    val all: Int,
    val collaboration: Int,
    val presentation: Int,
    val needsReview: Int,
)

fun ShootCounts.toDto() = ShootCountsDto(all, collaboration, presentation, needsReview)

@Serializable
data class ShootCreateRequest(
    val name: String? = null,
    val clientName: String? = null,
    val mode: String? = null,
    val enabledTools: ReviewToolsDto? = null,
    val tags: List<String>? = null,
)

@Serializable
data class ShootUpdateRequest(
    val name: String? = null,
    val clientName: String? = null,
    val mode: String? = null,
    val status: String? = null,
    val coverAssetId: String? = null,
    val enabledTools: ReviewToolsDto? = null,
    val tags: List<String>? = null,
)

private fun <T> parseEnum(
    field: String,
    raw: String,
    entries: Collection<T>,
    name: (T) -> String,
): T =
    entries.firstOrNull { name(it) == raw }
        ?: throw ValidationException(listOf(FieldError(field, "$field.invalid")))

fun parseMode(raw: String) = parseEnum("mode", raw, ShootMode.entries) { it.name.lowercase() }

fun parseStatus(raw: String) = parseEnum("status", raw, ShootStatus.entries) { it.name.lowercase() }

fun ShootCreateRequest.toCommand(): NewShoot {
    val errors =
        buildList {
            if (name == null) add(FieldError("name", "shoot.name.required"))
            if (mode == null) add(FieldError("mode", "mode.required"))
        }
    if (errors.isNotEmpty()) throw ValidationException(errors)
    return NewShoot(name!!, clientName, parseMode(mode!!), enabledTools?.toPatch(), tags.orEmpty())
}

fun ShootUpdateRequest.toCommand() =
    ShootChanges(
        name = name,
        clientName = clientName,
        mode = mode?.let(::parseMode),
        status = status?.let(::parseStatus),
        coverAssetId = coverAssetId,
        tools = enabledTools?.toPatch(),
        tags = tags,
    )

@Serializable
data class ProblemDto(
    val type: String = "about:blank",
    val title: String,
    val status: Int,
    val code: String,
    val detail: String? = null,
    val errors: List<FieldErrorDto>? = null,
)

@Serializable
data class FieldErrorDto(
    val field: String,
    val code: String,
)

fun Role.label() = name.lowercase()

@Serializable
data class ApiKeyDto(
    val id: String,
    val name: String,
    val prefix: String,
    val scopes: List<String>,
    val createdAt: String,
    val lastUsedAt: String? = null,
)

@Serializable
data class ApiKeyCreatedDto(
    val id: String,
    val name: String,
    val prefix: String,
    val scopes: List<String>,
    val createdAt: String,
    val lastUsedAt: String? = null,
    val secret: String,
)

@Serializable
data class ApiKeyListDto(
    val items: List<ApiKeyDto>,
)

@Serializable
data class ApiKeyCreateRequest(
    val name: String? = null,
    val scopes: List<String>? = null,
    val shootIds: List<String>? = null,
)

fun ApiKey.toDto() =
    ApiKeyDto(
        id,
        name,
        prefix,
        scopes
            .map {
                it.name.lowercase()
            }.sorted(),
        createdAt.toString(),
        lastUsedAt?.toString(),
    )

fun CreatedApiKey.toDto() =
    ApiKeyCreatedDto(
        key.id,
        key.name,
        key.prefix,
        key.scopes.map { it.name.lowercase() }.sorted(),
        key.createdAt.toString(),
        key.lastUsedAt?.toString(),
        secret,
    )

fun ApiKeyCreateRequest.toCommand(): NewApiKey {
    val errors = mutableListOf<FieldError>()
    val parsed = scopes.orEmpty().map { raw -> ApiScope.entries.firstOrNull { it.name.lowercase() == raw } }
    if (parsed.any { it == null }) errors += FieldError("scopes", "apikey.scopes.invalid")
    val ids = shootIds.orEmpty().map { raw -> runCatching { UUID.fromString(raw) }.getOrNull()?.toString() }
    if (ids.any { it == null }) errors += FieldError("shootIds", "apikey.shoot.unknown")
    if (errors.isNotEmpty()) throw ValidationException(errors)
    return NewApiKey(name, parsed.filterNotNull().toSet(), ids.filterNotNull().map(::ShootId).toSet())
}

@Serializable
data class AssetDto(
    val id: String,
    val shootId: String,
    val kind: String,
    val filename: String,
    val state: String,
    val mimeType: String? = null,
    val size: Long? = null,
    val width: Int? = null,
    val height: Int? = null,
    val durationMs: Long? = null,
    val colorProfile: String? = null,
    val capturedAt: String? = null,
    val currentRevision: Int,
    val review: ReviewSummaryDto? = null,
    val createdAt: String,
    val earlierVersionsVisible: Boolean = true,
    val caption: String? = null,
    /** Left out (null) for guests. */
    val tags: List<String>? = null,
)

@Serializable
data class ReviewSummaryDto(
    val stars: Double,
    val labels: List<String>,
    val flag: String? = null,
    val likes: Int,
    val comments: Int,
    val mine: ReviewStateDto? = null,
    val clients: ClientFeedbackDto? = null,
)

@Serializable
data class ClientFeedbackDto(
    val average: Double,
    val rated: Int,
    val likes: Int,
    val labels: Map<String, Int>,
    val flags: Map<String, Int>,
    val clients: Int? = null,
)

fun ClientFeedback.toDto(clients: Int? = null) =
    ClientFeedbackDto(
        average,
        rated,
        likes,
        labels.mapKeys { it.key.name.lowercase() },
        flags.mapKeys { it.key.name.lowercase() },
        clients,
    )

@Serializable
data class ClientMarkDto(
    val id: String,
    val name: String,
    val files: Int,
)

@Serializable
data class ReviewStateDto(
    val assetId: String,
    val stars: Int,
    val labels: List<String>,
    val flag: String? = null,
    val liked: Boolean,
    val version: Long,
    val updatedAt: String? = null,
    val updatedBy: String? = null,
)

@Serializable
data class AssetCountsDto(
    val all: Int,
    val starsFourUp: Int,
    val labels: Map<String, Int>,
    val flags: Map<String, Int>,
    val liked: Int,
    val withComments: Int,
    val video: Int,
    val marked: Int,
    val labelled: Int,
    val markedByClients: Int,
    val clients: List<ClientMarkDto>,
)

fun AssetCounts.toDto() =
    AssetCountsDto(
        all,
        starsFourUp,
        labels.mapKeys { it.key.name.lowercase() },
        flags.mapKeys { it.key.name.lowercase() },
        liked,
        withComments,
        video,
        marked,
        labelled,
        markedByClients,
        clients.map { ClientMarkDto(it.id, it.name, it.files) },
    )

/**
 * The summary. For the team it is what the team and the clients chose together, and `mine` is the team's own marks.
 * A guest sees only their own marks.
 */
fun AssetView.toDto(): AssetDto {
    val state = review?.state
    return asset.toDto().copy(
        tags = if (guest) null else asset.tags,
        review =
            ReviewSummaryDto(
                stars =
                    rollup?.starsAverage?.let { Math.round(it * TENTH) / TENTH }
                        ?: (state?.stars?.value ?: 0).toDouble(),
                labels = (if (rollup != null) rollup.labels else state?.labels.orEmpty()).names(),
                flag = (if (rollup != null) rollup.flag else state?.flag)?.name?.lowercase(),
                likes = rollup?.likes ?: if (state?.liked == true) 1 else 0,
                comments = comments,
                clients = clients?.toDto(),
                mine =
                    review?.let {
                        ReviewStateDto(
                            it.assetId.value,
                            it.state.stars.value,
                            it.state.labels.names(),
                            it.state.flag
                                ?.name
                                ?.lowercase(),
                            it.state.liked,
                            it.state.version,
                            it.updatedAt?.toString(),
                            it.updatedBy,
                        )
                    },
            ),
    )
}

private const val TENTH = 10.0

/** The color labels as the API writes them: lower case, in the order of the enum. */
fun Set<app.shootbox.domain.ColorLabel>.names(): List<String> = map { it.name.lowercase() }

fun Asset.toDto() =
    AssetDto(
        id = id.value,
        shootId = shootId.value,
        kind = kind.name.lowercase(),
        filename = filename,
        state = state.name.lowercase(),
        mimeType = mimeType,
        size = size,
        width = width,
        height = height,
        durationMs = durationMs,
        colorProfile = colorProfile,
        capturedAt = capturedAt?.toString(),
        currentRevision = currentRevision,
        createdAt = createdAt.toString(),
        earlierVersionsVisible = earlierVersionsVisible,
        caption = caption,
        tags = tags,
    )

@Serializable
data class AssetPageDto(
    val items: List<AssetDto>,
    val nextCursor: String? = null,
    val counts: AssetCountsDto? = null,
)

@Serializable
data class UploadInitRequest(
    val filename: String? = null,
    val size: Long? = null,
    val contentType: String? = null,
    val sha256: String? = null,
)

@Serializable
data class UploadDto(
    val id: String,
    val assetId: String,
    val partSize: Long,
    val receivedParts: List<Int>,
    val state: String,
)

fun UploadView.toDto() =
    UploadDto(upload.id, upload.assetId.value, upload.partSize, receivedParts.sorted(), upload.state.name.lowercase())

@Serializable
data class PartDto(
    val partNumber: Int,
    val size: Long,
    val sha256: String,
)

@Serializable
data class StorageUsageDto(
    val usedBytes: Long,
    val quotaBytes: Long? = null,
)
