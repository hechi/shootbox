// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import app.shootbox.application.NewShoot
import app.shootbox.application.ShootChanges
import app.shootbox.application.ShootView
import app.shootbox.domain.FieldError
import app.shootbox.domain.ReviewTools
import app.shootbox.domain.ReviewToolsPatch
import app.shootbox.domain.Role
import app.shootbox.domain.ShootMode
import app.shootbox.domain.ShootStatus
import app.shootbox.domain.User
import app.shootbox.domain.ValidationException
import kotlinx.serialization.Serializable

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
)

fun ReviewToolsDto.toPatch() =
    ReviewToolsPatch(stars, colorLabels, flags, likes, comments, annotations, clientUploads, downloads)

fun ReviewTools.toDto() =
    ReviewToolsDto(stars, colorLabels, flags, likes, comments, annotations, clientUploads, downloads)

@Serializable
data class ShootStatsDto(
    val likes: Long = 0,
    val selected: Long = 0,
    val comments: Long = 0,
    val downloads: Long = 0,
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
        enabledTools = shoot.tools.toDto(),
        tags = shoot.tags,
        createdAt = shoot.createdAt.toString(),
        updatedAt = shoot.updatedAt.toString(),
    )

@Serializable
data class ShootPageDto(
    val items: List<ShootDto>,
    val nextCursor: String? = null,
)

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
