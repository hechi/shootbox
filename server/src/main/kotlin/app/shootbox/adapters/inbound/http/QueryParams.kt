// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import app.shootbox.domain.ColorLabel
import app.shootbox.domain.FieldError
import app.shootbox.domain.ValidationException
import app.shootbox.domain.canonical
import io.ktor.http.Parameters

/** Reads a query parameter, or refuses the request with a field error and the message key `request.<name>.invalid`. */
internal fun <T : Any> Parameters.parsed(
    name: String,
    convert: (String) -> T?,
): T? = this[name]?.let { convert(it) ?: throw ValidationException(listOf(FieldError(name, "request.$name.invalid"))) }

/** A value of enum [E], written in lower case in the URL. */
internal inline fun <reified E : Enum<E>> Parameters.enumParam(name: String): E? =
    parsed(name) { raw -> enumValues<E>().firstOrNull { it.name.lowercase() == raw } }

/** A list of colors in one parameter, `red,blue`. Each at most once. */
internal fun Parameters.labelsParam(name: String): Set<ColorLabel>? =
    parsed(name) { raw -> labelSet(raw.split(',').map { it.trim() }) }

/** Color names in lower case, each at most once, as a set. Null if one is not a color or is there twice. */
internal fun labelSet(names: List<String?>): Set<ColorLabel>? {
    val labels = names.map { name -> ColorLabel.entries.firstOrNull { it.name.lowercase() == name } }
    val valid = labels.none { it == null } && labels.distinct().size == labels.size
    return if (valid) canonical(labels.filterNotNull()) else null
}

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
