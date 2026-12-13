// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.persistence

import app.shootbox.application.AnnotationRepository
import app.shootbox.application.CommentRepository
import app.shootbox.domain.Annotation
import app.shootbox.domain.AssetId
import app.shootbox.domain.Author
import app.shootbox.domain.AuthorKind
import app.shootbox.domain.Comment
import app.shootbox.domain.Point
import app.shootbox.domain.Shape
import app.shootbox.domain.ShapeType
import app.shootbox.domain.Timecode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.count
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import java.time.Instant

private fun Long.instant(): Instant = Instant.ofEpochMilli(this)

private fun timecode(
    start: Long?,
    end: Long?,
) = start?.let { Timecode(it, end) }

class ExposedCommentRepository(
    private val db: Database,
) : CommentRepository {
    override fun create(comment: Comment) {
        transaction(db) {
            Comments.insert {
                it[id] = comment.id
                it[assetId] = comment.assetId.value
                it[revision] = comment.revision
                it[authorKind] =
                    comment.author.kind.name
                        .lowercase()
                it[authorId] = comment.author.id
                it[authorName] = comment.author.name
                it[authorIsClient] = comment.author.isClient
                it[body] = comment.body
                it[startMs] = comment.timecode?.startMs
                it[endMs] = comment.timecode?.endMs
                it[resolved] = comment.resolved
                it[createdAt] = comment.createdAt.toEpochMilli()
                it[editedAt] = comment.editedAt?.toEpochMilli()
                it[resolvedInRevision] = comment.resolvedInRevision
            }
        }
    }

    override fun find(id: String): Comment? =
        transaction(db) {
            Comments
                .selectAll()
                .where { Comments.id eq id }
                .singleOrNull()
                ?.toComment()
        }

    override fun listForAsset(assetId: AssetId): List<Comment> =
        transaction(db) {
            Comments
                .selectAll()
                .where { Comments.assetId eq assetId.value }
                .orderBy(Comments.createdAt to SortOrder.ASC, Comments.id to SortOrder.ASC)
                .map { it.toComment() }
        }

    override fun update(comment: Comment) {
        transaction(db) {
            Comments.update({ Comments.id eq comment.id }) {
                it[body] = comment.body
                it[resolved] = comment.resolved
                it[editedAt] = comment.editedAt?.toEpochMilli()
                it[resolvedInRevision] = comment.resolvedInRevision
            }
        }
    }

    override fun resolveByRevision(
        ids: Collection<String>,
        assetId: AssetId,
        revision: Int,
    ): Int =
        if (ids.isEmpty()) {
            0
        } else {
            transaction(db) {
                Comments.update({
                    (Comments.id inList ids) and (Comments.assetId eq assetId.value) and
                        (Comments.resolved eq false)
                }) {
                    it[resolved] = true
                    it[resolvedInRevision] = revision
                }
            }
        }

    override fun delete(id: String) {
        transaction(db) { Comments.deleteWhere { Comments.id eq id } }
    }

    override fun countForAsset(assetId: AssetId): Int =
        transaction(db) {
            Comments
                .selectAll()
                .where { Comments.assetId eq assetId.value }
                .count()
                .toInt()
        }

    override fun countByAssets(assetIds: Collection<AssetId>): Map<AssetId, Int> {
        if (assetIds.isEmpty()) return emptyMap()
        return transaction(db) {
            val n = Comments.id.count()
            Comments
                .select(Comments.assetId, n)
                .where { Comments.assetId inList assetIds.map { it.value } }
                .groupBy(Comments.assetId)
                .associate { AssetId(it[Comments.assetId]) to it[n].toInt() }
        }
    }

    private fun ResultRow.toComment() =
        Comment(
            id = this[Comments.id],
            assetId = AssetId(this[Comments.assetId]),
            revision = this[Comments.revision],
            author =
                Author(
                    AuthorKind.valueOf(this[Comments.authorKind].uppercase()),
                    this[Comments.authorId],
                    this[Comments.authorName],
                    this[Comments.authorIsClient],
                ),
            body = this[Comments.body],
            timecode = timecode(this[Comments.startMs], this[Comments.endMs]),
            resolved = this[Comments.resolved],
            createdAt = this[Comments.createdAt].instant(),
            editedAt = this[Comments.editedAt]?.instant(),
            resolvedInRevision = this[Comments.resolvedInRevision],
        )

    override fun moveAuthor(
        from: String,
        to: String,
    ): Int = transaction(db) { Comments.update({ Comments.authorId eq from }) { it[Comments.authorId] = to } }
}

