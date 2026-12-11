// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.domain

/** A rejected input field. [code] is a message key that clients translate, for example `shoot.name.required`. */
data class FieldError(
    val field: String,
    val code: String,
)

class ValidationException(
    val errors: List<FieldError>,
) : RuntimeException(
        errors.joinToString {
            "${it.field}:${it.code}"
        },
    )
