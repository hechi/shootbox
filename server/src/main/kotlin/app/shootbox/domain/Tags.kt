// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.domain

/** The rules for a list of tags, shared by shoots and files. */
object Tags {
    const val MAX_TAGS = 20
    const val MAX_TAG_LENGTH = 40

    /**
     * Trims, drops empty tags and repeats (the first one stays), and checks the limits.
     * Errors are on the field `tags` with the codes `<prefix>.too_many` and `<prefix>.too_long`.
     */
    fun clean(
        raw: List<String>,
        prefix: String,
        ignoreCase: Boolean,
    ): List<String> {
        val trimmed = raw.map { it.trim() }.filter { it.isNotEmpty() }
        val tags = if (ignoreCase) trimmed.distinctBy { it.lowercase() } else trimmed.distinct()
        val errors =
            buildList {
                if (tags.size > MAX_TAGS) add(FieldError("tags", "$prefix.too_many"))
                if (tags.any { it.length > MAX_TAG_LENGTH }) add(FieldError("tags", "$prefix.too_long"))
            }
        if (errors.isNotEmpty()) throw ValidationException(errors)
        return tags
    }
}