class ExposedAnnotationRepository(
    private val db: Database,
) : AnnotationRepository {
    override fun create(annotation: Annotation) {
        transaction(db) {
            Annotations.insert {
                it[id] = annotation.id
                it[assetId] = annotation.assetId.value
                it[revision] = annotation.revision
                it[authorKind] =
                    annotation.author.kind.name
                        .lowercase()
                it[authorId] = annotation.author.id
                it[authorName] = annotation.author.name
                it[authorIsClient] = annotation.author.isClient
                it[shapeType] =
                    annotation.shape.type.name
                        .lowercase()
                it[color] = annotation.shape.color
                it[points] = pointsToJson(annotation.shape.points)
                it[note] = annotation.note
                it[startMs] = annotation.timecode?.startMs
                it[endMs] = annotation.timecode?.endMs
                it[createdAt] = annotation.createdAt.toEpochMilli()
            }
        }
    }

    override fun find(id: String): Annotation? =
        transaction(db) {
            Annotations
                .selectAll()
                .where { Annotations.id eq id }
                .singleOrNull()
                ?.toAnnotation()
        }

    override fun listForAsset(assetId: AssetId): List<Annotation> =
        transaction(db) {
            Annotations
                .selectAll()
                .where { Annotations.assetId eq assetId.value }
                .orderBy(Annotations.createdAt to SortOrder.ASC, Annotations.id to SortOrder.ASC)
                .map { it.toAnnotation() }
        }

    override fun delete(id: String) {
        transaction(db) { Annotations.deleteWhere { Annotations.id eq id } }
    }

    override fun countForAsset(assetId: AssetId): Int =
        transaction(db) {
            Annotations
                .selectAll()
                .where { Annotations.assetId eq assetId.value }
                .count()
                .toInt()
        }

    private fun ResultRow.toAnnotation() =
        Annotation(
            id = this[Annotations.id],
            assetId = AssetId(this[Annotations.assetId]),
            revision = this[Annotations.revision],
            author =
                Author(
                    AuthorKind.valueOf(this[Annotations.authorKind].uppercase()),
                    this[Annotations.authorId],
                    this[Annotations.authorName],
                    this[Annotations.authorIsClient],
                ),
            shape =
                Shape(
                    ShapeType.valueOf(this[Annotations.shapeType].uppercase()),
                    pointsFromJson(this[Annotations.points]),
                    this[Annotations.color],
                ),
            note = this[Annotations.note],
            timecode = timecode(this[Annotations.startMs], this[Annotations.endMs]),
            createdAt = this[Annotations.createdAt].instant(),
        )

    private companion object {
        fun pointsToJson(points: List<Point>): String =
            JsonArray(points.map { JsonArray(listOf(JsonPrimitive(it.x), JsonPrimitive(it.y))) }).toString()

        fun pointsFromJson(text: String): List<Point> =
            Json.parseToJsonElement(text).jsonArray.map { p ->
                val xy = p.jsonArray
                Point(xy[0].jsonPrimitive.doubleOrNull ?: 0.0, xy[1].jsonPrimitive.doubleOrNull ?: 0.0)
            }
    }

    override fun moveAuthor(
        from: String,
        to: String,
    ): Int = transaction(db) { Annotations.update({ Annotations.authorId eq from }) { it[Annotations.authorId] = to } }
}
