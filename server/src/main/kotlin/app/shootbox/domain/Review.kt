// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.domain

/** The five color labels. They match the Darktable labels. An asset can have any of them at once. */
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

/** A change to review state. A null field leaves that part unchanged. [labels] replaces the whole set. */
data class ReviewChange(
    val stars: Stars? = null,
    val labels: Set<ColorLabel>? = null,
    val flag: Optional<Flag> = Optional.Unchanged,
    val liked: Boolean? = null,
)

/** A set of labels in the order of the enum, which is the order every list and file uses. */
fun canonical(labels: Collection<ColorLabel>): Set<ColorLabel> =
    if (labels.isEmpty()) emptySet() else java.util.EnumSet.copyOf(labels)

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
    val labels: Set<ColorLabel> = emptySet(),
    val flag: Flag? = null,
    val liked: Boolean = false,
    val version: Long = 0,
) {
    /** Whether this state holds any mark: stars, a label, a flag or a like. */
    fun isMarked() = stars.value > 0 || labels.isNotEmpty() || flag != null || liked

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
                labels = change.labels?.let(::canonical) ?: labels,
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

/** Stands for the combined state of an asset in lists, filters and counts, as opposed to one person's own marks. */
const val ROLLUP_ACTOR = "rollup"

/** One person's marks, for combining. */
data class Pick(
    val state: ReviewState,
    val at: java.time.Instant,
    val by: String,
)

/**
 * What an asset looks like to the photographer: their own marks, and where they have none, what the clients chose.
 * The team's rating wins over the clients' average, the team's labels over the colors the clients chose (their union),
 * and the team's flag over the clients' most common one.
 * Likes are counted over everybody.
 */
data class ReviewRollup(
    /** The rating that counts, a whole number from 0 to 5. */
    val stars: Int,
    /** The rating as shown: the team's, else the clients' average. 0 if nobody rated. */
    val starsAverage: Double,
    /** How many clients rated, and the sum of their ratings. Kept to show and to recompute averages. */
    val ratedBy: Int,
    val starsSum: Int,
    /** The team's labels, and where the team has none, every color any client chose. */
    val labels: Set<ColorLabel>,
    val flag: Flag?,
    val likes: Int,
    val updatedAt: java.time.Instant?,
    val updatedBy: String?,
) {
    companion object {
        /** Combines the team's marks (if any) with the marks of the clients. */
        fun of(
            team: Pick?,
            clients: List<Pick>,
        ): ReviewRollup {
            val rated = clients.map { it.state.stars.value }.filter { it > 0 }
            val sum = rated.sum()
            val average = if (rated.isEmpty()) 0.0 else sum.toDouble() / rated.size
            val teamStars = team?.state?.stars?.value ?: 0
            val newest = (listOfNotNull(team) + clients).maxByOrNull { it.at }
            return ReviewRollup(
                stars = if (teamStars > 0) teamStars else Math.round(average).toInt(),
                starsAverage = if (teamStars > 0) teamStars.toDouble() else average,
                ratedBy = rated.size,
                starsSum = sum,
                labels =
                    team
                        ?.state
                        ?.labels
                        ?.takeIf { it.isNotEmpty() }
                        ?: canonical(clients.flatMap { it.state.labels }),
                flag = team?.state?.flag ?: mostCommon(clients.mapNotNull { it.state.flag }),
                likes = (listOfNotNull(team) + clients).count { it.state.liked },
                updatedAt = newest?.at,
                updatedBy = newest?.by,
            )
        }

        /** The value that appears most often. A tie goes to the one that comes first in the enum. */
        private fun <T : Enum<T>> mostCommon(values: List<T>): T? =
            values
                .groupingBy { it }
                .eachCount()
                .entries
                .sortedWith(compareByDescending<Map.Entry<T, Int>> { it.value }.thenBy { it.key.ordinal })
                .firstOrNull()
                ?.key
    }
}

/**
 * What the clients chose on one asset, apart from the team's own marks: the average of the ratings that were given,
 * how many clients chose each color and each flag, and how many liked it.
 */
data class ClientFeedback(
    /** One decimal. 0 when nobody rated. */
    val average: Double,
    val rated: Int,
    val likes: Int,
    val labels: Map<ColorLabel, Int>,
    val flags: Map<Flag, Int>,
) {
    companion object {
        val NONE = of(emptyList())

        fun of(clients: List<ReviewState>): ClientFeedback {
            val rated = clients.map { it.stars.value }.filter { it > 0 }
            val average = if (rated.isEmpty()) 0.0 else Math.round(rated.sum() * TENTH / rated.size) / TENTH
            return ClientFeedback(
                average,
                rated.size,
                clients.count { it.liked },
                ColorLabel.entries.associateWith { l -> clients.count { l in it.labels } },
                Flag.entries.associateWith { f -> clients.count { it.flag == f } },
            )
        }

        private const val TENTH = 10.0
    }
}
