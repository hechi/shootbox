// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.domain

/** The five color labels. They match the Darktable labels. */
enum class ColorLabel { RED, YELLOW, GREEN, BLUE, PURPLE }

enum class Flag { YES, MAYBE, NO }

/** Star rating from 0 (none) to 5. */
@JvmInline
value class Stars(
    val value: Int,
) {
    init {
        require(value in RANGE) { "stars must be between 0 and 5, was $value" }
    }

    companion object {
        val RANGE = 0..5
        val NONE = Stars(0)
    }
}

/** A change to review state. A null field leaves that part unchanged. */
data class ReviewChange(
    val stars: Stars? = null,
    val label: Optional<ColorLabel> = Optional.Unchanged,
    val flag: Optional<Flag> = Optional.Unchanged,
    val liked: Boolean? = null,
)

/** Distinguishes "leave as is" from "clear" for nullable fields. */
sealed interface Optional<out T> {
    data object Unchanged : Optional<Nothing>

    data class Set<T>(
        val value: T?,
    ) : Optional<T>
}

sealed interface ApplyResult {
    data class Applied(
        val state: ReviewState,
    ) : ApplyResult

    data class Conflict(
        val remote: ReviewState,
    ) : ApplyResult
}

enum class Resolution { REPORT, PREFER_LOCAL, PREFER_REMOTE }

/**
 * Effective review state of one asset for one actor, with a version for conflict detection.
 * An editor sends the version it last saw. If the server moved on, the change is a conflict.
 */
data class ReviewState(
    val stars: Stars = Stars.NONE,
    val label: ColorLabel? = null,
    val flag: Flag? = null,
    val liked: Boolean = false,
    val version: Long = 0,
) {
    fun apply(
        change: ReviewChange,
        baseVersion: Long,
        resolution: Resolution = Resolution.REPORT,
    ): ApplyResult {
        val stale = baseVersion < version
        if (stale && resolution != Resolution.PREFER_LOCAL) {
            return ApplyResult.Conflict(this)
        }
        val next =
            copy(
                stars = change.stars ?: stars,
                label = (change.label as? Optional.Set)?.value ?: if (change.label is Optional.Set) null else label,
                flag = (change.flag as? Optional.Set)?.value ?: if (change.flag is Optional.Set) null else flag,
                liked = change.liked ?: liked,
            )
        // Setting the same values again is a no-op and does not bump the version.
        return ApplyResult.Applied(if (next == this) this else next.copy(version = version + 1))
    }
}

/**
 * The review state that editors sync with is shared by the whole team. It is stored under this actor id.
 * Guests and clients get their own rows under their own ids once they exist.
 */
const val TEAM_ACTOR = "team"
