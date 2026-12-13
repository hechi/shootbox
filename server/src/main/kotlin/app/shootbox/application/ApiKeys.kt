// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.application

import app.shootbox.domain.ApiScope
import app.shootbox.domain.FieldError
import app.shootbox.domain.ShootId
import app.shootbox.domain.ValidationException
import java.time.Clock
import java.time.Duration
import java.time.temporal.ChronoUnit

data class NewApiKey(
    val name: String?,
    val scopes: Set<ApiScope>,
    val shootIds: Set<ShootId>,
)

data class CreatedApiKey(
    val key: ApiKey,
    val secret: String,
)

class ApiKeyService(
    private val keys: ApiKeyRepository,
    private val users: UserRepository,
    private val shoots: ShootRepository,
    private val audit: AuditLog,
    private val ids: IdGenerator,
    private val clock: Clock,
) {
    private fun now() = clock.instant().truncatedTo(ChronoUnit.MILLIS)

    /** Keys are created from a browser session only, so a leaked key cannot mint more keys. */
    fun create(
        p: Principal,
        input: NewApiKey,
    ): CreatedApiKey {
        if (p.isApiKey) forbidden("auth.session_required")
        // a person on single shoots has no keys: a key is for the whole organization's tools
        if (p.user.scoped) forbidden()
        val name = input.name?.trim().orEmpty()
        val errors =
            buildList {
                if (name.isEmpty()) add(FieldError("name", "apikey.name.required"))
                if (name.length > MAX_NAME) add(FieldError("name", "apikey.name.too_long"))
                if (input.scopes.isEmpty()) add(FieldError("scopes", "apikey.scopes.required"))
                if (input.shootIds.any {
                        shoots.find(
                            p.user.orgId,
                            it,
                        ) == null
                    }
                ) {
                    add(FieldError("shootIds", "apikey.shoot.unknown"))
                }
            }
        if (errors.isNotEmpty()) throw ValidationException(errors)
        val secret = SECRET_PREFIX + ids.newToken()
        val key =
            ApiKey(
                id = ids.newId(),
                userId = p.user.id,
                name = name,
                prefix = secret.take(PREFIX_LENGTH),
                scopes = input.scopes,
                shootIds = input.shootIds,
                createdAt = now(),
            )
        keys.create(key, TokenHash.of(secret))
        audit.record(
            AuditEntry(ids.newId(), p.user.orgId, null, p.actor, "apikey.created", mapOf("name" to name), now()),
        )
        return CreatedApiKey(key, secret)
    }

    fun list(p: Principal): List<ApiKey> {
        if (p.isApiKey) forbidden("auth.session_required")
        return keys.listActive(p.user.id)
    }

    fun revoke(
        p: Principal,
        id: String,
    ) {
        if (p.isApiKey) forbidden("auth.session_required")
        if (!keys.revoke(id, p.user.id, now())) notFound("apikey.not_found")
        audit.record(AuditEntry(ids.newId(), p.user.orgId, null, p.actor, "apikey.revoked", mapOf("id" to id), now()))
    }

    /** Resolves `sbk_...`. Null when unknown, revoked, or the owner is disabled. */
    fun authenticate(secret: String): Principal? {
        if (!secret.startsWith(SECRET_PREFIX)) return null
        val key = keys.findActiveByHash(TokenHash.of(secret)) ?: return null
        val user = users.findById(key.userId)?.takeUnless { it.disabled } ?: return null
        val at = now()
        if (key.lastUsedAt == null || Duration.between(key.lastUsedAt, at) >= TOUCH_EVERY) keys.touch(key.id, at)
        return Principal(user, key.scopes, key.shootIds)
    }

    companion object {
        const val SECRET_PREFIX = "sbk_"
        const val PREFIX_LENGTH = 12
        const val MAX_NAME = 100
        private val TOUCH_EVERY: Duration = Duration.ofMinutes(1)
    }
}
