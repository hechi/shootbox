// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.domain

import java.time.Instant

@JvmInline
value class OrgId(
    val value: String,
)

@JvmInline
value class UserId(
    val value: String,
)

enum class Role { OWNER, ADMIN, COLLABORATOR, CLIENT }

data class Organization(
    val id: OrgId,
    val name: String,
    val createdAt: Instant,
)

data class User(
    val id: UserId,
    val orgId: OrgId,
    val email: String,
    val displayName: String,
    val role: Role,
    val locale: String = "en",
    val disabled: Boolean = false,
    val createdAt: Instant,
    /** Sees only the shoots they are a member of, as a person invited to single shoots does. */
    val scoped: Boolean = false,
)

object Email {
    private val pattern = Regex("^[^@\\s]{1,64}@[^@\\s]{1,255}$")

    fun normalize(raw: String): String = raw.trim().lowercase()

    fun isValid(raw: String): Boolean = normalize(raw).length <= MAX_LENGTH && pattern.matches(normalize(raw))

    private const val MAX_LENGTH = 254
}

/**
 * What an API key may do. READ is GET only. WRITE is everything.
 * LABELS is rating, label, flag and like changes only.
 */
enum class ApiScope { READ, WRITE, LABELS }
