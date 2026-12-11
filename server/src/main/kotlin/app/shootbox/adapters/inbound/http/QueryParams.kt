// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import app.shootbox.domain.FieldError
import app.shootbox.domain.ValidationException
import io.ktor.http.Parameters

/** Reads a query parameter, or refuses the request with a field error and the message key `request.<name>.invalid`. */
internal fun <T : Any> Parameters.parsed(
    name: String,
    convert: (String) -> T?,
): T? = this[name]?.let { convert(it) ?: throw ValidationException(listOf(FieldError(name, "request.$name.invalid"))) }

/** A value of enum [E], written in lower case in the URL. */
internal inline fun <reified E : Enum<E>> Parameters.enumParam(name: String): E? =
    parsed(name) { raw -> enumValues<E>().firstOrNull { it.name.lowercase() == raw } }

internal fun Parameters.intParam(
    name: String,
    range: IntRange,
): Int? = parsed(name) { it.toIntOrNull()?.takeIf { n -> n in range } }

internal fun Parameters.boolParam(name: String): Boolean? =
    parsed(name) {
        when (it) {
            "true" -> true
            "false" -> false
            else -> null
        }
    }
