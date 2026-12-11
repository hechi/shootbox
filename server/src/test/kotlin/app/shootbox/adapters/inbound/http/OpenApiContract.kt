// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper
import com.networknt.schema.JsonSchemaFactory
import com.networknt.schema.SpecVersion
import java.io.File

/** Validates response bodies against the schemas in api/openapi.yaml, the source of truth. */
object OpenApiContract {
    private val json = ObjectMapper()
    private val spec: JsonNode = YAMLMapper().readTree(File(System.getProperty("openapi.path")))
    private val factory = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012)

    /** Returns validation errors for [body] against `#/components/schemas/[schemaName]`. Empty means valid. */
    fun validate(
        schemaName: String,
        body: String,
    ): List<String> {
        val root =
            json.createObjectNode().apply {
                put("\$ref", "#/components/schemas/$schemaName")
                set<ObjectNode>("components", spec.get("components"))
            }
        return factory.getSchema(root).validate(json.readTree(body)).map { it.message }
    }

    /** Status codes the spec declares for an operation. */
    fun responseCodes(
        path: String,
        method: String,
    ): Set<String> =
        spec
            .at("/paths")
            .get(path)
            .get(method)
            .get("responses")
            .fieldNames()
            .asSequence()
            .toSet()

    /** True when the spec declares [status] for the operation, directly or as a range such as 4XX. */
    fun declares(
        path: String,
        method: String,
        status: Int,
    ): Boolean {
        val codes = responseCodes(path, method)
        return status.toString() in codes || "${status / 100}XX" in codes || "default" in codes
    }
}
