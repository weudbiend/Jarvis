package uz.jarvis.core.tools

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import uz.jarvis.domain.tool.ParameterType
import uz.jarvis.domain.tool.ToolSpec

/**
 * Renders tool contracts as JSON Schema for the backend, which forwards them to
 * the AI provider as function definitions. The APK describes what it can do;
 * the provider key stays on the server (README §4, §30).
 */
object ToolSchema {

    fun toJson(spec: ToolSpec): JsonObject = buildJsonObject {
        put("name", spec.name)
        put("description", spec.description)
        put("sensitivity", spec.sensitivity.name.lowercase())
        putJsonObject("parameters") {
            put("type", "object")
            putJsonObject("properties") {
                spec.parameters.forEach { parameter ->
                    putJsonObject(parameter.name) {
                        put("type", jsonType(parameter.type))
                        put("description", parameter.description)
                        if (parameter.allowedValues.isNotEmpty()) {
                            put("enum", JsonArray(parameter.allowedValues.map(::JsonPrimitive)))
                        }
                        parameter.minimum?.let { put("minimum", it) }
                        parameter.maximum?.let { put("maximum", it) }
                    }
                }
            }
            put(
                "required",
                JsonArray(
                    spec.parameters.filter { it.required }.map { JsonPrimitive(it.name) },
                ),
            )
        }
    }

    fun toJson(specs: List<ToolSpec>): JsonArray = JsonArray(specs.map(::toJson))

    private fun jsonType(type: ParameterType): String = when (type) {
        ParameterType.STRING -> "string"
        ParameterType.INTEGER -> "integer"
        ParameterType.NUMBER -> "number"
        ParameterType.BOOLEAN -> "boolean"
    }
}
